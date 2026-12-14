package io.github.eslamasabry.oc.engine.agents.scripts

import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.catalog.AgentArchitecture
import io.github.eslamasabry.oc.engine.agents.catalog.AgentArtifact
import io.github.eslamasabry.oc.engine.agents.catalog.AgentArtifactFormat
import io.github.eslamasabry.oc.engine.agents.catalog.AgentCatalog
import io.github.eslamasabry.oc.engine.agents.catalog.AgentDescriptor
import io.github.eslamasabry.oc.engine.agents.catalog.AgentInstallRecipe
import io.github.eslamasabry.oc.engine.agents.catalog.AgentLimitation
import io.github.eslamasabry.oc.engine.agents.catalog.AgentResumeReason
import io.github.eslamasabry.oc.engine.agents.catalog.AgentRoute
import io.github.eslamasabry.oc.engine.agents.catalog.AgentSignInMethod
import io.github.eslamasabry.oc.engine.agents.install.AgentSetupFailure
import io.github.eslamasabry.oc.engine.agents.install.AgentVersionCheck
import io.github.eslamasabry.oc.engine.agents.install.ReportedVersion
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private fun fixtureAgent(
    hash: String,
    version: String = "1.2.3",
    format: AgentArtifactFormat = AgentArtifactFormat.Executable,
    member: String? = null,
    id: String = "fixture",
) = AgentDescriptor(
    id = AgentId(id),
    name = "Fixture",
    iconKey = "fixture",
    route = AgentRoute.PaseoNative,
    providerId = "fixture",
    signInMethod = AgentSignInMethod.None,
    limitation = AgentLimitation.NeedsHostSetup,
    resumeReason = AgentResumeReason.ResumeUnverified,
    recipe = AgentInstallRecipe(
        version = version,
        executable = id,
        artifacts = mapOf(
            AgentArchitecture.X64 to AgentArtifact(
                url = "https://example.invalid/pinned",
                sha256 = hash,
                format = format,
                archiveMember = member,
            ),
        ),
    ),
)

private fun q(text: String) = "'" + text.replace("'", "'\\''") + "'"

/** The version check's limit as the install script spells it (the tests shorten it). */
private val LIMIT = "\"\$oc_probe_run\" ${AgentVersionCheck.PROBE_SECONDS} ${AgentVersionCheck.KILL_AFTER_SECONDS} env -i"

/** [LIMIT] shortened to one second, and one more second before SIGKILL. */
private const val ONE_SECOND = "\"\$oc_probe_run\" 1 1 env -i"

/**
 * An isolated fake guest: rewrite the fixed home only in test input. No curl/network or root paths. This container
 * keeps python3 in /usr/local/bin, so the script's own `export PATH=…:/usr/bin:/bin` is widened by the same rewrite.
 */
private class PhoneGuest(val root: File) {
    val home get() = "${root.path}/home"
    val bin get() = "$home/.local/bin"
    val payload get() = "${root.path}/artifact"
    val ran get() = "${root.path}/executed"

    fun prepare(version: String = "1.2.3", architecture: String = "x86_64", uid: String = "1000") {
        mkdirs(bin)
        File("$bin/id").writeText("#!/bin/sh\nprintf \"%s\\n\" ${q(uid)}\n")
        File("$bin/uname").writeText("#!/bin/sh\nprintf \"%s\\n\" ${q(architecture)}\n")
        run(listOf("chmod", "700", "$bin/id", "$bin/uname"))
        File(payload).writeText("#!/bin/sh\nprintf x >> ${q(ran)}\nprintf \"%s\\n\" ${q(version)}\n")
    }

    val hash: String
        get() = MessageDigest.getInstance("SHA-256").digest(File(payload).readBytes()).joinToString("") { "%02x".format(it) }

    fun run(script: String, downloader: String? = null): ShResult = run(
        listOf(
            "bash",
            "-c",
            "${downloader ?: "oc_download() { cp ${q(payload)} \"\$2\"; }"}\n" +
                "oc_stage() { :; }\n" +
                "oc_version() { printf '::oc version %s\\n' \"\$1\"; }\n" +
                script.replace("/home/oc", home).replace("/usr/local/bin", "$home/usr-local-bin")
                    .replace("export PATH=$home/.local/bin:/usr/bin:/bin", "export PATH=$home/.local/bin:$TEST_PATH") +
                "\n",
        ),
        environment = mapOf("HOME" to home, "PATH" to "$bin:$TEST_PATH"),
        workingDirectory = root,
        timeoutSeconds = 120,
    )
}

/** Port of test/phone_agent_scripts_test.dart against [AgentPhoneScripts]. */
class AgentPhoneScriptsTest {
    private lateinit var temp: File
    private lateinit var guest: PhoneGuest

    @BeforeTest
    fun setUp() {
        temp = tempDir("oc-agent-scripts-")
        guest = PhoneGuest(temp)
        guest.prepare()
    }

    @AfterTest
    fun tearDown() {
        temp.deleteRecursively()
    }

    private val agents get() = "${guest.home}/.local/share/oc-agents"

    private fun archive(python: String) {
        assertEquals(0, run(listOf("python3", "-c", python, guest.payload, guest.ran)).exitCode)
    }

    @Test
    fun `B-LINUX-119 the Terminal can run the agent by name, as the agent user`() {
        val agent = fixtureAgent(guest.hash, id = "claude")
        val result = guest.run(AgentPhoneScripts.install(agent))
        assertEquals(0, result.exitCode, result.stderr)
        val launcher = File("${guest.home}/usr-local-bin/claude")
        val text = launcher.readText()
        assertTrue(text.startsWith("#!/bin/sh\n# oc-terminal-launcher\n"))
        assertTrue("su -l oc" in text)
        assertTrue("cd \"\$0\"" in text)
        assertTrue("${guest.home}/.local/bin/claude" in text)
        val perms = Files.getPosixFilePermissions(launcher.toPath())
        assertTrue(
            perms.containsAll(
                listOf(PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_EXECUTE),
            ),
            "executable",
        )
        assertEquals(0, sh(listOf("-n", launcher.path)).exitCode)
        // Installing again keeps working and a file we did not write is left be.
        launcher.writeText("#!/bin/sh\necho mine\n")
        val again = guest.run(AgentPhoneScripts.install(agent))
        assertEquals(0, again.exitCode, again.stderr)
        assertTrue("echo mine" in launcher.readText())
    }

