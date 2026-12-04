package io.github.eslamasabry.oc.feature.voice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.engine.voice.prefs.VoicePause
import io.github.eslamasabry.oc.engine.voice.state.PackId
import io.github.eslamasabry.oc.engine.voice.state.PackStatus
import io.github.eslamasabry.oc.feature.voice.FakeHub
import io.github.eslamasabry.oc.feature.voice.presentation.NaturalVoiceUi
import io.github.eslamasabry.oc.feature.voice.presentation.SpeechEngineKind
import io.github.eslamasabry.oc.feature.voice.presentation.VoiceSettingsPresenter
import io.github.eslamasabry.oc.feature.voice.presentation.VoiceSettingsUi
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalTestApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class VoicePauseLengthTest {
    private fun ComposeUiTest.show(
        state: VoiceSettingsUi,
        presenter: VoiceSettingsPresenter,
        fontScale: Float = 1f,
        widthDp: Int = 412,
    ) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                KitTheme(
                    platform = DesktopKitPlatform(),
                    appearance = KitAppearance(motion = MotionLevel.Off),
                    localeTag = "en",
                    stillFrame = true,
                ) {
                    Box(Modifier.size(widthDp.dp, 915.dp).background(LocalKitColors.current.ground)) {
                        VoiceSettingsScreen(state, presenter)
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun SemanticsNode.layout(): TextLayoutResult =
        config[SemanticsActions.GetTextLayoutResult].action!!.let { get ->
            mutableListOf<TextLayoutResult>().also { get(it) }.first()
        }

    private fun installedOffline(state: VoiceSettingsUi) =
        state.copy(
            engine = SpeechEngineKind.OfflineModel,
            autoSend = true,
            pause = VoicePause.Short,
            packs = state.packs.map { if (it.id == PackId("base")) it.copy(status = PackStatus.Installed) else it },
            natural =
                NaturalVoiceUi(
                    bytes = 64_000_000,
                    installed = true,
                    chosen = true,
                    downloading = false,
                    available = true,
                ),
        )

    @Test
    fun `B-MEDIA-017 switch says Stop when I stop talking and hides pause length when off`() = runTest {
        val hub = FakeHub()
        val presenter = VoiceSettingsPresenter(hub, backgroundScope) {}
        runCurrent()
        val state = presenter.state.value.copy(engine = SpeechEngineKind.OfflineModel, autoSend = false)
        runComposeUiTest {
            show(state, presenter)
            onNodeWithTag("voice-auto-send").assertExists()
            onNodeWithText("Stop when I stop talking").assertExists()
            onAllNodesWithText("Send when I stop talking", substring = true).assertCountEquals(0)
            onNodeWithTag("voice-pause-length").assertDoesNotExist()
        }
    }

    @Test
    fun `B-MEDIA-017 pause length shows only for offline model when switch is on and picks 5 s`() = runTest {
        val hub = FakeHub()
        val presenter = VoiceSettingsPresenter(hub, backgroundScope) {}
        runCurrent()
        val phoneState = presenter.state.value.copy(engine = SpeechEngineKind.PhoneRecognizer, autoSend = true)
        runComposeUiTest {
            show(phoneState, presenter)
            onNodeWithTag("voice-pause-length").assertDoesNotExist()
        }

        val offlineState =
            presenter.state.value.copy(
                engine = SpeechEngineKind.OfflineModel,
                autoSend = true,
                pause = VoicePause.Short,
            )
        runComposeUiTest {
            show(offlineState, presenter)
            onNodeWithTag("voice-pause-length").assertExists()
            onNodeWithText("1.5 s").assertExists()
            onNodeWithText("3 s").assertExists()
            onNodeWithText("5 s").performScrollTo().performClick()
        }
        runCurrent()
        assertTrue("pause:long" in hub.models.calls)
    }

    @Test
    fun `B-MEDIA-017 switch and pause length fit at 360 dp and render for review`() = runTest {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        val out = File("build/renders").also { it.mkdirs() }
        val presenter = VoiceSettingsPresenter(FakeHub(), backgroundScope) {}
        runCurrent()
        val state = installedOffline(presenter.state.value)
        try {
            for ((tag, scale) in listOf("text10" to 1f, "text13" to 1.3f)) {
                runDesktopComposeUiTest(360, 2000) {
                    setContent {
                        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                            KitTheme(
                                platform = DesktopKitPlatform(),
                                appearance = KitAppearance(motion = MotionLevel.Off),
                                localeTag = "en",
                                stillFrame = true,
                            ) {
                                Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                                    VoiceSettingsScreen(state, presenter)
                                }
                            }
                        }
                    }
                    waitForIdle()
                    mainClock.advanceTimeBy(1_000)
                    waitForIdle()
                    val detail =
                        onNode(hasText("Stops after a pause", substring = true), useUnmergedTree = true)
                            .fetchSemanticsNode()
                            .layout()
                    val maxDetailLines = if (scale >= 1.3f) 3 else 2
                    assertTrue(
                        detail.lineCount <= maxDetailLines,
                        "detail takes ${detail.lineCount} lines at 360 dp ($tag)",
                    )
                    assertFalse(detail.hasVisualOverflow, "detail is cut at 360 dp ($tag)")
                    for (seg in listOf("1.5 s", "3 s", "5 s")) {
                        val segLayout =
                            onNode(hasText(seg), useUnmergedTree = true).fetchSemanticsNode().layout()
                        assertTrue(
                            segLayout.lineCount <= 1,
                            "segment \"$seg\" takes ${segLayout.lineCount} lines at 360 dp ($tag)",
                        )
                        assertFalse(segLayout.hasVisualOverflow, "segment \"$seg\" is cut at 360 dp ($tag)")
                    }
                    val image = onRoot().captureToImage().toAwtImage()
                    ImageIO.write(image, "png", File(out, "voice-pause-length-360-$tag.png"))
                }
            }
        } finally {
            Locale.setDefault(before)
        }
    }
}
