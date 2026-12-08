package io.github.eslamasabry.oc.ui.kit.content.image

import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.content.ContentFakePlatform
import kotlin.test.Test

/**
 * B-CHAT-059 in the kit: a gallery page whose picture could not be read shows the host's words for why when the host
 * gives them, and the gallery's own connection words when it does not. Try again stays either way.
 */
@OptIn(ExperimentalTestApi::class)
class KitImageGalleryFailureWordsTest {
    private fun showFailed(failure: KitGalleryFailure?) =
        runDesktopComposeUiTest(360, 720) {
            setContent {
                KitTheme(
                    appearance = KitAppearance(motion = MotionLevel.Off),
                    platform = ContentFakePlatform(),
                    localeTag = "en",
                    stillFrame = true,
                ) {
                    KitImageGallery(
                        pictures = listOf(KitGalleryPicture("p1", "shot.png", load = { null }, failure = { failure })),
                        onClose = {},
                        encodePng = { ByteArray(0) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            waitForIdle()
            onNodeWithText("Try again").assertExists()
            if (failure != null) {
                onNodeWithText(failure.title).assertExists()
                onNodeWithText(failure.body).assertExists()
                onAllNodesWithText("Check the connection", substring = true).assertCountEquals(0)
                onAllNodesWithText("This picture could not be loaded").assertCountEquals(0)
            } else {
                onNodeWithText("This picture could not be loaded").assertExists()
                onNodeWithText("Check the connection, then try again.").assertExists()
            }
        }

    @Test
    fun `B-CHAT-059 a failed picture shows the host's words for why`() =
        showFailed(KitGalleryFailure("That file isn't there any more.", "It may have been moved or deleted."))

    @Test
    fun `B-CHAT-059 a failed picture without the host's words keeps the connection words`() = showFailed(null)
}