    @Test
    fun `B-LINUX-119 interrupted agent download survives extraction cleanup and resumes`() {
        val agent = fixtureAgent(guest.hash, id = "claude")
        val size = File(guest.payload).length()
        val first = guest.run(
            AgentPhoneScripts.install(agent),
            downloader = "oc_download() { head -c 12 ${q(guest.payload)} > \"\$2\"; return 18; }",
        )
        assertEquals(18, first.exitCode)
        val cache = File("$agents/claude/.downloads")
        val artifact = cache.listFiles()!!.filter { it.isFile }.single()
        assertEquals(12L, artifact.length())
        val resumed = guest.run(
            AgentPhoneScripts.install(agent),
            downloader = "oc_download() { [ \"\$(stat -c %s \"\$2\")\" = 12 ] || return 99; tail -c +13 ${q(guest.payload)} >> \"\$2\"; }",
        )
        assertEquals(0, resumed.exitCode, resumed.stderr)
        assertEquals(size, File("$agents/claude/1.2.3/payload/claude").length())
        assertFalse(artifact.exists())
    }

    @Test
    fun `B-LINUX-120 check rejects changed executable even when its version and marker match`() {
        val agent = fixtureAgent(guest.hash, id = "claude")
        assertEquals(0, guest.run(AgentPhoneScripts.install(agent)).exitCode)
        val payload = File("$agents/claude/1.2.3/payload/claude")
        payload.writeText("${payload.readText()}\n# altered\n")
        assertNotEquals(0, guest.run(AgentPhoneScripts.check(agent)).exitCode)
    }

    @Test
    fun `B-LINUX-122 rollback checks retained official payload and rebuilds its launcher`() {
        guest.prepare(version = "2.1.283")
        val oldHash = guest.hash
        val old = fixtureAgent(oldHash, id = "claude", version = "2.1.283")
        assertEquals(0, guest.run(AgentPhoneScripts.install(old)).exitCode)
        guest.prepare(version = "2.1.294")
        val current = fixtureAgent(guest.hash, id = "claude", version = "2.1.294")
        assertEquals(0, guest.run(AgentPhoneScripts.install(current)).exitCode)
        fun fixture(script: String) =
            script.replace(AgentPhoneScripts.previousClaudeRecipe.artifacts.getValue(AgentArchitecture.X64).sha256, oldHash)
        val prior = "$agents/claude/2.1.283"
        File("$prior/launch").writeText("#!/bin/sh\nexit 99\n")
        val available = guest.run(fixture(AgentPhoneScripts.previousVersion(current)))
        assertEquals(0, available.exitCode, available.stderr)
        assertEquals("2.1.283\n", available.stdout)
        val restored = guest.run(fixture(AgentPhoneScripts.usePreviousVersion(current, "2.1.283")))
        assertEquals(0, restored.exitCode, restored.stderr)
        assertEquals(0, guest.run(AgentPhoneScripts.check(old)).exitCode)
        // 21e5e51b54: an older-or-other version folder is removed once the launch link points elsewhere; after the
        // rollback the newer folder is the other one.
        assertFalse(File("$agents/claude/2.1.294").exists())
        File("$prior/payload/claude").writeText("#!/bin/sh\necho 2.1.283\n")
        assertNotEquals(0, guest.run(fixture(AgentPhoneScripts.previousVersion(current))).exitCode)
        assertNotEquals(0, guest.run(fixture(AgentPhoneScripts.usePreviousVersion(current, "2.1.283"))).exitCode)
    }

    @Test
    fun `B-LINUX-121 agent cache and rollback refuse symlinked parent directories`() {
        val agent = fixtureAgent(guest.hash, id = "claude")
        val base = "$agents/claude"
        mkdirs(base)
        val outside = File("${temp.path}/outside").also { it.mkdirs() }
        val sentinel = File("${outside.path}/keep").also { it.writeText("private") }
        link("$base/.downloads", outside.path)
        assertNotEquals(0, guest.run(AgentPhoneScripts.install(agent)).exitCode)
        assertEquals("private", sentinel.readText())
        Files.delete(Paths.get("$base/.downloads"))
        Files.delete(Paths.get(base))
        link(base, outside.path)
        assertNotEquals(0, guest.run(AgentPhoneScripts.previousVersion(agent)).exitCode)
        assertNotEquals(0, guest.run(AgentPhoneScripts.usePreviousVersion(agent, "2.1.283")).exitCode)
        assertEquals("private", sentinel.readText())
    }

    @Test
    fun `B-LINUX-122 Claude check restores interrupted code before probing its link`() {
        val agent = fixtureAgent(guest.hash, id = "claude")
        assertEquals(0, guest.run(AgentPhoneScripts.install(agent)).exitCode)
        val finalPath = "$agents/claude/1.2.3"
        assertTrue(File(finalPath).renameTo(File("$finalPath.oc-good")))
        mkdirs(finalPath)
        File("$finalPath/launch").writeText("#!/bin/sh\nexit 2\n")
        File("$finalPath.oc-pending").writeText("existing\n")
        val result = guest.run(AgentPhoneScripts.check(agent))
        assertEquals(0, result.exitCode, result.stderr)
        assertFalse(exists("$finalPath.oc-pending"))
        assertTrue(exists("$finalPath/payload/claude"))
    }

    @Test
    fun `B-LINUX-122 Claude check refuses another installer lock without changing code`() {
        val agent = fixtureAgent(guest.hash, id = "claude")
        assertEquals(0, guest.run(AgentPhoneScripts.install(agent)).exitCode)
        val lock = File("$agents/.lock-claude").also { it.mkdirs() }
        val sentinel = File("${lock.path}/owner").also { it.writeText("fixture") }
        val result = guest.run(AgentPhoneScripts.check(agent))
        assertNotEquals(0, result.exitCode)
        assertTrue("Another Claude install may still be running" in result.stderr, result.stderr)
        assertEquals("fixture", sentinel.readText())
    }

