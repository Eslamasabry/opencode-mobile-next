package io.github.eslamasabry.oc.engine.requests

import io.github.eslamasabry.oc.core.common.ConnectionCoroutineScope
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.failed
import io.github.eslamasabry.oc.core.common.ids.FormId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.model.PendingQuestion
import io.github.eslamasabry.oc.core.model.FormSpec as WireForm
import io.github.eslamasabry.oc.core.testing.FakeServerGateway
import io.github.eslamasabry.oc.core.testing.TestClock
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.engine.requests.forms.wireForm
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * ASKS-02: a chat opened before the server advertises forms must show its waiting form as soon as the capability
 * arrives, without another event, a resume or the 1 min reread; the real [ConnectionRequests] over a scripted
 * gateway whose pinned folder ([LateForms.pinned]) does not hold the chat's own forms ([LateForms.elsewhere]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LateFormCapabilitiesTest {
    private val far = SessionId("ses_far")
    private val chatA = SessionId("ses_a")
    private val chatB = SessionId("ses_b")

    /** Records every form read; [failReads] fails them; [gate] holds the next global read open. */
    private class LateForms(val base: FakeServerGateway = FakeServerGateway()) : ServerGateway by base {
        var pinned: List<WireForm> = emptyList()
        var elsewhere: List<WireForm> = emptyList()
        var questions: List<PendingQuestion> = emptyList()
        var failReads = false
        var gate: CompletableDeferred<Unit>? = null
        val reads = mutableListOf<String>()

        override suspend fun pendingForms(): Outcome<ImmutableList<WireForm>> {
            reads += "pending"
            gate?.also { gate = null }?.await()
            return if (failReads) Failure.TimedOut().failed() else pinned.toImmutableList().ok()
        }

        override suspend fun sessionForms(session: SessionId): Outcome<ImmutableList<WireForm>> {
            reads += "session ${session.raw}"
            if (failReads) return Failure.TimedOut().failed()
            return (pinned + elsewhere).filter { it.sessionId == session }.toImmutableList().ok()
        }

        override suspend fun pendingQuestions(): Outcome<ImmutableList<PendingQuestion>> =
            questions.toImmutableList().ok()

        fun forms(on: Boolean) = base.capabilities.update { it.copy(forms = on) }
    }

    private class Connection(val requests: ConnectionRequests, val job: Job)

    private fun lateForms(formsOn: Boolean = false) =
        LateForms().apply { base.capabilities.value = ServerCapabilities(forms = formsOn) }

    private fun TestScope.connect(gateway: LateForms): Connection {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val job = Job(backgroundScope.coroutineContext[Job])
        val scope = ConnectionCoroutineScope(job + dispatcher)
        val requests = ConnectionRequests(gateway, scope, TestDispatchers(dispatcher), TestClock())
        runCurrent()
        return Connection(requests, job)
    }

    private fun ConnectionRequests.formIds(session: SessionId): List<String> =
        forms.inSession(session).map { it.id.raw }

    @Test
    fun `B-PROTO-044 a watched form outside the pinned folder appears when forms support arrives late`() = runTest {
        val gateway =
            lateForms().apply {
                pinned = listOf(wireForm(id = "frm_pinned", session = "ses_pinned"))
                elsewhere = listOf(wireForm(id = "frm_late", session = far.raw))
            }
        val requests = connect(gateway).requests
        requests.watchingFormSession(far, open = true)
        runCurrent()
        assertEquals(emptyList(), gateway.reads, "nothing is read while the server has no forms")

        gateway.forms(on = true)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(listOf("frm_late"), requests.formIds(far), "the open chat's form, long before the 1 min reread")
        assertEquals(listOf("frm_pinned", "frm_late"), requests.forms.pending.value.map { it.id.raw })
    }

    @Test
    fun `B-PROTO-044 a late enable reads once and unrelated capability changes read nothing more`() = runTest {
        val gateway = lateForms().apply { elsewhere = listOf(wireForm(id = "frm_late", session = far.raw)) }
        val requests = connect(gateway).requests
        requests.watchingFormSession(far, open = true)
        runCurrent()

        gateway.forms(on = true)
        runCurrent()
        assertEquals(listOf("pending", "session ses_far"), gateway.reads)

        gateway.base.capabilities.update { it.copy(serverAutomations = true) }
        runCurrent()
        gateway.base.capabilities.update { it.copy(genUi = true) }
        runCurrent()
        gateway.forms(on = true)
        runCurrent()
        assertEquals(listOf("pending", "session ses_far"), gateway.reads, "an unchanged forms flag reads nothing")
        assertEquals(listOf("frm_late"), requests.formIds(far))
    }

    @Test
    fun `B-PROTO-044 forms on from the start are read once, not again by a capability change`() = runTest {
        val gateway = lateForms(formsOn = true).apply { pinned = listOf(wireForm(id = "frm_1", session = chatA.raw)) }
        val requests = connect(gateway).requests
        assertEquals(listOf("pending"), gateway.reads, "the initial true reads once")

        gateway.base.capabilities.update { it.copy(serverAutomations = true) }
        runCurrent()
        requests.watchingFormSession(chatA, open = true)
        runCurrent()
        assertEquals(listOf("pending", "session ses_a"), gateway.reads)
        assertEquals(listOf("frm_1"), requests.formIds(chatA))
    }

    @Test
    fun `B-PROTO-044 a late enable reads only open chats, keeps each chat's own forms and settled forms gone`() =
        runTest {
            val gateway =
                lateForms().apply {
                    elsewhere =
                        listOf(
                            wireForm(id = "frm_a", session = chatA.raw),
                            wireForm(id = "frm_gone", session = chatA.raw),
                            wireForm(id = "frm_b", session = chatB.raw),
                        )
                }
            val requests = connect(gateway).requests
            requests.watchingFormSession(chatA, open = true)
            requests.watchingFormSession(chatB, open = true)
            requests.watchingFormSession(chatB, open = false)
            runCurrent()
            gateway.base.events.emit(GatewayEvent.FormSettled(chatA, FormId("frm_gone"), answered = true))
            runCurrent()

            gateway.forms(on = true)
            runCurrent()
            assertEquals(listOf("pending", "session ses_a"), gateway.reads, "a closed chat is not read")
            assertEquals(listOf("frm_a"), requests.formIds(chatA), "a settled form the server still lists stays gone")
            assertEquals(emptyList(), requests.formIds(chatB))
        }

    @Test
    fun `B-PROTO-044 a failed read keeps the visible forms and turning forms off and on again recovers`() = runTest {
        val gateway =
            lateForms(formsOn = true).apply { elsewhere = listOf(wireForm(id = "frm_a", session = chatA.raw)) }
        val requests = connect(gateway).requests
        requests.watchingFormSession(chatA, open = true)
        runCurrent()
        assertEquals(listOf("frm_a"), requests.formIds(chatA))

        gateway.forms(on = false)
        runCurrent()
        gateway.failReads = true
        gateway.elsewhere =
            listOf(wireForm(id = "frm_a", session = chatA.raw), wireForm(id = "frm_a2", session = chatA.raw))
        gateway.forms(on = true)
        runCurrent()
        assertEquals(listOf("frm_a"), requests.formIds(chatA), "a failed read changes nothing")

        gateway.forms(on = false)
        runCurrent()
        gateway.failReads = false
        gateway.forms(on = true)
        runCurrent()
        assertEquals(listOf("frm_a", "frm_a2"), requests.formIds(chatA))
    }

    @Test
    fun `B-PROTO-044 a closed connection reads nothing when forms arrive late`() = runTest {
        val gateway = lateForms().apply { elsewhere = listOf(wireForm(id = "frm_a", session = chatA.raw)) }
        val connection = connect(gateway)
        connection.requests.watchingFormSession(chatA, open = true)
        runCurrent()
        connection.job.cancel()
        runCurrent()

        gateway.forms(on = true)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(emptyList(), gateway.reads)
    }

    @Test
    fun `B-PROTO-044 events still arrive while a late enable read waits on the server`() = runTest {
        val gateway = lateForms().apply { gate = CompletableDeferred() }
        val requests = connect(gateway).requests
        gateway.forms(on = true)
        runCurrent()
        assertEquals(listOf("pending"), gateway.reads, "the late enable read is on the wire")

        gateway.base.events.emit(GatewayEvent.FormCreated(wireForm(id = "frm_live", session = chatA.raw)))
        runCurrent()
        assertEquals(listOf("frm_live"), requests.forms.pending.value.map { it.id.raw }, "the collector is not held")
    }

    @Test
    fun `B-PROTO-044 legacy questions and the Connected reread stay intact when forms arrive late`() = runTest {
        val gateway =
            lateForms().apply {
                questions = listOf(question("q1", session = chatA))
                elsewhere = listOf(wireForm(id = "frm_a", session = chatA.raw))
            }
        val requests = connect(gateway).requests
        requests.watchingSession(chatA, open = true)
        requests.watchingFormSession(chatA, open = true)
        runCurrent()
        assertEquals(listOf("q1"), requests.engine.pending.value.map { it.id.raw })

        gateway.forms(on = true)
        runCurrent()
        assertEquals(listOf("frm_a"), requests.formIds(chatA))
        assertEquals(listOf("q1"), requests.engine.pending.value.map { it.id.raw })

        gateway.reads.clear()
        gateway.base.events.emit(GatewayEvent.Connected)
        runCurrent()
        assertEquals(listOf("pending", "session ses_a"), gateway.reads, "Connected still rereads")
        assertTrue(requests.engine.pending.value.any { it.id.raw == "q1" })
    }
}
