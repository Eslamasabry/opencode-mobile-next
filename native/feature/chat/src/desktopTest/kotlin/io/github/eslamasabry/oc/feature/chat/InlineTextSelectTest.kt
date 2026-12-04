package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import io.github.eslamasabry.oc.ui.kitchat.transcript.PROMPT_BUBBLE_TAG
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.text.TextLayoutResult
import java.io.File
import javax.imageio.ImageIO
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import io.github.eslamasabry.oc.feature.chat.composer.BasicComposer
import io.github.eslamasabry.oc.feature.chat.composer.ComposerChrome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerHost
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerActions
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerUi
import io.github.eslamasabry.oc.feature.chat.presentation.ChatOutside
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPhase
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.presentation.ChatUi
import io.github.eslamasabry.oc.feature.chat.presentation.LinkCheck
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
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import io.github.eslamasabry.oc.ui.kitchat.markdown.KitSelectionRegion
import kotlinx.collections.immutable.toPersistentList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Issue 163 (no catalog row yet: B-CHAT-163-01 to -05): a long-press on a message's words selects them where they
 * stand, instead of opening the message menu; a tap and the reply's More still open the menu; a link still opens
 * through the link check; each chunk of a long reply is its own selection region.
 */
@OptIn(ExperimentalTestApi::class)
class InlineTextSelectTest {
    private class Outside : ChatOutside {
        val calls = mutableListOf<String>()

        override fun mask(text: String): String = text.also { calls += "mask $text" }

        override fun copy(text: String): Boolean = true.also { calls += "copy $text" }

        override fun share(text: String): Boolean = true.also { calls += "share $text" }

        override fun checkLink(url: String): LinkCheck = LinkCheck.Ask("example.com").also { calls += "check $url" }