    @Test
    fun `B-LINUX-122 failed Claude active probe restores the prior pinned executable`() {
        val original = File(guest.payload).readText()
        val agent = fixtureAgent(guest.hash, id = "claude")
        assertEquals(0, guest.run(AgentPhoneScripts.install(agent)).exitCode)
        File(guest.payload).writeText("#!/bin/sh\ncase \"\$0\" in *\".new/\"*) printf \"1.2.3\\n\";; *) exit 2;; esac\n")
        val update = fixtureAgent(guest.hash, id = "claude")
        val result = guest.run(AgentPhoneScripts.install(update))
        assertNotEquals(0, result.exitCode)
        assertTrue("Claude could not finish updating. Run setup again." in result.stderr, result.stderr)
        val finalPath = "$agents/claude/1.2.3"
        assertEquals(original, File("$finalPath/payload/claude").readText())
        assertEquals(0, guest.run(AgentPhoneScripts.check(agent)).exitCode)
    }

    @Test
    fun `B-LINUX-121 every catalog recipe generates valid shell without executing downloads`() {
        for (agent in AgentCatalog.builtIn.agents) {
            val file = File("${temp.path}/script.sh")
            file.writeText(AgentPhoneScripts.install(agent))
            assertEquals(0, run(listOf("bash", "-n", file.path)).exitCode, agent.id.raw)
            file.writeText(AgentPhoneScripts.check(agent))
            assertEquals(0, run(listOf("bash", "-n", file.path)).exitCode, agent.id.raw)
        }
    }

    @Test
    fun `B-LINUX-123 oc bootstrap accepts PRoot identity mapping without requiring real chown`() {
        val result = guest.run(
            """
id() { case "${'$'}*" in '-u') printf '0\n';; '-u oc'|'-g oc') printf '1000\n';; 'oc') return 0;; *) return 1;; esac; }
getent() { case "${'$'}*" in 'group oc') printf 'oc:x:1000:\n';; 'passwd oc') printf 'oc:x:1000:1000::/home/oc:/bin/bash\n';; *) return 1;; esac; }
install() { return 0; }
stat() { printf '0\n'; }
""".removePrefix("\n") + AgentPhoneScripts.bootstrapUser,
        )
        assertEquals(0, result.exitCode, result.stderr)
    }

    @Test
    fun `B-LINUX-120 a checksum mismatch never executes the candidate or activates it`() {
        val result = guest.run(AgentPhoneScripts.install(fixtureAgent("0".repeat(64))))
        assertNotEquals(0, result.exitCode)
        assertFalse(exists(guest.ran))
        assertFalse(isLink("${guest.bin}/fixture"))
    }

    @Test
    fun `B-LINUX-120 version mismatch never activates and suppresses raw CLI output`() {
        guest.prepare(version = "synthetic-secret 1.2.30")
        val result = guest.run(AgentPhoneScripts.install(fixtureAgent(guest.hash)))
        assertNotEquals(0, result.exitCode)
        assertTrue(exists(guest.ran)) // Pin passed before the probe.
        assertFalse(isLink("${guest.bin}/fixture"))
        assertFalse("synthetic-secret" in result.stdout + result.stderr)
    }

    @Test
    fun `B-LINUX-123 valid executable installs atomically, checks, and repeats idempotently`() {
        val agent = fixtureAgent(guest.hash)
        assertEquals(0, guest.run(AgentPhoneScripts.install(agent)).exitCode)
        assertEquals("$agents/fixture/1.2.3/launch", linkTarget("${guest.bin}/fixture"))
        assertEquals(0, guest.run(AgentPhoneScripts.check(agent)).exitCode)
        assertEquals(0, guest.run(AgentPhoneScripts.install(agent)).exitCode)
        assertFalse(File("$agents/fixture/1.2.3.new").isDirectory)
        assertFalse(File("$agents/.lock-fixture").isDirectory)
    }

    @Test
    fun `B-LINUX-120 root execution and unknown architecture fail before download`() {
        guest.prepare(uid = "0")
        assertNotEquals(0, guest.run(AgentPhoneScripts.install(fixtureAgent(guest.hash))).exitCode)
        assertFalse(exists(guest.ran))
        guest.prepare(architecture = "armv7l")
        assertNotEquals(0, guest.run(AgentPhoneScripts.install(fixtureAgent(guest.hash))).exitCode)
        assertFalse(exists(guest.ran))
    }

    @Test
    fun `B-LINUX-122 concurrent installer lock does not damage held installation files`() {
        mkdirs("$agents/.lock-fixture")
        val held = File("$agents/held").also { it.writeText("keep") }
        // A live authored installer holds the lock (since issue 147 a lock nobody holds is taken over).
        // Its EXIT trap keeps bash itself running (as the real installer's does), so its own command line stays.
        val other = ProcessBuilder("bash", "-c", "oc_lock=$agents/.lock-fixture\ntrap 'true' EXIT\nsleep 60").start()
        Thread.sleep(300)
        try {
            assertNotEquals(0, guest.run(AgentPhoneScripts.install(fixtureAgent(guest.hash))).exitCode)
        } finally {
            other.destroyForcibly()
        }
        assertEquals("keep", held.readText())
        assertFalse(exists(guest.ran))
        assertTrue(File("$agents/.lock-fixture").isDirectory, "a live installer's lock stays")
    }

    @Test
    fun `I147-AGY-4 an install lock left by a killed installer no longer blocks every later install`() {
        // Android stopped the app and its Linux mid-install: no EXIT trap ran, the empty lock stayed.
        mkdirs("$agents/.lock-fixture")
        val agent = fixtureAgent(guest.hash)
        val result = guest.run(AgentPhoneScripts.install(agent))
        assertEquals(0, result.exitCode, result.toString())
        assertEquals("$agents/fixture/1.2.3/launch", linkTarget("${guest.bin}/fixture"))
        assertFalse(File("$agents/.lock-fixture").isDirectory)
    }

    @Test
    fun `I147-AGY-4b a lock that holds anything, or the removal of that agent, is never taken over`() {
        File("$agents/.lock-fixture").also { it.mkdirs() }.resolve("owner").writeText("fixture")
        assertNotEquals(0, guest.run(AgentPhoneScripts.install(fixtureAgent(guest.hash))).exitCode)
        assertFalse(exists(guest.ran))
        File("$agents/.lock-fixture/owner").delete()
        val remover =
            ProcessBuilder("bash", "-c", "trap 'true' EXIT\npython3 - 'fixture' 'fixture' '1.2.3' 'r' <<'OC_AGENT_REMOVE'\nimport time; time.sleep(60)\nOC_AGENT_REMOVE\n").start()
        Thread.sleep(300)
        try {
            assertNotEquals(0, guest.run(AgentPhoneScripts.install(fixtureAgent(guest.hash))).exitCode)
        } finally {
            remover.destroyForcibly()
        }
        assertFalse(exists(guest.ran))
    }

