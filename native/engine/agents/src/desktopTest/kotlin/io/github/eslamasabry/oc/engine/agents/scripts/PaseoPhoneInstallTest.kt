package io.github.eslamasabry.oc.engine.agents.scripts

import io.github.eslamasabry.oc.engine.agents.catalog.AgentPins
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private fun sha256Hex(bytes: ByteArray): String = hexSha256(bytes)

private fun hexSha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** The JVM binding of [PaseoLockCodec] (what the app wires on Android). */
internal object JvmPaseoLockCodec : PaseoLockCodec {
    override fun sha256Hex(bytes: ByteArray): String = hexSha256(bytes)

    override fun gzip(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()
}

/** Port of test/paseo_phone_install_test.dart against [PaseoPhoneScripts]. */
class PaseoPhoneInstallTest {
    // The lock the native app ships (NativeAgentSetupJobs opens this asset), not the frozen Flutter app's 0.11.2 copy.
    private val lock = File(repoRoot, "native/androidApp/src/main/${PaseoPhoneScripts.PACKAGE_LOCK_ASSET}").readText()
    private lateinit var temp: File
    private val fixturePayload = "export const pinnedFixture = true;\n"
    private var fixtureCliSha = ""
    private var fixtureCodeTreeSha = ""

    @BeforeTest
    fun setUp() {
        temp = tempDir("paseo-phone-")
    }

    @AfterTest
    fun tearDown() {
        temp.deleteRecursively()
    }

    private fun isolated(script: String) = script.replace("/home/oc", "${temp.path}/oc")

    private fun fixtureScript(script: String) = isolated(script)
        .replace(PaseoPhoneScripts.CODE_TREE_SHA256, fixtureCodeTreeSha)
        .replace(PaseoPhoneScripts.CLI_SHA256, fixtureCliSha)
        .replace(PaseoPhoneScripts.PAYLOAD_SHA256, sha256Hex(fixturePayload.toByteArray()))

    private val directory get() = isolated(PaseoPhoneScripts.INSTALL_DIRECTORY)
    private val parent get() = File(directory).parent
    private val launcher get() = "${temp.path}/oc/.local/bin/paseo"
    private val launcherParent get() = File(launcher).parent
    private val executions get() = "${temp.path}/cli-executed"

    // The copy every phone got first. The order names it exactly; it must not move when a later app bumps the pin.
    private val shippedName = "0.18.2-fd95c1de6d26"
    private val newerVersion = "0.19.0"
    private val newerName = "$newerVersion-0123456789ab"
    private val newerDirectory get() = "$parent/$newerName"
    private val paseoRoot = PaseoPhoneScripts.INSTALL_DIRECTORY.substringBeforeLast('/')

    /**
     * A later app's recipe, built only here: a pin bump moves every place the script names the CURRENT pin (its
     * folder, that folder's quoted name in the prune lists, the version it expects). Nothing else in it changes.
     */
    private fun newerRecipe(script: String) = recipeOf(script, newerName, newerVersion)

    private fun recipeOf(script: String, name: String, version: String) = script
        .replace(PaseoPhoneScripts.INSTALL_DIRECTORY, "$paseoRoot/$name")
        .replace("'$shippedName'", "'$name'")
        .replace("'${PaseoPhoneScripts.VERSION}'", "'$version'")

    // A third app's pin, after the newer one: shipped, then the newer pin (B), then this one (C).
    private val thirdVersion = "0.20.0"
    private val thirdName = "$thirdVersion-fedcba987654"
    private val thirdDirectory get() = "$parent/$thirdName"

    private fun pinRecipe(script: String, newer: Boolean, third: Boolean) = when {
        third -> recipeOf(script, thirdName, thirdVersion)
        newer -> newerRecipe(script)
        else -> script
    }

    private fun pinDirectory(newer: Boolean, third: Boolean) = when {
        third -> thirdDirectory
        newer -> newerDirectory
        else -> directory
    }

    /** One synthetic helper for every pin: it answers the version of the folder it was started from. */
    private val versionByPlace get() = "case \"\$(readlink -f \"\$0\")\" in " +
        "*/$newerName/*|*/$newerName.new/*) echo $newerVersion ;; " +
        "*/$thirdName/*|*/$thirdName.new/*) echo $thirdVersion ;; *) echo ${PaseoPhoneScripts.VERSION} ;; esac"

    // A synthetic sign-in the helper's own home holds; no script may touch it. Not a real credential.
    private val auth get() = "${temp.path}/oc/.paseo/oc-synthetic-auth"
    private val authText = "synthetic-auth-marker\n"

