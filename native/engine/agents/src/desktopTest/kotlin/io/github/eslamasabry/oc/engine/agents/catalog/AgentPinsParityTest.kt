package io.github.eslamasabry.oc.engine.agents.catalog

import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.certification.AGENT_CERTIFICATION_JSON
import io.github.eslamasabry.oc.engine.agents.gate.CheckRequiredReason
import io.github.eslamasabry.oc.engine.agents.gate.PhoneGate
import io.github.eslamasabry.oc.engine.agents.json.AgentJson
import io.github.eslamasabry.oc.engine.agents.scripts.AgentPhoneScripts
import io.github.eslamasabry.oc.engine.agents.scripts.ClaudeScripts
import io.github.eslamasabry.oc.engine.agents.scripts.PaseoPhoneScripts
import io.github.eslamasabry.oc.engine.agents.scripts.freezeTipSource
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One download of a verified pin move: the values the project lead checked against the real files. */
internal class VerifiedArtifact(val url: String, val sha256: String, val downloadBytes: Long, val installedBytes: Long)

/** How an agent's download is unpacked: its format and the program inside it (unchanged by a move). */
internal class Packed(val format: AgentArtifactFormat, val member: String?)

/** One agent's verified move: [previous] is the pin it moves from. */
internal class VerifiedMove(
    val id: String,
    val previous: String,
    val version: String,
    val packed: Packed,
    val arm64: VerifiedArtifact,
    val x64: VerifiedArtifact,
) {
    val format: AgentArtifactFormat get() = packed.format
    val member: String? get() = packed.member

    val artifacts: Map<AgentArchitecture, VerifiedArtifact>
        get() = mapOf(AgentArchitecture.Arm64 to arm64, AgentArchitecture.X64 to x64)
}

private const val NPM = "https://registry.npmjs.org"
private const val GITHUB = "https://github.com"
private const val AGY = "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.30-6546581994995712"

/**
 * The AGENTS-02 move (the lead's moves.json, SHA-256 43cefd8cfa83c0af…88001, verified on the VPS): every value is the
 * downloaded file's own. installedBytes follows the installer: a plain executable is copied as it is; a tar.gz is
 * extracted whole (EXTRACT_PY keeps every entry, so Codex's package counts its whole tree); an npm package is the
 * registry's unpackedSize. Lead addendum #4039 replaced the OpenCode 2 and fx installed sizes with the sum of every
 * regular file of the exact archives. Claude Code is not here: it stays at its shipped 2.1.333 (lead decision; 2.1.346
 * waits for its own device qualification, outside the tested lists).
 */
