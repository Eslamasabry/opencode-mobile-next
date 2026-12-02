package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.feature.chat.composer.BasicComposer
import io.github.eslamasabry.oc.feature.chat.composer.ComposerChrome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerQuote
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerActions
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerUi
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.feature.chat.world.DraftFacts
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.Allow
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Issue 165 (lead decision OQ-12): a quote rides as a dismissible chip in the message box, above the words. Its x
 * clears the quote and nothing else; Send puts the quote, as a clean Markdown quote, above the words that go.
 */
@OptIn(ExperimentalTestApi::class)
class ComposerQuoteChipTest {
    private class Actions(private val sends: Boolean) : BasicComposerActions {
        val drafts = mutableListOf<String>()
        val sent = mutableListOf<String>()

        override fun draftChanged(text: String) {
            drafts += text
        }

        override suspend fun send(text: String): Boolean = sends.also { sent += text }

        override suspend fun selectModel(choice: ComposerModel?, variant: String): Boolean = true
    }

    /** A message box holding [draft] while the chat holds [quote]; [sends] is what a send answers. */
    private class Scene(draft: String, quote: String, sends: Boolean = true) {
        val actions = Actions(sends)
        val cleared = mutableListOf<Long>()
        val later = mutableListOf<String>()
        var held by mutableStateOf<ComposerQuote?>(ComposerQuote(7, quote))
        val chrome =
            ComposerChrome(
                busy = { false },
                requestWaiting = { false },
                onSent = {},
                pendingInsert = { null },
                insertDone = {},
                focusRequest = { null },
                focusDone = {},
                onStop = {},
                stopping = { false },
                sendLater = { later += it },
            ).apply {
                // `this.`: the scene's own [quote] (its words) would shadow the chrome's.
                this.quote = { held }
                this.clearQuote = { id ->
                    cleared += id
                    if (held?.id == id) held = null
                }
            }
        val ui =
            BasicComposerUi(
                available = true,
                sending = false,
                steers = false,
                targetKey = "p/s",
                models = ComposerModels(usesDefault = true),
                filesAvailable = true,
                draft = DraftFacts(text = draft),
            )
    }

    private fun KitUiTest.show(scene: Scene) {
        setContent {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance = KitAppearance(motion = MotionLevel.Off),
                stillFrame = true,
                localeTag = "en",
            ) {
                Box(Modifier.width(380.dp)) { BasicComposer(scene.ui, scene.actions, scene.chrome) }
            }
        }
        waitForIdle()
    }

    // The chip leaving takes its row out of the box, so the words move up into it: the person's own tap (x or Send).
    private val chipGoes =
        setOf(Allow.jump("chat-composer-field", "the quote chip's row leaves the box on the person's tap"))

    private fun KitUiTest.words() =
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("chat-composer-field")), useUnmergedTree = true)

    @Test
    fun `B-165-006 the quote is a chip above the words, and the words stay as typed`() =
        kitUiTest {
            val scene = Scene(draft = "my words", quote = "the docs\nsay so")
            show(scene)
            // The chip's words are the passage's first line (QuoteRules.preview).
            assertTrue(onAllNodesWithText("the docs", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            words().assert(hasText("my words"))
            assertTrue(scene.actions.drafts.none { ">" in it }, "nothing is pasted into the box")
        }

    @Test
    fun `B-165-007 the chip's x clears the quote and leaves the words alone`() =
        kitUiTest(allow = chipGoes) {
            val scene = Scene(draft = "my words", quote = "the docs")
            show(scene)
            onNodeWithContentDescription("Remove quote").performClick()
            waitForIdle()
            assertEquals(listOf(7L), scene.cleared)
            words().assert(hasText("my words"))
            assertTrue(scene.actions.drafts.all { it == "my words" }, "the x never edits the words")
        }

    @Test
    fun `B-165-008 Send puts the quote above the words and the chip goes`() =
        kitUiTest(allow = chipGoes) {
            val scene = Scene(draft = "my words", quote = "the docs\nsay so")
            show(scene)
            onNodeWithTag("chat-send-button").performClick()
            waitForIdle()
            assertEquals(listOf("> the docs\n> say so\n\nmy words"), scene.actions.sent)
            assertEquals(listOf(7L), scene.cleared)
        }

    @Test
    fun `B-165-009 a send that does not go gives back the words and keeps the quote`() =
        kitUiTest {
            val scene = Scene(draft = "my words", quote = "the docs", sends = false)
            show(scene)
            onNodeWithTag("chat-send-button").performClick()
            waitForIdle()
            assertEquals(listOf("> the docs\n\nmy words"), scene.actions.sent)
            words().assert(hasText("my words"))
            assertEquals(emptyList(), scene.cleared, "the quote waits for the next try")
            assertEquals("my words", scene.actions.drafts.last(), "the draft holds the words, never the quote")
        }

    @Test
    fun `B-165-010 Send later takes the quote too, and a command goes alone`() =
        kitUiTest {
            val scene = Scene(draft = "my words", quote = "the docs")
            show(scene)
            onNodeWithTag("chat-send-button").performTouchInput { longClick() }
            waitForIdle()
            assertEquals(listOf("> the docs\n\nmy words"), scene.later)
        }

    @Test
    fun `B-165-010 an app command is sent alone and the quote stays`() =
        kitUiTest {
            val scene = Scene(draft = "/new", quote = "the docs")
            show(scene)
            onNodeWithTag("chat-send-button").performClick()
            waitForIdle()
            assertEquals(listOf("/new"), scene.actions.sent)
            assertEquals(emptyList(), scene.cleared)
        }
}
