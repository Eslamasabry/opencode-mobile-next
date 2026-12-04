package io.github.eslamasabry.oc.ui.kit.frame

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.InWindow
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.text.KitBidi
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * B-KIT-029 at 360 dp (owner decision 59: nothing is cut on a small phone): a Close bar gives its title all the width
 * between its start and the Close control. A short title, the draw-on-picture editor's "Port 5173", stays one whole
 * line at text 1.0 and 1.3, plain and in the header capsule; only a title that truly does not fit wraps.
 */
@OptIn(ExperimentalTestApi::class)
class KitTopBarCloseTitleWidthTest {
    @Test
    fun `B-KIT-029 a short title beside Close stays one whole line at 360 dp`() =
        everyCase { density, scale -> shortTitle(density, scale, capsule = false) }

    @Test
    fun `B-KIT-029 a short title beside Close stays one whole line in the header capsule at 360 dp`() =
        everyCase { density, scale -> shortTitle(density, scale, capsule = true) }

    @Test
    fun `B-KIT-029 a long title beside Close wraps to two lines that end just before the Close control`() =
        everyCase { density, scale -> longPlainTitle(density, scale) }

    @Test
    fun `B-KIT-029 a long title beside Close stays one line in the header capsule`() =
        everyCase { density, scale -> longCapsuleTitle(density, scale) }

    /** Runs [check] at every density and text scale; each returns what it saw when it failed, else null. */
    private fun everyCase(check: (Float, Float) -> String?) {
        val failures = DENSITIES.flatMap { density -> SCALES.mapNotNull { scale -> check(density, scale) } }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun shortTitle(density: Float, scale: Float, capsule: Boolean): String? {
        var failure: String? = null
        runDesktopComposeUiTest(px(W, density), px(H, density)) {
            setContent { CloseBar(density, scale, capsule, SHORT) }
            waitForIdle()
            val layout = titleLayout()
            val whole = layout.lineCount == 1 && !cut(layout) && !layout.hasVisualOverflow
            if (!whole) failure = "capsule $capsule: ${seen(layout, density, scale)}"
        }
        return failure
    }

    private fun longPlainTitle(density: Float, scale: Float): String? {
        var failure: String? = null
        runDesktopComposeUiTest(px(W, density), px(H, density)) {
            setContent { CloseBar(density, scale, capsule = false, title = LONG) }
            waitForIdle()
            val layout = titleLayout()
            val gapDp = (bounds(EXIT_TAG).left - bounds(TITLE_TAG).right) / density
            val fits = layout.lineCount == 2 && gapDp >= -HALF_PX / density && gapDp <= MAX_GAP_DP
            if (!fits) failure = "long title: ${seen(layout, density, scale)}, ends $gapDp dp before Close"
        }
        return failure
    }

    private fun longCapsuleTitle(density: Float, scale: Float): String? {
        var failure: String? = null
        runDesktopComposeUiTest(px(W, density), px(H, density)) {
            setContent { CloseBar(density, scale, capsule = true, title = LONG) }
            waitForIdle()
            val layout = titleLayout()
            if (layout.lineCount != 1) failure = "long title in the capsule: ${seen(layout, density, scale)}"
        }
        return failure
    }

    /** The draw-on-picture editor's bar: the picture's name, its line under it, and Close; no actions. */
    @Composable
    private fun CloseBar(density: Float, scale: Float, capsule: Boolean, title: String) {
        CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
            KitTheme(KitAppearance(motion = MotionLevel.Off), FakeKitPlatform(), "en", stillFrame = true) {
                InWindow(W, H) {
                    val bar: @Composable () -> Unit = {
                        KitTopBar(
                            KitBidi.auto(title),
                            subtitle = "Draw on the picture",
                            exit = KitTopBarExit.Close,
                            exitLabel = "Close",
                            onExit = {},
                        )
                    }
                    if (capsule) KitHeaderCapsule { bar() } else bar()
                }
            }
        }
    }

    private fun ComposeUiTest.titleLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val node = onNodeWithTag(TITLE_TAG, useUnmergedTree = true).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.first()
    }

    private fun ComposeUiTest.bounds(tag: String): Rect =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** What the title's layout shows, for a failure: the case, its lines and its width against its room. */
    private fun seen(layout: TextLayoutResult, density: Float, scale: Float): String {
        val widthDp = layout.size.width / density
        val roomDp = layout.layoutInput.constraints.maxWidth / density
        return "density $density, scale $scale: ${layout.lineCount} line(s), cut ${cut(layout)}, " +
            "overflow ${layout.hasVisualOverflow}, title width $widthDp dp of a $roomDp dp room (${words(layout)})"
    }

    /** How the words were sized: their one-line width as the layout measured it, the size and the tracking. */
    private fun words(layout: TextLayoutResult): String {
        val style = layout.layoutInput.style
        val lines = (0 until layout.lineCount).joinToString { layout.getLineRight(it).toString() }
        return "max intrinsic ${layout.multiParagraph.intrinsics.maxIntrinsicWidth} px, line ends $lines px, " +
            "size ${style.fontSize}, tracking ${style.letterSpacing}, ${layout.layoutInput.text.length} chars"
    }

    /** A line ends in "…" or runs past the layout's width (desktop cuts a too-long last word with no flag). */
    private fun cut(layout: TextLayoutResult): Boolean =
        (0 until layout.lineCount).any {
            layout.isLineEllipsized(it) || layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width
        }

    private fun px(dp: Int, density: Float): Int = ceil(dp * density).toInt()

    private companion object {
        const val W = 360
        const val H = 240
        const val TITLE_TAG = "kit-top-bar-title"
        const val EXIT_TAG = "kit-top-bar-exit"
        const val MAX_GAP_DP = 16f
        const val HALF_PX = 0.5f
        const val SHORT = "Port 5173"
        const val LONG =
            "Port 5173 is the local development server of the web app that runs on this phone, with a picture to " +
                "draw on"
        val DENSITIES = listOf(1f, 2.625f, 2.75f, 3f)
        val SCALES = listOf(1f, 1.3f)
    }
}
