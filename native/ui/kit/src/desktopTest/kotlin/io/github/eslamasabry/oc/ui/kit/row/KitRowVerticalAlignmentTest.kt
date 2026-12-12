package io.github.eslamasabry.oc.ui.kit.row

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.icon.KitIcons
import io.github.eslamasabry.oc.ui.kit.modal.KitMenuItem
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * NIGHT-03: a row's words and its trailing part sat high in rows that had nothing to line up (97ce0b023a aligned
 * them to a bare glyph, and the aligned group was laid from the row's top, so every spare dp of the minimum height
 * fell below them). A short row keeps its spare height balanced above and below its words, and a bare glyph still
 * marks the first line of a tall row's title. Each row sits in a tagged box of its own size, so the box is the row.
 */
@OptIn(ExperimentalTestApi::class)
class KitRowVerticalAlignmentTest {
    @Composable
    private fun Themed(fontScale: Float = 1f, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
            KitTheme(
                appearance = KitAppearance(motion = MotionLevel.Off),
                platform = FakeKitPlatform(),
                localeTag = "en",
                stillFrame = true,
                content = content,
            )
        }
    }

    private fun SemanticsNodeInteractionsProvider.frame(tag: String): DpRect =
        onNodeWithTag(tag).getUnclippedBoundsInRoot()

    private fun SemanticsNodeInteractionsProvider.words(text: String): DpRect =
        onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()

    /** [inner] has as much of [row]'s height above it as below it, within [SLACK] dp. */
    private fun assertBalanced(what: String, row: DpRect, inner: DpRect) {
        val above = (inner.top - row.top).value
        val below = (row.bottom - inner.bottom).value
        assertTrue(abs(above - below) <= SLACK, "$what: $above dp above, $below dp below in a ${row.height()} dp row")
    }

    private fun DpRect.height(): Float = (bottom - top).value

    @Test
    fun `B-KIT-567 a short row keeps its spare height balanced above and below its words and its end part`() =
        runComposeUiTest {
            setContent {
                Themed {
                    Column(Modifier.width(360.dp)) {
                        Box(Modifier.testTag("plain")) { KitRow("Theme", onClick = {}) }
                        Box(Modifier.testTag("value")) {
                            KitRow("Language", trailing = KitRowTrailing.Value("English"), onClick = {})
                        }
                        Box(Modifier.testTag("tile")) {
                            KitRow("Projects", leading = KitRowLeading.Glyph(KitIcons.globe, tile = true), onClick = {})
                        }
                        Box(Modifier.testTag("glyph")) {
                            KitRow("Appearance", leading = KitRowLeading.Glyph(KitIcons.globe), onClick = {})
                        }
                        Box(Modifier.testTag("menu")) {
                            KitRow(
                                "README.md",
                                trailing = KitRowTrailing.Menu("README.md", listOf(KitMenuItem("Copy path", {}))),
                                onClick = {},
                            )
                        }
                    }
                }
            }
            assertBalanced("title of a row without a lead", frame("plain"), words("Theme"))
            assertBalanced("title of a value row", frame("value"), words("Language"))
            assertBalanced("value of a value row", frame("value"), words("English"))
            assertBalanced("title beside a tile", frame("tile"), words("Projects"))
            assertBalanced("title beside a bare glyph", frame("glyph"), words("Appearance"))
            assertBalanced("title before a ⋯ target", frame("menu"), words("README.md"))
            val menu = onNodeWithTag("kit-row-menu", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertBalanced("the 48 dp ⋯ target", frame("menu"), menu)
        }

    @Test
    fun `B-KIT-568 a two-line row centres its title and supporting line as one group`() = runComposeUiTest {
        setContent {
            Themed {
                Box(Modifier.width(360.dp).testTag("two")) { KitRow("Notifications", supporting = "On for replies") }
            }
        }
        val title = words("Notifications")
        val supporting = words("On for replies")
        val group = DpRect(title.left, title.top, supporting.right, supporting.bottom)
        assertBalanced("title and supporting line", frame("two"), group)
    }

    @Test
    fun `B-KIT-569 at 1_3x text a short row still keeps its spare height balanced`() = runComposeUiTest {
        setContent {
            Themed(fontScale = 1.3f) {
                Box(Modifier.width(360.dp).testTag("large")) { KitRow("Theme", onClick = {}) }
            }
        }
        assertBalanced("title at 1.3x", frame("large"), words("Theme"))
    }

    @Test
    fun `B-KIT-570 a bare glyph stays on the first line of a tall row's title`() = runComposeUiTest {
        setContent {
            Themed {
                Column(Modifier.width(220.dp)) {
                    Box(Modifier.testTag("one")) { KitRow("Theme") }
                    Box(Modifier.testTag("tall")) {
                        KitRow(
                            "Permissions and automatic actions",
                            supporting = "Ask before running tools",
                            leading = KitRowLeading.Glyph(KitIcons.globe),
                        )
                    }
                }
            }
        }
        val line = words("Theme").height()
        val row = frame("tall")
        val title = words("Permissions and automatic actions")
        assertTrue(title.height() > line * 1.5f, "the title wraps: ${title.height()} dp, one line $line dp")
        // The glyph has no semantics of its own: find its ink in the lead column, left of the title.
        val map = onNodeWithTag("tall").captureToImage().toPixelMap()
        val leadEnd = (title.left - row.left).value.toInt()
        val ground = map[0, 0]
        val inked = (0 until map.height).filter { y ->
            (0 until leadEnd).any { x ->
                val c = map[x, y]
                abs(c.red - ground.red) > INK || abs(c.green - ground.green) > INK ||
                    abs(c.blue - ground.blue) > INK || abs(c.alpha - ground.alpha) > INK
            }
        }
        assertTrue(inked.isNotEmpty(), "the bare glyph draws in the lead column")
        val glyphCentre = (inked.first() + inked.last() + 1) / 2f
        val firstLineCentre = (title.top - row.top).value + line / 2f
        assertTrue(
            abs(glyphCentre - firstLineCentre) <= GLYPH_SLACK,
            "glyph centre $glyphCentre dp, title first line centre $firstLineCentre dp in a ${row.height()} dp row",
        )
    }

    private companion object {
        const val SLACK = 1f // NV: one dp of rounding between the spare height above and below
        const val GLYPH_SLACK = 1.5f // NV: a glyph's ink may sit half a pixel off its box's centre either way
        const val INK = 0.1f // NV: a channel this far from the ground is the glyph's ink
    }
}
