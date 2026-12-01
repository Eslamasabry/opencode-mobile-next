package io.github.eslamasabry.oc.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.feature.settings.presentation.BackgroundState
import io.github.eslamasabry.oc.feature.settings.presentation.NotificationFacts
import io.github.eslamasabry.oc.feature.settings.presentation.QuietHours
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsPage
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsUi
import io.github.eslamasabry.oc.feature.settings.ui.SettingsScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.KitWindowInfo
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitWindow
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlinx.collections.immutable.persistentListOf

private const val WIDTH = 360
private const val HEIGHT = 1500
private const val PIXELS = 2

/**
 * B-644: the blocked Notifications page whole, at 360 dp, dark and light, text 1.0 and 1.3, in
 * `build/notifications-blocked-polish/`. Not a check: a person looks at the pictures.
 */
@OptIn(ExperimentalTestApi::class)
class NotificationsBlockedPolishShots {
    private val out = File("build/notifications-blocked-polish").also(File::mkdirs)

    private val blocked =
        SettingsUi(
            stack = persistentListOf(SettingsPage.Hub, SettingsPage.Notifications),
            notifications =
                NotificationFacts(
                    blocked = true,
                    quietHours = QuietHours(22 * 60, 8 * 60),
                    background = BackgroundState.Running,
                ),
        )

    @Composable
    private fun Themed(dark: Boolean, scale: Float, content: @Composable () -> Unit) {
        val mode = if (dark) AppearanceMode.Dark else AppearanceMode.Light
        CompositionLocalProvider(LocalDensity provides Density(PIXELS.toFloat(), scale)) {
            KitTheme(
                appearance = KitAppearance(mode = mode, motion = MotionLevel.Off),
                platform = DesktopKitPlatform(),
                localeTag = "en",
                stillFrame = true,
            ) {
                CompositionLocalProvider(
                    LocalKitRedactor provides Redactor(),
                    LocalKitWindow provides KitWindowInfo(WIDTH.toFloat(), HEIGHT.toFloat()),
                ) {
                    Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) { content() }
                }
            }
        }
    }

    @Test
    fun `B-SET-644 pictures of the blocked notifications page`() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            for (dark in listOf(true, false)) for (scale in listOf(1f, 1.3f)) shot(dark, scale)
        } finally {
            Locale.setDefault(before)
        }
    }

    private fun shot(dark: Boolean, scale: Float) =
        runDesktopComposeUiTest(WIDTH * PIXELS, HEIGHT * PIXELS) {
            setContent { Themed(dark, scale) { SettingsScreen(blocked, RecordingActions()) } }
            waitForIdle()
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            val name = "notifications-blocked-${if (dark) "dark" else "light"}-360dp-$scale.png"
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, name))
        }
}
