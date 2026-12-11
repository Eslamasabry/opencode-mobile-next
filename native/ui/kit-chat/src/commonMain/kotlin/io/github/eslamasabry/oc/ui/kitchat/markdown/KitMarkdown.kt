package io.github.eslamasabry.oc.ui.kitchat.markdown

import io.github.eslamasabry.oc.ui.kit.foundation.kitConversationCap
import androidx.compose.foundation.background
import io.github.eslamasabry.oc.ui.kit.foundation.kitDressedDecoration
import io.github.eslamasabry.oc.ui.kit.foundation.edgeColor
import io.github.eslamasabry.oc.ui.design.style.SurfaceRole
import io.github.eslamasabry.oc.ui.design.tokens.KitShapeId
import androidx.compose.foundation.border
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.ResolvedTextDirection
import io.github.eslamasabry.oc.ui.design.motion.CurveId
import io.github.eslamasabry.oc.ui.kit.foundation.KitDivider
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitMotion
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.ui.graphics.SolidColor
import io.github.eslamasabry.oc.ui.design.layout.CapRole
import io.github.eslamasabry.oc.ui.kit.foundation.KitClipboardSelection
import io.github.eslamasabry.oc.ui.kit.foundation.KitClipboardScope
import io.github.eslamasabry.oc.ui.kit.foundation.KitClipboardMode
import io.github.eslamasabry.oc.ui.kit.foundation.kitMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.github.eslamasabry.oc.ui.design.type.TextTone
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTextKind
import io.github.eslamasabry.oc.ui.kit.foundation.KitEdge
import io.github.eslamasabry.oc.ui.kit.foundation.KitSurfaceInput
import io.github.eslamasabry.oc.ui.kit.foundation.KitTappable
import io.github.eslamasabry.oc.ui.kit.foundation.kitEdge
import io.github.eslamasabry.oc.ui.kit.foundation.kitFloating
import io.github.eslamasabry.oc.ui.kit.foundation.kitFloatingFill
import io.github.eslamasabry.oc.ui.kit.foundation.kitFloatingLevel
import io.github.eslamasabry.oc.ui.kit.foundation.kitHairline
import io.github.eslamasabry.oc.ui.kit.foundation.kitHairlineBorder
import io.github.eslamasabry.oc.ui.kit.foundation.kitSurface
import io.github.eslamasabry.oc.ui.kit.foundation.kitSurfaceLook
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTokens
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.theme.KitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTypography
import io.github.eslamasabry.oc.ui.kitchat.code.CodeLanguage
import io.github.eslamasabry.oc.ui.kitchat.code.KitCodeBlock
import io.github.eslamasabry.oc.ui.kitchat.code.KitCodeKind
import io.github.eslamasabry.oc.ui.kitchat.stream.KitMotionLevel
import io.github.eslamasabry.oc.ui.kitchat.stream.RevealRegistry
import io.github.eslamasabry.oc.ui.kitchat.stream.drive
import io.github.eslamasabry.oc.ui.kitchat.stream.growOnly
import io.github.eslamasabry.oc.ui.kitchat.stream.kitFreshFade
import io.github.eslamasabry.oc.ui.kitchat.stream.newestWordVisibility
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.coroutines.launch

/**
 * What the person can do inside a reply. Plain values and lambdas (C5): `:feature:chat` maps
 * `ChatActions` onto them. [onLink] receives every link address; it goes through the app's link
 * policy, never straight to the platform (R17). [confirmedPaths] are the paths the engine found on
 * the server (B-CHAT-064); only they become tappable.
 */
@Immutable
public class KitMarkdownActions(
    public val onLink: (url: String) -> Unit,
    public val onPath: (path: String, line: Int?) -> Unit = { _, _ -> },
    public val confirmedPaths: ImmutableSet<String> = persistentSetOf(),
    public val copyCodeLabel: String? = null,
    public val onCopyCode: ((String) -> Unit)? = null,
    public val moreCodeLabel: ((hiddenLines: Int) -> String)? = null,
    public val onOpenCode: ((KitMdBlock.Code) -> Unit)? = null,
    /**
     * P12-CHAT-FEEL: a picture tile was tapped; null draws tiles that do nothing but name the
     * picture.
     */
    public val onPicture: ((KitPicture) -> Unit)? = null,
    /**
     * The tile's words for a picture (description or name are passed through; the caller adds its
     * own word).
     */
    public val pictureLabel: (KitPicture) -> String = { it.label ?: it.path ?: it.url ?: "" },
    /**
     * Whether [onPicture] can show a picture that lives on the server (a viewer is wired); web ones
     * always open.
     */
    public val openFilePictures: Boolean = false,
    /** Only server/phone paths enter this callback. Web images are never fetched. */
    public val readPicture: (suspend (path: String) -> ByteArray?)? = null,
    /**
     * The profile that owns the pictures [readPicture] returns. With it the kit keeps thumbnails on disk under that
     * profile (`oc.imageCache.<profileId>`, deleted with it); null keeps pictures in memory only.
     */
    public val pictureScope: String? = null,
    /**
     * An agent ```choices line was tapped: its words go into the message box. Null copies them instead
     * (Flutter: "can be pasted into the composer").
     */
    public val onChoice: ((String) -> Unit)? = null,
    /** "Choose: X", the spoken name of a choice row. */
    public val chooseLabel: (String) -> String = { it },
    public val doneWord: String = "Done",
    public val todoWord: String = "To do",
    /** The caption over a ```command block ("Run on your computer"). */
    public val runOnComputerLabel: String? = null,
)

/**
 * How a streamed reply reveals (plan 09 §8, plan 08 §5.1). [registry] lives outside the lazy items
 * (one per transcript); blocks of one part ([group]) reveal in order. History rows pass `streamed =
 * false` and never animate.
 */
@Immutable
public class KitMdReveal(
    public val registry: RevealRegistry,
    public val group: String,
    public val motion: KitMotionLevel,
    public val streamed: Boolean = true,
)

/**
 * The transcript's selection (plan 09 §7.8): one [SelectionContainer] so a selection runs across
 * blocks and turns, and a context menu filtered to Copy and Select all, so no system "Open" or
 * "Call" on a selected address or number bypasses the link policy (R17, smart selection off, layer
 * 1).
 */
@Composable
public fun KitMarkdownSelection(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    KitClipboardSelection(
        KitClipboardMode.Public,
        modifier.filterTextContextMenuComponents {
            it.key == TextContextMenuKeys.CopyKey || it.key == TextContextMenuKeys.SelectAllKey
        },
        content = content,
    )
}

/** One action on a held message's chosen words (Copy, Quote): its label and what it does with them. */
@Immutable
public class KitSelectionAction(public val label: String, public val run: (String) -> Unit)

/** Copy for a held message's chosen words: the chat's one masked copy. Null: no Copy item. */
public val LocalKitSelectionCopy: ProvidableCompositionLocal<KitSelectionAction?> = staticCompositionLocalOf { null }

/** Quote for a held message's chosen words: the message box's quote. Null: no Quote item. */
public val LocalKitSelectionQuote: ProvidableCompositionLocal<KitSelectionAction?> = staticCompositionLocalOf { null }

/** One laid-out text run inside a selectable message row: its original layout and window placement. */
internal class InlineTextSlot(
    var text: String = "",
    var layout: TextLayoutResult? = null,
    var coordinates: LayoutCoordinates? = null,
)

/** Per-row registry of laid-out text runs so a hold resolves against the original layout without moving anything. */
internal class InlineTextRegistry {
    private val slots = mutableListOf<InlineTextSlot>()

