@file:OptIn(ExperimentalTestApi::class)

package io.github.eslamasabry.oc.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.state.KitDetailsFold
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Pictures only, nothing asserted (B-642): the Details row folded, then opened by a tap, at 360 dp, dark and light,
 * text 1.0 and 1.3, English and Arabic. Writes `build/kit-details-fold-padding/<phase>-<locale>-<mode>-<size>.png`.
 */
class KitDetailsFoldPaddingRenders {
    private val out = File("build/kit-details-fold-padding").also(File::mkdirs)

    @Test
    fun `renders of the Details row at 360 dp`() {
        for (locale in listOf("en", "ar")) {
            for (mode in listOf(AppearanceMode.Dark, AppearanceMode.Light)) {
                listOf(1f to "t10", 1.3f to "t13").forEach { (scale, size) -> shoot(locale, mode, scale, size) }
            }
        }
    }

    private fun shoot(locale: String, mode: AppearanceMode, scale: Float, size: String) {
        val words = PartAWords.of(locale)
        runDesktopComposeUiTest((W * D).toInt(), (H * D).toInt()) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(D, scale)) {
                    KitTheme(
                        appearance = KitAppearance(mode = mode, motion = MotionLevel.Off),
                        platform = FakeKitPlatform(),
                        localeTag = locale,
                        stillFrame = true,
                    ) {
                        Column(
                            Modifier.width(W.dp)
                                .testTag("panel")
                                .background(LocalKitColors.current.ground)
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            KitText(words.couldNotLoad, role = TypeRole.RowTitle)
                            KitDetailsFold(label = words.details, copyLabel = words.copyAll, text = ERROR)
                            KitDetailsFold(label = words.details, copyLabel = words.copyAll, text = ERROR)
                        }
                    }
                }
            }
            waitForIdle()
            onAllNodesWithTag("kit-details-toggle").onLast().performClick()
            waitForIdle()
            val file = File(out, "$PHASE-$locale-${mode.name.lowercase()}-$size.png")
            ImageIO.write(onNodeWithTag("panel").captureToImage().toAwtImage(), "png", file)
        }
    }

    private companion object {
        /** Which side of the change these pictures show: "before" until the row has its inset, then "after". */
        const val PHASE = "before"
        const val W = 360
        const val H = 640
        const val D = 2.5f
        val ERROR = redacted("HTTP 502 Bad Gateway\nThe computer did not answer.")
    }
}
