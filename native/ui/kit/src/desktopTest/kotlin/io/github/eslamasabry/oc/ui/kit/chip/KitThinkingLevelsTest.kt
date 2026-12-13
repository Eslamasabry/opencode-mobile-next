package io.github.eslamasabry.oc.ui.kit.chip

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * ASTRA-03: the thinking levels of the model sheets (new chat, chat, Settings' Model defaults). Tapping a new level
 * moved the old one's words back by the check's width and pushed every chip after it sideways (the lead saw
 * Default's words jump from 62 to 32 dp at text 1.3 when Persistent was chosen). The levels are measured here on a
 * realistic page: 360 dp wide, 16 dp inner margins, 2 px per dp. "ultra" and "persistent" are levels the app has no
 * word for: a server's own names, shown as they come.
 */
@OptIn(ExperimentalTestApi::class)
class KitThinkingLevelsTest {
    /** One way the page is seen: its width in dp, pixels per dp, text scale and language. */
    private data class Look(
        val name: String,
        val widthDp: Int,
        val density: Float,
        val scale: Float,
        val locale: String,
    )

    /** Where one level sits: its whole touch area and its visible words. */
    private data class Spot(val hit: DpRect, val label: DpRect)

    private class Page(labels: List<String>, selected: Int) {
        var labels by mutableStateOf(labels)
        var selected by mutableIntStateOf(selected)
        val presses = mutableListOf<Int>()
    }

    @Composable
    private fun Levels(look: Look, page: Page) {
        CompositionLocalProvider(LocalDensity provides Density(look.density, look.scale)) {
            KitTheme(
                appearance = KitAppearance(motion = MotionLevel.Off),
                platform = FakeKitPlatform(),
                localeTag = look.locale,
                stillFrame = true,
            ) {
                Column(
                    Modifier.width(look.widthDp.dp)
                        .background(LocalKitColors.current.ground)
                        .testTag(PAGE)
                        .padding(horizontal = MARGIN.dp, vertical = MARGIN.dp),
                ) {
                    KitThinkingLevels(
                        title = "Thinking",
                        labels = page.labels,
                        selected = page.selected,
                        onSelect = { index ->
                            page.presses += index
                            page.selected = index
                        },
                    )
                }
            }
        }
    }

    private fun ComposeUiTest.settle() {
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
    }

    private fun ComposeUiTest.hit(label: String): SemanticsNodeInteraction =
        onNode(hasContentDescription(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))

    private fun ComposeUiTest.words(label: String): SemanticsNodeInteraction =
        onNode(hasTestTag("kit-chip-label") and hasText(label), useUnmergedTree = true)

    private fun ComposeUiTest.spots(labels: List<String>): List<Spot> =
        labels.map { Spot(hit(it).getUnclippedBoundsInRoot(), words(it).getUnclippedBoundsInRoot()) }

    private fun DpRect.near(other: DpRect): Boolean =
        abs((left - other.left).value) <= SLACK && abs((right - other.right).value) <= SLACK &&
            abs((top - other.top).value) <= SLACK && abs((bottom - other.bottom).value) <= SLACK

    private fun DpRect.show(): String = "[${left.value}, ${top.value} → ${right.value}, ${bottom.value}]"

    private fun assertStill(what: String, labels: List<String>, first: List<Spot>, now: List<Spot>) {
        labels.forEachIndexed { i, label ->
            assertTrue(
                now[i].hit.near(first[i].hit),
                "$what: the touch area of \"$label\" moved from ${first[i].hit.show()} to ${now[i].hit.show()}",
            )
            assertTrue(
                now[i].label.near(first[i].label),
                "$what: the words \"$label\" moved from ${first[i].label.show()} to ${now[i].label.show()}",
            )
        }
    }

    /** Every level's words are whole (not cut, not ended in "…", the very words given) and inside the page. */
    private fun ComposeUiTest.assertWhole(what: String, labels: List<String>) {
        val page = onNodeWithTag(PAGE).getUnclippedBoundsInRoot()
        labels.forEach { label ->
            val results = mutableListOf<TextLayoutResult>()
            words(label).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
            val layout = results.single()
            assertEquals(label, layout.layoutInput.text.text, "$what: the words of \"$label\" changed")
            assertFalse(layout.hasVisualOverflow, "$what: \"$label\" is cut")
            assertFalse((0 until layout.lineCount).any { layout.isLineEllipsized(it) }, "$what: \"$label\" ends in …")
            val hit = hit(label).getUnclippedBoundsInRoot()
            val box = words(label).getUnclippedBoundsInRoot()
            val inside = hit.left >= page.left && hit.right <= page.right
            assertTrue(inside, "$what: \"$label\" ${hit.show()} leaves the page")
            assertTrue(box.left >= hit.left && box.right <= hit.right, "$what: \"$label\"'s words leave its touch area")
        }
    }

    /** Only [selected] is chosen for a screen reader, and the one check drawn sits on it. */
    private fun ComposeUiTest.assertChosen(what: String, labels: List<String>, selected: Int) {
        labels.forEachIndexed { i, label ->
            val chosen = hit(label).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected)
            assertEquals(i == selected, chosen, "$what: \"$label\" selected semantics")
        }
        val checks = onAllNodesWithTag("kit-chip-check", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(1, checks.size, "$what: checks drawn")
        val check = onAllNodesWithTag("kit-chip-check", useUnmergedTree = true)[0].getUnclippedBoundsInRoot()
        val on = hit(labels[selected]).getUnclippedBoundsInRoot()
        assertTrue(
            check.left >= on.left && check.right <= on.right && check.top >= on.top && check.bottom <= on.bottom,
            "$what: the check ${check.show()} is not on \"${labels[selected]}\" ${on.show()}",
        )
        val words = words(labels[selected]).getUnclippedBoundsInRoot()
        val clear = check.right <= words.left + SLACK.dp || check.left >= words.right - SLACK.dp
        assertTrue(clear, "$what: the check ${check.show()} covers the words ${words.show()}")
    }

    @Test
    fun `B-KIT-2041 with eight levels a press chooses once and every touch area and label stays in place`() =
        runDesktopComposeUiTest(PHONE_13.widthDp * 2, WINDOW_H_PX) {
            val page = Page(EIGHT, selected = 0)
            setContent { Levels(PHONE_13, page) }
            settle()
            val first = spots(EIGHT)
            assertWhole("Default chosen", EIGHT)
            assertChosen("Default chosen", EIGHT, 0)
            val presses = mutableListOf<Int>()
            for (index in listOf(PERSISTENT, 1, PERSISTENT, 0)) {
                val what = "after a press on \"${EIGHT[index]}\""
                hit(EIGHT[index]).performTouchInput { click() }
                settle()
                presses += index
                assertEquals(presses, page.presses, "$what: one press, one choice")
                assertChosen(what, EIGHT, index)
                assertWhole(what, EIGHT)
                assertStill(what, EIGHT, first, spots(EIGHT))
            }
        }

    @Test
    fun `B-KIT-2042 the levels stay whole and still at 360 dp, text 1_3, RTL and wide, other chips unchanged`() {
        for (look in listOf(PHONE_13, RTL_13, PHONE_10, WIDE)) {
            runDesktopComposeUiTest((look.widthDp * look.density).toInt(), WINDOW_H_PX) {
                val page = Page(EIGHT, selected = 0)
                setContent { Levels(look, page) }
                settle()
                val first = spots(EIGHT)
                for (index in EIGHT.indices) {
                    page.selected = index
                    settle()
                    val what = "${look.name} with \"${EIGHT[index]}\" chosen"
                    assertWhole(what, EIGHT)
                    assertChosen(what, EIGHT, index)
                    assertStill(what, EIGHT, first, spots(EIGHT))
                }
            }
        }
        // The common short set keeps one row on a phone at normal text, whichever level is chosen.
        runDesktopComposeUiTest(PHONE_10.widthDp * 2, WINDOW_H_PX) {
            val page = Page(SHORT, selected = 0)
            setContent { Levels(PHONE_10, page) }
            for (index in SHORT.indices) {
                page.selected = index
                settle()
                val tops = SHORT.map { hit(it).getUnclippedBoundsInRoot().top.value }
                assertTrue(tops.all { abs(it - tops[0]) <= SLACK }, "Default Low High with ${SHORT[index]}: tops $tops")
                assertWhole("short set", SHORT)
            }
        }
        assertOrdinaryChipUnchanged()
    }

    @Test
    fun `B-KIT-2043 renders of the levels on a phone and wide, before and after a new choice`() {
        val out = File("build/renders/thinking-levels").also(File::mkdirs)
        val moved = mutableListOf<String>()
        for (look in listOf(RAIL_13, PHONE_13, PHONE_10, RTL_13, WIDE)) {
            runDesktopComposeUiTest((look.widthDp * look.density).toInt(), WINDOW_H_PX) {
                val page = Page(EIGHT, selected = 0)
                setContent { Levels(look, page) }
                settle()
                val tick = width(tickBounds())
                val first = spots(EIGHT)
                val firstShot = onNodeWithTag(PAGE).captureToImage().toAwtImage()
                hit(EIGHT[PERSISTENT]).performTouchInput { click() }
                settle()
                val second = spots(EIGHT)
                val still = EIGHT.indices.all {
                    first[it].hit.near(second[it].hit) && first[it].label.near(second[it].label)
                }
                if (!still) moved += look.name
                val name = "${if (still) "after" else "before"}-${look.name}-tick${tick.toInt()}dp"
                ImageIO.write(firstShot, "png", File(out, "$name-1-default.png"))
                val secondShot = onNodeWithTag(PAGE).captureToImage().toAwtImage()
                ImageIO.write(secondShot, "png", File(out, "$name-2-persistent.png"))
                val lines = EIGHT.mapIndexed { i, label ->
                    "$label: touch ${first[i].hit.show()} → ${second[i].hit.show()}, " +
                        "words ${first[i].label.show()} → ${second[i].label.show()}"
                }
                val head = "${look.name}: ${look.widthDp} dp, ${look.density} px/dp, text ${look.scale}, " +
                    "${look.locale}; Default chosen, then a press on persistent"
                File(out, "$name.txt").writeText((listOf(head) + lines).joinToString("\n", postfix = "\n"))
            }
        }
        assertTrue(moved.isEmpty(), "a press on persistent moved levels in: $moved")
    }

    @Test
    fun `B-KIT-2045 at a 320 dp phone and text 1_3 the level rows touch as 48 dp targets and the tick has room`() {
        for (look in listOf(RAIL_13, RAIL_RTL_13)) {
            runDesktopComposeUiTest(look.widthDp * 2, WINDOW_H_PX) {
                val page = Page(EIGHT, selected = 0)
                setContent { Levels(look, page) }
                settle()
                val hits = EIGHT.map { hit(it).getUnclippedBoundsInRoot() }
                hits.forEachIndexed { i, h ->
                    assertEquals(TARGET, height(h), SLACK, "${look.name}: \"${EIGHT[i]}\" touch height")
                }
                val rows = hits.map { it.top.value }.sorted()
                    .fold(listOf<Float>()) { seen, top ->
                        if (seen.any { abs(it - top) <= SLACK }) seen else seen + top
                    }
                assertTrue(rows.size > 1, "${look.name}: the eight levels wrap at 320 dp, rows at $rows")
                rows.zipWithNext().forEach { (above, below) ->
                    assertEquals(TARGET, below - above, SLACK, "${look.name}: touch rows at $rows (no gap, no overlap)")
                }
                for (index in listOf(0, PERSISTENT)) {
                    page.selected = index
                    settle()
                    assertTick(look, EIGHT[index])
                }
            }
        }
    }

    /** The tick on [label]: 16 dp, 8 dp in from the chip's start edge, 4 dp or more clear of centred words. */
    private fun ComposeUiTest.assertTick(look: Look, label: String) {
        val on = hit(label).getUnclippedBoundsInRoot()
        val words = words(label).getUnclippedBoundsInRoot()
        val check = tickBounds()
        val what = "${look.name}, \"$label\" chosen: tick ${check.show()} on ${on.show()}, words ${words.show()}"
        assertEquals(TICK, width(check), SLACK, "$what: tick size")
        val rtl = look.locale == "ar"
        val inset = if (rtl) (on.right - check.right).value else (check.left - on.left).value
        val gap = if (rtl) (check.left - words.right).value else (words.left - check.right).value
        assertEquals(TICK_INSET, inset, SLACK, "$what: tick inset from the curved edge")
        assertTrue(gap >= TICK_GAP - SLACK, "$what: $gap dp between tick and words")
        val centre = ((words.left + words.right) / 2 - (on.left + on.right) / 2).value
        assertTrue(abs(centre) <= SLACK * 2, "$what: words $centre dp off the chip's centre")
    }

    private fun ComposeUiTest.tickBounds(): DpRect =
        onAllNodesWithTag("kit-chip-check", useUnmergedTree = true)[0].getUnclippedBoundsInRoot()

    private fun width(r: DpRect): Float = (r.right - r.left).value

    private fun height(r: DpRect): Float = (r.bottom - r.top).value

    /** A chosen chip outside the thinking levels is unchanged: it still makes room for its check. */
    private fun assertOrdinaryChipUnchanged() =
        runDesktopComposeUiTest(PHONE_10.widthDp * 2, WINDOW_H_PX) {
            var chosen by mutableStateOf(false)
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                    KitTheme(KitAppearance(motion = MotionLevel.Off), FakeKitPlatform(), "en", stillFrame = true) {
                        KitChip("Fast", kind = KitChipKind.Action, selected = chosen, onClick = { chosen = !chosen })
                    }
                }
            }
            settle()
            val plain = hit("Fast").getUnclippedBoundsInRoot()
            val plainWords = words("Fast").getUnclippedBoundsInRoot()
            chosen = true
            settle()
            val checked = hit("Fast").getUnclippedBoundsInRoot()
            val checkedWords = words("Fast").getUnclippedBoundsInRoot()
            val grew = (checked.right - checked.left - (plain.right - plain.left)).value
            val shifted = (checkedWords.left - checked.left - (plainWords.left - plain.left)).value
            assertEquals(CHECK_ROOM, grew, SLACK, "an ordinary chip grows by its check")
            assertEquals(CHECK_ROOM, shifted, SLACK, "an ordinary chip's words follow its check")
        }

    private companion object {
        const val PAGE = "thinking-page"
        const val MARGIN = 16 // NV: a sheet's inner margin each side
        const val SLACK = 0.5f // NV: one pixel at 2 px per dp
        const val SETTLE_MS = 1_000L // NV: past every chip fade
        const val WINDOW_H_PX = 1_400 // NV: room for eight levels on four lines at text 1.3
        const val PERSISTENT = 7
        const val CHECK_ROOM = 24f // NV: the 20 dp check and its 4 dp gap at text 1.0
        const val TARGET = 48f // NV: a chip's touch height (tokens.minTarget)
        const val TICK = 16f // NV: the lead's tick size (Space.S4), at every text size
        const val TICK_INSET = 8f // NV: the tick's room from the curved edge (Space.S2)
        const val TICK_GAP = 4f // NV: between tick and words (Space.S1)
        val EIGHT = listOf("Default", "Low", "Medium", "High", "Extra high", "Max", "ultra", "persistent")
        val SHORT = listOf("Default", "Low", "High")
        val PHONE_13 = Look("phone-360dp-text1_3", 360, 2f, 1.3f, "en")
        val RTL_13 = Look("rtl-360dp-text1_3", 360, 2f, 1.3f, "ar")
        val PHONE_10 = Look("phone-360dp-text1_0", 360, 2f, 1f, "en")
        val WIDE = Look("wide-1280dp-text1_0", 1280, 1f, 1f, "en")
        val RAIL_13 = Look("phone-320dp-text1_3", 320, 2f, 1.3f, "en")
        val RAIL_RTL_13 = Look("rtl-320dp-text1_3", 320, 2f, 1.3f, "ar")
    }
}
