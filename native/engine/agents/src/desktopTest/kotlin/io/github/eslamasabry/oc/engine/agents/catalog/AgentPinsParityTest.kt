package io.github.eslamasabry.oc.engine.agents.catalog

import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.scripts.ClaudeScripts
import io.github.eslamasabry.oc.engine.agents.scripts.PaseoPhoneScripts
import io.github.eslamasabry.oc.engine.agents.scripts.freezeTipSource
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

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
    fun `B-AGENT-008 Antigravity keeps its route, sign-in and limitation and its pins equal the 1-5-20 download`() {
        val agent = AgentPins.builtIn.catalog().byId(io.github.eslamasabry.oc.engine.agents.AgentId("antigravity"))!!
        val recipe = agent.recipe!!
        assertEquals("Antigravity", agent.name)
        assertEquals(AgentRoute.AcpPaseo, agent.route)
        assertEquals("antigravity", agent.providerId)
        assertEquals(AgentSignInMethod.BrowserOAuthHost, agent.signInMethod)
        assertEquals(AgentLimitation.AntigravityGoogleSignIn, agent.limitation)
        assertEquals("1.5.20", recipe.version)
        assertEquals("agy", recipe.executable)
        assertEquals(listOf("acp", "--disable-telemetry"), recipe.launchArgs)
        assertEquals(listOf("acp", "--login"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.20-6722198040346624/" +
                "linux-arm/cli_linux_arm64.tar.gz",
            arm.url,
        )
        assertEquals("561694715657ff8d3e790fd723de0a5e8be624e95f8b839f171cbafdf334ab9b", arm.sha256)
        assertEquals(94461381L, arm.downloadBytes)
        assertEquals(263738080L, arm.installedBytes)
        assertEquals("antigravity", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.20-6722198040346624/" +
                "linux-x64/cli_linux_x64.tar.gz",
            x64.url,
        )
        assertEquals("7a29d559fed896471a846e067023eee84e4bed60654f1dd0c9e00f70671565eb", x64.sha256)
        assertEquals(103733851L, x64.downloadBytes)
        assertEquals(281662176L, x64.installedBytes)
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
    fun `B-AGENT-008 Codex pins equal the release assets checked on 2026-11-14`() {
        // Moved after the freeze (0.167.0 -> 0.170.0). Issue 147: the pin is the official package (bin/codex beside
        // bin/codex-code-mode-host, codex-exec-server, codex-path/rg, codex-resources), not the bare binary: Codex
        // starts its code-mode host from its own folder and failed with "host executable was not found" without it.
        // Each SHA-256 equals GitHub's own asset digest and the bytes fetched on 2026-11-15; installedBytes is the
        // whole extracted tree (the installer keeps it).
        val recipe = AgentPins.builtIn.catalog().byId(AgentId("codex"))!!.recipe!!
        assertEquals("0.172.0", recipe.version)
        assertEquals("codex", recipe.executable)
        assertEquals(listOf("app-server"), recipe.launchArgs)
        assertEquals(listOf("login", "--device-auth"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://github.com/openai/codex/releases/download/rust-v0.172.0/" +
                "codex-package-aarch64-unknown-linux-musl.tar.gz",
            arm.url,
        )
        assertEquals("faf17b8071927f33346a805dc8cb45de4e08c0d75cf0e5e68cecddca28b8861e", arm.sha256)
        assertEquals(201917755L, arm.downloadBytes)
        assertEquals(521575724L, arm.installedBytes)
        assertEquals("bin/codex", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://github.com/openai/codex/releases/download/rust-v0.172.0/" +
                "codex-package-x86_64-unknown-linux-musl.tar.gz",
            x64.url,
        )
        assertEquals("63e3b00065ed7f62166d0522e17f663cb866a31d80d03e63365482ed34a1d991", x64.sha256)
        assertEquals(200434347L, x64.downloadBytes)
        assertEquals(527693622L, x64.installedBytes)
        assertEquals("bin/codex", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Goose pins equal the downloads verified for 3-0-4`() {
        // Moved after the freeze. Each SHA-256 equals GitHub's digest for the release asset; installedBytes is the
        // member's size.
        val recipe = AgentPins.builtIn.catalog().byId(AgentId("goose"))!!.recipe!!
        assertEquals("1.61.1", recipe.version)
        assertEquals("goose", recipe.executable)
        assertEquals(listOf("acp"), recipe.launchArgs)
        assertEquals(listOf("configure"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://github.com/aaif-goose/goose/releases/download/v1.61.1/" +
                "goose-aarch64-unknown-linux-gnu.tar.gz",
            arm.url,
        )
        assertEquals("f1ce19c3358df0b0270c844908bb08f5ca246f64692c5b95aeecbaa783dd925f", arm.sha256)
        assertEquals(64687700L, arm.downloadBytes)
        assertEquals(200915560L, arm.installedBytes)
        assertEquals("./goose", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://github.com/aaif-goose/goose/releases/download/v1.61.1/" +
                "goose-x86_64-unknown-linux-gnu.tar.gz",
            x64.url,
        )
        assertEquals("f578c76447adf07f561201f1984318accc8f907f53e8bc07c350fe31b9c4264b", x64.sha256)
        assertEquals(63657571L, x64.downloadBytes)
        assertEquals(214157336L, x64.installedBytes)
        assertEquals("./goose", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Oh My Pi pins equal the downloads verified for 3-0-4`() {
        // Moved after the freeze. Each SHA-256 equals GitHub's digest for the release asset; the executable's size is
        // both sizes.
        val recipe = AgentPins.builtIn.catalog().byId(AgentId("omp-acp"))!!.recipe!!
        assertEquals("19.4.0", recipe.version)
        assertEquals("omp", recipe.executable)
        assertEquals(listOf("acp"), recipe.launchArgs)
        assertEquals(listOf("login"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://github.com/can1357/oh-my-pi/releases/download/v19.4.0/" +
                "omp-linux-arm64",
            arm.url,
        )
        assertEquals("3a4a9be722fcec4831627c53afa1fc69ab18cbe8f3a98b1f3a8b5122425ddec4", arm.sha256)
        assertEquals(271830008L, arm.downloadBytes)
        assertEquals(271830008L, arm.installedBytes)
        assertEquals(null, arm.archiveMember)
        assertEquals(AgentArtifactFormat.Executable, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://github.com/can1357/oh-my-pi/releases/download/v19.4.0/" +
                "omp-linux-x64",
            x64.url,
        )
        assertEquals("2f1c455f5c29d349608971fbb0f2b188e94868924fd447ef5107ac43209463f5", x64.sha256)
        assertEquals(331659440L, x64.downloadBytes)
        assertEquals(331659440L, x64.installedBytes)
        assertEquals(null, x64.archiveMember)
        assertEquals(AgentArtifactFormat.Executable, x64.format)
    }

    @Test
    fun `B-AGENT-008 fx pins equal the downloads verified for 3-0-4`() {
        // Moved after the freeze. Each SHA-256 equals GitHub's digest for the release asset; installedBytes is the
        // member's size.
        val recipe = AgentPins.builtIn.catalog().byId(io.github.eslamasabry.oc.engine.agents.AgentId("fx"))!!.recipe!!
        assertEquals("0.0.18", recipe.version)
        assertEquals("fx", recipe.executable)
        assertEquals(listOf("acp"), recipe.launchArgs)
        assertEquals(listOf("login"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://github.com/vercel-labs/fx/releases/download/v0.0.18/" +
                "fx-linux-aarch64.tar.gz",
            arm.url,
        )
        assertEquals("432a343b7d0fb15dce454ab1e100401df1ee4f01fb1e689a64557e6b9a57ece5", arm.sha256)
        assertEquals(4933958L, arm.downloadBytes)
        assertEquals(7426536L, arm.installedBytes)
        assertEquals("fx", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://github.com/vercel-labs/fx/releases/download/v0.0.18/" +
                "fx-linux-x86_64.tar.gz",
            x64.url,
        )
        assertEquals("e4912040c1fb2a1cda4162fd8f40fc66aa80a1a0a306af6332b5426bdcac99b6", x64.sha256)
        assertEquals(5167171L, x64.downloadBytes)
        assertEquals(9561776L, x64.installedBytes)
        assertEquals("fx", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Cline pins equal the downloads verified for 3-0-4`() {
        // Moved after the freeze. Each SHA-256 is of the registry tarball, whose sha512 equals dist.integrity;
        // installedBytes is the executable member's size.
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
        assertEquals(164874536L, arm.installedBytes)
        assertEquals("package/bin/cline", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals("https://registry.npmjs.org/@cline/cli-linux-x64/-/cli-linux-x64-3.0.76.tgz", x64.url)
        assertEquals("b73a234182d54400a01b65a59b03f0b5ae58245914826ecf4656b4d775295438", x64.sha256)
        assertEquals(55457056L, x64.downloadBytes)
        assertEquals(164439520L, x64.installedBytes)
        assertEquals("package/bin/cline", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Gemini CLI pins equal the downloads verified for 3-0-4`() {
        // Moved after the freeze. The SHA-256 is of the registry tarball; installedBytes is dist.unpackedSize.
        val recipe = AgentPins.builtIn.catalog().byId(AgentId("gemini"))!!.recipe!!
        assertEquals("0.71.1", recipe.version)
        assertEquals("gemini", recipe.executable)
        assertEquals(listOf("--acp"), recipe.launchArgs)
        assertEquals(listOf(), recipe.signInArgs)
        for (arch in AgentArchitecture.entries) {
            val artifact = recipe.artifacts.getValue(arch)
            assertEquals("https://registry.npmjs.org/@google/gemini-cli/-/gemini-cli-0.71.1.tgz", artifact.url)
            assertEquals("3381cebd8a58b43ab161fd9302d5b1f097ab2eb010278176e8afd3533d1c98bc", artifact.sha256)
            assertEquals(25000409L, artifact.downloadBytes)
            assertEquals(121875875L, artifact.installedBytes)
            assertEquals("package/bundle/gemini.js", artifact.archiveMember)
            assertEquals(AgentArtifactFormat.NpmTarGz, artifact.format)
        }
    }

    @Test
    fun `B-AGENT-008 Qwen Code pins equal the downloads verified for 3-0-4`() {
        // Moved after the freeze. The SHA-256 is of the registry tarball, whose sha512 equals dist.integrity;
        // installedBytes is dist.unpackedSize.
        val recipe = AgentPins.builtIn.catalog().byId(io.github.eslamasabry.oc.engine.agents.AgentId("qwen"))!!.recipe!!
        assertEquals("0.29.1", recipe.version)
        assertEquals("qwen", recipe.executable)
        assertEquals(listOf("--acp"), recipe.launchArgs)
        assertEquals(listOf(), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://registry.npmjs.org/@qwen-code/qwen-code/-/" +
                "qwen-code-0.29.1.tgz",
            arm.url,
        )
        assertEquals("42b8cd2949aaf6ae4940fcd85fee17b3674372b8505fecf36f75d1c4b65cdf21", arm.sha256)
        assertEquals(45077794L, arm.downloadBytes)
        assertEquals(163665387L, arm.installedBytes)
        assertEquals("package/cli-entry.js", arm.archiveMember)
        assertEquals(AgentArtifactFormat.NpmTarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://registry.npmjs.org/@qwen-code/qwen-code/-/" +
                "qwen-code-0.29.1.tgz",
            x64.url,
        )
        assertEquals("42b8cd2949aaf6ae4940fcd85fee17b3674372b8505fecf36f75d1c4b65cdf21", x64.sha256)
        assertEquals(45077794L, x64.downloadBytes)
        assertEquals(163665387L, x64.installedBytes)
        assertEquals("package/cli-entry.js", x64.archiveMember)
        assertEquals(AgentArtifactFormat.NpmTarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Kilo pins equal the downloads verified for 3-0-4`() {
        // Moved after the freeze. Each SHA-256 is of the registry tarball, whose sha512 equals dist.integrity;
        // installedBytes is the member's size.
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
        assertEquals(264883192L, arm.installedBytes)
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
        assertEquals(265853104L, x64.installedBytes)
        assertEquals("package/bin/kilo", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 Antigravity pins equal the downloads verified for 3-0-4`() {
        // Moved after the freeze. Each SHA-256 is of the downloaded bytes, whose sha512 equals the release manifest's
        // value for that platform.
        val recipe = AgentPins.builtIn.catalog().byId(AgentId("antigravity"))!!.recipe!!
        assertEquals("1.5.20", recipe.version)
        assertEquals("agy", recipe.executable)
        assertEquals(listOf("acp", "--disable-telemetry"), recipe.launchArgs)
        assertEquals(listOf("acp", "--login"), recipe.signInArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals(
            "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.20-6722198040346624/linux-arm/" +
                "cli_linux_arm64.tar.gz",
            arm.url,
        )
        assertEquals("561694715657ff8d3e790fd723de0a5e8be624e95f8b839f171cbafdf334ab9b", arm.sha256)
        assertEquals(94461381L, arm.downloadBytes)
        assertEquals(263738080L, arm.installedBytes)
        assertEquals("antigravity", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.20-6722198040346624/linux-x64/" +
                "cli_linux_x64.tar.gz",
            x64.url,
        )
        assertEquals("7a29d559fed896471a846e067023eee84e4bed60654f1dd0c9e00f70671565eb", x64.sha256)
        assertEquals(103733851L, x64.downloadBytes)
        assertEquals(281662176L, x64.installedBytes)
        assertEquals("antigravity", x64.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, x64.format)
    }

    @Test
    fun `B-AGENT-008 OpenCode 2 pins equal the downloads verified for 3-0-4`() {
        // Moved after the freeze (2.2.5 -> 2.3.2 -> 2.4.3). Each SHA-256 is the registry tarball's, whose sha512
        // matches npm's published integrity; the same values pin the in-app Ubuntu install (OpenCodePins).
        val agent = AgentPins.builtIn.catalog().byId(io.github.eslamasabry.oc.engine.agents.AgentId("opencode2"))!!
        val recipe = agent.recipe!!
        assertEquals("2.4.3", recipe.version)
        assertEquals("opencode", recipe.executable)
        assertEquals(listOf("serve", "--hostname", "127.0.0.1"), recipe.launchArgs)
        val arm = recipe.artifacts.getValue(AgentArchitecture.Arm64)
        assertEquals("https://registry.npmjs.org/@opencode/cli-linux-arm64/-/cli-linux-arm64-2.4.3.tgz", arm.url)
        assertEquals("b6310e052c3403902f637f4a56890afe4e7d570fe131f153b198006d711741a3", arm.sha256)
        assertEquals(127961794L, arm.downloadBytes)
        assertEquals(270060536L, arm.installedBytes)
        assertEquals("package/bin/opencode", arm.archiveMember)
        assertEquals(AgentArtifactFormat.TarGz, arm.format)
        val x64 = recipe.artifacts.getValue(AgentArchitecture.X64)
        assertEquals(
            "https://registry.npmjs.org/@opencode/cli-linux-x64-baseline/-/cli-linux-x64-baseline-2.4.3.tgz",
            x64.url,
        )
        assertEquals("802cd5f4e1a974380b3cb2fa6c2f087374fd1f0ec971891ab694d45389ba7ae0", x64.sha256)
        assertEquals(129808108L, x64.downloadBytes)
        assertEquals(275695792L, x64.installedBytes)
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
            "nodeArm64Sha256" to "2887a787e600588c0bac69748f8544b5627aff1e6957634225e6f59940297d7b",
            "nodeX64Sha256" to "2fc22187ff0f84142061112bb34fa8e1f5161172f0735b8aa98ba45917fa2369",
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
