package io.github.eslamasabry.oc.feature.chat.requests.presentation

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.model.PendingQuestion
import io.github.eslamasabry.oc.engine.requests.PendingRequest
import io.github.eslamasabry.oc.engine.requests.ask.AlwaysGrant
import io.github.eslamasabry.oc.engine.requests.ask.AskView
import io.github.eslamasabry.oc.engine.requests.consent.HoldReason
import io.github.eslamasabry.oc.engine.requests.questions.PromptDraft
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * What the chat's request slot shows above the composer (plan 09 §5.1, §6.4; E06-S01): one card
 * per request of this conversation, in arrival order, so each can be answered in any order and
 * nothing hides behind "N more waiting"; plus the Always allow confirm while it is open. No copy:
 * every word is chosen by the screen from `:ui:words`; server text (a question and its options) is
 * data. [focused] is the card a monitor/deep link opened the chat for (display only).
 */
public data class RequestSlotUi(
    val cards: ImmutableList<RequestCardUi> = persistentListOf(),
    val confirmAlways: AlwaysConfirmUi? = null,
    val sheet: QuestionSheetUi? = null,
    val focused: RequestId? = null,
) {
    /** One card alone (previews and tests). */
    public constructor(card: RequestCardUi?) : this(card?.let { persistentListOf(it) } ?: persistentListOf())

    /** The oldest card: whether the slot holds anything at all. */
    val card: RequestCardUi?
        get() = cards.firstOrNull()

    /** The card for [id], when it is on screen. */
    public fun cardFor(id: RequestId): RequestCardUi? = cards.firstOrNull { it.id == id }
}

/**
 * One request card. [waitingSinceMs] is when this phone first showed it (null until it is shown).
 */
public sealed interface RequestCardUi {
    public val id: RequestId
    public val waitingSinceMs: Long?
    public val state: CardState
    /**
     * Immutable contents of the request this frame displayed; absent only in hand-built previews.
     */
    public val captured: PendingRequest?

    /**
     * A permission ask. [ask] is the engine's wording data; [canAlwaysAllow] gates the quiet Always
     * allow action (`capabilities.persistentPermissionGrants && request.canAlwaysAllow`, plan 09
     * §5.3).
     */
    public data class Permission(
        override val id: RequestId,
        override val waitingSinceMs: Long?,
        override val state: CardState,
        val ask: AskView,
        val canAlwaysAllow: Boolean,
        override val captured: PendingRequest.Permission? = null,
        val invitation: Boolean = false,
        /** Why the Always allow invitation of this card could not be saved. */
        val invitationFailure: Failure? = null,
        /** The change a file ask would make, as the request states it; null for any other ask. */
        val change: PermissionChangeUi? = captured?.request?.let(PermissionChange::of),
        /** Why Auto-approve left this ask for the person (the folder limits); null: the card is the usual one. */
        val hold: HoldReason? = null,
    ) : RequestCardUi

    /**
     * A question. One prompt with one answer ([oneAnswer]) puts its [options] on the card and a tap
     * answers; with [custom] "Something else" opens a field ([other]). Longer questions show
     * "Answer", which opens the request sheet.
     */
    public data class Question(
        override val id: RequestId,
        override val waitingSinceMs: Long?,
        override val state: CardState,
        val title: String,
        val question: String,
        val options: ImmutableList<String> = persistentListOf(),
        val oneAnswer: Boolean,
        val custom: Boolean,
        val other: OtherAnswerUi? = null,
        override val captured: PendingRequest.Question? = null,
    ) : RequestCardUi
}

/**
 * The "Something else" field of a one-answer question; its text is kept per request while the card
 * waits.
 */
public data class OtherAnswerUi(val text: String) {
    val canSend: Boolean
        get() = text.isNotBlank()
}

/** Where the card's answer stands (the collapsed line after a tap, then the receipt; STATE-10). */
public sealed interface CardState {
    public data object Waiting : CardState

    /** Inside the 3 s hold: "Allowed · Undo". */
    public data class Held(val words: AnswerWords) : CardState

    public data class Sending(val words: AnswerWords) : CardState

    /** Left this phone; the card leaves when the request settles. "Sent" is never "Done". */
    public data class Sent(val words: AnswerWords) : CardState

    /** The server refused it: the card says so and offers Try again. */
    public data class NotAccepted(val words: AnswerWords) : CardState

    /** The run that asked was stopped: "No longer needed", then the card leaves (E06-S03). */
    public data object NoLongerNeeded : CardState
}

/** The words of the collapsed line, as a choice (the screen resolves it). */
public sealed interface AnswerWords {
    public data object Allowed : AnswerWords

    public data object AlwaysAllowed : AnswerWords

    public data object Rejected : AnswerWords

    public data object Dismissed : AnswerWords

    /** Denied with a reply: what the person asked it to do instead. */
    public data class RejectedWith(val note: String) : AnswerWords

    /** The chosen option or typed answer, as the person gave it. */
    public data class Chose(val answer: String) : AnswerWords
}

/**
 * The one confirm Always allow opens (plan 09 §5.3, owner decision 13B): it names what ([grant];
 * null = "these requests") and where (this project). Cancel, a dismissal or an answer that landed
 * meanwhile sends nothing.
 */
public data class AlwaysConfirmUi(
    val id: RequestId,
    val grant: AlwaysGrant?,
    val captured: PendingRequest.Permission? = null,
    val invitation: Boolean = false,
)

/**
 * The current request sheet and its retained per-request answers; disappearing or answered requests
 * close it.
 */
public data class QuestionSheetUi(
    val question: PendingQuestion,
    val drafts: ImmutableList<PromptDraft>,
    val canSend: Boolean,
)

/**
 * P-009: the cards the slot draws. While the slot folds away after its last card left, it keeps showing that card
 * (in its last state) instead of going blank in one frame. Plain bookkeeping, read once per composition.
 */
public class RequestSlotHold {
    private var last: List<RequestCardUi> = emptyList()

    public fun cards(now: List<RequestCardUi>): List<RequestCardUi> {
        if (now.isNotEmpty()) last = now
        return last
    }
}
