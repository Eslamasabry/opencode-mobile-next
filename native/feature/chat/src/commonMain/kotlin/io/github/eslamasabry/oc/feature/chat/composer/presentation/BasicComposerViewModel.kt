package io.github.eslamasabry.oc.feature.chat.composer.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.MediaProblem
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.platform.PromptFilePicker
import io.github.eslamasabry.oc.core.model.PromptAttachment
import io.github.eslamasabry.oc.engine.analytics.health.AppTelemetry
import io.github.eslamasabry.oc.engine.analytics.product.ProductFeature
import io.github.eslamasabry.oc.engine.composer.input.AgentSuggestions
import io.github.eslamasabry.oc.engine.composer.input.MentionAgent
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.composer.history.ComposerHistory
import io.github.eslamasabry.oc.feature.chat.composer.history.ComposerHistoryRules
import io.github.eslamasabry.oc.feature.chat.composer.history.ComposerHistoryUi
import io.github.eslamasabry.oc.feature.chat.world.ChatWorld
import io.github.eslamasabry.oc.feature.chat.world.ChatWorlds
import io.github.eslamasabry.oc.feature.chat.world.ComposerCommand
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.feature.chat.world.DraftFacts
import io.github.eslamasabry.oc.feature.chat.world.PendingState
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteConsent
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteProblem
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteStatus
import io.github.eslamasabry.oc.feature.chat.world.TurnFeed
import io.github.eslamasabry.oc.feature.chat.world.TurnFeedSource
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * What the basic composer shows (plan 09 §6.3 slice 2: field, Send, Stop; the model choice and file
 * attachments of the full-composer slice ride along).
 */
public data class BasicComposerUi(
    /** There is a conversation to send to (slice 2 has no new-conversation composer here). */
    val available: Boolean,
    /** A dispatch is in flight: Send waits, so one tap is one send. */
    val sending: Boolean,
    /** A reply runs and this server steers: a send joins the running turn (plan 09 §4.3). */
    val steers: Boolean,
    val draft: DraftFacts = DraftFacts(),
    val targetKey: String = "",
    val canRepeat: Boolean = false,
    /** Safe catalog projection only; no raw provider config reaches the screen. */
    val models: ComposerModels = ComposerModels(),
    /** A file pick or its commit is running: Send waits. */
    val pickingFile: Boolean = false,
    /** The last file failure in plain words territory; never raw copy. */
    val attachmentFailure: Failure? = null,
    /** This platform contributed a file picker. */
    val filesAvailable: Boolean = false,
    /** Server slash commands matching a `/word` field (B-NAV-049). */
    val commandMatches: List<ComposerCommand> = emptyList(),
    /** Project files matching the `@word` being typed (B-CHAT-087); they fill the strip after the agents. */
    val fileMatches: List<String> = emptyList(),
    /** E04-S01: sub-agents matching the `@word` being typed, shown before the files (Flutter order). */
    val agentMatches: List<io.github.eslamasabry.oc.feature.chat.world.ComposerAgent> = emptyList(),
    /** The extra ways to attach this platform offers besides the document picker. */
    val attachKinds: Set<AttachKind> = emptySet(),
    val readOnly: io.github.eslamasabry.oc.feature.chat.world.ReadOnlyChat? = null,
    val phrases: List<String> = emptyList(),
    /** E20-S20: the server takes files with a prompt (Flutter `promptAttachmentsSupported`); off = no tray. */
    val attachmentsSupported: Boolean = true,
    /** E20-S20: the server takes pictures only (Flutter `promptImagesOnly`): the tray has no File. */
    val imagesOnly: Boolean = false,
    /**
     * C6: a reply runs on an agent that stops and starts again from a new message (Flutter `MidTurnPrompt.restartsTurn`):
     * Send reads "Stop and send".
     */
    val restarts: Boolean = false,
    /**
     * SHORTEN-06: deliberate Send on supported typed `/compact` entering confirmation dismisses
     * slash suggestions until the user edits. Last, so positional constructor calls keep order.
     */
    val compactSuggestionsDismissed: Boolean = false,
) {
    override fun toString(): String =
        "BasicComposerUi(available=$available, sending=$sending, steers=$steers, draft=$draft, " +
            "pickingFile=$pickingFile, modelSelected=${models.selected != null}, " +
            "attachmentFailure=${attachmentFailure != null}, filesAvailable=$filesAvailable)"
}

public interface BasicComposerActions {
    /** Every change of the field (ADR §9.2); the chat's Back guard reads it. */
    public fun draftChanged(text: String)

    /** True = accepted: the bubble shows at once and the field clears. False = nothing was sent. */
    public suspend fun send(text: String): Boolean

