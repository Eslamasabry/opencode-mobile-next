package io.github.eslamasabry.oc.protocol.paseo.gateway

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.MessageId
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.AgentFeaturesGateway
import io.github.eslamasabry.oc.core.domain.AgentHandoffGateway
import io.github.eslamasabry.oc.core.domain.CachedAgentRecoveryGateway
import io.github.eslamasabry.oc.core.domain.BoundedCardHistoryGateway
import io.github.eslamasabry.oc.core.domain.CorrelatedPromptGateway
import io.github.eslamasabry.oc.core.domain.ImportableConversation
import io.github.eslamasabry.oc.core.domain.ImportableConversations
import io.github.eslamasabry.oc.core.domain.FileGateway
import io.github.eslamasabry.oc.core.domain.HostDaemonUpdateGateway
import io.github.eslamasabry.oc.core.domain.LocatedFileGateway
import io.github.eslamasabry.oc.core.domain.LocatedProjectGateway
import io.github.eslamasabry.oc.core.domain.LocatedVcsGateway
import io.github.eslamasabry.oc.core.domain.FencedNewSessionPromptGateway
import io.github.eslamasabry.oc.core.domain.MidTurnPromptGateway
import io.github.eslamasabry.oc.core.domain.ProviderConversationImportGateway
import io.github.eslamasabry.oc.core.domain.ProviderUsageGateway
import io.github.eslamasabry.oc.core.domain.ReadOnlySessionsGateway
import io.github.eslamasabry.oc.core.domain.PromptRunIdentity
import io.github.eslamasabry.oc.core.domain.PromptRunIdentityGateway
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.domain.ServerOperationsGateway
import io.github.eslamasabry.oc.core.domain.SessionSelectionGateway
import io.github.eslamasabry.oc.core.domain.WorkspaceTransferGateway
import io.github.eslamasabry.oc.core.domain.WorkspaceTransferRequest
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.domain.events.GatewayEnvelope
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.domain.events.GatewayEvents
import io.github.eslamasabry.oc.core.domain.events.HintKind
import io.github.eslamasabry.oc.core.domain.events.InterruptReason
import io.github.eslamasabry.oc.core.domain.events.RunOutcome
import io.github.eslamasabry.oc.core.domain.lastPromptIdentity
import io.github.eslamasabry.oc.core.domain.unavailable
import io.github.eslamasabry.oc.core.model.AgentFeature
import io.github.eslamasabry.oc.core.model.AgentInfo
import io.github.eslamasabry.oc.core.model.AgentRecoverySnapshot
import io.github.eslamasabry.oc.core.model.ChatDefaults
import io.github.eslamasabry.oc.core.model.EventLocation
import io.github.eslamasabry.oc.core.model.FileContent
import io.github.eslamasabry.oc.core.model.FileDiff
import io.github.eslamasabry.oc.core.model.FileNode
import io.github.eslamasabry.oc.core.model.FindMatch
import io.github.eslamasabry.oc.core.model.Health
import io.github.eslamasabry.oc.core.model.HostUpdatePhase
import io.github.eslamasabry.oc.core.model.HostUpdateResult
import io.github.eslamasabry.oc.core.model.MidTurnPrompt
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.model.ModelSelection
import io.github.eslamasabry.oc.core.model.NewSession
import io.github.eslamasabry.oc.core.model.OutgoingPrompt
import io.github.eslamasabry.oc.core.model.PendingQuestion
import io.github.eslamasabry.oc.core.model.PermissionReply
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.core.model.PromptAdmission
import io.github.eslamasabry.oc.core.model.ProviderInfo
import io.github.eslamasabry.oc.core.model.ProvidersResponse
import io.github.eslamasabry.oc.core.model.ServerLocation
import io.github.eslamasabry.oc.core.model.ServerPage
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionSelection
import io.github.eslamasabry.oc.core.model.SessionStatus
import io.github.eslamasabry.oc.core.model.SessionTime
import io.github.eslamasabry.oc.core.model.StopResult
import io.github.eslamasabry.oc.core.model.StreamStatus
import io.github.eslamasabry.oc.core.model.Todo
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.protocol.paseo.PaseoException
import io.github.eslamasabry.oc.protocol.paseo.PaseoFailureKind
import io.github.eslamasabry.oc.protocol.paseo.arr
import io.github.eslamasabry.oc.protocol.paseo.boolOrNull
import io.github.eslamasabry.oc.protocol.paseo.jsonOf
import io.github.eslamasabry.oc.protocol.paseo.longOrNull
import io.github.eslamasabry.oc.protocol.paseo.mappers.PaseoImages
import io.github.eslamasabry.oc.protocol.paseo.mappers.paseoImages
import io.github.eslamasabry.oc.protocol.paseo.mappers.paseoRecordBusyUntilMs
import io.github.eslamasabry.oc.protocol.paseo.mappers.paseoSession
import io.github.eslamasabry.oc.protocol.paseo.mappers.paseoSessionStatus
import io.github.eslamasabry.oc.protocol.paseo.mappers.paseoTimeline
import io.github.eslamasabry.oc.protocol.paseo.numberOrNull
import io.github.eslamasabry.oc.protocol.paseo.obj
import io.github.eslamasabry.oc.protocol.paseo.objectOrNull
import io.github.eslamasabry.oc.protocol.paseo.paseoAttempt
import io.github.eslamasabry.oc.protocol.paseo.paseoCapabilities
import io.github.eslamasabry.oc.protocol.paseo.paseoFail
import io.github.eslamasabry.oc.protocol.paseo.paseoList
import io.github.eslamasabry.oc.protocol.paseo.paseoObject
import io.github.eslamasabry.oc.protocol.paseo.paseoReply
import io.github.eslamasabry.oc.protocol.paseo.paseoString
import io.github.eslamasabry.oc.protocol.paseo.requests.HostAgentCatalog
import io.github.eslamasabry.oc.protocol.paseo.requests.HostAgentContinuation
import io.github.eslamasabry.oc.protocol.paseo.requests.HostAgentPermissionRequest
import io.github.eslamasabry.oc.protocol.paseo.requests.PaseoPermissionAnswer
import io.github.eslamasabry.oc.protocol.paseo.requests.PaseoQuestionSignal
import io.github.eslamasabry.oc.protocol.paseo.requests.PaseoRequestBook
import io.github.eslamasabry.oc.protocol.paseo.requests.PaseoRequestHost
import io.github.eslamasabry.oc.protocol.paseo.requests.isPaseoProviderId
import io.github.eslamasabry.oc.protocol.paseo.requests.paseoHostAgentCatalog
import io.github.eslamasabry.oc.protocol.paseo.requests.paseoHostAgentContinuation
import io.github.eslamasabry.oc.protocol.paseo.requests.paseoHostAgentName
import io.github.eslamasabry.oc.protocol.paseo.requests.paseoProviderCanStart
import io.github.eslamasabry.oc.protocol.paseo.requests.toPaseo
import io.github.eslamasabry.oc.protocol.paseo.str
import io.github.eslamasabry.oc.protocol.paseo.stringOrNull
import io.github.eslamasabry.oc.protocol.paseo.transport.PaseoPush
import io.github.eslamasabry.oc.protocol.paseo.transport.PaseoTransport
import io.github.eslamasabry.oc.protocol.paseo.transport.PaseoTransportListener
import io.github.eslamasabry.oc.protocol.paseo.work.PaseoBackgroundTasks
import io.github.eslamasabry.oc.protocol.paseo.work.PaseoPayloadLease
import io.github.eslamasabry.oc.protocol.paseo.work.PaseoIdleGuard
import io.github.eslamasabry.oc.protocol.paseo.work.PaseoWorkInventory
import kotlin.random.Random
import kotlin.time.Clock
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The Paseo gateway (protocol 1), a port of `lib/paseo/gateway.dart` and its parts `sessions`,
 * `prompts`, `events`, `providers` and `lifecycle` (plan 04 §8). One daemon *agent* is one
 * conversation, shown as a session; the model picker's provider chooses the runtime; the daemon's
 * modes stand where OpenCode offers agents.
 *
 * Everything runs on [lane]; every public call hops onto it and answers an [Outcome] (module
 * failures are [PaseoException] inside, translated once by [paseoAttempt]). Events are neutral
 * [GatewayEvent]s.
 *
 * Listening: the event loop and reconnect run only after [startListening] (Dart
 * `openEventChannel().start()`); the connection engine calls it once the pair is open. Reconnect
 * follows plan 04 §5.5.
 *
 * Not ported here (S3-PASEO report): permissions/questions/ACP live in `requests/` (slice C), the
 * chat feed and the helper-wide work inventory in `feed/` and `work/` (slice D); browser launch,
 * gen-UI, handoff, files, changes, worktrees, terminal, sub-agents, background tasks, import, host
 * update and usage are S5-PASEOP1.
 */
