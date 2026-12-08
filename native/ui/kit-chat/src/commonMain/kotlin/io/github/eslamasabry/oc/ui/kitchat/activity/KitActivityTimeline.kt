package io.github.eslamasabry.oc.ui.kitchat.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.design.type.TextTone
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTextKind
import io.github.eslamasabry.oc.ui.kit.foundation.kitConversationCap
import io.github.eslamasabry.oc.ui.kit.icon.KitIcon
import io.github.eslamasabry.oc.ui.kit.icon.KitIconSize
import io.github.eslamasabry.oc.ui.kit.icon.KitIcons
import io.github.eslamasabry.oc.ui.kit.theme.KitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTypography

/** One row of [KitActivityTimeline]; [key] is stable across updates. */
public sealed interface KitActivityItem {
    public val key: String
}

/** A group's quiet heading (the person's message it answers); null draws only a gap. */
@Immutable
public data class KitActivityHeading(override val key: String, val text: String?) : KitActivityItem

/**
 * One step: [actor] (strong) [verb] (quiet), then [subject] or [chip], [time] at the end. [lane] 0 is the main line;
 * [opensLane] branches a helper's lane out of it; [closesLanes] join back here: into this row's dot when it sits on the
 * main line, else from this row's dot down to the main line. [failed] turns the dot to the failure tone; [failure]
 * words a failure chip after [chip] ("checkout ran [./gradlew test] [Failed]"). [strong] is a name inside [verb] drawn
 * in the actor's strong weight ("handed “Set up the plans” to **checkout**").
 */
@Immutable
public data class KitActivityEvent(
    override val key: String,
    val lane: Int,
    val actor: String,
    val verb: String,
    val subject: String?,
    val chip: KitActivityChip?,
    val time: String?,
    val opensLane: Int? = null,
    val closesLanes: Set<Int> = emptySet(),
    val failed: Boolean = false,
    val failure: String? = null,
    val strong: String? = null,
) : KitActivityItem

/** A helper's words on its lane, folded to two lines. */
@Immutable
public data class KitActivityNote(override val key: String, val lane: Int, val text: String) : KitActivityItem

/** The chip that ends an event's words. */
public sealed interface KitActivityChip {
    /** A file: its icon and name (left to right), then +[added] −[removed] when known. */
    @Immutable
    public data class File(val name: String, val added: Int?, val removed: Int?) : KitActivityChip

    /** A command in mono, left to right. */
    @Immutable
    public data class Command(val text: String) : KitActivityChip

    /** A failure, in words ("Failed", "Failed, exit 1"): the failure tone on its pale fill. */
    @Immutable
    public data class Failure(val label: String) : KitActivityChip
}

/**
 * A conversation's Activity: a header ([title] strong, [subtitle] on one line, [count] at the end), then [items] on a
 * thin rail at the start side. The main line runs in the accent colour with a dot per event; a helper's lane curves
 * out of it, runs on through the rows and headings between, and curves back where it joins; a failed event's dot takes
 * the failure tone. Lanes mirror in right-to-left. Each event row: the lane's mark, the actor, the verb, then its
 * subject or chip, which wraps to the next line at a narrow width (never cut), and the time at the end. Takes ready
 * words only.
 *
 * States: rows only; a helper lane open, joined, or still open at the end; a failed step.
 * Text: frame (header, rows, time); reading (subjects, notes).
 * Cap: Conversation.
 */
@Composable
public fun KitActivityTimeline(
    title: String,
    subtitle: String?,
    count: String,
    items: List<KitActivityItem>,
    modifier: Modifier = Modifier,
) {
    val rails = remember(items) { railsOf(items) }
    Column(modifier.fillMaxWidth().widthIn(max = kitConversationCap()).testTag("kit-activity-timeline")) {
        Header(title, subtitle, count)
        items.forEachIndexed { i, item ->
            key(item.key) {
                val rail = rails[i]
                when (item) {
                    is KitActivityHeading -> Lined(rail) { HeadingWords(item.text) }
                    is KitActivityEvent -> Lined(rail) { EventWords(item, it) }
                    is KitActivityNote -> Lined(rail) { NoteBox(item.text) }
                }
            }
        }
    }
}

