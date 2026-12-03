package io.github.eslamasabry.oc.ui.kit.content

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.content.viewer.KitViewerDocument
import io.github.eslamasabry.oc.ui.kit.content.viewer.KitViewerFrame
import io.github.eslamasabry.oc.ui.kit.content.viewer.KitViewerKeys
import kotlin.test.Test

/** CX-039: the file viewer's find count is a polite live region, as the transcript's find count is. */
@OptIn(ExperimentalTestApi::class)
class ViewerFindBarA11yTest {
    private val owner =
        object : NavigationEventDispatcherOwner {
            override val navigationEventDispatcher = NavigationEventDispatcher(onBackCompletedFallback = {})
        }

    @Test
    fun `CX-039 the find count is announced politely as it changes`() = runComposeUiTest {
        val text = (1..12).joinToString("\n") { "Line number $it of the file" }
        setContent {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                KitTheme(
                    appearance = KitAppearance(motion = MotionLevel.Off),
                    platform = ContentFakePlatform(),
                    localeTag = "en",
                    stillFrame = true,
                ) {
                    Box(Modifier.size(411.dp, 380.dp)) {
                        KitViewerFrame("b4.txt", Modifier.fillMaxSize(), path = "b4.txt", onClose = {}) {
                            KitViewerDocument(text)
                        }
                    }
                }
            }
        }
        onNode(hasContentDescription("Find in file") and hasClickAction()).performClick()
        onNode(hasSetTextAction()).performTextInput("Line")
        waitForIdle()
        onNodeWithTag(KitViewerKeys.FIND_COUNT, useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }
}
