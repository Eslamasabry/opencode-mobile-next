package io.github.eslamasabry.oc.ui.gate

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.toSize
import io.github.eslamasabry.oc.ui.design.generated.FlutterKitTokens
import io.github.eslamasabry.oc.ui.design.layout.Layout
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.gate.LayoutGuard.Finding
import io.github.eslamasabry.oc.ui.gate.LayoutGuard.Window
import io.github.eslamasabry.oc.ui.kit.foundation.KitEdge
import io.github.eslamasabry.oc.ui.kit.foundation.KitLayoutMarks
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

private const val SLACK = 0.5f // NV: sub-pixel slack in dp for rounding of layout positions
private const val GRID = 4f // NV: the spacing scale steps by 4 dp (Space.S1..S6 = 4..24)
private const val TARGET = 48f // F: kit-v2.md §8.3 "Touch targets stay 48 dp everywhere"
private const val SUBJECT = 48 // NV: characters of a node's words kept in a finding
private const val TITLE_EDGE = 1f // NV: titles within 1 dp share an edge
private const val CUT = 1f // NV: words lost when the laid-out paragraph exceeds its box by more than 1 dp
private const val LINK_PX = 1.5f // NV: Compose rounds an inline link's box to whole pixels
private val stepGap: Float = (Space.S6 * 2).toFloat() // NV: gaps past two S6 steps are page layout, not a spacing step
private val gutter: Float = FlutterKitTokens.GUTTER.toFloat()
private val controlEdge: Float = Space.S1.toFloat()

/** One semantics node with what the rules need to know about it. */
private class Item(val node: SemanticsNode, val ancestors: List<SemanticsNode>) {
    val config = node.config
    val bounds: Rect = node.boundsInWindow
    val text: Boolean = SemanticsProperties.Text in config && SemanticsProperties.EditableText !in config
    val tap: Boolean = SemanticsActions.OnClick in config
    val control: Boolean = tap || SemanticsProperties.EditableText in config || SemanticsActions.SetText in config
    val bleed: Boolean = config.getOrNull(KitLayoutMarks.Edge) == KitEdge.Bleed
    val chrome: Boolean = (ancestors + node).any { it.config.getOrNull(KitLayoutMarks.Edge) == KitEdge.Chrome }
    val sideScroll: Boolean = ancestors.any { SemanticsProperties.HorizontalScrollAxisRange in it.config }
    val visible: Boolean = bounds.width > SLACK && bounds.height > SLACK
    val button: Boolean = config.getOrNull(SemanticsProperties.Role) == Role.Button
    val pageRules: Boolean = !chrome && !sideScroll

    /**
     * NIGHT-01: the link Compose lays over a run of its parent's words (a LinkAnnotation): marked with Compose's
     * [SemanticsProperties.LinkTestMarker] and drawn exactly over one link of those words. Its height is the line's,
     * like the words around it, so it is held to every rule but the 48 dp target. A marker alone proves nothing.
     */
    val inlineLink: Boolean = isComposeInlineLink(node, ancestors.lastOrNull())

    /** Inside a sideways scroller that carries the kit's cue: a partial word at its edge is the cue, not a fault. */
    val cued: Boolean = ancestors.any { SemanticsProperties.HorizontalScrollAxisRange in it.config } &&
        (ancestors + node).any { KitLayoutMarks.ScrollCue in it.config }
}

/** One walk of [LayoutGuard]'s rules (native/docs/kit/LAYOUT-RULES.md) over one rendered tree at one window. */
internal class LayoutWalk(private val window: Window, roots: List<SemanticsNode>) {
    private val w: Float = window.w.toFloat()
    private val items = ArrayList<Item>()
    private val found = ArrayList<Finding>()

    init {
        fun collect(n: SemanticsNode, up: List<SemanticsNode>) {
            items += Item(n, up)
            n.children.forEach { collect(it, up + n) }
        }
        roots.forEach { collect(it, emptyList()) }
    }

    /** Every finding; [screen] adds the page rules (gutter, title edge) that a lone part cannot meet. */
    fun run(screen: Boolean, judgeCut: Boolean = screen): List<Finding> {
        if (window.compact) return fits(judgeCut)
        for (n in items.filter { it.visible && it.bounds.right > 0f && it.bounds.left < w }) {
            targets(n)
            truncation(n)
            if (window == Window.Tablet && !n.chrome) caps(n)
            if (screen && n.pageRules) edges(n)
            if (screen && window == Window.Phone && !n.chrome) contentEdge(n)
            floating(n)
        }
        spacing()
        if (screen) titleEdges()
        if (screen) twinRows()
        return found
    }

