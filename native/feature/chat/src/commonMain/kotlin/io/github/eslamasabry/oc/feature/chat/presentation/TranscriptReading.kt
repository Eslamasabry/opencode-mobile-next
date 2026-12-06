package io.github.eslamasabry.oc.feature.chat.presentation

import io.github.eslamasabry.oc.core.domain.events.InterruptReason
import io.github.eslamasabry.oc.core.domain.events.RunOutcome
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.model.transcript.Part
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.engine.transcript.ledger.LedgerSnapshot
import io.github.eslamasabry.oc.engine.transcript.ledger.LedgerTurn
import io.github.eslamasabry.oc.engine.transcript.ledger.endsOnRefusal
import io.github.eslamasabry.oc.engine.transcript.turnfacts.BackgroundAgentResult
import io.github.eslamasabry.oc.engine.transcript.turnfacts.isCompactionLineLive
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.mutate
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.collections.immutable.toPersistentSet

/** The full server-authored thought or notice behind a lightweight engine row. */
public data class TranscriptDetailUi(
    val key: String,
    val part: Part,
    val retryCompaction: Boolean = false,
)

public sealed interface WorkEntryUi {
    public data class Step(val partId: String) : WorkEntryUi

    public data class Detail(val value: TranscriptDetailUi) : WorkEntryUi
}

/** One contiguous stretch of work entries between visible assistant texts. */
public data class WorkStretchUi(
    val key: String,
    val anchor: String?,
    val entries: List<WorkEntryUi>,
)

public data class TurnMetadataUi(
    val models: List<String>,
    val tokens: Long,
    val cost: Double,
    val latest: Boolean,
    /**
     * The footer's model words (Flutter transcript_turns.dart `_messageMeta`): named only when the turn ran on another
     * model than the turn before it, or changed model part-way ("Sonnet 4", "Sonnet 4 → Opus 4.1"); null otherwise.
     */
    val footerModel: String? = null,
    /** When the reply finished (its newest assistant message's end, else its start), for the footer's clock time. */
    val endedAtMs: Long? = null,
    /** How long it took, from the prompt being sent to [endedAtMs]; null when either time is unknown. */
    val tookMs: Long? = null,
    /**
     * D1 footer: the model that wrote the turn, named only when it is not the model of the conversation's newest reply
     * (the model in use now); null otherwise.
     */
    val otherModel: String? = null,
    /** The turn's own model id (`provider/model`), newest last; null when the server named none. */
    val model: String? = null,
)

public enum class TurnEndNote {
    Silent,
    Stopped,
    Failed,

    /** The server paused the reply after an hour with no new work; Continue picks it up (Flutter `inactivity`). */
    PausedInactive,

    /** The server restarted, so the reply stopped; Continue picks it up (Flutter `shutdown`). */
    StoppedServerRestart,

    /** A newer run took the reply's place. */
    Superseded,

    /**
     * B8: the run ended with the reply unfinished and no end was ever said (the server, or the phone's own server with
     * the app, stopped mid-run): Flutter `KitTurnPhase.interrupted`. Words had come: Continue picks the reply up.
     */
    CutOff,

    /** [CutOff] before any words came: the way on is to send the prompt again. */
    CutOffBeforeReply,

    /**
     * The person pressed Deny on the step that ended the reply and the agent stopped there (Flutter hides this inside
     * the step row; the surface says it in the row's own words, "You declined this").
     */
    Declined;

    /** The server's own stop, which says why in its own words instead of the generic "Stopped". */
    public val isServerStop: Boolean
        get() =
            this == PausedInactive ||
                this == StoppedServerRestart ||
                this == Superseded ||
                this == CutOff ||
                this == CutOffBeforeReply

    /** Whether the person can carry the reply on from where it stopped. */
    public val canContinue: Boolean
        get() = this == PausedInactive || this == StoppedServerRestart || this == CutOff

    /** Whether the way on is to send the newest prompt again (nothing of the reply came). */
    public val canSendAgain: Boolean
        get() = this == CutOffBeforeReply
}

/**
 * The reply's own stopped state, read as the transcript's footer reads it (an aborted message, or the error a stop
 * leaves): that footer already says "Stopped".
 */
private fun replyStopped(info: io.github.eslamasabry.oc.core.model.transcript.MessageInfo?): Boolean =
    info != null &&
        (info.errorKind == io.github.eslamasabry.oc.core.model.transcript.MessageErrorKind.Aborted ||
            StoppedSteps.isStopError(info.errorText))

/** How an interrupted run reads on the newest turn: a server stop names its reason; anything else stays "Stopped". */
internal fun stopNote(reason: io.github.eslamasabry.oc.core.domain.events.InterruptReason): TurnEndNote =
    when (reason) {
        io.github.eslamasabry.oc.core.domain.events.InterruptReason.Inactivity -> TurnEndNote.PausedInactive
        io.github.eslamasabry.oc.core.domain.events.InterruptReason.Shutdown -> TurnEndNote.StoppedServerRestart
        io.github.eslamasabry.oc.core.domain.events.InterruptReason.Superseded -> TurnEndNote.Superseded
        else -> TurnEndNote.Stopped
    }