    /**
     * Submits [text] from the composer's Send path, distinguishing normal dispatch from a supported
     * plain `/compact` that must open the chat's existing confirmation first.
     */
    public suspend fun submit(text: String): ComposerSendOutcome =
        if (send(text)) ComposerSendOutcome.Sent else ComposerSendOutcome.Refused

    public fun retrySave() {}

    public fun openParent() {}

    /**
     * Issue 147: an old phone agent conversation continues in a new conversation with the same agent and folder, which
     * starts with a short handoff of what was done ([words] are the words around it, resolved by the UI).
     */
    public fun continueInNewConversation(words: io.github.eslamasabry.oc.feature.chat.presentation.ContinueBrief.Words) {}

    public fun hidePhrase(text: String) {}

    public suspend fun sendAgain(text: String, expectedRevision: Long): Boolean = false

    /** Loads the conversation's model choices again (first load, retry). */
    public fun loadModels() {}

    /** True = the world verified the new choice and published it. */
    public suspend fun selectModel(choice: ComposerModel?, variant: String = ""): Boolean = false

    public suspend fun cycleModel(reverse: Boolean = false): Boolean = false

    public suspend fun toggleModelFavorite(choice: ComposerModel) {}

    /** True = the world verified the conversation now runs as [agent]. */
    public suspend fun selectAgent(agent: String): Boolean = false

    /**
     * ROUTE-07: the picker's action after the person said yes to one OpenRouter route ([consent], built from
     * [ComposerModels.selectionRevision] and a model with [ComposerModels.canRegisterOpenRouterRoute]). Refused while
     * anything else of the composer runs; Send waits while it runs. The answer is also published as
     * [ComposerModels.routeStatus].
     */
    public suspend fun registerOpenRouterRoute(consent: PhoneRouteConsent): PhoneRouteStatus =
        PhoneRouteStatus.Failed(PhoneRouteProblem.Unavailable)

    /** Opens the platform picker; a cancelled pick changes nothing. */
    public fun attachFile() {}

    /** Removes one attached file by its current index. */
    public fun removeAttachment(index: Int) {}

    /** Appends embedded kept-prompt files through the current draft owner; never sends. */
    public suspend fun restoreAttachments(files: List<PromptAttachment>, stillCurrent: () -> Boolean = { true }): Boolean = false

    public fun dismissAttachmentFailure() {}

    /** SHORTEN-06: dismisses inline `/compact` suggestions on deliberate Send entering confirmation. */
    public fun dismissCompactSuggestions() {}

    /** Stages the project file picked from the `@` list (the field inserts its `@path`). */
    public fun mentionFile(path: String) {}

    /** S28 story 12: the "File from the project" sheet's search (the conversation's project files). */
    public suspend fun searchProjectFiles(query: String): Outcome<List<String>> =
        Outcome.Failed(io.github.eslamasabry.oc.core.common.Failure.Unavailable(io.github.eslamasabry.oc.core.common.FeatureId("fileBrowsing")))

    /** Photos, camera or clipboard picture, where the platform offers them. */
    public fun attach(kind: AttachKind) {}

    /** S24-CHAT story 5: a picture the keyboard inserted into the field joins the draft. */
    public fun attachInserted(mime: String?, bytes: ByteArray) {}

    /** The platform could not read an inserted picture (too large, unreadable): said on the draft's line. */
    public fun insertFailed(failure: Failure) {}

    /** After a camera refusal: the app's Android settings page (E05-S01). */
    public fun openCameraSettings() {}
}

/** What a typed field asks the suggestion strip for (Flutter `_activeAgentQuery`, slash match). */
public sealed interface ComposerQuery {
    public data class Command(val query: String) : ComposerQuery

    public data class File(val query: String, val start: Int) : ComposerQuery

    public companion object {
        private val SLASH = Regex("^/(\\S*)$")
        private val BEFORE = setOf('(', '[', '{', '"', '\'')

        /** The query the end of [text] asks for, or null. */
        public fun of(text: String): ComposerQuery? {
            SLASH.find(text.trim())?.let {
                return Command(it.groupValues[1])
            }
            val at = text.lastIndexOf('@')
            if (at < 0) return null
            val word = text.substring(at + 1)
            if (word.any { it.isWhitespace() }) return null
            if (at > 0 && !text[at - 1].isWhitespace() && text[at - 1] !in BEFORE) return null
            return File(word, at)
        }

        /**
         * Name prefix first, then contains, then the rest; at most [limit], no folders or spaces.
         */
        public fun rankFiles(query: String, paths: List<String>, limit: Int = 20): List<String> {
            val q = query.lowercase()
            val usable =
                paths.filter { it.isNotBlank() && !it.endsWith("/") && ' ' !in it }.distinct()
            fun name(p: String) = p.substringAfterLast('/').lowercase()
            val prefix = usable.filter { name(it).startsWith(q) }
            val contains = usable.filter { it !in prefix && it.lowercase().contains(q) }
            val rest = usable.filter { it !in prefix && it !in contains }
            return (prefix + contains + rest).take(limit)
        }
    }
}

