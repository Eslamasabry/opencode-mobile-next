package io.github.eslamasabry.opencode_mobile

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One bounded liveness probe through proot picks compatibility mode on a hang (issue #151).
 */
class LinuxProotProbeTest {
    private class FakeProbeRunner(
        private val rootfs: File,
        private val onAttempt: (LinuxProotProbe.Mode, Long, (Int) -> Unit) -> LinuxProotProbe.Attempt,
    ) : LinuxProotProbe.Runner {
        val modesTried = mutableListOf<LinuxProotProbe.Mode>()
        val timeouts = mutableListOf<Long>()

        override fun hasCompatMarker(): Boolean = NodeCompatState.prootCompat(rootfs)

        override fun writeCompatMarker() {
            NodeCompatState.writeProotCompat(rootfs)
        }

        override fun clearCompatMarker() {
            NodeCompatState.clearProotCompat(rootfs)
        }

        override fun runOnce(
            mode: LinuxProotProbe.Mode,
            timeoutMs: Long,
            killPid: (Int) -> Unit,
        ): LinuxProotProbe.Attempt {
            modesTried += mode
            timeouts += timeoutMs
            return onAttempt(mode, timeoutMs, killPid)
        }
    }

    private fun withRootfs(block: (File) -> Unit) {
        val rootfs = Files.createTempDirectory("oc-probe-rootfs").toFile()
        try {
            block(rootfs)
        } finally {
            rootfs.deleteRecursively()
        }
    }

    @Test
    fun `B-SETUP-001 probe answers at once in normal mode without writing compat marker`() = withRootfs { rootfs ->
        val killed = mutableListOf<Int>()
        val stages = mutableListOf<Boolean>()
        val runner = FakeProbeRunner(rootfs) { _, _, _ -> LinuxProotProbe.Attempt.Answered }

        val result = LinuxProotProbe.run(
            runner = runner,
            onStage = { stages += it },
            killPid = { killed += it },
        )

        assertTrue("expected Ready, got $result", result is LinuxProotProbe.Result.Ready)
        val ready = result as LinuxProotProbe.Result.Ready
        assertEquals(LinuxProotProbe.Mode.NORMAL, ready.mode)
        assertFalse(ready.switchedToCompat)
        assertFalse(ready.skippedNormal)
        assertTrue(ready.detailLine.contains("mode=normal"))
        assertEquals(listOf(LinuxProotProbe.Mode.NORMAL), runner.modesTried)
        assertEquals(listOf(LinuxProotProbe.TIMEOUT_MS), runner.timeouts)
        assertEquals(listOf(false), stages)
        assertTrue(killed.isEmpty())
        assertFalse(NodeCompatState.prootCompat(rootfs))
        assertFalse(
            SetupStepRetry.effectiveCompat(
                requestedCompat = false,
                markerPresent = NodeCompatState.prootCompat(rootfs),
            ),
        )
    }

    @Test
    fun `B-SETUP-002 normal hang writes compat marker for later steps and checks`() = withRootfs { rootfs ->
        val killed = mutableListOf<Int>()
        val stages = mutableListOf<Boolean>()
        val runner = FakeProbeRunner(rootfs) { mode, _, killPid ->
            if (mode == LinuxProotProbe.Mode.NORMAL) {
                killPid(4242)
                LinuxProotProbe.Attempt.Hung(4242)
            } else {
                // Marker must already be on disk when the compat probe runs.
                assertTrue(NodeCompatState.prootCompat(rootfs))
                LinuxProotProbe.Attempt.Answered
            }
        }

        val result = LinuxProotProbe.run(
            runner = runner,
            onStage = { stages += it },
            killPid = { killed += it },
        )

        assertTrue("expected Ready, got $result", result is LinuxProotProbe.Result.Ready)
        val ready = result as LinuxProotProbe.Result.Ready
        assertEquals(LinuxProotProbe.Mode.COMPAT, ready.mode)
        assertTrue(ready.switchedToCompat)
        assertFalse(ready.skippedNormal)
        assertTrue(ready.detailLine.contains("mode=compat"))
        assertEquals(listOf(LinuxProotProbe.Mode.NORMAL, LinuxProotProbe.Mode.COMPAT), runner.modesTried)
        assertEquals(listOf(4242), killed)
        assertEquals(listOf(false, true), stages)
        assertTrue(NodeCompatState.prootCompat(rootfs))
        // Subsequent setup steps and checks read the marker and run in compat mode.
        assertTrue(
            SetupStepRetry.effectiveCompat(
                requestedCompat = false,
                markerPresent = NodeCompatState.prootCompat(rootfs),
            ),
        )
    }

    @Test
    fun `B-SETUP-003 hangs in both modes returns failure line with no retry loop`() = withRootfs { rootfs ->
        val killed = mutableListOf<Int>()
        val runner = FakeProbeRunner(rootfs) { mode, _, killPid ->
            val pid = if (mode == LinuxProotProbe.Mode.NORMAL) 1001 else 1002
            killPid(pid)
            LinuxProotProbe.Attempt.Hung(pid)
        }

        val result = LinuxProotProbe.run(
            runner = runner,
            killPid = { killed += it },
        )

        assertTrue("expected Failed, got $result", result is LinuxProotProbe.Result.Failed)
        val failed = result as LinuxProotProbe.Result.Failed
        assertEquals(LinuxProotProbe.FAILURE_DETAIL, failed.failure)
        assertTrue(failed.detailLine.contains("normal=timeout"))
        assertTrue(failed.detailLine.contains("compat=timeout"))
        assertEquals(listOf(LinuxProotProbe.Mode.NORMAL, LinuxProotProbe.Mode.COMPAT), runner.modesTried)
        assertEquals(listOf(1001, 1002), killed)
        // Must not trigger SetupStepRetry's interruption retry loop.
        val interrupted = SetupStepRetry.interrupted(failed.failure)
        assertFalse(interrupted)
        assertFalse(SetupStepRetry.again(attempt = 1, cancelled = false, interrupted = interrupted))
        assertFalse(NodeCompatState.prootCompat(rootfs))
    }

    @Test
    fun `B-SETUP-004 timeout kill uses only the exact verified pid`() {
        val sent = mutableListOf<Pair<Int, Int>>()
        val stopped = LinuxProotProbe.stopExactProcess(
            pid = 7731,
            isSameProcess = { it == 7731 },
            waitExited = { false },
            sendTerm = { sent += it to 15 },
            sendKill = { sent += it to 9 },
        )
        assertTrue(stopped)
        assertEquals(listOf(7731 to 15, 7731 to 9), sent)

        val reused = mutableListOf<Pair<Int, Int>>()
        val skipped = LinuxProotProbe.stopExactProcess(
            pid = 7731,
            isSameProcess = { false },
            waitExited = { false },
            sendTerm = { reused += it to 15 },
            sendKill = { reused += it to 9 },
        )
        assertFalse(skipped)
        assertTrue("must never signal a reused pid: $reused", reused.isEmpty())
    }

    @Test
    fun `B-SETUP-005 existing compat marker skips the normal mode probe`() = withRootfs { rootfs ->
        val state = File(rootfs, NodeCompatState.STATE_PATH).apply { parentFile.mkdirs() }
        state.writeText("single\nproot-compat\n")
        val killed = mutableListOf<Int>()
        val runner = FakeProbeRunner(rootfs) { mode, _, _ ->
            check(mode == LinuxProotProbe.Mode.COMPAT) { "normal probe must be skipped when marker exists" }
            LinuxProotProbe.Attempt.Answered
        }

        val result = LinuxProotProbe.run(
            runner = runner,
            killPid = { killed += it },
        )

        assertTrue("expected Ready, got $result", result is LinuxProotProbe.Result.Ready)
        val ready = result as LinuxProotProbe.Result.Ready
        assertEquals(LinuxProotProbe.Mode.COMPAT, ready.mode)
        assertFalse(ready.switchedToCompat)
        assertTrue(ready.skippedNormal)
        assertTrue(ready.detailLine.contains("mode=compat"))
        assertEquals(listOf(LinuxProotProbe.Mode.COMPAT), runner.modesTried)
        assertTrue(killed.isEmpty())
        assertEquals("single\nproot-compat\n", state.readText())
    }

    @Test
    fun `B-SETUP-006 probe command prints known word and marker write refuses symlinks`() = withRootfs { rootfs ->
        val process = ProcessBuilder("/bin/sh", "-c", LinuxProotProbe.COMMAND).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        val code = process.waitFor()
        // The build server's shell is not root: the command must print the token and a numeric uid line.
        assertEquals("probe command must exit 0, got out=$output", 0, code)
        assertTrue("token line missing: $output", output.lineSequence().any { it.trim() == LinuxProotProbe.TOKEN })
        assertTrue(
            "uid line missing: $output",
            output.lineSequence().any { Regex("OC-PROOT-UID=[0-9]+").matches(it.trim()) },
        )
        assertFalse(LinuxProotProbe.matchedOutput(1, output))
        assertFalse(LinuxProotProbe.matchedOutput(0, "something else"))

        val target = File(rootfs, "outside").apply { writeText("keep") }
        val state = File(rootfs, NodeCompatState.STATE_PATH).apply { parentFile.mkdirs() }
        Files.createSymbolicLink(state.toPath(), target.toPath())
        assertFalse(NodeCompatState.writeProotCompat(rootfs))
        assertEquals("keep", target.readText())
    }

    @Test
    fun `B-SETUP-044 a probe answered by a non-root shell is NotRoot, not answered`() {
        assertEquals(
            LinuxProotProbe.Attempt.NotRoot(10123),
            LinuxProotProbe.attemptOf(0, "OC-PROOT-OK\nOC-PROOT-UID=10123\n"),
        )
        assertEquals(LinuxProotProbe.Attempt.Answered, LinuxProotProbe.attemptOf(0, "OC-PROOT-OK\nOC-PROOT-UID=0\n"))
        assertEquals(LinuxProotProbe.Attempt.Answered, LinuxProotProbe.attemptOf(0, "OC-PROOT-OK\n"))
        assertEquals(LinuxProotProbe.Attempt.Answered, LinuxProotProbe.attemptOf(0, "OC-PROOT-OK\nOC-PROOT-UID=\n"))
        assertEquals(LinuxProotProbe.Attempt.Exited(1), LinuxProotProbe.attemptOf(1, "OC-PROOT-OK\nOC-PROOT-UID=0\n"))
        assertEquals(LinuxProotProbe.Attempt.Exited(0), LinuxProotProbe.attemptOf(0, "other\n"))
        assertFalse(LinuxProotProbe.matchedOutput(0, "OC-PROOT-OK\nOC-PROOT-UID=10123\n"))
    }

    @Test
    fun `B-SETUP-045 a shell that is not root in normal mode switches to compatibility mode and keeps it`() =
        withRootfs { rootfs ->
            val stages = mutableListOf<Boolean>()
            val runner = FakeProbeRunner(rootfs) { mode, _, _ ->
                if (mode == LinuxProotProbe.Mode.NORMAL) {
                    LinuxProotProbe.Attempt.NotRoot(10123)
                } else {
                    // Marker must already be on disk when the compat probe runs.
                    assertTrue(NodeCompatState.prootCompat(rootfs))
                    LinuxProotProbe.Attempt.Answered
                }
            }

            val result = LinuxProotProbe.run(runner = runner, onStage = { stages += it })

            assertTrue("expected Ready, got $result", result is LinuxProotProbe.Result.Ready)
            val ready = result as LinuxProotProbe.Result.Ready
            assertEquals(LinuxProotProbe.Mode.COMPAT, ready.mode)
            assertTrue(ready.switchedToCompat)
            assertFalse(ready.skippedNormal)
            assertTrue(ready.detailLine, ready.detailLine.contains("after normal uid 10123"))
            assertEquals(listOf(LinuxProotProbe.Mode.NORMAL, LinuxProotProbe.Mode.COMPAT), runner.modesTried)
            assertEquals(listOf(false, true), stages)
            assertTrue(NodeCompatState.prootCompat(rootfs))
            assertTrue(
                SetupStepRetry.effectiveCompat(
                    requestedCompat = false,
                    markerPresent = NodeCompatState.prootCompat(rootfs),
                ),
            )
        }

    @Test
    fun `B-SETUP-046 a shell that is not root in both modes stops with one plain failure`() {
        withRootfs { rootfs ->
            val runner = FakeProbeRunner(rootfs) { _, _, _ -> LinuxProotProbe.Attempt.NotRoot(10123) }

            val result = LinuxProotProbe.run(runner = runner)

            assertTrue("expected Failed, got $result", result is LinuxProotProbe.Result.Failed)
            val failed = result as LinuxProotProbe.Result.Failed
            assertEquals(LinuxProotProbe.NOT_ROOT_FAILURE, failed.failure)
            assertTrue(failed.detailLine, failed.detailLine.contains("normal=uid 10123"))
            assertTrue(failed.detailLine, failed.detailLine.contains("compat=uid 10123"))
            assertEquals(listOf(LinuxProotProbe.Mode.NORMAL, LinuxProotProbe.Mode.COMPAT), runner.modesTried)
            assertFalse(NodeCompatState.prootCompat(rootfs))
            assertFalse(SetupStepRetry.interrupted(failed.failure))
        }
        withRootfs { rootfs ->
            val state = File(rootfs, NodeCompatState.STATE_PATH).apply { parentFile.mkdirs() }
            state.writeText("single\nproot-compat\n")
            val runner = FakeProbeRunner(rootfs) { mode, _, _ ->
                check(mode == LinuxProotProbe.Mode.COMPAT) { "normal probe must be skipped when marker exists" }
                LinuxProotProbe.Attempt.NotRoot(10123)
            }

            val result = LinuxProotProbe.run(runner = runner)

            assertTrue("expected Failed, got $result", result is LinuxProotProbe.Result.Failed)
            val failed = result as LinuxProotProbe.Result.Failed
            assertEquals(LinuxProotProbe.NOT_ROOT_FAILURE, failed.failure)
            assertTrue(failed.detailLine, failed.detailLine.contains("marker present"))
            assertTrue(failed.detailLine, failed.detailLine.contains("compat=uid 10123"))
            assertEquals(listOf(LinuxProotProbe.Mode.COMPAT), runner.modesTried)
            assertEquals("single\nproot-compat\n", state.readText())
        }
    }
}
