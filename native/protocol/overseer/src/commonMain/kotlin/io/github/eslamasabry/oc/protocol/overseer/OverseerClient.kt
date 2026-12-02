package io.github.eslamasabry.oc.protocol.overseer

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.IncompatibleKind
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.Redacted
import io.github.eslamasabry.oc.core.common.SignInWhy
import io.github.eslamasabry.oc.core.common.WireJson
import io.github.eslamasabry.oc.core.common.WireTag
import io.github.eslamasabry.oc.core.common.failed
import io.github.eslamasabry.oc.core.common.flatMap
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.net.NetClient
import io.github.eslamasabry.oc.core.net.TransportSpec
import io.github.eslamasabry.oc.core.security.AddressRules
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.encodeURLParameter
import io.ktor.utils.io.readRemaining
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.io.readByteArray
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/** `GET /api/v1/goals`: either the project's goals or "this Overseer has none configured". */
public sealed interface OverseerGoals {
    public data object NotConfigured : OverseerGoals

    public data class Configured(
        val project: String,
        val northStar: String,
        /** Progress towards [northStar], 0–100. */
        val pct: Double,
        val pillars: ImmutableList<JsonElement>,
        val goals: ImmutableList<JsonElement>,
        /** The next goal the owner set, if any. */
        val next: JsonElement?,
        /** The next goal Overseer picked itself, if any. */
        val nextAuto: JsonElement?,
    ) : OverseerGoals
}

/** `GET /api/v1/work-board`. */
public data class OverseerWorkBoard(
    val activeSeats: ImmutableList<JsonElement>,
    val queue: ImmutableList<JsonElement>,
    val waitingOnPeople: ImmutableList<JsonElement>,
    val openAlarms: ImmutableList<JsonElement>,
)

/** `GET /api/v1/state`. Only API version [OverseerClient.API_VERSION] is read; another is refused. */
public data class OverseerState(
    val api: Int,
    /** Rises whenever anything in the state changed; equal revisions mean nothing changed. */
    val revision: Long,
    /** Whether the Overseer daemon is running. */
    val daemon: Boolean,
    val health: String,
    val summary: String,
    val projects: ImmutableList<JsonElement>,
    val jobs: ImmutableList<JsonElement>,
    val events: ImmutableList<JsonElement>,
)

/** The verdicts `POST …/decision` accepts. */
public enum class OverseerVerdict(public val wire: String) {
    Pass("pass"),
    Back("back"),
    Owner("owner"),
    Parked("parked"),
    Approved("approved"),
}

@Serializable
internal data class GoalsWire(
    val configured: Boolean,
    val project: String? = null,
    @SerialName("north_star") val northStar: String? = null,
    val pct: Double? = null,
    val pillars: List<JsonElement> = emptyList(),
    val goals: List<JsonElement> = emptyList(),
    val next: JsonElement? = null,
    @SerialName("next_auto") val nextAuto: JsonElement? = null,
)

@Serializable
internal data class WorkBoardWire(
    @SerialName("active_seats") val activeSeats: List<JsonElement> = emptyList(),
    val queue: List<JsonElement> = emptyList(),
    @SerialName("waiting_on_people") val waitingOnPeople: List<JsonElement> = emptyList(),
    @SerialName("open_alarms") val openAlarms: List<JsonElement> = emptyList(),
)

@Serializable
internal data class StateWire(
    val api: Int,
    val revision: Long,
    val daemon: Boolean,
    val health: String,
    val summary: String = "",
    val projects: List<JsonElement> = emptyList(),
    val jobs: List<JsonElement> = emptyList(),
    val events: List<JsonElement> = emptyList(),
)

@Serializable internal data class AckWire(val ok: Boolean)

@Serializable internal data class DecisionBody(val verdict: String, val note: String)

@Serializable internal data class AnswerBody(val option: String, val text: String)

