package io.github.eslamasabry.oc.ui.kit.nav

import io.github.eslamasabry.oc.ui.kit.foundation.kitScrollCue
import io.github.eslamasabry.oc.ui.kit.foundation.kitRestsWhole
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.collectLatest
import io.github.eslamasabry.oc.ui.kit.frame.ScrollFadeRules
import io.github.eslamasabry.oc.ui.kit.frame.kitScrollFade
import androidx.compose.foundation.ExperimentalFoundationApi
import io.github.eslamasabry.oc.ui.kit.frame.kitPageGutter
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextDirection
import kotlin.math.ceil
import kotlin.math.roundToInt
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.eslamasabry.oc.ui.design.generated.FlutterKitTokens
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.SurfaceRole
import io.github.eslamasabry.oc.ui.design.tokens.KitShapeId
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.design.tokens.SurfaceLevel
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.foundation.KitGlyph
import io.github.eslamasabry.oc.ui.kit.foundation.KitSurfaceInput
import io.github.eslamasabry.oc.ui.kit.foundation.KitTappableRole
import io.github.eslamasabry.oc.ui.kit.foundation.kitAssert
import io.github.eslamasabry.oc.ui.kit.foundation.kitFocusRingWidth
import io.github.eslamasabry.oc.ui.kit.foundation.kitSurfaceLook
import io.github.eslamasabry.oc.ui.kit.foundation.kitTappable
import io.github.eslamasabry.oc.ui.kit.foundation.shape
import io.github.eslamasabry.oc.ui.kit.motion.KitMotion
import io.github.eslamasabry.oc.ui.kit.motion.KitSwapCount
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitAppDensity
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTokens
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTypography
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.kitNeedsYouBadgeSuffix
import io.github.eslamasabry.oc.ui.words.res.kitNeedsYouBadgeSuffix__eq1
import io.github.eslamasabry.oc.ui.words.res.kitTabLabel
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import io.github.eslamasabry.oc.ui.design.motion.KitHaptic
import io.github.eslamasabry.oc.ui.design.style.Corners
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.design.text.TextScalePolicy
import io.github.eslamasabry.oc.ui.kit.choice.rememberKitHaptics
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitStyle
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * One tab of a strip (Dart `KitTab`). [count] null while the first answer comes: no number, never "0". [mark] is a
 * small one-colour picture before the words (a provider's logo): it is drawn in the colour it is given, so the pill
 * turns it with the words.
 */
@Immutable
public data class KitTab(
    val label: String,
    val count: Int? = null,
    val needsYou: Int = 0,
    val icon: ImageVector? = null,
    val mark: (@Composable (tint: Color) -> Unit)? = null,
)

/** A keyboard arrow, physical. */
public enum class TabArrow { Left, Right }

/** How the body changes when a tab is chosen (plan 08 §5.9.2). */
public enum class TabBodyMotion { FadeThrough, CrossFade, Instant }

/** Dart `KitTabSwitcher`/`KitTabStrip` rules (B-KIT-050). */
public object TabRules {
    /**
     * The least a tab's words shrink to when the strip, packed, still has no place to rest on whole tabs ([fitAfter]).
     * The words never go below their own spec size either way.
     */
    public const val MIN_FIT: Float = 0.6f

    /**
     * The next shrink of a packed strip's words that overruns its window: the share of the window it now fills, with a
     * little room to spare, never below [MIN_FIT].
     */
    public fun fitAfter(fit: Float, view: Float, content: Float): Float =
        if (content <= 0f || view <= 0f) fit else maxOf(MIN_FIT, fit * (view / content) * FIT_SPARE)

    private const val FIT_SPARE = 0.98f

    public const val MIN_TABS: Int = 2
    public const val MAX_TABS: Int = 8

    /** The room the pill keeps above and below inside a tab's 48 dp target, in dp. */
    public const val PILL_INSET_DP: Int = 6

    /** How much thinner the pill is, top and bottom, at its longest stretch, in dp. */
    public const val PILL_SQUASH_DP: Float = 1.5f

    public fun validStrip(size: Int): Boolean = size in MIN_TABS..MAX_TABS

    public fun bodiesMatch(tabs: Int, bodies: Int): Boolean = tabs == bodies

    /** Counts loading show no number (never "0" for "not known yet"). */
    public fun countWords(count: Int?): String? = count?.toString()

    /** Arrows move in reading order: Right is next in LTR and previous in RTL. They stop at the ends. */
    public fun arrow(selected: Int, arrow: TabArrow, size: Int, rtl: Boolean): Int {
        val forward = (arrow == TabArrow.Right) != rtl
        return (selected + if (forward) 1 else -1).coerceIn(0, size - 1)
    }

    /**
     * Where a strip of tabs rests so that no tab is cut by either edge and the chosen tab is whole: the scroll value
     * nearest [value] whose window starts and ends between tabs (or at the line's own ends). Null when no window of this width starts and ends between tabs (the tabs overrun it by less than a tab): the strip
     * then packs its tabs closer. [lefts] and [widths] are the tabs in the line's own (left-to-right) coordinates, [max]
     * the scroll range and [view] the window's width; in a right-to-left line the scroll counts from the right.
     */
    internal fun restSnap(
        value: Int, max: Int, view: Float, lefts: FloatArray, widths: FloatArray, selected: Int, pad: Float, rtl: Boolean,
    ): Int? {
        if (max <= 0 || lefts.isEmpty()) return value
        fun at(v: Int): Float = if (rtl) (max - v).toFloat() else v.toFloat()
        fun back(x: Float): Int = (if (rtl) max - x else x).roundToInt().coerceIn(0, max)
        val tol = 0.5f
        val minLeft = lefts.min()
        val maxRight = lefts.indices.maxOf { lefts[it] + widths[it] }
        if (maxRight - minLeft <= view + tol) return null
        fun whole(x: Float): Boolean {
            val l = x
            val r = x + view
            for (i in lefts.indices) {
                val a = lefts[i]
                val b = a + widths[i]
                if (l > a + tol && l < b - tol) return false
                if (r > a + tol && r < b - tol) return false
            }
            val sel = selected.coerceIn(0, lefts.size - 1)
            val sa = lefts[sel]
            val sb = sa + widths[sel]
            return widths[sel] > view || (sa >= l - tol && sb <= r + tol)
        }
        val here = at(value)
        val candidates = ArrayList<Float>()
        candidates += 0f
        candidates += max.toFloat()
        for (i in lefts.indices) {
            // An edge a hair outside a tab lies in the gap beside it, so it cuts neither that tab nor its neighbour.
            candidates += (lefts[i] - EDGE_IN_GAP).coerceIn(0f, max.toFloat())
            candidates += (lefts[i] + widths[i] + EDGE_IN_GAP - view).coerceIn(0f, max.toFloat())
        }
        val best = candidates.filter { whole(it) }.minByOrNull { abs(it - here) } ?: return null
        return back(best)
    }

    /** A switcher without a strip (`KitTabSwitcher(index, bodies)`): its bodies fade, they do not page. */
    public fun bodyMotion(level: MotionLevel): TabBodyMotion =
        when (level) {
            MotionLevel.Full -> TabBodyMotion.FadeThrough
            MotionLevel.Calm -> TabBodyMotion.CrossFade
            MotionLevel.Off -> TabBodyMotion.Instant
        }

    /** A strip with no pages under it: its pill glides to a tapped tab only at Full; it jumps at Calm and Off. */
    public fun indicatorMoves(level: MotionLevel): Boolean = level == MotionLevel.Full

    /** The pill stretches toward the tab it is going to only at Full; at Calm and Off both edges keep the same pace. */
    public fun pillStretches(level: MotionLevel): Boolean = level == MotionLevel.Full

    /** A tap slides the pages to the tab at Full and Calm (Calm on the quick curve); Off shows the tab at once. */
    public fun tapSlides(level: MotionLevel): Boolean = level != MotionLevel.Off

    /** A tapped tab this many pages away or more has its neighbour brought next to it first: one page slides, never a row of them. */
    public const val FAR_TAB: Int = 2
}

/**
 * A strip of 2–8 labelled tabs with counts and a needs-you badge (Dart `KitTabStrip`; plan 06 §7.3, plan 08 §5.9.2).
 * Start-aligned; the chosen tab stands on the pill, its words in the pill's own ink. Scrolls sideways when the tabs do
 * not fit and keeps the pill in view. The strip is one Tab stop, entered on the chosen tab; Left and Right (mirrored
 * right to left) move focus, Home and End jump, Enter and Space choose: arrows never choose. [onSelected] is called
 * once per activation of a **different** tab. No disabled tab: a tab that cannot open is not shown.
 *
 * This form has no pages under it: the pill glides to the tab that was chosen. With pages, pass the pages'
 * [KitTabsState] instead and the pill follows the finger.
 *
 * States: default, counts loading, needs you, overflowing
 * Text: frame
 * Cap: Fill
 * Motion: the pill glides and stretches to the chosen tab (class Travel; Calm and Off jump); counts roll (KitSwapCount)
 * Replaces: KitTabStrip, KitTab, TeamBoardTabs (lib/ui/kit/motion/kit_tab_switcher.dart)
 */
@Composable
public fun KitTabStrip(
    tabs: List<KitTab>,
    selected: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    semanticsLabel: String? = null,
) {
    kitAssert(selected in tabs.indices) { "KitTabStrip: selected is not a tab" }
    val motion = KitMotion.state
    val specs = KitMotion.specs
    val place = remember { Animatable(selected.toFloat()) }
    LaunchedEffect(selected) {
        if (TabRules.indicatorMoves(motion.level)) place.animateTo(selected.toFloat(), specs.spatialFast())
        else place.snapTo(selected.toFloat())
    }
    TabStrip(
        tabs = tabs,
        selected = selected,
        onSelected = onSelected,
        position = { place.value },
        elastic = TabRules.pillStretches(motion.level),
        modifier = modifier,
        semanticsLabel = semanticsLabel,
        gutter = kitPageGutter(),
    )
}

/**
 * The strip over pages a finger can drag ([KitTabPages] with the same [state]). The pill is wherever the pages are,
 * frame for frame: half-way through a swipe it lies half-way between the two tabs with the width in between, and a
 * label it covers in part is two-coloured, split at the pill's edge. A tap slides the pages to that tab and the pill
 * crosses the tabs between. Everything else is as the plain strip.
 *
 * States: default, counts loading, needs you, overflowing, dragging
 * Text: frame
 * Cap: Fill
 * Motion: the pill follows the pages (class Follow, every level); at Full it stretches toward the tab it is going to
 * Hidden: swiping the pages changes the tab; every tab is also a tap away
 */
@Composable
public fun KitTabStrip(
    tabs: List<KitTab>,
    state: KitTabsState,
    modifier: Modifier = Modifier,
    semanticsLabel: String? = null,
) {
    TabStrip(
        tabs = tabs,
        selected = state.index.coerceIn(0, (tabs.size - 1).coerceAtLeast(0)),
        onSelected = state::choose,
        position = state.place,
        elastic = TabRules.pillStretches(KitMotion.state.level),
        modifier = modifier,
        semanticsLabel = semanticsLabel,
        gutter = kitPageGutter(),
    )
}

/** Counts how often a strip's parts were composed: a drag must not add to it (the pill moves in layout and draw). */
internal object TabStripProbe {
    var compositions: Int = 0
}

/**
 * The strip itself. [position] is read only while laying out the pill's face and while drawing, never while composing:
 * a frame of a drag re-runs one small layout and the strip's drawing, and composes nothing.
 *
 * Three layers share one layout: the pill, the tabs with their words in the resting ink, and the same words again in
 * the pill's ink. The resting words are drawn outside the pill's outline only and the pill's words inside it only, so a
 * label the pill half covers is split exactly at its edge. No blend mode is involved, so it holds on glass too.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun TabStrip(
    tabs: List<KitTab>,
    selected: Int,
    onSelected: (Int) -> Unit,
    position: () -> Float,
    elastic: Boolean,
    modifier: Modifier,
    semanticsLabel: String?,
    gutter: Dp,
    /** The most tabs this strip takes. A kit part whose tabs are data (one per provider) lifts the strip's usual limit. */
    maxTabs: Int = TabRules.MAX_TABS,
) {
    kitAssert(tabs.size in TabRules.MIN_TABS..maxTabs) { "KitTabStrip: a strip holds ${TabRules.MIN_TABS}–${TabRules.MAX_TABS} tabs" }
    SideEffect { TabStripProbe.compositions++ }
    val colors = LocalKitColors.current
    val tokens = LocalKitTokens.current
    val style = LocalKitStyle.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptics = rememberKitHaptics()
    val scroll = rememberScrollState()
    val model = remember { TabPillModel() }
    val focus = remember(tabs.size) { List(tabs.size) { FocusRequester() } }
    val quiet = remember(tabs.size) { List(tabs.size) { NoFocusFill() } }
    // Only one tab can take focus at a time: the chosen one, until an arrow moves it (the Dart strip excludes the others
    // from focus traversal).
    var roving by remember(selected, tabs.size) { mutableIntStateOf(selected) }
    var moving by remember { mutableStateOf(false) }
    LaunchedEffect(roving, moving) {
        if (moving) {
            focus.getOrNull(roving)?.requestFocus()
            moving = false
        }
    }
    // The strip follows the pill: its scroll is the pill's own place (TabPill.stripScroll), set as the pages move. A
    // strip the person has scrolled by hand eases back under the pill as the pages travel, never in one jump.
    val padPx = with(LocalDensity.current) { gutter.toPx() }
    val appDensity = LocalKitAppDensity.current ?: LocalDensity.current
    // A strip that overruns its window by less than a tab has no place to rest on whole tabs: it packs to compact
    // padding (8 dp), shrinks large text toward spec size, and falls back to 4 dp only on narrow widths.
    var pack by remember(tabs, appDensity.fontScale) { mutableIntStateOf(0) }
    var fit by remember(tabs, appDensity.fontScale) { mutableFloatStateOf(1f) }
    var extraGap by remember(tabs, appDensity.fontScale) { mutableIntStateOf(0) }
    val browse = LocalTabBrowse.current
    val browsed = remember { StripBrowse() }
    val fadePx = with(LocalDensity.current) { ScrollFadeRules.DEFAULT_WIDTH_DP.dp.toPx() }
    // A browsed strip's chosen tab rests clear of the edge fades (the picker's first and last providers too).
    val clearOfFade: (Int) -> Int = { v ->
        val window = TabWindow(scroll.maxValue, scroll.viewportSize.toFloat(), fadePx, rtl)
        if (browse) TabBrowse.clear(v, window, model.slots, selected) else v
    }
    val selectedNow by rememberUpdatedState(selected)
    // A browsed strip marks a hand scroll: a finger's drag, or any scroll (a fling, a wheel) the strip did not make.
    LaunchedEffect(scroll, browse) {
        if (browse) {
            scroll.interactionSource.interactions.collect { seen ->
                if (seen is DragInteraction.Start) browsed.mark(selectedNow)
            }
        }
    }
    LaunchedEffect(scroll, browse) {
        if (browse) {
            snapshotFlow { scroll.isScrollInProgress }.collect { moving ->
                if (moving && browsed.own == 0) browsed.mark(selectedNow)
            }
        }
    }
    val rest: (Int) -> Int = { v ->
        val s = model.slots
        val view = scroll.viewportSize.toFloat()
        clearOfFade(TabRules.restSnap(v, scroll.maxValue, view, s.lefts, s.widths, selected, padPx, rtl) ?: v)
    }
    LaunchedEffect(model, scroll, rtl, elastic) {
        var last = Float.NaN
        snapshotFlow {
            val s = model.slots
            if (s.lefts.isEmpty() || scroll.viewportSize == 0) Float.NaN else position()
        }.collect { p ->
            if (p.isNaN()) return@collect
            val s = model.slots
            val view = scroll.viewportSize.toFloat()
            fun target(at: Float): Float =
                TabPill.stripScroll(
                    TabPill.left(s.lefts, s.widths, at, elastic), TabPill.right(s.lefts, s.widths, at, elastic), view, s.content, rtl,
                )
            if (last.isNaN()) {
                browsed.mine { scroll.scrollTo(rest(target(p).roundToInt())) }
            } else if (p != last) {
                val goal =
                    browsed.follow(last, p, scroll.value.toFloat(), selectedNow) { target(it) } ?: run {
                        val off = scroll.value - target(last)
                        val keep = (1f - STRIP_RETURN * abs(p - last)).coerceIn(0f, 1f)
                        target(p) + off * keep
                    }
                scroll.dispatchRawDelta(goal - scroll.value)
            }
            last = p
        }
    }
    // A strip that overflows never comes to rest with a tab cut by an edge: once the pages stop and no finger is on it,
    // it eases to the nearest place that starts and ends between tabs and keeps the chosen tab whole (a browsed strip
    // swiped by hand: the nearest such place, chosen tab or not).
    LaunchedEffect(model, scroll, rtl, selected, pack, fit, extraGap) {
        snapshotFlow {
            val s = model.slots
            if (s.lefts.isEmpty() || scroll.viewportSize == 0 || scroll.isScrollInProgress) null else Triple(position(), scroll.value, s)
        }.filterNotNull().collectLatest {
            delay(STRIP_SETTLE_MS)
            val s = model.slots
            val view = scroll.viewportSize.toFloat()
            val goal = TabRules.restSnap(scroll.value, scroll.maxValue, view, s.lefts, s.widths, selected, padPx, rtl)
            val resting =
                browsed.rest(goal, selected, clearOfFade) {
                    TabBrowse.rest(scroll.value, scroll.maxValue, view, s, rtl)
                }
            when {
                goal == null && pack == 0 -> pack = 1
                goal == null && appDensity.fontScale > 1f && fit > TabRules.MIN_FIT ->
                    fit = TabRules.fitAfter(fit, view, s.content)
                goal == null && pack == 1 -> pack = 2
                goal == null -> {
                    val fallback = TabRestFallback.centerWithinViewport(s, scroll.value, scroll.maxValue, view, rtl)
                    if (fallback != null) {
                        if (fallback != scroll.value) browsed.mine { scroll.animateScrollTo(fallback) }
                    } else if (extraGap < (view / MAX_SPREAD_DIVISOR).toInt()) {
                        val step = TabRestFallback.spreadToClearCut(s, view, selected, rtl)
                        if (step > 0) extraGap += step
                    }
                }
                resting != null && resting != scroll.value -> browsed.mine { scroll.animateScrollTo(resting) }
            }
        }
    }
    val solid = style.style == Style.Solid
    // Solid's pill is ink with the ground's colour for its words, the strongest pair the theme has; every other style
    // paints its own chosen control (glass, a pressed-in well, a hard block, an ink box) and says which ink reads on it.
    val look =
        kitSurfaceLook(
            KitSurfaceInput(
                role = SurfaceRole.Control, shape = KitShapeId.Pill, level = SurfaceLevel.Surface3,
                ownFill = if (solid) colors.text1 else colors.surface3, selected = true,
            ),
        )
    val ink = colors.text1
    val onPill = if (solid) colors.ground else look.words ?: colors.text1
    val resting = colors.text2
    val inset = TabRules.PILL_INSET_DP.dp
    val squash = TabRules.PILL_SQUASH_DP.dp
    val corner: Dp = if (style.knobs.corners == Corners.Sharp) style.spec.tokens.sharpRadius.dp else (-1).dp
    val pressShape = remember(inset, corner) { TabPillShape(inset, corner) }
    val ringColor = colors.accent
    val ringWidth = kitFocusRingWidth()
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val gap = Space.S2.dp // F: lib/ui/kit/motion/kit_tab_switcher.dart:228
    // C08: a strip wider than the window fades out at the edge with more past it (the board's "Don" stood cut there).
    Box(modifier.clipToBounds().kitScrollFade(scroll).testTag("kit-tab-strip")) {
      CompositionLocalProvider(LocalTabFit provides fit) {
        Layout(
            modifier =
                Modifier.horizontalScroll(scroll)
                    .kitScrollCue("edge fade")
                    .kitRestsWhole("tab strip")
                    .semantics {
                        selectableGroup()
                        if (semanticsLabel != null) paneTitle = semanticsLabel
                    }
                    .onFocusChanged { if (!it.hasFocus && !moving) roving = selected }
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val last = tabs.size - 1
                        val target =
                            when (e.key) {
                                Key.DirectionLeft -> TabRules.arrow(roving, TabArrow.Left, tabs.size, rtl)
                                Key.DirectionRight -> TabRules.arrow(roving, TabArrow.Right, tabs.size, rtl)
                                Key.MoveHome -> 0
                                Key.MoveEnd -> last
                                else -> return@onPreviewKeyEvent false
                            }
                        if (target != roving) {
                            roving = target
                            moving = true
                        }
                        true
                    },
            content = {
                // 1. The pill.
                if (solid) {
                    Box(
                        Modifier.testTag("kit-tab-pill").drawBehind {
                            if (model.slots.lefts.isEmpty()) return@drawBehind
                            model.measure(position(), elastic, inset.toPx(), squash.toPx(), corner.toPx(), snap = false)
                            drawPath(model.outline(0f, 0f), ink)
                        },
                    )
                } else {
                    Box(
                        Modifier
                            .layout { measurable, constraints ->
                                val has = model.slots.lefts.isNotEmpty()
                                if (has) model.measure(position(), elastic, inset.toPx(), squash.toPx(), corner.toPx(), snap = true)
                                val w = if (has) (model.right - model.left).roundToInt().coerceAtLeast(0) else 0
                                val h = if (has) (model.bottom - model.top).roundToInt().coerceAtLeast(0) else 0
                                val x = model.left.roundToInt()
                                val y = model.top.roundToInt()
                                val face = measurable.measure(Constraints.fixed(w, h))
                                layout(constraints.maxWidth, constraints.maxHeight) { face.place(x, y) }
                            }
                            .testTag("kit-tab-pill")
                            .then(look.modifier),
                    )
                }
                // 2. The tabs: what is pressed, focused and read aloud, their words in the resting ink.
                tabs.forEachIndexed { i, tab ->
                    val chosen = i == selected
                    var ring by remember { mutableStateOf(false) }
                    val count = TabRules.countWords(tab.count)
                    val spoken = if (count != null) stringResource(Res.string.kitTabLabel, tab.label, count) else tab.label
                    // The badge is picture only; its count is spoken with the tab, as KitNeedsYouBadge does
                    // (F: lib/ui/kit/kit_needs_you.dart kitNeedsYouBadgeSuffix).
                    val needsYouWords =
                        when {
                            tab.needsYou <= 0 -> null
                            tab.needsYou == 1 -> stringResource(Res.string.kitNeedsYouBadgeSuffix__eq1)
                            else -> pluralStringResource(Res.plurals.kitNeedsYouBadgeSuffix, tab.needsYou, tab.needsYou)
                        }
                    Box(
                        Modifier
                            .heightIn(min = tokens.minTarget.dp)
                            .focusProperties { canFocus = i == roving }
                            .focusRequester(focus[i])
                            .onFocusChanged { ring = it.isFocused }
                            .kitTappable(
                                onClick = {
                                    if (!chosen) {
                                        haptics(KitHaptic.Select)
                                        onSelected(i)
                                    }
                                },
                                role = KitTappableRole.Tab, shape = KitShapeId.Pill, interactionSource = quiet[i], pressClip = pressShape,
                            )
                            .drawWithContent {
                                drawContent()
                                if (ring && keyboard) {
                                    val w = ringWidth.toPx()
                                    val top = inset.toPx()
                                    // the ring is deflated by half its width to stay inside (F: lib/ui/kit/kit_tappable.dart:277)
                                    pillPath(model.path, w / 2, top + w / 2, size.width - w / 2, size.height - top - w / 2, pressShape.radiusPx(size.height - 2 * top, this))
                                    drawPath(model.path, ringColor, style = Stroke(w))
                                }
                            }
                            .semantics(mergeDescendants = true) {
                                this.selected = chosen
                                contentDescription = spoken
                                if (needsYouWords != null) stateDescription = needsYouWords
                            }
                            .tabSplit(model, i, onPill = false, position, elastic, inset, squash, corner, snap = !solid)
                            .padding(horizontal = tabHorizontalPadding(pack)),
                        contentAlignment = Alignment.Center,
                    ) {
                        // A count stays in the first ink beside its quieter word, as it always has.
                        TabFace(tab, resting, colors.text1, rtl)
                    }
                }
                // 3. The same words in the pill's ink: picture only, shown inside the pill's outline.
                tabs.forEachIndexed { i, tab ->
                    Box(
                        Modifier
                            .clearAndSetSemantics {}
                            .tabSplit(model, i, onPill = true, position, elastic, inset, squash, corner, snap = !solid)
                            .padding(horizontal = tabHorizontalPadding(pack)),
                        contentAlignment = Alignment.Center,
                    ) {
                        TabFace(tab, onPill, onPill, rtl)
                    }
                }
            },
        ) { measurables, constraints ->
            val n = tabs.size
            val pad = gutter.roundToPx()
            val between = (if (pack > 0) Space.S1.dp else gap).roundToPx() + extraGap
            val loose = Constraints(maxHeight = constraints.maxHeight)
            val base = ArrayList<Placeable>(n)
            var height = 0
            var wide = 2 * pad + between * (n - 1)
            for (i in 0 until n) {
                val p = measurables[1 + i].measure(loose)
                base += p
                height = maxOf(height, p.height)
                wide += p.width
            }
            val width = maxOf(wide, constraints.minWidth)
            val lefts = FloatArray(n)
            val widths = FloatArray(n)
            var x = if (layoutDirection == LayoutDirection.Rtl) width - pad else pad
            for (i in 0 until n) {
                val w = base[i].width
                if (layoutDirection == LayoutDirection.Rtl) x -= w
                lefts[i] = x.toFloat()
                widths[i] = w.toFloat()
                x += if (layoutDirection == LayoutDirection.Rtl) -between else w + between
            }
            if (!model.slots.same(lefts, widths, height.toFloat(), width.toFloat())) {
                model.slots = TabSlots(lefts, widths, height.toFloat(), width.toFloat())
            }
            val over = ArrayList<Placeable>(n)
            for (i in 0 until n) over += measurables[1 + n + i].measure(Constraints.fixed(base[i].width, base[i].height))
            val pill = measurables[0].measure(Constraints.fixed(width, height))
            layout(width, height) {
                pill.place(0, 0)
                for (i in 0 until n) {
                    val top = (height - base[i].height) / 2
                    base[i].place(lefts[i].toInt(), top)
                    over[i].place(lefts[i].toInt(), top)
                }
            }
        }
      }
    }
}

