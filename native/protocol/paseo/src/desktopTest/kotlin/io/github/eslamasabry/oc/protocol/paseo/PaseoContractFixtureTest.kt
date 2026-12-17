@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.eslamasabry.oc.protocol.paseo

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.MessageId
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.HistoryOpenGateway
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.model.ModelSelection
import io.github.eslamasabry.oc.core.model.NewSession
import io.github.eslamasabry.oc.core.model.OutgoingPrompt
import io.github.eslamasabry.oc.core.model.PermissionReply
import io.github.eslamasabry.oc.core.model.PromptAdmission
import io.github.eslamasabry.oc.core.model.ServerPage
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.protocol.paseo.gateway.GatewayHarness
import io.github.eslamasabry.oc.protocol.paseo.mappers.paseoSession
import io.github.eslamasabry.oc.protocol.paseo.mappers.paseoTimeline
import io.github.eslamasabry.oc.protocol.paseo.requests.HostAgentContinuationState
import io.github.eslamasabry.oc.protocol.paseo.requests.HostAgentPermissionBehavior
import io.github.eslamasabry.oc.protocol.paseo.requests.paseoHostAgentContinuation
import io.github.eslamasabry.oc.protocol.paseo.requests.paseoHostPermission
import io.github.eslamasabry.oc.protocol.paseo.transport.PaseoFrame
import io.github.eslamasabry.oc.protocol.paseo.transport.PaseoSocket
import io.github.eslamasabry.oc.protocol.paseo.transport.PaseoSocketFactory
import io.github.eslamasabry.oc.protocol.paseo.transport.PaseoTransport
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * B-MIG-007: the shared Paseo protocol-1 wire contract (`native/e2e/fixtures/contracts/paseo-protocol-1`, its README
 * names the format and the sources). Every server frame of the fixture decodes with today's client into what the app
 * expects, and every client frame the app builds today equals the fixture's after JSON normalisation. The Python stub
 * and, later, the Rust host are held to the same files.
 */
class PaseoContractFixtureTest {
    // ---- B-MIG-007 the fixture itself

    @Test
    fun `B-MIG-007 every listed exchange has a fixture file with client and server frames`() {
        for (file in LISTED) {
            val exchange = exchange(file)
            assertTrue(exchange.client().isNotEmpty(), "$file has no client frame")
            assertTrue(exchange.server().isNotEmpty(), "$file has no server frame")
        }
    }

    @Test
    fun `B-MIG-007 the fixture holds no secret, address or real id`() {
        for (file in LISTED + SUPPORT) {
            val text = contractText(file)
            for ((what, pattern) in FORBIDDEN) assertNull(pattern.find(text)?.value, "$file holds $what")
            for (frame in exchange(file).frames.map { it.second }) assertNoAuth(file, frame)
        }
    }

    // ---- B-MIG-007 hello, rejections, server_info, ping

    @Test
    fun `B-MIG-007 hello is the app's own and server_info opens the socket`() = runTest {
        val hello = exchange("hello.json")
        val daemon = ContractDaemon(hello)
        val transport = fixtureTransport(daemon)
        transport.connect()
        assertFrame(hello.client().single(), daemon.sent.first())
        assertTrue(transport.connected)
        assertEquals(serverInfo(hello).str("version"), transport.serverVersion)
        assertEquals(false, transport.workspaceFileEditing)
    }

    @Test
    fun `B-MIG-007 hello rejected 4401 reads as a missing password`() = runTest {
        val rejected = exchange("hello-rejected-4401.json")
        assertEquals(PaseoTransport.CLOSE_AUTH_FAILED, rejected.close)
        val daemon = ContractDaemon(rejected)
        val failure = assertFailsWith<PaseoException> { fixtureTransport(daemon).connect() }
        assertFrame(rejected.client().single(), daemon.sent.first())
        assertEquals(PaseoFailureKind.Authentication, failure.kind)
        assertTrue(failure.passwordMissing)
    }

    @Test
    fun `B-MIG-007 hello rejected 4003 reads as an incompatible protocol`() = runTest {
        val rejected = exchange("hello-rejected-4003.json")
        assertEquals(PaseoTransport.CLOSE_INCOMPATIBLE_PROTOCOL, rejected.close)
        val daemon = ContractDaemon(rejected)
        val failure = assertFailsWith<PaseoException> { fixtureTransport(daemon).connect() }
        assertFrame(rejected.client().single(), daemon.sent.first())
        assertEquals(PaseoFailureKind.IncompatibleProtocol, failure.kind)
    }

