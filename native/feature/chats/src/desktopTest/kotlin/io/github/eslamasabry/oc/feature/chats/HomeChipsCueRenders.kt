package io.github.eslamasabry.oc.feature.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.engine.agents.feed.ChatFeedItem
import io.github.eslamasabry.oc.engine.agents.feed.ChatFeedSnapshot
import io.github.eslamasabry.oc.engine.agents.feed.ChatStatus
import io.github.eslamasabry.oc.engine.agents.feed.FeedPermission
import io.github.eslamasabry.oc.engine.agents.feed.FeedRunning
import io.github.eslamasabry.oc.engine.agents.feed.ReturnBrief
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsFilters
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsListSourceUi
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsState
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsUi
import io.github.eslamasabry.oc.feature.chats.ui.ChatsScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.platform.LocalKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * Home at 360 dp (Solid and Glass, text 1.0 and 1.3): the filter line rests with no "+N" pill, the chip cut at the end
 * peeking under the end fade, and scrolled to its end shows Running whole, 16 dp inside the screen's edge. Writes 8
 * PNGs (rest, end) into `build/renders/home-chips-cue/` for visual review (the render pull copies them back).
 */
@OptIn(ExperimentalTestApi::class)
class HomeChipsCueRenders {
    private fun feedItem(
        id: String,
        title: String,
        minutesAgo: Long,
        preview: String = "",
        dir: String = "/root/projects/oc_app",
    ): ChatFeedItem =
        item(id, dir, at = NOW - minutesAgo * 60_000L, title = title)
            .copy(preview = preview, agentId = "opencode")

    private fun homeState(project: String? = null): ChatsUi {
        val items =
            listOf(
                feedItem(
                    "explain",
                    "Explain this project",
                    0,
                    "Reading lib/ui/kit to map how the parts fit together",
                ).copy(agentId = "claude", status = ChatStatus.Running, running = FeedRunning(NOW - 4 * 60_000L)),
                feedItem("ask", "Run the tests", 5, "Wants to run npm test")
                    .copy(status = ChatStatus.NeedsYou, permission = FeedPermission("req1", "npm test")),
                feedItem(
                    "checkout",
                    "Fix flaky checkout test",
                    12,
                    "Made the test wait on the settled state",
                    dir = "/root/projects/shopfront",
                ).copy(agentId = "claude"),
                feedItem("hi", "Hi", 60 * 26, "Hi! What would you like to work on today?"),
                feedItem(
                    "who",
                    "You know who you are and what you do",
                    60 * 27,
                    "I am OpenCode, a coding agent working in your folder",
                    dir = "/root/projects/site",
                ),
            )
        val base =
            ChatsState.build(
                ChatFeedSnapshot(items.toImmutableList()),
                ReturnBrief.None,
                ChatsFilters(projectDirectory = project),
                startOfTodayMs = NOW - 12 * 3_600_000L,
                settingsAvailable = true,
                nowMs = NOW,
            )
        val sources =
            persistentListOf(
                ChatsListSourceUi(
                    profile = ProfileId("this-phone"),
                    name = "This phone",
                    shown = true,
                    main = true,
                    onThisPhone = true,
                    unreachable = false,
                ),
                ChatsListSourceUi(
                    profile = ProfileId("vps"),
                    name = "Build VPS",
                    shown = true,
                    main = false,
                    onThisPhone = false,
                    unreachable = false,
                ),
            )
        return base.copy(home = base.home.copy(sources = sources))
    }

