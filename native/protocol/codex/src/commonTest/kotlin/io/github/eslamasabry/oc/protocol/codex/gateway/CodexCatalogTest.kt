package io.github.eslamasabry.oc.protocol.codex.gateway

import io.github.eslamasabry.oc.core.common.ConnectionCoroutineScope
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.domain.ConnectionCredentials
import io.github.eslamasabry.oc.core.domain.GatewayPair
import io.github.eslamasabry.oc.core.domain.GatewaySpec
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.CatalogModel
import io.github.eslamasabry.oc.core.model.CatalogSnapshot
import io.github.eslamasabry.oc.core.model.ChatDefaults
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.model.ModelSelection
import io.github.eslamasabry.oc.core.model.NewSession
import io.github.eslamasabry.oc.core.model.OutgoingPrompt
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.ProvidersResponse
import io.github.eslamasabry.oc.core.model.ServerLocation
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionSelection
import io.github.eslamasabry.oc.core.testing.TestClock
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.protocol.codex.DIR
import io.github.eslamasabry.oc.protocol.codex.FakeAppServer
import io.github.eslamasabry.oc.protocol.codex.FakeSockets
import io.github.eslamasabry.oc.protocol.codex.encodeJson
import io.github.eslamasabry.oc.protocol.codex.jsonOf
import io.github.eslamasabry.oc.protocol.codex.params
import io.github.eslamasabry.oc.protocol.codex.serveThread
import io.github.eslamasabry.oc.protocol.codex.str
import io.github.eslamasabry.oc.protocol.codex.thread
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The direct Codex pair's model catalog (ASTRA-01): what `model/list` sends is what the chat's model sheet offers,
 * through the real factory pair, on a synthetic app-server. Only APIs that existed before the fix are used here.
 */
class CodexCatalogTest {
    private val astra = "gpt-6.3-astra"
    private val astraLevels = listOf("low", "medium", "high", "xhigh", "max", "ultra", "persistent")
    private val serverWords = "Synthetic server description"
    private val providerSetting = "fixture-provider-setting"

    private fun efforts(vararg ids: String) =
        ids.map { mapOf("reasoningEffort" to it, "description" to "$serverWords $it") }

    /** A model/list entry as app-server 0.177.4 sends it (synthetic values). */
    private fun entry(
        id: String,
        name: Any? = null,
        default: Any? = false,
        defaultEffort: Any? = null,
        supported: Any? = null,
        hidden: Boolean = false,
    ): JsonObject =
        JsonObject(
            jsonOf(
                "id" to id,
                "model" to id,
                "displayName" to name,
                "description" to serverWords,
                "hidden" to hidden,
                "isDefault" to default,
                "defaultReasoningEffort" to defaultEffort,
                "supportedReasoningEfforts" to supported,
                "upgrade" to mapOf("setting" to providerSetting),
            ).filterValues { it != kotlinx.serialization.json.JsonNull },
        )

    private fun astraModel(default: Boolean = true, defaultEffort: String = "medium") =
        entry(astra, "GPT-6.3-Astra", default, defaultEffort, efforts(*astraLevels.toTypedArray()))

    private fun olderModel(default: Boolean = false) =
        entry("gpt-older-fixture", null, default, "high", efforts("low", "medium", "high"))

    /** Two pages: the hidden default, a duplicate across pages, absent, malformed and future options. */
    private fun pages(astraDefault: Boolean = true, astraEffort: String = "medium", olderDefault: Boolean = false) =
        listOf(
            listOf(
                astraModel(astraDefault, astraEffort),
                olderModel(olderDefault),
                entry(
                    "gpt-hidden-fixture",
                    "Hidden fixture",
                    default = true,
                    hidden = true,
                    defaultEffort = "low",
                    supported = efforts("low"),
                ),
            ),
            listOf(
                entry(astra, "Duplicate astra", default = false, defaultEffort = "low", supported = efforts("low")),
                entry(
                    "gpt-malformed-fixture",
                    name = 7,
                    default = "yes",
                    defaultEffort = "ultra",
                    supported = listOf(
                        42,
                        mapOf("reasoningEffort" to ""),
                        mapOf("reasoningEffort" to "bad effort!"),
                        mapOf("other" to "x"),
                        mapOf("reasoningEffort" to 3),
                        mapOf("reasoningEffort" to "minimal"),
                        mapOf("reasoningEffort" to "minimal"),
                    ),
                ),
                entry("gpt-absent-fixture"),
                entry("gpt-badlist-fixture", defaultEffort = mapOf("x" to 1), supported = "low"),
                entry("gpt-future-fixture", defaultEffort = "hyperthink", supported = efforts("low", "hyperthink")),
            ),
        )

