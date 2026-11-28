package io.github.eslamasabry.oc.engine.delivery

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.data.kv.KeyValueStore
import io.github.eslamasabry.oc.core.data.kv.PrefEdit
import io.github.eslamasabry.oc.core.data.kv.PrefValue
import io.github.eslamasabry.oc.core.data.lane.DefaultWriterLanes
import io.github.eslamasabry.oc.core.data.lane.WriterLane
import io.github.eslamasabry.oc.core.testing.TestClock
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueue
import io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueueStore
import io.github.eslamasabry.oc.engine.delivery.queue.QueueRead
import io.github.eslamasabry.oc.engine.delivery.receipts.PendingCommandJournals
import io.github.eslamasabry.oc.engine.delivery.receipts.ProfileDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** B-500: the saved queue has one writer, however many queues share it (a server's own, the app's disconnected one). */
@OptIn(ExperimentalCoroutinesApi::class)
class QueueSingleWriterTest {
    /** A store whose first compare-and-commit waits: that writer is caught between its read and its write. */
    private class FirstWriteGated(private val real: KeyValueStore) : KeyValueStore by real {
        val writing = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        private var first = true

        override suspend fun compareAndCommit(
            lane: WriterLane,
            expected: Map<String, PrefValue?>,
            edit: PrefEdit.() -> Unit,
        ): Outcome<Boolean> {
            if (first) {
                first = false
                writing.complete(Unit)
                answer.await()
            }
            return real.compareAndCommit(lane, expected, edit)
        }
    }

    @Test
    fun `B-500 two queues over one saved queue never write between each other's read and write`() = runTest {
        val gated = FirstWriteGated(kv(Disk(), this))
        val lanes = DefaultWriterLanes()
        val dispatchers = TestDispatchers(StandardTestDispatcher(testScheduler))
        val journals = PendingCommandJournals(gated, lanes, ProfileDirectory { true })
        fun queue() =
            OfflineQueue(
                OfflineQueueStore(gated, lanes.app),
                journals,
                FakeConnection(null),
                Policy(),
                TestClock(Instant.fromEpochMilliseconds(NOW_MS)),
                backgroundScope,
                dispatchers,
            )
        // No connection is live: the app's own queue takes the message typed offline.
        val disconnected = queue()
        // A server's queue over the same saved queue.
        val server = queue()

        val typedOffline = async { disconnected.queuePrompt(prompt("typed-offline", "typed while offline")) }
        runCurrent()
        gated.writing.await()
        runCurrent()
        val queuedMeanwhile = async { server.queuePrompt(prompt("queued-meanwhile", "queued meanwhile", session = S2)) }
        runCurrent()
        gated.answer.complete(Unit)
        runCurrent()

        assertIs<Outcome.Ok<*>>(
            typedOffline.await(),
            "a write that began first must not be refused because another queue wrote meanwhile",
        )
        assertIs<Outcome.Ok<*>>(queuedMeanwhile.await())
        val saved = assertIs<QueueRead.Readable>(OfflineQueueStore(gated, lanes.app).load())
        assertEquals(
            setOf("typed while offline", "queued meanwhile"),
            saved.entries.map { it.text }.toSet(),
            "both messages stay saved",
        )
    }
}