/** One frame of the suggestion strip: `/` commands, or `@` agents then files. */
private data class Suggestions(
    val commands: List<ComposerCommand> = emptyList(),
    val agents: List<io.github.eslamasabry.oc.feature.chat.world.ComposerAgent> = emptyList(),
    val files: List<String> = emptyList(),
    val compactDismissed: Boolean = false,
)

/** E04-S01: the sub-agents an `@word` matches, ranked as Flutter ranks them. */
private fun mentionAgents(
    query: String,
    subagents: List<io.github.eslamasabry.oc.feature.chat.world.ComposerAgent>,
): List<io.github.eslamasabry.oc.feature.chat.world.ComposerAgent> {
    val byId = subagents.associateBy { it.id }
    return AgentSuggestions.rank(query, subagents.map { MentionAgent(it.id, it.description) })
        .mapNotNull { byId[it.id] }
}

/**
 * SHORTEN-01: plain `/compact` (outer whitespace allowed) with no files attached asks the chat's
 * existing "Shorten conversation" confirmation instead of sending a generic slash command.
 */
public object TypedCompact {
    /** True only for bare `/compact` (outer whitespace allowed; arguments and other commands are false). */
    public fun matches(text: String): Boolean = text.trim().equals("/compact", ignoreCase = true)

    /** Equivalent check on an already-parsed [ComposerQuery], avoiding extra field reads in composition. */
    internal fun matches(query: ComposerQuery?): Boolean =
        query is ComposerQuery.Command && query.query.equals("compact", ignoreCase = true)
}

/** Result of submitting typed words from the composer's Send path. */
public enum class ComposerSendOutcome {
    /** Admitted as a normal send or app command (field clears and follows delivery). */
    Sent,

    /** Blocked by a gate or refused by the world (nothing dispatched; field keeps its words). */
    Refused,

    /** Supported plain `/compact` on an idle online chat: open the existing confirmation. */
    ConfirmCompact,
}

/** Pure send gate, so the never-twice rule is table-tested without a ViewModel. */
public object SendGate {
    public fun accepts(ui: BasicComposerUi, text: String): Boolean =
        ui.available &&
            !ui.sending &&
            ui.draft.ready &&
            ui.draft.failure == null &&
            !ui.draft.sendBlocked &&
            (text.isNotBlank() || ui.draft.attachments.isNotEmpty())
}

/**
 * The per-conversation composer ViewModel (plan 09 §6.3), keyed by its target inside the chat
 * entry.
 */
