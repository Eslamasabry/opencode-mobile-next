package io.github.eslamasabry.opencode_mobile

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B-486: automatic fast-mode retry. The saved compat marker stays until normal mode answers.
 * A normal launch ignores that marker; every other launch still follows it. Nothing running
 * is not a probe.
 */
class B486LinuxSpeedRetryTest {
    private class FakeRunner(
        private val rootfs: File,
        private val onAttempt: (LinuxProotProbe.Mode) -> LinuxProotProbe.Attempt,
    ) : LinuxProotProbe.Runner {
        val modesTried = mutableListOf<LinuxProotProbe.Mode>()
        var clearCalls = 0
            private set

        override fun hasCompatMarker(): Boolean = NodeCompatState.prootCompat(rootfs)

        override fun writeCompatMarker() {
            NodeCompatState.writeProotCompat(rootfs)
        }

        override fun clearCompatMarker() {
            clearCalls += 1
            NodeCompatState.clearProotCompat(rootfs)
        }

        override fun runOnce(
            mode: LinuxProotProbe.Mode,
            timeoutMs: Long,
            killPid: (Int) -> Unit,
        ): LinuxProotProbe.Attempt {
            modesTried += mode
            return onAttempt(mode)
        }
    }

    private fun withRootfs(block: (File) -> Unit) {
        val rootfs = Files.createTempDirectory("b486-speed-rootfs").toFile()
        try {
            block(rootfs)
        } finally {
            rootfs.deleteRecursively()
        }
    }

    @Test
    fun `B-LINUX-486 retryFast clears compat marker and restores fast mode when normal answers`() =
        withRootfs { rootfs ->
            NodeCompatState.writeProotCompat(rootfs)
            assertTrue(NodeCompatState.prootCompat(rootfs))
            val runner =
                FakeRunner(rootfs) { mode ->
                    assertEquals(LinuxProotProbe.Mode.NORMAL, mode)
                    assertTrue("compat marker must stay set during the fast probe", NodeCompatState.prootCompat(rootfs))
                    LinuxProotProbe.Attempt.Answered
                }

            val result = LinuxProotProbe.retryFast(runner)

            assertTrue(result is LinuxProotProbe.Result.Ready)
            assertEquals(LinuxProotProbe.Mode.NORMAL, (result as LinuxProotProbe.Result.Ready).mode)
            assertEquals(listOf(LinuxProotProbe.Mode.NORMAL), runner.modesTried)
            assertFalse("compat marker must stay cleared after fast probe passes", NodeCompatState.prootCompat(rootfs))
            assertEquals("only the answered fast probe clears the marker", 1, runner.clearCalls)
        }

    @Test
    fun `B-LINUX-486 retryFast falls back and restores compat marker when normal hangs`() =
        withRootfs { rootfs ->
            NodeCompatState.writeProotCompat(rootfs)
            val runner = FakeRunner(rootfs) { mode ->
                if (mode == LinuxProotProbe.Mode.NORMAL) LinuxProotProbe.Attempt.Hung(991)
                else LinuxProotProbe.Attempt.Answered
            }

            val result = LinuxProotProbe.retryFast(runner)

            assertTrue(result is LinuxProotProbe.Result.Ready)
            val ready = result as LinuxProotProbe.Result.Ready
            assertEquals(LinuxProotProbe.Mode.COMPAT, ready.mode)
            assertTrue(ready.switchedToCompat)
            assertEquals(listOf(LinuxProotProbe.Mode.NORMAL, LinuxProotProbe.Mode.COMPAT), runner.modesTried)
            assertTrue("compat marker must be restored on fallback", NodeCompatState.prootCompat(rootfs))
        }

    @Test
    fun `B-LINUX-486 retryFast preserves prior compat marker when cancelled or failed`() =
        withRootfs { rootfs ->
            NodeCompatState.writeProotCompat(rootfs)
            val cancelled = FakeRunner(rootfs) { LinuxProotProbe.Attempt.Cancelled }
            assertEquals(LinuxProotProbe.Result.Cancelled, LinuxProotProbe.retryFast(cancelled))
            assertTrue("compat marker restored after cancel", NodeCompatState.prootCompat(rootfs))

            val failed = FakeRunner(rootfs) { LinuxProotProbe.Attempt.Exited(1) }
            assertTrue(LinuxProotProbe.retryFast(failed) is LinuxProotProbe.Result.Failed)
            assertTrue("compat marker restored after failure", NodeCompatState.prootCompat(rootfs))
        }

