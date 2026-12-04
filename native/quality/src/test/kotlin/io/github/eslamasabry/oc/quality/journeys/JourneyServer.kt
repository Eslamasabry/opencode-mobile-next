package io.github.eslamasabry.oc.quality.journeys

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.MessageId
import io.github.eslamasabry.oc.core.common.ids.PartId
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.GatewayFactory
import io.github.eslamasabry.oc.core.domain.GatewayPair
import io.github.eslamasabry.oc.core.domain.GatewaySpec
import io.github.eslamasabry.oc.core.domain.ProbeResult
import io.github.eslamasabry.oc.core.domain.ProbeTarget
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.domain.events.DeltaField
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.domain.events.RunOutcome
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.ServerPage
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.transcript.MessageInfo
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.model.transcript.MsgTime
import io.github.eslamasabry.oc.core.model.transcript.Part
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.core.testing.FakeOperationsGateway
import io.github.eslamasabry.oc.core.testing.FakeServerGateway
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap

/** The one server every journey talks to: no network, every event pushed by the journey itself. */
internal val LAPTOP: ProfileId = ProfileId("journey-laptop")

/** A second server whose sessions reuse the Laptop's ids: the duplicate-key candidates of J2. */
internal val DESK: ProfileId = ProfileId("journey-desk")

internal fun journeyProfile(id: ProfileId, name: String): ServerProfile =
    ServerProfile(
        id, name, BackendKind.OpenCode2, ServerOrigin("http", "journey.invalid", 4096),
        ProfileTrust(null, null), managedOnPhone = false, username = null,
    )

/**
 * The fake OpenCode 2 server: [FakeServerGateway] for every read, plus the conversation history a reopened chat reads
 * ([messagePage] answers what the journey streamed), so persistence is read back the way the app reads it.
 */
internal class JourneyServer(val base: FakeServerGateway) : ServerGateway by base {
    private val history = ConcurrentHashMap<SessionId, List<MessageWithParts>>()

    override suspend fun messagePage(
        id: SessionId,
        cursor: String?,
        limit: Int,
    ): Outcome<ServerPage<MessageWithParts>> = Outcome.Ok(ServerPage(history[id].orEmpty().toImmutableList(), null))

    /** A whole turn as the server streams it: the prompt, an empty reply, the reply's words in two deltas, the end. */
    fun streamTurn(session: SessionId, prompt: String, replyHead: String, replyTail: String, at: Long) {
        val user = message("${session.raw}-u$at", session, Role.User, at, prompt)
        val reply = message("${session.raw}-a$at", session, Role.Assistant, at + 1, "")
        val part = reply.parts.single()
        val events = base.events
        events.emit(GatewayEvent.RunStarted(session))
        events.emit(GatewayEvent.MessageUpserted(user.info))
        events.emit(GatewayEvent.PartUpserted(user.parts.single()))
        events.emit(GatewayEvent.MessageUpserted(reply.info))
        events.emit(GatewayEvent.PartUpserted(part))
        val messageId = MessageId(reply.info.id)
        events.emit(GatewayEvent.PartDelta(session, messageId, PartId(part.id), DeltaField.Text, replyHead))
        events.emit(GatewayEvent.PartDelta(session, messageId, PartId(part.id), DeltaField.Text, replyTail))
        events.emit(GatewayEvent.RunEnded(session, RunOutcome.Succeeded))
        val done = message(reply.info.id, session, Role.Assistant, at + 1, replyHead + replyTail)
        history[session] = history[session].orEmpty() + user + done
    }

    /** The agent asks to run a command and waits on the person. */
    fun askPermission(session: SessionId, request: RequestId) {
        val ask =
            PermissionRequest(
                request, session, "bash", persistentListOf("ls -la"), JsonObject(emptyMap()), persistentListOf(),
                tool = null, canAlwaysAllow = false, message = null,
            )
        base.events.emit(GatewayEvent.RunStarted(session))
        base.events.emit(GatewayEvent.PermissionAsked(ask))
    }

    /** The server settles the request the person answered and the run goes on to its end. */
    fun settle(session: SessionId, request: RequestId) {
        base.events.emit(GatewayEvent.PermissionSettled(session, request))
        base.events.emit(GatewayEvent.RunEnded(session, RunOutcome.Succeeded))
    }

    /** How many permission replies reached the server (the fake records each call by name). */
    fun permissionReplies(): Int = base.calls.count { it.startsWith("replyPermission") }

    private fun message(id: String, session: SessionId, role: Role, at: Long, text: String) =
        MessageWithParts(
            MessageInfo(
                id, session.raw, role, providerId = "journey", modelId = "journey-model", time = MsgTime(at, at + 1),
                finish = if (role == Role.Assistant) "stop" else null,
            ),
            listOf(Part("$id-p", id, session.raw, PartType.Text, "text", text = text)).toImmutableList(),
        )
}

/** The fake backend the registry opens: every connection gets [server]; nothing leaves the process. */
internal class JourneyGateways(private val server: JourneyServer) : GatewayFactory {
    override val backend: BackendKind = BackendKind.OpenCode2

    override suspend fun probe(target: ProbeTarget): Outcome<ProbeResult> =
        Outcome.Ok(ProbeResult(backend, "journey", ServerCapabilities()))

    override suspend fun connect(spec: GatewaySpec): Outcome<GatewayPair> =
        Outcome.Ok(GatewayPair(server, FakeOperationsGateway()))
}

internal fun journeySession(id: String, title: String, updatedMs: Long): Session =
    Session(
        SessionId(id), title, directory = JOURNEY_DIR,
        time = io.github.eslamasabry.oc.core.model.SessionTime(createdMs = updatedMs, updatedMs = updatedMs),
    )

internal const val JOURNEY_DIR: String = "/work/journey"
