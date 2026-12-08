package io.github.eslamasabry.oc.engine.delivery

import io.github.eslamasabry.oc.core.common.ConnectionCoroutineScope
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.data.kv.KeyValueStore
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
import io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueueStore
import io.github.eslamasabry.oc.engine.delivery.queue.QueueRead
import io.github.eslamasabry.oc.engine.delivery.receipts.ProfileDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * B-500: the app keeps one offline queue over `oc.offlineQueue`, shared by every connection; each connection sends
 * only its own server's waiting prompts, once, and a closed connection sends nothing more.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedOfflineQueueTest {
    private val lanes = DefaultWriterLanes()

    private fun server(): FakeServerGateway =
        FakeServerGateway(listOf(Session(S1))).apply { capabilities.value = ServerCapabilities() }

    private fun delivery(
        test: TestScope,
        id: ProfileId,
        gateway: FakeServerGateway,
        storage: DeliveryStorage,
        job: Job = SupervisorJob(test.backgroundScope.coroutineContext[Job]),
    ): ConnectionDelivery =
        ConnectionDelivery(
            gateway = gateway,
            profile =
                ServerProfile(
                    id,
                    "server ${id.raw}",
                    BackendKind.OpenCode2,
                    ServerOrigin("http", "10.0.2.2", 4098),
                    ProfileTrust(null, null),
                    managedOnPhone = false,
                    username = null,
                ),
            scope = ConnectionCoroutineScope(test.backgroundScope.coroutineContext + job),
            clock = TestClock(Instant.fromEpochMilliseconds(NOW_MS)),
            stores = setOf(storage),
            dispatchers = TestDispatchers(StandardTestDispatcher(test.testScheduler)),
        )

    private fun storage(kv: KeyValueStore) = DeliveryStorage(kv, lanes, ProfileDirectory { true })

    @Test
    fun `B-CHAT-988 every connection shares the one queue and sends only its own server's prompts once`() =
        runTest {
            val kv = kv(Disk(), this)
            assertTrue(
                OfflineQueueStore(kv, lanes.app)
                    .save(listOf(prompt("q1", "for the first", P1), prompt("q2", "for the second", P2)))
            )
            val shared = storage(kv)
            val first = server()
            val second = server()
            val one = delivery(this, P1, first, shared)
            val two = delivery(this, P2, second, shared)
            assertSame(one.queue, two.queue, "one queue for the whole app")

            first.events.connect()
            runCurrent()
            assertEquals(listOf("for the first"), first.sentPrompts.map { it.second.text })
            assertTrue(second.sentPrompts.isEmpty(), "the second server's prompt waits for its own connection")

            second.events.connect()
            runCurrent()
            assertEquals(listOf("for the second"), second.sentPrompts.map { it.second.text })
            one.sendWaiting()
            two.sendWaiting()
            runCurrent()
            assertEquals(1, first.sentPrompts.size, "never twice")
            assertEquals(1, second.sentPrompts.size, "never twice")
            val left = assertIs<QueueRead.Readable>(OfflineQueueStore(kv, lanes.app).load())
            assertTrue(left.entries.isEmpty(), "both entries left the queue")
        }

    @Test
    fun `B-CHAT-988 a closed connection no longer sends for its server`() = runTest {
        val kv = kv(Disk(), this)
        val shared = storage(kv)
        val gateway = server()
        val job = SupervisorJob(backgroundScope.coroutineContext[Job])
        val gone = delivery(this, P1, gateway, shared, job)
        job.cancel()
        runCurrent()
        assertTrue(OfflineQueueStore(kv, lanes.app).save(listOf(prompt("q1", "after close", P1))))
        gateway.events.connect()
        gone.queue?.flush(P1)
        runCurrent()
        assertTrue(gateway.sentPrompts.isEmpty(), "the queue keeps the prompt for the server's next connection")
    }
}
