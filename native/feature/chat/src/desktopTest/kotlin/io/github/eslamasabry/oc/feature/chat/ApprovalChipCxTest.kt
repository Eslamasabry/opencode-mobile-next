package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.Indication
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalChipActions
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalChipUi
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalChoice
import io.github.eslamasabry.oc.feature.chat.header.ui.ApprovalChip
import io.github.eslamasabry.oc.feature.chat.header.ui.ApprovalChipSlot
import io.github.eslamasabry.oc.ui.design.color.StatusTone
import io.github.eslamasabry.oc.ui.design.effects.FrostSpec
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.KitHaptic
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.foundation.KitFillIndication
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.KitPlatform
import io.github.eslamasabry.oc.ui.kit.platform.KitPlatformFamily
import io.github.eslamasabry.oc.ui.kit.platform.KitSystemSignals
import io.github.eslamasabry.oc.ui.kit.status.KitStatus
import io.github.eslamasabry.oc.ui.kit.status.KitStatusSlot
import io.github.eslamasabry.oc.ui.kitchat.code.KitStandaloneRedaction
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** CX-100: the approval chip on a phone says when approvals are automatic, and its risky answers read as risky. */
@OptIn(ExperimentalTestApi::class)
class ApprovalChipCxTest {
    private class Recorder : ApprovalChipActions {
        val calls = mutableListOf<String>()

        override fun openApprovalMenu() {
            calls += "open"
        }

        override fun closeApprovalMenu() {
            calls += "close"
        }

        override fun chooseApproval(choice: ApprovalChoice) {
            calls += "choose $choice"
        }

        override fun confirmEverything() {
            calls += "confirmEverything"
        }

        override fun cancelEverything() {
            calls += "cancelEverything"
        }

        override fun dismissApprovalFailure() {
            calls += "dismissFailure"
        }
    }

    /** A silent platform that records the haptics a tap plays. */
    private class RecordingPlatform : KitPlatform {
        val haptics = mutableListOf<KitHaptic>()
        override val name: String = "recording"
        override val family: KitPlatformFamily = KitPlatformFamily.Desktop
        override val signals: MutableStateFlow<KitSystemSignals> = MutableStateFlow(KitSystemSignals())
        override val isDebug: Boolean = true

        override fun pressIndication(ink: Color): Indication = KitFillIndication(ink)

        override fun haptic(kind: KitHaptic) {
            haptics += kind
        }

        override fun frostEffect(spec: FrostSpec, density: Float): RenderEffect? = null
    }

    @Composable
    private fun Theme(platform: KitPlatform, content: @Composable () -> Unit) {
        KitTheme(KitAppearance(motion = MotionLevel.Off), platform, "en", true) {
            KitStandaloneRedaction { KitSheetHost { content() } }
        }
    }

    @Test
    fun `B-CX100-001 on a phone automatic approvals show their words beside the shield`() =
        kitUiTest(360, 800) {
            val slot = ApprovalChipSlot(ApprovalChipUi(offered = true, choice = ApprovalChoice.Auto), Recorder())
            setContent { Theme(RecordingPlatform()) { ApprovalChip(slot) } }
            waitForIdle()
            onNode(
                hasText("Auto-approve", substring = true) and hasAnyAncestor(hasTestTag("chat-approval-chip")),
                useUnmergedTree = true,
            ).assertExists("a phone shows the automatic mode in words, not the filled shield alone")
            savePicture("approval-chip-compact")
        }

    /** The screen as the test left it, for a person to look at (build/renders, pulled after the check run). */
    private fun ComposeUiTest.savePicture(name: String) {
        val file = File("build/renders/$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    @Test
    fun `B-CX100-002 approving everything is confirmed as a destructive act`() =
        kitUiTest(360, 800) {
            val platform = RecordingPlatform()
            val actions = Recorder()
            val slot = ApprovalChipSlot(ApprovalChipUi(offered = true, confirmEverything = true), actions)
            setContent { Theme(platform) { ApprovalChip(slot) } }
            waitForIdle()
            onNodeWithText("Approve everything").performClick()
            waitForIdle()
            assertEquals(listOf("confirmEverything"), actions.calls)
            assertTrue(
                KitHaptic.Commit in platform.haptics,
                "approving everything is a consequential confirm (Commit), got ${platform.haptics}",
            )
        }

    @Test
    fun `B-CX100-003 a failed approval save shows as a problem, not as information`() =
        kitUiTest(360, 800) {
            var shown: KitStatus? = null
            val slot =
                ApprovalChipSlot(ApprovalChipUi(offered = true, saveFailure = Failure.Network()), Recorder())
            setContent {
                Theme(RecordingPlatform()) {
                    KitStatusSlot(null) { status ->
                        shown = status
                        ApprovalChip(slot)
                    }
                }
            }
            waitForIdle()
            val status = assertNotNull(shown, "the failed save reaches the status line")
            assertEquals("Couldn't save the approval setting.", status.message)
            assertTrue(
                status.tone == StatusTone.Failure || status.tone == StatusTone.Attention,
                "a failed save reads as a problem, got ${status.tone}",
            )
        }
}