@AssistedInject
public class BasicComposerViewModel(
    @Assisted target: ComposerTarget,
    private val worlds: ChatWorlds,
    private val filePickers: Set<PromptFilePicker> = emptySet(),
    private val attachSources: Set<ComposerAttachSource> = emptySet(),
    private val appCommands: Set<ComposerAppCommands> = emptySet(),
    private val histories: Set<ComposerHistory> = emptySet(),
    private val navigator: io.github.eslamasabry.oc.ui.routes.AppNavigator? = null,
    private val phraseSources: Set<ComposerPhrases> = emptySet(),
    private val clock: kotlin.time.Clock? = null,
) : ViewModel(), BasicComposerActions {
    private val profileId = ProfileId(target.profileId)
    private val query = MutableStateFlow<ComposerQuery?>(null)
    private val fileMatches = MutableStateFlow<List<String>>(emptyList())
    private var commandsRequested = false

    private val world: ChatWorld? =
        target.sessionId?.let {
            worlds.open(ConversationRef(ProfileId(target.profileId), SessionId(it)))
        }
    private val sending = MutableStateFlow(false)
    private val pickingFile = MutableStateFlow(false)
    private val committingFiles = MutableStateFlow(false)
    private val selectingModel = MutableStateFlow(false)
    private val registeringRoute = MutableStateFlow(false)
    private val attachmentFailure = MutableStateFlow<Failure?>(null)
    private val compactSuggestionsDismissed = MutableStateFlow(false)
    private val targetKey = "${target.profileId}/${target.sessionId}"
    private val conversation: ConversationRef? =
        target.sessionId?.let { ConversationRef(ProfileId(target.profileId), SessionId(it)) }

    private val savedHistory = MutableStateFlow<List<String>>(emptyList())
    private val historyLoading = MutableStateFlow(false)
    private val historyReadFailure = MutableStateFlow<Failure?>(null)
    private val feed = (world as? TurnFeedSource)?.turnFeed ?: MutableStateFlow(TurnFeed.Empty)

    public val history: StateFlow<ComposerHistoryUi> =
        combine(
                combine(feed, savedHistory, historyLoading, historyReadFailure) {
                    turns,
                    saved,
                    loading,
                    failure ->
                    ComposerHistoryUi(
                        prompts = ComposerHistoryRules.recent(turns.ledger.messages, saved),
                        loading = loading,
                        readFailure = failure,
                    )
                },
                world?.historyFailure ?: MutableStateFlow<Failure?>(null),
            ) { ui, saveFailure ->
                ui.copy(saveFailure = saveFailure)
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_AFTER_MS),
                ComposerHistoryUi(),
            )

    /**
     * Load on entry and every visible reuse request, so a send from another conversation is
     * included.
     */
    public fun loadHistory() {
        val source = histories.singleOrNull() ?: return
        if (historyLoading.value) return
        historyLoading.value = true
        historyReadFailure.value = null
        viewModelScope.launch {
            try {
                when (val loaded = source.recent(profileId)) {
                    is Outcome.Ok -> savedHistory.value = loaded.value
                    is Outcome.Failed -> historyReadFailure.value = loaded.failure
                }
            } finally {
                historyLoading.value = false
            }
        }
    }

    public val state: StateFlow<BasicComposerUi> =
        if (world == null) {
                flowOf(BasicComposerUi(available = false, sending = false, steers = false))
            } else {
                val facts =
                    combine(
                        world.transcript,
                        world.capabilities,
                        sending,
                        world.load,
                        combine(world.draft, world.readOnly) { draft, readOnly ->
                            draft to readOnly
                        },
                    ) { t, caps, inFlight, load, draftAndMode ->
                        val (draft, readOnly) = draftAndMode
                        BasicComposerUi(
                            readOnly = readOnly,
                            available =
                                readOnly == null &&
                                    load is
                                        io.github.eslamasabry.oc.feature.chat.world.ChatLoad.Live &&
                                    draft.ready &&
                                    draft.failure == null &&
                                    !draft.sendBlocked,
                            sending = inFlight,
                            steers =
                                t.run.busy &&
                                    (caps.promptSteering ||
                                        world.midTurn() == io.github.eslamasabry.oc.core.model.MidTurnPrompt.JoinsTurn),
                            restarts =
                                t.run.busy &&
                                    !caps.promptSteering &&
                                    world.midTurn() == io.github.eslamasabry.oc.core.model.MidTurnPrompt.RestartsTurn,
                            attachmentsSupported = caps.promptAttachments,
                            imagesOnly = caps.promptImagesOnly,
                            draft = draft,
                            targetKey = targetKey,
                            canRepeat =
                                draft.repeatAllowed &&
                                    load is
                                        io.github.eslamasabry.oc.feature.chat.world.ChatLoad.Live,
                        )
                    }
                combine(facts, world.pending) { ui, pending ->
                        val noUnknown = pending.none { it.state == PendingState.Unconfirmed }
                        ui.copy(
                            available = ui.available && noUnknown,
                            canRepeat = ui.canRepeat && noUnknown && !ui.sending,
                        )
                    }
                    // One gate for every in-flight composer operation: Send waits while a pick, its
                    // commit or a model change runs.
                    .let { gated ->
                        val filesBusy =
                            combine(pickingFile, committingFiles) { picking, committing ->
                                picking to committing
                            }
                        val suggestions =
                            combine(
                                query,
                                world.commands,
                                fileMatches,
                                world.models,
                                compactSuggestionsDismissed,
                            ) { q, commands, files, models, compactDismissed ->
                                when (q) {
                                    is ComposerQuery.Command ->
                                        if (compactDismissed && TypedCompact.matches(q)) {
                                            Suggestions(compactDismissed = true)
                                        } else {
                                            commands
                                                .filter {
                                                    it.name.startsWith(q.query, ignoreCase = true)
                                                }
                                                .plus(
                                                    commands.filter {
                                                        !it.name.startsWith(
                                                            q.query,
                                                            ignoreCase = true,
                                                        ) &&
                                                            it.name.contains(
                                                                q.query,
                                                                ignoreCase = true,
                                                            )
                                                    }
                                                )
                                                .take(MAX_COMMANDS)
                                                .let {
                                                    Suggestions(
                                                        commands = it,
                                                        compactDismissed = compactDismissed,
                                                    )
                                                }
                                        }
                                    is ComposerQuery.File -> {
                                        val agents = mentionAgents(q.query, models.subagents)
                                        Suggestions(
                                            agents = agents,
                                            files =
                                                if (q.query.isEmpty()) emptyList()
                                                else files.take(AgentSuggestions.fileRoom(agents.size)),
                                            compactDismissed = compactDismissed,
                                        )
                                    }
                                    null -> Suggestions(compactDismissed = compactDismissed)
                                }
                            }
                        combine(
                            combine(gated, suggestions) { ui, s ->
                                ui.copy(
                                    commandMatches = s.commands,
                                    fileMatches = s.files,
                                    agentMatches = s.agents,
                                    compactSuggestionsDismissed = s.compactDismissed,
                                )
                            },
                            world.models,
                            filesBusy,
                            // ROUTE-07: Send waits while a route is registered, as it does for a model change.
                            combine(selectingModel, registeringRoute) { model, route -> model || route },
                            attachmentFailure,
                        ) { ui, models, busy, selecting, failure ->
                            val (picking, committing) = busy
                            ui.copy(
                                attachKinds = attachSources.flatMapTo(HashSet()) { it.kinds },
                                available = ui.available && !picking && !committing && !selecting,
                                canRepeat = ui.canRepeat && !picking && !committing && !selecting,
                                models = models,
                                pickingFile = picking,
                                attachmentFailure = failure,
                                filesAvailable = filePickers.isNotEmpty(),
                            )
                        }
                    }
            }
            .combine(
                phraseSources.singleOrNull()?.changes ?: kotlinx.coroutines.flow.flowOf(Unit)
            ) { ui, _ ->
                val feed = (world as? TurnFeedSource)?.turnFeed?.value
                val moment = feed?.let {
                    io.github.eslamasabry.oc.engine.composer.phrases.PhraseMomentRules.derive(
                        it.ledger.messages,
                        it.busy,
                        clock?.now()?.toEpochMilliseconds() ?: 0,
                        offline =
                            world?.link?.value !=
                                io.github.eslamasabry.oc.feature.chat.world.ChatLink.Live,
                    )
                }
                ui.copy(
                    phrases =
                        if (
                            moment?.moment == null ||
                                moment.moment ==
                                    io.github.eslamasabry.oc.engine.composer.phrases.PhraseMoment
                                        .Working ||
                                ui.sending ||
                                moment.errorShown ||
                                moment.continueShown ||
                                ui.draft.text.isNotBlank() ||
                                ui.draft.attachments.isNotEmpty()
                        )
                            emptyList()
                        else
                            phraseSources
                                .singleOrNull()
                                ?.suggestions(profileId, moment.moment!!)
                                .orEmpty()
                )
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(STOP_AFTER_MS),
                BasicComposerUi(
                    false,
                    false,
                    false,
                    draft = world?.draft?.value ?: DraftFacts(),
                    targetKey = targetKey,
                ),
            )

    init {
        loadHistory()
        // One project-file search once typing settles; a newer `@` word cancels the older search.
        world?.let { w ->
            viewModelScope.launch {
                @OptIn(kotlinx.coroutines.FlowPreview::class)
                query.debounce(SEARCH_DEBOUNCE_MS).collectLatest { q ->
                    if (q is ComposerQuery.File && q.query.isNotEmpty()) {
                        val found = w.findFiles(q.query)
                        if (query.value == q && found is Outcome.Ok)
                            fileMatches.value = ComposerQuery.rankFiles(q.query, found.value)
                    }
                }
            }
        }
    }

    override fun hidePhrase(text: String) {
        if (text !in state.value.phrases) return
        viewModelScope.launch { phraseSources.singleOrNull()?.hide(profileId, text) }
    }

    override fun draftChanged(text: String) {
        if (compactSuggestionsDismissed.value) compactSuggestionsDismissed.value = false
        world?.draftChanged(text)
        suggest(text)
    }

    /** The strip follows the words: `/` lists server commands, `@` searches project files. */
    private fun suggest(text: String) {
        val w = world ?: return
        val next = ComposerQuery.of(text)
        if (next == query.value) return
        query.value = next
        when (next) {
            is ComposerQuery.Command ->
                if (!commandsRequested) {
                    commandsRequested = true
                    viewModelScope.launch {
                        if (w.loadCommands() is Outcome.Failed) commandsRequested = false
                    }
                }
            is ComposerQuery.File -> fileMatches.value = emptyList()
            null -> fileMatches.value = emptyList()
        }
    }

    override suspend fun searchProjectFiles(query: String): Outcome<List<String>> =
        world?.findFiles(query)
            ?: Outcome.Failed(io.github.eslamasabry.oc.core.common.Failure.Unavailable(io.github.eslamasabry.oc.core.common.FeatureId("fileBrowsing")))

    override fun mentionFile(path: String) {
        val w = world ?: return
        query.value = null
        fileMatches.value = emptyList()
        if (committingFiles.value || pickingFile.value) return
        committingFiles.value = true
        viewModelScope.launch {
            try {
                // Without a project folder the words still name the file; nothing is staged.
                w.mentionFile(path)
            } finally {
                committingFiles.value = false
            }
        }
    }

    override fun attach(kind: AttachKind) {
        val source = attachSources.firstOrNull { kind in it.kinds } ?: return
        attachWith(kind) { current -> source.attach(kind, current, conversation) }
    }

    override fun insertFailed(failure: Failure) {
        attachmentFailure.value = failure
    }

    override fun attachInserted(mime: String?, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        // Flutter: a text-only agent says so instead of half-attaching the picture.
        if (world?.capabilities?.value?.promptAttachments == false) {
            attachmentFailure.value = Failure.Unavailable(FeatureId("promptAttachments"))
            return
        }
        attachWith(null) { current ->
            attachSources.firstNotNullOfOrNull { it.attachInserted(mime, bytes, current) }
                ?: Outcome.Failed(Failure.Unavailable(FeatureId("insertedPictures")))
        }
    }

    private fun attachWith(
        kind: AttachKind?,
        pick: suspend (List<PromptAttachment>) -> Outcome<List<PromptAttachment>>,
    ) {
        val w = world ?: return
        if (pickingFile.value || committingFiles.value) return
        pickingFile.value = true
        val generation = w.draftGeneration
        viewModelScope.launch {
            try {
                when (val picked = pick(w.draft.value.attachments)) {
                    is Outcome.Ok -> {
                        if (picked.value.isEmpty()) {
                            // A cancel changes nothing; an empty clipboard says so in plain words.
                            if (kind == AttachKind.Clipboard)
                                attachmentFailure.value =
                                    Failure.Unavailable(FeatureId("clipboardImage"))
                            return@launch
                        }
                        if (w.draftGeneration != generation) {
                            attachmentFailure.value = Failure.Refused(RefusalReason.StaleScope)
                            return@launch
                        }
                        val latest = w.draft.value
                        if (!latest.ready || latest.failure != null || latest.sendBlocked) {
                            attachmentFailure.value =
                                latest.failure
                                    ?: Failure.Unavailable(FeatureId("promptAttachments"))
                            return@launch
                        }
                        val room = MAX_FILES - latest.attachments.size
                        if (room <= 0) {
                            attachmentFailure.value = Failure.Media(MediaProblem.DraftFull)
                            return@launch
                        }
                        // A photo the person took and attached counts once; a cancel or a refusal never gets here.
                        if (kind == AttachKind.Camera) AppTelemetry.current.feature(ProductFeature.Camera)
                        committingFiles.value = true
                        commit(w, latest.attachments + picked.value.take(room))
                    }
                    is Outcome.Failed -> attachmentFailure.value = picked.failure
                }
            } finally {
                pickingFile.value = false
            }
        }
    }

    override fun openCameraSettings() {
        attachmentFailure.value = null
        attachSources.firstOrNull { AttachKind.Camera in it.kinds }?.openSettings(AttachKind.Camera)
    }

    /** Read directly, never through [state]: StateFlow publishes later than a tap can arrive. */
    private fun busy(): Boolean =
        sending.value || pickingFile.value || committingFiles.value || selectingModel.value || registeringRoute.value

    override fun openParent() {
        world?.readOnly?.value?.parent?.let { navigator?.openChat(it) }
    }

    override fun continueInNewConversation(words: io.github.eslamasabry.oc.feature.chat.presentation.ContinueBrief.Words) {
        val w = world ?: return
        val restart = w.readOnly.value?.restart ?: return
        // What the page holds (the kept page or the live one): the new agent cannot see the old conversation.
        val messages = (w as? io.github.eslamasabry.oc.feature.chat.world.TurnFeedSource)?.turnFeed?.value?.ledger?.messages.orEmpty()
        val brief = io.github.eslamasabry.oc.feature.chat.presentation.ContinueBrief.of(messages)
        navigator?.open(
            io.github.eslamasabry.oc.ui.routes.ChatsRoute.New(
                profile = w.ref.profileId,
                // The person reads and can change it before sending.
                initialText = if (brief.isEmpty) "" else brief.text(w.title.value, words),
                // The new-conversation form names an agent by its catalog id; a runtime it does not know keeps its own.
                phoneAgent =
                    restart.agentId?.let {
                        io.github.eslamasabry.oc.feature.chat.presentation.AgentSetUpRules.agentId(it) ?: it
                    },
                directory = restart.directory,
            )
        )
    }

    private fun typedCompactOutcome(w: ChatWorld, text: String): ComposerSendOutcome? =
        when {
            !TypedCompact.matches(text) -> null
            w.draft.value.attachments.isNotEmpty() -> null
            !w.capabilities.value.sessionCompact -> null
            w.load.value !is io.github.eslamasabry.oc.feature.chat.world.ChatLoad.Live ->
                ComposerSendOutcome.Refused
            w.transcript.value.run.busy -> ComposerSendOutcome.Refused
            w.link.value != io.github.eslamasabry.oc.feature.chat.world.ChatLink.Live ->
                ComposerSendOutcome.Refused
            else -> ComposerSendOutcome.ConfirmCompact
        }

    private fun canSubmitNow(w: ChatWorld, text: String): Boolean {
        val open = w.readOnly.value == null && !busy()
        return open && SendGate.accepts(state.value.copy(sending = sending.value), text)
    }

    private suspend fun dispatchPrompt(w: ChatWorld, text: String): ComposerSendOutcome {
        w.draftChanged(
            text
        ) // capture exact editor whitespace before the dispatch text is normalized
        sending.value = true
        // Admission belongs to the entry's ViewModel, not the composable that received the tap.
        // Moving the composer between the empty/chat frames must not cancel its send halfway
        // through preflight and leave an optimistic bubble with no dispatch or terminal outcome.
        val accepted =
            viewModelScope
                .async {
                    try {
                        w.send(text.trim()) is Outcome.Ok
                    } finally {
                        sending.value = false
                    }
                }
                .await()
        return if (accepted) ComposerSendOutcome.Sent else ComposerSendOutcome.Refused
    }

    override suspend fun submit(text: String): ComposerSendOutcome {
        val w = world?.takeIf { canSubmitNow(it, text) } ?: return ComposerSendOutcome.Refused
        val intercepted = typedCompactOutcome(w, text)
        val appCommand = if (intercepted == null) AppCommands.of(text) else null
        val runner = if (appCommand != null) appCommands.firstOrNull() else null
        return when {
            intercepted != null -> intercepted
            appCommand != null && runner != null -> {
                // Codex composer #5: the app's own commands run here and leave the box; nothing
                // goes to the server.
                w.draftChanged("")
                runner.run(appCommand, profileId)
                ComposerSendOutcome.Sent
            }
            else -> dispatchPrompt(w, text)
        }
    }

    override suspend fun send(text: String): Boolean = submit(text) == ComposerSendOutcome.Sent

    override suspend fun sendAgain(text: String, expectedRevision: Long): Boolean {
        val w = world ?: return false
        if (busy() || !state.value.canRepeat) return false
        sending.value = true
        return viewModelScope
            .async {
                try {
                    w.sendRepeated(text, expectedRevision) is Outcome.Ok
                } finally {
                    sending.value = false
                }
            }
            .await()
    }

    override fun retrySave() {
        viewModelScope.launch { world?.saveDraft() }
    }

    override fun loadModels() {
        viewModelScope.launch { world?.loadModels() }
    }

    override suspend fun selectModel(choice: ComposerModel?, variant: String): Boolean {
        val w = world ?: return false
        if (selectingModel.value || sending.value) return false
        selectingModel.value = true
        return try {
            w.selectModel(choice, variant) is Outcome.Ok
        } finally {
            selectingModel.value = false
        }
    }

    override suspend fun registerOpenRouterRoute(consent: PhoneRouteConsent): PhoneRouteStatus {
        val w = world
        val refusal =
            when {
                w == null -> PhoneRouteProblem.Unavailable
                busy() -> PhoneRouteProblem.Busy
                else -> null
            }
        return if (refusal != null || w == null) PhoneRouteStatus.Failed(refusal ?: PhoneRouteProblem.Unavailable)
        else
            try {
                registeringRoute.value = true
                w.registerOpenRouterRoute(consent)
            } finally {
                registeringRoute.value = false
            }
    }

    override suspend fun cycleModel(reverse: Boolean): Boolean {
        val w = world ?: return false
        if (busy()) return false
        selectingModel.value = true
        return try {
            w.cycleModel(reverse) is Outcome.Ok
        } finally {
            selectingModel.value = false
        }
    }

    override suspend fun toggleModelFavorite(choice: ComposerModel) {
        world?.toggleModelFavorite(choice)
    }

    override suspend fun selectAgent(agent: String): Boolean {
        val w = world ?: return false
        if (selectingModel.value || sending.value) return false
        selectingModel.value = true
        return try {
            w.selectAgent(agent) is Outcome.Ok
        } finally {
            selectingModel.value = false
        }
    }

    override fun attachFile() {
        val w = world ?: return
        val picker = filePickers.firstOrNull() ?: return
        if (pickingFile.value || committingFiles.value) return
        pickingFile.value = true
        // The draft owner the pick belongs to: a result for a replaced owner writes nothing.
        val generation = w.draftGeneration
        viewModelScope.launch {
            try {
                when (val picked = picker.pickFile(w.draft.value.attachments)) {
                    is Outcome.Ok -> {
                        val file = picked.value ?: return@launch // cancelled: no change
                        if (w.draftGeneration != generation) {
                            attachmentFailure.value = Failure.Refused(RefusalReason.StaleScope)
                            return@launch
                        }
                        // The world may have moved while the picker was up; append to the latest
                        // files and only through a settled draft.
                        val latest = w.draft.value
                        if (!latest.ready || latest.failure != null || latest.sendBlocked) {
                            attachmentFailure.value =
                                latest.failure
                                    ?: Failure.Unavailable(FeatureId("promptAttachments"))
                            return@launch
                        }
                        committingFiles.value = true
                        commit(w, latest.attachments + file)
                    }
                    is Outcome.Failed -> attachmentFailure.value = picked.failure
                }
            } finally {
                pickingFile.value = false
            }
        }
    }

    override suspend fun restoreAttachments(files: List<PromptAttachment>, stillCurrent: () -> Boolean): Boolean {
        val w = world ?: return false
        if (pickingFile.value || committingFiles.value || sending.value || !stillCurrent()) return false
        val latest = w.draft.value
        if (!latest.ready || latest.failure != null || latest.sendBlocked) return false
        if (files.any { !embeddedAttachment(it) }) return false
        if (files.isEmpty()) return stillCurrent()
        committingFiles.value = true
        return try {
            // This single draft command validates the destination generation and publishes only its acknowledged set.
            stillCurrent() && w.replaceAttachments(latest.attachments + files.map {
                it.copy(mentionPath = null, mentionStart = null, mentionEnd = null)
            }) is Outcome.Ok
        } finally {
            committingFiles.value = false
        }
    }

    override fun removeAttachment(index: Int) {
        val w = world ?: return
        // One file operation at a time, latched before any suspension: a second tap during a
        // commit would edit a list that is about to change.
        if (committingFiles.value || pickingFile.value || sending.value) return
        val latest = w.draft.value
        if (index !in latest.attachments.indices) return
        if (!latest.ready || latest.failure != null || latest.sendBlocked) {
            attachmentFailure.value =
                latest.failure ?: Failure.Unavailable(FeatureId("promptAttachments"))
            return
        }
        committingFiles.value = true
        viewModelScope.launch { commit(w, latest.attachments.filterIndexed { i, _ -> i != index }) }
    }

    override fun dismissAttachmentFailure() {
        attachmentFailure.value = null
    }

    override fun dismissCompactSuggestions() {
        compactSuggestionsDismissed.value = true
    }

    private suspend fun commit(w: ChatWorld, files: List<PromptAttachment>) {
        committingFiles.value = true
        try {
            when (val committed = w.replaceAttachments(files)) {
                is Outcome.Ok -> Unit
                is Outcome.Failed -> attachmentFailure.value = committed.failure
            }
        } finally {
            committingFiles.value = false
        }
    }

    override fun onCleared() {
        world?.let(worlds::release)
    }

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    public fun interface Factory : ManualViewModelAssistedFactory {
        public fun create(@Assisted target: ComposerTarget): BasicComposerViewModel
    }

    private companion object {
        const val STOP_AFTER_MS = 5_000L
        const val SEARCH_DEBOUNCE_MS = 150L
        const val MAX_COMMANDS = 8
        const val MAX_FILES = 5
    }
}