// ---- measures (dp) ----
private const val LINE_START = 7f
private const val LANE_STEP = 11f
private const val GUTTER = 36
private const val LINE_HEIGHT = 1.4f
private const val FSI = 0x2068
private const val PDI = 0x2069
private const val WORD_JOINER = 0x2060
private const val ZERO_WIDTH_SPACE = 0x200B

/** A space followed by a mark line breaking will not break before. */
private val NO_BREAK_BEFORE = Regex(" (?=[:;,.!?/\\])}])")
private const val DOT_RADIUS = 3.5f
private const val STROKE = 1.5f
private const val LANE_ALPHA = 0.85f
private const val MARK = 12
private const val MARK_DOT = 8f
private const val CHIP_CORNER = 6
private const val NOTE_CORNER = 12
private const val NOTE_LINES = 2

/** What the rail draws on one row: the main line above/below the dot, open lanes, a branch or a join. */
private data class Rail(
    val dot: Int?,
    val failed: Boolean,
    val mainAbove: Boolean,
    val mainBelow: Boolean,
    val above: Set<Int>,
    val below: Set<Int>,
    val opens: Int?,
    val closes: Set<Int>,
) {
    /** Lanes that end in this row's dot on the main line (the rest join from this row's own dot, below it). */
    val merged: Set<Int> get() = if (dot == 0) closes else emptySet()

    var row: LayoutCoordinates? = null
    var anchor: LayoutCoordinates? = null

    /**
     * A branch leaves the main line at the dot and settles on its lane by the row's end; a join is the mirror: into
     * the main line's dot from the row's top, or from a helper's own dot down to the main line.
     */
    fun DrawScope.joins(x: (Int) -> Float, color: Color, dotY: Float, stroke: Float) {
        fun curve(from: Offset, to: Offset) {
            val midY = (from.y + to.y) / 2f
            val path =
                Path().apply {
                    moveTo(from.x, from.y)
                    cubicTo(from.x, midY, to.x, midY, to.x, to.y)
                }
            drawPath(path, color, style = Stroke(width = stroke))
        }
        opens?.let { curve(Offset(x(0), dotY), Offset(x(it.coerceIn(1, LANES - 1)), size.height)) }
        for (l in merged) curve(Offset(x(l), 0f), Offset(x(0), dotY))
        for (l in closes - merged) curve(Offset(x(l), dotY), Offset(x(0), size.height))
    }

    /** Where the row's dot sits: level with the middle of its first line of words, else the row's middle. */
    fun dotY(height: Float): Float {
        val a = anchor?.takeIf { it.isAttached }
        val r = row?.takeIf { it.isAttached }
        return if (a != null && r != null) r.localPositionOf(a, Offset.Zero).y + a.size.height / 2f else height / 2f
    }
}

private fun railsOf(items: List<KitActivityItem>): List<Rail> {
    val first = items.indexOfFirst { it is KitActivityEvent }
    val last = items.indexOfLast { it is KitActivityEvent }
    val open = IntArray(LANES)
    fun lanes() = (1 until LANES).filter { open[it] > 0 }.toSet()
    return items.mapIndexed { i, item ->
        val event = item as? KitActivityEvent
        val above = lanes()
        event?.opensLane?.let { open[it.coerceIn(1, LANES - 1)]++ }
        val closes = event?.closesLanes.orEmpty().map { it.coerceIn(1, LANES - 1) }.toSet()
        for (l in closes) open[l] = maxOf(0, open[l] - 1)
        Rail(
            dot = event?.lane,
            failed = event?.failed == true,
            mainAbove = first in 0 until i && i <= last,
            mainBelow = first in 0..i && i < last,
            above = above,
            below = lanes(),
            opens = event?.opensLane,
            closes = closes,
        )
    }
}

private const val LANES = 3

