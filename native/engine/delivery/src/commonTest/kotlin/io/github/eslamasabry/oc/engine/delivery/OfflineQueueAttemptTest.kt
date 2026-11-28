package io.github.eslamasabry.oc.engine.delivery

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.delivery.queue.AttemptOutcome
import io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueueStore
import io.github.eslamasabry.oc.engine.delivery.queue.QueueErrors
import io.github.eslamasabry.oc.engine.delivery.queue.QueueMoveBlock
import io.github.eslamasabry.oc.engine.delivery.queue.QueueRead
import io.github.eslamasabry.oc.engine.delivery.queue.QueuedPrompt
import io.github.eslamasabry.oc.core.model.OutgoingPrompt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * B-500: the chat's own send of a waiting entry (a server without the offline queue). The attempt record is on disk
 * before anything can leave, holds every fence, and ends for that one entry only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineQueueAttemptTest {
    /** What a restart would load from the saved queue. */
    private fun saved(w: World): List<QueuedPrompt> =
        assertIs<QueueRead.Readable>(OfflineQueueStore(w.kv, w.lanes.app).load()).entries

    @Test
    fun `B-500 attempt record is on disk before the wire and holds every fence`() = runTest {
        val w = World(Disk(), this)
        w.queue.queuePrompt(prompt("a", "held offline"))

        val marked = assertIs<Outcome.Ok<QueuedPrompt>>(w.queue.beginAttempt("a", REF, again = false))

        assertEquals("held offline", marked.value.text, "what was saved is what is marked")
        assertEquals(NOW_MS, marked.value.dispatchedAt, "the marker carries the real time")
        assertEquals(saved(w).single(), marked.value, "the record is on disk before anything leaves")
        assertTrue(w.link.attempts.isEmpty(), "beginning an attempt sends nothing")
        assertTrue(w.queue.sending("a"), "from now on the entry is on the wire for every fence")
        assertEquals(setOf("a"), w.queue.state.value.sending)
        assertEquals(Outcome.Ok(false), w.queue.remove("a"), "an entry on the wire cannot be removed")
        assertEquals(QueueMoveBlock.Uncertain, w.queue.moveBlock(marked.value, Redactor()))
        assertEquals(Outcome.Ok(null), w.queue.beginAttempt("a", REF, again = false), "never twice")
    }

    @Test
    fun `B-500 process death before the dispatch and after it never sends the entry again`() = runTest {
        val w = World(Disk(), this)
        w.queue.queuePrompt(prompt("a", "held offline"))
        w.queue.beginAttempt("a", REF, again = false)

        // Death between the record and the dispatch: the marker is what a restart finds.
        val beforeDispatch = w.restart()
        beforeDispatch.queue.flush()
        runCurrent()
        assertTrue(w.link.attempts.isEmpty(), "a marked entry is never flushed, in a later process or this one")
        assertTrue(saved(beforeDispatch).single().dispatched, "the marker survives the restart")

        // The person's Send again: a new marker replaces the old one in one write, then the chat sends it.
        val again = assertIs<Outcome.Ok<QueuedPrompt>>(beforeDispatch.queue.beginAttempt("a", REF, again = true))
        assertTrue(again.value.dispatched, "the entry is never left unmarked between the two attempts")

        // Death with the request on the wire, before any answer: the marker stays.
        w.link.answer = { FakeLink.Answer.LostResponse }
        w.link.prompt(S1, OutgoingPrompt("held offline")) { true }
        val afterDispatch = beforeDispatch.restart()
        afterDispatch.queue.flush()
        runCurrent()
        assertEquals(1, w.link.delivered.size, "it arrived once and is never sent again by itself")
        assertTrue(saved(afterDispatch).single().dispatched, "the marker waits for the person")

        assertEquals(Outcome.Ok(true), afterDispatch.queue.resend("a"), "only the person's answer sends it again")
        runCurrent()
        assertEquals(2, w.link.delivered.size)
    }

    @Test
    fun `B-500 NotSent clears the marker and keeps the entry, Unconfirmed keeps both`() = runTest {
        val w = World(Disk(), this)
        w.queue.queuePrompt(prompt("a", "refused by the server"))
        w.queue.queuePrompt(prompt("b", "maybe arrived"))
        w.queue.beginAttempt("a", REF, again = false)
        w.queue.beginAttempt("b", REF, again = false)

        assertEquals(Outcome.Ok(true), w.queue.endAttempt("a", AttemptOutcome.NotSent, "Rejected:400"))
        assertEquals(Outcome.Ok(true), w.queue.endAttempt("b", AttemptOutcome.Unconfirmed, "Network"))

        val a = saved(w).first { it.id == "a" }
        val b = saved(w).first { it.id == "b" }
        assertFalse(a.dispatched, "a send that certainly did not leave is not marked")
        assertEquals("Rejected:400", a.error, "it keeps the server's reason")
        assertEquals(Failure.Rejected(status = 400), QueueErrors.failureOf(a.error), "a screen can show that reason")
        assertTrue(b.dispatched, "a send that may have arrived stays marked")
        assertEquals("Network", b.error)
        assertFalse(w.queue.sending("a"), "the attempt ended")
        assertFalse(w.queue.sending("b"))

        w.queue.flush()
        runCurrent()
        assertEquals(listOf("refused by the server"), w.link.deliveredTexts(), "only the unmarked entry flushes")
        assertEquals(
            setOf("a"),
            w.queue.state.value.accepted,
            "a flush names the entry it saw the server take, whatever its count",
        )
        assertNull(QueueErrors.failureOf("Refused"))
        assertNull(QueueErrors.failureOf(null))
    }

    @Test
    fun `B-500 Accepted removes exactly that entry, and a refused removal never lets it resend`() = runTest {
        val w = World(Disk(), this)
        w.queue.queuePrompt(prompt("a", "taken"))
        w.queue.queuePrompt(prompt("b", "also taken"))
        w.queue.beginAttempt("a", REF, again = false)

        assertEquals(Outcome.Ok(true), w.queue.endAttempt("a", AttemptOutcome.Accepted))
        assertEquals(listOf("also taken"), saved(w).map { it.text }, "only the accepted entry leaves")
        assertEquals(setOf("a"), w.queue.state.value.accepted, "the queue remembers which entry the server took")

        w.queue.beginAttempt("b", REF, again = false)
        w.disk.refuseQueueWrites()
        assertEquals(Outcome.Ok(false), w.queue.endAttempt("b", AttemptOutcome.Accepted))
        w.disk.allowAll()
        assertTrue(saved(w).single().dispatched, "the server took it but the removal was refused: the marker stays")
        assertEquals(Outcome.Ok(false), w.queue.resend("b"), "a resend would be a certain duplicate")
        w.queue.flush()
        runCurrent()
        assertTrue(w.link.attempts.isEmpty(), "a marked entry never flushes")
    }

    @Test
    fun `B-500 a refused attempt record or a closing profile sends nothing`() = runTest {
        val w = World(Disk(), this)
        w.queue.queuePrompt(prompt("a", "held offline"))

        w.disk.refuseQueueWrites()
        val refused = assertIs<Outcome.Failed>(w.queue.beginAttempt("a", REF, again = false))
        assertEquals(Failure.StorageRefused(), refused.failure)
        assertFalse(w.queue.sending("a"), "nothing is on the wire")
        assertFalse(saved(w).single().dispatched, "nothing was recorded, so nothing is marked")

        w.disk.allowAll()
        w.queue.closeProfile(P1)
        val closing = assertIs<Outcome.Failed>(w.queue.beginAttempt("a", REF, again = false))
        assertEquals(Failure.Refused(RefusalReason.ProfileClosing), closing.failure)
    }

    @Test
    fun `B-500 only the conversation's own entry is attempted or removed`() = runTest {
        val w = World(Disk(), this)
        w.queue.queuePrompt(prompt("a", "moved keeps its id"))
        val elsewhere = ConversationRef(P1, S2)

        assertEquals(Outcome.Ok(null), w.queue.beginAttempt("a", elsewhere, again = false))
        assertEquals(Outcome.Ok(false), w.queue.remove("a", elsewhere), "another conversation cannot remove it")
        assertEquals(1, saved(w).size)
        assertFalse(saved(w).single().dispatched)

        assertEquals(Outcome.Ok(true), w.queue.remove("a", REF))
        assertTrue(saved(w).isEmpty())
    }
}