public data class TranscriptReadingUi(
    val details: Map<String, TranscriptDetailUi> = emptyMap(),
    val hiddenPartKeys: Set<String> = emptySet(),
    val workEntries: Map<String, List<WorkEntryUi>> = emptyMap(),
    val metadata: Map<String, TurnMetadataUi> = emptyMap(),
    val endNotes: Map<String, TurnEndNote> = emptyMap(),
    /** Model and agent switches belong to the message details, never the transcript. */
    val switches: Map<String, List<TranscriptDetailUi>> = emptyMap(),
    /**
     * Review #13: the thoughts of a turn whose only work is thinking (no tool step), oldest first. Reasoning is work, so
     * such a turn still gets its one work line ("Thought"), drawn by its first thought's row; the later thoughts' rows
     * are hidden and sit inside that line.
     */
    val thoughtWork: Map<String, List<TranscriptDetailUi>> = emptyMap(),
    val stretches: Map<String, List<WorkStretchUi>> = emptyMap(),
)

/** Refusal check data for the last settled turn, evaluated in O(1) once the newest turn's prompt time is known. */
internal class RefusalCandidate(val turnId: String, val lastRecordedMs: Long)

/** Precomputed metadata variants of a settled turn so [TurnMetadataUi.otherModel] is projected in O(1). */
internal class SettledTurnMeta(val plain: TurnMetadataUi, val withOther: TurnMetadataUi) {
    fun forNewestModel(nowModel: String?): TurnMetadataUi {
        val own = plain.model
        return if (own != null && nowModel != null && own != nowModel) withOther else plain
    }
}

/** Settled persistent maps/sets that combine with the newest turn's contribution without copying settled entries. */
internal class SettledReadingMaps(
    val details: PersistentMap<String, TranscriptDetailUi>,
    val hiddenPartKeys: PersistentSet<String>,
    val workEntries: PersistentMap<String, List<WorkEntryUi>>,
    val metadata: PersistentMap<String, SettledTurnMeta>,
    val endNotes: PersistentMap<String, TurnEndNote>,
)

/** Settled secondary maps (switches, thought work, work stretches). */
internal class SettledReadingExtras(
    val switches: PersistentMap<String, List<TranscriptDetailUi>>,
    val thoughtWork: PersistentMap<String, List<TranscriptDetailUi>>,
    val stretches: PersistentMap<String, List<WorkStretchUi>>,
)

/** Reusable reading state for settled turns (`0 until settledCount`) before the newest turn. */
internal class SettledTranscriptReading(
    val token: Any,
    val maps: SettledReadingMaps,
    val extras: SettledReadingExtras,
    val lastRefusalCandidate: RefusalCandidate?,
    val lastModel: String?,
    val lastCompaction: Part?,
)

/** Per-turn reading context passed into [TranscriptReadingBuilder.readTurn]. */
private class TurnReadContext(
    val live: Boolean,
    val isLast: Boolean,
    val nextTurn: LedgerTurn?,
    val previousModel: String?,
    val run: RunReadFlags,
)

private class RunReadFlags(
    val busy: Boolean,
    val outcome: RunOutcome?,
    val idleSaid: Boolean,
    val newestCompaction: Part?,
) {
    companion object {
        val Settled: RunReadFlags = RunReadFlags(false, null, false, null)
    }
}

private class PartsReadAcc(val turnId: String, val hasTools: Boolean) {
    val details = ArrayList<Pair<String, TranscriptDetailUi>>()
    val detailMap = HashMap<String, TranscriptDetailUi>()
    val hidden = HashSet<String>()
    val entries = ArrayList<WorkEntryUi>()
    val stretches = if (hasTools) StretchAccumulator(turnId) else null
    var lastCompaction: Part? = null
}

/** Per-turn reading outputs before merging into the settled state or a full map. */
private class TurnReadingContribution(
    val parts: PartsReadResult,
    val switches: List<TranscriptDetailUi>,
    val metadata: TurnMetadataUi?,
    val lastModel: String?,
    val endNote: TurnEndNote?,
)

private class PartsReadResult(
    val details: List<Pair<String, TranscriptDetailUi>>,
    val hidden: List<String>,
    val workEntries: List<WorkEntryUi>?,
    val stretches: List<WorkStretchUi>?,
    val thoughtWork: List<TranscriptDetailUi>?,
    val lastCompaction: Part?,
)

/**
 * Flutter `_markFoldedWork`: only short passing words fold; explanations and the final words stay
 * visible. The live turn keeps the words where they happened. Full thoughts and notices are
 * retained for their own expansion.
 */
