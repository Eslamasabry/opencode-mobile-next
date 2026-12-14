package io.github.eslamasabry.oc.engine.runtime.bridge

import io.github.eslamasabry.oc.core.common.getOrNull
import io.github.eslamasabry.oc.engine.runtime.setup.registry.NodeCompatScripts
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The script checks that need a real shell (port of `every script parses as shell` and `project folders` of
 * test/builtin_linux_test.dart). JVM only: commonTest cannot start processes. Each test passes vacuously on a machine
 * without `sh`, `bash` or `git` (never on the Linux CI and dev machines, which have all three).
 */
class BuiltinScriptsShellTest {
    private data class Run(val exitCode: Int, val stdout: String, val stderr: String)

    private fun has(tool: String): Boolean =
        System.getenv("PATH").orEmpty().split(File.pathSeparator).any { File(it, tool).canExecute() }

    private fun run(vararg command: String, cwd: File? = null): Run {
        val process = ProcessBuilder(*command).apply { cwd?.let(::directory) }.start()
        process.outputStream.close()
        val out = process.inputStream.bufferedReader().readText()
        val err = process.errorStream.bufferedReader().readText()
        check(process.waitFor(60, TimeUnit.SECONDS)) { "timed out: ${command.first()}" }
        return Run(process.exitValue(), out, err)
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test
    fun `B-LINUX-024 every script parses as shell`() {
        if (!has("sh") || !has("bash")) return
        val scripts =
            mapOf(
                "install" to BuiltinScripts.installOpenCodeScript(OpenCodeRuntime.OpenCode2).getOrNull()!!,
                "server" to BuiltinScripts.serverScript(OpenCodeRuntime.OpenCode2).getOrNull()!!,
                "password" to BuiltinScripts.writePasswordScript(),
                "version" to BuiltinScripts.versionScript(OpenCodeRuntime.OpenCode2),
                "list" to BuiltinScripts.listProjectsScript(),
                "exists" to BuiltinScripts.folderExistsScript("/root/projects/a b"),
                "create" to BuiltinScripts.createFolderScript("/root/projects/it's")!!,
                "repoState" to BuiltinScripts.repoStateScript("/root/projects/it's")!!,
                "firstCommit" to BuiltinScripts.firstCommitScript("/root/projects/it's")!!,
            )
        for ((name, script) in scripts) {
            val result = run("sh", "-n", "-c", script)
            assertEquals(0, result.exitCode, "$name: ${result.stderr}")
        }
        // The heredoc body itself is bash (arrays), not sh.
        val body = run("bash", "-n", "-c", BuiltinScriptTexts.UBUNTU_SETUP)
        assertEquals(0, body.exitCode, body.stderr)
    }

    @Test
    fun `B-LINUX-024 project folder create makes a git project once and list and exists read them back`() {
        if (!has("sh") || !has("git")) return
        val root = Files.createTempDirectory("oc-projects-").toFile()
        val other = Files.createTempDirectory("oc-bare-").toFile()
        try {
            // A quote in the path proves the quoting, not just the happy path.
            val path = "${root.path}/it's-new"
            fun sh(script: String) = run("sh", "-c", script)

            assertEquals(1, sh(BuiltinScripts.folderExistsScript(path)).exitCode)
            val created = sh(BuiltinScripts.createFolderScript(path)!!)
            assertEquals(0, created.exitCode, created.stderr)
            assertEquals("created $path\n", created.stdout)
            assertTrue(File("$path/.git").exists())
            // A new project has its first commit.
            assertEquals("ready\n", sh(BuiltinScripts.repoStateScript(path)!!).stdout)
            val bare = File(other, "bare").apply { mkdirs() }
            run("git", "init", "-q", bare.path)
            assertEquals("empty\n", sh(BuiltinScripts.repoStateScript(bare.path)!!).stdout)
            assertEquals("notgit\n", sh(BuiltinScripts.repoStateScript("${root.path}/nope")!!).stdout)
            assertEquals(0, sh(BuiltinScripts.folderExistsScript(path)).exitCode)

            assertEquals("exists $path\n", sh(BuiltinScripts.createFolderScript(path)!!).stdout)

            File(root, ".cache").mkdirs()
            val listed = sh(BuiltinScripts.listProjectsScript().replace(BuiltinScripts.PROJECTS_DIR, root.path))
            assertEquals(listOf("it's-new"), BuiltinScripts.parseProjectList(listed.stdout))
        } finally {
            root.deleteRecursively()
            other.deleteRecursively()
        }
    }

    /**
     * The shared texts and the two composed scripts, pinned to the SHA-256 of the Flutter constants they port (computed
     * from lib/ at the port). A deliberate change to a text updates its hash here with it.
     */
    @Test
    fun `B-LINUX-024 the shared setup text and the scripts made from it only change on purpose`() {
        assertEquals(3014, BuiltinScriptTexts.UBUNTU_SETUP.length)
        // One comparison of every hash, so a deliberate change shows all the new values at once.
        // The composed install script carries OC_REQUESTED_VERSION: its hash moves with each OpenCode pin
        // (2.2.5 -> 2.2.6 93fcf4049, 2.2.6 -> 2.3.2 8a9d7393b6, 2.3.2 -> 2.4.3 for 3.0.4, 2.4.3 -> 2.5.1);
        // FAST_PREREQUISITES carries the Node pin (v24.22.2 -> v24.22.3 c1cc690966, v24.22.3 -> v24.23.0 for 3.0.4);
        // the texts that hold the install's logic do not change.
        // Hashed at Flutter's port (BuiltinLinux.serverPort = 4097) so the server script stays the Flutter script byte
        // for byte; only the port differs on native, whose default is 4098 (abf07acb1) and follows the flavor's choice.
        // The Node safe-mode exports (#117, Flutter fix/117-adapt) are outside the hashed 2.1.4 text.
        val expected =
            mapOf(
                "UBUNTU_SETUP" to "c777eea3f666671ba72c4a130dfec804dd2766ce3336056771fa776eee541b10",
                "HISTORY_COPY" to "b14970782f0daaaeccb46365605ca14abdced821b839ba33da960a58163cd1c1",
                "PHONE_CONTEXT" to "8e06d46d604a993e196664dae531f06af56050e08d2de2a1c2beeebad2888352",
                "FAST_PREREQUISITES" to "ebdbbbe270570834433dd1ae7aaf7fcd13cda9e8efd88ad7ec47872cf34a3f3e",
                "install" to "134c1c5343b13ae7cca26c8da518c62b6b31ffef0e699f5e82a6c5389700f279",
                "server" to "deac5091b852089a39d1a3ae9c115acb0a40436ad416012435b9fa7d86592fda",
            )
        val actual =
            mapOf(
                "UBUNTU_SETUP" to sha256(BuiltinScriptTexts.UBUNTU_SETUP),
                "HISTORY_COPY" to sha256(BuiltinScriptTexts.HISTORY_COPY),
                "PHONE_CONTEXT" to sha256(BuiltinScriptTexts.PHONE_CONTEXT),
                "FAST_PREREQUISITES" to sha256(BuiltinScriptTexts.FAST_PREREQUISITES),
                "install" to sha256(BuiltinScripts.installOpenCodeScript().getOrNull()!!),
                "server" to
                    sha256(
                        BuiltinScripts.serverScript(port = 4097).getOrNull()!!
                            .replace(NodeCompatScripts.SERVER_ENV, "")
                    ),
            )
        val changed = actual.filter { (name, hash) -> expected[name] != hash }
        assertTrue(changed.isEmpty(), "changed:" + changed.entries.joinToString("") { " ${it.key}=${it.value}" })
        assertEquals(
            BuiltinScripts.serverScript(port = 4097).getOrNull()!!.replace("--port 4097\n", "--port 4098\n"),
            BuiltinScripts.serverScript().getOrNull()!!,
        )
    }
}