    /**
     * The compact windows' only question: do the words fit? A text slot may not end in "…" unless its kit part says
     * so, may not lose words without a sign, and may not be cut by a container or the window edge (`cut-off`); a row
     * that scrolls sideways must carry the kit's cue that there is more (`scroll-cue`). `cut-off` is judged on screens
     * only: a part gallery scene lays several parts out at a width of its own, which a small window rightly clips.
     */
    private fun fits(judgeCut: Boolean): List<Finding> {
        for (n in items.filter { it.visible && it.bounds.right > 0f && it.bounds.left < w }) {
            truncation(n)
            if (judgeCut) cutOff(n)
            restCut(n)
            scrollCue(n)
        }
        return found
    }

    /** A text node whose laid-out box is wider than what shows: a container or the window edge clips its words. */
    private fun cutOff(n: Item) {
        if (!n.text) return
        val lost = n.node.size.width - n.bounds.width
        if (lost > CUT && !n.cued) add(n, "cut-off", "${fmt(lost)} dp of its width is hidden by its container or the window edge")
    }

    /**
     * An item of a scroller that promises to rest whole ([KitLayoutMarks.RestsWhole]) that shows cut: a tab or chip a
     * fade thins out is still a label cut mid-word on the phone. Judged on parts and screens alike.
     */
    private fun restCut(n: Item) {
        if (!(n.text || n.tap)) return
        if (n.ancestors.none { KitLayoutMarks.RestsWhole in it.config }) return
        val lost = n.node.size.width - n.bounds.width
        if (lost > CUT) add(n, "rest-cut", "${fmt(lost)} dp of it is past the scroller's edge at rest")
    }

