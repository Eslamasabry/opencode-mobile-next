package io.github.eslamasabry.oc.feature.chat.header.approval

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.engine.requests.consent.ApprovalMode
import io.github.eslamasabry.oc.engine.requests.consent.ApprovalModes
import io.github.eslamasabry.oc.engine.requests.consent.FolderLimits
import io.github.eslamasabry.oc.engine.requests.consent.SessionApproval
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * The per-server approval settings (Flutter `SessionAutoApprovalStore`): one JSON map per saved
 * server under `oc.autoApprove.<profileId>` (format unchanged, so the profile sweep finds it and
 * the Flutter app reads it back). Absent on hosts without durable preferences; the chip is then not
 * offered.
 */
public interface ApprovalStore {
    /** +1 per acknowledged write; readers re-read [settings]. */
    public val revision: StateFlow<Long>

    public fun settings(profile: ProfileId): Map<String, SessionApproval>

    /**
     * Writes one conversation's own setting ([setting] null removes it);
     * [ApprovalModes.SERVER_WIDE] is the "*" entry.
     */
    public suspend fun set(
        profile: ProfileId,
        session: String,
        setting: SessionApproval?,
    ): Outcome<Unit>

    /** The server's folder limits on automatic approval (`oc.autoApproveLimits.<profileId>`); Ask me by default. */
    public fun limits(profile: ProfileId): FolderLimits = FolderLimits()

    /** Saves [limits] for the server; +1 [revision] on success. A host without durable preferences refuses. */
    public suspend fun setLimits(profile: ProfileId, limits: FolderLimits): Outcome<Unit> =
        Outcome.Failed(Failure.StorageRefused())
}

/**
 * The folder limits' stored form, `{"version":1,"outside":"ask"|"approve","tools":[...]}`, under its own key beside
 * the unchanged `oc.autoApprove.<profileId>`. Text that cannot be read reads as Ask me with no tools.
 */
public object FolderLimitsCodec {
    private const val VERSION: Int = 1

    public fun key(profile: ProfileId): String = "oc.autoApproveLimits.${profile.raw}"

    public fun encode(limits: FolderLimits): String = buildJsonObject {
        put("version", VERSION)
        put("outside", if (limits.approveOutside) "approve" else "ask")
        put("tools", JsonArray(limits.tools.map { JsonPrimitive(it) }))
    }
        .toString()

    public fun decode(text: String?): FolderLimits {
        val root = text?.takeIf { it.isNotBlank() }?.let(ApprovalCodec::parse) as? JsonObject
        val current = root?.takeIf { (it["version"] as? JsonPrimitive)?.intOrNull == VERSION }
        return current?.let(::limitsOf) ?: FolderLimits()
    }

    private fun limitsOf(root: JsonObject): FolderLimits {
        val tools = (root["tools"] as? JsonArray).orEmpty()
        val start = FolderLimits(approveOutside = (root["outside"] as? JsonPrimitive)?.contentOrNull == "approve")
        return tools.fold(start) { limits, tool ->
            val name = (tool as? JsonPrimitive)?.takeIf { it.isString }?.content
            name?.let(limits::withTool) ?: limits
        }
    }
}

/**
 * The Flutter wire format, both ways (`SessionAutoApproval.toJson/fromJson`). Unknown or malformed
 * entries are skipped.
 */
public object ApprovalCodec {
    public fun key(profile: ProfileId): String = "oc.autoApprove.${profile.raw}"

    public fun decode(text: String?): Map<String, SessionApproval> {
        if (text.isNullOrBlank()) return emptyMap()
        val root = parse(text) as? JsonObject ?: return emptyMap()
        return buildMap {
            for ((session, value) in root) {
                if (session.isEmpty() || value !is JsonObject) continue
                val mode =
                    when ((value["mode"] as? JsonPrimitive)?.contentOrNull) {
                        "ask" -> ApprovalMode.Ask
                        "autoOnce" -> ApprovalMode.AutoOnce
                        else -> null
                    } ?: continue
                put(
                    session,
                    SessionApproval(
                        mode,
                        (value["inheritToChildren"] as? JsonPrimitive)?.booleanOrNull == true,
                    ),
                )
            }
        }
    }

    public fun encode(settings: Map<String, SessionApproval>): String = buildJsonObject {
        for ((session, s) in settings) {
            put(
                session,
                buildJsonObject {
                    put("mode", if (s.mode == ApprovalMode.AutoOnce) "autoOnce" else "ask")
                    put("inheritToChildren", s.inheritToChildren)
                },
            )
        }
    }
        .toString()

    /**
     * Parsing a stored string is not suspend code; a corrupt value reads as no settings (Dart
     * catches the same).
     */
    @Suppress("TooGenericExceptionCaught")
    internal fun parse(text: String) =
        try {
            Json.parseToJsonElement(text)
        } catch (_: IllegalArgumentException) {
            null
        }
}

/**
 * The permission asks this conversation's connection holds, and the one write that answers one
 * "once".
 */
public interface ApprovalPort {
    /**
     * Waiting permission asks of this conversation's connection (all sessions; the sweep filters).
     */
    public val waiting: StateFlow<List<PermissionRequest>>

    /** Answers [id] "Allow once" through the same write path as a tap on the card. */
    public suspend fun allowOnce(id: RequestId): Outcome<Unit>

    /**
     * Applies a saved choice to tools that may already be running; server policies are read back.
     */
    public suspend fun syncPermissions(): Outcome<Unit> = Outcome.Ok(Unit)
    /** Carries the exact ask the policy reviewed across any parent lookup or transport await. */
    public suspend fun allowOnce(request: PermissionRequest): Outcome<Unit> = allowOnce(request.id)

    /** The session's parent, when the connection knows it (sub-agent inheritance). */
    public fun parentOf(session: SessionId): SessionId? = null

    /** The folder of [session]'s top conversation (`Session.directory`); null while a parent or it is unknown. */
    public fun folderOf(session: SessionId): String? = null
}

/**
 * The host's approval store, if it has durable preferences (Android binds one; desktop and tests
 * may not).
 */
@dev.zacsweers.metro.ContributesTo(dev.zacsweers.metro.AppScope::class)
public interface ApprovalBindings {
    @dev.zacsweers.metro.Multibinds(allowEmpty = true) public val approvalStores: Set<ApprovalStore>
}

/** No connection: nothing waits, nothing is answered. */
public object NoApprovals : ApprovalPort {
    override val waiting: StateFlow<List<PermissionRequest>> =
        kotlinx.coroutines.flow.MutableStateFlow(emptyList())

    override suspend fun allowOnce(id: RequestId): Outcome<Unit> = Outcome.Ok(Unit)
}
