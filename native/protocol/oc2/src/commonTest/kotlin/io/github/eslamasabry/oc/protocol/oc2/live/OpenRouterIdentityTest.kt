package io.github.eslamasabry.oc.protocol.oc2.live

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.ConnectionCredentials
import io.github.eslamasabry.oc.core.model.CatalogSnapshot
import io.github.eslamasabry.oc.core.model.ChatDefaults
import io.github.eslamasabry.oc.core.model.ModelCost
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionSelection
import io.github.eslamasabry.oc.core.net.NetClient
import io.github.eslamasabry.oc.core.net.TransportError
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.protocol.oc2.wire.Oc2ModelInfo
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * ROUTE-03: OC2 live catalog exposes actual upstream `modelID` alongside the unchanged canonical
 * catalog selection `id`, while keeping wire selection refs, variants and non-OpenRouter models
 * intact.
 */
class OpenRouterIdentityTest {
    private val clock =
        object : Clock {
            override fun now(): Instant = Instant.fromEpochMilliseconds(1_000)
        }

    private data class RowSpec(
        val id: String,
        val provider: String = "openrouter",
        val modelId: String? = null,
        val name: String? = null,
        val enabled: Boolean = true,
        val variants: List<String> = emptyList(),
        val costJson: String? = null,
    )

