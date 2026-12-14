package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.feature.chat.composer.ModelSheet
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerActions
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.Allow
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * ROUTE-08: the picker on this phone's own server before a missing route can be added. The same multi-provider
 * catalog the after pictures use: OpenRouter (the chosen model, its Lowest price listed, Fastest missing) beside
 * Anthropic. Synthetic catalogs only, no network, no account, no settings and no restart.
 */
@OptIn(ExperimentalTestApi::class)
class PhoneRouteConfirmationTest {
    private class Actions : BasicComposerActions {
        override fun draftChanged(text: String) = Unit

        override suspend fun send(text: String): Boolean = true
    }

    private val levels = listOf("low", "high")

    private fun router(id: String, label: String) =
        ComposerModel(
            providerId = "openrouter",
            modelId = id,
            label = label,
            supportsAttachments = true,
            variants = levels,
            providerName = "OpenRouter",
            upstreamModelId = id,
        )

    private val base = router("anthropic/claude-sonnet-4.5", "Claude Sonnet 4.5")
    private val floor = router("anthropic/claude-sonnet-4.5:floor", "Claude Sonnet 4.5 (floor)")
    private val direct =
        ComposerModel("anthropic", "claude-sonnet-4-5", "Claude Sonnet 4.5", true, levels, providerName = "Anthropic")
    private val fillers =
        (1..3).map {
            ComposerModel("anthropic", "claude-extra-$it", "Claude Extra $it", true, providerName = "Anthropic")
        }

    /** The phone's own server: OpenRouter beside Anthropic; Fastest is not listed yet. */
    private val catalog = listOf(base, floor, direct) + fillers

    private fun phone() =
        ComposerModels(
            catalog,
            selected = base,
            variant = "high",
            canRegisterOpenRouterRoute = true,
            selectionRevision = REVISION,
        )

    private data class Look(
        val density: Float = 1f,
        val scale: Float = 1f,
        val mode: AppearanceMode = AppearanceMode.Dark,
        val localeTag: String = "en",
    )

    @Composable
    private fun Sheet(models: ComposerModels, actions: Actions, look: Look = Look()) {
        CompositionLocalProvider(LocalDensity provides Density(look.density, look.scale)) {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance = KitAppearance(mode = look.mode, motion = MotionLevel.Off),
                stillFrame = true,
                localeTag = look.localeTag,
            ) {
                Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                    KitSheetHost { ModelSheet(true, "p/s", models, actions, onDismiss = {}) }
                }
            }
        }
    }

    /** The before pictures: Fastest tapped on this phone's own server, as the picker answers it today. */
    @Test
    fun `B-ROUTE-08-00 render the phone picker before a route can be added`() {
        for (shot in SHOTS) render(shot)
    }

    private fun render(shot: Shot) {
        val before = Locale.getDefault()
        if (shot.locale == "ar") Locale.setDefault(Locale.forLanguageTag("ar"))
        try {
            val size = (shot.widthDp * shot.density).toInt() to (shot.heightDp * shot.density).toInt()
            kitUiTest(size.first, size.second, allow = NOTICE_MOVES) {
                setContent { Sheet(phone(), Actions(), Look(shot.density, shot.scale, shot.mode, shot.locale)) }
                waitForIdle()
                val arabic = shot.locale == "ar"
                tapSpoken(if (arabic) "$AR_ROUTING: $AR_FASTEST" else "$ROUTING: $FASTEST")
                val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
                val file = File("build/renders/route-08-before-${shot.name}-tapfastest.png")
                file.parentFile.mkdirs()
                ImageIO.write(image, "png", file)
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    private fun ComposeUiTest.tapSpoken(spoken: String) {
        onNodeWithContentDescription(spoken).performClick()
        waitForIdle()
    }

    private data class Shot(
        val name: String,
        val widthDp: Int,
        val heightDp: Int,
        val density: Float,
        val scale: Float,
        val mode: AppearanceMode,
        val locale: String = "en",
    )

    private companion object {
        const val REVISION = 7L
        const val ROUTING = "Routing"
        const val FASTEST = "Fastest"
        const val AR_ROUTING = "التوجيه"
        const val AR_FASTEST = "الأسرع"
        const val NOTICE_WHY = "the refusal notice appears under Routing on the person's tap and moves the list down"

        /** The one intended motion, as ROUTE-01 names it: a notice shown on the person's tap moves what is under it. */
        val NOTICE_MOVES =
            setOf(
                Allow.jump("#chat-model-tabs", NOTICE_WHY),
                Allow.jump("#chat-model-list", NOTICE_WHY),
                Allow.jump("#chat-model-search", NOTICE_WHY),
                Allow.jump("#chat-model-default", NOTICE_WHY),
            )

        val SHOTS =
            listOf(
                Shot("phone438-text085-light", 438, 900, 2.5f, 0.85f, AppearanceMode.Light),
                Shot("phone438-text085-dark", 438, 900, 2.5f, 0.85f, AppearanceMode.Dark),
                Shot("desktop1280-light", 1280, 800, 1f, 1f, AppearanceMode.Light),
                Shot("desktop1280-dark", 1280, 800, 1f, 1f, AppearanceMode.Dark),
                Shot("phone360-text13-light-ar", 360, 800, 3f, 1.3f, AppearanceMode.Light, "ar"),
                Shot("phone360-text13-dark-ar", 360, 800, 3f, 1.3f, AppearanceMode.Dark, "ar"),
            )
    }
}
