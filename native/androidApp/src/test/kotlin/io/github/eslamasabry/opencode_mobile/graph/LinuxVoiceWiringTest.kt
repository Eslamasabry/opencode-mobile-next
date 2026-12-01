package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.engine.runtime.host.RuntimePhase
import io.github.eslamasabry.oc.engine.runtime.server.ProbeAnswer
import io.github.eslamasabry.oc.feature.linux.host.LinuxPresence
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** P12-FIX-LINUX-VOICE: rootfs discovery, the phone-server scripts and the status/failure mapping of LinuxVoiceWiring. */
class LinuxVoiceWiringTest {
    private fun filesDir(): File = Files.createTempDirectory("oc-files").toFile().also { it.deleteOnExit() }

    /** The layout the Flutter app's setup leaves: files/linux/ubuntu (rootfs), files/linux/ubuntu.ready, /root/projects. */
    private fun flutterInstall(files: File): File {
        val rootfs = File(files, "linux/ubuntu").apply { mkdirs() }
        File(rootfs, "root/projects/my-app").mkdirs()
        File(files, "linux/ubuntu.ready").writeText("")
        return rootfs
    }

    @Test
    fun `B-MIGR-008 the Flutter-installed rootfs and ready marker and projects are found in place`() {
        val files = filesDir()
        flutterInstall(files)
        assertEquals(LinuxPresence.Ready, BuiltinDiscovery.presence(files))
        assertEquals(File(files, "linux/ubuntu"), BuiltinDiscovery.rootfs(files))
        assertTrue(File(BuiltinDiscovery.projects(files), "my-app").isDirectory)
    }

    @Test
    fun `B-MIGR-008 no install or a rootfs without its ready marker offers setup instead`() {
        val empty = filesDir()
        assertEquals(LinuxPresence.NotInstalled, BuiltinDiscovery.presence(empty))
        val half = filesDir()
        File(half, "linux/ubuntu").mkdirs() // an interrupted setup: the marker is written last
        assertEquals(LinuxPresence.NotInstalled, BuiltinDiscovery.presence(half))
        val markerOnly = filesDir()
        File(markerOnly, "linux").mkdirs()
        File(markerOnly, "linux/ubuntu.ready").writeText("")
        assertEquals(LinuxPresence.NotInstalled, BuiltinDiscovery.presence(markerOnly))
    }

    @Test
    fun `B-LINUX-008 setup json running is a running setup and anything else is not`() {
        assertTrue(BuiltinDiscovery.setupRunning("""{"jobId":"j","state": "running","percent":12}"""))
        assertFalse(BuiltinDiscovery.setupRunning("""{"jobId":"j","state":"done"}"""))
        assertFalse(BuiltinDiscovery.setupRunning(null))
    }

    @Test
    fun `B-LINUX-023 the in-app server has its own port and binds loopback and reads the password from the root-only file`() {
        val script = PhoneServerScripts.server()
        assertEquals(io.github.eslamasabry.opencode_mobile.BuildConfig.PHONE_SERVER_PORT, PhoneServerScripts.PORT)
        assertTrue(script.endsWith("exec opencode2 serve --hostname 127.0.0.1 --port ${PhoneServerScripts.PORT}\n"))
        // Node.js the server starts keeps this phone's saved safe mode (#117).
        assertTrue(
            script.contains(
                io.github.eslamasabry.oc.engine.runtime.setup.registry.NodeCompatScripts.SERVER_ENV +
                    "exec opencode2 serve"
            )
        )
        assertTrue("cd /root/projects\n" in script)
        assertTrue("[ -s /root/.oc-builtin/server.password ] ||" in script)
        assertTrue("export OPENCODE_SERVER_USERNAME=opencode\n" in script)
        assertTrue("export XDG_DATA_HOME=/root/.oc-opencode2/data\n" in script)
        assertTrue(") || exit 74\n" in script, "the OpenCode 1 history copy must block a start that would lose chats")
    }

    @Test
    fun `B-LINUX-023 the in-app server script exports OPENCODE_ENABLE_EXA before it serves, isolation kept`() {
        val script = PhoneServerScripts.server()
        val flag = "\nexport OPENCODE_ENABLE_EXA=true\n"
        val serverEnv = io.github.eslamasabry.oc.engine.runtime.setup.registry.NodeCompatScripts.SERVER_ENV
        assertTrue(flag in script, "websearch stays off without OPENCODE_ENABLE_EXA=true (issue 169)")
        assertTrue(script.indexOf(flag) < script.indexOf("exec opencode2 serve"), "exported before the server starts")
        val isolation =
            listOf(
                "unset OPENCODE_CONFIG OPENCODE_CONFIG_CONTENT\n",
                "export XDG_DATA_HOME=/root/.oc-opencode2/data\n",
                "export XDG_CACHE_HOME=/root/.oc-opencode2/cache\n",
                "export XDG_STATE_HOME=/root/.oc-opencode2/state\n",
                "export XDG_CONFIG_HOME=/root/.oc-opencode2/config\n",
                "export OPENCODE_CONFIG_DIR=/root/.oc-opencode2/config/opencode\n",
                "export OPENCODE_DB=/root/.oc-opencode2/data/opencode/opencode.db\n",
                "export OPENCODE_SERVER_USERNAME=opencode\n",
                ") || exit 74\n",
                serverEnv + "exec opencode2 serve",
            )
        for (line in isolation) assertTrue(line in script, line)
    }

