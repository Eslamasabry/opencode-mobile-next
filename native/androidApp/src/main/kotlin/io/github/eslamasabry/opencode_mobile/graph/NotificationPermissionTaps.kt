package io.github.eslamasabry.opencode_mobile.graph

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.data.kv.PrefValue
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.domain.facet
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.protocol.paseo.requests.PermissionRevisionGateway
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
    val token: String,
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
            listOf(key, token, profile, fingerprint, session, request, digest).all {
                it.isNotBlank() && it.length <= MAX_FIELD
            } &&
                decisions.isNotEmpty() &&
                decisions.all { it in DECISIONS }

    companion object {
        const val MAX_FIELD = 512
        const val ALLOW = "allow"
        const val DENY = "deny"
        val DECISIONS = setOf(ALLOW, DENY)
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
    gateway.facet<PermissionRevisionGateway>()?.permissionRevision(request.sessionId, request.id) ?: Outcome.Ok(null)

/**
 * The persisted answer records of the permission alerts now in the shade, one key per profile
 * (`oc.notificationPermissionTaps.<profileId>`, registered with ProfileScope, so a profile deletion sweeps it).
 * Writes go through the profile's writer lane as one atomic compare-and-set.
 */
@SingleIn(AppScope::class)
@Inject
class NotificationPermissionTaps(private val stores: PreviewStores) {
    private fun raw(profile: String): String? = (stores.prefs.get(PREFIX + profile) as? PrefValue.Str)?.value

    /**
     * Written and acknowledged before the buttons are shown; false leaves the alert with Open only. A new post for the
     * same alert key or token retires the record it supersedes; at most [MAX_POSTS] records stay per profile.
     */
    internal suspend fun remember(record: PermissionTapRecord): Boolean {
        if (!record.valid || !writable(record.profile)) return false
        repeat(ATTEMPTS) {
            val current = raw(record.profile)
            val kept =
                (decode(current).filterNot { it.key == record.key || it.token == record.token } + record)
                    .takeLast(MAX_POSTS)
            when (val done = cas(record.profile, current, encode(kept))) {
                is Outcome.Failed -> return false
                is Outcome.Ok -> if (done.value) return true
            }
        }
        return false
    }

    /**
     * Claims the one decision this tap names: the record leaves the store in the same compare-and-set, so racing taps
     * send at most one decision and a consumed, blank, tampered or legacy record authorizes nothing.
     */
    internal suspend fun claim(profile: String, token: String, decision: String): PermissionTapRecord? {
        if (profile.isBlank() || token.isBlank() || decision !in PermissionTapRecord.DECISIONS) return null
        if (!writable(profile)) return null
        repeat(ATTEMPTS) {
            val current = raw(profile)
            val records = decode(current)
            val record = records.singleOrNull { it.token == token } ?: return null
            if (record.profile != profile || decision !in record.decisions) return null
            val kept = records.filterNot { it.token == token }
            when (val done = cas(profile, current, if (kept.isEmpty()) null else encode(kept))) {
                is Outcome.Failed -> return null
                is Outcome.Ok -> if (done.value) return record
            }
        }
        return null
    }

    /** Retires the record of an alert that left the shade (answered in the app or elsewhere). */
    internal suspend fun retire(profile: String, key: String) {
        if (!writable(profile)) return
        repeat(ATTEMPTS) {
            val current = raw(profile) ?: return
            val records = decode(current)
            if (records.none { it.key == key }) return
            val kept = records.filterNot { it.key == key }
            when (val done = cas(profile, current, if (kept.isEmpty()) null else encode(kept))) {
                is Outcome.Failed -> return
                is Outcome.Ok -> if (done.value) return
            }
        }
    }

    private suspend fun writable(profile: String): Boolean {
        val id = ProfileId(profile)
        if (stores.warm() !is Outcome.Ok) return false
        return stores.lanes.forProfile(id).isAdmitting && stores.profiles.profile(id) != null
    }

    private suspend fun cas(profile: String, expected: String?, next: String?): Outcome<Boolean> =
        stores.prefs.compareAndSet(stores.lanes.forProfile(ProfileId(profile)), PREFIX + profile, expected, next)

    companion object {
        const val PREFIX: String = "oc.notificationPermissionTaps."
        private const val MAX_POSTS = 16
        private const val ATTEMPTS = 3

        private fun decode(raw: String?): List<PermissionTapRecord> {
            val array =
                try {
                    raw?.let(::JSONArray)
                } catch (_: JSONException) {
                    null
                } ?: return emptyList()
            return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::record) }
        }

        /** Anything that does not read back exactly authorizes nothing (a tampered or truncated store). */
        private fun record(row: JSONObject): PermissionTapRecord? {
            fun field(name: String): String? = (row.opt(name) as? String)?.takeIf { it.isNotBlank() }
            val list = row.optJSONArray("decisions") ?: return null
            val decisions = (0 until list.length()).map { list.opt(it) as? String ?: return null }.toSet()
            return PermissionTapRecord(
                    key = field("key") ?: return null,
                    token = field("token") ?: return null,
                    profile = field("profile") ?: return null,
                    fingerprint = field("fingerprint") ?: return null,
                    directory = field("directory"),
                    workspace = field("workspace"),
                    session = field("session") ?: return null,
                    request = field("request") ?: return null,
                    digest = field("digest") ?: return null,
                    decisions = decisions,
                )
                .takeIf { it.valid }
        }

        private fun encode(records: List<PermissionTapRecord>): String =
            JSONArray()
                .apply {
                    for (record in records) {
                        put(
                            JSONObject()
                                .put("key", record.key)
                                .put("token", record.token)
                                .put("profile", record.profile)
                                .put("fingerprint", record.fingerprint)
                                .put("directory", record.directory ?: JSONObject.NULL)
                                .put("workspace", record.workspace ?: JSONObject.NULL)
                                .put("session", record.session)
                                .put("request", record.request)
                                .put("digest", record.digest)
                                .put("decisions", JSONArray(record.decisions.toList()))
                        )
                    }
                }
                .toString()
    }
}