    @Test
    fun `B-MIG-007 server_info features turn on file writing for the socket`() = runTest {
        val info = exchange("server-info-features.json")
        val daemon = ContractDaemon(info)
        val transport = fixtureTransport(daemon)
        transport.connect()
        assertFrame(info.client().single(), daemon.sent.first())
        assertEquals(serverInfo(info).str("version"), transport.serverVersion)
        assertTrue(transport.workspaceFileEditing)
        assertTrue(paseoCapabilities(transport.connected, transport.workspaceFileEditing).agentHandoffFiles)
    }

    @Test
    fun `B-MIG-007 the keep-alive ping is answered by pong and the socket stays`() = runTest {
        val ping = exchange("ping-pong.json")
        val daemon = ContractDaemon(exchange("hello.json"), ping)
        val transport = fixtureTransport(daemon)
        transport.connect()
        advanceTimeBy(PaseoTransport.KEEPALIVE_MS + 1)
        runCurrent()
        assertFrame(ping.client().single(), daemon.sent.first { it.str("type") == "ping" })
        assertTrue(daemon.answered >= 1, "pong was not sent")
        assertTrue(transport.connected)
    }

    // ---- B-MIG-007 the session requests through the gateway

    @Test
    fun `B-MIG-007 fetch_agents lists the saved agents with their persistence`() = runTest {
        val agents = exchange("fetch-agents.json")
        val h = harness(agents)
        val page = assertIs<Outcome.Ok<ServerPage<Session>>>(h.gateway.sessionPage(null, 200)).value
        assertFrame(agents.client().single(), h.sessionFrame("fetch_agents_request"))
        assertTrue("agent-claude-1" in page.items.map { it.id.raw }, "the saved Claude agent is not listed")
        val saved = (payload(agents)["entries"] as JsonArray).map { (it as JsonObject).obj("agent")!! }
        val claude = saved.first { it.str("provider") == "claude" }
        assertEquals("agent-claude-1", paseoSession(claude).id.raw)
        assertTrue("activeTurn" !in claude, "a saved record carries no activeTurn")
        val continuation = paseoHostAgentContinuation("agent-claude-1", claude, live = false)
        assertEquals(HostAgentContinuationState.ExistingRoute, continuation.state)
    }

    @Test
    fun `B-MIG-007 create_agent carries the clientMessageId and agent_created starts the conversation`() = runTest {
        val create = exchange("create-agent.json")
        val h = harness(create)
        assertIs<Outcome.Ok<*>>(h.gateway.providers())
        val id = assertIs<Outcome.Ok<Session>>(h.gateway.createSession(NewSession())).value.id
        val prompt = OutgoingPrompt("Hello from the fixture", ModelSelection(ModelRef("claude", "haiku")))
        val sent = h.gateway.promptNewSessionWithMessageId(id, MessageId("msg-fixture-create-1"), prompt) { true }
        assertEquals(PromptAdmission.Confirmed(null), assertIs<Outcome.Ok<PromptAdmission>>(sent).value)
        val providers = exchange("providers-snapshot.json").client().single()
        assertFrame(providers, h.sessionFrame("get_providers_snapshot_request"))
        assertFrame(create.client().single(), h.sessionFrame("create_agent_request"))
        assertEquals("agent_created", payload(create).str("status"))
        assertEquals("agent-claude-2", paseoSession(payload(create).obj("agent")!!).id.raw)
    }

    @Test
    fun `B-MIG-007 send_agent_message carries the messageId and is accepted`() = runTest {
        val send = exchange("send-agent-message.json")
        val h = harness(send)
        assertIs<Outcome.Ok<*>>(h.gateway.sessionPage(null, 200))
        val prompt = OutgoingPrompt("Continue from the fixture")
        val sent = h.gateway.promptWithMessageId(SessionId("agent-claude-1"), MessageId("msg-fixture-send-1"), prompt) {
            true
        }
        assertEquals(PromptAdmission.Confirmed(null), assertIs<Outcome.Ok<PromptAdmission>>(sent).value)
        assertFrame(send.client().single(), h.sessionFrame("send_agent_message_request"))
        assertEquals(true, payload(send)["accepted"].boolOrNull())
    }

