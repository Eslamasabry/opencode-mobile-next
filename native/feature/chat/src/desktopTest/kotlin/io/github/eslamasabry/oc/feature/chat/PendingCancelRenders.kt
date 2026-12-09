package io.github.eslamasabry.oc.feature.chat

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import io.github.eslamasabry.oc.feature.chat.presentation.ChatUi
import io.github.eslamasabry.oc.feature.chat.rb.o42.ChatScene
import io.github.eslamasabry.oc.feature.chat.world.DraftFacts
import io.github.eslamasabry.oc.feature.chat.world.PendingSend
import io.github.eslamasabry.oc.feature.chat.world.PendingState
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlinx.collections.immutable.persistentListOf

/**
 * Pictures of Cancel on a message stuck on "Sending" (issue 174), on the real chat screen at 360 and 438 dp, text
 * 0.85, light and dark: 1 Sending (before: no way out), 2 its menu open with Cancel sending, 3 a waiting send called
 * off (the bubble gone, its words in the box), 4 a send already on its way ("Stopped waiting. It may still arrive.").
 * It asserts nothing; the pictures go to build/renders/pending-cancel, which the render pull copies back.
 */
@OptIn(ExperimentalTestApi::class)
class PendingCancelRenders {
    private val out = File("build/renders/pending-cancel").also(File::mkdirs)
    private val ask = "Fix the flaky checkout test"

    private enum class Step { Sending, MenuOpen, CalledOff, StoppedWaiting }

    private fun ui(scene: ChatScene, step: Step): ChatUi {
        val pending =
            when (step) {
                Step.Sending,
                Step.MenuOpen -> persistentListOf(PendingSend(7L, ask, PendingState.Sending))
                Step.CalledOff -> persistentListOf()
                Step.StoppedWaiting ->
                    persistentListOf(
                        PendingSend(7L, ask, PendingState.Unconfirmed, reviewable = true, stoppedWaiting = true)
                    )
            }
        return scene.live().copy(pending = pending)
    }

    private fun shot(width: Int, dark: Boolean, step: Step) =
        kitUiTest(width, 780) {
            val scene = ChatScene()
            // Called off: the draft kept the words, so the box shows them again.
            if (step == Step.CalledOff)
                scene.composer = scene.composer.copy(draft = DraftFacts(text = ask, saved = ask))
            setContent { E20Scene(scale = 0.85f, dark = dark) { scene.Screen(ui(scene, step)) } }
            waitForIdle()
            if (step == Step.MenuOpen) {
                onAllNodesWithText(ask).onFirst().performClick()
                waitForIdle()
            }
            mainClock.advanceTimeBy(800)
            val mode = if (dark) "dark" else "light"
            val name = "pending-cancel-${step.ordinal + 1}-${step.name.lowercase()}-${width}dp-$mode-t085"
            // A menu may open in a window of its own: each window is one picture.
            val roots = onAllNodes(isRoot())
            val count = roots.fetchSemanticsNodes().size
            for (i in 0 until count) {
                val suffix = if (count > 1) "-w$i" else ""
                ImageIO.write(roots[i].captureToImage().toAwtImage(), "png", File(out, "$name$suffix.png"))
            }
        }

    @Test
    fun `pending cancel renders`() {
        Locale.setDefault(Locale.forLanguageTag("en"))
        for (width in listOf(360, 438)) for (dark in listOf(false, true)) for (step in Step.entries) {
            shot(width, dark, step)
        }
    }
}