/** One row with its piece of the rail drawn behind it, its words after the gutter. */
@Composable
private fun Lined(rail: Rail, content: @Composable (Modifier) -> Unit) {
    val colors = LocalKitColors.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Row(
        Modifier.fillMaxWidth()
            .onPlaced { rail.row = it }
            .drawBehind { drawRail(rail, colors, rtl) },
    ) {
        Spacer(Modifier.width(GUTTER.dp))
        Box(Modifier.weight(1f).padding(vertical = Space.S1.dp)) {
            content(Modifier.onPlaced { rail.anchor = it })
        }
    }
}

private fun DrawScope.drawRail(rail: Rail, colors: KitColors, rtl: Boolean) {
    fun x(lane: Int): Float = (LINE_START + lane * LANE_STEP).dp.toPx().let { if (rtl) size.width - it else it }
    val dotY = rail.dotY(size.height)
    val stroke = STROKE.dp.toPx()
    val main = colors.accent
    val lane = colors.accent.copy(alpha = colors.accent.alpha * LANE_ALPHA)
    if (rail.mainAbove) drawLine(main, Offset(x(0), 0f), Offset(x(0), dotY), stroke)
    if (rail.mainBelow) drawLine(main, Offset(x(0), dotY), Offset(x(0), size.height), stroke)
    val merged = rail.merged
    for (l in rail.above - merged) drawLine(lane, Offset(x(l), 0f), Offset(x(l), dotY), stroke)
    for (l in rail.below intersect rail.above) drawLine(lane, Offset(x(l), dotY), Offset(x(l), size.height), stroke)
    with(rail) { joins(::x, lane, dotY, stroke) }
    rail.dot?.let { d ->
        val ink = if (rail.failed) colors.attention else main
        drawCircle(ink, DOT_RADIUS.dp.toPx(), Offset(x(d.coerceIn(0, LANES - 1)), dotY))
    }
}

@Composable
private fun Header(title: String, subtitle: String?, count: String) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = Space.S3.dp),
        horizontalArrangement = Arrangement.spacedBy(Space.S2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KitText(title, role = TypeRole.RowTitle, kind = KitTextKind.Frame, maxLines = 1)
        Box(Modifier.weight(1f)) {
            if (subtitle != null) {
                KitText(
                    subtitle,
                    role = TypeRole.Secondary,
                    tone = TextTone.Secondary,
                    kind = KitTextKind.Frame,
                    ownDirection = true,
                )
            }
        }
        KitText(
            count,
            Modifier.testTag("kit-activity-count"),
            TypeRole.Secondary,
            TextTone.Secondary,
            KitTextKind.Frame,
        )
    }
}

@Composable
private fun HeadingWords(text: String?) {
    if (text == null) {
        Spacer(Modifier.size(Space.S2.dp))
    } else {
        KitText(
            text,
            Modifier.padding(top = Space.S3.dp),
            role = TypeRole.Label,
            tone = TextTone.Tertiary,
            kind = KitTextKind.Frame,
            ownDirection = true,
        )
    }
}