    @Test
    fun `B-MIG-007 the timeline is read only once opened and names its epoch and cursors`() = runTest {
        val timeline = exchange("fetch-agent-timeline.json")
        val h = harness(timeline)
        assertIs<Outcome.Ok<*>>(h.gateway.sessionPage(null, 200))
        val id = SessionId("agent-claude-1")
        assertIs<Outcome.Ok<*>>(h.gateway.messagePage(id, null, 100))
        assertFrame(exchange("fetch-agent.json").client().single(), h.sessionFrame("fetch_agent_request"))
        assertTrue(h.sessionFrames("fetch_agent_timeline_request").isEmpty(), "a saved agent nobody opened was woken")
        (h.gateway as HistoryOpenGateway).historyOpened(id)
        val read = assertIs<Outcome.Ok<*>>(h.gateway.messagePage(id, null, 100)).value
        assertFrame(timeline.client().single(), h.sessionFrame("fetch_agent_timeline_request"))
        assertTrue("A small fixture project." in read.toString(), "the timeline did not reach the page")
        val answer = payload(timeline)
        val texts = paseoTimeline("agent-claude-1", answer, busy = false).messages.map { it.parts.single().text }
        assertEquals(listOf("What is in this project?", "A small fixture project."), texts)
        val epoch = answer.str("epoch")
        assertEquals(epoch, answer.obj("startCursor")?.str("epoch"))
        assertEquals(epoch, answer.obj("endCursor")?.str("epoch"))
        assertEquals(2L, answer.obj("endCursor")?.get("seq").longOrNull())
    }

    // ---- B-MIG-007 permissions: native and ACP

    @Test
    fun `B-MIG-007 a native permission has no options and is answered with a plain behavior`() = runTest {
        val native = exchange("permission-native.json")
        val h = harness(native)
        assertIs<Outcome.Ok<*>>(h.gateway.sessionPage(null, 200))
        val request = payload(native).obj("request")!!
        assertNull(request.obj("metadata")?.get("options"))
        assertNull(paseoHostPermission("agent-claude-1", request, "claude"))
        h.daemonOf().push(native.server().single())
        h.pump()
        assertTrue(h.events.any { it is GatewayEvent.PermissionAsked }, "no permission card")
        val reply = h.gateway.replyPermission(
            SessionId("agent-claude-1"),
            RequestId("perm-native-1"),
            PermissionReply.Once,
            null,
        )
        assertIs<Outcome.Ok<Unit>>(reply)
        h.pump()
        assertFrame(native.client().single(), h.sessionFrame("agent_permission_response"))
    }

    @Test
    fun `B-MIG-007 an ACP permission offers only one-call actions and echoes the chosen id`() = runTest {
        val acp = exchange("permission-acp.json")
        val h = harness(acp)
        assertIs<Outcome.Ok<*>>(h.gateway.sessionPage(null, 200))
        val decoded = paseoHostPermission("agent-acp-1", payload(acp).obj("request")!!, "gemini")!!
        assertEquals(listOf("allow-this-call", "reject-this-call"), decoded.choices.map { it.actionId })
        val behaviors = listOf(HostAgentPermissionBehavior.AllowOnce, HostAgentPermissionBehavior.RejectOnce)
        assertEquals(behaviors, decoded.choices.map { it.behavior })
        h.daemonOf().push(acp.server().single())
        h.pump()
        val pending = assertIs<Outcome.Ok<List<*>>>(h.gateway.pendingHostPermissions()).value
        assertEquals(1, pending.size, "the ACP request is not pending")
        assertIs<Outcome.Ok<Unit>>(h.gateway.replyHostPermission(RequestId("perm-acp-1"), "allow-this-call"))
        h.pump()
        assertFrame(acp.client().single(), h.sessionFrame("agent_permission_response"))
    }

    // ---- the fixture daemon

    private class Exchange(json: JsonObject) {
        val frames: List<Pair<String, JsonObject>> =
            (json["frames"] as JsonArray).map { raw ->
                (raw as JsonObject).let { it.str("from")!! to it.obj("frame")!! }
            }
        val close: Int? = json["close"].longOrNull()?.toInt()

        fun client(): List<JsonObject> = frames.filter { it.first == "client" }.map { it.second }

        fun server(): List<JsonObject> = frames.filter { it.first == "server" }.map { it.second }

