package io.github.eslamasabry.opencode_mobile.graph

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.data.kv.PrefValue
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.protocol.paseo.gateway.paseoPermissionRevision
import kotlinx.serialization.json.JsonObject
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * What one posted permission alert may answer after Android killed the app (B-AGENT-031, B-CHAT-074, B-STATE-060):
 * the post's key and token, the saved profile's fingerprint, the bound location, the session and request ids, an
 * opaque digest of the reviewed request and the decisions its buttons offered. No request content is stored.
 */
internal data class PermissionTapRecord(
    val key: String,
    /** The post's one-use action nonce (stored as `token`); it names a post, it is no credential. */
    val nonce: String,
    val profile: String,
    val fingerprint: String,
    val directory: String?,
    val workspace: String?,
    val session: String,
    val request: String,
    val digest: String,
    val decisions: Set<String>,
) {
    val valid: Boolean
        get() =
            listOf(key, nonce, profile, fingerprint, session, request, digest).all {
                it.isNotBlank() && it.length <= MAX_FIELD
            } &&
                decisions.isNotEmpty() &&
                decisions.all { it in DECISIONS }

    companion object {
        const val MAX_FIELD = 512
        val DECISIONS = setOf("allow", "deny")
    }
}

/**
 * The opaque digest of a reviewed permission: everything the person was shown and the backend's own revision of it
 * (Paseo's canonical request), so a same-id change (other input, other choices) never matches the old tap.
 */
internal fun permissionTapDigest(request: PermissionRequest, revision: String?): String =
    widgetDigest(
        buildString {
            append(request.id.raw).append('\u0000')
            append(request.sessionId.raw).append('\u0000')
            append(request.permission).append('\u0000')
            append(request.patterns.joinToString("\u0001")).append('\u0000')
            append(request.always.joinToString("\u0001")).append('\u0000')
            append(request.tool?.callId.orEmpty()).append('\u0000')
            append(request.tool?.messageId?.raw.orEmpty()).append('\u0000')
            append(request.canAlwaysAllow).append('\u0000')
            append(request.message.orEmpty()).append('\u0000')
            append(JsonObject(request.metadata.entries.sortedBy { it.key }.associate { it.key to it.value }))
            append('\u0000').append(revision.orEmpty())
        }
    )

/** The backend's revision of [request] on [gateway] now; null where the backend keeps none (OpenCode 2). */
internal suspend fun permissionTapRevision(gateway: ServerGateway, request: PermissionRequest): Outcome<String?> =
    gateway.paseoPermissionRevision(request.sessionId, request.id) ?: Outcome.Ok(null)

/** OS components and the alert hub reach the records through the graph. */
@ContributesTo(AppScope::class)
interface NotificationPermissionTapAccessors {
    val permissionTaps: NotificationPermissionTaps
}

/**
 * The persisted answer records of the permission alerts now in the shade, one key per profile
 * (`oc.notificationPermissionTaps.<profileId>`, registered with ProfileScope, so a profile deletion sweeps it).
 * Every write is one atomic compare-and-set in the profile's writer lane.
 */
@SingleIn(AppScope::class)
@Inject
class NotificationPermissionTaps(private val stores: PreviewStores) {
    private fun raw(profile: String): String? = (stores.prefs.get(PREFIX + profile) as? PrefValue.Str)?.value

    /**
     * Written and acknowledged before the buttons are shown; false leaves the alert with Open only. A new post for the
     * same alert key or token retires the record it supersedes; at most [MAX_POSTS] records stay per profile.
     */
    internal suspend fun remember(record: PermissionTapRecord): Boolean =
        record.valid &&
            writable(record.profile) &&
            update(record.profile) { records ->
                (records.filterNot { it.key == record.key || it.nonce == record.nonce } + record).takeLast(MAX_POSTS)
            } != null

    /**
     * Claims the one decision this tap names: the record leaves the store in the same compare-and-set, so racing taps
     * send at most one decision and a consumed, blank, tampered or legacy record authorizes nothing.
     */
    internal suspend fun claim(profile: String, token: String, decision: String): PermissionTapRecord? {
        if (token.isBlank() || decision !in PermissionTapRecord.DECISIONS || !writable(profile)) return null
        val before =
            update(profile) { records ->
                records
                    .singleOrNull { it.nonce == token }
                    ?.takeIf { it.profile == profile && decision in it.decisions }
                    ?.let { found -> records.filterNot { it.nonce == found.nonce } }
            }
        return before?.singleOrNull { it.nonce == token }
    }

