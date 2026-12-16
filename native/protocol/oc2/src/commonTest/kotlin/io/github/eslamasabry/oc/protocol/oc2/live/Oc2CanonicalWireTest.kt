package io.github.eslamasabry.oc.protocol.oc2.live

import io.github.eslamasabry.oc.core.common.ConnectionCoroutineScope
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.common.pace.Visibility
import io.github.eslamasabry.oc.core.domain.ConnectionCredentials
import io.github.eslamasabry.oc.core.domain.GatewaySpec
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.CatalogSnapshot
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.ServerLocation
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionSelection
import io.github.eslamasabry.oc.core.model.StreamStatus
import io.github.eslamasabry.oc.core.net.NetClient
import io.github.eslamasabry.oc.core.net.TransportError
import io.github.eslamasabry.oc.core.net.stream.SseBody
import io.github.eslamasabry.oc.core.net.stream.SseConnectResult
import io.github.eslamasabry.oc.core.net.stream.SseConnector
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.protocol.oc2.wire.Oc2ModelInfo
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeFully
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * ROUTE-05: canonical self-prefixed catalog IDs survive OC2 catalog mapping, outbound model POST,
 * and session readback without losing a second provider prefix, while legacy prefixed inputs,
 * aliases, nested IDs, variants, disabled entries, and gateway/scope lifecycle isolation remain
 * exact.
 */
class Oc2CanonicalWireTest {
    private val clock =
        object : Clock {
            override fun now(): Instant = Instant.fromEpochMilliseconds(1_000)
        }

    private val openRouterProviders = """{"data":[{"id":"openrouter","name":"OpenRouter"}]}"""
    private val selfAutoRef = ModelRef("openrouter", "openrouter/auto")
    private val selfAutoRow =
        rowJson(WireRow("openrouter/openrouter/auto", "openrouter", modelId = "openrouter/auto"))
    private val selfPrefixedCatalog = """{"data":[$selfAutoRow]}"""
    private val peeledOnlyCatalog =
        """{"data":[${rowJson(WireRow("openrouter/auto", "openrouter", modelId = "auto"))}]}"""

    private data class WireRow(
        val id: String,
        val provider: String = "openrouter",
        val modelId: String? = null,
        val name: String? = null,
        val enabled: Boolean = true,
        val variants: List<String> = emptyList(),
    )