    @Test
    fun `B-LINUX-486 retryFast never clears a prior compat marker on hang exit cancel or failure`() =
        withRootfs { rootfs ->
            val attempts =
                listOf(
                    LinuxProotProbe.Attempt.Hung(991) to LinuxProotProbe.Attempt.Answered,
                    LinuxProotProbe.Attempt.Exited(1) to LinuxProotProbe.Attempt.Answered,
                    LinuxProotProbe.Attempt.Cancelled to LinuxProotProbe.Attempt.Answered,
                    LinuxProotProbe.Attempt.Exited(1) to LinuxProotProbe.Attempt.Hung(992),
                    LinuxProotProbe.Attempt.Exited(1) to LinuxProotProbe.Attempt.Cancelled,
                )
            for ((normal, compat) in attempts) {
                NodeCompatState.writeProotCompat(rootfs)
                val runner =
                    FakeRunner(rootfs) { mode ->
                        assertTrue("marker must stay set during $mode", NodeCompatState.prootCompat(rootfs))
                        if (mode == LinuxProotProbe.Mode.NORMAL) normal else compat
                    }

                LinuxProotProbe.retryFast(runner)

                assertTrue(
                    "prior compat marker must survive every unsuccessful probe",
                    NodeCompatState.prootCompat(rootfs),
                )
                assertEquals("an unsuccessful retry must never clear a prior marker", 0, runner.clearCalls)
            }
        }

    @Test
    fun `B-LINUX-486 isCompatibleFallback flags persisted marker or live ptrace mode`() {
        assertFalse(LinuxProotProbe.isCompatibleFallback(compatMarker = false, liveProotMode = "seccomp"))
        assertFalse(LinuxProotProbe.isCompatibleFallback(compatMarker = false, liveProotMode = "unknown"))
        assertFalse(LinuxProotProbe.isCompatibleFallback(compatMarker = false, liveProotMode = null))
        assertTrue(LinuxProotProbe.isCompatibleFallback(compatMarker = true, liveProotMode = "unknown"))
        assertTrue(LinuxProotProbe.isCompatibleFallback(compatMarker = false, liveProotMode = "ptrace"))
    }

    /** Looks up the new rule so the old code fails as a test, rather than failing test compilation. */
    private fun callPhoneIdle(serverRunning: Boolean, serverIdle: Boolean, agentBusy: Boolean): Boolean {
        val method =
            LinuxFastRetry::class.java.getDeclaredMethod(
                "phoneIdle",
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )
        return method.invoke(LinuxFastRetry, serverRunning, serverIdle, agentBusy) as Boolean
    }

    @Test
    fun `B-LINUX-486 active agent work keeps the phone busy even when OpenCode is stopped`() {
        assertFalse(callPhoneIdle(serverRunning = false, serverIdle = false, agentBusy = true))
        assertFalse(callPhoneIdle(serverRunning = true, serverIdle = true, agentBusy = true))
        assertFalse(callPhoneIdle(serverRunning = true, serverIdle = false, agentBusy = false))
        assertTrue(callPhoneIdle(serverRunning = true, serverIdle = true, agentBusy = false))
        assertTrue(callPhoneIdle(serverRunning = false, serverIdle = false, agentBusy = false))
    }

    private fun running(openCode: Boolean, helper: Boolean) =
        LinuxFastRetry.Running(openCodeCompatible = openCode, helperCompatible = helper)

    private fun plan(probe: Boolean, openCode: Boolean = false, helper: Boolean = false) =
        LinuxFastRetry.Plan(probe = probe, restartOpenCode = openCode, restartHelper = helper)

    @Test
    fun `B-LINUX-486 a busy phone refuses the retry while OpenCode or the helper runs in compatible mode`() {
        val refused = plan(probe = false)
        assertEquals(refused, LinuxFastRetry.plan(running(openCode = true, helper = false), idle = false))
        assertEquals(refused, LinuxFastRetry.plan(running(openCode = false, helper = true), idle = false))
        assertEquals(refused, LinuxFastRetry.plan(running(openCode = true, helper = true), idle = false))
    }

