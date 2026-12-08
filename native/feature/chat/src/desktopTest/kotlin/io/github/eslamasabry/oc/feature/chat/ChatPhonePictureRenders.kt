package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.MediaProblem
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerChrome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerHost
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.ui.ChatScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.gate.flicker.FlickerMode
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiOptions
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted

/**
 * Pictures only, asserts nothing (B-CHAT-059): a phone agent's reply naming a picture it saved outside the project,
 * at 360 dp, text 1.0 and 1.3, dark and light. The thumbnail when the picture is there; the card titled by the file's
 * name when it is not; the viewer when the file is gone or may not be read. Writes PNGs to
 * `native/feature/chat/build/renders/phone-agent-pictures/` for the render pull.
 */
@OptIn(ExperimentalTestApi::class)
class ChatPhonePictureRenders {
    private val out = File("build/renders/phone-agent-pictures").also { it.mkdirs() }

    private val host =
        object : ComposerHost {
            @Composable
            override fun Composer(target: ComposerTarget, chrome: ComposerChrome, modifier: Modifier) {
                KitText("Message", modifier)
            }
        }

    /** The phone agents' helper; the project is /root/projects. */
    private class PhoneWorld(val picture: Outcome<ByteArray>) : FakeChatWorld() {
        override val serverIsAgentHelper: Boolean = true
        override val directory: String = "/root/projects"

        override suspend fun readPicture(path: String): Outcome<ByteArray> = picture
    }

    private class Scene(val name: String, val read: Outcome<ByteArray>, val there: Boolean, val open: Boolean)

    private fun shoot(scene: Scene, mode: AppearanceMode, fontScale: Float) {
        Locale.setDefault(Locale.forLanguageTag("en"))
        val world =
            PhoneWorld(scene.read).apply {
                if (scene.there) serverFiles += SHOT
                val words = block("u1", "a1", "p", 0, "Here is the screenshot.")
                val picture = block("u1", "a1", "p2", 0, "![Image]($SHOT)")
                transcript.value = stateOf(prompt("u1", "Take a screenshot of the app"), words, picture, footer("u1"))
            }
        val presenter = ChatPresenter(world, RecordingNavigator(), Immediate)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val states = presenter.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
        // Pictures only: the recorder's verdict on these steps belongs to ChatPhonePictureScreenTest.
        kitUiTest(WIDTH_360, HEIGHT, options = KitUiOptions(mode = FlickerMode.Off)) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(DENSITY, fontScale)) {
                    KitTheme(
                        appearance = KitAppearance(mode = mode, style = Style.Solid, motion = MotionLevel.Off),
                        platform = DesktopKitPlatform(),
                        localeTag = "en",
                        stillFrame = true,
                    ) {
                        Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                            val state by states.collectAsState()
                            ChatScreen(state, presenter, host, encodePng = { ByteArray(0) })
                        }
                    }
                }
            }
            waitForIdle()
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            if (scene.open) {
                onNodeWithText(SHOT_NAME, substring = true).performClick()
                waitForIdle()
                mainClock.advanceTimeBy(1_000)
                waitForIdle()
            }
            val label = "${mode.name.lowercase()}-text$fontScale"
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "after-${scene.name}-$label.png"))
        }
    }

    @Test
    fun `B-CHAT-059 phone agent picture renders`() {
        val scenes =
            listOf(
                Scene("1-thumbnail", Outcome.Ok(picturePng()), there = true, open = false),
                Scene("2-card-file-name", Outcome.Failed(Failure.Media(MediaProblem.FileMissing)), false, false),
                Scene("3-viewer-missing", Outcome.Failed(Failure.Media(MediaProblem.FileMissing)), false, true),
                Scene("4-viewer-denied", Outcome.Failed(Failure.Media(MediaProblem.FileDenied)), false, true),
            )
        for (scene in scenes) {
            for (mode in listOf(AppearanceMode.Dark, AppearanceMode.Light)) {
                for (scale in listOf(1f, 1.3f)) shoot(scene, mode, scale)
            }
        }
    }

    /** A small screenshot-like picture: a bar over a body, in two colours. */
    private fun picturePng(): ByteArray {
        val image = BufferedImage(540, 960, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.color = Color(0x2E, 0x7D, 0x32)
        g.fillRect(0, 0, 540, 960)
        g.color = Color(0xE8, 0xF5, 0xE9)
        g.fillRect(0, 120, 540, 840)
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private companion object {
        val SHOT_NAME = "0123456789abcdef".repeat(4) + ".png"
        val SHOT = "/tmp/shots/$SHOT_NAME"
        const val WIDTH_360 = 945
        const val HEIGHT = 2000
        const val DENSITY = 2.625f
    }
}
