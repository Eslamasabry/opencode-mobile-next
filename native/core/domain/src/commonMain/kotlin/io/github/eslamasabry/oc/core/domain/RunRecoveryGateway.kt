package io.github.eslamasabry.oc.core.domain

import io.github.eslamasabry.oc.core.common.AppLog
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.Redacted
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.SessionStatus
import io.github.eslamasabry.oc.core.security.Redactor
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Fresh run truth, never a cached status or a resend. The connection coalesces calls on its reconcile lane. */
public interface RunRecoveryGateway {
    /**
     * One status read for [sessions]. For an idle run, refetch its newest history before publishing RunEnded
     * with the refetched history. A failed, stale or cancelled read must never end a run. Busy and Retry keep waiting.
     */
    public suspend fun reconcileRuns(sessions: Set<SessionId>): Outcome<ImmutableMap<SessionId, SessionStatus>>

    /** Report a failed bounded read to the normal reconnect policy, preserving backoff and the reconnect switch. */
    public fun reconnectAfterRunCheck()

    /** The kind of server this connection talks to: the `link=` of its log lines. */
    public val linkKind: BackendKind

    /** Why this connection's link last ended or failed, with its time; null while nothing has gone wrong. */
    public val lastLinkEnd: StateFlow<LinkEndReason?>

    /** Keeps [reason] as [lastLinkEnd] and writes its one warn line. Changes nothing about the link. */
    public fun noteLinkEnd(reason: LinkEndReason)
}

/** Who ended the link: the server (it closed or refused), the app's own time limit, or the app's decision. */
public enum class LinkEndWho(public val wire: String) {
    Server("server"),
    AppTimeout("app timeout"),
    AppDecision("app decision"),
}

/** What the app was asking when the link ended. */
public enum class LinkAsk(public val wire: String) {
    Events("events"),
    StatusCheck("status-check"),
    History("history"),
}

/**
 * Why a chat link ended or a read on it failed (owner 2026-12-06: the link must name its own end). [got] is a status
 * code or an exception class with its message, never an address, URL, query, header or token: the constructor
 * cleans what it is given ([clean]). [tookMs] is how long the ask ran; [atMs] when it ended (epoch ms).
 */
public class LinkEndReason(
    public val link: BackendKind,
    public val ask: LinkAsk,
    got: String,
    public val tookMs: Long,
    public val who: LinkEndWho,
    public val atMs: Long,
) {
    public val got: String = clean(got)

    /** The one log line, also the technical line of the Details fold. */
    public val line: String
        get() = "link ended: link=${link.name.lowercase()} ask=${ask.wire} got=$got took=${tookMs}ms who=${who.wire}"

    /** The same failure, now the app's decision to reconnect at [atMs]. */
    public fun reconnected(atMs: Long): LinkEndReason =
        LinkEndReason(link, ask, got, tookMs, LinkEndWho.AppDecision, atMs)

    override fun toString(): String = line

    /** [line] as the Details fold shows it. */
    public val technical: Redacted get() = redactor.details(line)

    /** Whole seconds [tookMs] lasted, rounded, for the plain sentence. */
    public val seconds: Long get() = (tookMs + HALF_SECOND_MS) / SECOND_MS

    public companion object {
        private const val SECOND_MS = 1_000L
        private const val HALF_SECOND_MS = 500L
        private const val MAX_GOT = 200
        private val redactor = Redactor()
        private val URL = Regex("""[A-Za-z][A-Za-z0-9+.\-]*://\S*""")
        private val HOST_PORT = Regex("""[A-Za-z0-9_.\-\[\]:]*[A-Za-z0-9\]]:\d{1,5}\b""")
        private val IPV4 = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}\b""")
        private val DOMAIN = Regex("""\b(?:[A-Za-z0-9\-]+\.)+[A-Za-z]{2,}\b""")
        private val QUERY = Regex("""\?\S*""")
        private val SPACE = Regex("""\s+""")
        private const val ADDRESS = "<address>"

        /**
         * The event stream's end: [stalled] is the app's silence limit, anything else the server's doing. [cause] is
         * the refusal or read error ([causeOf]); none means the server closed the stream.
         */
        public fun stream(
            link: BackendKind,
            stalled: Boolean,
            tookMs: Long,
            cause: String?,
            atMs: Long,
        ): LinkEndReason {
            val got =
                when {
                    cause != null -> cause
                    stalled -> "no data in ${tookMs}ms"
                    else -> "stream closed"
                }
            val who = if (stalled) LinkEndWho.AppTimeout else LinkEndWho.Server
            return LinkEndReason(link, LinkAsk.Events, got, tookMs, who, atMs)
        }

        /** A stream try's refusal or read error, described ([describe]); null when it had neither. */
        public fun causeOf(failure: Failure?, error: Throwable?): String? =
            failure?.let { describe(it) } ?: error?.let { describe(it) }

        /** A failed read: a timeout of the app's own HTTP limits is the app's, any other failure the server's. */
        public fun failed(
            link: BackendKind,
            ask: LinkAsk,
            failure: Failure,
            tookMs: Long,
            atMs: Long,
        ): LinkEndReason {
            val who = if (failure is Failure.TimedOut) LinkEndWho.AppTimeout else LinkEndWho.Server
            return LinkEndReason(link, ask, describe(failure), tookMs, who, atMs)
        }

        /** A failure by shape: its kind, its status or why, and its already redacted details. */
        public fun describe(failure: Failure): String {
            val why =
                when (failure) {
                    is Failure.Server -> failure.status?.toString()
                    is Failure.Rejected -> failure.status?.toString()
                    is Failure.Network -> failure.why.name
                    is Failure.SignIn -> failure.why.name
                    is Failure.Busy -> failure.kind.name
                    is Failure.Refused -> failure.reason.name
                    else -> null
                }
            return listOfNotNull(failure::class.simpleName ?: "Failure", why, failure.details?.text).joinToString(" ")
        }

        /** An exception: its class and its message. */
        public fun describe(error: Throwable): String =
            listOfNotNull(error::class.simpleName ?: "Throwable", error.message).joinToString(": ")

        /** Redacted, then every address, URL, query and host name removed; one line, bounded. */
        public fun clean(text: String): String {
            var out = redactor.redact(text)
            out = URL.replace(out, ADDRESS)
            out = IPV4.replace(out, ADDRESS)
            out = HOST_PORT.replace(out, ADDRESS)
            out = DOMAIN.replace(out, ADDRESS)
            out = QUERY.replace(out, "")
            return SPACE.replace(out, " ").trim().take(MAX_GOT)
        }
    }
}

/** One connection's latest [LinkEndReason], kept for its Details fold. */
public class LinkEndNotes {
    private val latest = MutableStateFlow<LinkEndReason?>(null)

    public val last: StateFlow<LinkEndReason?> = latest.asStateFlow()

    /** Keeps [reason] and writes its one warn line. */
    public fun note(reason: LinkEndReason) {
        latest.value = reason
        LinkEndLog.write(reason)
    }
}

/**
 * The ONE writer of link-end lines: tag `net`, warn, through AppLog's redacting root (so also into the problem
 * report's ring). The line holds no address, URL, query, header or token ([LinkEndReason.line]).
 */
public object LinkEndLog {
    private val log = AppLog.tagged("net")

    public fun write(reason: LinkEndReason) {
        log.w { reason.line }
    }
}