internal fun transcriptReading(
    snapshot: LedgerSnapshot,
    busy: Boolean,
    outcome: RunOutcome? = null,
    /** B8: the server said nothing runs ([io.github.eslamasabry.oc.feature.chat.world.TurnFeed.idleSaid]). */
    idleSaid: Boolean = false,
): TranscriptReadingUi {
    if (snapshot.turns.isEmpty()) return TranscriptReadingUi()
    val settled = TranscriptReadingBuilder.buildSettled(Unit, snapshot.turns, snapshot.turns.lastIndex)
    return TranscriptReadingBuilder.combine(
        settled,
        snapshot.turns[snapshot.turns.lastIndex],
        busy,
        outcome,
        idleSaid,
    )
}

internal object TranscriptReadingBuilder {
    /** Builds the reusable settled reading state for turns `0 until settledCount`. */
    fun buildSettled(
        token: Any,
        turns: List<LedgerTurn>,
        settledCount: Int,
    ): SettledTranscriptReading {
        val details = LinkedHashMap<String, TranscriptDetailUi>()
        val hidden = HashSet<String>()
        val work = LinkedHashMap<String, List<WorkEntryUi>>()
        val metadata = LinkedHashMap<String, SettledTurnMeta>()
        val endNotes = LinkedHashMap<String, TurnEndNote>()
        val switches = LinkedHashMap<String, List<TranscriptDetailUi>>()
        val thoughtWork = LinkedHashMap<String, List<TranscriptDetailUi>>()
        val stretches = LinkedHashMap<String, List<WorkStretchUi>>()
        var previousModel: String? = null
        var lastCompaction: Part? = null
        var lastCandidate: RefusalCandidate? = null
        for (turnIndex in 0 until settledCount) {
            val turn = turns[turnIndex]
            val nextTurn = if (turnIndex + 1 < settledCount) turns[turnIndex + 1] else null
            val ctx = TurnReadContext(false, false, nextTurn, previousModel, RunReadFlags.Settled)
            val contrib = readTurn(turn, ctx)
            for ((k, v) in contrib.parts.details) details[k] = v
            hidden += contrib.parts.hidden
            contrib.parts.workEntries?.let { work[turn.turnId] = it }
            contrib.parts.stretches?.let { stretches[turn.turnId] = it }
            switches[turn.turnId] = contrib.switches
            contrib.parts.thoughtWork?.let { thoughtWork[turn.turnId] = it }
            contrib.metadata?.let { plain ->
                val withOther =
                    plain.model?.let { plain.copy(otherModel = ReplyModelNames.fromId(it)) } ?: plain
                metadata[turn.turnId] = SettledTurnMeta(plain, withOther)
            }
            contrib.endNote?.let { endNotes[turn.turnId] = it }
            if (turnIndex == settledCount - 1) lastCandidate = ReadingEndNotes.refusalCandidateOf(turn)
            if (contrib.lastModel != null) previousModel = contrib.lastModel
            if (contrib.parts.lastCompaction != null) lastCompaction = contrib.parts.lastCompaction
        }
        return SettledTranscriptReading(
            token = token,
            maps =
                SettledReadingMaps(
                    details = details.toPersistentMap(),
                    hiddenPartKeys = hidden.toPersistentSet(),
                    workEntries = work.toPersistentMap(),
                    metadata = metadata.toPersistentMap(),
                    endNotes = endNotes.toPersistentMap(),
                ),
            extras =
                SettledReadingExtras(
                    switches = switches.toPersistentMap(),
                    thoughtWork = thoughtWork.toPersistentMap(),
                    stretches = stretches.toPersistentMap(),
                ),
            lastRefusalCandidate = lastCandidate,
            lastModel = previousModel,
            lastCompaction = lastCompaction,
        )
    }

    /** Combines cached settled reading with a fresh contribution for [newestTurn] in O(newest turn). */
    fun combine(
        settled: SettledTranscriptReading,
        newestTurn: LedgerTurn,
        busy: Boolean,
        outcome: RunOutcome?,
        idleSaid: Boolean,
    ): TranscriptReadingUi {
        val liveCompaction = lastCompactionIn(newestTurn)
        val newestCompaction = liveCompaction ?: settled.lastCompaction
        val ctx =
            TurnReadContext(
                busy,
                true,
                null,
                settled.lastModel,
                RunReadFlags(busy, outcome, idleSaid, newestCompaction),
            )
        val contrib = readTurn(newestTurn, ctx)
        val settledRetryKey = settledRetryKeyOf(busy, liveCompaction, settled.lastCompaction)
        val details =
            mergeDetails(settled.maps.details, contrib.parts.details, settledRetryKey, settled.lastCompaction)
        val hidden = mergeHidden(settled.maps.hiddenPartKeys, contrib.parts.hidden)
        val work = putIfNonNull(settled.maps.workEntries, newestTurn.turnId, contrib.parts.workEntries)
        val stretches = putIfNonNull(settled.extras.stretches, newestTurn.turnId, contrib.parts.stretches)
        val switches = settled.extras.switches.put(newestTurn.turnId, contrib.switches)
        val thoughtWork = putIfNonNull(settled.extras.thoughtWork, newestTurn.turnId, contrib.parts.thoughtWork)
        val endNotes =
            ReadingEndNotes.mergeEndNotes(
                settled.maps.endNotes,
                settled.lastRefusalCandidate,
                newestTurn,
                contrib.endNote,
            )
        val nowModel = contrib.lastModel ?: settled.lastModel
        val liveMeta = ReadingMetadata.withOtherModel(contrib.metadata, nowModel)
        val metadata = OverlayMetadataMap(settled.maps.metadata, newestTurn.turnId, liveMeta, nowModel)
        return TranscriptReadingUi(details, hidden, work, metadata, endNotes, switches, thoughtWork, stretches)
    }