    /** Retires the record of an alert that left the shade (answered in the app or elsewhere). */
    internal suspend fun retire(profile: String, key: String) {
        if (!writable(profile)) return
        update(profile) { records -> records.filterNot { it.key == key }.takeIf { it.size != records.size } }
    }

    private suspend fun writable(profile: String): Boolean {
        if (profile.isBlank() || stores.warm() !is Outcome.Ok) return false
        val id = ProfileId(profile)
        return stores.lanes.forProfile(id).isAdmitting && stores.profiles.profile(id) != null
    }

    /**
     * One atomic read-modify-write of [profile]'s records: [change] null changes nothing. The records before the
     * write when it was acknowledged; null when nothing changed, the store refused or it kept changing underneath.
     */
    private suspend fun update(
        profile: String,
        change: (List<PermissionTapRecord>) -> List<PermissionTapRecord>?,
    ): List<PermissionTapRecord>? {
        var result: Attempt = Attempt.Retry
        var attempts = 0
        while (result == Attempt.Retry && attempts < ATTEMPTS) {
            attempts++
            result = attempt(profile, change)
        }
        return (result as? Attempt.Done)?.before
    }

    private suspend fun attempt(
        profile: String,
        change: (List<PermissionTapRecord>) -> List<PermissionTapRecord>?,
    ): Attempt {
        val current = raw(profile)
        val before = decode(current)
        val after = change(before) ?: return Attempt.Stop
        val lane = stores.lanes.forProfile(ProfileId(profile))
        val next = if (after.isEmpty()) null else encode(after)
        val done = stores.prefs.compareAndSet(lane, PREFIX + profile, current, next)
        return when {
            done !is Outcome.Ok -> Attempt.Stop
            done.value -> Attempt.Done(before)
            else -> Attempt.Retry
        }
    }

    private sealed interface Attempt {
        data object Retry : Attempt

        data object Stop : Attempt

        data class Done(val before: List<PermissionTapRecord>) : Attempt
    }

    companion object {
        const val PREFIX: String = "oc.notificationPermissionTaps."
        private const val MAX_POSTS = 16
        private const val ATTEMPTS = 3
        private val REQUIRED = listOf("key", "token", "profile", "fingerprint", "session", "request", "digest")

        private fun decode(raw: String?): List<PermissionTapRecord> {
            val array =
                try {
                    raw?.let(::JSONArray)
                } catch (_: JSONException) {
                    null
                }
            return if (array == null) emptyList()
            else (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::record) }
        }

        /** Anything that does not read back exactly authorizes nothing (a tampered or truncated store). */
        private fun record(row: JSONObject): PermissionTapRecord? {
            fun field(name: String): String? = (row.opt(name) as? String)?.takeIf { it.isNotBlank() }
            val list = row.optJSONArray("decisions")
            val decisions = list?.let { (0 until it.length()).map { index -> it.opt(index) as? String } }
            val values = REQUIRED.map(::field)
            if (decisions == null || decisions.any { it == null } || values.any { it == null }) return null
            return PermissionTapRecord(
                    key = values[0].orEmpty(),
                    nonce = values[1].orEmpty(),
                    profile = values[2].orEmpty(),
                    fingerprint = values[3].orEmpty(),
                    directory = field("directory"),
                    workspace = field("workspace"),
                    session = values[4].orEmpty(),
                    request = values[5].orEmpty(),
                    digest = values[6].orEmpty(),
                    decisions = decisions.filterNotNull().toSet(),
                )
                .takeIf { it.valid }
        }

        private fun encode(records: List<PermissionTapRecord>): String =
            JSONArray(
                    records.map { record ->
                        JSONObject()
                            .put("key", record.key)
                            .put("token", record.nonce)
                            .put("profile", record.profile)
                            .put("fingerprint", record.fingerprint)
                            .put("directory", record.directory ?: JSONObject.NULL)
                            .put("workspace", record.workspace ?: JSONObject.NULL)
                            .put("session", record.session)
                            .put("request", record.request)
                            .put("digest", record.digest)
                            .put("decisions", JSONArray(record.decisions.toList()))
                    }
                )
                .toString()
    }
}
