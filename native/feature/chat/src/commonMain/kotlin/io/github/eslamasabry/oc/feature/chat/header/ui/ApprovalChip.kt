package io.github.eslamasabry.oc.feature.chat.header.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalChipActions
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalChipUi
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalChoice
import io.github.eslamasabry.oc.ui.kit.icon.KitIcons
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirm
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirmKind
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirmSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import io.github.eslamasabry.oc.feature.chat.header.approval.ApprovalSetBy
import io.github.eslamasabry.oc.feature.chat.nudges.permissionWords
import io.github.eslamasabry.oc.ui.design.color.StatusTone
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.design.type.TextTone
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.KitButton
import io.github.eslamasabry.oc.ui.kit.KitButtonRole
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.choice.KitChoice
import io.github.eslamasabry.oc.ui.kit.choice.KitChoiceList
import io.github.eslamasabry.oc.ui.kit.modal.KitSheet
import io.github.eslamasabry.oc.ui.kit.row.KitSwitchRow
import io.github.eslamasabry.oc.ui.kit.state.KitDetailsFold
import io.github.eslamasabry.oc.ui.kit.state.KitNotice
import io.github.eslamasabry.oc.ui.words.res.approvalModeAskDetail
import io.github.eslamasabry.oc.ui.words.res.approvalModeAutoDetail
import io.github.eslamasabry.oc.ui.words.res.approvalModeEverythingDetail
import io.github.eslamasabry.oc.ui.words.res.approvalsSheetFootnote
import io.github.eslamasabry.oc.ui.words.res.approvalsSheetHistory
import io.github.eslamasabry.oc.ui.words.res.approvalsSheetSetByServer
import io.github.eslamasabry.oc.ui.words.res.approvalsSheetSubagents
import io.github.eslamasabry.oc.ui.words.res.approvalsUiAutoApproved
import io.github.eslamasabry.oc.ui.words.res.approvalsUiFollowParent
import io.github.eslamasabry.oc.ui.words.res.approvalsUiInheritedFrom
import io.github.eslamasabry.oc.ui.words.res.kitCopy
import io.github.eslamasabry.oc.ui.kit.row.KitLeadingSwitchRow
import io.github.eslamasabry.oc.ui.kit.row.KitRow
import io.github.eslamasabry.oc.ui.kit.row.KitRowLeading
import io.github.eslamasabry.oc.ui.kit.status.KitStatus
import io.github.eslamasabry.oc.ui.kit.status.KitStatusContribution
import io.github.eslamasabry.oc.ui.kit.status.KitStatusKind
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.approvalModeAskTitle
import io.github.eslamasabry.oc.ui.words.res.approvalModeAutoTitle
import io.github.eslamasabry.oc.ui.words.res.approvalModeConfirmEverythingAction
import io.github.eslamasabry.oc.ui.words.res.approvalModeConfirmEverythingBody
import io.github.eslamasabry.oc.ui.words.res.approvalModeConfirmEverythingTitle
import io.github.eslamasabry.oc.ui.words.res.approvalModeEverythingTitle
import io.github.eslamasabry.oc.ui.words.res.approvalModeMenuLabel
import io.github.eslamasabry.oc.ui.words.res.approvalModeSettings
import io.github.eslamasabry.oc.ui.words.res.chatStripAutoApprove
import io.github.eslamasabry.oc.ui.words.res.composerSettingApprovalDetail
import io.github.eslamasabry.oc.ui.words.res.chatChipAutoApproveOn
import io.github.eslamasabry.oc.ui.words.res.chatHeaderApprovalSaveFailed
import io.github.eslamasabry.oc.ui.words.res.kitSheetDismiss
import io.github.eslamasabry.oc.ui.words.res.approvalsFolderApprove
import io.github.eslamasabry.oc.ui.words.res.approvalsFolderAsk
import io.github.eslamasabry.oc.ui.words.res.approvalsFolderTitle
import io.github.eslamasabry.oc.ui.words.res.approvalsToolsAdd
import io.github.eslamasabry.oc.ui.words.res.approvalsToolsField
import io.github.eslamasabry.oc.ui.words.res.approvalsToolsRemove
import io.github.eslamasabry.oc.ui.words.res.approvalsToolsTitle
import io.github.eslamasabry.oc.engine.requests.consent.FolderLimits
import io.github.eslamasabry.oc.ui.kit.foundation.KitLineAction
import io.github.eslamasabry.oc.ui.kit.input.KitField
import io.github.eslamasabry.oc.ui.kit.input.KitFieldKind
import io.github.eslamasabry.oc.ui.kit.row.KitRowTrailing
import io.github.eslamasabry.oc.ui.kit.row.KitSectionLabel
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.text.input.ImeAction
import org.jetbrains.compose.resources.stringResource

