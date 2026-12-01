package io.github.eslamasabry.oc.feature.agents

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
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.SignInWhy
import io.github.eslamasabry.oc.feature.agents.AgentsBentoTest.Companion.MARKS
import io.github.eslamasabry.oc.feature.agents.hub.AgentsIssue
import io.github.eslamasabry.oc.feature.agents.hub.AgentsProblem
import io.github.eslamasabry.oc.feature.agents.hub.AgentsTab
import io.github.eslamasabry.oc.feature.agents.hub.AgentsUi
import io.github.eslamasabry.oc.feature.agents.presentation.SignInStep
import io.github.eslamasabry.oc.feature.agents.presentation.SignInTerminalActions
import io.github.eslamasabry.oc.feature.agents.presentation.SignInTerminalUi
import io.github.eslamasabry.oc.feature.agents.signin.SignInStartStep
import io.github.eslamasabry.oc.feature.agents.ui.AgentsScreen
import io.github.eslamasabry.oc.feature.agents.ui.SignInTerminalScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.input.KitSecretSink
import io.github.eslamasabry.oc.ui.kit.input.LocalKitSecretSink
import io.github.eslamasabry.oc.ui.kit.logo.LocalKitLogoLoader
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import java.lang.reflect.Proxy
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Pictures, nothing asserted (B-638): a sign-in that failed and a computer that did not answer, at 360 dp, text 1.0 and
 * 1.3, light and dark, English and Arabic. Writes `build/agent-error-plain-words/<name>.png`.
 */
@OptIn(ExperimentalTestApi::class)
class AgentErrorPlainWordsRenders {
    private val out = File("build/agent-error-plain-words").also { it.mkdirs() }

    private val signIn =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SignInTerminalActions::class.java)) { self, call, args ->
            when (call.name) {
                "equals" -> self === args[0]
                "hashCode" -> 1
                else -> null
            }
        } as SignInTerminalActions

    private val failedSignIn =
        SignInTerminalUi(
            agentName = "Claude Code",
            step = SignInStep.Failed,
            failureCode = "sign-in-start",
            startStep = SignInStartStep.Connect,
            failureDetails = "sign-in-start · connect\nNetwork (Refused)",
        )

    private val silentPhone =
        AgentsUi(
            tab = AgentsTab.Phone,
            issue = AgentsProblem(AgentsIssue.AgentsFailed, Failure.ComputerDidNotAnswer()),
        )

    private val lockedComputer =
        AgentsUi(
            tab = AgentsTab.Computers,
            issue = AgentsProblem(AgentsIssue.CheckFailed, Failure.SignIn(SignInWhy.PasswordMissing)),
        )

    @Test
    fun `renders of the agents' failures at 360 dp`() {
        val scenes: List<Pair<String, @Composable () -> Unit>> =
            listOf(
                "sign-in-failed" to { SignInTerminalScreen(failedSignIn, signIn) },
                "computer-no-answer" to { AgentsScreen(silentPhone, AgentsBentoTest.Recorder()) },
                "computer-password" to { AgentsScreen(lockedComputer, AgentsBentoTest.Recorder()) },
            )
        for ((name, scene) in scenes) shootEach(name, scene)
    }

    private fun shootEach(name: String, scene: @Composable () -> Unit) {
        for (locale in listOf("en", "ar"))
            for (mode in listOf(AppearanceMode.Light, AppearanceMode.Dark))
                for (scale in listOf(1f, 1.3f)) shoot(name, locale, mode, scale, scene)
    }

    private fun shoot(
        name: String,
        locale: String,
        mode: AppearanceMode,
        scale: Float,
        scene: @Composable () -> Unit,
    ) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(locale))
        try {
            runDesktopComposeUiTest((360 * DENSITY).toInt(), (800 * DENSITY).toInt()) {
                setContent {
                    CompositionLocalProvider(
                        LocalDensity provides Density(DENSITY, scale),
                        LocalKitSecretSink provides KitSecretSink {},
                        LocalKitLogoLoader provides MARKS,
                    ) {
                        KitTheme(
                            appearance = KitAppearance(mode = mode, motion = MotionLevel.Off),
                            platform = DesktopKitPlatform(),
                            localeTag = locale,
                            stillFrame = true,
                        ) {
                            Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) { scene() }
                        }
                    }
                }
                waitForIdle()
                onNodeWithTag("kit-details-toggle").performClick()
                waitForIdle()
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
                val size = if (scale == 1f) "t10" else "t13"
                val file = File(out, "$name-$locale-${mode.name.lowercase()}-$size.png")
                ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", file)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private companion object {
        const val DENSITY = 2.5f
    }
}