    @Test
    fun `B-LINUX-121 tar path traversal and archive links are refused before extraction execution`() {
        for (mode in listOf("traversal", "link")) {
            archive(
                "import io, sys, tarfile\n" +
                    "with tarfile.open(sys.argv[1], 'w:gz') as t:\n" +
                    " m=tarfile.TarInfo('../escape' if '$mode' == 'traversal' else 'fixture')\n" +
                    " if '$mode' == 'link':\n" +
                    "  m.type=tarfile.SYMTYPE; m.linkname=sys.argv[2]; t.addfile(m)\n" +
                    " else:\n" +
                    "  data=b'malicious'; m.size=len(data); t.addfile(m, io.BytesIO(data))\n",
            )
            val result = guest.run(
                AgentPhoneScripts.install(fixtureAgent(guest.hash, format = AgentArtifactFormat.TarGz, member = "fixture")),
            )
            assertNotEquals(0, result.exitCode, mode)
            assertFalse(exists(guest.ran))
            assertFalse(exists("$agents/fixture/escape"))
        }
    }

    @Test
    fun `B-LINUX-123 bundled archive retains sibling files and validates entry version`() {
        archive(
            """import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w:bz2') as t:
 for name, data in [('bundle/data', b'1.2.3'), ('bundle/fixture', b'#!/bin/sh\ncat "${'$'}(dirname "${'$'}0")/data"\n')]:
  m=tarfile.TarInfo(name); m.size=len(data); m.mode=0o700; t.addfile(m, io.BytesIO(data))
""",
        )
        val agent = fixtureAgent(guest.hash, format = AgentArtifactFormat.TarBz2, member = "bundle/fixture")
        assertEquals(0, guest.run(AgentPhoneScripts.install(agent)).exitCode)
        assertEquals("1.2.3", File("$agents/fixture/1.2.3/payload/bundle/data").readText())
    }

    @Test
    fun `B-LINUX-123 npm bundle wrapper keeps siblings under the pinned private Node`() {
        val node = File("${guest.home}/.local/node/bin/node")
        node.parentFile.mkdirs()
        node.writeText("#!/bin/sh\nif [ \"\$1\" = --version ]; then echo v24.23.0; else exec /bin/sh \"\$@\"; fi\n")
        run(listOf("chmod", "700", node.path))
        archive(
            """import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w:gz') as t:
 for name, data in [('package/bundle/data', b'1.2.3'), ('package/bundle/entry.js', b'#!/bin/sh\ncat "${'$'}(dirname "${'$'}0")/data"\n')]:
  m=tarfile.TarInfo(name); m.size=len(data); m.mode=0o700; t.addfile(m, io.BytesIO(data))
""",
        )
        val agent = fixtureAgent(guest.hash, format = AgentArtifactFormat.NpmTarGz, member = "package/bundle/entry.js")
        val installed = guest.run(AgentPhoneScripts.install(agent))
        assertEquals(0, installed.exitCode, installed.stderr)
        assertEquals(0, guest.run(AgentPhoneScripts.check(agent)).exitCode)
        assertTrue("${guest.home}/.local/node/bin/node" in File("$agents/fixture/1.2.3/launch").readText())
    }

    @Test
    fun `B-LINUX-120 check refuses an altered pin marker before executing the CLI`() {
        val agent = fixtureAgent(guest.hash)
        assertEquals(0, guest.run(AgentPhoneScripts.install(agent)).exitCode)
        File(guest.ran).delete()
        File("$agents/fixture/1.2.3/.oc-pin").writeText("not-the-pin")
        assertNotEquals(0, guest.run(AgentPhoneScripts.check(agent)).exitCode)
        assertFalse(exists(guest.ran))
    }

    @Test
    fun `B-LINUX-121 shell metacharacters in recipe version or archive member fail generation`() {
        assertFailsWith<IllegalArgumentException> { AgentPhoneScripts.install(fixtureAgent("0".repeat(64), version = "\$(id)")) }
        assertFailsWith<IllegalArgumentException> {
            AgentPhoneScripts.install(fixtureAgent("0".repeat(64), format = AgentArtifactFormat.TarGz, member = "package/\$(id)"))
        }
    }

    @Test
    fun `B-LINUX-121 zip symlink payload is refused`() {
        archive(
            "import stat, sys, zipfile\n" +
                "with zipfile.ZipFile(sys.argv[1], 'w') as z:\n" +
                " m=zipfile.ZipInfo('fixture'); m.create_system=3; m.external_attr=(stat.S_IFLNK | 0o777) << 16; z.writestr(m, sys.argv[2])\n",
        )
        val result = guest.run(
            AgentPhoneScripts.install(fixtureAgent(guest.hash, format = AgentArtifactFormat.Zip, member = "fixture")),
        )
        assertNotEquals(0, result.exitCode)
        assertFalse(exists(guest.ran))
    }

    /** The last fixed `[oc] ` line of a run: what the setup job keeps as the step's error. */
    private fun lastMarker(result: ShResult): String? =
        (result.stdout + "\n" + result.stderr).lines().map { it.trim() }.lastOrNull { it.startsWith("[oc] ") }

    @Test
    fun `B-AGENT-VER a pinned download that names another version fails with both versions, not its output`() {
        guest.prepare(version = "synthetic-secret 1.2.30")
        val result = guest.run(AgentPhoneScripts.install(fixtureAgent(guest.hash)))
        assertEquals(1, result.exitCode)
        assertEquals("[oc] The agent reported version 1.2.30; this app installs 1.2.3", lastMarker(result))
        assertEquals(AgentSetupFailure.Version, AgentVersionCheck.failure(lastMarker(result)))
        assertEquals(ReportedVersion("1.2.30", "1.2.3"), AgentVersionCheck.reported(lastMarker(result)))
        assertFalse("synthetic-secret" in result.stdout + result.stderr)
        assertFalse(isLink("${guest.bin}/fixture"))
    }

