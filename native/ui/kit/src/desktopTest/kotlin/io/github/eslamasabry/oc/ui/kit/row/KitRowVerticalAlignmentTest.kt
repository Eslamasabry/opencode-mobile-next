package io.github.eslamasabry.oc.ui.kit.row

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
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
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.icon.KitIcons
import io.github.eslamasabry.oc.ui.kit.modal.KitMenuItem
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import javax.imageio.ImageIO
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

    @Test
    fun `B-KIT-572 a two-line row with a bare glyph centres its title and supporting line as one group`() =
        runComposeUiTest {
            setContent {
                Themed {
                    Box(Modifier.width(360.dp).testTag("server")) {
                        KitRow(
                            "Server",
                            supporting = "laptop · Connected",
                            leading = KitRowLeading.Glyph(KitIcons.globe),
                        )
                    }
                }
            }
            val title = words("Server")
            val supporting = words("laptop · Connected")
            val group = DpRect(title.left, title.top, supporting.right, supporting.bottom)
            assertBalanced("title and supporting line beside a bare glyph", frame("server"), group)
        }

    @Test
    fun `B-KIT-573 a bare glyph on a tall row's first line adds no height above the words`() = runComposeUiTest {
        val supporting = "No longer needed · The run is ending, so nothing was sent."
        setContent {
            Themed {
                Column(Modifier.width(360.dp)) {
                    Box(Modifier.testTag("glyph")) {
                        KitRow(
                            TALL,
                            supporting = supporting,
                            supportingMaxLines = 2,
                            leading = KitRowLeading.Glyph(KitIcons.globe),
                        )
                    }
                    Box(Modifier.testTag("tile")) {
                        KitRow(
                            TALL,
                            supporting = supporting,
                            supportingMaxLines = 2,
                            leading = KitRowLeading.Glyph(KitIcons.globe, tile = true),
                        )
                    }
                }
            }
        }
        val glyph = frame("glyph").height()
        val tile = frame("tile").height()
        assertTrue(abs(glyph - tile) <= HALF_DP, "a tall row is $glyph dp with a bare glyph, $tile dp with a tile")
    }

    /** One row of the pictures: its frame's tag, its title and the row itself. */
    private class Shot(val tag: String, val title: String, val row: @Composable () -> Unit)

    private val shots = listOf(
        Shot("plain", "Theme") { KitRow("Theme", onClick = {}) },
        Shot("value", "Language") { KitRow("Language", trailing = KitRowTrailing.Value("English"), onClick = {}) },
        Shot("tile", "Projects") {
            KitRow("Projects", leading = KitRowLeading.Glyph(KitIcons.globe, tile = true), onClick = {})
        },
        Shot("glyph", "Appearance") {
            KitRow("Appearance", leading = KitRowLeading.Glyph(KitIcons.globe), onClick = {})
        },
        Shot("menu", "README.md") {
            KitRow(
                "README.md",
                trailing = KitRowTrailing.Menu("README.md", listOf(KitMenuItem("Copy path", {}))),
                onClick = {},
            )
        },
        Shot("two", "Notifications") { KitRow("Notifications", supporting = "On for replies", onClick = {}) },
        Shot("tall", TALL) {
            KitRow(TALL, supporting = "Ask before running tools", leading = KitRowLeading.Glyph(KitIcons.globe))
        },
    )

    /**
     * Pictures, nothing asserted: the rows above at 360 dp, English at text 1.0 and 1.3 and Arabic right to left,
     * into `build/renders/kitrow-align/` with each row's measured spare height beside them. A picture is named
     * "before" or "after" by what it shows: "after" when the plain row's spare height is balanced.
     */
    @Test
    fun `B-KIT-571 renders of the rows at 360 dp for a person to compare`() {
        shoot("en", 1f, "t10")
        shoot("en", 1.3f, "t13")
        shoot("ar", 1f, "t10")
    }

    private fun shoot(locale: String, scale: Float, size: String) {
        runDesktopComposeUiTest(SHOT_W_PX, SHOT_H_PX) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(SHOT_DENSITY, scale)) {
                    KitTheme(
                        appearance = KitAppearance(motion = MotionLevel.Off),
                        platform = FakeKitPlatform(),
                        localeTag = locale,
                        stillFrame = true,
                    ) {
                        val colors = LocalKitColors.current
                        Column(Modifier.width(360.dp).background(colors.ground).testTag("shot")) {
                            shots.forEach { shot ->
                                Box(Modifier.testTag(shot.tag)) { shot.row() }
                                Box(Modifier.fillMaxWidth().height(1.dp).background(colors.text3))
                            }
                        }
                    }
                }
            }
            val lines = shots.map { shot ->
                val row = frame(shot.tag)
                val title = words(shot.title)
                "${shot.tag}: ${(title.top - row.top).value} dp above the title, " +
                    "${(row.bottom - title.bottom).value} dp below, row ${row.height()} dp"
            }
            val plain = frame("plain")
            val theme = words("Theme")
            val balanced = abs((theme.top - plain.top).value - (plain.bottom - theme.bottom).value) <= SLACK
            val name = "${if (balanced) "after" else "before"}-$locale-$size"
            val out = File("build/renders/kitrow-align").also(File::mkdirs)
            ImageIO.write(onNodeWithTag("shot").captureToImage().toAwtImage(), "png", File(out, "$name.png"))
            File(out, "$name.txt").writeText(lines.joinToString("\n", postfix = "\n"))
        }
    }

    private companion object {
        const val TALL = "Permissions and automatic actions for every project"
        const val SHOT_DENSITY = 2.5f // NV: a phone's density, so the pictures read like a screenshot
        const val SHOT_W_PX = 900 // NV: 360 dp at SHOT_DENSITY
        const val SHOT_H_PX = 1600 // NV: room for every row at text 1.3
        const val SLACK = 1f // NV: one dp of rounding between the spare height above and below
        const val GLYPH_SLACK = 1.5f // NV: a glyph's ink may sit half a pixel off its box's centre either way
        const val HALF_DP = 0.5f // NV: rows of the same words differ by less than a rounding step
        const val INK = 0.1f // NV: a channel this far from the ground is the glyph's ink
    }
}
