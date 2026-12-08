package io.github.eslamasabry.oc.feature.chat.activity

import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.model.transcript.Part
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.core.model.transcript.ToolState
import io.github.eslamasabry.oc.core.model.transcript.ToolStatus
import io.github.eslamasabry.oc.engine.transcript.ledger.LedgerTurn
import io.github.eslamasabry.oc.engine.transcript.ledger.TurnLedger
import io.github.eslamasabry.oc.engine.transcript.turnfacts.BACKGROUND_TASK_METADATA_KEY
import io.github.eslamasabry.oc.engine.transcript.turnfacts.BackgroundTaskEnd
import io.github.eslamasabry.oc.engine.transcript.turnfacts.ToolFacts
import io.github.eslamasabry.oc.engine.transcript.turnfacts.ToolKind
import io.github.eslamasabry.oc.engine.transcript.turnfacts.ToolPhrase
import io.github.eslamasabry.oc.engine.transcript.turnfacts.backgroundTaskEnd
import io.github.eslamasabry.oc.engine.transcript.turnfacts.backgroundTaskEnded
import io.github.eslamasabry.oc.engine.transcript.turnfacts.backgroundTaskStarted
import io.github.eslamasabry.oc.engine.transcript.turnfacts.isBackgroundTaskNotice
import io.github.eslamasabry.oc.engine.transcript.turnfacts.toolFacts
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** What a row of the Activity timeline says the agent did (B-CHAT-ACT-001/006). */
internal enum class ActivityVerb {
    Read,
    Listed,
    Searched,
    Edited,
    Wrote,
    Ran,
    Fetched,
    SearchedWeb,
    HandedOff,
    Finished,
    UpdatedPlan,
    Used,
}

/** The chip at the end of an event row. */
internal sealed interface ActivityChip {
    /** A file by its name, with the lines it gained and lost when known. */
    data class File(val name: String, val added: Int?, val removed: Int?) : ActivityChip

    /** A command's first line. */
    data class Command(val text: String) : ActivityChip

    /** The step failed; [exitCode] when a command said so. Never the server's error words (B-CHAT-ACT-003). */
    data class Failure(val exitCode: Int?) : ActivityChip
}

/**
 * One row of a conversation's Activity timeline. Lane 0 is the main agent; a helper's steps sit on lane 1 or 2.
 */
internal sealed interface ActivityRow {
    val key: String

    /** One person's message: [heading] is the first words of it; null for the steps before the first message. */
    data class Group(override val key: String, val heading: String?) : ActivityRow

    /** One step. [opensLane]: a helper branches out here; [closesLane]: it joins back here. */
    data class Event(
        override val key: String,
        val lane: Int,
        val helper: String?,
        val verb: ActivityVerb,
        val subject: String?,
        val chip: ActivityChip?,
        val timeMs: Long?,
        val opensLane: Int?,
        val closesLane: Int?,
        val failed: Boolean,
    ) : ActivityRow

    /** A helper's final words, on its lane. */
    data class Note(override val key: String, val lane: Int, val text: String) : ActivityRow
}

/**
 * The Activity timeline of [turns] (B-CHAT-ACT-001..006), from what the chat already holds: one group per person's
 * message, one event per tool step oldest first; a helper's own steps come from [childMessages] (by its child
 * conversation id) and a helper sent to the background joins back only once its conversation is in [finishedChildren]
 * or its end notice arrives. Pure: no words, no clock.
 */
internal fun activityRows(
    turns: List<LedgerTurn>,
    childMessages: Map<String, List<MessageWithParts>> = emptyMap(),
    finishedChildren: Set<String> = emptySet(),
): List<ActivityRow> = ActivityBuilder(childMessages, finishedChildren).apply { turns.forEach(::turn) }.rows

private const val MAX_LANE = 2
private const val HEADING_WORDS = 6
private val WHITESPACE = Regex("\\s+")

/** A background helper whose lane stays open until its end notice names [callId] or [taskId]. */
private class OpenHelper(val lane: Int, val name: String?, val callId: String, val taskId: String?)