    private fun settledRetryKeyOf(busy: Boolean, liveCompaction: Part?, settledCompaction: Part?): String? {
        val eligible = !busy && liveCompaction == null && isFailedCompaction(settledCompaction)
        return if (eligible) settledCompaction?.let { "notice:${it.messageId}/${it.id}" } else null
    }

    private fun mergeHidden(settled: PersistentSet<String>, live: List<String>): PersistentSet<String> =
        if (live.isEmpty()) settled else settled.mutate { it.addAll(live) }

    private fun <V> putIfNonNull(map: PersistentMap<String, V>, key: String, value: V?): PersistentMap<String, V> =
        if (value != null) map.put(key, value) else map

    private fun mergeDetails(
        settled: PersistentMap<String, TranscriptDetailUi>,
        live: List<Pair<String, TranscriptDetailUi>>,
        settledRetryKey: String?,
        settledCompaction: Part?,
    ): PersistentMap<String, TranscriptDetailUi> {
        if (live.isEmpty() && settledRetryKey == null) return settled
        return settled.mutate { out ->
            if (settledRetryKey != null) {
                val existing = out[settledRetryKey]
                if (existing != null && existing.part === settledCompaction) {
                    out[settledRetryKey] = existing.copy(retryCompaction = true)
                }
            }
            for ((k, v) in live) out[k] = v
        }
    }

    private fun lastCompactionIn(turn: LedgerTurn): Part? {
        var found: Part? = null
        for (m in turn.messages.asReversed()) {
            val hit = m.parts.asReversed().firstOrNull { it.type == PartType.Compaction }
            if (hit != null) {
                found = hit
                break
            }
        }
        return found
    }

    internal fun isFailedCompaction(part: Part?): Boolean =
        part != null && (part.noticeMetadata["kind"] ?: part.toolName) == "failed"

    private fun readTurn(turn: LedgerTurn, ctx: TurnReadContext): TurnReadingContribution {
        val assistants = turn.messages.filter { it.info.role == Role.Assistant }
        val endNote = ReadingEndNotes.turnEndNote(turn, assistants, ctx)
        val models = ReadingMetadata.turnModels(assistants)
        val metadata =
            if (!ctx.live && assistants.isNotEmpty()) {
                ReadingMetadata.turnMetadata(turn, assistants, models, ctx.previousModel, ctx.isLast)
            } else {
                null
            }
        val parts =
            turn.messages.flatMap { m ->
                m.parts.filter { p ->
                    m.info.role == Role.Assistant ||
                        p.type in setOf(PartType.Notice, PartType.Compaction, PartType.Switch)
                }
            }
        val switches =
            parts
                .filter { it.type == PartType.Switch }
                .map { TranscriptDetailUi("switch:${it.messageId}/${it.id}", it) }
        val partsResult = ReadingPartsHelper.readTurnParts(turn.turnId, parts, ctx)
        return TurnReadingContribution(partsResult, switches, metadata, models.lastOrNull(), endNote)
    }
}

private object ReadingPartsHelper {
    private val NOTICE_TYPES = setOf(PartType.Notice, PartType.Compaction, PartType.Switch)

    fun readTurnParts(turnId: String, parts: List<Part>, ctx: TurnReadContext): PartsReadResult {
        val cutoff = foldCutoff(parts)
        val acc = PartsReadAcc(turnId, parts.any { it.type == PartType.Tool })
        for ((index, part) in parts.withIndex()) {
            if (part.type == PartType.Compaction) acc.lastCompaction = part
            val identity = "${part.messageId}/${part.id}"
            if (part.type == PartType.Reasoning || part.type in NOTICE_TYPES) {
                recordDetail(part, identity, index == parts.lastIndex, ctx, acc)
            }
            classifyPart(part, identity, index < cutoff, ctx.live, acc)
        }
        return finishParts(parts, acc)
    }

    private fun classifyPart(
        part: Part,
        identity: String,
        beforeCutoff: Boolean,
        live: Boolean,
        acc: PartsReadAcc,
    ) {
        val foldedText = !live && beforeCutoff && part.type == PartType.Text && passingWords(part.text)
        val foldedNotice =
            !live && part.type == PartType.Notice && BackgroundAgentResult.fromPart(part) == null
        val foldedThought = acc.hasTools && part.type == PartType.Reasoning
        val shouldFold = acc.hasTools && (foldedText || foldedNotice || foldedThought)
        when {
            shouldFold -> {
                acc.hidden += identity
                val entry = WorkEntryUi.Detail(TranscriptDetailUi("work-detail:$identity", part))
                acc.entries += entry
                acc.stretches?.addDetail(entry, identity)
            }
            part.type == PartType.Tool -> {
                val entry = WorkEntryUi.Step(part.id)
                acc.entries += entry
                acc.stretches?.addStep(entry)
            }
            else -> acc.stretches?.onOther(part, identity, foldedText, acc.hidden)
        }
    }

