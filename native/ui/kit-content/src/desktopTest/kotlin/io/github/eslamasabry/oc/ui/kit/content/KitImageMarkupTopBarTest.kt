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
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * B-KIT-029 at 360 dp on the draw-on-picture editor (owner decision 59: nothing is cut on a small phone): its heading
 * "Port 5173" is one whole line beside Close, and its bar keeps the same top inset as any full-screen kit page with a
 * Close bar. Every case's measures go to `build/renders/kit-topbar-title/<name>.txt`.
 */
@OptIn(ExperimentalTestApi::class)
class KitImageMarkupTopBarTest {
    @Test
    fun `B-KIT-029 the draw-on-picture editor's heading Port 5173 is one whole line at 360 dp`() =
        everyCase("editor-line") { density, scale -> oneLine(density, scale) }

    @Test
    fun `B-KIT-029 the draw-on-picture editor's heading keeps the top inset of a plain Close page`() =
        everyCase("editor-inset") { density, scale -> sameInset(density, scale) }

    /** Every case's measured title tops, editor and plain Close page, for the renders' measures sheet. */
    internal fun insetLines(): List<String> =
        DENSITIES.flatMap { density -> SCALES.map { scale -> sameInset(density, scale).line } }

    /** One case's measures, and whether it held. */
    private class Case(val line: String, val ok: Boolean)

    /** Runs [check] at every density and text scale, writes each case's measures, and fails on any that broke. */
    private fun everyCase(name: String, check: (Float, Float) -> Case) {
        val cases = DENSITIES.flatMap { density -> SCALES.map { scale -> check(density, scale) } }
        File(OUT.also(File::mkdirs), "$name.txt").writeText(cases.joinToString("") { "${it.line}\n" })
        val failed = cases.filterNot { it.ok }
        assertTrue(failed.isEmpty(), "$name: " + failed.joinToString("; ") { it.line })
    }

    private fun oneLine(density: Float, scale: Float): Case {
        var case = Case("", false)
        runDesktopComposeUiTest(px(W, density), px(H, density)) {
            setContent { Page(density, scale, insets = null) { Editor() } }
            waitForIdle()
            val layout = titleLayout()
            val whole = layout.lineCount == 1 && !cut(layout) && !layout.hasVisualOverflow
            case = Case(seen(layout, density, scale), whole)
        }
        return case
    }

    /**
     * The editor's title starts at or below the 40 dp inset in every case; only its comparison with a plain Close
     * page's title allows 1 dp.
     */
    private fun sameInset(density: Float, scale: Float): Case {
        val insets = WindowInsets(top = INSET_DP.dp)
        val editor = titleTop(density, scale, insets) { Editor() }
        val plain = titleTop(density, scale, insets) { PlainClosePage() }
        val same = editor >= INSET_DP && abs(editor - plain) <= TOLERANCE_DP
        return Case("d$density s$scale editor top ${dp(editor)} dp, plain Close page ${dp(plain)} dp", same)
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

    /** A case's measures in short: density, scale, lines, cut, the title's width of its room, its measured words. */
    private fun seen(layout: TextLayoutResult, density: Float, scale: Float): String {
        val width = dp(layout.size.width / density)
        val room = dp(layout.layoutInput.constraints.maxWidth / density)
        val words = dp(layout.multiParagraph.intrinsics.maxIntrinsicWidth / density)
        val marks = (if (cut(layout)) " cut" else "") + (if (layout.hasVisualOverflow) " overflow" else "")
        return "d$density s$scale L${layout.lineCount}$marks w$width/$room words $words dp"
    }

    /** A line ends in "…" or runs past the layout's width (desktop cuts a too-long last word with no flag). */
    private fun cut(layout: TextLayoutResult): Boolean =
        (0 until layout.lineCount).any {
            layout.isLineEllipsized(it) || layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width
        }

    private fun dp(value: Float): String = "%.1f".format(Locale.ROOT, value)

    private fun px(dp: Int, density: Float): Int = ceil(dp * density).toInt()

    private companion object {
        val OUT = File("build/renders/kit-topbar-title")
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