private class ActivityBuilder(
    private val childMessages: Map<String, List<MessageWithParts>>,
    private val finishedChildren: Set<String>,
) {
    val rows = ArrayList<ActivityRow>()
    private val laneUse = IntArray(MAX_LANE + 1)
    private val waiting = ArrayList<OpenHelper>()

    fun turn(turn: LedgerTurn) {
        val agentMessages = turn.messages.filter { it.info.role == Role.Assistant }
        if (agentMessages.any { m -> m.parts.any(::isStep) }) {
            rows += ActivityRow.Group(turn.turnId, if (turn.turnId == TurnLedger.HEAD) null else heading(turn))
        }
        agentMessages.forEach(::message)
    }

    /** Helpers called one after another in one message run at once: they all branch out first. */
    private fun message(m: MessageWithParts) {
        val launches = ArrayList<Part>()
        for (p in m.parts.filter { it.type == PartType.Tool && it.tool != null }) {
            when {
                toolFacts(p).kind == ToolKind.Task -> launches += p
                isBackgroundTaskNotice(p.toolName ?: "") -> {
                    helpers(m, launches)
                    noticeJoin(m, p)
                }
                else -> {
                    helpers(m, launches)
                    rows += step(m, p, 0, null)
                }
            }
        }
        helpers(m, launches)
    }

    private fun helpers(m: MessageWithParts, launches: MutableList<Part>) {
        val opened = launches.map { p -> p to openLane() }
        for ((p, lane) in opened) {
            val facts = toolFacts(p)
            rows +=
                ActivityRow.Event(
                    key = key(m, p),
                    lane = 0,
                    helper = helperName(facts),
                    verb = ActivityVerb.HandedOff,
                    subject = facts.subject,
                    chip = null,
                    timeMs = timeOf(p.tool, m),
                    opensLane = lane,
                    closesLane = null,
                    failed = false,
                )
        }
        opened.forEach { (p, lane) -> helperLane(m, p, lane) }
        launches.clear()
    }

    private fun helperLane(m: MessageWithParts, p: Part, lane: Int) {
        val tool = p.tool ?: return
        val facts = toolFacts(p)
        val name = helperName(facts)
        val child = facts.childSessionId
        for (cm in child?.let { childMessages[it] }.orEmpty()) {
            cm.parts.filter(::isStep).forEach { rows += step(cm, it, lane, name) }
        }
        val background = isBackground(tool)
        when {
            tool.status == ToolStatus.Pending || tool.status == ToolStatus.Running -> Unit
            background && child !in finishedChildren ->
                waiting += OpenHelper(lane, name, p.callId ?: p.id, backgroundTaskStarted(m, p)?.taskId)
            else -> {
                val failed = tool.status == ToolStatus.Error
                if (!failed) taskNote(tool.output)?.let { rows += ActivityRow.Note("${key(m, p)}/note", lane, it) }
                val time = if (background) null else tool.completedAtMs
                rows += finished("${key(m, p)}/finished", lane, name, time, failed)
            }
        }
    }

    /** A background task's end notice: no row of its own; the helper it names joins back here. */
    private fun noticeJoin(m: MessageWithParts, p: Part) {
        val ref = backgroundTaskEnded(p)
        val open =
            ref?.let {
                waiting.firstOrNull { w ->
                    (it.callId != null && it.callId == w.callId) || (it.taskId != null && it.taskId == w.taskId)
                }
            } ?: return
        waiting -= open
        val failed = p.tool?.let { backgroundTaskEnd(it.input) } == BackgroundTaskEnd.Failed
        rows += finished(key(m, p), open.lane, open.name, timeOf(p.tool, m), failed)
    }

    private fun finished(key: String, lane: Int, name: String?, timeMs: Long?, failed: Boolean): ActivityRow.Event {
        laneUse[lane] = maxOf(0, laneUse[lane] - 1)
        return ActivityRow.Event(
            key = key,
            lane = lane,
            helper = name,
            verb = ActivityVerb.Finished,
            subject = null,
            chip = if (failed) ActivityChip.Failure(null) else null,
            timeMs = timeMs,
            opensLane = null,
            closesLane = lane,
            failed = failed,
        )
    }

    private fun step(m: MessageWithParts, p: Part, lane: Int, helper: String?): ActivityRow.Event {
        val facts = toolFacts(p)
        val tool = p.tool ?: ToolState(ToolStatus.Completed)
        val verb = StepFacts.verbOf(facts.kind)
        val subject = StepFacts.subjectOf(facts, verb)
        val failure = StepFacts.failureOf(facts, tool)
        return ActivityRow.Event(
            key = key(m, p),
            lane = lane,
            helper = helper,
            verb = verb,
            subject = subject,
            chip = failure ?: StepFacts.chipOf(facts, tool, subject),
            timeMs = timeOf(p.tool, m),
            opensLane = null,
            closesLane = null,
            failed = failure != null,
        )
    }

    /** Lane 1, else 2; a third helper open at once shares lane 2. */
    private fun openLane(): Int {
        val lane = (1..MAX_LANE).firstOrNull { laneUse[it] == 0 } ?: MAX_LANE
        laneUse[lane]++
        return lane
    }
}

private fun key(m: MessageWithParts, p: Part): String = "${m.info.id}/${p.id}"

private fun isStep(p: Part): Boolean =
    p.type == PartType.Tool && p.tool != null && !isBackgroundTaskNotice(p.toolName ?: "")

