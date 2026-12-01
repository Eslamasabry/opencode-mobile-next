package io.github.eslamasabry.oc.feature.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.engine.agents.feed.ChatFeedSnapshot
import io.github.eslamasabry.oc.engine.agents.feed.ReturnBrief
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsFilters
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsHomeExtraState
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsListSourceUi
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsState
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsUi
import io.github.eslamasabry.oc.feature.chats.ui.ChatsScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlinx.collections.immutable.persistentListOf

/**
 * Pictures, nothing asserted (B-638): Home when the phone agents' conversations did not load (Details open) and when a
 * computer saved without a name does not answer, at 360 dp, text 1.0 and 1.3, light and dark, English and Arabic.
 * Writes `build/home-failure/<name>.png`.
 */
@OptIn(ExperimentalTestApi::class)
class HomeFailureRenders {
    private val out = File("build/home-failure").also { it.mkdirs() }

    private fun source(name: String, agents: Boolean) =
        ChatsListSourceUi(
            ProfileId(if (agents) "agents" else "desk"),
            name,
            shown = true,
            main = false,
            onThisPhone = agents,
            unreachable = true,
            agents = agents,
            failure = Failure.ComputerDidNotAnswer(),
        )

    private fun home(source: ChatsListSourceUi): ChatsUi =
        ChatsState.build(
            ChatFeedSnapshot(persistentListOf(item("a", at = NOW - 60_000L, title = "Tidy the docs"))),
            ReturnBrief.None,
            ChatsFilters(),
            startOfTodayMs = NOW - 12 * 3_600_000L,
            settingsAvailable = true,
            nowMs = NOW,
        ).copy(home = ChatsHomeExtraState(sources = persistentListOf(source)))

    @Test
    fun `renders of Home's failures at 360 dp`() {
        shootEach("home-agents-not-loaded", home(source("Agents on this phone", agents = true)))
        shootEach("home-unnamed-computer", home(source("Paseo", agents = false)))
    }

    private fun shootEach(name: String, state: ChatsUi) {
        for (locale in listOf("en", "ar"))
            for (mode in listOf(AppearanceMode.Light, AppearanceMode.Dark))
                for (scale in listOf(1f, 1.3f)) shoot(name, state, locale, mode, scale)
    }

    private fun shoot(name: String, state: ChatsUi, locale: String, mode: AppearanceMode, scale: Float) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(locale))
        try {
            kitUiTest(900, 2000) {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(2.5f, scale)) {
                        ChatEnvironment {
                            KitTheme(
                                appearance = KitAppearance(mode = mode, motion = MotionLevel.Off),
                                platform = DesktopKitPlatform(),
                                localeTag = locale,
                                stillFrame = true,
                            ) {
                                Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                                    ChatsScreen(state, RecordingChatsActions())
                                }
                            }
                        }
                    }
                }
                waitForIdle()
                val details = onAllNodesWithTag("kit-details-toggle")
                if (details.fetchSemanticsNodes().isNotEmpty()) details.onFirst().performClick()
                waitForIdle()
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
                val size = if (scale == 1f) "t10" else "t13"
                val file = File(out, "$name-$locale-${mode.name.lowercase()}-$size.png")
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
