package io.github.eslamasabry.oc.feature.chat

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.eslamasabry.oc.feature.chat.rb.o42.ChatScene
import io.github.eslamasabry.oc.feature.chat.world.PendingSend
import io.github.eslamasabry.oc.feature.chat.world.PendingState
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.collections.immutable.persistentListOf

/**
 * A message still sending has a Cancel: a tap on its bubble opens a menu with "Cancel sending", and that calls the
 * send off. A message that failed has its own Try again and no Cancel.
 */
@OptIn(ExperimentalTestApi::class)
class PendingSendCancelMenuTest {
    private fun ui(scene: ChatScene, state: PendingState) =
        scene.live().copy(pending = persistentListOf(PendingSend(7L, "say hi", state)))

    @Test
    fun `B-CHAT-CANCEL-3 a sending bubble's menu offers Cancel sending and calls the send off`() =
        kitUiTest(412, 915) {
            Locale.setDefault(Locale.forLanguageTag("en"))
            val scene = ChatScene()
            setContent { E20Scene { scene.Screen(ui(scene, PendingState.Sending)) } }
            waitForIdle()
            onAllNodesWithText("say hi").onFirst().performClick()
            waitForIdle()
            onNodeWithText("Cancel sending").performClick()
            waitForIdle()
            assertEquals(listOf("cancelSend 7"), scene.world.calls.filter { it.startsWith("cancelSend") })
        }

    @Test
    fun `B-CHAT-CANCEL-4 a failed bubble offers no Cancel`() =
        kitUiTest(412, 915) {
            Locale.setDefault(Locale.forLanguageTag("en"))
            val scene = ChatScene()
            setContent { E20Scene { scene.Screen(ui(scene, PendingState.Failed)) } }
            waitForIdle()
            onAllNodesWithText("say hi").onFirst().performClick()
            waitForIdle()
            onNodeWithText("Cancel sending").assertDoesNotExist()
            assertEquals(emptyList(), scene.world.calls.filter { it.startsWith("cancelSend") })
        }
}