/** What the chat hands the composer row for the approval chip. */
@Immutable
public class ApprovalChipSlot(public val state: ApprovalChipUi, public val actions: ApprovalChipActions)

/**
 * The approval chip at the start of the message box's own row: "Ask first" (the shield alone on a phone) or
 * "Auto-approve on"; a tap opens the three modes, the current one checked. Only "Approve
 * everything" asks first. Hidden where the server never asks.
 */
@Composable
public fun ApprovalChip(slot: ApprovalChipSlot, modifier: Modifier = Modifier) {
    val state = slot.state
    val actions = slot.actions
    if (!state.offered) return
    androidx.compose.foundation.layout.Box(modifier) {
        // "Ask first" while asking and "Auto-approve on" for either automatic mode; the menu says which one.
        val words =
            when (state.choice) {
                ApprovalChoice.Ask -> stringResource(Res.string.approvalModeAskTitle)
                ApprovalChoice.Auto,
                ApprovalChoice.Everything -> stringResource(Res.string.chatChipAutoApproveOn)
            }
        // The chip is a quiet part of the message box's own row in every style (the box holds its own controls). On a
        // phone "Ask first" is the shield alone, so the model's name keeps the room: with its words it cut "DeepSeek
        // V4.1 Flash Free" down to "Dee…". CX-100: automatic approvals keep their words on a phone too (a filled
        // shield alone did not say approvals run by themselves); `collapsible` still folds them to the shield only
        // while the row cannot hold both chips whole (B-438). The menu and the screen reader still say the words.
        io.github.eslamasabry.oc.ui.kitchat.composer.KitComposerChip(
            label = words,
            onClick = actions::openApprovalMenu,
            modifier = Modifier.testTag("chat-approval-chip"),
            icon = if (state.choice != ApprovalChoice.Ask) KitIcons.shieldFilled else KitIcons.shield,
            opensPicker = false,
            semanticsLabel = words,
            active = state.choice != ApprovalChoice.Ask,
            collapsible = true,
            // B-438: "Ask first" in words only where both chips show whole: never on a phone, never at larger text.
            wordless =
                state.choice == ApprovalChoice.Ask &&
                    (
                        io.github.eslamasabry.oc.ui.kit.theme.LocalKitWindow.current.cls ==
                            io.github.eslamasabry.oc.ui.design.layout.WindowClass.Compact ||
                            androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.0f
                    ),
        )
    }
    ApprovalSheet(state, actions)
    KitConfirm(
        spec =
            if (!state.confirmEverything) null
            else
                KitConfirmSpec(
                    title = stringResource(Res.string.approvalModeConfirmEverythingTitle),
                    confirmLabel = stringResource(Res.string.approvalModeConfirmEverythingAction),
                    // CX-100: approving every request unseen is a risky act, confirmed as one.
                    kind = KitConfirmKind.Destructive,
                    // The approval's own shield, not the destructive default (a trash can): nothing is deleted.
                    icon = KitIcons.shieldFilled,
                    body = stringResource(Res.string.approvalModeConfirmEverythingBody),
                ),
        onConfirm = actions::confirmEverything,
        onCancel = actions::cancelEverything,
    )
    KitStatusContribution(
        state.saveFailure?.let {
            KitStatus(
                KitStatusKind.Info,
                stringResource(Res.string.chatHeaderApprovalSaveFailed),
                id = "chat-approval-save-failed",
                // CX-100: a save that failed is a problem, not information.
                tone = StatusTone.Failure,
                onDismiss = actions::dismissApprovalFailure,
                dismissLabel = stringResource(Res.string.kitSheetDismiss),
            )
        },
    )
}