internal val VERIFIED_MOVES: List<VerifiedMove> = listOf(
    VerifiedMove(
        "opencode2", "2.4.3", "2.5.1", Packed(AgentArtifactFormat.TarGz, "package/bin/opencode"),
        VerifiedArtifact(
            "$NPM/@opencode/cli-linux-arm64/-/cli-linux-arm64-2.5.1.tgz",
            "c9d41425539eb25d55270ef97ab8ea24275f533d34d2eb08ce7101fb41207b14", 131421417, 267832551,
        ),
        VerifiedArtifact(
            "$NPM/@opencode/cli-linux-x64-baseline/-/cli-linux-x64-baseline-2.5.1.tgz",
            "a8899a01c7a10c1d57d03796091e43d1d72d748b6b817c9b4806e83378e0ab53", 133651885, 274344356,
        ),
    ),
    VerifiedMove(
        "codex", "0.172.0", "0.177.4", Packed(AgentArtifactFormat.TarGz, "bin/codex"),
        VerifiedArtifact(
            "$GITHUB/openai/codex/releases/download/rust-v0.177.4/codex-package-aarch64-unknown-linux-musl.tar.gz",
            "708fa553af00bb0ced3695b4d461517a27274aa95bb0d4431061e71f962c0f94", 193796687, 496710084,
        ),
        VerifiedArtifact(
            "$GITHUB/openai/codex/releases/download/rust-v0.177.4/codex-package-x86_64-unknown-linux-musl.tar.gz",
            "5723c51c71532ed4b14f842a1378b1662ec893164613f639aa61a6bdb13248e9", 191915980, 497711630,
        ),
    ),
    VerifiedMove(
        "antigravity", "1.5.20", "1.5.30", Packed(AgentArtifactFormat.TarGz, "antigravity"),
        VerifiedArtifact(
            "$AGY/linux-arm/cli_linux_arm64.tar.gz",
            "7e03cd5ba796e4ee2c961e3085a1fe6561e7bb554e5f27f4c7535171c33ed192", 110842222, 324162536,
        ),
        VerifiedArtifact(
            "$AGY/linux-x64/cli_linux_x64.tar.gz",
            "716f4af3c71492cb6b42a71bce39cce7f861c301f6919ba5348c295adb036060", 121189949, 344859624,
        ),
    ),
    VerifiedMove(
        "gemini", "0.71.1", "0.73.0", Packed(AgentArtifactFormat.NpmTarGz, "package/bundle/gemini.js"),
        VerifiedArtifact(
            "$NPM/@google/gemini-cli/-/gemini-cli-0.73.0.tgz",
            "e0353318f007d18db3f66033f24d918e0b106ee1b19b904388117cfab06194d0", 20921719, 98895589,
        ),
        VerifiedArtifact(
            "$NPM/@google/gemini-cli/-/gemini-cli-0.73.0.tgz",
            "e0353318f007d18db3f66033f24d918e0b106ee1b19b904388117cfab06194d0", 20921719, 98895589,
        ),
    ),
    VerifiedMove(
        "qwen", "0.29.1", "0.30.0", Packed(AgentArtifactFormat.NpmTarGz, "package/cli-entry.js"),
        VerifiedArtifact(
            "$NPM/@qwen-code/qwen-code/-/qwen-code-0.30.0.tgz",
            "577e4c4e7685c390c3e148b9074f0f535c94b54dbef568b211e4b13902e3fef4", 34244042, 139686306,
        ),
        VerifiedArtifact(
            "$NPM/@qwen-code/qwen-code/-/qwen-code-0.30.0.tgz",
            "577e4c4e7685c390c3e148b9074f0f535c94b54dbef568b211e4b13902e3fef4", 34244042, 139686306,
        ),
    ),
    VerifiedMove(
        "goose", "1.61.1", "1.63.0", Packed(AgentArtifactFormat.TarGz, "./goose"),
        VerifiedArtifact(
            "$GITHUB/aaif-goose/goose/releases/download/v1.63.0/goose-aarch64-unknown-linux-gnu.tar.gz",
            "7b86555205552bd91c17d5e27c57adff5b4202b88194a177500ab57c5d363958", 64782053, 201024008,
        ),
        VerifiedArtifact(
            "$GITHUB/aaif-goose/goose/releases/download/v1.63.0/goose-x86_64-unknown-linux-gnu.tar.gz",
            "8d193e48ebb5deb9fe8f1f151b49127d04c7cfa8d174beb9084ab0c7e7f0842e", 63763231, 214247544,
        ),
    ),
    VerifiedMove(
        "omp-acp", "19.4.0", "19.6.0", Packed(AgentArtifactFormat.Executable, null),
        VerifiedArtifact(
            "$GITHUB/can1357/oh-my-pi/releases/download/v19.6.0/omp-linux-arm64",
            "dbb26b44da4a7ac87ce24fd83df46da4b735a43a9c873782c2fda9b29fb33172", 322948088, 322948088,
        ),
        VerifiedArtifact(
            "$GITHUB/can1357/oh-my-pi/releases/download/v19.6.0/omp-linux-x64",
            "7e2a5ce837f9924b7f7f3fbd5f74577fdccf08f97e42876d4481472e27c26d7c", 325777584, 325777584,
        ),
    ),
    VerifiedMove(
        "fx", "0.0.18", "0.0.20", Packed(AgentArtifactFormat.TarGz, "fx"),
        VerifiedArtifact(
            "$GITHUB/vercel-labs/fx/releases/download/v0.0.20/fx-linux-aarch64.tar.gz",
            "cbe0e41a57e031d841f333a83ca18acc3dd0a33943ecbe91a428420a6adb72c8", 5620034, 8034057,
        ),
        VerifiedArtifact(
            "$GITHUB/vercel-labs/fx/releases/download/v0.0.20/fx-linux-x86_64.tar.gz",
            "20bd61ac3d0558344d540f114d05088fc9f9f4cfeacfed394e785c9ac5af684a", 6112627, 10779825,
        ),
    ),
)

/**
 * Lead addendum #4039: Kilo and Cline keep every pin but installedBytes, which becomes the sum of all regular files
 * of the exact archive (verified on the VPS, as are the OpenCode 2 and fx sizes above). arm64 first, then x64.
 */
internal val INSTALLED_ONLY: Map<String, Pair<Long, Long>> = mapOf(
    "kilo" to (332194710L to 333305074L),
    "cline" to (167129192L to 166694166L),
)

/** The installer's cap on an archive's whole extracted size (EXTRACT_PY). */
private const val EXTRACT_LIMIT = 2_147_483_648L

/**
 * SHA-256 of agent-pins.json with each moved value of [VERIFIED_MOVES] and [INSTALLED_ONLY] replaced by "#": every
 * other byte (Claude Code, the rest of Kilo and Cline, Paseo, Node, both tested lists, every format, member, launch and
 * sign-in) as the base had it. The base file masked with its own old values gives the same digest.
 */
private const val UNMOVED_SHA256 = "66b14ebdf715e0267dd802aff8921cb0dcc51a01ce16e72550bd402921b79b20"

/**
 * Plan 17 §1.3: the pins are copied VERBATIM from the Flutter freeze tip. These read the Dart sources in the same
 * repository and compare every URL, hash, version and size byte for byte, and the generated Kotlin with the JSON file.
 */
class AgentPinsParityTest {
    /**
     * Agents added to Flutter after the freeze tip that this repository's Dart sources still lack: they are checked
     * against the commit's literal values below, not against the (older) Dart file.
     */
    // Agents whose pins moved after the Flutter freeze (Flutter takes no new work since 2026-11-08): checked on their
    // own below, and their old Flutter entries are left out of the comparison.
    private val postFreeze =
        setOf(
            "antigravity", "opencode2", "claude", "codex", "goose", "omp-acp", "fx", "qwen", "kilo", "cline",
            "gemini",
        )

