package io.github.eslamasabry.oc.feature.team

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
import io.github.eslamasabry.oc.engine.team.SetupPhase
import io.github.eslamasabry.oc.engine.team.SetupProblem
import io.github.eslamasabry.oc.engine.team.SetupServerState
import io.github.eslamasabry.oc.engine.team.SetupState
import io.github.eslamasabry.oc.engine.team.SetupStep
import io.github.eslamasabry.oc.feature.team.presentation.TeamSetupActions
import io.github.eslamasabry.oc.feature.team.presentation.TeamSetupPresent
import io.github.eslamasabry.oc.feature.team.presentation.TeamSetupUi
import io.github.eslamasabry.oc.feature.team.ui.TeamSetupScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.input.KitSecretSink
import io.github.eslamasabry.oc.ui.kit.input.LocalKitSecretSink
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.KitChatEnvironment
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * 360 dp pictures of a setup that stopped on `restart_required` (B-AGENT-043): light and dark, text 1.0 and 1.3.
 * "before" draws the same state with the restart flag off, which is the screen's old path (the engine words);
 * "after" is the page as it is now, also in Arabic ("after-ar", right to left).
 * Writes PNGs to `native/feature/team/build/renders/team-setup-restart/`.
 */
@OptIn(ExperimentalTestApi::class)
class TeamSetupRestartRenders {
    private object NoActions : TeamSetupActions

    private data class Variant(val dark: Boolean, val scale: Float) {
        val label: String
            get() = "${if (dark) "dark" else "light"}-$scale"
    }

    private val variants =
        listOf(
            Variant(dark = false, scale = 1.0f),
            Variant(dark = true, scale = 1.0f),
            Variant(dark = false, scale = 1.3f),
            Variant(dark = true, scale = 1.3f),
        )

    private val redactor = Redactor()

    private fun after(): TeamSetupUi =
        TeamSetupPresent.present(
            SetupState(
                phase = SetupPhase.Failed,
                failedStep = SetupStep.Check,
                problem = SetupProblem.Engine,
                details = "restart_required",
                serverState = SetupServerState.BackOn,
                terminalsClosed = true,
                tookMs = mapOf(SetupStep.Reply to 1_000L, SetupStep.Stop to 3_000L),
                beganAtMs = mapOf(SetupStep.Check to 5_000L),
            ),
            12_000L,
        ) { redactor.details(it) }

    @Composable
    private fun Themed(dark: Boolean, scale: Float, localeTag: String, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalKitSecretSink provides KitSecretSink {}) {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance =
                    KitAppearance(
                        mode = if (dark) AppearanceMode.Dark else AppearanceMode.Light,
                        motion = MotionLevel.Off,
                    ),
                localeTag = localeTag,
                stillFrame = true,
            ) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                    KitChatEnvironment(redactor).Provide {
                        Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) { content() }
                    }
                }
            }
        }
    }

    private fun capture(file: File, v: Variant, localeTag: String, ui: TeamSetupUi) {
        runDesktopComposeUiTest(360, 800) {
            setContent { Themed(v.dark, v.scale, localeTag) { TeamSetupScreen(ui, NoActions) } }
            waitForIdle()
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
        }
    }

    @Test
    fun `B-AGENT-043 render 360dp the restart_required setup failure before and after`() {
        val out = File("build/renders/team-setup-restart").also { it.mkdirs() }
        val saved = Locale.getDefault()
        val now = after()
        val pages = listOf("before" to now.copy(needsPhoneRestart = false), "after" to now)
        try {
            Locale.setDefault(Locale.ENGLISH)
            for ((stage, ui) in pages) {
                for (v in variants) capture(File(out, "$stage-${v.label}.png"), v, "en", ui)
            }
            Locale.setDefault(Locale.forLanguageTag("ar"))
            for (v in variants) capture(File(out, "after-ar-${v.label}.png"), v, "ar", now)
        } finally {
            Locale.setDefault(saved)
        }
    }
}
