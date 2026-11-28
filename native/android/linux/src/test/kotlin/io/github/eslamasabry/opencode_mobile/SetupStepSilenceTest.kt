package io.github.eslamasabry.opencode_mobile

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** B-488: real-progress silence tracking and one-shot compatible Linux mode fallback. */
class SetupStepSilenceTest {
    private class FakeHooks(
        private val cancelled: () -> Boolean = { false },
        private val runAttempt: (Boolean) -> SetupCompatFallback.StepAttempt,
    ) : SetupCompatFallback.Hooks {
        val modes = mutableListOf<Boolean>()
        val retryReasons = mutableListOf<String>()
        var persisted = false
        var cleared = false

        override fun isCancelled(): Boolean = cancelled()

        override fun persistCompat() {
            persisted = true
        }

        override fun clearCompat() {
            cleared = true
        }

        override fun onCompatRetry(reasonLine: String) {
            retryReasons += reasonLine
        }

        override fun runOnce(compatible: Boolean): SetupCompatFallback.StepAttempt {
            modes += compatible
            return runAttempt(compatible)
        }
    }

    @Test
    fun `B-SETUP-022 repeated identical bytes do not reset step silence timer or component change flag`() {
        var clock = 1_000L
        val silence = SetupStepSilence(timeoutMs = 120_000L, nowMs = { clock })
        val component = SetupComponentStatus("node", state = "running")

        val initialBytes = SetupProtocol.Event.Bytes(done = 0L, total = 58_000_000L)
        assertTrue(silence.recordEvent(initialBytes))
        assertTrue(component.applyIfChanged(initialBytes))

        clock += 60_000L
        assertFalse(silence.recordEvent(initialBytes))
        assertFalse(component.applyIfChanged(initialBytes))
        assertEquals(60_000L, silence.silentForMs())
        assertFalse(silence.isTimedOut())

        clock += 60_000L
        assertFalse(silence.recordEvent(initialBytes))
        assertTrue(silence.isTimedOut())

        val advancedBytes = SetupProtocol.Event.Bytes(done = 4_096L, total = 58_000_000L)
        assertTrue(silence.recordEvent(advancedBytes))
        assertTrue(component.applyIfChanged(advancedBytes))
        assertFalse(silence.isTimedOut())
        assertEquals(0L, silence.silentForMs())
    }

    @Test
    fun `B-SETUP-023 silent step in normal mode retries once in compatible mode and clears temp marker on finish`() {
        val hooks =
            FakeHooks { compatible ->
                if (!compatible) SetupCompatFallback.StepAttempt("stalled", exitCode = null, stalled = true)
                else SetupCompatFallback.StepAttempt(null, exitCode = 0, stalled = false)
            }

        val outcome = SetupCompatFallback.run("essentials", initialCompat = false, hooks = hooks)

        assertNull(outcome.failure)
        assertTrue(outcome.usedCompat)
        assertTrue(outcome.retriedInCompat)
        assertEquals(listOf(false, true), hooks.modes)
        assertTrue(hooks.persisted)
        assertTrue(hooks.cleared)
        assertEquals(1, hooks.retryReasons.size)
        assertTrue(hooks.retryReasons.single().contains("compatibility mode"))
    }

    @Test
    fun `B-SETUP-024 silent step that stalls again in compatible mode fails with Linux mode in Details`() {
        val hooks =
            FakeHooks {
                SetupCompatFallback.StepAttempt("proot info: vpid 1: terminated with signal 15", 143, stalled = true)
            }

        val outcome = SetupCompatFallback.run("essentials", initialCompat = false, hooks = hooks)

        assertEquals(SetupCompatFallback.stalledFailure(compatible = true), outcome.failure)
        assertTrue(SetupCompatFallback.isStalled(outcome.failure))
        assertFalse(SetupStepRetry.interrupted(outcome.failure))
        assertTrue(outcome.usedCompat)
        assertTrue(outcome.retriedInCompat)
        assertEquals(listOf(false, true), hooks.modes)
        assertTrue(hooks.persisted)
        assertTrue(hooks.cleared)
        assertTrue(outcome.detailLines.any { it.contains("Linux mode: compatible") })
        assertTrue(outcome.terminalDetail?.contains("Linux mode: compatible") == true)
    }