public class PaseoGateway(
    public val transport: PaseoTransport,
    scope: CoroutineScope,
    internal val lane: CoroutineDispatcher,
    /** Where long histories are mapped (AppDispatchers.default). */
    private val mapDispatcher: CoroutineDispatcher = lane,
    private val clock: Clock,
    directory: String? = null,
    /**
     * Mode a runtime's new agent must start in (phone helper: `claude → default`, always asking).
     */
    defaultProviderModes: Map<String, String> = emptyMap(),
    /**
     * Keep the helper-wide work inventory (the phone helper's gateway; plan 04 §8 `trackLocalWork =
     * true`).
     */
    trackLocalWork: Boolean = false,
    internal val random: Random = Random.Default,
    /** Overridable so tests do not wait for a warming daemon. */
    internal val providerWarmupAttempts: Int = 8,
    internal val providerWarmupIntervalMs: Long = 1_500,
    /**
     * AGENT-2: the profile/server-isolated background-work book the app shares across this server's
     * gateways; this gateway's own book ([backgroundTasks]) mirrors into it.
     */
    sharedBackgroundTasks: PaseoBackgroundTasks? = null,
    /** AGENT-2: the phone helper's payload lease, taken around daemon work ([withPayloadLease]). */
    private val payloadLease: (() -> Outcome<PaseoPayloadLease>)? = null,
    /**
     * The drafts and app-id aliases of this server's conversations, shared by every gateway the app opens to it
     * ([PaseoIdentityBook]): a gateway closed or moved to another folder no longer forgets a conversation it started.
     */
    internal val identities: PaseoIdentityBook = PaseoIdentityBook(),
) :
    ServerGateway,
    SessionSelectionGateway,
    CorrelatedPromptGateway,
    MidTurnPromptGateway,
    WorkspaceTransferGateway,
    ProviderConversationImportGateway,
    LocatedFileGateway,
    LocatedVcsGateway,
    ProviderUsageGateway,
    LocatedProjectGateway,
    AgentFeaturesGateway,
    ReadOnlySessionsGateway,
    HostDaemonUpdateGateway,
    CachedAgentRecoveryGateway,
    AgentHandoffGateway,
    BoundedCardHistoryGateway,
    FencedNewSessionPromptGateway,
    PromptRunIdentityGateway,
    io.github.eslamasabry.oc.core.domain.HistoryOpenGateway {
    private val payloadGeneration = MutableStateFlow(0)
    private val job = SupervisorJob(scope.coroutineContext[Job])
    internal val scope: CoroutineScope = CoroutineScope(scope.coroutineContext + job + lane)
    public val defaultProviderModes: Map<String, String> = defaultProviderModes.toMap()

    private val publishedAliases = MutableStateFlow<Map<String, String>>(emptyMap())
    override val handoffFilesReady: Boolean
        get() = capabilities.value.agentHandoffFiles

    override fun durableHandoffSessionId(session: SessionId): SessionId = daemonSessionId(session)

    override fun handoffNavigationSessionId(session: SessionId): SessionId =
        daemonSessionId(session)

    override suspend fun writeHandoffRecord(
        directory: String,
        recordId: String,
        markdown: String,
    ): Outcome<String> = PaseoHandoff(this).write(directory, recordId, markdown)

    override suspend fun promptHandoff(
        session: SessionId,
        text: String,
        model: ModelRef,
        agent: String?,
        variant: String?,
        beforeSend: () -> Boolean,
    ): Outcome<Unit> {
        val result =
            send(
                session.raw,
                paseoUuid(random),
                OutgoingPrompt(
                    text = text,
                    model = ModelSelection(model, variant.orEmpty()),
                    agent = agent,
                ),
                existingOnly = false,
                beforeSend = beforeSend,
            )
        return when (result) {
            is Outcome.Failed -> result
            is Outcome.Ok ->
                if (result.value is PromptAdmission.Confirmed) Outcome.Ok(Unit)
                else Outcome.Failed(PaseoException(PaseoFailureKind.DeliveryUnknown).toFailure())
        }
    }

    private val recoverySnapshots = MutableStateFlow<Map<String, AgentRecoverySnapshot>>(emptyMap())

    override fun cachedAgentRecovery(session: SessionId): AgentRecoverySnapshot? =
        recoverySnapshots.value[session.raw]

    /** Lane-owned cache projected atomically for the no-I/O recovery getter. */
    internal fun publishRecovery(rawId: String) {
        val id = app(rawId)
        val agent = agents[id] ?: return
        fun stamp(key: String): String? = agent.str(key)?.takeIf { it.isNotBlank() }
        val snapshot =
            AgentRecoverySnapshot(
                stamp("lastUserMessageAt") ?: stamp("createdAt"),
                agent.str("status") in setOf("idle", "closed", "error") &&
                    (agent["activeTurn"] == null || agent["activeTurn"] == JsonNull) &&
                    id !in awaitingTurn &&
                    id !in turnActive,
            )
        recoverySnapshots.value =
            recoverySnapshots.value + mapOf(id to snapshot, real(id) to snapshot)
        publishContinuations()
    }

    internal val agentTools = PaseoAgentTools(this)
    internal val terminalChannels =
        LinkedHashSet<io.github.eslamasabry.oc.core.model.TerminalChannel>()

    override fun isReadOnlySession(session: SessionId): Boolean = session.raw.startsWith("sub_")

    override suspend fun agentFeatures(session: SessionId): Outcome<ImmutableList<AgentFeature>> =
        agentTools.read(session)

    override suspend fun setAgentFeature(
        session: SessionId,
        featureId: String,
        value: JsonPrimitive,
    ): Outcome<ImmutableList<AgentFeature>> = agentTools.set(session, featureId, value)

    override suspend fun updateHostDaemon(
        onProgress: (HostUpdatePhase) -> Unit
    ): Outcome<HostUpdateResult> = agentTools.update(onProgress)

    // ---- state (lane-confined; Dart field names)
    internal var directoryValue: String? = directory

    /**
     * The phone helper's gateway is pinned to the folder that holds all the agents' projects, and its list shows the
     * conversations of every project folder under it (Flutter opened one source per project folder). Other servers
     * keep the exact folder.
     */
    public var includeSubfolders: Boolean = false

    /**
     * The folder the helper's projects live under ([includeSubfolders] gateways): its conversations stay readable when
     * a new conversation moves the gateway to one project. Without it, opening a saved conversation of another project
     * was refused as stale for as long as the gateway stayed on the first one.
     */
    public var subfolderRoot: String? = null

    /**
     * Further folders whose conversations this gateway holds wherever it is pinned ([includeSubfolders] gateways): the
     * phone's shared storage for the phone helper (issue 147). A conversation started in a folder the person chose in
     * the phone's storage stays readable after the helper reconnects to its own projects folder.
     */
    public var heldRoots: List<String> = emptyList()

    /** Whether a conversation that runs in [directory] belongs to the folder [scope] this gateway is pinned to. */
    internal fun holds(scope: String?, directory: String?): Boolean =
        sameFolder(directory, scope) ||
            (includeSubfolders &&
                (under(scope, directory) || sameFolder(directory, subfolderRoot) || under(subfolderRoot, directory) ||
                    heldRoots.any { under(it, directory) }))

    /**
     * B-399: one folder, written with or without a closing slash (a daemon may answer `/work/app/` for the `/work/app`
     * it was given). Before, such an agent read as another folder's and its follow-up was refused as stale.
     */
    private fun sameFolder(a: String?, b: String?): Boolean =
        a == b || (a != null && b != null && a.trimEnd('/').isNotEmpty() && a.trimEnd('/') == b.trimEnd('/'))

    private fun under(scope: String?, directory: String?): Boolean =
        scope != null &&
            directory != null &&
            directory.startsWith(scope.trimEnd('/') + "/") &&
            directory.split('/').none { it == ".." || it == "." }
    internal var closed = false
    internal var locationEpoch = 0
    internal val agents = LinkedHashMap<String, JsonObject>()
    internal val sessions = LinkedHashMap<String, Session>()
    private val providerImport = PaseoProviderImport(this)
    internal val statuses = LinkedHashMap<String, SessionStatus>()
    internal val drafts = LinkedHashSet<String>()
    internal val draftProviders = HashMap<String, String>()
    internal val draftModels = HashMap<String, ModelRef>()
    internal val draftVariants = HashMap<String, String>()

    /**
     * Switches chosen before a draft's first prompt, sent with its creation (B-AGENT-146,
     * PaseoAgentFeatures.kt).
     */
    internal val draftFeatureValues = HashMap<String, Map<String, JsonElement>>()
    internal val liveAgentSessions = HashSet<String>()
    internal val resumeFailed = PaseoResumeMemory()
    internal val uncertain = HashSet<String>()

    /**
     * A draft's first send whose create answer was lost (B-AGENT-188): what a read needs to settle
     * it.
     */
    internal val uncertainStarts = HashMap<String, PaseoUncertainStart>()

    /** Prompt accepted, turn not started yet: a spawn-time idle snapshot must not end it. */
    internal val awaitingTurn = HashSet<String>()

    /** The stream says a turn runs: it owns busy state while open (snapshots lag). */
    internal val turnActive = HashSet<String>()
    internal val recordBusyExpiry = HashMap<String, Job>()
    internal val live = HashMap<String, PaseoLive>()
    internal val realIds = HashMap<String, String>()
    internal val appIds = HashMap<String, String>()
    internal val titleHints = HashMap<String, String>()
    internal val archivedCopies = HashSet<String>()

    /** The listings being read: what each kept so far, by the cursor that continues it (PaseoListCopies.kt). */
    internal val listedCopies = PaseoListedCopies()

    /** Background work and failed turns as this gateway read them (B-AGENT-151, PaseoBackgroundTasks.kt). */
    internal val backgroundTasks = PaseoBackgroundTaskBook(sharedBackgroundTasks)

    /** Issue 147: the automatic continuations of agents that leave commands running (PaseoAgentContinue.kt). */
    internal val continueBook = PaseoContinueBook()

    /** Claude Code's sub-agents as read-only child sessions (B-AGENT-165, PaseoSubAgents.kt). */
    internal val subagentBook = PaseoSubagentBook()

    /**
     * The title the app saved for a conversation (by `provider:sessionId`): a record without a
     * title of its own shows it, in every list and header (B-AGENT-180, 181). Installed by the
     * owner of the saved titles.
     */
    public var savedTitle: ((String) -> String?)? = null

    /**
     * Payload-use admission (B-AGENT-173, PaseoPayloadUse.kt): a trusted phone host leases its
     * installed payloads across daemon work. [beforePayloadUse] runs before any request of a send;
     * a Failed answer refuses it and nothing is dispatched. [afterPayloadUse] runs once after an
     * admitted send settles, however it ended. Remote gateways leave both null.
     */
    public var beforePayloadUse: (suspend () -> Outcome<Unit>)? = null
    public var afterPayloadUse: (() -> Unit)? = null

    /** Admission for a new phone agent process; remote gateways leave this unset. */
    public var beforeAgentStart: (suspend () -> Outcome<Unit>)? = null

    internal var pendingPayloadWork: Int = 0

    internal fun payloadWorkChanged() {
        localWork?.changed()
    }

    internal val idleGuard = PaseoIdleGuard()
    /** Last displayed daemon-id list time, supplied by the feed's persisted rows. */
    public var savedListTime: ((String) -> Long?)? = null

    /** Profile-owned card qualification, checked again at dispatch; absence never approves. */
    public var genUiShowAllowed: (() -> Boolean)? = null

    internal var creating = 0
    internal val heldEvents = ArrayList<PaseoPush>()
    internal var providerEntries: List<JsonObject>? = null
    internal var providerRevision = 0

    /**
     * B-399: each runtime's last answer that listed its models, kept for naming only ([canonicalModelId]). The list
     * itself ([providerEntries]) is dropped by every refresh push and every reconnect, and until it was read again an
     * agent read back under the daemon's long model id, which a follow-up's model check refused as a stale connection.
     * Forgotten with the folder ([applyLocation]) and the gateway ([close]).
     */
    internal val listedModels = HashMap<String, JsonObject>()

    /** When each agent's check was last asked for again after a refusal ([recheckProvider]). */
    private val providerRechecks = HashMap<String, Long>()

    // ---- events
    private val allEvents =
        MutableSharedFlow<GatewayEnvelope>(
            extraBufferCapacity = 16_384,
            onBufferOverflow = BufferOverflow.SUSPEND,
        )
    private val streamStatus = MutableStateFlow<StreamStatus>(StreamStatus.Connecting)
    private val connectCount = MutableStateFlow(0)
    private val capabilityState = MutableStateFlow(paseoCapabilities(false, false))
    private val locationState = MutableStateFlow(ServerLocation(directory = directory))

    // ---- lifecycle (plan 04 §5.5)
    internal var listening = false
    private var retry: Job? = null
    private var retryAttempt = 0
    private var connectedAtMs = 0L
    private var recovering: Job? = null
    private var recoveryDegraded = false
    private var reconciledEpoch: Int? = null

    /** Fixed failure of the last recovery that could not finish (Details only). */
    public var lastRecoveryFailure: Failure? = null
        private set

    /** Helper-wide work truth (slice D's inventory), only when tracking local work. */
    private val localWork: PaseoWorkInventory? = if (trackLocalWork) PaseoWorkInventory() else null

    /**
     * true = known work on the helper; false = a complete, current inventory proves idle; null =
     * unknown (never idle).
     */
    public val localWorkBusy: Boolean?
        get() =
            if (closed || localWork == null) {
                null
            } else {
                localWork.read(
                    transport.connected,
                    transport.epoch,
                    pendingPayloadWork > 0 ||
                        awaitingTurn.isNotEmpty() ||
                        turnActive.isNotEmpty() ||
                        uncertain.isNotEmpty(),
                )
            }

    /**
     * Changes to [localWorkBusy]'s inputs (inventory only; collecting never touches the transport).
     */
    public val localWorkChanges: Flow<Unit> =
        localWork?.changes ?: kotlinx.coroutines.flow.emptyFlow()

    /**
     * Optional hooks the owners of the requests book and the work inventory install (S3-PASEO
     * integration).
     */
    internal val hooks = mutableListOf<PaseoGatewayHooks>()

    private val removeListener =
        transport.addListener(
            object : PaseoTransportListener {
                override fun onPush(push: PaseoPush) = onEvent(push)

                override fun onDisconnect(epoch: Int) = onTransportLost()
            }
        )

    public val directory: String?
        get() = directoryValue

    public val isClosed: Boolean
        get() = closed

    override val transferEpoch: Long
        get() = workspaceTransferEpoch()

    override val transferConnected: Boolean
        get() = !closed && transport.connected && transport.workspaceFileEditing

    override suspend fun transferFileRequest(
        directory: String,
        epoch: Long,
        request: WorkspaceTransferRequest,
    ): Outcome<JsonObject> = workspaceTransferRequest(directory, epoch, request)

    override fun transferSessionId(id: SessionId): SessionId = daemonSessionId(id)

    override fun transferNavigationId(id: SessionId): SessionId = SessionId(app(id.raw))

    override suspend fun promptTransfer(
        session: SessionId,
        prompt: OutgoingPrompt,
        beforeSend: () -> Boolean,
    ): Outcome<PromptAdmission> = workspaceTransferPrompt(session, prompt, beforeSend)

    override val capabilities: StateFlow<ServerCapabilities> = capabilityState.asStateFlow()
    override val location: StateFlow<ServerLocation> = locationState.asStateFlow()

    override val events: GatewayEvents =
        object : GatewayEvents {
            override val status: StateFlow<StreamStatus> = streamStatus.asStateFlow()
            override val all: Flow<GatewayEnvelope> = allEvents.asSharedFlow()
            override val project: Flow<GatewayEnvelope> =
                allEvents.asSharedFlow().filter {
                    it.location == null || it.location?.directory == directoryValue
                }
            override val connects: StateFlow<Int> = connectCount.asStateFlow()

            override fun retryNow() {
                scope.launch {
                    if (closed || !listening) return@launch
                    retry?.cancel()
                    retry = null
                    retryAttempt = 0
                    recover()
                }
            }
        }

    internal fun nowMs(): Long = clock.now().toEpochMilliseconds()

    // ---- scope fences

    /** The pinned folder, or ScopeMismatch when none/invalid (Dart `_scope`). */
    internal val scopeDir: String
        get() {
            val value = directoryValue
            if (
                value.isNullOrEmpty() ||
                    value.length > 4096 ||
                    value.any { it.code <= 0x1f || it.code == 0x7f }
            ) {
                paseoFail(PaseoFailureKind.ScopeMismatch)
            }
            return value
        }

    internal fun checkLocation(scopeDir: String, epoch: Int) {
        if (closed || scopeDir != directoryValue || epoch != locationEpoch) {
            // SEND-STALE: the one clue a stale refusal leaves for a report (fixed words, never the folder).
            staleLog.w { "refused as stale: " + if (closed) "gateway closed" else "folder moved" }
            paseoFail(PaseoFailureKind.ScopeMismatch)
        }
    }

    private val staleLog: io.github.eslamasabry.oc.core.common.Log
        get() = io.github.eslamasabry.oc.core.common.AppLog.tagged("paseo")

    internal fun real(appId: String): String = realIds[appId] ?: identities.real(appId) ?: appId

    internal fun app(realId: String): String = appIds[realId] ?: identities.app(realId) ?: realId

    /**
     * Takes back from [identities] what an earlier gateway to this server knew about [id] (lane-confined): the agent
     * its first message created, or the draft it still is. Without this a conversation started on a gateway that was
     * closed or moved since was asked for by the app's own id and the daemon answered that it has no such agent. A
     * draft of a folder this gateway does not show is another folder's conversation: refused as stale, never "gone".
     */
    internal fun recall(id: String) {
        if (id in drafts || id in sessions || id in realIds) return
        identities.real(id)?.let { realId ->
            realIds[id] = realId
            appIds[realId] = id
            publishedAliases.value = realIds.toMap()
            return
        }
        val draft = identities.draft(id) ?: return
        if (!holds(directoryValue, draft.session.directory)) {
            staleLog.w { "refused as stale: another folder's draft" }
            paseoFail(PaseoFailureKind.ScopeMismatch)
        }
        sessions[id] = draft.session
        statuses[id] = SessionStatus.Idle
        drafts += id
        draft.provider?.let { draftProviders[id] = it }
        draft.model?.let { draftModels[id] = it }
        draft.variant?.let { draftVariants[id] = it }
    }

    /** Records the draft [id] as it is now in [identities], so another gateway to this server can take it back. */
    internal fun keepDraft(id: String) {
        val session = sessions[id] ?: return
        if (id !in drafts) return
        identities.keepDraft(id, PaseoIdentityBook.Draft(session, draftProviders[id], draftModels[id], draftVariants[id]))
    }

    /**
     * The daemon's own id for [appId] once its agent exists (another gateway on the daemon opens it
     * by this). Reads the published snapshot first, so it is safe off the lane.
     */
    public fun daemonSessionId(appId: SessionId): SessionId =
        SessionId(publishedAliases.value[appId.raw] ?: real(appId.raw))

    private suspend inline fun <T> call(crossinline block: suspend () -> T): Outcome<T> =
        withContext(lane) { paseoAttempt { block() }.also { publishContinuations() } }

    override val scopeRevision: Long
        get() = (locationEpoch.toLong() shl 32) + transport.epoch

    // ---- location

    override fun setLocation(location: ServerLocation) {
        scope.launch { applyLocation(location) }
    }

    /** Suspending form of [setLocation]; a workspace is refused (Paseo has none). */
    public suspend fun changeLocation(location: ServerLocation): Outcome<Unit> = call {
        applyLocation(location)
    }

    private fun applyLocation(location: ServerLocation) {
        if (!location.workspace.isNullOrEmpty()) paseoFail(PaseoFailureKind.Unavailable)
        if (directoryValue == location.directory) return
        terminalChannels.toList().forEach { channel -> scope.launch { channel.close() } }
        payloadGeneration.value++
        recoverySnapshots.value = emptyMap()
        publishedAliases.value = emptyMap()
        agentTools.clear()
        directoryValue = location.directory
        locationState.value = ServerLocation(directory = location.directory)
        locationEpoch++
        providerRevision++
        agents.clear()
        sessions.clear()
        listedCopies.clear()
        providerImport.clear()
        statuses.clear()
        cancelRecordBusyExpiry()
        drafts.clear()
        draftProviders.clear()
        draftModels.clear()
        draftVariants.clear()
        draftFeatureValues.clear()
        liveAgentSessions.clear()
        resumeFailed.clear()
        uncertain.clear()
        uncertainStarts.clear()
        awaitingTurn.clear()
        turnActive.clear()
        live.clear()
        realIds.clear()
        appIds.clear()
        heldEvents.clear()
        providerEntries = null
        listedModels.clear()
        recoveryDegraded = false
        requests.clear()
        subagentBook.clear()
        hooks.forEach { it.onLocationChanged() }
    }

    // ---- health

    override suspend fun health(): Outcome<Health> = call {
        transport.connect()
        refreshCapabilities()
        // The daemon's own number ("Version 0.11.2"), never an internal label.
        Health(healthy = true, version = transport.serverVersion)
    }

    private fun refreshCapabilities() {
        capabilityState.value =
            paseoCapabilities(transport.connected, transport.workspaceFileEditing)
    }

    // ---- sessions

    override val providerImportSupported: Boolean
        get() = !closed

    override val providerImportDirectory: String
        get() = directoryValue.orEmpty()

    override suspend fun importableConversations(): Outcome<ImportableConversations> = call {
        providerImport.list()
    }

    override suspend fun importConversation(
        conversation: ImportableConversation
    ): Outcome<Session> = call { providerImport.importConversation(conversation) }

    /** Every page of this folder's agents (at most 20 pages of 200). */
    public suspend fun allSessions(): Outcome<ImmutableList<Session>> = call { readAllSessions() }

    internal suspend fun readAllSessions(): ImmutableList<Session> {
        val result = ArrayList<Session>()
        var cursor: String? = null
        for (page in 0 until 20) {
            val next = readSessionPage(cursor, 200)
            result += next.items
            cursor = next.nextCursor ?: break
        }
        return result.toImmutableList()
    }

    /** One row per conversation: older records of a resumed or imported one are left out (PaseoListCopies.kt). */
    override suspend fun sessionPage(cursor: String?, limit: Int): Outcome<ServerPage<Session>> =
        call {
            withoutOlderCopies(readSessionPage(cursor, limit), cursor)
        }

    internal suspend fun readSessionPage(cursor: String?, limit: Int): ServerPage<Session> {
        val scope = scopeDir
        val epoch = locationEpoch
        val workRevision = localWork?.revision
        val result =
            transport.request(
                "fetch_agents_request",
                jsonOf(
                    "sort" to listOf(mapOf("key" to "updated_at", "direction" to "desc")),
                    "page" to
                        buildMap {
                            put("limit", limit.coerceIn(1, 200))
                            if (cursor != null) put("cursor", paseoString(cursor, max = 4096))
                        },
                    // One fixed id keeps repeated list reads on a single subscription.
                    "subscribe" to mapOf("subscriptionId" to "opencode-mobile"),
                ),
            )
        refreshCapabilities()
        if (localWork != null && workRevision != null) {
            val socket = transport.epoch
            localWork.observePage(
                result = result,
                cursor = cursor,
                epoch = socket,
                requestRevision = workRevision,
                listChildren = { parent ->
                    transport.request(
                        "agent.provider_subagents.list.request",
                        jsonOf("parentAgentId" to parent),
                        timeoutMs = 2_000,
                        expectedEpoch = socket,
                    )
                },
                stillCurrent = { !closed && transport.epoch == socket },
            )
        }
        checkLocation(scope, epoch)
        hooks.forEach { it.onAgentPage(result, cursor) }
        val items = ArrayList<Session>()
        paseoReply("fetch_agents_response") {
            for (raw in paseoList(result["entries"], max = 200)) {
                val entry = paseoObject(raw)
                remember(paseoObject(entry["agent"]))?.let(items::add)
            }
        }
        // Conversations opened here but not yet sent to the daemon come first.
        if (cursor == null) items.addAll(0, drafts.mapNotNull { sessions[it] })
        val pageInfo = result.obj("pageInfo")
        val next =
            if (pageInfo?.get("hasMore").boolOrNull() == true) pageInfo?.str("nextCursor") else null
        return ServerPage(items.toImmutableList(), next?.takeIf { it.isNotEmpty() })
    }

    /**
     * The runtime is only known once the composer names a model: a new conversation is local until
     * its first prompt.
     */
    override suspend fun createSession(spec: NewSession): Outcome<Session> = call {
        val requested = spec.location
        if (
            !requested?.workspace.isNullOrEmpty() ||
                (!requested?.directory.isNullOrEmpty() && requested?.directory != scopeDir)
        )
            paseoFail(PaseoFailureKind.ScopeMismatch)
        createDraft(spec.title)
    }

    internal suspend fun createDraft(title: String? = null): Session {
        val scope = scopeDir
        transport.connect()
        val now = nowMs()
        val session =
            Session(
                id = SessionId(paseoUuid(random)),
                title = title?.takeIf { it.isNotBlank() } ?: NEW_CONVERSATION_TITLE,
                directory = scope,
                time = SessionTime(createdMs = now, updatedMs = now),
            )
        sessions[session.id.raw] = session
        statuses[session.id.raw] = SessionStatus.Idle
        drafts += session.id.raw
        keepDraft(session.id.raw)
        return session
    }

    override suspend fun createSelectedSession(defaults: SessionSelection): Outcome<Session> =
        call {
            val draft = createDraft()
            val model = defaults.model
            if (model != null && isPaseoProviderId(model.providerId)) {
                draftModels[draft.id.raw] = model
                draftProviders[draft.id.raw] = model.providerId
            }
            val session =
                draft.copy(
                    selection =
                        defaults.copy(
                            modelKnown = model != null,
                            agentKnown = defaults.agent != null,
                        )
                )
            sessions[session.id.raw] = session
            keepDraft(session.id.raw)
            session
        }

    /**
     * Keeps the agent chip selection through an empty draft's first prompt (rechecked when that
     * prompt is sent).
     */
    public suspend fun seedDraftProvider(session: SessionId, providerId: String): Outcome<Unit> =
        call {
            recall(session.raw)
            if (session.raw !in drafts || !isPaseoProviderId(providerId))
                paseoFail(PaseoFailureKind.Unavailable)
            draftProviders[session.raw] = providerId
            keepDraft(session.raw)
        }

    /** Runtime identity of a known agent or a local draft. */
    override fun providerIdForSession(session: SessionId): String? =
        agents[session.raw]?.str("provider") ?: draftProviders[session.raw] ?: identities.draft(session.raw)?.provider

    override suspend fun session(id: SessionId): Outcome<Session> = call {
        recall(id.raw)
        if (id.raw in drafts || isSubagent(id.raw)) return@call sessions.getValue(id.raw)
        fetchAgent(id.raw)
        sessions[id.raw] ?: paseoFail(PaseoFailureKind.NotFound)
    }

    override suspend fun renameSession(id: SessionId, title: String): Outcome<Unit> = call {
        if (isReadOnlySession(id)) paseoFail(PaseoFailureKind.Unavailable)
        val name = paseoString(title.trim(), max = 200)
        recall(id.raw)
        if (id.raw in drafts) {
            sessions[id.raw] = sessions.getValue(id.raw).copy(title = name)
            keepDraft(id.raw)
            return@call
        }
        if (id.raw !in sessions) fetchAgent(id.raw)
        transport.request(
            "update_agent_request",
            jsonOf("agentId" to real(id.raw), "name" to name),
            mutation = true,
        )
    }

    /** Archives rather than deletes: the daemon keeps the provider's own session (B-AGENT-164). */
    override suspend fun deleteSession(id: SessionId): Outcome<Unit> = call {
        if (isReadOnlySession(id)) paseoFail(PaseoFailureKind.Unavailable)
        recall(id.raw)
        if (id.raw !in drafts) {
            if (id.raw !in sessions) fetchAgent(id.raw)
            // The list shows a conversation by its newest record: its older records go with it (PaseoListCopies.kt).
            val older = olderCopiesOf(id.raw)
            transport.request(
                "archive_agent_request",
                jsonOf("agentId" to real(id.raw)),
                mutation = true,
            )
            forget(id.raw)
            identities.forget(id.raw)
            archiveOlderCopies(older)
            return@call
        }
        forget(id.raw)
        identities.forget(id.raw)
    }

    /** Drops a conversation that never reached the daemon (a start that failed). */
    public suspend fun discardDraft(id: SessionId) {
        withContext(lane) {
            if (id.raw in drafts) forget(id.raw)
            identities.forget(id.raw)
        }
    }

    override suspend fun sessionStatuses(): Outcome<ImmutableMap<SessionId, SessionStatus>> = call {
        statuses.entries.associate { SessionId(it.key) to it.value }.toImmutableMap()
    }

    // ---- history

    override suspend fun lastPromptIdentity(session: SessionId): Outcome<PromptRunIdentity?> =
        call {
            val id = paseoString(session.raw, max = 256)
            recall(id)
            if (id in drafts && !draftStarted(id)) return@call null
            if (isSubagent(id)) paseoFail(PaseoFailureKind.Unavailable)
            val directory = scopeDir
            val epoch = locationEpoch
            val socketEpoch = transport.epoch
            val read =
                transport.request(
                    "fetch_agent_request",
                    jsonOf("agentId" to real(id)),
                    expectedEpoch = socketEpoch,
                    beforeSend = { checkLocation(directory, epoch) },
                )
            checkLocation(directory, epoch)
            val agent = read.obj("agent") ?: paseoFail(PaseoFailureKind.NotFound)
            if (agent.str("id") != real(id)) paseoFail(PaseoFailureKind.InvalidResponse)
            if (
                !holds(directory, paseoSession(agent).directory) ||
                    agent["archivedAt"].stringOrNull() != null
            )
                paseoFail(PaseoFailureKind.ScopeMismatch)
            val timeline =
                transport.request(
                    "fetch_agent_timeline_request",
                    jsonOf(
                        "agentId" to real(id),
                        "direction" to "tail",
                        "limit" to 200,
                        "projection" to "projected",
                    ),
                    timeoutMs = HISTORY_TIMEOUT_MS,
                    expectedEpoch = socketEpoch,
                    beforeSend = { checkLocation(directory, epoch) },
                )
            checkLocation(directory, epoch)
            lastPromptIdentity(paseoTimeline(id, timeline, busy = false).messages)
        }

    /** The conversations a person opened in this gateway's life ([historyOpened]); written from any thread. */
    private val historyOpen = MutableStateFlow<Set<String>>(emptySet())

    /** The last history read of each conversation (its newest messages), what a reader that may not wake gets. */
    private val keptHistory = LinkedHashMap<String, ImmutableList<MessageWithParts>>()

    override fun historyOpened(session: SessionId) {
        historyOpen.update { it + session.raw }
    }

    /**
     * Issue 147 (Galaxy S22): Paseo 0.15 starts a saved agent's process whenever it is asked for that agent's timeline,
     * so the home's previews, the return brief, widgets and monitors woke every earlier conversation after the helper
     * started (six agent processes with nothing asked of them; the owner's helper, with 90 conversations, was busy for
     * minutes). A timeline is read when the agent is already running (loaded, a turn on its way), or a person opened the
     * conversation; otherwise the reader gets what this gateway last read of it, or nothing, and nothing starts.
     * `fetch_agent_request` returns the saved record without starting anything.
     */
    private suspend fun mayWake(id: String): Boolean {
        if (id in drafts || id in uncertain || identities.draft(id) != null || isSubagent(id)) return true
        val opened = historyOpen.value
        if (id in opened || app(id) in opened) return true
        if (id in liveAgentSessions || id in turnActive || id in awaitingTurn) return true
        return "activeTurn" in fetchAgent(id)
    }

    override suspend fun messagePage(
        id: SessionId,
        cursor: String?,
        limit: Int,
    ): Outcome<ServerPage<MessageWithParts>> {
        val page: suspend () -> Outcome<ServerPage<MessageWithParts>> = {
            call {
                recall(id.raw)
                if (cursor != null) paseoFail(PaseoFailureKind.Unavailable)
                if (!mayWake(id.raw)) return@call ServerPage(keptHistory[id.raw] ?: persistentListOf(), null)
                val messages = readMessages(id.raw)
                keptHistory.remove(id.raw)
                keptHistory[id.raw] = messages.takeLast(KEPT_HISTORY_MESSAGES).toImmutableList()
                while (keptHistory.size > KEPT_HISTORY_SESSIONS) keptHistory.remove(keptHistory.keys.first())
                ServerPage(messages, null)
            }
        }
        // A timeline read loads the saved agent on the helper (the in-place resume), so it takes
        // the payload lease (B-AGENT-173). Read-only sub-agent children and unstarted drafts load
        // nothing there and stay readable while the host refuses new agent work.
        val loadsNothing =
            isReadOnlySession(id) ||
                ((id.raw in drafts || identities.draft(id.raw) != null) && id.raw !in uncertain)
        return if (loadsNothing) page() else withPayloadLease(page)
    }

    internal suspend fun readMessages(id: String): ImmutableList<MessageWithParts> {
        if (id in drafts && !draftStarted(id)) return persistentListOf()
        if (isSubagent(id)) return readSubagentMessages(id)
        val scope = scopeDir
        val epoch = locationEpoch
        val agent = fetchAgent(id)
        idleGuard.markAwake(id)
        val busy = paseoSessionStatus(agent, nowMs()) == SessionStatus.Busy
        // Later frames wait until the history is in place, as if mapped inline (Dart
        // holdingMessages).
        return transport.requestThen(
            "fetch_agent_timeline_request",
            jsonOf(
                "agentId" to real(id),
                "direction" to "tail",
                "limit" to 0,
                "projection" to "projected",
            ),
            timeoutMs = HISTORY_TIMEOUT_MS,
        ) { result ->
            val entries = result["entries"]
            val timeline =
                if (
                    (entries as? kotlinx.serialization.json.JsonArray)?.size ?: 0 >=
                        BACKGROUND_TIMELINE_ENTRIES
                ) {
                    withContext(mapDispatcher) { paseoTimeline(id, result, busy) }
                } else {
                    paseoTimeline(id, result, busy)
                }
            checkLocation(scope, epoch)
            noteLoadedAgent(id, result)
            if (busy) watchUntilIdle(id)
            // Hydrated items are known from here on: later stream events for them are deltas and
            // snapshots.
            val state = live.getOrPut(id) { PaseoLive() }
            state.tools.clear()
            state.tools.putAll(timeline.tools)
            state.announced.clear()
            state.runId = null
            state.runType = null
            for (message in timeline.messages) {
                // Flutter `turnFailedAfter`: a prompt or later reply words end the failure.
                if (message.info.errorText != null) state.failedBeforeLoad = true
                else if (
                    message.info.role == io.github.eslamasabry.oc.core.model.transcript.Role.User ||
                        message.parts.any {
                            it.type == io.github.eslamasabry.oc.core.model.transcript.PartType.Text &&
                                it.text.isNotBlank()
                        }
                )
                    state.failedBeforeLoad = false
                state.announced[message.info.id] =
                    StringBuilder(message.parts.firstOrNull()?.text.orEmpty())
            }
            result.str("epoch")?.let { state.epoch = it }
            result.obj("endCursor")?.get("seq")?.longOrNull()?.let { state.lastSeq = it }
            uncertain.remove(id)
            backgroundTasks.replace(real(id), timeline.messages)
            // Its sub-agents (an old conversation's too), read beside the history: their cards link
            // when it arrives.
            loadSubagents(id)
            linkMessages(timeline.messages)
        }
    }

    /**
     * Reading a timeline loads the agent under its own id; the answer's loaded snapshot is kept.
     */
    private fun noteLoadedAgent(id: String, timeline: JsonObject) {
        val loaded = timeline.obj("agent") ?: return
        if (loaded.str("id") != real(id) || !daemonHolds(loaded)) return
        if (agents[app(id)]?.str("status") == "error")
            live.getOrPut(app(id)) { PaseoLive() }.failedBeforeLoad = true
        remember(loaded)
    }

    /** Only a loaded agent's snapshot names its `activeTurn` (a turn or null). */
    internal fun daemonHolds(agent: JsonObject): Boolean =
        "activeTurn" in agent && agent.str("status") in setOf("initializing", "running", "idle")

    private val watching = HashSet<String>()

    /**
     * A reply loaded while still running can finish before this gateway hears its stream: ask every
     * 2 s for up to 3 min; two idle answers in a row end the turn here too.
     */
    private fun watchUntilIdle(id: String) {
        if (!watching.add(id)) return
        scope.launch {
            try {
                var idle = 0
                repeat(90) {
                    delay(2_000)
                    if (closed || id in turnActive) return@launch
                    val agent =
                        try {
                            fetchAgent(id, reconcileStatus = false)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: PaseoException) {
                            return@repeat
                        }
                    if (paseoSessionStatus(agent, nowMs()) == SessionStatus.Busy) {
                        idle = 0
                        return@repeat
                    }
                    if (++idle < 2) return@repeat
                    emitStatus(id, SessionStatus.Idle)
                    emit(GatewayEvent.RunEnded(SessionId(id), RunOutcome.Succeeded))
                    return@launch
                }
            } finally {
                watching.remove(id)
            }
        }
    }

    override suspend fun cardSessionIdle(session: SessionId): Outcome<Boolean> =
        genUiSessionIdle(session)

    override suspend fun cardHistoryPage(
        session: SessionId,
        cursor: String?,
        limit: Int,
    ): Outcome<ServerPage<MessageWithParts>> =
        when (val read = genUiHistoryPage(session, cursor, limit)) {
            is Outcome.Failed -> read
            is Outcome.Ok ->
                Outcome.Ok(ServerPage(read.value.items.toImmutableList(), read.value.olderCursor))
        }

    override suspend fun todos(id: SessionId): Outcome<ImmutableList<Todo>> =
        Outcome.Ok(persistentListOf())

    /** What the agent changed: the uncommitted work in the folder it runs in (B-AGENT-157). */
    override suspend fun diff(id: SessionId): Outcome<ImmutableList<FileDiff>> = call {
        readSessionDiff(id.raw)
    }

    /** AGENT-2: the same operations at another folder of this daemon (a worktree, say). */
    internal val workspaceOperations = PaseoWorkspaceOperations(this)

    override fun operationsAt(location: ServerLocation): ServerOperationsGateway =
        PaseoWorkspaceOperations(this, location)

    override suspend fun workingTreeAt(location: ServerLocation): Outcome<ImmutableList<FileDiff>> =
        workspaceOperations.changesAt(location)

    // ---- prompts

    override fun createPromptMessageId(): MessageId = MessageId(paseoUuid(random))

    override suspend fun prompt(
        session: SessionId,
        prompt: OutgoingPrompt,
        commandId: String?,
    ): Outcome<PromptAdmission> =
        send(
            session.raw,
            prompt.clientMessageId?.raw ?: paseoUuid(random),
            prompt,
            existingOnly = false,
            beforeSend = null,
        )

    /**
     * Exact dispatch correlation (B-AGENT-155): the caller's id is forwarded after the final fence.
     */
    override suspend fun promptWithMessageId(
        session: SessionId,
        messageId: MessageId,
        prompt: OutgoingPrompt,
        beforeSend: () -> Boolean,
    ): Outcome<PromptAdmission> =
        send(session.raw, messageId.raw, prompt, existingOnly = true, beforeSend = beforeSend)

    override suspend fun promptNewSessionWithMessageId(
        session: SessionId,
        messageId: MessageId,
        prompt: OutgoingPrompt,
        beforeSend: () -> Boolean,
    ): Outcome<PromptAdmission> =
        send(session.raw, messageId.raw, prompt, existingOnly = false, beforeSend = beforeSend)

    private suspend fun send(
        sessionId: String,
        messageId: String,
        prompt: OutgoingPrompt,
        existingOnly: Boolean,
        beforeSend: (() -> Boolean)?,
    ): Outcome<PromptAdmission> {
        // Claude's sub-agents answer only their main conversation.
        if (withContext(lane) { isSubagent(sessionId) }) return unavailable("subagentReplies")
        val images = paseoImages(prompt.attachments)
        if (images is PaseoImages.Refused) {
            return Outcome.Failed(
                Failure.Unavailable(
                    FeatureId("promptAttachments"),
                    DETAILS.details("picture ${images.problem.name}"),
                )
            )
        }
        // PZ5: whether this prompt's create or send frame was handed to the socket. A refusal
        // before that (the runtime cannot start, a mode it lacks, the phone said no) sent nothing.
        var wired = false
        var refusedBeforeWire = false
        val outcome = withPayloadLease {
            call {
                withPayloadUse {
                    try {
                        sendPrompt(
                            sessionId,
                            messageId,
                            prompt,
                            (images as PaseoImages.Ok).images,
                            existingOnly,
                        ) {
                            (beforeSend?.invoke() ?: true).also { if (it) wired = true }
                        }
                    } catch (e: PaseoException) {
                        // Fault 2 (daemon unreachable): a link that could not be (re)opened fails
                        // Disconnected before the prompt's fence, so its frame was never written either.
                        if (!wired && e.kind in NOTHING_WIRED) refusedBeforeWire = true
                        throw e
                    }
                }
            }
        }
        // The delivery engine reads only a nothing-sent failure as "not sent, try again"; any other
        // reads as "may have arrived" and leaves the person a bubble no one can confirm.
        if (refusedBeforeWire && outcome is Outcome.Failed) {
            return Outcome.Failed(
                Failure.Unavailable(FeatureId("agentStart"), outcome.failure.details)
            )
        }
        // A lost answer is Uncertain: look it up, never resend (plan 04 §11.1).
        val failure = (outcome as? Outcome.Failed)?.failure
        return if (
            failure is Failure.Refused &&
                failure.reason ==
                    io.github.eslamasabry.oc.core.common.RefusalReason.DispatchUncertain
        ) {
            Outcome.Ok(PromptAdmission.Uncertain)
        } else {
            outcome
        }
    }

    /**
     * A denied acquisition dispatches nothing; cancellation and all RPC outcomes release the owned
     * reservation.
     */
    internal suspend fun <T> withPayloadLease(operation: suspend () -> Outcome<T>): Outcome<T> {
        val acquire = payloadLease ?: return operation()
        val directory = locationState.value.directory
        val generation = payloadGeneration.value
        val reservation =
            try {
                acquire()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return Outcome.Failed(Failure.Unavailable(FeatureId("phoneAgentPayload")))
            }
        if (reservation is Outcome.Failed) return reservation
        val lease = (reservation as Outcome.Ok).value
        try {
            val ready =
                try {
                    lease.awaitReady()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return Outcome.Failed(Failure.Unavailable(FeatureId("phoneAgentPayload")))
                }
            if (ready is Outcome.Failed) return ready
            return withContext(lane) {
                if (closed || directoryValue != directory || payloadGeneration.value != generation) {
                    staleLog.w { "refused as stale: the connection moved while the phone's agents got ready" }
                    Outcome.Failed(PaseoException(PaseoFailureKind.ScopeMismatch).toFailure())
                }
                else operation()
            }
        } finally {
            try {
                lease.release()
            } catch (_: Exception) {
                /* Release never replaces dispatch truth. */
            }
        }
    }

    internal suspend fun sendPrompt(
        rawSessionId: String,
        messageId: String,
        prompt: OutgoingPrompt,
        images: List<JsonObject>,
        existingOnly: Boolean,
        beforeSend: (() -> Boolean)?,
    ): PromptAdmission {
        // A card observed by another gateway carries the daemon id; local state stays keyed by the
        // app id.
        val sessionId = app(rawSessionId)
        recall(sessionId)
        if (isReadOnlySession(SessionId(sessionId))) paseoFail(PaseoFailureKind.Unavailable)
        if (existingOnly && sessionId in drafts) paseoFail(PaseoFailureKind.Unavailable)
        if (
            messageId.isEmpty() ||
                messageId.length > 256 ||
                messageId.any { it.code <= 0x1f || it.code == 0x7f }
        ) {
            paseoFail(PaseoFailureKind.InvalidResponse)
        }
        if (prompt.mentions.isNotEmpty() || prompt.delivery != null)
            paseoFail(PaseoFailureKind.Unavailable)
        if (sendIsUncertain(sessionId)) paseoFail(PaseoFailureKind.DeliveryUnknown)
        val scope = scopeDir
        val epoch = locationEpoch
        val text = paseoString(prompt.text, max = 1024 * 1024, empty = true)
        val model = prompt.model?.model
        val variant = prompt.model?.variant
        val fence: () -> Unit = {
            if (beforeSend != null && !beforeSend()) paseoFail(PaseoFailureKind.StaleRequest)
        }
        awaitingTurn += sessionId
        publishRecovery(sessionId)
        idleGuard.markAwake(sessionId)
        try {
            if (sessionId in drafts) {
                createAgent(
                    sessionId,
                    text,
                    messageId,
                    model ?: draftModels[sessionId] ?: draftDefaultModel(sessionId),
                    prompt.agent,
                    variant ?: draftVariants[sessionId],
                    images,
                    fence,
                )
            } else {
                if (sessionId !in agents) fetchAgent(sessionId)
                val runtime =
                    agents[sessionId]?.str("provider") ?: paseoFail(PaseoFailureKind.Unavailable)
                requireProviderAvailable(runtime)
                checkLocation(scope, epoch)
                if (model != null && model.providerId != runtime)
                    paseoFail(PaseoFailureKind.Unavailable)
                // B-AGENT-144: a newly created/live session continues without restoration proof. A
                // reopened ACP row
                // (or one whose persistence handle is gone) needs an explicit, acknowledged new
                // chat: the host could
                // otherwise fall back to a fresh native session behind this id and lose the context
                // silently.
                val agent = agents[sessionId] ?: paseoFail(PaseoFailureKind.Unavailable)
                val continuation =
                    paseoHostAgentContinuation(
                        sessionId,
                        agent,
                        live = sessionId in liveAgentSessions || daemonHolds(agent),
                    )
                if (continuation.requiresNewChat) paseoFail(PaseoFailureKind.NewChatRequired)
                checkLocation(scope, epoch)
                applySelection(sessionId, model, prompt.agent, variant)
                val realId = real(sessionId)
                transport.request(
                    "send_agent_message_request",
                    jsonOf(
                            "agentId" to realId,
                            "text" to text,
                            "messageId" to messageId,
                            // A message sent while the agent works joins that turn (agent-prompt.js
                            // steerOrReplace).
                            "activeTurnBehavior" to "steer",
                            "images" to images.takeIf { it.isNotEmpty() },
                        )
                        .withoutNulls(),
                    mutation = true,
                    timeoutMs = SEND_TIMEOUT_MS,
                    beforeSend = {
                        checkLocation(scope, epoch)
                        if (real(sessionId) != realId) paseoFail(PaseoFailureKind.StaleRequest)
                        fence()
                    },
                )
            }
            checkLocation(scope, epoch)
            statuses[sessionId] = SessionStatus.Busy
            wakeSubagents(sessionId)
            return PromptAdmission.Confirmed(null)
        } catch (e: PaseoException) {
            awaitingTurn.remove(sessionId)
            publishRecovery(sessionId)
            if (sessionId !in drafts)
                resumeFailed.note(
                    sessionId,
                    e.kind,
                    live = sessionId in liveAgentSessions || agents[sessionId]?.let(::daemonHolds) == true,
                )
            publishContinuations()
            if (e.kind == PaseoFailureKind.DeliveryUnknown) uncertain += sessionId
            throw e
        }
    }

    /**
     * PZ5: a new conversation nobody picked a model or runtime for starts where [chatDefaults] says
     * it will, the snapshot's default runtime and model (Flutter's controller sends that model), not
     * the hard-coded [DEFAULT_PROVIDER] a daemon may not run (Paseo 0.15.3 with only OpenCode
     * enabled lists Claude as `unavailable`, so every such first message was refused before it left
     * the phone). Where [DEFAULT_PROVIDER] itself is the default nothing changes: the daemon picks
     * its model.
     */
    private suspend fun draftDefaultModel(id: String): ModelRef? {
        if (draftProviders[id] != null) return null
        // A computer that runs Claude (switched on, not `unavailable`) keeps starting there exactly
        // as before, also while Claude is still loading or needs a sign-in: that reason is shown
        // ("not sent"), never a silent start on another runtime picked from a half-ready snapshot.
        val claude = providerSnapshot().firstOrNull { it.str("provider") == DEFAULT_PROVIDER }
        if (
            claude != null &&
                claude["enabled"].boolOrNull() != false &&
                claude.str("status") != "unavailable"
        )
            return null
        val defaults = readProviders()
        val provider = defaults.defaultProviderId ?: return null
        if (provider == DEFAULT_PROVIDER) return null
        return ModelRef(provider, defaults.defaultModelId ?: DEFAULT_MODEL)
    }

    /**
     * B-190 `agent_start`: times one agent start and tells [agentStartObserver] the runtime id, whether it started and,
     * if not, the failure kind's name. Only fixed words leave; a stale or cancelled request is not an agent failure.
     */
    private suspend fun createAgent(
        id: String,
        prompt: String,
        messageId: String,
        model: ModelRef?,
        requestedMode: String?,
        variant: String?,
        images: List<JsonObject>,
        fence: () -> Unit,
    ) {
        val provider =
            if (model == null || model.providerId.isEmpty()) draftProviders[id] ?: DEFAULT_PROVIDER
            else model.providerId
        val started = nowMs()
        try {
            startAgent(id, prompt, messageId, model, requestedMode, variant, images, fence)
            agentStartObserver?.invoke(provider, null, nowMs() - started)
        } catch (e: PaseoException) {
            if (e.kind != PaseoFailureKind.StaleRequest && e.kind != PaseoFailureKind.ScopeMismatch)
                agentStartObserver?.invoke(provider, e.kind, nowMs() - started)
            throw e
        }
    }

    private suspend fun startAgent(
        id: String,
        prompt: String,
        messageId: String,
        model: ModelRef?,
        requestedMode: String?,
        variant: String?,
        images: List<JsonObject>,
        fence: () -> Unit,
    ) {
        val scope = scopeDir
        val epoch = locationEpoch
        val provider =
            if (model == null || model.providerId.isEmpty()) draftProviders[id] ?: DEFAULT_PROVIDER
            else model.providerId
        requireProviderAvailable(provider)
        checkLocation(scope, epoch)
        when (val admitted = beforeAgentStart?.invoke()) {
            is Outcome.Failed ->
                throw PaseoException(PaseoFailureKind.Unavailable, "The phone refused a new agent")
            else -> Unit
        }
        checkLocation(scope, epoch)
        val modes = modesFor(provider)
        val wanted = requestedMode ?: if (id in planRequested) PaseoPlanModes.APP_PLAN else null
        notePlan(id, wanted)
        val mode = planned(provider, wanted, modes) ?: defaultProviderModes[provider]
        // A runtime with a required mode must list it (0.9.2 may list none on a phone: then it is
        // sent by name).
        if (
            provider in defaultProviderModes &&
                (mode == null || (modes.isNotEmpty() && mode !in modes))
        ) {
            paseoFail(PaseoFailureKind.Unavailable)
        }
        val sendMode =
            mode != null &&
                (mode in modes || (modes.isEmpty() && defaultProviderModes[provider] == mode))
        val title = sessions[id]?.title
        val sentAt = nowMs()
        creating++
        val result = try {
            transport.request(
                "create_agent_request",
                jsonOf(
                    "config" to jsonOf(
                        "provider" to provider,
                        "cwd" to scope,
                        "model" to model?.modelId?.takeIf { it.isNotEmpty() && it != DEFAULT_MODEL },
                        "modeId" to mode?.takeIf { sendMode },
                        "thinkingOptionId" to variant?.takeIf { it.isNotEmpty() },
                        "title" to title?.takeIf { it != NEW_CONVERSATION_TITLE },
                        "featureValues" to
                            (agentTools.featureValues(id)
                                ?: draftFeatureValues[id]?.takeIf { it.isNotEmpty() }?.let(::JsonObject)),
                        // Issue 147: an agent in a folder of the phone's storage is told what that storage can't do.
                        "systemPrompt" to PaseoStorageNote.forFolder(scope, transport.serverVersion),
                    ).withoutNulls(),
                    "initialPrompt" to prompt,
                    "images" to images.takeIf { it.isNotEmpty() },
                    "clientMessageId" to messageId,
                    "labels" to emptyMap<String, String>(),
                ).withoutNulls(),
                mutation = true,
                timeoutMs = CREATE_TIMEOUT_MS,
                beforeSend = {
                    checkLocation(scope, epoch)
                    fence()
                },
                answerErrors = true,
            )
        } catch (e: PaseoException) {
            if (e.kind == PaseoFailureKind.DeliveryUnknown) uncertainStarts[id] = PaseoUncertainStart(messageId, provider, sentAt)
            throw e
        } finally {
            creating--
            if (creating == 0 && closed) heldEvents.clear()
        }
        // Issue 147: the helper's own create handler answered that it failed (`agent_create_failed`, e.g. Claude
        // Code's "Failed to authenticate: OAuth session expired"): nothing was made, so the message was not sent. Before,
        // that answer read as a send of unknown fate ("didn't confirm"). Any other error answer keeps its meaning.
        if (result.str("status") == "agent_create_failed")
            throw PaseoException(PaseoFailureKind.AgentRefused, result.str("error")?.let(transport::withoutPassword))
        result.str("error")?.takeIf { it.isNotEmpty() }?.let {
            throw PaseoException(PaseoFailureKind.Unavailable, transport.withoutPassword(it))
        }
        val agent = paseoReply("create_agent_response") { paseoObject(result["agent"]) }
        checkLocation(scope, epoch)
        if (agent.str("provider") != provider) paseoFail(PaseoFailureKind.InvalidResponse)
        val realId = paseoString(agent["id"], max = 256)
        realIds[id] = realId
        appIds[realId] = id
        identities.created(id, realId)
        remember(agent) ?: paseoFail(PaseoFailureKind.ScopeMismatch)
        if (agent.str("status") != "error" && agent.str("status") != "closed")
            liveAgentSessions += id
        drafts.remove(id)
        draftProviders.remove(id)
        draftModels.remove(id)
        draftVariants.remove(id)
        draftFeatureValues.remove(id)
        // Pushes that raced ahead of the create answer (B-AGENT-163).
        if (creating == 0) {
            val held = heldEvents.toList()
            heldEvents.clear()
            held.forEach(::onEvent)
        }
    }

    /**
     * Applies a changed mode, model or thinking level before a follow-up turn. Options the runtime
     * lacks are ignored.
     */
    private suspend fun applySelection(
        id: String,
        model: ModelRef?,
        mode: String?,
        variant: String?,
    ) {
        val scope = scopeDir
        val epoch = locationEpoch
        var agent = agents[id] ?: return
        val modeIds =
            agent.arr("availableModes").orEmpty().mapNotNull { it.objectOrNull()?.str("id") }
        notePlan(id, mode)
        val sent = planned(agent.str("provider"), mode, modeIds)
        if (sent != null && sent != agent.str("currentModeId") && sent in modeIds) {
            transport.request(
                "set_agent_mode_request",
                jsonOf("agentId" to real(id), "modeId" to sent),
                mutation = true,
            )
            agent = agent.with("currentModeId", JsonPrimitive(sent))
        }
        if (
            model != null &&
                model.providerId == agent.str("provider") &&
                model.modelId.isNotEmpty() &&
                model.modelId != DEFAULT_MODEL &&
                model.modelId != agent.str("model")
        ) {
            transport.request(
                "set_agent_model_request",
                jsonOf("agentId" to real(id), "modelId" to model.modelId),
                mutation = true,
            )
            agent = agent.with("model", JsonPrimitive(model.modelId))
        }
        checkLocation(scope, epoch)
        agents[id] = agent
        if (variant != null) {
            agent = setThinking(id, agent, variant)
            checkLocation(scope, epoch)
            remember(agent)
        }
    }

    private suspend fun setThinking(id: String, agent: JsonObject, variant: String): JsonObject {
        val thinking = variant.ifEmpty { null }
        if (
            thinking == null &&
                (agent["thinkingOptionId"] == null || agent["thinkingOptionId"] is JsonNull)
        )
            return agent
        transport.request(
            "set_agent_thinking_request",
            JsonObject(
                mapOf(
                    "agentId" to JsonPrimitive(real(id)),
                    "thinkingOptionId" to (thinking?.let(::JsonPrimitive) ?: JsonNull),
                )
            ),
            mutation = true,
        )
        return agent.with("thinkingOptionId", thinking?.let(::JsonPrimitive) ?: JsonNull).also {
            agents[id] = it
        }
    }

    override suspend fun shell(
        session: SessionId,
        command: String,
        agent: String,
        model: ModelSelection?,
    ): Outcome<Unit> = unavailable("conversationShell")

    /**
     * The runtime's own commands run as `/name args` in an ordinary prompt (Dart commands.dart).
     */
    override suspend fun slashCommand(
        session: SessionId,
        command: String,
        args: String,
        model: ModelSelection?,
    ): Outcome<Unit> {
        val name = command.trim().removePrefix("/")
        if (name.isEmpty() || name.startsWith("__")) return unavailable("slashCommands")
        val text = if (args.isBlank()) "/$name" else "/$name $args"
        return when (val sent = prompt(session, OutgoingPrompt(text = text, model = model))) {
            is Outcome.Ok -> Outcome.Ok(Unit)
            is Outcome.Failed -> sent
        }
    }

    override suspend fun stop(session: SessionId, resume: Boolean): Outcome<StopResult> = call {
        if (isReadOnlySession(session)) paseoFail(PaseoFailureKind.Unavailable)
        if (session.raw in drafts) return@call StopResult.NothingRunning
        // The helper answers a cancel of an idle agent with success, so its answer cannot say whether anything ran:
        // what the stream last said does (an idle parent whose sub-agent works is the case).
        val idle = statuses[session.raw] == SessionStatus.Idle
        live[session.raw]?.stopAsked = true
        transport.request(
            "cancel_agent_request",
            jsonOf("agentId" to real(paseoString(session.raw, max = 256))),
            mutation = true,
        )
        if (idle) StopResult.NothingRunning else StopResult.Stopped
    }

    /**
     * Claude Code, Codex, OpenCode and Pi steer a running turn; ACP agents restart it. Null until
     * the agent is known.
     */
    override fun midTurnPrompt(session: SessionId): MidTurnPrompt? {
        val provider = agents[app(session.raw)]?.str("provider") ?: return null
        return if (provider in STEERING_PROVIDERS) MidTurnPrompt.JoinsTurn
        else MidTurnPrompt.RestartsTurn
    }

    // ---- selection

    override suspend fun setSessionModel(
        session: SessionId,
        model: ModelRef,
        variant: String,
    ): Outcome<Unit> = call {
        if (isReadOnlySession(session)) paseoFail(PaseoFailureKind.Unavailable)
        val id = session.raw
        recall(id)
        if (id in drafts) {
            val provider = providerIdForSession(session)
            if (provider != null && provider != model.providerId)
                paseoFail(PaseoFailureKind.Unavailable)
            draftProviders[id] = model.providerId
            draftModels[id] = model
            draftVariants[id] = variant
            sessions[id]?.let { draft ->
                sessions[id] =
                    draft.copy(
                        selection =
                            SessionSelection(
                                model,
                                variant,
                                draft.selection?.agent,
                                modelKnown = true,
                                agentKnown = draft.selection?.agentKnown ?: false,
                            )
                    )
            }
            keepDraft(id)
            return@call
        }
        // B-399: the model list names what the agent reads back as; a gateway that has not read it yet reads it first.
        val unnamed = providerEntries == null && model.providerId !in listedModels
        if (unnamed) providerSnapshot(waitingFor = model.providerId)
        if (id !in agents) fetchAgent(id)
        val agent = agents[id]
        if (agent == null || model.providerId != agent.str("provider"))
            paseoFail(PaseoFailureKind.Unavailable)
        setLiveModel(id, agent, model, variant)
    }

    /**
     * The model and thinking level of an agent the daemon holds. B-399: "default" is the app's own word for "the
     * runtime's model" (a runtime that lists none): it is never sent as a model id, as when the agent is created and
     * when a prompt carries it ([applySelection]). Before, a follow-up sent it and read another id back, which was
     * refused as a stale connection.
     */
    private suspend fun setLiveModel(id: String, agent: JsonObject, model: ModelRef, variant: String) {
        val scope = scopeDir
        val epoch = locationEpoch
        var updated = agent
        if (model.modelId.isNotEmpty() && model.modelId != DEFAULT_MODEL) {
            transport.request(
                "set_agent_model_request",
                jsonOf("agentId" to real(id), "modelId" to model.modelId),
                mutation = true,
            )
            checkLocation(scope, epoch)
            // A successful model change is kept even if the thinking request that follows fails.
            updated = agent.with("model", JsonPrimitive(model.modelId))
            remember(updated)
        }
        updated = setThinking(id, updated, variant)
        checkLocation(scope, epoch)
        remember(updated)
    }

    override suspend fun setSessionAgent(session: SessionId, agent: String): Outcome<Unit> = call {
        if (isReadOnlySession(session)) paseoFail(PaseoFailureKind.Unavailable)
        val id = session.raw
        if (id in drafts) return@call
        if (id !in agents) fetchAgent(id)
        val current = agents[id] ?: paseoFail(PaseoFailureKind.Unavailable)
        val listed = current.arr("availableModes").orEmpty().mapNotNull { it.objectOrNull()?.str("id") }
        val mode = planned(current.str("provider"), agent, listed) ?: agent
        transport.request(
            "set_agent_mode_request",
            jsonOf("agentId" to real(id), "modeId" to mode),
            mutation = true,
        )
        remember(current.with("currentModeId", JsonPrimitive(mode)))
    }

    /**
     * The mode to send for the app's [mode] ([PaseoPlanModes]): Plan becomes the agent's own read-only or plan mode;
     * an agent that lists modes but none of those refuses Plan (nothing is sent, never run in its normal mode). Any
     * other mode, and Plan to an agent that lists no modes at all, stay as they were.
     */
    /** Sessions the person put in Plan (before the agent lists its mode): the app declines changes in them. */
    internal val planRequested: MutableSet<String> = HashSet()

    private fun notePlan(id: String, mode: String?) {
        if (mode == null) return
        if (mode == PaseoPlanModes.APP_PLAN) planRequested += id else planRequested -= id
    }

    /** A new conversation started in Plan: its first turn starts in the agent's read-only mode. */
    public suspend fun seedDraftPlan(session: SessionId): Outcome<Unit> = call {
        recall(session.raw)
        if (session.raw !in drafts) paseoFail(PaseoFailureKind.Unavailable)
        planRequested += session.raw
        keepDraft(session.raw)
    }

    private fun planned(provider: String?, mode: String?, listed: List<String>): String? {
        if (mode != PaseoPlanModes.APP_PLAN || listed.isEmpty()) return mode
        return PaseoPlanModes.planMode(provider, listed)
            ?: throw PaseoException(PaseoFailureKind.NoPlanMode, "The agent lists no plan or read-only mode")
    }

    // ---- providers, models and modes

    override suspend fun providers(): Outcome<ProvidersResponse> = call { readProviders() }

    override suspend fun configuredProviders(): Outcome<ProvidersResponse> = providers()

    internal suspend fun readProviders(): ProvidersResponse {
        val providers = ArrayList<ProviderInfo>()
        var defaultProvider: String? = null
        var defaultModel: String? = null
        for (entry in providerSnapshot()) {
            val id = entry.str("provider") ?: continue
            if (!paseoProviderCanStart(entry)) continue
            val modelIds = ArrayList<String>()
            val modelData = LinkedHashMap<String, JsonObject>()
            var providerDefault: String? = null
            for (raw in entry.arr("models").orEmpty().take(500)) {
                val m = raw.objectOrNull() ?: continue
                val modelId =
                    m.str("id")?.takeIf { it.isNotEmpty() && it.length <= 256 } ?: continue
                if (m["isSelectable"].boolOrNull() == false || modelId in modelIds) continue
                modelIds += modelId
                val window =
                    m["contextWindowMaxTokens"].numberOrNull()?.takeIf { it > 0 && it.isFinite() }
                var data =
                    jsonOf(
                            "id" to modelId,
                            "name" to (m.str("label")?.takeIf { it.isNotEmpty() } ?: modelId),
                            "limit" to window?.let { mapOf("context" to it.toLong()) },
                        )
                        .withoutNulls()
                data = JsonObject(data + thinkingModelData(m))
                if (m["isDefault"].boolOrNull() == true) {
                    providerDefault = providerDefault ?: modelId
                    data = data.with("isDefault", JsonPrimitive(true))
                }
                modelData[modelId] = data
            }
            if (modelIds.isEmpty()) {
                modelIds += DEFAULT_MODEL
                modelData[DEFAULT_MODEL] = jsonOf("id" to DEFAULT_MODEL, "name" to "Default model")
            }
            providers +=
                ProviderInfo(
                    id,
                    paseoHostAgentName(id),
                    modelIds.toImmutableList(),
                    modelData.toImmutableMap(),
                )
            if (defaultProvider == null || id == DEFAULT_PROVIDER) {
                defaultProvider = id
                defaultModel = providerDefault ?: modelIds.first()
            }
        }
        val list = providers.toImmutableList()
        return ProvidersResponse(list, list, defaultProvider, defaultModel)
    }

    /**
     * Paseo 0.9.2 sends per-model thinking options; their ids are kept verbatim for
     * set_agent_thinking_request.
     */
    private fun thinkingModelData(model: JsonObject): Map<String, JsonElement> {
        val variants = LinkedHashMap<String, JsonObject>()
        for (raw in model.arr("thinkingOptions").orEmpty().take(64)) {
            val option = raw.objectOrNull() ?: continue
            val id =
                option.str("id")?.takeIf { it.isNotEmpty() && it.length <= 256 && it !in variants }
                    ?: continue
            variants[id] =
                jsonOf(
                        "label" to option.str("label")?.takeIf { it.isNotEmpty() },
                        "isDefault" to
                            (option["isDefault"].boolOrNull() == true ||
                                    model.str("defaultThinkingOptionId") == id)
                                .takeIf { it },
                    )
                    .withoutNulls()
        }
        if (variants.isEmpty()) return emptyMap()
        return mapOf(
            "variants" to JsonObject(variants),
            "capabilities" to jsonOf("reasoning" to true),
        )
    }

    /**
     * The daemon's modes stand where OpenCode's agents do (the default runtime's, its own default
     * first).
     */
    override suspend fun agents(): Outcome<ImmutableList<AgentInfo>> = call {
        providerSnapshot()
        val names = modesFor(DEFAULT_PROVIDER).toMutableList()
        if (names.isEmpty()) names += "default"
        val preferred = defaultModeFor(DEFAULT_PROVIDER) ?: defaultProviderModes[DEFAULT_PROVIDER]
        if (preferred != null && names.remove(preferred)) names.add(0, preferred)
        names
            .map { AgentInfo(name = it, mode = "primary", color = null, model = null) }
            .toImmutableList()
    }

    /** The composer's starting model and mode. */
    public suspend fun chatDefaults(): Outcome<ChatDefaults> = call {
        val response = readProviders()
        val provider = response.defaultProviderId
        val model = response.defaultModelId
        val modes = if (provider == null) emptyList() else modesFor(provider)
        ChatDefaults(
            model = if (provider == null || model == null) null else ModelRef(provider, model),
            agent = if ("default" in modes || modes.isEmpty()) "default" else modes.first(),
        )
    }

    /**
     * Just after the daemon starts every runtime reports `loading` while it asks each CLI for its
     * models: wait briefly for a settled snapshot; past the limit answer with what is ready and
     * cache nothing (B-AGENT-162).
     */
    internal suspend fun providerSnapshot(waitingFor: String? = null): List<JsonObject> {
        providerEntries?.let {
            return it
        }
        val scope = scopeDir
        val epoch = locationEpoch
        val revision = providerRevision
        var entries = emptyList<JsonObject>()
        for (attempt in 0 until providerWarmupAttempts) {
            if (attempt > 0) delay(providerWarmupIntervalMs)
            val result =
                transport.request(
                    "get_providers_snapshot_request",
                    jsonOf("cwd" to scope),
                    timeoutMs = PROVIDERS_TIMEOUT_MS,
                )
            checkLocation(scope, epoch)
            entries =
                paseoReply("get_providers_snapshot_response") {
                    paseoList(result["entries"], max = 256).mapNotNull { it.objectOrNull() }
                }
            for (entry in entries) {
                val listed = entry.str("provider")?.takeIf { !entry.arr("models").isNullOrEmpty() } ?: continue
                listedModels[listed] = entry
            }
            if (entries.none { it.str("status") == "loading" }) {
                if (revision == providerRevision) {
                    providerEntries = entries
                    refreshCanonicalModels()
                }
                break
            }
            // A send needs this conversation's provider only. A partial snapshot is never cached as the catalog.
            if (waitingFor != null && entries.none { it.str("provider") == waitingFor && it.str("status") == "loading" })
                break
        }
        return entries
    }

    internal suspend fun requireProviderAvailable(id: String) {
        if (!isPaseoProviderId(id)) paseoFail(PaseoFailureKind.Unavailable)
        var entry = providerEntry(id)
        if (!paseoProviderCanStart(entry) && entry["enabled"].boolOrNull() != false && recheckProvider(id))
            entry = providerEntry(id)
        if (!paseoProviderCanStart(entry)) {
            // The helper's own word for why ("AuthRequired", "not installed"), for Details.
            val reason =
                entry.str("error")?.takeIf { it.isNotBlank() }
                    ?: if (entry["enabled"].boolOrNull() == false) "Provider $id is disabled"
                    else "Provider $id is not ready (${entry.str("status")})"
            throw PaseoException(PaseoFailureKind.Unavailable, reason)
        }
    }

    private suspend fun providerEntry(id: String): JsonObject {
        val matches = providerSnapshot(waitingFor = id).filter { it.str("provider") == id }
        if (matches.size != 1) paseoFail(PaseoFailureKind.Unavailable)
        return matches.single()
    }

    /**
     * Issue 147: the helper keeps each agent's last check (Paseo 0.15 re-checks only when asked), also one that ran
     * before the person signed in ("Authentication required") or that a busy phone ran past while the helper started.
     * Before, a start or a send refused on that old answer until the helper itself restarted, whatever the person did.
     * A refusal now asks the helper to check that one agent again first, at most once per [PROVIDER_RECHECK_MS]. False
     * when no new check was made.
     */
    private suspend fun recheckProvider(id: String): Boolean {
        val now = nowMs()
        val last = providerRechecks[id]
        if (last != null && now - last in 0 until PROVIDER_RECHECK_MS) return false
        providerRechecks[id] = now
        val scope = scopeDir
        val epoch = locationEpoch
        try {
            transport.request(
                "refresh_providers_snapshot_request",
                jsonOf("cwd" to scope, "providers" to listOf(id)),
                timeoutMs = PROVIDERS_TIMEOUT_MS,
            )
        } catch (e: PaseoException) {
            if (e.kind == PaseoFailureKind.StaleRequest) throw e
            return false
        }
        checkLocation(scope, epoch)
        providerEntries = null
        providerRevision++
        return true
    }

    internal fun modesFor(provider: String): List<String> =
        providerEntries
            ?.firstOrNull { it.str("provider") == provider }
            ?.arr("modes")
            .orEmpty()
            .mapNotNull { it.objectOrNull()?.str("id") }

    private fun defaultModeFor(provider: String): String? =
        providerEntries
            ?.firstOrNull { it.str("provider") == provider }
            ?.str("defaultModeId")
            ?.takeIf { it.isNotEmpty() }

    // ---- permissions, questions and ACP host agents (requests/PaseoRequestBook, slice C)

    /**
     * The permissions and questions of this gateway's folder (lane-confined; read through the calls
     * below).
     */
    public val requests: PaseoRequestBook =
        PaseoRequestBook(
            object : PaseoRequestHost {
                override val epoch: Int
                    get() = transport.epoch

                override val connected: Boolean
                    get() = !closed && transport.connected

                override val scope: String?
                    get() = directoryValue

                override val locationEpoch: Int
                    get() = this@PaseoGateway.locationEpoch

                override val displayCardsWireSupported: Boolean
                    get() =
                        io.github.eslamasabry.oc.protocol.paseo.PaseoTestedVersions.paseoSupports(
                            transport.serverVersion
                        )

                override fun realId(appId: String): String = real(appId)

                override fun providerOf(appId: String): String? =
                    agents[appId]?.str("provider") ?: draftProviders[appId]

                override fun directoryOf(appId: String): String? = agents[appId]?.str("cwd")

                override fun inPlan(appId: String): Boolean =
                    appId in planRequested ||
                        agents[appId]?.let {
                            PaseoPlanModes.isPlanMode(it.str("provider"), it.str("currentModeId"))
                        } == true

                override suspend fun request(
                    type: String,
                    body: JsonObject,
                    mutation: Boolean,
                    expectedEpoch: Int,
                ): JsonObject =
                    transport.request(
                        type,
                        body,
                        mutation = mutation,
                        expectedEpoch = expectedEpoch,
                    )

                override suspend fun send(type: String, body: JsonObject, expectedEpoch: Int) {
                    transport.send(type, body, expectedEpoch)
                }

                override fun emit(event: GatewayEvent) = this@PaseoGateway.emit(event)

                // Typed question events for attention, plus a refresh hint for list readers.
                override fun questionChanged(signal: PaseoQuestionSignal) {
                    this@PaseoGateway.emit(
                        when (signal) {
                            is PaseoQuestionSignal.Asked ->
                                GatewayEvent.QuestionAsked(signal.question)
                            is PaseoQuestionSignal.Settled ->
                                GatewayEvent.QuestionSettled(signal.sessionId, signal.requestId)
                        }
                    )
                    this@PaseoGateway.emit(GatewayEvent.RefreshHint(QUESTION_HINT))
                }
            },
            tasks = this.scope,
        )

    /** Only the owning app's verified local-card setup may supply this live revocable allowance. */
    public suspend fun setDisplayCardPermissionAllowance(allowed: (() -> Boolean)?): Outcome<Unit> =
        call {
            requests.setDisplayCardAllowance(allowed)
        }

    override suspend fun pendingPermissions(): Outcome<ImmutableList<PermissionRequest>> = call {
        requests.pendingPermissions()
    }

    /**
     * B-SEC-115: the daemon's own list for one session, never this client's memory. The agent snapshot is read
     * first (`fetch_agent_request`); a snapshot without an explicit, complete list fails, so it can never prove an
     * ask has gone.
     */
    override suspend fun sessionPermissions(
        session: SessionId,
    ): Outcome<ImmutableList<PermissionRequest>> = call {
        fetchAgent(session.raw)
        requests.sessionPermissions(session.raw) ?: paseoFail(PaseoFailureKind.InvalidResponse)
    }

    /**
     * B-SEC-115: the canonical revision of one waiting ask on this connection (the daemon's request, key-sorted, and
     * its provider); null when it is not held. A tap answered after the process died must carry the revision it was
     * shown; a same-id change makes it a new ask.
     */
    public suspend fun permissionRevision(session: SessionId, request: RequestId): Outcome<String?> =
        call {
            requests.permissionRevision(session.raw, request.raw)
        }

    override suspend fun replyPermission(
        session: SessionId,
        request: RequestId,
        reply: PermissionReply,
        message: String?,
    ): Outcome<Unit> = call {
        requests.replyPermission(request.raw, reply.toPaseo(), session.raw, message)
    }

    /** Deny and interrupt the turn (Paseo "Cancel"; core PermissionReply has no such value yet). */
    public suspend fun cancelPermission(session: SessionId, request: RequestId): Outcome<Unit> =
        call {
            requests.replyPermission(request.raw, PaseoPermissionAnswer.Cancel, session.raw, null)
        }

    override suspend fun pendingQuestions(): Outcome<ImmutableList<PendingQuestion>> = call {
        requests.pendingQuestions()
    }

    override suspend fun answerQuestion(
        session: SessionId,
        request: RequestId,
        answers: ImmutableList<ImmutableList<String>>,
    ): Outcome<Unit> = call { requests.answerQuestion(session.raw, request.raw, answers) }

    override suspend fun rejectQuestion(session: SessionId, request: RequestId): Outcome<Unit> =
        call {
            requests.rejectQuestion(session.raw, request.raw)
        }

    /**
     * ACP agents the host offers (B-AGENT-142, 143). [refresh] asks the host to recheck before
     * reading.
     */
    public suspend fun hostAgentProviders(refresh: Boolean = false): Outcome<HostAgentCatalog> =
        call {
            if (refresh) {
                providerEntries = null
                providerRevision++
                val scope = scopeDir
                val epoch = locationEpoch
                transport.request("refresh_providers_snapshot_request", jsonOf("cwd" to scope))
                checkLocation(scope, epoch)
            }
            paseoHostAgentCatalog(providerSnapshot())
        }

    /**
     * Whether reopening [session] continues a live agent or needs an explicit new chat
     * (B-AGENT-144).
     */
    public suspend fun hostAgentContinuation(session: SessionId): Outcome<HostAgentContinuation> =
        call {
            val scope = scopeDir
            val epoch = locationEpoch
            if (session.raw !in agents) fetchAgent(session.raw)
            checkLocation(scope, epoch)
            val agent = agents[session.raw] ?: paseoFail(PaseoFailureKind.Unavailable)
            paseoHostAgentContinuation(
                session.raw,
                agent,
                live = session.raw in liveAgentSessions || daemonHolds(agent),
            )
        }

    /**
     * The list's read of [hostAgentContinuation]: from the agent records already held, never a request. True when
     * reopening [session] needs an explicit new conversation (the daemon no longer holds it and its runtime handle is
     * missing or unproven), false when it reopens, null when this gateway holds no record for it (unknown: the row
     * stays as it is). Read from the list's thread while the gateway's own lane writes the records, so a torn read
     * answers null rather than a guess.
     */
    public fun reopenNeedsNewChat(session: SessionId): Boolean? = continuations.value.needsNewChat[session.raw]

    /**
     * What [reopenNeedsNewChat] answers: one immutable copy, replaced whole by the gateway's lane whenever the records
     * it is built from change, so the list's thread reads a consistent picture and never the lane's maps.
     */
    internal data class ContinuationSnapshot(val needsNewChat: Map<String, Boolean> = emptyMap())

    private val continuations = MutableStateFlow(ContinuationSnapshot())

    /** Lane only. Rebuilt from the agent records, the live set and the failed-reopen memory; unchanged = not replaced. */
    internal fun publishContinuations() {
        val next =
            try {
                agents.mapValuesTo(LinkedHashMap()) { (id, agent) ->
                    val live = id in liveAgentSessions || daemonHolds(agent)
                    // A reopen that already failed here asks for a new conversation at once (Flutter `_paResumeFailed`).
                    resumeFailed.failedBefore(id, live) || paseoHostAgentContinuation(id, agent, live).requiresNewChat
                }
            } catch (_: Exception) {
                return
            }
        if (continuations.value.needsNewChat != next) continuations.value = ContinuationSnapshot(next)
    }

    public suspend fun pendingHostPermissions():
        Outcome<ImmutableList<HostAgentPermissionRequest>> = call {
        requests.pendingHostPermissions()
    }

    /** Exactly the action the agent offered (B-SEC-109); null denies (reject-once or cancel). */
    public suspend fun replyHostPermission(
        request: RequestId,
        selectedActionId: String?,
    ): Outcome<Unit> = call { requests.replyHostPermission(request.raw, selectedActionId) }

    // ---- files (PaseoWorkspace.kt, B-AGENT-156)

    override suspend fun listFiles(path: String): Outcome<ImmutableList<FileNode>> = call {
        readFileList(path)
    }

    override suspend fun fileContent(path: String): Outcome<FileContent> = call {
        readFileContent(path)
    }

    override suspend fun findFile(query: String): Outcome<ImmutableList<String>> = call {
        findFileByName(query)
    }

    override suspend fun findText(pattern: String): Outcome<ImmutableList<FindMatch>> =
        unavailable("textSearch")

    override fun filesAt(location: ServerLocation): FileGateway = PaseoFiles(this, location)

    /**
     * An authenticated numeric-usage read; callers apply the privacy parser before publishing it.
     */
    override suspend fun providerUsage(): Outcome<JsonObject> = call {
        if (closed) paseoFail(PaseoFailureKind.Disconnected)
        transport.connect()
        val epoch = transport.epoch
        val response =
            transport.request("provider.usage.list.request", jsonOf(), timeoutMs = 10_000)
        if (closed || transport.epoch != epoch) paseoFail(PaseoFailureKind.Disconnected)
        if (response["error"] != null && response["error"] != JsonNull)
            paseoFail(PaseoFailureKind.Unavailable)
        paseoList(response["providers"], max = 10_000)
        response
    }

    // ---- agent records

    /**
     * Records a daemon agent snapshot (Dart `_remember`). Null when it belongs to another folder or
     * is archived. Snapshot reads are authoritative for status, except a running status from a
     * saved record (bounded).
     */
    internal fun remember(raw: JsonObject, reconcileStatus: Boolean = true): Session? {
        var agent = raw
        agent.str("id")?.let { realId ->
            app(realId).takeIf { it != realId }?.let { agent = agent.with("id", JsonPrimitive(it)) }
        }
        val id0 = agent.str("id")
        // A reloaded record can come back without its title: the known one stays.
        val known = id0?.let { agents[it]?.str("title") ?: titleHints[it] }
        agent =
            io.github.eslamasabry.oc.protocol.paseo.feed.PaseoTitles.withTitle(
                agent,
                known,
                savedTitle,
            )
        // A runtime's long model id (an alias, or "kilo/<id>") is shown as the model list's own id
        // (B-AGENT-146, 182).
        canonicalModelId(agent.str("provider"), agent.str("model"))?.let {
            if (it != agent.str("model")) agent = agent.with("model", JsonPrimitive(it))
        }
        val mapped = paseoReply("agent") { paseoSession(agent) }
        val settled =
            idleGuard.settle(mapped.id.raw, agent, mapped.time?.updatedMs) {
                savedListTime?.invoke(real(mapped.id.raw))
            }
        val time = mapped.time
        val session =
            if (time == null) mapped else mapped.copy(time = time.copy(updatedMs = settled))
        if (!holds(directoryValue, session.directory) || agent["archivedAt"].stringOrNull() != null)
            return null
        val id = session.id.raw
        val before = agents[id]
        agents[id] = agent
        noteAgentProcess(id, agent)
        sessions.remove(id)
        sessions[id] = session
        val status = agent.str("status")
        if (status == "error" || status == "closed") {
            liveAgentSessions.remove(id)
            awaitingTurn.remove(id)
            turnActive.remove(id)
        }
        if (reconcileStatus) {
            val now = nowMs()
            val turn = id in awaitingTurn || id in turnActive
            // Issue 147: the helper ran this agent's turn (its loaded snapshot) and now only has its saved record, still
            // "running", so the helper started again under it (Android stopped it or the phone's Linux) and the turn is
            // gone. It ends as stopped by a restart (words and Continue), never as a finished reply after 3 more
            // minutes of "working". A record saved as idle finished its turn before the restart.
            val lost =
                !turn &&
                    statuses[id] == SessionStatus.Busy &&
                    before?.containsKey("activeTurn") == true &&
                    !agent.containsKey("activeTurn") &&
                    (status == "running" || status == "initializing")
            val next =
                when {
                    turn -> SessionStatus.Busy
                    lost -> SessionStatus.Idle
                    else -> paseoSessionStatus(agent, now)
                }
            recordBusyExpiry.remove(id)?.cancel()
            val until = if (turn || lost) null else paseoRecordBusyUntilMs(agent)
            if (next == SessionStatus.Busy && until != null) {
                recordBusyExpiry[id] = scope.launch {
                    delay((until - now).coerceAtLeast(0))
                    recordBusyExpired(id)
                }
            }
            val previous = statuses[id]
            emitStatus(id, next)
            if (previous != null && previous != next && next == SessionStatus.Idle) {
                val outcome =
                    if (lost) RunOutcome.Interrupted(InterruptReason.Shutdown) else RunOutcome.Succeeded
                emit(GatewayEvent.RunEnded(SessionId(id), outcome))
                if (lost) endCutSubagents(id)
            }
        }
        drafts.remove(id)
        draftProviders.remove(id)
        requests.syncSnapshot(id, agent["pendingPermissions"])
        hooks.forEach { it.onAgentRecorded(id, agent) }
        while (sessions.size > MAX_SESSIONS) forget(sessions.keys.first())
        publishedAliases.value = realIds.toMap()
        publishRecovery(id)
        return session
    }

    /**
     * A record's running status outlived its bound with nothing newer: the session reads idle. No helper ran that turn
     * (a running agent is read loaded, with its `activeTurn`, and a turn that ends says so), so it was cut when the
     * helper stopped under it (issue 147: the app reopened after Android stopped it): stopped by a restart, with
     * Continue, never a finished reply.
     */
    private fun recordBusyExpired(id: String) {
        recordBusyExpiry.remove(id)
        if (closed || id in awaitingTurn || id in turnActive || statuses[id] != SessionStatus.Busy)
            return
        emitStatus(id, SessionStatus.Idle)
        emit(GatewayEvent.RunEnded(SessionId(id), RunOutcome.Interrupted(InterruptReason.Shutdown)))
        endCutSubagents(id)
    }

    private fun cancelRecordBusyExpiry() {
        recordBusyExpiry.values.forEach { it.cancel() }
        recordBusyExpiry.clear()
    }

    internal fun forget(id: String) {
        recoverySnapshots.value = recoverySnapshots.value - id - real(id)
        agentTools.forget(id)
        agents.remove(id)
        sessions.remove(id)
        statuses.remove(id)
        recordBusyExpiry.remove(id)?.cancel()
        drafts.remove(id)
        draftProviders.remove(id)
        draftModels.remove(id)
        draftVariants.remove(id)
        draftFeatureValues.remove(id)
        liveAgentSessions.remove(id)
        resumeFailed.forget(id)
        publishContinuations()
        uncertain.remove(id)
        uncertainStarts.remove(id)
        awaitingTurn.remove(id)
        turnActive.remove(id)
        live.remove(id)
        requests.retireSession(id)
        hooks.forEach { it.onSessionForgotten(id) }
        realIds.remove(id)?.let(appIds::remove)
        publishedAliases.value = realIds.toMap()
    }

    internal suspend fun fetchAgent(id: String, reconcileStatus: Boolean = true): JsonObject {
        val scope = scopeDir
        val epoch = locationEpoch
        val result =
            transport.request(
                "fetch_agent_request",
                jsonOf("agentId" to real(paseoString(id, max = 256))),
            )
        checkLocation(scope, epoch)
        // An id the daemon doesn't know is answered with `agent: null`: a missing conversation.
        val raw = result["agent"]
        if (raw == null || raw is JsonNull)
            throw PaseoException(PaseoFailureKind.NotFound, "fetch_agent_request: no such agent")
        val agent = paseoReply("fetch_agent_response") { paseoObject(raw) }
        if (agent.str("id") != real(id))
            throw PaseoException(
                PaseoFailureKind.InvalidResponse,
                "fetch_agent_response: another agent",
            )
        remember(agent, reconcileStatus) ?: run {
            staleLog.w { "refused as stale: the agent works in a folder this connection does not show" }
            paseoFail(PaseoFailureKind.ScopeMismatch)
        }
        return agent
    }

    // ---- live events (Dart events.dart)

    internal fun emit(event: GatewayEvent) {
        if (closed) return
        allEvents.tryEmit(
            GatewayEnvelope(event, EventLocation(directoryValue, null, null), nowMs())
        )
    }

    internal fun emitStatus(id: String, status: SessionStatus) {
        if (statuses[id] == status) return
        statuses[id] = status
        if (status == SessionStatus.Idle) live[id]?.let(::finishOpen)
        if (status == SessionStatus.Busy) {
            emit(GatewayEvent.RunStarted(SessionId(id)))
            wakeSubagents(id)
        }
    }

    private fun onEvent(push: PaseoPush) {
        if (closed || push.epoch != transport.epoch) return
        if (push.type == "status" && push.payload.str("status") == "server_info") {
            refreshCapabilities()
            return
        }
        try {
            localWork?.event(push)
            hooks.forEach { it.onPush(push) }
            val p = push.payload
            val rawId = p.str("agentId") ?: p.obj("agent")?.str("id")
            if (
                creating > 0 && rawId != null && app(rawId) !in sessions && heldEvents.size < 2048
            ) {
                heldEvents += push
                return
            }
            val agentId = rawId?.let(::app)
            when (push.type) {
                "agent_update" ->
                    if (p.str("kind") == "remove") {
                        removed(agentId)
                    } else {
                        p.obj("agent")?.let(::upserted)
                    }
                "agent_stream" -> {
                    val inner = p.obj("event")
                    if (agentId != null && agentId in sessions && inner != null)
                        onStream(agentId, inner, p)
                }
                "agent_permission_request" -> {
                    val request = p.obj("request")
                    if (agentId != null && agentId in sessions && request != null)
                        requests.onPermissionRequest(agentId, request)
                }
                "agent_permission_resolved" ->
                    p.str("requestId")?.let { requests.onPermissionResolved(it) }
                "agent_deleted",
                "agent_archived" -> removed(agentId)
                "agent.provider_subagents.update" -> onSubagentUpdate(p)
                "providers_snapshot_update" -> {
                    providerRevision++
                    providerEntries = null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A malformed push is dropped. No payload reaches logs.
        } finally {
            localWork?.changed()
        }
    }

    private fun upserted(agent: JsonObject) {
        val realId = agent.str("id") ?: return
        val id = app(realId)
        if (agent["archivedAt"].stringOrNull() != null) {
            removed(id)
            return
        }
        val session = remember(agent) ?: return
        // An older record of a conversation whose newer record is known adds no second row (PaseoListCopies.kt).
        val row = pushedRecord(session) ?: return
        emit(GatewayEvent.SessionUpserted(row))
    }

    private fun removed(id: String?) {
        if (id == null || id !in sessions) return
        forget(id)
        identities.forget(id)
        emit(GatewayEvent.SessionDeleted(SessionId(id)))
    }

    // ---- lifecycle (Dart lifecycle.dart, plan 04 §5.5)

    /**
     * Starts listening: connects, reads the list (re-subscribes) and reconnects on loss until
     * [stopListening].
     */
    public fun startListening() {
        scope.launch {
            if (closed || listening) return@launch
            listening = true
            streamStatus.value = StreamStatus.Connecting
            recover()
        }
    }

    public fun stopListening() {
        scope.launch {
            listening = false
            retry?.cancel()
            retry = null
        }
    }

    private fun onTransportLost() {
        liveAgentSessions.clear()
        publishContinuations()
        providerEntries = null
        providerRevision++
        requests.disconnect()
        localWork?.invalidate()
        hooks.forEach { it.onDisconnect() }
        refreshCapabilities()
        recoveryDegraded = true
        if (connectedAtMs > 0L && nowMs() - connectedAtMs >= STABLE_RESET_MS) retryAttempt = 0
        connectedAtMs = 0L
        if (listening && !closed)
            streamStatus.value = StreamStatus.Reconnecting(retryAttempt + 1, null)
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        if (!listening || closed || retry != null || recovering != null) return
        val delayMs = 1_000L shl retryAttempt.coerceIn(0, 4)
        retryAttempt++
        val at = nowMs() + delayMs
        streamStatus.value =
            if (retryAttempt > 6) StreamStatus.Disconnected(retryAttempt, at)
            else StreamStatus.Reconnecting(retryAttempt, at)
        retry = scope.launch {
            delay(delayMs)
            retry = null
            recover()
        }
    }

    private fun recover() {
        if (recovering != null) return
        recovering = scope.launch {
            try {
                recoverNow()
            } finally {
                recovering = null
                if (listening && !closed && (!transport.connected || recoveryDegraded))
                    scheduleReconnect()
            }
        }
    }

    private suspend fun recoverNow() {
        try {
            transport.connect()
        } catch (e: PaseoException) {
            lastRecoveryFailure = e.toFailure()
            recoveryDegraded = true
            if (
                e.kind == PaseoFailureKind.Authentication || e.kind == PaseoFailureKind.HostRefused
            ) {
                // Terminal: no more tries until Try again or a saved password (plan 04 §5.5).
                streamStatus.value = StreamStatus.Stopped(e.toFailure())
                listening = false
            }
            return
        }
        refreshCapabilities()
        // Turn boundaries may have been missed while away: snapshots read next are the authority.
        val fresh = reconciledEpoch != transport.epoch
        if (fresh) {
            reconciledEpoch = transport.epoch
            awaitingTurn.clear()
            turnActive.clear()
        }
        var announced = !fresh
        // "Connected" after the recovery read or 3 s, whichever is first.
        var failure: PaseoException? = null
        val listJob = scope.launch {
            try {
                readRecoveryList()
            } catch (e: PaseoException) {
                failure = e
            }
        }
        if (fresh) {
            withTimeoutOrNull(ANNOUNCE_GRACE_MS) { listJob.join() }
            if (listJob.isActive && !closed && listening) {
                announced = true
                announceConnected()
            }
        }
        listJob.join()
        if (closed || !listening) return
        val failed = failure
        if (failed != null) {
            lastRecoveryFailure = failed.toFailure()
            recoveryDegraded = true
            if (!transport.connected) {
                streamStatus.value = StreamStatus.Reconnecting(retryAttempt + 1, null)
            } else if (!announced) {
                announceConnected()
            }
            return
        }
        lastRecoveryFailure = null
        recoveryDegraded = false
        connectedAtMs = nowMs()
        if (!announced) announceConnected()
    }

    private fun announceConnected() {
        streamStatus.value = StreamStatus.Connected
        connectCount.value += 1
        emit(GatewayEvent.Connected)
    }

    private suspend fun readRecoveryList() {
        if (directoryValue == null) return
        // Listing re-subscribes and makes the daemon report pending permissions (list before
        // requests).
        if (localWork != null || hooks.any { it.wantsAllPages }) readAllSessions()
        else readSessionPage(null, 200)
    }

    override suspend fun close() {
        withContext(lane) {
            if (closed) return@withContext
            payloadGeneration.value++
            closed = true
            for (channel in terminalChannels.toList()) channel.close()
            terminalChannels.clear()
            recoverySnapshots.value = emptyMap()
            publishedAliases.value = emptyMap()
            agentTools.clear()
            listening = false
            locationEpoch++
            providerRevision++
            retry?.cancel()
            retry = null
            agents.clear()
            continuations.value = ContinuationSnapshot()
            sessions.clear()
            listedCopies.clear()
            statuses.clear()
            cancelRecordBusyExpiry()
            drafts.clear()
            draftProviders.clear()
            draftModels.clear()
            draftVariants.clear()
            draftFeatureValues.clear()
            liveAgentSessions.clear()
            uncertain.clear()
            uncertainStarts.clear()
            awaitingTurn.clear()
            turnActive.clear()
            providerEntries = null
            listedModels.clear()
            localWork?.invalidate()
            live.clear()
            realIds.clear()
            appIds.clear()
            heldEvents.clear()
            subagentBook.clear()
            requests.disconnect()
            hooks.forEach { it.onClosed() }
            removeListener()
            transport.close()
            job.cancel()
        }
    }

    public companion object {
        /**
         * B-190: told of every agent start, `(provider id, failure kind or null when it started, elapsed ms)`. Set once
         * by the app (it maps the words and drops them unless `usage` is on); null records nothing.
         */
        @kotlin.concurrent.Volatile
        public var agentStartObserver: ((String, PaseoFailureKind?, Long) -> Unit)? = null

        /** The runtime a conversation uses when the composer names no model. */
        public const val DEFAULT_PROVIDER: String = "claude"

        /** Placeholder model id for a provider that reports no model list. */
        public const val DEFAULT_MODEL: String = "default"

        /** The stand-in title of a draft (Dart writes the same words into the session). */
        public const val NEW_CONVERSATION_TITLE: String = "New conversation"
        public const val HISTORY_TIMEOUT_MS: Long = 45_000
        public const val SEND_TIMEOUT_MS: Long = 60_000
        public const val CREATE_TIMEOUT_MS: Long = 90_000
        public const val PROVIDERS_TIMEOUT_MS: Long = 45_000

        /** A refused agent's check is asked for again at most this often (each check starts the agent once). */
        public const val PROVIDER_RECHECK_MS: Long = 30_000

        /** What [messagePage] keeps of each conversation's last read, for readers that may not wake its agent. */
        internal const val KEPT_HISTORY_MESSAGES: Int = 20
        internal const val KEPT_HISTORY_SESSIONS: Int = 64

        public const val ANNOUNCE_GRACE_MS: Long = 3_000
        private const val STABLE_RESET_MS: Long = 30_000L

        /** Timelines this long are mapped off the lane (docs/qa/json-decode-2026-10-28). */
        public const val BACKGROUND_TIMELINE_ENTRIES: Int = 100
        private const val MAX_SESSIONS = 1024
        private val STEERING_PROVIDERS = setOf("claude", "codex", "opencode", "pi")
        private val DETAILS = Redactor()

        /**
         * Failures that, thrown before a prompt's fence passed, prove its frame never left: a refusal on the phone,
         * or a link that could not be opened. DeliveryUnknown is not one: before the fence it means an earlier
         * send of this conversation is still unknown, and a duplicate is the worse error.
         */
        private val NOTHING_WIRED = setOf(PaseoFailureKind.Unavailable, PaseoFailureKind.Disconnected)

        /** Questions changed; sent alongside the typed QuestionAsked/QuestionSettled events. */
        public val QUESTION_HINT: HintKind = HintKind("question")
    }
}

/** Live stream bookkeeping for one agent (Dart `_PaseoLive`). */
internal class PaseoLive {
    /** Message ids already announced, with the text streamed so far. */
    val announced = LinkedHashMap<String, StringBuilder>()

    /**
     * Reasoning and id-less assistant text arrive as runs of deltas sharing the id of their first
     * delta.
     */
    var runId: String? = null
    var runType: String? = null
    var lastSeq: Long = 0
    var epoch: String? = null

    /** The replies of the turn in progress, announced without a finish time. */
    val open = LinkedHashMap<String, io.github.eslamasabry.oc.core.model.transcript.MessageInfo>()

    /** Each tool call as reported so far, by call id, so a later report merges into it. */
    val tools = LinkedHashMap<String, JsonObject>()

    /**
     * The turn in progress already showed the agent's own error row: its failure needs no second
     * notice.
     */
    var turnErrorShown = false

    /**
     * What the shared sign-in rule read in the turn's own failure words (its error row or its `turn_failed`); only
     * the value is kept, never the words (B-AGENT-433).
     */
    var turnSignIn: io.github.eslamasabry.oc.core.model.transcript.AgentSignIn? = null

    /** The newest item of the turn in progress is a call the person declined at its card (fault 5). */
    var endsOnDecline = false

    /** This app asked the daemon to stop the turn in progress (a person's Stop). */
    var stopAsked = false

    /** The saved record said its last turn failed before the helper loaded it. */
    var failedBeforeLoad = false
}

/**
 * Observers the integration installs (work inventory, chat feed). Every method runs on the
 * gateway's lane.
 */
internal interface PaseoGatewayHooks {
    val wantsAllPages: Boolean
        get() = false

    fun onPush(push: PaseoPush) {}

    fun onAgentPage(result: JsonObject, cursor: String?) {}

    fun onAgentRecorded(id: String, agent: JsonObject) {}

    fun onSessionForgotten(id: String) {}

    fun onLocationChanged() {}

    fun onDisconnect() {}

    fun onClosed() {}
}

// ---- small helpers

internal fun JsonObject.with(key: String, value: JsonElement): JsonObject =
    JsonObject(LinkedHashMap(this).apply { put(key, value) })

internal fun JsonObject.withoutNulls(): JsonObject = JsonObject(filterValues { it != JsonNull })

/** A random version-4 UUID for a new conversation or message id. */
internal fun paseoUuid(random: Random): String {
    val b = random.nextBytes(16)
    b[6] = ((b[6].toInt() and 0x0f) or 0x40).toByte()
    b[8] = ((b[8].toInt() and 0x3f) or 0x80).toByte()
    val h = b.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    return "${h.substring(0, 8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-${h.substring(16, 20)}-${h.substring(20)}"
}

/**
 * B-SEC-115: the Paseo revision of one waiting ask when this gateway is a Paseo connection; null for any other
 * backend (it keeps no revision beyond the ask itself).
 */
public suspend fun ServerGateway.paseoPermissionRevision(session: SessionId, request: RequestId): Outcome<String?>? =
    (this as? PaseoGateway)?.permissionRevision(session, request)
