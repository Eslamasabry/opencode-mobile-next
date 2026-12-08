package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.transcript.state.NoticeKind
import io.github.eslamasabry.oc.engine.transcript.state.NoticeRow
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import io.github.eslamasabry.oc.feature.chat.composer.BasicComposer
import io.github.eslamasabry.oc.feature.chat.composer.ComposerChrome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerHost
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerActions
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerUi
import io.github.eslamasabry.oc.feature.chat.presentation.ChatActions
import io.github.eslamasabry.oc.feature.chat.presentation.ChatConfirm
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPhase
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.presentation.ChatUi
import io.github.eslamasabry.oc.feature.chat.presentation.LiveNoticeUi
import io.github.eslamasabry.oc.feature.chat.presentation.LiveTurnUi
import io.github.eslamasabry.oc.feature.chat.presentation.TurnFactsUi
import io.github.eslamasabry.oc.feature.chat.ui.ChatScreen
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlinx.collections.immutable.toPersistentList

/**
 * B-CHAT-179: "Shorten conversation" asks first, in words that say what happens and what stays. The confirm, the
 * running line and the done line are captured at 360 dp, text 1.0 and 1.3, for the render pull (`build/renders`).
 */
@OptIn(ExperimentalTestApi::class)
class CompactConfirmWordsTest {
    private val composerActions =
        object : BasicComposerActions {
            override fun draftChanged(text: String) = Unit

            override suspend fun send(text: String) = true

            override suspend fun selectModel(choice: ComposerModel?, variant: String) = true
        }

    private val composer =
        object : ComposerHost {
            @Composable
            override fun Composer(target: ComposerTarget, chrome: ComposerChrome, modifier: Modifier) {
                BasicComposer(
                    BasicComposerUi(
                        available = true,
                        sending = false,
                        steers = true,
                        targetKey = "shorten",
                        models = ComposerModels(usesDefault = true),
                        filesAvailable = true,
                    ),
                    composerActions,
                    chrome,
                    modifier,
                )
            }
        }

    /** The English Solid theme with motion off, on a 360 dp phone whose text is [scale]. */
    @Composable
    private fun Scene(scale: Float, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
            KitTheme(
                appearance = KitAppearance(mode = AppearanceMode.Dark, style = Style.Solid, motion = MotionLevel.Off),
                platform = DesktopKitPlatform(),
                localeTag = "en",
                stillFrame = true,
            ) {
                CompositionLocalProvider(LocalKitRedactor provides Redactor()) {
                    Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) { content() }
                }
            }
        }
    }

    private fun KitUiTest.show(scale: Float, state: ChatUi, facts: TurnFactsUi = TurnFactsUi.Empty) {
        val actions: ChatActions = ChatPresenter(FakeChatWorld(), RecordingNavigator(), Immediate)
        setContent { Scene(scale) { KitSheetHost { ChatScreen(state, actions, composer, facts = facts) } } }
        waitForIdle()
    }

    private fun live(rows: List<TranscriptRow>): ChatUi =
        ChatUi.loading(Ref).copy(
            title = "Fix the build",
            phase = ChatPhase.Live,
            rows = rows.asReversed().toPersistentList(),
        )

    private val finished: List<TranscriptRow> = turn(1, ask = ASK, answer = ANSWER)

    /** The page as a person sees it now, for the render pull (`build/renders`, copied back after the run). */
    private fun KitUiTest.shoot(name: String) {
        val out = File("build/renders").also(File::mkdirs)
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    private fun KitUiTest.confirm(scale: Float, picture: String) {
        show(scale, live(finished).copy(confirm = ChatConfirm.Compact))
        onNodeWithText(BODY, useUnmergedTree = true).assertIsDisplayed()
        shoot(picture)
    }

    private fun KitUiTest.running(scale: Float, picture: String) {
        show(
            scale,
            live(finished).copy(live = LiveTurnUi(stopping = false)),
            TurnFactsUi(live = LiveNoticeUi.Compacting),
        )
        shoot(picture)
        onNodeWithText(RUNNING, substring = true, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun KitUiTest.done(scale: Float, picture: String) {
        val rows = finished + prompt("u2", "Keep going") + NoticeRow("notice:cmp-1", "u2", NoticeKind.Compaction)
        show(scale, live(rows))
        shoot(picture)
        onNodeWithText(DONE, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(ASK, useUnmergedTree = true).assertExists("earlier messages stay")
    }

    @Test
    fun `B-CHAT-179 the confirm says what shortening does and what stays at text 1_0`() =
        kitUiTest(WIDTH, HEIGHT) { confirm(1.0f, "chat-shorten-confirm-360dp-1.0") }

    @Test
    fun `B-CHAT-179 the confirm says what shortening does and what stays at text 1_3`() =
        kitUiTest(WIDTH, HEIGHT) { confirm(1.3f, "chat-shorten-confirm-360dp-1.3") }

    @Test
    fun `B-CHAT-179 a running shortening says Shortening conversation at text 1_0`() =
        kitUiTest(WIDTH, HEIGHT) { running(1.0f, "chat-shorten-running-360dp-1.0") }

    @Test
    fun `B-CHAT-179 a running shortening says Shortening conversation at text 1_3`() =
        kitUiTest(WIDTH, HEIGHT) { running(1.3f, "chat-shorten-running-360dp-1.3") }

    @Test
    fun `B-CHAT-179 a finished shortening leaves one line and the earlier messages at text 1_0`() =
        kitUiTest(WIDTH, HEIGHT) { done(1.0f, "chat-shorten-done-360dp-1.0") }

    @Test
    fun `B-CHAT-179 a finished shortening leaves one line and the earlier messages at text 1_3`() =
        kitUiTest(WIDTH, HEIGHT) { done(1.3f, "chat-shorten-done-360dp-1.3") }

    private companion object {
        const val WIDTH = 360 // dp, at density 1
        const val HEIGHT = 800
        const val ASK = "Fix the failing build"
        const val ANSWER = "The build passes again."
        const val BODY =
            "Shortens this conversation's history into a summary so the agent can keep going; " +
                "your messages stay visible."
        const val RUNNING = "Shortening conversation"
        const val DONE = "Earlier messages were summarized to save space"
    }
}