    fun register(slot: InlineTextSlot) {
        if (slot !in slots) slots += slot
    }

    fun unregister(slot: InlineTextSlot) {
        slots -= slot
    }

    fun firstPlaced(): InlineTextSlot? =
        slots.firstOrNull { it.layout != null && it.coordinates?.isAttached == true }

    /** The placed slot whose bounds hold [window] (window px), else the nearest placed slot. */
    fun hit(window: Offset): InlineTextSlot? {
        val placed = slots.filter { it.layout != null && it.coordinates?.isAttached == true }
        if (placed.isEmpty()) return null
        return placed.firstOrNull { it.coordinates?.boundsInWindow()?.contains(window) == true }
            ?: placed.minByOrNull { slot -> distanceSquared(slot.coordinates!!.boundsInWindow(), window) }
    }
}

private fun distanceSquared(bounds: Rect, point: Offset): Float {
    val dx = when {
        point.x < bounds.left -> bounds.left - point.x
        point.x > bounds.right -> point.x - bounds.right
        else -> 0f
    }
    val dy = when {
        point.y < bounds.top -> bounds.top - point.y
        point.y > bounds.bottom -> point.y - bounds.bottom
        else -> 0f
    }
    return dx * dx + dy * dy
}

/** Per-row text-layout registry provided by [io.github.eslamasabry.oc.ui.kitchat.transcript.KitMessageActions]. */
internal val LocalKitInlineTexts: ProvidableCompositionLocal<InlineTextRegistry?> = staticCompositionLocalOf { null }

/** Active in-place selection on one message row (issue 163), drawn over the untouched original layout. */
internal data class InlineSelection(
    val text: String,
    val layout: TextLayoutResult,
    val slot: InlineTextSlot?,
    val fallbackOrigin: Offset,
    val range: TextRange,
    val showToolbar: Boolean = true,
) {
    /** Current window-px origin of this text run, tracking live placement when attached. */
    fun origin(faceOrigin: () -> Offset?): Offset =
        slot?.coordinates?.takeIf { it.isAttached }?.localToWindow(Offset.Zero)
            ?: faceOrigin()
            ?: fallbackOrigin
}

/** Coordinates inline selection across rows so starting one selection clears any previous row's selection. */
public class KitSelectionHost {
    private var activeClear: (() -> Unit)? = null

    /** Dismisses whichever message row currently holds an inline selection, if any. */
    public fun clear() {
        val prev = activeClear
        activeClear = null
        prev?.invoke()
    }

    internal fun claim(clearMine: () -> Unit) {
        if (activeClear !== clearMine) {
            activeClear?.invoke()
            activeClear = clearMine
        }
    }

    internal fun release(clearMine: () -> Unit) {
        if (activeClear === clearMine) activeClear = null
    }
}

/** Optional transcript-level host for clearing an active inline selection when another row is held or tapped. */
public val LocalKitSelectionHost: ProvidableCompositionLocal<KitSelectionHost?> = staticCompositionLocalOf { null }

/** Registers a settled [InlineTextSlot] with [LocalKitInlineTexts] while [active] is true; null otherwise. */
@Composable
internal fun rememberInlineTextSlot(active: Boolean = true, key: Any = Unit): InlineTextSlot? {
    val registry = LocalKitInlineTexts.current
    val slot = remember(key) { InlineTextSlot() }
    DisposableEffect(registry, active, slot) {
        if (active && registry != null) {
            registry.register(slot)
            onDispose { registry.unregister(slot) }
        } else onDispose {}
    }
    return if (active && registry != null) slot else null
}

/** Word range under [local] (text-local px) in [layout]; trims spaces and falls back to an adjacent word or all. */
internal fun wordRangeAt(text: String, layout: TextLayoutResult, local: Offset): TextRange {
    if (text.isEmpty()) return TextRange.Zero
    val raw = layout.getOffsetForPosition(local).coerceIn(0, text.length)
    val probe = if (raw == text.length) text.length - 1 else raw
    val hit =
        trimmedWord(text, layout, probe)
            ?: (if (probe > 0) trimmedWord(text, layout, probe - 1) else null)
            ?: (if (probe + 1 < text.length) trimmedWord(text, layout, probe + 1) else null)
    return hit ?: TextRange(0, text.length)
}

private fun trimmedWord(text: String, layout: TextLayoutResult, offset: Int): TextRange? {
    val boundary = layout.getWordBoundary(offset)
    var s = boundary.min.coerceIn(0, text.length)
    var e = boundary.max.coerceIn(s, text.length)
    while (s < e && text[s].isWhitespace()) s++
    while (e > s && text[e - 1].isWhitespace()) e--
    return if (e > s) TextRange(s, e) else null
}

/** Selected substring of [selection], or [fallback] (the whole chunk) when selection is empty. */
internal fun chosenInlineWords(selection: InlineSelection, fallback: String): String {
    val start = selection.range.min.coerceIn(0, selection.text.length)
    val end = selection.range.max.coerceIn(start, selection.text.length)
    return if (end > start) selection.text.substring(start, end) else fallback
}

/** Ctrl or Cmd with C or Insert, or the Copy key: a copy that must go through the masked Copy. */
internal fun KeyEvent.isInlineCopyShortcut(): Boolean =
    ((isCtrlPressed || isMetaPressed) && (key == Key.C || key == Key.Insert)) || key == Key.Copy

/** Callbacks from [InlineSelectionOverlay] back to the row owning the active inline selection. */
internal class InlineOverlayCallbacks(
    val onRange: (TextRange) -> Unit,
    val onDragging: (Boolean) -> Unit,
    val onDone: () -> Unit,
)

/**
 * Floating Copy/Quote toolbar and draggable start/end handles for an in-place message selection (issue 163).
 * Lives in non-focusable [Popup]s so nothing in the message row or transcript moves, and the bubble, attachments
 * and links remain untouched.
 */
@Composable
internal fun InlineSelectionOverlay(
    selection: InlineSelection,
    faceOrigin: () -> Offset?,
    fullWords: String,
    callbacks: InlineOverlayCallbacks,
) {
    val origin = selection.origin(faceOrigin)
    val copy = LocalKitSelectionCopy.current
    val quote = LocalKitSelectionQuote.current
    if (selection.showToolbar && (copy != null || quote != null)) {
        val anchor = selectionAnchorRect(selection, origin)
        val gap = with(LocalDensity.current) { Space.S2.dp.roundToPx() }
        val margin = with(LocalDensity.current) { Space.S3.dp.roundToPx() }
        // Below the words the toolbar clears the handles hanging under them, so it never covers one.
        val handles = with(LocalDensity.current) { HANDLE_HIT_DP.dp.roundToPx() }
        val position =
            remember(anchor, gap, margin, handles) { ToolbarPositionProvider(anchor, gap, margin, handles) }
        Popup(
            popupPositionProvider = position,
            onDismissRequest = callbacks.onDone,
            properties = PopupProperties(focusable = false, dismissOnClickOutside = false),
        ) {
            SelectionToolbarPill(
                copy = copy,
                quote = quote,
                chosen = { chosenInlineWords(selection, fullWords) },
                onDone = callbacks.onDone,
            )
        }
    }
    if (!selection.range.collapsed) {
        SelectionHandlePopup(selection, faceOrigin, isStart = true, callbacks = callbacks)
        SelectionHandlePopup(selection, faceOrigin, isStart = false, callbacks = callbacks)
    }
}

