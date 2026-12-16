@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package io.github.eslamasabry.oc.ui.kit.content

import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.content.viewer.KIT_VIEWER_LINES_TAG
import io.github.eslamasabry.oc.ui.kit.content.viewer.KIT_VIEWER_LINE_TAG
import io.github.eslamasabry.oc.ui.kit.content.viewer.KitViewerCodeBody
import io.github.eslamasabry.oc.ui.kit.content.viewer.KitViewerTextBody
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * SEL-01 (Crashlytics 470dff39, 3.0.0 to 3.0.8) in the viewer: the Code and Text bodies are one SelectionContainer
 * around a LazyColumn of lines. A selected line the list lets go of (the crash's case; the tests reach it by turning
 * Compose's selection pinning off) leaves the selection pointing at a line that is gone, and the next handle drag threw
 * NoSuchElementException. The tests use touch only, as a phone does.
 */
class SelectionScrollCrashTest {
    private val lines = (1..60).map { n -> if (n == 1) "fun one() {" else "val v$n = $n" }
    private val code = lines.joinToString("\n")

    @Composable
    private fun Sized(content: @Composable () -> Unit) {
        KitTheme(KitAppearance(motion = MotionLevel.Off), ContentFakePlatform(), "en", stillFrame = true) {
            Box(Modifier.size(300.dp, 140.dp)) { content() }
        }
    }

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
        val list = onNodeWithTag(KIT_VIEWER_LINES_TAG)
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

    @Test
    fun `SEL-01-001 dragging a selection after its first line scrolled away does not crash the code body`() =
        withoutSelectionPinning {
            runComposeUiTest {
                setContent { Sized { KitViewerCodeBody(code) } }
                dragHandleAcrossAScroll(
                    onNodeWithText(lines[0], useUnmergedTree = true),
                    onNodeWithText(lines[2], useUnmergedTree = true),
                    shot = "viewer-code-body",
                )
                onNodeWithTag("${KIT_VIEWER_LINE_TAG}3").assertExists()
            }
        }

    @Test
    fun `SEL-01-003 the text body survives a handle drag after its first line scrolls away`() =
        withoutSelectionPinning {
            runComposeUiTest {
                setContent { Sized { KitViewerTextBody(code) } }
                dragHandleAcrossAScroll(onNodeWithText(lines[0]), onNodeWithText(lines[2]), shot = "viewer-text-body")
                onNodeWithText(lines[2]).assertExists()
            }
        }
}