/** Horizontal pill padding across the three packing steps: normal (12 dp), compact (8 dp), tight (4 dp). */
private fun tabHorizontalPadding(pack: Int): Dp =
    when (pack) {
        0 -> Space.S3.dp
        1 -> Space.S2.dp
        else -> Space.S1.dp
    }

/**
 * A strip a person browses (the model sheet's providers), off by default: swiped by hand, it rests near where the
 * finger left it ([TabBrowse.rest]) instead of going back to the chosen tab, until a tab is chosen or the pages
 * move. Provided around a [TabStrip] by the kit part that owns it.
 */
internal val LocalTabBrowse = androidx.compose.runtime.staticCompositionLocalOf { false }

/** How far a packed strip's words are shrunk to fit ([TabRules.fitAfter]); 1 = their usual size. */
private val LocalTabFit = androidx.compose.runtime.compositionLocalOf { 1f }

/** How fast a strip scrolled away by hand comes back under the pill: all of the way in half a page of travel. */
private const val STRIP_RETURN: Float = 2f

/** A swiped strip takes a place whole at both edges only within this share of its window (a quarter). */
private const val BROWSE_REACH: Float = 4f

/** How far outside a tab a window's edge is put: inside the gap between two tabs (they are at least 4 dp apart). */
private const val EDGE_IN_GAP: Float = 2f