    /**
     * Accept only the install's exact sync paths and record each receipt (GNU sync -f would flush the host disk).
     * [killAt]: the sync of that path kills the whole script first, as a phone that dies at that instant would.
     */
    private fun fixtureSync(directory: String = this.directory, killAt: String? = null): String = """
sync() {
  [ "${'$'}#" = 2 ] && [ "${'$'}1" = -f ] || return 90
  ${if (killAt == null) ":" else "if [ \"${'$'}2\" = '$killAt' ]; then kill -KILL ${'$'}${'$'}; exit 137; fi"}
  case "${'$'}2" in
    '$directory.oc-pending.new'|'$launcher.oc-pending.new')
      [ -f "${'$'}2" ] && [ ! -L "${'$'}2" ] || return 91
      fixture_sync_receipt="${'$'}2" ;;
    '$parent'|'$launcherParent')
      [ -d "${'$'}2" ] && [ ! -L "${'$'}2" ] || return 92
      case "${'$'}2" in
        '$parent') fixture_sync_receipt='$directory.oc-pending' ;;
        *) fixture_sync_receipt='$launcher.oc-pending' ;;
      esac ;;
    '$directory'|'$launcher')
      [ -e "${'$'}2" ] || [ -L "${'$'}2" ] || return 93
      fixture_sync_receipt="${'$'}2.oc-pending" ;;
    *) return 94 ;;
  esac
  fixture_sync_state=none
  if [ -e "${'$'}fixture_sync_receipt" ] || [ -L "${'$'}fixture_sync_receipt" ]; then
    [ -f "${'$'}fixture_sync_receipt" ] && [ ! -L "${'$'}fixture_sync_receipt" ] || return 95
    fixture_sync_state=${'$'}(cat "${'$'}fixture_sync_receipt") || return 96
    case "${'$'}fixture_sync_state" in new|existing) ;; *) return 97 ;; esac
  fi
  printf '%s\t%s\n' "${'$'}2" "${'$'}fixture_sync_state" >> '${temp.path}/sync-calls'
}
""".removePrefix("\n")

    private fun recordedSyncCalls() = File("${temp.path}/sync-calls").readLines()

    private fun expectedSyncCalls(receipt: String = "new", rollback: Boolean = false) = listOfNotNull(
        "$directory.oc-pending.new\t$receipt",
        "$parent\t$receipt",
        "$launcher.oc-pending.new\t$receipt",
        "$launcherParent\t$receipt",
        if (!rollback) "$directory\t$receipt" else null,
        "$parent\t$receipt",
        "$parent\tnone",
        if (!rollback) "$launcher\t$receipt" else null,
        "$launcherParent\t$receipt",
        "$launcherParent\tnone",
    )

    /** What a fixture install does differently; [newer] runs the later pin's recipe, [killAt] dies at that sync. */
    private data class Install(
        val failNpm: Boolean = false,
        val tamperCli: Boolean = false,
        val tamperPayload: Boolean = false,
        val wrongLink: Boolean = false,
        val failLaunch: Boolean = false,
        val wrongVersion: Boolean = false,
        val activeFails: Boolean = false,
        val newer: Boolean = false,
        val third: Boolean = false,
        val killAt: String? = null,
    )

    private fun runInstall(install: Install = Install()): ShResult = with(install) {
        val bin = File("${temp.path}/oc/.local/node/bin").also { it.mkdirs() }
        val node = File("${bin.path}/node")
        node.writeText("#!/bin/sh\nif [ \"\$1\" = --version ]; then echo ${PaseoPhoneScripts.NODE_VERSION}; fi\n")
        val active = if (activeFails) "case \"\$0\" in\n  *.new/*) ;;\n  *) exit 44 ;;\nesac" else ""
        val fixtureCli = "#!/bin/sh\n" +
            "$active\n" +
            "printf '%s\\n' \"\$(readlink -f \"\$0\")\" >> '$executions'\n" +
            "[ -z \"\${BC3_PRIVATE_TOKEN:-}\" ] || exit 91\n" +
            "case \"\$*\" in\n" +
            "  --version) ${if (wrongVersion) "echo 0.0.0" else versionByPlace} ;;\n" +
            "  'daemon run --help')\n" +
            "    ${if (failLaunch) "echo private-cli-output >&2; exit 42" else "echo \"--home Local daemon home\""} ;;\n" +
            "  *) exit 92 ;;\n" +
            "esac\n"
        fixtureCliSha = sha256Hex(fixtureCli.toByteArray())
        val manifest = "$fixtureCliSha  ${PaseoPhoneScripts.CLI_RELATIVE_PATH}\n" +
            "${sha256Hex(fixturePayload.toByteArray())}  ${PaseoPhoneScripts.PAYLOAD_RELATIVE_PATH}\n"
        fixtureCodeTreeSha = sha256Hex(manifest.toByteArray())
        val cliBase64 = Base64.getEncoder().encodeToString((fixtureCli + if (tamperCli) "# changed\n" else "").toByteArray())
        val payloadBase64 = Base64.getEncoder().encodeToString((fixturePayload + if (tamperPayload) "// changed\n" else "").toByteArray())
        val link = if (wrongLink) "../@getpaseo/cli/bin/other" else "../@getpaseo/cli/bin/paseo"
        val npm = File("${bin.path}/npm")
        npm.writeText(
            "#!/bin/sh\n" +
                "${if (failNpm) "echo private-npm-output >&2; exit 42" else ""}\n" +
                "while [ \"\$1\" != --prefix ]; do shift; done\n" +
                "shift\n" +
                "mkdir -p \"\$1/node_modules/.bin\" \"\$1/node_modules/@getpaseo/cli/bin\" \"\$1/node_modules/@getpaseo/cli/dist\"\n" +
                "printf '%s' '$cliBase64' | base64 -d > \"\$1/${PaseoPhoneScripts.CLI_RELATIVE_PATH}\"\n" +
                "printf '%s' '$payloadBase64' | base64 -d > \"\$1/${PaseoPhoneScripts.PAYLOAD_RELATIVE_PATH}\"\n" +
                "chmod 755 \"\$1/${PaseoPhoneScripts.CLI_RELATIVE_PATH}\"\n" +
                "ln -s '$link' \"\$1/node_modules/.bin/paseo\"\n",
        )
        run(listOf("chmod", "755", node.path, npm.path))
        val recipe = pinRecipe(PaseoPhoneScripts.install(lock, JvmPaseoLockCodec), newer, third)
        run(
            listOf(
                "/bin/sh",
                "-c",
                "id() { echo 1000; }\n" +
                    "uname() { echo aarch64; }\n" +
                    "oc_stage() { printf '::oc stage %s\\n' \"\$1\"; }\n" +
                    "oc_version() { printf '%s\\n' \"\$1\"; }\n" +
                    "${fixtureSync(pinDirectory(newer, third), killAt)}\n" +
                    "${fixtureScript(recipe)}\n",
            ),
            environment = mapOf("HOME" to "${temp.path}/oc", "BC3_PRIVATE_TOKEN" to "private-environment-sentinel"),
            timeoutSeconds = 120,
        )
    }

