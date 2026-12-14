package io.github.eslamasabry.oc.engine.agents.guard

import io.github.eslamasabry.oc.engine.agents.catalog.AgentArtifact
import io.github.eslamasabry.oc.engine.agents.catalog.AgentCatalog
import io.github.eslamasabry.oc.engine.agents.catalog.AgentDescriptor
import io.github.eslamasabry.oc.engine.agents.scripts.freezeTipSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Port of "the inventory file is the live catalog" (test/coverage/phone_agent_catalog_coverage_test.dart): the native
 * catalog equals the Flutter inventory dump field for field. `limitation` and `resumeReason` are English copy in Dart
 * and words keys here, so they are left out; everything else is compared as the Dart dump writes it.
 */
class CatalogInventoryTest {
    private fun wire(name: String) = name.replaceFirstChar { it.lowercaseChar() }

    private fun artifact(a: AgentArtifact): JsonObject = JsonObject(
        buildMap {
            put("url", JsonPrimitive(a.url))
            put("sha256", JsonPrimitive(a.sha256))
            put("format", JsonPrimitive(wire(a.format.name)))
            a.archiveMember?.let { put("archiveMember", JsonPrimitive(it)) }
            a.downloadBytes?.let { put("downloadBytes", JsonPrimitive(it)) }
            a.installedBytes?.let { put("installedBytes", JsonPrimitive(it)) }
        },
    )

    private fun entry(d: AgentDescriptor): JsonObject = JsonObject(
        buildMap {
            put("id", JsonPrimitive(d.id.raw))
            put("name", JsonPrimitive(d.name))
            put("iconKey", JsonPrimitive(d.iconKey))
            put("route", JsonPrimitive(wire(d.route.name)))
            put("providerId", JsonPrimitive(d.providerId))
            put("signInMethod", JsonPrimitive(wire(d.signInMethod.name)))
            put("availability", JsonPrimitive(wire(d.availability.name)))
            d.unavailableReason?.let { put("unavailableReason", JsonPrimitive(wire(it.name))) }
            put(
                "capabilities",
                JsonObject(
                    mapOf(
                        "resumeVerified" to JsonPrimitive(d.capabilities.resumeVerified),
                        "modelList" to JsonPrimitive(d.capabilities.modelList),
                        "permissions" to JsonPrimitive(d.capabilities.permissions),
                        "images" to JsonPrimitive(d.capabilities.images),
                        "cancel" to JsonPrimitive(d.capabilities.cancel),
                    ),
                ),
            )
            d.recipe?.let { r ->
                put(
                    "recipe",
                    JsonObject(
                        mapOf(
                            "version" to JsonPrimitive(r.version),
                            "executable" to JsonPrimitive(r.executable),
                            "launchArgs" to JsonArray(r.launchArgs.map { JsonPrimitive(it) }),
                            "signInArgs" to JsonArray(r.signInArgs.map { JsonPrimitive(it) }),
                            "artifacts" to JsonObject(r.artifacts.entries.associate { (k, v) -> k.wire to artifact(v) }),
                        ),
                    ),
                )
            }
        },
    )

