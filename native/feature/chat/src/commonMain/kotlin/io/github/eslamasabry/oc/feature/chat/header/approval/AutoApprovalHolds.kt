package io.github.eslamasabry.oc.feature.chat.header.approval

import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.engine.requests.consent.FolderLimits
import io.github.eslamasabry.oc.engine.requests.consent.HoldReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Which waiting asks the folder limits kept for the person under Auto-approve, and why, so the card can say it. Both
 * sweeps (the chip's and the connection's) write here, like [AutoApprovalRecords]. Memory only, and only while the
 * server's connection is live ([retain]); a path or a command it holds is never logged or saved.
 */
public object AutoApprovalHolds {
    private data class Key(val profile: ProfileId, val request: RequestId)

    private val entries = MutableStateFlow<Map<Key, HoldReason>>(emptyMap())
    private val version = MutableStateFlow(0L)

    /** +1 per change, so an open card updates. */
    public val revision: StateFlow<Long> get() = version

    /** Records why [request] waits ([reason] null: it is not held). */
    public fun put(profile: ProfileId, request: RequestId, reason: HoldReason?) {
        val key = Key(profile, request)
        if (entries.value[key] == reason) return
        entries.update { all -> if (reason == null) all - key else all + (key to reason) }
        version.update { it + 1 }
    }

    public fun of(profile: ProfileId, request: RequestId): HoldReason? = entries.value[Key(profile, request)]

    /** Judges [request] by the server's [limits] in [folder] and records the outcome; true keeps it for the person. */
    public fun judge(profile: ProfileId, request: PermissionRequest, folder: String?, limits: FolderLimits): Boolean {
        val reason = FolderLimits.judge(request, folder, limits)
        put(profile, request.id, reason)
        return reason != null
    }

    /** Forgets the holds of [profile] whose asks no longer wait under an automatic mode. */
    public fun keepOnly(profile: ProfileId, requests: Set<RequestId>) {
        drop { it.profile == profile && it.request !in requests }
    }

    /** Drops the holds of every server whose connection is not live any more (closed, or the server removed). */
    public fun retain(live: Set<ProfileId>) {
        drop { it.profile !in live }
    }

    private fun drop(gone: (Key) -> Boolean) {
        var dropped = false
        entries.update { all -> all.filterKeys { !gone(it) }.also { dropped = it.size != all.size } }
        if (dropped) version.update { it + 1 }
    }
}