    @Test
    fun `B-LINUX-486 an idle phone tests fast mode and restarts everything that ran in compatible mode`() {
        assertEquals(
            plan(probe = true, openCode = true, helper = true),
            LinuxFastRetry.plan(running(openCode = true, helper = true), idle = true),
        )
        assertEquals(
            plan(probe = true, helper = true),
            LinuxFastRetry.plan(running(openCode = false, helper = true), idle = true),
        )
        assertEquals(
            plan(probe = true, openCode = true),
            LinuxFastRetry.plan(running(openCode = true, helper = false), idle = true),
        )
    }

    @Test
    fun `B-LINUX-486 with nothing running in compatible mode the retry tests and restarts nothing`() {
        val nothing = running(openCode = false, helper = false)
        assertEquals(plan(probe = true), LinuxFastRetry.plan(nothing, idle = true))
        assertEquals(plan(probe = true), LinuxFastRetry.plan(nothing, idle = false))
    }

    @Test
    fun `B-LINUX-486 the row reads Fast only when everything that ran compatible was restarted`() {
        val both = plan(probe = true, openCode = true, helper = true)
        assertTrue(LinuxFastRetry.fastReached(both, openCodeRestarted = true, helperRestarted = true))
        assertFalse(
            "a helper still in compatible mode is not Fast",
            LinuxFastRetry.fastReached(both, openCodeRestarted = true, helperRestarted = false),
        )
        assertFalse(
            "an OpenCode still in compatible mode is not Fast",
            LinuxFastRetry.fastReached(both, openCodeRestarted = false, helperRestarted = true),
        )
        assertTrue(LinuxFastRetry.fastReached(plan(probe = true), openCodeRestarted = false, helperRestarted = false))
        assertFalse(LinuxFastRetry.fastReached(plan(probe = false), openCodeRestarted = false, helperRestarted = false))
    }

    @Test
    fun `B-LINUX-486 what a passed test left running in compatible mode still counts after the mode is saved fast`() {
        // The test passed, so the saved mode is fast again, but a restart had to wait: what was left running is
        // still in compatible mode whatever the kernel says, and only while it runs.
        assertEquals(
            running(openCode = true, helper = true),
            LinuxFastRetry.running(
                compatMarker = false,
                liveProotMode = "unknown",
                openCodeRunning = true,
                helperRunning = true,
                left = running(openCode = true, helper = true),
            ),
        )
        assertEquals(
            running(openCode = false, helper = true),
            LinuxFastRetry.running(
                compatMarker = false,
                liveProotMode = "seccomp",
                openCodeRunning = true,
                helperRunning = true,
                left = running(openCode = false, helper = true),
            ),
        )
        assertEquals(
            running(openCode = false, helper = false),
            LinuxFastRetry.running(
                compatMarker = false,
                liveProotMode = null,
                openCodeRunning = false,
                helperRunning = false,
                left = running(openCode = true, helper = true),
            ),
        )
    }

    @Test
    fun `B-LINUX-486 what was started under the saved compatible mode counts as running compatible`() {
        // The kernel does not always say how OpenCode runs (no filter count before Linux 5.9): the saved mode decides.
        assertEquals(
            running(openCode = true, helper = true),
            LinuxFastRetry.running(
                compatMarker = true,
                liveProotMode = "unknown",
                openCodeRunning = true,
                helperRunning = true,
            ),
        )
        assertEquals(
            running(openCode = true, helper = false),
            LinuxFastRetry.running(
                compatMarker = false,
                liveProotMode = "ptrace",
                openCodeRunning = true,
                helperRunning = true,
            ),
        )
        assertEquals(
            running(openCode = false, helper = false),
            LinuxFastRetry.running(
                compatMarker = false,
                liveProotMode = "seccomp",
                openCodeRunning = true,
                helperRunning = true,
            ),
        )
        assertEquals(
            running(openCode = false, helper = false),
            LinuxFastRetry.running(
                compatMarker = true,
                liveProotMode = "ptrace",
                openCodeRunning = false,
                helperRunning = false,
            ),
        )
    }

    /** Looks up the launch rule so the old code fails as a test, rather than failing test compilation. */
    private fun callLaunchCompat(requested: Boolean, marker: Boolean, ignoreMarker: Boolean): Boolean {
        val method =
            SetupStepRetry::class.java.getDeclaredMethod(
                "launchCompat",
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )
        return method.invoke(SetupStepRetry, requested, marker, ignoreMarker) as Boolean
    }

