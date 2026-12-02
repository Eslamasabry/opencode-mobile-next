package io.github.eslamasabry.oc.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import io.github.eslamasabry.oc.engine.transcript.state.BlockRow
import io.github.eslamasabry.oc.engine.transcript.state.Origin
import io.github.eslamasabry.oc.engine.transcript.state.RowKind
import io.github.eslamasabry.oc.feature.chat.composer.ComposerChrome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerHost
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.presentation.ChatOutside
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.presentation.LinkCheck
import io.github.eslamasabry.oc.feature.chat.ui.ChatScreen
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.Allow
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.platform.KitPlatform
import io.github.eslamasabry.oc.ui.kitchat.code.KitStandaloneRedaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** P12-CHAT-FEEL screen tests, by the words a person sees (plan 09 §6.6, §9.1–9.2, R17). */
@OptIn(ExperimentalTestApi::class)
class ChatFeelScreenTest {
    private val platform =
        object : KitPlatform by DesktopKitPlatform() {
            override val isDebug: Boolean = true
        }

    private val composer =
        object : ComposerHost {
            @Composable
            override fun Composer(target: ComposerTarget, chrome: ComposerChrome, modifier: Modifier) {
                val insert = chrome.pendingInsert()
                KitText(insert?.text ?: "Composer slot", modifier)
            }
        }

    private class Outside : ChatOutside {
        val calls = mutableListOf<String>()

        override fun mask(text: String): String = text

        override fun copy(text: String): Boolean = true.also { calls += "copy $text" }

        override fun share(text: String): Boolean = true.also { calls += "share $text" }

        override fun checkLink(url: String): LinkCheck = LinkCheck.Ask("example.com").also { calls += "check $url" }

        override fun openLink(url: String): Boolean = true.also { calls += "open $url" }
    }

    @Composable
    private fun Root(content: @Composable () -> Unit) {
        KitTheme(
            platform = platform,
            appearance = KitAppearance(motion = MotionLevel.Off),
            localeTag = "en",
            stillFrame = true,
        ) {
            KitStandaloneRedaction(content)
        }
    }

    private fun code(start: Int, text: String) =
        BlockRow("b:a1/p:$start", "u1", RowKind.Code, "p", start, text, false, false, Origin.Loaded)

    private fun setUp(world: FakeChatWorld, outside: Outside): ChatPresenter {
        world.transcript.value =
            stateOf(
                prompt("u1", "Show me the docs"),
                block("u1", "a1", "p", 0, "Read **the guide** at [the docs](https://example.com/docs)."),
                code(60, "```kotlin\nval answer = 42\n```"),
                footer("u1"),
            )
        return ChatPresenter(world, RecordingNavigator(), Immediate, outside = outside)
    }

    @Test
    fun `B-CHAT-064 a reply draws its Markdown, not its marks, and a link asks before it opens`() =
        kitUiTest {
            val outside = Outside()
            val p = setUp(FakeChatWorld(), outside)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            onNodeWithText("Read the guide at the docs.").assertIsDisplayed()
            assertEquals(0, onAllNodesWithText("**", substring = true).fetchSemanticsNodes().size, "no raw marks")
            p.openLink("https://example.com/docs") // the link span's tap lands here (LinkAnnotation listener)
            waitForIdle()
            onNodeWithText("Open link?").assertIsDisplayed()
            onNodeWithText("Open").performClick()
            waitForIdle()
            assertEquals(listOf("check https://example.com/docs", "open https://example.com/docs"), outside.calls)
        }

    @Test
    fun `B-CHAT-056 a code block shows its code without fences and Copy copies the source verbatim`() =
        kitUiTest {
            val outside = Outside()
            val p = setUp(FakeChatWorld(), outside)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            onNodeWithText("val answer = 42", substring = true).assertIsDisplayed()
            assertEquals(0, onAllNodesWithText("```", substring = true).fetchSemanticsNodes().size)
            codeCopy().performClick()
            assertEquals(listOf("copy val answer = 42"), outside.calls)
        }

