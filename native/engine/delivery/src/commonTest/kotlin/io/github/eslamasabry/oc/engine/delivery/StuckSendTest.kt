package io.github.eslamasabry.oc.engine.delivery

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.model.ModelSelection
import io.github.eslamasabry.oc.engine.delivery.receipts.DispatchScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Issue 174: a message never stays "Sending" for good. Whatever hangs (the server's answer, the transport, one server
 * of a flush), once a bounded time has passed the message is sent, not sent (its words back, Try again) or
 * unconfirmed (it may have arrived, Check again), and the server never holds it twice.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StuckSendTest {
    /** Far past every bound a send may wait (the HTTP read and the admission lookup are two minutes each). */
    private val longAfter = 10.minutes

    private fun PromptDelivery.sending(id: LocalSendId): Boolean =
        pending.value.any { it.localId == id && it.phase != SendPhase.Accepted }

    @Test
    fun `B-STATE-STUCK-1 a prompt whose answer never comes ends unconfirmed, sent once`() = runTest {
        val w = World(Disk(), this)
        w.link.answer = { awaitCancellation() }
        val d = w.delivery()
        val id = (d.send(req("hello")) as Outcome.Ok).value
        runCurrent()
        assertEquals(SendPhase.OnWire, d.pending.value.single().phase, "the request left and hangs")

        advanceTimeBy(longAfter)
        runCurrent()

        assertTrue(!d.sending(id), "never Sending for good")
        val unconfirmed = assertIs<SendOutcome.Unconfirmed>(d.outcomes.value.single())
        assertEquals(id, unconfirmed.localId)
        assertTrue(w.queue.entries().single().dispatched, "the marker stays for Check again, never resent")
        assertEquals(1, w.link.attempts.size, "one request for one message")
    }

    @Test
    fun `B-STATE-STUCK-2 a send whose transport never comes back ends not sent, its words back`() = runTest {
        val w = World(Disk(), this)
        w.link.transport = { awaitCancellation() }
        val d = w.delivery()
        val id = (d.send(req("hello")) as Outcome.Ok).value
        runCurrent()
        assertEquals(SendPhase.Waiting, d.pending.value.single().phase, "the bubble waits on the transport")

        advanceTimeBy(longAfter)
        runCurrent()

        assertTrue(!d.sending(id), "never Sending for good")
        val back = assertIs<SendOutcome.PutBack>(d.outcomes.value.single(), "nothing left: Try again")
        assertEquals("hello", back.text)
        assertTrue(w.queue.entries().isEmpty(), "nothing left the phone: no marker")
        assertTrue(w.link.attempts.isEmpty(), "no request went out")
    }

    @Test
    fun `B-STATE-STUCK-3 one server whose transport hangs never holds another server's waiting prompt`() = runTest {
        val w = World(Disk(), this)
        w.link.transport = { awaitCancellation() }
        val other = FakeLink(scope = DispatchScope(P2, "http://127.0.0.1:4098", null, null))
        w.queue.attach(P2, FakeConnection(other, P2))
        assertTrue(w.store.save(listOf(prompt("1", "for the first", P1), prompt("2", "for the second", P2))))

        backgroundScope.launch { w.queue.flush() }
        advanceTimeBy(longAfter)
        runCurrent()

        assertEquals(listOf("for the second"), other.deliveredTexts(), "the reachable server got its prompt once")
        assertTrue(w.link.attempts.isEmpty(), "nothing went to the hung server")
        assertTrue(w.queue.state.value.sending.isEmpty(), "nothing shows as sending")
    }

    @Test
    fun `B-STATE-STUCK-4 a waiting prompt whose answer never comes stops sending, kept for review, sent once`() =
        runTest {
            val w = World(Disk(), this)
            w.link.answer = { awaitCancellation() }
            assertTrue(w.store.save(listOf(prompt("1", "for the first", P1))))

            backgroundScope.launch { w.queue.flush() }
            runCurrent()
            assertEquals(setOf("1"), w.queue.state.value.sending, "the prompt is on its way")
            advanceTimeBy(longAfter)
            runCurrent()

            assertTrue(w.queue.state.value.sending.isEmpty(), "never Sending for good")
            assertTrue(w.queue.entries().single().dispatched, "kept for review: it may have arrived")
            w.link.answer = { FakeLink.Answer.Confirmed }
            backgroundScope.launch { w.queue.flush() }
            advanceTimeBy(longAfter)
            runCurrent()
            assertEquals(1, w.link.attempts.size, "never sent again on its own")
        }

    @Test
    fun `B-STATE-STUCK-6 a model choice the server never answers ends not sent, its words back`() = runTest {
        val w = World(Disk(), this)
        w.link.selectionAnswer = { awaitCancellation() }
        val d = w.delivery()
        val choice = ModelSelection(ModelRef("anthropic", "claude-sonnet-4-6"), "Think")
        val request = SendRequest(REF, "hello", model = choice, agent = "build", typedText = "hello")
        val id = (d.send(request) as Outcome.Ok).value
        runCurrent()
        assertEquals(1, w.link.selections.size, "the choice went to the server and hangs")
        assertEquals(SendPhase.Waiting, d.pending.value.single().phase, "the bubble waits on the choice")

        advanceTimeBy(longAfter)
        runCurrent()

        assertTrue(d.pending.value.none { it.localId == id }, "never Sending for good")
        val back = assertIs<SendOutcome.PutBack>(d.outcomes.value.single(), "nothing left: Try again")
        assertEquals("hello", back.text)
        assertTrue(w.queue.entries().isEmpty(), "nothing left the phone: no dispatch marker")
        assertTrue(w.link.attempts.isEmpty(), "no prompt went out")
    }
}