    private fun runCheck(newer: Boolean = false, third: Boolean = false): ShResult {
        val script = pinRecipe(PaseoPhoneScripts.check, newer, third)
        val sync = fixtureSync(pinDirectory(newer, third))
        return run(listOf("/bin/sh", "-c", "$sync\n${fixtureScript(script)}"))
    }

    private val packages: JsonObject get() = Json.parseToJsonElement(lock).jsonObject.getValue("packages").jsonObject

    @Test
    fun `B-LINUX-114 shipped lock freezes every HTTPS tarball with SRI`() {
        assertEquals(PaseoPhoneScripts.PACKAGE_LOCK_SHA256, sha256Hex(lock.toByteArray()))
        val cli = packages.getValue("node_modules/@getpaseo/cli").jsonObject
        assertEquals("0.18.2", cli.getValue("version").jsonPrimitive.content)
        for ((key, value) in packages) {
            if (key.isEmpty()) continue
            assertTrue(value.jsonObject.getValue("resolved").jsonPrimitive.content.startsWith("https://registry.npmjs.org/"), key)
            assertTrue(value.jsonObject.getValue("integrity").jsonPrimitive.content.startsWith("sha512-"), key)
        }
        for (arch in listOf("arm64", "x64")) {
            val entry = packages.entries.single { it.key.endsWith("/sherpa-onnx-linux-$arch") }
            assertEquals("1.12.28", entry.value.jsonObject.getValue("version").jsonPrimitive.content)
        }
    }

    @Test
    fun `B-LINUX-114 CLI pins match the independently verified registry artifact`() {
        val pkg = packages.getValue("node_modules/@getpaseo/cli").jsonObject
        assertEquals("bin/paseo", pkg.getValue("bin").jsonObject.getValue("paseo").jsonPrimitive.content)
        assertEquals("node_modules/@getpaseo/cli/bin/paseo", PaseoPhoneScripts.CLI_RELATIVE_PATH)
        assertEquals("2b761f40e5a6416e4aaa733f38a47d5a4639b42cc1f88fc060256d2c4ed8cf94", PaseoPhoneScripts.CLI_SHA256)
        val payload = "5b619afde7354a76582b5fb969e346e88d49cc13a602b9a7e5812781665693cc"
        assertEquals(payload, PaseoPhoneScripts.PAYLOAD_SHA256)
        val codeTree = "b07b287e2ce058586ea652c3b1759bad7c269bfbe612e7ee778cd2043aa7f5d5"
        assertEquals(codeTree, PaseoPhoneScripts.CODE_TREE_SHA256)
    }

    @Test
    fun `B-LINUX-114 modified lock is rejected before constructing executable script`() {
        assertFailsWith<PaseoPinUnavailable> { PaseoPhoneScripts.install("$lock ", JvmPaseoLockCodec) }
    }

    @Test
    fun `B-LINUX-114 lock transport stays below Linux per-argument limit`() {
        assertTrue(PaseoPhoneScripts.install(lock, JvmPaseoLockCodec).toByteArray().size < 64 * 1024)
    }

    @Test
    fun `B-LINUX-114 all install and check scripts parse as POSIX shell`() {
        for (script in listOf(
            PaseoPhoneScripts.nodeInstall,
            PaseoPhoneScripts.nodeCheck,
            PaseoPhoneScripts.install(lock, JvmPaseoLockCodec),
            PaseoPhoneScripts.check,
        )) {
            val file = File("${temp.path}/script.sh").also { it.writeText(script) }
            val result = run(listOf("/bin/sh", "-n", file.path))
            assertEquals(0, result.exitCode, result.stderr)
        }
    }

    @Test
    fun `B-LINUX-114 fake installer completes under oc and replaces the launcher`() {
        val result = runInstall()
        assertEquals(0, result.exitCode, result.stderr)
        assertTrue(result.stdout.endsWith("${PaseoPhoneScripts.VERSION}\n"))
        assertTrue("::oc stage Checking Paseo checksum" in result.stdout)
        assertTrue("::oc stage Checking Paseo launch command" in result.stdout)
        assertTrue("::oc stage Checking Paseo version" in result.stdout)
        val checked = runCheck()
        assertEquals(0, checked.exitCode, checked.stderr)
        assertEquals(PaseoPhoneScripts.PACKAGE_LOCK_SHA256, File("$directory/.oc-package-lock-sha256").readText())
        assertTrue(isLink(launcher))
        assertEquals(expectedSyncCalls(), recordedSyncCalls())
    }

