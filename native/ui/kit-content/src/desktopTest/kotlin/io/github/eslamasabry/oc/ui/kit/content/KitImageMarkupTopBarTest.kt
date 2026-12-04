package io.github.eslamasabry.oc.ui.kit.content

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.content.image.KitImageMarkup
import io.github.eslamasabry.oc.ui.kit.frame.KitScreen
import io.github.eslamasabry.oc.ui.kit.frame.KitTopBar
import io.github.eslamasabry.oc.ui.kit.frame.KitTopBarExit
import io.github.eslamasabry.oc.ui.kit.frame.LocalKitScreenInsets
import io.github.eslamasabry.oc.ui.kit.text.KitBidi
import io.github.eslamasabry.oc.ui.kit.theme.KitWindowInfo
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitWindow
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.kitMarkupTitle
import io.github.eslamasabry.oc.ui.words.res.kitTopBarClose
import kotlinx.coroutines.awaitCancellation
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * B-KIT-029 at 360 dp on the draw-on-picture editor (owner decision 59: nothing is cut on a small phone): its heading
 * "Port 5173" is one whole line beside Close, and its bar keeps the same top inset as any full-screen kit page with a
 * Close bar.
 */
@OptIn(ExperimentalTestApi::class)
class KitImageMarkupTopBarTest {
    @Test
    fun `B-KIT-029 the draw-on-picture editor's heading Port 5173 is one whole line at 360 dp`() =
        everyCase { density, scale -> oneLine(density, scale) }

    @Test
    fun `B-KIT-029 the draw-on-picture editor's heading keeps the top inset of a plain Close page`() =
        everyCase { density, scale -> sameInset(density, scale) }

    /** Runs [check] at every density and text scale; each returns what it saw when it failed, else null. */
    private fun everyCase(check: (Float, Float) -> String?) {
        val failures = DENSITIES.flatMap { density -> SCALES.mapNotNull { scale -> check(density, scale) } }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun oneLine(density: Float, scale: Float): String? {
        var failure: String? = null
        runDesktopComposeUiTest(px(W, density), px(H, density)) {
            setContent { Page(density, scale, insets = null) { Editor() } }
            waitForIdle()
            val layout = titleLayout()
            val whole = layout.lineCount == 1 && !cut(layout) && !layout.hasVisualOverflow
            if (!whole) failure = seen(layout, density, scale)
        }
        return failure
    }

    private fun sameInset(density: Float, scale: Float): String? {
        val insets = WindowInsets(top = INSET_DP.dp)
        val editor = titleTop(density, scale, insets) { Editor() }
        val plain = titleTop(density, scale, insets) { PlainClosePage() }
        val same = editor >= INSET_DP - TOLERANCE_DP && abs(editor - plain) <= TOLERANCE_DP
        return if (same) null
        else "density $density, scale $scale: the editor's title top is $editor dp, a plain Close page's $plain dp " +
            "under a $INSET_DP dp inset"
    }

    /** The title's top in the window, in dp, with [insets] standing in for the system bars. */
    private fun titleTop(density: Float, scale: Float, insets: WindowInsets, page: @Composable () -> Unit): Float {
        var top = 0f
        runDesktopComposeUiTest(px(W, density), px(H, density)) {
            setContent { Page(density, scale, insets, page) }
            waitForIdle()
            val window = onNodeWithTag("window").fetchSemanticsNode().boundsInRoot.top
            val title = onNodeWithTag(TITLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            top = (title - window) / density
        }
        return top
    }

    /** The editor while its picture is still being read (the decode never finishes). */
    @Composable
    private fun Editor() {
        KitImageMarkup(
            bytes = byteArrayOf(1, 2, 3),
            name = NAME,
            onResult = {},
            encodePng = { awaitCancellation() },
            decode = { _ -> awaitCancellation() },
        )
    }

    /** A plain full-screen kit page with the same Close bar as the editor's. */
    @Composable
    private fun PlainClosePage() {
        KitScreen(
            topBar = {
                KitTopBar(
                    title = KitBidi.auto(NAME),
                    subtitle = stringResource(Res.string.kitMarkupTitle),
                    exit = KitTopBarExit.Close,
                    exitLabel = stringResource(Res.string.kitTopBarClose),
                    onExit = {},
                )
            },
        ) { Box(Modifier.fillMaxSize()) }
    }

    @Composable
    private fun Page(density: Float, scale: Float, insets: WindowInsets?, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
            KitTheme(
                appearance = KitAppearance(motion = MotionLevel.Off),
                platform = ContentFakePlatform(),
                localeTag = "en",
                stillFrame = true,
            ) {
                CompositionLocalProvider(
                    LocalKitWindow provides KitWindowInfo(W.toFloat(), H.toFloat()),
                    LocalKitScreenInsets provides insets,
                ) {
                    Box(Modifier.requiredSize(W.dp, H.dp).testTag("window")) { content() }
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
        const val H = 640
        const val NAME = "Port 5173"
        const val TITLE_TAG = "kit-top-bar-title"
        const val INSET_DP = 40f
        const val TOLERANCE_DP = 1f
        val DENSITIES = listOf(1f, 2.625f, 2.75f, 3f)
        val SCALES = listOf(1f, 1.3f)
    }
}
