package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import io.github.eslamasabry.opencode_mobile.LinuxFastRetry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

/**
 * B-486: the steps behind "Try fast mode again" as the Help adapter runs them ([LinuxFastRetryRun]), over a phone
 * that answers what each test says. A test that passed is never answered as "could not test".
 */
class B486LinuxFastRetryRunTest {
    private val both = LinuxFastRetry.Running(openCodeCompatible = true, helperCompatible = true)

    /** The phone's answers, and the steps the run took in their order. */
    private class FakePhone(
        private val running: Outcome<LinuxFastRetry.Running?>,
        private val idle: Boolean = true,
        private val probe: Outcome<BuiltinLinux.FastModeRetry> = Outcome.Ok(BuiltinLinux.FastModeRetry.Fast),
        private val openCodeRestarts: Boolean = true,
        private val helperRestarts: Boolean = true,
    ) : LinuxFastRetryRun.Phone {
        val steps = mutableListOf<String>()
        val waiting = mutableListOf<LinuxFastRetry.Running>()

        override suspend fun running(): Outcome<LinuxFastRetry.Running?> = running.also { steps += "read" }

        override suspend fun idle(): Boolean = idle.also { steps += "idle" }

        override suspend fun probe(): Outcome<BuiltinLinux.FastModeRetry> = probe.also { steps += "probe" }

        override suspend fun restartOpenCode(): Boolean = openCodeRestarts.also { steps += "restartOpenCode" }

        override suspend fun restartHelper(): Boolean = helperRestarts.also { steps += "restartHelper" }

        override suspend fun restartWaits(left: LinuxFastRetry.Running) {
            steps += "waits"
            waiting += left
        }
    }

    private suspend fun end(phone: FakePhone): LinuxFastRetryRun.End? =
        (LinuxFastRetryRun(phone).run() as? Outcome.Ok)?.value

    @Test
    fun `B-LINUX-486 a passed test whose helper restart is refused ends waiting and never as not tested`() = runTest {
        val phone = FakePhone(Outcome.Ok(both), helperRestarts = false)

        assertEquals(LinuxFastRetryRun.End.Waiting, end(phone))
        assertEquals(listOf("read", "idle", "probe", "restartOpenCode", "restartHelper", "waits"), phone.steps)
        assertEquals(
            listOf(LinuxFastRetry.Running(openCodeCompatible = false, helperCompatible = true)),
            phone.waiting,
            "only the helper still runs in compatible mode",
        )
    }

    @Test
    fun `B-LINUX-486 a passed test whose OpenCode restart had to wait ends waiting and names OpenCode`() = runTest {
        // Work began between the decision and the restart: OpenCode is left alone, the helper still starts again.
        val phone = FakePhone(Outcome.Ok(both), openCodeRestarts = false)

        assertEquals(LinuxFastRetryRun.End.Waiting, end(phone))
        assertEquals(
            listOf(LinuxFastRetry.Running(openCodeCompatible = true, helperCompatible = false)),
            phone.waiting,
        )
    }

    @Test
    fun `B-LINUX-486 a busy phone is refused before anything is touched`() = runTest {
        val phone = FakePhone(Outcome.Ok(both), idle = false)

        assertEquals(LinuxFastRetryRun.End.Busy, end(phone))
        assertEquals(listOf("read", "idle"), phone.steps, "no test, no restart, nothing told to the phone")
    }

    @Test
    fun `B-LINUX-486 a passed test with everything restarted ends Fast and leaves nothing waiting`() = runTest {
        val phone = FakePhone(Outcome.Ok(both))

        assertEquals(LinuxFastRetryRun.End.Fast, end(phone))
        assertEquals(listOf("read", "idle", "probe", "restartOpenCode", "restartHelper"), phone.steps)
    }

    @Test
    fun `B-LINUX-486 with nothing in compatible mode a passed test restarts nothing`() = runTest {
        val phone = FakePhone(Outcome.Ok(LinuxFastRetry.NOTHING), idle = false)

        assertEquals(LinuxFastRetryRun.End.Fast, end(phone))
        assertEquals(listOf("read", "idle", "probe"), phone.steps)
    }

    @Test
    fun `B-LINUX-486 a test that fast mode fails keeps compatible mode and restarts nothing`() = runTest {
        val phone = FakePhone(Outcome.Ok(both), probe = Outcome.Ok(BuiltinLinux.FastModeRetry.Compatible))

        assertEquals(LinuxFastRetryRun.End.Compatible, end(phone))
        assertEquals(listOf("read", "idle", "probe"), phone.steps)
    }

    @Test
    fun `B-LINUX-486 no Linux or a test that could not run is not tested and a failed read is a failure`() = runTest {
        assertEquals(LinuxFastRetryRun.End.NotTested, end(FakePhone(Outcome.Ok(null))))
        val noAnswer = FakePhone(Outcome.Ok(both), probe = Outcome.Ok(BuiltinLinux.FastModeRetry.Failed))
        assertEquals(LinuxFastRetryRun.End.NotTested, end(noAnswer))
        assertEquals(listOf("read", "idle", "probe"), noAnswer.steps)

        val unreadable = FakePhone(Outcome.Failed(Failure.Runtime(RuntimeProblem.Generic)))
        assertEquals(null, end(unreadable))
        assertEquals(listOf("read"), unreadable.steps)
    }
}
