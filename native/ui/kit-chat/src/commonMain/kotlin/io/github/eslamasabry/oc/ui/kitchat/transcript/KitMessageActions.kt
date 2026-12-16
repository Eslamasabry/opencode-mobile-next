package io.github.eslamasabry.oc.ui.kitchat.transcript

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setSelection
import androidx.compose.ui.semantics.requestFocus
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.tokens.KitShapeId
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.foundation.KitEdge
import io.github.eslamasabry.oc.ui.kit.foundation.KitMessageFace
import io.github.eslamasabry.oc.ui.kit.foundation.KitPress
import io.github.eslamasabry.oc.ui.kit.foundation.LocalKitMessageFace
import io.github.eslamasabry.oc.ui.kit.foundation.LocalKitPressOrigin
import io.github.eslamasabry.oc.ui.kit.foundation.LocalKitTapObserver
import io.github.eslamasabry.oc.ui.kit.foundation.kitEdge
import io.github.eslamasabry.oc.ui.kit.foundation.kitMessageContent
import io.github.eslamasabry.oc.ui.kit.foundation.shape
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTokens
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTypography
import io.github.eslamasabry.oc.ui.kitchat.markdown.InlineOverlayCallbacks
import io.github.eslamasabry.oc.ui.kitchat.markdown.InlineSelection
import io.github.eslamasabry.oc.ui.kitchat.markdown.InlineSelectionOverlay
import io.github.eslamasabry.oc.ui.kitchat.markdown.InlineTextRegistry
import io.github.eslamasabry.oc.ui.kitchat.markdown.KitSelectionHost
import io.github.eslamasabry.oc.ui.kitchat.markdown.KitSelectionRegion
import io.github.eslamasabry.oc.ui.kitchat.markdown.LocalKitInlineTexts
import io.github.eslamasabry.oc.ui.kitchat.markdown.LocalKitSelectionCopy
import io.github.eslamasabry.oc.ui.kitchat.markdown.LocalKitSelectionHost
import io.github.eslamasabry.oc.ui.kitchat.markdown.chosenInlineWords
import io.github.eslamasabry.oc.ui.kitchat.markdown.isInlineCopyShortcut
import io.github.eslamasabry.oc.ui.kitchat.markdown.wordRangeAt
import kotlin.math.roundToInt

/**
 * Reading content keeps its natural height and its own link/code interactions. A tap opens the message menu; the
 * reply's visible More button remains the discoverable twin. A hold on a row that has [words] (a settled prompt or
 * reply chunk; null while it streams) selects the held word in place against the original text layout (issue 163):
 * the bubble, attachments, links and row height never change, the highlight draws over the words, and a floating
 * Copy/Quote toolbar and draggable handles open over the selection. Each row, and each chunk of a long reply, selects
 * on its own.
 *
 * The press area is the message's row: it runs the list's width (declared [KitEdge.Bleed], like every list row, so the
 * guard does not read it as a control touching the window edge and two stacked messages are not "tight"), and it is at
 * least the minimum target tall, so a one-line reply is as easy to tap as any button. The words keep their place at the
 * start of the row and the page gutter.
 *
 * Its menu opens on the message's face (F4, option C): a surface inside [content] that reports itself
 * (`kitMessageFace`, the prompt's bubble), else the content's own box; the page dims around that face.
 */
@Suppress("LongParameterList") // composable part; rule retired for @Composable in the 3.0.1 rule-set review
@Composable
public fun KitMessageActions(
    label: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    words: String? = null,
    bubble: Boolean = false,
    content: @Composable () -> Unit,
) {
    val minTarget = LocalKitTokens.current.minTarget.dp
    val face = remember { KitMessageFace() }
    val tile = KitShapeId.Tile.shape()
    val placed = remember { TapPlace() }
    val wordsPlace = remember { TapPlace() }
    val inlineTexts = remember { InlineTextRegistry() }
    val host = LocalKitSelectionHost.current
    val env = rememberInlineEnv(inlineTexts, face, tile, wordsPlace)
    val state = remember(words, host) { InlineSelectionState(host) }
    DisposableEffect(state) { onDispose { state.release() } }
    // A row holding a selection takes focus, so its copy shortcut reaches it; at rest it is no focus stop at all.
    val focus = remember { FocusRequester() }
    val selecting = words != null && state.active != null
    LaunchedEffect(selecting) { if (selecting) focus.requestFocus() }
    val hold = if (words == null) Modifier else Modifier.inlineSelectionHost(words, state, env, focus)
    Box(
        modifier
            .heightIn(min = minTarget)
            .kitEdge(if (bubble) KitEdge.Chrome else KitEdge.Bleed)
            .messageTap(
                label = label,
                onOpen = {
                    if (state.active != null) state.dismiss()
                    else {
                        host?.clear()
                        onOpen()
                    }
                },
                face = face,
                placed = placed,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.kitMessageContent(face, tile).then(hold)) {
            CompositionLocalProvider(
                LocalKitMessageFace provides face,
                LocalKitInlineTexts provides inlineTexts,
                content = content,
            )
        }
        val sel = state.active
        if (sel != null && words != null) {
            InlineSelectionOverlay(
                selection = sel,
                faceOrigin = { env.faceOrigin(sel) },
                fullWords = words,
                callbacks = InlineOverlayCallbacks(state::updateRange, state::setDragging, state::dismiss),
            )
        }
    }
}

