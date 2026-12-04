package io.github.eslamasabry.oc.engine.agents.scripts

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Port of test/claude_install_script_test.dart against [ClaudeScripts] and [SetupPrelude]. */
class ClaudeInstallScriptTest {
    private lateinit var temp: File

    @BeforeTest
    fun setUp() {
        temp = tempDir("claude-install-")
    }

    @AfterTest
    fun tearDown() {
        temp.deleteRecursively()
    }

    private fun isolatedScript() = ClaudeScripts.install
        .replace("/opt/oc-claude", "${temp.path}/install")
        .replace("/usr/local/bin", "${temp.path}/bin")

    private fun binSh(script: String) = run(listOf("/bin/sh", "-c", script))

    @Test
    fun `B-LINUX-053 both ABIs request the exact pinned glibc payload`() {
        for ((uname, expected) in mapOf("aarch64" to ("arm64" to ClaudeScripts.ARM64_SHA256), "x86_64" to ("x64" to ClaudeScripts.X64_SHA256))) {
            val result = binSh(
                "${SetupPrelude.with("")}\n" +
                    "uname() { echo $uname; }\n" +
                    "getconf() { echo 'glibc 2.39'; }\n" +
                    "oc_stage() { :; }\n" +
                    "oc_download() { printf '%s\\n' \"\$1\" \"\$3\"; return 23; }\n" +
                    "${isolatedScript()}\n",
            )
            assertEquals(23, result.exitCode, result.stderr)
            assertTrue("/2.1.333/linux-${expected.first}/claude" in result.stdout, result.stdout)
            assertTrue(expected.second in result.stdout)
            assertFalse(File("${temp.path}/bin/claude").exists())
        }
    }

    @Test
    fun `B-LINUX-053 bad checksum never executes payload or replaces previous install`() {
        val previous = File("${temp.path}/install/claude")
        previous.parentFile.mkdirs()
        previous.writeText("previous")
        val result = binSh(
            "${SetupPrelude.with("")}\n" +
                "uname() { echo aarch64; }\n" +
                "getconf() { echo 'glibc 2.39'; }\n" +
                "# Exercise real oc_download checksum handling without any network request.\n" +
                "curl() {\n" +
                "  case \"\$1\" in\n" +
                "    -fsSIL) printf 'Content-Length: 1\\n' ;;\n" +
                "    *) printf '#!/bin/sh\\ntouch ${temp.path}/executed\\n' > \"\$oc_file\" ;;\n" +
                "  esac\n" +
                "}\n" +
                "${isolatedScript()}\n",
        )
        assertNotEquals(0, result.exitCode)
        assertTrue("did not match its checksum" in result.stderr, result.stderr)
        assertFalse(File("${temp.path}/executed").exists())
        assertEquals("previous", previous.readText())
        assertFalse(File("${temp.path}/install/claude.new").exists())
    }

    @Test
    fun `B-LINUX-053 unsupported architecture fails before downloading`() {
        val result = binSh("uname() { echo riscv64; }; ${isolatedScript()}")
        assertNotEquals(0, result.exitCode)
        assertTrue("requires ARM64 or x64 Ubuntu" in result.stderr)
        assertFalse(File("${temp.path}/install").exists())
    }

    private fun update(activeFails: Boolean) {
        val previous = File("${temp.path}/install/claude").also { it.parentFile.mkdirs(); it.writeText("previous") }
        File("${temp.path}/bin").mkdirs()
        link("${temp.path}/bin/claude", previous.path)
        val failing = if (activeFails) "case \"\$0\" in\n  *.new) ;;\n  *) exit 44 ;;\nesac" else ""
        val result = binSh(
            "${SetupPrelude.with("")}\n" +
                "uname() { echo aarch64; }\n" +
                "getconf() { echo 'glibc 2.39'; }\n" +
                "oc_download() {\n" +
                "  cat > \"\$2\" <<'CLAUDE_FIXTURE'\n" +
                "#!/bin/sh\n" +
                "$failing\n" +
                "echo '${ClaudeScripts.VERSION} (Claude Code)'\n" +
                "CLAUDE_FIXTURE\n" +
                "}\n" +
                "${isolatedScript()}\n",
        )
        val link = "${temp.path}/bin/claude"
        if (activeFails) {
            assertNotEquals(0, result.exitCode)
            assertTrue("Claude could not finish updating. Run setup again." in result.stderr, result.stderr)
            assertEquals("previous", previous.readText())
        } else {
            assertEquals(0, result.exitCode, result.stderr)
            assertEquals("previous", File("${previous.path}.oc-good").readText())
            assertEquals(previous.path, linkTarget("$link.oc-good"))
            assertFalse(exists("${previous.path}.oc-pending"))
            assertFalse(exists("$link.oc-pending"))
        }
        assertEquals(previous.path, linkTarget(link))
    }

    @Test
    fun `B-LINUX-053 successful Claude update retains the previous good generation`() = update(activeFails = false)

    @Test
    fun `B-LINUX-053 activated Claude failure restores program and command link`() = update(activeFails = true)

