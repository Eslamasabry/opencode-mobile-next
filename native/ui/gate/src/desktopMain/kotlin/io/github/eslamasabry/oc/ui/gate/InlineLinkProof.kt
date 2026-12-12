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
    val range = text?.let { t -> layout?.linkOver(Rect(originIn(t, link), link.size.toSize())) }
    return range?.let { layout?.layoutInput?.text?.text?.substring(it.start, it.end)?.trim() }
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
