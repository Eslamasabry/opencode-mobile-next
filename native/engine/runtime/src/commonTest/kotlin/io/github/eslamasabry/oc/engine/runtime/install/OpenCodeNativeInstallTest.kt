package io.github.eslamasabry.oc.engine.runtime.install

import io.github.eslamasabry.oc.engine.runtime.bridge.BuiltinScriptTexts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Port of the script-text facts of test/opencode_native_install_test.dart (the runs are in desktopTest). */
class OpenCodeNativeInstallTest {
    @Test
    fun `B-LINUX-111 the production script picks the pinned archive for each CPU, checks it before unpacking, and uses no npm`() {
        val script = OpenCodeInstallScripts.nativeInstall()
        val pins = OpenCodePins.pinned
        val arm = script.lines().single { it.trim().startsWith("aarch64|arm64)") }
        val x64 = script.lines().single { it.trim().startsWith("x86_64|amd64)") }
        assertTrue(pins.arm64.url in arm && pins.arm64.sha256 in arm)
        assertTrue(pins.x64.url in x64 && pins.x64.sha256 in x64)
        assertTrue(script.indexOf("oc_download \"\$oc_url\" \"\$oc_file\" \"\$oc_sha\"") < script.indexOf("oc_untar"))
        assertTrue(script.indexOf("oc_download") >= 0)
        assertNull(Regex("^[^#\\n]*\\bnpm\\s", RegexOption.MULTILINE).find(script), "no npm command at all")
        assertNull(Regex("curl[^\\n]*\\|\\s*(ba)?sh").find(script))
        // The pins scripts/host/ubuntu-opencode.sh carries, and baseline x64.
        assertEquals("2.5.1", ManagedRuntime.OpenCode2.pinnedVersion)
        assertEquals("c9d41425539eb25d55270ef97ab8ea24275f533d34d2eb08ce7101fb41207b14", OpenCodePins.v2Arm64.sha256)
        assertEquals("a8899a01c7a10c1d57d03796091e43d1d72d748b6b817c9b4806e83378e0ab53", OpenCodePins.v2X64.sha256)
        assertEquals(
            "https://registry.npmjs.org/@opencode/cli-linux-x64-baseline/-/cli-linux-x64-baseline-2.5.1.tgz",
            OpenCodePins.v2X64.url,
        )
        assertEquals(
            "https://registry.npmjs.org/@opencode/cli-linux-arm64/-/cli-linux-arm64-2.5.1.tgz",
            OpenCodePins.v2Arm64.url,
        )
        assertEquals("package/bin/opencode", OpenCodePins.v2Arm64.member)
        assertEquals("package/bin/opencode", OpenCodePins.v2X64.member)
        // Another version is not installed from an unpinned file.
        val other = OpenCodeInstallScripts.nativeInstall(version = "1.18.30")
        assertTrue(OpenCodeInstallFailure.Unpinned.line in other && "exit 64" in other)
        assertFailsWith<IllegalArgumentException> { OpenCodeInstallScripts.nativeInstall(version = "2.2.5; rm -rf /") }
    }

    @Test
    fun `B-LINUX-111 the start probe hands the server password to curl on stdin, never as an argument`() {
        // Flutter 2.1.1 (c4a340f43, lib/builtin/setup/components.dart): any process of the app's user can read a
        // process argument, so the probe's password reaches curl as config on stdin (printf is a shell builtin).
        val script = OpenCodeInstallScripts.nativeInstall()
        assertFalse("-u \"opencode:" in script, "the password is never a curl argument")
        assertTrue("printf 'user = \"opencode:%s\"\\n' \"\$oc_pw\" | curl -K - -s --max-time 3" in script)
        assertTrue(
            "case \"\$oc_code\" in 200) oc_alive && oc_started=1 ;; esac" in script,
            "a 401 never proves a start",
        )
    }

    @Test
    fun `B-LINUX-111 the in-app component uses the native install`() {
        val builtin = OpenCodeInstallScripts.component()
        assertEquals(OpenCodeInstallScripts.nativeInstall(), builtin.installScript)
        assertEquals(OpenCodeInstallScripts.nativeCheck(), builtin.checkScript)
        // The check only passes for the pinned native program behind the link.
        assertTrue("[ \"\$(readlink -f \"\$oc_bin\")\" = '/opt/opencode2/bin/opencode2' ]" in builtin.checkScript)
        assertTrue(builtin.checkScript.startsWith(InstallPrelude.COMPONENT_UPDATE))
    }

    @Test
    fun `B-LINUX-111 npm installs that remain allow exactly their own package's install scripts`() {
        val text = BuiltinScriptTexts.UBUNTU_SETUP
        assertTrue("--allow-scripts=\"\$main_package\"" in text)
        assertFalse("main_package=opencode-ai" in text)
        assertTrue("main_package=@opencode/cli" in text)
    }

    @Test
    fun `B-LINUX-112 each failure ends with its own reason, worded by the setup page`() {
        assertEquals(OpenCodeInstallReason.NoProgram, OpenCodeInstallReason.of(OpenCodeInstallFailure.NoProgram.line))
        assertEquals(OpenCodeInstallReason.WontRun, OpenCodeInstallReason.of(OpenCodeInstallFailure.WontRun.line))
        assertEquals(OpenCodeInstallReason.NoStart, OpenCodeInstallReason.of(OpenCodeInstallFailure.NoStart.line))
        assertEquals(
            OpenCodeInstallReason.Checksum,
            OpenCodeInstallReason.of("[oc] The download did not match its checksum and was deleted: http://x/a.tgz"),
        )
        assertEquals(OpenCodeInstallReason.Other, OpenCodeInstallReason.of("[oc] OpenCode could not finish updating. Run setup again."))
        val script = OpenCodeInstallScripts.nativeInstall()
        for (failure in listOf(OpenCodeInstallFailure.NoProgram, OpenCodeInstallFailure.WontRun, OpenCodeInstallFailure.NoStart)) {
            assertTrue("oc_fail \"${failure.line}\"" in script, failure.name)
        }
        // A failure after activation restores both the program folder and its link before saying so.
        val restore = script.substringAfter("oc_activation_failed() {").substringBefore("}\n")
        assertTrue("oc_update_recover \"\$oc_dir\"" in restore && "oc_update_recover \"\$oc_link\"" in restore)
    }
}