private fun selectionAnchorRect(selection: InlineSelection, origin: Offset): IntRect {
    val start = selection.range.min.coerceIn(0, selection.text.length)
    val end = selection.range.max.coerceIn(start, selection.text.length)
    val layout = selection.layout
    if (end <= start) {
        val c = layout.getCursorRect(start)
        return IntRect(
            (origin.x + c.left).roundToInt(),
            (origin.y + c.top).roundToInt(),
            (origin.x + c.right).roundToInt(),
            (origin.y + c.bottom).roundToInt(),
        )
    }
    val firstLine = layout.getLineForOffset(start)
    val lastLine = layout.getLineForOffset((end - 1).coerceAtLeast(start))
    val top = origin.y + layout.getLineTop(firstLine)
    val bottom = origin.y + layout.getLineBottom(lastLine)
    val left: Float
    val right: Float
    if (firstLine == lastLine) {
        val a = layout.getHorizontalPosition(start, usePrimaryDirection = true)
        val b = layout.getHorizontalPosition(end, usePrimaryDirection = true)
        left = origin.x + minOf(a, b)
        right = origin.x + maxOf(a, b)
    } else {
        left = origin.x + layout.getLineLeft(firstLine)
        right = origin.x + layout.getLineRight(firstLine)
    }
    return IntRect(left.roundToInt(), top.roundToInt(), right.roundToInt(), bottom.roundToInt())
}

private class ToolbarPositionProvider(
    private val anchor: IntRect,
    private val gap: Int,
    private val margin: Int,
    private val handles: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin)
        val x = (anchor.left + (anchor.width - popupContentSize.width) / 2).coerceIn(margin, maxX)
        val above = anchor.top - gap - popupContentSize.height
        val below = anchor.bottom + handles + gap
        val maxY = (windowSize.height - popupContentSize.height - margin).coerceAtLeast(margin)
        val y = (if (above >= margin) above else below).coerceIn(margin, maxY)
        return IntOffset(x, y)
    }
}

@Composable
private fun SelectionToolbarPill(
    copy: KitSelectionAction?,
    quote: KitSelectionAction?,
    chosen: () -> String,
    onDone: () -> Unit,
) {
    val colors = LocalKitColors.current
    val minTarget = LocalKitTokens.current.minTarget.dp
    val look =
        kitSurfaceLook(
            KitSurfaceInput(
                role = SurfaceRole.Floating,
                shape = KitShapeId.Pill,
                level = kitFloatingLevel(colors),
                ownFill = kitFloatingFill(colors),
            )
        )
    Row(
        Modifier
            .kitFloating("selection-toolbar")
            .kitHairlineBorder(kitHairline(), colors.hairline, look.shape)
            .kitSurface(look)
            .heightIn(min = minTarget),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (copy != null) {
            SelectionToolbarButton(copy.label, minTarget) {
                copy.run(chosen())
                onDone()
            }
        }
        if (copy != null && quote != null) {
            Box(Modifier.width(kitHairline()).height(Space.S5.dp).background(colors.hairline))
        }
        if (quote != null) {
            SelectionToolbarButton(quote.label, minTarget) {
                quote.run(chosen())
                onDone()
            }
        }
    }
}

@Composable
private fun SelectionToolbarButton(label: String, minTarget: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    KitTappable(onClick = onClick, shape = KitShapeId.Pill) {
        Box(
            Modifier.heightIn(min = minTarget).padding(horizontal = Space.S4.dp, vertical = Space.S2.dp),
            contentAlignment = Alignment.Center,
        ) {
            KitText(label, role = TypeRole.Button, tone = TextTone.Primary, kind = KitTextKind.Frame, maxLines = 1)
        }
    }
}

@Composable
private fun SelectionHandlePopup(
    selection: InlineSelection,
    faceOrigin: () -> Offset?,
    isStart: Boolean,
    callbacks: InlineOverlayCallbacks,
) {
    val origin = selection.origin(faceOrigin)
    val offset = if (isStart) selection.range.min else selection.range.max
    val cursor = selection.layout.getCursorRect(offset.coerceIn(0, selection.text.length))
    val anchor = Offset(origin.x + cursor.left, origin.y + cursor.bottom)
    val lineMid = cursor.height / 2f
    val colors = LocalKitColors.current
    val latestSelection by rememberUpdatedState(selection)
    val latestOrigin by rememberUpdatedState(faceOrigin)
    val latestAnchor by rememberUpdatedState(anchor)
    val latestCallbacks by rememberUpdatedState(callbacks)
    var handleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val position = remember(anchor) { HandlePositionProvider(anchor) }
    val key = if (isStart) KitSelectionStartHandle else KitSelectionEndHandle
    Popup(
        popupPositionProvider = position,
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false),
    ) {
        Box(
            Modifier
                .size(HANDLE_HIT_DP.dp)
                .onGloballyPositioned { handleCoords = it }
                .semantics { this[key] = Unit }
                .pointerInput(isStart) {
                    var yGrabOffset = 0f
                    var fallbackFinger = Offset.Zero
                    detectDragGestures(
                        onDragStart = { startLocal ->
                            val startWin = handleCoords?.takeIf { it.isAttached }?.localToWindow(startLocal)
                            val targetY = latestAnchor.y - lineMid
                            yGrabOffset = if (startWin != null) startWin.y - targetY else 0f
                            fallbackFinger = Offset(latestAnchor.x, targetY)
                            latestCallbacks.onDragging(true)
                        },
                        onDragEnd = { latestCallbacks.onDragging(false) },
                        onDragCancel = { latestCallbacks.onDragging(false) },
                        onDrag = { change, amount ->
                            change.consume()
                            fallbackFinger += amount
                            val win = handleCoords?.takeIf { it.isAttached }?.localToWindow(change.position)
                            val finger =
                                if (win != null) Offset(win.x, win.y - yGrabOffset) else fallbackFinger
                            val cur = latestSelection
                            latestCallbacks.onRange(updatedHandleRange(cur, finger, cur.origin(latestOrigin), isStart))
                        },
                    )
                },
            contentAlignment = Alignment.TopCenter,
        ) {
            HandlePin(colors)
        }
    }
}

private fun updatedHandleRange(cur: InlineSelection, finger: Offset, origin: Offset, isStart: Boolean): TextRange {
    val idx = cur.layout.getOffsetForPosition(finger - origin).coerceIn(0, cur.text.length)
    val anchor = if (isStart) cur.range.max else cur.range.min
    return TextRange(minOf(idx, anchor), maxOf(idx, anchor))
}

@Composable
private fun HandlePin(colors: KitColors) {
    Canvas(Modifier.size(HANDLE_DRAW_DP.dp)) {
        val cx = size.width / 2f
        val stem = 3.dp.toPx()
        val radius = 5.5.dp.toPx()
        drawRect(colors.accent, Offset(cx - 1.dp.toPx(), 0f), Size(2.dp.toPx(), stem + radius))
        drawCircle(colors.ground, radius + 1.5.dp.toPx(), Offset(cx, stem + radius))
        drawCircle(colors.accent, radius, Offset(cx, stem + radius))
    }
}

private class HandlePositionProvider(private val anchor: Offset) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
        val x = (anchor.x - popupContentSize.width / 2f).roundToInt().coerceIn(0, maxX)
        val y = anchor.y.roundToInt().coerceIn(0, maxY)
        return IntOffset(x, y)
    }
}

private const val HANDLE_HIT_DP = 28
private const val HANDLE_DRAW_DP = 16

/** Marks the draggable start handle of an active inline selection for tests. */
public val KitSelectionStartHandle: SemanticsPropertyKey<Unit> = SemanticsPropertyKey("KitSelectionStartHandle")

/** Marks the draggable end handle of an active inline selection for tests. */
public val KitSelectionEndHandle: SemanticsPropertyKey<Unit> = SemanticsPropertyKey("KitSelectionEndHandle")

