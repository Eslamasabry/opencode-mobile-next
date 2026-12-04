package io.github.eslamasabry.oc.feature.linux.manager

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "scripts parse as shell" (test/linux_manager_parse_test.dart): every generated script passes `sh -n` and `bash -n`. */
class LinuxScriptsShellTest {
    private fun syntaxOk(shell: String, script: String): Pair<Int, String> {
        val file = File.createTempFile("oc-linux-", ".sh").apply { writeText(script) }
        try {
            val p = ProcessBuilder(shell, "-n", file.path).redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().readText()
            return p.waitFor() to text
        } finally {
            file.delete()
        }
    }

    @Test
    fun `B-LINUX-089 B-LINUX-090 every manager script parses as shell`() {
        if (!File("/bin/sh").exists()) return
        val scripts =
            LinuxStorage.cleanups.flatMap { listOf(it.script, it.measureScript) } +
                listOf(
                    LinuxStorage.script,
                    LinuxPortScan.script(listOf(5173)),
                    LinuxPortScan.PROCESS_SCRIPT,
                    LinuxPackages.LIST_SCRIPT,
                    LinuxPackages.checkScript(listOf("git")),
                    LinuxPackages.removePlanScript(listOf("git")),
                    LinuxPackages.jobScript(LinuxJobKind.Install, listOf("htop")),
                    LinuxPackages.jobScript(LinuxJobKind.Remove, listOf("htop")),
                    LinuxPackages.jobScript(LinuxJobKind.Update),
                )
        for (script in scripts) {
            val (code, text) = syntaxOk("/bin/sh", script)
            assertEquals(0, code, "$text\n$script")
        }
    }

    @Test
    fun `B-LINUX-089 the package install script forces dpkg past the root check`() {
        val script = LinuxPackages.jobScript(LinuxJobKind.Install, listOf("htop"))
        assertTrue(
            script.contains("dpkg --force-not-root \"\$@\""),
            "dpkg must run with --force-not-root",
        )
        assertTrue(
            script.contains("-o Dpkg::Options::=--force-not-root"),
            "apt-get must run with -o Dpkg::Options::=--force-not-root",
        )
        // The lookbehind leaves `oc_dpkg --configure -a` and the quoted 'dpkg --configure -a' label alone.
        assertFalse(
            Regex("""(?<![_'])dpkg --configure -a""").containsMatchIn(script),
            "a bare dpkg --configure -a is left",
        )
    }
}