/**
 * Overseer API v1 over one connection's [NetClient] (plan 04 transport: no redirects, no retries, statuses as values).
 *
 * Every call checks [pairState] before touching the network; while unpaired it returns a failure and sends zero
 * requests. Paired calls send `Authorization: Bearer <token>` (never a query token); the two writes add `X-Factory: 1`
 * and a JSON body. Reads are safe to repeat; a write whose reply was lost is `Refused(DispatchUncertain)` and is never
 * resent here. Nothing is logged: the token stays in the header and the pairing's text form hides it.
 */
public class OverseerClient(
    private val net: NetClient,
    private val pairState: OverseerPairState,
) {
    /** `GET /api/v1/goals`, for one [project] or the Overseer's default. */
    public suspend fun goals(project: String? = null): Outcome<OverseerGoals> =
        get("/api/v1/goals", project?.let { mapOf("project" to it) }.orEmpty()) { text ->
            val wire = WireJson.decodeFromString(GoalsWire.serializer(), text)
            val projectName = wire.project?.takeIf { it.isNotEmpty() }
            when {
                !wire.configured -> OverseerGoals.NotConfigured.ok()
                projectName == null || wire.northStar == null || wire.pct == null ->
                    Failure.UnreadableReply().failed()
                else ->
                    OverseerGoals.Configured(
                            project = projectName,
                            northStar = wire.northStar,
                            pct = wire.pct,
                            pillars = wire.pillars.toImmutableList(),
                            goals = wire.goals.toImmutableList(),
                            next = wire.next?.takeIf { it != JsonNull },
                            nextAuto = wire.nextAuto?.takeIf { it != JsonNull },
                        )
                        .ok()
            }
        }

    /** `GET /api/v1/work-board`. */
    public suspend fun workBoard(): Outcome<OverseerWorkBoard> =
        get("/api/v1/work-board") { text ->
            val wire = WireJson.decodeFromString(WorkBoardWire.serializer(), text)
            OverseerWorkBoard(
                    activeSeats = wire.activeSeats.toImmutableList(),
                    queue = wire.queue.toImmutableList(),
                    waitingOnPeople = wire.waitingOnPeople.toImmutableList(),
                    openAlarms = wire.openAlarms.toImmutableList(),
                )
                .ok()
        }

    /** `GET /api/v1/state`. A server speaking another API version is `Incompatible(ProtocolMismatch)`. */
    public suspend fun state(): Outcome<OverseerState> =
        get("/api/v1/state") { text ->
            val wire = WireJson.decodeFromString(StateWire.serializer(), text)
            if (wire.api != API_VERSION) {
                Failure.Incompatible(IncompatibleKind.ProtocolMismatch).failed()
            } else {
                OverseerState(
                        api = wire.api,
                        revision = wire.revision,
                        daemon = wire.daemon,
                        health = wire.health,
                        summary = wire.summary,
                        projects = wire.projects.toImmutableList(),
                        jobs = wire.jobs.toImmutableList(),
                        events = wire.events.toImmutableList(),
                    )
                    .ok()
            }
        }

    /** `POST /api/v1/projects/{project}/jobs/{job}/decision`. */
    public suspend fun decide(
        project: String,
        job: String,
        verdict: OverseerVerdict,
        note: String = "",
    ): Outcome<Unit> =
        post(
            project,
            job,
            "decision",
            WireJson.encodeToString(DecisionBody.serializer(), DecisionBody(verdict.wire, note)),
        )

    /** `POST /api/v1/projects/{project}/jobs/{job}/answer`: the person's answer to a job's question. */
    public suspend fun answer(
        project: String,
        job: String,
        option: String,
        text: String = "",
    ): Outcome<Unit> =
        post(
            project,
            job,
            "answer",
            WireJson.encodeToString(AnswerBody.serializer(), AnswerBody(option, text)),
        )

    private suspend fun <T> get(
        path: String,
        query: Map<String, String> = emptyMap(),
        decode: (String) -> Outcome<T>,
    ): Outcome<T> {
        val pairing = pairState.pairing.value ?: return notPaired()
        return net.exchange(
                build = {
                    method = HttpMethod.Get
                    url(pairing.endpoint.baseUrl + path)
                    query.forEach { (name, value) -> parameter(name, value) }
                    header(HttpHeaders.Authorization, "Bearer ${pairing.token.raw()}")
                    header(HttpHeaders.Accept, ContentType.Application.Json.toString())
                },
                readFailure = ::failureOf,
                read = { response -> readJson(response, decode) },
            )
            .flatMap { it }
    }

    private suspend fun post(
        project: String,
        job: String,
        action: String,
        json: String,
    ): Outcome<Unit> {
        val pairing = pairState.pairing.value
        val projectPart = project.takeIf { it !in BAD_SEGMENTS }?.encodeURLParameter()
        val jobPart = job.takeIf { it !in BAD_SEGMENTS }?.encodeURLParameter()
        return when {
            pairing == null -> notPaired()
            projectPart == null || jobPart == null -> Failure.Unexpected().failed()
            else ->
                net.exchange(
                        build = {
                            method = HttpMethod.Post
                            url(
                                "${pairing.endpoint.baseUrl}/api/v1/projects/" +
                                    "$projectPart/jobs/$jobPart/$action"
                            )
                            header(HttpHeaders.Authorization, "Bearer ${pairing.token.raw()}")
                            header(HttpHeaders.Accept, ContentType.Application.Json.toString())
                            header(X_FACTORY, "1")
                            setBody(TextContent(json, ContentType.Application.Json))
                        },
                        readFailure = ::failureOf,
                        read = { response ->
                            readJson(response) { text ->
                                if (WireJson.decodeFromString(AckWire.serializer(), text).ok) {
                                    Unit.ok()
                                } else {
                                    Failure.Rejected(
                                            response.status.value,
                                            tag = WireTag("ok_false"),
                                        )
                                        .failed()
                                }
                            }
                        },
                    )
                    .flatMap { it }
        }
    }

    /** While unpaired every call fails here, before any request is built. */
    private fun <T> notPaired(): Outcome<T> = Failure.Unavailable(OVERSEER_FEATURE).failed()

    /** A bounded body, decoded; a body that is too large or not the expected JSON is `UnreadableReply`. */
    private suspend fun <T> readJson(
        response: HttpResponse,
        decode: (String) -> Outcome<T>,
    ): Outcome<T> {
        val bytes = response.bodyAsChannel().readRemaining(MAX_BODY_BYTES + 1).readByteArray()
        return if (bytes.size > MAX_BODY_BYTES) {
            Failure.UnreadableReply().failed()
        } else {
            try {
                decode(bytes.decodeToString())
            } catch (_: IllegalArgumentException) {
                Failure.UnreadableReply().failed()
            }
        }
    }

    /** 401 means the token was refused (revoked or wrong); every other status keeps the shared mapping. */
    private fun failureOf(response: HttpResponse): Failure? =
        if (response.status.value == HTTP_UNAUTHORIZED) {
            Failure.SignIn(SignInWhy.TokenRejected, Redacted.shape(null, HTTP_UNAUTHORIZED))
        } else {
            null
        }

    public companion object {
        /** The only Overseer API version this client reads. */
        public const val API_VERSION: Int = 1

        internal const val X_FACTORY: String = "X-Factory"
        private const val HTTP_UNAUTHORIZED: Int = 401
        private const val MAX_BODY_BYTES: Long = 8_388_608L
        private val BAD_SEGMENTS = setOf("", ".", "..")
        private val OVERSEER_FEATURE = FeatureId("overseer")

        /** Transport rules for one paired [endpoint]: plain HTTP only on loopback, LAN or Tailscale. */
        public fun transportSpec(endpoint: OverseerEndpoint): TransportSpec =
            TransportSpec(
                origin = endpoint.origin,
                hostClass = AddressRules.classify(endpoint.origin.host),
                cleartextPermitted =
                    endpoint.origin.scheme == "http" &&
                        AddressRules.cleartextAllowedHost(endpoint.origin.host),
            )
    }
}