/** The plain words of [blocks], one block per line, as a held reply row shows them for selection. */
public fun kitMdPlainWords(blocks: List<KitMdBlock>): String = blocks.mapNotNull(::plainWordsOf).joinToString("\n")

private fun plainWordsOf(block: KitMdBlock): String? =
    when (block) {
        is KitMdBlock.Prose -> block.inlines.text
        is KitMdBlock.Heading -> block.inlines.text
        is KitMdBlock.ListItem ->
            (listOf("${kitMdMarker(block)} ${block.inlines.text}") + block.children.mapNotNull(::plainWordsOf))
                .joinToString("\n")
        is KitMdBlock.Quote -> block.children.mapNotNull(::plainWordsOf).joinToString("\n")
        is KitMdBlock.Code -> block.text
        is KitMdBlock.Table ->
            (listOf(block.header) + block.rows).joinToString("\n") { row -> row.joinToString("\t") { it.text } }
        else -> null
    }

/**
 * Marks a message row's selection region (its words, selectable in place on a hold) for tests. A key, not a
 * test tag: the region moves with its row, and a tag would make the flicker recorder track it as a part of its own.
 */
public val KitSelectionRegion: SemanticsPropertyKey<Unit> = SemanticsPropertyKey("KitSelectionRegion")

private object QuoteContextMenuKey

/**
 * The message box's held quote (issue 165, lead decision OQ-12): the kit's removable KitChip with the reply glyph, on
 * the composer's own pill face. The floating box is surface3 in dark
 * (kitFloatingFill), the chip's own face, so there the chip steps down to surface2, as the box's model chip does
 * (KitComposerChip), and reads as a capsule; light keeps the chip's grey on the box. One line; the x drops the quote.
 */
@Composable
public fun KitQuoteChip(label: String, removeLabel: String, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalKitColors.current
    val face = if (colors.dark) colors.copy(surface2 = colors.surface3, surface3 = colors.surface2) else colors
    CompositionLocalProvider(LocalKitColors provides face) {
        io.github.eslamasabry.oc.ui.kit.chip.KitChip(
            label = label,
            modifier = modifier,
            kind = io.github.eslamasabry.oc.ui.kit.chip.KitChipKind.Removable,
            icon = io.github.eslamasabry.oc.ui.kit.icon.KitIcons.reply,
            removeLabel = removeLabel,
            onRemove = onRemove,
            wraps = false,
        )
    }
}

/**
 * A read-only selectable passage for "Select text" (issue 165): the person drags handles to pick
 * any part of a message while the caller reads [state.selection]. Context menu stays filtered to
 * Copy and Select all (R17) plus an optional Quote item, inside [KitClipboardScope].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
public fun KitSelectableText(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    quoteLabel: String? = null,
    onQuote: ((String) -> Unit)? = null,
) {
    val style =
        LocalKitTypography.current
            .style(TypeRole.Body)
            .copy(
                color = LocalKitColors.current.text1,
                textDirection = TextDirection.Content,
            )
    val quote =
        if (quoteLabel != null && onQuote != null) {
            Modifier.appendTextContextMenuComponents {
                item(key = QuoteContextMenuKey, label = quoteLabel) {
                    val range = state.selection
                    val start = range.min.coerceIn(0, state.text.length)
                    val end = range.max.coerceIn(start, state.text.length)
                    val chosen =
                        if (end > start) state.text.subSequence(start, end).toString()
                        else state.text.toString()
                    onQuote(chosen)
                    close()
                }
            }
        } else Modifier
    KitClipboardScope(KitClipboardMode.Public) {
        BasicTextField(
            state = state,
            modifier =
                modifier
                    .kitMaxWidth(CapRole.Reading)
                    .then(quote)
                    .filterTextContextMenuComponents {
                        it.key == TextContextMenuKeys.CopyKey ||
                            it.key == TextContextMenuKeys.SelectAllKey ||
                            it.key == QuoteContextMenuKey
                    },
            readOnly = true,
            textStyle = style,
            lineLimits = TextFieldLineLimits.MultiLine(),
            cursorBrush = SolidColor(Color.Transparent),
        )
    }
}

/**
 * A whole reply as blocks, for places that draw one reply in one item (cards, the reader,
 * previews). The transcript puts each block in its own lazy row instead and calls
 * [KitMarkdownBlock]. Each block is keyed by its parser key, so a streaming reply re-composes only
 * its tail: settled blocks keep their state and their built text.
 *
 * [live] marks the reply as still streaming: the last block takes the caret (if it ends in text)
 * and is not selectable until the Compose selection-while-streaming fix ships (§7.8).
 */
@Composable
public fun KitMarkdown(
    blocks: ImmutableList<KitMdBlock>,
    actions: KitMarkdownActions,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    reveal: KitMdReveal? = null,
    role: TypeRole = TypeRole.Body,
) {
    // F: lib/ui/kit/chat/kit_markdown.dart:90-110 — body (replies, documents) or secondary (a tool's note, a thought:
    // the secondary size in text2).
    val secondary = role == TypeRole.Secondary
    CompositionLocalProvider(
        LocalMdRole provides (if (secondary) TypeRole.Secondary else TypeRole.Body),
        LocalMdTone provides (if (secondary) LocalKitColors.current.text2 else LocalMdTone.current),
    ) {
    Column(modifier.widthIn(max = kitConversationCap())) {
        val last = blocks.lastIndex
        blocks.forEachIndexed { i, block ->
            key(block.key) {
                if (i > 0) Spacer(Modifier.height(kitMdGap(blocks[i - 1], block).dp))
                KitMarkdownBlock(
                    block,
                    actions,
                    live = live && i == last,
                    caret = live && i == last,
                    reveal = reveal,
                )
            }
        }
    }
    }
}

/**
 * C-025: the space between two blocks of one reply, in dp. Flutter `KitMarkdown._buildContent` puts `space3` (12 dp)
 * between blocks; the items of one list sit `space2` (8 dp) apart (`_KitMdList`, top padding of every item after the
 * first). The transcript, which shows a reply one block per row, uses the same gaps between its block rows.
 */
public fun kitMdGap(before: KitMdBlock, after: KitMdBlock): Int =
    when {
        // A heading belongs to the text below it: more room above it (20 dp) than below (the 12 dp block gap).
        after is KitMdBlock.Heading -> Space.S5
        before is KitMdBlock.ListItem && after is KitMdBlock.ListItem -> Space.S2
        else -> Space.S3
    }

/**
 * One block (06 §7.8 names: `KitMarkdownProse`, `KitMarkdownHeading`, `KitMarkdownQuote`,
 * `KitMarkdownListItem`, `KitMarkdownTable`, plus code through [KitCodeBlock]). [caret] draws the
 * stream caret after the last word when the block ends in text (a reply ending in code, a table or
 * a rule shows none). The caller passes `caret = false` while the turn waits on the person (C-021: Flutter shows no
 * caret while a request is pending).
 */
