package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.feature.chat.composer.LocalPhoneRouteRef
import io.github.eslamasabry.oc.feature.chat.composer.ModelSheet
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerActions
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteProblem
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteStage
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteStatus
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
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
 * ROUTE-08: the after pictures of where a route registration on this phone stands (a step under way, saved but not
 * ready, refused, and the verified route chosen), on the same multi-provider catalog as [PhoneRouteConfirmationTest].
 * Kept in their own class so one run's picture pull holds them all. Synthetic catalogs only; nothing is sent.
 */
@OptIn(ExperimentalTestApi::class)
class PhoneRouteStatesRenderTest {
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
    private val nitro = router("anthropic/claude-sonnet-4.5:nitro", "Claude Sonnet 4.5 (nitro)")
    private val direct =
        ComposerModel("anthropic", "claude-sonnet-4-5", "Claude Sonnet 4.5", true, levels, providerName = "Anthropic")
    private val fillers =
        (1..3).map {
            ComposerModel("anthropic", "claude-extra-$it", "Claude Extra $it", true, providerName = "Anthropic")
        }
    private val catalog = listOf(base, floor, direct) + fillers

    private fun phone(status: PhoneRouteStatus) =
        ComposerModels(
            catalog,
            selected = base,
            variant = "high",
            canRegisterOpenRouterRoute = true,
            selectionRevision = 7,
            routeStatus = status,
        )

    @Test
    fun `B-ROUTE-08-09 render progress, pending, failure and success for review`() {
        val pending = PhoneRouteStatus.Pending(nitro.modelId, PhoneRouteProblem.RestartFailed)
        val chosen =
            phone(PhoneRouteStatus.Selected(nitro.modelId, "high")).copy(choices = catalog + nitro, selected = nitro)
        for (shot in SHOTS) {
            val words = if (shot.locale == "ar") AR else EN
            render(shot, "progress", phone(PhoneRouteStatus.Working(PhoneRouteStage.Restarting))) {
                shows(words.restarting)
            }
            render(shot, "pending", phone(pending)) { shows(words.pending) }
            render(shot, "failed", phone(PhoneRouteStatus.Failed(PhoneRouteProblem.Busy))) { shows(words.busy) }
            // The verified route is the chosen chip, with no words under the routes.
            render(shot, "success", chosen) {
                onNodeWithContentDescription("${words.routing}: ${words.fastest}").assertIsSelected()
            }
        }
    }

    private fun ComposeUiTest.shows(words: String) {
        onAllNodesWithText(words, useUnmergedTree = true).onFirst().assertIsDisplayed()
    }

    /** What each scene must show before it is captured, in the shot's language. */
    private class Words(
        val routing: String,
        val fastest: String,
        val restarting: String,
        val pending: String,
        val busy: String,
    )

    private fun render(shot: Shot, scene: String, models: ComposerModels, expect: ComposeUiTest.() -> Unit) {
        val before = Locale.getDefault()
        if (shot.locale == "ar") Locale.setDefault(Locale.forLanguageTag("ar"))
        try {
            val size = (shot.widthDp * shot.density).toInt() to (shot.heightDp * shot.density).toInt()
            kitUiTest(size.first, size.second) {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(shot.density, shot.scale)) {
                        KitTheme(
                            platform = DesktopKitPlatform(),
                            appearance = KitAppearance(mode = shot.mode, motion = MotionLevel.Off),
                            stillFrame = true,
                            localeTag = shot.locale,
                        ) {
                            Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                                CompositionLocalProvider(LocalPhoneRouteRef provides REF) {
                                    KitSheetHost { ModelSheet(true, "p/s", models, Actions(), onDismiss = {}) }
                                }
                            }
                        }
                    }
                }
                waitForIdle()
                expect()
                val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
                val file = File("build/renders/route-08-after-${shot.name}-$scene.png")
                file.parentFile.mkdirs()
                ImageIO.write(image, "png", file)
            }
        } finally {
            Locale.setDefault(before)
        }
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
        val REF = ConversationRef(ProfileId("p"), SessionId("s"))

        val EN =
            Words(
                routing = "Routing",
                fastest = "Fastest",
                restarting = "Restarting this phone's server…",
                pending =
                    "The route is saved on this phone but isn't ready yet. Your model stays the same; " +
                        "choose the route again later.",
                busy = "Something is running on this phone's server, so nothing was changed. Try again when it's done.",
            )
        val AR =
            Words(
                routing = "التوجيه",
                fastest = "الأسرع",
                restarting = "جارٍ إعادة تشغيل خادم هذا الهاتف…",
                pending =
                    "حُفظ التوجيه على هذا الهاتف لكنه ليس جاهزًا بعد. " +
                        "يبقى نموذجك كما هو؛ اختر التوجيه مرة أخرى لاحقًا.",
                busy = "هناك عمل يجري على خادم هذا الهاتف، لذا لم يتغير شيء. حاول مرة أخرى عندما ينتهي.",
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