    @Test
    fun `B-LINUX-053 the agents prelude forces dpkg past the root check`() {
        val prelude = SetupPrelude.with("")
        assertTrue(
            prelude.contains("dpkg --force-not-root \"\$@\""),
            "dpkg must run with --force-not-root",
        )
        assertTrue(
            prelude.contains("-o Dpkg::Options::=--force-not-root"),
            "apt-get must run with -o Dpkg::Options::=--force-not-root",
        )
        // The lookbehind leaves `oc_dpkg --configure -a` and the quoted 'dpkg --configure -a' label alone.
        assertFalse(
            Regex("""(?<![_'])dpkg --configure -a""").containsMatchIn(prelude),
            "a bare dpkg --configure -a is left",
        )
    }

    /**
     * The #164 change to the released prelude: every dpkg call runs with --force-not-root and a refused dpkg ends on
     * a plain line. Each swap must hit the released text exactly [count] times; the rest stays byte for byte.
     */
    private fun withDpkgRightsFix(released: String): String {
        val retryLine = "'Package repair could not finish. Retry setup to repair the interrupted installation.'"
        val probe =
            "  oc_apt_probe_rc=0\n" +
                "  oc_apt_probe=\$(oc_dpkg --configure -a 2>&1) || oc_apt_probe_rc=\$?\n" +
                "  if [ \"\$oc_apt_probe_rc\" != 0 ]; then\n" +
                "    if oc_dpkg_refused \"\$oc_apt_probe\"; then\n" +
                "      oc_dpkg_refused_failure \"\$oc_apt_probe_rc\" 'dpkg --configure -a' " +
                "\"\$oc_apt_probe\" || return\n" +
                "    fi\n"
        val auditVerdict = "  fi\n  if [ \"\$oc_apt_audit_rc\" != 0 ] || [ -n \"\$oc_apt_audit\" ]; then\n"
        val refusedAudit =
            "  fi\n  if [ \"\$oc_apt_audit_rc\" != 0 ] && oc_dpkg_refused \"\$oc_apt_audit\"; then\n" +
                "    oc_dpkg_refused_failure \"\$oc_apt_audit_rc\" 'dpkg --audit' \"\$oc_apt_audit\" || return\n" +
                auditVerdict
        val text = SetupPrelude.SETUP_PRELUDE
        val helpers = text.substring(text.indexOf("oc_dpkg() {"), text.indexOf("oc_apt_run() {"))
        val swaps =
            listOf(
                Triple(
                    "apt-get -o APT::Status-Fd=3 \"\$@\"",
                    "apt-get -o APT::Status-Fd=3 -o Dpkg::Options::=--force-not-root \"\$@\"",
                    1,
                ),
                Triple("  dpkg --audit 2>&1 || true\n", "  oc_dpkg --audit 2>&1 || true\n", 1),
                Triple(
                    "  dpkg --configure -a || {\n    oc_apt_failure 1 $retryLine\n    return 1\n  }\n",
                    "  oc_dpkg_configure || return\n",
                    1,
                ),
                Triple("  if ! dpkg --configure -a >/dev/null 2>&1; then\n", probe, 1),
                Triple(
                    "    if dpkg --configure -a; then\n      :\n    else\n      oc_apt_repair_rc=\$?\n" +
                        "      oc_apt_failure \"\$oc_apt_repair_rc\" \\\n        $retryLine || return\n    fi\n",
                    "    oc_dpkg_configure || return\n",
                    1,
                ),
                Triple("\$(dpkg --audit 2>&1)", "\$(oc_dpkg --audit 2>&1)", 2),
                Triple(auditVerdict, refusedAudit, 1),
                Triple("oc_apt_run() {\n", helpers + "oc_apt_run() {\n", 1),
            )
        return swaps.fold(released) { current, (old, new, count) ->
            assertEquals(count, current.split(old).size - 1, "released prelude no longer holds: $old")
            current.replace(old, new)
        }
    }

    @Test
    fun `B-LINUX-053 the ported installer and preludes equal the Flutter source apart from the dpkg rights fix`() {
        // The prelude follows the released app (#117 crash fallbacks), plus the #164 dpkg rights fix.
        val releasedPrelude = releasedDartRawStrings("lib/builtin/setup/setup_scripts.dart").getValue("setupPrelude")
        assertEquals(withDpkgRightsFix(releasedPrelude), SetupPrelude.SETUP_PRELUDE)
        assertEquals(
            releasedDartRawStrings("lib/builtin/setup/component_updates.dart").getValue("componentUpdatePrelude"),
            SetupPrelude.COMPONENT_UPDATE_PRELUDE,
        )
        val dart = releasedDartSource("lib/builtin/setup/claude_scripts.dart")
        val body = Regex("static const install =\\s*'''\\n(.*?)''';", RegexOption.DOT_MATCHES_ALL).find(dart)!!.groupValues[1]
        val evaluated = body.replace("\\$", "\u0001").replace("\\\\", "\\")
            .replace("\$version", ClaudeScripts.VERSION)
            .replace("\$arm64Sha256", ClaudeScripts.ARM64_SHA256)
            .replace("\$x64Sha256", ClaudeScripts.X64_SHA256)
            .replace("\u0001", "$")
        assertEquals(evaluated, ClaudeScripts.install)
        // The pinned version and hashes are native-owned (ClaudeScripts); the 2.1.4 release pinned 2.1.294.
    }
}
