@file:OptIn(ExperimentalTestApi::class)

package io.github.eslamasabry.oc.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.state.KitDetailsFold
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** B-642: the words and the chevron of the fold's Details row stand in from the row's edges, the same at both ends. */
class KitDetailsFoldTest {
    private data class Case(val mode: AppearanceMode, val scale: Float, val locale: String)

    private val cases =
        listOf(AppearanceMode.Dark, AppearanceMode.Light).flatMap { mode ->
            listOf(1f, 1.3f).flatMap { scale -> listOf("en", "ar").map { Case(mode, scale, it) } }
        }

    private fun label(case: Case) = PartAWords.of(case.locale).details

    @Test
    fun `B-KIT-024 the Details words start 12 dp in and the chevron ends 12 dp in`() =
        each { case ->
            val row = onNodeWithTag(TOGGLE).fetchSemanticsNode()
            val words = onNodeWithText(label(case), useUnmergedTree = true).fetchSemanticsNode()
            val start = startGap(words, row, case)
            assertTrue(start >= INSET - SLACK, "$case: the words start $start dp in, at least $INSET dp expected")
            val end = endGap(words, row, case)
            val chevronSide = end - GAP_AND_CHEVRON
            assertTrue(abs(chevronSide - start) <= SLACK, "$case: $start dp at the start, $chevronSide dp at the end")
        }

    @Test
    fun `B-KIT-024 nothing of the Details row is drawn in its 12 dp at either end`() =
        each { case ->
            val map = onNodeWithTag(TOGGLE).captureToImage().toPixelMap()
            val ground = map[map.width / 2, 2]
            val drawn =
                (0 until map.width).filter { x -> (0 until map.height).any { y -> differs(map[x, y], ground) } }
            assertTrue(drawn.isNotEmpty(), "$case: the row draws its words")
            val left = drawn.first() / DENSITY
            val right = (map.width - 1 - drawn.last()) / DENSITY
            assertTrue(left >= INSET - SLACK, "$case: the first drawn column is $left dp in")
            assertTrue(right >= INSET - SLACK, "$case: the last drawn column is $right dp in")
        }

    @Test
    fun `B-KIT-024 the Details row is at least 48 dp tall and its words are whole`() =
        each { case ->
            val row = onNodeWithTag(TOGGLE).fetchSemanticsNode().boundsInRoot
            assertTrue(row.height / DENSITY >= MIN_TARGET - SLACK, "$case: ${row.height / DENSITY} dp tall")
            val results = mutableListOf<TextLayoutResult>()
            onNodeWithText(label(case), useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            assertFalse(results.single().hasVisualOverflow, "$case: the words are cut")
        }

    @Test
    fun `B-KIT-024 the Details words line up with the text they unfold`() =
        each { case ->
            onNodeWithTag(TOGGLE)
                .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand))
                .performClick()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))
            waitForIdle()
            val words = onNodeWithText(label(case), useUnmergedTree = true).fetchSemanticsNode()
            // The body's tag sits inside its 12 dp padding: its bounds are where its text starts.
            val text = onNodeWithTag("kit-details-body").fetchSemanticsNode()
            val gap = startGap(words, text, case)
            assertTrue(abs(gap) <= SLACK, "$case: the words start $gap dp from where the unfolded text starts")
        }

    private fun startGap(inner: SemanticsNode, outer: SemanticsNode, case: Case): Float =
        if (case.locale == "ar") rightGap(inner, outer) else leftGap(inner, outer)

    private fun endGap(inner: SemanticsNode, outer: SemanticsNode, case: Case): Float =
        if (case.locale == "ar") leftGap(inner, outer) else rightGap(inner, outer)

    private fun leftGap(inner: SemanticsNode, outer: SemanticsNode): Float =
        (inner.boundsInRoot.left - outer.boundsInRoot.left) / DENSITY

    private fun rightGap(inner: SemanticsNode, outer: SemanticsNode): Float =
        (outer.boundsInRoot.right - inner.boundsInRoot.right) / DENSITY

    private fun differs(a: Color, b: Color): Boolean =
        abs(a.red - b.red) > TINT || abs(a.green - b.green) > TINT || abs(a.blue - b.blue) > TINT

    private fun each(verify: ComposeUiTest.(Case) -> Unit) = cases.forEach { case -> scene(case, verify) }

    private fun scene(case: Case, verify: ComposeUiTest.(Case) -> Unit) = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(DENSITY, case.scale)) {
                KitTheme(
                    appearance = KitAppearance(mode = case.mode, motion = MotionLevel.Off),
                    platform = FakeKitPlatform(),
                    localeTag = case.locale,
                    stillFrame = true,
                ) {
                    Column(Modifier.width(360.dp).background(LocalKitColors.current.ground).padding(16.dp)) {
                        Box(Modifier.fillMaxWidth()) {
                            KitDetailsFold(label = label(case), copyLabel = "Copy all", text = redacted("HTTP 502"))
                        }
                    }
                }
            }
        }
        waitForIdle()
        verify(case)
    }

    private companion object {
        const val TOGGLE = "kit-details-toggle"
        const val DENSITY = 2f
        const val INSET = 12f
        const val MIN_TARGET = 48f
        const val SLACK = 0.5f
        const val TINT = 0.04f

        /** Between the words' box and the row's inset: the 8 dp gap and the 20 dp chevron. */
        const val GAP_AND_CHEVRON = 28f
    }
}