@Composable
private fun EventWords(event: KitActivityEvent, anchor: Modifier) {
    val colors = LocalKitColors.current
    val type = LocalKitTypography.current
    val strong = type.style(TypeRole.RowTitle).fontWeight

    // First-strong isolate ... pop directional isolate: the words take their own direction inside the sentence.
    fun isolated(words: String): String = "${Char(FSI)}$words${Char(PDI)}"
    // One sentence: the actor strong, the verb and its subject quiet; it wraps as words, never cut.
    val sentence =
        remember(event, colors, strong) {
            buildAnnotatedString {
                // A name or a subject in another script keeps its own direction (isolated), so a Latin command in
                // an Arabic sentence is not scrambled.
                val name = SpanStyle(color = colors.text1, fontWeight = strong)
                withStyle(name) { append(isolated(event.actor)) }
                val subject = event.subject
                withStyle<Unit>(SpanStyle(color = colors.text2)) {
                    append(" ")
                    append(event.verb)
                    if (subject != null) {
                        append(" ")
                        append(isolated(subject))
                    }
                }
                // A helper named inside the verb reads in the same strong weight as the actor.
                val named = event.strong.orEmpty()
                val at = if (named.isEmpty()) -1 else toAnnotatedString().text.lastIndexOf(named)
                if (at >= 0) addStyle(name, at, at + named.length)
            }
        }
    val body = type.style(TypeRole.Body)
    // The first line's height, so the mark (and the rail's dot, which follows it) sits level with the first line.
    val firstLine = with(LocalDensity.current) {
        (body.lineHeight.takeIf { it.isSp } ?: (body.fontSize * LINE_HEIGHT)).toDp()
    }
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
        Box(anchor.height(firstLine), contentAlignment = Alignment.Center) { LaneMark(event.lane) }
        Spacer(Modifier.width(Space.S2.dp))
        val time = event.time
        val flow = remember(time != null) { EventFlow(hasTime = time != null) }
        // The time holds only the first line's end; the sentence and its chips flow over the row's whole width.
        Layout(
            content = {
                if (time != null) {
                    KitText(
                        time,
                        Modifier.testTag("kit-activity-time"),
                        TypeRole.Body,
                        TextTone.Secondary,
                        KitTextKind.Frame,
                        maxLines = 1,
                        tabular = true,
                    )
                }
                // It reads in the app's direction, as the row does.
                BasicText(sentence, style = body)
                event.chip?.let { Chip(it) }
                event.failure?.let { Chip(KitActivityChip.Failure(it)) }
            },
            modifier = Modifier.weight(1f),
            measurePolicy = flow,
        )
    }
}

/**
 * An event's words as one flowing line (owner #59, small phones): the time sits at the end of the first line only;
 * each piece (the sentence, a chip) follows the last on its line, or starts the next line when it would not fit whole,
 * where it gets the row's whole width. So a chip's words wrap only when even a whole line is too short, and then at
 * spaces, never inside a word that fits a line.
 */
private class EventFlow(private val hasTime: Boolean) : MeasurePolicy {
    private class Piece(val placeable: Placeable, val x: Int, val line: Int)

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val width = constraints.maxWidth
        val gap = Space.S2.dp.roundToPx()
        val time = if (hasTime) measurables.first().measure(Constraints(maxWidth = width)) else null
        val firstLine = width - (time?.let { it.width + gap } ?: 0)
        val pieces = flow(measurables.drop(if (hasTime) 1 else 0), width, firstLine, gap)
        val heights = IntArray((pieces.maxOfOrNull { it.line } ?: 0) + 1)
        pieces.forEach { heights[it.line] = maxOf(heights[it.line], it.placeable.height) }
        val tops = IntArray(heights.size)
        for (i in 1 until heights.size) tops[i] = tops[i - 1] + heights[i - 1] + Space.S1.dp.roundToPx()
        fun y(p: Piece) = tops[p.line] + (heights[p.line] - p.placeable.height) / 2
        val timeY = pieces.firstOrNull()?.let(::y) ?: 0
        val height = maxOf(tops.last() + heights.last(), timeY + (time?.height ?: 0))
        return layout(width, height) {
            pieces.forEach { it.placeable.placeRelative(it.x, y(it)) }
            time?.placeRelative(width - time.width, timeY)
        }
    }

    /** Each piece after the last on its line, or on the next line when it would not fit whole; one that still wraps
     * takes its line to itself. */
    private fun flow(measurables: List<Measurable>, width: Int, firstLine: Int, gap: Int): List<Piece> {
        val out = ArrayList<Piece>()
        var line = 0
        var x = 0
        for (m in measurables) {
            val natural = m.maxIntrinsicWidth(Constraints.Infinity)
            if (x > 0 && x + gap + natural > room(line, width, firstLine)) {
                line++
                x = 0
            }
            val start = if (x > 0) x + gap else 0
            val room = room(line, width, firstLine) - start
            val placeable = m.measure(Constraints(maxWidth = room.coerceAtLeast(0)))
            out += Piece(placeable, start, line)
            x = start + placeable.width
            if (natural > room) {
                line++
                x = 0
            }
        }
        return out
    }

    private fun room(line: Int, width: Int, firstLine: Int): Int = if (line == 0) firstLine else width
}

