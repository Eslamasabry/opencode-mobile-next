package io.github.eslamasabry.oc.feature.chat.requests.presentation

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.model.PendingQuestion
import io.github.eslamasabry.oc.core.model.PermissionReply
import io.github.eslamasabry.oc.engine.requests.AnswerPhase
import io.github.eslamasabry.oc.engine.requests.PendingRequest
import io.github.eslamasabry.oc.engine.requests.RequestAnswer
import io.github.eslamasabry.oc.engine.requests.RequestsEngine
import io.github.eslamasabry.oc.engine.requests.SessionRequests
import io.github.eslamasabry.oc.engine.requests.ask.PermissionAsk
import io.github.eslamasabry.oc.engine.requests.questions.PromptDraft
import io.github.eslamasabry.oc.engine.requests.questions.QuestionPresentation
import io.github.eslamasabry.oc.engine.requests.questions.QuestionSheet
import io.github.eslamasabry.oc.feature.chat.header.approval.AutoApprovalHolds
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The folder the chat works in: its name ends a shell question, its path makes absolute paths read
 * from it.
 */
public data class RequestPlace(val project: String? = null, val directory: String? = null)

/**
 * A same-id, same-text question asked again is still a new request and gets no earlier typed draft.
 */
private class QuestionDraftKey(val question: PendingQuestion) {
    override fun equals(other: Any?): Boolean =
        other is QuestionDraftKey && question === other.question

    override fun hashCode(): Int = question.hashCode()
}

/**
 * The chat's request slot (plan 09 §5.1, §6.4): the ChatViewModel owns one per open conversation
 * and passes [state] and this object (as [ChatRequestActions]) to the screen. It reads the
 * connection's [RequestsEngine] and holds only screen state of its own: the open Always allow
 * confirm, the "Something else" drafts and the sheet request. Every action checks that it names
 * this chat's current card, so a stale tap never answers another request.
 */
