package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.BusyKind
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.SignInWhy
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * AGENTS-09: sign-in refusal stops automatic background helper retries while transient startup failures remain
 * retryable and existing not-installed / helper-update-required stops stay intact.
 */
class HelperStartRulesTest {
    @Test
    fun `AGENTS-09 sign-in refusals and setup blockers stop automatic retries`() {
        for (why in SignInWhy.entries) {
            assertFalse(
                HelperStartRules.keepTrying(Failure.SignIn(why)),
                "sign-in refusal ($why) must stop automatic retries",
            )
        }
        assertFalse(HelperStartRules.keepTrying(Failure.Runtime(RuntimeProblem.NotInstalled)))
        assertFalse(HelperStartRules.keepTrying(Failure.Runtime(RuntimeProblem.HelperUpdateRequired)))
    }

    @Test
    fun `AGENTS-09 transient startup failures remain retryable`() {
        val transient =
            listOf(
                Failure.Runtime(RuntimeProblem.ServerStartUnavailable),
                Failure.Runtime(RuntimeProblem.SlotBusy),
                Failure.Network(NetworkWhy.Refused),
                Failure.TimedOut(),
                Failure.Busy(BusyKind.Starting),
                Failure.Server(503),
            )
        for (failure in transient) {
            assertTrue(HelperStartRules.keepTrying(failure), "$failure should remain retryable")
        }
    }
}
