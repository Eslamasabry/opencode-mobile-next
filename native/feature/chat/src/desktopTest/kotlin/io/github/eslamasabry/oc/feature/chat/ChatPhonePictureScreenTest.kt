package io.github.eslamasabry.oc.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.MediaProblem
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerChrome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerHost
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.ui.ChatScreen
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.content.image.KitPngEncoder
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kitchat.code.KitStandaloneRedaction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlin.test.Test

/**
 * B-CHAT-059 on the screen: a phone agent's picture saved outside the project is titled by its file name, and a
 * picture that is gone or may not be read says so instead of asking to check the connection.
 */
@OptIn(ExperimentalTestApi::class)
class ChatPhonePictureScreenTest {
    private val composer =
        object : ComposerHost {
            @Composable
            override fun Composer(target: ComposerTarget, chrome: ComposerChrome, modifier: Modifier) {
                KitText("Composer slot", modifier)
            }
        }

    /**
     * The phone agents' helper; the project is /root/projects. A read answers only once the test lets [answer] go, as a
     * real read never answers in the frame that asked.
     */
    private class PhoneWorld(var picture: Outcome<ByteArray>) : FakeChatWorld() {
        override val serverIsAgentHelper: Boolean = true
        override val directory: String = "/root/projects"
        val answer = CompletableDeferred<Unit>()

        override suspend fun readPicture(path: String): Outcome<ByteArray> {
            calls += "read $path"
            answer.await()
            return picture
        }
    }

    private val encodePng: KitPngEncoder = { ByteArray(0) }

    @Composable
    private fun Root(content: @Composable () -> Unit) {
        KitTheme(
            platform = DesktopKitPlatform(),
            appearance = KitAppearance(motion = MotionLevel.Off),
            localeTag = "en",
            stillFrame = true,
        ) {
            KitStandaloneRedaction(content)
        }
    }

    /**
     * A reply that names [path] as its only picture, drawn with the gallery viewer (or the sheet without one). The chat
     * opens empty and the reply arrives after the screen has settled, as history does when a real chat opens. No turn
     * footer: these tests are about the picture, and the footer's known late padding is recorded for the sibling test.
     */
    private fun KitUiTest.show(path: String, read: Outcome<ByteArray>, gallery: Boolean = true): PhoneWorld {
        val world = PhoneWorld(read)
        val reply = block("u1", "a1", "p", 0, "![Image]($path)")
        world.transcript.value = stateOf()
        val p = ChatPresenter(world, RecordingNavigator(), Immediate)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
        setContent {
            val state by states.collectAsState()
            Root { ChatScreen(state, p, composer, encodePng = if (gallery) encodePng else null) }
        }
        waitForIdle()
        mainClock.advanceTimeBy(READ_TAKES_MS)
        world.transcript.value = stateOf(prompt("u1", "take a screenshot"), reply)
        waitForIdle()
        return world
    }

    /** Taps the picture's card while its read is held, lets the viewer wait well past 3 frames, then lets it answer. */
    private fun KitUiTest.tapPicture(world: PhoneWorld, name: String) {
        onNodeWithText(name, substring = true).performClick()
        waitForIdle()
        mainClock.advanceTimeBy(READ_TAKES_MS)
        world.answer.complete(Unit)
        waitForIdle()
    }

    private fun KitUiTest.assertNoConnectionWords() {
        onAllNodesWithText("Check the connection", substring = true).assertCountEquals(0)
    }

    @Test
    fun `B-CHAT-059 the outside picture's card is titled by its file name, never the whole path`() =
        kitUiTest {
            show(SHOT, Outcome.Failed(Failure.Media(MediaProblem.FileMissing)))
            onNodeWithText(SHOT_NAME).assertExists()
            onAllNodesWithText("/tmp/shots/", substring = true).assertCountEquals(0)
        }

    @Test
    fun `B-CHAT-059 opening a missing outside picture says the file is gone, not to check the connection`() =
        kitUiTest {
            val world = show(SHOT, Outcome.Failed(Failure.Media(MediaProblem.FileMissing)))
            tapPicture(world, SHOT_NAME)
            onNodeWithText("That file isn't there any more.").assertExists()
            assertNoConnectionWords()
        }

    @Test
    fun `B-CHAT-059 opening a missing outside picture in the sheet says the file is gone`() =
        kitUiTest {
            val world = show(SHOT, Outcome.Failed(Failure.Media(MediaProblem.FileMissing)), gallery = false)
            tapPicture(world, SHOT_NAME)
            onNodeWithText("That file isn't there any more.").assertExists()
            assertNoConnectionWords()
        }

    @Test
    fun `B-CHAT-059 opening an outside picture the app may not read says so, not to check the connection`() =
        kitUiTest {
            val world = show(SHOT, Outcome.Failed(Failure.Media(MediaProblem.FileDenied)))
            tapPicture(world, SHOT_NAME)
            onNodeWithText("This app isn't allowed to read that file.").assertExists()
            assertNoConnectionWords()
        }

    @Test
    fun `B-CHAT-059 a picture inside the project that the connection lost still says to check the connection`() =
        kitUiTest {
            val world = show("/root/projects/out/plot.png", Outcome.Failed(Failure.Network(NetworkWhy.Offline)))
            tapPicture(world, "plot.png")
            onNodeWithText("Check the connection", substring = true).assertExists()
        }

    private companion object {
        val SHOT_NAME = "0123456789abcdef".repeat(4) + ".png"
        val SHOT = "/tmp/shots/$SHOT_NAME"

        /** Well past the recorder's 3-frame blink window (FlickerLimits.BLINK_FRAMES). */
        const val READ_TAKES_MS = 200L
    }
}