        /** The type the first client frame asks with (a session message's own type, else the frame's). */
        val asks: String? get() = client().firstOrNull()?.let { it.obj("message")?.str("type") ?: it.str("type") }
    }

    /**
     * Answers only from the fixture: [hello] for the handshake (its frames, then its close code), the other exchanges
     * by the type their first client frame asks with, `{{requestId}}` replaced by the request's own id. Anything else
     * gets an `rpc_error`, so an exchange the fixture lacks fails at once.
     */
    private class ContractDaemon(private val hello: Exchange, vararg answers: Exchange) : PaseoSocket {
        private val channel = Channel<PaseoFrame>(Channel.UNLIMITED)
        private val byType = answers.associateBy { it.asks }
        override val incoming get() = channel
        override var closeCode: Int? = null
        val sent = mutableListOf<JsonObject>()
        var answered = 0

        override suspend fun send(text: String) {
            val frame = PaseoWireJson.parseToJsonElement(text) as JsonObject
            sent += frame
            when (frame.str("type")) {
                "hello" -> answerHello()
                "session" -> answer(frame.obj("message")!!)
                else -> byType[frame.str("type")]?.server()?.forEach { reply(it) }
            }
        }

        private fun reply(frame: JsonObject) {
            answered++
            push(frame)
        }

        private fun answerHello() {
            hello.server().forEach { push(it) }
            hello.close?.let {
                closeCode = it
                channel.close()
            }
        }

        private fun answer(message: JsonObject) {
            val requestId = message.str("requestId") ?: return
            val exchange = byType[message.str("type")]
            // A reply that names its own requestId (a permission answer) expects nothing back.
            val asksForAnswer = exchange?.client()?.first()?.obj("message")?.str("requestId") == PLACEHOLDER
            when {
                exchange == null -> {
                    val error = jsonOf("requestId" to requestId, "error" to "not in the contract fixture")
                    push(jsonOf("type" to "session", "message" to jsonOf("type" to "rpc_error", "payload" to error)))
                }
                asksForAnswer -> exchange?.server()?.forEach { reply(it.replacing(PLACEHOLDER, requestId)) }
            }
        }

        fun push(frame: JsonObject) {
            channel.trySend(PaseoFrame.Text(PaseoWireJson.encodeToString(JsonObject.serializer(), frame)))
        }

        override suspend fun close() {
            channel.close()
        }
    }

    private class ContractSockets(private val daemon: ContractDaemon) : PaseoSocketFactory {
        override suspend fun open(endpoint: PaseoEndpoint, password: String): PaseoSocket = daemon
    }

    private class Harness(val h: GatewayHarness, val daemon: ContractDaemon) {
        val gateway get() = h.gateway
        val events get() = h.events

        fun pump() = h.pump()

        fun daemonOf(): ContractDaemon = daemon

        fun sessionFrames(type: String): List<JsonObject> =
            daemon.sent.filter { it.str("type") == "session" && it.obj("message")?.str("type") == type }

        fun sessionFrame(type: String): JsonObject =
            sessionFrames(type).firstOrNull() ?: error("the app sent no $type; it sent ${daemon.sent.map { kind(it) }}")
    }

    private fun TestScope.harness(under: Exchange): Harness {
        val support = SUPPORT_EXCHANGES.map { exchange(it) }.toTypedArray()
        val daemon = ContractDaemon(exchange("hello.json"), under, *support)
        return Harness(GatewayHarness(this, sockets = ContractSockets(daemon), directory = FIXTURE_DIR), daemon)
    }

    private fun TestScope.fixtureTransport(daemon: ContractDaemon): PaseoTransport =
        PaseoTransport(
            endpoint = "ws://127.0.0.1:6767",
            socketFactory = ContractSockets(daemon),
            scope = backgroundScope,
            lane = StandardTestDispatcher(testScheduler),
            clientId = "cid_fixture",
        )

    // ---- normalisation and checks

    /** Equal after JSON normalisation: keys sorted, whitespace dropped; `{{requestId}}` stands for any non-empty id. */
    private fun assertFrame(fixture: JsonObject, app: JsonObject) {
        val normalised = app.normalisedAgainst(fixture)
        assertEquals(canonical(fixture), canonical(normalised), "the app's frame differs from the fixture")
    }