/**
 * The approval rows of the composer's "+" sheet (Flutter `_composerSettings`, chat_composer_region.dart:134-160):
 * "Auto-approve" with its switch (on for either automatic mode; off asks first), then "Approval settings…", which
 * opens the three modes. Nothing where the server never asks. [close] closes the sheet before the modes open.
 */
@Composable
public fun ApprovalSettingsRows(slot: ApprovalChipSlot, close: () -> Unit) {
    val state = slot.state
    val actions = slot.actions
    if (!state.offered) return
    KitLeadingSwitchRow(
        title = stringResource(Res.string.chatStripAutoApprove),
        leading = KitRowLeading.Glyph(KitIcons.shield),
        checked = state.choice != ApprovalChoice.Ask,
        onCheckedChange = { on -> actions.chooseApproval(if (on) ApprovalChoice.Auto else ApprovalChoice.Ask) },
        supporting = stringResource(Res.string.composerSettingApprovalDetail),
        supportingMaxLines = 2, // F: lib/ui/screens/chat/composer_tools.dart:142
        modifier = Modifier.testTag("composer-setting-approval"),
    )
    KitRow(
        title = stringResource(Res.string.approvalModeSettings),
        leading = KitRowLeading.Glyph(KitIcons.permissions),
        onClick = {
            close()
            actions.openApprovalMenu()
        },
        modifier = Modifier.testTag("composer-setting-approval-settings"),
    )
}

/**
 * C2 (Flutter `approvals_sheet.dart`): the three modes with a sentence each, where the mode comes from, the switch that
 * lets sub-agents follow an automatic conversation, "Follow parent again", the record of what was approved on the
 * person's behalf (last five), and the note that the server's own rules still apply.
 */
@Composable
private fun ApprovalSheet(state: ApprovalChipUi, actions: ApprovalChipActions) {
    val asks = stringResource(Res.string.approvalModeAskTitle)
    val auto = stringResource(Res.string.approvalModeAutoTitle)
    val everything = stringResource(Res.string.approvalModeEverythingTitle)
    val askDetail = stringResource(Res.string.approvalModeAskDetail)
    val autoDetail = stringResource(Res.string.approvalModeAutoDetail)
    val everythingDetail = stringResource(Res.string.approvalModeEverythingDetail)
    KitSheet(
        visible = state.menuOpen,
        onDismissRequest = actions::closeApprovalMenu,
        title = stringResource(Res.string.approvalModeMenuLabel),
        icon = KitIcons.shield,
    ) {
        Column(Modifier.fillMaxWidth().testTag("approvals-sheet"), verticalArrangement = Arrangement.spacedBy(Space.S3.dp)) {
            KitChoiceList(
                choices =
                    listOf(
                        KitChoice(ApprovalChoice.Ask, asks, askDetail),
                        KitChoice(ApprovalChoice.Auto, auto, autoDetail),
                        KitChoice(ApprovalChoice.Everything, everything, everythingDetail),
                    ),
                selected = state.choice,
                semanticsLabel = stringResource(Res.string.approvalModeMenuLabel),
                onSelect = actions::chooseApproval,
            )
            when (state.setBy) {
                ApprovalSetBy.Parent ->
                    KitText(
                        stringResource(Res.string.approvalsUiInheritedFrom),
                        role = TypeRole.Secondary,
                        tone = TextTone.Secondary,
                        modifier = Modifier.testTag("approvals-set-by"),
                    )
                ApprovalSetBy.Server ->
                    KitText(
                        stringResource(Res.string.approvalsSheetSetByServer),
                        role = TypeRole.Secondary,
                        tone = TextTone.Secondary,
                        modifier = Modifier.testTag("approvals-set-by"),
                    )
                ApprovalSetBy.Itself -> Unit
            }
            if (state.choice != ApprovalChoice.Ask) FolderLimitsSettings(state, actions)
            if (state.choice == ApprovalChoice.Auto) {
                KitSwitchRow(
                    title = stringResource(Res.string.approvalsSheetSubagents),
                    checked = state.inheritToChildren,
                    onCheckedChange = actions::setInheritToChildren,
                    modifier = Modifier.testTag("approvals-inherit-switch"),
                )
            }
            if (state.canFollowParent) {
                KitButton(
                    stringResource(Res.string.approvalsUiFollowParent),
                    onClick = actions::followParent,
                    role = KitButtonRole.Tertiary,
                    modifier = Modifier.testTag("approvals-follow-parent"),
                )
            }
            if (state.approvedPermissions.isNotEmpty()) {
                KitDetailsFold(
                    label = stringResource(Res.string.approvalsSheetHistory),
                    copyLabel = stringResource(Res.string.kitCopy),
                    modifier = Modifier.testTag("approvals-record"),
                    child = {
                        Column {
                            state.approvedPermissions.forEach { permission ->
                                KitRow(
                                    title = stringResource(Res.string.approvalsUiAutoApproved, permissionWords(permission)),
                                )
                            }
                        }
                    },
                )
            }
            if (state.choice != ApprovalChoice.Ask) {
                KitNotice(
                    stringResource(Res.string.approvalsSheetFootnote),
                    liveRegion = false,
                    modifier = Modifier.testTag("approvals-rules-note"),
                )
            }
        }
    }
}