/** Half-pixel edge tolerance when checking whether a tab is clipped by the strip viewport. */
private const val TAB_EDGE_TOL: Float = 0.5f

/** Maximum extra inter-tab gap share of the viewport width used to clear an un-snappable edge cut. */
private const val MAX_SPREAD_DIVISOR: Float = 4f

/** Fallback adjustments used after tab-strip packing is exhausted so no resting tab is cut by an edge. */
private object TabRestFallback {
    /**
     * When every tab fits inside [view] after packing has already been exhausted, returns a scroll offset inside the
     * outer gutters so no tab is clipped by either edge.
     */
    fun centerWithinViewport(slots: TabSlots, value: Int, max: Int, view: Float, rtl: Boolean): Int? {
        val lefts = slots.lefts
        val widths = slots.widths
        val minLeft = if (max > 0) lefts.minOrNull() else null
        val maxRight =
            if (minLeft != null) lefts.indices.maxOf { lefts[it] + widths[it] } else Float.POSITIVE_INFINITY
        if (minLeft == null || maxRight - minLeft > view + TAB_EDGE_TOL) return null
        val here = if (rtl) (max - value).toFloat() else value.toFloat()
        val lo = (maxRight - view).coerceAtLeast(0f)
        val hi = minLeft.coerceAtMost(max.toFloat())
        val centered = ((minLeft + maxRight - view) / 2f).coerceIn(0f, max.toFloat())
        val x = if (lo <= hi) here.coerceIn(lo, hi) else centered
        return (if (rtl) max - x else x).roundToInt().coerceIn(0, max)
    }