    @Test
    fun `B-KIT-051 a long-press on a prompt opens its actions, and Edit and resend fills the composer`() =
        kitUiTest {
            val outside = Outside()
            val p = setUp(FakeChatWorld(), outside)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            onNodeWithText("Show me the docs").performTouchInput { longClick() }
            waitForIdle()
            // Flutter app_en.arb:3959 `chatUiCopyMessageText`: the menu's copy reads "Copy message text".
            for (label in listOf("Copy message text", "Share", "Select text", "Edit and resend", "Undo from here")) {
                assertTrue(onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty(), "menu shows $label")
            }
            onNodeWithText("Edit and resend").performClick()
            waitForIdle()
            assertTrue(onAllNodesWithText("Show me the docs").fetchSemanticsNodes().size == 2, "the bubble, and the words in the composer")
        }

    @Test
    fun `09-6_6 Select text shows the whole message in a sheet, closed by Done`() =
        kitUiTest {
            val outside = Outside()
            val p = setUp(FakeChatWorld(), outside)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            p.openMessageMenu("prompt:u1")
            waitForIdle()
            onNodeWithText("Select text").performClick()
            waitForIdle()
            onNodeWithTag("chat-select-text").assertIsDisplayed()
            // The sheet closes with its close glyph; a screen reader says Close, as on every other sheet (W4 P-034).
            onNodeWithContentDescription("Close").performClick()
            waitForIdle()
            assertEquals(null, p.current().select)
        }

    /** Issue 165: one prompt and no reply footer, so the recorder reads the Quote flow alone. */
    private fun promptOnly(): ChatPresenter = screen(prompt("u1", "Show me the docs")).first

    // Family #1 (lead, 12-02): KitScreen pads the transcript for its bottom box one frame after it measures it,
    // so the prompt settles from frame 0 to 1 before any tap. KitScreen.kt is outside this job's fence.
    private val family1 =
        "pre-existing KitScreen frame 0->1 bottom-box padding measurement (Family #1, outside fence)"

    private val pageSettles =
        setOf(Allow.first("#kit-prompt-bubble", family1), Allow.jump("#kit-prompt-bubble", family1))

    // The menu's Quote puts the whole message in the composer as a quote and closes the menu.
    @Test
    fun `B-165-003 Quote in the menu`() =
        kitUiTest(allow = pageSettles) {
            val p = promptOnly()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            onNodeWithText("Show me the docs").performTouchInput { longClick() }
            waitForIdle()
            onNodeWithText("Quote").performClick()
            waitForIdle()
            assertEquals(null, p.current().menu, "the menu closes")
            assertEquals("Show me the docs", p.current().quote?.text)
            assertEquals(null, p.current().insert, "the words in the box are not touched")
            // The menu's tag is on its anchor, which stays; its items are what a person sees go.
            onAllNodesWithText("Edit and resend").assertCountEquals(0)
        }

    private val selectable =
        SemanticsMatcher.keyIsDefined(SemanticsActions.SetSelection) and
            (hasTestTag("chat-select-text") or hasAnyAncestor(hasTestTag("chat-select-text")))

    // Select text shows the person's message in its sheet over the transcript, which still holds it.
    private val sheetShows =
        setOf(Allow.double("Show me the docs", "Select text shows the message in its sheet, on the person's tap"))

    // Quote in Select text quotes only the chosen words and closes the sheet.
    @Test
    fun `B-165-004 only chosen words`() =
        kitUiTest(allow = pageSettles + sheetShows) {
            val p = promptOnly()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            p.openMessageMenu("prompt:u1")
            waitForIdle()
            onNodeWithText("Select text").performClick()
            waitForIdle()
            onNode(selectable).performTextInputSelection(TextRange(8, 16))
            waitForIdle()
            onNodeWithText("Quote").performClick()
            waitForIdle()
            assertEquals(null, p.current().select, "the sheet closes")
            assertEquals("the docs", p.current().quote?.text, "only the chosen words")
            assertEquals(null, p.current().insert, "the words in the box are not touched")
        }