@Composable
public fun KitMarkdownBlock(
    block: KitMdBlock,
    actions: KitMarkdownActions,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    caret: Boolean = false,
    reveal: KitMdReveal? = null,
) {
    val body =
        @Composable {
            when (block) {
                is KitMdBlock.Prose ->
                    KitMarkdownProse(block, actions, modifier, live, caret, reveal)
                is KitMdBlock.Heading ->
                    KitMarkdownHeading(block, actions, modifier, live, caret, reveal)
                is KitMdBlock.ListItem ->
                    KitMarkdownListItem(block, actions, modifier, live, caret, reveal)
                is KitMdBlock.Quote ->
                    KitMarkdownQuote(block, actions, modifier, live, caret, reveal)
                is KitMdBlock.Table -> KitMarkdownTable(block, actions, modifier)
                is KitMdBlock.Rule -> KitMarkdownRule(modifier)
                is KitMdBlock.Pictures -> KitPictureTiles(block, actions, modifier)
                is KitMdBlock.Agent -> KitAgentBlock(block, actions, modifier)
                is KitMdBlock.Code ->
                    KitCodeBlock(
                        source = block.text,
                        kind = KitCodeKind.Code,
                        modifier = modifier,
                        language = CodeLanguage.of(block.info),
                        open = block.open,
                        copyLabel = actions.copyCodeLabel,
                        onCopy = actions.onCopyCode,
                        moreLabel = actions.moreCodeLabel,
                        onMore = actions.onOpenCode?.let { open -> { open(block) } },
                    )
            }
        }
    // P12-CHAT-FEEL: a streaming block can change kind as it grows (a line of text that turns out
    // to be a table, a
    // rule or a picture). Those kinds draw at once, so a reveal begun under the same key is
    // finished here, never left
    // half way (holding up the blocks after it in its part).
    if (reveal != null && reveal.streamed && !block.reveals) {
        SideEffect { reveal.registry.settle(block.key, reveal.group) }
    }
    KitLiveSelectionScope(live, body)
}

/**
 * Not selectable while [live] (the Compose selection-while-streaming issue, §7.8). A reply block stops being live the
 * moment it stops being the tail, and the structure around [content] used to differ between the two, so the block was
 * torn down and drawn again (its words still fading in could pop). The content moves between the two call sites with
 * its state instead.
 */
@Composable
internal fun KitLiveSelectionScope(live: Boolean, content: @Composable () -> Unit) {
    val stable = remember { movableContentOf { inner: @Composable () -> Unit -> inner() } }
    if (live) DisableSelection { stable(content) } else stable(content)
}

/** The kinds drawn through the word-by-word reveal. */
private val KitMdBlock.reveals: Boolean
    get() =
        this is KitMdBlock.Prose ||
            this is KitMdBlock.Heading ||
            this is KitMdBlock.ListItem ||
            this is KitMdBlock.Quote

/**
 * A block that was drawn under [key] is gone (a growing row re-parsed into fewer blocks): its
 * reveal is finished where it stands, so it never holds up the blocks after it.
 */
public fun KitMdReveal.settle(key: String) {
    registry.settle(key, group)
}

/** Finishes [key]'s reveal where it stands (a block of the same key now draws at full length). */
private fun RevealRegistry.settle(key: String, group: String) {
    val state = stateFor(key, group, live = false, length = 0)
    if (state.targetLength != state.shown) state.targetLength = state.shown
    if (state.runs.isNotEmpty()) state.runs.clear()
}

@Composable
public fun KitMarkdownProse(
    block: KitMdBlock.Prose,
    actions: KitMarkdownActions,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    caret: Boolean = false,
    reveal: KitMdReveal? = null,
) {
    MdText(
        block.key,
        block.inlines,
        readingStyle(TypeRole.Body),
        actions,
        modifier,
        live,
        caret,
        reveal,
    )
}

@Composable
public fun KitMarkdownHeading(
    block: KitMdBlock.Heading,
    actions: KitMarkdownActions,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    caret: Boolean = false,
    reveal: KitMdReveal? = null,
) {
    // `#` and `##` read larger than the body (Title 22), `###` is Headline, deeper levels RowTitle.
    val role =
        when {
            block.level <= 2 -> TypeRole.Title
            block.level == 3 -> TypeRole.Headline
            else -> TypeRole.RowTitle
        }
    MdText(
        block.key,
        block.inlines,
        readingStyle(role),
        actions,
        modifier.semantics(mergeDescendants = true) { heading() },
        live,
        caret,
        reveal,
    )
}

/**
 * N-49 / C-022: one level of list nesting, 16 dp (Flutter `_KitMdList`: `space4 * level`). A nested item's marker (and
 * an item's quote, table or code) moves in by this much per level.
 */
internal const val KIT_MD_NEST_STEP: Int = Space.S4

/**
 * C-022: the width of a list's marker column at font scale 1 (Flutter `_KitMdList`): `space6` (24 dp) for numbers,
 * `space4` (16 dp) for bullets and checkboxes. It grows with the font scale so the gap to the words holds.
 */
internal fun kitMdMarkerColumn(ordered: Boolean): Int = if (ordered) Space.S6 else Space.S4

/**
 * N-49: a reply block that sits [depth] levels inside a list. The transcript shows a reply one block per row, so a
 * nested item (or an item's quote, table or fence) arrives alone and is indented here to the depth the whole text
 * gave it. Depth 0 draws [content] unchanged.
 *
 * States: none
 * Motion: none (the indent is part of the layout)
 */
@Composable
public fun KitMdNest(depth: Int, content: @Composable () -> Unit) {
    if (depth <= 0) content()
    else Box(Modifier.padding(start = (KIT_MD_NEST_STEP * depth.coerceAtMost(6)).dp)) { content() }
}

/** A list item's marker: a checkbox, its number, or a bullet. */
internal fun kitMdMarker(block: KitMdBlock.ListItem): String =
    when {
        block.checked == true -> "☑"
        block.checked == false -> "☐"
        block.ordered -> "${block.number ?: 1}."
        else -> "•"
    }

/**
 * The widest marker a list item's column must fit (B-101): for a numbered item, zeros of its number's digit count
 * (at least two) and the dot; null for bullets and checkboxes, which fit the minimum column.
 */
internal fun kitMdMarkerSample(ordered: Boolean, number: Int?): String? {
    if (!ordered) return null
    val digits = (number ?: 1).coerceAtLeast(0).toString().length.coerceAtLeast(2)
    return "0".repeat(digits) + "."
}

@Composable
public fun KitMarkdownListItem(
    block: KitMdBlock.ListItem,
    actions: KitMarkdownActions,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    caret: Boolean = false,
    reveal: KitMdReveal? = null,
) {
    val style = readingStyle(TypeRole.Body)
    val marker = kitMdMarker(block)
    // B-101: every item's words start on one edge. Digits are tabular and the column is a fixed width (Flutter: 24 dp
    // for numbers, 16 dp for bullets, scaled with the text), so "1." and "8." (and "9." and "10.") never shift the
    // words. A number wider than the column (three digits and up) widens it rather than running into the words.
    // The marker starts at the column's start edge, as Flutter's KitText does.
    val markerStyle =
        style.copy(color = LocalKitColors.current.text2, textAlign = TextAlign.Start, fontFeatureSettings = "tnum")
    val measurer = rememberTextMeasurer()
    val widest = kitMdMarkerSample(block.ordered, block.number)
    val density = LocalDensity.current
    val markerWidth =
        with(density) {
            val sample = widest?.let { measurer.measure(it, markerStyle, softWrap = false, maxLines = 1).size.width }
            maxOf((kitMdMarkerColumn(block.ordered) * fontScale).dp, sample?.toDp() ?: 0.dp)
        }
    Row(modifier.fillMaxWidth().padding(start = (KIT_MD_NEST_STEP * block.depth.coerceIn(0, 6)).dp)) {
        DisableSelection {
            BasicText(marker, Modifier.width(markerWidth), style = markerStyle)
        }
        val muted =
            block.checked == true // done checklist items are muted, never struck through (§9.1)
        // The item's own words, then whatever else it holds (a fence under a step, a quote) inside the same column,
        // so it lines up with the words and not with the marker.
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.S2.dp)) {
            if (block.inlines.text.isNotEmpty() || block.children.isEmpty()) {
                MdText(
                    block.key,
                    block.inlines,
                    if (muted) style.copy(color = LocalKitColors.current.text3) else style,
                    actions,
                    Modifier,
                    live && block.children.isEmpty(),
                    caret && block.children.isEmpty(),
                    reveal,
                )
            }
            val last = block.children.lastIndex
            block.children.forEachIndexed { i, child ->
                key(child.key) {
                    KitMarkdownBlock(
                        child,
                        actions,
                        live = live && i == last,
                        caret = caret && i == last,
                        reveal = reveal,
                    )
                }
            }
        }
    }
}

