package io.github.eslamasabry.oc.protocol.overseer

import kotlinx.collections.immutable.ImmutableList
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * Overseer API v1 answers. The top-level fields are the frozen contract; the items of the lists (pillars, goals, seats,
 * queue, jobs, events, …) have no frozen shape yet, so they are handed on as JSON for the first screen to read. A later
 * slice types them once the server freezes them.
 */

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

// ---- wire shapes (internal; the public types above are what callers see)

@Serializable
internal class GoalsWire(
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
internal class WorkBoardWire(
    @SerialName("active_seats") val activeSeats: List<JsonElement> = emptyList(),
    val queue: List<JsonElement> = emptyList(),
    @SerialName("waiting_on_people") val waitingOnPeople: List<JsonElement> = emptyList(),
    @SerialName("open_alarms") val openAlarms: List<JsonElement> = emptyList(),
)

@Serializable
internal class StateWire(
    val api: Int,
    val revision: Long,
    val daemon: Boolean,
    val health: String,
    val summary: String = "",
    val projects: List<JsonElement> = emptyList(),
    val jobs: List<JsonElement> = emptyList(),
    val events: List<JsonElement> = emptyList(),
)

@Serializable internal class AckWire(val ok: Boolean)

@Serializable internal class DecisionBody(val verdict: String, val note: String)

@Serializable internal class AnswerBody(val option: String, val text: String)