    @Test
    fun `B-AGENT-VER each real version output format installs`() {
        for (output in listOf(
            "1.2.3", "codex-cli 1.2.3", "1.2.3 (Claude Code)", " 1.2.3", "fx 1.2.3",
            // A leading v, colour codes and a banner with extra lines (gate, 2026-11-12).
            "v1.2.3", "goose v1.2.3", "\u001B[32m1.2.3\u001B[0m", "\u001B[1mv1.2.3\u001B[0m",
            "Welcome to Fixture\nUpdate available\n1.2.3\n",
        )) {
            guest.prepare(version = output)
            File("${guest.home}/.local/share/oc-agents/fixture").deleteRecursively()
            val result = guest.run(AgentPhoneScripts.install(fixtureAgent(guest.hash)))
            assertEquals(0, result.exitCode, "$output: ${result.stderr}")
            assertEquals("$agents/fixture/1.2.3/launch", linkTarget("${guest.bin}/fixture"), output)
        }
    }

    @Test
    fun `B-AGENT-VER a program too slow to answer fails as not answering, with the limit in its line`() {
        File(guest.payload).writeText("#!/bin/sh\nsleep 5\nprintf '%s\\n' 1.2.3\n")
        val script = AgentPhoneScripts.install(fixtureAgent(guest.hash))
        assertTrue(LIMIT in script)
        val result = guest.run(script.replace(LIMIT, ONE_SECOND))
        assertEquals(1, result.exitCode)
        // It was given one more run before it counted as not answering.
        assertTrue(AgentVersionCheck.RETRY_LINE in result.stderr, result.stderr)
        assertEquals(AgentVersionCheck.SLOW_LINE, lastMarker(result))
        assertEquals(AgentSetupFailure.NotStarted, AgentVersionCheck.failure(lastMarker(result)))
        assertFalse(isLink("${guest.bin}/fixture"))
    }

    @Test
    fun `B-AGENT-VER a first start too slow to answer gets one more run, and an answer then installs it`() {
        val mark = File(temp, "started-once")
        File(guest.payload).writeText(
            "#!/bin/sh\nif [ -e ${q(mark.path)} ]; then printf '%s\\n' 1.2.3; else : > ${q(mark.path)}; sleep 5; fi\n"
        )
        val script = AgentPhoneScripts.install(fixtureAgent(guest.hash)).replace(LIMIT, ONE_SECOND)
        val result = guest.run(script)
        assertEquals(0, result.exitCode, result.stderr)
        assertTrue(AgentVersionCheck.RETRY_LINE in result.stderr, result.stderr)
        assertFalse(AgentVersionCheck.SLOW_LINE in result.stderr, result.stderr)
        assertEquals("$agents/fixture/1.2.3/launch", linkTarget("${guest.bin}/fixture"))
    }

    @Test
    fun `B-AGENT-VER a version check past its limit leaves no process behind, even one ignoring the first signal`() {
        // The phone stops an app's agents past 32 child processes: a hung --version must not outlive its check.
        val pids = File(temp, "pids")
        File(guest.payload).writeText(
            "#!/bin/sh\ntrap '' TERM\nsleep 60 &\necho \$! >> ${q(pids.path)}\necho \$\$ >> ${q(pids.path)}\nwait\n"
        )
        val script = AgentPhoneScripts.install(fixtureAgent(guest.hash))
        assertTrue(LIMIT in script)
        val started = System.nanoTime()
        val result = guest.run(script.replace(LIMIT, ONE_SECOND))
        val seconds = (System.nanoTime() - started) / 1_000_000_000
        assertEquals(1, result.exitCode, result.stderr)
        assertEquals(AgentVersionCheck.SLOW_LINE, lastMarker(result))
        assertTrue(seconds < 30, "the check waited ${seconds}s for a process it should have killed")
        val recorded = pids.readLines().filter { it.isNotBlank() }
        assertEquals(4, recorded.size, "two runs, each a program and its child: $recorded")
        for (pid in recorded) assertFalse(alive(pid), "process $pid outlived the version check")
    }

    @Test
    fun `B-AGENT-VER a program that answers but leaves a process running installs at once, and that process is gone`() {
        val pids = File(temp, "pids")
        File(guest.payload).writeText(
            "#!/bin/sh\nsleep 60 &\necho \$! >> ${q(pids.path)}\nprintf '%s\\n' 1.2.3\n"
        )
        val started = System.nanoTime()
        val result = guest.run(AgentPhoneScripts.install(fixtureAgent(guest.hash)))
        val seconds = (System.nanoTime() - started) / 1_000_000_000
        assertEquals(0, result.exitCode, result.stderr)
        assertTrue(seconds < 30, "the check waited ${seconds}s for a process the program left behind")
        assertEquals("$agents/fixture/1.2.3/launch", linkTarget("${guest.bin}/fixture"))
        val recorded = pids.readLines().filter { it.isNotBlank() }
        // 21e5e51b54: the program answers its version twice, before the switch and again from its final place (the
        // prune of older versions waits for that second answer); each run's leftover process is gone.
        assertEquals(2, recorded.size, "$recorded")
        for (pid in recorded) assertFalse(alive(pid), "process $pid outlived the version check")
    }