public class ChatRequestsModel(
    private val engine: RequestsEngine,
    private val session: SessionId,
    private val capabilities: StateFlow<ServerCapabilities>,
    private val place: StateFlow<RequestPlace>,
    private val scope: CoroutineScope,
    /** The chat's server, so a card reads why Auto-approve held its ask ([AutoApprovalHolds]); null reads none. */
    private val profile: ProfileId? = null,
) : ChatRequestActions {
    private data class Local(
        val confirm: PendingRequest.Permission? = null,
        val otherOpen: PendingRequest.Question? = null,
        val drafts: PersistentMap<QuestionDraftKey, String> = persistentMapOf(),
        val sheet: PendingRequest.Question? = null,
        val questionDrafts: Map<QuestionDraftKey, ImmutableList<PromptDraft>> = emptyMap(),
        /** Display-only deep-link focus (monitor): one exact waiting card; it never answers it. */
        val focused: RequestId? = null,
        val confirmInvitation: Boolean = false,
        val invitationFailure: Failure? = null,
        val invitationFailureFor: RequestId? = null,
        /**
         * RC1: the person pressed Stop in this chat. Until the stop settles, a card that waited on them reads "No
         * longer needed" and takes no answer, without waiting for the server to confirm the stop; a refused stop
         * clears it and the card waits again.
         */
        val runEnding: Boolean = false,
    )

    private val local = MutableStateFlow(Local())

    public val state: StateFlow<RequestSlotUi> =
        combine(
                engine.pending,
                capabilities,
                place,
                local,
                combine(engine.invitationOffers, AutoApprovalHolds.revision) { _, held -> held },
            ) { all, caps, where, mine, _ ->
                slot(all, caps, where, mine)
            }
            .stateIn(scope, SharingStarted.Eagerly, current())

    /**
     * The request whose sheet the person asked for (a longer question); the sheet is S3-REQFORMS.
     */
    public val sheetFor: StateFlow<RequestId?> =
        combine(local, engine.pending) { mine, requests ->
                mine.sheet
                    ?.takeIf { reviewed ->
                        !mine.runEnding && requests.any {
                            it is PendingRequest.Question &&
                                it.question === reviewed.question &&
                                it.phase == AnswerPhase.Waiting
                        }
                    }
                    ?.id
            }
            .stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * The chat's own Stop state ([RunTail.Stopping][io.github.eslamasabry.oc.feature.chat.presentation.RunTail]):
     * true from the tap until the run has stopped or the stop was refused.
     */
    public fun runEnding(on: Boolean) {
        if (local.value.runEnding != on) local.update { it.copy(runEnding = on, confirm = if (on) null else it.confirm) }
    }

    /** Leaving the chat sends its held answers now (plan 09 §5.1). */
    public suspend fun leave() {
        engine.flushHeld(session)
    }

    override fun shown(id: RequestId) {
        if (current().cardFor(id) != null) engine.markShown(id)
    }

    override fun allowOnce(id: RequestId) {
        permissionCard(id)?.let { performReviewed(it, ReviewedRequestAction.AllowOnce) }
    }

    override fun reject(id: RequestId) {
        permissionCard(id)?.let { performReviewed(it, ReviewedRequestAction.Reject) }
    }

    override fun askAlwaysAllow(id: RequestId) {
        permissionCard(id)?.let { performReviewed(it, ReviewedRequestAction.AskAlways) }
    }

    override fun confirmAlwaysAllow() {
        current().confirmAlways?.let(::confirmAlwaysReviewed)
    }

    override fun confirmAlwaysReviewed(confirm: AlwaysConfirmUi) {
        val reviewed = confirm.captured ?: return
        val current = current().confirmAlways?.captured ?: return
        if (
            reviewed.id != confirm.id ||
                current.request !== reviewed.request ||
                !engine.isCurrent(reviewed)
        )
            return
        local.update { it.copy(confirm = null) }
        if (confirm.invitation)
            scope.launch {
                val result = engine.acceptInvitation(reviewed.id)
                local.update {
                    it.copy(
                        invitationFailure = (result as? Outcome.Failed)?.failure,
                        invitationFailureFor = reviewed.id,
                    )
                }
            }
        else engine.answer(reviewed.id, RequestAnswer.Permission(PermissionReply.Always), reviewed)
    }

    override fun cancelAlwaysAllow() {
        local.update { it.copy(confirm = null) }
    }

    override fun keepAsking(id: RequestId) {
        val card = permissionCard(id) ?: return
        if (!card.invitation || card.state != CardState.Waiting) return
        scope.launch {
            val result = engine.keepAsking(id)
            local.update {
                it.copy(
                    invitationFailure = (result as? Outcome.Failed)?.failure,
                    invitationFailureFor = id,
                )
            }
        }
    }

    override fun choose(id: RequestId, option: String) {
        questionCard(id)?.let { performReviewed(it, ReviewedRequestAction.Choose(option)) }
    }

    override fun openOther(id: RequestId) {
        questionCard(id)?.let { performReviewed(it, ReviewedRequestAction.OpenOther) }
    }

    override fun editOther(id: RequestId, text: String) {
        questionCard(id)?.let { performReviewed(it, ReviewedRequestAction.EditOther(text)) }
    }

    override fun sendOther(id: RequestId) {
        questionCard(id)?.let { performReviewed(it, ReviewedRequestAction.SendOther) }
    }

    override fun openSheet(id: RequestId) {
        questionCard(id)?.let { performReviewed(it, ReviewedRequestAction.OpenSheet) }
    }

    override fun closeSheet(id: RequestId) {
        local.update { if (it.sheet?.id == id) it.copy(sheet = null) else it }
    }

    override fun chooseInSheet(id: RequestId, prompt: Int, label: String) {
        updateSheet(id, prompt) { question, draft ->
            if (question.choices.any { it.label == label })
                QuestionSheet.choose(question, draft, label)
            else draft
        }
    }

    override fun editSheetOther(id: RequestId, prompt: Int, text: String) {
        updateSheet(id, prompt) { question, draft ->
            if (question.custom) QuestionSheet.write(question, draft, text) else draft
        }
    }

    /** Sheet edits land only on the exact question incarnation the person opened. */
    private fun updateSheet(
        id: RequestId,
        prompt: Int,
        edit: (io.github.eslamasabry.oc.core.model.QuestionPrompt, PromptDraft) -> PromptDraft,
    ) {
        val reviewed = local.value.sheet?.takeIf { it.id == id && engine.isCurrent(it) } ?: return
        val sheet = current().sheet?.takeIf { it.question === reviewed.question } ?: return
        val question = sheet.question.prompts.getOrNull(prompt) ?: return
        val changed =
            sheet.drafts
                .mapIndexed { index, draft ->
                    if (index == prompt) edit(question, draft) else draft
                }
                .toImmutableList()
        local.update {
            it.copy(questionDrafts = it.questionDrafts + (QuestionDraftKey(reviewed.question) to changed))
        }
    }

    override fun sendSheet(id: RequestId) {
        val reviewed = local.value.sheet?.takeIf { it.id == id && engine.isCurrent(it) } ?: return
        val sheet = current().sheet?.takeIf { it.question === reviewed.question } ?: return
        val answers = QuestionSheet.answers(sheet.question, sheet.drafts) ?: return
        if (engine.answer(id, RequestAnswer.Question(answers), reviewed) is Outcome.Ok) {
            local.update { it.copy(sheet = null) }
        }
    }

    override fun dismissQuestion(id: RequestId) {
        val card = questionCard(id) ?: return
        val reviewed = card.captured ?: return
        if (reviewed !is PendingRequest.Question || card.state != CardState.Waiting) return
        if (reviewed.sessionId != session || !engine.isCurrent(reviewed)) return
        engine.answer(id, RequestAnswer.Decline, reviewed)
        local.update { if (it.sheet?.id == id) it.copy(sheet = null) else it }
    }

    override fun undo(id: RequestId) {
        current().cardFor(id)?.let { performReviewed(it, ReviewedRequestAction.Undo) }
    }

    override fun retry(id: RequestId) {
        current().cardFor(id)?.let { performReviewed(it, ReviewedRequestAction.Retry) }
    }

    /**
     * The rendered card is the consent boundary; equality with a newer card's wire id alone never
     * admits a reply.
     */
    override fun performReviewed(card: RequestCardUi, action: ReviewedRequestAction) {
        val reviewed = card.captured ?: return
        // E06-S01: any card on screen can be answered, in any order; only that exact card.
        val currentCard = current().cardFor(card.id) ?: return
        if (
            reviewed.id != card.id ||
                reviewed.sessionId != session ||
                !engine.isCurrent(reviewed)
        )
            return
        when (action) {
            ReviewedRequestAction.Undo -> if (currentCard.state !is CardState.Held) return
            ReviewedRequestAction.Retry ->
                if (currentCard.state !is CardState.NotAccepted || currentCard.state != card.state)
                    return
            else -> if (currentCard.state != CardState.Waiting) return
        }
        when (action) {
            ReviewedRequestAction.AllowOnce ->
                if (reviewed is PendingRequest.Permission && card.state == CardState.Waiting) {
                    engine.answer(
                        reviewed.id,
                        RequestAnswer.Permission(PermissionReply.Once),
                        reviewed,
                    )
                }
            ReviewedRequestAction.Reject ->
                if (reviewed is PendingRequest.Permission && card.state == CardState.Waiting) {
                    engine.answer(
                        reviewed.id,
                        RequestAnswer.Permission(PermissionReply.Reject),
                        reviewed,
                    )
                }
            is ReviewedRequestAction.RejectWith ->
                if (
                    reviewed is PendingRequest.Permission &&
                        card.state == CardState.Waiting &&
                        action.note.isNotBlank()
                ) {
                    // The note rides on the reject reply (gateway `replyPermission(..., note)`); where a server
                    // ignores it (see RequestAnswer.Permission) the person's steer is not delivered.
                    engine.answer(
                        reviewed.id,
                        RequestAnswer.Permission(PermissionReply.Reject, action.note.trim()),
                        reviewed,
                    )
                }
            ReviewedRequestAction.AskAlways ->
                if (
                    reviewed is PendingRequest.Permission &&
                        card is RequestCardUi.Permission &&
                        card.canAlwaysAllow &&
                        card.state == CardState.Waiting
                ) {
                    local.update {
                        it.copy(
                            confirm = reviewed,
                            confirmInvitation = card.invitation,
                            invitationFailure = null,
                        )
                    }
                }
            is ReviewedRequestAction.Choose ->
                if (
                    reviewed is PendingRequest.Question &&
                        card is RequestCardUi.Question &&
                        card.state == CardState.Waiting &&
                        card.oneAnswer &&
                        action.option in card.options
                ) {
                    engine.answer(
                        reviewed.id,
                        RequestAnswer.Question(single(action.option)),
                        reviewed,
                    )
                }
            ReviewedRequestAction.OpenOther ->
                if (
                    reviewed is PendingRequest.Question &&
                        card is RequestCardUi.Question &&
                        card.state == CardState.Waiting &&
                        card.oneAnswer &&
                        card.custom
                ) {
                    local.update { it.copy(otherOpen = reviewed) }
                }
            is ReviewedRequestAction.EditOther ->
                if (reviewed is PendingRequest.Question && questionCard(card.id)?.other != null) {
                    local.update {
                        it.copy(
                            drafts =
                                it.drafts.putting(QuestionDraftKey(reviewed.question), action.text)
                        )
                    }
                }
            ReviewedRequestAction.SendOther ->
                if (reviewed is PendingRequest.Question) {
                    val other = questionCard(card.id)?.other
                    if (other?.canSend == true)
                        engine.answer(
                            reviewed.id,
                            RequestAnswer.Question(single(other.text.trim())),
                            reviewed,
                        )
                }
            ReviewedRequestAction.OpenSheet ->
                if (
                    reviewed is PendingRequest.Question &&
                        card is RequestCardUi.Question &&
                        !card.oneAnswer &&
                        card.state == CardState.Waiting
                ) {
                    local.update { it.copy(sheet = reviewed) }
                }
            ReviewedRequestAction.Undo -> engine.undo(reviewed.id, reviewed)
            ReviewedRequestAction.Retry ->
                if (card.state is CardState.NotAccepted)
                    scope.launch { engine.retry(reviewed.id, reviewed) }
        }
    }

    /** The slot as of now (actions decide on this, never on a frame that may be behind). */
    private fun current(): RequestSlotUi =
        slot(engine.pending.value, capabilities.value, place.value, local.value)

    /**
     * A monitor/deep link names one exact waiting card. This is display-only and never answers it;
     * every card stays in arrival order.
     */
    public fun focus(id: RequestId): Unit = local.update { it.copy(focused = id) }

    private fun permissionCard(id: RequestId): RequestCardUi.Permission? =
        current().cardFor(id) as? RequestCardUi.Permission

    private fun questionCard(id: RequestId): RequestCardUi.Question? =
        (current().cardFor(id) as? RequestCardUi.Question)?.takeIf {
            it.state == CardState.Waiting
        }

    private fun slot(
        all: List<PendingRequest>,
        caps: ServerCapabilities,
        where: RequestPlace,
        mine: Local,
    ): RequestSlotUi {
        val requests = SessionRequests.of(all, session).all
        if (requests.isEmpty()) return RequestSlotUi()
        val cards = requests.map { card(it, caps, where, mine) }.toImmutableList()
        val confirm =
            cards
                .filterIsInstance<RequestCardUi.Permission>()
                .firstOrNull {
                    mine.confirm != null &&
                        mine.confirm.request === it.captured?.request &&
                        it.canAlwaysAllow &&
                        it.state == CardState.Waiting &&
                        (!mine.confirmInvitation || it.invitation)
                }
                ?.let {
                    AlwaysConfirmUi(
                        it.id,
                        it.ask.always,
                        it.captured,
                        invitation = mine.confirmInvitation,
                    )
                }
        val sheet =
            requests
                .filterIsInstance<PendingRequest.Question>()
                .firstOrNull {
                    !mine.runEnding && mine.sheet?.question === it.question && it.phase == AnswerPhase.Waiting
                }
                ?.let {
                    val drafts =
                        mine.questionDrafts[QuestionDraftKey(it.question)]?.takeIf { drafts ->
                            drafts.size == it.question.prompts.size
                        } ?: QuestionSheet.emptyDraft(it.question)
                    QuestionSheetUi(
                        it.question,
                        drafts,
                        QuestionSheet.block(it.question, drafts) == null,
                    )
                }
        return RequestSlotUi(
            cards,
            confirm,
            sheet,
            focused = mine.focused?.takeIf { id -> cards.any { it.id == id } },
        )
    }

    private fun card(
        request: PendingRequest,
        caps: ServerCapabilities,
        where: RequestPlace,
        mine: Local,
    ): RequestCardUi {
        val state = cardState(request.phase).let { if (mine.runEnding && waitsOnPerson(it)) CardState.NoLongerNeeded else it }
        return when (request) {
                is PendingRequest.Permission ->
                    RequestCardUi.Permission(
                        id = request.id,
                        waitingSinceMs = request.firstShownAtMs,
                        state = state,
                        ask =
                            PermissionAsk.of(
                                request.request,
                                project = where.project,
                                directory = where.directory,
                            ),
                        canAlwaysAllow =
                            caps.persistentPermissionGrants && request.request.canAlwaysAllow,
                        captured = request.copy(phase = AnswerPhase.Waiting),
                        invitation = engine.isInvited(request.id),
                        invitationFailure =
                            mine.invitationFailure.takeIf { mine.invitationFailureFor == request.id },
                        change = PermissionChange.of(request.request, where.directory),
                        hold =
                            profile
                                ?.let { AutoApprovalHolds.of(it, request.id) }
                                ?.takeIf { state == CardState.Waiting },
                    )
                is PendingRequest.Question -> {
                    val prompt = request.question.prompts.firstOrNull()
                    val oneAnswer =
                        request.oneAnswer &&
                            QuestionSheet.presentation(request.question) ==
                                QuestionPresentation.InPlace
                    val custom = oneAnswer && prompt?.custom == true
                    RequestCardUi.Question(
                        id = request.id,
                        waitingSinceMs = request.firstShownAtMs,
                        state = state,
                        title = prompt?.title.orEmpty(),
                        question = prompt?.question.orEmpty(),
                        options =
                            if (oneAnswer)
                                prompt?.choices.orEmpty().map { it.label }.toImmutableList()
                            else persistentListOf(),
                        oneAnswer = oneAnswer,
                        custom = custom,
                        other =
                            if (custom && mine.otherOpen?.question === request.question)
                                OtherAnswerUi(
                                    mine.drafts[QuestionDraftKey(request.question)].orEmpty()
                                )
                            else null,
                        captured = request.copy(phase = AnswerPhase.Waiting),
                    )
                }
            }
    }

    /** Asked and not answered, held inside Undo, or refused and to be tried again: the person's Stop ends these. */
    private fun waitsOnPerson(state: CardState): Boolean =
        state == CardState.Waiting || state is CardState.Held || state is CardState.NotAccepted

    private fun cardState(phase: AnswerPhase): CardState =
        when (phase) {
            AnswerPhase.Waiting -> CardState.Waiting
            is AnswerPhase.Held -> CardState.Held(words(phase.answer))
            is AnswerPhase.Sending -> CardState.Sending(words(phase.answer))
            is AnswerPhase.Sent -> CardState.Sent(words(phase.answer))
            is AnswerPhase.NotAccepted -> CardState.NotAccepted(words(phase.answer))
            AnswerPhase.NoLongerNeeded -> CardState.NoLongerNeeded
        }

    private fun words(answer: RequestAnswer): AnswerWords =
        when (answer) {
            is RequestAnswer.Permission ->
                when (answer.reply) {
                    PermissionReply.Once -> AnswerWords.Allowed
                    PermissionReply.Always -> AnswerWords.AlwaysAllowed
                    PermissionReply.Reject ->
                        answer.note?.takeIf { it.isNotBlank() }?.let(AnswerWords::RejectedWith) ?: AnswerWords.Rejected
                }
            is RequestAnswer.Question ->
                AnswerWords.Chose(answer.answers.flatten().joinToString(", "))
            RequestAnswer.Decline -> AnswerWords.Dismissed
        }

    private fun single(answer: String) = persistentListOf(persistentListOf(answer))
}

/** Drafts kept from before a refetch match the question's prompts again (one per prompt). */
private fun sized(drafts: MutableList<PromptDraft>, size: Int) {
    while (drafts.size > size) drafts.removeAt(drafts.lastIndex)
    while (drafts.size < size) drafts.add(PromptDraft())
}
