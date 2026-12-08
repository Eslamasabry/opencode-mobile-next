package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import io.github.eslamasabry.oc.feature.chat.header.presentation.ChatHeaderUi
import io.github.eslamasabry.oc.feature.chat.header.ui.ChatHeaderSlot
import io.github.eslamasabry.oc.feature.chat.presentation.ChatStatusKind
import io.github.eslamasabry.oc.feature.chat.presentation.ChatStatusUi
import io.github.eslamasabry.oc.feature.chat.presentation.ChatUi
import io.github.eslamasabry.oc.feature.chat.rb.o42.ChatScene
import io.github.eslamasabry.oc.feature.chat.ui.ChatScreen
import io.github.eslamasabry.oc.feature.chat.ui.ConnectionDetailsSheet
import io.github.eslamasabry.oc.feature.chat.world.ChatServerWait
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Owner, 2026-12-05 (phone 13:45-15:25): a This phone conversation last handled by Gemini showed "Claude Code isn't
 * answering" with "Restart Claude Code", and after that Restart "Connecting to the saved server. The conversation opens
 * when it is ready." The chat names the agent that handles it (or the phone's agents when that is not known yet), and
 * the saved-server sentence belongs only to a saved computer's pending connection. The real chat page at 360 dp, text
 * 1.0 and 1.3, read by its visible words.
 */
@OptIn(ExperimentalTestApi::class)
class SavedServerBannerTest {
    /**
     * The scene's chat with [status] and its header naming [agent] (null: not known yet), at text 1.0 and 1.3. With a
     * [picture] name, the page is saved before [check] runs, so a red run keeps the picture of what was wrong.
     */
    private fun page(
        status: ChatStatusUi?,
        agent: String?,
        picture: String? = null,
        check: KitUiTest.(scale: Float) -> Unit,
    ) {
        for (scale in listOf(1f, 1.3f))
            kitUiTest(360, 800) {
                val scene = ChatScene()
                setContent { E20Scene(scale = scale) { Page(scene, scene.live().copy(status = status), agent) } }
                waitForIdle()
                if (picture != null) savePicture("$picture-360-text-$scale")
                check(scale)
            }
    }