    private fun foldCutoff(parts: List<Part>): Int {
        val lastWork = parts.indexOfLast { it.type == PartType.Tool || it.type == PartType.Reasoning }
        var cutoff = lastWork
        if (lastWork >= 0 && parts.drop(lastWork + 1).none { it.type == PartType.Text }) {
            cutoff = parts.indexOfLast { it.type == PartType.Text }
            while (cutoff > 0 && parts[cutoff - 1].type == PartType.Text) cutoff--
        }
        return cutoff
    }

    private fun recordDetail(
        part: Part,
        identity: String,
        isLastPart: Boolean,
        ctx: TurnReadContext,
        acc: PartsReadAcc,
    ) {
        val key = if (part.type == PartType.Reasoning) "thought:$identity" else "notice:$identity"
        val isRunningCompaction =
            part.type == PartType.Compaction && (isCompactionLineLive(part) || part.toolName == "running")
        if (isRunningCompaction && (!ctx.live || !isLastPart)) acc.hidden += identity
        val retry =
            !ctx.run.busy &&
                part === ctx.run.newestCompaction &&
                TranscriptReadingBuilder.isFailedCompaction(part)
        val detail = TranscriptDetailUi(key, part, retryCompaction = retry)
        acc.details += key to detail
        acc.detailMap[key] = detail
    }

    private fun finishParts(parts: List<Part>, acc: PartsReadAcc): PartsReadResult {
        var workEntries: List<WorkEntryUi>? = null
        var stretches: List<WorkStretchUi>? = null
        var thoughtWork: List<TranscriptDetailUi>? = null
        if (acc.hasTools) {
            workEntries = acc.entries
            val built = acc.stretches?.finish(acc.hidden).orEmpty()
            if (built.isNotEmpty()) stretches = built
        } else {
            val thoughts = parts.filter { it.type == PartType.Reasoning }
            if (thoughts.isNotEmpty()) {
                thoughtWork = thoughts.map { p -> acc.detailMap.getValue("thought:${p.messageId}/${p.id}") }
                thoughts.drop(1).forEach { p -> acc.hidden += "${p.messageId}/${p.id}" }
            }
        }
        return PartsReadResult(
            acc.details,
            acc.hidden.toList(),
            workEntries,
            stretches,
            thoughtWork,
            acc.lastCompaction,
        )
    }
}

private object ReadingEndNotes {
    fun turnEndNote(
        turn: LedgerTurn,
        assistants: List<MessageWithParts>,
        ctx: TurnReadContext,
    ): TurnEndNote? =
        when {
            ctx.live -> null
            ctx.isLast -> newestTurnEndNote(turn, assistants, ctx.run.outcome, ctx.run.idleSaid)
            ctx.nextTurn != null -> olderTurnEndNote(turn, assistants, ctx.nextTurn)
            else -> null
        }

    fun mergeEndNotes(
        settled: PersistentMap<String, TurnEndNote>,
        candidate: RefusalCandidate?,
        newestTurn: LedgerTurn,
        liveEndNote: TurnEndNote?,
    ): PersistentMap<String, TurnEndNote> {
        var out = settled
        if (candidate != null) {
            val sent = ReadingMetadata.promptCreatedMs(newestTurn)
            if (sent != null && candidate.lastRecordedMs <= sent) {
                out = out.put(candidate.turnId, TurnEndNote.Declined)
            }
        }
        if (liveEndNote != null) out = out.put(newestTurn.turnId, liveEndNote)
        return out
    }

    fun refusalCandidateOf(
        turn: LedgerTurn,
        assistants: List<MessageWithParts> = turn.messages.filter { it.info.role == Role.Assistant },
    ): RefusalCandidate? {
        val eligible =
            assistants.isNotEmpty() &&
                endsOnRefusal(turn) &&
                noWordsAfterLastStep(assistants) &&
                isPlainPromptTurn(turn)
        val last = if (eligible) ReadingMetadata.lastRecordedMs(turn) else Long.MIN_VALUE
        return if (last == Long.MIN_VALUE) null else RefusalCandidate(turn.turnId, last)
    }

    private fun olderTurnEndNote(
        turn: LedgerTurn,
        assistants: List<MessageWithParts>,
        nextTurn: LedgerTurn,
    ): TurnEndNote? {
        val candidate = refusalCandidateOf(turn, assistants)
        val sent = if (candidate != null) ReadingMetadata.promptCreatedMs(nextTurn) else null
        return if (candidate != null && sent != null && candidate.lastRecordedMs <= sent) {
            TurnEndNote.Declined
        } else {
            null
        }
    }

