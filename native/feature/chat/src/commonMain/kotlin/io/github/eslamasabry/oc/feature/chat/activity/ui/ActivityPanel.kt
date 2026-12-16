package io.github.eslamasabry.oc.feature.chat.activity.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.feature.chat.activity.ActivityChip
import io.github.eslamasabry.oc.feature.chat.activity.ActivityRow
import io.github.eslamasabry.oc.feature.chat.activity.ActivityVerb
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.kit.foundation.KitSurfacePanel
import io.github.eslamasabry.oc.ui.kit.frame.kitPageScrollState
import io.github.eslamasabry.oc.ui.kit.text.kitLocalTime
import io.github.eslamasabry.oc.ui.kitchat.activity.KitActivityChip
import io.github.eslamasabry.oc.ui.kitchat.activity.KitActivityEvent
import io.github.eslamasabry.oc.ui.kitchat.activity.KitActivityHeading
import io.github.eslamasabry.oc.ui.kitchat.activity.KitActivityItem
import io.github.eslamasabry.oc.ui.kitchat.activity.KitActivityNote
import io.github.eslamasabry.oc.ui.kitchat.activity.KitActivityTimeline
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.chatActivityEventCount
import io.github.eslamasabry.oc.ui.words.res.chatActivityFailedExit
import io.github.eslamasabry.oc.ui.words.res.chatActivityHandedTo
import io.github.eslamasabry.oc.ui.words.res.chatActivityHandedToHelper
import io.github.eslamasabry.oc.ui.words.res.chatActivityHelper
import io.github.eslamasabry.oc.ui.words.res.chatActivityTitle
import io.github.eslamasabry.oc.ui.words.res.chatActivityVerbEdited
import io.github.eslamasabry.oc.ui.words.res.chatActivityVerbFetched
import io.github.eslamasabry.oc.ui.words.res.chatActivityVerbFinished
import io.github.eslamasabry.oc.ui.words.res.chatActivityVerbHandedOff
import io.github.eslamasabry.oc.ui.words.res.chatActivityVerbListed
import io.github.eslamasabry.oc.ui.words.res.chatActivityVerbRan
import io.github.eslamasabry.oc.ui.words.res.chatActivityVerbRead
import io.github.eslamasabry.oc.ui.words.res.chatActivityVerbSearched
import io.github.eslamasabry.oc.ui.words.res.chatActivityVerbSearchedWeb
import io.github.eslamasabry.oc.ui.words.res.chatActivityVerbUpdatedPlan
import io.github.eslamasabry.oc.ui.words.res.chatActivityVerbUsed
import io.github.eslamasabry.oc.ui.words.res.chatActivityVerbWrote
import io.github.eslamasabry.oc.ui.words.res.chatUiAgent
import io.github.eslamasabry.oc.ui.words.res.kitToolFailed
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A conversation's Activity (B-CHAT-ACT-007/008): "Activity", the conversation's [title] and how many events, then
 * [rows] on the kit's timeline, scrolling. Times read as the message timeline reads them ([kitLocalTime], against
 * [nowMs]). Not reachable from the app yet: nothing calls it but its tests and pictures.
 */
@Composable
internal fun ActivityPanel(title: String, rows: List<ActivityRow>, nowMs: Long, modifier: Modifier = Modifier) {
    val items = kitItems(rows, nowMs)
    val count = items.count { it is KitActivityEvent }
    Box(modifier.fillMaxWidth().verticalScroll(kitPageScrollState()).padding(Space.S2.dp)) {
        KitSurfacePanel {
            KitActivityTimeline(
                title = stringResource(Res.string.chatActivityTitle),
                subtitle = title.takeIf { it.isNotBlank() },
                count = pluralStringResource(Res.plurals.chatActivityEventCount, count, count),
                items = items,
            )
        }
    }
}

/**
 * The rows as the kit draws them. A helper that finished well has no row of its own: its lane runs on beside the
 * main line and merges into the main line's next step (the owner's reference); a helper that failed keeps its row,
 * with its failure chip.
 */
@Composable
private fun kitItems(rows: List<ActivityRow>, nowMs: Long): List<KitActivityItem> {
    val joining = LinkedHashSet<Int>()
    val out = ArrayList<KitActivityItem>()
    for (row in rows) {
        val quietJoin = row is ActivityRow.Event && row.verb == ActivityVerb.Finished && !row.failed
        if (quietJoin) {
            (row as ActivityRow.Event).closesLane?.let(joining::add)
        } else {
            val item = kitItem(row, nowMs)
            out += if (item is KitActivityEvent && item.lane == 0 && joining.isNotEmpty()) {
                item.copy(closesLanes = item.closesLanes + joining).also { joining.clear() }
            } else {
                item
            }
        }
    }
    return out
}

