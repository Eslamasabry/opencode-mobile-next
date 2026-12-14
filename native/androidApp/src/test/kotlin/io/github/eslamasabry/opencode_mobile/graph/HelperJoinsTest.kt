package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.SignInWhy
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Issue 147. Owner's phone (build 10045): the home's chip read "Starting Claude Code…" for minutes while no agent
 * helper ran and nothing started it. Galaxy S22 (build 10046, right after an update): the first try failed at once
 * because nothing listened yet, "isn't answering · Try again" showed within 4 s, and nothing started the helper until
 * the tap. A start loop reads "starting" for its first 90 s whatever the tries answer, names the failure only after
 * that (or at once when waiting cannot fix it), and keeps trying with a pause.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HelperJoinsTest {
    private val helper = ProfileId("phone-agents")
    private val noAnswer = Failure.Runtime(RuntimeProblem.ServerStartUnavailable)

    private fun TestScope.joins(): HelperJoins = HelperJoins(backgroundScope, now = { testScheduler.currentTime })

    @Test
    fun `I147-AGY-12 after an app start a first try that fails at once is followed by another start by itself`() =
        runTest {
            // The saved source, the app just started (or was updated): nothing listens yet, then the helper answers.
            val joins = joins()
            var tries = 0
            val failures = mutableListOf<Failure>()
            joins.ensure(helper, HelperStartRules::keepTrying, { failures += it }) {
                tries++
                if (tries == 1) noAnswer else null
            }
            runCurrent()
            assertEquals(1, tries)
            assertEquals(setOf(helper), joins.starting.value, "still starting: no failure words")
            assertEquals(emptyList(), failures)
            advanceTimeBy(HelperJoins.QUICK_RETRY_MS + 1)
            runCurrent()
            assertEquals(2, tries, "a start followed by itself, no tap")
            assertEquals(emptySet(), joins.starting.value)
            assertFalse(joins.running(helper))
            assertEquals(emptyList(), failures)
        }

    @Test
    fun `I147-AGY-12b failures are named only after the 90 s window, then it keeps trying with a pause`() = runTest {
        val joins = joins()
        var tries = 0
        val failures = mutableListOf<Failure>()
        joins.ensure(helper, HelperStartRules::keepTrying, { failures += it }) {
            tries++
            noAnswer
        }
        runCurrent()
        advanceTimeBy(HelperJoins.LIMIT_MS - 1_000)
        runCurrent()
        assertEquals(setOf(helper), joins.starting.value)
        assertEquals(emptyList(), failures)
        advanceTimeBy(HelperJoins.QUICK_RETRY_MS + 1_000)
        runCurrent()
        assertEquals(emptySet(), joins.starting.value)
        assertEquals(1, failures.size, "named after the window")
        val before = tries
        advanceTimeBy(HelperJoins.pauseAfter(1) + 1)
        runCurrent()
        assertTrue(tries > before, "still trying after the window")
        assertTrue(joins.running(helper))
    }

    @Test
    fun `I147-AGY-12c a failure waiting cannot fix is named at once and ends the loop`() = runTest {
        val joins = joins()
        val failures = mutableListOf<Failure>()
        joins.ensure(helper, HelperStartRules::keepTrying, { failures += it }) {
            Failure.Runtime(RuntimeProblem.HelperUpdateRequired)
        }
        runCurrent()
        assertEquals(1, failures.size)
        assertEquals(emptySet(), joins.starting.value)
        assertFalse(joins.running(helper))
    }

    @Test
    fun `I147-AGY-5 a try that never returns stops reading Starting at the limit, names a failure, and is not piled on`() =
        runTest {
            val joins = joins()
            var tries = 0
            val failures = mutableListOf<Failure>()
            joins.ensure(helper, HelperStartRules::keepTrying, { failures += it }) {
                tries++
                awaitCancellation()
            }
            runCurrent()
            assertEquals(setOf(helper), joins.starting.value)
            advanceTimeBy(HelperJoins.LIMIT_MS + 1)
            runCurrent()
            assertEquals(emptySet(), joins.starting.value)
            assertEquals(1, failures.size)
            advanceTimeBy(10 * HelperJoins.LIMIT_MS)
            runCurrent()
            assertEquals(1, tries, "the stuck try is waited for, never piled on")
            assertFalse(joins.ensure(helper, HelperStartRules::keepTrying, {}) { null }, "one loop per source")
        }

    @Test
    fun `I147-AGY-12d a person's refresh wakes a loop that pauses between tries`() = runTest {
        val joins = joins()
        var tries = 0
        joins.ensure(helper, HelperStartRules::keepTrying, {}) {
            tries++
            noAnswer
        }
        advanceTimeBy(HelperJoins.LIMIT_MS + HelperJoins.QUICK_RETRY_MS)
        runCurrent()
        val before = tries
        joins.wake(helper)
        runCurrent()
        assertEquals(before + 1, tries)
    }

    @Test
    fun `I147-HA-1 a loop that spent its window in the background starts anew when the app comes to the front`() =
        runTest {
            // Owner's phone, build 10057: the update started the app in the background, where no helper start is
            // admitted. Every try of the first window was refused and the loop went into its long pause.
            val joins = joins()
            var front = false
            var frontTries = 0
            joins.ensure(helper, HelperStartRules::keepTrying, {}) {
                if (!front) noAnswer
                else {
                    // The first try right at the front is still early (the page is not resumed yet).
                    frontTries++
                    if (frontTries == 1) noAnswer else null
                }
            }
            advanceTimeBy(HelperJoins.LIMIT_MS + HelperJoins.QUICK_RETRY_MS + 1)
            runCurrent()
            assertEquals(emptySet(), joins.starting.value, "the window is spent")
            assertTrue(joins.running(helper))
            front = true
            joins.wake(helper)
            runCurrent()
            assertEquals(1, frontTries, "tried at once")
            assertEquals(setOf(helper), joins.starting.value, "a new window: reads starting again")
            advanceTimeBy(HelperJoins.QUICK_RETRY_MS + 1)
            runCurrent()
            assertEquals(2, frontTries, "tried again within the quick pace, not after the long pause")
            assertFalse(joins.running(helper), "started")
            assertEquals(emptySet(), joins.starting.value)
        }

    @Test
    fun `I147-HA-2 a wake that comes while a try runs is kept for the pause after it`() = runTest {
        val joins = joins()
        var tries = 0
        joins.ensure(helper, HelperStartRules::keepTrying, {}) {
            tries++
            kotlinx.coroutines.delay(10_000)
            noAnswer
        }
        // Past the window: the loop alternates long pauses and tries of 10 s.
        advanceTimeBy(HelperJoins.LIMIT_MS + 20_000)
        runCurrent()
        // Wait for a try to be running, then wake it (a conversation opened meanwhile).
        val before = tries
        while (tries == before) {
            advanceTimeBy(1_000)
            runCurrent()
        }
        val during = tries
        joins.wake(helper)
        advanceTimeBy(10_000 + HelperJoins.QUICK_RETRY_MS + 1)
        runCurrent()
        assertTrue(tries > during, "the next try came at the quick pace, not after the long pause")
        assertTrue(joins.starting.value.contains(helper) || !joins.running(helper))
    }

    @Test
    fun `I147-HA-3 a wake with no loop running changes nothing`() = runTest {
        val joins = joins()
        joins.wake(helper)
        var tries = 0
        joins.ensure(helper, HelperStartRules::keepTrying, {}) {
            tries++
            noAnswer
        }
        runCurrent()
        assertEquals(1, tries)
        advanceTimeBy(HelperJoins.QUICK_RETRY_MS - 1_000)
        runCurrent()
        assertEquals(1, tries, "an old wake does not cut the first pause")
    }

    @Test
    fun `I147-HA-4 started in the background by the restore receiver after an update, the helper starts once the app is in front`() =
        runTest {
            // The update's restore receiver starts the app in the background: Android's Linux refuses every helper
            // start there (BuiltinLinux.captureAgentHostStart). Minutes later the person opens the app.
            val joins = joins()
            val front = kotlinx.coroutines.flow.MutableStateFlow(false)
            var started = false
            val attempt: suspend () -> Failure? = {
                if (front.value) {
                    started = true
                    null
                } else noAnswer
            }
            val want: (ProfileId) -> Unit = { id ->
                if (joins.running(id)) joins.wake(id) else joins.ensure(id, HelperStartRules::keepTrying, {}, attempt)
            }
            backgroundScope.launch { joins.followFront(front, { listOf(helper) }, want) }
            want(helper) // the home's own start (keepHelperListed) at the background start
            advanceTimeBy(4 * 60_000L)
            runCurrent()
            assertFalse(started, "no start is admitted in the background")
            assertTrue(joins.running(helper), "the loop pauses between tries")
            front.value = true
            runCurrent()
            assertTrue(started, "the helper started as the app came to the front, no page visit")
            assertFalse(joins.running(helper))
        }

    @Test
    fun `AGENTS-09 no automatic loop after sign-in refusal across backoff and wake`() = runTest {
        val joins = joins()
        val refused = Failure.SignIn(SignInWhy.PasswordRejected)
        var tries = 0
        var credentialsValid = false
        val failures = mutableListOf<Failure>()
        val attempt: suspend () -> Failure? = {
            tries++
            if (credentialsValid) null else refused
        }

        assertTrue(joins.ensure(helper, HelperStartRules::keepTrying, { failures += it }, attempt))
        runCurrent()
        assertEquals(1, tries)
        assertEquals(listOf<Failure>(refused), failures, "one refusal reported at once")
        assertEquals(emptySet(), joins.starting.value)
        assertFalse(joins.running(helper))

        advanceTimeBy(HelperJoins.QUICK_RETRY_MS + HelperJoins.LIMIT_MS + HelperJoins.pauseAfter(1) + 1)
        runCurrent()
        joins.wake(helper)
        advanceTimeBy(HelperJoins.QUICK_RETRY_MS + 1)
        runCurrent()
        assertEquals(1, tries, "no automatic retry across backoff or foreground wake")
        assertEquals(1, failures.size)

        credentialsValid = true
        assertTrue(joins.ensure(helper, HelperStartRules::keepTrying, { failures += it }, attempt))
        runCurrent()
        assertEquals(2, tries, "explicit retry after credential correction reconnects")
        assertFalse(joins.running(helper))
        assertEquals(emptySet(), joins.starting.value)
        assertEquals(1, failures.size)
    }

    @Test
    fun `AGENTS-09 transient startup failures remain retryable through the helper loop`() = runTest {
        val joins = joins()
        val outcomes = ArrayDeque<Failure?>(listOf(Failure.Network(NetworkWhy.Refused), Failure.TimedOut(), null))
        var tries = 0
        val failures = mutableListOf<Failure>()
        joins.ensure(helper, HelperStartRules::keepTrying, { failures += it }) {
            tries++
            outcomes.removeFirst()
        }
        runCurrent()
        assertEquals(1, tries)
        assertEquals(setOf(helper), joins.starting.value)
        assertEquals(emptyList(), failures)

        advanceTimeBy(HelperJoins.QUICK_RETRY_MS + 1)
        runCurrent()
        assertEquals(2, tries)
        assertEquals(setOf(helper), joins.starting.value)

        advanceTimeBy(HelperJoins.QUICK_RETRY_MS + 1)
        runCurrent()
        assertEquals(3, tries)
        assertFalse(joins.running(helper))
        assertEquals(emptySet(), joins.starting.value)
        assertEquals(emptyList(), failures)
    }

    @Test
    fun `AGENTS-09 sign-in refusal leaves explicit retry, cancellation and unrelated profiles unaffected`() = runTest {
        val joins = joins()
        val other = ProfileId("other-helper")
        val cancelledProfile = ProfileId("cancelled-helper")
        val cancelledScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val cancelledJoins = HelperJoins(cancelledScope, now = { testScheduler.currentTime })
        var helperTries = 0
        var otherTries = 0
        var cancelledTries = 0
        var helperFixed = false

        val helperAttempt: suspend () -> Failure? = {
            helperTries++
            if (helperFixed) null else Failure.SignIn(SignInWhy.PasswordRejected)
        }

        joins.ensure(helper, HelperStartRules::keepTrying, {}, helperAttempt)
        joins.ensure(other, HelperStartRules::keepTrying, {}) {
            otherTries++
            if (otherTries == 1) noAnswer else null
        }
        cancelledJoins.ensure(cancelledProfile, HelperStartRules::keepTrying, {}) {
            cancelledTries++
            noAnswer
        }
        runCurrent()
        assertFalse(joins.running(helper))
        assertTrue(joins.running(other))
        assertTrue(cancelledJoins.running(cancelledProfile))

        cancelledScope.cancel()
        advanceTimeBy(HelperJoins.QUICK_RETRY_MS + 1)
        runCurrent()
        assertEquals(1, helperTries)
        assertEquals(2, otherTries, "unrelated profile keeps retrying and connects")
        assertFalse(joins.running(other))
        assertEquals(1, cancelledTries, "cancelled loop stops retrying")
        assertFalse(cancelledJoins.running(cancelledProfile))
        assertEquals(emptySet(), cancelledJoins.starting.value)

        helperFixed = true
        assertTrue(joins.ensure(helper, HelperStartRules::keepTrying, {}, helperAttempt))
        runCurrent()
        assertEquals(2, helperTries, "explicit retry succeeds after correction")
    }
}
