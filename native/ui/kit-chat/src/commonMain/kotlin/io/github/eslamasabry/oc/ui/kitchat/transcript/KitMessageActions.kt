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
import io.github.eslamasabry.oc.ui.kitchat.markdown.KitSelectionRegion
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.semantics
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.kit.foundation.kitConversationCap
import kotlin.math.roundToInt

/**
 * Reading content keeps its natural height and its own link/code interactions. A tap opens the message menu; the
 * reply's visible More button remains the discoverable twin. A hold on a row that has [words] (a settled prompt or
 * reply chunk; null while it streams) selects them where they stand (issue 163): while held the row shows its words in
 * [KitMessageSelection], its own selection, with the held word chosen and Copy and Quote in its menu; otherwise the
 * content draws as it is, links and all. Each row, and each chunk of a long reply, selects on its own. No control
 * surface or minimum button height is added to every streamed paragraph. The tap is recorded for the menu, so the
 * menu opens at this message, beside the finger (cut audit 2, finding 13).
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
    words: String? = null,
    content: @Composable () -> Unit,
) {
    val minTarget = LocalKitTokens.current.minTarget.dp
    // F4, option C: the menu opens on the message's own face (the prompt's bubble, or the reply's own block), not on
    // this full-width row, and the page dims around that face.
    val face = remember { KitMessageFace() }
    val tile = KitShapeId.Tile.shape()
    val placed = remember { TapPlace() }
    val wordsPlace = remember { TapPlace() }
    var heldAt by remember { mutableStateOf<Offset?>(null) }
    var holding by remember { mutableStateOf(false) }
    // The hold is the words' (the content's own box): a hold on the row beside them stays a plain press of the row.
    val hold =
        if (words == null) Modifier
        else Modifier.semantics { this[KitSelectionRegion] = Unit }
            .onPlaced { wordsPlace.coordinates = it }
            .messageHold(onFace = { at -> wordsPlace.window(at)?.let(face::holds) == true }) { at ->
                heldAt = wordsPlace.window(at)
                holding = true
            }
    Box(
        modifier
            .heightIn(min = minTarget)
            .kitEdge(KitEdge.Bleed)
            .messageTap(label, { holding = false; onOpen() }, face, placed),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.kitMessageContent(face, tile).then(hold)) {
            if (holding && words != null) {
                KitMessageSelection(words, heldAt, onDone = { holding = false }, Modifier.heldWordsFrame())
            } else {
                CompositionLocalProvider(LocalKitMessageFace provides face, content = content)
            }
        }
    }
}

/** A held row's words sit where a reply's words do: the page gutter, the reading cap and a reply row's gap. */
@Composable
private fun Modifier.heldWordsFrame(): Modifier =
    fillMaxWidth().widthIn(max = kitConversationCap()).padding(horizontal = Space.S4.dp, vertical = Space.S1.dp)

/**
 * A hold on the words: when it lands on the message's face ([onFace]: the prompt's bubble, the reply's block),
 * [onHold] gets where (the words' own px) and the rest of that touch is the hold's, so the row's tap does not also
 * open the menu. A hold beside the face stays a plain press of the row. No semantics action: the menu's Select text
 * is the hold's twin.
 */
@Composable
private fun Modifier.messageHold(onFace: (Offset) -> Boolean, onHold: (Offset) -> Unit): Modifier {
    val latest by rememberUpdatedState(onHold)
    val accepts by rememberUpdatedState(onFace)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (!accepts(held.position)) return@awaitEachGesture
            latest(held.position)
            held.consume()
            do {
                val event = awaitPointerEvent()
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

/**
 * The message's tap: it records the press (the row's box, where the finger landed, and the message's [face]) so the
 * menu opens on that face, then opens it. No hold: a hold belongs to the words' selection.
 */
@Composable
private fun Modifier.messageTap(label: String, onOpen: () -> Unit, face: KitMessageFace, placed: TapPlace): Modifier {
    val origin = LocalKitPressOrigin.current
    val observer = LocalKitTapObserver.current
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

/** Whether [window] (window px) lies on the message's face; true while the face is not placed yet. */
private fun KitMessageFace.holds(window: Offset): Boolean {
    val bounds = face()?.bounds ?: return true
    return bounds.contains(IntOffset(window.x.roundToInt(), window.y.roundToInt()))
}

/** Where the message row was last placed and where the last finger landed on it (its own px). */
private class TapPlace {
    var coordinates: LayoutCoordinates? = null
    var down: Offset? = null

    /** [local] (this part's own px) in window px, as the held field reads the hold. */
    fun window(local: Offset): Offset? = coordinates?.takeIf { it.isAttached }?.localToWindow(local)

    fun press(face: KitMessageFace): KitPress? {
        val c = coordinates?.takeIf { it.isAttached } ?: return null
        val box = c.boundsInWindow()
        val bounds =
            IntRect(box.left.roundToInt(), box.top.roundToInt(), box.right.roundToInt(), box.bottom.roundToInt())
        val point = down?.let { c.localToWindow(it) }?.let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) }
        return KitPress(bounds, point, owner = this, focus = face.face())
    }
}
