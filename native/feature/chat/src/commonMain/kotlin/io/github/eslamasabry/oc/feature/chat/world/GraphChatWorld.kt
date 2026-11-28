package io.github.eslamasabry.oc.feature.chat.world

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.SingleIn
import io.github.eslamasabry.oc.core.common.BusyKind
import io.github.eslamasabry.oc.core.common.ConnectionScope
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.MessageId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.ReadOnlySessionsGateway
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.domain.ServerOperationsGateway
import io.github.eslamasabry.oc.core.domain.SessionSelectionGateway
import io.github.eslamasabry.oc.core.domain.StagedRevertGateway
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent as CoreEvent
import io.github.eslamasabry.oc.core.domain.facet
import io.github.eslamasabry.oc.core.domain.readHistoryAtStagedBoundary
import io.github.eslamasabry.oc.core.model.ChatDefaults
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.model.ModelSelection
import io.github.eslamasabry.oc.core.model.PromptAttachment
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionStatus
import io.github.eslamasabry.oc.core.model.StreamStatus
import io.github.eslamasabry.oc.engine.analytics.health.AppTelemetry
import io.github.eslamasabry.oc.engine.analytics.product.ProductFeature
import io.github.eslamasabry.oc.engine.composer.drafts.ConversationDrafts
import io.github.eslamasabry.oc.engine.composer.drafts.DraftSession
import io.github.eslamasabry.oc.engine.composer.drafts.DraftSubmission
import io.github.eslamasabry.oc.engine.composer.input.Mentions
import io.github.eslamasabry.oc.engine.connection.ConnectionGraph
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.engine.delivery.ConnectionDelivery
import io.github.eslamasabry.oc.engine.delivery.LocalSendId
import io.github.eslamasabry.oc.engine.delivery.SendOutcome
import io.github.eslamasabry.oc.engine.delivery.SendPhase
import io.github.eslamasabry.oc.engine.delivery.StopAnswer
import io.github.eslamasabry.oc.engine.delivery.TypedKind
import io.github.eslamasabry.oc.engine.delivery.queue.AttemptOutcome
import io.github.eslamasabry.oc.engine.delivery.queue.QueueErrors
import io.github.eslamasabry.oc.engine.delivery.queue.QueueState
import io.github.eslamasabry.oc.engine.delivery.queue.QueuedPrompt
import io.github.eslamasabry.oc.feature.chat.presentation.AutomationPrefRead
import io.github.eslamasabry.oc.feature.chat.presentation.OfflineOutbox
import io.github.eslamasabry.oc.feature.chat.presentation.OutboxDraft
import io.github.eslamasabry.oc.engine.requests.ConnectionRequests
import io.github.eslamasabry.oc.engine.transcript.TranscriptHandle
import io.github.eslamasabry.oc.engine.transcript.state.GatewayEvent
import io.github.eslamasabry.oc.engine.transcript.state.PromptRow
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptState
import io.github.eslamasabry.oc.engine.transcript.transcript
import io.github.eslamasabry.oc.engine.voice.conversation.VoiceConversationSession
import io.github.eslamasabry.oc.engine.voice.conversation.VoiceConversationSnapshot
import io.github.eslamasabry.oc.engine.voice.conversation.VoiceDispatchProof
import io.github.eslamasabry.oc.engine.voice.conversation.VoiceReplyMessage
import io.github.eslamasabry.oc.feature.chat.requests.presentation.ChatRequestsModel
import io.github.eslamasabry.oc.feature.chat.requests.presentation.RequestPlace
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import io.github.eslamasabry.oc.core.common.holdStages
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The chat reads its conversation's gateways from that conversation's own graph (ADR §9.1). */
@ContributesTo(ConnectionScope::class)
public interface ChatGraphAccessors {
    public val chatDelivery: ConnectionDelivery
    public val chatRequests: ConnectionRequests
    public val chatGateway: ServerGateway
    public val chatOperations: ServerOperationsGateway
}

/**
 * Shares one world between the entry and composer. Pending recovery and unsaved drafts survive the
 * last entry; their transport work belongs to the connection, while display collectors stop when
 * the entry leaves.
 */
public fun interface SessionReadRecorder {
    public suspend fun viewed(
        graph: ConnectionGraph,
        session: Session,
        stillVisible: () -> Boolean,
    ): Outcome<Unit>
}

@ContributesTo(AppScope::class)
public interface SessionReadBindings {
    @Multibinds(allowEmpty = true) public val sessionReadRecorders: Set<SessionReadRecorder>
}

@ContributesTo(AppScope::class)
public interface ChatDraftBindings {
    @Multibinds(allowEmpty = true) public val conversationDrafts: Set<ConversationDrafts>

    @Multibinds(allowEmpty = true) public val recentModelsBackings: Set<RecentModelsBacking>
}

/** Flutter `ModelLibrary.recentLimit`. */
private const val SAVED_RECENT_MODELS = 8

@SingleIn(AppScope::class)
@Inject
@ContributesBinding(AppScope::class)
// one collaborator added to an existing constructor; splitting it is its own refactor
public class GraphChatWorlds @Suppress("LongParameterList") constructor(
    private val registry: ConnectionRegistry,
    private val draftStores: Set<ConversationDrafts> = emptySet(),
    private val recentBackings: Set<RecentModelsBacking> = emptySet(),
    /**
     * B-500: stamps every saved message and every attempt with the real time (the app graph binds the clock; a
     * world built without one, in a test, stands still).
     */
    private val clock: kotlin.time.Clock = OutboxZeroClock,
    private val phrases:
        Set<io.github.eslamasabry.oc.feature.chat.composer.presentation.ComposerPhrases> =
        emptySet(),
    private val histories:
        Set<io.github.eslamasabry.oc.feature.chat.composer.history.ComposerHistory> =
        emptySet(),
    private val readRecorders: Set<SessionReadRecorder> = emptySet(),
    private val readSharing: Set<ChatReadSharing> = emptySet(),
    private val phoneServers: Set<ChatPhoneServer> = emptySet(),
    private val lastKnown: Set<ChatLastKnown> = emptySet(),
    storages: Set<io.github.eslamasabry.oc.engine.delivery.DeliveryStorage> = emptySet(),
    private val glances: Set<ChatGlance> = emptySet(),
    private val connectionOpeners: Set<ChatConnectionOpener> = emptySet(),
    dispatchers: io.github.eslamasabry.oc.core.common.AppDispatchers? = null,
) : ChatWorlds {
    private val withdrawn =
        storages.singleOrNull()?.let {
            io.github.eslamasabry.oc.engine.connection.adopted.WithdrawnPromptStore(it.store, it.lanes)
        }
    private val outbox =
        storages.singleOrNull()?.let { buildOfflineOutbox(it, registry, clock, dispatchers) }

    /**
     * B3: shared by every conversation of the app run; B-STATE-032: saved per server (8 newest)
     * when the app binds a store.
     */
    private val recentModels =
        recentBackings.singleOrNull()?.let { RecentModels(max = SAVED_RECENT_MODELS, backing = it) }
            ?: RecentModels()

    init {
        check(draftStores.size <= 1) { "multiple conversation draft stores" }
        check(recentBackings.size <= 1) { "multiple recent model stores" }
        check(histories.size <= 1) { "multiple prompt history stores" }
        check(lastKnown.size <= 1) { "multiple last-known transcript stores" }
        check(glances.size <= 1) { "multiple conversation glances" }
        check(connectionOpeners.size <= 1) { "multiple chat connection openers" }
    }

    private val open = HashMap<ConversationRef, Pair<GraphChatWorld, Int>>()

    /** The put-back and unconfirmed results some chat already showed: a later chat never adopts them again. */
    private val shownOutcomes = HashSet<Pair<ConversationRef, io.github.eslamasabry.oc.engine.delivery.SendOutcomeId>>()

    override fun open(ref: ConversationRef): ChatWorld {
        val (world, holders) =
            open[ref]
                ?: (GraphChatWorld(
                    ref,
                    registry,
                    draftStores.singleOrNull(),
                    recentModels,
                    histories.singleOrNull(),
                    phrases.singleOrNull(),
                    clock,
                    readRecorders.singleOrNull(),
                    readSharing.singleOrNull(),
                    phoneServers.singleOrNull(),
                    lastKnown.singleOrNull(),
                    withdrawn,
                    shownOutcomes,
                    glance = glances.singleOrNull(),
                    connectionOpener = connectionOpeners.singleOrNull(),
                    offlineOutbox = outbox,
                ) to 0)
        open[ref] = world to holders + 1
        if (holders == 0) world.attach()
        return world
    }

    override fun release(world: ChatWorld) {
        val (held, holders) = open[world.ref] ?: return
        if (held !== world) return
        if (holders <= 1) {
            held.detach()
            if (held.pending.value.isEmpty() && !held.draft.value.unsaved) {
                held.disposeDraftDisplay()
                open.remove(world.ref)
            } else open[world.ref] = held to 0
        } else {
            open[world.ref] = held to holders - 1
        }
    }
}

private fun buildOfflineOutbox(
    storage: io.github.eslamasabry.oc.engine.delivery.DeliveryStorage,
    registry: ConnectionRegistry,
    clock: kotlin.time.Clock,
    dispatchers: io.github.eslamasabry.oc.core.common.AppDispatchers?,
): OfflineOutbox {
    val effective =
        dispatchers
            ?: (registry.mainContext[ContinuationInterceptor] as? kotlinx.coroutines.CoroutineDispatcher)
                ?.let(::OutboxContextDispatchers)
    val detached =
        effective?.let { d ->
            io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueue(
                store =
                    io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueueStore(
                        storage.store,
                        storage.lanes.app,
                    ),
                journals = storage.journals,
                connection = DetachedDeliveryConnection,
                policy = io.github.eslamasabry.oc.engine.delivery.port.AutomationPolicy { false },
                clock = clock,
                scope = registry.appScope,
                dispatchers = d,
            )
        }
    return OfflineOutbox(
        storage = storage,
        registry = registry,
        detachedQueue = detached,
        readAutomationPref = { key ->
            when (val raw = storage.store.get(key)) {
                null -> AutomationPrefRead.Absent
                is io.github.eslamasabry.oc.core.data.kv.PrefValue.Str ->
                    AutomationPrefRead.Text(raw.value)
                else -> AutomationPrefRead.Invalid
            }
        },
        clock = clock,
    )
}

private object DetachedDeliveryConnection :
    io.github.eslamasabry.oc.engine.delivery.port.DeliveryConnection {
    override val link: StateFlow<io.github.eslamasabry.oc.engine.delivery.port.SendLink?> =
        MutableStateFlow(null)
    override val activeProfile: StateFlow<io.github.eslamasabry.oc.core.common.ids.ProfileId?> =
        MutableStateFlow(null)
}

/** The clock of a world built without one (a test): time stands still, so nothing expires and no id repeats. */
private object OutboxZeroClock : kotlin.time.Clock {
    override fun now(): kotlin.time.Instant = kotlin.time.Instant.fromEpochMilliseconds(0L)
}

private class OutboxContextDispatchers(
    private val dispatcher: kotlinx.coroutines.CoroutineDispatcher,
) : io.github.eslamasabry.oc.core.common.AppDispatchers {
    override val main: kotlinx.coroutines.CoroutineDispatcher = dispatcher
    override val default: kotlinx.coroutines.CoroutineDispatcher = dispatcher
    override val io: kotlinx.coroutines.CoroutineDispatcher = dispatcher

    override fun serial(name: String): kotlinx.coroutines.CoroutineDispatcher = dispatcher
}

/**
 * The feature binding of connection-owned engines. Entry disposal stops display work, never
 * accepted delivery. History merges against the reducer version captured before I/O; every mutation
 * fences the registry generation. Draft saving remains unavailable until the adopted drafts store
 * is connected; send admission requires storage.
 */