    @Test
    fun `B-LINUX-486 a normal launch ignores the marker and every other launch follows it`() {
        assertFalse(
            "NORMAL with the marker set launches with no compat",
            callLaunchCompat(requested = false, marker = true, ignoreMarker = true),
        )
        assertTrue(
            "COMPAT launches compat",
            callLaunchCompat(requested = true, marker = false, ignoreMarker = false),
        )
        assertTrue(
            "COMPAT launches compat even when the marker is set",
            callLaunchCompat(requested = true, marker = true, ignoreMarker = false),
        )
        assertTrue(
            "a launch that does not ignore the marker still follows it",
            callLaunchCompat(requested = false, marker = true, ignoreMarker = false),
        )
        assertFalse(
            "no request and no marker stays fast",
            callLaunchCompat(requested = false, marker = false, ignoreMarker = false),
        )
    }

    @Test
    fun `B-LINUX-486 autoPlan does not probe when nothing is running, idle or not`() {
        val nothing = running(openCode = false, helper = false)
        val noProbe = plan(probe = false)
        assertEquals(
            noProbe,
            LinuxFastRetry.autoPlan(
                compatMarker = true,
                running = nothing,
                fastWaiting = false,
                idle = false,
                alreadyTriedThisRun = false,
            ),
        )
        assertEquals(
            noProbe,
            LinuxFastRetry.autoPlan(
                compatMarker = true,
                running = nothing,
                fastWaiting = false,
                idle = true,
                alreadyTriedThisRun = false,
            ),
        )
        assertEquals(
            noProbe,
            LinuxFastRetry.autoPlan(
                compatMarker = true,
                running = nothing,
                fastWaiting = false,
                idle = true,
                alreadyTriedThisRun = true,
            ),
        )
    }

    @Test
    fun `B-LINUX-486 autoPlan probes and restarts when idle and defers when work is active`() {
        val both = running(openCode = true, helper = true)
        assertEquals(
            plan(probe = false),
            LinuxFastRetry.autoPlan(
                compatMarker = true,
                running = both,
                fastWaiting = false,
                idle = false,
                alreadyTriedThisRun = false,
            ),
        )
        assertEquals(
            plan(probe = true, openCode = true, helper = true),
            LinuxFastRetry.autoPlan(
                compatMarker = true,
                running = both,
                fastWaiting = false,
                idle = true,
                alreadyTriedThisRun = false,
            ),
        )
        assertEquals(
            plan(probe = false),
            LinuxFastRetry.autoPlan(
                compatMarker = true,
                running = both,
                fastWaiting = false,
                idle = true,
                alreadyTriedThisRun = true,
            ),
        )
    }

    @Test
    fun `B-LINUX-486 autoPlan restarts waiting compatible process on idle without re-probing`() {
        val helperOnly = running(openCode = false, helper = true)
        assertEquals(
            plan(probe = false),
            LinuxFastRetry.autoPlan(
                compatMarker = false,
                running = helperOnly,
                fastWaiting = true,
                idle = false,
                alreadyTriedThisRun = true,
            ),
        )
        assertEquals(
            plan(probe = false, helper = true),
            LinuxFastRetry.autoPlan(
                compatMarker = false,
                running = helperOnly,
                fastWaiting = true,
                idle = true,
                alreadyTriedThisRun = true,
            ),
        )
    }

    @Test
    fun `B-LINUX-486 autoPlan is a no-op when already running in fast mode`() {
        assertEquals(
            plan(probe = false),
            LinuxFastRetry.autoPlan(
                compatMarker = false,
                running = running(openCode = false, helper = false),
                fastWaiting = false,
                idle = true,
                alreadyTriedThisRun = false,
            ),
        )
    }

    /** Looks up the cooldown rule so a missing rule fails as a test, rather than failing test compilation. */
    private fun callCooldownAllows(saved: Any?, versionName: String, versionCode: Int, nowEpochMs: Long): Boolean {
        val type = Class.forName("io.github.eslamasabry.opencode_mobile.LinuxFastRetry\$Cooldown")
        val method =
            LinuxFastRetry::class.java.getDeclaredMethod(
                "cooldownAllows",
                type,
                String::class.java,
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
            )
        return method.invoke(LinuxFastRetry, saved, versionName, versionCode, nowEpochMs) as Boolean
    }