        override fun openLink(url: String): Boolean = true.also { calls += "open $url" }
    }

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
                        targetKey = "select",
                        models = ComposerModels(usesDefault = true),
                        filesAvailable = true,
                    ),
                    composerActions,
                    chrome,
                    modifier,
                )
            }
        }

    /**
     * The real chat page over [rows] (oldest first), on a 360 dp phone, already holding them on its first frame; the
     * presenter answers what a person does ([ChatPresenter.current] reads its menu and its link check).
     */
    private fun KitUiTest.show(vararg rows: TranscriptRow, outside: Outside = Outside()): ChatPresenter {
        val world = FakeChatWorld()
        world.transcript.value = stateOf(*rows)
        val p = ChatPresenter(world, RecordingNavigator(), Immediate, outside = outside)
        val state =
            ChatUi.loading(Ref).copy(
                title = "Inline selection",
                phase = ChatPhase.Live,
                rows = rows.toList().asReversed().toPersistentList(),
            )
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(DENSITY)) {
                KitTheme(
                    appearance =
                        KitAppearance(mode = AppearanceMode.Dark, style = Style.Solid, motion = MotionLevel.Off),
                    platform = DesktopKitPlatform(),
                    localeTag = "en",
                    stillFrame = true,
                ) {
                    CompositionLocalProvider(LocalKitRedactor provides Redactor()) {
                        Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                            ChatScreen(state, p, composer, facts = completedReplyFacts)
                        }
                    }
                }
            }
        }
        waitForIdle()
        return p
    }

    private fun settled(): Array<TranscriptRow> =
        arrayOf(prompt("u1", PROMPT), block("u1", "a1", "p", 0, REPLY), footer("u1"))

    /** The selection regions that hold [words]. */
    private fun KitUiTest.regionsHolding(words: String): List<SemanticsNode> =
        onAllNodes(
            SemanticsMatcher.keyIsDefined(KitSelectionRegion) and hasAnyDescendant(hasText(words, substring = true)),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()

    /** The message rows whose tap opens the message menu. */
    private val opensMenu =
        SemanticsMatcher("its tap opens the message menu") {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == "Message actions"
        }

    /** The page as a person sees it now, for the render pull (`build/renders`, copied back after the run). */
    private fun KitUiTest.picture(name: String) {
        waitForIdle()
        val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
        ImageIO.write(image, "png", File(out, "$name.png"))
    }

    @Test
    fun `B-CHAT-163-01 a long-press on a reply's words selects them and opens no menu`() =
        kitUiTest(WIDTH, HEIGHT) {
            val p = show(*settled())
            picture("01-before-hold")
            onNodeWithText(REPLY, useUnmergedTree = true).performTouchInput { longClick() }
            waitForIdle()
            picture("01-after-hold-selects")
            assertEquals(null, p.current().menu, "a hold on the words is for selecting them, not the menu")
            onAllNodesWithText("Copy message text").assertCountEquals(0)
        }

    @Test
    fun `B-CHAT-163-02 a tap on a link in selectable words reaches the link check and selects nothing`() =
        kitUiTest(WIDTH, HEIGHT) {
            val outside = Outside()
            val p = show(prompt("u1", PROMPT), block("u1", "a1", "p", 0, LINKED), footer("u1"), outside = outside)
            assertEquals(1, regionsHolding(LINKED_SHOWN).size, "the link's words sit in the reply's selection region")
            val words = onNodeWithText(LINKED_SHOWN, useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            words.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val link = layouts.first().getBoundingBox(LINKED_SHOWN.indexOf("the docs") + 2)
            words.performTouchInput { click(link.center) }
            waitForIdle()
            picture("02-after-link-tap")
            assertTrue("check $LINK" in outside.calls, "the link goes through the link check: ${outside.calls}")
            assertEquals(null, p.current().menu, "a link tap opens no menu")
            onAllNodesWithText("Copy").assertCountEquals(0)
        }

    @Test
    fun `B-CHAT-163-03 a settled reply and its prompt each have a selection region`() =
        kitUiTest(WIDTH, HEIGHT) {
            show(*settled())
            assertEquals(1, regionsHolding(REPLY).size, "the reply's words can be selected where they stand")
            assertEquals(1, regionsHolding(PROMPT).size, "the prompt's words can be selected where they stand")
        }

    @Test
    fun `B-CHAT-163-04 a tap and More still open the menu, and a hold is no longer the menu's`() =
        kitUiTest(WIDTH, HEIGHT) {
            val p = show(*settled())
            val rows = onAllNodes(opensMenu, useUnmergedTree = true).fetchSemanticsNodes()
            assertTrue(rows.isNotEmpty(), "a tap on a message still opens its menu")
            assertTrue(
                rows.none { it.config.getOrNull(SemanticsActions.OnLongClick) != null },
                "a hold on a message's words belongs to the selection, not to the menu",
            )
            onNodeWithText(PROMPT, useUnmergedTree = true).performClick()
            waitForIdle()
            assertNotNull(p.current().menu, "a tap on the prompt opens the menu")
            p.closeMessageMenu()
            waitForIdle()
            onNodeWithContentDescription("More for this reply").performClick()
            waitForIdle()
            assertNotNull(p.current().menu, "the reply's More opens the menu")
        }

    @Test
    fun `B-CHAT-163-05 each chunk of a long reply keeps its own selection region`() =
        kitUiTest(WIDTH, HEIGHT) {
            val chunks =
                arrayOf(
                    block("u1", "a1", "p", 0, CHUNKS[0]).copy(continues = true),
                    block("u1", "a1", "p", 100, CHUNKS[1]).copy(continued = true, continues = true),
                    block("u1", "a1", "p", 200, CHUNKS[2]).copy(continued = true),
                )
            show(prompt("u1", PROMPT), *chunks, footer("u1"))
            for (chunk in CHUNKS) {
                val regions = regionsHolding(chunk)
                assertEquals(1, regions.size, "\"$chunk\" has one selection region")
                val others = CHUNKS.filter { it != chunk }
                assertTrue(
                    regions.none { region -> others.any { other -> region.holds(other) } },
                    "no selection region runs from \"$chunk\" into another chunk",
                )
            }
        }

    /**
     * Holds the reply's words, picks [word] in the selectable words the hold gave, and opens their menu on it (the
     * secondary click a desktop uses where a phone shows its toolbar).
     */
    private fun KitUiTest.holdAndChoose(word: String) {
        onNodeWithText(REPLY, useUnmergedTree = true).performTouchInput { longClick() }
        waitForIdle()
        val held = onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetSelection) and hasText(REPLY))
        val start = REPLY.indexOf(word)
        held.performTextInputSelection(TextRange(start, start + word.length))
        waitForIdle()
        val layouts = mutableListOf<TextLayoutResult>()
        held.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val at = layouts.first().getBoundingBox(start + 1).center
        held.performMouseInput { rightClick(at) }
        waitForIdle()
    }

    /**
     * Runs [block] with Compose's text menu built from its parts (the one a phone shows, where Copy and Quote are added
     * items); a desktop window otherwise shows its older menu, which knows only its own items.
     */
    @OptIn(ExperimentalFoundationApi::class)
    private fun withPartsMenu(block: () -> Unit) {
        val was = ComposeFoundationFlags.isNewContextMenuEnabled
        ComposeFoundationFlags.isNewContextMenuEnabled = true
        try {
            block()
        } finally {
            ComposeFoundationFlags.isNewContextMenuEnabled = was
        }
    }

    @Test
    fun `B-CHAT-163-06 Copy on held words sends the chosen words through the chat's masked copy`() =
        withPartsMenu { copyChosen() }

    private fun copyChosen() =
        kitUiTest(WIDTH, HEIGHT) {
            val outside = Outside()
            // No footer: its Copy button and the menu's Copy would be one word shown twice to the recorder.
            show(prompt("u1", PROMPT), block("u1", "a1", "p", 0, REPLY), outside = outside)
            holdAndChoose("docs")
            picture("06-held-words-menu")
            onNodeWithText("Copy").performClick()
            waitForIdle()
            val copied = outside.calls.filter { it.startsWith("mask ") || it.startsWith("copy ") }
            assertEquals(listOf("mask docs", "copy docs"), copied, "only the chosen words, masked first")
        }

    @Test
    fun `B-CHAT-163-07 Quote on held words puts the chosen words in the message box's quote`() =
        withPartsMenu { quoteChosen() }

    private fun quoteChosen() =
        kitUiTest(WIDTH, HEIGHT) {
            val p = show(*settled())
            holdAndChoose("docs")
            onNodeWithText("Quote").performClick()
            waitForIdle()
            assertEquals("docs", p.current().quote?.text, "the quote holds the chosen words")
        }

    /** Where [word] is drawn inside the text node showing [text] (the node's own px), from its own layout. */
    private fun KitUiTest.wordIn(text: String, word: String): androidx.compose.ui.geometry.Offset {
        val node = onNodeWithText(text, useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.first().getBoundingBox(text.indexOf(word) + 1).center
    }

    @Test
    fun `B-CHAT-163-08 a finger held on a word of a prompt selects it in its bubble with Copy and Quote`() =
        kitUiTest(WIDTH, HEIGHT) {
            val p = show(*settled())
            val bubble = onNodeWithTag(PROMPT_BUBBLE_TAG, useUnmergedTree = true).getBoundsInRoot()
            val at = wordIn(PROMPT, "docs")
            onNodeWithText(PROMPT, useUnmergedTree = true).performTouchInput { longClick(at) }
            waitForIdle()
            picture("08-prompt-held-toolbar")
            onNodeWithTag(PROMPT_BUBBLE_TAG, useUnmergedTree = true).assertExists("the bubble stays while held")
            assertEquals(bubble, onNodeWithTag(PROMPT_BUBBLE_TAG, useUnmergedTree = true).getBoundsInRoot())
            onNodeWithText("Copy").assertExists("Copy shows as the finger lifts")
            onNodeWithText("Quote").performClick()
            waitForIdle()
            assertEquals("docs", p.current().quote?.text, "Quote holds the held word")
        }

    @Test
    fun `B-CHAT-163-09 a finger held on a word of a wrapped reply selects it in place, and Copy masks it`() =
        kitUiTest(WIDTH, HEIGHT) {
            val outside = Outside()
            show(prompt("u1", PROMPT), block("u1", "a1", "p", 0, WRAPPED), footer("u1"), outside = outside)
            val words = onNodeWithText(WRAPPED, useUnmergedTree = true).getBoundsInRoot()
            val at = wordIn(WRAPPED, "release")
            onNodeWithText(WRAPPED, useUnmergedTree = true).performTouchInput { longClick(at) }
            waitForIdle()
            picture("09-reply-held-toolbar")
            assertEquals(words, onNodeWithText(WRAPPED, useUnmergedTree = true).getBoundsInRoot(), "words stay put")
            onNodeWithText("Quote").assertExists("Quote shows as the finger lifts")
            onNodeWithText("Copy").performClick()
            waitForIdle()
            val copied = outside.calls.filter { it.startsWith("mask ") || it.startsWith("copy ") }
            assertEquals(listOf("mask release", "copy release"), copied, "the held word, masked first")
        }

    private fun SemanticsNode.holds(words: String): Boolean =
        children.any { child ->
            child.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)
                ?.any { words in it.text } == true || child.holds(words)
        }

    private val out: File = File("build/renders/inline-text-select").also(File::mkdirs)

    private companion object {
        const val WIDTH = 945 // 360 dp
        const val HEIGHT = 2100 // 800 dp
        const val DENSITY = 2.625f
        const val PROMPT = "Show me the docs"
        const val REPLY = "The guide lives in the docs folder."
        const val LINK = "https://example.com/docs"
        const val LINKED = "Read **the guide** at [the docs]($LINK)."
        const val LINKED_SHOWN = "Read the guide at the docs."
        const val WRAPPED =
            "The guide lives in the docs folder, next to the notes on setup, and the release steps sit right under " +
                "it in the order you run them."
        val CHUNKS = listOf("First chunk of a long answer", "Second chunk keeps going", "Third chunk ends it")
    }
}
