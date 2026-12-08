package io.github.eslamasabry.oc.engine.delivery

import io.github.eslamasabry.oc.core.common.AppLog
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.LogEntry
import io.github.eslamasabry.oc.core.common.LogSink
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.Severity
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.common.pace.Visibility
import io.github.eslamasabry.oc.core.domain.LinkEndNotes
import io.github.eslamasabry.oc.core.domain.LinkEndReason
import io.github.eslamasabry.oc.core.domain.LinkEndWho
import io.github.eslamasabry.oc.core.domain.RunRecoveryGateway
import io.github.eslamasabry.oc.core.domain.events.GatewayEnvelope
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.domain.events.GatewayEvents
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.SessionStatus
import io.github.eslamasabry.oc.core.model.StreamStatus
import io.github.eslamasabry.oc.core.model.UnknownNetworkStatus
import io.github.eslamasabry.oc.core.net.gate.NetworkGate
import io.github.eslamasabry.oc.core.net.stream.BackoffPolicy
import io.github.eslamasabry.oc.core.net.stream.EventStreamLoop
import io.github.eslamasabry.oc.core.net.stream.SseBody
import io.github.eslamasabry.oc.core.net.stream.SseConnectResult
import io.github.eslamasabry.oc.core.net.stream.SseConnector
import io.github.eslamasabry.oc.core.net.stream.StreamEnd
import io.github.eslamasabry.oc.core.net.stream.StreamInputs
import io.github.eslamasabry.oc.core.net.stream.StreamPlan
import io.github.eslamasabry.oc.core.security.HostClass
import io.github.eslamasabry.oc.core.security.RedactingWriter
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.analytics.health.AppLogRing
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Owner's phone, 2026-12-06 14:11-14:20: the chat link to the phone's helper opened and dropped every three seconds and
 * the app logged not one line, so nobody could read why. Each end of the link, and each failed or timed out check on
 * it, now writes ONE warn line, tag net, naming the link, the ask, what came back, how long it took and who ended it,
 * through the app's redacting log writer (and so into the problem report's ring); never an address or a secret.
 */
class LinkEndLogTest {
    private class Capture : LogSink {
        val entries = mutableListOf<LogEntry>()

        override fun write(entry: LogEntry) {
            entries += entry
        }

        val net: List<LogEntry> get() = entries.filter { it.tag == "net" }
    }

    /** The app's root writer as it is installed: redacting, then the [sinks]. */
    private fun install(vararg sinks: LogSink) =
        AppLog.install(RedactingWriter(Redactor(), sinks.toList()), Severity.Debug)

    private fun TestScope.clock(): Clock =
        object : Clock {
            override fun now(): Instant = Instant.fromEpochMilliseconds(testScheduler.currentTime)
        }

    /**
     * The OpenCode 2 event stream as its gateway runs it: the first try reads with [read], every later try waits for
     * ever (so only the first end is seen); its ends are noted on the connection's [notes].
     */
    private fun TestScope.stream(notes: LinkEndNotes, read: suspend () -> Int) {
        var tries = 0
        val connector = SseConnector { _, session ->
            tries++
            if (tries > 1) awaitCancellation()
            session(
                object : SseBody {
                    override suspend fun read(buffer: ByteArray): Int = read()
                }
            )
            SseConnectResult.Ended
        }
        val clock = clock()
        val onEnd = { end: StreamEnd ->
            val cause = LinkEndReason.causeOf(end.failure, end.error)
            val at = clock.now().toEpochMilliseconds()
            notes.note(LinkEndReason.stream(BackendKind.OpenCode2, end.stalled, end.tookMs, cause, at))
        }
        val loop =
            EventStreamLoop(
                connector,
                StreamPlan(BackoffPolicy(500, 16_000, true, null, stallTimeoutMs = 45_000), HostClass.Loopback),
                NetworkGate(UnknownNetworkStatus),
                clock,
                Random(7),
                StreamInputs(onEnd = onEnd),
            )
        backgroundScope.launch { loop.signals().collect { } }
        runCurrent()
    }

    private class Events : GatewayEvents {
        override val status = MutableStateFlow<StreamStatus>(StreamStatus.Connected)
        override val connects = MutableStateFlow(1)
        override val all = MutableSharedFlow<GatewayEnvelope>(extraBufferCapacity = 20)
        override val project = all

        override fun retryNow() = Unit

        suspend fun emit(e: GatewayEvent) {
            all.emit(GatewayEnvelope(e, null, 0))
        }
    }

    /** One connection's run checks: the status read answers [answer], after a minute when [hang]. */
    private class Recovery : RunRecoveryGateway {
        var answer: Outcome<ImmutableMap<SessionId, SessionStatus>> = Outcome.Ok(persistentMapOf())
        var hang = false
        var reconnects = 0
        private val notes = LinkEndNotes()