    private fun rowJson(row: WireRow): String {
        val parts = buildList {
            add(""""id":"${row.id}"""")
            if (row.modelId != null) add(""""modelID":"${row.modelId}"""")
            add(""""providerID":"${row.provider}"""")
            if (row.name != null) add(""""name":"${row.name}"""")
            add(""""enabled":${row.enabled}""")
            add(""""status":"active"""")
            add(""""capabilities":{"tools":true,"input":["text"],"output":["text"]}""")
            add(""""limit":{"context":128000,"output":4096}""")
            val variantsJson = row.variants.joinToString(",") { """{"id":"$it"}""" }
            add(""""variants":[$variantsJson]""")
        }
        return "{${parts.joinToString(",")}}"
    }

    private class SyntheticOc2Server(
        var providersJson: String,
        var modelsJson: String,
        var failModelsStatus: HttpStatusCode? = null,
        var onModelChannel: ((Int, String?) -> ByteReadChannel?)? = null,
    ) {
        /** Runs inside the handler before the n-th GET /model is answered (ROUTE-09 scheduling probe). */
        var onModelRequest: (suspend (Int) -> Unit)? = null
        val postedBodies = mutableListOf<String>()
        var modelRequests = 0
        private val latchedModels = mutableMapOf<String, String>()
        private val latchedAgents = mutableMapOf<String, String>()

        /**
         * [dispatcher] null keeps Ktor's default (real IO threads). A test that also runs timers on its scheduler
         * passes that scheduler's dispatcher, so runTest never skips virtual time while a mock answer is pending.
         */
        fun gateway(
            clock: Clock,
            initialLocation: ServerLocation = ServerLocation.Default,
            dispatcher: CoroutineDispatcher? = null,
        ): Oc2Gateway =
            Oc2Gateway(
                NetClient(
                    HttpClient(engine(dispatcher)) {
                        expectSuccess = false
                        followRedirects = false
                    },
                    { TransportError.Other },
                ),
                ServerOrigin("https", "example.test", 443),
                ConnectionCredentials.None,
                clock,
                Redactor(),
                initialLocation = initialLocation,
                initialDialect = Oc2Dialect.Stable,
            )

        private fun engine(dispatcher: CoroutineDispatcher?): MockEngine =
            MockEngine(
                MockEngineConfig().apply {
                    this.dispatcher = dispatcher
                    addHandler { request -> handle(request) }
                }
            )

        private suspend fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
            val path = request.url.encodedPath
            return when (request.method) {
                HttpMethod.Get -> handleGet(request, path)
                HttpMethod.Post -> handlePost(request, path)
                else -> error("Unexpected request ${request.method} $path")
            }
        }

        private suspend fun MockRequestHandleScope.handleGet(
            request: HttpRequestData,
            path: String,
        ): HttpResponseData =
            when {
                path == "/api/provider" -> respond(providersJson, HttpStatusCode.OK)
                path == "/api/model" -> handleModelsGet(request)
                path == "/api/agent" -> respond("""{"data":[]}""", HttpStatusCode.OK)
                path.startsWith("/api/session/") ->
                    respond(sessionPayload(path.removePrefix("/api/session/")), HttpStatusCode.OK)
                else -> error("Unexpected GET $path")
            }

        private suspend fun MockRequestHandleScope.handleModelsGet(
            request: HttpRequestData
        ): HttpResponseData {
            modelRequests += 1
            onModelRequest?.invoke(modelRequests)
            val fail = failModelsStatus
            if (fail != null) return respond("""{"error":"catalog failed"}""", fail)
            val dir = request.url.parameters["location[directory]"]
            val channel = onModelChannel?.invoke(modelRequests, dir)
            return if (channel != null) respond(channel, HttpStatusCode.OK)
            else respond(modelsJson, HttpStatusCode.OK)
        }

        private fun MockRequestHandleScope.handlePost(
            request: HttpRequestData,
            path: String,
        ): HttpResponseData =
            when {
                path == "/api/session" -> respond("""{"data":{"id":"created"}}""", HttpStatusCode.OK)
                path.endsWith("/model") -> {
                    val sid = path.removePrefix("/api/session/").removeSuffix("/model")
                    val text = (request.body as TextContent).text
                    postedBodies += text
                    latchModel(sid, text)
                    respond("", HttpStatusCode.NoContent)
                }
                path.endsWith("/agent") -> {
                    val sid = path.removePrefix("/api/session/").removeSuffix("/agent")
                    val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    latchedAgents[sid] = body.getValue("agent").jsonPrimitive.content
                    respond("", HttpStatusCode.NoContent)
                }
                else -> error("Unexpected POST $path")
            }

        private fun latchModel(sid: String, rawBody: String) {
            val modelObj = Json.parseToJsonElement(rawBody).jsonObject.getValue("model").jsonObject
            val id = modelObj.getValue("id").jsonPrimitive.content
            val provider = modelObj.getValue("providerID").jsonPrimitive.content
            val variant = (modelObj["variant"] as? JsonPrimitive)?.content ?: "default"
            latchedModels[sid] =
                """{"id":"$provider/$id","providerID":"$provider","variant":"$variant"}"""
        }

        private fun sessionPayload(sid: String): String {
            val fields = buildList {
                add(""""id":"$sid"""")
                latchedModels[sid]?.let { add(""""model":$it""") }
                latchedAgents[sid]?.let { add(""""agent":"$it"""") }
            }
            return """{"data":{${fields.joinToString(",")}}}"""
        }
    }

    private fun selfPrefixedRows(): List<String> =
        listOf(
            rowJson(
                WireRow(
                    id = "openrouter/openrouter/auto",
                    provider = "openrouter",
                    modelId = "openrouter/auto",
                    name = "OpenRouter Auto",
                    variants = listOf("high"),
                )
            ),
            rowJson(
                WireRow(
                    id = "openrouter/auto",
                    provider = "openrouter",
                    modelId = "auto",
                    name = "Auto Alias",
                )
            ),
            rowJson(
                WireRow(
                    id = "acme/acme/router",
                    provider = "acme",
                    modelId = "acme/router",
                    name = "Acme Router",
                    variants = listOf("fast"),
                )
            ),
        )

    private fun nestedAndAliasRows(): List<String> =
        listOf(
            rowJson(
                WireRow(
                    id = "low",
                    provider = "openrouter",
                    modelId = "moonshotai/kimi-k2:floor",
                    name = "Kimi Floor",
                    variants = listOf("high", "medium"),
                )
            ),
            rowJson(
                WireRow(
                    id = "openrouter/org/sub/name",
                    provider = "openrouter",
                    modelId = "org/sub/name",
                    name = "Deep Nested",
                    variants = listOf("low"),
                )
            ),
            rowJson(
                WireRow(
                    id = "openrouter/openrouter/sub/deep",
                    provider = "openrouter",
                    modelId = "openrouter/sub/deep",
                    name = "Self Nested",
                )
            ),
            rowJson(
                WireRow(
                    id = "claude-fable-5-2-fast",
                    provider = "anthropic",
                    modelId = "claude-fable-5-2",
                    name = "Claude Fable Fast",
                    variants = listOf("high"),
                )
            ),
            rowJson(WireRow(id = "openai/gpt-5", provider = "openai", modelId = "gpt-5", name = "GPT-5")),
        )

    private suspend fun assertSelectAndReadback(
        gateway: Oc2Gateway,
        sessionId: SessionId,
        ref: ModelRef,
        sentVariant: String,
        expectedVariant: String,
    ) {
        assertIs<Outcome.Ok<Unit>>(gateway.setSessionModel(sessionId, ref, sentVariant))
        val read = assertIs<Outcome.Ok<Session>>(gateway.session(sessionId)).value
        assertEquals(SessionSelection(ref, expectedVariant, null, true, true), read.selection)
    }

    @Test
    fun `B-ROUTE-05-01 canonical self-prefixed openrouter auto survives catalog POST and readback`() =
        runTest {
            val rows = selfPrefixedRows()
            val server =
                SyntheticOc2Server(
                    providersJson =
                        """{"data":[{"id":"openrouter","name":"OpenRouter"},{"id":"acme","name":"Acme"}]}""",
                    modelsJson = """{"data":[${rows.joinToString(",")}]}""",
                )
            val g = server.gateway(clock)
            try {
                val catalog = assertIs<Outcome.Ok<CatalogSnapshot>>(g.catalog()).value
                val byKey = catalog.models.associateBy { it.providerId to it.id }
                val autoSelf = byKey.getValue("openrouter" to "openrouter/auto")
                val autoAlias = byKey.getValue("openrouter" to "auto")
                val acmeSelf = byKey.getValue("acme" to "acme/router")
                assertEquals("openrouter/auto", autoSelf.upstreamModelId)
                assertEquals("auto", autoAlias.upstreamModelId)
                assertEquals("acme/router", acmeSelf.upstreamModelId)
                assertEquals(
                    "openrouter/auto",
                    Oc2ModelInfo.fromJson(Json.parseToJsonElement(rows[0]) as JsonObject)!!.ref().id,
                )

                val autoRef = ModelRef(autoSelf.providerId, autoSelf.id)
                assertSelectAndReadback(g, SessionId("s1"), autoRef, "", "")
                assertIs<Outcome.Ok<Unit>>(g.setSessionModel(SessionId("s1"), autoRef, "default"))
                assertSelectAndReadback(g, SessionId("s1"), autoRef, "high", "high")
                assertSelectAndReadback(g, SessionId("s2"), ModelRef(autoAlias.providerId, autoAlias.id), "", "")
                assertSelectAndReadback(g, SessionId("s3"), ModelRef(acmeSelf.providerId, acmeSelf.id), "fast", "fast")

                val created =
                    assertIs<Outcome.Ok<Session>>(
                        g.createSelectedSession(SessionSelection(autoRef, "high", "build", true, true))
                    ).value
                assertEquals(SessionSelection(autoRef, "high", "build", true, true), created.selection)

                assertEquals(
                    listOf(
                        """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"openrouter/auto","providerID":"openrouter","variant":"high"}}""",
                        """{"model":{"id":"auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"acme/router","providerID":"acme","variant":"fast"}}""",
                        """{"model":{"id":"openrouter/auto","providerID":"openrouter","variant":"high"}}""",
                    ),
                    server.postedBodies,
                )
            } finally {
                g.close()
            }
        }

    @Test
    fun `B-ROUTE-05-02 aliases nested IDs variants and non-OpenRouter models stay exact on wire`() =
        runTest {
            val server =
                SyntheticOc2Server(
                    providersJson =
                        """{"data":[{"id":"openrouter","name":"OpenRouter"},""" +
                            """{"id":"anthropic","name":"Anthropic"},{"id":"openai","name":"OpenAI"}]}""",
                    modelsJson = """{"data":[${nestedAndAliasRows().joinToString(",")}]}""",
                )
            val g = server.gateway(clock)
            try {
                val catalog = assertIs<Outcome.Ok<CatalogSnapshot>>(g.catalog()).value
                val byKey = catalog.models.associateBy { it.providerId to it.id }
                assertEquals("moonshotai/kimi-k2:floor", byKey.getValue("openrouter" to "low").upstreamModelId)
                assertEquals("org/sub/name", byKey.getValue("openrouter" to "org/sub/name").upstreamModelId)
                assertEquals(
                    "openrouter/sub/deep",
                    byKey.getValue("openrouter" to "openrouter/sub/deep").upstreamModelId,
                )

                val cases =
                    listOf(
                        Triple(ModelRef("openrouter", "low"), "medium", "medium"),
                        Triple(ModelRef("openrouter", "org/sub/name"), "low", "low"),
                        Triple(ModelRef("openrouter", "openrouter/sub/deep"), "default", ""),
                        Triple(ModelRef("anthropic", "claude-fable-5-2-fast"), "high", "high"),
                        Triple(ModelRef("openai", "gpt-5"), "", ""),
                    )
                for ((idx, item) in cases.withIndex()) {
                    assertSelectAndReadback(g, SessionId("s$idx"), item.first, item.second, item.third)
                }

                assertEquals(
                    listOf(
                        """{"model":{"id":"low","providerID":"openrouter","variant":"medium"}}""",
                        """{"model":{"id":"org/sub/name","providerID":"openrouter","variant":"low"}}""",
                        """{"model":{"id":"openrouter/sub/deep","providerID":"openrouter"}}""",
                        """{"model":{"id":"claude-fable-5-2-fast","providerID":"anthropic","variant":"high"}}""",
                        """{"model":{"id":"gpt-5","providerID":"openai"}}""",
                    ),
                    server.postedBodies,
                )
            } finally {
                g.close()
            }
        }

    @Test
    fun `B-ROUTE-05-03 legacy prefixed inputs strip once and disabled exact IDs never convert`() =
        runTest {
            assertColdLegacyStripping()
            assertPeeledCatalogLegacyStripping()
            assertDisabledExactNotConverted()
        }

    private suspend fun assertColdLegacyStripping() {
        val server = SyntheticOc2Server("""{"data":[]}""", """{"data":[]}""")
        val cold = server.gateway(clock)
        try {
            assertIs<Outcome.Ok<Unit>>(
                cold.setSessionModel(
                    SessionId("c1"),
                    ModelRef("openrouter", "openrouter/moonshotai/kimi-k2"),
                    "medium",
                )
            )
            assertIs<Outcome.Ok<Unit>>(
                cold.setSessionModel(SessionId("c2"), ModelRef("openrouter", "openrouter/low"), "high")
            )
            assertIs<Outcome.Ok<Unit>>(
                cold.setSessionModel(SessionId("c3"), ModelRef("openai", "openai/gpt-5"), "")
            )
            assertEquals(
                listOf(
                    """{"model":{"id":"moonshotai/kimi-k2","providerID":"openrouter","variant":"medium"}}""",
                    """{"model":{"id":"low","providerID":"openrouter","variant":"high"}}""",
                    """{"model":{"id":"gpt-5","providerID":"openai"}}""",
                ),
                server.postedBodies,
            )
        } finally {
            cold.close()
        }
    }

    private suspend fun assertPeeledCatalogLegacyStripping() {
        val rows =
            listOf(
                rowJson(WireRow("low", "openrouter", modelId = "moonshotai/kimi-k2:floor")),
                rowJson(WireRow("openrouter/moonshotai/kimi-k2", "openrouter", modelId = "moonshotai/kimi-k2")),
                rowJson(WireRow("openrouter/auto", "openrouter", modelId = "openrouter/auto")),
                rowJson(WireRow("openai/gpt-5", "openai", modelId = "gpt-5")),
            )
        val server =
            SyntheticOc2Server(
                providersJson =
                    """{"data":[{"id":"openrouter","name":"OpenRouter"},{"id":"openai","name":"OpenAI"}]}""",
                modelsJson = """{"data":[${rows.joinToString(",")}]}""",
            )
        val g = server.gateway(clock)
        try {
            assertIs<Outcome.Ok<CatalogSnapshot>>(g.catalog())
            assertIs<Outcome.Ok<Unit>>(g.setSessionModel(SessionId("p1"), ModelRef("openrouter", "openrouter/low"), ""))
            assertIs<Outcome.Ok<Unit>>(
                g.setSessionModel(SessionId("p2"), ModelRef("openrouter", "openrouter/moonshotai/kimi-k2"), "high")
            )
            // Only peeled "auto" is listed; upstream modelID "openrouter/auto" must never override canonical id.
            assertIs<Outcome.Ok<Unit>>(g.setSessionModel(SessionId("p3"), selfAutoRef, ""))
            assertIs<Outcome.Ok<Unit>>(g.setSessionModel(SessionId("p4"), ModelRef("openai", "openai/gpt-5"), ""))
            assertEquals(
                listOf(
                    """{"model":{"id":"low","providerID":"openrouter"}}""",
                    """{"model":{"id":"moonshotai/kimi-k2","providerID":"openrouter","variant":"high"}}""",
                    """{"model":{"id":"auto","providerID":"openrouter"}}""",
                    """{"model":{"id":"gpt-5","providerID":"openai"}}""",
                ),
                server.postedBodies,
            )
        } finally {
            g.close()
        }
    }

    private suspend fun assertDisabledExactNotConverted() {
        val rows =
            listOf(
                rowJson(
                    WireRow(
                        "openrouter/openrouter/auto",
                        "openrouter",
                        modelId = "openrouter/auto",
                        enabled = false,
                    )
                ),
                rowJson(WireRow("openrouter/auto", "openrouter", modelId = "auto", enabled = true)),
            )
        val server = SyntheticOc2Server(openRouterProviders, """{"data":[${rows.joinToString(",")}]}""")
        val g = server.gateway(clock)
        try {
            val catalog = assertIs<Outcome.Ok<CatalogSnapshot>>(g.catalog()).value
            assertFalse(catalog.models.single { it.id == "openrouter/auto" }.enabled)
            assertTrue(catalog.models.single { it.id == "auto" }.enabled)
            // Disabled exact canonical ID stays "openrouter/auto", never converted into enabled "auto".
            assertIs<Outcome.Ok<Unit>>(g.setSessionModel(SessionId("d1"), selfAutoRef, ""))
            // Legacy double-prefixed raw wire ID strips once to canonical "openrouter/auto".
            assertIs<Outcome.Ok<Unit>>(
                g.setSessionModel(SessionId("d2"), ModelRef("openrouter", "openrouter/openrouter/auto"), "")
            )
            assertEquals(
                listOf(
                    """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                    """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                ),
                server.postedBodies,
            )
        } finally {
            g.close()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `B-ROUTE-05-04 catalog evidence is scoped per gateway and invalidated on lifecycle changes`() =
        runTest {
            assertGatewayIsolation()
            assertRefreshAndFailureInvalidation()
            assertOutOfOrderCompletionDiscarded()
            assertLocationChangeInvalidation()
            assertReconnectInvalidation()
            assertCloseInvalidation()
        }

    private suspend fun assertGatewayIsolation() {
        val serverA = SyntheticOc2Server(openRouterProviders, selfPrefixedCatalog)
        val serverB = SyntheticOc2Server(openRouterProviders, peeledOnlyCatalog)
        val gwA = serverA.gateway(clock)
        val gwB = serverB.gateway(clock)
        try {
            assertIs<Outcome.Ok<CatalogSnapshot>>(gwA.catalog())
            assertIs<Outcome.Ok<Unit>>(gwA.setSessionModel(SessionId("s1"), selfAutoRef, ""))
            assertIs<Outcome.Ok<Unit>>(gwB.setSessionModel(SessionId("s1"), selfAutoRef, ""))
            assertEquals(
                listOf("""{"model":{"id":"openrouter/auto","providerID":"openrouter"}}"""),
                serverA.postedBodies,
            )
            assertEquals(
                listOf("""{"model":{"id":"auto","providerID":"openrouter"}}"""),
                serverB.postedBodies,
            )
        } finally {
            gwA.close()
            gwB.close()
        }
    }

    private suspend fun assertRefreshAndFailureInvalidation() {
        val server = SyntheticOc2Server(openRouterProviders, selfPrefixedCatalog)
        val gw = server.gateway(clock)
        try {
            assertIs<Outcome.Ok<CatalogSnapshot>>(gw.catalog())
            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))

            server.modelsJson = peeledOnlyCatalog
            assertIs<Outcome.Ok<CatalogSnapshot>>(gw.catalog())
            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))

            server.modelsJson = selfPrefixedCatalog
            assertIs<Outcome.Ok<CatalogSnapshot>>(gw.catalog())
            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))

            server.failModelsStatus = HttpStatusCode.InternalServerError
            assertIs<Outcome.Failed>(gw.catalog())
            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))

            assertEquals(
                listOf(
                    """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                    """{"model":{"id":"auto","providerID":"openrouter"}}""",
                    """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                    """{"model":{"id":"auto","providerID":"openrouter"}}""",
                ),
                server.postedBodies,
            )
        } finally {
            gw.close()
        }
    }

    private suspend fun TestScope.assertOutOfOrderCompletionDiscarded() {
        val slowStarted = CompletableDeferred<Unit>()
        val slowChannel = ByteChannel(autoFlush = true)
        val server =
            SyntheticOc2Server(
                openRouterProviders,
                peeledOnlyCatalog,
                onModelChannel = { count, _ ->
                    if (count == 1) {
                        slowStarted.complete(Unit)
                        slowChannel
                    } else {
                        null
                    }
                },
            )
        val gw = server.gateway(clock)
        try {
            val slow = async { gw.catalog() }
            slowStarted.await()
            assertIs<Outcome.Ok<CatalogSnapshot>>(gw.catalog())
            slowChannel.writeFully(selfPrefixedCatalog.encodeToByteArray())
            slowChannel.flushAndClose()
            assertIs<Outcome.Ok<CatalogSnapshot>>(slow.await())
            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))
            assertEquals(
                listOf("""{"model":{"id":"auto","providerID":"openrouter"}}"""),
                server.postedBodies,
            )
        } finally {
            slowChannel.flushAndClose()
            gw.close()
        }
    }

    private suspend fun TestScope.assertLocationChangeInvalidation() {
        val locStarted = CompletableDeferred<Unit>()
        val locChannel = ByteChannel(autoFlush = true)
        val server =
            SyntheticOc2Server(
                openRouterProviders,
                selfPrefixedCatalog,
                onModelChannel = { count, _ ->
                    if (count == 2) {
                        locStarted.complete(Unit)
                        locChannel
                    } else {
                        null
                    }
                },
            )
        val gw = server.gateway(clock, ServerLocation(directory = "/proj-a"))
        try {
            assertIs<Outcome.Ok<CatalogSnapshot>>(gw.catalog())
            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))

            gw.setLocation(ServerLocation(directory = "/proj-b"))
            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))

            val staleLoc = async { gw.catalog() }
            locStarted.await()
            gw.setLocation(ServerLocation(directory = "/proj-c"))
            locChannel.writeFully(selfPrefixedCatalog.encodeToByteArray())
            locChannel.flushAndClose()
            assertIs<Outcome.Ok<CatalogSnapshot>>(staleLoc.await())
            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))

            assertEquals(2, server.modelRequests)
            assertEquals(
                listOf(
                    """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                    """{"model":{"id":"auto","providerID":"openrouter"}}""",
                    """{"model":{"id":"auto","providerID":"openrouter"}}""",
                ),
                server.postedBodies,
            )
        } finally {
            locChannel.flushAndClose()
            gw.close()
        }
    }

    private fun TestScope.sseSpec(): GatewaySpec =
        GatewaySpec(
            profile =
                ServerProfile(
                    ProfileId("p1"),
                    "Test",
                    BackendKind.OpenCode2,
                    ServerOrigin("https", "example.test", 443),
                    ProfileTrust(null, null),
                    managedOnPhone = false,
                    username = "opencode",
                ),
            credentials = ConnectionCredentials.None,
            scope = ConnectionCoroutineScope(backgroundScope.coroutineContext),
            visibility = MutableStateFlow(Visibility.Foreground),
        )

    /**
     * The fixture's event stream (ROUTE-09). The first [INTENDED_STREAMS] attempts are the intended connections: each
     * read holds until the test releases it. Any later attempt is unexpected: it is recorded with the virtual time it
     * began and held open, so the test can name the extra reconnect instead of churning through new ones.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private class StreamProbe(private val scheduler: TestCoroutineScheduler) {
        val opened = List(INTENDED_STREAMS) { CompletableDeferred<Unit>() }
        val hold = List(INTENDED_STREAMS) { CompletableDeferred<Unit>() }
        private val stray = CompletableDeferred<Unit>()
        val attemptsAtMs = mutableListOf<Long>()

        val connector = SseConnector { _, session ->
            val idx = attemptsAtMs.size
            attemptsAtMs += scheduler.currentTime
            session(
                object : SseBody {
                    override suspend fun read(buffer: ByteArray): Int {
                        opened.getOrNull(idx)?.complete(Unit)
                        (hold.getOrNull(idx) ?: stray).await()
                        return -1
                    }
                }
            )
            SseConnectResult.Ended
        }

        fun release() {
            hold.forEach { it.complete(Unit) }
            stray.complete(Unit)
        }
    }

    /**
     * The worst case of the nightly race (ROUTE-09): a mock answer made on a real thread can arrive after runTest has
     * skipped virtual time to the stream's next timer (the 45 s stall), so the stream reconnects mid-refresh. A handler
     * running off the test scheduler answers only once that reconnect has happened; on the test scheduler it answers
     * at once, because the scheduler then runs every ready request step before any later timer.
     */
    private suspend fun answerLateOffScheduler(gw: Oc2Gateway, connectsBefore: Int) {
        if (currentCoroutineContext()[ContinuationInterceptor] is TestDispatcher) return
        gw.events.connects.first { it > connectsBefore }
    }

    private fun assertNoUnexpectedReconnect(
        probe: StreamProbe,
        revisionBefore: Long,
        revisionAfter: Long,
        bodies: List<String>,
    ) {
        val evidence =
            "stream attempts began at virtual ms ${probe.attemptsAtMs} (stall limit 45000, first backoff 1000); " +
                "scope revision $revisionBefore -> $revisionAfter; fifth body ${bodies.getOrNull(4)}"
        assertEquals(INTENDED_STREAMS, probe.attemptsAtMs.size, "unexpected stream reconnect: $evidence")
        assertEquals(revisionBefore, revisionAfter, "scope revision moved during the refresh: $evidence")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun TestScope.assertReconnectInvalidation() {
        // One scheduler for mock HTTP and the stream: the stall timer can only fire when the test moves time.
        val scheduled = StandardTestDispatcher(testScheduler)
        val server = SyntheticOc2Server(openRouterProviders, selfPrefixedCatalog)
        val gw = server.gateway(clock, dispatcher = scheduled)
        val probe = StreamProbe(testScheduler)
        try {
            val rev0 = gw.scopeRevision
            assertIs<Outcome.Ok<CatalogSnapshot>>(gw.catalog())
            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))

            gw.start(
                sseSpec(),
                TestDispatchers(scheduled),
                streamConnector = probe.connector,
            )
            runCurrent()
            probe.opened[0].await()
            runCurrent()
            assertEquals(StreamStatus.Connected, gw.events.status.value)
            val rev1 = gw.scopeRevision
            assertEquals(rev0 + 1, rev1, "first connect: attempts at ${probe.attemptsAtMs}")

            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))
            assertIs<Outcome.Ok<CatalogSnapshot>>(gw.catalog())
            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))

            probe.hold[0].complete(Unit)
            runCurrent()
            advanceTimeBy(2_000)
            runCurrent()
            probe.opened[1].await()
            runCurrent()
            assertEquals(StreamStatus.Connected, gw.events.status.value)
            val rev2 = gw.scopeRevision
            assertEquals(rev1 + 1, rev2, "reconnect: attempts at ${probe.attemptsAtMs}")

            val connected = gw.events.connects.value
            server.onModelRequest = { count -> if (count == 3) answerLateOffScheduler(gw, connected) }
            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))
            assertIs<Outcome.Ok<CatalogSnapshot>>(gw.catalog())
            assertIs<Outcome.Ok<Unit>>(gw.setSessionModel(SessionId("s1"), selfAutoRef, ""))
            assertNoUnexpectedReconnect(probe, rev2, gw.scopeRevision, server.postedBodies)
            assertEquals(
                listOf(
                    """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                    """{"model":{"id":"auto","providerID":"openrouter"}}""",
                    """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                    """{"model":{"id":"auto","providerID":"openrouter"}}""",
                    """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                ),
                server.postedBodies,
            )
        } finally {
            probe.release()
            gw.close()
        }
    }

    private fun assertStoreCloseInvalidation() {
        val store = CatalogModelEvidenceStore()
        val loc = ServerLocation(directory = "/proj-close")
        val autoModel =
            Oc2SessionSelection.catalogModel(
                Oc2ModelInfo.fromJson(Json.parseToJsonElement(selfAutoRow) as JsonObject)!!
            )
        val seq = store.beginLoad(1L, loc)
        store.publish(seq, listOf(autoModel), 1L, loc, closed = false)
        assertTrue(store.current(1L, loc, closed = false)?.containsExact(selfAutoRef) == true)
        assertEquals(null, store.current(1L, loc, closed = true))
        val inflightSeq = store.beginLoad(1L, loc)
        store.invalidate()
        store.publish(inflightSeq, listOf(autoModel), 1L, loc, closed = false)
        assertEquals(null, store.current(1L, loc, closed = false))
        store.publish(store.beginLoad(1L, loc), listOf(autoModel), 1L, loc, closed = true)
        assertEquals(null, store.current(1L, loc, closed = false))
    }

    private suspend fun TestScope.assertCloseInvalidation() {
        assertStoreCloseInvalidation()
        val closeStarted = CompletableDeferred<Unit>()
        val closeChannel = ByteChannel(autoFlush = true)
        val server =
            SyntheticOc2Server(
                openRouterProviders,
                selfPrefixedCatalog,
                onModelChannel = { _, _ ->
                    closeStarted.complete(Unit)
                    closeChannel
                },
            )
        val gw = server.gateway(clock)
        val inflight = async {
            try {
                gw.catalog()
            } catch (_: CancellationException) {
                null
            }
        }
        closeStarted.await()
        gw.close()
        if (!closeChannel.isClosedForWrite) {
            closeChannel.writeFully(selfPrefixedCatalog.encodeToByteArray())
            closeChannel.flushAndClose()
        }
        inflight.await()
        val afterClose =
            try {
                gw.setSessionModel(SessionId("s1"), selfAutoRef, "")
            } catch (_: CancellationException) {
                null
            }
        assertTrue(afterClose == null || afterClose is Outcome.Failed)
        assertTrue(server.postedBodies.isEmpty())
    }
}

/** ROUTE-09: the reconnect fixture dials exactly these stream connections; a third one is an unexpected reconnect. */
private const val INTENDED_STREAMS = 2