    private fun capturePair(tag: String, style: Style, fontScale: Float, project: String? = null) {
        val out = File("build/renders/home-chips-cue").also { it.mkdirs() }
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("en"))
        try {
            val platform = DesktopKitPlatform()
            val state = homeState(project)
            kitUiTest(W_PX, H_PX) {
                setContent {
                    CompositionLocalProvider(
                        LocalDensity provides Density(DENSITY, fontScale),
                        LocalKitPlatform provides platform,
                    ) {
                        KitTheme(
                            appearance =
                                KitAppearance(
                                    mode = AppearanceMode.Dark,
                                    motion = MotionLevel.Off,
                                    style = style,
                                ),
                            platform = platform,
                            localeTag = "en",
                            stillFrame = true,
                        ) {
                            Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                                ChatEnvironment { ChatsScreen(state, RecordingChatsActions()) }
                            }
                        }
                    }
                }
                settleAndCaptureRest(out, tag)
                scrollToEndAndCapture(out, tag)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    /** At rest: no "+N" pill; more chips wait past the end, and the chip cut there peeks under the end fade. */
    private fun ComposeUiTest.settleAndCaptureRest(out: File, tag: String) {
        waitForIdle()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
        val pills =
            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .map { node -> node.config[SemanticsProperties.Text].joinToString(" ") { it.text }.trim() }
                .filter { PLUS_N.matches(it) }
        assertTrue(pills.isEmpty(), "$tag rest: expected no +N pill at 360dp, found $pills")
        val line = onNodeWithTag("kit-filter-chips").fetchSemanticsNode().boundsInRoot
        val scroller = findScroller(onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes())
        val range = scroller.config[SemanticsProperties.HorizontalScrollAxisRange]
        assertTrue(
            range.value() <= EDGE_SLACK && range.maxValue() > 0f,
            "$tag rest: expected the line at its start, chips past the end: ${range.value()}/${range.maxValue()}",
        )
        val shot = onRoot().captureToImage()
        ImageIO.write(shot.toAwtImage(), "png", File(out, "$tag-rest.png"))
        assertTrue(File(out, "$tag-rest.png").isFile)
        assertEdgeCleared(shot.toPixelMap(), line, atStart = false, label = "$tag rest end")
    }

    private fun ComposeUiTest.scrollToEndAndCapture(out: File, tag: String) {
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(SCROLL_TO_END_PX, 0f) }
        waitForIdle()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
        val cues = onAllNodes(hasText("+", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(cues.isEmpty(), "$tag end: +N cue must not reappear when scrolled to end")
        val line = onNodeWithTag("kit-filter-chips").fetchSemanticsNode().boundsInRoot
        val inLine = hasAnyAncestor(hasTestTag("kit-filter-chips"))
        val last =
            onAllNodes(hasContentDescription("Running", substring = true) and inLine, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .firstOrNull()
        assertTrue(last != null, "$tag end: Running chip missing")
        val lb = last.boundsInRoot
        assertTrue(
            lb.left >= line.left - EDGE_SLACK && lb.right <= line.right + EDGE_SLACK,
            "$tag end: Running chip $lb not whole inside $line",
        )
        assertTrue(
            lb.right <= END_GAP_RIGHT_PX + EDGE_SLACK,
            "$tag end: Running chip $lb should stop 16 dp inside the screen's edge (${END_GAP_RIGHT_PX}px)",
        )
        val scroller = findScroller(onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes())
        val range = scroller.config[SemanticsProperties.HorizontalScrollAxisRange]
        assertTrue(
            range.value() >= range.maxValue() - EDGE_SLACK,
            "$tag end: row did not reach end (${range.value()}/${range.maxValue()})",
        )
        val shot = onRoot().captureToImage()
        assertEdgeCleared(shot.toPixelMap(), line, atStart = true, label = "$tag end start")
        ImageIO.write(shot.toAwtImage(), "png", File(out, "$tag-end.png"))
        assertTrue(File(out, "$tag-end.png").isFile)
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

    @Test
    fun `home 360dp Solid text 1_0 chips peek at rest and end whole`() =
        capturePair("home-360-solid-t10", Style.Solid, 1f)

    @Test
    fun `home 360dp Solid text 1_3 chips peek at rest and end whole`() =
        capturePair("home-360-solid-t13", Style.Solid, LARGE_SCALE, project = "/root/projects/site")

    @Test
    fun `home 360dp Glass text 1_0 chips peek at rest and end whole`() =
        capturePair("home-360-glass-t10", Style.Glass, 1f)

    @Test
    fun `home 360dp Glass text 1_3 chips peek at rest and end whole`() =
        capturePair("home-360-glass-t13", Style.Glass, LARGE_SCALE, project = "/root/projects/site")

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val DENSITY = 2f
        const val W_PX = 720
        const val H_PX = 1600
        const val LARGE_SCALE = 1.3f
        const val SETTLE_MS = 1_000L
        const val EDGE_SLACK = 1f
        const val EDGE_PROBE_PX = 4f
        const val EDGE_REF_Y_PX = 2f
        const val EDGE_CLEAR_DIFF = 0.06f
        const val SCROLL_TO_END_PX = 10_000f

        /** 344 dp at density 2: the 360 dp screen less the 16 dp page gutter. */
        const val END_GAP_RIGHT_PX = 688f
        val PLUS_N = Regex("\\+\\d+")
    }
}
