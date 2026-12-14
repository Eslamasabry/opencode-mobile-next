package io.github.eslamasabry.oc.engine.agents.scripts

import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.catalog.AgentArchitecture
import io.github.eslamasabry.oc.engine.agents.catalog.AgentArtifactFormat
import io.github.eslamasabry.oc.engine.agents.catalog.AgentCatalog
import io.github.eslamasabry.oc.engine.agents.catalog.AgentPins
import io.github.eslamasabry.oc.engine.agents.catalog.VERIFIED_MOVES
import io.github.eslamasabry.oc.engine.agents.catalog.VerifiedMove
import io.github.eslamasabry.oc.engine.agents.install.AgentAutoUpdater
import io.github.eslamasabry.oc.engine.agents.install.AgentPinMove
import io.github.eslamasabry.oc.engine.agents.install.AgentPinRule
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateHost
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateJobs
import kotlinx.coroutines.test.runTest
import java.io.File
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The moved pins on a synthetic phone: each moved agent's real install script, with only its pinned SHA-256 swapped
 * for a synthetic payload's. Nothing is downloaded, no real agent runs and no credential exists: the sign-in and the
 * saved sessions are synthetic files that must come through every step byte for byte.
 */
class PinnedAgentUpgradeTest {
    private lateinit var temp: File
    private val catalog = AgentCatalog.builtIn

    @BeforeTest
    fun setUp() {
        temp = tempDir("oc-pinned-upgrade-")
    }

    @AfterTest
    fun tearDown() {
        temp.deleteRecursively()
    }