    @Test
    fun `B-LINUX-024 every phone-server script parses as shell`() {
        val sh = File("/bin/sh")
        if (!sh.canExecute()) return
        for (script in listOf(PhoneServerScripts.server())) {
            val p = ProcessBuilder(sh.path, "-n").redirectErrorStream(true).start()
            p.outputStream.use { it.write(script.toByteArray()) }
            val output = p.inputStream.bufferedReader().readText()
            assertEquals(0, p.waitFor(), output)
        }
    }

    @Test
    fun `B-LINUX-037 the probe reads 2xx as answered and 401 as our password refused and anything else as no answer`() {
        assertEquals(ProbeAnswer.Answered, PhoneServerScripts.answer(200))
        assertEquals(ProbeAnswer.NeedsPassword, PhoneServerScripts.answer(401))
        assertEquals(ProbeAnswer.NoAnswer, PhoneServerScripts.answer(503))
        assertEquals(ProbeAnswer.NoAnswer, PhoneServerScripts.answer(null))
        assertEquals(listOf("/api/health", "/api/info", "/global/health"), PhoneServerScripts.PROBE_PATHS)
    }

    @Test
    fun `B-LINUX-020 status reads installed, running, port and uptime, and a stopped server shows no port`() {
        val running = runtimeStatusOf(installed = true, installing = false, serverRunning = true, port = 4097, uptimeMs = 5_000, services = listOf("server"))
        assertTrue(running.installed)
        assertEquals(RuntimePhase.Ready, running.phase)
        assertEquals(4097, running.serverPort)
        assertEquals(5.seconds, running.serverUptime)
        val stopped = runtimeStatusOf(installed = true, installing = false, serverRunning = false, port = 4097, uptimeMs = null, services = emptyList())
        assertNull(stopped.serverPort)
        assertEquals(RuntimePhase.Installing, runtimeStatusOf(true, true, false, null, null, emptyList()).phase)
        assertEquals(RuntimePhase.Idle, runtimeStatusOf(false, false, false, null, null, emptyList()).phase)
    }

    @Test
    fun `B-LINUX-092 runtime refusals classify without their text`() {
        fun problem(message: String) = (classifyRuntime(IllegalStateException(message)) as Failure.Runtime).problem
        assertEquals(RuntimeProblem.SlotBusy, problem("Another phone task is running"))
        assertEquals(RuntimeProblem.NotInstalled, problem("Ubuntu is not installed yet"))
        assertEquals(RuntimeProblem.Installing, problem("Finish or cancel setup before removing the runtime"))
        assertEquals(RuntimeProblem.Generic, problem("secret /root path"))
        val details = (classifyRuntime(IllegalStateException("secret /root path")) as Failure.Runtime).details
        assertEquals("IllegalStateException", details?.text)
    }

    @Test
    fun `B-LINUX-025 a lost phone-server password is replaced by 32 random bytes in base64url`() {
        val first = PhoneServerScripts.newPassword(java.util.Random(1))
        val second = PhoneServerScripts.newPassword(java.util.Random(2))
        assertEquals(43, first.length)
        assertTrue(first.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertFalse(first == second)
    }

    @Test
    fun `B-LINUX-034 B-093 a refresh asks a running server whoever started it, so This phone never stays on Checking`() =
        kotlinx.coroutines.test.runTest {
            val asked = mutableListOf<String>()
            val probe: suspend (String) -> ProbeAnswer = { asked += it; ProbeAnswer.Answered }
            assertEquals(ProbeAnswer.Answered, PhoneServerScripts.refreshedProbe(true, "pw", probe))
            assertEquals(listOf("pw"), asked, "one authenticated probe with the profile's password")
            assertNull(PhoneServerScripts.refreshedProbe(false, "pw", probe), "a stopped server has no answer")
            assertNull(PhoneServerScripts.refreshedProbe(true, null, probe), "no profile, no probe")
            assertEquals(1, asked.size)
            val refused: suspend (String) -> ProbeAnswer = { ProbeAnswer.NeedsPassword }
            assertEquals(ProbeAnswer.NeedsPassword, PhoneServerScripts.refreshedProbe(true, "old", refused))
        }
}
