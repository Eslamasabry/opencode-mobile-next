package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import io.github.eslamasabry.opencode_mobile.LinuxFastRetry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * B-486: proves the automatic fast-mode retry runner ([LinuxFastRetryRun]) tries fast mode when
 * Linux next restarts or when no agent is working, finishes deferred restarts without re-probing,
 * preserves active work, avoids looping after a fallback, and never surfaces a failure.
 */
class B486LinuxFastRetryRunTest {
    private val both = LinuxFastRetry.Running(openCodeCompatible = true, helperCompatible = true)
    private val compatBoth = LinuxFastRetryRun.State(compatMarker = true, running = both, fastWaiting = false)

    private class FakePhone(
        private val state: Outcome<LinuxFastRetryRun.State?>,
        private val idle: Boolean = true,
        private val probe: Outcome<BuiltinLinux.FastModeRetry> = Outcome.Ok(BuiltinLinux.FastModeRetry.Fast),
        private val openCodeRestarts: Boolean = true,
        private val helperRestarts: Boolean = true,
    ) : LinuxFastRetryRun.Phone {
        val steps = mutableListOf<String>()
        val waiting = mutableListOf<LinuxFastRetry.Running>()

        override suspend fun state(): Outcome<LinuxFastRetryRun.State?> = state.also { steps += "read" }

        override suspend fun idle(): Boolean = idle.also { steps += "idle" }

        override suspend fun probe(): Outcome<BuiltinLinux.FastModeRetry> = probe.also { steps += "probe" }

        override suspend fun restartOpenCode(): Boolean = openCodeRestarts.also { steps += "restartOpenCode" }

        override suspend fun restartHelper(): Boolean = helperRestarts.also { steps += "restartHelper" }

        override suspend fun restartWaits(left: LinuxFastRetry.Running) {
            steps += "waits"
            waiting += left
        }
    }

    @Test
    fun `B-LINUX-486 already fast exits immediately without checking idle or probing`() = runTest {
        val fast = LinuxFastRetryRun.State(compatMarker = false, running = LinuxFastRetry.NOTHING, fastWaiting = false)
        val phone = FakePhone(Outcome.Ok(fast))

        assertEquals(LinuxFastRetryRun.End.Fast, LinuxFastRetryRun(phone).tryAuto(alreadyTriedThisRun = false))
        assertEquals(listOf("read"), phone.steps)
    }

    @Test
    fun `B-LINUX-486 idle phone probes fast mode and restarts OpenCode and helper`() = runTest {
        val phone = FakePhone(Outcome.Ok(compatBoth), idle = true)

        assertEquals(LinuxFastRetryRun.End.Fast, LinuxFastRetryRun(phone).tryAuto(alreadyTriedThisRun = false))
        assertEquals(listOf("read", "idle", "probe", "read", "restartOpenCode", "restartHelper"), phone.steps)
    }

    @Test
    fun `B-LINUX-486 busy phone defers without probing or interrupting active work`() = runTest {
        val phone = FakePhone(Outcome.Ok(compatBoth), idle = false)

        assertEquals(LinuxFastRetryRun.End.Busy, LinuxFastRetryRun(phone).tryAuto(alreadyTriedThisRun = false))
        assertEquals(listOf("read", "idle"), phone.steps)
    }

    @Test
    fun `B-LINUX-486 fallback to compatible or probe error stays silent and restarts nothing`() = runTest {
        val compat = FakePhone(Outcome.Ok(compatBoth), probe = Outcome.Ok(BuiltinLinux.FastModeRetry.Compatible))
        assertEquals(LinuxFastRetryRun.End.Fallback, LinuxFastRetryRun(compat).tryAuto(alreadyTriedThisRun = false))
        assertEquals(listOf("read", "idle", "probe"), compat.steps)

        val failed = FakePhone(Outcome.Ok(compatBoth), probe = Outcome.Ok(BuiltinLinux.FastModeRetry.Failed))
        assertEquals(LinuxFastRetryRun.End.Fallback, LinuxFastRetryRun(failed).tryAuto(alreadyTriedThisRun = false))
        assertEquals(listOf("read", "idle", "probe"), failed.steps)

        val err = FakePhone(Outcome.Ok(compatBoth), probe = Outcome.Failed(Failure.Runtime(RuntimeProblem.Generic)))
        assertEquals(LinuxFastRetryRun.End.Fallback, LinuxFastRetryRun(err).tryAuto(alreadyTriedThisRun = false))
        assertEquals(listOf("read", "idle", "probe"), err.steps)
    }

