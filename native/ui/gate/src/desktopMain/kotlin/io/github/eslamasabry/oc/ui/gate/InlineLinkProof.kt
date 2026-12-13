package io.github.eslamasabry.oc.ui.gate

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.toSize
import kotlin.math.abs

private const val LINK_PX = 1.5f // NV: Compose rounds an inline link's box to whole pixels

/** One link's words per laid-out line: the line's index to the left..right (the text's px) drawn on it. */
internal typealias LineRuns = Map<Int, ClosedFloatingPointRange<Float>>

/**
 * NIGHT-01: [link] is the link Compose's text lays over a run of its words: it carries Compose's
 * [SemanticsProperties.LinkTestMarker] and sits exactly over one LinkAnnotation of its [text] parent's laid-out words.
 * Such a link is as tall as its line, like the words around it, so the 48 dp target rules (layout, align, the part
 * matrix and the accessibility audit) spare it and nothing else; a marker alone proves nothing.
 */
internal fun isComposeInlineLink(link: SemanticsNode, text: SemanticsNode?): Boolean =
    composeInlineLinkWords(link, text) != null

/** The words of the proven inline link [link] ([isComposeInlineLink]), what a screen reader reads; else null. */
internal fun composeInlineLinkWords(link: SemanticsNode, text: SemanticsNode?): String? {
    val layout = text?.takeIf { SemanticsProperties.LinkTestMarker in link.config }?.let { textLayoutOf(it) }
    val range = if (text != null && layout != null) provenRange(link, text, layout) else null
    return range?.let { layout?.layoutInput?.text?.text?.substring(it.start, it.end)?.trim() }
}

/**
 * NIGHT-04: [a] and [b] are two proven inline links ([isComposeInlineLink]) of the same words [text], over two
 * different LinkAnnotations, that share at least one laid-out line and whose words are apart on every line they share.
 * Each link's box spans every line its words touch, so two such boxes overlap by the shared lines; yet Compose clips
 * each link's touch to its own words, so no point of one is a point of the other. Anything less proven is false.
 */
internal fun inlineLinksBeside(a: SemanticsNode, b: SemanticsNode, text: SemanticsNode?): Boolean {
    val layout = text?.let { textLayoutOf(it) }
    if (text == null || layout == null) return false
    val first = provenRange(a, text, layout)
    val second = provenRange(b, text, layout)
    return first != null && second != null && (first.start != second.start || first.end != second.end) &&
        runsApart(layout.lineRuns(first.start, first.end), layout.lineRuns(second.start, second.end))
}

/**
 * Two links' words per line ([lineRuns]): true when they share at least one line and on each shared line a gap stands
 * between the runs. Runs that touch or cross on any shared line are treated as a collision: false.
 */
internal fun runsApart(a: LineRuns, b: LineRuns): Boolean {
    val shared = a.keys intersect b.keys
    return shared.isNotEmpty() && shared.all { line ->
        val x = a.getValue(line)
        val y = b.getValue(line)
        x.endInclusive < y.start || y.endInclusive < x.start
    }
}

/** The LinkAnnotation of [text]'s words that the marked link [link] is drawn over, or null. */
private fun provenRange(
    link: SemanticsNode,
    text: SemanticsNode,
    layout: TextLayoutResult,
): AnnotatedString.Range<LinkAnnotation>? =
    layout.takeIf { SemanticsProperties.LinkTestMarker in link.config }
        ?.linkOver(Rect(originIn(text, link), link.size.toSize()))

/** Per laid-out line, the left..right (the text's px) of the words [start, end) drawn there; empty runs left out. */
private fun TextLayoutResult.lineRuns(start: Int, end: Int): LineRuns {
    if (end <= start) return emptyMap()
    return (getLineForOffset(start)..getLineForOffset(end - 1)).mapNotNull { line ->
        val from = maxOf(start, getLineStart(line))
        val to = minOf(end, getLineEnd(line))
        val drawn = if (to > from) getPathForRange(from, to).getBounds() else null
        drawn?.takeIf { it.width > 0f }?.let { line to it.left..it.right }
    }.toMap()
}

/**
 * [link]'s origin in [text]'s own px. Window positions carry every scaling layer above them (a capture drawn at 3x and
 * scaled by a third), while the link's size and the text's layout are unscaled: both are mapped back through [text].
 */
private fun originIn(text: SemanticsNode, link: SemanticsNode): Offset {
    val c = text.layoutInfo.coordinates
    return if (c.isAttached) {
        c.windowToLocal(link.positionInWindow) - c.windowToLocal(text.positionInWindow)
    } else {
        link.positionInWindow - text.positionInWindow
    }
}

/** The LinkAnnotation of these words drawn over [box] (the text's own px), within Compose's rounding. */
private fun TextLayoutResult.linkOver(box: Rect): AnnotatedString.Range<LinkAnnotation>? {
    val words = layoutInput.text
    return words.getLinkAnnotations(0, words.length).firstOrNull { range ->
        val drawn = getPathForRange(range.start, range.end).getBounds()
        val gaps = listOf(drawn.left - box.left, drawn.top - box.top, drawn.right - box.right) +
            (drawn.bottom - box.bottom)
        gaps.all { abs(it) <= LINK_PX }
    }
}

private fun textLayoutOf(node: SemanticsNode): TextLayoutResult? {
    val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return null
    val results = ArrayList<TextLayoutResult>()
    return if (action(results)) results.firstOrNull() else null
}