    /**
     * Extra gap per tab (px) when even packed tabs have no scroll offset that leaves every visible tab whole: nudges
     * the partially visible tab just past the viewport edge so the resting strip never shows a cut tab.
     */
    fun spreadToClearCut(slots: TabSlots, view: Float, selected: Int, rtl: Boolean): Int {
        val n = slots.lefts.size
        if (n < 2 || view <= 0f) return 0
        val sel = selected.coerceIn(0, n - 1)
        val endRight = slots.lefts[sel] + slots.widths[sel] + EDGE_IN_GAP
        val startEdge = if (sel == 0) 0f else (slots.lefts[sel] - EDGE_IN_GAP).coerceAtLeast(0f)
        val afterEdge = if (!rtl) startEdge + view else endRight - view
        val beforeEdge = if (!rtl) endRight - view else endRight
        return cutClearanceStep(slots, sel, sel + 1 until n, afterEdge, pushRight = !rtl)
            ?: cutClearanceStep(slots, sel, sel - 1 downTo 0, beforeEdge, pushRight = rtl)
            ?: 0
    }

    private fun cutClearanceStep(
        slots: TabSlots,
        sel: Int,
        indices: IntProgression,
        edge: Float,
        pushRight: Boolean,
    ): Int? {
        val lefts = slots.lefts
        val widths = slots.widths
        val cut = indices.firstOrNull { i ->
            lefts[i] < edge - TAB_EDGE_TOL && lefts[i] + widths[i] > edge + TAB_EDGE_TOL
        } ?: return null
        val needed =
            if (pushRight) edge - lefts[cut] + EDGE_IN_GAP else lefts[cut] + widths[cut] - edge + EDGE_IN_GAP
        return ceil(needed / abs(cut - sel)).toInt().coerceAtLeast(1)
    }
}

