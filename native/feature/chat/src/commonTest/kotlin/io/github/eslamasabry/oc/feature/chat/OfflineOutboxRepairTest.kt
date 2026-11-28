package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.MessageId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionRevert
import io.github.eslamasabry.oc.core.model.SessionTime
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueueStore
import io.github.eslamasabry.oc.feature.chat.world.PendingState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
/**
 * B-500, the lead's ruling for #1378: a saved message is sent only behind a durable attempt record, is never
 * replayed, is matched by its conversation, and says what it waits for.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class OfflineOutboxRepairTest : OfflineOutboxScenario() {
    @Test
    fun `B-500 non-queue backend unconfirmed send stays saved across restart and Send again sends it once`() =
        runTest {
            val stores = Stores()
            val f = Fixture(this, stores = stores, offlineQueueCapable = false)
            f.openOnline()
            f.goOffline()
            assertIs<Outcome.Ok<Unit>>(f.world.replaceAttachments(listOf(image("trace.png"))))
            f.world.draftChanged("Survive uncertain wire drop")
            assertIs<Outcome.Ok<Unit>>(f.world.send("Survive uncertain wire drop"))
            runCurrent()

            f.gateway.onPrompt = { _, _ -> Outcome.Failed(Failure.Network(NetworkWhy.Offline)) }
            f.reconnect()
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(1, f.gateway.promptAttempts.size, "initial flush must try once")
            assertEquals(
                PendingState.Unconfirmed,
                f.world.pending.value.single().state,
                "uncertain post-wire drop must stay unconfirmed instead of auto-replaying",
            )
            assertEquals(1, saved(f).size, "an unconfirmed send keeps its saved copy: it may have arrived")
            assertNotNull(saved(f).single().dispatchedAt, "the kept copy carries its attempt marker")

            // The process dies; nothing of this app instance runs again.
            f.worlds.release(f.world)
            f.registry.close(profile.id)
            runCurrent()
            val reopened = Fixture(this, stores = stores, offlineQueueCapable = false)
            reopened.openOnline()
            advanceTimeBy(1_000)
            runCurrent()
            assertTrue(
                reopened.gateway.promptAttempts.isEmpty(),
                "nothing is sent again by itself after a restart",
            )
            val restored = reopened.world.pending.value.single()
            assertEquals(PendingState.Unconfirmed, restored.state, "restored as delivery unconfirmed")
            assertEquals("Survive uncertain wire drop", restored.text)
            assertEquals(listOf("trace.png"), restored.files.map { it.name }, "its files come back with it")
            assertEquals(false, restored.reviewable, "without the server queue the bubble offers Send again itself")

            assertIs<Outcome.Ok<Unit>>(reopened.world.retrySend(restored.localId))
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(
                listOf("Survive uncertain wire drop"),
                reopened.base.sentPrompts.map { it.second.text },
                "Send again sends the saved message exactly once",
            )
            assertEquals(listOf("trace.png"), reopened.base.sentPrompts.single().second.attachments.map { it.filename })
            reopened.echoUser("u-again", "Survive uncertain wire drop")
            assertTrue(reopened.world.pending.value.isEmpty(), "the bubble settles once the server shows it")
            assertTrue(saved(reopened).isEmpty(), "the saved copy leaves only after the server took it")

            reopened.worlds.release(reopened.world)
            reopened.registry.close(profile.id)
            runCurrent()
            val third = Fixture(this, stores = stores, offlineQueueCapable = false)
            third.openOnline()
            advanceTimeBy(1_000)
            runCurrent()
            assertTrue(third.gateway.promptAttempts.isEmpty(), "nothing is left to send after another restart")
            assertTrue(third.world.pending.value.isEmpty(), "no bubble comes back after another restart")
        }

    @Test
    fun `B-500 non-queue backend death after dispatch restores unconfirmed message and never replays`() = runTest {
        val stores = Stores()
        val first = Fixture(this, stores = stores, offlineQueueCapable = false)
        first.openOnline()
        first.goOffline()
        assertIs<Outcome.Ok<Unit>>(first.world.replaceAttachments(listOf(image("trace.png"))))
        first.world.draftChanged("Arrived, maybe")
        assertIs<Outcome.Ok<Unit>>(first.world.send("Arrived, maybe"))
        runCurrent()

        val onTheWire = CompletableDeferred<Unit>()
        val neverAnswered = CompletableDeferred<Unit>()
        first.gateway.onPrompt = { _, _ ->
            onTheWire.complete(Unit)
            neverAnswered.await()
            null
        }
        first.reconnect()
        runCurrent()
        onTheWire.await()
        assertNotNull(
            saved(first).single().dispatchedAt,
            "the attempt must be on disk before anything can leave the device",
        )

        // The process dies with the request on the wire.
        first.worlds.release(first.world)
        first.registry.close(profile.id)
        runCurrent()
        val fresh = Fixture(this, stores = stores, offlineQueueCapable = false)
        fresh.openOnline()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(
            fresh.gateway.promptAttempts.isEmpty(),
            "a message that may have arrived is never sent again by itself",
        )
        val restored = fresh.world.pending.value.single()
        assertEquals(PendingState.Unconfirmed, restored.state, "restored as delivery unconfirmed")
        assertEquals("Arrived, maybe", restored.text)
        assertEquals(listOf("trace.png"), restored.files.map { it.name })
        assertEquals(false, restored.reviewable, "without the server queue the bubble offers Send again itself")
        assertNotNull(saved(fresh).single().dispatchedAt, "the marker stays until the person decides")
    }

    @Test
    fun `B-500 moved waiting entry leaves its old chat and cancel there keeps it`() = runTest {
        val f = Fixture(this, offlineQueueCapable = false)
        f.openOnline()
        f.goOffline()
        f.world.draftChanged("Moved to another conversation")
        assertIs<Outcome.Ok<Unit>>(f.world.send("Moved to another conversation"))
        runCurrent()
        val bubble = assertNotNull(f.world.pending.value.waitingBubble())
        val entryId = queueOf(f).entries().single { it.text == "Moved to another conversation" }.id
        val elsewhere = ConversationRef(ref.profileId, SessionId("s2"))
        assertEquals(
            Outcome.Ok(true),
            queueOf(f).move(entryId, ref, elsewhere, emptySet(), emptySet(), Redactor()),
        )
        runCurrent()

        assertTrue(
            f.world.pending.value.none { it.text == "Moved to another conversation" },
            "the old chat no longer shows a message that belongs to another conversation",
        )
        assertIs<Outcome.Ok<Unit>>(f.world.cancelWaitingSend(bubble.localId))
        runCurrent()
        val moved = saved(f).single()
        assertEquals(elsewhere, moved.ref, "Cancel in the old chat must not remove the moved message")
        assertFalse(moved.dispatched)

        f.reconnect()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(f.gateway.promptAttempts.isEmpty(), "nothing is sent into the old conversation on reconnect")
        assertEquals(listOf(moved), saved(f), "the moved message still waits for its own conversation")
    }

    @Test
    fun `B-500 entry removed elsewhere around another entry's flush is dropped, never stuck sending`() = runTest {
        val f = Fixture(this)
        f.openOnline()
        f.goOffline()
        f.world.draftChanged("Sent by the flush")
        assertIs<Outcome.Ok<Unit>>(f.world.send("Sent by the flush"))
        runCurrent()
        f.reconnect()
        advanceTimeBy(1_000)
        runCurrent()
        f.echoUser("u-flushed", "Sent by the flush")
        assertTrue(f.world.pending.value.isEmpty())
        assertEquals(1, queueOf(f).state.value.lastFlushedCount, "a flush of another entry has happened")

        f.goOffline()
        f.world.draftChanged("Removed elsewhere")
        assertIs<Outcome.Ok<Unit>>(f.world.send("Removed elsewhere"))
        runCurrent()
        assertNotNull(f.world.pending.value.waitingBubble())
        // The screen is closed; meanwhile the waiting-sends page removes the entry.
        f.worlds.release(f.world)
        val removed = queueOf(f).entries().single { it.text == "Removed elsewhere" }.id
        assertEquals(Outcome.Ok(true), queueOf(f).remove(removed))
        runCurrent()

        // Reopened: the chat learns of the removal together with the earlier flush's result.
        val reopened = f.worlds.open(ref)
        runCurrent()
        assertTrue(
            reopened.pending.value.none { it.text == "Removed elsewhere" },
            "an entry removed elsewhere must not turn into an endless Sending bubble",
        )
        assertTrue(reopened.pending.value.isEmpty(), "nothing of the removed entry is left to show")
    }

    @Test
    fun `B-500 held message waiting for an undo says so and goes once the undo is resolved`() = runTest {
        val f = Fixture(this, offlineQueueCapable = false)
        f.openOnline()
        f.goOffline()
        f.world.draftChanged("After the undo")
        assertIs<Outcome.Ok<Unit>>(f.world.send("After the undo"))
        runCurrent()

        // A staged undo waits for the person while the connection is back.
        f.base.sessionList =
            persistentListOf(
                Session(
                    ref.sessionId,
                    time = SessionTime(idleMs = 20),
                    stagedRevert = SessionRevert(MessageId("m-undo"), null, null, null),
                )
            )
        f.reconnect()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(f.gateway.promptAttempts.isEmpty(), "nothing is sent into a conversation whose undo waits")
        assertTrue(saved(f).none { it.dispatched }, "a send that certainly did not leave carries no marker")
        assertEquals(
            "WaitingForUndo",
            f.world.pending.value.single().state.name,
            "the bubble says what the message waits for, not that it waits for a connection",
        )

        // The undo is resolved and the conversation is opened again: the message goes by itself.
        f.base.sessionList = persistentListOf(Session(ref.sessionId, time = SessionTime(idleMs = 20)))
        assertIs<Outcome.Ok<Unit>>(f.world.reload())
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("After the undo"), f.base.sentPrompts.map { it.second.text })
        f.echoUser("u-after-undo", "After the undo")
        assertTrue(f.world.pending.value.isEmpty(), "the bubble settles once the server shows it")
    }

    @Test
    fun `B-500 online refusal keeps the message as not sent with its reason`() = runTest {
        val f = Fixture(this, offlineQueueCapable = false)
        f.openOnline()
        f.goOffline()
        f.world.draftChanged("Refused with a reason")
        assertIs<Outcome.Ok<Unit>>(f.world.send("Refused with a reason"))
        runCurrent()

        f.gateway.onPrompt = { _, _ -> Outcome.Failed(Failure.Rejected(status = 400)) }
        f.reconnect()
        advanceTimeBy(1_000)
        runCurrent()
        val failed = assertNotNull(f.world.pending.value.singleOrNull())
        assertEquals(PendingState.Failed, failed.state, "an online refusal is a failure with a way on, never a wait")
        assertIs<Failure.Rejected>(failed.failure, "the reason the server gave stays on the bubble")
        val kept = saved(f).single()
        assertEquals("Refused with a reason", kept.text, "the refused message stays saved")
        assertFalse(kept.dispatched, "it certainly did not leave: nothing is marked, so it can be sent again")
    }

    @Test
    fun `B-500 Send again from the waiting sends page sends the saved entry once`() = runTest {
        val f = Fixture(this, offlineQueueCapable = false)
        f.openOnline()
        f.goOffline()
        f.world.draftChanged("Decided after review")
        assertIs<Outcome.Ok<Unit>>(f.world.send("Decided after review"))
        runCurrent()
        f.gateway.onPrompt = { _, _ -> Outcome.Failed(Failure.Network(NetworkWhy.Offline)) }
        f.reconnect()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(PendingState.Unconfirmed, f.world.pending.value.single().state)
        val entryId = saved(f).single().id

        // The connection is fine again; only the person's word is needed.
        f.gateway.onPrompt = null
        assertEquals(Outcome.Ok(true), queueOf(f).resend(entryId))
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(
            listOf("Decided after review"),
            f.base.sentPrompts.map { it.second.text },
            "the page's Send again makes the chat send the saved entry exactly once",
        )
        assertEquals(2, f.gateway.promptAttempts.size, "the first try and the Send again, nothing more")
        f.echoUser("u-reviewed", "Decided after review")
        assertTrue(f.world.pending.value.isEmpty(), "the bubble settles once the server shows it")
        assertTrue(saved(f).isEmpty(), "the saved copy leaves only after the server took it")
    }

    @Test
    fun `B-500 held message is stamped with the real clock and a recorded attempt is never replayed`() = runTest {
        val stores = Stores()
        val f = Fixture(this, stores = stores, offlineQueueCapable = false)
        f.world
        runCurrent()
        f.world.draftChanged("Stamped when held")
        assertIs<Outcome.Ok<Unit>>(f.world.send("Stamped when held"))
        runCurrent()
        val held = saved(f).single()
        assertEquals(f.clock.now().toEpochMilliseconds(), held.createdAt, "a saved message carries the real time")

        // Only the attempt record exists (the process died right after it, before anything left).
        val marked = held.copy(dispatchedAt = f.clock.now().toEpochMilliseconds())
        assertTrue(OfflineQueueStore(f.kv, f.storage.lanes.app).save(listOf(marked)))
        f.worlds.release(f.world)
        runCurrent()
        val reopened = Fixture(this, stores = stores, offlineQueueCapable = false)
        reopened.openOnline()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(reopened.gateway.promptAttempts.isEmpty(), "a marked entry is never sent again by itself")
        val restored = reopened.world.pending.value.single()
        assertEquals(PendingState.Unconfirmed, restored.state, "it waits for the person's decision")
        assertEquals(listOf(reopened.clock.now().toEpochMilliseconds()), saved(reopened).map { it.dispatchedAt })
    }
}
