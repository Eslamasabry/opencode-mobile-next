package io.github.eslamasabry.oc.engine.runtime.install

import io.github.eslamasabry.oc.engine.runtime.components.runShell
import io.github.eslamasabry.oc.engine.runtime.components.shellOnPath
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Issue #164 on the path the phone runs: [InstallPrelude.SETUP] installs essentials in dash against a dpkg and an
 * apt-get that refuse a caller without root unless they are told to force it. The fakes follow AptRepairScriptTest
 * (`§` stands for `$`): each one appends its name and its arguments to `$TEST_LOG`.
 */
class InstallPreludeDpkgRootTest {
    private lateinit var temporary: File
    private lateinit var environment: Map<String, String>

    private fun script(text: String) = text.replace("§", "$")

    /** An executable `#!/bin/sh` fake named [name] in [bin], running [body] with the real shell. */
    private fun fake(bin: File, name: String, body: String) {
        File(bin, name).apply {
            writeText(script(body))
            setExecutable(true, false)
        }
    }

    @BeforeTest
    fun setUp() {
        temporary = Files.createTempDirectory("oc-install-prelude-").toFile()
        val bin = File(temporary, "bin").apply { mkdir() }
        val lists = File(temporary, "lists").apply { mkdir() }
        File(lists, "test_Packages").writeText("")
        File(temporary, "stamp").writeText("")
        fake(
            bin,
            "dpkg",
            """#!/bin/sh
printf 'dpkg %s\n' "§*" >> "§TEST_LOG"
saw_force_not_root=0
while [ "§{1:-}" = --force-not-root ]; do
  saw_force_not_root=1
  shift
done
case "§1" in
  --configure)
    if [ "§saw_force_not_root" = 0 ]; then
      echo 'dpkg: error: requested operation requires superuser privilege' >&2
      exit 2
    fi ;;
  -s)
    echo 'Status: install ok installed' ;;
esac
exit 0
""",
        )
        fake(
            bin,
            "apt-get",
            """#!/bin/sh
printf 'apt-get %s\n' "§*" >> "§TEST_LOG"
case " §* " in
  *'Dpkg::Options::=--force-not-root'*) exit 0 ;;
esac
echo 'dpkg: error: requested operation requires superuser privilege' >&2
exit 100
""",
        )
        fake(
            bin,
            "dpkg-query",
            """#!/bin/sh
printf 'dpkg-query %s\n' "§*" >> "§TEST_LOG"
exit 0
""",
        )
        environment =
            mapOf(
                "PATH" to "${bin.path}:/usr/bin:/bin",
                "OC_APT_STAMP" to File(temporary, "stamp").path,
                "OC_APT_LISTS" to lists.path,
                "TEST_LOG" to File(temporary, "calls").path,
            )
    }

    @AfterTest
    fun tearDown() {
        temporary.deleteRecursively()
    }

    @Test
    fun `B-LINUX-181 dash installs essentials in normal mode when dpkg needs force-not-root`() {
        val dash =
            assertNotNull(shellOnPath("dash"), "dash is needed: the phone runs these scripts with Ubuntu's /bin/sh")
        val result =
            runShell(
                dash,
                "set -eu\n" + InstallPrelude.withPrelude("oc_apt_install test-package\necho FINISHED"),
                environment,
            )
        val all = "${result.stdout}\n${result.stderr}"
        assertEquals(0, result.exitCode, all)
        assertTrue("FINISHED" in result.stdout, all)
        assertFalse("requires superuser privilege" in all, all)
        assertFalse("[oc] Details: dpkg --audit" in all, all)
    }

    @Test
    fun `B-LINUX-181 the install prelude forces dpkg and apt past the root check`() {
        assertTrue(
            InstallPrelude.SETUP.contains("dpkg --force-not-root \"\$@\""),
            "dpkg must run with --force-not-root",
        )
        assertTrue(
            InstallPrelude.SETUP.contains("-o Dpkg::Options::=--force-not-root"),
            "apt-get must run with -o Dpkg::Options::=--force-not-root",
        )
        // The lookbehind leaves `oc_dpkg --configure -a` and the quoted 'dpkg --configure -a' label alone.
        assertFalse(
            Regex("""(?<![_'])dpkg --configure -a""").containsMatchIn(InstallPrelude.SETUP),
            "a bare dpkg --configure -a is left",
        )
    }
}
