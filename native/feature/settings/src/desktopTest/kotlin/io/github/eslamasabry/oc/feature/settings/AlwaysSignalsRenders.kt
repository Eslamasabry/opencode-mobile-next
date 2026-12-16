package io.github.eslamasabry.oc.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.analytics.ConsentState
import io.github.eslamasabry.oc.engine.analytics.WhatWeCollectSource
import io.github.eslamasabry.oc.feature.settings.presentation.PrivacyUi
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsPage
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsUi
import io.github.eslamasabry.oc.feature.settings.ui.SettingsScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.KitWindowInfo
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitWindow
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.collectSignals
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlinx.collections.immutable.persistentListOf
import org.jetbrains.compose.resources.stringResource

/**
 * Proof pictures of Settings › Privacy and data › What we collect with the new "Always sent, with no switch" section
 * (owner 2026-12-09), scrolled to it: 360 dp at text 1.0 and 438 dp at text 0.85, light and dark, and Arabic dark at
 * 360 dp. Writes PNGs to `build/renders/always-signals` (`native/feature/settings/build/renders/always-signals/`);
 * skips on GitHub Actions.
 */
@OptIn(ExperimentalTestApi::class)
class AlwaysSignalsRenders {
    private data class Scene(val mode: AppearanceMode, val locale: String, val widthDp: Float, val scale: Float) {
        val name: String
            get() =
                "after-always-signals-$locale-${mode.name.lowercase()}-${widthDp.toInt()}dp-t${(scale * 100).toInt()}"
    }

    private val privacy =
        PrivacyUi(WhatWeCollectSource.build(ConsentState(), RemoteSink), crashReports = false, usage = false)

    private val state =
        SettingsUi(stack = persistentListOf(SettingsPage.Hub, SettingsPage.WhatWeCollect), privacy = privacy)

    private fun shoot(out: File, scene: Scene) {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(scene.locale))
        try {
            val widthPx = (scene.widthDp * DENSITY).toInt()
            runDesktopComposeUiTest(widthPx, HEIGHT_PX) {
                var anchor = ""
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(DENSITY, scene.scale)) {
                        KitTheme(
                            appearance =
                                KitAppearance(mode = scene.mode, style = Style.Solid, motion = MotionLevel.Off),
                            platform = DesktopKitPlatform(),
                            localeTag = scene.locale,
                            stillFrame = true,
                        ) {
                            CompositionLocalProvider(
                                LocalKitRedactor provides Redactor(),
                                LocalKitWindow provides KitWindowInfo(scene.widthDp, HEIGHT_DP),
                            ) {
                                anchor = stringResource(Res.string.collectSignals)
                                Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                                    SettingsScreen(state, RecordingActions())
                                }
                            }
                        }
                    }
                }
                waitForIdle()
                onNodeWithText(anchor, useUnmergedTree = true).performScrollTo()
                waitForIdle()
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "${scene.name}.png"))
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `always-on signals section renders at 360dp and 438dp`() {
        if (System.getenv("GITHUB_ACTIONS") == "true") return
        val out = File("build/renders/always-signals").also(File::mkdirs)
        val scenes =
            listOf(AppearanceMode.Light, AppearanceMode.Dark).flatMap { mode ->
                listOf(Scene(mode, "en", NARROW_DP, SCALE_DEFAULT), Scene(mode, "en", WIDE_DP, SCALE_SMALL))
            } + Scene(AppearanceMode.Dark, "ar", NARROW_DP, SCALE_DEFAULT)
        scenes.forEach { shoot(out, it) }
    }

    private companion object {
        const val DENSITY = 2.625f
        const val NARROW_DP = 360f
        const val WIDE_DP = 438f
        const val HEIGHT_DP = 800f
        const val HEIGHT_PX = 2100
        const val SCALE_DEFAULT = 1.0f
        const val SCALE_SMALL = 0.85f
    }
}