/** A strip's window: its scroll range, its width, its edge fades' width (all px) and its reading direction. */
internal class TabWindow(val max: Int, val view: Float, val fade: Float, val rtl: Boolean)

/** Where a browsed strip ([LocalTabBrowse]) comes to rest once a finger has swiped it. */
internal object TabBrowse {
    /**
     * Where a strip swiped by hand ([LocalTabBrowse]) rests: near where the finger left it, on the nearest place that
     * starts or ends between tabs, or on a place whole at both edges when one lies within a quarter of the window of
     * it and keeps every tab that was whole there (a short end tab is never pushed out). A long strip has few such
     * places, and the nearest can be the line's start: going there would undo the swipe.
     */
    fun rest(value: Int, max: Int, view: Float, slots: TabSlots, rtl: Boolean): Int {
        if (max <= 0 || slots.lefts.isEmpty()) return value
        val here = if (rtl) (max - value).toFloat() else value.toFloat()
        val all = restCandidates(max, view, slots.lefts, slots.widths)
        val edge = all.minBy { abs(it - here) }
        val kept = slots.lefts.indices.filter { shows(edge, view, slots, it) }
        val near =
            all.filter { x ->
                abs(x - edge) <= view / BROWSE_REACH && cutsNone(x, view, slots.lefts, slots.widths) &&
                    kept.all { shows(x, view, slots, it) }
            }.minByOrNull { abs(it - edge) }
        val x = near ?: edge
        return (if (rtl) max - x else x).roundToInt().coerceIn(0, max)
    }