    @Test
    fun `B-SETUP-025 segfault crash in normal mode still retries once in compatible mode`() {
        val hooks =
            FakeHooks { compatible ->
                if (!compatible) {
                    SetupCompatFallback.StepAttempt("Segmentation fault", SetupStepRetry.SEGFAULT_EXIT, false)
                } else {
                    SetupCompatFallback.StepAttempt(null, exitCode = 0, stalled = false)
                }
            }

        val outcome = SetupCompatFallback.run("node", initialCompat = false, hooks = hooks)

        assertNull(outcome.failure)
        assertTrue(outcome.usedCompat)
        assertTrue(outcome.retriedInCompat)
        assertEquals(listOf(false, true), hooks.modes)
        assertTrue(hooks.persisted)
        assertTrue(hooks.cleared)
    }

    @Test
    fun `B-SETUP-026 cancelled step never triggers compatible retry`() {
        val hooks =
            FakeHooks(cancelled = { true }) {
                SetupCompatFallback.StepAttempt("cancelled", exitCode = null, stalled = true)
            }

        val outcome = SetupCompatFallback.run("essentials", initialCompat = false, hooks = hooks)

        assertEquals("cancelled", outcome.failure)
        assertFalse(outcome.retriedInCompat)
        assertEquals(listOf(false), hooks.modes)
        assertFalse(hooks.persisted)
    }