    private fun changedFails(failure: String) {
        val old = File("$directory/previous").also { it.parentFile.mkdirs(); it.writeText("previous") }
        val result = runInstall(
            Install(
                tamperCli = failure == "entrypoint",
                tamperPayload = failure == "payload",
                wrongLink = failure == "launcher",
            ),
        )
        assertNotEquals(0, result.exitCode)
        assertTrue("::oc stage Checking Paseo checksum" in result.stdout)
        assertTrue("checksum check. Run setup again." in result.stderr, result.stderr)
        assertFalse(exists(executions))
        assertEquals("previous", old.readText())
    }

    @Test
    fun `B-LINUX-114 changed entrypoint fails before execution or replacing good tree`() = changedFails("entrypoint")

    @Test
    fun `B-LINUX-114 changed payload fails before execution or replacing good tree`() = changedFails("payload")

    @Test
    fun `B-LINUX-114 changed launcher fails before execution or replacing good tree`() = changedFails("launcher")

    @Test
    fun `B-LINUX-114 launch command failure names its step and hides private output`() {
        val result = runInstall(Install(failLaunch = true))
        assertNotEquals(0, result.exitCode)
        assertTrue("::oc stage Checking Paseo launch command" in result.stdout)
        assertTrue("launch command check. Run setup again." in result.stderr)
        assertFalse("private-cli-output" in result.stdout + result.stderr)
        assertFalse(File(directory).isDirectory)
    }

    @Test
    fun `B-LINUX-114 version failure names its step before replacing the tree`() {
        val result = runInstall(Install(wrongVersion = true))
        assertNotEquals(0, result.exitCode)
        assertTrue("::oc stage Checking Paseo version" in result.stdout)
        assertTrue("version check. Run setup again." in result.stderr)
        assertFalse(File(directory).isDirectory)
    }

    @Test
    fun `B-LINUX-114 installed marker cannot hide modified CLI implementation`() {
        assertEquals(0, runInstall().exitCode)
        val execution = File(executions).also { assertTrue(it.delete()) }
        File("$directory/node_modules/@getpaseo/cli/dist/daemon.js").writeText("throw new Error(\"changed\");")
        assertNotEquals(0, runCheck().exitCode)
        assertFalse(execution.exists())
    }

    @Test
    fun `B-LINUX-114 installed marker cannot hide a changed outer launcher`() {
        assertEquals(0, runInstall().exitCode)
        val execution = File(executions).also { assertTrue(it.delete()) }
        Files.delete(Paths.get(launcher))
        link(launcher, "$directory/${PaseoPhoneScripts.CLI_RELATIVE_PATH}")
        assertNotEquals(0, runCheck().exitCode)
        assertFalse(execution.exists())
    }

    @Test
    fun `B-LINUX-114 failed npm retains previous install and hides npm output`() {
        val old = File("$directory/previous").also { it.parentFile.mkdirs(); it.writeText("previous") }
        val result = runInstall(Install(failNpm = true))
        assertNotEquals(0, result.exitCode)
        assertTrue("Check the connection and retry" in result.stderr)
        assertFalse("private-npm-output" in result.stdout + result.stderr)
        assertEquals("previous", old.readText())
        assertFalse(File("${temp.path}/oc/.cache/oc-paseo-install").isDirectory)
    }

    private fun update(activeFails: Boolean) {
        assertEquals(0, runInstall().exitCode)
        val cli = File("$directory/${PaseoPhoneScripts.CLI_RELATIVE_PATH}")
        val previousCode = cli.readText()
        val previousLink = linkTarget(launcher)
        assertTrue(File("${temp.path}/sync-calls").delete())
        val result = runInstall(Install(activeFails = activeFails))
        if (activeFails) {
            assertNotEquals(0, result.exitCode)
            assertTrue("Paseo could not finish updating. Run setup again." in result.stderr, result.stderr)
            assertEquals(previousCode, cli.readText())
        } else {
            assertEquals(0, result.exitCode, result.stderr)
            // 21e5e51b54: the same-name backup of the previous generation is removed once the new one has answered
            // its version from its final place (oc_paseo_prune); it exists only while the update can still roll back.
            assertFalse(exists("$directory.oc-good"))
        }
        assertEquals(previousLink, linkTarget(launcher))
        assertFalse(exists("$directory.oc-pending"))
        assertFalse(exists("$launcher.oc-pending"))
        assertEquals(expectedSyncCalls(receipt = "existing", rollback = activeFails), recordedSyncCalls())
    }

    @Test
    fun `B-LINUX-114 successful Paseo update retains the previous good generation`() = update(activeFails = false)

    @Test
    fun `B-LINUX-114 activated Paseo failure restores the previous tree and launcher`() = update(activeFails = true)

    @Test
    fun `B-LINUX-114 root is refused before installing`() {
        val result = run(
            listOf("/bin/sh", "-c", "id() { echo 0; }; ${isolated(PaseoPhoneScripts.nodeInstall)}"),
            environment = mapOf("HOME" to "${temp.path}/oc"),
        )
        assertNotEquals(0, result.exitCode)
        assertTrue("private Linux user" in result.stderr)
        assertFalse(File("${temp.path}/oc/.local").exists())
    }