    private fun isPlainPromptTurn(turn: LedgerTurn): Boolean {
        val prompt =
            turn.messages.firstOrNull { m ->
                m.info.role == Role.User && m.parts.any { it.type == PartType.Text }
            }
        val command =
            prompt?.parts?.any { it.type == PartType.Text && it.text.trimStart().startsWith('/') } == true
        val compact = turn.messages.any { m -> m.parts.any { it.type == PartType.Compaction } }
        return prompt != null && !command && !compact
    }

    private fun newestTurnEndNote(
        turn: LedgerTurn,
        assistants: List<MessageWithParts>,
        outcome: RunOutcome?,
        idleSaid: Boolean,
    ): TurnEndNote? {
        if (!isPlainPromptTurn(turn)) return null
        val said = assistants.any { m -> m.parts.any { it.type == PartType.Text && it.text.isNotBlank() } }
        val isCutOff = idleSaid && cutOff(turn, assistants, outcome)
        val declined = !isCutOff && isDeclinedNewest(turn, assistants, outcome)
        val serverStop = serverStopNote(outcome)
        return when {
            declined -> TurnEndNote.Declined
            isCutOff -> if (said) TurnEndNote.CutOff else TurnEndNote.CutOffBeforeReply
            serverStop != null && said -> serverStop
            idleSaid && !said -> noWordsEndNote(assistants, outcome)
            else -> null
        }
    }

    private fun serverStopNote(outcome: RunOutcome?): TurnEndNote? =
        (outcome as? RunOutcome.Interrupted)?.let { stopNote(it.reason) }?.takeIf { it.isServerStop }

    private fun isDeclinedNewest(
        turn: LedgerTurn,
        assistants: List<MessageWithParts>,
        outcome: RunOutcome?,
    ): Boolean {
        val userStopped = outcome is RunOutcome.Interrupted && outcome.reason == InterruptReason.User
        return !userStopped && endsOnRefusal(turn) && noWordsAfterLastStep(assistants)
    }

    private fun noWordsEndNote(
        assistants: List<MessageWithParts>,
        outcome: RunOutcome?,
    ): TurnEndNote? {
        val tools = assistants.any { m -> m.parts.any { it.type == PartType.Tool } }
        val last = assistants.lastOrNull()?.info
        return when {
            outcome is RunOutcome.Interrupted ->
                stopNote(outcome.reason).takeUnless { it == TurnEndNote.Stopped && replyStopped(last) }
            last?.errorText != null -> null
            assistants.isEmpty() && outcome is RunOutcome.Failed -> TurnEndNote.Failed
            !tools && (assistants.isEmpty() || last?.time?.completedMs != null) -> TurnEndNote.Silent
            else -> null
        }
    }

}

private object ReadingMetadata {
    fun promptCreatedMs(turn: LedgerTurn): Long? =
        turn.messages
            .firstOrNull { m -> m.info.role == Role.User && m.parts.any { it.type == PartType.Text } }
            ?.info
            ?.time
            ?.createdMs

    fun lastRecordedMs(turn: LedgerTurn): Long {
        var last = Long.MIN_VALUE
        for (m in turn.messages) {
            if (m.info.role != Role.Assistant) continue
            last =
                maxOf(
                    last,
                    m.info.time?.createdMs ?: Long.MIN_VALUE,
                    m.info.time?.completedMs ?: Long.MIN_VALUE,
                )
            for (p in m.parts) {
                val tool = p.tool ?: continue
                last = maxOf(last, tool.startedAtMs ?: Long.MIN_VALUE, tool.completedAtMs ?: Long.MIN_VALUE)
            }
        }
        return last
    }
    fun turnModels(assistants: List<MessageWithParts>): List<String> =
        assistants
            .mapNotNull { m ->
                m.info.modelId
                    ?.takeIf { it.isNotBlank() }
                    ?.let { model ->
                        listOfNotNull(m.info.providerId?.takeIf { it.isNotBlank() }, model)
                            .joinToString("/")
                    }
            }
            .fold(mutableListOf<String>()) { out, label ->
                if (out.lastOrNull() != label) out.add(label)
                out
            }

    fun turnMetadata(
        turn: LedgerTurn,
        assistants: List<MessageWithParts>,
        models: List<String>,
        previousModel: String?,
        latest: Boolean,
    ): TurnMetadataUi {
        val changed = models.isNotEmpty() && (models.size > 1 || models.first() != previousModel)
        val replies = assistants.filter { isReply(it) }
        val ended =
            replies.mapNotNull { it.info.time?.completedMs }.maxOrNull()
                ?: replies.mapNotNull { it.info.time?.createdMs }.maxOrNull()
        val sent =
            turn.messages.firstOrNull { it.info.role == Role.User }?.info?.time?.createdMs
                ?: replies.mapNotNull { it.info.time?.createdMs }.minOrNull()
        return TurnMetadataUi(
            models = models,
            tokens = assistants.sumOf { it.info.tokens.total },
            cost = assistants.sumOf { it.info.cost },
            latest = latest,
            footerModel = if (changed) models.joinToString(" → ") { ReplyModelNames.fromId(it) } else null,
            endedAtMs = ended,
            tookMs = if (ended != null && sent != null && ended > sent) ended - sent else null,
            model = models.lastOrNull(),
        )
    }