private fun timeOf(tool: ToolState?, m: MessageWithParts): Long? = tool?.startedAtMs ?: m.info.time?.createdMs

private fun helperName(facts: ToolFacts): String? =
    facts.titleArgs.firstOrNull().takeIf { facts.phrase == ToolPhrase.AgentType }

/** The first line of the person's own words, at most [HEADING_WORDS] words. */
private fun heading(turn: LedgerTurn): String? {
    val words =
        turn.messages.firstOrNull()?.parts
            ?.firstOrNull { it.type == PartType.Text && !it.synthetic && it.text.isNotBlank() }
            ?.text?.trim()?.lineSequence()?.first()?.trim()?.split(WHITESPACE)
            ?: return null
    val cut = words.size > HEADING_WORDS
    return words.take(HEADING_WORDS).joinToString(" ") + if (cut) "…" else ""
}

/** Whether a helper's launch said it goes on in the background. */
private fun isBackground(tool: ToolState): Boolean =
    tool.metadata?.get(BACKGROUND_TASK_METADATA_KEY) is JsonObject ||
        (tool.input["background"] as? JsonPrimitive)?.booleanOrNull == true

/** A helper's final words, without OpenCode's result wrapper. */
private fun taskNote(output: String?): String? =
    output?.replace("<task_result>", "")?.replace("</task_result>", "")?.trim()?.takeIf { it.isNotEmpty() }

/** One step's verb, subject and chip, from its [ToolFacts] only (never the tool's name parsed again). */
private object StepFacts {
    private val FILE_KINDS = setOf(ToolKind.Read, ToolKind.Edit, ToolKind.Write, ToolKind.Patch)

    fun verbOf(kind: ToolKind): ActivityVerb =
        when (kind) {
            ToolKind.Read -> ActivityVerb.Read
            ToolKind.List -> ActivityVerb.Listed
            ToolKind.Glob, ToolKind.Grep -> ActivityVerb.Searched
            ToolKind.Edit, ToolKind.Patch -> ActivityVerb.Edited
            ToolKind.Write -> ActivityVerb.Wrote
            ToolKind.Shell -> ActivityVerb.Ran
            ToolKind.WebFetch -> ActivityVerb.Fetched
            ToolKind.WebSearch -> ActivityVerb.SearchedWeb
            ToolKind.Task -> ActivityVerb.HandedOff
            ToolKind.Todo, ToolKind.Plan -> ActivityVerb.UpdatedPlan
            else -> ActivityVerb.Used
        }

    fun subjectOf(facts: ToolFacts, verb: ActivityVerb): String? =
        when {
            facts.kind == ToolKind.Shell -> facts.subject?.trim()?.lineSequence()?.first()
            verb == ActivityVerb.Used -> facts.subject ?: facts.idWords.ifBlank { null }
            else -> facts.subject
        }

    /** A file chip for a read, edit or write that names its file; a command chip for a shell step. */
    fun chipOf(facts: ToolFacts, tool: ToolState, subject: String?): ActivityChip? =
        when {
            subject == null -> null
            facts.kind == ToolKind.Shell -> ActivityChip.Command(subject)
            facts.kind in FILE_KINDS -> {
                val diff = (tool.metadata?.get("diff") as? JsonPrimitive)?.takeIf { it.isString }?.content
                val known = facts.added != null || facts.removed != null || diff == null
                val (added, removed) = if (known) facts.added to facts.removed else diffCounts(diff.orEmpty())
                ActivityChip.File(subject, added, removed)
            }
            else -> null
        }

    /** A step that ended in an error, or a command that exited non-zero; a step still going has not failed. */
    fun failureOf(facts: ToolFacts, tool: ToolState): ActivityChip.Failure? {
        val exit = facts.exitCode?.takeIf { it != 0 }
        return when {
            tool.status == ToolStatus.Pending || tool.status == ToolStatus.Running -> null
            tool.status == ToolStatus.Error -> ActivityChip.Failure(exit)
            facts.kind == ToolKind.Shell && exit != null -> ActivityChip.Failure(exit)
            else -> null
        }
    }

    /** Lines added and removed inside a unified diff's hunks (never its `+++`/`---` headers); zero stays unknown. */
    fun diffCounts(diff: String): Pair<Int?, Int?> {
        var inHunk = false
        var added = 0
        var removed = 0
        for (line in diff.lineSequence()) {
            when {
                line.startsWith("@@") -> inHunk = true
                line.startsWith("diff ") -> inHunk = false
                !inHunk || line.startsWith("+++") || line.startsWith("---") -> Unit
                line.startsWith("+") -> added++
                line.startsWith("-") -> removed++
            }
        }
        return added.takeIf { it > 0 } to removed.takeIf { it > 0 }
    }
}