    @Test
    fun `B-LINUX-114 Node downloads exactly the pinned artifact for each ABI`() {
        for ((uname, expected) in mapOf(
            "aarch64" to ("arm64" to PaseoPhoneScripts.NODE_ARM64_SHA256),
            "x86_64" to ("x64" to PaseoPhoneScripts.NODE_X64_SHA256),
        )) {
            val result = run(
                listOf(
                    "/bin/sh",
                    "-c",
                    "id() { echo 1000; }\n" +
                        "uname() { echo $uname; }\n" +
                        "oc_stage() { :; }\n" +
                        "oc_download() { printf '%s\\n%s\\n' \"\$1\" \"\$3\"; return 23; }\n" +
                        "${isolated(PaseoPhoneScripts.nodeInstall)}\n",
                ),
                environment = mapOf("HOME" to "${temp.path}/oc"),
            )
            assertEquals(23, result.exitCode, result.stderr)
            assertTrue("linux-${expected.first}.tar.gz" in result.stdout)
            assertTrue(expected.second in result.stdout)
        }
    }

    @Test
    fun `B-LINUX-114 every literal line of the Flutter scripts appears in the port`() {
        // The released app's scripts (#117 unpacks Node with oc_untar), newer than this repository's lib/ snapshot.
        val source = releasedDartSource("lib/builtin/agents/paseo_scripts.dart")
        assertEquals(releasedDartRawStrings("lib/builtin/agents/paseo_scripts.dart").getValue("_requireAgentUser"), PaseoPhoneScripts.REQUIRE_AGENT_USER)
        val sections = Regex("'''(.*?)'''", RegexOption.DOT_MATCHES_ALL).findAll(source).map { it.groupValues[1] }.toList()
        val generated = listOf(
            PaseoPhoneScripts.nodeInstall, PaseoPhoneScripts.nodeCheck,
            PaseoPhoneScripts.install(lock, JvmPaseoLockCodec), PaseoPhoneScripts.check,
        ).joinToString("\n")
        val lines = sections.flatMap { it.split('\n') }
            .map { it.replace("\\$", "\u0001").replace("\\\\", "\\") }
            .filter { it.isNotBlank() && '$' !in it && "\"name\"" !in it && "sherpa" !in it && "\"version\"" !in it && "\"private\"" !in it && it.trim() !in setOf("{", "}", "},") && "overrides" !in it }
            .map { it.replace('\u0001', '$') }
        assertTrue(lines.size > 80, "${lines.size}")
        // 21e5e51b54 replaced the released app's Node swap (unpack into node.new, move the old Node aside to node.old,
        // move the new one in) by ONE atomic rename of the node link to a proven versioned folder, so a kill leaves a
        // Node that starts. Exactly those released lines are gone from the port; nothing else may be.
        val replacedBySwitch = setOf(
            "trap 'rm -rf \"\$node_dir.new\"' EXIT",
            "rm -rf \"\$node_dir.new\"",
            "mkdir -p \"\$node_dir.new\"",
            "oc_untar \"\$node_part\" \"\$node_dir.new\" 1",
            "rm -rf \"\$node_dir.old\"",
            "if [ -d \"\$node_dir\" ]; then mv \"\$node_dir\" \"\$node_dir.old\"; fi",
            "if ! mv \"\$node_dir.new\" \"\$node_dir\"; then",
            "  [ ! -d \"\$node_dir.old\" ] || mv \"\$node_dir.old\" \"\$node_dir\"",
            "  ln -sf \"\$node_dir/bin/\$node_tool\" \"/home/oc/.local/bin/\$node_tool\"",
        )
        val missing = lines.filter { it !in generated && it !in replacedBySwitch }
        assertTrue(missing.isEmpty(), "missing from the port: " + missing.joinToString(" | "))
        // The replacement is really there: the link is switched by one rename.
        assertTrue("mv -T \"\$node_link_new\" \"\$node_dir\"" in generated)
    }

    @Test
    fun `B-LINUX-311 the Paseo read sweeps old leftovers while install size stays unchanged`() {
        val installScript = PaseoPhoneScripts.install(lock, JvmPaseoLockCodec)
        // AGENTS-10 added 88 bytes: oc_paseo_prune also waits while the current Node is in use.
        assertEquals(64892, installScript.toByteArray().size, "install size changed from base")
        assertEquals(1783, ScriptPrune.FUNCTION.toByteArray().size)
        for (moved in listOf("oc_prune_stale", "oc_prune_downloads", "oc_prune_probes", "oc_prune_node_parts")) {
            assertFalse(moved in installScript, moved)
        }
        val first = runInstall()
        assertEquals(0, first.exitCode, first.stderr)
        val root = File(directory).parent
        val current = File(directory).name
        val go = listOf(
            "$root/0.1.0-aaaaaaaaaaaa.new",
            "$root/0.1.0-aaaaaaaaaaaa.old.4242",
            "$root/0.1.0-aaaaaaaaaaaa.oc-good",
        )
        for (path in go) mkdirs(path)
        val stay = listOf(
            "$root/$current.old.4242".also { mkdirs(it) },
            "$root/0.2.0-bbbbbbbbbbbb.new".also { mkdirs(it) },
            "$root/0.2.0-bbbbbbbbbbbb.oc-pending".also { write(it, "existing\n") },
            "$root/notes.new".also { mkdirs(it) },
        )
        val checked = runCheck()
        assertEquals(0, checked.exitCode, checked.stderr)
        for (path in go) assertFalse(exists(path), path)
        for (path in stay) assertTrue(exists(path), path)
        val listing = File(root).list()!!.sorted()
        val secondCheck = runCheck()
        assertEquals(0, secondCheck.exitCode, secondCheck.stderr)
        assertEquals(listing, File(root).list()!!.sorted())
    }