    fun withOtherModel(meta: TurnMetadataUi?, nowModel: String?): TurnMetadataUi? {
        val own = meta?.model?.takeIf { nowModel != null && it != nowModel }
        return if (meta != null && own != null) meta.copy(otherModel = ReplyModelNames.fromId(own)) else meta
    }
}

/** O(1) immutable overlay of settled turn metadata with projected `otherModel` plus the newest turn's metadata. */
private class OverlayMetadataMap(
    private val settled: PersistentMap<String, SettledTurnMeta>,
    private val liveTurnId: String?,
    private val liveMeta: TurnMetadataUi?,
    private val nowModel: String?,
) : AbstractMap<String, TurnMetadataUi>() {
    private val hasLive: Boolean = liveTurnId != null && liveMeta != null
    private val shadowsSettled: Boolean = hasLive && settled.containsKey(liveTurnId)

    override val size: Int
        get() = settled.size + if (hasLive && !shadowsSettled) 1 else 0

    override fun containsKey(key: String): Boolean =
        (hasLive && key == liveTurnId) || settled.containsKey(key)

    override fun get(key: String): TurnMetadataUi? =
        if (hasLive && key == liveTurnId) liveMeta else settled[key]?.forNewestModel(nowModel)

    override val entries: Set<Map.Entry<String, TurnMetadataUi>>
        get() =
            object : AbstractSet<Map.Entry<String, TurnMetadataUi>>() {
                override val size: Int
                    get() = this@OverlayMetadataMap.size

                override fun iterator(): Iterator<Map.Entry<String, TurnMetadataUi>> =
                    OverlayMetadataIterator(settled.entries.iterator(), liveTurnId, liveMeta, nowModel)
            }

    private fun sameOverlay(other: OverlayMetadataMap): Boolean {
        val sameSettled = settled === other.settled && nowModel == other.nowModel
        return sameSettled && liveTurnId == other.liveTurnId && liveMeta == other.liveMeta
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is OverlayMetadataMap && sameOverlay(other)) || super.equals(other)

    override fun hashCode(): Int = super.hashCode()
}

private class OverlayMetadataIterator(
    private val settled: Iterator<Map.Entry<String, SettledTurnMeta>>,
    private val liveTurnId: String?,
    private val liveMeta: TurnMetadataUi?,
    private val nowModel: String?,
) : Iterator<Map.Entry<String, TurnMetadataUi>> {
    private var nextSettled: Map.Entry<String, TurnMetadataUi>? = null
    private var liveYielded: Boolean = liveTurnId == null || liveMeta == null

    init {
        advance()
    }

    private fun advance() {
        nextSettled = null
        while (settled.hasNext()) {
            val e = settled.next()
            if (e.key == liveTurnId && liveMeta != null) continue
            nextSettled = MapEntry(e.key, e.value.forNewestModel(nowModel))
            return
        }
    }

    override fun hasNext(): Boolean = nextSettled != null || !liveYielded

    override fun next(): Map.Entry<String, TurnMetadataUi> {
        val s = nextSettled
        if (s != null) {
            advance()
            return s
        }
        if (!liveYielded && liveTurnId != null && liveMeta != null) {
            liveYielded = true
            return MapEntry(liveTurnId, liveMeta)
        }
        throw NoSuchElementException()
    }
}

private class MapEntry<K, V>(override val key: K, override val value: V) : Map.Entry<K, V> {
    override fun equals(other: Any?): Boolean =
        other is Map.Entry<*, *> && key == other.key && value == other.value

    override fun hashCode(): Int = (key?.hashCode() ?: 0) xor (value?.hashCode() ?: 0)
}

/** Splits a turn's work entries into stretches between visible texts, dropping stretches without a tool step. */
private class StretchAccumulator(private val turnId: String) {
    private var anchor: String? = null
    private var entries = ArrayList<WorkEntryUi>()
    private var hidden = ArrayList<String>()
    private val stretches = ArrayList<WorkStretchUi>()

    fun addDetail(entry: WorkEntryUi.Detail, identity: String) {
        entries += entry
        hidden += identity
    }

    fun addStep(entry: WorkEntryUi.Step) {
        entries += entry
    }

    fun onOther(part: Part, identity: String, foldedText: Boolean, allHidden: MutableSet<String>) {
        if (part.type == PartType.Text && part.text.isNotBlank() && !foldedText) {
            flush(allHidden)
            anchor = identity
        }
    }

    fun finish(allHidden: MutableSet<String>): List<WorkStretchUi> {
        flush(allHidden)
        return stretches
    }

    private fun flush(allHidden: MutableSet<String>) {
        val firstStep = entries.firstOrNull { it is WorkEntryUi.Step } as? WorkEntryUi.Step
        if (firstStep == null) {
            allHidden.removeAll(hidden)
        } else {
            val first = stretches.isEmpty()
            val key = if (first) "work:$turnId" else "work:$turnId:${firstStep.partId}"
            stretches +=
                WorkStretchUi(
                    key = key,
                    anchor = if (first) null else anchor,
                    entries = entries.toList(),
                )
        }
        entries = ArrayList()
        hidden = ArrayList()
    }
}

