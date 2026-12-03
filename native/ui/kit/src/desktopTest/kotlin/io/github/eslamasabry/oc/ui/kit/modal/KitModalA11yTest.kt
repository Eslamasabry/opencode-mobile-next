@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package io.github.eslamasabry.oc.ui.kit.modal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTheme
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * CX-100 (kit modals): a modal's title is a heading a screen reader can jump to, as KitTopBar's and KitAgentCard's
 * are (CX-038), and an input dialog's validation line waits for the person to submit before it shows (CX-075).
 */
class KitModalA11yTest {
    @Composable
    private fun Hosted(content: @Composable () -> Unit) {
        KitTheme(KitAppearance(motion = MotionLevel.Off), FakeKitPlatform(), "en", stillFrame = true) {
            Box(Modifier.size(400.dp, 800.dp)) { KitSheetHost(Modifier.fillMaxSize()) { content() } }
        }
    }

    private fun ComposeUiTest.assertHeading(title: String) {
        waitForIdle()
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        onAllNodes(hasText(title) and heading, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `CX-038 a sheet's title is a heading`() = runComposeUiTest {
        setContent {
            Hosted {
                KitSheet(visible = true, onDismissRequest = {}, title = "Message timeline") { KitText("First message") }
            }
        }
        assertHeading("Message timeline")
    }

    @Test
    fun `CX-038 an alert's title is a heading`() = runComposeUiTest {
        setContent {
            Hosted { KitAlert(visible = true, title = "Server stopped", onDismissRequest = {}, body = "Retry.") }
        }
        assertHeading("Server stopped")
    }

    @Test
    fun `CX-038 an input dialog's title is a heading`() = runComposeUiTest {
        setContent { Hosted { KitInputDialog(true, "Rename chat", "Name", "Save", onResult = {}) } }
        assertHeading("Rename chat")
    }

    @Test
    fun `B-KIT-016 CX-075 the first invalid keystroke shows no error, submit shows it, a fix clears it live`() =
        runComposeUiTest {
            val results = mutableListOf<String?>()
            setContent {
                Hosted {
                    KitInputDialog(
                        true,
                        "Name the branch",
                        "Branch",
                        "Create",
                        validate = { if (it.contains(' ')) "No spaces in a branch name" else null },
                        onResult = { results += it },
                    )
                }
            }
            val error = "No spaces in a branch name"
            onNode(hasSetTextAction()).performTextInput(" ")
            waitForIdle()
            onAllNodesWithText(error, useUnmergedTree = true).assertCountEquals(0)
            onNodeWithText("Create").performClick()
            waitForIdle()
            onAllNodesWithText(error, useUnmergedTree = true).assertCountEquals(1)
            assertTrue(results.isEmpty(), "an invalid value is never answered")
            onNode(hasSetTextAction()).performTextReplacement("main")
            waitForIdle()
            onAllNodesWithText(error, useUnmergedTree = true).assertCountEquals(0)
        }
}