private const val HIGHLIGHT_ALPHA = 0.28f

private class InlineSelectionState(private val host: KitSelectionHost?) {
    var active by mutableStateOf<InlineSelection?>(null)
    private var anchorRange = TextRange.Zero
    private val clearMine: () -> Unit = { active = null }

    fun activate(selection: InlineSelection, anchor: TextRange) {
        host?.claim(clearMine)
        anchorRange = anchor
        active = selection
    }

    fun dragTo(localInRow: Offset, env: InlineResolveEnv) {
        val cur = active ?: return
        val win = env.wordsPlace.window(localInRow) ?: return
        val local = win - cur.origin { env.faceOrigin(cur) }
        val dragged = wordRangeAt(cur.text, cur.layout, local)
        val next = TextRange(minOf(anchorRange.min, dragged.min), maxOf(anchorRange.max, dragged.max))
        active = cur.copy(range = next, showToolbar = false)
    }

    fun endDrag() {
        active = active?.copy(showToolbar = true)
    }

    fun updateRange(range: TextRange) {
        active = active?.copy(range = range)
    }

    fun setDragging(dragging: Boolean) {
        active = active?.copy(showToolbar = !dragging)
    }

    fun dismiss() {
        clearMine()
        host?.release(clearMine)
    }

    fun release() {
        host?.release(clearMine)
    }
}

private class MeasureEnv(
    val measurer: TextMeasurer,
    val promptStyle: TextStyle,
    val density: Density,
    val direction: LayoutDirection,
    val highlight: Color,
)

@Composable
private fun rememberInlineEnv(
    inlineTexts: InlineTextRegistry,
    face: KitMessageFace,
    tile: Shape,
    wordsPlace: TapPlace,
): InlineResolveEnv {
    val colors = LocalKitColors.current
    val promptStyle =
        LocalKitTypography.current
            .style(TypeRole.Body)
            .copy(color = colors.text1, textDirection = TextDirection.Content)
    val measure =
        MeasureEnv(
            measurer = rememberTextMeasurer(),
            promptStyle = promptStyle,
            density = LocalDensity.current,
            direction = LocalLayoutDirection.current,
            highlight = colors.accent.copy(alpha = HIGHLIGHT_ALPHA),
        )
    return InlineResolveEnv(inlineTexts, face, tile, wordsPlace, measure)
}

@Composable
private fun Modifier.inlineSelectionHost(
    words: String,
    state: InlineSelectionState,
    env: InlineResolveEnv,
    focus: FocusRequester,
): Modifier {
    val copyAction = LocalKitSelectionCopy.current
    return this
        .selectionSemantics(state.active, onFocus = { focus.requestFocus() }) { start, end ->
            val base = state.active ?: env.resolve(words, null) ?: return@selectionSemantics false
            val s = start.coerceIn(0, base.text.length)
            val e = end.coerceIn(0, base.text.length)
            val range = TextRange(s, e)
            state.activate(base.copy(range = range, showToolbar = true), range)
            true
        }
        .onPreviewKeyEvent { event ->
            val sel = state.active
            val copies =
                sel != null && copyAction != null && event.type == KeyEventType.KeyDown && event.isInlineCopyShortcut()
            if (copies) {
                copyAction?.run?.invoke(chosenInlineWords(sel!!, words))
                state.dismiss()
            }
            copies
        }
        .focusRequester(focus)
        .focusProperties { canFocus = state.active != null }
        .focusTarget()
        .onPlaced { env.wordsPlace.coordinates = it }
        .messageHold(
            onFace = { at -> env.wordsPlace.window(at)?.let(env.face::holds) == true },
            onStart = { at ->
                val started = env.resolve(words, env.wordsPlace.window(at)) ?: return@messageHold false
                // The toolbar waits for the finger to lift: it appears once, never shown, hidden and shown again.
                state.activate(started.copy(showToolbar = false), started.range)
                true
            },
            onDrag = { at -> state.dragTo(at, env) },
            onEnd = state::endDrag,
        )
        .drawSelectionHighlight(state.active, env)
}

private fun Modifier.drawSelectionHighlight(active: InlineSelection?, env: InlineResolveEnv): Modifier =
    drawWithContent {
        drawContent()
        val sel = active ?: return@drawWithContent
        if (sel.range.collapsed) return@drawWithContent
        val boxOrigin = env.wordsPlace.window(Offset.Zero) ?: return@drawWithContent
        val start = sel.range.min.coerceIn(0, sel.text.length)
        val end = sel.range.max.coerceIn(start, sel.text.length)
        if (end <= start) return@drawWithContent
        val delta = sel.origin { env.faceOrigin(sel) } - boxOrigin
        translate(delta.x, delta.y) {
            drawPath(sel.layout.getPathForRange(start, end), env.measure.highlight)
        }
    }