    @Test
    fun `B-LINUX-312 Node removes staging folders and downloads of versions it no longer uses`() {
        val local = "${temp.path}/oc/.local"
        val ver = PaseoPhoneScripts.NODE_VERSION
        val cache = "${temp.path}/oc/.cache/oc-setup"
        val nodeBin = "$local/node-$ver/bin/node"
        write(nodeBin, "#!/bin/sh\necho $ver\n")
        assertEquals(0, run(listOf("chmod", "755", nodeBin)).exitCode)
        link("$local/node", "node-$ver")
        mkdirs("$local/bin")
        link("$local/bin/node", "$local/node/bin/node")
        val go = listOf(
            "$local/node-v1.0.0.new".also { mkdirs(it) },
            "$local/node-v1.0.0.old.4242".also { mkdirs(it) },
            "$local/node-v1.0.0.oc-good".also { mkdirs(it) },
            "$cache/node-v1.0.0-linux-arm64.tar.gz".also { write(it, "old") },
        )
        val stay = listOf(
            "$local/node-$ver.old.4242".also { mkdirs(it) },
            "$local/node-v2.0.0.new".also { mkdirs(it) },
            "$local/node-v2.0.0.oc-pending".also { write(it, "existing\n") },
            "$cache/node-$ver-linux-arm64.tar.gz".also { write(it, "keep") },
            "$cache/notes.tar.gz".also { write(it, "notes") },
        )
        val env = mapOf("HOME" to "${temp.path}/oc")
        val first = run(listOf("/bin/sh", "-c", isolated(PaseoPhoneScripts.nodeCheck)), environment = env)
        assertEquals(0, first.exitCode, first.stderr)
        for (path in go) assertFalse(exists(path), path)
        for (path in stay) assertTrue(exists(path), path)
        val listing = File(local).list()!!.sorted()
        val second = run(listOf("/bin/sh", "-c", isolated(PaseoPhoneScripts.nodeCheck)), environment = env)
        assertEquals(0, second.exitCode, second.stderr)
        assertEquals(listing, File(local).list()!!.sorted())
    }

    /** Every file of a tree by its path inside it, with the target of each link: what a working copy is. */
    private fun tree(root: String): Map<String, String> = File(root).walk().filter { it.isFile }.associate { file ->
        val path = file.relativeTo(File(root)).path
        path to (if (isLink(file.path)) "-> ${linkTarget(file.path)}" else file.readText())
    }

    /** The shipped pin installed and working, with a synthetic sign-in in the helper's home. */
    private fun installShipped(): Map<String, String> {
        assertEquals(shippedName, File(directory).name)
        write(auth, authText)
        val installed = runInstall()
        assertEquals(0, installed.exitCode, installed.stderr)
        return tree(directory).also { assertTrue(it.isNotEmpty()) }
    }

    private fun assertShippedKept(shipped: Map<String, String>, step: String) {
        assertTrue(File(directory).isDirectory, "the shipped copy is gone after $step")
        assertEquals(shipped, tree(directory), "the shipped copy changed after $step")
        assertEquals(authText, File(auth).readText(), "the synthetic sign-in changed after $step")
    }

    private fun cliOf(root: String) = File("$root/${PaseoPhoneScripts.CLI_RELATIVE_PATH}").canonicalPath

    /** A cold start of whatever the launcher names, from a clean environment with the helper's own home. */
    private fun assertRelaunches(version: String, root: String) {
        File(executions).delete()
        val started = run(listOf("env", "-i", "HOME=${temp.path}/oc", "PATH=$TEST_PATH", launcher, "--version"))
        assertEquals(0, started.exitCode, started.stderr)
        assertEquals("$version\n", started.stdout)
        assertEquals(listOf(cliOf(root)), File(executions).readLines())
        assertEquals(authText, File(auth).readText())
    }

    @Test
    fun `B-LINUX-114 shipped Paseo copy survives a newer pin's update and the cleanups after it`() {
        val shipped = installShipped()
        val updated = runInstall(Install(newer = true))
        assertEquals(0, updated.exitCode, updated.stderr)
        assertTrue(updated.stdout.endsWith("$newerVersion\n"), updated.stdout)
        assertEquals("$newerDirectory/node_modules/.bin/paseo", linkTarget(launcher))
        assertShippedKept(shipped, "the update")
        for (round in 1..2) {
            val checked = runCheck(newer = true)
            assertEquals(0, checked.exitCode, checked.stderr)
            assertShippedKept(shipped, "cleanup $round")
        }
    }

    @Test
    fun `B-LINUX-114 an interrupted Paseo switch relaunches the working copy with its sign-in unchanged`() {
        val shipped = installShipped()
        // The phone dies after the newer helper took the launcher, before the switch was committed.
        val interrupted = runInstall(Install(newer = true, killAt = newerDirectory))
        assertEquals(137, interrupted.exitCode, interrupted.stderr)
        assertTrue(exists("$launcher.oc-pending"))
        // The newer app's next check finds the journal and puts the working copy back; setup then runs again.
        assertNotEquals(0, runCheck(newer = true).exitCode)
        assertFalse(exists("$launcher.oc-pending"))
        assertFalse(exists("$newerDirectory.oc-pending"))
        assertFalse(exists(newerDirectory))
        assertEquals("$directory/node_modules/.bin/paseo", linkTarget(launcher))
        assertRelaunches(PaseoPhoneScripts.VERSION, directory)
        // A retry whose replacement fails its probe through the launcher keeps it too.
        val failed = runInstall(Install(newer = true, activeFails = true))
        assertNotEquals(0, failed.exitCode)
        assertTrue("Paseo could not finish updating. Run setup again." in failed.stderr, failed.stderr)
        assertRelaunches(PaseoPhoneScripts.VERSION, directory)
        // The retry that completes, and the cleanups after it, keep the copy the recovery relaunched.
        val retried = runInstall(Install(newer = true))
        assertEquals(0, retried.exitCode, retried.stderr)
        assertRelaunches(newerVersion, newerDirectory)
        for (round in 1..2) assertEquals(0, runCheck(newer = true).exitCode, "cleanup $round")
        assertShippedKept(shipped, "the completed retry and its cleanups")
    }