@Composable
public fun KitMarkdownQuote(
    block: KitMdBlock.Quote,
    actions: KitMarkdownActions,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    caret: Boolean = false,
    reveal: KitMdReveal? = null,
) {
    // C-018 (Flutter `_KitMdQuote`): a focus-ring-wide bar (two device pixels) in text3 at 45 % on the start edge,
    // 8 dp to the words, which are in the secondary tone.
    val colors = LocalKitColors.current
    val rail = colors.text3.copy(alpha = .45f)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(
        modifier
            .fillMaxWidth()
            .kitEdge(KitEdge.Chrome)
            .drawBehind {
                val w = kitMdQuoteBarPx(density)
                drawRect(
                    rail,
                    topLeft = Offset(if (rtl) size.width - w else 0f, 0f),
                    size = Size(w, size.height),
                )
            }
            .padding(start = Space.S2.dp),
    ) {
        val last = block.children.lastIndex
        block.children.forEachIndexed { i, child ->
            key(child.key) {
                if (i > 0) Spacer(Modifier.height(kitMdGap(block.children[i - 1], child).dp))
                CompositionLocalProvider(LocalMdTone provides colors.text2) {
                    KitMarkdownBlock(
                        child,
                        actions,
                        live = live && i == last,
                        caret = caret && i == last,
                        reveal = reveal,
                    )
                }
            }
        }
    }
}

/**
 * C-018: the quote bar's width in pixels: Flutter's `focusRingWidth`, two device pixels, never under one logical
 * pixel at a density of 1 or less.
 */
internal fun kitMdQuoteBarPx(density: Float): Float = if (density <= 1f) maxOf(2f, density) else 2f

/** The tone of reading text inside a block that sets one (a quote's words are secondary); null = text1. */
private val LocalMdTone = staticCompositionLocalOf<Color?> { null }

/** The reading role of a [KitMarkdown] (body or secondary); blocks read it where Flutter reads `scope.role`. */
private val LocalMdRole = staticCompositionLocalOf { TypeRole.Body }

/**
 * A table (plan 09 §9.1): measured columns (each as wide as its widest cell, at most 320 dp) inside
 * one horizontal scroller, so a wide table scrolls inside the 700 dp column instead of squeezing
 * its words.
 */
@Composable
public fun KitMarkdownTable(
    block: KitMdBlock.Table,
    actions: KitMarkdownActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalKitColors.current
    val style = readingStyle(TypeRole.Body)
    val inline = rememberInlineStyle()
    val sink = rememberSink(actions)
    val columns = maxOf(block.header.size, block.rows.maxOfOrNull { it.size } ?: 0)
    if (columns == 0) return
    val rows = listOf(block.header) + block.rows
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Every cell's words, built once; the layout reads them for the narrowest a column may be.
    val cells =
        remember(block, inline, actions.confirmedPaths) {
            rows.map { row ->
                (0 until columns).map { c ->
                    inlineAnnotated(row.getOrNull(c) ?: KitInlines(""), inline, sink) { it in actions.confirmedPaths }
                }
            }
        }
    // Find: the cells with the open search's matches tinted; the matches are counted across the cells in reading order,
    // so one table has one current match.
    val find = LocalKitFindMarks.current
    val accent = colors.accent
    val shownCells =
        remember(cells, find, accent) {
            if (find == null || !find.active) cells
            else {
                var before = 0
                cells.map { row ->
                    row.map { cell ->
                        cell.withFindMarks(find, accent, before).also { before += find.ranges(cell.text).size }
                    }
                }
            }
        }
    val bodyStyle = style
    val headStyle = style.copy(fontWeight = FontWeight.SemiBold)
    // The narrowest each column may be (audit 1, item 2): its widest unbroken word plus the cell's padding. Android's
    // text layout breaks only at spaces here, not after a hyphen, so the engine's own minimum let "write-tool" split
    // as "write-to / ol"; a word is cut only when the column is the whole window (never narrower than one word).
    val wordMin =
        remember(cells, bodyStyle, headStyle, density) {
            val padding = with(density) { (Space.S3 * 2).dp.roundToPx() }
            IntArray(columns) { c ->
                cells.indices.maxOf { r ->
                    kitMdWidestWord(cells[r][c]) { word ->
                        measurer.measure(word, if (r == 0) headStyle else bodyStyle, softWrap = false, maxLines = 1).size.width
                    } + padding
                }
            }
        }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val tableFrame = kitDressedDecoration(SurfaceRole.Code, KitShapeId.Square, color = Color.Transparent)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val available = constraints.maxWidth
        Box(
            Modifier.horizontalScroll(scroll)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) false
                    else
                        when (event.key) {
                            Key.DirectionLeft -> {
                                scope.launch {
                                    scroll.scrollTo((scroll.value - 48).coerceAtLeast(0))
                                }
                                true
                            }
                            Key.DirectionRight -> {
                                scope.launch {
                                    scroll.scrollTo(
                                        (scroll.value + 48).coerceAtMost(scroll.maxValue)
                                    )
                                }
                                true
                            }
                            else -> false
                        }
                }
                .focusable()
                .semantics { collectionInfo = CollectionInfo(rows.size, columns) }
        ) {
            Layout(
                // C-024: the table's frame is one device-pixel hairline on every side. Brutal and Paper frame it with
                // the style's code edge (Brutal's ink, Paper's ink rule; audit 2026-11-14), square, drawn over the
                // header band so it reads the same width on every side.
                modifier = tableFrame?.let { f -> f.edgeColor?.let { Modifier.border(f.edgeWidthDp.dp, it) } } ?: Modifier.border((1f / LocalDensity.current.density).dp, colors.hairline),
                content = {
                    rows.forEachIndexed { r, row ->
                        for (c in 0 until columns) {
                            val align =
                                when (block.aligns.getOrNull(c)) {
                                    KitAlign.Center -> TextAlign.Center
                                    KitAlign.End -> TextAlign.End
                                    else -> TextAlign.Start
                                }
                            val cellSlot = rememberInlineTextSlot(key = r to c)
                            BasicText(
                                shownCells[r][c],
                                Modifier.then(
                                        if (r == 0) Modifier.background(colors.surface1) // C-024: Flutter header band
                                        else Modifier
                                    )
                                    .drawBehind {
                                        // C-024 (Flutter `_KitMdTable`): a hairline above every row
                                        // after the header; the frame draws the outer edges.
                                        if (r > 0) drawRect(colors.hairline, Offset.Zero, Size(size.width, 1f))
                                    }
                                    .padding(horizontal = Space.S3.dp, vertical = Space.S2.dp)
                                    .then(
                                        if (cellSlot != null) Modifier.onGloballyPositioned { cellSlot.coordinates = it }
                                        else Modifier
                                    ),
                                style =
                                    (if (r == 0) style.copy(fontWeight = FontWeight.SemiBold)
                                        else style)
                                        .copy(textAlign = align),
                                onTextLayout = {
                                    cellSlot?.layout = it
                                    cellSlot?.text = shownCells[r][c].text
                                },
                            )
                        }
                    }
                }
            ) { measurables, _ ->
                val maxCell = 320.dp.roundToPx()
                val natural = IntArray(columns)
                val minimum = IntArray(columns)
                measurables.forEachIndexed { i, m ->
                    val c = i % columns
                    natural[c] = maxOf(natural[c], m.maxIntrinsicWidth(Constraints.Infinity))
                    minimum[c] = maxOf(minimum[c], m.minIntrinsicWidth(Constraints.Infinity), wordMin[c])
                }
                val widths = natural.copyOf()
                if (natural.sum() > available) {
                    if (minimum.sum() > available) {
                        for (c in widths.indices) widths[c] =
                            maxOf(minimum[c], minOf(natural[c], maxCell))
                    } else {
                        var low = 0
                        var high = natural.maxOrNull() ?: 0
                        while (low < high) {
                            val middle = (low + high + 1) / 2
                            val total =
                                widths.indices.sumOf {
                                    maxOf(minimum[it], minOf(natural[it], middle))
                                }
                            if (total <= available) low = middle else high = middle - 1
                        }
                        for (c in widths.indices) widths[c] =
                            maxOf(minimum[c], minOf(natural[c], low))
                    }
                }
                val placeables = measurables.mapIndexed { i, m ->
                    m.measure(Constraints.fixedWidth(widths[i % columns]))
                }
                val heights = placeables.chunked(columns).map { row -> row.maxOf { it.height } }
                layout(widths.sum(), heights.sum()) {
                    var y = 0
                    placeables.chunked(columns).forEachIndexed { r, row ->
                        var x = 0
                        row.forEachIndexed { c, p ->
                            p.placeRelative(x, y)
                            x += widths[c]
                        }
                        y += heights[r]
                    }
                }
            }
        }
    }
}