    /** One synthetic phone: its own home, a fake `id`, `uname` and pinned private Node. */
    private inner class Phone(name: String, val machine: String) {
        val root = File(temp, name).also { it.mkdirs() }
        val home = "${root.path}/home"
        val agents = "$home/.local/share/oc-agents"
        val ran = "${root.path}/executed"

        init {
            mkdirs("$home/.local/bin")
            File("$home/.local/bin/id").writeText("#!/bin/sh\necho 1000\n")
            File("$home/.local/bin/uname").writeText("#!/bin/sh\necho $machine\n")
            val node = File("$home/.local/node/bin/node").also { it.parentFile.mkdirs() }
            node.writeText(
                "#!/bin/sh\nif [ \"\$1\" = --version ]; then echo ${AgentPins.builtIn.node.version}; " +
                    "else exec /bin/sh \"\$@\"; fi\n",
            )
            run(listOf("chmod", "700", "$home/.local/bin/id", "$home/.local/bin/uname", node.path))
        }

        fun run(script: String, downloader: String): ShResult = run(
            listOf(
                "bash",
                "-c",
                "$downloader\noc_stage() { :; }\noc_version() { printf '::oc version %s\\n' \"\$1\"; }\n" +
                    script.replace("/home/oc", home).replace("/usr/local/bin", "$home/usr-local-bin")
                        .replace("PATH=$home/.local/bin:/usr/bin:/bin", "PATH=$home/.local/bin:$TEST_PATH") +
                    "\n",
            ),
            environment = mapOf("HOME" to home, "PATH" to "$home/.local/bin:$TEST_PATH"),
            workingDirectory = root,
            timeoutSeconds = 120,
        )

        /** What `<executable> --version` prints through the active launcher; null when it does not run. */
        fun active(move: VerifiedMove): String? {
            val exe = catalog.byId(AgentId(move.id))!!.recipe!!.executable
            val r = run(listOf("$home/.local/bin/$exe", "--version"), environment = mapOf("PATH" to TEST_PATH))
            return if (r.exitCode == 0) r.stdout.trim() else null
        }
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

    /** A synthetic download in [move]'s format whose program prints [version] and leaves a mark when it runs. */
    private fun payload(phone: Phone, move: VerifiedMove, version: String, name: String): File {
        val file = File(phone.root, name)
        val program = "#!/bin/sh\nprintf x >> '${phone.ran}'\nprintf '%s\\n' '$version'\n"
        if (move.format == AgentArtifactFormat.Executable) {
            file.writeText(program)
            return file
        }
        // The whole tree is kept: a sibling beside the program (Codex's code-mode host, an npm package's files).
        val member = move.member!!
        val sibling = member.substringBeforeLast('/', "").let { if (it.isEmpty()) "sibling" else "$it/sibling" }
        val python =
            "import io, sys, tarfile\n" +
                "with tarfile.open(sys.argv[1], 'w:gz') as t:\n" +
                " entries = [(sys.argv[2], sys.argv[3].encode(), 0o755), (sys.argv[4], b'kept', 0o644)]\n" +
                " for name, data, mode in entries:\n" +
                "  m=tarfile.TarInfo(name); m.size=len(data); m.mode=mode; t.addfile(m, io.BytesIO(data))\n"
        assertEquals(0, run(listOf("python3", "-c", python, file.path, member, program, sibling)).exitCode)
        return file
    }

    /** [move]'s real install script on [arch], or the previous pin's (the same recipe at [move]'s old version). */
    private fun script(move: VerifiedMove, arch: AgentArchitecture, previous: Boolean, synthetic: File): String {
        var text = AgentPhoneScripts.install(catalog.byId(AgentId(move.id))!!)
        if (previous) {
            text = text.replace(move.version.replace(".", "\\."), move.previous.replace(".", "\\."))
                .replace(move.version, move.previous)
        }
        return text.replace(move.artifacts.getValue(arch).sha256, sha256(synthetic))
    }

    private fun copy(file: File) = "oc_download() { cp '${file.path}' \"\$2\"; }"

    /** The synthetic sign-in and saved sessions of [move]'s agent: path to bytes. */
    private fun account(phone: Phone, move: VerifiedMove): Map<String, String> {
        val files = mapOf(
            "${phone.home}/.oc-profiles/p1/${move.id}/auth.json" to "{\"synthetic\":\"sign-in of ${move.id}\"}",
            "${phone.home}/.${move.id}/sessions/one.jsonl" to "{\"synthetic\":\"session\"}\n",
        )
        for ((path, text) in files) File(path).also { it.parentFile.mkdirs() }.writeText(text)
        return files
    }

    private fun assertAccountKept(account: Map<String, String>, step: String) {
        for ((path, text) in account) assertEquals(text, File(path).readText(), "$step: $path")
    }

    private fun coldInstall(move: VerifiedMove, arch: AgentArchitecture, machine: String) {
        val label = "${move.id} ${arch.wire} cold"
        val phone = Phone("cold-${move.id}-${arch.wire}", machine)
        val next = payload(phone, move, move.version, "next")
        val result = phone.run(script(move, arch, previous = false, next), copy(next))
        assertEquals(0, result.exitCode, "$label: ${result.stderr}")
        val pin = File("${phone.agents}/${move.id}/${move.version}/.oc-pin").readText()
        assertEquals("${move.version}|${arch.wire}|${sha256(next)}", pin, label)
        assertEquals(move.version, phone.active(move), label)
    }

    private fun warmUpdate(move: VerifiedMove, arch: AgentArchitecture, machine: String, failures: Boolean) {
        val label = "${move.id} ${arch.wire}"
        val phone = Phone("warm-${move.id}-${arch.wire}", machine)
        val old = payload(phone, move, move.previous, "old")
        assertEquals(0, phone.run(script(move, arch, previous = true, old), copy(old)).exitCode, "$label previous pin")
        val account = account(phone, move)
        val next = payload(phone, move, move.version, "next")
        val install = script(move, arch, previous = false, next)
        if (failures) {
            // Cancelled mid-download: the previous copy stays the active one.
            val cut = phone.run(install, "oc_download() { head -c 12 '${next.path}' > \"\$2\"; return 18; }")
            assertEquals(18, cut.exitCode, "$label cancelled")
            assertEquals(move.previous, phone.active(move), "$label cancelled")
            // A download that fails verification is never run and never activated.
            File(phone.ran).delete()
            val bad = phone.run(install, copy(old))
            assertNotEquals(0, bad.exitCode, "$label wrong bytes")
            assertTrue("did not match its checksum" in bad.stderr, bad.stderr)
            assertFalse(File(phone.ran).exists(), "$label: the unverified download ran")
            assertEquals(move.previous, phone.active(move), "$label wrong bytes")
            // A verified download that names another version is rolled back.
            val other = payload(phone, move, "${move.version}9", "other")
            val wrong = phone.run(script(move, arch, previous = false, other), copy(other))
            assertNotEquals(0, wrong.exitCode, "$label other version")
            assertEquals(move.previous, phone.active(move), "$label other version")
            assertAccountKept(account, "$label failed updates")
        }
        val done = phone.run(install, copy(next))
        assertEquals(0, done.exitCode, "$label update: ${done.stderr}")
        assertEquals(move.version, phone.active(move), "$label update")
        assertAccountKept(account, "$label update")
    }

    private class Jobs : AgentUpdateJobs {
        val started = mutableListOf<AgentId>()
        override val running = false
        override val failed = false
        override suspend fun update(agent: AgentId): Boolean = true.also { started += agent }
    }

    private fun host(id: AgentId, chosen: () -> Boolean) = object : AgentUpdateHost {
        override fun updateAllowed(agent: AgentId) = chosen()
        override suspend fun refresh() = Unit
        override val readDue = false
        override suspend fun read() = Unit
        override val installed = listOf(id)
        override val behind = setOf(id)
        override val helperBehind = false
        override val pinKey = "moved pins"
        override val switchPending = false
        override val installProblem = false
        override val metered = false
    }

    /** The previous copy is an update, a newer one is left alone, and nothing moves until the person chose Update. */
    private suspend fun neverForcedNorDowngraded(move: VerifiedMove) {
        assertEquals(AgentPinMove.Update, AgentPinRule.move(move.previous, move.version), move.id)
        val newer = move.version.split('.').let { (a, b, c) -> "$a.$b.${c.toInt() + 1}" }
        assertEquals(AgentPinMove.None, AgentPinRule.move(newer, move.version, reinstall = true), move.id)
        var chosen = false
        val jobs = Jobs()
        val updater = AgentAutoUpdater(host(AgentId(move.id)) { chosen }, jobs) { false }
        repeat(3) { updater.changed() }
        assertTrue(jobs.started.isEmpty(), "${move.id} was updated without the person's choice")
        chosen = true
        updater.changed()
        assertEquals(listOf(AgentId(move.id)), jobs.started)
    }

    @Test
    fun `B-AGENT-UPD-024 moved pins install cold, update warm copies keeping sign-in, roll back and never force`() {
        // OpenCode 2 is installed by the managed runtime (AGENTS-03), not by this script.
        val phoneAgents = VERIFIED_MOVES.filter { it.id != "opencode2" }
        val ids = listOf("codex", "antigravity", "gemini", "qwen", "goose", "omp-acp", "fx")
        assertEquals(ids, phoneAgents.map { it.id })
        val machines = mapOf(AgentArchitecture.Arm64 to "aarch64", AgentArchitecture.X64 to "x86_64")
        for (move in phoneAgents) {
            assertEquals(move.version, catalog.byId(AgentId(move.id))!!.recipe!!.version, move.id)
            for ((arch, machine) in machines) {
                coldInstall(move, arch, machine)
                warmUpdate(move, arch, machine, failures = arch == AgentArchitecture.Arm64)
            }
        }
        // The shell runs above take real time; the update choice below runs on the test's virtual clock.
        runTest { for (move in phoneAgents) neverForcedNorDowngraded(move) }
    }
}
