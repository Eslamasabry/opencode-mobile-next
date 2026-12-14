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
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeFully
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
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
        val postedBodies = mutableListOf<String>()
        var modelRequests = 0
        private val latchedModels = mutableMapOf<String, String>()
        private val latchedAgents = mutableMapOf<String, String>()

        fun gateway(
            clock: Clock,
            initialLocation: ServerLocation = ServerLocation.Default,
        ): Oc2Gateway =
            Oc2Gateway(
                NetClient(
                    HttpClient(
                        MockEngine { request ->
                            val path = request.url.encodedPath
                            val method = request.method
                            when {
                                method == HttpMethod.Get && path == "/api/provider" ->
                                    respond(providersJson, HttpStatusCode.OK)
                                method == HttpMethod.Get && path == "/api/model" -> {
                                    modelRequests += 1
                                    val fail = failModelsStatus
                                    if (fail != null) {
                                        respond("""{"error":"catalog failed"}""", fail)
                                    } else {
                                        val dir = request.url.parameters["location[directory]"]
                                        val channel = onModelChannel?.invoke(modelRequests, dir)
                                        if (channel != null) {
                                            respond(channel, HttpStatusCode.OK)
                                        } else {
                                            respond(modelsJson, HttpStatusCode.OK)
                                        }
                                    }
                                }
                                method == HttpMethod.Get && path == "/api/agent" ->
                                    respond("""{"data":[]}""", HttpStatusCode.OK)
                                method == HttpMethod.Post && path == "/api/session" ->
                                    respond("""{"data":{"id":"created"}}""", HttpStatusCode.OK)
                                method == HttpMethod.Post && path.endsWith("/model") -> {
                                    val sid = path.removePrefix("/api/session/").removeSuffix("/model")
                                    val text = (request.body as TextContent).text
                                    postedBodies += text
                                    latchModel(sid, text)
                                    respond("", HttpStatusCode.NoContent)
                                }
                                method == HttpMethod.Post && path.endsWith("/agent") -> {
                                    val sid = path.removePrefix("/api/session/").removeSuffix("/agent")
                                    val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                                    latchedAgents[sid] = body.getValue("agent").jsonPrimitive.content
                                    respond("", HttpStatusCode.NoContent)
                                }
                                method == HttpMethod.Get && path.startsWith("/api/session/") -> {
                                    val sid = path.removePrefix("/api/session/")
                                    respond(sessionPayload(sid), HttpStatusCode.OK)
                                }
                                else -> error("Unexpected request $method $path")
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
                initialLocation = initialLocation,
                initialDialect = Oc2Dialect.Stable,
            )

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

    @Test
    fun `B-ROUTE-05-01 canonical self-prefixed openrouter auto survives catalog POST and readback`() =
        runTest {
            val rows =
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
                assertIs<Outcome.Ok<Unit>>(g.setSessionModel(SessionId("s1"), autoRef, ""))
                val readPlain = assertIs<Outcome.Ok<Session>>(g.session(SessionId("s1"))).value
                assertEquals(SessionSelection(autoRef, "", null, true, true), readPlain.selection)

                assertIs<Outcome.Ok<Unit>>(g.setSessionModel(SessionId("s1"), autoRef, "default"))
                assertIs<Outcome.Ok<Unit>>(g.setSessionModel(SessionId("s1"), autoRef, "high"))
                val readHigh = assertIs<Outcome.Ok<Session>>(g.session(SessionId("s1"))).value
                assertEquals(SessionSelection(autoRef, "high", null, true, true), readHigh.selection)

                val aliasRef = ModelRef(autoAlias.providerId, autoAlias.id)
                assertIs<Outcome.Ok<Unit>>(g.setSessionModel(SessionId("s2"), aliasRef, ""))
                val readAlias = assertIs<Outcome.Ok<Session>>(g.session(SessionId("s2"))).value
                assertEquals(SessionSelection(aliasRef, "", null, true, true), readAlias.selection)

                val acmeRef = ModelRef(acmeSelf.providerId, acmeSelf.id)
                assertIs<Outcome.Ok<Unit>>(g.setSessionModel(SessionId("s3"), acmeRef, "fast"))
                val readAcme = assertIs<Outcome.Ok<Session>>(g.session(SessionId("s3"))).value
                assertEquals(SessionSelection(acmeRef, "fast", null, true, true), readAcme.selection)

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
            val rows =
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
                    rowJson(
                        WireRow(
                            id = "openai/gpt-5",
                            provider = "openai",
                            modelId = "gpt-5",
                            name = "GPT-5",
                        )
                    ),
                )
            val server =
                SyntheticOc2Server(
                    providersJson =
                        """{"data":[{"id":"openrouter","name":"OpenRouter"},""" +
                            """{"id":"anthropic","name":"Anthropic"},{"id":"openai","name":"OpenAI"}]}""",
                    modelsJson = """{"data":[${rows.joinToString(",")}]}""",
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
                    val (ref, sentVariant, readVariant) = item
                    val sid = SessionId("s$idx")
                    assertIs<Outcome.Ok<Unit>>(g.setSessionModel(sid, ref, sentVariant))
                    val read = assertIs<Outcome.Ok<Session>>(g.session(sid)).value
                    assertEquals(SessionSelection(ref, readVariant, null, true, true), read.selection)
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
            val coldServer =
                SyntheticOc2Server(
                    providersJson = """{"data":[]}""",
                    modelsJson = """{"data":[]}""",
                )
            val cold = coldServer.gateway(clock)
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
                    coldServer.postedBodies,
                )
            } finally {
                cold.close()
            }

            val peeledOnlyRows =
                listOf(
                    rowJson(WireRow("low", "openrouter", modelId = "moonshotai/kimi-k2:floor")),
                    rowJson(WireRow("openrouter/moonshotai/kimi-k2", "openrouter", modelId = "moonshotai/kimi-k2")),
                    rowJson(WireRow("openrouter/auto", "openrouter", modelId = "openrouter/auto")),
                    rowJson(WireRow("openai/gpt-5", "openai", modelId = "gpt-5")),
                )
            val peeledServer =
                SyntheticOc2Server(
                    providersJson =
                        """{"data":[{"id":"openrouter","name":"OpenRouter"},""" +
                            """{"id":"openai","name":"OpenAI"}]}""",
                    modelsJson = """{"data":[${peeledOnlyRows.joinToString(",")}]}""",
                )
            val peeled = peeledServer.gateway(clock)
            try {
                assertIs<Outcome.Ok<CatalogSnapshot>>(peeled.catalog())
                assertIs<Outcome.Ok<Unit>>(
                    peeled.setSessionModel(SessionId("p1"), ModelRef("openrouter", "openrouter/low"), "")
                )
                assertIs<Outcome.Ok<Unit>>(
                    peeled.setSessionModel(
                        SessionId("p2"),
                        ModelRef("openrouter", "openrouter/moonshotai/kimi-k2"),
                        "high",
                    )
                )
                // Only peeled "auto" is listed; upstream modelID "openrouter/auto" must never override canonical id.
                assertIs<Outcome.Ok<Unit>>(
                    peeled.setSessionModel(SessionId("p3"), ModelRef("openrouter", "openrouter/auto"), "")
                )
                assertIs<Outcome.Ok<Unit>>(
                    peeled.setSessionModel(SessionId("p4"), ModelRef("openai", "openai/gpt-5"), "")
                )
                assertEquals(
                    listOf(
                        """{"model":{"id":"low","providerID":"openrouter"}}""",
                        """{"model":{"id":"moonshotai/kimi-k2","providerID":"openrouter","variant":"high"}}""",
                        """{"model":{"id":"auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"gpt-5","providerID":"openai"}}""",
                    ),
                    peeledServer.postedBodies,
                )
            } finally {
                peeled.close()
            }

            val disabledExactRows =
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
            val disabledServer =
                SyntheticOc2Server(
                    providersJson = """{"data":[{"id":"openrouter","name":"OpenRouter"}]}""",
                    modelsJson = """{"data":[${disabledExactRows.joinToString(",")}]}""",
                )
            val disabledGateway = disabledServer.gateway(clock)
            try {
                val catalog = assertIs<Outcome.Ok<CatalogSnapshot>>(disabledGateway.catalog()).value
                assertFalse(catalog.models.single { it.id == "openrouter/auto" }.enabled)
                assertTrue(catalog.models.single { it.id == "auto" }.enabled)
                // Disabled exact canonical ID must stay "openrouter/auto", never converted into enabled "auto".
                assertIs<Outcome.Ok<Unit>>(
                    disabledGateway.setSessionModel(SessionId("d1"), ModelRef("openrouter", "openrouter/auto"), "")
                )
                // Legacy double-prefixed raw wire ID strips once to canonical "openrouter/auto".
                assertIs<Outcome.Ok<Unit>>(
                    disabledGateway.setSessionModel(
                        SessionId("d2"),
                        ModelRef("openrouter", "openrouter/openrouter/auto"),
                        "",
                    )
                )
                assertEquals(
                    listOf(
                        """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                    ),
                    disabledServer.postedBodies,
                )
            } finally {
                disabledGateway.close()
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `B-ROUTE-05-04 catalog evidence is scoped per gateway and invalidated on lifecycle changes`() =
        runTest {
            val selfAutoRow =
                rowJson(WireRow("openrouter/openrouter/auto", "openrouter", modelId = "openrouter/auto"))
            val selfPrefixedCatalog = """{"data":[$selfAutoRow]}"""
            val peeledOnlyCatalog =
                """{"data":[${rowJson(WireRow("openrouter/auto", "openrouter", modelId = "auto"))}]}"""
            val providers = """{"data":[{"id":"openrouter","name":"OpenRouter"}]}"""
            val selfRef = ModelRef("openrouter", "openrouter/auto")

            // 1. Per-gateway isolation: evidence never leaks globally across gateway instances.
            val serverA = SyntheticOc2Server(providers, selfPrefixedCatalog)
            val serverB = SyntheticOc2Server(providers, peeledOnlyCatalog)
            val gwA = serverA.gateway(clock)
            val gwB = serverB.gateway(clock)
            try {
                assertIs<Outcome.Ok<CatalogSnapshot>>(gwA.catalog())
                assertIs<Outcome.Ok<Unit>>(gwA.setSessionModel(SessionId("s1"), selfRef, ""))
                assertIs<Outcome.Ok<Unit>>(gwB.setSessionModel(SessionId("s1"), selfRef, ""))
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

            // 2. Refresh replacement and failed refresh invalidation.
            val refreshServer = SyntheticOc2Server(providers, selfPrefixedCatalog)
            val refreshGw = refreshServer.gateway(clock)
            try {
                assertIs<Outcome.Ok<CatalogSnapshot>>(refreshGw.catalog())
                assertIs<Outcome.Ok<Unit>>(refreshGw.setSessionModel(SessionId("s1"), selfRef, ""))

                refreshServer.modelsJson = peeledOnlyCatalog
                assertIs<Outcome.Ok<CatalogSnapshot>>(refreshGw.catalog())
                assertIs<Outcome.Ok<Unit>>(refreshGw.setSessionModel(SessionId("s1"), selfRef, ""))

                refreshServer.modelsJson = selfPrefixedCatalog
                assertIs<Outcome.Ok<CatalogSnapshot>>(refreshGw.catalog())
                assertIs<Outcome.Ok<Unit>>(refreshGw.setSessionModel(SessionId("s1"), selfRef, ""))

                refreshServer.failModelsStatus = HttpStatusCode.InternalServerError
                assertIs<Outcome.Failed>(refreshGw.catalog())
                assertIs<Outcome.Ok<Unit>>(refreshGw.setSessionModel(SessionId("s1"), selfRef, ""))

                assertEquals(
                    listOf(
                        """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"auto","providerID":"openrouter"}}""",
                    ),
                    refreshServer.postedBodies,
                )
            } finally {
                refreshGw.close()
            }

            // 3. Out-of-order stale catalog completion must not overwrite newer refresh.
            val slowStarted = CompletableDeferred<Unit>()
            val slowChannel = ByteChannel(autoFlush = true)
            val raceServer =
                SyntheticOc2Server(
                    providers,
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
            val raceGw = raceServer.gateway(clock)
            try {
                val slow = async { raceGw.catalog() }
                slowStarted.await()
                assertIs<Outcome.Ok<CatalogSnapshot>>(raceGw.catalog())
                slowChannel.writeFully(selfPrefixedCatalog.encodeToByteArray())
                slowChannel.flushAndClose()
                assertIs<Outcome.Ok<CatalogSnapshot>>(slow.await())
                assertIs<Outcome.Ok<Unit>>(raceGw.setSessionModel(SessionId("s1"), selfRef, ""))
                assertEquals(
                    listOf("""{"model":{"id":"auto","providerID":"openrouter"}}"""),
                    raceServer.postedBodies,
                )
            } finally {
                slowChannel.flushAndClose()
                raceGw.close()
            }

            // 4. Location change invalidates evidence and discards in-flight catalog from old location.
            val locStarted = CompletableDeferred<Unit>()
            val locChannel = ByteChannel(autoFlush = true)
            val locServer =
                SyntheticOc2Server(
                    providers,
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
            val locGw = locServer.gateway(clock, ServerLocation(directory = "/proj-a"))
            try {
                assertIs<Outcome.Ok<CatalogSnapshot>>(locGw.catalog())
                assertIs<Outcome.Ok<Unit>>(locGw.setSessionModel(SessionId("s1"), selfRef, ""))

                locGw.setLocation(ServerLocation(directory = "/proj-b"))
                assertIs<Outcome.Ok<Unit>>(locGw.setSessionModel(SessionId("s1"), selfRef, ""))

                val staleLoc = async { locGw.catalog() }
                locStarted.await()
                locGw.setLocation(ServerLocation(directory = "/proj-c"))
                locChannel.writeFully(selfPrefixedCatalog.encodeToByteArray())
                locChannel.flushAndClose()
                assertIs<Outcome.Ok<CatalogSnapshot>>(staleLoc.await())
                assertIs<Outcome.Ok<Unit>>(locGw.setSessionModel(SessionId("s1"), selfRef, ""))

                assertEquals(2, locServer.modelRequests)
                assertEquals(
                    listOf(
                        """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"auto","providerID":"openrouter"}}""",
                    ),
                    locServer.postedBodies,
                )
            } finally {
                locChannel.flushAndClose()
                locGw.close()
            }

            // 5. Stream connect and reconnect bump scopeRevision and invalidate prior evidence.
            val reconnectServer = SyntheticOc2Server(providers, selfPrefixedCatalog)
            val reconnectGw = reconnectServer.gateway(clock)
            val streamOpened = listOf(CompletableDeferred<Unit>(), CompletableDeferred<Unit>())
            val holdStream = listOf(CompletableDeferred<Unit>(), CompletableDeferred<Unit>())
            var connectAttempt = 0
            val connector = SseConnector { _, session ->
                val idx = connectAttempt++
                session(
                    object : SseBody {
                        override suspend fun read(buffer: ByteArray): Int {
                            streamOpened.getOrNull(idx)?.complete(Unit)
                            holdStream.getOrNull(idx)?.await()
                            return -1
                        }
                    }
                )
                SseConnectResult.Ended
            }
            val spec =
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
            try {
                val initialScope = reconnectGw.scopeRevision
                assertIs<Outcome.Ok<CatalogSnapshot>>(reconnectGw.catalog())
                assertIs<Outcome.Ok<Unit>>(reconnectGw.setSessionModel(SessionId("s1"), selfRef, ""))

                reconnectGw.start(
                    spec,
                    TestDispatchers(StandardTestDispatcher(testScheduler)),
                    streamConnector = connector,
                )
                runCurrent()
                streamOpened[0].await()
                runCurrent()
                assertEquals(StreamStatus.Connected, reconnectGw.events.status.value)
                val firstConnectScope = reconnectGw.scopeRevision
                assertTrue(firstConnectScope > initialScope)

                // Connect bumped scopeRevision -> previous evidence invalidated until fresh catalog.
                assertIs<Outcome.Ok<Unit>>(reconnectGw.setSessionModel(SessionId("s1"), selfRef, ""))
                assertIs<Outcome.Ok<CatalogSnapshot>>(reconnectGw.catalog())
                assertIs<Outcome.Ok<Unit>>(reconnectGw.setSessionModel(SessionId("s1"), selfRef, ""))

                // Drop stream and reconnect -> scopeRevision bumps again and invalidates evidence.
                holdStream[0].complete(Unit)
                runCurrent()
                advanceTimeBy(2_000)
                runCurrent()
                streamOpened[1].await()
                runCurrent()
                assertEquals(StreamStatus.Connected, reconnectGw.events.status.value)
                assertTrue(reconnectGw.scopeRevision > firstConnectScope)

                assertIs<Outcome.Ok<Unit>>(reconnectGw.setSessionModel(SessionId("s1"), selfRef, ""))
                assertIs<Outcome.Ok<CatalogSnapshot>>(reconnectGw.catalog())
                assertIs<Outcome.Ok<Unit>>(reconnectGw.setSessionModel(SessionId("s1"), selfRef, ""))

                assertEquals(
                    listOf(
                        """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"auto","providerID":"openrouter"}}""",
                        """{"model":{"id":"openrouter/auto","providerID":"openrouter"}}""",
                    ),
                    reconnectServer.postedBodies,
                )
            } finally {
                holdStream.forEach { it.complete(Unit) }
                reconnectGw.close()
            }

            // 6. Close invalidates cached evidence and supersedes in-flight catalog cleanly.
            val store = CatalogModelEvidenceStore()
            val loc = ServerLocation(directory = "/proj-close")
            val autoModel =
                Oc2SessionSelection.catalogModel(
                    Oc2ModelInfo.fromJson(Json.parseToJsonElement(selfAutoRow) as JsonObject)!!
                )
            val seq = store.beginLoad(1L, loc)
            store.publish(seq, listOf(autoModel), 1L, loc, closed = false)
            assertTrue(store.current(1L, loc, closed = false)?.containsExact(selfRef) == true)
            assertEquals(null, store.current(1L, loc, closed = true))
            val inflightSeq = store.beginLoad(1L, loc)
            store.invalidate()
            store.publish(inflightSeq, listOf(autoModel), 1L, loc, closed = false)
            assertEquals(null, store.current(1L, loc, closed = false))
            store.publish(store.beginLoad(1L, loc), listOf(autoModel), 1L, loc, closed = true)
            assertEquals(null, store.current(1L, loc, closed = false))

            val closeStarted = CompletableDeferred<Unit>()
            val closeChannel = ByteChannel(autoFlush = true)
            val closeServer =
                SyntheticOc2Server(
                    providers,
                    selfPrefixedCatalog,
                    onModelChannel = { _, _ ->
                        closeStarted.complete(Unit)
                        closeChannel
                    },
                )
            val closeGw = closeServer.gateway(clock)
            val inflight = async {
                try {
                    closeGw.catalog()
                } catch (_: CancellationException) {
                    null
                }
            }
            closeStarted.await()
            closeGw.close()
            if (!closeChannel.isClosedForWrite) {
                closeChannel.writeFully(selfPrefixedCatalog.encodeToByteArray())
                closeChannel.flushAndClose()
            }
            inflight.await()
            val afterClose =
                try {
                    closeGw.setSessionModel(SessionId("s1"), selfRef, "")
                } catch (_: CancellationException) {
                    null
                }
            assertTrue(afterClose == null || afterClose is Outcome.Failed)
            assertTrue(closeServer.postedBodies.isEmpty())
        }
}
