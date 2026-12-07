package io.github.eslamasabry.oc.ui.kit.chip

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.gate.flicker.FlickerMode
import io.github.eslamasabry.oc.ui.gate.flicker.FrameRecorder
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiOptions
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.InWindow
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.foundation.KitDivider
import io.github.eslamasabry.oc.ui.kit.foundation.KitLayoutMarks
import io.github.eslamasabry.oc.ui.kit.foundation.kitShadowReach
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A rest-whole chip row decides which chips fit and whether a "+N" cue is needed before anything is drawn, so
 * neither a "+N" mark nor any chip appears for a single frame and disappears on wide or narrow widths.
 */
@OptIn(ExperimentalTestApi::class)
class KitFilterChipsFlickerTest {
    private val chips = listOf("All projects", "All connections", "Running")
    private val strict = KitUiOptions(mode = FlickerMode.Fail)

    private fun walkWidth(widthDp: Int, style: Style = Style.Solid, fontScale: Float = 1f) {
        val seenFrames = LinkedHashMap<String, MutableList<Int>>()
        kitUiTest(WINDOW_W, WINDOW_H, options = strict) {
            mainClock.autoAdvance = false
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                    KitTheme(
                        appearance = KitAppearance(motion = MotionLevel.Off, style = style),
                        platform = FakeKitPlatform(),
                        localeTag = "en",
                        stillFrame = true,
                    ) {
                        InWindow(WINDOW_W, WINDOW_H) {
                            Box(Modifier.width(widthDp.dp)) {
                                KitFilterChips(bleed = true, restWhole = true) {
                                    for (label in chips) {
                                        KitChip(
                                            label = label,
                                            kind = KitChipKind.Action,
                                            opensMenu = label == "All projects",
                                            onClick = {},
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            repeat(WALK_FRAMES) { frame ->
                mainClock.advanceTimeByFrame()
                val roots = onAllNodes(isRoot(), useUnmergedTree = true)
                    .fetchSemanticsNodes(atLeastOneRootRequired = false)
                val labels = FrameRecorder.read(roots).nodes.map { it.label }.distinct()
                for (label in labels) {
                    seenFrames.getOrPut(label) { mutableListOf() }.add(frame)
                }
            }
            mainClock.autoAdvance = true
            waitForIdle()
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
        }
        val oneFrameNodes = seenFrames.filterValues { it.size == 1 }
        assertTrue(
            oneFrameNodes.isEmpty(),
            "width=${widthDp}dp style=$style scale=$fontScale showed node(s) for 1 frame only: $oneFrameNodes",
        )
    }

    @Test
    fun `B-KIT-CHIP-021 rest-whole chip row never shows a node for one frame on wide or narrow width`() {
        for (widthDp in listOf(WIDE_DP, MEDIUM_DP, NARROW_DP)) {
            walkWidth(widthDp, Style.Solid, 1f)
            walkWidth(widthDp, Style.Glass, 1f)
        }
        walkWidth(NARROW_LARGE_DP, Style.Solid, LARGE_FONT_SCALE)
    }

    @Test
    fun `B-KIT-CHIP-022 rest-whole mark refreshes when width flips between whole and plain scroll`() {
        var widthDp by mutableIntStateOf(MEDIUM_DP)
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                    KitTheme(
                        appearance = KitAppearance(motion = MotionLevel.Off, style = Style.Solid),
                        platform = FakeKitPlatform(),
                        localeTag = "en",
                        stillFrame = true,
                    ) {
                        InWindow(WINDOW_W, WINDOW_H) {
                            Box(Modifier.width(widthDp.dp).testTag("chip-slot")) {
                                KitFilterChips(bleed = true, restWhole = true) {
                                    for (label in chips) {
                                        KitChip(
                                            label = label,
                                            kind = KitChipKind.Action,
                                            opensMenu = label == "All projects",
                                            onClick = {},
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            waitForIdle()
            val scroller = { findScroller(onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()) }
            assertTrue(KitLayoutMarks.RestsWhole in scroller().config, "at ${MEDIUM_DP}dp RestsWhole must be set")
            assertTrue(
                onAllNodes(hasText("+", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
                "at ${MEDIUM_DP}dp a +N cue must be shown",
            )

            widthDp = NARROW_FLIP_DP
            waitForIdle()
            assertFalse(
                KitLayoutMarks.RestsWhole in scroller().config,
                "at ${NARROW_FLIP_DP}dp RestsWhole must clear when falling back to plain scroll",
            )
            assertTrue(
                onAllNodes(hasText("+", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
                "at ${NARROW_FLIP_DP}dp no +N cue may remain",
            )

            widthDp = MEDIUM_DP
            waitForIdle()
            assertTrue(KitLayoutMarks.RestsWhole in scroller().config, "back at ${MEDIUM_DP}dp RestsWhole must return")
        }
    }

    @Test
    fun `B-KIT-CHIP-023 plus cue fits within row width across styles and tap brings hidden chip in whole`() {
        for (style in listOf(Style.Solid, Style.Glass)) {
            for (scale in listOf(1f, LARGE_FONT_SCALE)) {
                verifyCueFitsAndTaps(MEDIUM_DP, style, scale)
            }
            for (tightWidth in listOf(180, 190, 200)) {
                verifyCueFitsAndTaps(tightWidth, style, 1f)
            }
        }
    }

    private fun verifyCueFitsAndTaps(widthDp: Int, style: Style, fontScale: Float) {
        val tag = "w=$widthDp style=$style scale=$fontScale"
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                    KitTheme(
                        appearance = KitAppearance(motion = MotionLevel.Off, style = style),
                        platform = FakeKitPlatform(),
                        localeTag = "en",
                        stillFrame = true,
                    ) {
                        InWindow(WINDOW_W, WINDOW_H) {
                            Box(Modifier.width(widthDp.dp).testTag("chip-slot")) {
                                KitFilterChips(bleed = true, restWhole = true) {
                                    for (label in chips) {
                                        KitChip(
                                            label = label,
                                            kind = KitChipKind.Action,
                                            opensMenu = label == "All projects",
                                            onClick = {},
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            waitForIdle()
            val slot = onNodeWithTag("chip-slot").fetchSemanticsNode().boundsInRoot
            val cuesBefore = onAllNodes(hasText("+", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            assertTrue(cuesBefore.isNotEmpty(), "$tag: expected a +N cue")
            assertCuesInside(cuesBefore, slot, tag)
            onAllNodes(hasText("+", substring = true), useUnmergedTree = true).onLast().performClick()
            waitForIdle()
            mainClock.advanceTimeBy(SETTLE_MS * 2)
            waitForIdle()
            val line = onNodeWithTag("kit-filter-chips").fetchSemanticsNode().boundsInRoot
            val revealed =
                onAllNodes(hasText("All connections"), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
            assertTrue(revealed != null, "$tag: All connections missing after tap")
            val b = revealed.boundsInRoot
            assertTrue(
                b.left >= line.left - HALF_PX && b.right <= line.right + HALF_PX,
                "$tag: All connections $b not whole in $line",
            )
            val cuesAfter = onAllNodes(hasText("+", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            assertCuesInside(cuesAfter, slot, "$tag after tap")
        }
    }

    @Test
    fun `B-KIT-CHIP-024 after tapping plus cue at 360dp row scrolls to end with edge cues and no single-frame mark`() {
        for (style in listOf(Style.Solid, Style.Glass)) {
            verifyTapScrollAndEdges(style, 1f, listOf("All projects", "All connections", "Running 1"))
            verifyTapScrollAndEdges(style, LARGE_FONT_SCALE, listOf("site", "All connections", "Running 1"))
        }
    }

    private fun verifyTapScrollAndEdges(style: Style, fontScale: Float, labels: List<String>) {
        val tag = "360dp style=$style scale=$fontScale"
        runDesktopComposeUiTest(PHONE_W_PX, PHONE_H_PX) {
            mainClock.autoAdvance = false
            setContent { phoneHeaderRow(style, fontScale, labels) }
            assertBeforeTap(tag)
            assertAfterTap(tag)
            assertAtScrollEnd(tag)
        }
    }

    @Test
    fun `B-KIT-CHIP-025 chip revealed by plus tap is whole and unfaded at 360dp`() {
        for (style in listOf(Style.Solid, Style.Glass)) {
            verifyRevealedWholeAndUnfaded(style, 1f, listOf("All projects", "All connections", "Running 1"))
            verifyRevealedWholeAndUnfaded(style, LARGE_FONT_SCALE, listOf("site", "All connections", "Running 1"))
        }
    }

    private fun verifyRevealedWholeAndUnfaded(style: Style, fontScale: Float, labels: List<String>) {
        val tag = "360dp style=$style scale=$fontScale"
        var growPx = 0f
        runDesktopComposeUiTest(PHONE_W_PX, PHONE_H_PX) {
            setContent { phoneHeaderRow(style, fontScale, labels) { growPx = it } }
            waitForIdle()
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            onAllNodes(hasText("+", substring = true), useUnmergedTree = true).onLast().performClick()
            waitForIdle()
            mainClock.advanceTimeBy(SETTLE_MS * 2)
            waitForIdle()

            val line = onNodeWithTag("kit-filter-chips").fetchSemanticsNode().boundsInRoot
            val visibleLeft = line.left + growPx
            val visibleRight = line.right - growPx
            val visibleW = (visibleRight - visibleLeft).coerceAtLeast(0f)
            val spans = labels.map { label ->
                val b = onNode(hasContentDescription(label), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                (b.left - visibleLeft) to (b.right - visibleLeft)
            }
            val fadePx = FilterChipsRules.CHIP_FADE_DP * PHONE_DENSITY
            val (startFade, endFade) = FilterChipsRules.edgeFades(spans, visibleW, fadePx)
            val chip = onNode(hasContentDescription("All connections"), useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val safeLeft = visibleLeft + startFade
            val safeRight = visibleRight - endFade
            assertTrue(
                chip.left >= safeLeft - EDGE_PX_SLACK && chip.right <= safeRight + EDGE_PX_SLACK,
                "$tag: All connections $chip outside visible unfaded window [$safeLeft..$safeRight] " +
                    "(line=$line grow=$growPx fades=$startFade/$endFade)",
            )

            val map = onRoot().captureToImage().toPixelMap()
            assertChipEdgesUnfaded(map, chip, tag)
        }
    }

    @Test
    fun `B-KIT-CHIP-026 the last chip stops 16 dp inside the edge at the line's end`() {
        for (style in listOf(Style.Solid, Style.Glass)) {
            for ((scale, labels) in listOf(1f to PHONE_LABELS, LARGE_FONT_SCALE to PHONE_LABELS_LARGE)) {
                verifyEndGap(EndCase(style, scale, labels, EndWay.Scroll, restWhole = true, endClear = false))
                verifyEndGap(EndCase(style, scale, labels, EndWay.TapThenScroll, restWhole = true, endClear = false))
                verifyEndGap(EndCase(style, scale, labels, EndWay.Scroll, restWhole = false, endClear = true))
                verifyNearlyFitRest(style, scale)
            }
        }
    }

    private enum class EndWay { Scroll, TapThenScroll }

    private class EndCase(
        val style: Style,
        val fontScale: Float,
        val labels: List<String>,
        val way: EndWay,
        val restWhole: Boolean,
        val endClear: Boolean,
    ) {
        override fun toString(): String =
            "360dp style=$style scale=$fontScale way=$way restWhole=$restWhole endClear=$endClear"
    }

    private fun verifyEndGap(case: EndCase) {
        runDesktopComposeUiTest(PHONE_W_PX, PHONE_H_PX) {
            setContent {
                phoneHeaderRow(
                    case.style,
                    case.fontScale,
                    case.labels,
                    restWhole = case.restWhole,
                    endClear = case.endClear,
                )
            }
            settleLine()
            if (case.way == EndWay.TapThenScroll) tapCuesUntilGone("$case")
            onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange), useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(SCROLL_TO_END_PX, 0f) }
            settleLine()
            val last = case.labels.last()
            val chip = onNode(hasContentDescription(last), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val line = onNodeWithTag("kit-filter-chips").fetchSemanticsNode().boundsInRoot
            assertTrue(
                chip.right <= END_GAP_RIGHT_PX + EDGE_PX_SLACK,
                "$case at the line's end: $last ends at ${chip.right}px, past ${END_GAP_RIGHT_PX}px (344 dp)",
            )
            assertTrue(
                chip.left >= line.left - EDGE_PX_SLACK && chip.right <= line.right + EDGE_PX_SLACK,
                "$case at the line's end: $last $chip not whole in $line",
            )
        }
    }

    /** A '+N' line whose chips nearly fit: no chip rests in the last 16 dp before the edge, whatever the last label. */
    private fun verifyNearlyFitRest(style: Style, fontScale: Float) {
        var last by mutableStateOf(NEARLY_FIT_LAST.take(1))
        runDesktopComposeUiTest(PHONE_W_PX, PHONE_H_PX) {
            setContent { phoneHeaderRow(style, fontScale, listOf(NEARLY_FIT_FIRST, last)) }
            for (length in 1..NEARLY_FIT_LAST.length) {
                last = NEARLY_FIT_LAST.take(length)
                settleLine()
                for (label in listOf(NEARLY_FIT_FIRST, last)) {
                    val chip =
                        onNode(hasContentDescription(label), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                    assertTrue(
                        chip.right <= END_GAP_RIGHT_PX + EDGE_PX_SLACK,
                        "360dp style=$style scale=$fontScale at rest: '$label' ends at ${chip.right}px, " +
                            "past ${END_GAP_RIGHT_PX}px (344 dp)",
                    )
                }
            }
        }
    }

    @Test
    fun `B-KIT-CHIP-027 the home's line at its end ends on the edge without endClear and 16 dp inside with it`() {
        for (style in listOf(Style.Solid, Style.Glass)) {
            for ((scale, labels) in listOf(1f to PHONE_LABELS, LARGE_FONT_SCALE to PHONE_LABELS_LARGE)) {
                for (endClear in listOf(false, true)) pictureLineEnd(style, scale, labels, endClear)
            }
        }
    }

    /** The home's header line scrolled to its end, saved for a person to compare (build/renders, pulled back). */
    private fun pictureLineEnd(style: Style, fontScale: Float, labels: List<String>, endClear: Boolean) {
        val tag = "360dp style=$style scale=$fontScale endClear=$endClear"
        runDesktopComposeUiTest(PHONE_W_PX, PHONE_H_PX) {
            setContent { phoneHeaderRow(style, fontScale, labels, restWhole = false, endClear = endClear) }
            settleLine()
            onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange), useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(SCROLL_TO_END_PX, 0f) }
            settleLine()
            val name = "chip-end-${if (endClear) "after" else "before"}-${style.name.lowercase()}-t" +
                (fontScale * SCALE_NAME).roundToInt()
            val file = File("build/renders/$name.png").apply { parentFile.mkdirs() }
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
            val chip = onNode(hasContentDescription(labels.last()), useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            val want = if (endClear) END_GAP_RIGHT_PX else PHONE_W_PX.toFloat()
            assertTrue(
                abs(chip.right - want) <= EDGE_PX_SLACK,
                "$tag: ${labels.last()} ends at ${chip.right}px, not ${want}px",
            )
        }
    }

    private fun ComposeUiTest.settleLine() {
        waitForIdle()
        mainClock.advanceTimeBy(SETTLE_MS * 2)
        waitForIdle()
    }

    private fun ComposeUiTest.tapCuesUntilGone(tag: String) {
        var taps = 0
        while (onAllNodes(hasText("+", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
            assertTrue(taps < MAX_CUE_TAPS, "$tag: '+N' still shown after $taps taps")
            onAllNodes(hasText("+", substring = true), useUnmergedTree = true).onLast().performClick()
            settleLine()
            taps++
        }
    }

    @Suppress("LongParameterList") // composable part; rule retired for @Composable in the 3.0.1 rule-set review
    @androidx.compose.runtime.Composable
    private fun phoneHeaderRow(
        style: Style,
        fontScale: Float,
        labels: List<String>,
        restWhole: Boolean = true,
        endClear: Boolean = false,
        onShadowReachPx: (Float) -> Unit = {},
    ) {
        CompositionLocalProvider(LocalDensity provides Density(PHONE_DENSITY, fontScale)) {
            KitTheme(
                appearance = KitAppearance(mode = AppearanceMode.Dark, motion = MotionLevel.Off, style = style),
                platform = FakeKitPlatform(),
                localeTag = "en",
                stillFrame = true,
            ) {
                onShadowReachPx(with(LocalDensity.current) { kitShadowReach().toPx() })
                Box(Modifier.fillMaxWidth().background(LocalKitColors.current.ground)) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = Space.S4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KitChip(label = "This phone", kind = KitChipKind.Action, onClick = {})
                        Spacer(Modifier.width(Space.S2.dp))
                        Box(Modifier.height(DIVIDER_H_DP.dp)) { KitDivider(vertical = true) }
                        Spacer(Modifier.width(Space.S2.dp))
                        Box(Modifier.weight(1f).testTag("chip-slot")) {
                            KitFilterChips(bleed = true, restWhole = restWhole, endClear = endClear) {
                                for ((idx, label) in labels.withIndex()) {
                                    KitChip(
                                        label = label,
                                        kind = KitChipKind.Action,
                                        opensMenu = idx < 2,
                                        onClick = {},
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.assertBeforeTap(tag: String) {
        val beforeOneFrame = walkFramesForSingleFrameNodes(WALK_FRAMES)
        assertTrue(beforeOneFrame.isEmpty(), "$tag before tap 1-frame nodes: $beforeOneFrame")
        val slot = onNodeWithTag("chip-slot").fetchSemanticsNode().boundsInRoot
        val cuesBefore = onAllNodes(hasText("+", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(cuesBefore.isNotEmpty(), "$tag before tap: expected +N cue")
        assertCuesInside(cuesBefore, slot, "$tag before tap")
    }

    private fun ComposeUiTest.assertAfterTap(tag: String) {
        val beforeLabels = currentLabels()
        onAllNodes(hasText("+", substring = true), useUnmergedTree = true).onLast().performClick()
        val tapOneFrame = walkFramesForSingleFrameNodes(WALK_FRAMES, beforeLabels)
        assertTrue(tapOneFrame.isEmpty(), "$tag after tap 1-frame nodes: $tapOneFrame")
        mainClock.advanceTimeBy(SETTLE_MS * 2)
        mainClock.advanceTimeByFrame()

        val lineAfter = onNodeWithTag("kit-filter-chips").fetchSemanticsNode().boundsInRoot
        val mid = onAllNodes(hasText("All connections"), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        assertTrue(mid != null, "$tag after tap: All connections missing")
        val mb = mid.boundsInRoot
        assertTrue(
            mb.left >= lineAfter.left - EDGE_PX_SLACK && mb.right <= lineAfter.right + EDGE_PX_SLACK,
            "$tag after tap: All connections $mb not whole in $lineAfter",
        )
        val scrollerAfter = findScroller(onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes())
        val rangeAfter = scrollerAfter.config[SemanticsProperties.HorizontalScrollAxisRange]
        assertTrue(
            rangeAfter.value() > 0f && rangeAfter.value() < rangeAfter.maxValue(),
            "$tag after tap: expected scrollable mid position, got ${rangeAfter.value()}/${rangeAfter.maxValue()}",
        )
        val mapAfter = onRoot().captureToImage().toPixelMap()
        assertEdgeCleared(mapAfter, lineAfter, atStart = true, label = "$tag after tap start")
        assertEdgeCleared(mapAfter, lineAfter, atStart = false, label = "$tag after tap end")
    }

    private fun ComposeUiTest.assertAtScrollEnd(tag: String) {
        val beforeLabels = currentLabels()
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(SCROLL_TO_END_PX, 0f) }
        val scrollOneFrame = walkFramesForSingleFrameNodes(WALK_FRAMES, beforeLabels)
        assertTrue(scrollOneFrame.isEmpty(), "$tag scroll-end 1-frame nodes: $scrollOneFrame")
        mainClock.advanceTimeBy(SETTLE_MS * 2)
        mainClock.advanceTimeByFrame()

        val cuesAtEnd = onAllNodes(hasText("+", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(cuesAtEnd.isEmpty(), "$tag at scroll end: +N cue must not pop back in, got ${cuesAtEnd.size}")
        val lineEnd = onNodeWithTag("kit-filter-chips").fetchSemanticsNode().boundsInRoot
        val last = onAllNodes(hasText("Running 1"), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        assertTrue(last != null, "$tag at scroll end: Running 1 missing")
        val lb = last.boundsInRoot
        assertTrue(
            lb.left >= lineEnd.left - EDGE_PX_SLACK && lb.right <= lineEnd.right + EDGE_PX_SLACK,
            "$tag at scroll end: Running 1 $lb not whole in $lineEnd",
        )
        val runningEnd =
            onNode(hasContentDescription("Running 1"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(
            abs(runningEnd.right - END_GAP_RIGHT_PX) <= EDGE_PX_SLACK,
            "$tag at scroll end: Running 1 $runningEnd should end 16 dp inside the edge, at ${END_GAP_RIGHT_PX}px",
        )
        val mapEnd = onRoot().captureToImage().toPixelMap()
        assertEdgeCleared(mapEnd, lineEnd, atStart = true, label = "$tag scroll end start")
    }

    private fun ComposeUiTest.currentLabels(): Set<String> {
        val roots = onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        return FrameRecorder.read(roots).nodes.map { it.label }.toSet()
    }

    private fun ComposeUiTest.walkFramesForSingleFrameNodes(
        frames: Int,
        alreadyVisible: Set<String> = emptySet(),
    ): Map<String, List<Int>> {
        val seen = LinkedHashMap<String, MutableList<Int>>()
        repeat(frames) { frame ->
            mainClock.advanceTimeByFrame()
            for (label in currentLabels()) {
                seen.getOrPut(label) { mutableListOf() }.add(frame)
            }
        }
        return seen.filter { (label, shown) ->
            shown.size == 1 && !(label in alreadyVisible && shown[0] == 0)
        }
    }

    private fun assertChipEdgesUnfaded(
        map: PixelMap,
        chip: androidx.compose.ui.geometry.Rect,
        label: String,
    ) {
        val midY = ((chip.top + chip.bottom) / 2f).roundToInt().coerceIn(0, map.height - 1)
        val leftX = (chip.left + EDGE_PROBE_PX).roundToInt().coerceIn(0, map.width - 1)
        val rightX = (chip.right - EDGE_PROBE_PX).roundToInt().coerceIn(0, map.width - 1)
        val midStart = (chip.left + chip.width * MID_START_FRAC).roundToInt().coerceIn(0, map.width - 1)
        val midEnd = (chip.left + chip.width * MID_END_FRAC).roundToInt().coerceIn(midStart, map.width - 1)
        val middleBg = medianColor(map, midStart, midEnd, midY)
        val leftSample = map[leftX, midY]
        val rightSample = map[rightX, midY]
        val leftDiff = colorDiff(leftSample, middleBg)
        val rightDiff = colorDiff(rightSample, middleBg)
        assertTrue(
            leftDiff < CHIP_EDGE_DIFF,
            "$label: chip left edge at x=$leftX dimmed (diff=$leftDiff sample=$leftSample mid=$middleBg)",
        )
        assertTrue(
            rightDiff < CHIP_EDGE_DIFF,
            "$label: chip right edge at x=$rightX dimmed (diff=$rightDiff sample=$rightSample mid=$middleBg)",
        )
    }

    private fun medianColor(map: PixelMap, startX: Int, endX: Int, y: Int): Color {
        val count = (endX - startX + 1).coerceAtLeast(1)
        val reds = FloatArray(count)
        val greens = FloatArray(count)
        val blues = FloatArray(count)
        for (i in 0 until count) {
            val c = map[startX + i, y]
            reds[i] = c.red
            greens[i] = c.green
            blues[i] = c.blue
        }
        reds.sort()
        greens.sort()
        blues.sort()
        val m = count / 2
        return Color(reds[m], greens[m], blues[m], 1f)
    }

    private fun colorDiff(a: Color, b: Color): Float =
        abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)

    private fun assertEdgeCleared(
        map: PixelMap,
        line: androidx.compose.ui.geometry.Rect,
        atStart: Boolean,
        label: String,
    ) {
        val x = if (atStart) (line.left + EDGE_PROBE_PX).roundToInt() else (line.right - EDGE_PROBE_PX).roundToInt()
        val refY = (line.top + EDGE_REF_Y_PX).roundToInt().coerceIn(0, map.height - 1)
        val midY = ((line.top + line.bottom) / 2f).roundToInt().coerceIn(0, map.height - 1)
        val clampedX = x.coerceIn(0, map.width - 1)
        val ref = map[clampedX, refY]
        val sample = map[clampedX, midY]
        val diff = abs(sample.red - ref.red) + abs(sample.green - ref.green) + abs(sample.blue - ref.blue)
        assertTrue(
            diff < EDGE_CLEAR_DIFF,
            "$label: edge at x=$clampedX not cleared by fade (diff=$diff sample=$sample ref=$ref)",
        )
    }

    private fun assertCuesInside(cues: List<SemanticsNode>, slot: androidx.compose.ui.geometry.Rect, label: String) {
        for (cue in cues) {
            val b = cue.boundsInRoot
            assertTrue(
                b.left >= slot.left - HALF_PX && b.right <= slot.right + HALF_PX,
                "$label: cue $b overflows slot $slot",
            )
        }
    }

    private fun findScroller(roots: List<SemanticsNode>): SemanticsNode {
        val queue = ArrayDeque(roots)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (SemanticsProperties.HorizontalScrollAxisRange in node.config) return node
            queue.addAll(node.children)
        }
        error("Horizontal scroller node not found")
    }

    private companion object {
        const val WINDOW_W = 520
        const val WINDOW_H = 200
        const val PHONE_W_PX = 720
        const val PHONE_H_PX = 240
        const val PHONE_DENSITY = 2f
        const val DIVIDER_H_DP = 24
        const val WIDE_DP = 480
        const val MEDIUM_DP = 220
        const val NARROW_DP = 140
        const val NARROW_FLIP_DP = 120
        const val NARROW_LARGE_DP = 180
        const val LARGE_FONT_SCALE = 1.3f
        const val HALF_PX = 0.5f
        const val EDGE_PX_SLACK = 1f
        const val EDGE_PROBE_PX = 4f
        const val EDGE_REF_Y_PX = 2f
        const val EDGE_CLEAR_DIFF = 0.06f
        const val CHIP_EDGE_DIFF = 0.06f
        const val MID_START_FRAC = 0.35f
        const val MID_END_FRAC = 0.65f
        const val SCROLL_TO_END_PX = 10_000f
        const val WALK_FRAMES = 12
        const val SETTLE_MS = 500L

        /** 344 dp at density 2: the 360 dp window less the 16 dp page gutter. */
        const val END_GAP_RIGHT_PX = 688f
        const val MAX_CUE_TAPS = 4
        const val SCALE_NAME = 10f
        const val NEARLY_FIT_FIRST = "All"

        /** Grown a letter at a time, so the line passes through "all chips just fit" on its way to a '+N' line. */
        const val NEARLY_FIT_LAST = "Waiting on you to answer"
        val PHONE_LABELS = listOf("All projects", "All connections", "Running 1")
        val PHONE_LABELS_LARGE = listOf("site", "All connections", "Running 1")
    }
}
