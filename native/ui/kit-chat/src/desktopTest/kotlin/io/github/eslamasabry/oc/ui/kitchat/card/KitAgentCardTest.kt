package io.github.eslamasabry.oc.ui.kitchat.card

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kitchat.ChatFakePlatform
import io.github.eslamasabry.oc.ui.kitchat.ChatTestTheme
import io.github.eslamasabry.oc.ui.kitchat.form.KitFormOption
import io.github.eslamasabry.oc.ui.kitchat.stream.FreshRun
import io.github.eslamasabry.oc.ui.kitchat.stream.RevealState
import io.github.eslamasabry.oc.ui.kitchat.stream.growOnly
import io.github.eslamasabry.oc.ui.kitchat.stream.kitFreshFade
import io.github.eslamasabry.oc.ui.kitchat.transcript.KitPromptAttachment
import io.github.eslamasabry.oc.ui.kitchat.transcript.KitPromptBubble
import io.github.eslamasabry.oc.ui.kitchat.transcript.PROMPT_BUBBLE_TAG
import kotlinx.collections.immutable.persistentListOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The kit's agent card parts by visible words (plan 09 §13.7). */
@OptIn(ExperimentalTestApi::class)
class KitAgentCardTest {
    @Test
    fun `B-CHAT-004 a multi choice sends the chosen ids in option order and Send says why it waits`() = runComposeUiTest {
        var sent: List<String>? = null
        var selected: Set<String> by androidx.compose.runtime.mutableStateOf(setOf())
        setContent {
            ChatTestTheme {
                KitAgentCard(
                    eyebrow = "Claude Code asks",
                    title = "Which checks?",
                    mode = KitAgentCardMode.Ask,
                    ask = {
                        KitCardChoice(
                            options = persistentListOf(KitFormOption("a", "Lint"), KitFormOption("b", "Tests")),
                            multi = true,
                            selected = selected,
                            onToggle = { selected = if (it in selected) selected - it else selected + it },
                            onSend = { sent = it },
                            sendLabel = "Send",
                            chooseHint = "Choose at least one option to send.",
                        )
                    },
                )
            }
        }
        onNodeWithText("Claude Code asks").assertIsDisplayed()
        onNodeWithText("Tests").performClick()
        onNodeWithText("Lint").performClick()
        onNodeWithTag("kit-agent-card-send").performClick()
        assertEquals(listOf("a", "b"), sent)
    }

    @Test
    fun `B-CHAT-004 a held receipt offers Undo and an Arabic card still reads its words`() = runComposeUiTest {
        var undone = 0
        setContent {
            ChatTestTheme(localeTag = "ar") {
                KitAgentCard(
                    eyebrow = "Claude Code يسأل",
                    title = "اختر قاعدة البيانات",
                    mode = KitAgentCardMode.Receipt,
                    receiptLabel = "SQLite",
                    undoLabel = "تراجع",
                    onUndo = { undone++ },
                )
            }
        }
        onNodeWithText("اختر قاعدة البيانات").assertIsDisplayed()
        onNodeWithText("SQLite").assertIsDisplayed()
        onNodeWithText("تراجع").performClick()
        assertEquals(1, undone)
    }

    @Test
    fun `B-CHAT-037 the list slot shows a waiting card under its row with a way in`() = runComposeUiTest {
        var opened = 0
        setContent { ChatTestTheme { KitCardListSlot("OpenCode asks", "Pick a database", "Open", { opened++ }) } }
        onNodeWithText("Pick a database").assertIsDisplayed()
        onNodeWithText("Open").performClick()
        assertEquals(1, opened)
    }

    // Issue #175: long messages made the chat stutter. A part inside the transcript list that changes height over many
    // frames makes the list measure its rows again on every one of them, and a fade layer as tall as a long block
    // costs a full-size offscreen buffer per frame. The tests below pin the parts that did either.

    @Test
    fun `B-CHAT-004 a card that becomes its receipt takes its new height on the next frame`() = runComposeUiTest {
        mainClock.autoAdvance = false
        var mode by mutableStateOf(KitAgentCardMode.Ask)
        setContent {
            KitTheme(
                appearance = KitAppearance(mode = AppearanceMode.Light, motion = MotionLevel.Full),
                platform = ChatFakePlatform(),
                localeTag = "en",
                stillFrame = true,
            ) {
                Box(Modifier.width(400.dp).testTag("card-slot")) {
                    KitAgentCard(
                        eyebrow = "Claude Code asks",
                        title = "Which database?",
                        mode = mode,
                        body = persistentListOf(KitCardNode.Text("Pick the store the tests run against.")),
                        receiptLabel = "SQLite",
                        ask = { KitCardConfirm("Use SQLite", "Not now", danger = false, onAnswer = {}) },
                    )
                }
            }
        }
        mainClock.advanceTimeBy(1_000)
        val asking = onNodeWithTag("card-slot").getBoundsInRoot().height
        mode = KitAgentCardMode.Receipt
        repeat(2) { mainClock.advanceTimeByFrame() }
        val next = onNodeWithTag("card-slot").getBoundsInRoot().height
        mainClock.advanceTimeBy(1_000)
        val settled = onNodeWithTag("card-slot").getBoundsInRoot().height
        assertTrue(settled < asking - 24.dp, "the receipt is shorter than the ask ($settled vs $asking)")
        assertEquals(settled.value, next.value, 0.5f, "the height glided over frames ($asking → $next → $settled)")
    }

