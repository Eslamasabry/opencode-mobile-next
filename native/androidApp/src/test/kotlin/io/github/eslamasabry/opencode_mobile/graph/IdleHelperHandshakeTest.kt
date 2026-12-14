package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.IncompatibleKind
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.SignInWhy
import io.github.eslamasabry.oc.protocol.paseo.PaseoException
import io.github.eslamasabry.oc.protocol.paseo.PaseoFailureKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

/**
 * AGENTS-08: after an idle stop the phone helper is started again and may refuse the loopback connection (nothing bound
 * to its port yet) or answer the websocket upgrade with a 503 (OkHttpPaseoSockets reads that as InvalidResponse) for
 * several seconds before its first hello. The clock is the test scheduler's, so slow attempts count against the wait.
 */
class IdleHelperHandshakeTest {
    /** A scripted helper: [answer] decides each hello by the virtual time it is asked at. */
    private class Scripted(private val scope: TestScope, private val answer: suspend (Long) -> Unit) {
        var starts = 0
        var opened = 0
        var closed = 0
        var hellos = 0
        var completes = 0
        var startResult: Outcome<Unit> = Outcome.Ok(Unit)

        val helper =
            IdleHelperHandshake.Helper(
                start = {
                    starts++
                    startResult
                },
                open = {
                    opened++
                    object : IdleHelperHandshake.Socket {
                        override suspend fun hello() {
                            hellos++
                            answer(scope.testScheduler.currentTime)
                        }

                        // As PaseoTransport.close, it hops onto a lane first: a cancelled caller must still close it.
                        override suspend fun close() {
                            yield()
                            closed++
                        }
                    }
                },
            )

        suspend fun resume(stillCurrent: suspend () -> Boolean = { true }): Outcome<String> =
            IdleHelperHandshake(now = { scope.testScheduler.currentTime }, pause = { delay(it) })
                .resume(helper, stillCurrent) {
                    completes++
                    Outcome.Ok("receipt completed")
                }
    }

    private fun refused(): Nothing = throw PaseoException(PaseoFailureKind.Disconnected)

    private fun startup503(): Nothing = throw PaseoException(PaseoFailureKind.InvalidResponse)

    @Test
    fun `B-LINUX-154 one launch survives refused connection and startup 503 before successful hello`() = runTest {
        val helper =
            Scripted(this) { at ->
                when {
                    at < 2_000 -> refused()
                    at < 11_200 -> {
                        delay(40)
                        startup503()
                    }
                    else -> Unit
                }
            }

        val result = helper.resume()

        assertEquals(Outcome.Ok("receipt completed"), result)
        assertEquals(1, helper.starts, "the helper is launched once, never restarted")
        assertEquals(1, helper.completes, "the idle receipt is completed exactly once")
        assertTrue(helper.hellos > 2, "the refused and the 503 answers were asked again")
        assertTrue(testScheduler.currentTime >= 11_200)
        assertTrue(testScheduler.currentTime < HelperAnswerWait.BUDGET_MS)
        assertEquals(helper.opened, helper.closed, "every handshake socket is closed")
    }

    @Test
    fun `B-LINUX-154 password refusal and protocol mismatch stop without retry and a deadline bounds the whole wait`() =
        runTest {
            val password = Scripted(this) { throw PaseoException(PaseoFailureKind.Authentication) }
            val refusal = assertIs<Outcome.Failed>(password.resume()).failure
            assertEquals(SignInWhy.PasswordRejected, assertIs<Failure.SignIn>(refusal).why)
            assertEquals(1, password.hellos, "a refused password is not asked again")
            assertEquals(0, password.completes)
            assertEquals(password.opened, password.closed)

            val protocol = Scripted(this) { throw PaseoException(PaseoFailureKind.IncompatibleProtocol) }
            val mismatch = assertIs<Outcome.Failed>(protocol.resume()).failure
            assertEquals(IncompatibleKind.ProtocolMismatch, assertIs<Failure.Incompatible>(mismatch).kind)
            assertEquals(1, protocol.hellos, "a protocol mismatch is not asked again")
            assertEquals(0, protocol.completes)
            assertTrue(testScheduler.currentTime < HelperAnswerWait.STEP_MS, "both stop at once")

            // Slow refusals: each attempt takes 9 s; the attempts together stay inside the budget.
            val slowFrom = testScheduler.currentTime
            val slow =
                Scripted(this) {
                    delay(9_000)
                    refused()
                }
            assertIs<Outcome.Failed>(slow.resume())
            assertTrue(slow.hellos > 1, "a refusal while starting is asked again")
            assertTrue(testScheduler.currentTime - slowFrom <= HelperAnswerWait.BUDGET_MS, "slow attempts count")
            assertEquals(0, slow.completes)
            assertEquals(slow.opened, slow.closed)

            // A hello that hangs for ten minutes is cut at the deadline, not waited out.
            val hungFrom = testScheduler.currentTime
            val hung = Scripted(this) { delay(600_000) }
            assertIs<Outcome.Failed>(hung.resume())
            assertTrue(testScheduler.currentTime - hungFrom <= HelperAnswerWait.BUDGET_MS, "the deadline bounds it")
            assertEquals(0, hung.completes, "a timed-out wait never completes the idle receipt")
            assertEquals(hung.opened, hung.closed)
        }

    @Test
    fun `B-LINUX-154 generation, identity, idle receipt and cleanup hold under cancellation and failure`() = runTest {
        // The idle generation moves on at 1 s while the helper still refuses: the wait ends stale, nothing completes.
        val movedFrom = testScheduler.currentTime
        val moved =
            Scripted(this) { at -> if (at - movedFrom < 3_000) refused() }
        val stale = assertIs<Outcome.Failed>(moved.resume { testScheduler.currentTime - movedFrom < 1_000 }).failure
        assertEquals(RuntimeProblem.RecoveryUnavailable, assertIs<Failure.Runtime>(stale).problem)
        assertTrue(testScheduler.currentTime - movedFrom < 1_000 + HelperAnswerWait.STEP_MS, "it stops promptly")
        assertEquals(0, moved.completes)
        assertEquals(moved.opened, moved.closed)

        // The owner changes during the hello: the receipt is not completed for someone else.
        var ownerChanged = false
        val switched = Scripted(this) { ownerChanged = true }
        assertIs<Outcome.Failed>(switched.resume { !ownerChanged })
        assertEquals(0, switched.completes)
        assertEquals(switched.opened, switched.closed)

        // The helper refuses to start: no socket is opened and nothing completes.
        val unstarted = Scripted(this) { error("never asked") }
        val unstartable = Failure.Runtime(RuntimeProblem.ServerStartUnavailable)
        unstarted.startResult = Outcome.Failed(unstartable)
        assertEquals(unstartable, assertIs<Outcome.Failed>(unstarted.resume()).failure)
        assertEquals(0, unstarted.opened)
        assertEquals(0, unstarted.completes)

        // Cancelled while a hello is pending: the cancellation propagates and the open socket is still closed.
        val pending = Scripted(this) { delay(600_000) }
        var finished: Outcome<String>? = null
        val job = launch { finished = pending.resume() }
        advanceTimeBy(3_000)
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertNull(finished, "a cancelled resume returns nothing")
        assertEquals(1, pending.starts)
        assertEquals(0, pending.completes)
        assertEquals(pending.opened, pending.closed, "the pending socket is closed on cancellation")
    }
}
