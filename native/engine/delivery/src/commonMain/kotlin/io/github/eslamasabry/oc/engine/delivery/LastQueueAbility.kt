package io.github.eslamasabry.oc.engine.delivery

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.failed
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.data.kv.KeyValueStore
import io.github.eslamasabry.oc.core.data.kv.string
import io.github.eslamasabry.oc.core.data.lane.WriterLanes
import io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueue
import io.github.eslamasabry.oc.engine.delivery.queue.QueueRefusal
import io.github.eslamasabry.oc.engine.delivery.queue.QueuedPrompt

/**
 * B-500: whether a saved server's last connection said it keeps prompts sent while offline
 * (`oc.queuesOffline.<profileId>`). Read only to decide whether a send with no connection at all may wait in the
 * queue; a server never connected has nothing saved, and such a send is refused as before.
 */
public object LastQueueAbility {
    public const val PREFIX: String = "oc.queuesOffline."

    private const val YES = "yes"
    private const val NO = "no"

    public fun read(store: KeyValueStore, profile: ProfileId): Boolean = store.string(PREFIX + profile.raw) == YES

    /** Saves what a connected server said, on that server's own lane (closed when the server is removed). */
    internal suspend fun remember(store: KeyValueStore, lanes: WriterLanes, profile: ProfileId, queues: Boolean) {
        val key = PREFIX + profile.raw
        val value = if (queues) YES else NO
        if (store.string(key) == value) return
        store.commit(lanes.forProfile(profile)) { putString(key, value) }
    }
}

/**
 * B-500: a prompt typed while its server has no connection at all waits in the app's one queue, exactly as
 * PromptDelivery's offline step queues one (dispatch marker unset); the server's own connection sends it once when it
 * opens. Commands never wait. The caller has checked [LastQueueAbility]. Ok carries the entry's id.
 */
public suspend fun OfflineQueue.queueWithoutConnection(request: SendRequest): Outcome<String> {
    val kind =
        if (request.promptOnly || request.attachments.isNotEmpty()) TypedKind.Prompt
        else TypedKind.of(request.typedText.trim())
    if (kind !is TypedKind.Prompt) return Failure.Network(NetworkWhy.Offline).failed()
    var id = ""
    val queued =
        queueNew { fresh, now ->
            id = fresh
            QueuedPrompt(
                id = fresh,
                profileId = request.ref.profileId,
                sessionId = request.ref.sessionId,
                text = request.text,
                attachments = request.attachments,
                mentions = request.mentions,
                modelProviderId = request.model?.model?.providerId,
                modelId = request.model?.model?.modelId,
                agent = request.agent,
                variant = request.model?.variant,
                createdAt = now,
                dispatchedAt = null,
            )
        }
    return when (queued) {
        is Outcome.Failed -> queued
        is Outcome.Ok ->
            when (queued.value) {
                null -> id.ok()
                QueueRefusal.Closed -> Failure.Refused(RefusalReason.ProfileClosing).failed()
                QueueRefusal.TooLarge,
                QueueRefusal.NoRoom,
                QueueRefusal.DuplicateId -> Failure.Refused(RefusalReason.OfflineQueueFull).failed()
            }
    }
}