/** The widest run of [text] between spaces, as [widthOf] measures it (0 for none); the unit a table cell never splits. */
internal fun kitMdWidestWord(text: AnnotatedString, widthOf: (AnnotatedString) -> Int): Int {
    var widest = 0
    var start = -1
    for (i in 0..text.length) {
        val space = i == text.length || text[i].isWhitespace()
        if (!space && start < 0) start = i
        if (space && start >= 0) {
            widest = maxOf(widest, widthOf(text.subSequence(start, i)))
            start = -1
        }
    }
    return widest
}

/** C-026 (Flutter `_KitMdRule`): the kit's one hairline divider with 4 dp above and below. */
@Composable
public fun KitMarkdownRule(modifier: Modifier = Modifier) {
    KitDivider(modifier.padding(vertical = Space.S1.dp))
}

/**
 * The stream caret (B-CHAT-060, C-021, C-028; Flutter `KitStreamCaret`): a rounded accent bar 2 dp wide and 16 sp
 * tall, centred on the line, 2 dp after the last laid-out glyph (before it, in right-to-left text). It takes no width,
 * so a line never re-wraps when the caret appears or goes. [alpha] is read in the draw phase only: the breath
 * ([rememberCaretBreath]) changes no layout.
 */
public fun Modifier.kitStreamCaret(
    layout: () -> TextLayoutResult?,
    at: () -> Int,
    colors: KitColors,
    alpha: () -> Float = { 1f },
): Modifier =
    testTag(STREAM_CARET_TAG).drawWithContent {
        drawContent()
        val l = layout() ?: return@drawWithContent
        val bar = kitCaretRect(l, at(), this)
        drawRoundRect(
            colors.accent,
            topLeft = bar.topLeft,
            size = bar.size,
            cornerRadius = CornerRadius(bar.width / 2f),
            alpha = alpha().coerceIn(0f, 1f),
        )
    }

/**
 * Where the caret's bar goes for a caret after [offset] in [layout] (px): `space1 / 2` (2 dp) past the cursor in the
 * paragraph's direction, `space1 / 2` wide, 16 sp tall (no taller than the line), centred on the line.
 */
internal fun kitCaretRect(layout: TextLayoutResult, offset: Int, density: Density): Rect =
    with(density) {
        val at = offset.coerceIn(0, layout.layoutInput.text.length)
        val r = layout.getCursorRect(at)
        val w = (Space.S1 * .5f).dp.toPx()
        val gap = (Space.S1 * .5f).dp.toPx()
        val h = minOf(CARET_HEIGHT.toPx(), r.height)
        val rtl = layout.getParagraphDirection(at) == ResolvedTextDirection.Rtl
        val x = if (rtl) r.left - gap - w else r.left + gap
        Rect(Offset(x, r.top + (r.height - h) / 2f), Size(w, h))
    }

/** Flutter `KitStreamCaret`: `textScaler.scale(16)` tall. */
private val CARET_HEIGHT = 16.sp

/** Flutter `KitStreamCaret.breath`: one breath (down or back up). */
public const val CARET_BREATH_MS: Int = 1100

/** Flutter `KitStreamCaret`: how far the breath fades the caret. */
public const val CARET_BREATH_LOW: Float = .25f

/**
 * C-021: the caret breathes 1.0 → 0.25 and back, [CARET_BREATH_MS] each way on Flutter's `stepEase`
 * (`easeInOutQuad`), only where ambient loops may run (full motion, not a still frame). Elsewhere it is steady at 1.
 */
@Composable
internal fun rememberCaretBreath(): () -> Float {
    if (!LocalKitMotion.current.ambientLoops) return { 1f }
    val breath =
        rememberInfiniteTransition("caret")
            .animateFloat(
                1f,
                CARET_BREATH_LOW,
                infiniteRepeatable(tween(CARET_BREATH_MS, easing = StepEase), RepeatMode.Reverse),
                "breath",
            )
    return { breath.value }
}

private val StepEase =
    CurveId.StepEase.let { CubicBezierEasing(it.x1, it.y1, it.x2, it.y2) }

/** The test tag of a block drawing the caret. */
public const val STREAM_CARET_TAG: String = "kit-stream-caret"

@Composable
private fun readingStyle(role: TypeRole): TextStyle =
    LocalKitTypography.current
        .style(if (role == TypeRole.Body) LocalMdRole.current else role)
        .copy(
            color = LocalMdTone.current ?: LocalKitColors.current.text1,
            textDirection = TextDirection.Content, // prose follows its own direction (R15)
            textMotion = TextMotion.Static, // §8.3: rows move by whole pixels
        )

/**
 * C-015 (R15; Flutter `_directionOf`): the reading direction of a block from its first strong letter (Hebrew and
 * Arabic ranges read right to left; Latin, Greek and Cyrillic left to right), or null when it has none, so the
 * ambient direction applies. Each text block (heading, paragraph, list item, quote line) takes its own.
 */
public fun kitMdDirectionOf(text: CharSequence): LayoutDirection? {
    var i = 0
    while (i < text.length) {
        val c = text[i].code
        if (c.isRtlStrong()) return LayoutDirection.Rtl
        if (c.isLtrStrong()) return LayoutDirection.Ltr
        i++
    }
    return null
}

/** Hebrew, Arabic and their presentation forms (Flutter `_directionOf`). */
private fun Int.isRtlStrong(): Boolean = this in 0x0590..0x08FF || this in 0xFB1D..0xFDFF || this in 0xFE70..0xFEFF

/** Basic and extended Latin letters, Greek and Cyrillic (Flutter `_directionOf`). */
private fun Int.isLtrStrong(): Boolean =
    this in 0x41..0x5A || this in 0x61..0x7A || this in 0xC0..0x024F || this in 0x0370..0x058F