    @Test
    fun `B-LINUX-114 the kept shipped copy earns no trust and is never switched back to`() {
        val shipped = installShipped()
        assertEquals(0, runInstall(Install(newer = true)).exitCode)
        assertShippedKept(shipped, "the update")
        // Later checks start only the newer helper and leave the launcher on it: no automatic downgrade.
        File(executions).delete()
        for (round in 1..2) assertEquals(0, runCheck(newer = true).exitCode, "cleanup $round")
        assertEquals("$newerDirectory/node_modules/.bin/paseo", linkTarget(launcher))
        assertEquals(setOf(cliOf(newerDirectory)), File(executions).readLines().toSet())
        // A newer install that cannot finish keeps the newer helper, not the older copy.
        assertNotEquals(0, runInstall(Install(newer = true, failNpm = true)).exitCode)
        assertEquals("$newerDirectory/node_modules/.bin/paseo", linkTarget(launcher))
        // A launcher pointed at the kept copy is refused by the newer check before anything of it runs.
        File(executions).delete()
        Files.delete(Paths.get(launcher))
        link(launcher, "$directory/node_modules/.bin/paseo")
        assertNotEquals(0, runCheck(newer = true).exitCode)
        assertFalse(exists(executions))
        assertShippedKept(shipped, "the refused launcher")
    }

    @Test
    fun `B-LINUX-114 keeping the shipped copy changes no pin, catalog, shared prelude or prune helper`() {
        // The pins, the catalog and certification read stay as shipped.
        assertEquals("0.18.2", PaseoPhoneScripts.VERSION)
        assertEquals("/home/oc/.local/share/oc-paseo/$shippedName", PaseoPhoneScripts.INSTALL_DIRECTORY)
        assertEquals(PaseoPhoneScripts.INSTALL_DIRECTORY, AgentPins.builtIn.paseo.installDirectory)
        assertTrue(PaseoPhoneScripts.VERSION in AgentPins.builtIn.paseoTestedVersions)
        val shared = listOf(SetupPrelude.COMPONENT_UPDATE_PRELUDE, ScriptPrune.FUNCTION, ScriptPrune.LEFTOVERS)
        for (part in shared) assertFalse(shippedName in part, "a shared part names the shipped copy")
        val install = newerRecipe(PaseoPhoneScripts.install(lock, JvmPaseoLockCodec))
        val check = newerRecipe(PaseoPhoneScripts.check)
        for (script in listOf(install, check)) {
            assertTrue(SetupPrelude.COMPONENT_UPDATE_PRELUDE in script)
            assertTrue(ScriptPrune.FUNCTION in script)
            // The shipped copy is named by Paseo's own scripts, exactly, after the pin moved.
            assertTrue(shippedName in script, "a newer pin's script no longer names the shipped copy")
        }
        assertTrue(ScriptPrune.LEFTOVERS in check)
    }

    private val local get() = "${temp.path}/oc/.local"
    private val nodeHome get() = "$local/node-${PaseoPhoneScripts.NODE_VERSION}"
    private val outside get() = "${temp.path}/outside"
    private val newerPayload get() = "$newerDirectory/${PaseoPhoneScripts.PAYLOAD_RELATIVE_PATH}"

    private fun assertOk(result: ShResult, step: String) = assertEquals(0, result.exitCode, "$step: ${result.stderr}")

    private fun helper(binDir: String?, cwd: String, late: String) =
        LiveNodeHelper(binDir, cwd, late, File("${temp.path}/late-read-${System.nanoTime()}"))

    /** Shipped, then pin B, installed and working on a versioned current Node (`node` links `node-<version>`). */
    private fun shippedThenNewer(): Map<String, String> {
        mkdirs(nodeHome)
        link("$local/node", "node-${PaseoPhoneScripts.NODE_VERSION}")
        val shipped = installShipped()
        assertOk(runInstall(Install(newer = true)), "the update to B")
        assertEquals("$newerDirectory/node_modules/.bin/paseo", linkTarget(launcher))
        return shipped
    }

    @Test
    fun `B-AGENTS-10-01 a helper on the current Node keeps its tree through update and cleanup and reads it late`() {
        shippedThenNewer()
        helper("$nodeHome/bin", outside, newerPayload).use { helper ->
            assertOk(runInstall(Install(third = true)), "the update to C")
            assertEquals("$thirdDirectory/node_modules/.bin/paseo", linkTarget(launcher))
            for (round in 1..2) assertOk(runCheck(third = true), "cleanup $round")
            assertTrue(File(newerDirectory).isDirectory, "the running helper's tree was removed")
            assertEquals(0, helper.readLate(), "the helper's late read failed")
            assertEquals(fixturePayload, helper.read.readText())
        }
    }

