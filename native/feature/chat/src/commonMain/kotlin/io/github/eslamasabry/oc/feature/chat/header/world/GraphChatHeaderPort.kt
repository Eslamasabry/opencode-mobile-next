package io.github.eslamasabry.oc.feature.chat.header.world

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.domain.ServerOperationsGateway
import io.github.eslamasabry.oc.core.domain.SessionPermissionModeGateway
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.domain.facet
import io.github.eslamasabry.oc.core.model.PermissionReply
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.engine.connection.ConnectionGraph
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.engine.requests.AnswerPhase
import io.github.eslamasabry.oc.engine.requests.PendingRequest
import io.github.eslamasabry.oc.engine.requests.RequestAnswer
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalPort
import io.github.eslamasabry.oc.feature.chat.header.approval.topFolder
import io.github.eslamasabry.oc.feature.chat.header.freemodel.FreeModelFacts
import io.github.eslamasabry.oc.feature.chat.world.ChatGraphAccessors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Production [ChatHeaderPorts]: each port reads the conversation's own connection graph (ADR §9.1).
 */
@Inject
@ContributesBinding(AppScope::class)
public class GraphChatHeaderPorts(
    private val registry: ConnectionRegistry,
    private val dispatchers: io.github.eslamasabry.oc.core.common.AppDispatchers,
    private val importFiles:
        Set<io.github.eslamasabry.oc.engine.agents.sessionimport.SessionImportFiles>,
    private val context: io.github.eslamasabry.oc.engine.settings.context.ContextUsageHistory,
    storages: Set<io.github.eslamasabry.oc.engine.delivery.DeliveryStorage> = emptySet(),
) : ChatHeaderPorts {
    private val withdrawn =
        storages.singleOrNull()?.let {
            io.github.eslamasabry.oc.engine.connection.adopted.WithdrawnPromptStore(it.store, it.lanes)
        }

    override fun open(ref: ConversationRef): ChatHeaderPort =
        GraphChatHeaderPort(ref, registry, dispatchers, importFiles.singleOrNull(), context, withdrawn).also {
            it.attach()
        }
}

/**
 * One conversation's header acts on its connection. Every act captures the graph it starts on and
 * publishes nothing when the registry replaced it meanwhile (a stale graph's answer is about
 * another connection).
 */
