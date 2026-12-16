@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package io.github.eslamasabry.oc.ui.kit.modal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.InWindow
import io.github.eslamasabry.oc.ui.kit.KitAction
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.frame.KitScreen
import io.github.eslamasabry.oc.ui.kit.frame.LocalKitScreenInsets
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Audit 2 (2026-11-14): the tall model sheet's top edge stopped inside the top bar and sliced its subtitle through the
 * letters. The kit's tall detent rests a sheet's top clearly below the page's top chrome (status bar, bar, its second
 * row), never through a line of its words; without a page that says where its chrome ends, at most 90 % of the window.
 */
class SheetDetentTest {
    @Test
    fun `SHEET-DETENT-01 the tall detent rests below the chrome, or at 90 percent without one`() {
        assertEquals(720.dp, SheetLayout.tallHeight(800.dp, null))
        // 800 tall, chrome ending at 120: the sheet's top rests 8 dp below it, not at 80 inside it.
        assertEquals(672.dp, SheetLayout.tallHeight(800.dp, 120.dp))
        // Short chrome: the share stays the cap.
        assertEquals(720.dp, SheetLayout.tallHeight(800.dp, 40.dp))
    }

    @Test
    fun `SHEET-DETENT-02 a full sheet over a page with a two-line bar rests below the bar`() {
        runDesktopComposeUiTest((W * D).toInt(), (H * D).toInt()) {
            // The page's nodes leave the tree while a modal owns the window: the bar is read before the sheet opens.
            var open by mutableStateOf(false)
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(D)) {
                    KitTheme(platform = FakeKitPlatform(), localeTag = "en", stillFrame = true) {
                        CompositionLocalProvider(LocalKitScreenInsets provides WindowInsets(top = 24.dp, bottom = 16.dp)) {
                            Box(Modifier.size(W.dp, H.dp)) {
                                KitScreen(
                                    page = true,
                                    topBar = { Box(Modifier.fillMaxWidth().height(BAR_DP.dp).testTag("bar")) },
                                ) {
                                    KitSheet(visible = open, onDismissRequest = {}, title = "Choose a model", height = KitSheetHeight.Full) {
                                        KitText("Server default")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            waitForIdle()
            val bar = onNodeWithTag("bar").getBoundsInRoot()
            open = true
            waitForIdle()
            val sheet = onNodeWithTag("kit-sheet", useUnmergedTree = true).getBoundsInRoot()
            assertTrue(sheet.top >= bar.bottom + 8.dp - 0.5.dp, "the sheet's top ${sheet.top} lies in the bar ending at ${bar.bottom}")
        }
    }

    /**
     * ASTRA-06: in New conversation, Model tapped while the Agents sheet (Half, taller than half for its rows) is up
     * replaces it with the separate Full model sheet on the same host. The panel's top jumped up in one frame (y356 to
     * 122 at 360x800). From the height the person saw it travels to the Full detent, its bottom edge staying put.
     */
    @Test
    fun `SHEET-DETENT-03 a shown taller-than-half sheet replaced by a full one travels from its real height`() {
        val problems =
            listOf(
                Spec("phone-360x800", 360, 800, 2f),
                Spec("phone-360x800-font1.3", 360, 800, 2f, font = 1.3f),
                Spec("phone-438x850", 438, 850, 2f),
            ).mapNotNull { spec ->
                val run = runSwitch(spec)
                val bodyTopDp = run.chromeBottom / spec.density
                val fullDp = SheetLayout.tallHeight(spec.h.dp, bodyTopDp.dp).value
                travelProblem(spec, run, fullDp)
            }
        assertTrue(problems.isEmpty(), problems.joinToString("; "))
    }

    /**
     * ASTRA-06: what the switch keeps. Under Calm and Off the replacing sheet takes its height at once (no frame in
     * between); on a wide window the Half centred panel gives way to the Full end sheet at once, as before; one sheet
     * that grows in place (growsInPlace) still grows on the spring at Full motion and snaps under Off.
     */
    @Test
    fun `SHEET-DETENT-04 reduced motion, wide windows and growth within one sheet keep their behaviour`() {
        val problems =
            listOfNotNull(
                instantProblem(Spec("off-360x800", 360, 800, 2f, MotionLevel.Off)),
                instantProblem(Spec("calm-360x800", 360, 800, 2f, MotionLevel.Calm)),
                instantProblem(Spec("wide-1000x800", 1000, 800, 1f), wide = true),
                growthProblem(Spec("grow-full-360x800", 360, 800, 2f), travels = true),
                growthProblem(Spec("grow-off-360x800", 360, 800, 2f, MotionLevel.Off), travels = false),
            )
        assertTrue(problems.isEmpty(), problems.joinToString("; "))
    }

    private class Spec(
        val name: String,
        val w: Int,
        val h: Int,
        val density: Float,
        val motion: MotionLevel = MotionLevel.Full,
        val font: Float = 1f,
    )

    /** The panel (px) before the switch, every frame after it, and once settled; where the page's chrome ends. */
    private class SwitchRun(val before: Rect, val frames: List<Rect>, val settled: Rect, val chromeBottom: Float)

    private fun ComposeUiTest.panel(): Rect? =
        onAllNodesWithTag("kit-sheet", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot

    private fun ComposeUiTest.render(spec: Spec, step: String) {
        val dir = File("build/renders/astra-06-panel-switch").apply { mkdirs() }
        javax.imageio.ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "${spec.name}-$step.png"))
    }

    private fun record(line: String) {
        val dir = File("build/renders/astra-06-panel-switch").apply { mkdirs() }
        File(dir, "coords.txt").appendText("$line\n")
    }

    private fun Rect.describe(d: Float): String =
        "top=${"%.1f".format(Locale.ROOT, top / d)} bottom=${"%.1f".format(Locale.ROOT, bottom / d)} " +
            "h=${"%.1f".format(Locale.ROOT, height / d)}"

    @Composable
    private fun SwitchWindow(spec: Spec, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalDensity provides Density(spec.density, spec.font)) {
            KitTheme(KitAppearance(motion = spec.motion), FakeKitPlatform(), "en", stillFrame = true) {
                CompositionLocalProvider(LocalKitScreenInsets provides WindowInsets(top = 24.dp, bottom = 16.dp)) {
                    InWindow(spec.w, spec.h) {
                        KitScreen(page = true, topBar = { Box(Modifier.fillMaxWidth().height(BAR_DP.dp)) }) {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.fillMaxWidth().height(1.dp).testTag("page-body-top"))
                                KitText("New conversation")
                            }
                            content()
                        }
                    }
                }
            }
        }
    }

    /** Two separate sheets on one host, switched by one state, as New conversation's Agents and Model sheets are. */
    private fun runSwitch(spec: Spec): SwitchRun = runFrames(spec) { open -> TwoSheets(spec, open) }

    @Composable
    private fun TwoSheets(spec: Spec, open: String?) {
        KitSheet(
            visible = open == AGENTS,
            onDismissRequest = {},
            title = "Agents and model",
            height = KitSheetHeight.Half,
            primary = KitAction("Done", {}),
        ) {
            Box(Modifier.fillMaxWidth().height((spec.h * AGENT_ROWS_SHARE).dp))
            KitText("Model")
        }
        KitSheet(
            visible = open == MODELS,
            onDismissRequest = {},
            title = "Choose a model",
            height = KitSheetHeight.Full,
            bodyFills = true,
        ) {
            KitText("Server default")
        }
    }

    /** One sheet that grows in place: [open] AGENTS is its Half step, MODELS its Full step. */
    @Composable
    private fun GrowingSheet(spec: Spec, open: String?) {
        KitSheet(
            visible = open != null,
            onDismissRequest = {},
            title = "Agents and model",
            height = if (open == MODELS) KitSheetHeight.Full else KitSheetHeight.Half,
            primary = KitAction("Done", {}),
            growsInPlace = true,
        ) {
            Box(Modifier.fillMaxWidth().height((spec.h * AGENT_ROWS_SHARE).dp))
            KitText("Model")
        }
    }

    /** Opens AGENTS and lets it settle, then switches to MODELS in one state change and reads every frame. */
    private fun runFrames(spec: Spec, sheets: @Composable (String?) -> Unit): SwitchRun {
        lateinit var result: SwitchRun
        runDesktopComposeUiTest((spec.w * spec.density).toInt(), (spec.h * spec.density).toInt()) {
            var open by mutableStateOf<String?>(null)
            setContent { SwitchWindow(spec) { sheets(open) } }
            waitForIdle()
            val chromeBottom = onNodeWithTag("page-body-top", useUnmergedTree = true).getBoundsInRoot().top.value *
                spec.density
            open = AGENTS
            waitForIdle()
            val before = checkNotNull(panel()) { "${spec.name}: the Agents sheet is shown" }
            render(spec, "1-before")
            mainClock.autoAdvance = false
            runOnUiThread { open = MODELS }
            val frames = mutableListOf<Rect>()
            repeat(SWITCH_FRAMES) { i ->
                mainClock.advanceTimeByFrame()
                panel()?.let(frames::add)
                if (i == BETWEEN_FRAME) render(spec, "2-between")
            }
            mainClock.autoAdvance = true
            waitForIdle()
            val settled = checkNotNull(panel()) { "${spec.name}: the Model sheet is shown" }
            render(spec, "3-settled")
            result = SwitchRun(before, frames, settled, chromeBottom)
        }
        val d = spec.density
        record(
            "${spec.name} before{${result.before.describe(d)}} settled{${result.settled.describe(d)}} frames=" +
                result.frames.joinToString(",") { "%.1f".format(Locale.ROOT, it.top / d) },
        )
        return result
    }

    /** Null when the switch travelled from the real old height through a frame between to the Full detent. */
    private fun travelProblem(spec: Spec, run: SwitchRun, fullDp: Float): String? {
        val d = spec.density
        val oldTop = run.before.top / d
        val endTop = run.settled.top / d
        val tops = run.frames.map { it.top / d }
        val steps = (listOf(oldTop) + tops).zipWithNext { a, b -> abs(b - a) }
        return when {
            run.before.height / d <= spec.h / 2f ->
                "${spec.name}: the Agents sheet is not taller than half (${run.before.height / d} dp)"
            tops.isEmpty() -> "${spec.name}: no panel drawn after the switch"
            abs(tops.first() - oldTop) > TOL_DP ->
                "${spec.name}: the first frame after the switch is at ${tops.first()} dp, not the old top $oldTop dp"
            run.frames.any { abs(it.bottom - run.before.bottom) / d > TOL_DP } ->
                "${spec.name}: the bottom edge moved during the switch: " +
                    run.frames.joinToString { "%.1f".format(Locale.ROOT, it.bottom / d) }
            tops.none { it < oldTop - TOL_DP && it > endTop + TOL_DP } ->
                "${spec.name}: jumped from $oldTop dp to $endTop dp with no frame between " +
                    "(largest one-frame step ${steps.maxOrNull()} dp; tops ${tops.joinToString()})"
            abs(run.settled.height / d - fullDp) > TOL_DP || abs(run.settled.bottom - run.before.bottom) / d > TOL_DP ->
                "${spec.name}: settled at ${run.settled.describe(d)}, not the Full detent $fullDp dp at the bottom"
            else -> null
        }
    }

    /** Null when the switch went straight from the old panel to the settled one, with no frame between. */
    private fun instantProblem(spec: Spec, wide: Boolean = false): String? {
        val run = runSwitch(spec)
        val d = spec.density
        val between = run.frames.filterNot { near(it, run.before, d) || near(it, run.settled, d) }
        return when {
            between.isNotEmpty() ->
                "${spec.name}: the switch travelled through ${between.size} frames: ${between.first().describe(d)}"
            wide && abs(run.settled.width / d - SheetLayout.END_WIDTH_DP) > TOL_DP ->
                "${spec.name}: the Full sheet is not the end sheet: ${run.settled}"
            !wide && abs(run.settled.bottom - run.before.bottom) / d > TOL_DP ->
                "${spec.name}: the Full sheet does not sit at the bottom: ${run.settled.describe(d)}"
            else -> null
        }
    }

    /** One sheet growing in place from Half to Full: on the spring when [travels], else at once. */
    private fun growthProblem(spec: Spec, travels: Boolean): String? {
        val run = runFrames(spec) { open -> GrowingSheet(spec, open) }
        val d = spec.density
        val oldTop = run.before.top / d
        val endTop = run.settled.top / d
        val between = run.frames.any { it.top / d < oldTop - TOL_DP && it.top / d > endTop + TOL_DP }
        return when {
            travels && !between -> "${spec.name}: the sheet growing in place no longer travels"
            !travels && between -> "${spec.name}: the sheet growing in place travels under Off"
            else -> null
        }
    }

    private fun near(a: Rect, b: Rect, d: Float): Boolean =
        abs(a.top - b.top) / d <= TOL_DP && abs(a.bottom - b.bottom) / d <= TOL_DP &&
            abs(a.left - b.left) / d <= TOL_DP && abs(a.right - b.right) / d <= TOL_DP

    private companion object {
        const val W = 411
        const val H = 760
        const val D = 2.625f
        const val BAR_DP = 88
        const val AGENTS = "agents"
        const val MODELS = "models"

        /** The Agents sheet's rows: more than half the window, so the Half sheet rests taller than half. */
        const val AGENT_ROWS_SHARE = 0.55f
        const val SWITCH_FRAMES = 12
        const val BETWEEN_FRAME = 3
        const val TOL_DP = 1f
    }
}
