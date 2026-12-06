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
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.InWindow
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.text.KitBidi
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * B-KIT-029 at 360 dp (owner decision 59: nothing is cut on a small phone): a Close bar gives its title all the width
 * between its start and the Close control. A short title, the draw-on-picture editor's "Port 5173", stays one whole
 * line at text 1.0 and 1.3, plain and in the header capsule; only a title that truly does not fit wraps. A tappable
 * title's chevron stays right after its words. Every case's measures go to `build/renders/kit-topbar-title/<name>.txt`.
 */
@OptIn(ExperimentalTestApi::class)
class KitTopBarCloseTitleWidthTest {
    @Test
    fun `B-KIT-029 a short title beside Close stays one whole line at 360 dp`() =
        everyCase("width-plain") { density, scale -> shortTitle(density, scale, capsule = false) }

    @Test
    fun `B-KIT-029 a short title beside Close stays one whole line in the header capsule at 360 dp`() =
        everyCase("width-capsule") { density, scale -> shortTitle(density, scale, capsule = true) }

    @Test
    fun `B-KIT-029 a tappable title beside Close stays one line with its chevron right after its words`() =
        everyCase("width-chevron") { density, scale -> chevronTitle(density, scale) }

    @Test
    fun `B-KIT-029 a long title beside Close wraps to two lines that end just before the Close control`() =
        everyCase("width-long-plain") { density, scale -> longPlainTitle(density, scale) }

    @Test
    fun `B-KIT-029 a long title beside Close stays one line in the header capsule`() =
        everyCase("width-long-capsule") { density, scale -> longCapsuleTitle(density, scale) }

    @Test
    fun `B-KIT-029 an English title that fits in an Arabic Close bar keeps its first letter where it was`() =
        everyCase("mixed-english-in-arabic", listOf(1f)) { density, _ -> mixedTitle(density, "ar", ENGLISH) }

    @Test
    fun `B-KIT-029 an Arabic title that fits in an English Close bar keeps its first letter where it was`() =
        everyCase("mixed-arabic-in-english", listOf(1f)) { density, _ -> mixedTitle(density, "en", ARABIC) }

    @Test
    fun `B-KIT-029 a long Arabic title in a wide English Close bar keeps its first letter at the reading cap`() =
        everyCase("capped-arabic-in-english") { density, scale -> cappedTitle(density, scale, "en", LONG_ARABIC) }

    @Test
    fun `B-KIT-029 a long English title in a wide Arabic Close bar keeps its first letter at the reading cap`() =
        everyCase("capped-english-in-arabic") { density, scale -> cappedTitle(density, scale, "ar", LONG) }

    /** One case's measures, and whether it held. */
    private class Case(val line: String, val ok: Boolean)

    /** Runs [check] at every density and text scale, writes each case's measures, and fails on any that broke. */
    private fun everyCase(name: String, scales: List<Float> = SCALES, check: (Float, Float) -> Case) {
        val cases = DENSITIES.flatMap { density -> scales.map { scale -> check(density, scale) } }
        File(OUT.also(File::mkdirs), "$name.txt").writeText(cases.joinToString("") { "${it.line}\n" })
        val failed = cases.filterNot { it.ok }
        assertTrue(failed.isEmpty(), "$name: " + failed.joinToString("; ") { it.line })
    }

    private fun shortTitle(density: Float, scale: Float, capsule: Boolean): Case {
        var case = Case("", false)
        runDesktopComposeUiTest(px(W, density), px(H, density)) {
            setContent { CloseBar(density, scale, SHORT, Look(capsule = capsule)) }
            waitForIdle()
            val layout = titleLayout()
            case = Case(seen(layout, density, scale), whole(layout))
        }
        return case
    }

