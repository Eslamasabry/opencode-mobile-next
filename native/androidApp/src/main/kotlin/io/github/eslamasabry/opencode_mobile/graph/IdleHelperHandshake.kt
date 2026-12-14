package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.attempt
import io.github.eslamasabry.oc.protocol.paseo.PaseoException
import io.github.eslamasabry.oc.protocol.paseo.transport.PaseoTransport
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * AGENTS-08: the tail of an idle resume once the phone helper was stopped by the idle policy. The helper is started
 * once, asked for a real hello on the loopback socket, and only then is the idle receipt completed.
 *
 * While it is still starting it refuses the connection (nothing bound to its port yet) or answers the upgrade with a
 * 503; both are asked again on [HelperAnswerWait]'s pacing until [budgetMs] has passed on the monotonic [now], and a
 * slow attempt counts against that budget. A refused password, a protocol mismatch, cancellation or a lost owner or
 * generation ([stillCurrent]) stops at once. The helper is never started a second time.
 */
internal class IdleHelperHandshake(
    private val now: () -> Long,
    private val pause: suspend (Long) -> Unit,
    private val budgetMs: Long = HelperAnswerWait.BUDGET_MS,
    private val stepMs: Long = HelperAnswerWait.STEP_MS,
) {
    /** One handshake socket: [hello] throws when the helper does not answer; [close] runs for every opened socket. */
    interface Socket {
        suspend fun hello()

        suspend fun close()
    }

    /** The idle-stopped helper: [start] launches it (once); [open] makes a fresh socket for each attempt. */
    class Helper(val start: suspend () -> Outcome<Unit>, val open: () -> Socket)

    /**
     * Starts [helper] (none when only the server was stopped), waits for its hello, and completes the idle receipt
     * with [complete] only while [stillCurrent] holds (the same foreground, owner and generation).
     */
    suspend fun <T> resume(
        helper: Helper?,
        stillCurrent: suspend () -> Boolean,
        complete: suspend () -> Outcome<T>,
    ): Outcome<T> {
        val ready = if (helper == null) Outcome.Ok(Unit) else started(helper, stillCurrent)
        return when {
            ready is Outcome.Failed -> ready
            !stillCurrent() -> stale()
            else -> complete()
        }
    }

    private suspend fun started(helper: Helper, stillCurrent: suspend () -> Boolean): Outcome<Unit> =
        when (val started = helper.start()) {
            is Outcome.Failed -> started
            is Outcome.Ok -> answered(helper.open, stillCurrent)
        }

    /** Asks for a hello until one comes, a refusal that will not pass, a stale owner, or the end of the budget. */
    private suspend fun answered(open: () -> Socket, stillCurrent: suspend () -> Boolean): Outcome<Unit> {
        val start = now()
        var result: Outcome<Unit> = Outcome.Failed(Failure.TimedOut())
        do {
            val left = budgetMs - (now() - start)
            result =
                when {
                    !stillCurrent() -> stale()
                    left <= 0 -> result
                    else -> withTimeoutOrNull(left) { once(open) } ?: result
                }
            val rest = budgetMs - (now() - start)
            val again = result is Outcome.Failed && HelperAnswerWait.stillStarting(result.failure) && rest > 0
            if (again) pause(minOf(stepMs, rest))
        } while (again)
        return result
    }

    /** One socket, one hello; the socket is closed even when the caller was cancelled or the budget ran out. */
    private suspend fun once(open: () -> Socket): Outcome<Unit> {
        val socket = open()
        return try {
            // The daemon's own kind first: a generic runtime mapping would hide a refused password or protocol.
            attempt({ (it as? PaseoException)?.toFailure() ?: classifyRuntime(it) }) { socket.hello() }
        } finally {
            withContext(NonCancellable) { socket.close() }
        }
    }

    private fun stale(): Outcome.Failed = Outcome.Failed(Failure.Runtime(RuntimeProblem.RecoveryUnavailable))
}

/** A [PaseoTransport] as one handshake socket: its connect is the hello. */
internal class PaseoHelloSocket(private val transport: PaseoTransport) : IdleHelperHandshake.Socket {
    override suspend fun hello() {
        transport.connect()
    }

    override suspend fun close() {
        transport.close()
    }
}