/**
 * The server's limits on automatic approval: "Outside this conversation's folder" (Ask me / Approve too), then "Always
 * ask for these tools" with each listed tool and its Remove, and a field whose Add names the tool typed.
 */
@Composable
private fun FolderLimitsSettings(state: ApprovalChipUi, actions: ApprovalChipActions) {
    val outside = stringResource(Res.string.approvalsFolderTitle)
    Column(Modifier.fillMaxWidth().testTag("approvals-folder-limits")) {
        KitSectionLabel(outside)
        KitChoiceList(
            choices =
                listOf(
                    KitChoice(false, stringResource(Res.string.approvalsFolderAsk)),
                    KitChoice(true, stringResource(Res.string.approvalsFolderApprove)),
                ),
            selected = state.approveOutside,
            semanticsLabel = outside,
            modifier = Modifier.testTag("approvals-outside"),
            onSelect = actions::chooseOutside,
        )
        KitSectionLabel(stringResource(Res.string.approvalsToolsTitle))
        state.askTools.forEach { tool ->
            KitRow(
                title = tool,
                trailing =
                    KitRowTrailing.Action(
                        KitLineAction(
                            stringResource(Res.string.approvalsToolsRemove, tool),
                            { actions.removeAskTool(tool) },
                            testTag = "approvals-tool-remove-$tool",
                        )
                    ),
                modifier = Modifier.testTag("approvals-tool-$tool"),
            )
        }
        val typed = rememberTextFieldState()
        val name = FolderLimits.cleanTool(typed.text.toString())
        val add = {
            if (name != null) {
                actions.addAskTool(name)
                typed.clearText()
            }
        }
        KitField(
            typed,
            label = stringResource(Res.string.approvalsToolsField),
            kind = KitFieldKind.Mono,
            maxLength = FolderLimits.MAX_TOOL_LENGTH,
            imeAction = ImeAction.Done,
            onSubmit = add,
            modifier = Modifier.testTag("approvals-tool-field"),
        )
        if (name != null && state.askTools.size < FolderLimits.MAX_TOOLS) {
            KitButton(
                stringResource(Res.string.approvalsToolsAdd, name),
                onClick = add,
                role = KitButtonRole.Tertiary,
                modifier = Modifier.testTag("approvals-tool-add"),
            )
        }
    }
}