    /** A live process (a zombie waiting for its parent to read it has already ended). */
    private fun alive(pid: String): Boolean {
        val stat = File("/proc/$pid/stat").takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }
        return stat != null && stat.substringAfterLast(") ").firstOrNull() != 'Z'
    }

    @Test
    fun `B-AGENT-VER a program that prints no version or fails keeps the Flutter line and reads as not answering`() {
        for (body in listOf("echo hello", "exit 3", "printf '%s\\n' 1.2.3; exit 2")) {
            File(guest.payload).writeText("#!/bin/sh\n$body\n")
            val result = guest.run(AgentPhoneScripts.install(fixtureAgent(guest.hash)))
            assertEquals(1, result.exitCode, body)
            assertEquals(AgentVersionCheck.SILENT_LINE, lastMarker(result), body)
            assertEquals(AgentSetupFailure.NotStarted, AgentVersionCheck.failure(lastMarker(result)), body)
            assertFalse("hello" in result.stdout + result.stderr, body)
        }
    }

    @Test
    fun `B-AGENT-VER a pinned download whose address answers 404 or 410 is withdrawn, with the downloader's status`() {
        for (code in listOf("404", "410")) {
            val result = guest.run(
                AgentPhoneScripts.install(fixtureAgent(guest.hash)),
                downloader = "oc_download() { oc_http=$code; echo '[oc] Download failed (curl exit 22): x' >&2; return 22; }",
            )
            assertEquals(22, result.exitCode, code)
            assertEquals(AgentVersionCheck.WITHDRAWN_PREFIX + "1.2.3", lastMarker(result), code)
            assertEquals(AgentSetupFailure.Withdrawn, AgentVersionCheck.failure(lastMarker(result)), code)
            assertFalse(exists(guest.ran))
        }
        // A dropped connection stays the downloader's own line.
        val dropped = guest.run(
            AgentPhoneScripts.install(fixtureAgent(guest.hash)),
            downloader = "oc_download() { oc_http=000; echo '[oc] Download failed (curl exit 7): x' >&2; return 7; }",
        )
        assertEquals(7, dropped.exitCode)
        assertEquals("[oc] Download failed (curl exit 7): x", lastMarker(dropped))
        assertEquals(null, AgentVersionCheck.failure(lastMarker(dropped)))
    }

    @Test
    fun `B-AGENT-VER an npm bundle's version check asks Gemini CLI not to start a second Node`() {
        val node = File("${guest.home}/.local/node/bin/node")
        node.parentFile.mkdirs()
        node.writeText("#!/bin/sh\nif [ \"\$1\" = --version ]; then echo v24.23.0; else exec /bin/sh \"\$@\"; fi\n")
        run(listOf("chmod", "700", node.path))
        // The entry answers only when asked not to relaunch, as a stand-in for the second Node.js it would start.
        archive(
            """import io, sys, tarfile
with tarfile.open(sys.argv[1], 'w:gz') as t:
 data=b'#!/bin/sh\n[ "${'$'}GEMINI_CLI_NO_RELAUNCH" = true ] && echo 1.2.3\n'
 m=tarfile.TarInfo('package/bundle/gemini.js'); m.size=len(data); m.mode=0o700; t.addfile(m, io.BytesIO(data))
""",
        )
        val agent = fixtureAgent(guest.hash, format = AgentArtifactFormat.NpmTarGz, member = "package/bundle/gemini.js")
        val installed = guest.run(AgentPhoneScripts.install(agent))
        assertEquals(0, installed.exitCode, installed.stderr)
        assertEquals(0, guest.run(AgentPhoneScripts.check(agent)).exitCode)
    }

    private fun createStaleAgentLeftovers(): List<String> {
        val base = "$agents/fixture"
        val hex = "a".repeat(64)
        val dirs = listOf("$base/1.0.0.new", "$base/1.0.0.old.4242", "$base/1.0.0.oc-good")
        for (path in dirs) mkdirs(path)
        val download = "$base/.downloads/1.0.0-x64-$hex"
        write(download, "old")
        val oldProbe = "$agents/.probe.old1"
        mkdirs(oldProbe)
        assertTrue(File(oldProbe).setLastModified(System.currentTimeMillis() - 2L * 24 * 60 * 60 * 1000))
        return dirs + listOf(download, oldProbe)
    }

    @Test
    fun `B-LINUX-310 an agent install removes leftovers of versions it no longer uses`() {
        val agent = fixtureAgent(guest.hash)
        val installed = guest.run(AgentPhoneScripts.install(agent))
        assertEquals(0, installed.exitCode, installed.stderr)
        val base = "$agents/fixture"
        val hex = "a".repeat(64)
        val go = createStaleAgentLeftovers()
        val pendingDir = "$base/0.9.0.new".also { mkdirs(it) }
        val pendingFile = "$base/0.9.0.oc-pending".also { write(it, "existing\n") }
        val inUse = File("$base/0.8.0.old.7").also { it.mkdirs() }
        val keptOld = "$base/1.2.3.old.4242".also { mkdirs(it) }
        val notes = "$base/notes.new".also { mkdirs(it) }
        val outside = "${temp.path}/outside".also { mkdirs(it) }
        val linked = "$base/0.7.0.new".also { link(it, outside) }
        val keptDownload = "$base/.downloads/1.2.3-x64-$hex".also { write(it, "keep") }
        val partialDownload = "$base/.downloads/partial".also { write(it, "part") }
        val freshProbe = "$agents/.probe.new1".also { mkdirs(it) }
        val stay = listOf(
            pendingDir, pendingFile, inUse.path, keptOld, notes,
            outside, linked, keptDownload, partialDownload, freshProbe,
        )
        // Stand-in for a live process whose cwd is inUse (replacing `sleep 60`, which expired on slow
        // runners before the third install finished): stay in inUse until the third-install marker
        // appears, bounded at 180 s so a crashed test never leaves a background process behind.
        val doneMarker = "${temp.path}/third-install-done"
        val holder = ProcessBuilder(
            "sh",
            "-c",
            "i=0; while [ ! -e ${q(doneMarker)} ] && [ \"\$i\" -lt 180 ]; do sleep 1; i=\$((i + 1)); done",
        ).directory(inUse).start()
        try {
            val again = guest.run(AgentPhoneScripts.install(agent))
            assertEquals(0, again.exitCode, again.stderr)
            for (path in go) assertFalse(exists(path), path)
            for (path in stay) assertTrue(exists(path), path)
            assertTrue(isLink(linked))
            val listing = File(base).list()!!.sorted()
            val third = guest.run(AgentPhoneScripts.install(agent))
            assertEquals(0, third.exitCode, third.stderr)
            assertTrue(holder.isAlive, "in-use holder exited before third install finished")
            assertEquals(listing, File(base).list()!!.sorted())
        } finally {
            write(doneMarker, "done")
            holder.destroyForcibly()
        }
    }

    @Test
    fun `B-LINUX-310 the check script removes no stale leftover`() {
        val agent = fixtureAgent(guest.hash)
        val installed = guest.run(AgentPhoneScripts.install(agent))
        assertEquals(0, installed.exitCode, installed.stderr)
        val go = createStaleAgentLeftovers()
        val checked = guest.run(AgentPhoneScripts.check(agent))
        assertEquals(0, checked.exitCode, checked.stderr)
        for (path in go) assertTrue(exists(path), path)
    }

    @Test
    fun `B-LINUX-122 shipped Claude 2_1_333 survives simulated upgrade and later cleanup`() =
        assertShippedClaudeSurvivesUpgradeAndCleanup(guest, agents)

    @Test
    fun `B-LINUX-122 interrupted switch and failed replacement relaunch working 2_1_333 with auth intact`() =
        assertInterruptedSwitchRelaunchesShippedClaude(guest, agents)

    @Test
    fun `B-LINUX-122 rollback enforces pin, hash and version without scanning or automatic downgrade`() =
        assertShippedRollbackEnforcesPinHashAndVersion(guest, agents)
}

