package io.github.eslamasabry.oc.protocol.overseer

import io.github.eslamasabry.oc.core.common.Failure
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
import io.ktor.client.request.HttpRequestBuilder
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
import kotlinx.collections.immutable.toImmutableList
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/**
 * Overseer API v1 over one connection's [NetClient] (plan 04 transport: no redirects, no retries, statuses as values).
 *
 * Every call sends `Authorization: Bearer <token>` (never a query token); the two writes add `X-Factory: 1` and a JSON
 * body. Reads are safe to repeat; a write whose reply was lost is `Refused(DispatchUncertain)` and is never resent
 * here. Nothing is logged: the token stays in the header and the pairing's text form hides it.
 */
public class OverseerClient(private val net: NetClient, private val pairing: OverseerPairing) {
    /** `GET /api/v1/goals`, for one [project] or the Overseer's default. */
    public suspend fun goals(project: String? = null): Outcome<OverseerGoals> =
        get("/api/v1/goals", project?.let { mapOf("project" to it) }.orEmpty()) { text ->
            val wire = WireJson.decodeFromString(GoalsWire.serializer(), text)
            if (!wire.configured) return@get OverseerGoals.NotConfigured.ok()
            val project = wire.project?.takeIf { it.isNotEmpty() } ?: return@get unreadable()
            OverseerGoals.Configured(
                    project = project,
                    northStar = wire.northStar ?: return@get unreadable(),
                    pct = wire.pct ?: return@get unreadable(),
                    pillars = wire.pillars.toImmutableList(),
                    goals = wire.goals.toImmutableList(),
                    next = wire.next.orAbsent(),
                    nextAuto = wire.nextAuto.orAbsent(),
                )
                .ok()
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
            if (wire.api != API_VERSION) return@get Failure.Incompatible(IncompatibleKind.ProtocolMismatch).failed()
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

    /** `POST /api/v1/projects/{project}/jobs/{job}/decision`. */
    public suspend fun decide(project: String, job: String, verdict: OverseerVerdict, note: String = ""): Outcome<Unit> =
        post(project, job, "decision", WireJson.encodeToString(DecisionBody.serializer(), DecisionBody(verdict.wire, note)))

    /** `POST /api/v1/projects/{project}/jobs/{job}/answer`: the person's answer to a job's question. */
    public suspend fun answer(project: String, job: String, option: String, text: String = ""): Outcome<Unit> =
        post(project, job, "answer", WireJson.encodeToString(AnswerBody.serializer(), AnswerBody(option, text)))

    private suspend fun <T> get(
        path: String,
        query: Map<String, String> = emptyMap(),
        decode: (String) -> Outcome<T>,
    ): Outcome<T> =
        net.exchange(
                build = {
                    method = HttpMethod.Get
                    url(pairing.endpoint.baseUrl + path)
                    query.forEach { (name, value) -> parameter(name, value) }
                    bearer()
                },
                readFailure = ::failureOf,
                read = { response -> readJson(response, decode) },
            )
            .flatMap { it }

    private suspend fun post(project: String, job: String, action: String, json: String): Outcome<Unit> {
        val projectPart = segment(project) ?: return Failure.Unexpected().failed()
        val jobPart = segment(job) ?: return Failure.Unexpected().failed()
        return net.exchange(
                build = {
                    method = HttpMethod.Post
                    url("${pairing.endpoint.baseUrl}/api/v1/projects/$projectPart/jobs/$jobPart/$action")
                    bearer()
                    header(X_FACTORY, "1")
                    setBody(TextContent(json, ContentType.Application.Json))
                },
                readFailure = ::failureOf,
                read = { response ->
                    readJson(response) { text ->
                        if (WireJson.decodeFromString(AckWire.serializer(), text).ok) Unit.ok()
                        else Failure.Rejected(response.status.value, tag = WireTag("ok_false")).failed()
                    }
                },
            )
            .flatMap { it }
    }

    private fun HttpRequestBuilder.bearer() {
        header(HttpHeaders.Authorization, "Bearer ${pairing.token.secret}")
        header(HttpHeaders.Accept, ContentType.Application.Json.toString())
    }

    /** A bounded body, decoded; a body that is too large or not the expected JSON is `UnreadableReply`. */
    private suspend fun <T> readJson(response: HttpResponse, decode: (String) -> Outcome<T>): Outcome<T> {
        val bytes = response.bodyAsChannel().readRemaining(MAX_BODY_BYTES + 1).readByteArray()
        if (bytes.size > MAX_BODY_BYTES) return unreadable()
        return try {
            decode(bytes.decodeToString())
        } catch (_: IllegalArgumentException) { // SerializationException is one; its text never leaves here
            unreadable()
        }
    }

    /** 401 means the token was refused (revoked or wrong); every other status keeps the shared mapping. */
    private fun failureOf(response: HttpResponse): Failure? =
        if (response.status.value == 401) Failure.SignIn(SignInWhy.TokenRejected, Redacted.shape(null, 401)) else null

    public companion object {
        /** The only Overseer API version this client reads. */
        public const val API_VERSION: Int = 1

        internal const val X_FACTORY: String = "X-Factory"
        private const val MAX_BODY_BYTES: Long = 8L * 1024 * 1024

        /** One path segment, fully encoded (a `/` stays inside it); null for a name that would move the path. */
        internal fun segment(name: String): String? =
            name.takeIf { it.isNotEmpty() && it != "." && it != ".." }?.encodeURLParameter()

        private fun JsonElement?.orAbsent(): JsonElement? = this?.takeIf { it != JsonNull }

        private fun unreadable(): Outcome<Nothing> = Failure.UnreadableReply().failed()
    }
}