/** The lane's small mark: one shape per lane, each in its own tone. */
@Composable
private fun LaneMark(lane: Int) {
    val colors = LocalKitColors.current
    val ink =
        when (lane) {
            0 -> colors.accent
            1 -> colors.partner
            else -> colors.success
        }
    Box(Modifier.size(MARK.dp).drawBehind {
        val r = size.minDimension / MARK_DOT
        val far = size.minDimension - r
        val mid = size.minDimension / 2f
        val dots =
            when (lane) {
                0 -> listOf(Offset(r, r), Offset(far, r), Offset(mid, mid), Offset(r, far), Offset(far, far))
                1 -> listOf(Offset(r, mid), Offset(mid, mid), Offset(far, mid), Offset(r, far), Offset(far, far))
                else -> listOf(Offset(mid, r), Offset(r, mid), Offset(far, mid), Offset(mid, far))
            }
        dots.forEach { drawCircle(ink, r, it) }
    })
}

@Composable
private fun Chip(chip: KitActivityChip) {
    val colors = LocalKitColors.current
    val shape = RoundedCornerShape(CHIP_CORNER.dp)
    val failure = chip is KitActivityChip.Failure
    val fill = if (failure) colors.attentionSurface else colors.hairline
    val type = LocalKitTypography.current

    // A long name or command is never cut (the owner's rule): it wraps inside its one chip, whole, at spaces or after
    // a slash; "./" holds to what follows it (an invisible word joiner, not spoken), so "./gradlew" stays whole.
    // Line breaking never breaks before ':' (or ';', ',', '.', '/') even after a space, which made
    // "./gradlew :feature:x" one unbreakable word: an invisible break opportunity after such a space gives it back.
    @Composable
    fun ChipWords(text: String, role: TypeRole) {
        val joined = text.replace("./", "./${Char(WORD_JOINER)}")
        val shown = joined.replace(NO_BREAK_BEFORE, " ${Char(ZERO_WIDTH_SPACE)}")
        BasicText(shown, style = type.style(role).copy(color = colors.text1))
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S1.dp)) {
        // A path or a command reads left to right in every language.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                // The chip gives way (its words wrap inside it); the counts after it keep their one line.
                Modifier.weight(1f, fill = false).testTag("kit-activity-chip").background(fill, shape)
                    .padding(horizontal = Space.S2.dp, vertical = Space.S1.dp / 2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (chip) {
                    is KitActivityChip.File -> {
                        KitIcon(KitIcons.file, size = KitIconSize.Tiny, tone = TextTone.Secondary)
                        Spacer(Modifier.width(Space.S1.dp))
                        ChipWords(chip.name, TypeRole.Body)
                    }
                    is KitActivityChip.Command -> ChipWords(chip.text, TypeRole.Mono)
                    is KitActivityChip.Failure ->
                        KitText(
                            chip.label,
                            role = TypeRole.Body,
                            tone = TextTone.Attention,
                            kind = KitTextKind.Frame,
                        )
                }
            }
            // +N −N belong to the file: they read left to right, on one line, right after it.
            val counts =
                (chip as? KitActivityChip.File)?.let { f ->
                    listOfNotNull(f.added?.let { "+$it" }, f.removed?.let { "−$it" }).joinToString(" ")
                }
            if (!counts.isNullOrEmpty()) {
                KitText(
                    counts,
                    role = TypeRole.Body,
                    tone = TextTone.Secondary,
                    kind = KitTextKind.Frame,
                    maxLines = 1,
                    tabular = true,
                )
            }
        }
    }
}

/** A helper's words: a soft rounded box under its last step, two lines at most. */
@Composable
private fun NoteBox(text: String) {
    val colors = LocalKitColors.current
    Box(
        Modifier.fillMaxWidth()
            .padding(top = Space.S1.dp, bottom = Space.S2.dp)
            .background(colors.hairline, RoundedCornerShape(NOTE_CORNER.dp))
            .padding(horizontal = Space.S4.dp, vertical = Space.S3.dp),
    ) {
        KitText(text, Modifier.testTag("kit-activity-note"), role = TypeRole.Body, maxLines = NOTE_LINES)
    }
}