        override suspend fun reconcileRuns(sessions: Set<SessionId>): Outcome<ImmutableMap<SessionId, SessionStatus>> {
            if (hang) delay(60_000)
            return answer
        }

        override fun reconnectAfterRunCheck() {
            reconnects++
        }

        override val linkKind = BackendKind.OpenCode2
        override val lastLinkEnd = notes.last

        override fun noteLinkEnd(reason: LinkEndReason) = notes.note(reason)
    }

    /** A run starts, nothing arrives for a minute, and the quiet tier's status check runs. */
    private fun TestScope.runCheck(recovery: Recovery) {
        val events = Events()
        RunReconciler(
            recovery, events, MutableStateFlow(Visibility.Foreground), { testScheduler.currentTime }, backgroundScope,
            StandardTestDispatcher(testScheduler),
        )
        runCurrent()
        backgroundScope.launch { events.emit(GatewayEvent.RunStarted(SessionId("run"))) }
        runCurrent()
        advanceTimeBy(70_001)
        runCurrent()
    }

    private fun LogEntry.says(vararg parts: String): Boolean = parts.all { it in message }

    @Test
    fun `B-NET-001 a dropped link writes one warn line`() = runTest {
        val capture = Capture().also { install(it) }
        stream(LinkEndNotes()) { throw IllegalStateException("connection reset") }
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(1, capture.net.size, "one line for one drop: ${capture.net}")
        val line = capture.net.single()
        assertEquals(Severity.Warn, line.severity)
        assertTrue(
            line.says(
                "link=opencode2", "ask=events", "got=IllegalStateException", "connection reset", "took=", "who=server",
            ),
            line.message,
        )
    }

    @Test
    fun `B-NET-002 a silent link names the app's own time limit`() = runTest {
        val capture = Capture().also { install(it) }
        val notes = LinkEndNotes()
        stream(notes) { awaitCancellation() }
        advanceTimeBy(45_001)
        runCurrent()
        assertEquals(1, capture.net.size, "one line for one stall: ${capture.net}")
        val line = capture.net.single()
        assertTrue(line.says("ask=events", "took=45000ms", "who=app timeout"), line.message)
        assertEquals(LinkEndWho.AppTimeout, notes.last.value?.who, "the connection keeps the reason")
    }

    @Test
    fun `B-NET-003 a failed run check names the server, then the reconnect names the app`() = runTest {
        val capture = Capture().also { install(it) }
        val recovery = Recovery().apply { answer = Outcome.Failed(Failure.Server(503)) }
        runCheck(recovery)
        assertEquals(1, recovery.reconnects)
        assertEquals(2, capture.net.size, "the failed check and the reconnect: ${capture.net}")
        val (check, reconnect) = capture.net
        assertTrue(check.says("ask=status-check", "got=Server 503", "who=server"), check.message)
        assertTrue(reconnect.says("ask=status-check", "who=app decision"), reconnect.message)
        assertEquals(LinkEndWho.AppDecision, recovery.lastLinkEnd.value?.who, "the latest reason is the reconnect")
    }

    @Test
    fun `B-NET-004 a run check with no answer in 10 s names the app's timeout and the reconnect`() = runTest {
        val capture = Capture().also { install(it) }
        val recovery = Recovery().apply { hang = true }
        runCheck(recovery)
        assertEquals(1, recovery.reconnects)
        assertEquals(2, capture.net.size, "the timed out check and the reconnect: ${capture.net}")
        val (check, reconnect) = capture.net
        assertTrue(check.says("ask=status-check", "took=10000ms", "who=app timeout"), check.message)
        assertTrue(reconnect.says("took=10000ms", "who=app decision"), reconnect.message)
    }

    @Test
    fun `B-NET-005 no secret or full URL in a line`() = runTest {
        val capture = Capture().also { install(it) }
        stream(LinkEndNotes()) {
            throw IllegalStateException(
                "GET https://host:4096/x?token=abc123 failed; Authorization: Bearer abc123def456ghi789"
            )
        }
        runCurrent()
        val line = capture.net.single().message
        for (secret in listOf("host", "token", "abc123", "?", "4096"))
            assertTrue(secret !in line, "'$secret' in: $line")
        assertTrue("got=IllegalStateException" in line && "who=server" in line, line)
    }

    @Test
    fun `B-NET-006 the problem report ring carries the line`() = runTest {
        val ring = AppLogRing(clock = clock())
        install(
            object : LogSink {
                override fun write(entry: LogEntry) {
                    ring.add("${entry.severity.name.first()} ${entry.tag}: ${entry.message}")
                }
            }
        )
        stream(LinkEndNotes()) { -1 }
        runCurrent()
        val lines = ring.lines().filter { "W net: link ended" in it }
        assertEquals(1, lines.size, "the ring: ${ring.lines()}")
        assertTrue("got=stream closed" in lines.single() && "who=server" in lines.single(), lines.single())
    }
}