    private val visibleIds =
        listOf(
            astra,
            "gpt-older-fixture",
            "gpt-malformed-fixture",
            "gpt-absent-fixture",
            "gpt-badlist-fixture",
            "gpt-future-fixture",
        )

    private fun FakeAppServer.serveModels(read: () -> List<List<JsonObject>>): FakeAppServer {
        answers["model/list"] = { frame ->
            val all = read()
            val index = frame.params().str("cursor")?.removePrefix("page-")?.toInt() ?: 0
            jsonOf("data" to all[index], "nextCursor" to if (index + 1 < all.size) "page-${index + 1}" else null)
        }
        return this
    }

    private suspend fun TestScope.pair(server: FakeAppServer): GatewayPair {
        val dispatchers = TestDispatchers(StandardTestDispatcher(testScheduler))
        val factory = CodexGatewayFactory(FakeSockets(server), dispatchers, TestClock())
        val spec = GatewaySpec(
            profile = ServerProfile(
                ProfileId("codex-fixture"),
                "Fixture computer",
                BackendKind.Codex,
                ServerOrigin("ws", "127.0.0.1", 4500),
                ProfileTrust(null, null),
                managedOnPhone = false,
                username = null,
            ),
            credentials = ConnectionCredentials(null, "fixture-token"),
            scope = ConnectionCoroutineScope(backgroundScope.coroutineContext),
            location = ServerLocation(directory = DIR),
        )
        return assertIs<Outcome.Ok<GatewayPair>>(factory.connect(spec)).value
    }

    private fun GatewayPair.codex(): CodexGateway = live as CodexGateway

    private suspend fun GatewayPair.catalogNow(): CatalogSnapshot =
        assertIs<Outcome.Ok<CatalogSnapshot>>(operations.catalog()).value

    private suspend fun GatewayPair.defaultsNow(): ChatDefaults =
        assertIs<Outcome.Ok<ChatDefaults>>(operations.chatDefaults()).value

    private fun CatalogSnapshot.model(id: String): CatalogModel = models.single { it.id == id }

    private fun CatalogModel.levels(): List<String> = variants.map { it.id }

    private fun CatalogModel.defaultLevels(): List<String> =
        variants.filter { (it.options["isDefault"] as? JsonPrimitive)?.content == "true" }.map { it.id }

    @Test
    fun `B-AGENT-061 the Codex pair offers the server's visible models once, with matching defaults`() = runTest {
        val server = FakeAppServer().serveModels { pages() }
        val pair = pair(server)
        val catalog = pair.catalogNow()
        assertEquals(listOf("codex"), catalog.providers.map { it.id })
        assertEquals(visibleIds, catalog.models.map { it.id })
        assertTrue(catalog.models.all { it.providerId == "codex" && it.enabled })
        assertTrue(catalog.models.none { it.id == "gpt-hidden-fixture" })
        assertEquals("GPT-6.3-Astra", catalog.model(astra).name)
        // The default is a visible advertised model: the hidden entry's isDefault is never the default.
        val defaults = pair.defaultsNow()
        assertEquals(ModelRef("codex", astra), defaults.model)
        assertTrue(catalog.models.any { ModelRef(it.providerId, it.id) == defaults.model })
        // One serial, bounded, cursor-following read per call.
        val lists = server.calls("model/list")
        assertEquals(listOf(null, "page-1"), lists.take(2).map { it.params().str("cursor") })
        assertTrue(lists.all { it.params()["limit"]?.toString() == "100" })
        // Operations Codex does not offer stay unavailable.
        val unsupported = listOf(
            "terminal" to pair.operations.listTerminals(),
            "changes" to pair.operations.versionControlHealth(),
            "commands" to pair.operations.commands(),
            "skills" to pair.operations.skills(),
            "mcp" to pair.operations.mcpServers(),
            "tools" to pair.operations.codingToolIds(),
        )
        for ((name, read) in unsupported) {
            assertIs<Failure.Unavailable>(assertIs<Outcome.Failed>(read, name).failure, name)
        }
        pair.live.close()
    }

