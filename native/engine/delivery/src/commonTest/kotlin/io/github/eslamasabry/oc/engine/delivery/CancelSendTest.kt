package io.github.eslamasabry.oc.engine.delivery

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ok
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Cancel on one sending bubble. A message still waiting is called off: nothing leaves the phone and its words come
 * back. One already on its way cannot be unsent: Cancel stops waiting for it, it says it may still arrive, and the
 * request is never cancelled, so a late answer is still honoured once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CancelSendTest {
    /** A send held before the wire (its transport has not come back). */
    private fun waiting(w: World, gate: CompletableDeferred<Unit>): PromptDelivery {
        w.link.transport = {
            gate.await()
            Unit.ok()
        }
        return w.delivery()
    }

    @Test
    fun `B-STATE-CANCEL-1 a waiting send is called off, its words come back and nothing is sent`() = runTest {
        val w = World(Disk(), this)
        val gate = CompletableDeferred<Unit>()
        val d = waiting(w, gate)
        val id = (d.send(req("never mind")) as Outcome.Ok).value
        runCurrent()
        assertEquals(SendPhase.Waiting, d.pending.value.single().phase)
        w.clock.advance(PromptDelivery.STOP_IGNORE_AFTER_SEND)

        assertEquals(Outcome.Ok(CancelResult.CalledOff), d.cancelSend(id))
        gate.complete(Unit)
        runCurrent()

        assertTrue(d.pending.value.isEmpty(), "the bubble is gone")
        assertTrue(w.queue.entries().isEmpty(), "its marker is removed: nothing left the phone")
        val back = assertIs<SendOutcome.PutBack>(d.outcomes.value.single())
        assertEquals("never mind", back.text)
        assertEquals(id, back.localId)
        assertTrue(w.link.attempts.isEmpty(), "the link got no prompt")
        assertTrue(w.link.stops.isEmpty(), "Cancel is not Stop: the turn is not interrupted")
    }

    @Test
    fun `B-STATE-CANCEL-2 a send on the wire stops being waited for, is never cancelled, a late accept settles it`() =
        runTest {
            val w = World(Disk(), this)
            val answer = CompletableDeferred<Unit>()
            val onWire = CompletableDeferred<Unit>()
            w.link.answer = {
                onWire.complete(Unit)
                answer.await()
                FakeLink.Answer.Confirmed
            }
            val d = w.delivery()
            val id = (d.send(req("hello")) as Outcome.Ok).value
            onWire.await()
            w.clock.advance(PromptDelivery.STOP_IGNORE_AFTER_SEND)

            assertEquals(Outcome.Ok(CancelResult.StoppedWaiting), d.cancelSend(id))
            runCurrent()
            assertTrue(d.pending.value.none { it.localId == id }, "no longer shown as sending")
            val unconfirmed = assertIs<SendOutcome.Unconfirmed>(d.outcomes.value.single())
            assertEquals(id, unconfirmed.localId)
            assertTrue(w.queue.entries().single().dispatched, "the marker stays while it may arrive")

            answer.complete(Unit)
            runCurrent()
            assertTrue(w.queue.entries().isEmpty(), "a late accept removes the marker")
            assertTrue(d.pending.value.isEmpty(), "and the bubble")
            assertEquals(1, w.link.attempts.size, "one prompt, never cancelled and never sent again")
            assertEquals(1, w.link.delivered.size)
            assertTrue(w.link.stops.isEmpty(), "Cancel is not Stop")
        }

    @Test
    fun `B-STATE-CANCEL-3 a send on the wire that fails after Cancel says unconfirmed once`() = runTest {
        val w = World(Disk(), this)
        val answer = CompletableDeferred<Unit>()
        val onWire = CompletableDeferred<Unit>()
        w.link.answer = {
            onWire.complete(Unit)
            answer.await()
            FakeLink.Answer.DeliveredThenFailed(Failure.Network(NetworkWhy.Offline))
        }
        val d = w.delivery()
        val id = (d.send(req("hello")) as Outcome.Ok).value
        onWire.await()
        assertEquals(Outcome.Ok(CancelResult.StoppedWaiting), d.cancelSend(id))
        answer.complete(Unit)
        runCurrent()

        assertEquals(1, d.outcomes.value.count { it is SendOutcome.Unconfirmed }, "exactly one outcome")
        assertTrue(d.outcomes.value.none { it is SendOutcome.PutBack }, "it may have arrived: never put back")
        assertTrue(d.pending.value.isEmpty())
        assertTrue(w.queue.entries().single().dispatched, "kept for Check again, never resent")
        assertEquals(1, w.link.attempts.size)
    }

    @Test
    fun `B-STATE-CANCEL-4 Cancel works inside the guard that ignores Stop right after a send`() = runTest {
        val w = World(Disk(), this)
        val gate = CompletableDeferred<Unit>()
        val d = waiting(w, gate)
        val id = (d.send(req("oops")) as Outcome.Ok).value
        runCurrent()

        assertEquals(Outcome.Ok(StopAnswer.Ignored), d.stopTurn(REF), "Stop ignores this tap")
        assertEquals(Outcome.Ok(CancelResult.CalledOff), d.cancelSend(id), "Cancel does not")
        gate.complete(Unit)
        runCurrent()
        assertTrue(d.pending.value.isEmpty())
        assertEquals("oops", assertIs<SendOutcome.PutBack>(d.outcomes.value.single()).text)
        assertTrue(w.link.attempts.isEmpty())
    }

    @Test
    fun `B-STATE-CANCEL-5 Cancel on an unknown send finds nothing`() = runTest {
        val w = World(Disk(), this)
        assertEquals(Outcome.Ok(CancelResult.NotFound), w.delivery().cancelSend(LocalSendId("local-unknown")))
    }
}