    private fun savedCooldown(name: String, code: Int, at: Long): Any {
        val type = Class.forName("io.github.eslamasabry.opencode_mobile.LinuxFastRetry\$Cooldown")
        val ctor =
            type.getDeclaredConstructor(
                String::class.java,
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
            )
        return ctor.newInstance(name, code, at)
    }

    @Test
    fun `B-LINUX-486 fast retry waits for a new version or 7 days and a missing record may try`() {
        val name = "3.0.3"
        val code = 10160
        val at = 1_700_000_000_000L
        val day = 24L * 60 * 60 * 1000
        val saved = savedCooldown(name, code, at)
        assertTrue(callCooldownAllows(null, name, code, at))
        assertFalse(callCooldownAllows(saved, name, code, at + 6 * day))
        assertFalse(callCooldownAllows(saved, name, code, at + 7 * day - 1))
        assertTrue(callCooldownAllows(saved, name, code, at + 7 * day))
        assertTrue(callCooldownAllows(saved, "3.0.4", code, at + 1))
        assertTrue(callCooldownAllows(saved, name, code + 1, at + 1))
    }

    @Test
    fun `B-LINUX-486 a saved cooldown stays on disk so a new process cannot try again`() =
        withRootfs { rootfs ->
            val file = File(rootfs, "oc.fast-retry-cooldown")
            val write =
                LinuxFastRetry::class.java.getDeclaredMethod(
                    "writeCooldown",
                    File::class.java,
                    String::class.java,
                    Int::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                )
            val read = LinuxFastRetry::class.java.getDeclaredMethod("readCooldownText", File::class.java)
            write.invoke(LinuxFastRetry, file, "3.0.3", 10160, 1_700_000_000_000L)
            val first = read.invoke(LinuxFastRetry, file) as String
            val again = read.invoke(LinuxFastRetry, file) as String
            assertEquals("3.0.3|10160|1700000000000", first)
            assertEquals(first, again)
            assertEquals(null, read.invoke(LinuxFastRetry, File(rootfs, "missing")))
        }

    /** Looks up the restart rule so the old code fails as a test, rather than failing test compilation. */
    private fun callRestartAllowed(agentBusy: Boolean, mayUpdate: Boolean): Boolean {
        val method =
            LinuxFastRetry::class.java.getDeclaredMethod(
                "openCodeRestartAllowed",
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )
        return method.invoke(LinuxFastRetry, agentBusy, mayUpdate) as Boolean
    }

    @Test
    fun `B-LINUX-486 OpenCode restarts only when no agent is working and the server may be replaced`() {
        assertFalse(callRestartAllowed(agentBusy = true, mayUpdate = true))
        assertFalse(callRestartAllowed(agentBusy = true, mayUpdate = false))
        assertFalse(callRestartAllowed(agentBusy = false, mayUpdate = false))
        assertTrue(callRestartAllowed(agentBusy = false, mayUpdate = true))
    }

    @Test
    fun `B-LINUX-486 cold start does not probe fast mode before OpenCode or the helper starts`() {
        val voice =
            worktreeText(
                "androidApp/src/main/kotlin/io/github/eslamasabry/opencode_mobile/graph/LinuxVoiceWiring.kt",
            )
        val helper =
            worktreeText(
                "androidApp/src/main/kotlin/io/github/eslamasabry/opencode_mobile/graph/AppLocalAgentHostStarter.kt",
            )
        val linux = worktreeText("android/linux/src/main/kotlin/io/github/eslamasabry/opencode_mobile/BuiltinLinux.kt")
        assertTrue(voice.contains("fun launch("))
        assertTrue(helper.contains("class AppLocalAgentHostStarter"))
        assertTrue(linux.contains("fun startServer("))
        assertFalse(voice.contains("maybeAutoRetryFastBeforeStart"))
        assertFalse(helper.contains("maybeAutoRetryFastBeforeStart"))
        assertFalse(linux.contains("maybeAutoRetryFastBeforeStart"))
    }

    private fun worktreeText(relativeFromNative: String): String {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        var found = ""
        repeat(8) {
            val direct = File(dir, relativeFromNative)
            val nested = File(dir, "native/$relativeFromNative")
            if (found.isEmpty() && direct.isFile) found = direct.readText()
            if (found.isEmpty() && nested.isFile) found = nested.readText()
            dir = dir.parentFile ?: dir
        }
        return found
    }
}