    /**
     * Pins that moved on native after the Flutter freeze, old text to new, applied to that agent's saved entry only:
     * OpenCode 2 2.2.5 -> 2.5.1 (with its sizes; the values AgentPinsParityTest checks literally); omp's set-up
     * command; the agent upgrades below. Every other field still has to equal the inventory byte for byte. Since lead
     * addendum #4039 every tar.gz installedBytes is the sum of all regular files (Kilo and Cline moved that size only).
     */
    private val postFreezeMoves = mapOf(
        "opencode2" to listOf(
            "2.2.5" to "2.5.1",
            sized(
                "f8c5a82075fede9b5b044ed6c8a6d13ad807a7e62caea1cd0a878adef49eb053",
                "c9d41425539eb25d55270ef97ab8ea24275f533d34d2eb08ce7101fb41207b14",
                131421417,
                267832551,
            ),
            sized(
                "873856acbaa71c5ed8df6433e312dfa0c82a86e2cddfb9d80f0a31123a917a08",
                "a8899a01c7a10c1d57d03796091e43d1d72d748b6b817c9b4806e83378e0ab53",
                133651885,
                274344356,
            ),
        ),
        // 2026-11-13: omp is set up in the app's terminal with `omp login` (its bare TUI was the old sign-in command).
        "omp-acp" to listOf(
            "\"signInArgs\":[]" to "\"signInArgs\":[\"login\"]",
            text("18.5.1", "19.6.0"),
            text(
                "https://github.com/can1357/oh-my-pi/releases/download/v18.5.1/omp-linux-arm64",
                "https://github.com/can1357/oh-my-pi/releases/download/v19.6.0/omp-linux-arm64",
            ),
            text(
                "e7b81b96b3f9f391ec8afc7ee64c052ce1783290f88bbb59ba36d15b3b4e927c",
                "dbb26b44da4a7ac87ce24fd83df46da4b735a43a9c873782c2fda9b29fb33172",
            ),
            number("downloadBytes", 230476072, 322948088),
            number("installedBytes", 230476072, 322948088),
            text(
                "https://github.com/can1357/oh-my-pi/releases/download/v18.5.1/omp-linux-x64",
                "https://github.com/can1357/oh-my-pi/releases/download/v19.6.0/omp-linux-x64",
            ),
            text(
                "fb7638e82f0c9d087e96e15d3eb83a662d92374cd907187d6d4d2605e39f1e3a",
                "7e2a5ce837f9924b7f7f3fbd5f74577fdccf08f97e42876d4481472e27c26d7c",
            ),
            number("downloadBytes", 280536544, 325777584),
            number("installedBytes", 280536544, 325777584),
        ),
        // 2026-11-14 agent upgrades (owner: upgrade all agents to latest), each from its own commit: Claude Code
        // 2.1.327, Codex 0.170.0, Antigravity 1.5.11, Qwen Code 0.27.3, Kilo 7.8.27, Goose 1.59.1, Oh My Pi 18.20.0 (above)
        // and fx 0.0.16. Version, URLs, hashes and sizes are the pins file's values; AgentPinsParityTest checks the
        // same agents' pins literally. All but Codex moved again for 3.0.4, and all but Claude Code, Kilo and Cline
        // moved to the verified stable downloads of the AGENTS-02 move.
        "claude" to listOf(
            text("2.1.319", "2.1.333"),
            text(
                "https://downloads.claude.ai/claude-code-releases/2.1.319/linux-arm64/claude",
                "https://downloads.claude.ai/claude-code-releases/2.1.333/linux-arm64/claude",
            ),
            text(
                "a7e687fd1cb054d651c7588223de3786c99d4c682365e3c3ae1e59ce7f3a591f",
                "98fbb6645712107686cffc5813b1cf9048611ebf5b7dcc2fe843cebf95ff75b2",
            ),
            number("downloadBytes", 339797432, 397076048),
            number("installedBytes", 339797432, 397076048),
            text(
                "https://downloads.claude.ai/claude-code-releases/2.1.319/linux-x64/claude",
                "https://downloads.claude.ai/claude-code-releases/2.1.333/linux-x64/claude",
            ),
            text(
                "dabafec82ca1319fa43d8be36a10fc61b1d11821cb98ad5df04ad95e199b8eed",
                "d8b4eb85b7df544a72d690779048ec5eff60c1475f00cdd4f73d0c473634967b",
            ),
            number("downloadBytes", 340226576, 414204472),
            number("installedBytes", 340226576, 414204472),
        ),
        "codex" to listOf(
            text("0.167.0", "0.177.4"),
            text(
                "https://github.com/openai/codex/releases/download/rust-v0.167.0/" +
                    "codex-aarch64-unknown-linux-musl.tar.gz",
                "https://github.com/openai/codex/releases/download/rust-v0.177.4/" +
                    "codex-package-aarch64-unknown-linux-musl.tar.gz",
            ),
            text(
                "843489acb4d4b1079745c36b03c5963b887b83155af208fd53584e33ee8eb281",
                "708fa553af00bb0ced3695b4d461517a27274aa95bb0d4431061e71f962c0f94",
            ),
            number("downloadBytes", 114300898, 193796687),
            number("installedBytes", 278794648, 496710084),
            // Issue 147: the official package, whose entry is bin/codex beside its code-mode host.
            text("codex-aarch64-unknown-linux-musl", "bin/codex"),
            text(
                "https://github.com/openai/codex/releases/download/rust-v0.167.0/" +
                    "codex-x86_64-unknown-linux-musl.tar.gz",
                "https://github.com/openai/codex/releases/download/rust-v0.177.4/" +
                    "codex-package-x86_64-unknown-linux-musl.tar.gz",
            ),
            text(
                "9d64836106d5b374e90ee4454c7ebcde7ca7106558bd7e41a34b9f26ebda251a",
                "5723c51c71532ed4b14f842a1378b1662ec893164613f639aa61a6bdb13248e9",
            ),
            number("downloadBytes", 122587028, 191915980),
            number("installedBytes", 320575976, 497711630),
            text("codex-x86_64-unknown-linux-musl", "bin/codex"),
        ),
        "antigravity" to listOf(
            text("1.5.3", "1.5.30"),
            text(
                "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.3-6604829099950080/linux-arm/" +
                    "cli_linux_arm64.tar.gz",
                "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.30-6546581994995712/linux-arm/" +
                    "cli_linux_arm64.tar.gz",
            ),
            text(
                "2d50060c7b1327995e5c81ec58829c91c2564ebb9fec165d3f9f1325ec188675",
                "7e03cd5ba796e4ee2c961e3085a1fe6561e7bb554e5f27f4c7535171c33ed192",
            ),
            number("downloadBytes", 69843447, 110842222),
            number("installedBytes", 235622776, 324162536),
            text(
                "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.3-6604829099950080/linux-x64/" +
                    "cli_linux_x64.tar.gz",
                "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.5.30-6546581994995712/linux-x64/" +
                    "cli_linux_x64.tar.gz",
            ),
            text(
                "1b4850599cce73a17f94ffb422df3bf9531531b77dbddc40c1a435e0c2c16807",
                "716f4af3c71492cb6b42a71bce39cce7f861c301f6919ba5348c295adb036060",
            ),
            number("downloadBytes", 73694700, 121189949),
            number("installedBytes", 246837648, 344859624),
        ),
        // Gemini CLI first moved for 3.0.4; one npm tarball serves both architectures.
        "gemini" to listOf(
            text("0.66.0", "0.73.0"),
            text(
                "https://registry.npmjs.org/@google/gemini-cli/-/gemini-cli-0.66.0.tgz",
                "https://registry.npmjs.org/@google/gemini-cli/-/gemini-cli-0.73.0.tgz",
            ),
            text(
                "269734d35287fbd8ed2982534258ecf4a95f184b6e06e6732e0d6850c28701d9",
                "e0353318f007d18db3f66033f24d918e0b106ee1b19b904388117cfab06194d0",
            ),
            number("downloadBytes", 20889095, 20921719),
            number("installedBytes", 98815455, 98895589),
        ),
        "qwen" to listOf(
            text("0.26.4", "0.30.0"),
            text(
                "https://registry.npmjs.org/@qwen-code/qwen-code/-/qwen-code-0.26.4.tgz",
                "https://registry.npmjs.org/@qwen-code/qwen-code/-/qwen-code-0.30.0.tgz",
            ),
            text(
                "a7640f1c0656b7e54ea5995335ed6cc18ee219b8b4200fe8a6141cff148aaa89",
                "577e4c4e7685c390c3e148b9074f0f535c94b54dbef568b211e4b13902e3fef4",
            ),
            number("downloadBytes", 42796897, 34244042),
            number("installedBytes", 154807157, 139686306),
        ),
        "cline" to listOf(
            text("3.0.74", "3.0.76"),
            text(
                "https://registry.npmjs.org/@cline/cli-linux-arm64/-/cli-linux-arm64-3.0.74.tgz",
                "https://registry.npmjs.org/@cline/cli-linux-arm64/-/cli-linux-arm64-3.0.76.tgz",
            ),
            text(
                "10c1f63c143b6f7eba3320543df2f6081232d79fb1830c293cf006115dce9049",
                "fbbfc81d9a9d68f6e758b3402cd87bb7947b97a6868f0432350ab22ebb7490e1",
            ),
            number("downloadBytes", 54812128, 55226022),
            number("installedBytes", 162253096, 167129192),
            text(
                "https://registry.npmjs.org/@cline/cli-linux-x64/-/cli-linux-x64-3.0.74.tgz",
                "https://registry.npmjs.org/@cline/cli-linux-x64/-/cli-linux-x64-3.0.76.tgz",
            ),
            text(
                "52502438a8d78a451156c38df2eb31116d658c94d1d5461b4e29761d06211bfc",
                "b73a234182d54400a01b65a59b03f0b5ae58245914826ecf4656b4d775295438",
            ),
            number("downloadBytes", 55037574, 55457056),
            number("installedBytes", 161793504, 166694166),
        ),
        "kilo" to listOf(
            text("7.8.18", "7.8.40"),
            text(
                "https://registry.npmjs.org/@kilocode/cli-linux-arm64/-/cli-linux-arm64-7.8.18.tgz",
                "https://registry.npmjs.org/@kilocode/cli-linux-arm64/-/cli-linux-arm64-7.8.40.tgz",
            ),
            text(
                "0f1bd0fb983f67ec1edf53c185e9521268f8f133af2a4cec2f1967e5d60e45ef",
                "b26d388bd6e997a135f19b188ce275588c94d0b86163aafdd7e765150df7ddcb",
            ),
            number("downloadBytes", 83529597, 84132462),
            number("installedBytes", 258264056, 332194710),
            text(
                "https://registry.npmjs.org/@kilocode/cli-linux-x64/-/cli-linux-x64-7.8.18.tgz",
                "https://registry.npmjs.org/@kilocode/cli-linux-x64/-/cli-linux-x64-7.8.40.tgz",
            ),
            text(
                "bde638d0a493155088e4454fbe4a9697571443665e2a22d5a78cad645b96b554",
                "2f2237fac75e48e61fb0de99bc7ebf3bdb74a8005e9b005473c480a4f68a2cc9",
            ),
            number("downloadBytes", 84132773, 84743095),
            number("installedBytes", 259213488, 333305074),
        ),
        "goose" to listOf(
            text("1.54.0", "1.63.0"),
            text(
                "https://github.com/aaif-goose/goose/releases/download/v1.54.0/goose-aarch64-unknown-linux-gnu.tar.gz",
                "https://github.com/aaif-goose/goose/releases/download/v1.63.0/goose-aarch64-unknown-linux-gnu.tar.gz",
            ),
            text(
                "0f174b5118a53888cd4e65b7ca9a4b72dd0b887e89142c8ce41e2409205e40d5",
                "7b86555205552bd91c17d5e27c57adff5b4202b88194a177500ab57c5d363958",
            ),
            number("downloadBytes", 93850226, 64782053),
            number("installedBytes", 294298272, 201024008),
            text(
                "https://github.com/aaif-goose/goose/releases/download/v1.54.0/goose-x86_64-unknown-linux-gnu.tar.gz",
                "https://github.com/aaif-goose/goose/releases/download/v1.63.0/goose-x86_64-unknown-linux-gnu.tar.gz",
            ),
            text(
                "ab396c95aebbd28b4d38c175234be8d4a3ea0c96e7ccb24c307e4618c9be57e1",
                "8d193e48ebb5deb9fe8f1f151b49127d04c7cfa8d174beb9084ab0c7e7f0842e",
            ),
            number("downloadBytes", 90912367, 63763231),
            number("installedBytes", 307756800, 214247544),
        ),
        "fx" to listOf(
            text("0.0.13", "0.0.20"),
            text(
                "https://github.com/vercel-labs/fx/releases/download/v0.0.13/fx-linux-aarch64.tar.gz",
                "https://github.com/vercel-labs/fx/releases/download/v0.0.20/fx-linux-aarch64.tar.gz",
            ),
            text(
                "78f6a8171193a1d2033f93d1b5a2940ea4a62147daf60a37ae670a9bf85f12e9",
                "cbe0e41a57e031d841f333a83ca18acc3dd0a33943ecbe91a428420a6adb72c8",
            ),
            number("downloadBytes", 5692736, 5620034),
            number("installedBytes", 11167446, 8034057),
            text(
                "https://github.com/vercel-labs/fx/releases/download/v0.0.13/fx-linux-x86_64.tar.gz",
                "https://github.com/vercel-labs/fx/releases/download/v0.0.20/fx-linux-x86_64.tar.gz",
            ),
            text(
                "53a3b30ce1541048f8fa4b42b7bc68161466bb2e3708db104449a58af3807430",
                "20bd61ac3d0558344d540f114d05088fc9f9f4cfeacfed394e785c9ac5af684a",
            ),
            number("downloadBytes", 5787883, 6112627),
            number("installedBytes", 13194918, 10779825),
        ),
    )