    private fun JsonElement.normalisedAgainst(fixture: JsonElement?): JsonElement =
        when {
            fixture is JsonPrimitive && fixture.isString && fixture.content == PLACEHOLDER &&
                this is JsonPrimitive && isString && content.isNotEmpty() -> fixture
            this is JsonObject && fixture is JsonObject ->
                JsonObject(mapValues { (key, value) -> value.normalisedAgainst(fixture[key]) })
            else -> this
        }

    private fun JsonObject.normalisedAgainst(fixture: JsonObject): JsonObject =
        (this as JsonElement).normalisedAgainst(fixture) as JsonObject

    private fun canonical(value: JsonElement): String =
        when (value) {
            is JsonObject ->
                value.keys.sorted().joinToString(",", "{", "}") { "\"$it\":${canonical(value.getValue(it))}" }
            is JsonArray -> value.joinToString(",", "[", "]") { canonical(it) }
            else -> value.toString()
        }

    private fun assertNoAuth(file: String, frame: JsonElement) {
        when (frame) {
            is JsonObject -> frame.forEach { (key, value) ->
                assertTrue(key != "auth" && key != "password", "$file carries a credential field")
                assertNoAuth(file, value)
            }
            is JsonArray -> frame.forEach { assertNoAuth(file, it) }
            else -> Unit
        }
    }

    private fun serverInfo(exchange: Exchange): JsonObject = payload(exchange)

    private fun payload(exchange: Exchange): JsonObject =
        exchange.server().first().obj("message")!!.obj("payload")!!

    private fun exchange(file: String): Exchange =
        Exchange(PaseoWireJson.parseToJsonElement(contractText(file)) as JsonObject)

    /** A fixture file's text: the contract folder is found by walking up from the test's working folder. */
    private fun contractText(file: String): String {
        val folder = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .flatMap { sequenceOf(File(it, CONTRACT_PATH), File(it, "native/$CONTRACT_PATH")) }
            .firstOrNull { it.isDirectory }
            ?: error("the Paseo protocol-1 contract folder ($CONTRACT_PATH) was not found")
        val target = File(folder, file)
        if (!target.isFile) error("the contract fixture has no $file")
        return target.readText(Charsets.UTF_8)
    }

    private companion object {
        const val PLACEHOLDER = "{{requestId}}"
        const val FIXTURE_DIR = "/work/project"
        const val CONTRACT_PATH = "e2e/fixtures/contracts/paseo-protocol-1"

        /** The B-MIG-007 exchanges (refs: mig-01 risks, section 4). */
        val LISTED = listOf(
            "hello.json", "hello-rejected-4401.json", "hello-rejected-4003.json", "server-info-features.json",
            "fetch-agents.json", "create-agent.json", "send-agent-message.json", "fetch-agent-timeline.json",
            "permission-native.json", "permission-acp.json", "ping-pong.json",
        )

        /** Exchanges the listed ones need first. */
        val SUPPORT = listOf("fetch-agent.json", "providers-snapshot.json")
        val SUPPORT_EXCHANGES = SUPPORT + "fetch-agents.json"

        val FORBIDDEN: List<Pair<String, Regex>> = listOf(
            "an IPv4 address" to Regex("""\b\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}\b"""),
            "a UUID" to Regex("""\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b"""),
            "a long hex token" to Regex("""\b[0-9a-fA-F]{24,}\b"""),
            "a home folder" to Regex("""/(home|Users|root|data/data|storage/emulated)/"""),
            "a key prefix" to Regex("""\b(sk-|ghp_|gho_|xox[bp]-|AKIA)[A-Za-z0-9]"""),
            "an e-mail address" to Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"""),
            "a URL" to Regex("""\b(https?|wss?)://"""),
        )

        fun kind(frame: JsonObject): String = frame.obj("message")?.str("type") ?: frame.str("type") ?: "?"

        fun JsonElement.replacing(placeholder: String, value: String): JsonObject =
            replaced(placeholder, value) as JsonObject

        fun JsonElement.replaced(placeholder: String, value: String): JsonElement =
            when (this) {
                is JsonObject -> JsonObject(mapValues { it.value.replaced(placeholder, value) })
                is JsonArray -> JsonArray(map { it.replaced(placeholder, value) })
                is JsonPrimitive -> if (isString && content == placeholder) JsonPrimitive(value) else this
            }
    }
}