    @Test
    fun `B-AGENT-061 a failed Codex model read stays a failure, not an empty or unavailable catalog`() = runTest {
        val server = FakeAppServer().serveModels { pages() }
        server.errors["model/list"] = -32603
        val pair = pair(server)
        for (read in listOf(pair.operations.catalog(), pair.operations.chatDefaults())) {
            val failure = assertIs<Outcome.Failed>(read).failure
            assertFalse(failure is Failure.Unavailable, failure.toString())
            assertFalse("sk-fixture-secret" in failure.toString())
        }
        pair.live.close()
    }

    @Test
    fun `B-NAV-034 Codex models offer exactly the advertised thinking levels and defaults`() = runTest {
        var current = pages()
        val server = FakeAppServer().serveModels { current }
        val pair = pair(server)
        val catalog = pair.catalogNow()
        val astraRow = catalog.model(astra)
        assertEquals(astraLevels, astraRow.levels())
        assertEquals(listOf("medium"), astraRow.defaultLevels())
        assertTrue(astraRow.reasoning)
        val older = catalog.model("gpt-older-fixture")
        assertEquals(listOf("low", "medium", "high"), older.levels())
        assertFalse("persistent" in older.levels())
        assertEquals(listOf("high"), older.defaultLevels())
        // Bad optional fields lose only themselves; a default the model does not advertise is no default.
        val malformed = catalog.model("gpt-malformed-fixture")
        assertEquals(listOf("minimal"), malformed.levels())
        assertEquals(emptyList<String>(), malformed.defaultLevels())
        assertEquals("gpt-malformed-fixture", malformed.name)
        for (bare in listOf("gpt-absent-fixture", "gpt-badlist-fixture")) {
            assertEquals(emptyList<String>(), catalog.model(bare).levels(), bare)
            assertFalse(catalog.model(bare).reasoning, bare)
        }
        // A level this app has never heard of is kept, verbatim and in order.
        val future = catalog.model("gpt-future-fixture")
        assertEquals(listOf("low", "hyperthink"), future.levels())
        assertEquals(listOf("hyperthink"), future.defaultLevels())
        // No server descriptions or provider settings ride along.
        val providers = assertIs<Outcome.Ok<ProvidersResponse>>(pair.codex().providers()).value
        val carried = providers.providers.joinToString { p -> p.modelData.values.joinToString { encodeJson(it) } } +
            catalog.models.joinToString { m -> m.name + m.variants.joinToString { encodeJson(it.options) } }
        assertFalse(serverWords in carried, carried)
        assertFalse(providerSetting in carried, carried)
        assertEquals(astraLevels, providers.providers.single().modelData[astra]?.let { data ->
            (data["variants"] as? JsonObject)?.keys?.toList()
        })
        // Defaults follow the server's latest answer; nothing stale is kept.
        current = pages(astraDefault = false, astraEffort = "persistent", olderDefault = true)
        assertEquals(listOf("persistent"), pair.catalogNow().model(astra).defaultLevels())
        assertEquals(ModelRef("codex", "gpt-older-fixture"), pair.defaultsNow().model)
        current = pages(astraDefault = false)
        assertNull(pair.defaultsNow().model)
        pair.live.close()
    }