    private val repo: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "native/settings.gradle.kts").isFile }
    // The catalog and the tested sets come from the freeze tip's copies: since the master merge (4a0eac1cf4) lib/ holds
    // the released 2.1.5 app, which predates the Gemini, Qwen, Kilo and Cline pins and the extra tested versions.
    private val dartCatalog = freezeTipSource("lib/domain/agent_catalog.dart")
        .let { it.substring(it.indexOf("AgentCatalog _builtInCatalog()")) }
        .replace("'\$github", "'https://github.com")
    private val testedVersions = freezeTipSource("lib/paseo/tested_versions.dart")
    private val pinsFile = File(repo, "native/engine/agents/pins/agent-pins.json")

    @Test
    fun `B-AGENT-008 the generated Kotlin pins equal the pins file byte for byte`() {
        assertEquals(pinsFile.readText(), AGENT_PINS_JSON)
    }

    @Test
    fun `B-AGENT-008 the moved records and their Kotlin mirror equal the verified moves, and nothing else moved`() {
        assertEquals(pinsFile.readText(), AGENT_PINS_JSON, "the Kotlin mirror")
        val catalog = AgentPins.builtIn.catalog()
        var records = 0
        for (move in VERIFIED_MOVES) {
            val recipe = catalog.byId(AgentId(move.id))!!.recipe!!
            assertEquals(move.version, recipe.version, move.id)
            for ((arch, want) in move.artifacts) {
                val got = recipe.artifacts.getValue(arch)
                val label = "${move.id} ${arch.wire}"
                assertEquals(want.url, got.url, label)
                assertTrue(move.version in got.url, label)
                assertEquals(want.sha256, got.sha256, label)
                assertEquals(want.downloadBytes, got.downloadBytes, label)
                assertEquals(want.installedBytes, got.installedBytes, label)
                assertEquals(move.format, got.format, label)
                assertEquals(move.member, got.archiveMember, label)
                // The installer's own rule: a plain executable is copied as it is; an archive is extracted whole,
                // bigger than its download and within the extractor's cap.
                if (got.format == AgentArtifactFormat.Executable) {
                    assertEquals(want.downloadBytes, want.installedBytes, label)
                } else {
                    assertTrue(want.downloadBytes < want.installedBytes, label)
                    assertTrue(want.installedBytes <= EXTRACT_LIMIT, label)
                }
                records++
            }
        }
        assertEquals(16, records)
        assertTrue("sum(row[2] for row in rows) > $EXTRACT_LIMIT" in AgentPhoneScripts.EXTRACT_PY)
        // Addendum #4039: Kilo and Cline move their installed size only, to the whole extracted tree.
        val sized = INSTALLED_ONLY.flatMap { (id, sizes) ->
            val artifacts = catalog.byId(AgentId(id))!!.recipe!!.artifacts
            listOf(AgentArchitecture.Arm64 to sizes.first, AgentArchitecture.X64 to sizes.second).map { (arch, size) ->
                val got = artifacts.getValue(arch)
                assertEquals(size, got.installedBytes, "$id ${arch.wire}")
                assertTrue(got.downloadBytes!! < size && size <= EXTRACT_LIMIT, "$id ${arch.wire}")
                "\"installedBytes\": $size\n"
            }
        }
        // Everything that did not move is the base file byte for byte.
        val needles = sized + VERIFIED_MOVES.flatMap { move ->
            listOf("\"version\": \"${move.version}\"") + move.artifacts.values.flatMap { a ->
                listOf(
                    "\"url\": \"${a.url}\"",
                    "\"sha256\": \"${a.sha256}\"",
                    "\"downloadBytes\": ${a.downloadBytes},",
                    "\"installedBytes\": ${a.installedBytes}\n",
                )
            }
        }
        val masked = needles.distinct().fold(AGENT_PINS_JSON) { text, needle ->
            assertTrue(needle in text, "the pins file lacks $needle")
            text.replace(needle, "#")
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(masked.toByteArray())
        assertEquals(UNMOVED_SHA256, digest.joinToString("") { "%02x".format(it) })
    }

    @Test
    fun `B-AGENT-009 the move changes no device qualification, and a copy proven at its old pin keeps working`() {
        val pins = AgentPins.builtIn
        // The device-tested lists stay as they were: the move claims no new proof.
        assertEquals(
            listOf("2.1.283", "2.1.294", "2.1.316", "2.1.319", "2.1.321", "2.1.325", "2.1.327", "2.1.330", "2.1.333"),
            pins.claudeCodeTestedVersions,
        )
        assertEquals(
            listOf("0.9.2", "0.11.2", "0.12.0", "0.13.2", "0.14.0", "0.15.3", "0.15.4", "0.16.1", "0.17.3", "0.18.2"),
            pins.paseoTestedVersions,
        )
        val catalog = pins.catalog()
        for (move in VERIFIED_MOVES) {
            val agent = catalog.byId(AgentId(move.id))!!
            assertEquals(move.version, agent.recipe!!.version, move.id)
            // The bundled certification names no moved version: nothing was proven on a phone yet.
            assertFalse("\"agentVersion\": \"${move.version}\"" in AGENT_CERTIFICATION_JSON, move.id)
            for (arch in AgentArchitecture.entries) {
                val label = "${move.id} ${arch.wire}"
                // A phone check passed at the old pin (its artifact's hash is any other one).
                val old = listOf(move.id, move.previous, "a".repeat(64), pins.paseo.version)
                val fingerprint = AgentJson.encodeStrings(old + listOf(pins.paseo.packageLockSha256, pins.node.version))
                val proof = PhoneGate.entry(fingerprint, arch, move.previous)
                // That proof never stands in for the new pin, which asks for its own phone check.
                assertEquals(CheckRequiredReason.AgentVersion, PhoneGate.changeReason(proof, agent, pins), label)
                assertFalse(PhoneGate.qualifies(proof, agent, arch, pins, move.version), label)
                // The copy it proved keeps working behind the pin, on its own CPU only.
                assertEquals(move.previous, PhoneGate.olderQualifiedVersion(proof, agent, arch, pins), label)
                val other = AgentArchitecture.entries.first { it != arch }
                assertNull(PhoneGate.olderQualifiedVersion(proof, agent, other, pins), label)
            }
        }
    }

    @Test
    fun `B-AGENT-008 every catalog URL, hash and size equals the freeze tip`() {
        val pins = AgentPins.builtIn
        val catalog = pins.catalog()
        // The Flutter catalog without its entries for post-freeze agents (an entry runs from "entry(" to the next one).
        val entries = dartCatalog.split("\n      entry(")
        // An agent's artifact can also be a `final <id> = archive(...);` before the entries (qwen's is): that
        // definition belongs to the agent too, so a post-freeze agent's old copy of it is left out as well.
        val postFreezeDefinition = Regex("""final (\w+) = (?:archive|binary)\(.*?\n  \);\n""", RegexOption.DOT_MATCHES_ALL)
        val frozenDart = entries.filterNot { e -> postFreeze.any { id -> e.trimStart().startsWith("'$id'") } }
            .joinToString("\n      entry(")
            .let { text -> postFreezeDefinition.replace(text) { m -> if (m.groupValues[1] in postFreeze) "" else m.value } }
        val dartHashes = Regex("'([a-f0-9]{64})'").findAll(frozenDart).map { it.groupValues[1] }.toSet()
        val dartUrls = Regex("'(https://[^']+)'").findAll(frozenDart).map { it.groupValues[1] }
            .filter { it != "https://github.com" }.toSet() // the `const github` prefix itself
        val frozen = catalog.agents.filter { it.id.raw !in postFreeze }
        val ourHashes = frozen.flatMap { a -> a.recipe!!.artifacts.values.map { it.sha256 } }.toSet()
        val ourUrls = frozen.flatMap { a -> a.recipe!!.artifacts.values.map { it.url } }.toSet()
        assertEquals(dartHashes, ourHashes)
        assertEquals(dartUrls, ourUrls)
        for (agent in frozen) {
            val recipe = agent.recipe!!
            assertTrue("version: '${recipe.version}'" in dartCatalog, agent.id.raw)
            assertTrue("executable: '${recipe.executable}'" in dartCatalog, agent.id.raw)
            for (artifact in recipe.artifacts.values) {
                artifact.downloadBytes?.let { assertTrue(it.toString() in dartCatalog, "${agent.id} size $it") }
                artifact.installedBytes?.let { assertTrue(it.toString() in dartCatalog, "${agent.id} size $it") }
                artifact.archiveMember?.let { assertTrue("'$it'" in dartCatalog, "${agent.id} member $it") }
            }
            if (recipe.launchArgs.isNotEmpty()) {
                val literal = recipe.launchArgs.joinToString(", ", "launchArgs: [", "]") { "'$it'" }
                assertTrue(literal in dartCatalog, "${agent.id} $literal")
            }
            // Native-owned since 2026-11-13 (the Flutter app is no longer the spec): omp's set-up terminal runs
            // `omp login`, which the freeze tip never had.
            if (recipe.signInArgs.isNotEmpty() && agent.id.raw != "omp-acp") {
                val literal = recipe.signInArgs.joinToString(", ", "signInArgs: [", "]") { "'$it'" }
                assertTrue(literal in dartCatalog, "${agent.id} $literal")
            }
        }
    }

    @Test
    fun `B-AGENT-008 Antigravity keeps its route, sign-in and limitation and its pins equal the 1-5-30 download`() {
        val agent = AgentPins.builtIn.catalog().byId(io.github.eslamasabry.oc.engine.agents.AgentId("antigravity"))!!
        val recipe = agent.recipe!!
        assertEquals("Antigravity", agent.name)
        assertEquals(AgentRoute.AcpPaseo, agent.route)
        assertEquals("antigravity", agent.providerId)
        assertEquals(AgentSignInMethod.BrowserOAuthHost, agent.signInMethod)
        assertEquals(AgentLimitation.AntigravityGoogleSignIn, agent.limitation)
        assertEquals("1.5.30", recipe.version)
        assertEquals("agy", recipe.executable)
        assertEquals(listOf("acp", "--disable-telemetry"), recipe.launchArgs)
        assertEquals(listOf("acp", "--login"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.30-6546581994995712/" +
                "linux-arm/cli_linux_arm64.tar.gz",
            arm.url,
        )
        assertEquals("7e03cd5ba796e4ee2c961e3085a1fe6561e7bb554e5f27f4c7535171c33ed192", arm.sha256)
        assertEquals(110842222L, arm.downloadBytes)
        assertEquals(324162536L, arm.installedBytes)
        assertEquals("antigravity", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.30-6546581994995712/" +
                "linux-x64/cli_linux_x64.tar.gz",
            x64.url,
        )
        assertEquals("716f4af3c71492cb6b42a71bce39cce7f861c301f6919ba5348c295adb036060", x64.sha256)
        assertEquals(121189949L, x64.downloadBytes)
        assertEquals(344859624L, x64.installedBytes)
        // Gemini stays: the catalog only gains Antigravity.
        assertNotNull(AgentPins.builtIn.catalog().byId(io.github.eslamasabry.oc.engine.agents.AgentId("gemini")))
    }

    @Test
    fun `B-AGENT-008 Claude Code pins equal the release manifest values and the install script`() {
        // Moved after the freeze (2.1.319 -> 2.1.325 -> 2.1.327 (Paseo 0.15.4 lists Fable 5.2 only for Claude Code 2.1.321 or
        // newer).
        // Each SHA-256 and size is the release manifest's, and equals the bytes of the downloaded binary.
        val recipe = AgentPins.builtIn.catalog().byId(AgentId("claude"))!!.recipe!!
        assertEquals("2.1.333", recipe.version)
        assertEquals(ClaudeScripts.VERSION, recipe.version)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals("https://downloads.claude.ai/claude-code-releases/2.1.333/linux-arm64/claude", arm.url)
        assertEquals("98fbb6645712107686cffc5813b1cf9048611ebf5b7dcc2fe843cebf95ff75b2", arm.sha256)
        assertEquals(ClaudeScripts.ARM64_SHA256, arm.sha256)
        assertEquals(397076048L, arm.downloadBytes)
        assertEquals(397076048L, arm.installedBytes)
        assertEquals(AgentArtifactFormat.Executable, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals("https://downloads.claude.ai/claude-code-releases/2.1.333/linux-x64/claude", x64.url)
        assertEquals("d8b4eb85b7df544a72d690779048ec5eff60c1475f00cdd4f73d0c473634967b", x64.sha256)
        assertEquals(ClaudeScripts.X64_SHA256, x64.sha256)
        assertEquals(414204472L, x64.downloadBytes)
        assertEquals(414204472L, x64.installedBytes)
        assertEquals(AgentArtifactFormat.Executable, x64.format)
    }

    @Test
    fun `B-AGENT-008 Codex pins equal the verified release assets`() {
        // Moved after the freeze (0.167.0 -> 0.170.0 -> 0.172.0 -> 0.177.4). Issue 147: the pin is the official
        // package (bin/codex beside bin/codex-code-mode-host, codex-exec-server, codex-path/rg, codex-resources),
        // not the bare binary: Codex starts its code-mode host from its own folder and failed with "host executable
        // was not found" without it. Each SHA-256 equals the verified asset's bytes; installedBytes is the whole
        // extracted tree (the installer keeps it).
        val recipe = AgentPins.builtIn.catalog().byId(AgentId("codex"))!!.recipe!!
        assertEquals("0.177.4", recipe.version)
        assertEquals("codex", recipe.executable)
        assertEquals(listOf("app-server"), recipe.launchArgs)
        assertEquals(listOf("login", "--device-auth"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://github.com/openai/codex/releases/download/rust-v0.177.4/" +
                "codex-package-aarch64-unknown-linux-musl.tar.gz",
            arm.url,
        )
        assertEquals("708fa553af00bb0ced3695b4d461517a27274aa95bb0d4431061e71f962c0f94", arm.sha256)
        assertEquals(193796687L, arm.downloadBytes)
        assertEquals(496710084L, arm.installedBytes)
        assertEquals("bin/codex", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://github.com/openai/codex/releases/download/rust-v0.177.4/" +
                "codex-package-x86_64-unknown-linux-musl.tar.gz",
            x64.url,
        )
        assertEquals("5723c51c71532ed4b14f842a1378b1662ec893164613f639aa61a6bdb13248e9", x64.sha256)
        assertEquals(191915980L, x64.downloadBytes)
        assertEquals(497711630L, x64.installedBytes)
        assertEquals("bin/codex", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Goose pins equal the verified stable downloads`() {
        // Moved after the freeze. Each SHA-256 equals GitHub's digest for the release asset; installedBytes is the
        // whole extracted archive.
        val recipe = AgentPins.builtIn.catalog().byId(AgentId("goose"))!!.recipe!!
        assertEquals("1.63.0", recipe.version)
        assertEquals("goose", recipe.executable)
        assertEquals(listOf("acp"), recipe.launchArgs)
        assertEquals(listOf("configure"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://github.com/aaif-goose/goose/releases/download/v1.63.0/" +
                "goose-aarch64-unknown-linux-gnu.tar.gz",
            arm.url,
        )
        assertEquals("7b86555205552bd91c17d5e27c57adff5b4202b88194a177500ab57c5d363958", arm.sha256)
        assertEquals(64782053L, arm.downloadBytes)
        assertEquals(201024008L, arm.installedBytes)
        assertEquals("./goose", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://github.com/aaif-goose/goose/releases/download/v1.63.0/" +
                "goose-x86_64-unknown-linux-gnu.tar.gz",
            x64.url,
        )
        assertEquals("8d193e48ebb5deb9fe8f1f151b49127d04c7cfa8d174beb9084ab0c7e7f0842e", x64.sha256)
        assertEquals(63763231L, x64.downloadBytes)
        assertEquals(214247544L, x64.installedBytes)
        assertEquals("./goose", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Oh My Pi pins equal the verified stable downloads`() {
        // Moved after the freeze. Each SHA-256 equals GitHub's digest for the release asset; the executable's size is
        // both sizes.
        val recipe = AgentPins.builtIn.catalog().byId(AgentId("omp-acp"))!!.recipe!!
        assertEquals("19.6.0", recipe.version)
        assertEquals("omp", recipe.executable)
        assertEquals(listOf("acp"), recipe.launchArgs)
        assertEquals(listOf("login"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://github.com/can1357/oh-my-pi/releases/download/v19.6.0/" +
                "omp-linux-arm64",
            arm.url,
        )
        assertEquals("dbb26b44da4a7ac87ce24fd83df46da4b735a43a9c873782c2fda9b29fb33172", arm.sha256)
        assertEquals(322948088L, arm.downloadBytes)
        assertEquals(322948088L, arm.installedBytes)
        assertEquals(null, arm.archiveMember)
        assertEquals(AgentArtifactFormat.Executable, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://github.com/can1357/oh-my-pi/releases/download/v19.6.0/" +
                "omp-linux-x64",
            x64.url,
        )
        assertEquals("7e2a5ce837f9924b7f7f3fbd5f74577fdccf08f97e42876d4481472e27c26d7c", x64.sha256)
        assertEquals(325777584L, x64.downloadBytes)
        assertEquals(325777584L, x64.installedBytes)
        assertEquals(null, x64.archiveMember)
        assertEquals(AgentArtifactFormat.Executable, x64.format)
    }

    @Test
    fun `B-AGENT-008 fx pins equal the verified stable downloads`() {
        // Moved after the freeze. Each SHA-256 equals GitHub's digest for the release asset; installedBytes is the
        // sum of every regular file in the archive (lead addendum #4039).
        val recipe = AgentPins.builtIn.catalog().byId(io.github.eslamasabry.oc.engine.agents.AgentId("fx"))!!.recipe!!
        assertEquals("0.0.20", recipe.version)
        assertEquals("fx", recipe.executable)
        assertEquals(listOf("acp"), recipe.launchArgs)
        assertEquals(listOf("login"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://github.com/vercel-labs/fx/releases/download/v0.0.20/" +
                "fx-linux-aarch64.tar.gz",
            arm.url,
        )
        assertEquals("cbe0e41a57e031d841f333a83ca18acc3dd0a33943ecbe91a428420a6adb72c8", arm.sha256)
        assertEquals(5620034L, arm.downloadBytes)
        assertEquals(8034057L, arm.installedBytes)
        assertEquals("fx", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://github.com/vercel-labs/fx/releases/download/v0.0.20/" +
                "fx-linux-x86_64.tar.gz",
            x64.url,
        )
        assertEquals("20bd61ac3d0558344d540f114d05088fc9f9f4cfeacfed394e785c9ac5af684a", x64.sha256)
        assertEquals(6112627L, x64.downloadBytes)
        assertEquals(10779825L, x64.installedBytes)
        assertEquals("fx", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Cline pins equal the 3-0-4 downloads, sized as the installer extracts them`() {
        // Moved after the freeze. Each SHA-256 is of the registry tarball, whose sha512 equals dist.integrity;
        // installedBytes is the sum of every regular file in the archive (lead addendum #4039; it was the member's).
        val recipe =
            AgentPins.builtIn.catalog().byId(io.github.eslamasabry.oc.engine.agents.AgentId("cline"))!!.recipe!!
        assertEquals("3.0.76", recipe.version)
        assertEquals("cline", recipe.executable)
        assertEquals(listOf("--acp"), recipe.launchArgs)
        assertEquals(listOf("auth"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals("https://registry.npmjs.org/@cline/cli-linux-arm64/-/cli-linux-arm64-3.0.76.tgz", arm.url)
        assertEquals("fbbfc81d9a9d68f6e758b3402cd87bb7947b97a6868f0432350ab22ebb7490e1", arm.sha256)
        assertEquals(55226022L, arm.downloadBytes)
        assertEquals(167129192L, arm.installedBytes)
        assertEquals("package/bin/cline", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals("https://registry.npmjs.org/@cline/cli-linux-x64/-/cli-linux-x64-3.0.76.tgz", x64.url)
        assertEquals("b73a234182d54400a01b65a59b03f0b5ae58245914826ecf4656b4d775295438", x64.sha256)
        assertEquals(55457056L, x64.downloadBytes)
        assertEquals(166694166L, x64.installedBytes)
        assertEquals("package/bin/cline", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Gemini CLI pins equal the verified stable downloads`() {
        // Moved after the freeze. The SHA-256 is of the registry tarball; installedBytes is dist.unpackedSize.
        val recipe = AgentPins.builtIn.catalog().byId(AgentId("gemini"))!!.recipe!!
        assertEquals("0.73.0", recipe.version)
        assertEquals("gemini", recipe.executable)
        assertEquals(listOf("--acp"), recipe.launchArgs)
        assertEquals(listOf(), recipe.signInArgs)
        for (arch in AgentArchitecture.entries) {
            val artifact = recipe.artifacts.getValue(arch)
            assertEquals("https://registry.npmjs.org/@google/gemini-cli/-/gemini-cli-0.73.0.tgz", artifact.url)
            assertEquals("e0353318f007d18db3f66033f24d918e0b106ee1b19b904388117cfab06194d0", artifact.sha256)
            assertEquals(20921719L, artifact.downloadBytes)
            assertEquals(98895589L, artifact.installedBytes)
            assertEquals("package/bundle/gemini.js", artifact.archiveMember)
            assertEquals(AgentArtifactFormat.NpmTarGz, artifact.format)
        }
    }

    @Test
    fun `B-AGENT-008 Qwen Code pins equal the verified stable downloads`() {
        // Moved after the freeze. The SHA-256 is of the registry tarball, whose sha512 equals dist.integrity;
        // installedBytes is dist.unpackedSize.
        val recipe = AgentPins.builtIn.catalog().byId(io.github.eslamasabry.oc.engine.agents.AgentId("qwen"))!!.recipe!!
        assertEquals("0.30.0", recipe.version)
        assertEquals("qwen", recipe.executable)
        assertEquals(listOf("--acp"), recipe.launchArgs)
        assertEquals(listOf(), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://registry.npmjs.org/@qwen-code/qwen-code/-/" +
                "qwen-code-0.30.0.tgz",
            arm.url,
        )
        assertEquals("577e4c4e7685c390c3e148b9074f0f535c94b54dbef568b211e4b13902e3fef4", arm.sha256)
        assertEquals(34244042L, arm.downloadBytes)
        assertEquals(139686306L, arm.installedBytes)
        assertEquals("package/cli-entry.js", arm.archiveMember)
        assertEquals(AgentArtifactFormat.NpmTarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://registry.npmjs.org/@qwen-code/qwen-code/-/" +
                "qwen-code-0.30.0.tgz",
            x64.url,
        )
        assertEquals("577e4c4e7685c390c3e148b9074f0f535c94b54dbef568b211e4b13902e3fef4", x64.sha256)
        assertEquals(34244042L, x64.downloadBytes)
        assertEquals(139686306L, x64.installedBytes)
        assertEquals("package/cli-entry.js", x64.archiveMember)
        assertEquals(AgentArtifactFormat.NpmTarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Kilo pins equal the 3-0-4 downloads, sized as the installer extracts them`() {
        // Moved after the freeze. Each SHA-256 is of the registry tarball, whose sha512 equals dist.integrity;
        // installedBytes is the sum of every regular file in the archive (lead addendum #4039; it was the member's).
        val recipe = AgentPins.builtIn.catalog().byId(io.github.eslamasabry.oc.engine.agents.AgentId("kilo"))!!.recipe!!
        assertEquals("7.8.40", recipe.version)
        assertEquals("kilo", recipe.executable)
        assertEquals(listOf("acp"), recipe.launchArgs)
        assertEquals(listOf("auth", "login"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://registry.npmjs.org/@kilocode/cli-linux-arm64/-/" +
                "cli-linux-arm64-7.8.40.tgz",
            arm.url,
        )
        assertEquals("b26d388bd6e997a135f19b188ce275588c94d0b86163aafdd7e765150df7ddcb", arm.sha256)
        assertEquals(84132462L, arm.downloadBytes)
        assertEquals(332194710L, arm.installedBytes)
        assertEquals("package/bin/kilo", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://registry.npmjs.org/@kilocode/cli-linux-x64/-/" +
                "cli-linux-x64-7.8.40.tgz",
            x64.url,
        )
        assertEquals("2f2237fac75e48e61fb0de99bc7ebf3bdb74a8005e9b005473c480a4f68a2cc9", x64.sha256)
        assertEquals(84743095L, x64.downloadBytes)
        assertEquals(333305074L, x64.installedBytes)
        assertEquals("package/bin/kilo", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Antigravity pins equal the verified stable downloads`() {
        // Moved after the freeze. Each SHA-256 is of the downloaded bytes, whose sha512 equals the release manifest's
        // value for that platform.
        val recipe = AgentPins.builtIn.catalog().byId(AgentId("antigravity"))!!.recipe!!
        assertEquals("1.5.30", recipe.version)
        assertEquals("agy", recipe.executable)
        assertEquals(listOf("acp", "--disable-telemetry"), recipe.launchArgs)
        assertEquals(listOf("acp", "--login"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.30-6546581994995712/linux-arm/" +
                "cli_linux_arm64.tar.gz",
            arm.url,
        )
        assertEquals("7e03cd5ba796e4ee2c961e3085a1fe6561e7bb554e5f27f4c7535171c33ed192", arm.sha256)
        assertEquals(110842222L, arm.downloadBytes)
        assertEquals(324162536L, arm.installedBytes)
        assertEquals("antigravity", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.30-6546581994995712/linux-x64/" +
                "cli_linux_x64.tar.gz",
            x64.url,
        )
        assertEquals("716f4af3c71492cb6b42a71bce39cce7f861c301f6919ba5348c295adb036060", x64.sha256)
        assertEquals(121189949L, x64.downloadBytes)
        assertEquals(344859624L, x64.installedBytes)
        assertEquals("antigravity", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 OpenCode 2 pins equal the verified stable downloads`() {
        // Moved after the freeze (2.2.5 -> 2.3.2 -> 2.4.3 -> 2.5.1). Each SHA-256 is the registry tarball's, whose
        // sha512 matches npm's published integrity; the same values pin the in-app Ubuntu install (OpenCodePins).
        val agent = AgentPins.builtIn.catalog().byId(io.github.eslamasabry.oc.engine.agents.AgentId("opencode2"))!!
        val recipe = agent.recipe!!
        assertEquals("2.5.1", recipe.version)
        assertEquals("opencode", recipe.executable)
        assertEquals(listOf("serve", "--hostname", "127.0.0.1"), recipe.launchArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals("https://registry.npmjs.org/@opencode/cli-linux-arm64/-/cli-linux-arm64-2.5.1.tgz", arm.url)
        assertEquals("c9d41425539eb25d55270ef97ab8ea24275f533d34d2eb08ce7101fb41207b14", arm.sha256)
        assertEquals(131421417L, arm.downloadBytes)
        assertEquals(267832551L, arm.installedBytes)
        assertEquals("package/bin/opencode", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://registry.npmjs.org/@opencode/cli-linux-x64-baseline/-/cli-linux-x64-baseline-2.5.1.tgz",
            x64.url,
        )
        assertEquals("a8899a01c7a10c1d57d03796091e43d1d72d748b6b817c9b4806e83378e0ab53", x64.sha256)
        assertEquals(133651885L, x64.downloadBytes)
        assertEquals(274344356L, x64.installedBytes)
        assertEquals("package/bin/opencode", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Paseo, lock, Node and tested Claude versions equal the freeze tip`() {
        val pins = AgentPins.builtIn
        // The Node pins as the Flutter app's paseo_scripts.dart last had them (v24.22.3), then
        // v24.23.0; native-owned since 2026-11-13.
        val node = mapOf(
            "nodeVersion" to "v24.23.0",
            "nodeArm64Sha256" to "bf65da170e4379961830989f2ae8e56cc537797ff836568da955ea66a267a7fd",
            "nodeX64Sha256" to "87245483164e626bcc267117435d5642609c53df37a26cc51d9545cc9956b49a",
        )
        fun dartConst(name: String) = node.getValue(name)
        // Paseo moved to 0.18.2 (via 0.17.3, 0.17.2, 0.17.1, 0.16.1, 0.15.4) after the Flutter freeze (B-193): the pins
        // equal the install script's own checks.
        assertEquals(PaseoPhoneScripts.VERSION, pins.paseo.version)
        assertEquals(PaseoPhoneScripts.PACKAGE_LOCK_SHA256, pins.paseo.packageLockSha256)
        assertEquals(PaseoPhoneScripts.CLI_SHA256, pins.paseo.cliSha256)
        assertEquals(PaseoPhoneScripts.PAYLOAD_SHA256, pins.paseo.payloadSha256)
        assertEquals(PaseoPhoneScripts.CODE_TREE_SHA256, pins.paseo.codeTreeSha256)
        assertEquals(dartConst("nodeVersion"), pins.node.version)
        assertEquals(dartConst("nodeArm64Sha256"), pins.node.sha256[AgentArchitecture.Arm64])
        assertEquals(dartConst("nodeX64Sha256"), pins.node.sha256[AgentArchitecture.X64])
        assertEquals("/home/oc/.local/share/oc-paseo/0.18.2-fd95c1de6d26", PaseoPhoneScripts.INSTALL_DIRECTORY)
        val tested = Regex("claudeCodeTestedVersions = \\{([^}]*)\\}").find(testedVersions)!!.groupValues[1]
        // 2.1.321, 2.1.325 and 2.1.327 moved after the freeze (Fable 5.2 needs 2.1.321 or newer), and 2.1.330 was
        // proven on a phone on 2026-11-21; 2.1.333 is listed on the project lead's decision of 2026-12-01, before a
        // device proof: the freeze set plus all five.
        assertEquals(
            Regex("'([^']+)'").findAll(tested).map { it.groupValues[1] }.toList() +
                listOf("2.1.321", "2.1.325", "2.1.327", "2.1.330", "2.1.333"),
            pins.claudeCodeTestedVersions,
        )
        val paseoTested = Regex("paseoTestedVersions = \\{([^}]*)\\}").find(testedVersions)!!.groupValues[1]
        assertEquals(
            Regex("'([^']+)'").findAll(paseoTested).map { it.groupValues[1] }.toList() +
                listOf("0.15.3", "0.15.4", "0.16.1", "0.17.3", "0.18.2"),
            pins.paseoTestedVersions,
        )
    }
}