    private fun row(spec: RowSpec): String {
        val parts = buildList {
            add(""""id":"${spec.id}"""")
            if (spec.modelId != null) add(""""modelID":"${spec.modelId}"""")
            add(""""providerID":"${spec.provider}"""")
            if (spec.name != null) add(""""name":"${spec.name}"""")
            add(""""enabled":${spec.enabled}""")
            add(""""status":"active"""")
            add(""""capabilities":{"tools":true,"input":["text"],"output":["text"]}""")
            add(""""limit":{"context":128000,"output":4096}""")
            val v = spec.variants.joinToString(",") { """{"id":"$it"}""" }
            add(""""variants":[$v]""")
            if (spec.costJson != null) add(""""cost":${spec.costJson}""")
        }
        return "{${parts.joinToString(",")}}"
    }

    private fun gateway(
        providersJson: String,
        modelsJson: String,
        defaultJson: String = "null",
        sessionPayloads: Map<String, String> = emptyMap(),
        postedModels: MutableList<String> = mutableListOf(),
    ): Oc2Gateway =
        Oc2Gateway(
            NetClient(
                HttpClient(
                    MockEngine { request ->
                        val path = request.url.encodedPath
                        when {
                            path == "/api/provider" -> respond(providersJson, HttpStatusCode.OK)
                            path == "/api/model" -> respond(modelsJson, HttpStatusCode.OK)
                            path == "/api/agent" -> respond("""{"data":[]}""", HttpStatusCode.OK)
                            path == "/api/model/default" ->
                                respond("""{"data":$defaultJson}""", HttpStatusCode.OK)
                            path == "/api/session/s1/model" -> {
                                postedModels += (request.body as TextContent).text
                                respond("", HttpStatusCode.NoContent)
                            }
                            path.startsWith("/api/session/") -> {
                                val id = path.removePrefix("/api/session/")
                                val payload = sessionPayloads[id] ?: error("Unexpected session $id")
                                respond(payload, HttpStatusCode.OK)
                            }
                            else -> error("Unexpected route $path")
                        }
                    }
                ) {
                    expectSuccess = false
                    followRedirects = false
                },
                { TransportError.Other },
            ),
            ServerOrigin("https", "example.test", 443),
            ConnectionCredentials.None,
            clock,
            Redactor(),
            initialDialect = Oc2Dialect.Stable,
        )

    private fun openRouterAliasRows(): List<String> =
        listOf(
            row(
                RowSpec(
                    "low",
                    modelId = "moonshotai/kimi-k2:floor",
                    name = "Kimi Low",
                    variants = listOf("high", "medium"),
                    costJson = """{"input":0.6,"output":2.5,"cache":{"read":0.15,"write":0.3}}""",
                )
            ),
            row(
                RowSpec(
                    "openrouter/fast",
                    modelId = "moonshotai/kimi-k2:nitro",
                    name = "Kimi Fast",
                    variants = listOf("high"),
                    costJson = """{"input":1.2,"output":4.0}""",
                )
            ),
            row(RowSpec("openrouter/moonshotai/kimi-k2", modelId = "moonshotai/kimi-k2", name = "Kimi K2")),
            row(
                RowSpec(
                    "moonshotai/kimi-k2-thinking",
                    modelId = "moonshotai/kimi-k2-thinking",
                    name = "Kimi K2 Thinking",
                )
            ),
            row(RowSpec("openrouter/auto-alias", modelId = "openrouter/auto", name = "Auto")),
        )

    @Test
    fun `B-ROUTE-03-01 openrouter aliases expose upstream modelID and normalize own provider prefix`() =
        runTest {
            val rows = openRouterAliasRows()
            val g =
                gateway(
                    providersJson = """{"data":[{"id":"openrouter","name":"OpenRouter"}]}""",
                    modelsJson = """{"data":[${rows.joinToString(",")}]}""",
                    defaultJson = rows[1],
                )
            try {
                val catalog = assertIs<Outcome.Ok<CatalogSnapshot>>(g.catalog()).value
                val byId = catalog.models.associateBy { it.id }
                assertEquals(
                    setOf("low", "fast", "moonshotai/kimi-k2", "moonshotai/kimi-k2-thinking", "auto-alias"),
                    byId.keys,
                )
                val low = byId.getValue("low")
                assertEquals("moonshotai/kimi-k2:floor", low.upstreamModelId)
                assertTrue(low.enabled)
                assertEquals(listOf("high", "medium"), low.variants.map { it.id })
                assertEquals(ModelCost(0.6, 2.5, 0.15, 0.3), low.cost)
                val fast = byId.getValue("fast")
                assertEquals("moonshotai/kimi-k2:nitro", fast.upstreamModelId)
                assertEquals(ModelCost(1.2, 4.0, 0.0, 0.0), fast.cost)
                assertEquals("moonshotai/kimi-k2", byId.getValue("moonshotai/kimi-k2").upstreamModelId)
                assertNull(byId.getValue("moonshotai/kimi-k2").cost)
                assertEquals(
                    "moonshotai/kimi-k2-thinking",
                    byId.getValue("moonshotai/kimi-k2-thinking").upstreamModelId,
                )
                assertEquals("openrouter/auto", byId.getValue("auto-alias").upstreamModelId)
                val defaults = assertIs<Outcome.Ok<ChatDefaults>>(g.chatDefaults()).value
                assertEquals(ModelRef("openrouter", "fast"), defaults.model)
                assertEquals("low", Oc2ModelInfo.fromJson(Json.parseToJsonElement(rows[0]) as JsonObject)!!.ref().id)
                assertEquals("fast", Oc2ModelInfo.fromJson(Json.parseToJsonElement(rows[1]) as JsonObject)!!.ref().id)
                assertEquals(
                    "moonshotai/kimi-k2",
                    Oc2ModelInfo.fromJson(Json.parseToJsonElement(rows[2]) as JsonObject)!!.ref().id,
                )
            } finally {
                g.close()
            }
        }

    private fun edgeAndControlRows(): List<String> =
        listOf(
            row(RowSpec("openrouter/no-up", name = "Kimi Floor")),
            row(RowSpec("bare-no-up", name = "Bare Alias")),
            row(RowSpec("openrouter/blank-up", modelId = "   ")),
            row(RowSpec("low", modelId = "moonshotai/kimi-k2:floor", name = "Low A")),
            row(RowSpec("openrouter/low-copy", modelId = "moonshotai/kimi-k2:floor", name = "Low B")),
            row(RowSpec("openrouter/disabled-low", modelId = "moonshotai/kimi-k2:floor", enabled = false)),
            row(RowSpec("claude-fable-5-2-fast", "anthropic", "claude-fable-5-2", "Claude Fable 5.2 Fast")),
            row(RowSpec("openai/gpt-5", "openai", name = "GPT-5")),
            row(RowSpec("gpt-5-high", "openai", "gpt-5", "GPT-5")),
        )

    @Test
    fun `B-ROUTE-03-02 missing blank duplicate disabled and other-provider rows preserve identity`() =
        runTest {
            val providers =
                """{"data":[{"id":"openrouter","name":"OpenRouter"},""" +
                    """{"id":"anthropic","name":"Anthropic"},{"id":"openai","name":"OpenAI"}]}"""
            val g = gateway(providers, """{"data":[${edgeAndControlRows().joinToString(",")}]}""")
            try {
                val catalog = assertIs<Outcome.Ok<CatalogSnapshot>>(g.catalog()).value
                val byKey = catalog.models.associateBy { it.providerId to it.id }
                assertNull(byKey.getValue("openrouter" to "no-up").upstreamModelId)
                assertNull(byKey.getValue("openrouter" to "bare-no-up").upstreamModelId)
                assertNull(byKey.getValue("openrouter" to "blank-up").upstreamModelId)
                assertEquals("moonshotai/kimi-k2:floor", byKey.getValue("openrouter" to "low").upstreamModelId)
                assertEquals("moonshotai/kimi-k2:floor", byKey.getValue("openrouter" to "low-copy").upstreamModelId)
                val disabledRow = byKey.getValue("openrouter" to "disabled-low")
                assertFalse(disabledRow.enabled)
                assertEquals("moonshotai/kimi-k2:floor", disabledRow.upstreamModelId)
                val anth = byKey.getValue("anthropic" to "claude-fable-5-2-fast")
                assertTrue(anth.enabled)
                assertEquals("Claude Fable 5.2 Fast", anth.name)
                assertEquals("claude-fable-5-2", anth.upstreamModelId)
                assertNull(byKey.getValue("openai" to "gpt-5").upstreamModelId)
                val mode = byKey.getValue("openai" to "gpt-5-high")
                assertEquals("GPT-5 · high", mode.name)
                assertEquals("gpt-5", mode.upstreamModelId)
            } finally {
                g.close()
            }
        }

    @Test
    fun `B-ROUTE-03-03 openrouter selection sends exact catalog alias and supported variant on wire`() =
        runTest {
            val posted = mutableListOf<String>()
            val sessions =
                mapOf(
                    "alias" to
                        """{"data":{"id":"alias","model":{"id":"openrouter/low",""" +
                        """"providerID":"openrouter","variant":"high"}}}""",
                    "nested" to
                        """{"data":{"id":"nested","model":{"id":"openrouter/moonshotai/kimi-k2",""" +
                        """"providerID":"openrouter","variant":"default"}}}""",
                )
            val g =
                gateway(
                    """{"data":[{"id":"openrouter","name":"OpenRouter"}]}""",
                    """{"data":[]}""",
                    sessionPayloads = sessions,
                    postedModels = posted,
                )
            try {
                val picks =
                    listOf(
                        ModelRef("openrouter", "low") to "high",
                        ModelRef("openrouter", "fast") to "default",
                        ModelRef("openrouter", "moonshotai/kimi-k2") to "",
                        ModelRef("openrouter", "openrouter/moonshotai/kimi-k2") to "medium",
                        ModelRef("anthropic", "claude-fable-5-2-fast") to "high",
                    )
                for ((ref, variant) in picks) {
                    assertIs<Outcome.Ok<Unit>>(g.setSessionModel(SessionId("s1"), ref, variant))
                }
                assertEquals(
                    listOf(
                        """{"model":{"id":"low","providerID":"openrouter","variant":"high"}}""",
                        """{"model":{"id":"fast","providerID":"openrouter"}}""",
                        """{"model":{"id":"moonshotai/kimi-k2","providerID":"openrouter"}}""",
                        """{"model":{"id":"moonshotai/kimi-k2","providerID":"openrouter","variant":"medium"}}""",
                        """{"model":{"id":"claude-fable-5-2-fast","providerID":"anthropic","variant":"high"}}""",
                    ),
                    posted,
                )
                val aliasRead = assertIs<Outcome.Ok<Session>>(g.session(SessionId("alias"))).value
                assertEquals(
                    SessionSelection(ModelRef("openrouter", "low"), "high", null, true, true),
                    aliasRead.selection,
                )
                val nestedRead = assertIs<Outcome.Ok<Session>>(g.session(SessionId("nested"))).value
                assertEquals(
                    SessionSelection(ModelRef("openrouter", "moonshotai/kimi-k2"), "", null, true, true),
                    nestedRead.selection,
                )
            } finally {
                g.close()
            }
        }

    @Test
    fun `B-ROUTE-03-01 catalogModel preserves alias low upstream cost enabled and literal variants`() {
        val rawJson =
            """{"id":"low","modelID":"moonshotai/kimi-k2:floor","providerID":"openrouter",""" +
                """"name":"Kimi Low","enabled":true,"status":"active",""" +
                """"capabilities":{"tools":true,"input":["text"],"output":["text"]},""" +
                """"limit":{"context":128000,"output":4096},""" +
                """"cost":{"input":0.6,"output":2.5,"cache":{"read":0.15,"write":0.3}},""" +
                """"variants":[{"id":"high","settings":{"reasoningEffort":"high"}},{"id":"default"}]}"""
        val info = Oc2ModelInfo.fromJson(Json.parseToJsonElement(rawJson) as JsonObject)!!
        val mapped = Oc2SessionSelection.catalogModel(info)
        assertEquals("low", mapped.id)
        assertEquals("openrouter", mapped.providerId)
        assertEquals("moonshotai/kimi-k2:floor", mapped.upstreamModelId)
        assertTrue(mapped.enabled)
        assertEquals(ModelCost(0.6, 2.5, 0.15, 0.3), mapped.cost)
        assertEquals(listOf("high", "default"), mapped.variants.map { it.id })
        assertEquals("low", info.ref("high").id)
        assertEquals("high", info.ref("high").variant)
    }
}