    @Test
    fun `B-CHAT-096 a live block that grows by many lines at once takes its height at once`() = runComposeUiTest {
        mainClock.autoAdvance = false
        var content by mutableStateOf(24.dp)
        setContent {
            Box(Modifier.testTag("grow-slot")) {
                Box(Modifier.clipToBounds().growOnly(enabled = true)) { Box(Modifier.width(200.dp).height(content)) }
            }
        }
        mainClock.advanceTimeBy(1_000)
        fun shown() = onNodeWithTag("grow-slot").getBoundsInRoot().height.value
        // One new line still glides in (owner decision #25: the reply grows smoothly).
        content = 48.dp
        repeat(2) { mainClock.advanceTimeByFrame() }
        assertTrue(shown() < 47f, "a one-line growth glides: ${shown()}")
        mainClock.advanceTimeBy(1_000)
        assertEquals(48f, shown(), 0.5f)
        // A long block landing at once: no spring over hundreds of dp, so no list re-measure per frame.
        content = 648.dp
        repeat(2) { mainClock.advanceTimeByFrame() }
        assertEquals(648f, shown(), 0.5f, "a 600 dp growth glided over frames")
    }

    @Test
    fun `B-CHAT-096 a tall block shows its fresh words without the offscreen fade layer`() {
        val tall = List(40) { "Fresh words landing on line $it of a very tall block." }.joinToString("\n")
        val short = "Fresh words landing on a short block."
        val tallPlain = inkOf(tall, fading = false)
        val tallFading = inkOf(tall, fading = true)
        val shortPlain = inkOf(short, fading = false)
        val shortFading = inkOf(short, fading = true)
        println("FRESH-FADE ink tall $tallPlain/$tallFading short $shortPlain/$shortFading")
        assertTrue(tallPlain > 0 && shortPlain > 0, "the words draw ($tallPlain, $shortPlain)")
        // Over 16 lines and 1,600 characters: no fade layer, the words are drawn as they are.
        assertTrue(tallFading * 10 >= tallPlain * 9, "a tall block faded through a layer: $tallFading of $tallPlain")
        // A short block still fades its fresh words in (owner decision #25).
        assertTrue(shortFading * 4 < shortPlain, "a short block did not fade: $shortFading of $shortPlain")
    }

    /** Dark pixels of [text] in black on white, with every character fresh (just born) when [fading]. */
    private fun inkOf(text: String, fading: Boolean): Int {
        var ink = 0
        runDesktopComposeUiTest(520, 1_200) {
            val state = RevealState(0, null)
            if (fading) state.runs += FreshRun(0, text.length, 0L)
            val holder = LayoutBox()
            setContent {
                Box(Modifier.background(Color.White).testTag("fade-slot")) {
                    BasicText(
                        text,
                        Modifier.width(500.dp).kitFreshFade({ holder.layout }, state),
                        style = TextStyle(color = Color.Black, fontSize = 14.sp),
                        onTextLayout = { holder.layout = it },
                    )
                }
            }
            waitForIdle()
            val img = onNodeWithTag("fade-slot").captureToImage()
            val px = img.toPixelMap()
            for (x in 0 until img.width) for (y in 0 until img.height) {
                val c = px[x, y]
                if (c.alpha > 0.5f && c.red < 0.5f) ink++
            }
        }
        return ink
    }

    private class LayoutBox {
        var layout: TextLayoutResult? = null
    }

    @Test
    fun `B-CHAT-061 a prompt over 24 lines fills its share and a short prompt still hugs its longest line`() =
        runComposeUiTest {
            // Too wide for two on a line of the share (two "internationalization" fit, 306 of 313 dp): each line holds
            // one word, so a short prompt's longest line is far narrower than its share.
            val word = "antiestablishmentarianism"
            setContent {
                ChatTestTheme {
                    Column(Modifier.width(400.dp)) {
                        // A bubble with an attachment always takes the whole share: the width to compare with. It
                        // comes first: the 80-line bubble runs past the window, and a bubble under it has no bounds.
                        KitPromptBubble("See the notes", attachments = listOf(KitPromptAttachment("notes.md")))
                        KitPromptBubble(List(6) { word }.joinToString(" "))
                        KitPromptBubble(List(80) { word }.joinToString(" "))
                    }
                }
            }
            val bubbles = onAllNodesWithTag(PROMPT_BUBBLE_TAG)
            val share = bubbles[0].getBoundsInRoot().width
            val short = bubbles[1].getBoundsInRoot().width
            val long = bubbles[2].getBoundsInRoot().width
            assertEquals(share.value, long.value, 0.5f, "an 80-line prompt fills the share without scanning its lines")
            assertTrue(short < share - 24.dp, "a 6-line prompt hugs its longest line ($short of $share)")
        }
}