    private fun text(old: String, new: String) = "\"$old\"" to "\"$new\""

    /** A new hash for an artifact whose sizes were not known at the freeze. */
    private fun sized(old: String, new: String, download: Long, installed: Long) =
        "\"$old\"" to "\"$new\",\"downloadBytes\":$download,\"installedBytes\":$installed"

    private fun number(key: String, old: Long, new: Long) = "\"$key\":$old" to "\"$key\":$new"

    @Test
    fun `B-BUILD-006 the phone agent catalog inventory file is the live catalog`() {
        // The freeze tip's inventory: since the master merge test/ holds the released 2.1.5 app's older one.
        val saved = Json.parseToJsonElement(
            freezeTipSource("test/fixtures/coverage/phone_agent_catalog_source.json"),
        ).jsonObject.getValue("agents").jsonArray.map { e ->
            val id = e.jsonObject.getValue("id").jsonPrimitive.content
            val moved = postFreezeMoves[id].orEmpty().fold(e.toString()) { text, (old, new) ->
                check(old in text) { "$id no longer holds $old" }
                text.replace(old, new)
            }
            JsonObject(Json.parseToJsonElement(moved).jsonObject.filterKeys { it != "limitation" && it != "resumeReason" })
        }
        val live: List<JsonElement> = AgentCatalog.builtIn.agents.map { entry(it) }
        assertEquals(saved.size, live.size)
        for ((s, l) in saved.zip(live)) assertEquals(s, l, (s["id"] as JsonPrimitive).content)
    }
}
