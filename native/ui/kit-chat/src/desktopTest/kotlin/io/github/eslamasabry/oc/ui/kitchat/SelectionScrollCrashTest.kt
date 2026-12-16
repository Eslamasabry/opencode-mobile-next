@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package io.github.eslamasabry.oc.ui.kitchat

import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.kitchat.code.KitCodeFill
import io.github.eslamasabry.oc.ui.kitchat.diff.DiffModel
import io.github.eslamasabry.oc.ui.kitchat.diff.KitDiffView
import java.io.File
import javax.imageio.ImageIO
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
 * A selected line the list lets go of (the crash's case; the tests reach it by turning Compose's selection pinning off)
 * leaves the selection pointing at a line that is gone, and the next handle drag looked it up (getSelectionLayout,
 * LongIntMap.get) and threw NoSuchElementException. The crash tests use touch only, as a phone does.
 */
class SelectionScrollCrashTest {
    private val lines = (1..60).map { n -> if (n == 1) "fun one() {" else "val v$n = $n" }
    private val code = lines.joinToString("\n")

    /** One of the SelectionContainer's two handle popups, found by its semantics key (the key itself is internal). */
    private val selectionHandle = SemanticsMatcher("a selection handle") { node ->
        node.config.any { (key, _) -> key.name == "SelectionHandleInfo" }
    }

    /**
     * The start handle sits first (higher, then further left), the end handle last. Once line 1 has left the list only
     * the end handle shows.
     */
    private fun ComposeUiTest.handle(end: Boolean): SemanticsNodeInteraction {
        val nodes = onAllNodes(selectionHandle).fetchSemanticsNodes()
        check(nodes.size == 2 || (end && nodes.size == 1)) { "the selection handles show (found ${nodes.size})" }
        val sorted = nodes.sortedWith(compareBy({ it.boundsInWindow.top }, { it.boundsInWindow.left }))
        val wanted = if (end) sorted.last().id else sorted.first().id
        return onNode(selectionHandle and SemanticsMatcher("node $wanted") { it.id == wanted })
    }

    /**
     * Drags a handle so the selection point lands on [target] (window pixels). A handle drags from its own middle
     * across, lifted to the middle of [line]; the touch slop is added so the whole move reaches the observer.
     */
    private fun ComposeUiTest.dragHandle(end: Boolean, line: Rect, target: Offset) {
        val node = handle(end)
        val box = node.fetchSemanticsNode().boundsInWindow
        val from = Offset(box.center.x, line.center.y)
        val move = target - from
        node.performTouchInput {
            val length = move.getDistance()
            val slop = if (length > 0f) move / length * viewConfiguration.touchSlop else Offset.Zero
            swipe(center, center + move + slop, durationMillis = 400)
        }
        waitForIdle()
    }

    private fun SemanticsNodeInteraction.window(): Rect = fetchSemanticsNode().boundsInWindow

    /** Pictures for the review (the render pull copies `build/renders`): the lines, without the handle popups. */
    private fun render(list: SemanticsNodeInteraction, name: String) {
        val out = File("build/renders/sel-01").also(File::mkdirs)
        ImageIO.write(list.captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    /**
     * Touch only, as on a phone (a desktop mouse snaps a selection onto lines Compose keeps): long-press a word on
     * [first], drag the end handle onto [third], then scroll [topIndex] to the top so line 1 leaves the list, and drag
     * the end handle again if a handle still shows. Before SEL-01 that drag looked line 1 up (getSelectionLayout,
     * LongIntMap.get) and threw NoSuchElementException.
     */
    private fun ComposeUiTest.dragHandleAcrossAScroll(
        first: SemanticsNodeInteraction,
        third: SemanticsNodeInteraction,
        shot: String,
        topIndex: Int = 2,
    ) {
        val list = onNode(hasScrollToIndexAction())
        first.performTouchInput { longClick() }
        waitForIdle()
        check(onAllNodes(selectionHandle).fetchSemanticsNodes().size == 2) { "a long press shows both handles" }
        val one = first.window()
        val three = third.window()
        dragHandle(end = true, line = one, target = Offset(three.right - 2f, three.center.y))
        render(list, "$shot-1-selected")
        list.performScrollToIndex(topIndex)
        waitForIdle()
        render(list, "$shot-2-scrolled")
        if (onAllNodes(selectionHandle).fetchSemanticsNodes().isEmpty()) return
        val shown = third.window()
        val below = Offset(shown.right - 2f, shown.center.y + shown.height * 2)
        dragHandle(end = true, line = shown, target = below)
    }

    /**
     * Compose's selection auto-scroll (on by default) pins every selected line in the list; the 3.0.8 crash
     * (470dff39) is a selected line the list let go, so the crash tests turn the pinning off and put it back after.
     */
    @OptIn(ExperimentalFoundationApi::class)
    private fun withoutSelectionPinning(test: () -> Unit) {
        val was = ComposeFoundationFlags.isSelectionAutoScrollEnabled
        ComposeFoundationFlags.isSelectionAutoScrollEnabled = false
        try {
            test()
        } finally {
            ComposeFoundationFlags.isSelectionAutoScrollEnabled = was
        }
    }

    @Composable
    private fun Sized(content: @Composable () -> Unit) {
        ChatTestTheme { Box(Modifier.size(300.dp, 140.dp)) { content() } }
    }

    @Test
    fun `SEL-01-001 dragging a selection after its first line scrolled away does not crash the code fill`() =
        withoutSelectionPinning {
            runComposeUiTest {
                setContent { Sized { KitCodeFill(code) } }
                dragHandleAcrossAScroll(
                    onNodeWithText(lines[0], useUnmergedTree = true),
                    onNodeWithText(lines[2], useUnmergedTree = true),
                    shot = "kit-code-fill",
                )
                onNodeWithTag("kit-code-line-3").assertExists()
            }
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
    fun `SEL-01-003 the diff view survives a handle drag after its first line scrolls away`() =
        withoutSelectionPinning {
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
                dragHandleAcrossAScroll(
                    onNodeWithText(lines[0], useUnmergedTree = true),
                    onNodeWithText(lines[2], useUnmergedTree = true),
                    shot = "kit-diff-view",
                )
                onNode(hasScrollToIndexAction()).assertExists()
            }
        }
}