    @Test
    fun `B-LINUX-486 already tried this run does not loop-probe while idle`() = runTest {
        val phone = FakePhone(Outcome.Ok(compatBoth), idle = true)

        assertEquals(LinuxFastRetryRun.End.Fallback, LinuxFastRetryRun(phone).tryAuto(alreadyTriedThisRun = true))
        assertEquals(listOf("read", "idle"), phone.steps)
    }

    @Test
    fun `B-LINUX-486 deferred restart records remaining process and later idle finishes without re-probing`() =
        runTest {
            val first = FakePhone(Outcome.Ok(compatBoth), helperRestarts = false)
            assertEquals(LinuxFastRetryRun.End.Waiting, LinuxFastRetryRun(first).tryAuto(alreadyTriedThisRun = false))
            assertEquals(
                listOf("read", "idle", "probe", "read", "restartOpenCode", "restartHelper", "waits"),
                first.steps,
            )
            assertEquals(
                listOf(LinuxFastRetry.Running(openCodeCompatible = false, helperCompatible = true)),
                first.waiting,
            )

            val waitingState =
                LinuxFastRetryRun.State(
                    compatMarker = false,
                    running = LinuxFastRetry.Running(openCodeCompatible = false, helperCompatible = true),
                    fastWaiting = true,
                )
            val later = FakePhone(Outcome.Ok(waitingState), idle = true)
            assertEquals(LinuxFastRetryRun.End.Fast, LinuxFastRetryRun(later).tryAuto(alreadyTriedThisRun = true))
            assertEquals(listOf("read", "idle", "restartHelper"), later.steps)
        }

    /**
     * State after the probe shows a helper that was not running when the plan was made. A refused
     * restart must wait; Fast would be a lie.
     */
    private class HelperStartedDuringProbe : LinuxFastRetryRun.Phone {
        val steps = mutableListOf<String>()
        val waiting = mutableListOf<LinuxFastRetry.Running>()
        private var reads = 0
        private val before =
            LinuxFastRetryRun.State(
                compatMarker = true,
                running = LinuxFastRetry.Running(openCodeCompatible = true, helperCompatible = false),
                fastWaiting = false,
            )
        private val after =
            LinuxFastRetryRun.State(
                compatMarker = false,
                running = LinuxFastRetry.Running(openCodeCompatible = false, helperCompatible = true),
                fastWaiting = true,
            )

        override suspend fun state(): Outcome<LinuxFastRetryRun.State?> {
            steps += "read"
            val next = if (reads == 0) before else after
            reads += 1
            return Outcome.Ok(next)
        }

        override suspend fun idle(): Boolean = true.also { steps += "idle" }

        override suspend fun probe(): Outcome<BuiltinLinux.FastModeRetry> =
            Outcome.Ok(BuiltinLinux.FastModeRetry.Fast).also { steps += "probe" }

        override suspend fun restartOpenCode(): Boolean = true.also { steps += "restartOpenCode" }

        override suspend fun restartHelper(): Boolean = false.also { steps += "restartHelper" }

        override suspend fun restartWaits(left: LinuxFastRetry.Running) {
            steps += "waits"
            waiting += left
        }
    }

    @Test
    fun `B-LINUX-486 a helper that starts during the probe is restarted or left waiting`() = runTest {
        val phone = HelperStartedDuringProbe()

        val end = LinuxFastRetryRun(phone).tryAuto(alreadyTriedThisRun = false)

        assertEquals(LinuxFastRetryRun.End.Waiting, end)
        assertTrue(end != LinuxFastRetryRun.End.Fast)
        assertTrue("restartHelper" in phone.steps)
        assertEquals(
            listOf(LinuxFastRetry.Running(openCodeCompatible = false, helperCompatible = true)),
            phone.waiting,
        )
    }

    @Test
    fun `B-LINUX-486 missing Linux or unreadable state is a silent skip`() = runTest {
        val noLinux = FakePhone(Outcome.Ok(null))
        assertEquals(LinuxFastRetryRun.End.Skipped, LinuxFastRetryRun(noLinux).tryAuto(alreadyTriedThisRun = false))
        assertEquals(listOf("read"), noLinux.steps)

        val unreadable = FakePhone(Outcome.Failed(Failure.Runtime(RuntimeProblem.Generic)))
        assertEquals(LinuxFastRetryRun.End.Skipped, LinuxFastRetryRun(unreadable).tryAuto(alreadyTriedThisRun = false))
        assertEquals(listOf("read"), unreadable.steps)
    }
}