    /** The page as the test left it, for a person to look at (build/renders, pulled after the check run). */
    private fun ComposeUiTest.savePicture(name: String) {
        val file = File("build/renders/$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    private fun KitUiTest.shows(words: String): Boolean =
        onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Composable
    private fun Page(scene: ChatScene, state: ChatUi, agent: String?) {
        val header = ChatHeaderUi(title = state.title, projectName = "shopfront")
        ChatScreen(
            state,
            scene.actions,
            scene.host,
            header =
                ChatHeaderSlot(
                    if (agent == null) header.copy(agentKnown = false) else header.copy(agentName = agent),
                    scene.headerActions,
                ),
            facts = scene.facts(),
        )
    }

    @Test
    fun `B-CHAT-440 a This phone chat last handled by Gemini names Gemini when not answering, never Claude Code`() =
        page(DROPPED, GEMINI, picture = "gemini-not-answering") {
            assertTrue(shows("Gemini CLI on this phone isn't answering"), "the line names Gemini at $it")
            assertTrue(!shows("Claude Code"), "no Claude Code for a Gemini conversation at $it")
        }

    @Test
    fun `B-CHAT-441 the restart on a helper chat names the phone's agents, never Claude Code`() {
        page(ChatStatusUi("offline", ChatStatusKind.Offline, canRestartAgent = true), "Gemini CLI") {
            assertTrue(shows("Restart the phone’s agents"), "the action names what it restarts at $it")
            assertTrue(!shows("Claude Code"), "no Claude Code at $it")
        }
        page(ChatStatusUi("offline", ChatStatusKind.Offline, canRestartAgent = true, agentFailed = true), null) {
            assertTrue(shows("The agents on this phone didn't start"), "a failed start says so at $it")
            assertTrue(!shows("Claude Code"), "no Claude Code when the agent is not known at $it")
        }
        page(ChatStatusUi("offline", ChatStatusKind.Offline, retryInSeconds = 5, canRestartAgent = true), null) {
            assertTrue(shows("The agents on this phone did not answer."), "unknown agent: the phone's agents at $it")
            assertTrue(!shows("Claude Code"), "no Claude Code when the agent is not known yet at $it")
        }
    }

    @Test
    fun `B-CHAT-442 an unnamed wait on This phone shows the local words, never the saved-server sentence`() {
        val helper =
            ChatStatusUi(
                "connecting",
                ChatStatusKind.Connecting,
                canRestartAgent = true,
                serverWait = ChatServerWait.Connecting,
            )
        page(helper, null, picture = "this-phone-unnamed-wait") {
            assertTrue(shows("Opening the conversation…"), "the helper chat opens at $it")
            assertTrue(!shows(SAVED_SERVER), "no saved-server sentence on This phone at $it")
        }
        page(helper.copy(canRestartAgent = false, canRestart = true), null) {
            assertTrue(shows("Opening the conversation…"), "This phone's OpenCode chat opens at $it")
            assertTrue(!shows(SAVED_SERVER), "no saved-server sentence for This phone's OpenCode at $it")
        }
        page(helper.copy(serverWait = ChatServerWait.StartingAgent), null) {
            assertTrue(shows("Starting the agents on this phone…"), "an unnamed agent start is local at $it")
            assertTrue(!shows(SAVED_SERVER), "no saved-server sentence while the phone's agents start at $it")
        }
    }

    @Test
    fun `B-CHAT-443 a saved computer's pending connection says the saved-server sentence and a ready chat none`() {
        val remote = ChatStatusUi("connecting", ChatStatusKind.Connecting, serverWait = ChatServerWait.Connecting)
        page(remote, null, picture = "saved-computer-wait") {
            assertTrue(shows(SAVED_SERVER), "the saved computer's wait is said at $it")
        }
        page(null, "Gemini CLI") {
            assertTrue(!shows(SAVED_SERVER), "the ready chat has no saved-server sentence at $it")
            assertTrue(shows("The flakiness comes from"), "the prior reply stays visible at $it")
        }
    }

    /**
     * The chat's connection details sheet for the dropped line, opened as Details opens it (closed, then shown). The
     * sheet alone: through the line's ⋯ its menu item and the sheet's action carry the same words while one leaves
     * and the other arrives, which the frame recorder reads as a flicker of the test's path, not of the sheet.
     */
    @Test
    fun `B-CHAT-444 the connection details of a Gemini chat offer the phone's agents restart, never Claude Code`() {
        for (scale in listOf(1f, 1.3f))
            kitUiTest(360, 800) {
                val scene = ChatScene()
                var shown by mutableStateOf(false)
                setContent {
                    E20Scene(scale = scale) {
                        KitSheetHost(Modifier.fillMaxSize()) {
                            ConnectionDetailsSheet(shown, DROPPED, scene.actions, onDismiss = { shown = false })
                        }
                    }
                }
                waitForIdle()
                shown = true
                waitForIdle()
                // "00-" sorts first, so the render pull's cap keeps both scales.
                savePicture("00-after-gemini-connection-details-360-text-$scale")
                onNode(hasText(RESTART_AGENTS) and hasAnyAncestor(hasTestTag("kit-sheet")), useUnmergedTree = true)
                    .assertExists("the details sheet names the phone's agents at $scale")
                assertTrue(!shows("Claude Code"), "no Claude Code in the details of a Gemini conversation at $scale")
            }
    }

    private companion object {
        val DROPPED = ChatStatusUi("offline", ChatStatusKind.Offline, retryInSeconds = 5, canRestartAgent = true)
        const val RESTART_AGENTS = "Restart the phone’s agents"
        const val GEMINI = "Gemini CLI"
        const val SAVED_SERVER = "Connecting to the saved server. The conversation opens when it is ready."
    }
}
