@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package io.github.eslamasabry.oc.ui.kitchat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.kitchat.code.KitCodeFill
import io.github.eslamasabry.oc.ui.kitchat.diff.DiffModel
import io.github.eslamasabry.oc.ui.kitchat.diff.KitDiffView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Records what a selection copies: a headless test JVM's system clipboard reads back nothing. */
private class RecordingClipboard : Clipboard {
    var copied: String? = null

    @Suppress("OVERRIDE_DEPRECATION")
    override val nativeClipboard: NativeClipboard
        get() = error("unused")

    override suspend fun getClipEntry(): ClipEntry? = null

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val transferable = clipEntry?.nativeClipEntry as? java.awt.datatransfer.Transferable
        copied = transferable?.getTransferData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String
    }
}

/**
 * SEL-01 (Crashlytics 470dff39, 3.0.0 to 3.0.8): a code view is one SelectionContainer around a LazyColumn of lines.
 * Compose keeps a line in the list only while it holds chosen characters, so a selection anchored at the very start of
 * a line it then left (dragged upward) lets that line go when the list scrolls; the next drag of the selection looked
 * the gone line up (LongIntMap.get) and threw NoSuchElementException. On a desktop the selection is dragged with the
 * mouse (there are no handles), through the same SelectionManager drag and getSelectionLayout.
 */
class SelectionScrollCrashTest {
    private val lines = (1..60).map { n -> if (n == 1) "fun one() {" else "val v$n = $n" }
    private val code = lines.joinToString("\n")

    /**
     * Presses at the start of [third] and drags up onto [first], so the selection's anchor sits at offset 0 of line 3
     * and line 3 holds no chosen character (Compose does not keep such a line). With the button still down the list
     * scrolls far away, then the drag goes on. Before SEL-01 that drag looked the gone line up and threw.
     */
    private fun ComposeUiTest.dragAcrossAScroll(first: SemanticsNodeInteraction, third: SemanticsNodeInteraction) {
        val list = onNode(hasScrollToIndexAction())
        val area = list.getBoundsInRoot()
        val one = first.getBoundsInRoot()
        val three = third.getBoundsInRoot()
        val (anchor, onFirst, middle) = with(density) {
            Triple(
                Offset((three.left + 1.dp).toPx(), ((three.top + three.bottom) / 2).toPx()),
                Offset((one.right - 2.dp).toPx(), ((one.top + one.bottom) / 2).toPx()),
                Offset(((area.left + area.right) / 2).toPx(), ((area.top + area.bottom) / 2).toPx()),
            )
        }
        onRoot().performMouseInput {
            moveTo(anchor)
            press()
            moveTo(onFirst)
        }
        list.performScrollToIndex(40)
        onRoot().performMouseInput {
            moveTo(middle)
            moveTo(middle + Offset(0f, 12f))
            release()
        }
        waitForIdle()
    }

    @Composable
    private fun Sized(content: @Composable () -> Unit) {
        ChatTestTheme { Box(Modifier.size(300.dp, 140.dp)) { content() } }
    }

    @Test
    fun `SEL-01-001 dragging a selection after its first line scrolled away does not crash the code fill`() =
        runComposeUiTest {
            setContent { Sized { KitCodeFill(code) } }
            dragAcrossAScroll(
                onNodeWithText(lines[0], useUnmergedTree = true),
                onNodeWithText(lines[2], useUnmergedTree = true),
            )
            onNodeWithTag("kit-code-line-41").assertExists()
        }

    @Test
    fun `SEL-01-002 selecting across several visible lines and copying returns their text`() =
        runComposeUiTest {
            val clipboard = RecordingClipboard()
            setContent { CompositionLocalProvider(LocalClipboard provides clipboard) { Sized { KitCodeFill(code) } } }
            val area = onNode(hasScrollToIndexAction()).getBoundsInRoot()
            val two = onNodeWithText(lines[1], useUnmergedTree = true).getBoundsInRoot()
            val four = onNodeWithTag("kit-code-line-4").getBoundsInRoot()
            val (from, to) = with(density) {
                Offset((two.left + 1.dp).toPx(), ((two.top + two.bottom) / 2).toPx()) to
                    Offset((area.right - 4.dp).toPx(), ((four.top + four.bottom) / 2).toPx())
            }
            onRoot().performMouseInput {
                moveTo(from)
                press()
                moveTo(to)
                release()
            }
            onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
            waitForIdle()
            val copied = assertNotNull(clipboard.copied, "Ctrl+C copies the chosen lines")
            // Lines are separate texts; whatever joins them, the copy is lines 2 to 4 whole, without line numbers.
            assertEquals(lines[1] + lines[2] + lines[3], copied.replace("\n", ""), copied)
        }

    @Test
    fun `SEL-01-003 the diff view keeps a dragged selection alive when its first line scrolls away`() =
        runComposeUiTest {
            val file = DiffModel.fromBeforeAfter("a.kt", null, code)
            setContent {
                ChatTestTheme {
                    Box(Modifier.size(320.dp, 260.dp)) {
                        KitDiffView(
                            file,
                            maxLines = 400,
                            hunkLabel = { _, _, _, _ -> "hunk" },
                            gapLabel = { "$it hidden" },
                        )
                    }
                }
            }
            dragAcrossAScroll(
                onNodeWithText(lines[0], useUnmergedTree = true),
                onNodeWithText(lines[2], useUnmergedTree = true),
            )
            onNode(hasScrollToIndexAction()).assertExists()
        }
}