/**
 * The words' selection for assistive tools and tests: the chosen range, setting it, and asking for focus (taken
 * once a selection is active; the request is answered at rest too, as a text field answers it).
 */
private fun Modifier.selectionSemantics(
    active: InlineSelection?,
    onFocus: () -> Unit,
    onSet: (Int, Int) -> Boolean,
): Modifier = semantics {
    this[KitSelectionRegion] = Unit
    if (active != null) this[SemanticsProperties.TextSelectionRange] = active.range
    requestFocus {
        onFocus()
        true
    }
    setSelection { start, end, _ -> onSet(start, end) }
}

private class InlineResolveEnv(
    val inlineTexts: InlineTextRegistry,
    val face: KitMessageFace,
    val tile: Shape,
    val wordsPlace: TapPlace,
    val measure: MeasureEnv,
) {
    fun resolve(words: String, windowAt: Offset?): InlineSelection? {
        val slot = if (windowAt != null) inlineTexts.hit(windowAt) else inlineTexts.firstPlaced()
        val slotLayout = slot?.layout
        val slotCoords = slot?.coordinates?.takeIf { it.isAttached }
        if (slot != null && slotLayout != null && slotCoords != null) {
            val origin = slotCoords.localToWindow(Offset.Zero)
            val range =
                if (windowAt != null) wordRangeAt(slot.text, slotLayout, windowAt - origin)
                else TextRange(0, slot.text.length)
            return InlineSelection(slot.text, slotLayout, slot, origin, range, showToolbar = true)
        }
        return measureFallback(words, windowAt)
    }

    private fun measureFallback(words: String, windowAt: Offset?): InlineSelection? {
        val focus = face.face()
        val isBubble = focus != null && focus.shape != tile
        val origin: Offset
        val laid: TextLayoutResult
        if (isBubble) {
            val padH = with(measure.density) { Space.S3.dp.roundToPx() }
            val padV = with(measure.density) { BUBBLE_PADDING_VERTICAL.dp.roundToPx() }
            val maxW = (focus.bounds.width - 2 * padH).coerceAtLeast(1)
            laid = measureWords(words, maxW)
            val x =
                if (measure.direction == LayoutDirection.Rtl) focus.bounds.right - padH - laid.size.width
                else focus.bounds.left + padH
            origin = Offset(x.toFloat(), (focus.bounds.top + padV).toFloat())
        } else {
            val box = wordsPlace.coordinates?.takeIf { it.isAttached }?.boundsInWindow() ?: return null
            laid = measureWords(words, box.width.roundToInt().coerceAtLeast(1))
            origin = Offset(box.left, box.top)
        }
        val range =
            if (windowAt != null) wordRangeAt(words, laid, windowAt - origin)
            else TextRange(0, words.length)
        return InlineSelection(words, laid, slot = null, fallbackOrigin = origin, range = range, showToolbar = true)
    }

    private fun measureWords(words: String, maxWidth: Int): TextLayoutResult =
        measure.measurer.measure(
            AnnotatedString(words),
            style = measure.promptStyle,
            constraints = Constraints(maxWidth = maxWidth),
            layoutDirection = measure.direction,
        )

    fun faceOrigin(selection: InlineSelection): Offset? =
        when {
            selection.slot != null -> null
            else -> {
                val focus = face.face()
                if (focus != null && focus.shape != tile) {
                    val padH = with(measure.density) { Space.S3.dp.roundToPx() }
                    val padV = with(measure.density) { BUBBLE_PADDING_VERTICAL.dp.roundToPx() }
                    val x =
                        if (measure.direction == LayoutDirection.Rtl) {
                            focus.bounds.right - padH - selection.layout.size.width
                        } else {
                            focus.bounds.left + padH
                        }
                    Offset(x.toFloat(), (focus.bounds.top + padV).toFloat())
                } else {
                    wordsPlace.window(Offset.Zero)
                }
            }
        }
}

/**
 * A hold on the words: when it lands on the message's face ([onFace]: the prompt's bubble, the reply's block),
 * [onStart] begins inline selection on the held word and consumes the rest of that touch so the row's tap does not
 * also open the menu. Dragging before lift calls [onDrag] to extend the selection, and [onEnd] shows the toolbar.
 * A hold beside the face stays a plain press of the row.
 */
@Composable
private fun Modifier.messageHold(
    onFace: (Offset) -> Boolean,
    onStart: (Offset) -> Boolean,
    onDrag: (Offset) -> Unit,
    onEnd: () -> Unit,
): Modifier {
    val accepts by rememberUpdatedState(onFace)
    val start by rememberUpdatedState(onStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (!accepts(held.position) || !start(held.position)) return@awaitEachGesture
            held.consume()
            val origin = held.position
            val slop = viewConfiguration.touchSlop
            var moved = false
            do {
                val event = awaitPointerEvent()
                val active = event.changes.firstOrNull { it.id == down.id }
                if (active != null && active.pressed) {
                    if (moved || (active.position - origin).getDistance() > slop) {
                        moved = true
                        drag(active.position)
                    }
                }
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
            end()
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

    /** [local] (this part's own px) in window px, as the held selection reads the hold. */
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
