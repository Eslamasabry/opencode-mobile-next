package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.feature.chat.activity.activityRows
import io.github.eslamasabry.oc.feature.chat.activity.ui.ActivityPanel
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Picture only, asserts nothing: the Activity panel (B-CHAT-ACT-007/008) for the recorded OpenCode 2 conversation and
 * the made-up sample, light and dark, at 360 dp (text 1.0 and 1.3) and 438 dp (text 0.85), and the sample in Arabic.
 * Writes PNGs named `<fixture>-<light|dark>-<width>-<scale>.png` to `build/renders/activity` (the render pull's
 * folder), and also to `ACTIVITY_OUT` or the server's render-out folder when one exists.
 */
@OptIn(ExperimentalTestApi::class)
class ChatActivityRenders {
    // The environment variable, or (on the picture server, which gets no variables) its render-out folder.
    private val extra =
        (System.getenv("ACTIVITY_OUT")?.let(::File)
                ?: File(System.getProperty("user.home"), "render-out").takeIf { it.isDirectory }?.resolve("activity"))
            ?.also(File::mkdirs)
    private val renders = File("build/renders/activity").also(File::mkdirs)

    /** [fixture] ending in `-ar` draws in Arabic. */
    private fun shoot(fixture: String, f: ActivityFixture, mode: AppearanceMode, widthDp: Int, scale: Float) {
        val tag = if (fixture.endsWith("-ar")) "ar" else "en"
        Locale.setDefault(Locale.forLanguageTag(tag))
        val rows = activityRows(f.turns, f.childMessages, f.finishedChildren)
        kitUiTest((widthDp * DENSITY).toInt(), HEIGHT) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(DENSITY, scale)) {
                    KitTheme(
                        appearance = KitAppearance(mode = mode, style = Style.Solid, motion = MotionLevel.Full),
                        platform = DesktopKitPlatform(),
                        localeTag = tag,
                        stillFrame = true,
                    ) {
                        CompositionLocalProvider(LocalKitRedactor provides Redactor()) {
                            Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                                ActivityPanel(f.title, rows, NOW)
                            }
                        }
                    }
                }
            }
            waitForIdle()
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            val image = onRoot().captureToImage().toAwtImage()
            val light = if (mode == AppearanceMode.Dark) "dark" else "light"
            val name = "$fixture-$light-$widthDp-$scale.png"
            ImageIO.write(image, "png", File(renders, name))
            extra?.let { ImageIO.write(image, "png", File(it, name)) }
        }
        Locale.setDefault(Locale.forLanguageTag("en"))
    }

    @Test
    fun `activity panel renders`() {
        val fixtures = listOf("recorded" to ActivityFixtures.recorded, "sample" to ActivityFixtures.sample)
        for ((name, f) in fixtures) for (mode in listOf(AppearanceMode.Light, AppearanceMode.Dark)) {
            shoot(name, f, mode, 360, 1f)
            shoot(name, f, mode, 438, 0.85f)
            shoot(name, f, mode, 360, 1.3f)
        }
        shoot("sample-ar", ActivityFixtures.sample, AppearanceMode.Dark, 360, 1f)
        shoot("sample-ar", ActivityFixtures.sample, AppearanceMode.Light, 360, 1f)
    }

    private companion object {
        const val DENSITY = 2.625f
        const val HEIGHT = 4200
        /** Minutes after the recording, the same day: times read as the time alone, as in the reference. */
        const val NOW = 1_789_004_000_000L
    }
}