internal class GraphChatHeaderPort(
    private val ref: ConversationRef,
    private val registry: ConnectionRegistry,
    private val dispatchers: io.github.eslamasabry.oc.core.common.AppDispatchers,
    private val importFiles:
        io.github.eslamasabry.oc.engine.agents.sessionimport.SessionImportFiles?,
    private val context: io.github.eslamasabry.oc.engine.settings.context.ContextUsageHistory,
    private val withdrawn: io.github.eslamasabry.oc.engine.connection.adopted.WithdrawnPromptStore? = null,
) : ChatHeaderPort {
    private val sid = SessionId(ref.sessionId.raw)
    private val mutableFacts = MutableStateFlow(HeaderFacts())
    override val facts: StateFlow<HeaderFacts> = mutableFacts.asStateFlow()
    private var stopWatching: (() -> Unit)? = null
    private var bound: ConnectionGraph? = null
    private var stops: List<() -> Unit> = emptyList()
    private val waitingAsks = MutableStateFlow<List<PermissionRequest>>(emptyList())

    override val approvals: ApprovalPort =
        object : ApprovalPort {
            override val waiting: StateFlow<List<PermissionRequest>> = waitingAsks.asStateFlow()

            override suspend fun allowOnce(id: RequestId): Outcome<Unit> {
                val reviewed =
                    waitingAsks.value.firstOrNull { it.id == id } ?: return Outcome.Ok(Unit)
                return allowOnce(reviewed)
            }

            override suspend fun syncPermissions(): Outcome<Unit> {
                val graph = bound ?: return offline()
                val gateway = (graph as ChatGraphAccessors).chatGateway
                val modes = gateway.facet<SessionPermissionModeGateway>() ?: return Outcome.Ok(Unit)
                val result = modes.syncSessionPermissions(sid)
                return if (bound === graph && registry.graphFor(ref) === graph) result
                else offline()
            }

            override suspend fun allowOnce(request: PermissionRequest): Outcome<Unit> {
                val graph = bound ?: return offline()
                if (registry.graphFor(ref) !== graph)
                    return Outcome.Failed(Failure.Refused(RefusalReason.StaleScope))
                val engine = (graph as ChatGraphAccessors).chatRequests.engine
                return engine.answerNow(
                    request.id,
                    RequestAnswer.Permission(PermissionReply.Once),
                    PendingRequest.Permission(request),
                )
            }

            // Codex chat-header BLOCKER 2: sub-agent inheritance needs the real parent; an ask is
            // published only after
            // its session's parents are known (see [resolveParents]), so a child never falls back
            // to the server mode.
            override fun parentOf(session: SessionId): SessionId? = parents[session]

            // The folder limits judge paths against the top conversation's folder, read with the parents.
            override fun folderOf(session: SessionId): String? = topFolder(session, parents, folders)
        }

    /** Session → its parent (`null` = a known top-level session), read from the server. */
    private val parents = HashMap<SessionId, SessionId?>()

    /** Session → its own folder (`Session.directory`), read with its parent. */
    private val folders = HashMap<SessionId, String?>()

    /**
     * Reads the parent chain of every session in [asks] the port does not know yet (bounded depth).
     */
    private suspend fun resolveParents(gateway: ServerGateway, asks: List<PermissionRequest>) {
        for (ask in asks) {
            var current: SessionId? = ask.sessionId
            var depth = 0
            while (current != null && current !in parents && depth < MAX_PARENT_DEPTH) {
                val read = gateway.session(current)
                if (read !is Outcome.Ok)
                    break // unknown stays unknown: the presenter falls back to Ask for it
                parents[current] = read.value.parentId
                folders[current] = read.value.directory
                current = read.value.parentId
                depth++
            }
        }
    }

    fun attach() {
        if (stopWatching != null) return
        bind(registry.graphFor(ref))
        val watcher =
            registry.appScope.launch(registry.mainContext) {
                registry.live.collect {
                    val graph = registry.graphFor(ref)
                    if (graph !== bound) bind(graph)
                }
            }
        stopWatching = { watcher.cancel() }
    }

    private fun bind(graph: ConnectionGraph?) {
        stops.forEach { it() }
        stops = emptyList()
        bound = graph
        waitingAsks.value = emptyList()
        parents.clear()
        folders.clear()
        if (graph == null) {
            mutableFacts.update { it.copy(connected = false) }
            return
        }
        val gateway = (graph as ChatGraphAccessors).chatGateway
        mutableFacts.value =
            HeaderFacts(
                serverName = graph.profile.name,
                directory = gateway.location.value.directory,
                connected = true,
                branch = branches[ref.profileId.raw to gateway.location.value.directory],
                git = gitKnown[ref.profileId.raw to gateway.location.value.directory],
            )
        val jobs =
            listOf(
                graph.scope.launch(registry.mainContext) {
                    gateway.location.collectLatest { location ->
                        val key = ref.profileId.raw to location.directory
                        mutableFacts.update { it.copy(branch = branches[key], git = gitKnown[key]) }
                        val operations = (graph as ChatGraphAccessors).chatOperations
                        var health = operations.versionControlHealth()
                        // An OpenCode 2.2.x server answers "no provider" for a folder it has not looked at yet and
                        // finds Git a moment later: one more read then, so a repository opened cold still gets its
                        // chip (a plain folder stays without one: unknown shows nothing).
                        if (
                            health is Outcome.Ok &&
                                health.value.setupState ==
                                    io.github.eslamasabry.oc.core.model.VersionControlSetupState.Unknown &&
                                health.value.branch.isNullOrBlank()
                        ) {
                            kotlinx.coroutines.delay(GIT_SETTLE_MS)
                            health = operations.versionControlHealth()
                        }
                        if (
                            bound === graph &&
                                gateway.location.value == location &&
                                health is Outcome.Ok
                        ) {
                            val branch =
                                health.value.branch?.trim()?.takeIf {
                                    it.isNotEmpty() && it != "HEAD"
                                }
                            if (branch == null) branches.remove(key) else branches[key] = branch
                            val git =
                                io.github.eslamasabry.oc.core.model.gitProjectState(health.value)
                            if (git == null) gitKnown.remove(key) else gitKnown[key] = git
                            mutableFacts.update { it.copy(branch = branch, git = git) }
                        }
                    }
                },
                graph.scope.launch(registry.mainContext) { read(graph, gateway) },
                graph.scope.launch(registry.mainContext) {
                    (graph as ChatGraphAccessors).chatRequests.engine.pending.collect { all ->
                        val asks =
                            all.filterIsInstance<PendingRequest.Permission>()
                                .filter { it.phase == AnswerPhase.Waiting }
                                .map { it.request }
                        resolveParents(gateway, asks)
                        if (bound === graph) waitingAsks.value = asks
                    }
                },
                graph.scope.launch(registry.mainContext) {
                    gateway.events.all.collect { envelope ->
                        val event = envelope.event
                        if (
                            event is GatewayEvent.SessionChanged &&
                                event.sessionId == sid &&
                                event.directory != null
                        ) {
                            mutableFacts.update { it.copy(directory = event.directory) }
                        }
                    }
                },
            )
        stops = jobs.map { job -> { job.cancel() } }
    }

    private suspend fun read(graph: ConnectionGraph, gateway: ServerGateway): Outcome<Unit> =
        when (val s = graph.session.reads.session(sid)) {
            is Outcome.Ok -> {
                if (bound === graph) {
                    parents[sid] = s.value.parentId
                    folders[sid] = s.value.directory
                }
                if (bound === graph) {
                    mutableFacts.update { publish(it, s.value) }
                    val use = s.value.contextUse
                    context.remember(
                        ref.profileId,
                        sid.raw,
                        use?.takeIf { it.limit > 0 }?.let { it.tokens.toDouble() / it.limit },
                    )
                }
                Outcome.Ok(Unit)
            }
            is Outcome.Failed -> s
        }

    private fun publish(f: HeaderFacts, s: Session): HeaderFacts =
        f.copy(
            directory = s.directory ?: f.directory,
            workspaceId = s.workspaceId?.raw,
            shareUrl = s.shareUrl,
            model = s.selection?.model?.modelId ?: s.model,
            providerId = s.selection?.model?.providerId,
            agent = s.selection?.agent ?: s.agent,
            contextTokens = s.contextUse?.tokens,
            contextLimit = s.contextUse?.limit,
            totalTokens = s.tokens?.total,
            totalCost = s.cost,
        )

    override suspend fun refresh(): Outcome<Unit> {
        val graph = bound ?: return offline()
        return read(graph, (graph as ChatGraphAccessors).chatGateway)
    }

    override suspend fun freeModelFacts(): Outcome<FreeModelFacts> {
        val graph = bound ?: return offline()
        val services = graph as ChatGraphAccessors
        val catalog = services.chatOperations.catalog()
        if (catalog is Outcome.Failed) return catalog
        val providers = services.chatGateway.configuredProviders()
        if (providers is Outcome.Failed) return providers
        if (bound !== graph) return offline()
        return Outcome.Ok(
            FreeModelFacts(
                signedIn = (providers as Outcome.Ok).value.providers.map { it.id },
                models = (catalog as Outcome.Ok).value.models,
            )
        )
    }

    override suspend fun rename(title: String): Outcome<Unit> = withGateway { gateway, _ ->
        gateway.renameSession(sid, title)
    }

    override suspend fun share(): Outcome<String?> = withGateway { gateway, ops ->
        if (!gateway.capabilities.value.sessionShare) unavailable("sessionShare")
        else
            ops.shareSession(sid).also { r ->
                if (r is Outcome.Ok) mutableFacts.update { it.copy(shareUrl = r.value) }
            }
    }

    override suspend fun unshare(): Outcome<Unit> = withGateway { gateway, ops ->
        if (!gateway.capabilities.value.sessionShare) unavailable("sessionShare")
        else
            ops.unshareSession(sid).also { r ->
                if (r is Outcome.Ok) mutableFacts.update { it.copy(shareUrl = null) }
            }
    }

    override suspend fun fork(): Outcome<SessionId> = withGateway { gateway, ops ->
        if (!gateway.capabilities.value.sessionFork) unavailable("sessionFork")
        else ops.forkSession(sid, null)
    }

    override suspend fun archive(): Outcome<Unit> = withGateway { gateway, ops ->
        if (!gateway.capabilities.value.sessionArchive) unavailable("sessionArchive")
        else ops.archiveSession(sid)
    }

    override suspend fun delete(): Outcome<Unit> = withGateway { gateway, _ ->
        if (!gateway.capabilities.value.sessionDelete) unavailable("sessionDelete")
        else gateway.deleteSession(sid).also { if (it is Outcome.Ok) withdrawn?.forget(ref.profileId, ref.sessionId.raw) }
    }

    override fun openImport():
        io.github.eslamasabry.oc.engine.agents.sessionimport.SessionImportEngine? {
        val graph = bound ?: return null
        val services = graph as ChatGraphAccessors
        val source = services.chatGateway
        if (!source.capabilities.value.sessionImportExport) return null
        val at =
            io.github.eslamasabry.oc.core.model.ServerLocation(
                facts.value.directory,
                facts.value.workspaceId,
            )
        return io.github.eslamasabry.oc.engine.agents.sessionimport.SessionImportEngine(
            source,
            { bound === graph && registry.graphFor(ref) === graph },
            importFiles,
            dispatchers,
            at,
        )
    }

    override fun close() {
        stopWatching?.invoke()
        stopWatching = null
        stops.forEach { it() }
        stops = emptyList()
        bound = null
    }

    /**
     * Runs [act] on the current graph; a graph replaced while it ran publishes a refusal, never its
     * answer.
     */
    private suspend fun <T> withGateway(
        act: suspend (ServerGateway, ServerOperationsGateway) -> Outcome<T>
    ): Outcome<T> {
        val graph = bound ?: return offline()
        val services = graph as ChatGraphAccessors
        when (val ready = services.chatGateway.awaitActionTransport()) {
            is Outcome.Failed -> return ready
            is Outcome.Ok -> Unit
        }
        val result = act(services.chatGateway, services.chatOperations)
        if (bound !== graph) return offline()
        if (result is Outcome.Ok) read(graph, services.chatGateway)
        return result
    }

    private fun offline(): Outcome<Nothing> = Outcome.Failed(Failure.Network(NetworkWhy.Offline))

    private fun unavailable(name: String): Outcome<Nothing> =
        Outcome.Failed(Failure.Unavailable(FeatureId(name)))
}

private const val MAX_PARENT_DEPTH = 8

/**
 * Process-local branch read cache: a reopened header can render its last known branch immediately.
 */
private val branches = mutableMapOf<Pair<String, String?>, String>()
private val gitKnown = mutableMapOf<Pair<String, String?>, Boolean>()

/** How long a 2.2.x server takes to find Git in a folder it was just asked about (measured: under a second). */
private const val GIT_SETTLE_MS = 1_500L