    private fun chevronTitle(density: Float, scale: Float): Case {
        var case = Case("", false)
        runDesktopComposeUiTest(px(W, density), px(H, density)) {
            setContent { CloseBar(density, scale, SHORT, Look(tappable = true)) }
            waitForIdle()
            val layout = titleLayout()
            // Where the chevron always sat: the row's 4 dp step after the title's box, as wide as its measured words.
            val words = ceil(layout.multiParagraph.intrinsics.maxIntrinsicWidth)
            val step = (STEP_DP * density).roundToInt()
            val title = bounds(TITLE_TAG)
            val chevron = bounds(CHEVRON_TAG)
            val afterWords = (chevron.left - title.left - words) / density
            val held = whole(layout) && abs(chevron.left - (title.left + words + step)) <= 1f
            case = Case("${seen(layout, density, scale)} chevron ${dp(afterWords)} dp after the words", held)
        }
        return case
    }

    /**
     * A tappable title in the other direction than its bar, as written (no isolates), at text 1.0 where it fits. Its
     * first letter, in window coordinates, sits as far from the chevron as the bar's 4 dp step plus the letter's own
     * offset from its paragraph's starting edge: where the original title box put it.
     */
    private fun mixedTitle(density: Float, locale: String, title: String): Case {
        var case = Case("", false)
        runDesktopComposeUiTest(px(W, density), px(H, density)) {
            setContent {
                CloseBar(density, 1f, title, Look(tappable = true, mixedIn = locale))
            }
            waitForIdle()
            val layout = titleLayout()
            val words = bounds(TITLE_TAG)
            val chevron = bounds(CHEVRON_TAG)
            val letter = layout.getBoundingBox(0)
            val rtlWords = layout.getParagraphDirection(0) == ResolvedTextDirection.Rtl
            // The letter's own offset from its paragraph's starting edge (left for LTR words, right for RTL ones).
            val offset = if (rtlWords) layout.size.width - letter.right else letter.left
            // An RTL bar puts the chevron left of the title, an LTR bar right of it.
            val distance =
                if (locale == "ar") words.left + letter.left - chevron.right
                else chevron.left - (words.left + letter.right)
            val step = (STEP_DP * density).roundToInt()
            val held = whole(layout) && abs(distance - (step + offset)) <= 1f
            val first = dp((if (rtlWords) words.left + letter.right else words.left + letter.left) / density)
            case = Case(
                "${seen(layout, density, 1f)} first letter at x $first dp, ${dp(distance / density)} dp from the " +
                    "chevron (original ${dp((step + offset) / density)} dp)",
                held,
            )
        }
        return case
    }

    /**
     * A title wider than the 720 dp reading cap, in the other direction than its bar, in a window wide enough for the
     * title's room to pass the cap. Its first letter, in window coordinates, sits where the same title row puts it
     * without this change's Close-bar measure (the same bar with no Close): the position before the change.
     */
    private fun cappedTitle(density: Float, scale: Float, locale: String, title: String): Case {
        val close = firstLetterX(density, scale, title, Look(mixedIn = locale, wide = true))
        val before = firstLetterX(density, scale, title, Look(mixedIn = locale, wide = true, close = false))
        val held = abs(close - before) <= 1f
        val seen = "first letter at x ${dp(close / density)} dp, before the change ${dp(before / density)} dp"
        return Case("d$density s$scale $seen", held)
    }

    /** The window x of the title's first letter's starting edge (its left for LTR words, its right for RTL ones). */
    private fun firstLetterX(density: Float, scale: Float, title: String, look: Look): Float {
        var x = 0f
        runDesktopComposeUiTest(px(W_WIDE, density), px(H, density)) {
            setContent { CloseBar(density, scale, title, look) }
            waitForIdle()
            val layout = titleLayout()
            val box = bounds(TITLE_TAG)
            val window = bounds("window").left
            // The words sit at the box's start inside it (the reading cap's start alignment, in the bar's direction).
            val words = box.left + if (look.mixedIn == "ar") box.width - layout.size.width else 0f
            val letter = layout.getBoundingBox(0)
            val rtlWords = layout.getParagraphDirection(0) == ResolvedTextDirection.Rtl
            x = words + (if (rtlWords) letter.right else letter.left) - window
        }
        return x
    }

