package io.github.eslamasabry.oc.feature.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.domain.ImportableConversation
import io.github.eslamasabry.oc.core.domain.ImportableConversations
import io.github.eslamasabry.oc.feature.chats.presentation.ClaudeImportFailureStep
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationActions
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationUi
import io.github.eslamasabry.oc.feature.chats.ui.ClaudeImportBody
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import java.lang.reflect.Proxy
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.time.Instant
import kotlinx.collections.immutable.persistentListOf

/**
 * Pictures, nothing asserted (B-638): Claude Code's conversations did not load, at 360 dp, text 1.0 and 1.3, light and
 * dark, English and Arabic. Writes `build/claude-import-failure/<name>.png`.
 */
@OptIn(ExperimentalTestApi::class)
class ClaudeImportFailureRenders {
    private val out = File("build/claude-import-failure").also { it.mkdirs() }

    private val actions =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(NewConversationActions::class.java)) { self, call, args ->
            when (call.name) {
                "equals" -> self === args[0]
                "hashCode" -> 1
                else -> null
            }
        } as NewConversationActions

    private val failed = NewConversationUi(importFailed = true, importFailure = Failure.ComputerDidNotAnswer())

    private val keptListFailed =
        NewConversationUi(
            directory = "/root/projects/shop",
            imports =
                ImportableConversations(
                    persistentListOf(
                        ImportableConversation(
                            "claude",
                            "h1",
                            "/root/projects/shop",
                            Instant.fromEpochMilliseconds(1_000),
                            title = "Fix checkout",
                        )
                    )
                ),
            importsReadAtMs = 61_000,
            importFailed = true,
            importFailureStep = ClaudeImportFailureStep.List,
            importFailure = Failure.Network(NetworkWhy.Refused),
        )

    @Test
    fun `renders of conversations that did not load at 360 dp`() {
        val scenes =
            listOf(
                "conversations-not-loaded" to failed,
                "conversations-kept-list-failed" to keptListFailed,
            )
        for ((name, state) in scenes) shootEach(name, state)
    }

    private fun shootEach(name: String, state: NewConversationUi) {
        for (locale in listOf("en", "ar"))
            for (mode in listOf(AppearanceMode.Light, AppearanceMode.Dark))
                for (scale in listOf(1f, 1.3f)) shoot(name, state, locale, mode, scale)
    }

    private fun shoot(name: String, state: NewConversationUi, locale: String, mode: AppearanceMode, scale: Float) {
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
                                Column(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                                    // The app's import page scrolls.
                                    Column(Modifier.verticalScroll(rememberScrollState())) {
                                        ClaudeImportBody(state, actions)
                                    }
                                }
                            }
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
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }
}
