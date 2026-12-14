package io.github.eslamasabry.oc.ui.kit.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.InWindow
import io.github.eslamasabry.oc.ui.kit.KitTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.math.abs

/** A strip's words are the kit's label size (capped at 1.3x), and a strip that does not fit scrolls to the chosen tab. */
@OptIn(ExperimentalTestApi::class)
class KitTabStripFitTest {
    private val long = listOf("Appearance and looks", "Language and region", "Notifications", "Text & motion")

    @Composable
    private fun Strip(fontScale: Float, width: Int, selected: Int) {
        CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
            KitTheme(KitAppearance(motion = MotionLevel.Off), FakeKitPlatform(), "en", stillFrame = true) {
                InWindow(width, 200) { KitTabStrip(long.map { KitTab(it) }, selected, {}) }
            }
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.labelSize(text: String): Float {
        val node = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().first()
        val layout = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layout)
        return layout.first().layoutInput.style.fontSize.value
    }

    @Test
    fun `a pill label is 13 at the system size and never above 1_3 times that`() = runComposeUiTest {
        setContent { Strip(1f, 412, 0) }
        waitForIdle()
        assertEquals(13f, labelSize("Notifications"), 0.01f, "label size at scale 1")
    }

    @Test
    fun `a pill label stops growing at 1_3 times`() = runComposeUiTest {
        setContent { Strip(2f, 412, 0) }
        waitForIdle()
        assertEquals(16.9f, labelSize("Notifications"), 0.05f, "label size at scale 2")
    }

    @Test
    fun `at 1_3 times and 360 wide the last of four long tabs is fully visible once chosen`() = runComposeUiTest {
        var selected by mutableStateOf(0)
        setContent { Strip(1.3f, 360, selected) }
        waitForIdle()
        selected = 3
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        val strip = onNodeWithTag("kit-tab-strip").fetchSemanticsNode().boundsInRoot
        val last = onAllNodes(hasContentDescription("Text & motion")).fetchSemanticsNodes().first().boundsInRoot
        assertTrue(last.left >= strip.left - 0.5f && last.right <= strip.right + 0.5f, "last tab $last inside the strip $strip")
    }

    @Test
    fun `B-KIT-2054 outside the model picker a strip swiped away by hand comes back to its chosen tab`() =
        runComposeUiTest {
            setContent { Strip(1f, 360, 0) }
            waitForIdle()
            onNodeWithTag("kit-tab-strip").performTouchInput { repeat(3) { swipeLeft() } }
            waitForIdle()
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            val strip = onNodeWithTag("kit-tab-strip").fetchSemanticsNode().boundsInRoot
            // The tab's own box: its bounds in the tree are clipped by the strip, so a hidden tab would read as empty.
            val first = onAllNodes(hasContentDescription(long[0])).fetchSemanticsNodes().first()
            val left = first.positionInRoot.x
            val right = left + first.size.width
            val whole = first.size.width > 0 && left >= strip.left - 0.5f && right <= strip.right + 0.5f
            assertTrue(whole, "the chosen first tab at $left..$right is back inside the strip $strip")
        }

    // --- the audit's two holes in the browsed strip (#190) -----------------------------------------------------------

    /** Five tabs 8 apart inside 16 of gutter, in the line's own (left-to-right) coordinates. */
    private fun slots(vararg widths: Float): TabSlots {
        val lefts = FloatArray(widths.size)
        var x = 16f
        for (i in widths.indices) {
            lefts[i] = x
            x += widths[i] + 8f
        }
        return TabSlots(lefts, floatArrayOf(*widths), 48f, x - 8f + 16f)
    }