@Composable
private fun rememberInlineStyle(): KitMdInlineStyle {
    val colors = LocalKitColors.current
    val monoStyle = LocalKitTypography.current.style(TypeRole.Mono)
    val mono = monoStyle.fontFamily
    val monoSize = monoStyle.fontSize // C-016: inline code is Mono 13, not the body size
    return remember(colors, mono, monoSize) { kitMdInlineStyle(colors, monoStyle) }
}

/**
 * The inline look from the theme: links in `roles.partner` (C-017), confirmed paths in the accent, code and paths in
 * the Mono role's face and size (C-016).
 */
internal fun kitMdInlineStyle(colors: KitColors, mono: TextStyle): KitMdInlineStyle =
    KitMdInlineStyle(
        link = colors.partner,
        mono = mono.fontFamily ?: androidx.compose.ui.text.font.FontFamily.Monospace,
        monoSize = mono.fontSize,
        pathLink = colors.accent,
        code = colors.text1, // F: lib/ui/kit/chat/kit_markdown.dart:1208-1215
    )

/**
 * A sink that always calls the newest [actions], so built strings never go stale and are never
 * rebuilt for it.
 */
@Composable
private fun rememberSink(actions: KitMarkdownActions): KitMdLinkSink {
    val latest by rememberUpdatedState(actions)
    return remember {
        KitMdLinkSink { target ->
            when (target) {
                is KitSpanKind.Link -> latest.onLink(target.url)
                is KitSpanKind.Path -> latest.onPath(target.path, target.line)
                is KitSpanKind.Picture ->
                    if (latest.openFilePictures)
                        latest.onPicture?.invoke(KitPicture(target.label, path = target.path))
                else -> Unit
            }
        }
    }
}

private class LayoutHolder {
    var layout: TextLayoutResult? = null
}

/**
 * The text of one block. The string is built once per (block inlines, theme, confirmed paths): a
 * settled block that keeps its instance never rebuilds it. A streamed block reveals word by word
 * with the draw-phase fade (plan 09 §8.2, the P3 `RevealRegistry` clock), and grows smoothly while
 * live.
 */
@Composable
private fun MdText(
    key: String,
    inlines: KitInlines,
    style: TextStyle,
    actions: KitMarkdownActions,
    modifier: Modifier,
    live: Boolean,
    caret: Boolean,
    reveal: KitMdReveal?,
) {
    val inline = rememberInlineStyle()
    val sink = rememberSink(actions)
    val built: AnnotatedString =
        remember(inlines, inline, actions.confirmedPaths) {
            inlineAnnotated(inlines, inline, sink) { it in actions.confirmedPaths }
        }
    // Find: every match of the open search is tinted, the current one stronger (the kit's find marks).
    val find = LocalKitFindMarks.current
    val accent = LocalKitColors.current.accent
    val text: AnnotatedString = remember(built, find, accent) { built.withFindMarks(find, accent) }
    val holder = remember { LayoutHolder() }
    val state =
        if (reveal != null && reveal.streamed)
            reveal.registry.stateFor(key, reveal.group, live, text.length)
        else null
    if (state != null) {
        val latest by rememberUpdatedState(text)
        val motion by rememberUpdatedState(reveal!!.motion)
        SideEffect { state.targetLength = text.length }
        LaunchedEffect(state) { state.drive({ latest }, { motion }) }
    }
    val shown = state?.shown?.coerceAtMost(text.length) ?: text.length
    val visible = if (shown >= text.length) text else text.subSequence(0, shown)
    val revealing = state != null && (live || state.active)
    var m = modifier.fillMaxWidth()
    if (revealing)
        m = m.clipToBounds().growOnly(enabled = live && reveal!!.motion == KitMotionLevel.Full)
    var textModifier: Modifier =
        if (revealing) Modifier.kitFreshFade({ holder.layout }, state) else Modifier
    if (caret) {
        // C-028: the caret follows the last laid-out glyph (Flutter's trailing caret span), words still fading in
        // included, so it never stands on a glyph.
        val breath = rememberCaretBreath()
        val colors = LocalKitColors.current
        // B-089: the caret fades in with the newest word instead of standing at full strength ahead of it.
        val follow: () -> Float = { breath() * (state?.newestWordVisibility() ?: 1f) }
        textModifier = textModifier.kitStreamCaret({ holder.layout }, { visible.length }, colors, follow)
    }
    // C-015: the block reads in its own direction, from the whole text (not only what is revealed so far), and fills
    // the column so a one-line right-to-left heading or paragraph sits on the right edge.
    val directed = directedMdStyle(style, inlines.text)
    val inlineSlot = rememberInlineTextSlot(active = !live)
    val placed = if (inlineSlot != null) Modifier.onGloballyPositioned { inlineSlot.coordinates = it } else Modifier
    val (display, linkMod) = rememberMdLinkDisplay(visible) { holder.layout }
    Box(m) {
        BasicText(
            text = display,
            style = directed,
            onTextLayout = {
                holder.layout = it
                inlineSlot?.layout = it
                inlineSlot?.text = display.text
            },
            modifier = Modifier.fillMaxWidth().then(placed).then(linkMod).then(textModifier),
        )
    }
}

@Composable
private fun directedMdStyle(style: TextStyle, text: String): TextStyle =
    when (remember(text) { kitMdDirectionOf(text) }) {
        LayoutDirection.Rtl -> style.copy(textDirection = TextDirection.Rtl)
        LayoutDirection.Ltr -> style.copy(textDirection = TextDirection.Ltr)
        null -> style
    }

@Composable
private fun rememberMdLinkDisplay(
    visible: AnnotatedString,
    layout: () -> TextLayoutResult?,
): Pair<AnnotatedString, Modifier> {
    val links = remember(visible) { visible.getLinkAnnotations(0, visible.length) }
    val display = remember(visible) { visible.withoutLinkNodes() }
    return display to Modifier.mdLinkSupport(visible, links, layout)
}

private fun AnnotatedString.withoutLinkNodes(): AnnotatedString {
    val links = getLinkAnnotations(0, length)
    if (links.isEmpty()) return this
    return buildAnnotatedString {
        append(text)
        spanStyles.forEach { addStyle(it.item, it.start, it.end) }
        paragraphStyles.forEach { addStyle(it.item, it.start, it.end) }
        links.forEach { range ->
            range.item.styles?.style?.let { addStyle(it, range.start, range.end) }
        }
    }
}

private fun Modifier.mdLinkSupport(
    text: AnnotatedString,
    links: List<AnnotatedString.Range<LinkAnnotation>>,
    layout: () -> TextLayoutResult?,
): Modifier {
    if (links.isEmpty()) return this
    val actions = links.mapNotNull { range ->
        val clickable = range.item as? LinkAnnotation.Clickable ?: return@mapNotNull null
        val label = text.text.substring(range.start, range.end).trim().ifEmpty { clickable.tag }
        CustomAccessibilityAction(label) {
            clickable.linkInteractionListener?.onClick(clickable)
            true
        }
    }
    return this
        .semantics { if (actions.isNotEmpty()) customActions = actions }
        .pointerInput(links) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                if (up.isConsumed) return@awaitEachGesture
                val moved = (up.position - down.position).getDistance()
                val elapsed = up.uptimeMillis - down.uptimeMillis
                if (moved > viewConfiguration.touchSlop || elapsed >= viewConfiguration.longPressTimeoutMillis) {
                    return@awaitEachGesture
                }
                val offset = layout()?.getOffsetForPosition(up.position) ?: return@awaitEachGesture
                val hit = links.firstOrNull { offset in it.start until it.end }?.item ?: return@awaitEachGesture
                hit.linkInteractionListener?.onClick(hit)
            }
        }
}