    /** A sideways scroller with more to show than fits must say so (a fade or a partial chip), see [KitLayoutMarks.ScrollCue]. */
    private fun scrollCue(n: Item) {
        val range = n.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) ?: return
        if (range.maxValue() > 0f && (n.ancestors + n.node).none { KitLayoutMarks.ScrollCue in it.config }) {
            add(n, "scroll-cue", "scrolls sideways (${fmt(range.maxValue())} dp more) with no cue that there is more")
        }
    }

    private fun add(item: Item, rule: String, detail: String) {
        found += Finding(window, rule, subjectOf(item.node), detail)
    }

    private fun targets(n: Item) {
        val size = n.node.size
        if (n.tap && !n.inlineLink && minOf(size.width, size.height) < TARGET - SLACK) {
            add(n, "small-target", "${size.width} x ${size.height} dp, needs 48")
        }
    }

    private fun truncation(n: Item) {
        val layout = if (n.text) layoutOf(n.node) else null
        if (layout == null) return
        val cut = (0 until layout.lineCount).any { layout.isLineEllipsized(it) }
        val allowed = n.config.getOrNull(KitLayoutMarks.MayTruncate) != null
        when {
            cut && !allowed -> add(n, "ellipsis", "ends in … and its kit part does not allow a cut")
            !cut && lost(layout) && !n.sideScroll -> add(n, "clipped", "words cut off with no ellipsis")
        }
    }

    private fun caps(n: Item) {
        val width = n.bounds.width
        val list = Layout.LIST_WIDTH + SLACK
        val rowTap = n.tap && n.bleed
        val buttonTap = n.tap && !n.bleed && n.button
        when {
            n.text && width > list -> add(n, "wide-text", "${fmt(width)} dp wide, list cap ${Layout.LIST_WIDTH}")
            rowTap && width > list -> add(n, "wide-row", "${fmt(width)} dp wide, list cap ${Layout.LIST_WIDTH}")
            buttonTap && width > Layout.CONTROL_MAX_WIDTH + SLACK ->
                add(n, "wide-control", "${fmt(width)} dp wide, control cap ${Layout.CONTROL_MAX_WIDTH}")
        }
    }

    private fun edges(n: Item) {
        val b = n.bounds
        val textOut = b.left < gutter - SLACK || b.right > w - gutter + SLACK
        val boxOut = b.left < controlEdge - SLACK || b.right > w - controlEdge + SLACK
        val box = n.control && !n.text && !n.bleed
        val at = "x ${fmt(b.left)}..${fmt(b.right)}"
        when {
            n.text && textOut -> add(n, "edge-text", "$at, gutter ${fmt(gutter)}..${fmt(w - gutter)}")
            box && boxOut -> add(n, "edge-tap", "$at, needs ${fmt(controlEdge)} dp from the edge")
        }
    }

    /**
     * Words the kit puts on the page's content edge (a bar's title, the line under it) start on the gutter, the edge
     * the transcript and the rows start on (E20-S08: a title past Back sat 48 dp further in). Phone only: a wider
     * window may centre its content.
     */
    private fun contentEdge(n: Item) {
        val slot = n.config.getOrNull(KitLayoutMarks.ContentEdge) ?: return
        if (abs(n.bounds.left - gutter) > TITLE_EDGE) {
            add(n, "content-edge", "$slot starts at x ${fmt(n.bounds.left)}, the page's words at ${fmt(gutter)}")
        }
    }

    /**
     * A floating panel the kit marks (a menu) fits inside the window and scrolls when it is longer (E20-S08: the
     * Go to menu's last item was cut at the bottom). Its laid-out box, not the clipped one, is checked.
     */
    private fun floating(n: Item) {
        val name = n.config.getOrNull(KitLayoutMarks.Floating) ?: return
        val at = n.node.positionInWindow
        val size = n.node.size
        val h = window.h.toFloat()
        val out = at.x < -CUT || at.y < -CUT || at.x + size.width > w + CUT || at.y + size.height > h + CUT
        if (out) add(n, "off-window", "$name at ${fmt(at.x)},${fmt(at.y)} size ${size.width} x ${size.height}")
    }

    /** Each words-or-control node and the nearest sibling below it that shares columns with it. */
    private fun spacing() {
        val byId = items.associateBy { it.node.id }
        for (parent in items) {
            val sorted = parent.node.children.mapNotNull { byId[it.id] }
                .filter { it.visible && (it.text || it.control) }
                .sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
            for (i in sorted.indices) {
                val a = sorted[i]
                val below = sorted.subList(i + 1, sorted.size).firstOrNull {
                    sharesColumns(a.bounds, it.bounds) && stacked(a.bounds, it.bounds) && !nested(a.bounds, it.bounds)
                }
                if (below != null) pair(a, below)
            }
        }
    }

    private fun pair(a: Item, c: Item) {
        val involvesControl = a.control || c.control
        val bothRows = a.bleed && c.bleed
        if (!involvesControl || bothRows) return
        val gap = c.bounds.top - a.bounds.bottom
        val above = subjectOf(a.node)
        val bothControls = a.control && c.control
        val noRow = !a.bleed && !c.bleed
        when {
            gap < -SLACK -> add(c, "overlap", "overlaps \"$above\" by ${fmt(-gap)} dp")
            gap < controlEdge - SLACK -> add(c, "tight", "${fmt(gap)} dp under \"$above\", needs ${Space.S1}")
            bothControls && noRow && gap <= stepGap && offGrid(gap) ->
                add(c, "off-scale", "${fmt(gap)} dp under \"$above\", not a spacing step")
        }
    }

    /** Rows of one list column (same list, same row box) start their titles on one edge. */
    private fun titleEdges() {
        val rows = items.filter { it.tap && it.bleed && it.visible && it.pageRules }
        val groups = rows.groupBy { r ->
            val list = r.ancestors.lastOrNull { isList(it) }
            Triple(list?.id ?: -1, round(r.bounds.left).toInt(), round(r.bounds.right).toInt())
        }
        for (members in groups.values) {
            val starts = members.mapNotNull { r -> titleStart(r)?.let { r to it } }
            if (starts.size < 2) continue
            val common = starts.groupingBy { round(it.second).toInt() }.eachCount().maxBy { it.value }.key
            starts.filter { abs(it.second - common) > TITLE_EDGE }.forEach { (r, x) ->
                add(r, "title-edge", "title starts at x ${fmt(x)}, the list's rows at x $common")
            }
        }
    }

    /**
     * A list never lists one thing twice (E20-S08: the project sheet showed a folder twice): two rows of one list
     * with the same words, title and supporting line alike, are reported.
     */
    private fun twinRows() {
        val rows = items.filter { it.tap && it.bleed && it.visible && it.pageRules }
        for (members in rows.groupBy { r -> r.ancestors.lastOrNull { isList(it) }?.id ?: -1 }.values) {
            for (twins in members.groupBy { wordsIn(it) }.filter { it.key.isNotBlank() && it.value.size > 1 }.values) {
                twins.drop(1).forEach { add(it, "twin-row", "listed ${twins.size} times in one list") }
            }
        }
    }

    /** Every line of words inside [row], in reading order. */
    private fun wordsIn(row: Item): String =
        items.filter { it.text && it.ancestors.any { a -> a.id == row.node.id } }
            .joinToString(" | ") { t -> t.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty() }

    /** The start (left, LTR) of the first line of words inside a row: the top-most text node, then the start-most. */
    private fun titleStart(row: Item): Float? =
        items.filter { it.text && it.visible && it.ancestors.any { a -> a.id == row.node.id } }
            .minWithOrNull(compareBy({ round(it.bounds.top) }, { it.bounds.left }))?.bounds?.left
}

