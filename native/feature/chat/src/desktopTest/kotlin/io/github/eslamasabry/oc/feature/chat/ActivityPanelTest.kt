package io.github.eslamasabry.oc.feature.chat

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import io.github.eslamasabry.oc.feature.chat.activity.ActivityRow
import io.github.eslamasabry.oc.feature.chat.activity.ActivityVerb
import io.github.eslamasabry.oc.feature.chat.activity.activityRows
import io.github.eslamasabry.oc.feature.chat.activity.ui.ActivityPanel
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Activity panel arranges the kit's timeline from the chat's own rows (B-CHAT-ACT-007/008). */
@OptIn(ExperimentalTestApi::class)
class ActivityPanelTest {
    private fun rowsOf(f: ActivityFixture): List<ActivityRow> =
        activityRows(f.turns, f.childMessages, f.finishedChildren)

    private fun KitUiTest.panel(f: ActivityFixture, scale: Float = 1f, locale: String = "en") {
        setContent { E20Scene(scale, locale) { ActivityPanel(f.title, rowsOf(f), NOW) } }
        waitForIdle()
    }

    @Test
    fun `B-CHAT-ACT-007 at 360 dp no chip ends a line inside a word, text 1_0 and 1_3, English and Arabic`() {
        // File names that fit a line keep to one line: a chip gets the row's whole width before it wraps.
        val fitting = listOf("PricingPage.kt", "PlanCatalog.kt", "PricingCopy.kt", "pricing.spec.ts")
        // Commands break only at a space or after a slash, or inside one word longer than a whole line.
        val commands = listOf("feature:checkout:test", "npm test -- pricing")
        for (locale in listOf("en", "ar")) for (scale in listOf(1f, 1.3f)) kitUiTest(360, 4000) {
            panel(ActivityFixtures.sample, scale, locale)
            for (name in fitting) {
                val lines = layoutOf(name).lineCount
                assertEquals(1, lines, "$locale ${scale}x: '$name' is squeezed onto $lines lines")
            }
            for (command in commands) {
                val split = splitWords(layoutOf(command))
                assertTrue(split.isEmpty(), "$locale ${scale}x: '$command' breaks inside a word: $split")
            }
        }
    }

    private fun KitUiTest.layoutOf(words: String): TextLayoutResult {
        val node = onNodeWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single()
    }

    @Test
    fun `B-CHAT-ACT-007 the panel shows Activity, the title, the heading, the words and the event count`() =
        kitUiTest(412, 1600) {
            val f = ActivityFixtures.sample
            panel(f)
            // A helper that finished well merges back without a row of its own; a failed one keeps its row.
            val events = rowsOf(f).count { it is ActivityRow.Event && (it.verb != ActivityVerb.Finished || it.failed) }
            val heading = "Ship the pricing page for the new plans"
            for (words in listOf("Activity", f.title, heading, "Failed, exit 1")) {
                onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode()
            }
            onNodeWithText("$events events", useUnmergedTree = true).fetchSemanticsNode()
            for (words in listOf("ran", "Failed", "checkout", "Agent")) seen(words)
            // A failed command keeps its one code chip, then the failure chip (lead 12-08).
            onNodeWithText("npm test -- pricing", useUnmergedTree = true).fetchSemanticsNode()
            // The chip carries invisible break marks around "./" and before ':', so match the plain part.
            onNodeWithText("feature:checkout:test", substring = true, useUnmergedTree = true).fetchSemanticsNode()
        }

    @Test
    fun `B-CHAT-ACT-007 nothing but the folded note is cut at 360 dp and text 1_3`() =
        kitUiTest(360, 4000) {
            panel(ActivityFixtures.sample, scale = 1.3f)
            val texts =
                onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .filter { it.config.getOrNull(SemanticsProperties.TestTag) != "kit-activity-note" }
            val cut =
                texts.mapNotNull { n ->
                    val layouts = mutableListOf<TextLayoutResult>()
                    n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                    // Cut = a line ends in "…" or lines are hidden (a sub-pixel width overflow cuts nothing).
                    layouts.firstOrNull()
                        ?.takeIf { l -> l.didOverflowHeight || (0 until l.lineCount).any(l::isLineEllipsized) }
                        ?.layoutInput?.text?.text
                }
            assertTrue(texts.size > 10, "the panel's words were found: ${texts.size}")
            assertTrue(cut.isEmpty(), "cut words: $cut")
        }

    private fun KitUiTest.seen(words: String) =
        assertTrue(
            onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
            "\"$words\" is shown",
        )

    @Test
    fun `B-CHAT-ACT-007 the recorded conversation reads its helper and its file`() =
        kitUiTest(412, 900) {
            panel(ActivityFixtures.recorded)
            for (words in listOf("2 events", "Use a background subagent to add a function multiply", "calc.py")) {
                onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode()
            }
            val handOff = onNodeWithText("Add multiply function to calc.py", substring = true, useUnmergedTree = true)
            val words = handOff.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
            // 'Agent handed “Add multiply function to calc.py” to general' (lead 12-08), direction marks aside.
            val plain = words.filter { it.code != FSI && it.code != PDI }
            val expected = "Agent handed “Add multiply function to calc.py” to general"
            assertEquals(expected, plain, "the hand-off names its task and its helper")
        }

    @Test
    fun `B-CHAT-ACT-007 at 360 dp and text 1_3 time and chip stay inside the panel`() =
        kitUiTest(360, 2400) {
            panel(ActivityFixtures.sample, scale = 1.3f)
            for (tag in listOf("kit-activity-time", "kit-activity-chip")) {
                val nodes = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
                assertTrue(nodes.isNotEmpty(), "$tag drawn")
                for (n in nodes) {
                    val b = n.boundsInRoot
                    assertTrue(b.left >= 0f && b.right <= 360f && b.width > 0f, "$tag inside 360 dp: $b")
                }
            }
        }

    @Test
    fun `B-CHAT-ACT-008 the helper's note folds to two lines`() =
        kitUiTest(360, 2400) {
            panel(ActivityFixtures.sample)
            val node = onNodeWithTag("kit-activity-note", useUnmergedTree = true).fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            assertEquals(2, layouts.single().lineCount)
        }

    private companion object {
        /** Minutes after the recording, so every time reads the same on any machine's clock. */
        const val NOW = 1_789_004_000_000L

        /** The isolate marks around a name or a task inside a sentence. */
        const val FSI = 0x2068
        const val PDI = 0x2069

        /** Each line end that falls inside a word (not at a space, not after a slash), shown as "before|after". */
        fun splitWords(layout: TextLayoutResult): List<String> {
            val text = layout.layoutInput.text.text
            fun breakable(c: Char) = c.isWhitespace() || c == ZERO_WIDTH_SPACE
            return (0 until layout.lineCount - 1).mapNotNull { i ->
                val end = layout.getLineEnd(i)
                val pair = "${text.getOrNull(end - 1) ?: ' '}${text.getOrNull(end) ?: ' '}"
                val soft = pair.any(::breakable) || pair[0] == '/'
                // A line that is one word on its own holds a word longer than a whole line: it may break.
                val oneWord = text.substring(layout.getLineStart(i), end).none { breakable(it) || it == '/' }
                if (soft || oneWord) null else text.substring(0, end) + "|" + text.substring(end)
            }
        }

        /** The chip's invisible break opportunity after a space before ':' and the like. */
        val ZERO_WIDTH_SPACE = Char(0x200B)
    }
}