// one collaborator added to an existing constructor; splitting it is its own refactor
internal class GraphChatWorld @Suppress("LongParameterList") constructor(
    override val ref: ConversationRef,
    private val registry: ConnectionRegistry,
    private val draftStore: ConversationDrafts? = null,
    private val recentModels: RecentModels = RecentModels(),
    private val history: io.github.eslamasabry.oc.feature.chat.composer.history.ComposerHistory? =
        null,
    private val phrases:
        io.github.eslamasabry.oc.feature.chat.composer.presentation.ComposerPhrases? =
        null,
    private val clock: kotlin.time.Clock = OutboxZeroClock,
    private val readRecorder: SessionReadRecorder? = null,
    private val readSharing: ChatReadSharing? = null,
    private val phoneServer: ChatPhoneServer? = null,
    private val lastKnown: ChatLastKnown? = null,
    private val withdrawnStore: io.github.eslamasabry.oc.engine.connection.adopted.WithdrawnPromptStore? = null,
    private val shownOutcomes: MutableSet<Pair<ConversationRef, io.github.eslamasabry.oc.engine.delivery.SendOutcomeId>> =
        HashSet(),
    /** What the conversation list shows of this conversation: the page's title from its first frame. */
    private val glance: ChatGlance? = null,
    private val connectionOpener: ChatConnectionOpener? = null,
    private val offlineOutbox: OfflineOutbox? = null,
) : ChatWorld, TurnFeedSource, VoiceConversationSession {
    // CHAT-TRANSCRIPT: full messages, run and retry facts for the turn facts (steps, results,
    // context).
    private val phraseMoments =
        mutableMapOf<Long, io.github.eslamasabry.oc.engine.composer.phrases.PhraseMoment>()
    private val phraseRecorded = mutableSetOf<Long>()
    private val feedKeeper = TurnFeedKeeper(ref.sessionId.raw)
    override val turnFeed: StateFlow<TurnFeed> = feedKeeper.feed
    private var draftSession = draftStore?.open(ref)
    private val mutableTranscript = MutableStateFlow(TranscriptState.Empty)
    private val mutableLoad = MutableStateFlow<ChatLoad>(ChatLoad.Loading)
    private val mutableReadOnly = MutableStateFlow<ReadOnlyChat?>(null)
    // Open-transitions: the title the list showed for the row just tapped, until the server's own is read (never an
    // empty title for a frame when the list already named it).
    private val mutableTitle = MutableStateFlow<String?>(glance?.title(ref)?.takeIf { it.isNotBlank() })

    /** This server named the conversation by a SessionChanged title: upserts no longer set the header. */
    private var titleChangedSeen = false
    private val mutableCaps = MutableStateFlow(ServerCapabilities())
    private val mutableLink = MutableStateFlow(ChatLink.Connecting)
    private val mutableRetryAt = MutableStateFlow<Long?>(null)
    private val mutableParent = MutableStateFlow<ConversationRef?>(null)
    private val mutableStopped = MutableStateFlow<Failure?>(null)
    private val mutablePending = MutableStateFlow<ImmutableList<PendingSend>>(persistentListOf())
    private val mutableDraft = MutableStateFlow(DraftFacts(ready = draftSession == null))
    private val mutableHistoryFailure = MutableStateFlow<Failure?>(null)
    override val historyFailure: StateFlow<Failure?> = mutableHistoryFailure
    private val checkingReceipts = HashSet<Long>()
    private var protectedDraftText: String? = null
    /** The files that were protected with [protectedDraftText]; null = any (history matches). */
    private var protectedFiles: List<PromptAttachment>? = null
    private var protectedByHistory = false
    private var checkedRestoreRevision: Long? = null
    private var historyReconciled = false

    /** The files at the project's root, listed once per open and again after a turn (null = not read yet). */
    private var rootListing: CompletableDeferred<Outcome<Set<String>>>? = null
    private val knownUserPrompts = HashSet<String>()
    private val draftSubmissions = HashMap<Long, DraftSubmission>()
    private val draftAcknowledgements = HashMap<Long, () -> Unit>()
    private var stopDraftDisplay: (() -> Unit)? = null
    private val mutableModels = MutableStateFlow(ComposerModels())
    private var catalogDefaults: ChatDefaults? = null
    /** Bumped by every verified selection: a load that began earlier never publishes its choice. */
    private var selectionEpoch = 0L
    /**
     * Bumped whenever the draft owner is replaced: a delayed pick for the old one writes nothing.
     */
    private var draftOwnerGeneration = 0L
    override val draftGeneration: Long
        get() = draftOwnerGeneration

    /** Server user messages of this conversation ("prompt:<id>"), with or without words. */
    private val userMessageKeys = LinkedHashSet<String>()

    /** The immutable files/model one bubble dispatched; a retry reuses exactly these. */
    private class SentSnapshot(
        val files: ImmutableList<PromptAttachment>,
        val model: ModelSelection?,
    )

    private val sentSnapshots = HashMap<Long, SentSnapshot>()
    private var receiptRefreshJob: Job? = null
    private var adoptedInitialDelivery = false

    /**
     * Visible sub-agents of the loaded catalog: an `@name` of one rides the prompt as a mention
     * (Codex composer #6).
     */
    private var subagentNames: List<String> = emptyList()

    /**
     * Cache-first: what the screen draws. [mutableTranscript] is the live reducer's state, which every send, settle
     * and run check reads; this one falls back to [lastRows] (kept from a past visit, or the last live rows) while the
     * live state has nothing yet, so a kept prompt can never settle or baseline a new send.
     */
    private val shownTranscript = MutableStateFlow(TranscriptState.Empty)
    override val transcript: StateFlow<TranscriptState> = shownTranscript.asStateFlow()
    override val load: StateFlow<ChatLoad> = mutableLoad.asStateFlow()
    override val readOnly: StateFlow<ReadOnlyChat?> = mutableReadOnly.asStateFlow()
    override val title: StateFlow<String?> = mutableTitle.asStateFlow()
    private val mutableUndone = MutableStateFlow(ChatUndone.None)
    override val undone: StateFlow<ChatUndone> = mutableUndone.asStateFlow()
    override val capabilities: StateFlow<ServerCapabilities> = mutableCaps.asStateFlow()
    override val link: StateFlow<ChatLink> = mutableLink.asStateFlow()
    override val linkRetryAtMs: StateFlow<Long?> = mutableRetryAt.asStateFlow()
    override val parent: StateFlow<ConversationRef?> = mutableParent.asStateFlow()

    override suspend fun conversationTitle(other: ConversationRef): String? {
        if (other.profileId != ref.profileId) return null
        val a = currentAttached() ?: return null
        return (a.graph.session.reads.session(other.sessionId) as? Outcome.Ok)?.value?.title
    }
    override val linkStopped: StateFlow<Failure?> = mutableStopped.asStateFlow()

    override fun tryLinkNow() {
        currentAttached()?.gateway?.events?.retryNow()
    }

    /**
     * The conversation's own folder (a conversation of another project is opened without moving the connection), else
     * the connection's.
     */
    private var ownDirectory: String? = null
    private var ownWorkspace: String? = null

    override val directory: String?
        get() =
            ownDirectory?.takeIf { it.isNotBlank() }
                ?: currentAttached()?.gateway?.location?.value?.directory?.takeIf { it.isNotBlank() }

    private val mutablePhoneFolder = MutableStateFlow<ChatPhoneFolder?>(null)
    override val phoneFolder: StateFlow<ChatPhoneFolder?> = mutablePhoneFolder

    override suspend fun checkPhoneFolder() {
        mutablePhoneFolder.value =
            phoneServer?.phoneFolder(ref, directory, thorough = true)?.takeUnless { it == ChatPhoneFolder.Ready }
    }

    override suspend fun fixPhoneFolder(): Outcome<Unit> {
        val reach = mutablePhoneFolder.value ?: return Outcome.Ok(Unit)
        val fixed = phoneServer?.fixPhoneFolder(ref, reach) ?: Outcome.Failed(Failure.Unavailable(FeatureId(PHONE_FOLDER_FEATURE)))
        checkPhoneFolder()
        return fixed
    }

    override val serverOnThisPhone: Boolean
        get() = phoneServer?.runsHere(ref.profileId) == true

    override val serverIsAgentHelper: Boolean
        get() = phoneServer?.isAgentHelper(ref.profileId) == true

    override suspend fun startAgentHelper(): Outcome<Unit> =
        phoneServer?.takeIf { it.isAgentHelper(ref.profileId) }?.startAgentHelper(ref.profileId)
            ?: Outcome.Failed(Failure.Unavailable(FeatureId("startAgentHelper")))

    override suspend fun startPhoneServer(): Outcome<Unit> =
        phoneServer?.takeIf { it.runsHere(ref.profileId) }?.start(ref.profileId)
            ?: Outcome.Failed(Failure.Unavailable(FeatureId("startPhoneServer")))

    override suspend fun restartPhoneServer(): Outcome<Unit> =
        phoneServer?.takeIf { it.runsHere(ref.profileId) }?.restart(ref.profileId)
            ?: Outcome.Failed(Failure.Unavailable(FeatureId("restartPhoneServer")))
    override val pending: StateFlow<ImmutableList<PendingSend>> = mutablePending.asStateFlow()
    override val draft: StateFlow<DraftFacts> = mutableDraft.asStateFlow()
    override val models: StateFlow<ComposerModels> = mutableModels.asStateFlow()
    private val mutableCommands = MutableStateFlow<List<ComposerCommand>>(emptyList())
    override val commands: StateFlow<List<ComposerCommand>> = mutableCommands.asStateFlow()

    private val mutableVoiceConversation = MutableStateFlow(VoiceConversationSnapshot())
    override val voiceConversation: StateFlow<VoiceConversationSnapshot> =
        mutableVoiceConversation.asStateFlow()
    private var voiceGeneration = 0L
    private var voiceBusyCount = 0L
    private var voiceIdleCount = 0L
    private val voiceLiveUsers = LinkedHashSet<String>()
    private var voiceProof: VoiceDispatchProof? = null

    private fun publishVoiceConversation() {
        val feed = feedKeeper.feed.value
        val draft = mutableDraft.value
        mutableVoiceConversation.value =
            VoiceConversationSnapshot(
                generation = voiceGeneration,
                connected = currentAttached() != null && mutableLink.value == ChatLink.Live,
                ready =
                    mutableLoad.value is ChatLoad.Live &&
                        draft.ready &&
                        draft.failure == null &&
                        !draft.sendBlocked,
                busy = feed.busy || mutablePending.value.any { it.state == PendingState.Sending },
                requestWaiting = mutableRequests.value?.state?.value?.card != null,
                hasAttachments = draft.attachments.isNotEmpty(),
                busyCount = voiceBusyCount,
                idleCount = voiceIdleCount,
                liveUserIds = voiceLiveUsers.toSet(),
                messages =
                    feed.ledger.messages.map { message ->
                        val info = message.info
                        VoiceReplyMessage(
                            info.id,
                            info.role == io.github.eslamasabry.oc.core.model.transcript.Role.User,
                            info.parentId,
                            info.time?.completedMs != null || info.errorText != null,
                            message.parts
                                .filter {
                                    !it.synthetic &&
                                        it.type ==
                                            io.github.eslamasabry.oc.core.model.transcript.PartType
                                                .Text
                                }
                                .joinToString("\n") { it.text },
                        )
                    },
                dispatch = voiceProof,
            )
    }

    override suspend fun sendVoice(text: String): Outcome<Unit> {
        publishVoiceConversation()
        val before = voiceConversation.value
        if (
            !before.connected ||
                !before.ready ||
                before.busy ||
                before.requestWaiting ||
                before.hasAttachments ||
                mutableDraft.value.text.isNotEmpty()
        )
            return Outcome.Failed(Failure.Refused(RefusalReason.StaleScope))
        val id = nextLocalId
        voiceProof = VoiceDispatchProof(id)
        publishVoiceConversation()
        val result = send(text, draftFiles = false)
        if (result is Outcome.Failed && voiceProof?.localId == id)
            voiceProof = voiceProof?.copy(uncertain = true)
        publishVoiceConversation()
        return result
    }

    override suspend fun readVoiceReply(id: String, automatic: Boolean): Outcome<String> {
        val owner = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        val connects = owner.gateway.events.connects.value
        val generation = voiceGeneration
        fun current(): Boolean =
            currentAttached() === owner &&
                voiceGeneration == generation &&
                owner.gateway.events.connects.value == connects &&
                mutableLink.value == ChatLink.Live
        fun refused(): Outcome.Failed =
            Outcome.Failed(Failure.Refused(RefusalReason.DispatchUncertain))
        if (
            automatic &&
                (voiceProof?.messageId != id ||
                    voiceProof?.accepted != true ||
                    voiceProof?.uncertain == true)
        )
            return refused()
        var cursor: String? = null
        val cursors = HashSet<String>()
        var messages: List<io.github.eslamasabry.oc.core.model.transcript.MessageWithParts> =
            emptyList()
        repeat(8) {
            if (!current()) return Outcome.Failed(STALE)
            val page = owner.gateway.messagePage(sid, cursor = cursor, limit = 100)
            if (!current()) return Outcome.Failed(STALE)
            when (page) {
                is Outcome.Failed -> return page
                is Outcome.Ok -> {
                    val ids = messages.mapTo(HashSet()) { it.info.id }
                    messages = page.value.items.filter { it.info.id !in ids } + messages
                    val start = messages.indexOfFirst { it.info.id == id }
                    if (start >= 0) {
                        val selected =
                            if (automatic) {
                                if (
                                    messages[start].info.role !=
                                        io.github.eslamasabry.oc.core.model.transcript.Role.User
                                )
                                    return refused()
                                messages.drop(start + 1).takeWhile {
                                    it.info.role !=
                                        io.github.eslamasabry.oc.core.model.transcript.Role.User
                                }
                            } else listOf(messages[start])
                        if (
                            selected.isEmpty() ||
                                selected.any { message ->
                                    message.info.role !=
                                        io.github.eslamasabry.oc.core.model.transcript.Role
                                            .Assistant ||
                                        (automatic && message.info.parentId != id) ||
                                        (message.info.time?.completedMs == null &&
                                            message.info.errorText == null)
                                }
                        )
                            return refused()
                        if (
                            automatic &&
                                (feedKeeper.feed.value.busy ||
                                    mutableRequests.value?.state?.value?.card != null)
                        )
                            return refused()
                        return Outcome.Ok(
                            selected.joinToString("\n\n") { message ->
                                message.parts
                                    .filter {
                                        !it.synthetic &&
                                            it.type ==
                                                io.github.eslamasabry.oc.core.model.transcript
                                                    .PartType
                                                    .Text
                                    }
                                    .joinToString("\n") { it.text }
                            }
                        )
                    }
                    cursor = page.value.nextCursor ?: return refused()
                    if (!cursors.add(cursor!!)) return refused()
                }
            }
        }
        return refused()
    }

    private var attached: Attached? = null
    private var stopWatching: (() -> Unit)? = null

    /**
     * Open while starting: the conversation's server is not ready yet (this phone's server starting or stopped for the
     * OpenCode update, its connection not open yet, or a read refused because the connection it ran on moved). The page
     * keeps its loading state, says why on the connection line, and reads again by itself; [NOT_READY_LIMIT_MS] of
     * waiting with nothing in progress ends in the failure page.
     */
    private val loadWaiting = MutableStateFlow(false)
    private val mutableServerWait = MutableStateFlow<ChatServerWait?>(null)
    override val serverWait: StateFlow<ChatServerWait?> = mutableServerWait.asStateFlow()
    private var notReadyJob: Job? = null
    private var notReadyWaitedMs = 0L

    /** True while Try again opens the connection of a computer that is not open; a second tap opens nothing more. */
    private var opening = false

    /** Quiet retry loop while a computer chat has no open connection. */
    private var autoReopenJob: Job? = null
    private var autoOpening = false

    /** A failure page held back for [FAILED_SETTLE_MS], so a success right after it never crosses in and out. */
    private var failedSettleJob: Job? = null
    /**
     * Cache-first: the last rows this conversation showed (kept from a past visit, or live), held while a reload,
     * a reconnect or a missing server has nothing newer to draw, so the chat never blanks or swaps layouts.
     */
    private var lastRows: TranscriptState? = null
    private var keptHandle: TranscriptHandle? = null
    private var keptJob: Job? = null
    private val mutableOlder = MutableStateFlow(false)
    override val hasOlder: StateFlow<Boolean> = mutableOlder
    private var nextCursor: String? = null
    override val olderPageKey: String?
        get() = nextCursor

    private val baselines = HashMap<Long, Set<String>>()
    private val canonical = HashMap<Long, String>()
    private val admitted = HashSet<Long>()
    /** Local ids the server accepted during one [syncDelivery] pass (B11). */
    private val delivered = LinkedHashSet<Long>()
    private val settled = HashSet<String>()
    private var nextLocalId = 1L
    private val deliveryIds = HashMap<Long, LocalSendId>()
    /** Saved entries that carry a marker (a send that may have left): entry id → bubble. */
    private val recoveryIds = HashMap<String, Long>()
    /** Waiting saved entries this chat shows as held bubbles: entry id → bubble. */
    private val outboxIds = LinkedHashMap<String, Long>()
    /**
     * B-500: the marked entries of a server without the offline queue. That server flushes nothing, so the
     * waiting-sends page cannot resend them: their bubble offers Send again here (with its duplicate warning).
     */
    private val manualUnconfirmed = HashSet<String>()
    private val cancellingOutbox = HashSet<String>()
    /** Bubbles whose saved entry is on its way (a flush, or the chat's own send of it). */
    private val flushingOutbox = HashSet<Long>()
    /** B-500: the chat's own send of a saved entry that is under way: bubble → entry (its attempt is on disk). */
    private val manualFlushEntries = HashMap<Long, String>()
    private val mutableOutboxEviction = MutableStateFlow<OutboxEviction?>(null)
    override val outboxEviction: StateFlow<OutboxEviction?> = mutableOutboxEviction.asStateFlow()
    private var flushingManualOutbox = false

    override fun dismissOutboxEviction() {
        mutableOutboxEviction.value = null
    }
    private val mutableRequests = MutableStateFlow<ChatRequestsModel?>(null)
    override val requests: StateFlow<ChatRequestsModel?> = mutableRequests
    private val mutableChildNeeds = MutableStateFlow<Set<String>>(emptySet())
    override val childNeedsYou: StateFlow<Set<String>> = mutableChildNeeds
    private val mutableChildRunning = MutableStateFlow<Set<String>>(emptySet())
    override val childRunning: StateFlow<Set<String>> = mutableChildRunning

    /** The handle, its graph and the collectors feeding it. Replaced as a whole on reload. */
    private class Attached(
        val graph: ConnectionGraph,
        val gateway: ServerGateway,
        val handle: TranscriptHandle,
        val stop: () -> Unit,
    )

    /** The other conversations of [statuses] with a run going (B-CHAT-117); a failed read keeps what is known. */
    private fun adoptOtherRuns(statuses: Outcome<Map<SessionId, SessionStatus>>) {
        val read = (statuses as? Outcome.Ok)?.value ?: return
        val running = read.filterValues { it == SessionStatus.Busy || it == SessionStatus.Retry }.keys
        mutableChildRunning.value = running.mapTo(HashSet()) { it.raw } - sid.raw
    }

    override val work: CoroutineContext
        get() =
            attached?.graph?.scope?.coroutineContext?.get(ContinuationInterceptor)
                ?: EmptyCoroutineContext

    private val sid: SessionId
        get() = ref.sessionId

    init {
        draftSession?.let(::observeDraftSession)
    }

    private fun observeDraftSession(session: DraftSession) {
        stopDraftDisplay?.invoke()
        val draftDisplayJob =
            registry.appScope.launch(registry.mainContext) {
                session.state.collect { saved ->
                    mutableDraft.value =
                        DraftFacts(
                            saved.text,
                            saved.saved,
                            saved.ready,
                            saved.failure,
                            saved.restoreRevision,
                            editRevision = saved.editRevision,
                            attachments = saved.attachments,
                            savedAttachments = saved.savedAttachments,
                            heldBackAttachments =
                                if (saved.heldBackWaitsForPlace) emptyList()
                                else saved.heldBackAttachments,
                        )
                    refreshDraftProtection()
                    publishVoiceConversation()
                }
            }
        stopDraftDisplay = { draftDisplayJob.cancel() }
    }

    internal fun disposeDraftDisplay() {
        draftSession?.close()
        stopDraftDisplay?.invoke()
        stopDraftDisplay = null
    }

    private fun refreshDraftProtection() {
        val current = mutableDraft.value
        if (
            current.ready && historyReconciled && checkedRestoreRevision != current.restoreRevision
        ) {
            checkedRestoreRevision = current.restoreRevision
            val restored = current.text.trim()
            // An unconfirmed send is the same send only with the same words AND the same files
            // (complete payload identity, not names).
            val samePending =
                mutablePending.value.any {
                    it.state == PendingState.Unconfirmed &&
                        it.text.trim() == restored &&
                        sentFiles(it.localId) == current.attachments
                }
            // History rows carry no file identity: an equal history prompt stays protected (an
            // explicit repeat remains possible).
            val inHistory = restored in knownUserPrompts
            if (
                restored.isNotEmpty() && current.text == current.saved && (inHistory || samePending)
            ) {
                protectedDraftText = current.text
                protectedFiles = current.attachments
                protectedByHistory = inHistory && !samePending
            }
        }
        if (
            protectedDraftText?.trim()?.isNotEmpty() != true &&
                current.text.trim().isEmpty() &&
                current.text == current.saved &&
                current.attachments.isNotEmpty() &&
                unconfirmedFileOnly(current.attachments)
        ) {
            // A file-only draft equal to an unconfirmed dispatched send — here or after a restart —
            // is one accidental tap from a duplicate; it has no text token to compare, so the file
            // names decide. Removing or changing a file re-arms nothing.
            protectedDraftText = current.text
            protectedFiles = current.attachments
            protectedByHistory = false
        }
        // Codex composer #1 / QA wave 4 N5: while a bubble with exactly these words and files is on
        // its way or
        // unconfirmed, a second Send would dispatch the same message again. (A not-sent twin is
        // retired when the box
        // sends it again, so a Failed bubble never blocks.)
        val twins = pendingTwins(current)
        val pendingTwin = twins.isNotEmpty()
        val protectedMatch =
            protectedDraftText?.let { it.trim() == current.text.trim() } == true &&
                protectedFiles.let { it == null || it == current.attachments }
        val blocked = pendingTwin || protectedMatch
        // P-003: every twin is still Sending and nothing else protects the words: a normal send in
        // progress, not an uncertain one.
        val inFlight =
            pendingTwin && !protectedMatch && twins.all { it.state == PendingState.Sending }
        val repeat =
            blocked &&
                protectedByHistory &&
                current.ready &&
                current.failure == null &&
                mutablePending.value.none { it.state == PendingState.Unconfirmed }
        val next = current.copy(sendBlocked = blocked, repeatAllowed = repeat, sendInFlight = inFlight)
        if (next != current) mutableDraft.value = next
    }

    /** Bubbles on their way or unconfirmed with exactly the draft's words and files (none for an empty draft). */
    private fun pendingTwins(current: DraftFacts): List<PendingSend> =
        if (current.text.isBlank() && current.attachments.isEmpty()) emptyList()
        else
            mutablePending.value.filter {
                it.state != PendingState.Failed &&
                    !it.state.held &&
                    it.text.trim() == current.text.trim() &&
                    sentFiles(it.localId) == current.attachments
            }

    /** A blank-text unconfirmed bubble with exactly [files] (every byte, not only names). */
    private fun unconfirmedFileOnly(files: List<PromptAttachment>): Boolean =
        mutablePending.value.any { bubble ->
            bubble.state == PendingState.Unconfirmed &&
                bubble.text.isBlank() &&
                sentFiles(bubble.localId) == files
        }

    private fun pendingFile(a: PromptAttachment): PendingFile = PendingFile(a.filename, a.mime, a.url)

    private fun sentFiles(localId: Long): List<PromptAttachment> =
        sentSnapshots[localId]?.files.orEmpty()

    private fun acknowledgedDraft(localId: Long) {
        val submitted = draftSubmissions.remove(localId) ?: return
        val session = draftSession ?: return
        registry.appScope.launch(registry.mainContext) {
            history?.let { store ->
                mutableHistoryFailure.value =
                    (store.record(ref.profileId, submitted.text) as? Outcome.Failed)?.failure
            }
            if (session.clearAfterSend(submitted) is Outcome.Failed) {
                protectedDraftText = submitted.text
                protectedFiles = submitted.attachments
                protectedByHistory = false
                refreshDraftProtection()
            }
        }
    }

    /** Acknowledgement lives beyond an entry, but every terminal outcome ends this collector. */
    private fun watchDraftAcknowledgement(
        localId: Long,
        id: LocalSendId,
        delivery: ConnectionDelivery,
    ) {
        if (localId !in draftSubmissions) return
        val engine = delivery.engine ?: return
        draftAcknowledgements.remove(localId)?.invoke()
        val expectedGraph = registry.graphFor(ref)
        var finished = false
        var stop: (() -> Unit)? = null
        val acknowledgement =
            registry.appScope.launch(registry.mainContext) {
                try {
                    val accepted =
                        combine(engine.pending, engine.outcomes, registry.live) {
                                pending,
                                outcomes,
                                live ->
                                when {
                                    pending.any {
                                        it.localId == id && it.phase == SendPhase.Accepted
                                    } ||
                                        outcomes.any {
                                            it is SendOutcome.Accepted &&
                                                it.ref == ref &&
                                                it.localId == id
                                        } ||
                                        outcomes.any {
                                            it is SendOutcome.Queued &&
                                                it.ref == ref &&
                                                it.entryId == id.raw
                                        } -> true
                                    outcomes.any {
                                        it is SendOutcome.Unconfirmed &&
                                            it.ref == ref &&
                                            it.localId == id
                                    } ||
                                        outcomes.any {
                                            it is SendOutcome.PutBack &&
                                                it.ref == ref &&
                                                it.localId == id
                                        } -> false
                                    live[ref.profileId] !== expectedGraph -> false
                                    else -> null
                                }
                            }
                            .first { it != null }
                    if (accepted == true) acknowledgedDraft(localId)
                } finally {
                    finished = true
                    if (draftAcknowledgements[localId] === stop)
                        draftAcknowledgements.remove(localId)
                }
            }
        val cancel = { acknowledgement.cancel() }
        stop = cancel
        if (!finished) draftAcknowledgements[localId] = cancel
    }

    /**
     * Registry observation lives in app scope: a closed graph cannot cancel its own replacement
     * observer.
     */
    fun attach() {
        if (stopWatching != null) return
        connectionOpener?.hold(ref.profileId, true)
        endWait()
        showKept()
        restoreOfflineOutbox(null)
        // B-500: a saved message that may already have left is shown while no connection is bound too, never sent.
        offlineOutbox?.readMarked(ref)?.forEach(::adoptMarkedEntry)
        draftStore?.open(ref)?.let { reopened ->
            // Empty closed sessions can retire while this world remains for pending chat work.
            if (reopened !== draftSession) {
                draftSession = reopened
                draftOwnerGeneration++
                checkedRestoreRevision = null
                observeDraftSession(reopened)
            }
        }
        val watcher =
            registry.appScope.launch(registry.mainContext) {
                // An explicit conversation route may restore its proven native helper once.
                // Passive feed observation never starts or retries a helper.
                if (registry.graphFor(ref) == null) registry.recoverTransient(ref)
                // Issue 147 (owner's phone, build 10057): a phone agent's conversation opened (from any page: they all
                // open here) while its helper is not connected asks the app's own start of it to run now. Before, it
                // only waited, and the helper stayed down until the Agents page started it.
                val helper = phoneServer?.takeIf { it.isAgentHelper(ref.profileId) }
                if (helper != null && registry.graphFor(ref) == null) helper.wantAgentHelper(ref.profileId)
                registry.live.collect {
                    val graph = registry.graphFor(ref)
                    if (
                        graph !== attached?.graph ||
                            (graph == null && mutableLink.value != ChatLink.Offline)
                    )
                        bind(graph)
                }
            }
        val phoneWaits = phoneServer?.waiting(ref.profileId) ?: MutableStateFlow(PhoneServerWait.None)
        val stages = phoneServer?.stage(ref.profileId) ?: NoStage
        val waits =
            registry.appScope.launch(registry.mainContext) {
                combine(phoneWaits, mutableLink, loadWaiting, stages) { phone, link, waiting, stage ->
                        // The server's own state speaks while the page waits for it, or while its link is down (the
                        // update stops the server under an open conversation too).
                        val down = waiting || link != ChatLink.Live
                        when {
                            // The person's own stop: said as it is, never a wait, a failure or a countdown.
                            down && phone == PhoneServerWait.StoppedByPerson -> ChatServerWait.StoppedByPerson
                            down && phone == PhoneServerWait.Updating -> ChatServerWait.Updating
                            down && phone == PhoneServerWait.UpdatingAgents -> ChatServerWait.UpdatingAgents
                            // Only while the page waits: once its wait is spent the helper is what did not answer,
                            // and the line says so with its Restart (a sign-in never keeps the helper down).
                            waiting && phone == PhoneServerWait.AgentNeedsSignIn -> ChatServerWait.AgentNeedsSignIn
                            // The real current stage of the start, when the app's signals name one.
                            down && stage != null -> stageWait(stage)
                            down && phone == PhoneServerWait.Starting -> ChatServerWait.Starting
                            // The server is up and the conversation itself is being read.
                            waiting && link == ChatLink.Live && appStartsServer -> ChatServerWait.OpeningConversation
                            waiting -> ChatServerWait.Connecting
                            else -> null
                        }
                    }
                    // Each stage holds a moment before the next shows; the page opening ends the line at once.
                    .holdStages { it.isStage }
                    .collect { mutableServerWait.value = it }
            }
        stopWatching = {
            watcher.cancel()
            waits.cancel()
        }
    }

    private fun stageWait(stage: LaunchStage): ChatServerWait =
        when (stage) {
            LaunchStage.Linux -> ChatServerWait.StartingLinux
            LaunchStage.OpenCode -> ChatServerWait.StartingOpenCode
            LaunchStage.Helper -> ChatServerWait.StartingHelper
            LaunchStage.Agent -> ChatServerWait.StartingAgent
            LaunchStage.Conversation -> ChatServerWait.OpeningConversation
        }

    /**
     * The app itself starts this conversation's server: This phone's OpenCode or its agents' helper (the Claude Code
     * conversations of This phone). Opened from the dock, a notification or search while it starts, the page waits.
     */
    private val appStartsServer: Boolean
        get() = serverOnThisPhone || serverIsAgentHelper

    /** The phone's agents are being updated and this conversation's server is their helper: it waits and says so. */
    private fun agentsUpdating(): Boolean =
        phoneServer?.waiting(ref.profileId)?.value.let {
            it == PhoneServerWait.UpdatingAgents || it == PhoneServerWait.AgentNeedsSignIn
        }

    /**
     * This phone's server is starting or updating: a wait for it does not count toward [NOT_READY_LIMIT_MS]. A phone
     * agent that needs a sign-in does not keep the helper from answering, so it never makes the wait endless (issue
     * 147, owner's phone, build 10057: "Connecting" for minutes while Claude Code read Sign in needed).
     */
    private fun phoneBusy(): Boolean =
        (phoneServer?.waiting(ref.profileId)?.value ?: PhoneServerWait.None).let {
            it != PhoneServerWait.None && it != PhoneServerWait.AgentNeedsSignIn
        }

    /**
     * The app's own server for this conversation is fully up: neither the phone's OpenCode nor its agents' helper is
     * starting or updating ([phoneBusy]: the wait state the app keeps for it is None, or only a phone agent's sign-in),
     * and this connection has answered once since it opened (its event stream connected: `events.connects` > 0). Only
     * then is an answer from it a real one.
     */
    private fun serverFullyUp(): Boolean =
        !phoneBusy() && (currentAttached()?.gateway?.events?.connects?.value ?: 0) > 0

    /**
     * True when [failure] only says the server is not ready yet: a read refused because the connection it ran on was
     * replaced or moved, and, for a server the app starts by itself (this phone's OpenCode, the agents' helper):
     * no answer at all (offline, timed out, busy starting, or the helper's socket dropped or refused the read:
     * [Failure.ComputerDidNotAnswer]), or any other answer while it is not [serverFullyUp] (the agent's session is still
     * attaching, the conversation is not listed yet). A failure that waiting cannot mend ([hopeless]: a sign-in, a
     * certificate, an incompatible server, the agent's refusal) is never "not ready": it shows its own state at once.
     *
     * Agent-open-flash (owner's phone, build 10059): the helper's dropped socket or its error answer while Antigravity
     * was starting reached here as ComputerDidNotAnswer, which did not count, so the page showed "Couldn't open this
     * conversation" until the next read opened it a moment later.
     */
    private fun notReady(failure: Failure): Boolean {
        if (hopeless(failure)) return false
        val moved =
            failure is Failure.Refused &&
                (failure.reason == RefusalReason.StaleScope || failure.reason == RefusalReason.ProfileClosing)
        if (moved) return true
        if (!appStartsServer && !agentsUpdating()) return false
        return when (failure) {
            is Failure.Network,
            is Failure.TimedOut,
            is Failure.ComputerDidNotAnswer -> true
            is Failure.Busy ->
                failure.kind == BusyKind.Starting ||
                    failure.kind == BusyKind.Stopping ||
                    failure.kind == BusyKind.Overloaded ||
                    !serverFullyUp()
            else -> !serverFullyUp()
        }
    }

    /** A failure no wait mends: shown at once, also while the server starts. */
    private fun hopeless(failure: Failure): Boolean =
        failure is Failure.SignIn ||
            failure is Failure.Certificate ||
            failure is Failure.Incompatible ||
            failure is Failure.Rejected

    /**
     * The conversation could not load because of [failure]. One that only means "not ready yet" keeps the loading
     * state and reads again by itself; a real one, or one past the wait's limit, is the failure page.
     */
    private fun loadFailed(failure: Failure) {
        if (notReady(failure) && waitForServer()) return
        // A conversation the server does not list once it is fully up (it was waited for while it started): gone.
        val gone = currentAttached()?.graph?.session?.reads?.missing?.value?.contains(sid) == true
        if (failure is Failure.NotFound && gone) {
            showGone()
            return
        }
        notReadyJob?.cancel()
        notReadyJob = null
        loadWaiting.value = false
        // The wait is over (a real answer, or its bound spent): only now may an old agent conversation say it cannot
        // be picked up again.
        historyAnswered = true
        currentAttached()?.gateway?.let { refreshReadOnly(it) }
        // A server the app starts itself: the page holds its waiting state a moment longer than its swap, so a read
        // that succeeds right after crosses over from the waiting state, never Loading → Failed → Live.
        if ((appStartsServer || agentsUpdating()) && !hopeless(failure) && mutableLoad.value is ChatLoad.Loading) {
            failedSettleJob?.cancel()
            failedSettleJob =
                registry.appScope.launch(registry.mainContext) {
                    delay(FAILED_SETTLE_MS)
                    failedSettleJob = null
                    if (mutableLoad.value is ChatLoad.Loading) mutableLoad.value = ChatLoad.Failed(failure)
                }
            return
        }
        mutableLoad.value = ChatLoad.Failed(failure)
    }

    /** The server said this conversation does not exist (a deletion or a 404): the page says so, nothing kept. */
    private fun showGone() {
        cancelFailedSettle()
        notReadyJob?.cancel()
        notReadyJob = null
        loadWaiting.value = false
        mutableTitle.value = null
        lastRows = null
        closeKept()
        mutableTranscript.value = TranscriptState.Empty
        publishShown()
        mutableModels.value = ComposerModels(failure = Failure.NotFound())
        mutableLoad.value = ChatLoad.Failed(Failure.NotFound())
        nextCursor = null
        mutableOlder.value = false
        feedKeeper.reset(keepShown = false)
        registry.appScope.launch(registry.mainContext) { recentModels.rememberSession(ref.profileId.raw, sid.raw, null) }
    }

    private fun cancelFailedSettle() {
        failedSettleJob?.cancel()
        failedSettleJob = null
    }

    /** Keeps the page loading and schedules the next read; false once the wait's limit is spent. */
    private fun waitForServer(): Boolean {
        if (notReadyWaitedMs >= NOT_READY_LIMIT_MS && !phoneBusy()) return false
        cancelFailedSettle()
        mutableLoad.value = ChatLoad.Loading
        loadWaiting.value = true
        if (notReadyJob?.isActive == true) return true
        notReadyJob =
            registry.appScope.launch(registry.mainContext) {
                delay(NOT_READY_RETRY_MS)
                if (!phoneBusy()) notReadyWaitedMs += NOT_READY_RETRY_MS
                notReadyJob = null
                retryNotReady()
            }
        return true
    }

    private suspend fun retryNotReady() {
        if (stopWatching == null || mutableLoad.value is ChatLoad.Live || !loadWaiting.value) return
        val a = currentAttached()
        if (a != null) {
            a.graph.session.reads.unforget(sid)
            readHistory(a.gateway, a.handle, P3Bridge(sid.raw))
            return
        }
        // A connection that has just opened is bound by the registry watch; until one exists, keep waiting.
        if (registry.graphFor(ref) == null) loadFailed(OFFLINE)
    }

    /** A loaded conversation (or a person's Try again, a new visit) starts any later wait from zero. */
    private fun endWait() {
        cancelFailedSettle()
        notReadyJob?.cancel()
        notReadyJob = null
        notReadyWaitedMs = 0
        loadWaiting.value = false
    }

    private fun bind(graph: ConnectionGraph?) {
        cancelFailedSettle()
        voiceGeneration++
        voiceLiveUsers.clear()
        unbind()
        ownDirectory = null
        ownWorkspace = null
        mutableCaps.value = ServerCapabilities()
        // Another server owns another catalog and selection; a stale graph publishes nothing.
        mutableModels.value = ComposerModels()
        mutableCommands.value = emptyList()
        catalogDefaults = null
        mutableTranscript.value = TranscriptState.Empty
        historyReconciled = false
        historyAnswered = false
        rootListing = null
        // Cache-first: a reload or a lost server keeps the last rows on screen until newer ones arrive.
        publishShown()
        mutableReadOnly.value = null
        mutableParent.value = null
        feedKeeper.reset()
        nextCursor = null
        mutableOlder.value = false
        knownUserPrompts.clear()
        if (graph == null) {
            mutableLink.value = ChatLink.Offline
            // This phone's server: the app opens its connection by itself (after a start or an update), so the page
            // waits for it instead of failing. A computer's lost connection says so at once, as before.
            if ((appStartsServer || agentsUpdating()) && mutableLoad.value !is ChatLoad.Live) loadFailed(OFFLINE)
            else {
                mutableLoad.value = ChatLoad.Failed(OFFLINE)
                startAutoReopen(OFFLINE)
            }
            publishVoiceConversation()
            return
        }
        val quiet = autoOpening || autoReopenJob?.isActive == true
        if (!autoOpening) {
            autoReopenJob?.cancel()
            autoReopenJob = null
        }
        mutableRetryAt.value = null
        val gateway = (graph as ChatGraphAccessors).chatGateway
        refreshReadOnly(gateway)
        userMessageKeys.clear()
        // The draft records (and restores `file:` references only at) this conversation's place.
        // B-144: bound now and again whenever the connection names its place (the saved project
        // folder can be restored after the chat opened), so a held-back file chip comes back.
        gateway.location.value.let {
            draftSession?.bindLocation(
                io.github.eslamasabry.oc.engine.composer.drafts.DraftLocation(
                    it.directory,
                    it.workspace,
                )
            )
        }
        val handle = graph.transcript.open(sid.raw)
        val bridge = P3Bridge(sid.raw)
        val scope = graph.scope
        val services = graph as ChatGraphAccessors
        val delivery = services.chatDelivery
        reconcileManualAttempts(delivery)
        restoreOfflineOutbox(delivery)
        delivery.queue?.state?.value?.let(::syncOfflineOutbox)
        syncDelivery(delivery)
        // N-40: the chat's own asks are read by session, so a folder other than the pinned one
        // keeps its card, and an ask emitted before this subscription is still shown.
        services.chatRequests.watchingSession(sid, true)
        val place = MutableStateFlow(requestPlace(gateway.location.value))
        mutableRequests.value =
            ChatRequestsModel(
                services.chatRequests.engine,
                sid,
                gateway.capabilities,
                // The conversation's own folder, so a card names its target from the project (C-010: a folder
                // read showed no target), and follows the connection when it names its place later.
                place,
                scope,
            )
        // A restarted process shows durable possibly-sent markers, never replays them.
        for (entry in
            delivery.queue?.entries().orEmpty().filter {
                it.profileId == ref.profileId && it.sessionId == sid && it.dispatchedAt != null
            }) {
            adoptMarkedKind(entry, gateway.capabilities.value)
            val active =
                delivery.engine?.pending?.value.orEmpty().any {
                    it.reviewId == entry.id && it.localId in deliveryIds.values
                }
            if (!active && entry.id !in recoveryIds) {
                val id = nextLocalId++
                recoveryIds[entry.id] = id
                val manual = entry.id in manualUnconfirmed
                mutablePending.update {
                    (it +
                            PendingSend(
                                id,
                                entry.text,
                                PendingState.Unconfirmed,
                                canCheckReceipt =
                                    entry.dispatched && gateway.capabilities.value.commandReceipts && !manual,
                                reviewable = !manual,
                                files = entry.attachments.map(::pendingFile),
                            ))
                        .toImmutableList()
                }
                // The marker keeps its dispatched files and model, so an equal draft never
                // duplicates and a settled retry needs nothing from the current composer.
                sentSnapshots[id] =
                    SentSnapshot(
                        entry.attachments,
                        entry.model?.let { ModelSelection(it, entry.variant) },
                    )
            }
        }
        var refreshes = handle.refreshes.value
        var connects = gateway.events.connects.value
        if (!quiet) mutableLoad.value = ChatLoad.Loading
        if (connects > 0) handle.submit(GatewayEvent.Connected)
        val stops = ArrayList<() -> Unit>()
        attached =
            Attached(graph, gateway, handle) {
                receiptRefreshJob?.cancel()
                receiptRefreshJob = null
                stops.forEach { it() }
            }
        val jobs =
            listOf(
                scope.launch(registry.mainContext) {
                    gateway.location.collect {
                        place.value = requestPlace(it)
                        val draft = draftSession
                        if (
                            currentAttached()?.graph === graph &&
                                draft?.state?.value?.heldBackAttachments?.isNotEmpty() == true
                        )
                            draft.bindLocation(
                                io.github.eslamasabry.oc.engine.composer.drafts.DraftLocation(
                                    it.directory,
                                    it.workspace,
                                )
                            )
                    }
                },
                scope.launch(registry.mainContext) {
                    // A missed SSE echo is common when client and server share a busy phone.
                    // Reads are bounded; later history/events can still trigger another check.
                    repeat(60) {
                        reconcilePendingReceipts()
                        delay(2_000)
                    }
                },
                scope.launch(registry.mainContext) {
                    mutableRequests.value?.state?.collect { publishVoiceConversation() }
                },
                // B-CHAT-117: the runs of the other conversations on this server, read with the page's first status
                // read (and again after a reconnect, which may have missed their ends), then followed by their run
                // events, so a delegated step stays live while its sub-agent works after this conversation went idle.
                scope.launch(registry.mainContext) {
                    var seen = gateway.events.connects.value
                    gateway.events.connects.collect { n ->
                        if (n > seen) adoptOtherRuns(gateway.sessionStatuses())
                        seen = n
                    }
                },
                scope.launch(registry.mainContext) {
                    gateway.events.all.collect { envelope ->
                        when (val event = envelope.event) {
                            is CoreEvent.RunStarted ->
                                if (event.sessionId != sid) mutableChildRunning.value += event.sessionId.raw
                            is CoreEvent.RunEnded -> mutableChildRunning.value -= event.sessionId.raw
                            else -> Unit
                        }
                    }
                },
                // Read at every change, never kept: a delegated step whose sub-agent waits on the person says so, and
                // says no more the moment the request is answered (the engine's list drops it).
                scope.launch(registry.mainContext) {
                    services.chatRequests.engine.pending.collect { open ->
                        mutableChildNeeds.value = open.mapTo(hashSetOf()) { it.sessionId.raw } - sid.raw
                    }
                },
                scope.launch(registry.mainContext) {
                    graph.session.reads.missing.collect { missing ->
                        if (sid in missing && currentAttached()?.graph === graph) {
                            // Agent-open-flash: a conversation the app's own server does not list yet while it starts
                            // waits (bounded) instead of reading as gone; once it is fully up, a NotFound is real.
                            if (mutableLoad.value !is ChatLoad.Live && notReady(Failure.NotFound()) && waitForServer())
                                return@collect
                            showGone()
                        }
                    }
                },
                scope.launch(registry.mainContext) {
                    services.chatRequests.engine.refresh()
                },
                scope.launch(registry.mainContext) {
                    delivery.engine?.let { engine ->
                        combine(engine.pending, engine.outcomes) { _, _ -> Unit }
                            .collect { syncDelivery(delivery) }
                    }
                },
                scope.launch(registry.mainContext) {
                    delivery.queue?.state?.collect { queue ->
                        syncOfflineOutbox(queue)
                        retireSettledMarkers(queue)
                    }
                },
                scope.launch(registry.mainContext) {
                    delivery.stoppedByPerson.collect { refs -> feedKeeper.stoppedByPerson(ref in refs) }
                },
                // A marker the server's own copy has met (the process died after the request left, with no journalled
                // receipt to look up): the delivered message and the "not confirmed" row never stand together.
                scope.launch(registry.mainContext) {
                    turnFeed.collect { feed -> retireDeliveredMarkers(feed.ledger.messages, delivery) }
                },
                scope.launch(registry.mainContext) {
                    handle.state.collect { s ->
                        if (sid in graph.session.reads.missing.value) return@collect
                        mutableTranscript.value = s
                        publishShown()
                        knownUserPrompts +=
                            s.rows.filterIsInstance<PromptRow>().map { it.text.trim() }
                        refreshDraftProtection()
                        delivery.running(ref, s.run.busy)
                        services.chatRequests.engine.runActivity(sid, s.run.busy)
                        refreshWaitingOutboxBaselines(s)
                        syncDelivery(delivery)
                        settleBubbles(s)
                        reconcilePendingReceipts()
                    }
                },
                scope.launch(registry.mainContext) {
                    handle.refreshes.collect { n ->
                        if (n != refreshes) {
                            refreshes = n
                            readHistory(gateway, handle, bridge)
                        }
                    }
                },
                scope.launch(registry.mainContext) {
                    gateway.events.all.collect { envelope ->
                        val event = envelope.event
                        if (event is CoreEvent.SessionUpserted && event.session.id == sid) {
                            // The helper has listed/attached this conversation. Retry its pending open now, without
                            // waiting for the fallback tick. Live pages and unrelated conversations never reread here.
                            if (serverIsAgentHelper && loadWaiting.value && notReadyJob?.isActive == true) {
                                // Keep the timer running: signals must not reset or extend the bounded wait.
                                retryNotReady()
                            }
                            refreshReadOnly(gateway, event.session)
                            adoptUndone(gateway, event.session)
                            // Paseo names a new conversation by an agent update (an upsert, never
                            // SessionChanged): the header kept "New conversation" while the home row
                            // already read the daemon's title. A server that names conversations by
                            // SessionChanged keeps that as the truth (an OpenCode 2 SessionCreated
                            // upsert carries the first title and must not undo a later rename).
                            if (!titleChangedSeen)
                                event.session.title?.takeIf { it.isNotBlank() }?.let { mutableTitle.value = it }
                        }
                        if (event is CoreEvent.RevertChanged && event.sessionId == sid)
                            (gateway.session(sid) as? Outcome.Ok)?.value?.let { adoptUndone(gateway, it) }
                        if (event is CoreEvent.SessionChanged && event.sessionId == sid)
                            refreshReadOnly(gateway)
                        if (
                            event is CoreEvent.SessionChanged &&
                                event.sessionId == sid &&
                                event.title != null
                        ) {
                            titleChangedSeen = true
                            mutableTitle.value = event.title
                        }
                        if (
                            event is CoreEvent.MessageUpserted &&
                                event.message.sessionId == sid.raw &&
                                event.message.role ==
                                    io.github.eslamasabry.oc.core.model.transcript.Role.User
                        )
                            userMessageKeys += "prompt:${event.message.id}"
                        if (event is CoreEvent.SessionSelection && event.sessionId == sid)
                            adoptRemoteSelection(event)
                        if (
                            event is CoreEvent.InboxChanged &&
                                event.sessionId == sid &&
                                event.change ==
                                    io.github.eslamasabry.oc.core.domain.events.InboxChange
                                        .Delivered
                        ) {
                            // Delivery promotes the inbox id into canonical history without a
                            // message event.
                            scope.launch(registry.mainContext) {
                                readHistory(gateway, handle, bridge)
                            }
                        }
                        if (
                            event is CoreEvent.MessageUpserted &&
                                event.message.sessionId == sid.raw &&
                                event.message.role ==
                                    io.github.eslamasabry.oc.core.model.transcript.Role.User
                        ) {
                            voiceLiveUsers += event.message.id
                            while (voiceLiveUsers.size > 512) voiceLiveUsers.remove(
                                voiceLiveUsers.first()
                            )
                        }
                        if (event is CoreEvent.RunStarted && event.sessionId == sid)
                            voiceBusyCount++
                        if (event is CoreEvent.RunRetrying && event.sessionId == sid)
                            voiceBusyCount++
                        if (event is CoreEvent.RunEnded && event.sessionId == sid) voiceIdleCount++
                        if (event is CoreEvent.RunEnded && event.sessionId == sid) event.reconciledHistory?.let { history ->
                            // Recovery refetched before ending: load that snapshot as history, never token replay.
                            handle.loadHistory(history.map(bridge::message), handle.historyVersion())
                            feedKeeper.history(history, feedKeeper.historyVersion(), newest = true)
                        }
                        feedKeeper.event(event, envelope.receivedAtMs)
                        // Voice watches final identities and lifecycle events; volatile token
                        // deltas need no second snapshot.
                        if (event !is CoreEvent.PartDelta) publishVoiceConversation()
                        if (
                            (event is CoreEvent.MessageUpserted &&
                                event.message.sessionId == sid.raw &&
                                event.message.role ==
                                    io.github.eslamasabry.oc.core.model.transcript.Role.User) ||
                                (event is CoreEvent.InboxChanged && event.sessionId == sid)
                        )
                            reconcilePendingReceipts()
                        bridge.event(event)?.let(handle::submit)
                        if (event is CoreEvent.RunEnded && event.sessionId == sid) {
                            // A turn may have made or removed files: the root listing is read again when next needed.
                            rootListing = null
                            keepLastKnown(handle)
                        }
                        if (event is CoreEvent.RevertChanged && event.sessionId == sid) {
                            // An undo that waits hides the messages from its prompt on, one made permanent removes
                            // them, and putting it back shows them again. A read only adds what it finds, so the
                            // conversation is opened again from scratch, as after Delete message and Undo from
                            // here. Done from a coroutine of its own: reopening ends the collector this code runs in.
                            if (event.kind == io.github.eslamasabry.oc.core.domain.events.RevertKind.Unknown)
                                readHistory(gateway, handle, bridge)
                            else
                                scope.launch(registry.mainContext) {
                                    if (currentAttached()?.graph === graph) bind(graph)
                                }
                        }
                    }
                },
                scope.launch(registry.mainContext) {
                    gateway.events.status.collect {
                        // Before the link flips, so the line that appears already knows why.
                        mutableStopped.value = (it as? StreamStatus.Stopped)?.failure
                        mutableLink.value = linkOf(it)
                        mutableRetryAt.value = retryAtOf(it)
                        feedKeeper.link(mutableLink.value)
                        publishVoiceConversation()
                        triggerOutboxFlush(graph, gateway, delivery)
                    }
                },
                scope.launch(registry.mainContext) {
                    gateway.events.connects.collect { n ->
                        if (n > connects) {
                            voiceGeneration++
                            handle.submit(GatewayEvent.Connected)
                            publishVoiceConversation()
                        }
                        connects = n
                    }
                },
                scope.launch(registry.mainContext) {
                    gateway.capabilities.collect {
                        mutableCaps.value = it
                        triggerOutboxFlush(graph, gateway, delivery)
                    }
                },
                // B13/B4 (QA wave 1): the chip names the conversation's real model from the start
                // (not "Server
                // default" after a restart), and the picker's first open never races capability
                // negotiation.
                scope.launch(registry.mainContext) {
                    // Unknown = not negotiated yet (its defaults read as "switching"): wait for the
                    // real flags.
                    gateway.capabilities.first {
                        it != ServerCapabilities.Unknown && it.sessionModelProviderSwitching
                    }
                    if (mutableModels.value.choices.isEmpty() && !mutableModels.value.loading)
                        loadModels()
                },
                scope.launch(registry.mainContext) {
                    val session = (graph.session.reads.session(sid) as? Outcome.Ok)?.value
                    session?.title?.let { mutableTitle.value = it }
                    ownDirectory = session?.directory
                    ownWorkspace = session?.workspaceId?.raw
                    // Issue 147: a folder in the phone's storage the agent cannot reach is said as the page opens.
                    checkPhoneFolder()
                    refreshReadOnly(gateway, session)
                    val statuses = gateway.sessionStatuses()
                    adoptOtherRuns(statuses)
                    if (statuses is Outcome.Ok && statuses.value[sid] == SessionStatus.Busy) {
                        handle.submit(GatewayEvent.RunStarted(sid.raw))
                        feedKeeper.running(null)
                    }
                    readHistory(gateway, handle, bridge)
                    feedKeeper.loadWindows { services.chatOperations.catalog() }
                    publishVoiceConversation()
                },
            )
        jobs.forEach { job -> stops += { job.cancel() } }
    }

    fun detach() {
        val wasAttached = stopWatching != null
        stopWatching?.invoke()
        stopWatching = null
        if (!autoOpening) {
            autoReopenJob?.cancel()
            autoReopenJob = null
        }
        mutableRetryAt.value = null
        endWait()
        mutableServerWait.value = null
        attached?.handle?.let(::keepLastKnown)
        closeKept()
        unbind(flushHeld = true)
        draftSession?.close()
        if (wasAttached) connectionOpener?.hold(ref.profileId, false)
    }

    /**
     * Cache-first: draws the page kept from the last visit while the live transcript loads (or cannot), with the
     * same reducer and row keys, so the live rows replace it in place.
     */
    /** F23: the kept page's newest reply had not ended when it was kept (no completed time, no error). */
    private fun keptMidReply(messages: List<io.github.eslamasabry.oc.core.model.transcript.MessageWithParts>): Boolean {
        val newest =
            messages.lastOrNull { it.info.role == io.github.eslamasabry.oc.core.model.transcript.Role.Assistant }
                ?: return false
        return newest.info.time?.completedMs == null && newest.info.errorText == null
    }

    private fun showKept() {
        val memory = lastKnown ?: return
        if (keptJob != null || lastRows != null) return
        keptJob =
            registry.appScope.launch(registry.mainContext) {
                val kept = memory.peek(ref) ?: memory.read(ref) ?: return@launch
                if (historyReconciled || kept.history.isEmpty()) return@launch
                val messages = kept.messages()
                // F23 (build 10113): a page kept while its newest reply still ran is behind the server (the reply
                // went on after the person left). Drawn at once, it was replaced by the finished reply a moment later
                // and the page jumped. It waits a bounded moment for the live read instead; only a read that has not
                // come by then (a server away) lets the kept page draw, so the chat is never left empty.
                if (keptMidReply(messages)) {
                    delay(KEPT_MID_REPLY_WAIT_MS)
                    if (historyReconciled || mutableTranscript.value.rows.isNotEmpty()) return@launch
                }
                val handle = memory.detached(ref)
                keptHandle = handle
                if (mutableTitle.value == null) kept.title?.let { mutableTitle.value = it }
                // The turn facts read the same kept messages as the rows, and are there before the rows draw: a
                // declined step reads "You declined this" and an edit keeps its files from the first frame.
                feedKeeper.showKept(messages)
                launch {
                    handle.state.collect { s ->
                        if (historyReconciled || s.rows.isEmpty()) return@collect
                        if (mutableTranscript.value.rows.isEmpty()) {
                            lastRows = s
                            publishShown()
                        }
                    }
                }
                val bridge = P3Bridge(sid.raw)
                handle.loadHistory(messages.map(bridge::message))
            }
    }

    /**
     * The screen's transcript: the live state once it has rows or once the live history answered; until then the
     * last rows known (kept page or last live rows), so a reload, reconnect or missing server never blanks the chat.
     */
    private fun publishShown() {
        val live = mutableTranscript.value
        if (live.rows.isNotEmpty() || historyReconciled) lastRows = live.takeIf { it.rows.isNotEmpty() }
        shownTranscript.value = if (live.rows.isEmpty() && !historyReconciled) lastRows ?: live else live
    }

    private fun closeKept() {
        keptJob?.cancel()
        keptJob = null
        keptHandle?.close()
        keptHandle = null
    }

    /** Keeps the conversation's newest page as it reads now (after a live read, or as a turn ends). */
    private fun keepLastKnown(handle: TranscriptHandle) {
        val memory = lastKnown ?: return
        val ledger = feedKeeper.messagesToKeep(historyReconciled)
        if (ledger.isEmpty()) return
        val title = mutableTitle.value
        // The full messages the turn facts read (taken now: a reload resets the ledger), with the words the rows drew.
        registry.appScope.launch(registry.mainContext) {
            val messages =
                io.github.eslamasabry.oc.engine.transcript.KeptTranscript.withWords(ledger, handle.keptMessages())
            if (messages.isNotEmpty()) memory.keep(ref, title, messages)
        }
    }

    private fun refreshReadOnly(gateway: ServerGateway, session: Session? = null) {
        if (session != null) {
            mutableParent.value = session.parentId?.let { ConversationRef(ref.profileId, it) }
            sessionSeen = session
        }
        val readOnly = gateway.facet<ReadOnlySessionsGateway>()?.isReadOnlySession(sid) == true
        mutableReadOnly.value =
            if (readOnly)
                ReadOnlyChat(
                    session?.parentId?.let { ConversationRef(ref.profileId, it) }
                        ?: mutableReadOnly.value?.parent
                )
            else restartOrNull()
    }

    /** The conversation as the server last described it (its agent and folder), for [restartOrNull]. */
    private var sessionSeen: Session? = null

    /** The first history read of this page has had a real answer, or the wait for the server has ended. */
    private var historyAnswered = false

    /**
     * Issue 147: a phone agent's old conversation its agent cannot take up again reads as it was (kept or live rows)
     * with the message box replaced by "Continue in a new conversation", never a refusal. Asked again after each
     * history read: reading it loads the agent on the helper where the agent supports that, and then it continues here.
     */
    private fun restartOrNull(): ReadOnlyChat? {
        // Waiting is not failing: while the app's own helper or its agent is still starting, "not loaded yet" is not
        // "cannot be loaded". The page says its real stage (serverWait) and waits; the verdict needs the helper up
        // and the agent's load tried (or the existing wait's bound spent).
        if (appStartsServer && !(historyAnswered && !phoneBusy() && phoneServer?.stage(ref.profileId)?.value == null))
            return null
        if (phoneServer?.needsNewSession(ref) != true) return null
        val session = sessionSeen
        val agent =
            session?.selection?.model?.providerId?.takeIf { it.isNotBlank() }
                ?: session?.model?.substringBefore('/', "")?.takeIf { it.isNotBlank() }
        return ReadOnlyChat(
            restart =
                ChatRestart(
                    agent,
                    session?.directory?.takeIf { it.isNotBlank() } ?: ownDirectory,
                    agent?.let { io.github.eslamasabry.oc.feature.chat.presentation.AgentSetUpRules.catalogAgent(it)?.name },
                )
        )
    }

    private fun readOnlyNow(): Boolean =
        mutableReadOnly.value != null ||
            currentAttached()?.gateway?.facet<ReadOnlySessionsGateway>()?.isReadOnlySession(sid) ==
                true

    private fun readOnlyFailure(): Outcome.Failed =
        Outcome.Failed(Failure.Unavailable(FeatureId("subagentReplies")))

    private fun currentAttached(): Attached? = attached?.takeIf {
        registry.graphFor(ref) === it.graph
    }

    private fun unbind(flushHeld: Boolean = false) {
        val a = attached ?: return
        attached = null
        if (registry.graphFor(ref) !== a.graph) {
            mutablePending.update { list ->
                list
                    .map {
                        if (it.state == PendingState.Sending)
                            it.copy(state = PendingState.Unconfirmed)
                        else it
                    }
                    .toImmutableList()
            }
            // B-500: a saved entry the chat was sending itself keeps its marker: it may have arrived.
            for (localId in manualFlushEntries.keys.toList()) {
                markManualOutboxUnconfirmed(localId, QueueErrors.UNCONFIRMED, settle = false)
            }
            deliveryIds.clear()
            admitted.clear()
            canonical.clear()
        }
        val services = a.graph as ChatGraphAccessors
        val model = mutableRequests.value
        mutableRequests.value = null
        services.chatRequests.watchingSession(sid, false)
        if (flushHeld && model != null) a.graph.scope.launch(registry.mainContext) { model.leave() }
        a.stop()
        a.handle.close()
        publishVoiceConversation()
    }

    private suspend fun readHistory(
        gateway: ServerGateway,
        handle: TranscriptHandle,
        bridge: P3Bridge,
        cursor: String? = null,
    ): Outcome<Unit> {
        val version = handle.historyVersion()
        val feedVersion = feedKeeper.historyVersion()
        val a =
            currentAttached()?.takeIf { it.gateway === gateway && it.handle === handle }
                ?: return Outcome.Failed(STALE)
        val at = gateway.location.value
        // Only a backend with V2's staged revert can hide its newest pages; others read history
        // through the shared session reads, as before.
        val boundary =
            if (gateway.facet<StagedRevertGateway>() == null) null
            else {
                val session = gateway.session(sid)
                if (session is Outcome.Failed) {
                    if (
                        cursor == null && currentAttached()?.handle === handle && mutableLoad.value !is ChatLoad.Live
                    ) {
                        loadFailed(session.failure)
                    }
                    return session
                }
                if (currentAttached()?.handle !== handle || gateway.location.value != at) {
                    // The connection moved while it was read: read again where it is now (it never stays loading).
                    if (cursor == null && currentAttached()?.handle === handle && mutableLoad.value !is ChatLoad.Live)
                        loadFailed(STALE)
                    return Outcome.Failed(Failure.Refused(RefusalReason.StaleScope))
                }
                val details = (session as Outcome.Ok).value
                if (details.id == sid) adoptUndone(gateway, details)
                if (details.id != sid) {
                    val failure = Failure.UnreadableReply()
                    if (mutableLoad.value !is ChatLoad.Live) {
                        if (cursor == null) loadFailed(failure) else mutableLoad.value = ChatLoad.Failed(failure)
                    }
                    return Outcome.Failed(failure)
                }
                details.stagedRevert?.messageId
            }
        // Issue 147: this conversation is open: its history may be read in full, also where reading it starts the
        // agent's process (Paseo); list rows and previews never do.
        a.graph.session.server.facet<io.github.eslamasabry.oc.core.domain.HistoryOpenGateway>()?.historyOpened(sid)
        val read =
            if (boundary == null)
                a.graph.session.reads.tail(sid, cursor = cursor, limit = HISTORY_PAGE)
            else
                readHistoryAtStagedBoundary(
                    gateway,
                    sid,
                    boundary = boundary,
                    cursor = cursor,
                    limit = HISTORY_PAGE,
                    isCurrent = {
                        currentAttached()?.handle === handle && gateway.location.value == at
                    },
                )
        return when (val page = read) {
            is Outcome.Ok -> {
                if (currentAttached()?.handle !== handle)
                    return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
                // The messages an undo hides (its prompt and all after) are not shown while it waits; the page keeps
                // them so that putting the undo back can show them again.
                val shown =
                    page.value.items.filter { boundary == null || it.info.id < boundary.raw }
                handle.loadHistory(shown.map(bridge::message), version)
                feedKeeper.history(shown, feedVersion, newest = cursor == null)
                publishVoiceConversation()
                nextCursor = page.value.nextCursor
                mutableOlder.value = nextCursor != null
                shown
                    .filter {
                        it.info.role == io.github.eslamasabry.oc.core.model.transcript.Role.User
                    }
                    .forEach { userMessageKeys += "prompt:${it.info.id}" }
                refreshWaitingOutboxBaselines(mutableTranscript.value)
                knownUserPrompts +=
                    shown
                        .filter {
                            it.info.role == io.github.eslamasabry.oc.core.model.transcript.Role.User
                        }
                        .map { message ->
                            message.parts
                                .filter {
                                    it.type ==
                                        io.github.eslamasabry.oc.core.model.transcript.PartType.Text
                                }
                                .joinToString("") { it.text.orEmpty() }
                                .trim()
                        }
                historyReconciled = true
                historyAnswered = true
                closeKept()
                publishShown()
                keepLastKnown(handle)
                // Issue 147: the read loaded the agent where it can be loaded; ask again whether it continues here.
                refreshReadOnly(gateway)
                refreshDraftProtection()
                endWait()
                mutableLoad.value = ChatLoad.Live
                if (cursor == null) confirmIdle(gateway, handle)
                Outcome.Ok(Unit)
            }
            is Outcome.Failed -> {
                // Issue 147: a phone agent's conversation its agent cannot take up again stays readable from the kept
                // page, and its message box offers to continue in a new conversation.
                // A read that only says "not ready yet" is no verdict: the agent was not tried yet.
                if (!notReady(page.failure)) historyAnswered = true
                if (currentAttached()?.handle === handle) refreshReadOnly(gateway)
                if (currentAttached()?.handle === handle && mutableLoad.value !is ChatLoad.Live) {
                    // An older page that fails leaves the loaded conversation as it is; only the first read waits.
                    if (cursor == null) loadFailed(page.failure) else mutableLoad.value = ChatLoad.Failed(page.failure)
                }
                page
            }
        }
    }

    /**
     * B8: asks the server, after the newest history was read, whether this conversation still runs. Only its answer
     * "not running" lets an unfinished reply read as cut off; a read that fails or a busy answer makes it unknown (no
     * line), and a stale attachment changes nothing. Asked after the history because Codex and Paseo learn a thread's
     * state while reading it, and because a run may have started or ended since the opening read.
     */
    private suspend fun confirmIdle(gateway: ServerGateway, handle: TranscriptHandle) {
        // Busy runs are reconciled by ConnectionDelivery's bounded lane. This read only classifies cut-off history.
        if (feedKeeper.feed.value.busy) return
        val statuses = gateway.sessionStatuses()
        if (currentAttached()?.handle !== handle) return
        // No answer: unknown, so no line.
        val status = (statuses as? Outcome.Ok)?.value?.let { it[sid] ?: SessionStatus.Idle }
        feedKeeper.idle(said = status != null && status != SessionStatus.Busy && status != SessionStatus.Retry)
    }

    override suspend fun loadOlder(): Outcome<Unit> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        val cursor = nextCursor ?: return Outcome.Ok(Unit)
        return readHistory(a.gateway, a.handle, P3Bridge(sid.raw), cursor)
    }

    // ---- Drafts: one canonical, app-scoped text session per conversation ----

    override fun draftChanged(text: String) {
        if (protectedDraftText?.trim() != text.trim()) {
            protectedDraftText = null
            protectedFiles = null
            protectedByHistory = false
        }
        val session = draftSession
        if (session == null)
            mutableDraft.update { it.copy(text = text, editRevision = it.editRevision + 1) }
        else {
            session.changed(text)
            // The input transaction reports synchronously, even if StateFlow coalesces B -> A
            // edits.
            val current = session.state.value
            mutableDraft.value =
                DraftFacts(
                    current.text,
                    current.saved,
                    current.ready,
                    current.failure,
                    current.restoreRevision,
                    editRevision = current.editRevision,
                    attachments = current.attachments,
                    savedAttachments = current.savedAttachments,
                    heldBackAttachments =
                        if (current.heldBackWaitsForPlace) emptyList() else current.heldBackAttachments,
                )
        }
        refreshDraftProtection()
    }

    override suspend fun saveDraft(): Outcome<Unit> =
        draftSession?.flush() ?: Outcome.Failed(Failure.Unavailable(FeatureId("drafts")))

    override suspend fun replaceAttachments(files: List<PromptAttachment>): Outcome<Unit> {
        val session =
            draftSession
                ?: return Outcome.Failed(Failure.Unavailable(FeatureId("draftAttachments")))
        val previous = mutableDraft.value.attachments
        val result = session.replaceAttachments(files)
        // Publish only the acknowledged snapshot; failures and revisions pass through untouched.
        val current = session.state.value
        if (previous != current.attachments) {
            // A different file set is a different send: the ambiguity guard re-arms.
            protectedDraftText = null
            protectedFiles = null
            protectedByHistory = false
        }
        mutableDraft.value =
            DraftFacts(
                current.text,
                current.saved,
                current.ready,
                current.failure,
                current.restoreRevision,
                editRevision = current.editRevision,
                attachments = current.attachments,
                savedAttachments = current.savedAttachments,
                heldBackAttachments =
                    if (current.heldBackWaitsForPlace) emptyList() else current.heldBackAttachments,
            )
        refreshDraftProtection()
        return result
    }

    // ---- Models: the server session is the only place a choice lives ----

    override suspend fun loadModels(): Outcome<Unit> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        // PZ4: a server that cannot switch a conversation's runtime (Paseo) still offers that
        // runtime's models; the list is only narrowed to it (Flutter `catalogForSession`). A new
        // conversation not yet bound to a runtime offers all of them.
        val runtime = boundRuntime(a.gateway)
        // A non-switching server without a catalog of its own still has nothing to offer; any other
        // failed read shows as the sheet's failure below (with its way to try again).
        // The model sheets' `loading`: true from here until this read ends, the early read included (a phone
        // agent's helper takes about ten seconds to list its models).
        val wasLoading = mutableModels.value.loading
        if (!wasLoading) mutableModels.value = mutableModels.value.copy(loading = true)
        val early =
            if (a.gateway.capabilities.value.sessionModelProviderSwitching) null
            else (a.graph as ChatGraphAccessors).chatOperations.catalog()
        if (currentAttached() !== a) return staleModels()
        if (early is Outcome.Failed && early.failure is Failure.Unavailable) {
            mutableModels.value = mutableModels.value.copy(loading = false)
            return Outcome.Failed(Failure.Unavailable(FeatureId("sessionModelProviderSwitching")))
        }
        val epoch = selectionEpoch
        if (mutableModels.value.selected == null) {
            recentModels.session(ref.profileId.raw, sid.raw)?.let { cached ->
                mutableModels.value =
                    mutableModels.value.copy(
                        selected =
                            ComposerModel(
                                cached.providerId,
                                cached.modelId,
                                ModelNames.fromId(cached.modelId),
                                supportsAttachments = false,
                            ),
                        variant = cached.variant,
                        displayOnly = true,
                    )
            }
        }
        mutableModels.value = mutableModels.value.copy(loading = true, failure = null)
        val operations = (a.graph as ChatGraphAccessors).chatOperations
        val catalog = early ?: operations.catalog()
        if (currentAttached() !== a) return staleModels()
        if (catalog is Outcome.Failed) {
            mutableModels.value =
                mutableModels.value.copy(loading = false, failure = catalog.failure)
            return catalog
        }
        val defaults = operations.chatDefaults()
        if (currentAttached() !== a) return staleModels()
        val readback = a.graph.session.reads.session(sid)
        if (currentAttached() !== a) return staleModels()
        val snapshot = (catalog as Outcome.Ok).value
        val enabledProviders = snapshot.providers.filter { it.enabled }.mapTo(HashSet()) { it.id }
        val providerNames = snapshot.providers.associate { it.id to it.name.ifBlank { it.id } }
        val choices = ArrayList<ComposerModel>()
        val seen = HashSet<Pair<String, String>>()
        for (m in snapshot.models) {
            if (m.providerId !in enabledProviders) continue
            if (runtime != null && m.providerId != runtime) continue
            if (!seen.add(m.providerId to m.id)) continue
            // Safe display metadata only; raw provider config never leaves the catalog.
            choices +=
                ComposerModel(
                    m.providerId,
                    m.id,
                    // An unnamed model (or one named only by its id) reads as words, as in Flutter `_choiceName`.
                    io.github.eslamasabry.oc.core.model.ModelDisplayName.of(m.id, m.name),
                    m.attachments,
                    variants = m.variants.filterNot { it.disabled }.map { it.id },
                    providerName = providerNames[m.providerId] ?: m.providerId,
                    enabled = m.enabled,
                    contextLimit = m.contextLimit,
                    outputLimit = m.outputLimit,
                    reasoning = m.reasoning,
                    tools = m.tools,
                    inputCost = m.cost?.inputPerMillion,
                    outputCost = m.cost?.outputPerMillion,
                    releasedAtMs = m.releasedAtMs,
                    status = m.status,
                    fast =
                        m.id.endsWith("-fast", true) ||
                            m.variants.any { v ->
                                !v.disabled &&
                                    (v.id.equals("fast", true) ||
                                        v.id.contains("turbo", true) ||
                                        (v.options["reasoningEffort"]
                                                as? kotlinx.serialization.json.JsonPrimitive)
                                            ?.content
                                            ?.equals("low", true) == true)
                            },
                    variantLabels =
                        m.variants
                            .filterNot { it.disabled }
                            .mapNotNull { v ->
                                (v.options["label"] as? kotlinx.serialization.json.JsonPrimitive)
                                    ?.takeIf { it.isString && it.content.isNotBlank() }
                                    ?.content
                                    ?.let { v.id to it }
                            }
                            .toMap(),
                    variantEfforts =
                        m.variants
                            .filterNot { it.disabled }
                            .mapNotNull { v ->
                                (v.options["reasoningEffort"]
                                        as? kotlinx.serialization.json.JsonPrimitive)
                                    ?.takeIf { it.isString }
                                    ?.content
                                    ?.let { v.id to it }
                            }
                            .toMap(),
                    defaultVariantId =
                        m.variants
                            .firstOrNull { variant ->
                                !variant.disabled &&
                                    (variant.options["isDefault"]
                                            as? kotlinx.serialization.json.JsonPrimitive)
                                        ?.let { !it.isString && it.content == "true" } == true
                            }
                            ?.id,
                )
        }
        recentModels.prune(
            ref.profileId.raw,
            choices.mapTo(HashSet()) { it.providerId to it.modelId },
        )
        if (currentAttached() !== a) return staleModels()
        catalogDefaults = (defaults as? Outcome.Ok)?.value
        val agents =
            snapshot.agents
                .filter {
                    a.gateway.capabilities.value.agentSelection &&
                        !it.hidden &&
                        it.mode != "subagent"
                }
                .map { ComposerAgent(it.id, it.description) }
        subagentNames = snapshot.agents.filter { !it.hidden && it.mode == "subagent" }.map { it.id }
        // E04-S01: the `@` strip offers the same sub-agents a send turns into agent parts (Flutter `_subagents`).
        val subagents =
            if (!a.gateway.capabilities.value.promptAgentMentions) emptyList()
            else
                snapshot.agents
                    .filter { !it.hidden && it.mode == "subagent" }
                    .map { ComposerAgent(it.id, it.description) }
                    .sortedBy { it.id }
        // What the session holds; an absent model means the server default. A failed read (of the
        // session, or of the default it falls back on) leaves the choice unknown, never guessed.
        val session = (readback as? Outcome.Ok)?.value?.selection
        val failure =
            (readback as? Outcome.Failed)?.failure
                ?: if (session?.model == null) (defaults as? Outcome.Failed)?.failure else null
        val effective = if (failure != null) null else session?.model ?: catalogDefaults?.model
        val resolved = effective?.let { ref ->
            choices.firstOrNull { it.providerId == ref.providerId && it.modelId == ref.modelId }
        }
        if (failure == null && selectionEpoch == epoch) {
            recentModels.rememberSession(
                ref.profileId.raw,
                sid.raw,
                effective?.let {
                    SavedSessionModel(it.providerId, it.modelId, session?.variant.orEmpty())
                },
            )
            if (currentAttached() !== a) return staleModels()
        }
        val previous = mutableModels.value
        // A choice verified while this load ran is newer than anything this load read.
        val newer = selectionEpoch != epoch
        val missing = if (failure == null && !newer && resolved == null) effective else null
        val fallback =
            if (missing != null && choices.isNotEmpty())
                ModelFallback.pick(
                    ModelKey(missing.providerId, missing.modelId),
                    ModelFallback.answered(transcript.value.rows),
                    choices,
                )
            else null
        val replaced =
            if (missing != null && fallback != null)
                ReplacedModel(ModelNames.fromId(missing.modelId), fallback.label)
            else null
        mutableModels.value =
            ComposerModels(
                choices,
                if (newer || failure != null) previous.selected else resolved ?: fallback,
                failure = failure,
                variant =
                    if (newer || failure != null) previous.variant else session?.variant.orEmpty(),
                agents = agents,
                subagents = subagents,
                agent = if (newer) previous.agent else session?.agent ?: catalogDefaults?.agent,
                usesDefault =
                    if (newer) previous.usesDefault
                    else fallback == null && session?.model == null && failure == null,
                serverDefault =
                    catalogDefaults?.model?.let { ref ->
                        choices.firstOrNull { it.providerId == ref.providerId && it.modelId == ref.modelId }
                    },
                recent = recentOf(choices),
                favorites = favoritesOf(choices),
                displayOnly = if (newer) previous.displayOnly else failure != null,
                replaced = if (newer) previous.replaced else replaced,
            )
        return if (failure != null) Outcome.Failed(failure) else Outcome.Ok(Unit)
    }

    private fun recentOf(choices: List<ComposerModel>): List<ComposerModel> =
        recentModels.of(ref.profileId.raw).mapNotNull { (provider, model) ->
            choices.firstOrNull { it.providerId == provider && it.modelId == model }
        }

    private fun favoritesOf(choices: List<ComposerModel>): List<ComposerModel> =
        recentModels.favorites(ref.profileId.raw).mapNotNull { (provider, model) ->
            choices.firstOrNull { it.providerId == provider && it.modelId == model }
        }

    override suspend fun toggleModelFavorite(choice: ComposerModel): Outcome<Unit> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        if (
            mutableModels.value.choices.none {
                it.providerId == choice.providerId && it.modelId == choice.modelId
            }
        )
            return Outcome.Failed(STALE)
        val result =
            recentModels.toggleFavorite(ref.profileId.raw, choice.providerId, choice.modelId)
        if (currentAttached() !== a) return Outcome.Failed(STALE)
        when (result) {
            is Outcome.Ok ->
                mutableModels.value =
                    mutableModels.value.copy(
                        favorites = favoritesOf(mutableModels.value.choices),
                        failure = null,
                    )
            is Outcome.Failed ->
                mutableModels.value = mutableModels.value.copy(failure = result.failure)
        }
        return result
    }

    /**
     * The runtime this conversation is bound to on a server that cannot switch it (Flutter
     * `catalogForSession`); null where models of every runtime may be chosen.
     */
    private fun boundRuntime(gateway: ServerGateway): String? =
        if (gateway.capabilities.value.sessionModelProviderSwitching) null
        else gateway.facet<io.github.eslamasabry.oc.core.domain.AgentFeaturesGateway>()?.providerIdForSession(sid)

    /** A graph swapped mid-load owns the next load; this one publishes nothing new. */
    private fun staleModels(): Outcome<Unit> {
        mutableModels.value = mutableModels.value.copy(loading = false)
        return Outcome.Failed(STALE)
    }

    /**
     * Codex composer #4 (B-STATE-118): another client changed this session's model or agent; the
     * chip follows the server, so the next send never re-applies a stale choice. A pick of our own
     * in flight wins (its read-back publishes the server's answer).
     */
    private fun adoptRemoteSelection(event: CoreEvent.SessionSelection) {
        val now = mutableModels.value
        val remoteModel = event.model
        val model = remoteModel?.let { m ->
            now.choices.firstOrNull { it.providerId == m.providerId && it.modelId == m.modelId }
        }
        val modelChanged =
            remoteModel != null &&
                (now.selected?.providerId != remoteModel.providerId ||
                    now.selected?.modelId != remoteModel.modelId ||
                    event.variant != now.variant)
        val agentChanged = event.agent != null && event.agent != now.agent
        if (event.model != null && model == null) {
            // A newer catalog choice cannot be guessed. Re-read the catalog and session once;
            // a model event never invents the still-unread agent half.
            selectionEpoch++
            registry.appScope.launch(registry.mainContext) { loadModels() }
            return
        }
        if (!modelChanged && !agentChanged) return
        selectionEpoch++
        mutableModels.value =
            now.copy(
                selected = if (modelChanged) model else now.selected,
                variant = if (modelChanged) event.variant else now.variant,
                usesDefault = if (modelChanged) false else now.usesDefault,
                agent = if (agentChanged) event.agent else now.agent,
                displayOnly = if (modelChanged) false else now.displayOnly,
                replaced = if (modelChanged) null else now.replaced,
            )
        if (modelChanged && remoteModel != null)
            registry.appScope.launch {
                recentModels.rememberSession(
                    ref.profileId.raw,
                    sid.raw,
                    SavedSessionModel(remoteModel.providerId, remoteModel.modelId),
                )
            }
    }

    override suspend fun selectModel(choice: ComposerModel?, variant: String): Outcome<Unit> {
        if (readOnlyNow()) return readOnlyFailure()
        val delivery = (currentAttached()?.graph as? ChatGraphAccessors)?.chatDelivery
        val before = mutableModels.value.selected to mutableModels.value.variant
        val result =
            if (delivery == null) applyModel(choice, variant)
            else delivery.withSelection(ref) { applyModel(choice, variant) }
        countSwitch(result, ProductFeature.ModelSwitch) { before != (mutableModels.value.selected to mutableModels.value.variant) }
        if (result is Outcome.Failed && result.failure != STALE)
            mutableModels.value = mutableModels.value.copy(failure = result.failure)
        return result
    }

    override suspend fun cycleModel(reverse: Boolean): Outcome<Unit> {
        if (readOnlyNow()) return readOnlyFailure()
        suspend fun cycle(): Outcome<Unit> {
            val current = mutableModels.value
            val ring =
                current.recent
                    .filter { candidate ->
                        current.choices.any {
                            it.providerId == candidate.providerId && it.modelId == candidate.modelId
                        }
                    }
                    .distinctBy { it.providerId to it.modelId }
            if (ring.isEmpty()) return Outcome.Ok(Unit)
            val index = ring.indexOfFirst {
                it.providerId == current.selected?.providerId &&
                    it.modelId == current.selected?.modelId
            }
            val next =
                if (index < 0) {
                    if (reverse) ring.lastIndex else 0
                } else (index + if (reverse) ring.size - 1 else 1) % ring.size
            return applyModel(ring[next], "", recordRecent = false)
        }
        val delivery = (currentAttached()?.graph as? ChatGraphAccessors)?.chatDelivery
        val before = mutableModels.value.selected
        val result = if (delivery == null) cycle() else delivery.withSelection(ref) { cycle() }
        countSwitch(result, ProductFeature.ModelSwitch) { before != mutableModels.value.selected }
        if (result is Outcome.Failed && result.failure != STALE)
            mutableModels.value = mutableModels.value.copy(failure = result.failure)
        return result
    }

    private suspend fun applyModel(
        choice: ComposerModel?,
        variant: String,
        recordRecent: Boolean = true,
    ): Outcome<Unit> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        // PZ4: without runtime switching only the conversation's own runtime's models are offered.
        val runtime = boundRuntime(a.gateway)
        if (runtime != null && choice != null && choice.providerId != runtime)
            return Outcome.Failed(Failure.Unavailable(FeatureId("sessionModelProviderSwitching")))
        if (a.gateway.events.status.value != StreamStatus.Connected)
            return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        val selection =
            a.gateway.facet<SessionSelectionGateway>()
                ?: return Outcome.Failed(
                    Failure.Unavailable(FeatureId("sessionModelProviderSwitching"))
                )
        val catalog = mutableModels.value.choices
        val target =
            when (choice) {
                // Null asks for the default; only a concrete catalog model may be set, there is no
                // reset route.
                null -> {
                    val default =
                        catalogDefaults?.model
                            ?: return Outcome.Failed(
                                Failure.Unavailable(FeatureId("sessionModelDefault"))
                            )
                    catalog.firstOrNull {
                        it.providerId == default.providerId && it.modelId == default.modelId
                    }
                        ?: return Outcome.Failed(
                            Failure.Unavailable(FeatureId("sessionModelDefault"))
                        )
                }
                else ->
                    catalog.firstOrNull {
                        it.providerId == choice.providerId && it.modelId == choice.modelId
                    } ?: return Outcome.Failed(Failure.Refused(RefusalReason.StaleScope))
            }
        if (!target.enabled) return Outcome.Failed(Failure.Refused(RefusalReason.StaleScope))
        // A thinking level the model does not offer is refused (B-STATE-112); "default" is none.
        val level = variant.trim().let { if (it == "default") "" else it }
        if (level.isNotEmpty() && level !in target.variants)
            return Outcome.Failed(Failure.Refused(RefusalReason.StaleScope))
        val targetRef = ModelRef(target.providerId, target.modelId)
        if (
            !mutableModels.value.displayOnly &&
                mutableModels.value.failure == null &&
                mutableModels.value.selected == target &&
                mutableModels.value.variant == level
        )
            return Outcome.Ok(Unit)
        return when (val set = selection.setSessionModel(sid, targetRef, level)) {
            is Outcome.Failed -> set
            is Outcome.Ok ->
                if (currentAttached() !== a) Outcome.Failed(STALE)
                else {
                    val confirmationEpoch = ++selectionEpoch
                    when (val back = a.graph.session.reads.session(sid, fresh = true)) {
                        is Outcome.Failed -> back
                        is Outcome.Ok -> {
                            val held = back.value.selection
                            if (currentAttached() !== a) Outcome.Failed(STALE)
                            else if (selectionEpoch != confirmationEpoch) Outcome.Ok(Unit)
                            else if (held?.model != targetRef || held.variant.trim() != level)
                                // Never acknowledged: the previous choice stays published.
                                Outcome.Failed(Failure.Refused(RefusalReason.DispatchUncertain))
                            else {
                                selectionEpoch++
                                val confirmedEpoch = selectionEpoch
                                recentModels.rememberSession(
                                    ref.profileId.raw,
                                    sid.raw,
                                    SavedSessionModel(target.providerId, target.modelId, level),
                                )
                                if (currentAttached() !== a) return Outcome.Failed(STALE)
                                if (selectionEpoch != confirmedEpoch) return Outcome.Ok(Unit)
                                if (recordRecent)
                                    recentModels.record(
                                        ref.profileId.raw,
                                        target.providerId,
                                        target.modelId,
                                    )
                                mutableModels.value =
                                    mutableModels.value.copy(
                                        selected = target,
                                        variant = level,
                                        failure = null,
                                        usesDefault = false,
                                        displayOnly = false,
                                        recent = recentOf(mutableModels.value.choices),
                                        replaced = null,
                                    )
                                Outcome.Ok(Unit)
                            }
                        }
                    }
                }
        }
    }

    override suspend fun selectAgent(agent: String): Outcome<Unit> {
        if (readOnlyNow()) return readOnlyFailure()
        val delivery = (currentAttached()?.graph as? ChatGraphAccessors)?.chatDelivery
        val before = mutableModels.value.agent
        val result =
            if (delivery == null) applyAgent(agent) else delivery.withSelection(ref) { applyAgent(agent) }
        countSwitch(result, ProductFeature.AgentSwitch) { before != mutableModels.value.agent }
        return result
    }

    /**
     * The person's own switch, counted once and only when it took effect: a refused or superseded attempt, a pick
     * of what was already chosen, and a model restored at start (which never comes through here) count nothing.
     */
    private inline fun countSwitch(result: Outcome<Unit>, feature: ProductFeature, changed: () -> Boolean) {
        if (result is Outcome.Ok && changed()) AppTelemetry.current.feature(feature)
    }

    private suspend fun applyAgent(agent: String): Outcome<Unit> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        if (a.gateway.events.status.value != StreamStatus.Connected)
            return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        if (
            mutableModels.value.agent == agent &&
                mutableModels.value.failure == null &&
                !mutableModels.value.displayOnly
        )
            return Outcome.Ok(Unit)
        val selection =
            a.gateway.facet<SessionSelectionGateway>()?.takeIf {
                a.gateway.capabilities.value.agentSelection
            } ?: return Outcome.Failed(Failure.Unavailable(FeatureId("agentSelection")))
        if (mutableModels.value.agents.none { it.id == agent })
            return Outcome.Failed(Failure.Refused(RefusalReason.StaleScope))
        val result =
            when (val set = selection.setSessionAgent(sid, agent)) {
                is Outcome.Failed -> set
                is Outcome.Ok -> {
                    val confirmationEpoch = ++selectionEpoch
                    when (val back = a.graph.session.reads.session(sid, fresh = true)) {
                        is Outcome.Failed -> back
                        is Outcome.Ok ->
                            if (currentAttached() !== a) Outcome.Failed(STALE)
                            else if (selectionEpoch != confirmationEpoch) Outcome.Ok(Unit)
                            else if (back.value.selection?.agent != agent)
                                Outcome.Failed(Failure.Refused(RefusalReason.DispatchUncertain))
                            else {
                                selectionEpoch++
                                mutableModels.value =
                                    mutableModels.value.copy(agent = agent, failure = null)
                                Outcome.Ok(Unit)
                            }
                    }
                }
            }
        if (result is Outcome.Failed && result.failure != STALE)
            mutableModels.value = mutableModels.value.copy(failure = result.failure)
        return result
    }

    // ---- Slash commands and @ files ----

    override suspend fun loadCommands(): Outcome<Unit> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        if (!a.gateway.capabilities.value.slashCommands)
            return Outcome.Failed(Failure.Unavailable(FeatureId("slashCommands")))
        return when (val listed = (a.graph as ChatGraphAccessors).chatOperations.commands()) {
            is Outcome.Failed -> listed
            is Outcome.Ok -> {
                if (currentAttached() !== a) return Outcome.Failed(STALE)
                mutableCommands.value =
                    listed.value.map { ComposerCommand(it.name, it.description) }
                Outcome.Ok(Unit)
            }
        }
    }

    override suspend fun findFiles(query: String): Outcome<List<String>> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        return when (val found = a.gateway.findFile(query)) {
            is Outcome.Failed -> found
            is Outcome.Ok ->
                if (currentAttached() !== a) Outcome.Failed(STALE) else Outcome.Ok(found.value)
        }
    }

    override suspend fun mentionFile(path: String): Outcome<Unit> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        // Flutter `_stagesMentionedFiles` (chat_mentions.dart): a server that takes pictures only
        // (Paseo) gets the `@path` words alone, and the agent reads the file in its own folder.
        // Staging it as a file part made every such send fail "Unavailable.promptAttachments".
        if (a.gateway.capabilities.value.promptImagesOnly) return Outcome.Ok(Unit)
        val directory =
            this.directory ?: return Outcome.Failed(Failure.Unavailable(FeatureId("fileBrowsing")))
        val file = Mentions.projectFile(directory, path)
        val current = mutableDraft.value.attachments
        if (current.any { it.mentionPath == path }) return Outcome.Ok(Unit)
        return replaceAttachments(current + file)
    }

    // ---- Sends (bubble first, never twice) ----

    override suspend fun send(text: String): Outcome<Unit> = send(text, draftFiles = true)

    override suspend fun sendAgain(text: String): Outcome<Unit> = send(text, draftFiles = false)

    override fun withdrawnPrompts(): Set<String> =
        try {
            withdrawnStore?.read(ref.profileId, ref.sessionId.raw).orEmpty().mapTo(HashSet()) { "prompt:$it" }
        } catch (_: io.github.eslamasabry.oc.core.data.kv.GateNotOpen) {
            emptySet() // before the migration gate opens: nothing is remembered yet
        }

    override suspend fun rememberWithdrawn(promptKey: String) {
        val id = promptKey.removePrefix("prompt:").takeIf { it.isNotEmpty() } ?: return
        withdrawnStore?.remember(ref.profileId, ref.sessionId.raw, id)
    }

    override fun midTurn(): io.github.eslamasabry.oc.core.model.MidTurnPrompt? =
        (currentAttached()?.graph as? ChatGraphAccessors)
            ?.chatGateway
            ?.facet<io.github.eslamasabry.oc.core.domain.MidTurnPromptGateway>()
            ?.midTurnPrompt(ref.sessionId)

    override fun runtimeId(): String? =
        (currentAttached()?.graph as? ChatGraphAccessors)
            ?.chatGateway
            ?.facet<io.github.eslamasabry.oc.core.domain.AgentFeaturesGateway>()
            ?.providerIdForSession(ref.sessionId)

    override suspend fun withdrawNote(text: String): Boolean {
        val services = currentAttached()?.graph as? ChatGraphAccessors ?: return false
        if (!services.chatGateway.capabilities.value.inbox) return false
        val inbox = services.chatDelivery.inbox
        val item =
            inbox.items.value[ref.sessionId].orEmpty().firstOrNull {
                io.github.eslamasabry.oc.engine.delivery.live.InboxProjection.promptText(it)?.trim() == text.trim()
            } ?: return false
        return inbox.cancel(ref.sessionId, item.id) is Outcome.Ok
    }

    override fun stoppedPrompt(turnId: String): StoppedPrompt? {
        val row =
            mutableTranscript.value.rows.firstOrNull { it is PromptRow && it.turnId == turnId } as? PromptRow
        val ledger = turnFeed.value.ledger
        val messages = ledger.turns.firstOrNull { it.turnId == turnId }?.messages.orEmpty()
        val user = messages.firstOrNull { it.info.role == Role.User }
        if (row == null && user == null) return null
        val text =
            row?.text
                ?: user?.parts.orEmpty()
                    .filter { it.type == PartType.Text && !it.synthetic }
                    .joinToString("\n") { it.text }
        val files =
            user?.parts.orEmpty()
                .filter { it.type == PartType.File }
                .map { PromptAttachment(it.mime.orEmpty(), it.filename.orEmpty(), it.url.orEmpty()) }
        val replies = messages.filter { it.info.role == Role.Assistant }
        val ranOn =
            (replies.lastOrNull { it.info.modelId != null } ?: user)?.info?.let { info ->
                val provider = info.providerId
                val model = info.modelId
                if (provider != null && model != null) ModelKey(provider, model) else null
            }
        val steps = replies.sumOf { m -> m.parts.count { it.type == PartType.Tool && it.tool?.ran == true } }
        val size =
            ledger.messages
                .lastOrNull { it.info.role == Role.Assistant && it.info.tokens.total > 0 }
                ?.info
                ?.tokens
                ?.total
        return StoppedPrompt(
            turnId = turnId,
            text = text,
            attachments = files,
            agent = user?.info?.agent?.takeIf { it.isNotBlank() },
            model = ranOn,
            toolSteps = steps,
            contextTokens = size,
        )
    }

    override suspend fun sendAgainWith(prompt: StoppedPrompt): Outcome<Unit> {
        val agent = prompt.agent
        if (agent != null && models.value.agent != null && models.value.agent != agent) {
            val picked = selectAgent(agent)
            if (picked is Outcome.Failed) return picked
        }
        return send(prompt.text, draftFiles = false, again = prompt.attachments)
    }

    private suspend fun send(
        text: String,
        draftFiles: Boolean,
        /** B-169: the files a stopped prompt carried, sent again instead of the draft's. */
        again: List<PromptAttachment> = emptyList(),
    ): Outcome<Unit> {
        if (readOnlyNow()) return readOnlyFailure()
        // Issue 147: never into a folder in the phone's storage the agent cannot reach now; the notice says why.
        phoneServer.phoneFolderRefusal(ref, directory)?.let { (failure, reach) ->
            mutablePhoneFolder.value = reach
            return Outcome.Failed(failure)
        }
        val id = nextLocalId++
        val offline = isOfflineForOutbox()
        val blockedLoad =
            if (offline) !OfflineOutbox.isOfflineSendAllowed(mutableLoad.value)
            else mutableLoad.value !is ChatLoad.Live
        if (blockedLoad) return Outcome.Failed(Failure.Busy(BusyKind.Starting))
        val draft = mutableDraft.value
        if (!draft.ready) return Outcome.Failed(Failure.Busy(BusyKind.Starting))
        if (draft.failure != null) return Outcome.Failed(draft.failure)
        if (draft.sendBlocked)
            return Outcome.Failed(Failure.Refused(RefusalReason.DispatchUncertain))
        // The session captures text and files as one revision; the dispatch carries that snapshot.
        val submissionOwner = draftSession
        val captured = if (draftFiles) submissionOwner?.captureSubmission() else null
        val submission = captured?.takeIf { it.text.trim() == text.trim() }
        if (captured != null && submission == null) submissionOwner?.releaseSubmission(captured)
        if (draftFiles && submission == null) {
            // SEND-STALE: the one clue such a refusal leaves for a report (fixed words).
            sendLog.w { "send refused as stale: the composer's words were not the draft's" }
            return Outcome.Failed(Failure.Refused(RefusalReason.StaleScope))
        }
        val files = if (!draftFiles) again else submission!!.attachments
        if (text.isBlank() && files.isEmpty()) {
            if (submission != null) submissionOwner?.releaseSubmission(submission)
            return Outcome.Failed(Failure.Refused(RefusalReason.DispatchUncertain))
        }
        submission?.let { draftSubmissions[id] = it }
        return try {
            sendCaptured(id, text, files, offline)
        } finally {
            if (submission != null) submissionOwner?.releaseSubmission(submission)
        }
    }

    private suspend fun sendCaptured(
        id: Long,
        text: String,
        files: List<PromptAttachment>,
        offline: Boolean,
    ): Outcome<Unit> {
        val selection =
            models.value.selected
                ?.takeUnless { models.value.displayOnly }
                ?.let {
                    ModelSelection(
                        ModelRef(it.providerId, it.modelId),
                        models.value.variant.takeIf { v -> v.isNotEmpty() },
                    )
                }
        phraseMoments[id] =
            io.github.eslamasabry.oc.engine.composer.phrases.PhraseMomentRules.derive(
                    turnFeed.value.ledger.messages,
                    mutableTranscript.value.run.busy,
                    clock.now().toEpochMilliseconds(),
                )
                .moment ?: io.github.eslamasabry.oc.engine.composer.phrases.PhraseMoment.Idle
        val snapshot = SentSnapshot(files.toImmutableList(), selection)
        if (offline) return holdInOfflineOutbox(id, text, snapshot)
        sentSnapshots[id] = snapshot
        val expected = currentAttached()
        baselines[id] = expected?.handle?.messageIds()?.mapTo(HashSet()) { "prompt:$it" }.orEmpty()
        mutablePending.update {
            (it + PendingSend(id, text, PendingState.Sending, files = files.map(::pendingFile))).toImmutableList()
        }
        // QA wave 4 N5: the words left the box again, so their not-sent bubble (and its Try again) goes now.
        retireFailedTwins(id)
        refreshDraftProtection()
        return dispatch(id, text, snapshot, expected).also(::clearReplacedModel)
    }

    private fun isOfflineForOutbox(): Boolean {
        val a = currentAttached()
        return a == null ||
            a.gateway.events.status.value != StreamStatus.Connected ||
            mutableLink.value != ChatLink.Live
    }

    private fun currentAttachedDelivery(): ConnectionDelivery? =
        (currentAttached()?.graph as? ChatGraphAccessors)?.chatDelivery

    /** B-500: the person's choice for this server; nothing is sent by itself once they turned it off. */
    private fun automaticSendingAllowed(): Boolean =
        offlineOutbox?.allowsAutomaticQueuedSends(ref.profileId) == true

    /** B-500: a server without the offline queue flushes no saved entry: the chat sends it itself, marked first. */
    private fun sendsItself(caps: ServerCapabilities?): Boolean =
        caps != null && caps != ServerCapabilities.Unknown && !caps.offlinePromptQueue

    private fun Failure?.isStaleScope(): Boolean = this is Failure.Refused && reason == RefusalReason.StaleScope

    private fun Failure?.isUndoWaiting(): Boolean =
        this is Failure.Refused && reason == RefusalReason.UndoUnresolved

    /**
     * B-500: what a held bubble shows now that its saved entry still waits. The connection while it is down (the one
     * thing "waiting for connection" means); with the connection up, the person's choice to send nothing
     * automatically, an undo that waits for them, or the refusal the server gave (kept, with Try again). Null when
     * nothing holds the entry but the flush about to run, or the server's abilities are not known yet: the bubble
     * keeps what it says.
     */
    private fun heldStateNow(gateway: ServerGateway, entry: QueuedPrompt?): PendingState? {
        val caps = gateway.capabilities.value
        return when {
            gateway.events.status.value != StreamStatus.Connected || mutableLink.value != ChatLink.Live ->
                PendingState.WaitingForConnection
            caps == ServerCapabilities.Unknown -> null
            !automaticSendingAllowed() -> PendingState.SavedAutomaticOff
            QueueErrors.failureOf(entry?.error) != null -> PendingState.Failed
            entry?.error == QueueErrors.SESSION_REVERT_PENDING -> PendingState.WaitingForUndo
            else -> null
        }
    }

    /**
     * B-500: what a bubble shows after the chat's own send of its saved entry certainly did not leave ([failure]
     * says why). A refusal the person can act on is a failure with its reason; anything transient keeps the message
     * held, saying what it waits for.
     */
    private fun heldStateAfter(failure: Failure?): PendingState =
        when {
            failure is Failure.Network || failure.isStaleScope() || isOfflineForOutbox() ->
                PendingState.WaitingForConnection
            !automaticSendingAllowed() -> PendingState.SavedAutomaticOff
            failure.isUndoWaiting() -> PendingState.WaitingForUndo
            else -> PendingState.Failed
        }

    /** B-500: every held bubble of a saved entry says what that entry waits for now. */
    private fun refreshHeldStates() {
        for (bubble in mutablePending.value) {
            if (bubble.state.held && bubble.localId !in flushingOutbox) {
                savedEntryOf(bubble.localId)?.let { relabelHeld(bubble.localId, it) }
            }
        }
    }

    private fun relabelHeld(localId: Long, entry: QueuedPrompt) {
        val bubble = mutablePending.value.firstOrNull { it.localId == localId }
        val a = currentAttached()
        if (bubble == null || !bubble.state.held || a == null) return
        val target = heldStateNow(a.gateway, entry)
        if (target != null && target != bubble.state) {
            setPending(localId) {
                it.copy(state = target, failure = if (target == PendingState.Failed) failureOf(entry) else null)
            }
        }
    }

    /** The saved entry a held or failed bubble still maps to, as the engine holds it now; null once it is gone. */
    private fun savedEntryOf(localId: Long): QueuedPrompt? {
        val entryId = outboxIds.entries.firstOrNull { it.value == localId }?.key ?: return null
        return currentAttachedDelivery()?.queue?.entries()?.firstOrNull { it.id == entryId }
    }

    private fun failureOf(entry: QueuedPrompt): Failure? = QueueErrors.failureOf(entry.error)

    private suspend fun holdInOfflineOutbox(
        localId: Long,
        text: String,
        snapshot: SentSnapshot,
    ): Outcome<Unit> {
        val promptAllowed =
            snapshot.files.isNotEmpty() || TypedKind.of(text.trim()) is TypedKind.Prompt
        val outbox = offlineOutbox
        if (!promptAllowed || outbox == null) {
            return failOfflineHold(localId, text, snapshot, OFFLINE)
        }
        val files = Mentions.resolveFileMentions(text, snapshot.files).toImmutableList()
        val mentions = Mentions.agentMentions(text, subagentNames).toImmutableList()
        val draft = OutboxDraft(ref, text, files, mentions, snapshot.model, models.value.agent)
        val queued = outbox.enqueue(draft, currentAttachedDelivery()?.queue)
        captureDetachedEviction(outbox)
        return when (queued) {
            is Outcome.Failed -> failOfflineHold(localId, text, snapshot, queued.failure)
            is Outcome.Ok -> {
                recordWaitingOutboxBubble(queued.value.id, localId, text, files, snapshot.model)
                Outcome.Ok(Unit)
            }
        }
    }

    private fun failOfflineHold(
        localId: Long,
        text: String,
        snapshot: SentSnapshot,
        failure: Failure,
    ): Outcome<Unit> {
        draftSubmissions.remove(localId)
        sentSnapshots[localId] = snapshot
        mutablePending.update {
            (it +
                    PendingSend(
                        localId,
                        text,
                        PendingState.Sending,
                        files = snapshot.files.map(::pendingFile),
                    ))
                .toImmutableList()
        }
        retireFailedTwins(localId)
        return fail(localId, failure)
    }

    private fun captureDetachedEviction(outbox: OfflineOutbox) {
        val evicted = outbox.takeDetachedEviction() ?: return
        val overLimit = evicted.overflowed + evicted.oversized
        if (evicted.expired + overLimit <= 0) return
        mutableOutboxEviction.update { prev ->
            OutboxEviction(
                tooOld = (prev?.tooOld ?: 0) + evicted.expired,
                overLimit = (prev?.overLimit ?: 0) + overLimit,
            )
        }
    }

    private suspend fun recordWaitingOutboxBubble(
        entryId: String,
        localId: Long,
        text: String,
        files: ImmutableList<PromptAttachment>,
        model: ModelSelection?,
    ) {
        outboxIds[entryId] = localId
        sentSnapshots[localId] = SentSnapshot(files, model)
        baselines[localId] =
            currentAttached()?.handle?.messageIds()?.mapTo(HashSet()) { "prompt:$it" }.orEmpty()
        mutablePending.update {
            (it +
                    PendingSend(
                        localId,
                        text,
                        PendingState.WaitingForConnection,
                        files = files.map(::pendingFile),
                    ))
                .toImmutableList()
        }
        retireFailedTwins(localId)
        acknowledgedDraft(localId)
        refreshDraftProtection()
    }

    override suspend fun cancelWaitingSend(localId: Long): Outcome<Unit> {
        val entryId = outboxIds.entries.firstOrNull { it.value == localId }?.key
        val outbox = offlineOutbox?.takeUnless { localId in flushingOutbox }
        if (entryId == null || outbox == null || !cancellingOutbox.add(entryId)) {
            return Outcome.Ok(Unit)
        }
        // B-500: only the entry that is still this conversation's goes; one moved elsewhere keeps its id and stays.
        val result =
            try {
                outbox.cancel(entryId, ref, currentAttachedDelivery()?.queue).also {
                    captureDetachedEviction(outbox)
                }
            } finally {
                cancellingOutbox -= entryId
            }
        return when (result) {
            is Outcome.Failed -> result
            is Outcome.Ok -> {
                if (result.value) {
                    outboxIds.remove(entryId)
                    dropOutboxBubbles(listOf(localId))
                }
                Outcome.Ok(Unit)
            }
        }
    }

    private fun restoreOfflineOutbox(delivery: ConnectionDelivery?) {
        val waiting =
            delivery?.queue?.entries()?.filter { it.ref == ref && !it.dispatched }
                ?: offlineOutbox?.readWaiting(ref).orEmpty()
        for (entry in waiting) adoptWaitingEntry(entry)
    }

    private fun adoptWaitingEntry(entry: QueuedPrompt) {
        val tracked = entry.id in outboxIds || entry.id in recoveryIds
        val blocked = entry.id in cancellingOutbox
        if (tracked || blocked) return
        val localId = nextLocalId++
        outboxIds[entry.id] = localId
        sentSnapshots[localId] =
            SentSnapshot(
                entry.attachments,
                entry.model?.let { ModelSelection(it, entry.variant) },
            )
        baselines[localId] =
            mutableTranscript.value.rows.filterIsInstance<PromptRow>().mapTo(HashSet()) { it.key }
        mutablePending.update {
            (it +
                    PendingSend(
                        localId,
                        entry.text,
                        PendingState.WaitingForConnection,
                        files = entry.attachments.map(::pendingFile),
                    ))
                .toImmutableList()
        }
    }

    /**
     * B-500: a saved entry with a marker, read before any connection is bound: it may have arrived, so it waits for
     * the person.
     */
    private fun adoptMarkedEntry(entry: QueuedPrompt) {
        if (entry.id in recoveryIds || entry.id in outboxIds) return
        val localId = nextLocalId++
        recoveryIds[entry.id] = localId
        manualUnconfirmed += entry.id
        sentSnapshots[localId] =
            SentSnapshot(
                entry.attachments,
                entry.model?.let { ModelSelection(it, entry.variant) },
            )
        mutablePending.update {
            (it +
                    PendingSend(
                        localId,
                        entry.text,
                        PendingState.Unconfirmed,
                        files = entry.attachments.map(::pendingFile),
                    ))
                .toImmutableList()
        }
    }

    /** B-500: a marked entry is the chat's to send again only on a server without the offline queue. */
    private fun adoptMarkedKind(entry: QueuedPrompt, caps: ServerCapabilities) {
        when {
            sendsItself(caps) -> manualUnconfirmed += entry.id
            caps != ServerCapabilities.Unknown -> manualUnconfirmed -= entry.id
        }
    }

    /**
     * B-500: the saved queue as this chat shows it. An entry is matched by its id and its conversation (a move keeps
     * the id); that it was sent is known only from its own time on the wire, never from another entry's flush.
     */
    private fun syncOfflineOutbox(queue: QueueState) {
        if (!queue.readable) return
        if (outboxIds.isEmpty() && manualUnconfirmed.isEmpty()) return
        val entriesById = queue.entries.associateBy { it.id }
        val dropped = ArrayList<Long>()
        var settledAny = false
        for ((entryId, localId) in outboxIds.toList()) {
            if (entryId in cancellingOutbox) continue
            when (syncTrackedEntry(entryId, localId, entriesById[entryId], queue)) {
                OutboxSyncOutcome.Dropped -> {
                    outboxIds.remove(entryId)
                    dropped += localId
                }
                OutboxSyncOutcome.Settled -> settledAny = true
                OutboxSyncOutcome.Unchanged -> Unit
            }
        }
        if (readoptSentAgain(queue)) flushSentAgain()
        if (dropped.isNotEmpty()) dropOutboxBubbles(dropped)
        if (settledAny) settleBubbles(mutableTranscript.value)
        refreshReviewFlags()
    }

    /**
     * One waiting entry as this chat shows it. B-500: an entry is matched by its id and its conversation (a move keeps
     * the id); one that belongs to another conversation now is no longer this chat's to show, send or cancel.
     */
    private fun syncTrackedEntry(
        entryId: String,
        localId: Long,
        entry: QueuedPrompt?,
        queue: QueueState,
    ): OutboxSyncOutcome =
        when {
            entry == null -> syncMissingOutboxEntry(entryId, localId, queue)
            entry.ref != ref -> OutboxSyncOutcome.Dropped
            else -> syncPresentOutboxEntry(entryId, localId, entry, queue)
        }

    /** The server without the offline queue flushes nothing: the chat sends what the page asked for again itself. */
    private fun flushSentAgain() {
        val a = currentAttached() ?: return
        if (sendsItself(a.gateway.capabilities.value)) flushManualOutbox(a.graph, a.gateway)
    }

    private enum class OutboxSyncOutcome {
        Unchanged,
        Dropped,
        Settled,
    }

    /**
     * B-500: the person's Send again on the waiting-sends page cleared the marker of an entry this chat sends itself:
     * the chat takes it back as waiting. True when one came back; the caller sends it now (the person asked for it).
     */
    private fun readoptSentAgain(queue: QueueState): Boolean {
        var again = false
        for (entry in queue.entries) {
            val localId = sentAgainBubble(entry) ?: continue
            recoveryIds.remove(entry.id)
            manualUnconfirmed -= entry.id
            outboxIds[entry.id] = localId
            setPending(localId) {
                it.copy(state = PendingState.WaitingForConnection, failure = null, serverRowKey = null)
            }
            again = true
        }
        return again
    }

    /** The bubble of a marked entry the waiting-sends page just cleared, when this chat sends the entry itself. */
    private fun sentAgainBubble(entry: QueuedPrompt): Long? =
        if (entry.id !in manualUnconfirmed || entry.dispatched || entry.id in cancellingOutbox) null
        else recoveryIds[entry.id]

    private fun refreshWaitingOutboxBaselines(s: TranscriptState) {
        if (outboxIds.isEmpty()) return
        val existing = HashSet<String>(userMessageKeys)
        for (row in s.rows) {
            if (row is PromptRow) existing += row.key
        }
        if (existing.isEmpty()) return
        for (bubble in mutablePending.value) {
            if (bubble.state.held && bubble.localId !in flushingOutbox) {
                baselines[bubble.localId] = baselines[bubble.localId].orEmpty() + existing
            }
        }
    }

    private fun syncMissingOutboxEntry(
        entryId: String,
        localId: Long,
        queue: QueueState,
    ): OutboxSyncOutcome {
        outboxIds.remove(entryId)
        // Only this entry's own proof says it was sent: its time on the wire, or the server taking it (another
        // entry's flush in the same update proves nothing about it, B-500), so an entry removed elsewhere goes.
        val wasFlushed =
            entryId in queue.sending ||
                entryId in queue.accepted ||
                flushingOutbox.remove(localId) ||
                localId in admitted
        return if (!wasFlushed) {
            OutboxSyncOutcome.Dropped
        } else {
            admitted += localId
            setPending(localId) { it.copy(state = PendingState.Sending) }
            OutboxSyncOutcome.Settled
        }
    }

    private fun syncPresentOutboxEntry(
        entryId: String,
        localId: Long,
        entry: QueuedPrompt,
        queue: QueueState,
    ): OutboxSyncOutcome {
        when {
            // The chat's own send of this entry keeps its bookkeeping: its attempt was recorded before anything left.
            localId in manualFlushEntries -> Unit
            entryId in queue.sending -> {
                flushingOutbox += localId
                setPending(localId) { it.copy(state = PendingState.Sending) }
            }
            // A marker no send of this chat is under way for: the process died mid-send, or the answer never came.
            entry.dispatched -> adoptMarkedBubble(entryId, localId)
            localId !in flushingOutbox -> relabelHeld(localId, entry)
        }
        return OutboxSyncOutcome.Unchanged
    }

    /** B-500: a saved entry that carries a marker while no send of this chat is under way: it may have arrived. */
    private fun adoptMarkedBubble(entryId: String, localId: Long) {
        outboxIds.remove(entryId)
        flushingOutbox -= localId
        recoveryIds[entryId] = localId
        if (sendsItself(currentAttached()?.gateway?.capabilities?.value)) manualUnconfirmed += entryId
        setPending(localId) { it.copy(state = PendingState.Unconfirmed, failure = null) }
    }

    private fun dropOutboxBubbles(localIds: List<Long>) {
        val dropSet = localIds.toHashSet()
        recoveryIds.entries.removeAll { it.value in dropSet && it.key in manualUnconfirmed }
        manualUnconfirmed.retainAll(recoveryIds.keys)
        mutablePending.update { list -> list.filterNot { it.localId in dropSet }.toImmutableList() }
        for (localId in dropSet) {
            flushingOutbox -= localId
            manualFlushEntries.remove(localId)
            sentSnapshots.remove(localId)
            baselines.remove(localId)
            canonical.remove(localId)
            admitted -= localId
            deliveryIds.remove(localId)
            draftSubmissions.remove(localId)
            phraseMoments.remove(localId)
        }
        refreshDraftProtection()
    }

    private fun triggerOutboxFlush(
        graph: ConnectionGraph,
        gateway: ServerGateway,
        delivery: ConnectionDelivery,
    ) {
        // First what each held bubble waits for now, then the flush itself (B-500).
        refreshHeldStates()
        if (gateway.events.status.value != StreamStatus.Connected) return
        val caps = gateway.capabilities.value
        if (caps == ServerCapabilities.Unknown) return
        if (caps.offlinePromptQueue) {
            delivery.sendWaiting()
        } else if (outboxIds.isNotEmpty() && automaticSendingAllowed()) {
            flushManualOutbox(graph, gateway)
        }
    }

    private fun flushManualOutbox(graph: ConnectionGraph, gateway: ServerGateway) {
        if (flushingManualOutbox || offlineOutbox == null) return
        if (gateway.events.status.value != StreamStatus.Connected) return
        flushingManualOutbox = true
        graph.scope.launch(registry.mainContext) {
            try {
                for ((entryId, localId) in outboxIds.toList()) {
                    val attachedNow = connectedAttached(graph, gateway) ?: return@launch
                    if (entryId !in cancellingOutbox) {
                        flushManualOutboxEntry(entryId, localId, attachedNow, Ask.Flush)
                    }
                }
            } finally {
                flushingManualOutbox = false
            }
        }
    }

    private fun connectedAttached(graph: ConnectionGraph, gateway: ServerGateway): Attached? =
        currentAttached()?.takeIf {
            it.graph === graph && gateway.events.status.value == StreamStatus.Connected
        }

    /** What asks the chat to send a saved entry itself (B-500). */
    private enum class Ask {
        /** The connection is back: every held entry goes, if the person lets sends happen by themselves. */
        Flush,

        /** The person's Send now or Try again on a message that certainly did not leave. */
        Explicit,

        /** The person's Send again on a message that may have arrived (its marker is replaced, never cleared). */
        Again,
    }

    /**
     * B-500: the chat's own send of one saved entry, for a server without the offline queue. The durable attempt
     * record comes first: the entry's words, files, choice, destination and id stay as saved and its marker is
     * written in the same store write, before anything can leave. What goes out is exactly that entry. A refused
     * record sends nothing; the outcome settles that one entry ([AttemptOutcome]), never another's.
     */
    private suspend fun flushManualOutboxEntry(
        entryId: String,
        localId: Long,
        attachedNow: Attached,
        ask: Ask,
    ) {
        val outbox = offlineOutbox
        val bubble = outbox?.let { bubbleFor(localId, ask) }
        if (outbox == null || bubble == null || bubble.localId in flushingOutbox) return
        val delivery = (attachedNow.graph as ChatGraphAccessors).chatDelivery
        val entry = recordedEntry(outbox, entryId, localId, again = ask == Ask.Again, delivery.queue) ?: return
        manualFlushEntries[localId] = entryId
        flushingOutbox += localId
        sentSnapshots[localId] =
            SentSnapshot(entry.attachments, entry.model?.let { ModelSelection(it, entry.variant) })
        baselines[localId] = attachedNow.handle.messageIds().mapTo(HashSet()) { "prompt:$it" }
        setPending(localId) {
            it.copy(state = PendingState.Sending, failure = null, serverRowKey = null)
        }
        val result = dispatch(localId, entry.text, sentSnapshots.getValue(localId), attachedNow)
        if (result is Outcome.Failed) {
            revertFailedManualFlush(localId, manualFlushEntries.remove(localId), result.failure)
        }
    }

    /**
     * The bubble [ask] is about: a held one, a refused one the person retries, or an unconfirmed one they send again.
     */
    private fun bubbleFor(localId: Long, ask: Ask): PendingSend? =
        mutablePending.value.firstOrNull {
            it.localId == localId &&
                when (ask) {
                    Ask.Flush -> it.state.held
                    Ask.Explicit -> it.state.held || it.state == PendingState.Failed
                    Ask.Again -> it.state == PendingState.Unconfirmed
                }
        }

    /**
     * B-500: the attempt record of [entryId], exactly what was saved and marked. Null when nothing may be sent: the
     * entry is gone, moved or on its way, or storage refused the record (then the bubble says why it still waits).
     */
    private suspend fun recordedEntry(
        outbox: OfflineOutbox,
        entryId: String,
        localId: Long,
        again: Boolean,
        queue: io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueue?,
    ): QueuedPrompt? =
        when (val marked = outbox.attempt(entryId, ref, again, queue)) {
            is Outcome.Failed -> {
                revertFailedManualFlush(localId, null, marked.failure)
                null
            }
            is Outcome.Ok -> marked.value
        }

    /**
     * B-500: the chat's own send of saved entry [entryId] (null when none was recorded) did not leave: the marker
     * goes and the entry waits again, recoverable; the bubble then says what it waits for.
     */
    private fun revertFailedManualFlush(localId: Long, entryId: String?, failure: Failure) {
        flushingOutbox -= localId
        if (entryId != null) settleAttempt(entryId, AttemptOutcome.NotSent, QueueErrors.of(failure))
        val state = heldStateAfter(failure)
        setPending(localId) { it.copy(state = state, failure = failure.takeIf { state == PendingState.Failed }) }
    }

    /** B-500: the server took exactly this saved entry: it leaves the queue. */
    private fun finishManualOutboxAccepted(localId: Long) {
        val entryId = manualFlushEntries.remove(localId) ?: return
        flushingOutbox -= localId
        outboxIds.remove(entryId)
        manualUnconfirmed -= entryId
        settleAttempt(entryId, AttemptOutcome.Accepted, null)
    }

    /**
     * B-500: the chat's own send of saved entry [entryId] may have arrived. Nothing is deleted: the entry keeps its
     * marker and the bubble turns unconfirmed with Send again, here or after a restart. [settle] is false when the
     * marker is already the truth on disk (the connection that sent it is gone).
     */
    private fun markManualOutboxUnconfirmed(localId: Long, error: String?, settle: Boolean = true) {
        val entryId =
            manualFlushEntries.remove(localId)
                ?: outboxIds.entries.firstOrNull { it.value == localId }?.key
                ?: return
        flushingOutbox -= localId
        outboxIds.remove(entryId)
        manualUnconfirmed += entryId
        recoveryIds[entryId] = localId
        if (settle) settleAttempt(entryId, AttemptOutcome.Unconfirmed, error)
    }

    private fun markVanishedSendUnconfirmed(localId: Long, error: String?) {
        if (mutablePending.value.none { it.localId == localId && it.state == PendingState.Sending }) {
            return
        }
        markManualOutboxUnconfirmed(localId, error)
        setPending(localId) {
            if (it.state == PendingState.Sending) it.copy(state = PendingState.Unconfirmed) else it
        }
    }

    /** The saved entry a bubble maps to: the one under way, the waiting one, or the marked one. */
    private fun outboxEntryOf(localId: Long): String? =
        manualFlushEntries[localId]
            ?: outboxIds.entries.firstOrNull { it.value == localId }?.key
            ?: recoveryIds.entries.firstOrNull { it.value == localId && it.key in manualUnconfirmed }?.key

    private fun retireSettledOutboxEntry(localId: Long, delivery: ConnectionDelivery?) {
        flushingOutbox -= localId
        val attempt = manualFlushEntries.remove(localId)
        val entryId = attempt ?: outboxIds.entries.firstOrNull { it.value == localId }?.key ?: return
        outboxIds.remove(entryId)
        if (attempt != null) {
            // The server's own row with these words is this entry's acknowledgement (B-500: one entry's proof).
            settleAttempt(attempt, AttemptOutcome.Accepted, null)
        } else if (entryId !in cancellingOutbox) {
            removeOutboxEntry(entryId, delivery?.queue)
        }
    }

    /** B-500: ends the attempt of [entryId] through the engine queue that holds it, hidden from the sync meanwhile. */
    private fun settleAttempt(entryId: String, outcome: AttemptOutcome, error: String?) {
        val outbox = offlineOutbox ?: return
        val queue = currentAttachedDelivery()?.queue
        cancellingOutbox += entryId
        registry.appScope.launch(registry.mainContext) {
            try {
                outbox.settle(entryId, outcome, error, queue)
            } finally {
                cancellingOutbox -= entryId
            }
        }
    }

    private fun removeOutboxEntry(
        entryId: String,
        queue: io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueue?,
    ) {
        val outbox = offlineOutbox ?: return
        registry.appScope.launch(registry.mainContext) {
            cancellingOutbox += entryId
            try {
                outbox.cancel(entryId, ref, queue)
                captureDetachedEviction(outbox)
            } finally {
                cancellingOutbox -= entryId
            }
        }
    }

    private fun applyPutBack(localId: Long, reason: Failure, retired: MutableList<Long>) {
        val entryId = manualFlushEntries.remove(localId)
        if (entryId != null) {
            revertFailedManualFlush(localId, entryId, reason)
            retired += localId
        } else {
            setPending(localId) { it.copy(state = PendingState.Failed, failure = reason) }
        }
    }

    /**
     * B-500: a send of a saved entry that was under way in another connection, or before the chat left and that
     * connection went, is on the wire no longer. Its marker stays: the entry waits for the person. A send still on
     * the wire in this very connection stays under way.
     */
    private fun reconcileManualAttempts(delivery: ConnectionDelivery) {
        for (localId in manualFlushEntries.keys.toList()) {
            if (delivery.queue?.sending(manualFlushEntries.getValue(localId)) == true) continue
            markManualOutboxUnconfirmed(localId, QueueErrors.UNCONFIRMED, settle = false)
            setPending(localId) {
                if (it.state == PendingState.Sending) it.copy(state = PendingState.Unconfirmed) else it
            }
        }
    }

    /**
     * B-500: a record on the waiting-sends page is one the server's own queue can resend. An entry the chat sends
     * itself has none there: its bubble offers Send again here.
     */
    private fun refreshReviewFlags() {
        val supportsReceipts =
            currentAttached()?.gateway?.capabilities?.value?.commandReceipts == true
        mutablePending.update { list ->
            list
                .map { pending ->
                    val reviewId = recoveryIds.entries.firstOrNull { it.value == pending.localId }?.key
                    val recorded =
                        pending.state == PendingState.Unconfirmed &&
                            reviewId != null &&
                            reviewId !in manualUnconfirmed
                    val canCheck = supportsReceipts && recorded
                    if (pending.canCheckReceipt == canCheck && pending.reviewable == recorded) pending
                    else pending.copy(canCheckReceipt = canCheck, reviewable = recorded)
                }
                .toImmutableList()
        }
    }

    private fun clearReplacedModel(outcome: Outcome<Unit>) {
        if (outcome is Outcome.Ok && mutableModels.value.replaced != null) {
            mutableModels.value = mutableModels.value.copy(replaced = null)
        }
    }

    override suspend fun sendRepeated(text: String, expectedRevision: Long): Outcome<Unit> {
        if (readOnlyNow()) return readOnlyFailure()
        phoneServer.phoneFolderRefusal(ref, directory)?.let { (failure, reach) ->
            mutablePhoneFolder.value = reach
            return Outcome.Failed(failure)
        }
        val session =
            draftSession ?: return Outcome.Failed(Failure.Unavailable(FeatureId("draftRepeat")))
        val captured = session.state.value
        if (
            !captured.ready ||
                !protectedByHistory ||
                !mutableDraft.value.repeatAllowed ||
                captured.editRevision != expectedRevision ||
                captured.text != text ||
                mutableDraft.value.failure != null ||
                mutablePending.value.any { it.state == PendingState.Unconfirmed }
        )
            return Outcome.Failed(Failure.Refused(RefusalReason.DispatchUncertain))
        protectedDraftText = null
        protectedFiles = null
        protectedByHistory = false
        refreshDraftProtection()
        return try {
            send(text.trim())
        } finally {
            // The confirmation admits one attempt, never an automatic retry or permanent bypass.
            if (
                session.state.value.editRevision == captured.editRevision &&
                    session.state.value.text == captured.text
            ) {
                protectedDraftText = captured.text
                protectedFiles = captured.attachments
                protectedByHistory = true
                refreshDraftProtection()
            }
        }
    }

    override suspend fun retrySend(localId: Long): Outcome<Unit> {
        if (readOnlyNow()) return readOnlyFailure()
        // Paseo fault 2: an unconfirmed send with nothing on the waiting-sends page (no dispatch
        // marker) has its Send again here, at the person's tap only; one with a record is resent
        // from that page, never twice from here.
        val bubble =
            mutablePending.value.firstOrNull {
                it.localId == localId &&
                    (it.state.held ||
                        it.state == PendingState.Failed ||
                        it.state == PendingState.Unconfirmed && !it.reviewable)
            } ?: return Outcome.Ok(Unit)
        // B-500: a bubble that still maps to a saved entry sends that entry, never a bare copy of its words.
        val saved = outboxEntryOf(localId)
        if (saved != null) return sendSavedEntry(saved, localId, bubble.state)
        val expected = currentAttached()
        baselines[localId] =
            expected?.handle?.messageIds()?.mapTo(HashSet()) { "prompt:$it" }.orEmpty()
        // A new attempt finds its own row again (a new client id, a new baseline): the old one no longer stands for it.
        setPending(localId) { it.copy(state = PendingState.Sending, failure = null, serverRowKey = null) }
        // Try again sends the same words, files and model; the live composer is irrelevant.
        val original = sentSnapshots[localId] ?: SentSnapshot(persistentListOf(), null)
        return dispatch(localId, bubble.text, original, expected)
    }

    /**
     * B-500: the person's ask on a bubble that maps to saved entry [entryId]: Send now on a held one, Try again on a
     * refused one, Send again on an unconfirmed one. On a server without the offline queue the chat sends the entry
     * itself (its record first); with one, the engine's queue sends it in a flush that starts now, whatever the
     * automatic choice is.
     */
    private suspend fun sendSavedEntry(entryId: String, localId: Long, state: PendingState): Outcome<Unit> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        return when {
            !sendsItself(a.gateway.capabilities.value) ->
                if (currentAttachedDelivery()?.queue?.retry(entryId) == true) Outcome.Ok(Unit)
                else Outcome.Failed(Failure.Refused(RefusalReason.DispatchUncertain))
            state == PendingState.Unconfirmed -> {
                flushManualOutboxEntry(entryId, localId, a, Ask.Again)
                Outcome.Ok(Unit)
            }
            else -> {
                flushManualOutboxEntry(entryId, localId, a, Ask.Explicit)
                Outcome.Ok(Unit)
            }
        }
    }

    /** Coalesces read-only checks; neither an event nor the timer can repeat a send. */
    private fun reconcilePendingReceipts() {
        val a = currentAttached() ?: return
        if (receiptRefreshJob?.isActive == true || recoveryIds.isEmpty()) return
        val ids =
            mutablePending.value
                .filter {
                    it.state == PendingState.Unconfirmed && it.canCheckReceipt
                }
                .map { it.localId }
        if (ids.isEmpty()) return
        receiptRefreshJob =
            a.graph.scope.launch(registry.mainContext) {
                for (id in ids) {
                    if (currentAttached() !== a) return@launch
                    checkReceipt(id)
                }
            }
    }

    override suspend fun checkReceipt(localId: Long): Outcome<Boolean> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        val bubble =
            mutablePending.value.firstOrNull {
                it.localId == localId && it.state == PendingState.Unconfirmed && it.canCheckReceipt
            } ?: return Outcome.Failed(STALE)
        val delivery = (a.graph as ChatGraphAccessors).chatDelivery
        val queue =
            delivery.queue
                ?: return Outcome.Failed(Failure.Unavailable(FeatureId("commandReceipts")))
        val reviewId =
            recoveryIds.entries.firstOrNull { it.value == localId }?.key
                ?: return Outcome.Failed(Failure.Unavailable(FeatureId("commandReceipts")))
        val entry = queue.entries().firstOrNull { it.id == reviewId }
        if (
            entry != null &&
                (entry.profileId != ref.profileId || entry.sessionId != sid || !entry.dispatched)
        )
            return Outcome.Failed(STALE)
        if (!a.gateway.capabilities.value.commandReceipts)
            return Outcome.Failed(Failure.Unavailable(FeatureId("commandReceipts")))
        if (!checkingReceipts.add(localId)) return Outcome.Failed(Failure.Busy())
        return try {
            // The queue validates the receipt's profile, session and location again on its serial
            // lane.
            // The first-send observer can have cleared the marker already. Only the original
            // scoped journal receipt may confirm that case; absence alone proves nothing.
            val confirmed = queue.checkReceipt(reviewId)
            if (currentAttached() !== a || mutablePending.value.none { it === bubble })
                return Outcome.Failed(STALE)
            if (confirmed) {
                mutablePending.update { list -> list.filterNot { it === bubble }.toImmutableList() }
                acknowledgedDraft(localId)
                recoveryIds.remove(reviewId)
                sentSnapshots.remove(localId)
                canonical.remove(localId)
                baselines.remove(localId)
                deliveryIds.remove(localId)?.let { delivery.engine?.reconciled(it) }
                readHistory(a.gateway, a.handle, P3Bridge(sid.raw))
            }
            Outcome.Ok(confirmed)
        } finally {
            checkingReceipts.remove(localId)
        }
    }

    /**
     * A restored marker whose words the server already holds as a user message of this conversation, written at or
     * after the moment the marker was (its dispatch time): the send did arrive. The receipt journal cannot say so when
     * the process died with the request in flight (an online send is journalled only after the fact), so without this
     * the person would see their delivered message and a "not confirmed yet" row for the same words, and a Send again
     * would send them twice. The marker goes and nothing is sent. A different clock on the server, or words not yet in
     * the transcript, leave the marker for the person's Review and Check again, as before.
     */
    private fun retireDeliveredMarkers(
        messages: List<io.github.eslamasabry.oc.core.model.transcript.MessageWithParts>,
        delivery: ConnectionDelivery,
    ) {
        if (recoveryIds.isEmpty()) return
        val queue = delivery.queue ?: return
        val users =
            messages.filter { it.info.role == Role.User }.map { m ->
                m.info.time?.createdMs to
                    m.parts.filter { it.type == PartType.Text && !it.synthetic }.joinToString("\n") { it.text }.trim()
            }
        val delivered =
            recoveryIds.filter { (reviewId, localId) ->
                localId !in checkingReceipts &&
                    mutablePending.value.any { it.localId == localId && it.state == PendingState.Unconfirmed } &&
                    queue.entries().firstOrNull { it.id == reviewId }?.let { entry ->
                        val sent = entry.dispatchedAt ?: return@let false
                        val words = entry.text.trim()
                        words.isNotEmpty() && users.any { (at, text) -> at != null && at >= sent && text == words }
                    } == true
            }
        if (delivered.isEmpty()) return
        val a = currentAttached() ?: return
        a.graph.scope.launch(registry.mainContext) {
            for ((reviewId, localId) in delivered) {
                if (!checkingReceipts.add(localId)) continue
                try {
                    if (queue.remove(reviewId) is Outcome.Failed) continue
                    mutablePending.update { list -> list.filterNot { it.localId == localId }.toImmutableList() }
                    acknowledgedDraft(localId)
                    recoveryIds.remove(reviewId)
                    sentSnapshots.remove(localId)
                    canonical.remove(localId)
                    baselines.remove(localId)
                    deliveryIds.remove(localId)
                } finally {
                    checkingReceipts.remove(localId)
                }
            }
        }
    }

    /**
     * N-48: a possibly-sent marker whose queue entry has left (the person's Send again went through, the entry was
     * discarded, or its arrival was confirmed) and whose words wait nowhere else in this conversation's queue is
     * settled: its bubble and note go, and history is read again so the delivered copy shows. While the entry or a
     * fresh copy of it still waits, the note stays.
     */
    private fun retireSettledMarkers(queue: QueueState) {
        if (!queue.readable) return
        val a = currentAttached() ?: return
        val waiting =
            queue.entries
                .filter { it.profileId == ref.profileId && it.sessionId == sid }
                .mapTo(HashSet()) { it.text.trim() }
        val settledMarkers =
            recoveryIds.filter { (reviewId, localId) ->
                localId !in checkingReceipts &&
                    queue.entries.none { it.id == reviewId } &&
                    mutablePending.value.any { bubble ->
                        bubble.localId == localId &&
                            bubble.state == PendingState.Unconfirmed &&
                            bubble.text.trim() !in waiting
                    }
            }
        if (settledMarkers.isEmpty()) return
        val gone = HashSet<Long>()
        for ((reviewId, localId) in settledMarkers) {
            val words = mutablePending.value.firstOrNull { it.localId == localId }?.text?.trim()
            recoveryIds.remove(reviewId)
            if (words != null && words in knownUserPrompts) acknowledgedDraft(localId)
            else draftSubmissions.remove(localId)
            sentSnapshots.remove(localId)
            canonical.remove(localId)
            baselines.remove(localId)
            admitted -= localId
            deliveryIds.remove(localId)?.let {
                (a.graph as ChatGraphAccessors).chatDelivery.engine?.reconciled(it)
            }
            gone += localId
        }
        mutablePending.update { list -> list.filterNot { it.localId in gone }.toImmutableList() }
        refreshDraftProtection()
        a.graph.scope.launch(registry.mainContext) {
            if (currentAttached() === a) readHistory(a.gateway, a.handle, P3Bridge(sid.raw))
        }
    }

    private val sendLog: io.github.eslamasabry.oc.core.common.Log
        get() = io.github.eslamasabry.oc.core.common.AppLog.tagged("chat-send")

    private suspend fun dispatch(
        localId: Long,
        text: String,
        sent: SentSnapshot,
        expected: Attached?,
    ): Outcome<Unit> {
        val a = currentAttached() ?: return fail(localId, Failure.Network(NetworkWhy.Offline))
        if (a !== expected) {
            sendLog.w { "send refused as stale: the conversation changed connection" }
            return fail(localId, Failure.Refused(RefusalReason.StaleScope))
        }
        val delivery = (a.graph as ChatGraphAccessors).chatDelivery
        // A file picked from the `@` list rides only while its `@path` is still in the words, with
        // its range (B-CHAT-087); other files pass through untouched.
        val files = Mentions.resolveFileMentions(text, sent.files).toImmutableList()
        val mentions = Mentions.agentMentions(text, subagentNames).toImmutableList()
        val result =
            delivery.send(
                ref,
                text,
                files,
                sent.model,
                mentions,
                insteadOfDraft = voiceProof?.localId == localId,
            )
        return when (result) {
            is Outcome.Failed -> fail(localId, result.failure)
            is Outcome.Ok -> {
                if (result.value.raw.startsWith("cmd-")) {
                    mutablePending.update { list ->
                        list.filterNot { it.localId == localId }.toImmutableList()
                    }
                    sentSnapshots.remove(localId)
                    // Codex composer #2: a command that ran is done; its words leave the box
                    // (Flutter clears them).
                    acknowledgedDraft(localId)
                    refreshDraftProtection()
                } else {
                    deliveryIds[localId] = result.value
                    watchDraftAcknowledgement(localId, result.value, delivery)
                }
                syncDelivery(delivery)
                Outcome.Ok(Unit)
            }
        }
    }

    private fun recordPhrase(localId: Long) {
        val store = phrases ?: return
        val moment = phraseMoments[localId] ?: return
        val text = mutablePending.value.firstOrNull { it.localId == localId }?.text ?: return
        if (!phraseRecorded.add(localId)) return
        val attachments = sentFiles(localId).isNotEmpty()
        registry.appScope.launch(registry.mainContext) {
            store.record(ref.profileId, text, moment, attachments)
        }
    }

    private fun SendOutcome.concerns(id: LocalSendId): Boolean =
        when (this) {
            is SendOutcome.Accepted -> localId == id
            is SendOutcome.PutBack -> localId == id
            is SendOutcome.Unconfirmed -> localId == id
            is SendOutcome.Queued -> entryId == id.raw
        }

    private fun syncDelivery(delivery: ConnectionDelivery) {
        val engine = delivery.engine ?: return
        if (!adoptedInitialDelivery) {
            adoptedInitialDelivery = true
            // Instant Start admits its first send before opening this world. Adopt that
            // existing engine bubble; the chat must show Sending while its composer is usable.
            for (send in engine.pending.value.filter { it.ref == ref }) {
                if (send.localId in deliveryIds.values) continue
                val localId = nextLocalId++
                deliveryIds[localId] = send.localId
                sentSnapshots[localId] = SentSnapshot(send.attachments, null)
                baselines[localId] = emptySet()
                mutablePending.update {
                    (it + PendingSend(localId, send.text, PendingState.Sending, files = send.attachments.map(::pendingFile))).toImmutableList()
                }
            }
            // A first message that failed before this chat was reading left only its put-back result (the
            // New-conversation page leaves it to the chat it opened): its failed bubble is built from that.
            for (outcome in engine.outcomes.value) {
                val lost = (outcome as? SendOutcome.PutBack)?.takeIf { it.ref == ref } ?: continue
                val id = lost.localId ?: continue
                if (id in deliveryIds.values || (ref to lost.id) in shownOutcomes) continue
                val localId = nextLocalId++
                deliveryIds[localId] = id
                sentSnapshots[localId] = SentSnapshot(lost.attachments, null)
                baselines[localId] = emptySet()
                mutablePending.update {
                    (it + PendingSend(localId, lost.text, PendingState.Sending, files = lost.attachments.map(::pendingFile))).toImmutableList()
                }
            }
        }
        val queuedLocalIds = ArrayList<Long>()
        // B-500: the chat's own send of a saved entry once its result was read: no later sync reads that result again.
        val consumed = ArrayList<Long>()
        for ((localId, id) in deliveryIds) {
            val bubble = engine.pending.value.firstOrNull { it.localId == id }
            if (voiceProof?.localId == localId && bubble != null) {
                voiceProof =
                    voiceProof?.copy(
                        messageId = bubble.dispatchedMessageId?.raw ?: voiceProof?.messageId,
                        accepted =
                            bubble.phase == SendPhase.Accepted || voiceProof?.accepted == true,
                    )
            }
            bubble?.reviewId?.let { review ->
                recoveryIds[review] = localId
                // Adopted first sends retain their original selection for a definite-failure
                // retry just as sends created by the composer do.
                val entry = delivery.queue?.entries()?.firstOrNull { it.id == review }
                if (entry != null && sentSnapshots[localId]?.model == null)
                    sentSnapshots[localId] =
                        SentSnapshot(
                            entry.attachments,
                            entry.model?.let { ModelSelection(it, entry.variant) },
                        )
            }
            bubble?.dispatchedMessageId?.let { canonical[localId] = "prompt:${it.raw}" }
            if (bubble?.phase == SendPhase.Accepted) {
                recordPhrase(localId)
                admitted += localId
                acknowledgedDraft(localId)
                finishManualOutboxAccepted(localId)
                delivered += localId
            }
            for (outcome in engine.outcomes.value.filter { it.ref == ref }) when (outcome) {
                is SendOutcome.Accepted ->
                    if (outcome.localId == id) {
                        recordPhrase(localId)
                        if (voiceProof?.localId == localId)
                            voiceProof = voiceProof?.copy(accepted = true)
                        acknowledgedDraft(localId)
                        finishManualOutboxAccepted(localId)
                        delivered += localId
                    }
                is SendOutcome.Unconfirmed ->
                    if (outcome.localId == id) {
                        if (voiceProof?.localId == localId)
                            voiceProof = voiceProof?.copy(uncertain = true)
                        outcome.reviewId?.let { recoveryIds[it] = localId }
                        shownOutcomes += ref to outcome.id
                        if (localId in manualFlushEntries) consumed += localId
                        markManualOutboxUnconfirmed(localId, outcome.reason?.let(QueueErrors::of))
                        setPending(localId) {
                            it.copy(state = PendingState.Unconfirmed, failure = outcome.reason)
                        }
                    }
                is SendOutcome.Queued ->
                    if (outcome.entryId == id.raw) {
                        // B-500: keep the waiting bubble visible in the chat until reconnect sends it.
                        acknowledgedDraft(localId)
                        outboxIds[outcome.entryId] = localId
                        setPending(localId) {
                            it.copy(state = PendingState.WaitingForConnection, failure = null)
                        }
                        queuedLocalIds += localId
                    }
                is SendOutcome.PutBack ->
                    if (outcome.localId == id) {
                        if (voiceProof?.localId == localId)
                            voiceProof = voiceProof?.copy(uncertain = true)
                        shownOutcomes += ref to outcome.id
                        if (localId in manualFlushEntries) consumed += localId
                        applyPutBack(localId, outcome.reason, queuedLocalIds)
                    }
                else -> Unit
            }
            // The send left the engine and its result is gone before this chat read it (another screen took it):
            // the chat cannot tell whether it arrived, so it says so with Send again, never Sending without end.
            if (bubble == null && engine.outcomes.value.none { it.ref == ref && it.concerns(id) }) {
                markVanishedSendUnconfirmed(localId, QueueErrors.UNCONFIRMED)
            }
        }
        for (localId in consumed) deliveryIds.remove(localId)
        if (queuedLocalIds.isNotEmpty()) {
            for (localId in queuedLocalIds) {
                deliveryIds.remove(localId)
            }
            refreshDraftProtection()
        }
        delivered.forEach(::retireFailedTwins)
        delivered.clear()
        refreshReviewFlags()
        settleBubbles(mutableTranscript.value)
        publishVoiceConversation()
    }

    /**
     * B11 (QA wave 1): the words of a failed bubble went out on a later tap (the person sent them
     * again), so the old bubble is no longer "not sent": its Try again would send them twice. Same
     * words and same files only.
     */
    private fun retireFailedTwins(localId: Long) {
        val sent = mutablePending.value.firstOrNull { it.localId == localId } ?: return
        val files = sentFiles(localId)
        val twins =
            mutablePending.value
                .filter {
                    it.localId != localId &&
                        it.state == PendingState.Failed &&
                        it.text.trim() == sent.text.trim() &&
                        sentFiles(it.localId) == files
                }
                .mapTo(HashSet()) { it.localId }
        if (twins.isEmpty()) return
        for (twin in twins) {
            retireSettledOutboxEntry(twin, currentAttachedDelivery())
            sentSnapshots.remove(twin)
            baselines.remove(twin)
            deliveryIds.remove(twin)
            draftSubmissions.remove(twin)
        }
        mutablePending.update { list -> list.filterNot { it.localId in twins }.toImmutableList() }
    }

    private fun fail(localId: Long, failure: Failure): Outcome<Unit> {
        setPending(localId) { it.copy(state = PendingState.Failed, failure = failure) }
        return Outcome.Failed(failure)
    }

    private fun setPending(localId: Long, change: (PendingSend) -> PendingSend) {
        mutablePending.update { list ->
            list.map { if (it.localId == localId) change(it) else it }.toImmutableList()
        }
        // A bubble turning unconfirmed can make the still-attached files a duplicate risk.
        refreshDraftProtection()
    }

    /** F2: the last settle decision logged for each bubble, so a streaming reply does not repeat the line. */
    private val settleNotes = HashMap<Long, String>()

    /**
     * F2 r2 (build 10114, line 5 of journey 2): the delivery engine's `reconciled`, called while a bubble settles, ran
     * the settle again in place (the world's delivery watch resumes at once on the phone's main dispatcher), on the
     * bubble already stripped of its client id but not yet removed, and that run published it without its row while the
     * row was shown: one frame drew the message twice. A settle never runs inside another one: a call made during a
     * run is done once the run has ended.
     */
    private fun settleBubbles(s: TranscriptState) {
        if (settling) {
            settleAgain = true
            return
        }
        settling = true
        try {
            settlePending(s)
            var again = 0
            while (settleAgain && again++ < MAX_SETTLE_AGAIN) {
                settleAgain = false
                settlePending(mutableTranscript.value)
            }
        } finally {
            settling = false
            settleAgain = false
        }
    }

    /** F2 r2: a settle is running ([settleBubbles] is not entered twice); [settleAgain]: it was asked for meanwhile. */
    private var settling = false
    private var settleAgain = false

    /**
     * Canonical ids win; the fallback is post-dispatch, admitted and one-to-one. Run only through [settleBubbles].
     *
     * F2 (build 10113, the first message drawn twice for a frame): a bubble that cannot settle yet (not admitted,
     * or its receipt still being looked up) but whose server row is already in the transcript is handed to that row
     * in the same run ([PendingSend.serverRowKey]); the screen then draws the row only. A known client id names the
     * row too.
     */
    private fun settlePending(s: TranscriptState) {
        val prompts = s.rows.filterIsInstance<PromptRow>()
        // A file-only user message has no prompt row (no words): it is matched by its server id.
        // A picture sent without words now has its own prompt row (blank text), so it is matched by its row key too.
        val wordless =
            userMessageKeys.filterTo(LinkedHashSet()) { key ->
                prompts.none { it.key == key && it.text.isNotBlank() }
            }
        // F2: bubbles that stay for now, with the server row that already shows them (one row per bubble).
        val shownAs = HashMap<Long, String>()
        for (bubble in mutablePending.value) {
            val id = canonical[bubble.localId]
            if (bubble.state == PendingState.Failed || bubble.state.held) continue
            val fileOnly = bubble.text.isBlank()
            val present =
                id != null && (prompts.any { it.key == id } || (fileOnly && id in wordless))
            val taken = shownAs.values
            val matchKey =
                if (fileOnly)
                    if (id != null) id.takeIf { it in wordless && it !in settled }
                    else
                        wordless.firstOrNull {
                            it !in settled && it !in taken && it !in baselines[bubble.localId].orEmpty()
                        }
                else
                    prompts
                        .firstOrNull { row ->
                            row.key !in settled &&
                                row.key !in taken &&
                                if (id != null) row.key == id
                                else
                                    row.key !in baselines[bubble.localId].orEmpty() &&
                                        row.text.trim() == bubble.text.trim()
                        }
                        ?.key
            val admittedNow = bubble.localId in admitted
            val receiptFirst =
                bubble.state == PendingState.Unconfirmed &&
                    bubble.canCheckReceipt &&
                    recoveryIds.any { (_, localId) -> localId == bubble.localId }
            val settles = matchKey != null && (admittedNow || present) && !receiptFirst
            // For the log only: a new row with these words, whatever its key (a client id the server did not keep).
            val wordsRow =
                if (id == null) matchKey != null
                else
                    !fileOnly &&
                        prompts.any {
                            it.key !in settled &&
                                it.key !in baselines[bubble.localId].orEmpty() &&
                                it.text.trim() == bubble.text.trim()
                        }
            noteSettle(bubble.localId, id != null, present, wordsRow, admittedNow, settles, matchKey != null)
            if (!admittedNow && !present) {
                // Not settled before the send's answer, but its server row is here: the row stands for it now.
                if (matchKey != null) shownAs[bubble.localId] = matchKey
                continue
            }
            if (matchKey == null) continue
            if (receiptFirst) {
                // Retire the durable marker along with this bubble. A transcript match alone
                // must not leave a second recovery bubble behind on the next open.
                shownAs[bubble.localId] = matchKey
                reconcilePendingReceipts()
                continue
            }
            settled += matchKey
            settleNotes.remove(bubble.localId)
            retireFailedTwins(bubble.localId)
            // F2 r2: the bubble leaves first, in the state that shows its row, before anything that can run code of
            // other parts in place (the delivery engine's reconciled below).
            mutablePending.update { list ->
                list.filterNot { it.localId == bubble.localId }.toImmutableList()
            }
            acknowledgedDraft(bubble.localId)
            admitted -= bubble.localId
            flushingOutbox -= bubble.localId
            canonical.remove(bubble.localId)
            baselines.remove(bubble.localId)
            sentSnapshots.remove(bubble.localId)
            val delivery = (currentAttached()?.graph as? ChatGraphAccessors)?.chatDelivery
            retireSettledOutboxEntry(bubble.localId, delivery)
            deliveryIds.remove(bubble.localId)?.let { delivery?.engine?.reconciled(it) }
        }
        // In the same run as the transcript: the row that is each bubble, so no frame draws the words twice. F2 r2: a
        // row once known stays the bubble's while the bubble lives (a new attempt clears it, retrySend).
        fun rowOf(bubble: PendingSend) = shownAs[bubble.localId] ?: canonical[bubble.localId] ?: bubble.serverRowKey
        val bubbles = mutablePending.value
        if (bubbles.any { it.serverRowKey != rowOf(it) })
            mutablePending.update { list ->
                list
                    .map {
                        val key = rowOf(it)
                        if (it.serverRowKey == key) it else it.copy(serverRowKey = key)
                    }
                    .toImmutableList()
            }
        settleNotes.keys.retainAll { id -> mutablePending.value.any { it.localId == id } }
    }

    /**
     * F2: one line per change of a bubble's settle decision. Yes/no facts and a count only, never the words or ids.
     */
    private fun noteSettle(
        localId: Long,
        idKnown: Boolean,
        byId: Boolean,
        byWords: Boolean,
        admittedNow: Boolean,
        settles: Boolean,
        handed: Boolean,
    ) {
        fun yn(b: Boolean) = if (b) "yes" else "no"
        val decision =
            when {
                settles -> "settled"
                handed -> "shown as the server's row"
                else -> "kept"
            }
        val note =
            "client id ${yn(idKnown)}, row by id ${yn(byId)}, row with its words ${yn(byWords)}, " +
                "admitted ${yn(admittedNow)} -> $decision"
        if (settleNotes[localId] == note) return
        settleNotes[localId] = note
        val waiting = mutablePending.value.size
        sendLog.i { "settle: $note (bubbles $waiting)" }
    }

    // ---- Commands ----

    override suspend fun stop(): Outcome<Unit> =
        when (val r = stopTurn()) {
            is Outcome.Ok -> Outcome.Ok(Unit)
            is Outcome.Failed -> r
        }

    override suspend fun stopTurn(): Outcome<Boolean> {
        if (readOnlyNow()) return readOnlyFailure()
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        val graph = a.graph as ChatGraphAccessors
        val requests = graph.chatRequests.engine
        val capturedRequests = requests.pending.value.filter { it.sessionId == sid }
        graph.chatDelivery.engine?.let {
            // The engine calls off waiting sends and records the person's Stop, then interrupts.
            val stopped = it.stopTurn(ref)
            // Codex chat-bugs 2: a tap inside the guard after a send asked nothing; Stop stays
            // usable.
            when (stopped) {
                is Outcome.Ok -> {
                    val asked = stopped.value == StopAnswer.Asked
                    if (asked) requests.discardStopped(capturedRequests)
                    return Outcome.Ok(asked)
                }
                // B10: a stale fence there asked the server nothing; the running turn is still owed
                // its interrupt.
                is Outcome.Failed ->
                    if (stopped.failure != STALE || currentAttached() !== a) return stopped
            }
        }
        return when (val r = a.gateway.stop(sid)) {
            is Outcome.Ok -> {
                requests.discardStopped(capturedRequests)
                Outcome.Ok(true)
            }
            is Outcome.Failed -> r
        }
    }

    override suspend fun reload(): Outcome<Unit> {
        if (opening) return Outcome.Ok(Unit)
        if (!autoOpening) {
            autoReopenJob?.cancel()
            autoReopenJob = null
        }
        mutableRetryAt.value = null
        // A person's Try again waits for a server that is not ready yet afresh.
        endWait()
        if (connectionOpener == null || registry.graphFor(ref) != null || appStartsServer) {
            bind(registry.graphFor(ref))
        } else {
            reopenComputer(connectionOpener)
        }
        return when (val l = mutableLoad.value) {
            is ChatLoad.Failed -> Outcome.Failed(l.failure)
            else -> Outcome.Ok(Unit)
        }
    }

    /**
     * Try again for a computer that went away: its connection is opened first and the page waits for it meanwhile
     * (the home's own path, so the server on the home stays the one the person chose).
     */
    private suspend fun reopenComputer(opener: ChatConnectionOpener) {
        opening = true
        mutableLoad.value = ChatLoad.Loading
        loadWaiting.value = true
        val opened =
            try {
                opener.open(ref.profileId)
            } finally {
                opening = false
                loadWaiting.value = false
                if (stopWatching == null && attached == null && mutableLoad.value is ChatLoad.Loading)
                    mutableLoad.value = ChatLoad.Failed(OFFLINE)
            }
        // The chat closed meanwhile: nothing of it is left to show.
        if (stopWatching == null) return
        val graph = registry.graphFor(ref)
        // The registry watch may have bound the new graph already; the same graph is never bound twice.
        if (graph == null || graph !== attached?.graph) bind(graph)
        if (opened is Outcome.Failed && graph == null) {
            mutableLoad.value = ChatLoad.Failed(opened.failure)
            if (isAutoReopenFailure(opened.failure)) {
                startAutoReopen(opened.failure)
            } else {
                if (!autoOpening) {
                    autoReopenJob?.cancel()
                    autoReopenJob = null
                }
                mutableRetryAt.value = null
            }
        }
    }

    private val canAutoReopen: Boolean
        get() {
            val blocked = stopWatching == null || opening || registry.graphFor(ref) != null
            return !blocked && !appStartsServer && !agentsUpdating()
        }

    /** Quietly retries opening a lost computer connection without flashing Loading or Connecting. */
    private fun startAutoReopen(failure: Failure, attempt: Int = 0) {
        val opener = connectionOpener ?: return
        if (autoReopenJob?.isActive == true || !isAutoReopenFailure(failure) || !canAutoReopen) return
        autoReopenJob =
            registry.appScope.launch(registry.mainContext) {
                val wait = AUTO_REOPEN_WAITS_MS.getOrElse(attempt) { AUTO_REOPEN_EVERY_MS }
                mutableRetryAt.value = clock.now().toEpochMilliseconds().plus(wait)
                delay(wait)
                mutableRetryAt.value = null
                opener.awaitChance(ref.profileId)
                val opened =
                    if (canAutoReopen) {
                        autoOpening = true
                        val result =
                            try {
                                opener.open(ref.profileId)
                            } finally {
                                autoOpening = false
                            }
                        result.takeIf { stopWatching != null }
                    } else null
                when (opened) {
                    null -> autoReopenJob = null
                    is Outcome.Ok -> {
                        val graph = registry.graphFor(ref)
                        if (graph == null || graph !== attached?.graph) bind(graph)
                        autoReopenJob = null
                    }
                    is Outcome.Failed -> {
                        autoReopenJob = null
                        if (isAutoReopenFailure(opened.failure)) startAutoReopen(opened.failure, attempt + 1)
                        else mutableLoad.value = ChatLoad.Failed(opened.failure)
                    }
                }
            }
    }

    override suspend fun isChildSession(id: String): Outcome<Boolean> {
        if (!Regex("^[A-Za-z0-9_-]+$").matches(id) || id == sid.raw) return Outcome.Ok(false)
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        return when (val read = a.gateway.session(SessionId(id))) {
            is Outcome.Failed -> read
            is Outcome.Ok ->
                Outcome.Ok(
                    currentAttached() === a && read.value.id.raw == id && read.value.parentId == sid
                )
        }
    }

    override suspend fun compact(): Outcome<Unit> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        if (!capabilities.value.sessionCompact || mutableTranscript.value.run.busy)
            return Outcome.Failed(Failure.Busy(BusyKind.Starting))
        val choice =
            models.value.selected
                ?: return Outcome.Failed(Failure.Unavailable(FeatureId("sessionCompact")))
        return (a.graph as ChatGraphAccessors)
            .chatOperations
            .compactSession(sid, ModelRef(choice.providerId, choice.modelId))
    }

    override suspend fun backgroundWorkSupport(): Outcome<io.github.eslamasabry.oc.core.model.BackgroundWorkSupport> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        return (a.graph as ChatGraphAccessors).chatOperations.backgroundWorkSupport()
    }

    override suspend fun backgroundWork(): Outcome<io.github.eslamasabry.oc.core.model.BackgroundWorkResult> {
        if (readOnlyNow()) return readOnlyFailure()
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        return (a.graph as ChatGraphAccessors).chatOperations.backgroundSession(sid)
    }

    override suspend fun runShell(command: String): Outcome<Unit> {
        if (readOnlyNow()) return readOnlyFailure()
        if (command.isBlank())
            return Outcome.Failed(Failure.Refused(RefusalReason.DispatchUncertain))
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        if (!capabilities.value.conversationShellOn)
            return Outcome.Failed(Failure.Unavailable(FeatureId("conversationShell")))
        val selection =
            models.value.selected
                ?.takeUnless { models.value.displayOnly }
                ?.let {
                    ModelSelection(
                        ModelRef(it.providerId, it.modelId),
                        models.value.variant.takeIf { v -> v.isNotEmpty() },
                    )
                }
        val agent = models.value.agent?.takeIf { it.isNotBlank() } ?: "build"
        return (a.graph as ChatGraphAccessors)
            .chatGateway
            .shell(sid, command.trim(), agent, selection)
    }

    private fun shells(): io.github.eslamasabry.oc.core.domain.ManagedShellGateway? =
        (currentAttached()?.graph as? ChatGraphAccessors)?.chatOperations

    override suspend fun runningShells() =
        shells()?.runningShells() ?: Outcome.Failed(Failure.Network(NetworkWhy.Offline))

    override suspend fun shellOutput(id: String, cursor: Long) =
        shells()?.managedShellOutput(id, cursor)
            ?: Outcome.Failed(Failure.Network(NetworkWhy.Offline))

    override suspend fun stopShell(id: String) =
        shells()?.stopManagedShell(id) ?: Outcome.Failed(Failure.Network(NetworkWhy.Offline))

    override suspend fun setShellTimeout(id: String, timeout: kotlin.time.Duration?) =
        shells()?.setManagedShellTimeout(id, timeout)
            ?: Outcome.Failed(Failure.Network(NetworkWhy.Offline))

    override suspend fun fork(from: MessageId): Outcome<SessionId> {
        if (readOnlyNow()) return readOnlyFailure()
        val graph =
            currentAttached()?.graph ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        return (graph as ChatGraphAccessors).chatOperations.forkSession(sid, from)
    }

    /**
     * Plan 09 §6.6: delete on the server, then read the conversation again from scratch (P3 has no
     * removeMessage).
     */
    override suspend fun deleteMessage(id: MessageId): Outcome<Unit> {
        if (readOnlyNow()) return readOnlyFailure()
        val graph =
            currentAttached()?.graph ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        val r = (graph as ChatGraphAccessors).chatOperations.deleteMessage(sid, id)
        if (r is Outcome.Ok && registry.graphFor(ref) === graph) bind(graph)
        return r
    }

    /** S28 story 3: the session's undone turns, as the line and `/redo` show them. */
    private fun adoptUndone(gateway: ServerGateway, session: Session) {
        if (currentAttached()?.gateway !== gateway) return
        mutableUndone.value =
            ChatUndone.of(
                gateway.capabilities.value.sessionRevert,
                gateway.facet<StagedRevertGateway>() != null,
                session,
            )
        // B-500: a message held for that undo says what it waits for now.
        refreshHeldStates()
    }

    override suspend fun putBack(): Outcome<Unit> {
        if (readOnlyNow()) return readOnlyFailure()
        val graph =
            currentAttached()?.graph ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        val r = (graph as ChatGraphAccessors).chatOperations.restoreSession(sid)
        if (r is Outcome.Ok && registry.graphFor(ref) === graph) {
            mutableUndone.value = ChatUndone.None
            bind(graph)
        }
        return r
    }

    override suspend fun revertFrom(from: MessageId): Outcome<Unit> {
        if (readOnlyNow()) return readOnlyFailure()
        val graph =
            currentAttached()?.graph ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        val r = (graph as ChatGraphAccessors).chatOperations.revertSession(sid, from)
        if (r is Outcome.Ok && registry.graphFor(ref) === graph) bind(graph)
        return r
    }

    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    override suspend fun readPicture(path: String): Outcome<ByteArray> {
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        val read = filesOf(a).fileContent(path)
        if (currentAttached() !== a) return Outcome.Failed(STALE)
        val file = (read as? Outcome.Ok)?.value ?: return read as Outcome.Failed
        if (file.encoding?.lowercase() != "base64" || file.content.length > MAX_PICTURE_BASE64) {
            return Outcome.Failed(Failure.Unavailable(FeatureId("fileBrowsing")))
        }
        return try {
            Outcome.Ok(
                kotlin.io.encoding.Base64.Default.decode(
                    file.content.filterNot { it.isWhitespace() }
                )
            )
        } catch (_: IllegalArgumentException) {
            Outcome.Failed(Failure.Unexpected())
        }
    }

    /**
     * The names of the files (not folders) at the project's root. One request serves every name asked meanwhile,
     * so a reply naming several files never makes one request per name.
     */
    private suspend fun rootFileNames(a: Attached): Outcome<Set<String>> {
        rootListing?.let { return it.await() }
        val mine = CompletableDeferred<Outcome<Set<String>>>()
        rootListing = mine
        val listed = filesOf(a).listFiles("")
        val result: Outcome<Set<String>> =
            when (listed) {
                is Outcome.Ok -> Outcome.Ok(listed.value.filter { !it.isDir }.map { it.name }.toSet())
                is Outcome.Failed -> listed
            }
        // The one line a look at the build needs: how many files the root listing held and whether it answered.
        chipLog.i { "chips: root listing n=${(result as? Outcome.Ok)?.value?.size ?: -1}" }
        // A failed or stale read is not kept: the next ask reads again.
        if ((result is Outcome.Failed || currentAttached() !== a) && rootListing === mine) rootListing = null
        mine.complete(result)
        return result
    }

    private val chipLog: io.github.eslamasabry.oc.core.common.Log
        get() = io.github.eslamasabry.oc.core.common.AppLog.tagged("chips")

    /**
     * The files of THIS conversation's own folder, as the file pages read them. The gateway's shared location is the
     * server's, which is not the conversation's folder when the server hosts several projects; asking it listed the
     * wrong folder, so a name the reply's own file card opens was never confirmed.
     */
    private fun filesOf(a: Attached): io.github.eslamasabry.oc.core.domain.FileGateway {
        val folder = ownDirectory?.takeIf { it.isNotBlank() }
        val located = a.gateway as? io.github.eslamasabry.oc.core.domain.LocatedFileGateway
        if (folder == null || located == null) return a.gateway
        return located.filesAt(io.github.eslamasabry.oc.core.model.ServerLocation(folder, ownWorkspace))
    }

    override suspend fun fileExists(path: String): Outcome<Boolean> {
        val slash = path.lastIndexOf('/')
        if (slash < 0) return rootFileExists(path)
        val name = path.substring(slash + 1)
        if (name.isEmpty()) return Outcome.Ok(false)
        val dir = if (slash == 0) "/" else path.substring(0, slash)
        val a = currentAttached() ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
        if (!a.gateway.capabilities.value.fileBrowsing) return Outcome.Ok(false)
        val listed = filesOf(a).listFiles(dir)
        if (currentAttached() !== a) return Outcome.Failed(STALE)
        val nodes = (listed as? Outcome.Ok)?.value ?: return listed as Outcome.Failed
        return Outcome.Ok(nodes.any { !it.isDir && it.name == name })
    }

    /** A name with no slash is a file only if it is exactly a file at the project's root. */
    private suspend fun rootFileExists(name: String): Outcome<Boolean> {
        val a = currentAttached()
        return when {
            name.isEmpty() -> Outcome.Ok(false)
            a == null -> Outcome.Failed(Failure.Network(NetworkWhy.Offline))
            !a.gateway.capabilities.value.fileBrowsing -> Outcome.Ok(false)
            else -> rootFileIn(a, name)
        }
    }

    private suspend fun rootFileIn(a: Attached, name: String): Outcome<Boolean> =
        when (val names = rootFileNames(a)) {
            is Outcome.Failed -> names
            is Outcome.Ok -> {
                val found = name in names.value
                chipLog.i { "chips: root name matched=$found" }
                if (currentAttached() === a) Outcome.Ok(found) else Outcome.Failed(STALE)
            }
        }

    private var acknowledgingRead = false

    override fun markRead() = markReadIfVisible { true }

    override fun markReadIfVisible(stillVisible: () -> Boolean) {
        val a = currentAttached() ?: return
        val displayed = mutableTranscript.value
        val displayedRun = turnFeed.value.runStartedAtMs
        fun visible(): Boolean =
            currentAttached() === a &&
                mutableLoad.value == ChatLoad.Live &&
                !mutableTranscript.value.run.busy &&
                mutableTranscript.value === displayed &&
                turnFeed.value.runStartedAtMs == displayedRun &&
                stillVisible() &&
                (readSharing?.visible(ref) ?: true)
        if (acknowledgingRead || !visible()) return
        acknowledgingRead = true
        a.graph.scope.launch(registry.mainContext) {
            try {
                if (!visible()) return@launch
                val session =
                    (a.graph.session.reads.session(sid) as? Outcome.Ok)?.value ?: return@launch
                if (currentAttached() !== a || !visible()) return@launch
                val shared = readSharing?.shared(ref) == true
                if (!visible()) return@launch
                val owner = a.graph.session.readState
                owner.observe(session, shared)
                val idle = session.time?.idleMs
                idle?.let { owner.markRead(sid, it) }
                readRecorder?.viewed(a.graph, session, ::visible)
                if (idle != null && idle > 0) readSharing?.publish(ref, a.gateway, idle, ::visible)
            } finally {
                acknowledgingRead = false
            }
        }
    }

    /** The stream's own schedule (a real timer, kept while that try is in flight). */
    private fun retryAtOf(s: StreamStatus): Long? =
        when (s) {
            is StreamStatus.Reconnecting -> s.nextAttemptAtMs
            is StreamStatus.Disconnected -> s.nextAttemptAtMs
            else -> null
        }

    private fun linkOf(s: StreamStatus): ChatLink =
        when (s) {
            StreamStatus.Connected -> ChatLink.Live
            StreamStatus.Connecting,
            is StreamStatus.Reconnecting,
            StreamStatus.Suspended -> ChatLink.Connecting
            is StreamStatus.Disconnected,
            StreamStatus.WaitingForNetwork,
            is StreamStatus.Stopped -> ChatLink.Offline
        }

    private companion object {
        const val HISTORY_PAGE = 100
        val STALE = Failure.Refused(RefusalReason.StaleScope)
        val OFFLINE = Failure.Network(NetworkWhy.Offline)

        /** How often a conversation waiting for its server reads again. */
        const val NOT_READY_RETRY_MS = 2_000L

        /**
         * How long a conversation waits for a server that is not ready while nothing says it is starting or updating
         * (the home's start window is 90 s too); then the failure page.
         */
        const val NOT_READY_LIMIT_MS = 90_000L

        /** How long a failure page of a server the app starts waits for a read already on its way: over the swap. */
        const val FAILED_SETTLE_MS = 300L

        /** F2 r2: settles asked for during a settle, run after it; a bound, never reached in practice. */
        const val MAX_SETTLE_AGAIN = 4

        /** F23: how long a page kept mid-reply waits for the live read before it is drawn anyway. */
        const val KEPT_MID_REPLY_WAIT_MS = 1_200L

        /** Backoff delays for the quiet computer reconnect loop. */
        val AUTO_REOPEN_WAITS_MS = longArrayOf(2_000, 4_000, 8_000)

        /** Steady-state interval after [AUTO_REOPEN_WAITS_MS] is spent. */
        const val AUTO_REOPEN_EVERY_MS = 10_000L
    }
}

private fun isAutoReopenFailure(failure: Failure): Boolean =
    failure is Failure.Network || failure is Failure.TimedOut || failure is Failure.ComputerDidNotAnswer

/**
 * 20 MB of picture as base64 (Flutter's attachment cap); a bigger file is not opened in the chat.
 */
private const val MAX_PICTURE_BASE64: Int = 28_000_000

/**
 * Where a conversation's request cards say their targets are: its folder as the connection names it, and the project's
 * name (the folder's last part, as the header's sub-line says it). A connection that names no folder gives none.
 */
internal fun requestPlace(location: io.github.eslamasabry.oc.core.model.ServerLocation): RequestPlace {
    val directory = location.directory?.takeIf { it.isNotBlank() }
    return RequestPlace(
        project = io.github.eslamasabry.oc.feature.chat.header.presentation.HeaderRules.projectName(directory),
        directory = directory,
    )
}
