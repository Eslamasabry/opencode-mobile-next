@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package io.github.eslamasabry.oc.ui.kit.content

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.content.viewer.KIT_VIEWER_LINES_TAG
import io.github.eslamasabry.oc.ui.kit.content.viewer.KIT_VIEWER_LINE_TAG
import io.github.eslamasabry.oc.ui.kit.content.viewer.KitViewerCodeBody
import io.github.eslamasabry.oc.ui.kit.content.viewer.KitViewerTextBody
import kotlin.test.Test

/**
 * SEL-01 (Crashlytics 470dff39, 3.0.0 to 3.0.8) in the viewer: the Code and Text bodies are one SelectionContainer
 * around a LazyColumn of lines. A selection anchored at the very start of a line it then left (dragged upward) holds no
 * character of that line, so Compose let the line leave the list on a scroll and the next drag of the selection threw
 * NoSuchElementException. On a desktop the selection is dragged with the mouse (no handles), through the same
 * SelectionManager drag.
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

    /**
     * Presses at the start of [third] and drags up onto [first], so the selection's anchor sits at offset 0 of line 3
     * and line 3 holds no chosen character (Compose does not keep such a line). With the button still down the list
     * scrolls far away, then the drag goes on. Before SEL-01 that drag looked the gone line up and threw.
     */
    private fun ComposeUiTest.dragAcrossAScroll(first: SemanticsNodeInteraction, third: SemanticsNodeInteraction) {
        val list = onNodeWithTag(KIT_VIEWER_LINES_TAG)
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

    @Test
    fun `SEL-01-001 dragging a selection after its first line scrolled away does not crash the code body`() =
        runComposeUiTest {
            setContent { Sized { KitViewerCodeBody(code) } }
            dragAcrossAScroll(
                onNodeWithText(lines[0], useUnmergedTree = true),
                onNodeWithText(lines[2], useUnmergedTree = true),
            )
            onNodeWithTag("${KIT_VIEWER_LINE_TAG}41").assertExists()
        }

    @Test
    fun `SEL-01-003 the text body keeps a dragged selection alive when its first line scrolls away`() =
        runComposeUiTest {
            setContent { Sized { KitViewerTextBody(code) } }
            dragAcrossAScroll(onNodeWithText(lines[0]), onNodeWithText(lines[2]))
            onNodeWithText(lines[40]).assertExists()
        }
}