    @Test
    fun `B-AGENTS-10-02 once the helper exits its tree goes while older Node and live tree guards still hold`() {
        val shipped = shippedThenNewer()
        helper("$nodeHome/bin", outside, newerPayload).use { helper ->
            assertOk(runInstall(Install(third = true)), "the update to C")
            assertOk(runCheck(third = true), "cleanup while the helper runs")
            assertTrue(File(newerDirectory).isDirectory, "the running helper's tree was removed")
            assertEquals(0, helper.readLate(), "the helper's late read failed")
        }
        // Nothing runs on any Node now: the next check reclaims B and keeps the shipped and current copies.
        assertOk(runCheck(third = true), "the idle cleanup")
        assertFalse(exists(newerDirectory), "the obsolete tree was kept after its helper exited")
        assertShippedKept(shipped, "the idle cleanup")
        assertRelaunches(thirdVersion, thirdDirectory)
        // An older Node in use still keeps an obsolete tree; so does a program working inside the tree itself.
        val obsolete = "$parent/0.17.0-aaaaaaaaaaaa"
        val module = "$obsolete/node_modules/kept.js".also { write(it, "kept\n") }
        helper("$local/node-v22.0.0/bin", outside, module).use { older ->
            assertOk(runCheck(third = true), "cleanup with an older Node in use")
            assertTrue(exists(obsolete), "an older Node in use no longer keeps old trees")
            assertEquals(0, older.readLate())
        }
        helper(null, obsolete, module).use { inside ->
            assertOk(runCheck(third = true), "cleanup with a program inside the tree")
            assertTrue(exists(obsolete), "a program working inside a tree no longer keeps it")
            assertEquals(0, inside.readLate())
        }
        assertOk(runCheck(third = true), "the last idle cleanup")
        assertFalse(exists(obsolete), "an unused obsolete tree was kept")
        assertShippedKept(shipped, "the last idle cleanup")
    }

    @Test
    fun `B-AGENTS-10-03 a running helper leaves installs, sign-in, launcher and rollback intact, unread`() {
        for (script in listOf(PaseoPhoneScripts.install(lock, JvmPaseoLockCodec), PaseoPhoneScripts.check)) {
            for (word in listOf("/cmdline", "/environ")) assertFalse(word in script, "a script reads $word")
        }
        val shipped = shippedThenNewer()
        val outputs = StringBuilder()
        fun step(result: ShResult) = result.also { outputs.append(it.stdout).append(it.stderr) }
        helper("$nodeHome/bin", outside, newerPayload).use { helper ->
            // The phone dies after C took the launcher, before the switch was committed; the next check puts B back.
            assertEquals(137, step(runInstall(Install(third = true, killAt = thirdDirectory))).exitCode)
            assertNotEquals(0, step(runCheck(third = true)).exitCode)
            assertFalse(exists("$launcher.oc-pending"))
            assertFalse(exists(thirdDirectory))
            assertRelaunches(newerVersion, newerDirectory)
            // The retry that completes, and the cleanups after it, keep every copy, the launcher and the sign-in.
            assertOk(step(runInstall(Install(third = true))), "the completed retry")
            for (round in 1..2) assertOk(step(runCheck(third = true)), "cleanup $round")
            assertRelaunches(thirdVersion, thirdDirectory)
            assertShippedKept(shipped, "the completed retry and its cleanups")
            assertTrue(File(newerDirectory).isDirectory, "the running helper's tree was removed")
            assertEquals(0, helper.readLate(), "the helper's late read failed")
            assertEquals(fixturePayload, helper.read.readText())
        }
        assertFalse(HELPER_SENTINEL in outputs, "a script echoed the helper's command line or environment")
    }
}

private const val HELPER_SENTINEL = "synthetic-helper-sentinel"

/**
 * A synthetic long-running helper. Its program is a copy of the system shell in [binDir] (a Node folder's `bin`,
 * standing in for Node itself), or the system shell when [binDir] is null; it starts in [cwd] and maps nothing of
 * any helper tree. It waits for one line on its input, then reads [late] once, as a helper loads a module on
 * demand. Its input closes with the test and [close] kills it, so it never outlives the test.
 * Its command line and environment carry [HELPER_SENTINEL], which no script output may echo.
 */
private class LiveNodeHelper(binDir: String?, cwd: String, late: String, val read: File) : AutoCloseable {
    private val process: Process

    init {
        val shell = if (binDir == null) "/bin/sh" else "$binDir/sh"
        if (binDir != null) {
            mkdirs(binDir)
            if (!exists(shell)) Files.copy(Paths.get("/bin/sh").toRealPath(), Paths.get(shell))
            assertTrue(File(shell).setExecutable(true, true))
        }
        mkdirs(cwd)
        val script = "IFS= read -r go || exit 70\ncat '$late' > '${read.path}' || exit 71\nexit 0\n"
        val builder = ProcessBuilder(shell, "-c", script, HELPER_SENTINEL).directory(File(cwd))
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
        builder.environment()["OC_HELPER_SENTINEL"] = HELPER_SENTINEL
        process = builder.start()
    }

    /** Lets the helper make its late read; its exit code, 0 when the read succeeded. */
    fun readLate(): Int {
        process.outputStream.use { it.write("go\n".toByteArray()) }
        assertTrue(process.waitFor(30, TimeUnit.SECONDS), "the helper did not finish")
        return process.exitValue()
    }

    override fun close() {
        process.destroyForcibly()
        process.waitFor(10, TimeUnit.SECONDS)
    }
}
