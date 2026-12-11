package io.github.eslamasabry.oc.ui.gate

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.toSize
import kotlin.math.abs

private const val LINK_PX = 1.5f // NV: Compose rounds an inline link's box to whole pixels

/**
 * NIGHT-01: [link] is the link Compose's text lays over a run of its words: it carries Compose's
 * [SemanticsProperties.LinkTestMarker] and sits exactly over one LinkAnnotation of its [text] parent's laid-out words.
 * Such a link is as tall as its line, like the words around it, so the 48 dp target rules (layout and align
 * gates) spare it and nothing else; a marker alone proves nothing.
 */
internal fun isComposeInlineLink(link: SemanticsNode, text: SemanticsNode?): Boolean {
    val layout = text?.takeIf { SemanticsProperties.LinkTestMarker in link.config }?.let { textLayoutOf(it) }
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

private fun textLayoutOf(node: SemanticsNode): TextLayoutResult? {
    val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return null
    val results = ArrayList<TextLayoutResult>()
    return if (action(results)) results.firstOrNull() else null
}