    private fun longPlainTitle(density: Float, scale: Float): Case {
        var case = Case("", false)
        runDesktopComposeUiTest(px(W, density), px(H, density)) {
            setContent { CloseBar(density, scale, LONG) }
            waitForIdle()
            val layout = titleLayout()
            val gapDp = (bounds(EXIT_TAG).left - bounds(TITLE_TAG).right) / density
            val fits = layout.lineCount == 2 && gapDp >= -HALF_PX / density && gapDp <= MAX_GAP_DP
            case = Case("${seen(layout, density, scale)} ends ${dp(gapDp)} dp before Close", fits)
        }
        return case
    }

    private fun longCapsuleTitle(density: Float, scale: Float): Case {
        var case = Case("", false)
        runDesktopComposeUiTest(px(W, density), px(H, density)) {
            setContent { CloseBar(density, scale, LONG, Look(capsule = true)) }
            waitForIdle()
            val layout = titleLayout()
            case = Case(seen(layout, density, scale), layout.lineCount == 1)
        }
        return case
    }

    /**
     * How a scene's bar differs from the plain one: in the header capsule, a tappable (switcher) title, a
     * mixed-direction scene ([mixedIn]: the bar's locale, the title exactly as written, without isolates), a window
     * [wide] enough for the title's room to pass the 720 dp reading cap, or no Close at all ([close] false: the same
     * title row without this change's Close-bar measure, so the title sits where the Close bar put it before).
     */
    private data class Look(
        val capsule: Boolean = false,
        val tappable: Boolean = false,
        val mixedIn: String? = null,
        val wide: Boolean = false,
        val close: Boolean = true,
    )

    /** The draw-on-picture editor's bar: the picture's name, its line under it, and Close; no actions. */
    @Composable
    private fun CloseBar(density: Float, scale: Float, title: String, look: Look = Look()) {
        val capsule = look.capsule
        val tappable = look.tappable
        val mixedIn = look.mixedIn
        CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
            KitTheme(KitAppearance(motion = MotionLevel.Off), FakeKitPlatform(), mixedIn ?: "en", stillFrame = true) {
                InWindow(if (look.wide) W_WIDE else W, H) {
                    val bar: @Composable () -> Unit = {
                        KitTopBar(
                            if (mixedIn == null) KitBidi.auto(title) else title,
                            subtitle = "Draw on the picture",
                            exit = if (look.close) KitTopBarExit.Close else KitTopBarExit.None,
                            exitLabel = if (look.close) "Close" else null,
                            onExit = if (look.close) ({}) else null,
                            onTitleTap = if (tappable) ({}) else null,
                            titleTapLabel = if (tappable) "Switch picture" else null,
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

    /** One whole line: no second line, no "…", nothing past the layout's width. */
    private fun whole(layout: TextLayoutResult): Boolean =
        layout.lineCount == 1 && !cut(layout) && !layout.hasVisualOverflow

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
        const val W_WIDE = 1000
        const val H = 240
        const val TITLE_TAG = "kit-top-bar-title"
        const val EXIT_TAG = "kit-top-bar-exit"
        const val CHEVRON_TAG = "kit-top-bar-chevron"
        const val STEP_DP = 4f
        const val MAX_GAP_DP = 16f
        const val HALF_PX = 0.5f
        const val SHORT = "Port 5173"
        const val ENGLISH = "Port 5173"
        const val ARABIC = "المنفذ 5173"
        const val LONG_ARABIC =
            "المنفذ 5173 هو خادم التطوير المحلي لتطبيق الويب الذي يعمل على هذا الهاتف، ومعه صورة يرسم عليها الشخص " +
                "ثم يرسلها إلى الوكيل مع كلماته ليصلح ما يراه في المعاينة"
        const val LONG =
            "Port 5173 is the local development server of the web app that runs on this phone, with a picture to " +
                "draw on"
        val DENSITIES = listOf(1f, 2.625f, 2.75f, 3f)
        val SCALES = listOf(1f, 1.3f)
    }
}
