package io.github.eslamasabry.oc.feature.chat

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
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

    private fun KitUiTest.panel(f: ActivityFixture, scale: Float = 1f) {
        setContent { E20Scene(scale) { ActivityPanel(f.title, rowsOf(f), NOW) } }
        waitForIdle()
    }

    @Test
    fun `B-CHAT-ACT-007 the panel shows Activity, the title, the heading, the words and the event count`() =
        kitUiTest(412, 1600) {
            val f = ActivityFixtures.sample
            panel(f)
            // A helper that finished well merges back without a row of its own; a failed one keeps its row.
            val events = rowsOf(f).count { it is ActivityRow.Event && (it.verb != ActivityVerb.Finished || it.failed) }
            for (words in listOf("Activity", f.title, "Ship the pricing page for the…", "Failed, exit 1")) {
                onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode()
            }
            onNodeWithText("$events events", useUnmergedTree = true).fetchSemanticsNode()
            for (words in listOf("ran", "Failed", "checkout", "Agent")) seen(words)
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
            for (words in listOf("2 events", "Use a background subagent to add…", "calc.py")) {
                onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode()
            }
            val handOff = onNodeWithText("Add multiply function to calc.py", substring = true, useUnmergedTree = true)
            val words = handOff.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
            assertTrue("handed work to a helper" in words, "one sentence names the hand-off and its task: $words")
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
    }
}
