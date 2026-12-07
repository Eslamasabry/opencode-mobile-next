package io.github.eslamasabry.oc.engine.delivery

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.common.pace.Visibility
import io.github.eslamasabry.oc.core.domain.LinkAsk
import io.github.eslamasabry.oc.core.domain.LinkEndReason
import io.github.eslamasabry.oc.core.domain.LinkEndWho
import io.github.eslamasabry.oc.core.domain.RunRecoveryGateway
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.domain.events.GatewayEvents
import io.github.eslamasabry.oc.core.model.StreamStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

/** App visibility, independent of whether background work still watches the connection. */
public fun interface RunRecoveryVisibility {
    public fun state(): StateFlow<Visibility>
}

@ContributesTo(AppScope::class)
public interface RunRecoveryBindings {
    @Multibinds(allowEmpty = true) public val runRecoveryVisibility: Set<RunRecoveryVisibility>
}

/**
 * One connection-owned reader. The finite tier waits are cancelled by progress, idle or hiding; no polling loop.
 * Reconnects and tier checks coalesce in a conflated channel on the existing delivery reconcile lane.
 */
internal class RunReconciler(
    private val recovery: RunRecoveryGateway,
    private val events: GatewayEvents,
    private val visible: StateFlow<Visibility>,
    private val now: () -> Long,
    private val scope: CoroutineScope,
    private val lane: CoroutineContext,
    private val checked: (SessionId, Boolean?) -> Unit = { _, _ -> },
) {
    private data class Run(val at: Long, val tier: Int = -1, val generation: Int = -1)
    private val runs = MutableStateFlow<Map<SessionId, Run>>(emptyMap())
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private var lastEventAt: Long? = null

    init {
        scope.launch(lane) {
            events.all.collect {
                lastEventAt = now()
                observe(it.event)
            }
        }
        scope.launch(lane) {
            combine(visible, events.status, events.connects) { v, s, n -> Triple(v, s, n) }
                .collectLatest { (v, s, generation) ->
                    if (v != Visibility.Foreground || s != StreamStatus.Connected) return@collectLatest
                    requests.trySend(Unit)
                    requests.receiveAsFlow().collect {
                        val at = now()
                        val snapshot = runs.value.filterValues { run ->
                            run.generation != generation || STEPS.indexOfLast { at - run.at >= it } > run.tier
                        }
                        if (snapshot.isEmpty()) return@collect
                        runs.value = runs.value.mapValues { (id, run) ->
                            if (id !in snapshot) run else run.copy(
                                generation = generation,
                                tier = maxOf(run.tier, STEPS.indexOfLast { at - run.at >= it }),
                            )
                        }
                        val started = now()
                        val result = withTimeoutOrNull(RUN_CHECK_MS) { recovery.reconcileRuns(snapshot.keys) }
                        val took = now() - started
                        if (visible.value != Visibility.Foreground) return@collect
                        if (result is Outcome.Failed && result.failure == io.github.eslamasabry.oc.core.common.Failure.Refused(io.github.eslamasabry.oc.core.common.RefusalReason.StaleScope)) return@collect
                        if (result !is Outcome.Ok) {
                            val check = checkFailed(result as? Outcome.Failed, took)
                            recovery.noteLinkEnd(check)
                            snapshot.keys.forEach { checked(it, null) }
                            val recent = lastEventAt?.let { now() - it in 0 until RECENT_EVENT_MS } == true
                            if (!recent) {
                                recovery.noteLinkEnd(check.copy(who = LinkEndWho.AppDecision, atMs = now()))
                                recovery.reconnectAfterRunCheck()
                            }
                        } else {
                            snapshot.keys.forEach { id ->
                                checked(id, result.value[id] == io.github.eslamasabry.oc.core.model.SessionStatus.Busy ||
                                    result.value[id] == io.github.eslamasabry.oc.core.model.SessionStatus.Retry)
                            }
                        }
                    }
                }
        }
        scope.launch(lane) {
            combine(visible, events.status, runs) { v, s, r -> Triple(v, s, r) }
                .collectLatest { (v, s, snapshot) ->
                    if (v != Visibility.Foreground || s != StreamStatus.Connected || snapshot.isEmpty()) return@collectLatest
                    val next = snapshot.values.minOfOrNull { run -> STEPS.getOrNull(run.tier + 1)?.plus(run.at) ?: Long.MAX_VALUE }
                        ?: return@collectLatest
                    if (next == Long.MAX_VALUE) return@collectLatest
                    delay((next - now()).coerceAtLeast(0))
                    requests.trySend(Unit)
                    // The reader advances the tier before suspending for I/O. Wait for that state change instead of
                    // rearming an already-due timer while the single reader is occupied.
                    runs.first { it != snapshot }
                }
        }
    }

    private fun observe(event: GatewayEvent) {
        val id = when (event) {
            is GatewayEvent.RunStarted -> event.sessionId
            is GatewayEvent.RunRetrying -> event.sessionId
            is GatewayEvent.RunEnded -> event.sessionId
            is GatewayEvent.PartDelta -> event.sessionId
            is GatewayEvent.PartUpserted -> SessionId(event.part.sessionId)
            else -> return
        }
        when (event) {
            is GatewayEvent.RunEnded -> runs.value -= id
            is GatewayEvent.RunStarted, is GatewayEvent.RunRetrying -> runs.value += id to (runs.value[id]?.copy(at = now()) ?: Run(now()))
            else -> if (id in runs.value) runs.value += id to runs.value.getValue(id).copy(at = now())
        }
    }

    /** Why the status check failed: the server's answer, or no answer within the app's own limit ([failed] null). */
    private fun checkFailed(failed: Outcome.Failed?, took: Long): LinkEndReason =
        if (failed == null)
            LinkEndReason.of(
                recovery.linkKind, LinkAsk.StatusCheck, "no answer in ${RUN_CHECK_MS}ms", took,
                LinkEndWho.AppTimeout, now(),
            )
        else LinkEndReason.failed(recovery.linkKind, LinkAsk.StatusCheck, failed.failure, took, now())

    fun running(id: SessionId, busy: Boolean) {
        scope.launch(lane) {
            if (!busy) runs.value -= id
            else if (id !in runs.value) runs.value += id to Run(now())
        }
    }

    private companion object {
        val STEPS = listOf(60_000L, 300_000L, 900_000L)
        const val RECENT_EVENT_MS = 15_000L
        const val RUN_CHECK_MS = 10_000L
    }
}