private fun shippedOfficialClaudeRecipe(): AgentInstallRecipe =
    AgentCatalog.builtIn.byId(AgentId.CLAUDE)!!.recipe!!

private fun withSyntheticShippedSha(script: String, syntheticHash: String): String =
    script.replace(
        shippedOfficialClaudeRecipe().artifacts.getValue(AgentArchitecture.X64).sha256,
        syntheticHash,
    )

private fun installShippedClaude(guest: PhoneGuest): Pair<AgentDescriptor, String> {
    guest.prepare(version = "2.1.333")
    val shippedHash = guest.hash
    val shipped = fixtureAgent(shippedHash, id = "claude", version = "2.1.333")
    val installed = guest.run(AgentPhoneScripts.install(shipped))
    assertEquals(0, installed.exitCode, installed.stderr)
    return shipped to shippedHash
}

private fun plantSyntheticAuth(guest: PhoneGuest): Pair<File, String> {
    val authDir = "${guest.home}/.oc-profiles/profile-1/claude"
    mkdirs(authDir)
    val marker = File("$authDir/auth-marker").also { it.writeText("synthetic-auth-v1") }
    link("${guest.home}/.claude", authDir)
    return marker to authDir
}

private fun assertSyntheticAuthIntact(guest: PhoneGuest, marker: File, authDir: String) {
    assertEquals("synthetic-auth-v1", marker.readText())
    assertEquals(authDir, linkTarget("${guest.home}/.claude"))
}

private fun coldRelaunchClaude(guest: PhoneGuest): ShResult =
    run(
        listOf("${guest.bin}/claude", "--version"),
        environment = mapOf("HOME" to guest.home, "PATH" to "${guest.bin}:$TEST_PATH"),
        workingDirectory = guest.root,
    )

private fun simulateInterruptedSwitch(guest: PhoneGuest, agents: String, version: String, pendingCode: Boolean) {
    val target = "$agents/claude/$version"
    mkdirs(target)
    File("$target/launch").writeText("#!/bin/sh\nexit 2\n")
    if (pendingCode) File("$target.oc-pending").writeText("new\n")
    val bin = File("${guest.bin}/claude")
    assertTrue(bin.renameTo(File("${guest.bin}/claude.oc-good")))
    link(bin.path, "$target/launch")
    File("${bin.path}.oc-pending").writeText("existing\n")
}

private fun runPreviousShipped(guest: PhoneGuest, upgraded: AgentDescriptor, syntheticHash: String): ShResult =
    guest.run(withSyntheticShippedSha(AgentPhoneScripts.previousVersion(upgraded), syntheticHash))

private fun runRollbackToShipped(guest: PhoneGuest, upgraded: AgentDescriptor, syntheticHash: String): ShResult =
    guest.run(withSyntheticShippedSha(AgentPhoneScripts.usePreviousVersion(upgraded, "2.1.333"), syntheticHash))

private fun assertShippedRollbackRefused(
    guest: PhoneGuest,
    agents: String,
    upgraded: AgentDescriptor,
    syntheticHash: String,
) {
    assertNotEquals(0, runPreviousShipped(guest, upgraded, syntheticHash).exitCode)
    assertNotEquals(0, runRollbackToShipped(guest, upgraded, syntheticHash).exitCode)
    assertEquals("$agents/claude/2.1.346/launch", linkTarget("${guest.bin}/claude"))
}

private fun assertShippedClaudeSurvivesUpgradeAndCleanup(guest: PhoneGuest, agents: String) {
    val (shipped, shippedHash) = installShippedClaude(guest)
    val (authMarker, authDir) = plantSyntheticAuth(guest)
    mkdirs("$agents/claude/2.1.330")
    guest.prepare(version = "2.1.346")
    val upgraded = fixtureAgent(guest.hash, id = "claude", version = "2.1.346")
    assertEquals(0, guest.run(AgentPhoneScripts.install(upgraded)).exitCode)
    assertEquals("$agents/claude/2.1.346/launch", linkTarget("${guest.bin}/claude"))
    assertFalse(exists("$agents/claude/2.1.330"))
    assertTrue(exists("$agents/claude/2.1.333/payload/claude"))
    assertTrue(exists("$agents/claude/2.1.333/.oc-pin"))
    repeat(2) { assertEquals(0, guest.run(AgentPhoneScripts.check(upgraded)).exitCode) }
    assertEquals(0, guest.run(AgentPhoneScripts.install(upgraded)).exitCode)
    assertTrue(exists("$agents/claude/2.1.333/payload/claude"))
    val official = shippedOfficialClaudeRecipe()
    val previousScript = AgentPhoneScripts.previousVersion(upgraded)
    for (artifact in official.artifacts.values) {
        assertTrue(artifact.url in previousScript, artifact.url)
        assertTrue(artifact.sha256 in previousScript, artifact.sha256)
        assertTrue("oc_bytes=${artifact.downloadBytes}" in previousScript)
    }
    val available = guest.run(withSyntheticShippedSha(previousScript, shippedHash))
    assertEquals(0, available.exitCode, available.stderr)
    assertEquals("2.1.333\n", available.stdout)
    assertEquals("$agents/claude/2.1.346/launch", linkTarget("${guest.bin}/claude"))
    File("$agents/claude/2.1.333/launch").writeText("#!/bin/sh\nexit 99\n")
    val restored = runRollbackToShipped(guest, upgraded, shippedHash)
    assertEquals(0, restored.exitCode, restored.stderr)
    assertEquals("2.1.333\n", restored.stdout)
    assertEquals("$agents/claude/2.1.333/launch", linkTarget("${guest.bin}/claude"))
    val relaunched = coldRelaunchClaude(guest)
    assertEquals(0, relaunched.exitCode, relaunched.stderr)
    assertEquals("2.1.333\n", relaunched.stdout)
    assertEquals(0, guest.run(AgentPhoneScripts.check(shipped)).exitCode)
    assertSyntheticAuthIntact(guest, authMarker, authDir)
}