private fun isList(n: SemanticsNode): Boolean =
    KitLayoutMarks.List in n.config || SemanticsProperties.CollectionInfo in n.config ||
        SemanticsProperties.VerticalScrollAxisRange in n.config

private fun sharesColumns(a: Rect, b: Rect): Boolean = minOf(a.right, b.right) - maxOf(a.left, b.left) > SLACK

/** [b] starts at or below [a]'s middle: under it, not beside it (a clear button centred on a field's words). */
private fun stacked(a: Rect, b: Rect): Boolean = b.top >= a.center.y

/** One box inside the other: a part drawn within a control (a clear button in a field), not a neighbour. */
private fun nested(a: Rect, b: Rect): Boolean {
    fun Rect.holds(o: Rect) =
        o.left >= left - SLACK && o.right <= right + SLACK && o.top >= top - SLACK && o.bottom <= bottom + SLACK
    return a.holds(b) || b.holds(a)
}

/**
 * Words lost without a sign: lines past maxLines dropped, a line wider than its box, or the lines taller than the
 * box, each by more than [CUT]. (`hasVisualOverflow` is not used: it compares the paragraph's constraint
 * width, not its words, with the box.)
 */
private fun lost(layout: TextLayoutResult): Boolean {
    val width = layout.size.width
    // A line's width, not its position: aligned words are placed across the constraint width, not the box.
    val wide = (0 until layout.lineCount).any { layout.getLineRight(it) - layout.getLineLeft(it) - width > CUT }
    return layout.multiParagraph.didExceedMaxLines || wide || layout.multiParagraph.height - layout.size.height > CUT
}

private fun offGrid(gap: Float): Boolean = abs(gap - round(gap / GRID) * GRID) > SLACK

/**
 * NIGHT-01: [link] is the link Compose's text lays over a run of its words: it carries Compose's
 * [SemanticsProperties.LinkTestMarker] and sits exactly over one LinkAnnotation of its [text] parent's laid-out words.
 * Such a link is as tall as its line, like the words around it, so the 48 dp target rules (here and in the align
 * gate) spare it and nothing else; a marker alone proves nothing.
 */
internal fun isComposeInlineLink(link: SemanticsNode, text: SemanticsNode?): Boolean {
    val layout = text?.takeIf { SemanticsProperties.LinkTestMarker in link.config }?.let { layoutOf(it) }
    return text != null && layout != null &&
        layout.drawsLinkOver(Rect(link.positionInWindow - text.positionInWindow, link.size.toSize()))
}

/** One LinkAnnotation of these words is drawn over [box] (the text's own px), within Compose's rounding. */
private fun TextLayoutResult.drawsLinkOver(box: Rect): Boolean {
    val words = layoutInput.text
    return words.getLinkAnnotations(0, words.length).any { range ->
        val drawn = getPathForRange(range.start, range.end).getBounds()
        val gaps = listOf(drawn.left - box.left, drawn.top - box.top, drawn.right - box.right) +
            (drawn.bottom - box.bottom)
        gaps.all { abs(it) <= LINK_PX }
    }
}

private fun layoutOf(node: SemanticsNode): TextLayoutResult? {
    val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return null
    val results = ArrayList<TextLayoutResult>()
    return if (action(results)) results.firstOrNull() else null
}

/** A node's words (its own or its first descendant's), else its description or test tag; digits folded to `#`. */
private fun subjectOf(node: SemanticsNode): String {
    fun words(n: SemanticsNode): String? {
        val own = n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
            ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
        return own?.takeIf { it.isNotBlank() } ?: n.children.firstNotNullOfOrNull { words(it) }
    }
    val raw = words(node) ?: node.config.getOrNull(SemanticsProperties.TestTag) ?: "(unnamed)"
    return raw.replace(Regex("\\d+"), "#").replace(Regex("\\s+"), " ").trim().take(SUBJECT)
}

private fun fmt(v: Float): String = String.format(Locale.ROOT, "%.1f", v) // NV: one decimal in a finding