    /** One fresh pair with an untouched thread; returns every turn/start sent after [send]. */
    private suspend fun TestScope.firstTurns(
        send: suspend (GatewayPair) -> Unit,
    ): Pair<FakeAppServer, List<JsonObject>> {
        val server = FakeAppServer().serveModels { pages() }.serveThread({ thread(turns = emptyList()) })
        val pair = pair(server)
        send(pair)
        val turns = server.calls("turn/start").map { it.params() }
        pair.live.close()
        return server to turns
    }

    private fun selection(model: ModelRef?, variant: String) =
        SessionSelection(model, variant, agent = null, modelKnown = true, agentKnown = false)

    private suspend fun GatewayPair.newChat(choice: SessionSelection): Session =
        assertIs<Outcome.Ok<Session>>(codex().createSessionWithDefaults(choice)).value

    @Test
    fun `B-AGENT-067 the chosen Codex model and thinking level reach the first turn once`() = runTest {
        // A new chat: the pair's default model and a level its catalog offers.
        val (fromNew, newTurns) = firstTurns { pair ->
            val defaults = pair.defaultsNow()
            assertTrue("persistent" in pair.catalogNow().model(astra).levels())
            val created = pair.newChat(selection(defaults.model, "persistent"))
            assertIs<Outcome.Ok<*>>(pair.codex().prompt(created.id, OutgoingPrompt("first")))
        }
        assertEquals(1, newTurns.size)
        assertEquals(astra, newTurns.single().str("model"))
        assertEquals("persistent", newTurns.single().str("effort"))
        // Thread start keeps its approval policy and folder; the choice is not sent there.
        assertEquals(
            jsonOf("cwd" to DIR, "approvalPolicy" to "on-request", "sandbox" to "read-only"),
            fromNew.calls("thread/start").single().params(),
        )
        // An explicit choice on the send.
        val (_, explicitTurns) = firstTurns { pair ->
            val created = assertIs<Outcome.Ok<Session>>(pair.codex().createSession(NewSession())).value
            val chosen = ModelSelection(ModelRef("codex", pair.catalogNow().model(astra).id), "persistent")
            assertIs<Outcome.Ok<*>>(pair.codex().prompt(created.id, OutgoingPrompt("first", model = chosen)))
        }
        assertEquals(1, explicitTurns.size)
        assertEquals(astra, explicitTurns.single().str("model"))
        assertEquals("persistent", explicitTurns.single().str("effort"))
        // No level chosen: no level is invented, for a chosen model or for none.
        val (_, bareTurns) = firstTurns { pair ->
            val created = pair.newChat(selection(pair.defaultsNow().model, ""))
            assertIs<Outcome.Ok<*>>(pair.codex().prompt(created.id, OutgoingPrompt("first")))
        }
        assertEquals(astra, bareTurns.single().str("model"))
        assertFalse(bareTurns.single().containsKey("effort"))
        val (_, plainTurns) = firstTurns { pair ->
            val created = assertIs<Outcome.Ok<Session>>(pair.codex().createSession(NewSession())).value
            assertIs<Outcome.Ok<*>>(pair.codex().prompt(created.id, OutgoingPrompt("first")))
        }
        assertFalse(plainTurns.single().containsKey("model"))
        assertFalse(plainTurns.single().containsKey("effort"))
    }

    @Test
    fun `B-AGENT-061 regression the Codex pair catalog is no longer unavailable and keeps the effort list`() = runTest {
        val server = FakeAppServer().serveModels { listOf(listOf(astraModel())) }
        val pair = pair(server)
        val read = pair.operations.catalog()
        assertIs<Outcome.Ok<CatalogSnapshot>>(read, "catalog was ${(read as? Outcome.Failed)?.failure}")
        assertEquals(astraLevels, read.value.model(astra).levels())
        val data = assertIs<Outcome.Ok<ProvidersResponse>>(pair.codex().providers()).value.providers.single().modelData
        assertTrue(data[astra]?.containsKey("variants") == true, "providers() dropped the effort list")
        pair.live.close()
    }
}
