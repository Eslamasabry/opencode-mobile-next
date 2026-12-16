package io.github.eslamasabry.oc.feature.chat.header.approval

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.SessionPermissionModeGateway
import io.github.eslamasabry.oc.core.domain.facet
import io.github.eslamasabry.oc.core.model.PermissionReply
import io.github.eslamasabry.oc.core.model.SessionStatus
import io.github.eslamasabry.oc.engine.connection.ConnectionGraph
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.engine.requests.AnswerPhase
import io.github.eslamasabry.oc.engine.requests.PendingRequest
import io.github.eslamasabry.oc.engine.requests.RequestAnswer
import io.github.eslamasabry.oc.engine.requests.consent.ApprovalModes
import io.github.eslamasabry.oc.engine.requests.consent.AutoApprovalSweep
import io.github.eslamasabry.oc.engine.requests.consent.PermissionInvitationAuthority
import io.github.eslamasabry.oc.feature.chat.world.ChatGraphAccessors
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * Codex chat-header #4 (B-AGENT-225): a saved "Auto" or "Approve everything" keeps working while
 * the server stays connected, also when no chat is open (Flutter answers at connection scope). One
 * sweep per live connection, over every waiting permission ask and every change of the saved modes.
 * It answers through the same idempotent write as the chip's own sweep (`answerNow`), so both
 * running at once answer an ask once.
 */
public class ConnectionAutoApprovals(
    private val registry: ConnectionRegistry,
    private val store: ApprovalStore,
    private val clock: Clock,
    private val invitations: PermissionInvitationAuthority? = null,
) {
    private var started = false

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    public fun start() {
        if (started) return
        started = true
        // The automatic-approval record lives as long as its connection (it is cleared with it).
        registry.appScope.launch(registry.mainContext) {
            registry.live.collect { graphs ->
                AutoApprovalRecords.retain(graphs.keys)
                AutoApprovalHolds.retain(graphs.keys)
            }
        }
        registry.appScope.launch(registry.mainContext) {
            registry.live
                .flatMapLatest { graphs -> merge(*graphs.values.map(::sweep).toTypedArray()) }
                .collect()
        }
    }

    private fun sweep(graph: ConnectionGraph): Flow<Unit> {
        val services = graph as? ChatGraphAccessors ?: return emptyFlow()
        val engine = services.chatRequests.engine
        val gateway = services.chatGateway
        val profile = graph.profile.id
        val parents = MutableStateFlow<Map<SessionId, SessionId?>>(emptyMap())
        // Each session's own folder (Session.directory), read with its parent; a folder learnt later sweeps again.
        val folders = MutableStateFlow<Map<SessionId, String?>>(emptyMap())
        val modes = gateway.facet<SessionPermissionModeGateway>()
        val automatic = { session: SessionId ->
            ApprovalModes.effective(store.settings(profile), session) { parents.value[it] }.automatic
        }
        // OpenCode 2 runs its own rules for an automatic session only while no tool is listed: a listed tool must
        // reach the app to be asked about.
        modes?.setAutomaticApprovalResolver { session ->
            automatic(session) && store.limits(profile).tools.isEmpty()
        }
        var revision: Long? = null
        val sweep =
            AutoApprovalSweep(
                automatic = automatic,
                holds = { request ->
                    val folder = topFolder(request.sessionId, parents.value, folders.value)
                    AutoApprovalHolds.judge(profile, request, folder, store.limits(profile))
                },
                reply = { request ->
                    engine.answerNow(
                        request.id,
                        RequestAnswer.Permission(PermissionReply.Once),
                        PendingRequest.Permission(request),
                    )
                },
                clock = clock,
                onRecorded = { AutoApprovalRecords.add(profile, it) },
            )
        return combine(
                engine.pending,
                store.revision,
                gateway.capabilities,
                invitations?.revision ?: flowOf(0L),
                folders,
            ) { all, _, _, _, _ ->
                all
            }
            .onEach { all ->
                if (!gateway.capabilities.value.permissionRequests) return@onEach
                val modeChanged = revision != store.revision.value
                revision = store.revision.value
                val asks =
                    all.filterIsInstance<PendingRequest.Permission>()
                        .filter { it.phase == AnswerPhase.Waiting }
                        .map { it.request }
                val unresolved = HashSet<SessionId>()
                for (ask in asks) {
                    // A child inherits its parent's mode: its parents are read before the mode is
                    // decided.
                    var current: SessionId? = ask.sessionId
                    var depth = 0
                    while (current != null && current !in parents.value && depth < 8) {
                        val read = gateway.session(current)
                        if (read !is Outcome.Ok) break
                        parents.value = parents.value + (current to read.value.parentId)
                        folders.value = folders.value + (current to read.value.directory)
                        current = read.value.parentId
                        depth++
                    }
                    if (current != null && current !in parents.value) unresolved += ask.sessionId
                }
                // An ask that no longer waits under an automatic mode is not held: its card is the plain one.
                AutoApprovalHolds.keepOnly(profile, asks.filter { automatic(it.sessionId) }.map { it.id }.toSet())
                if (modeChanged && modes != null) {
                    // Server-wide changes also reach running conversations with no currently
                    // visible permission card.
                    // A failed inventory is not an empty inventory; the open header synchronizes
                    // its own session too.
                    val statuses = gateway.sessionStatuses()
                    if (statuses is Outcome.Ok) {
                        val ids =
                            statuses.value
                                .filterValues {
                                    it == SessionStatus.Busy || it == SessionStatus.Retry
                                }
                                .keys +
                                asks.map { it.sessionId } +
                                store
                                    .settings(profile)
                                    .keys
                                    .filter { it != ApprovalModes.SERVER_WIDE }
                                    .map(::SessionId)
                        for (session in ids.distinct()) {
                            var current: SessionId? = session
                            var depth = 0
                            while (current != null && current !in parents.value && depth < 8) {
                                val read = gateway.session(current)
                                if (read !is Outcome.Ok) break
                                parents.value = parents.value + (current to read.value.parentId)
                                folders.value = folders.value + (current to read.value.directory)
                                current = read.value.parentId
                                depth++
                            }
                            modes.syncSessionPermissions(session)
                        }
                    }
                }
                engine.observeInvitations(invitations?.forProfile(profile)) { session ->
                    // If inheritance could not be read, omit the invitation rather than guess a
                    // mode.
                    session in unresolved ||
                        session !in parents.value ||
                        ApprovalModes.effective(store.settings(profile), session) {
                                parents.value[it]
                            }
                            .automatic
                }
                sweep.sweep(asks)
            }
            .map {}
    }
}

/**
 * The folder of [session]'s top conversation: its parents are walked to the top (bounded) and the top's own folder is
 * taken. Null while any parent or the folder is unknown, so the folder limits ask.
 */
internal fun topFolder(
    session: SessionId,
    parents: Map<SessionId, SessionId?>,
    folders: Map<SessionId, String?>,
): String? {
    var current = session
    var steps = 0
    while (steps < MAX_PARENT_WALK && current in parents) {
        current = parents[current] ?: break
        steps++
    }
    val top = current.takeIf { it in parents && parents[it] == null }
    return top?.let { folders[it] }?.takeIf { it.isNotBlank() }
}

private const val MAX_PARENT_WALK = 9
