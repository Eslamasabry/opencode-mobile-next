package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.requests.PendingRequest
import io.github.eslamasabry.oc.engine.requests.ask.PermissionAsk
import io.github.eslamasabry.oc.engine.requests.consent.HoldReason
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalChipActions
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalChipUi
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalChoice
import io.github.eslamasabry.oc.feature.chat.header.ui.ApprovalChip
import io.github.eslamasabry.oc.feature.chat.header.ui.ApprovalChipSlot
import io.github.eslamasabry.oc.feature.chat.requests.presentation.CardState
import io.github.eslamasabry.oc.feature.chat.requests.presentation.ChatRequestActions
import io.github.eslamasabry.oc.feature.chat.requests.presentation.RequestCardUi
import io.github.eslamasabry.oc.feature.chat.requests.presentation.RequestSlotUi
import io.github.eslamasabry.oc.feature.chat.requests.ui.ChatRequestSlot
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.KitChatEnvironment
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.json.JsonObject

/**
 * Pictures only, asserts nothing: Auto-approve's folder limits at 360 dp, light and dark, text 1.0 and 1.3. The
 * approvals sheet with "Outside this conversation's folder" and one listed tool; an edit outside the folder before
 * (the usual card) and after (the card says which path is outside). Writes PNGs to `build/renders/folder-limits`.
 */
@OptIn(ExperimentalTestApi::class)
class FolderLimitsRenders {
    private val out = File("build/renders/folder-limits").also(File::mkdirs)

    private object Approvals : ApprovalChipActions {
        override fun openApprovalMenu() = Unit

        override fun closeApprovalMenu() = Unit

        override fun chooseApproval(choice: ApprovalChoice) = Unit

        override fun confirmEverything() = Unit

        override fun cancelEverything() = Unit

        override fun dismissApprovalFailure() = Unit
    }

    private object NoRequestActions : ChatRequestActions {
        override fun shown(id: RequestId) = Unit
        override fun allowOnce(id: RequestId) = Unit
        override fun reject(id: RequestId) = Unit
        override fun askAlwaysAllow(id: RequestId) = Unit
        override fun confirmAlwaysAllow() = Unit
        override fun cancelAlwaysAllow() = Unit
        override fun keepAsking(id: RequestId) = Unit
        override fun choose(id: RequestId, option: String) = Unit
        override fun openOther(id: RequestId) = Unit
        override fun editOther(id: RequestId, text: String) = Unit
        override fun sendOther(id: RequestId) = Unit
        override fun openSheet(id: RequestId) = Unit
        override fun closeSheet(id: RequestId) = Unit
        override fun chooseInSheet(id: RequestId, prompt: Int, label: String) = Unit
        override fun editSheetOther(id: RequestId, prompt: Int, text: String) = Unit
        override fun sendSheet(id: RequestId) = Unit
        override fun undo(id: RequestId) = Unit
        override fun retry(id: RequestId) = Unit
    }

    private val sheet =
        ApprovalChipUi(
            offered = true,
            choice = ApprovalChoice.Auto,
            menuOpen = true,
            approveOutside = false,
            askTools = listOf("gh"),
        )

    private fun outsideCard(hold: HoldReason?): RequestCardUi.Permission {
        val request =
            PermissionRequest(
                RequestId("p1"), Ref.sessionId, "edit", persistentListOf(OUTSIDE), JsonObject(emptyMap()),
                persistentListOf(), null, false, null,
            )
        return RequestCardUi.Permission(
            id = request.id,
            waitingSinceMs = null,
            state = CardState.Waiting,
            ask = PermissionAsk.of(request, project = "neon-breaker", directory = FOLDER),
            canAlwaysAllow = false,
            captured = PendingRequest.Permission(request),
            hold = hold,
        )
    }

    private fun shoot(name: String, mode: AppearanceMode, fontScale: Float, content: @Composable () -> Unit) {
        Locale.setDefault(Locale.forLanguageTag("en"))
        kitUiTest(WIDTH_360, HEIGHT) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(DENSITY, fontScale)) {
                    KitTheme(
                        appearance = KitAppearance(mode = mode, motion = MotionLevel.Off),
                        platform = DesktopKitPlatform(),
                        localeTag = "en",
                        stillFrame = true,
                    ) {
                        KitChatEnvironment(Redactor()).Provide {
                            KitSheetHost {
                                Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) { content() }
                            }
                        }
                    }
                }
            }
            waitForIdle()
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
        }
    }

    private fun everyLook(name: String, content: @Composable () -> Unit) {
        for ((mode, look) in listOf(AppearanceMode.Light to "light", AppearanceMode.Dark to "dark")) {
            for ((scale, text) in listOf(1f to "1.0", 1.3f to "1.3")) {
                shoot("$name-$look-360-$text", mode, scale, content)
            }
        }
    }

    @Test
    fun `folder limits renders`() {
        everyLook("1-sheet-after") { ApprovalChip(ApprovalChipSlot(sheet, Approvals)) }
        everyLook("2-outside-card-before") {
            ChatRequestSlot(RequestSlotUi(persistentListOf(outsideCard(null))), NoRequestActions, nowMs = null)
        }
        everyLook("3-outside-card-after") {
            val card = outsideCard(HoldReason.Outside(OUTSIDE))
            ChatRequestSlot(RequestSlotUi(persistentListOf(card)), NoRequestActions, nowMs = null)
        }
    }

    private companion object {
        const val WIDTH_360 = 945
        const val HEIGHT = 2402
        const val DENSITY = 2.625f
        const val FOLDER = "/work/neon-breaker"
        const val OUTSIDE = "/work/other-project/config/settings.json"
    }
}
