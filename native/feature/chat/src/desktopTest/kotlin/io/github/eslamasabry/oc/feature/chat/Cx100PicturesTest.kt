package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.engine.requests.forms.FormValue
import io.github.eslamasabry.oc.feature.chat.forms.ConnectionFormActions
import io.github.eslamasabry.oc.feature.chat.forms.ConnectionFormPhase
import io.github.eslamasabry.oc.feature.chat.forms.ConnectionFormScreen
import io.github.eslamasabry.oc.feature.chat.forms.ConnectionFormUi
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalChipActions
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalChipUi
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalChoice
import io.github.eslamasabry.oc.feature.chat.header.ui.ApprovalChip
import io.github.eslamasabry.oc.feature.chat.header.ui.ApprovalChipSlot
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.frame.KitScreen
import io.github.eslamasabry.oc.ui.kit.frame.KitTopBar
import io.github.eslamasabry.oc.ui.kit.frame.KitTopBarExit
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kitchat.code.KitStandaloneRedaction
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/** CX-100 pictures at 360 dp to compare: the approval chip, its confirm and failed save, and the form's ends. */
@OptIn(ExperimentalTestApi::class)
class Cx100PicturesTest {
    private class Approvals : ApprovalChipActions {
        override fun openApprovalMenu() = Unit

        override fun closeApprovalMenu() = Unit

        override fun chooseApproval(choice: ApprovalChoice) = Unit

        override fun confirmEverything() = Unit

        override fun cancelEverything() = Unit

        override fun dismissApprovalFailure() = Unit
    }

    private class Forms : ConnectionFormActions {
        override fun edit(key: String, value: FormValue) = Unit

        override fun send() = Unit

        override fun askDecline() = Unit

        override fun decline() = Unit

        override fun dismiss() = Unit

        override fun undo() = Unit

        override fun retry() = Unit

        override fun openLink(key: String) = Unit

        override fun approveLink() = Unit

        override fun close() = Unit
    }

    @Composable
    private fun Theme(content: @Composable () -> Unit) {
        KitTheme(
            platform = DesktopKitPlatform(),
            appearance = KitAppearance(motion = MotionLevel.Off),
            localeTag = "en",
            stillFrame = true,
        ) {
            KitStandaloneRedaction { KitSheetHost { content() } }
        }
    }

    private fun slot(state: ApprovalChipUi) = ApprovalChipSlot(state, Approvals())

    @Test
    fun `B-CX100-020 picture the approval chip asking and automatic on a phone`() = kitUiTest(360, 800) {
        setContent {
            Theme {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ApprovalChip(slot(ApprovalChipUi(offered = true)))
                    ApprovalChip(slot(ApprovalChipUi(offered = true, choice = ApprovalChoice.Auto)))
                }
            }
        }
        waitForIdle()
        savePicture("approval-chip")
    }

    @Test
    fun `B-CX100-021 picture the Approve everything confirm`() = kitUiTest(360, 800) {
        setContent { Theme { ApprovalChip(slot(ApprovalChipUi(offered = true, confirmEverything = true))) } }
        waitForIdle()
        savePicture("approval-confirm")
    }

    @Test
    fun `B-CX100-022 picture a failed approval save on the status line`() = kitUiTest(360, 800) {
        val failed = ApprovalChipUi(offered = true, choice = ApprovalChoice.Auto, saveFailure = Failure.Network())
        setContent {
            Theme {
                KitScreen(
                    topBar = { KitTopBar("Fix login", exit = KitTopBarExit.Back, exitLabel = "Back", onExit = {}) },
                ) {
                    ApprovalChip(slot(failed), Modifier.padding(16.dp))
                }
            }
        }
        waitForIdle()
        savePicture("approval-save-failed")
    }

    @Test
    fun `B-CX100-023 picture the request form while it loads`() = kitUiTest(360, 800) {
        setContent { Theme { ConnectionFormScreen(ConnectionFormUi(phase = ConnectionFormPhase.Loading), Forms()) } }
        waitForIdle()
        savePicture("form-loading")
    }

    @Test
    fun `B-CX100-024 picture a request that is gone`() = kitUiTest(360, 800) {
        val gone = ConnectionFormUi(phase = ConnectionFormPhase.Unavailable)
        setContent { Theme { ConnectionFormScreen(gone, Forms()) } }
        waitForIdle()
        savePicture("form-gone")
    }

    @Test
    fun `B-CX100-025 picture a request that was answered`() = kitUiTest(360, 800) {
        setContent { Theme { ConnectionFormScreen(ConnectionFormUi(phase = ConnectionFormPhase.Settled), Forms()) } }
        waitForIdle()
        savePicture("form-sent")
    }

    @Test
    fun `B-CX100-026 picture a request form that could not be read`() = kitUiTest(360, 800) {
        val unread =
            ConnectionFormUi(phase = ConnectionFormPhase.Waiting, failure = Failure.Network(NetworkWhy.Offline))
        setContent { Theme { ConnectionFormScreen(unread, Forms()) } }
        waitForIdle()
        savePicture("form-not-loaded")
    }

    /** The screen as the test left it, for a person to compare (build/renders, pulled after the check run). */
    private fun ComposeUiTest.savePicture(name: String) {
        val file = File("build/renders/cx100-$name-$STAGE.png").apply { parentFile.mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    private companion object {
        /** Which side of the CX-100 change these pictures show ("before" only for the run on the old screens). */
        const val STAGE = "after"
    }
}
