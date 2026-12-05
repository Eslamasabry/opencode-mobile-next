package io.github.eslamasabry.oc.ui.kitchat.markdown

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import io.github.eslamasabry.oc.ui.kit.modal.KitModalOpen
import io.github.eslamasabry.oc.ui.kitchat.ChatTestTheme
import io.github.eslamasabry.oc.ui.kitchat.transcript.KitMessageActions
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class KitMarkdownTest {
    private val actions = KitMarkdownActions(onLink = {})

    private val sample =
        """
        ## Plan

        Run **the tests** with `./gradlew test` and read [the guide](https://example.com).

        3. third
        4. fourth
          - nested

        > a quote

        | file | lines |
        | --- | ---: |
        | Main.kt | 40 |

        ---

        ```kotlin
        val a = 1
        ```
        """.trimIndent()

    @Test
    fun `every block kind draws its words`() =
        runComposeUiTest {
            setContent { ChatTestTheme { KitMarkdown(TestStreamingMarkdown.parse(sample), actions) } }
            onNodeWithText("Plan").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            onNodeWithText("Run the tests with", substring = true).assertExists()
            onNodeWithText("3.").assertExists() // an ordered list starts at its first item's number
            onNodeWithText("4.").assertExists()
            onNodeWithText("nested").assertExists()
            onNodeWithText("a quote").assertExists()
            onNodeWithText("Main.kt").assertExists()
            onNodeWithText("40").assertExists()
            onNodeWithText("val a = 1").assertExists()
        }

    @Test
    fun `B-CHAT-060 a streaming reply shows a caret after its last words, never after code or once settled`() =
        runComposeUiTest {
            var blocks: ImmutableList<KitMdBlock> by mutableStateOf(TestStreamingMarkdown.parse("Hello there"))
            var live by mutableStateOf(true)
            setContent { ChatTestTheme { KitMarkdown(blocks, actions, live = live) } }
            assertEquals(1, onAllNodesWithTag(STREAM_CARET_TAG).fetchSemanticsNodes().size)
            blocks = TestStreamingMarkdown.parse("Hello there\n\n```bash\nls")
            waitForIdle()
            assertEquals(0, onAllNodesWithTag(STREAM_CARET_TAG).fetchSemanticsNodes().size, "a reply ending in code")
            blocks = TestStreamingMarkdown.parse("Hello there")
            live = false
            waitForIdle()
            assertEquals(0, onAllNodesWithTag(STREAM_CARET_TAG).fetchSemanticsNodes().size, "a settled reply")
        }

    @Test
    fun `a done checklist item is muted, not struck through`() {
        val item = TestStreamingMarkdown.parse("- [x] done thing").single() as KitMdBlock.ListItem
        assertEquals(true, item.checked)
        assertEquals("done thing", item.inlines.text)
    }

    @Test
    fun `B-CHAT-101 tapping an agent choice hands its words to the message box`() =
        runComposeUiTest {
            val picked = mutableListOf<String>()
            val blocks = KitMdSource.blocks("r", "```choices\n- Ship it\n- Wait\n```", false)
            setContent {
                ChatTestTheme {
                    KitMarkdown(blocks, KitMarkdownActions(onLink = {}, onChoice = { picked += it }))
                }
            }
            onNodeWithText("Wait").performClick()
            assertEquals(listOf("Wait"), picked)
            onNodeWithTag("agent-choices-block").assertExists()
        }

    @Test
    fun `B-CHAT-101 a checklist says done or to do in words and a command block names where to run it`() =
        runComposeUiTest {
            val blocks =
                (KitMdSource.blocks("a", "```checklist\n[x] built\n[ ] shipped\n```", false) +
                        KitMdSource.blocks("b", "```command\nls -la\n```", false))
                    .toImmutableList()
            setContent {
                ChatTestTheme {
                    KitMarkdown(blocks, KitMarkdownActions(onLink = {}, runOnComputerLabel = "Run on your computer"))
                }
            }
            onNodeWithTag("agent-check-done").assertExists()
            onNodeWithTag("agent-check-open").assertExists()
            onNodeWithText("Run on your computer").assertExists()
            onNodeWithText("ls -la").assertExists()
        }

    @Test
    fun `B-CHAT-163-10 holding a word in one chunk isolates selection and extension to that chunk`() =
        runComposeUiTest {
            val chunk1 = "First chunk holds alpha words."
            val chunk2 = "Second chunk holds beta words."
            val quoted = mutableListOf<String>()
            val b1 = KitMdSource.blocks("c1", chunk1, false).single()
            val b2 = KitMdSource.blocks("c2", chunk2, false).single()
            setContent {
                ChatTestTheme {
                    CompositionLocalProvider(
                        LocalKitSelectionCopy provides KitSelectionAction("Copy") {},
                        LocalKitSelectionQuote provides KitSelectionAction("Quote") { quoted += it },
                        LocalKitSelectionHost provides KitSelectionHost(),
                    ) {
                        Column {
                            KitMessageActions("Message actions", onOpen = {}, words = chunk1) {
                                KitMarkdownBlock(b1, actions)
                            }
                            KitMessageActions("Message actions", onOpen = {}, words = chunk2) {
                                KitMarkdownBlock(b2, actions)
                            }
                        }
                    }
                }
            }
            val node1 = onNodeWithText(chunk1, useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            node1.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val alphaAt = layouts.first().getBoundingBox(chunk1.indexOf("alpha") + 1).center
            node1.performTouchInput { longClick(alphaAt) }
            waitForIdle()
            onNode(SemanticsMatcher.keyIsDefined(KitSelectionEndHandle)).performTouchInput {
                swipe(
                    start = center,
                    end = center + androidx.compose.ui.geometry.Offset(260f, 140f),
                    durationMillis = 200L,
                )
            }
            waitForIdle()
            val region1 =
                onNode(
                    SemanticsMatcher.keyIsDefined(KitSelectionRegion) and hasAnyDescendant(hasText(chunk1)),
                    useUnmergedTree = true,
                ).fetchSemanticsNode()
            val range = region1.config.getOrNull(SemanticsProperties.TextSelectionRange)
            assertTrue(range != null && range.max > chunk1.indexOf("alpha") + "alpha".length, "end handle extended")
            onNodeWithText("Quote").performClick()
            waitForIdle()
            assertEquals(1, quoted.size)
            assertTrue(quoted.single().startsWith("alpha"), "extended from held word: ${quoted.single()}")
            assertFalse("Second" in quoted.single(), "selection never spills into next chunk: ${quoted.single()}")
        }

    @Test
    fun `B-CHAT-163-11 empty inline selection keeps Quote available for the whole chunk`() =
        runComposeUiTest {
            val chunk = "Whole reply chunk stays quotable."
            val quoted = mutableListOf<String>()
            val block = KitMdSource.blocks("c1", chunk, false).single()
            setContent {
                ChatTestTheme {
                    CompositionLocalProvider(
                        LocalKitSelectionCopy provides KitSelectionAction("Copy") {},
                        LocalKitSelectionQuote provides KitSelectionAction("Quote") { quoted += it },
                    ) {
                        KitMessageActions("Message actions", onOpen = {}, words = chunk) {
                            KitMarkdownBlock(block, actions)
                        }
                    }
                }
            }
            runOnIdle { assertFalse(KitModalOpen.isOpen, "no modal report before the hold") }
            onNodeWithText(chunk, useUnmergedTree = true).performTouchInput { longClick() }
            waitForIdle()
            runOnIdle { assertTrue(KitModalOpen.isOpen, "the selection toolbar reports while visible") }
            onNode(SemanticsMatcher.keyIsDefined(KitSelectionRegion), useUnmergedTree = true)
                .performTextInputSelection(TextRange(0, 0))
            waitForIdle()
            onNodeWithText("Quote").assertExists("Quote remains visible when selection is empty")
            runOnIdle { assertTrue(KitModalOpen.isOpen, "the toolbar of a collapsed selection still reports") }
            onNodeWithText("Quote").performClick()
            waitForIdle()
            runOnIdle { assertFalse(KitModalOpen.isOpen, "the report clears once Quote closes the toolbar") }
            assertEquals(listOf(chunk), quoted, "empty selection quotes the whole chunk")
        }
}