    // Copy sits beside Quote in Select text: it copies only the chosen words, masked, and the sheet stays open.
    @Test
    fun `B-165-011 Copy beside Quote`() =
        kitUiTest(allow = pageSettles) {
            val (p, outside) = screen(prompt("u1", "Show me the docs"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            p.openMessageMenu("prompt:u1")
            waitForIdle()
            onNodeWithText("Select text").performClick()
            waitForIdle()
            onNodeWithText("Quote").assertIsDisplayed()
            onNode(selectable).performTextInputSelection(TextRange(8, 16))
            waitForIdle()
            onNodeWithText("Copy").performClick()
            waitForIdle()
            assertEquals(listOf("copy the docs"), outside.calls)
            assertTrue(p.current().select != null, "Copy keeps the sheet open")
            assertEquals(null, p.current().quote, "Copy quotes nothing")
        }

    // Quote in Select text with nothing chosen quotes the whole message and closes the sheet.
    @Test
    fun `B-165-005 the whole message`() =
        kitUiTest(allow = pageSettles + sheetShows) {
            val p = promptOnly()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            p.openMessageMenu("prompt:u1")
            waitForIdle()
            onNodeWithText("Select text").performClick()
            waitForIdle()
            onNodeWithTag("chat-select-text").assertIsDisplayed()
            onNodeWithText("Quote").performClick()
            waitForIdle()
            assertEquals(null, p.current().select, "the sheet closes")
            assertEquals("Show me the docs", p.current().quote?.text)
        }

    private val bearerTail = "FIX3Copy6BearerSecret" + "3H4I5J6K7L"

    private fun screen(vararg rows: io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow): Pair<ChatPresenter, Outside> {
        val outside = Outside()
        val world = FakeChatWorld()
        world.transcript.value = stateOf(*rows)
        return ChatPresenter(world, RecordingNavigator(), Immediate, outside = outside) to outside
    }

    @Test
    fun `B-SEC-094 B-CHAT-056 a code block's Copy copies what it shows, a key masked`() =
        kitUiTest {
            val (p, outside) = screen(prompt("u1", "go"), code(0, "```sh\ncurl -H 'Authorization: Bearer $bearerTail' x\n```"), footer("u1"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            codeCopy().performClick()
            val copied = outside.calls.single()
            assertTrue(copied.startsWith("copy curl -H 'Authorization:"), copied)
            assertTrue(bearerTail !in copied, "the key never reaches the clipboard: $copied")
        }

    @Test
    fun `09-9_1 a table longer than one chunk stays one table`() =
        kitUiTest {
            fun chunk(start: Int, text: String, continued: Boolean, continues: Boolean) =
                BlockRow("b:a1/p:$start", "u1", RowKind.Prose, "p", start, text, false, false, Origin.Loaded, continued, continues)
            val head = "| Name | Size |\n| --- | --- |\n" + (1..14).joinToString("\n") { "| f$it | $it |" }
            val tail = (15..20).joinToString("\n") { "| f$it | $it |" }
            val (p, _) = screen(prompt("u1", "go"), chunk(0, head, false, true), chunk(400, tail, true, false), footer("u1"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            onNodeWithText("f20").assertExists()
            assertEquals(0, onAllNodesWithText("|", substring = true).fetchSemanticsNodes().size, "no row reads as pipes")
        }

    private fun limited(reason: String, link: io.github.eslamasabry.oc.feature.chat.world.ChatLink): ChatPresenter {
        val world =
            object : FakeChatWorld() {
                override fun stoppedPrompt(turnId: String) =
                    io.github.eslamasabry.oc.feature.chat.world.StoppedPrompt(
                        turnId,
                        "go",
                        model = io.github.eslamasabry.oc.feature.chat.world.ModelKey("openrouter", "qwen3-coder"),
                    )
            }
        world.capabilities.value =
            io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities(promptModelChoice = true)
        world.link.value = link
        world.transcript.value =
            stateOf(
                prompt("u1", "go"),
                block("u1", "a1", "p", 0, "Half an answer"),
                io.github.eslamasabry.oc.engine.transcript.state.FooterRow("footer:u1", "u1", failed = true, reason = reason),
            )
        return ChatPresenter(world, RecordingNavigator(), Immediate, outside = Outside())
    }

    @Test
    fun `B-169-040 a daily limit reads plainly and offers Switch model, a per-minute one does not`() =
        kitUiTest {
            val live = io.github.eslamasabry.oc.feature.chat.world.ChatLink.Live
            val p = limited("Rate limit exceeded: free-models-per-day (429)", live)
            val states = p.states(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            onNodeWithText("Qwen3 Coder is used up for now").assertExists()
            onNodeWithTag("error-action-switch-model").assertIsEnabled()
            assertEquals(0, onAllNodesWithTag("error-action-choose-model").fetchSemanticsNodes().size, "one switch control")
        }

    @Test
    fun `B-169-041 a per-minute limit keeps today's fixes, and offline Switch model is disabled`() =
        kitUiTest {
            val minute = limited("Rate limit exceeded: free-models-per-min (429)", io.github.eslamasabry.oc.feature.chat.world.ChatLink.Live)
            val day = limited("Daily limit reached", io.github.eslamasabry.oc.feature.chat.world.ChatLink.Offline)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val a = minute.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            val b = day.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            var showDay by androidx.compose.runtime.mutableStateOf(false)
            setContent {
                val first by a.collectAsState()
                val second by b.collectAsState()
                Root { if (showDay) ChatScreen(second, day, composer) else ChatScreen(first, minute, composer) }
            }
            assertEquals(0, onAllNodesWithTag("error-action-switch-model").fetchSemanticsNodes().size)
            onNodeWithTag("error-action-choose-model").assertExists()
            showDay = true
            waitForIdle()
            onNodeWithTag("error-action-switch-model").assertIsNotEnabled()
        }

    @Test
    fun `09-6_6 a failed reply still opens its message actions`() =
        kitUiTest {
            val (p, _) =
                screen(
                    prompt("u1", "go"),
                    block("u1", "a1", "p", 0, "Half an answer"),
                    io.github.eslamasabry.oc.engine.transcript.state.FooterRow("footer:u1", "u1", failed = true, reason = "provider exploded"),
                )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            onNodeWithTag("chat-reply-failed").assertExists()
            onNodeWithTag("chat-turn-footer").performClick()
            waitForIdle()
            for (label in listOf("Copy message text", "Share", "Select text")) {
                assertTrue(onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty(), "menu shows $label")
            }
        }

    @Test
    fun `B-SEC-014 B-SEC-133 a failed reply's Details never show a key or an Authorization header`() =
        kitUiTest {
            // Codex chat-bugs 1: an OC2 failed step with credentials in its error text reached Details unmasked.
            val secret = "FIX4Pk6BearerSecret" + "9Z8Y7X6W5V"
            val (p, _) =
                screen(
                    prompt("u1", "go"),
                    io.github.eslamasabry.oc.engine.transcript.state.FooterRow(
                        "footer:u1",
                        "u1",
                        failed = true,
                        reason = "401 from provider: Authorization: Bearer $secret",
                    ),
                )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            onNodeWithText("Details").performClick()
            waitForIdle()
            onNodeWithText("401 from provider", substring = true).assertExists()
            onAllNodesWithText(secret, substring = true).assertCountEquals(0)
        }

    @Test
    fun `B-AGENT-024 a reply that lost its provider connection says so and offers Continue, which sends only Continue`() =
        kitUiTest {
            val world = FakeChatWorld()
            world.draft.value = world.draft.value.copy(text = "my unsent draft")
            world.transcript.value =
                stateOf(
                    prompt("u1", "go"),
                    io.github.eslamasabry.oc.engine.transcript.state.FooterRow(
                        "footer:u1", "u1", failed = true, reason = "API Error: Connection error. (ECONNRESET)",
                    ),
                )
            val p = ChatPresenter(world, RecordingNavigator(), Immediate, outside = Outside())
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            // Flutter app_en.arb:11507 `agentErrorConnectionDropped` (agentFailureWords).
            onNodeWithText("The connection to the model dropped.", substring = true).assertExists()
            onNodeWithText("Continue").performClick()
            waitForIdle()
            assertEquals(listOf("sendAgain Continue"), world.calls.filter { it.startsWith("send") })
            assertEquals("my unsent draft", world.draft.value.text, "the draft stays as it is")
        }

    @Test
    fun `B-AGENT-189 a lapsed Claude Code sign-in says sign in again and opens its sign-in page`() =
        kitUiTest {
            val (p, _) =
                screen(
                    prompt("u1", "go"),
                    io.github.eslamasabry.oc.engine.transcript.state.FooterRow(
                        "footer:u1", "u1", failed = true,
                        reason = "Failed to authenticate: OAuth session expired and could not be refreshed",
                        providerId = "claude",
                    ),
                )
            val opened = mutableListOf<String>()
            val actions =
                object : io.github.eslamasabry.oc.feature.chat.presentation.ChatActions by p {
                    override fun phoneAgentSignIn() = true

                    override fun openAgentSignIn(providerId: String) {
                        opened += providerId
                    }
                }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, actions, composer) }
            }
            onNodeWithText("Claude Code needs you to sign in again").assertExists()
            onNodeWithTag("error-action-sign-in-again").performClick()
            waitForIdle()
            assertEquals(listOf("claude"), opened)
        }

    @Test
    fun `B-AGENT-189 the lapsed sign-in line stays plain when the agent is not on this phone`() =
        kitUiTest {
            val (p, _) =
                screen(
                    prompt("u1", "go"),
                    io.github.eslamasabry.oc.engine.transcript.state.FooterRow(
                        "footer:u1", "u1", failed = true,
                        reason = "Failed to authenticate: OAuth session expired",
                        providerId = "claude",
                    ),
                )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            onAllNodesWithText("sign in again", substring = true).assertCountEquals(0)
            onAllNodesWithTag("error-action-sign-in-again").assertCountEquals(0)
        }

    @Test
    fun `B-AGENT-024 no credit reads as no credit, not busy, and offers no Continue`() =
        kitUiTest {
            val (p, _) =
                screen(
                    prompt("u1", "go"),
                    io.github.eslamasabry.oc.engine.transcript.state.FooterRow(
                        "footer:u1", "u1", failed = true, reason = "Insufficient credits for this request",
                    ),
                )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            // Flutter app_en.arb:11555 `agentErrorOutOfCredit` (agentFailureWords).
            onNodeWithText("out of credit or quota", substring = true).assertExists()
            onAllNodesWithText("busy", substring = true).assertCountEquals(0)
            onAllNodesWithText("Continue").assertCountEquals(0)
        }

    @Test
    fun `B-CHAT-064 a path the server has opens its file from the reply`() =
        kitUiTest {
            val world = FakeChatWorld()
            world.serverFiles += "lib/main.dart"
            world.transcript.value = stateOf(prompt("u1", "where"), block("u1", "a1", "p", 0, "See `lib/main.dart:12` and `lib/gone.dart`."), footer("u1"))
            val nav = RecordingNavigator()
            val p = ChatPresenter(world, nav, Immediate, outside = Outside())
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            waitForIdle()
            assertEquals(setOf("lib/main.dart"), p.current().confirmedPaths, "checked on the server from the drawn reply")
            assertTrue(world.calls.contains("exists lib/gone.dart"))
        }

    @Test
    fun `B-CHAT-059 a server picture inside a sentence reads its words`() =
        kitUiTest {
            val (p, _) = screen(prompt("u1", "show"), block("u1", "a1", "p", 0, "See ![Screenshot](/tmp/result.png) here"), footer("u1"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val states = p.states(scope, Dispatchers.Unconfined, SharingStarted.Eagerly)
            setContent {
                val state by states.collectAsState()
                Root { ChatScreen(state, p, composer) }
            }
            onNodeWithText("Screenshot", substring = true).assertIsDisplayed()
        }

    /** The code block's Copy: an icon button in the block's corner (S8 P-001), apart from the reply footer's Copy. */
    private fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.codeCopy() =
        onNode(
            androidx.compose.ui.test.hasContentDescription("Copy") and
                androidx.compose.ui.test.hasAnyAncestor(
                    androidx.compose.ui.test.hasTestTag(io.github.eslamasabry.oc.ui.kitchat.code.CODE_CORNER_TAG)
                ),
            useUnmergedTree = true,
        )
}