    /** The line's two ends and, for each tab, the windows whose start or end lies in the gap beside it. */
    private fun restCandidates(max: Int, view: Float, lefts: FloatArray, widths: FloatArray): List<Float> {
        val top = max.toFloat()
        val out = arrayListOf(0f, top)
        for (i in lefts.indices) {
            out += (lefts[i] - EDGE_IN_GAP).coerceIn(0f, top)
            out += (lefts[i] + widths[i] + EDGE_IN_GAP - view).coerceIn(0f, top)
        }
        return out
    }

    /**
     * [value] moved as little as it takes for tab [selected] to clear the edge fades that show (where more of the line
     * lies past an edge). Near an end the strip goes to the end itself, so that fade is gone.
     */
    fun clear(value: Int, window: TabWindow, slots: TabSlots, selected: Int): Int {
        val max = window.max
        if (max <= 0 || selected !in slots.lefts.indices) return value
        val a = slots.lefts[selected]
        val b = a + slots.widths[selected]
        val top = max.toFloat()
        var x = if (window.rtl) top - value else value.toFloat()
        if (x < top && b > x + window.view - window.fade) x = minOf(top, b - window.view + window.fade)
        if (x > 0f && a < x + window.fade) x = maxOf(0f, a - window.fade)
        return (if (window.rtl) top - x else x).roundToInt().coerceIn(0, max)
    }