/** Embedded bytes only: paths and server URLs never cross a kept-prompt recovery boundary. */
private fun embeddedAttachment(file: PromptAttachment): Boolean {
    val url = file.url
    if (!url.startsWith("data:") || url.length > 32 * 1024 * 1024) return false
    val comma = url.indexOf(',')
    if (comma < 5) return false
    val header = url.substring(5, comma).split(';')
    val mime = header.first().ifEmpty { "text/plain" }
    if (!mime.equals(file.mime.substringBefore(';'), ignoreCase = true)) return false
    val payload = url.substring(comma + 1)
    return try {
        val bytes = payload.encodeToByteArray()
        val decoded = ByteArray(bytes.size)
        var read = 0
        var written = 0
        while (read < bytes.size) {
            if (bytes[read] == '%'.code.toByte()) {
                if (read + 2 >= bytes.size) return false
                val high = bytes[read + 1].toInt().toChar().digitToIntOrNull(16) ?: return false
                val low = bytes[read + 2].toInt().toChar().digitToIntOrNull(16) ?: return false
                decoded[written++] = ((high shl 4) or low).toByte()
                read += 3
            } else {
                decoded[written++] = bytes[read++]
            }
        }
        if (header.drop(1).any { it.equals("base64", true) }) {
            kotlin.io.encoding.Base64.Default.withPadding(kotlin.io.encoding.Base64.PaddingOption.ABSENT_OPTIONAL)
                .decode(decoded.copyOf(written))
        }
        true
    } catch (_: IllegalArgumentException) {
        false
    }
}
