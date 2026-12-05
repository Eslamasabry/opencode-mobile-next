@file:OptIn(ExperimentalTestApi::class)

package io.github.eslamasabry.oc.ui.kit.content

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.content.image.KitGalleryPicture
import io.github.eslamasabry.oc.ui.kit.content.image.KitImageGallery
import io.github.eslamasabry.oc.ui.kit.content.image.KitImageMarkup
import io.github.eslamasabry.oc.ui.kit.content.rb.o18.encodeTestPng
import io.github.eslamasabry.oc.ui.kit.content.rb.o18.testPicture
import io.github.eslamasabry.oc.ui.kit.theme.KitWindowInfo
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitWindow
import kotlinx.coroutines.awaitCancellation
import org.jetbrains.compose.resources.decodeToImageBitmap
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Pictures only, nothing asserted (B-KIT-029): the draw-on-picture editor and the picture gallery, each showing a
 * picture named "Port 5173" under its Close bar, at 360 x 640 dp, text 1.0 and 1.3. Writes
 * `build/renders/kit-topbar-title/<phase>-<screen>-<t10|t13>.png`.
 */
class KitImageMarkupTopBarRenders {
    private val out = File("build/renders/kit-topbar-title").also(File::mkdirs)

    @Test
    fun `renders of the editor and the gallery named Port 5173 at 360 dp`() {
        listOf(1f to "t10", 1.3f to "t13").forEach { (scale, size) ->
            shoot("editor", "kit-markup-canvas", scale, size) { Editor() }
            shoot("gallery", "kit-gallery-image", scale, size) { Gallery() }
        }
    }

    /**
     * The measured title tops behind KitImageMarkupTopBarTest's inset case, written as plain lines on a sheet: the
     * render pull brings back pictures only, so the numbers travel as one.
     */
    @Test
    fun `measures sheet of the editor's title top under a 40 dp inset`() {
        val lines = listOf("Title top under a 40 dp inset, editor vs plain Close page (d = density, s = text scale)") +
            KitImageMarkupTopBarTest().insetLines()
        runDesktopComposeUiTest(SHEET_W, SHEET_H) {
            setContent {
                Column(Modifier.testTag("sheet").background(Color.White).padding(8.dp)) {
                    lines.forEach { BasicText(it, style = TextStyle(color = Color.Black, fontSize = 14.sp)) }
                }
            }
            waitForIdle()
            val file = File(out, "$PHASE-measures-inset.png")
            ImageIO.write(onNodeWithTag("sheet").captureToImage().toAwtImage(), "png", file)
        }
    }

    private fun shoot(screen: String, ready: String, scale: Float, size: String, content: @Composable () -> Unit) {
        runDesktopComposeUiTest((W * D).toInt(), (H * D).toInt()) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(D, scale)) {
                    KitTheme(
                        appearance = KitAppearance(motion = MotionLevel.Off),
                        platform = ContentFakePlatform(),
                        localeTag = "en",
                        stillFrame = true,
                    ) {
                        CompositionLocalProvider(LocalKitWindow provides KitWindowInfo(W.toFloat(), H.toFloat())) {
                            Box(Modifier.requiredSize(W.dp, H.dp).testTag("window")) { content() }
                        }
                    }
                }
            }
            // The picture is decoded off the first frame: shoot once it is drawn.
            waitUntil(timeoutMillis = LOAD_MS) { onAllNodesWithTag(ready).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            val file = File(out, "$PHASE-$screen-$size.png")
            ImageIO.write(onNodeWithTag("window").captureToImage().toAwtImage(), "png", file)
        }
    }

    @Composable
    private fun Editor() {
        KitImageMarkup(
            bytes = testPicture,
            name = NAME,
            onResult = {},
            encodePng = { awaitCancellation() },
            decode = { bytes -> bytes.decodeToImageBitmap() },
        )
    }

    @Composable
    private fun Gallery() {
        KitImageGallery(
            listOf(KitGalleryPicture(id = "port", name = NAME, load = { testPicture })),
            onClose = {},
            encodePng = ::encodeTestPng,
        )
    }

    private companion object {
        /** Which side of the change these pictures show: "before" until the title keeps its line, then "after". */
        const val PHASE = "after-r3"
        const val SHEET_W = 900
        const val SHEET_H = 400
        const val W = 360
        const val H = 640
        const val D = 2.75f
        const val NAME = "Port 5173"
        const val LOAD_MS = 5_000L
    }
}