    /** Whether tab [i] lies whole inside a window starting at [x]. */
    private fun shows(x: Float, view: Float, slots: TabSlots, i: Int): Boolean =
        slots.lefts[i] >= x - TAB_EDGE_TOL && slots.lefts[i] + slots.widths[i] <= x + view + TAB_EDGE_TOL

    /** Whether a window starting at [x] cuts no tab at either edge. */
    private fun cutsNone(x: Float, view: Float, lefts: FloatArray, widths: FloatArray): Boolean =
        lefts.indices.none { i ->
            val a = lefts[i] + TAB_EDGE_TOL
            val b = lefts[i] + widths[i] - TAB_EDGE_TOL
            (x > a && x < b) || (x + view > a && x + view < b)
        }
}

/**
 * A browsed strip ([LocalTabBrowse]) a finger swiped: [from] is the chosen tab it was swiped away from (-1: not
 * swiped). The strip then rests where it was left; once a tab is chosen it glides from there to that tab as the pill
 * travels, never back past the start first.
 */
private class StripBrowse {
    var from: Int = -1

    /** Above zero while the strip scrolls itself ([mine]): such a scroll is not the person's. */
    var own: Int = 0
    private var glide: StripGlide? = null

    suspend fun mine(move: suspend () -> Unit) {
        own++
        try {
            move()
        } finally {
            own--
        }
    }

    /** A hand scroll away from [selected]: the strip rests where it is left, and any glide is over. */
    fun mark(selected: Int) {
        from = selected
        glide = null
    }

    /** Where the strip goes as the pill moves from [last] to [p]; null: the strip follows the pill as usual. */
    fun follow(last: Float, p: Float, scroll: Float, selected: Int, target: (Float) -> Float): Float? {
        if (glide?.to != selected) glide = null
        if (from >= 0 && selected.toFloat() != last) glide = StripGlide(last, scroll, selected)
        from = -1
        val g = glide ?: return null
        val at = g.at(p, target(g.to.toFloat()))
        if (at == null || p == g.to.toFloat()) glide = null
        return at
    }

    /**
     * The resting place: [goal] keeps the chosen tab whole, moved by [clear] out from under the edge fades; a swiped
     * strip takes [free] instead when [goal] exists at all. A strip at rest has no glide left.
     */
    fun rest(goal: Int?, selected: Int, clear: (Int) -> Int, free: () -> Int?): Int? {
        glide = null
        return if (goal != null && from == selected) free() ?: goal else goal?.let(clear)
    }
}

/** The strip's way from [start] (left by hand) to under tab [to], in step with the pill going from [from] to [to]. */
private class StripGlide(val from: Float, val start: Float, val to: Int) {
    /** The scroll at pill place [p] toward [goal]; null once a finger takes the pages outside the way. */
    fun at(p: Float, goal: Float): Float? {
        val t = (p - from) / (to - from)
        return if (t < 0f || t > 1f) null else start + (goal - start) * t
    }
}

/** How long a strip stays still before it eases to a place where no tab is cut. */
private const val STRIP_SETTLE_MS: Long = 120L

/** A tab's words, mark, count and badge in one ink ([label]) with the count in [number]. Drawn twice per tab. */
@Composable
private fun TabFace(tab: KitTab, label: Color, number: Color, rtl: Boolean) {
    SideEffect { TabStripProbe.compositions++ }
    val tokens = LocalKitTokens.current
    // The badge sits at the words' top-end corner and takes no room of its own, so the words leave it
    // BADGE_MIN_WIDTH after them (F: lib/ui/kit/motion/kit_tab_switcher.dart:362).
    Box {
        Box(Modifier.padding(end = if (tab.needsYou > 0) FlutterKitTokens.BADGE_MIN_WIDTH.dp else 0.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.S1.dp),
            ) {
                tab.mark?.invoke(label)
                tab.icon?.let { KitGlyph(it, label, tokens.smallIcon.dp) }
                TabText(tab.label, TypeRole.Label, label, TextScalePolicy.FRAME_CAP, tabular = false)
                if (tab.count != null) {
                    KitSwapCount(tab.count) { n ->
                        TabText(n.toString(), TypeRole.Label, number, TextScalePolicy.FRAME_CAP, tabular = true)
                    }
                }
            }
        }
        if (tab.needsYou > 0) NeedsYouBadge(tab.needsYou, rtl, Modifier.align(Alignment.TopEnd))
    }
}

