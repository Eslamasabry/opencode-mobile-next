package io.github.eslamasabry.oc.engine.delivery

import io.github.eslamasabry.oc.core.common.ConnectionCoroutineScope
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.data.lane.DefaultWriterLanes
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.testing.FakeServerGateway
import io.github.eslamasabry.oc.core.testing.TestClock
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.engine.delivery.receipts.ProfileDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * B-CHAT-989: the stream still says connected but the server cannot be reached, so the undo check before a send
 * fails without an answer. A plain prompt then waits in the offline queue and goes out once on the next reconnect;
 * a server's own error, a command and a server without the offline queue keep today's failure.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionDeliveryUnreachableTest {
    private val lanes = DefaultWriterLanes()

    private fun server(caps: ServerCapabilities = ServerCapabilities()): FakeServerGateway =
        FakeServerGateway(listOf(Session(S1))).apply { capabilities.value = caps }

    private fun delivery(test: TestScope, gateway: FakeServerGateway): ConnectionDelivery =
        ConnectionDelivery(
            gateway = gateway,
            profile =
                ServerProfile(
                    P1,
                    "server ${P1.raw}",
                    BackendKind.OpenCode2,
                    ServerOrigin("http", "10.0.2.2", 4098),
                    ProfileTrust(null, null),
                    managedOnPhone = false,
                    username = null,
                ),
            scope = ConnectionCoroutineScope(test.backgroundScope.coroutineContext),
            clock = TestClock(Instant.fromEpochMilliseconds(NOW_MS)),
            stores = setOf(DeliveryStorage(kv(Disk(), test), lanes, ProfileDirectory { true })),
            dispatchers = TestDispatchers(StandardTestDispatcher(test.testScheduler)),
        )

    /** A connected delivery whose next undo check fails with [unreached]; returns it after one queued send. */
    private suspend fun TestScope.queuedAfter(
        gateway: FakeServerGateway,
        unreached: Failure,
    ): Pair<ConnectionDelivery, String> {
        gateway.events.connect()
        val d = delivery(this, gateway)
        runCurrent()
        gateway.failNext = unreached
        val sent = d.send(REF, "hello")
        runCurrent()
        val id = assertIs<Outcome.Ok<LocalSendId>>(sent, "the send waits instead of failing").value.raw
        assertTrue("session ${S1.raw}" in gateway.calls, "the undo check was the call that failed")
        assertTrue(gateway.sentPrompts.isEmpty(), "nothing is sent now")
        val entry = d.queue!!.entries().single()
        assertEquals(id, entry.id)
        assertEquals("hello", entry.text)
        assertNull(entry.dispatchedAt, "an offline entry: never on the wire")
        val queued = d.engine!!.outcomes.value.filterIsInstance<SendOutcome.Queued>()
        assertEquals(listOf(id), queued.map { it.entryId })
        assertTrue(d.engine!!.pending.value.isEmpty(), "no sending bubble: the queue shows it")
        return d to id
    }

    @Test
    fun `B-CHAT-989 a send the server cannot be reached for waits and goes out once`() = runTest {
        val gateway = server()
        val (d, _) = queuedAfter(gateway, Failure.Network(NetworkWhy.Refused))

        gateway.events.connect()
        runCurrent()
        assertEquals(listOf("hello"), gateway.sentPrompts.map { it.second.text })

        d.sendWaiting()
        gateway.events.connect()
        runCurrent()
        assertEquals(1, gateway.sentPrompts.size, "never twice")
        assertTrue(d.queue!!.entries().isEmpty(), "the entry left the queue")
    }

    @Test
    fun `B-CHAT-989 a timed out undo check waits too`() = runTest {
        queuedAfter(server(), Failure.TimedOut())
    }

    @Test
    fun `B-CHAT-989 a server's error is not queued`() = runTest {
        val gateway = server()
        gateway.events.connect()
        val d = delivery(this, gateway)
        runCurrent()
        for (answer in listOf(Failure.Server(500), Failure.NotFound())) {
            gateway.failNext = answer
            assertEquals(Outcome.Failed(answer), d.send(REF, "hello"), "the server answered: $answer")
            runCurrent()
        }
        assertTrue(d.queue!!.entries().isEmpty(), "a server's answer is not queued")
        assertTrue(gateway.sentPrompts.isEmpty())
    }

    @Test
    fun `B-CHAT-989 a command the server cannot be reached for keeps its failure`() = runTest {
        val gateway = server()
        gateway.events.connect()
        val d = delivery(this, gateway)
        runCurrent()
        val unreached = Failure.Network(NetworkWhy.Refused)
        gateway.failNext = unreached
        assertEquals(Outcome.Failed(unreached), d.send(REF, "/compact"))
        runCurrent()
        assertTrue(d.queue!!.entries().isEmpty(), "a command never waits in the queue")
    }

    @Test
    fun `B-CHAT-989 a server without the offline queue keeps the failure`() = runTest {
        val gateway = server(ServerCapabilities(offlinePromptQueue = false))
        gateway.events.connect()
        val d = delivery(this, gateway)
        runCurrent()
        val unreached = Failure.Network(NetworkWhy.Refused)
        gateway.failNext = unreached
        assertEquals(Outcome.Failed(unreached), d.send(REF, "hello"))
        runCurrent()
        assertTrue(d.queue!!.entries().isEmpty(), "no queue on this server")
        assertTrue(gateway.sentPrompts.isEmpty())
    }
}