private fun assertInterruptedSwitchRelaunchesShippedClaude(guest: PhoneGuest, agents: String) {
    val (shipped, shippedHash) = installShippedClaude(guest)
    val (authMarker, authDir) = plantSyntheticAuth(guest)
    File(guest.payload).writeText(
        "#!/bin/sh\ncase \"\$0\" in *\".new/\"*) printf \"2.1.346\\n\";; *) exit 2;; esac\n",
    )
    val upgraded = fixtureAgent(guest.hash, id = "claude", version = "2.1.346")
    val failed = guest.run(AgentPhoneScripts.install(upgraded))
    assertNotEquals(0, failed.exitCode)
    assertTrue("Claude could not finish updating. Run setup again." in failed.stderr, failed.stderr)
    assertEquals("$agents/claude/2.1.333/launch", linkTarget("${guest.bin}/claude"))
    assertFalse(exists("$agents/claude/2.1.346"))
    val afterFailure = coldRelaunchClaude(guest)
    assertEquals(0, afterFailure.exitCode, afterFailure.stderr)
    assertEquals("2.1.333\n", afterFailure.stdout)
    assertSyntheticAuthIntact(guest, authMarker, authDir)
    simulateInterruptedSwitch(guest, agents, "2.1.346", pendingCode = true)
    assertNotEquals(0, guest.run(AgentPhoneScripts.check(upgraded)).exitCode)
    assertFalse(exists("$agents/claude/2.1.346"))
    assertFalse(exists("$agents/claude/2.1.346.oc-pending"))
    assertFalse(exists("${guest.bin}/claude.oc-pending"))
    assertEquals("$agents/claude/2.1.333/launch", linkTarget("${guest.bin}/claude"))
    val afterCheckRecovery = coldRelaunchClaude(guest)
    assertEquals(0, afterCheckRecovery.exitCode, afterCheckRecovery.stderr)
    assertEquals("2.1.333\n", afterCheckRecovery.stdout)
    simulateInterruptedSwitch(guest, agents, "2.1.346", pendingCode = false)
    val recovered = runPreviousShipped(guest, upgraded, shippedHash)
    assertEquals(0, recovered.exitCode, recovered.stderr)
    assertEquals("2.1.333\n", recovered.stdout)
    assertFalse(exists("${guest.bin}/claude.oc-pending"))
    assertEquals("$agents/claude/2.1.333/launch", linkTarget("${guest.bin}/claude"))
    val afterLinkRecovery = coldRelaunchClaude(guest)
    assertEquals(0, afterLinkRecovery.exitCode, afterLinkRecovery.stderr)
    assertEquals("2.1.333\n", afterLinkRecovery.stdout)
    assertEquals(0, guest.run(AgentPhoneScripts.check(shipped)).exitCode)
    assertSyntheticAuthIntact(guest, authMarker, authDir)
}

private fun assertShippedRollbackEnforcesPinHashAndVersion(guest: PhoneGuest, agents: String) {
    val (shipped, shippedHash) = installShippedClaude(guest)
    guest.prepare(version = "2.1.346")
    val upgraded = fixtureAgent(guest.hash, id = "claude", version = "2.1.346")
    assertEquals(0, guest.run(AgentPhoneScripts.install(upgraded)).exitCode)
    assertEquals("2.1.333", shippedOfficialClaudeRecipe().version)
    assertEquals("2.1.283", AgentPhoneScripts.previousClaudeVersion)
    val builtInClaude = AgentCatalog.builtIn.byId(AgentId.CLAUDE)!!
    assertTrue("/2.1.283/" in AgentPhoneScripts.previousVersion(builtInClaude))
    assertTrue("/2.1.283/" in AgentPhoneScripts.usePreviousVersion(builtInClaude, "2.1.283"))
    assertFailsWith<IllegalArgumentException> { AgentPhoneScripts.usePreviousVersion(builtInClaude, "2.1.333") }
    assertFailsWith<IllegalArgumentException> { AgentPhoneScripts.usePreviousVersion(upgraded, "2.1.332") }
    assertFailsWith<IllegalArgumentException> { AgentPhoneScripts.usePreviousVersion(upgraded, "2.1.346") }
    assertFailsWith<IllegalArgumentException> { AgentPhoneScripts.usePreviousVersion(upgraded, "2.1.283") }
    assertEquals(0, runPreviousShipped(guest, upgraded, shippedHash).exitCode)
    assertEquals("$agents/claude/2.1.346/launch", linkTarget("${guest.bin}/claude"))
    val prior = "$agents/claude/2.1.333"
    val pinFile = File("$prior/.oc-pin")
    val goodPin = pinFile.readText()
    pinFile.writeText("2.1.333|x64|${"0".repeat(64)}")
    assertShippedRollbackRefused(guest, agents, upgraded, shippedHash)
    pinFile.writeText(goodPin)
    val payloadFile = File("$prior/payload/claude")
    payloadFile.writeText("#!/bin/sh\nprintf '2.1.333\\n'\n# tampered\n")
    assertShippedRollbackRefused(guest, agents, upgraded, shippedHash)
    guest.prepare(version = "2.1.999")
    val wrongVersionHash = guest.hash
    payloadFile.writeBytes(File(guest.payload).readBytes())
    pinFile.writeText("2.1.333|x64|$wrongVersionHash")
    assertShippedRollbackRefused(guest, agents, upgraded, wrongVersionHash)
    File(prior).deleteRecursively()
    val decoy = "$agents/claude/2.1.332"
    mkdirs("$decoy/payload")
    File("$decoy/.oc-pin").writeText("2.1.332|x64|$shippedHash")
    File("$decoy/payload/claude").writeText("#!/bin/sh\nprintf '2.1.332\\n'\n")
    assertNotEquals(0, runPreviousShipped(guest, upgraded, shippedHash).exitCode)
    assertEquals("$agents/claude/2.1.346/launch", linkTarget("${guest.bin}/claude"))
    assertEquals("2.1.333", shipped.recipe!!.version)
}