/**
 * Draws a tab's words on one side of the pill's outline: inside it ([onPill]) or outside it. A tab the pill does not
 * touch draws as it is, or not at all; only the one or two it crosses are clipped.
 */
private fun Modifier.tabSplit(
    model: TabPillModel,
    index: Int,
    onPill: Boolean,
    position: () -> Float,
    elastic: Boolean,
    inset: Dp,
    squash: Dp,
    corner: Dp,
    snap: Boolean,
): Modifier =
    drawWithContent {
        val slots = model.slots
        if (index >= slots.lefts.size) {
            if (!onPill) drawContent()
            return@drawWithContent
        }
        model.measure(position(), elastic, inset.toPx(), squash.toPx(), corner.toPx(), snap)
        val x = slots.lefts[index]
        val y = (slots.height - size.height) / 2f
        if (model.right <= x || model.left >= x + size.width) {
            if (!onPill) drawContent()
            return@drawWithContent
        }
        clipPath(model.outline(-x, -y), if (onPill) ClipOp.Intersect else ClipOp.Difference) { this@drawWithContent.drawContent() }
    }

/** The pill's outline inside a tab's own box: what a press fills and the focus ring follows. */
private class TabPillShape(private val inset: Dp, private val corner: Dp) : Shape {
    fun radiusPx(height: Float, density: Density): Float {
        val round = height / 2f
        val c = with(density) { corner.toPx() }
        return if (c < 0f) round else minOf(c, round)
    }

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val top = with(density) { inset.toPx() }.coerceAtMost(size.height / 2f)
        val r = radiusPx(size.height - 2 * top, density)
        return Outline.Rounded(RoundRect(0f, top, size.width, size.height - top, CornerRadius(r, r)))
    }
}

/**
 * One line of a tab's words or numbers: at the platform's size, or never above [cap] × the spec size when [cap] is
 * given (the badge's clamp, laid out as [KitText] lays out frame text), with tabular figures when [tabular] (Dart
 * `tabular: true`). The box takes the line's width to the nearest pixel, not the next one up, so a row of tabs adds up
 * as it does where text is laid out in fractions of a pixel.
 */
@Composable
private fun TabText(text: String, role: TypeRole, color: Color, cap: Float?, tabular: Boolean) {
    val base = LocalKitTypography.current.style(role)
    val app = LocalKitAppDensity.current ?: LocalDensity.current
    val spec = base.fontSize.value
    val capped = if (cap == null) spec else minOf(with(app) { spec.sp.toDp().value }, spec * cap)
    // A packed strip that still overruns shrinks its words, never below their own spec size.
    val target = if (cap == null || capped <= spec) capped else maxOf(spec, capped * LocalTabFit.current)
    val k = target / spec
    val style: TextStyle =
        base.copy(
            color = color,
            fontSize = if (cap == null) base.fontSize else target.sp,
            lineHeight = if (cap == null) base.lineHeight else (base.lineHeight.value * k).sp,
            letterSpacing = if (cap == null) base.letterSpacing else (base.letterSpacing.value * k).sp,
            fontFeatureSettings = if (tabular) "tnum" else null,
            textDirection = TextDirection.Content,
        )
    var width by remember(text, style) { mutableFloatStateOf(-1f) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val line =
        Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val w = if (width < 0f) placeable.width else width.roundToInt()
            layout(w, placeable.height) { placeable.place(if (rtl) w - placeable.width else 0, 0) }
        }
    val shown: @Composable () -> Unit = {
        BasicText(
            text,
            line,
            style = style,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            onTextLayout = { width = it.multiParagraph.getLineRight(0) - it.multiParagraph.getLineLeft(0) },
        )
    }
    if (cap == null) shown() else CompositionLocalProvider(LocalDensity provides Density(app.density, 1f), shown)
}

/**
 * The needs-you badge on a tab (Dart `KitNeedsYou.badge`): the amber pill with its count, past the top-end corner of its
 * child by [FlutterKitTokens.BADGE_OFFSET] on both axes, at least 18 × 18, its number at most 1.3× (A11Y-8). The
 * words say the count already, so the pill is picture only.
 */
@Composable
private fun NeedsYouBadge(count: Int, rtl: Boolean, modifier: Modifier = Modifier) {
    val colors = LocalKitColors.current
    val off = with(LocalDensity.current) { FlutterKitTokens.BADGE_OFFSET.dp.roundToPx() }
    Box(
        modifier
            .offset { IntOffset(if (rtl) -off else off, -off) }
            .sizeIn(minWidth = FlutterKitTokens.BADGE_MIN_WIDTH.dp, minHeight = FlutterKitTokens.BADGE_HEIGHT.dp)
            .background(colors.attentionFill, KitShapeId.Pill.shape())
            .padding(horizontal = Space.S1.dp)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        val shown = if (count > 99) 100 else count // F: lib/ui/kit/kit_needs_you.dart:301,317
        KitSwapCount(shown) { n ->
            TabText(if (n > 99) "99+" else n.toString(), TypeRole.Caption, colors.onAttentionFill, FlutterKitTokens.BADGE_TEXT_SCALE_MAX, tabular = true) // F: lib/ui/kit/kit_needs_you.dart:301,317
        }
    }
}

/** An interaction source whose indication never sees focus: a focused tab shows the ring only, no fill (Dart paints the ring alone). */
private class NoFocusFill(private val inner: MutableInteractionSource = MutableInteractionSource()) : MutableInteractionSource {
    override val interactions: Flow<Interaction> = inner.interactions.filter { it !is FocusInteraction }
    override suspend fun emit(interaction: Interaction) = inner.emit(interaction)
    override fun tryEmit(interaction: Interaction): Boolean = inner.tryEmit(interaction)
}