@Composable
private fun kitItem(row: ActivityRow, nowMs: Long): KitActivityItem =
    when (row) {
        is ActivityRow.Group -> KitActivityHeading(row.key, row.heading)
        is ActivityRow.Note -> KitActivityNote(row.key, row.lane, row.text)
        is ActivityRow.Event -> eventItem(row, nowMs)
    }

@Composable
private fun eventItem(row: ActivityRow.Event, nowMs: Long): KitActivityEvent {
    // A failed step keeps its file or command as its one chip; the failure chip follows it (lead 12-08).
    val chip =
        when (val c = row.chip) {
            is ActivityChip.File -> KitActivityChip.File(c.name, c.added, c.removed)
            is ActivityChip.Command -> KitActivityChip.Command(c.text)
            is ActivityChip.Failure -> subjectChip(row)
            null -> null
        }
    val task = row.subject.takeIf { row.verb == ActivityVerb.HandedOff }
    return KitActivityEvent(
        key = row.key,
        lane = row.lane,
        actor = actor(row),
        verb = if (task == null) verbWords(row.verb) else handedWords(task, row.helper),
        // A chip or the hand-off sentence already names the subject.
        subject = row.subject.takeIf { chip == null && task == null },
        chip = chip,
        time = row.timeMs?.let { kitLocalTime(it, nowMs) },
        opensLane = row.opensLane,
        closesLanes = setOfNotNull(row.closesLane),
        failed = row.failed,
        failure = (row.chip as? ActivityChip.Failure)?.let { failureWords(it) },
        strong = row.helper.takeIf { task != null },
    )
}

/** 'handed “Set up the plans” to checkout': the task quoted, the helper by its name (in the strong weight). */
@Composable
private fun handedWords(task: String, helper: String?): String =
    if (helper == null) {
        stringResource(Res.string.chatActivityHandedToHelper, isolated(task))
    } else {
        stringResource(Res.string.chatActivityHandedTo, isolated(task), isolated(helper))
    }

/** The words take their own direction inside the sentence (a Latin task in an Arabic one). */
private fun isolated(words: String): String = "${Char(FSI)}$words${Char(PDI)}"

private const val FSI = 0x2068
private const val PDI = 0x2069

/** The chip a failed step keeps: its command, or its file. */
private fun subjectChip(row: ActivityRow.Event): KitActivityChip? {
    val subject = row.subject ?: return null
    return when (row.verb) {
        ActivityVerb.Ran -> KitActivityChip.Command(subject)
        ActivityVerb.Read, ActivityVerb.Edited, ActivityVerb.Wrote -> KitActivityChip.File(subject, null, null)
        else -> null
    }
}

/** Who did the step: the main agent on lane 0 (its hand-off too), else the helper by its name. */
@Composable
private fun actor(row: ActivityRow.Event): String =
    when {
        row.lane == 0 -> stringResource(Res.string.chatUiAgent)
        else -> row.helper ?: stringResource(Res.string.chatActivityHelper)
    }

@Composable
private fun failureWords(chip: ActivityChip.Failure): String =
    chip.exitCode?.let { stringResource(Res.string.chatActivityFailedExit, it.toString()) }
        ?: stringResource(Res.string.kitToolFailed)

@Composable
private fun verbWords(verb: ActivityVerb): String =
    stringResource(
        when (verb) {
            ActivityVerb.Read -> Res.string.chatActivityVerbRead
            ActivityVerb.Listed -> Res.string.chatActivityVerbListed
            ActivityVerb.Searched -> Res.string.chatActivityVerbSearched
            ActivityVerb.Edited -> Res.string.chatActivityVerbEdited
            ActivityVerb.Wrote -> Res.string.chatActivityVerbWrote
            ActivityVerb.Ran -> Res.string.chatActivityVerbRan
            ActivityVerb.Fetched -> Res.string.chatActivityVerbFetched
            ActivityVerb.SearchedWeb -> Res.string.chatActivityVerbSearchedWeb
            ActivityVerb.HandedOff -> Res.string.chatActivityVerbHandedOff
            ActivityVerb.Finished -> Res.string.chatActivityVerbFinished
            ActivityVerb.UpdatedPlan -> Res.string.chatActivityVerbUpdatedPlan
            ActivityVerb.Used -> Res.string.chatActivityVerbUsed
        },
    )