    @Test
    fun `B-KIT-2055 a strip swiped to either end keeps its short end tab whole`() {
        // A 46-wide last tab: a place whole at both edges lies 68 short of the end and shows none of it.
        val endShort = slots(100f, 100f, 100f, 110f, 46f)
        val max = (endShort.content - VIEW).toInt()
        val atEnd = TabBrowse.rest(max, max, VIEW, endShort, rtl = false)
        val lastWhole = endShort.lefts[4] + 46f - VIEW - 0.5f
        assertTrue(atEnd >= lastWhole, "at the end it rests at $atEnd of $max, the last tab cut")
        // The same strip right to left: its end is at scroll 0, counted from the right.
        val rtl = TabBrowse.rest(0, max, VIEW, endShort, rtl = true)
        assertTrue(max - rtl >= lastWhole, "right to left it rests at $rtl of $max")
        // A 46-wide first tab: a place whole at both edges lies 68 past the start and shows none of it.
        val startShort = slots(46f, 110f, 100f, 100f, 100f)
        val atStart = TabBrowse.rest(0, max, VIEW, startShort, rtl = false)
        assertTrue(atStart <= startShort.lefts[0] + 0.5f, "at the start it rests at $atStart, the first tab cut")
    }

    private var pos by mutableFloatStateOf(0f)
    private var chosen by mutableIntStateOf(0)

    @Composable
    private fun BrowsedStrip() {
        KitTheme(KitAppearance(motion = MotionLevel.Off), FakeKitPlatform(), "en", stillFrame = true) {
            InWindow(360, 200) {
                CompositionLocalProvider(LocalTabBrowse provides true) {
                    TabStrip(
                        tabs = PROVIDERS.map { KitTab(it) }, selected = chosen, onSelected = { chosen = it },
                        position = { pos }, elastic = false, modifier = Modifier, semanticsLabel = null,
                        gutter = 16.dp, maxTabs = PROVIDERS.size,
                    )
                }
            }
        }
    }

    private fun ComposeUiTest.stripScroll(): Pair<Float, Float> {
        val range = SemanticsProperties.HorizontalScrollAxisRange
        val node = onNode(SemanticsMatcher.keyIsDefined(range) and hasAnyAncestor(hasTestTag("kit-tab-strip")))
        val axis = node.fetchSemanticsNode().config[range]
        return axis.value() to axis.maxValue()
    }

    /** The pill at [to] for two frames, as the pages put it there. */
    private fun ComposeUiTest.pillAt(to: Float) {
        pos = to
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
    }

    /** A tab is chosen; as with the pages, the strip hears of it before the pill sets off. */
    private fun ComposeUiTest.choose(tab: Int) {
        chosen = tab
        mainClock.advanceTimeByFrame()
    }

    private fun ComposeUiTest.rest() {
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    @Test
    fun `B-KIT-2056 a tap cut short by another after a swipe leaves no glide: the next page change moves smoothly`() =
        runComposeUiTest {
            setContent { BrowsedStrip() }
            rest()
            onNodeWithTag("kit-tab-strip").performTouchInput { repeat(3) { swipeLeft() } }
            rest()
            val (browsed, max) = stripScroll()
            assertTrue(browsed >= max / 2, "the swipes took the strip far from its start: $browsed of $max")
            mainClock.autoAdvance = false
            // A tap on the last tab: the pill sets off toward it ...
            choose(PROVIDERS.lastIndex)
            for (p in listOf(0.5f, 1f, 2f)) pillAt(p)
            // ... and a tap on the fifth cuts it short; the pill turns there and the strip comes to rest.
            choose(4)
            for (p in listOf(3f, 4f)) pillAt(p)
            mainClock.autoAdvance = true
            rest()
            val before = stripScroll().first
            // The pages move a twentieth of a page toward the fourth tab: the strip follows by a few pixels.
            mainClock.autoAdvance = false
            pillAt(3.95f)
            val after = stripScroll().first
            mainClock.autoAdvance = true
            assertTrue(abs(after - before) < STEP_PX, "the strip jumped from $before to $after on a small page step")
        }

    private companion object {
        const val VIEW = 330f
        const val STEP_PX = 60f
        val PROVIDERS =
            listOf(
                "Atlas", "Borealis", "Cobalt", "Delta", "Ember", "Fjord", "Granite", "Harbor", "Iris", "Juniper",
                "Kestrel",
            )
    }
}