/**
 * B8 (Flutter message_view.dart `looksCut`: a reply still unfinished in a turn that no longer runs, the server asked
 * and idle): the newest turn's reply was cut off before it finished. Nothing is running, as the server said after the
 * newest history was read (`idleSaid` in [transcriptReading]: "not known yet" or a failed status read never counts),
 * no end was seen here ([outcome] null: after a reopen, or a run that ended while this chat was closed), and the
 * newest model reply has no end of its own (no completion time, no finish reason, no error). OpenCode 2 keeps only
 * what was durable when its process died (the phone's server dies with a force-stopped app): the reply's shell, its
 * streamed words never come back. A turn that ended on the person's refusal is not cut off (W4: OpenCode 2 ends it as
 * an interruption too).
 */
private fun cutOff(
    turn: io.github.eslamasabry.oc.engine.transcript.ledger.LedgerTurn,
    assistants: List<io.github.eslamasabry.oc.core.model.transcript.MessageWithParts>,
    outcome: io.github.eslamasabry.oc.core.domain.events.RunOutcome?,
): Boolean {
    if (outcome != null) return false
    // A model reply names its model; a server notice, switch or compaction written as a message does not.
    val reply = assistants.lastOrNull { !it.info.modelId.isNullOrBlank() || !it.info.providerId.isNullOrBlank() }
    val info = reply?.info ?: return false
    // A finish reason ends a reply too: Codex keeps no completion time for a turn the person interrupted.
    if (info.time?.completedMs != null || info.finish != null || info.errorText != null || info.errorKind != null)
        return false
    // A reply that went on in words past the refused step (a refusal with a message lets the agent carry on) and was
    // then lost is cut off like any other; only a turn that stopped at the refusal is the person's answer.
    return !(io.github.eslamasabry.oc.engine.transcript.ledger.endsOnRefusal(turn) && noWordsAfterLastStep(assistants))
}

/** No words came after the turn's last tool step (so the reply did not go on past it and finish). */
private fun noWordsAfterLastStep(
    assistants: List<io.github.eslamasabry.oc.core.model.transcript.MessageWithParts>,
): Boolean {
    val parts = assistants.flatMap { it.parts }
    val lastTool = parts.indexOfLast { it.type == PartType.Tool }
    return parts.drop(lastTool + 1).none { it.type == PartType.Text && it.text.isNotBlank() }
}

private fun passingWords(text: String): Boolean {
    val words = text.trim()
    return words.isEmpty() ||
        (!words.contains('\n') &&
            !words.contains("```") &&
            (words.length <= 80 || words.endsWith(':') && words.length <= 200))
}

/** A message the agent itself wrote: it names a model, or carries a part that is not a notice, switch or compaction. */
private fun isReply(message: io.github.eslamasabry.oc.core.model.transcript.MessageWithParts): Boolean =
    message.info.modelId != null ||
        message.parts.any { it.type != PartType.Notice && it.type != PartType.Switch && it.type != PartType.Compaction }

private fun userStopEligible(
    turn: io.github.eslamasabry.oc.engine.transcript.ledger.LedgerTurn,
    endNote: TurnEndNote?,
): Boolean {
    if (endNote == TurnEndNote.Declined) return false
    val prompt =
        turn.messages.firstOrNull { m ->
            m.info.role == Role.User && m.parts.any { it.type == PartType.Text }
        }
    val compact = turn.messages.any { m -> m.parts.any { it.type == PartType.Compaction } }
    val command = prompt?.parts?.any { it.type == PartType.Text && it.text.trimStart().startsWith('/') } == true
    return prompt != null && !compact && !command
}

/**
 * Applies the app's own stop memory to the newest ended turn: a text-only reply cut by Stop that the server saved as
 * finished still reads Stopped in its foot, without duplicating an already aborted reply's footer.
 */
internal fun withPersonStop(
    reading: TranscriptReadingUi,
    snapshot: LedgerSnapshot,
    busy: Boolean,
    stoppedByPerson: Boolean,
): TranscriptReadingUi {
    val turn = if (busy || !stoppedByPerson) null else snapshot.turns.lastOrNull()
    if (turn == null || !userStopEligible(turn, reading.endNotes[turn.turnId])) return reading
    val last = turn.messages.lastOrNull { it.info.role == Role.Assistant }?.info
    val current = reading.endNotes
    val next =
        if (current is PersistentMap<String, TurnEndNote>) {
            if (replyStopped(last)) current.remove(turn.turnId)
            else current.put(turn.turnId, TurnEndNote.Stopped)
        } else {
            if (replyStopped(last)) current - turn.turnId
            else current + (turn.turnId to TurnEndNote.Stopped)
        }
    return if (next === current || next == current) reading else reading.copy(endNotes = next)
}