    @Test
    fun `B-SETUP-027 compat mode uses longer silence bound and watchdog stops silent process once`() {
        assertEquals(SetupCompatFallback.SILENCE_TIMEOUT_MS, SetupCompatFallback.timeoutForMode(compatible = false))
        assertEquals(
            SetupCompatFallback.COMPAT_SILENCE_TIMEOUT_MS,
            SetupCompatFallback.timeoutForMode(compatible = true),
        )
        assertTrue(SetupCompatFallback.COMPAT_SILENCE_TIMEOUT_MS > SetupCompatFallback.SILENCE_TIMEOUT_MS)

        val clock = java.util.concurrent.atomic.AtomicLong(0L)
        val silence = SetupStepSilence(timeoutMs = 50L, nowMs = { clock.get() })
        val stops = java.util.concurrent.atomic.AtomicInteger(0)
        val stopped = java.util.concurrent.CountDownLatch(1)
        val watchdog =
            SetupSilenceWatchdog(
                silence = silence,
                isCancelled = { false },
                stopProcess = {
                    stops.incrementAndGet()
                    stopped.countDown()
                },
                pollMs = 5L,
            )
        watchdog.start()
        try {
            clock.set(60L)
            assertTrue(stopped.await(2, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(watchdog.isStalled)
            assertTrue(watchdog.isStopped())
            assertEquals(1, stops.get())
        } finally {
            watchdog.stop()
        }
    }

    @Test
    fun `B-SETUP-029 silent step whose process is busy is not stopped past the silence bound`() {
        val clock = java.util.concurrent.atomic.AtomicLong(0L)
        val busy = java.util.concurrent.atomic.AtomicBoolean(true)
        val busyChecks = java.util.concurrent.atomic.AtomicInteger(0)
        val silence = SetupStepSilence(timeoutMs = 50L, nowMs = { clock.get() })
        val stops = java.util.concurrent.atomic.AtomicInteger(0)
        val stopped = java.util.concurrent.CountDownLatch(1)
        val watchdog =
            SetupSilenceWatchdog(
                silence = silence,
                isCancelled = { false },
                stopProcess = {
                    stops.incrementAndGet()
                    stopped.countDown()
                },
                pollMs = 5L,
                isBusy = {
                    busyChecks.incrementAndGet()
                    busy.get()
                },
            )
        watchdog.start()
        try {
            clock.set(60L)
            Thread.sleep(60L)
            assertEquals("busy silent process must not be stopped", 0, stops.get())
            assertFalse(watchdog.isStalled)

            clock.set(120L)
            Thread.sleep(60L)
            assertEquals("busy silent process must stay alive past multiple bounds", 0, stops.get())
            assertFalse(watchdog.isStalled)
            assertTrue("expected isBusy hook to be consulted", busyChecks.get() >= 2)

            busy.set(false)
            clock.set(180L)
            assertTrue(stopped.await(2, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(watchdog.isStalled)
            assertEquals(1, stops.get())
        } finally {
            watchdog.stop()
        }
    }

    @Test
    fun `B-SETUP-030 proc cpu sampler detects busy process tree and idle stalled tree`() {
        fun fakeStat(pid: Int, comm: String, utime: Long, stime: Long, cutime: Long = 0, cstime: Long = 0): String =
            "$pid ($comm) S 1 1 1 0 -1 0 0 0 0 0 $utime $stime $cutime $cstime 20 0 1 0 100 0 0"

        assertEquals(35L, ProcessTreeCpu.cpuTicks(fakeStat(42, "node (main)", 10, 5, 15, 5)))
        assertNull(ProcessTreeCpu.cpuTicks("not a stat line"))

        var call = 0
        val busy =
            ProcessTreeCpu.sampleBusy(
                pids = { listOf(10, 11) },
                sampleMs = 1L,
                readStat = { pid ->
                    if (pid == 10) fakeStat(10, "proot", 5, 5)
                    else fakeStat(11, "tar", if (call++ == 0) 20 else 25, 10)
                },
                sleep = {},
            )
        assertTrue(busy)

        val idle =
            ProcessTreeCpu.sampleBusy(
                pids = { listOf(10, 11) },
                sampleMs = 1L,
                readStat = { pid -> fakeStat(pid, "proot", 5, 5) },
                sleep = {},
            )
        assertFalse(idle)

        val exited = ProcessTreeCpu.sampleBusy(pids = { emptyList() }, sampleMs = 1L, sleep = {})
        assertFalse(exited)
    }

    @Test
    fun `B-SETUP-031 completed script with exit zero succeeds even if silence watchdog raced teardown`() {
        val result =
            SetupCompatFallback.resolveScriptFailure(
                cancelled = false,
                completionExitCode = 0,
                stalled = true,
                compatible = false,
            ) { "exit 143" }
        assertNull(result)

        val stalledResult =
            SetupCompatFallback.resolveScriptFailure(
                cancelled = false,
                completionExitCode = null,
                stalled = true,
                compatible = true,
            ) { "exit 143" }
        assertEquals(SetupCompatFallback.stalledFailure(compatible = true), stalledResult)

        val cancelledResult =
            SetupCompatFallback.resolveScriptFailure(
                cancelled = true,
                completionExitCode = 0,
                stalled = false,
                compatible = false,
            ) { null }
        assertEquals("cancelled", cancelledResult)
    }

    @Test
    fun `B-SETUP-034 watchdog stays active after stdout EOF until waitFor completes`() {
        val clock = java.util.concurrent.atomic.AtomicLong(0L)
        val silence = SetupStepSilence(timeoutMs = 50L, nowMs = { clock.get() })
        val stops = java.util.concurrent.atomic.AtomicInteger(0)
        val exitUnblock = java.util.concurrent.CountDownLatch(1)
        val watchdog =
            SetupSilenceWatchdog(
                silence = silence,
                isCancelled = { false },
                stopProcess = {
                    stops.incrementAndGet()
                    exitUnblock.countDown()
                },
                pollMs = 5L,
            )
        var readDone = false
        val code =
            watchdog.guardUntilExit(
                readOutput = { readDone = true },
                waitForExit = {
                    clock.set(60L)
                    assertTrue(
                        "watchdog must stop hung process after EOF",
                        exitUnblock.await(2, java.util.concurrent.TimeUnit.SECONDS),
                    )
                    143
                },
            )
        assertTrue(readDone)
        assertEquals(143, code)
        assertTrue(watchdog.isStalled)
        assertEquals(1, stops.get())
    }

    @Test
    fun `B-SETUP-035 progress arriving during CPU sample cancels stall stop`() {
        val clock = java.util.concurrent.atomic.AtomicLong(0L)
        val silence = SetupStepSilence(timeoutMs = 50L, nowMs = { clock.get() })
        val stops = java.util.concurrent.atomic.AtomicInteger(0)
        val stopped = java.util.concurrent.CountDownLatch(1)
        val firstSampleDone = java.util.concurrent.CountDownLatch(1)
        val samples = java.util.concurrent.atomic.AtomicInteger(0)
        val watchdog =
            SetupSilenceWatchdog(
                silence = silence,
                isCancelled = { false },
                stopProcess = {
                    stops.incrementAndGet()
                    stopped.countDown()
                },
                pollMs = 5L,
                isBusy = {
                    if (samples.incrementAndGet() == 1) {
                        silence.recordOutput("package line arrived during cpu sample")
                        firstSampleDone.countDown()
                    }
                    false
                },
            )
        watchdog.start()
        try {
            clock.set(60L)
            assertTrue(firstSampleDone.await(2, java.util.concurrent.TimeUnit.SECONDS))
            Thread.sleep(40L)
            assertEquals("progress during CPU sample must prevent false stall", 0, stops.get())
            assertFalse(watchdog.isStalled)

            clock.set(120L)
            assertTrue(stopped.await(2, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(watchdog.isStalled)
            assertEquals(1, stops.get())
        } finally {
            watchdog.stop()
        }
    }

    @Test
    fun `B-SETUP-036 outer interrupt retries never trigger a second compatible fallback cycle`() {
        var serverCompat = false
        val modes = mutableListOf<Boolean>()
        var compatRetries = 0
        var interruptRetries = 0
        val hooks =
            SetupCompatFallback.hooks(
                isCancelled = { false },
                persistCompat = { serverCompat = true },
                clearCompat = { serverCompat = false },
                onCompatRetry = { compatRetries++ },
                runOnce = { compat ->
                    modes += compat
                    when (modes.size) {
                        1 -> SetupCompatFallback.StepAttempt("Segmentation fault", SetupStepRetry.SEGFAULT_EXIT, false)
                        2 ->
                            SetupCompatFallback.StepAttempt(
                                "proot info: vpid 1: terminated with signal 15",
                                143,
                                stalled = false,
                            )
                        else ->
                            SetupCompatFallback.StepAttempt(
                                "Segmentation fault",
                                SetupStepRetry.SEGFAULT_EXIT,
                                stalled = false,
                            )
                    }
                },
            )
        val logged = mutableListOf<String>()
        val failure =
            SetupCompatFallback.runRetrying(
                stepId = "node",
                currentCompat = { serverCompat },
                hooks = hooks,
                logDetail = { logged += it },
                onInterruptRetry = { interruptRetries++ },
            )
        assertEquals("Segmentation fault", failure)
        assertEquals("compat fallback must run at most once across outer retries", 1, compatRetries)
        assertEquals(1, interruptRetries)
        assertEquals(listOf(false, true, true), modes)
        assertFalse("temporary compat marker must be cleared when step finishes failing", serverCompat)
    }

    @Test
    fun `B-SETUP-039 interrupt exception during compat attempt keeps compat on retry and clears temp marker`() {
        var serverCompat = false
        var compatRetries = 0
        val modes = mutableListOf<Boolean>()
        val logged = mutableListOf<String>()
        val hooks =
            SetupCompatFallback.hooks(
                isCancelled = { false },
                persistCompat = { serverCompat = true },
                clearCompat = { serverCompat = false },
                onCompatRetry = { compatRetries++ },
                runOnce = { compat ->
                    modes += compat
                    when (modes.size) {
                        1 -> SetupCompatFallback.StepAttempt("stalled", exitCode = null, stalled = true)
                        2 ->
                            throw InstallerInterruptedException(
                                "killed during compat",
                                IllegalStateException("interrupted"),
                            )
                        else -> SetupCompatFallback.StepAttempt("stalled", exitCode = null, stalled = true)
                    }
                },
            )
        val failure =
            SetupCompatFallback.runRetrying(
                stepId = "essentials",
                currentCompat = { serverCompat },
                hooks = hooks,
                logDetail = { logged += it },
                onInterruptRetry = { logged += "retry" },
            )
        assertTrue(SetupCompatFallback.isStalled(failure))
        assertEquals(1, compatRetries)
        assertEquals(listOf(false, true, true), modes)
        assertFalse("temporary compat marker must be cleared after final failure", serverCompat)
    }

    @Test
    fun `B-SETUP-040 temporary compat marker clears after step succeeds while pre-existing marker stays`() {
        var serverCompat = false
        val modes = mutableListOf<Boolean>()
        val logged = mutableListOf<String>()
        val hooks =
            SetupCompatFallback.hooks(
                isCancelled = { false },
                persistCompat = { serverCompat = true },
                clearCompat = { serverCompat = false },
                onCompatRetry = { logged += it },
                runOnce = { compat ->
                    modes += compat
                    when (modes.size) {
                        1 -> SetupCompatFallback.StepAttempt("Segmentation fault", SetupStepRetry.SEGFAULT_EXIT, false)
                        2 ->
                            SetupCompatFallback.StepAttempt("proot info: vpid 1: terminated with signal 15", 143, false)
                        else -> SetupCompatFallback.StepAttempt(null, exitCode = 0, stalled = false)
                    }
                },
            )
        val failure =
            SetupCompatFallback.runRetrying(
                stepId = "node",
                currentCompat = { serverCompat },
                hooks = hooks,
                logDetail = { logged += it },
                onInterruptRetry = { logged += "retry" },
            )
        assertNull(failure)
        assertEquals(listOf(false, true, true), modes)
        assertFalse("temporary compat marker must be cleared once step finishes", serverCompat)

        var persistedCompat = true
        val preExistingHooks =
            SetupCompatFallback.hooks(
                isCancelled = { false },
                persistCompat = { persistedCompat = true },
                clearCompat = { persistedCompat = false },
                onCompatRetry = { logged += it },
                runOnce = { SetupCompatFallback.StepAttempt(null, exitCode = 0, stalled = false) },
            )
        assertNull(
            SetupCompatFallback.runRetrying(
                stepId = "node",
                currentCompat = { persistedCompat },
                hooks = preExistingHooks,
                logDetail = { logged += it },
                onInterruptRetry = { logged += "retry" },
            ),
        )
        assertTrue("pre-existing compat marker must not be cleared", persistedCompat)
    }

    private fun withRootfs(block: (File) -> Unit) {
        val rootfs = Files.createTempDirectory("oc-rootfs").toFile()
        try {
            block(rootfs)
        } finally {
            rootfs.deleteRecursively()
        }
    }

    /** What the Node install's `oc_node_save` leaves when Node only ran with the proot in compatibility mode. */
    private fun nodeSaves(rootfs: File, mode: String) {
        File(rootfs, NodeCompatState.STATE_PATH).apply { parentFile.mkdirs() }.writeText("$mode\nproot-compat\n")
    }

    /** One setup step over a real [rootfs], wired to the saved Linux mode the way SetupRunner wires it. */
    private fun runOverRootfs(
        rootfs: File,
        stepId: String,
        modes: MutableList<Boolean>,
        attempt: (Int) -> SetupCompatFallback.StepAttempt,
    ): String? {
        val notes = mutableListOf<String>()
        val hooks =
            SetupCompatFallback.hooks(
                isCancelled = { false },
                persistCompat = { NodeCompatState.writeProotCompat(rootfs) },
                clearCompat = { NodeCompatState.clearProotCompat(rootfs) },
                onCompatRetry = { notes += it },
                runOnce = { compat ->
                    modes += compat
                    attempt(modes.size)
                },
            )
        return SetupCompatFallback.runRetrying(
            stepId = stepId,
            currentCompat = { NodeCompatState.prootCompat(rootfs) },
            hooks = hooks,
            logDetail = { notes += it },
            onInterruptRetry = { notes += "retry $it" },
        )
    }

    private val crashed = SetupCompatFallback.StepAttempt("Segmentation fault", SetupStepRetry.SEGFAULT_EXIT, false)
    private val killed = SetupCompatFallback.StepAttempt("proot info: vpid 1: terminated with signal 15", 143, false)
    private val silent = SetupCompatFallback.StepAttempt("stalled", exitCode = null, stalled = true)
    private val finished = SetupCompatFallback.StepAttempt(null, exitCode = 0, stalled = false)

    @Test
    fun `B-SETUP-041 node step that only runs in compatible mode keeps the proot-compat marker it saved`() {
        for (mode in listOf("none", "armcap")) {
            withRootfs { rootfs ->
                val modes = mutableListOf<Boolean>()
                val failure =
                    runOverRootfs(rootfs, "node", modes) { turn ->
                        if (turn == 1) {
                            crashed
                        } else {
                            nodeSaves(rootfs, mode)
                            finished
                        }
                    }

                assertNull(failure)
                assertEquals(listOf(false, true), modes)
                assertTrue(
                    "the marker the Node install saved ($mode) must outlive the compatible retry (issue #117)",
                    NodeCompatState.prootCompat(rootfs),
                )
                assertEquals("$mode\nproot-compat\n", File(rootfs, NodeCompatState.STATE_PATH).readText())
            }
        }
    }

    @Test
    fun `B-SETUP-042 node step interrupted in compatible mode keeps the marker saved by its retry`() {
        for (mode in listOf("none", "armcap")) {
            withRootfs { rootfs ->
                val modes = mutableListOf<Boolean>()
                val failure =
                    runOverRootfs(rootfs, "node", modes) { turn ->
                        when (turn) {
                            1 -> crashed
                            2 -> killed
                            else -> {
                                nodeSaves(rootfs, mode)
                                finished
                            }
                        }
                    }

                assertNull(failure)
                assertEquals(listOf(false, true, true), modes)
                assertTrue(
                    "the marker the Node install saved ($mode) must outlive the interrupt retry (issue #117)",
                    NodeCompatState.prootCompat(rootfs),
                )
                assertEquals("$mode\nproot-compat\n", File(rootfs, NodeCompatState.STATE_PATH).readText())
            }
        }
    }

    @Test
    fun `B-SETUP-043 step that saves no Linux mode never leaves a proot-compat marker behind`() {
        withRootfs { rootfs ->
            val modes = mutableListOf<Boolean>()
            val markerWhileRunning = mutableListOf<Boolean>()
            val failure =
                runOverRootfs(rootfs, "essentials", modes) { turn ->
                    markerWhileRunning += NodeCompatState.prootCompat(rootfs)
                    if (turn == 1) silent else finished
                }

            assertNull(failure)
            assertEquals(listOf(false, true), modes)
            assertEquals(
                "the compatible retry of one step must not mark the whole phone as compatible-only",
                listOf(false, false),
                markerWhileRunning,
            )
            assertFalse(NodeCompatState.prootCompat(rootfs))
            assertFalse(File(rootfs, NodeCompatState.STATE_PATH).exists())

            val nextModes = mutableListOf<Boolean>()
            assertNull(runOverRootfs(rootfs, "git", nextModes) { finished })
            assertEquals("the next step starts in normal mode again", listOf(false), nextModes)
        }
    }

    @Test
    fun `B-SETUP-037 compat retry after stall exiting with error or signal preserves stalled StepTimedOut failure`() {
        val errorHooks =
            FakeHooks { compatible ->
                if (!compatible) SetupCompatFallback.StepAttempt("stalled", exitCode = null, stalled = true)
                else SetupCompatFallback.StepAttempt("apt-get returned exit 100", exitCode = 100, stalled = false)
            }
        val errorOutcome = SetupCompatFallback.run("essentials", initialCompat = false, hooks = errorHooks)
        assertTrue(
            "stall retry failure must stay mapped as stalled",
            SetupCompatFallback.isStalled(errorOutcome.failure),
        )
        assertFalse(SetupStepRetry.interrupted(errorOutcome.failure))
        assertTrue(errorOutcome.failure?.contains("Linux mode: compatible") == true)
        assertTrue(errorOutcome.terminalDetail?.contains("Linux mode: compatible") == true)
        assertTrue(errorOutcome.terminalDetail?.contains("apt-get returned exit 100") == true)

        val signalHooks =
            FakeHooks { compatible ->
                if (!compatible) SetupCompatFallback.StepAttempt("stalled", exitCode = null, stalled = true)
                else {
                    SetupCompatFallback.StepAttempt(
                        "proot info: vpid 1: terminated with signal 15",
                        exitCode = 143,
                        stalled = false,
                    )
                }
            }
        val signalOutcome = SetupCompatFallback.run("essentials", initialCompat = false, hooks = signalHooks)
        assertTrue(
            "stall retry signal must stay mapped as stalled",
            SetupCompatFallback.isStalled(signalOutcome.failure),
        )
        assertFalse(
            "stall retry signal must not re-enter interrupt loop",
            SetupStepRetry.interrupted(signalOutcome.failure),
        )
        assertTrue(signalOutcome.terminalDetail?.contains("Linux mode: compatible") == true)
        assertTrue(signalOutcome.terminalDetail?.contains("terminated with signal 15") == true)
    }
}
