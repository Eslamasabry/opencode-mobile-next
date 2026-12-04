package io.github.eslamasabry.oc.ui.kitchat.transcript

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.tokens.KitShapeId
import io.github.eslamasabry.oc.ui.kit.foundation.KitEdge
import io.github.eslamasabry.oc.ui.kit.foundation.KitMessageFace
import io.github.eslamasabry.oc.ui.kit.foundation.KitPress
import io.github.eslamasabry.oc.ui.kit.foundation.LocalKitMessageFace
import io.github.eslamasabry.oc.ui.kit.foundation.LocalKitPressOrigin
import io.github.eslamasabry.oc.ui.kit.foundation.LocalKitTapObserver
import io.github.eslamasabry.oc.ui.kit.foundation.kitEdge
import io.github.eslamasabry.oc.ui.kit.foundation.kitMessageContent
import io.github.eslamasabry.oc.ui.kit.foundation.shape
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTokens
import io.github.eslamasabry.oc.ui.kitchat.markdown.KitMessageSelection
import kotlin.math.roundToInt

/**
 * Reading content keeps its natural height and its own link/code interactions. A tap opens the message menu; the
 * reply's visible More button remains the discoverable twin. A hold selects the words where they stand (issue 163):
 * the content is its own selection region ([KitMessageSelection]), so each message row, and each chunk of a long
 * reply, selects on its own. No control surface or minimum button height is added to every streamed paragraph. The
 * tap is recorded for the menu, so the menu opens at this message, beside the finger (cut audit 2, finding 13).
 *
 * The press area is the message's row: it runs the list's width (declared [KitEdge.Bleed], like every list row, so the
 * guard does not read it as a control touching the window edge and two stacked messages are not "tight"), and it is at
 * least the minimum target tall, so a one-line reply is as easy to tap as any button. The words keep their place at the
 * start of the row and the page gutter.
 *
 * Its menu opens on the message's face (F4, option C): a surface inside [content] that reports itself
 * (`kitMessageFace`, the prompt's bubble), else the content's own box; the page dims around that face.
 */
@Composable
public fun KitMessageActions(
    label: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val minTarget = LocalKitTokens.current.minTarget.dp
    // F4, option C: the menu opens on the message's own face (the prompt's bubble, or the reply's own block), not on
    // this full-width row, and the page dims around that face.
    val face = remember { KitMessageFace() }
    val tile = KitShapeId.Tile.shape()
    Box(
        modifier.heightIn(min = minTarget).kitEdge(KitEdge.Bleed).messageTap(label, onOpen, face),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.kitMessageContent(face, tile)) {
            CompositionLocalProvider(LocalKitMessageFace provides face) { KitMessageSelection(content = content) }
        }
    }
}

/**
 * The message's tap: it records the press (the row's box, where the finger landed, and the message's [face]) so the
 * menu opens on that face, then opens it. No hold: a hold belongs to the words' selection.
 */
@Composable
private fun Modifier.messageTap(label: String, onOpen: () -> Unit, face: KitMessageFace): Modifier {
    val origin = LocalKitPressOrigin.current
    val observer = LocalKitTapObserver.current
    val placed = remember { TapPlace() }
    return this
        .onPlaced { placed.coordinates = it }
        .pointerInput(placed) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.firstOrNull { it.changedToDownIgnoreConsumed() }?.let { placed.down = it.position }
                }
            }
        }
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClickLabel = label,
        ) {
            placed.press(face)?.let { press ->
                origin.record(press)
                observer?.acted(press.bounds)
            }
            onOpen()
        }
}

/** Where the message row was last placed and where the last finger landed on it (its own px). */
private class TapPlace {
    var coordinates: LayoutCoordinates? = null
    var down: Offset? = null

    fun press(face: KitMessageFace): KitPress? {
        val c = coordinates?.takeIf { it.isAttached } ?: return null
        val box = c.boundsInWindow()
        val bounds =
            IntRect(box.left.roundToInt(), box.top.roundToInt(), box.right.roundToInt(), box.bottom.roundToInt())
        val point = down?.let { c.localToWindow(it) }?.let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) }
        return KitPress(bounds, point, owner = this, focus = face.face())
    }
}
