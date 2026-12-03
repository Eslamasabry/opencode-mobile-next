package io.github.eslamasabry.oc.feature.files.ui

import io.github.eslamasabry.oc.ui.kit.foundation.KitClipboardMode
import io.github.eslamasabry.oc.ui.kit.frame.kitPageListState
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.eslamasabry.oc.ui.kit.frame.KitScreenEdges
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.common.disambiguateKeys
import io.github.eslamasabry.oc.core.model.FileNode
import io.github.eslamasabry.oc.feature.files.presentation.FileNotice
import io.github.eslamasabry.oc.feature.files.presentation.FileSearchSurface
import io.github.eslamasabry.oc.feature.files.presentation.FilesStorageBlock
import io.github.eslamasabry.oc.feature.files.presentation.FilesStorageResult
import io.github.eslamasabry.oc.feature.files.presentation.FolderActions
import io.github.eslamasabry.oc.feature.files.presentation.FolderPhase
import io.github.eslamasabry.oc.feature.files.presentation.FolderUi
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.kit.KitAction
import io.github.eslamasabry.oc.ui.kit.action.KitIconButton
import io.github.eslamasabry.oc.ui.kit.foundation.KitEnabled
import io.github.eslamasabry.oc.ui.kit.foundation.KitLineAction
import io.github.eslamasabry.oc.ui.kit.frame.KitScreen
import io.github.eslamasabry.oc.ui.kit.frame.KitScreenWidth
import io.github.eslamasabry.oc.ui.kit.frame.KitTopBar
import io.github.eslamasabry.oc.ui.kit.frame.KitTopBarExit
import io.github.eslamasabry.oc.ui.kit.icon.KitIcons
import io.github.eslamasabry.oc.ui.kit.input.KitSearchField
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirm
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirmKind
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirmSpec
import io.github.eslamasabry.oc.ui.kit.modal.KitMenu
import io.github.eslamasabry.oc.ui.kit.modal.KitMenuDismissal
import io.github.eslamasabry.oc.ui.kit.modal.KitMenuItem
import io.github.eslamasabry.oc.ui.kit.modal.KitSheet
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.row.KitRow
import io.github.eslamasabry.oc.ui.kit.row.KitRowLeading
import io.github.eslamasabry.oc.ui.kit.row.KitRowTrailing
import io.github.eslamasabry.oc.ui.kit.state.KitErrorNotice
import io.github.eslamasabry.oc.ui.design.color.StatusTone
import io.github.eslamasabry.oc.ui.kit.state.KitNotice
import io.github.eslamasabry.oc.ui.kit.state.KitStateKind
import io.github.eslamasabry.oc.ui.kit.state.KitStateSize
import io.github.eslamasabry.oc.ui.kit.state.KitStateView
import io.github.eslamasabry.oc.ui.kitchat.header.KitClipboardEffect
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.chatStartEmptyFolder
import io.github.eslamasabry.oc.ui.words.res.fileReload
import io.github.eslamasabry.oc.ui.words.res.chatsNewPhoneStorage
import io.github.eslamasabry.oc.ui.words.res.chatsNewPhoneStorageOff
import io.github.eslamasabry.oc.ui.words.res.chatsNewPhoneStorageOn
import io.github.eslamasabry.oc.ui.words.res.e7LibraryProjectHealth
import io.github.eslamasabry.oc.ui.words.res.e7LibrarySwitchProject
import io.github.eslamasabry.oc.ui.words.res.e7LibraryWorktrees
import io.github.eslamasabry.oc.ui.words.res.servicesTitle
import io.github.eslamasabry.oc.ui.words.res.filesAccessNeededBody
import io.github.eslamasabry.oc.ui.words.res.filesAccessNeededTitle
import io.github.eslamasabry.oc.ui.words.res.filesAddFromPhone
import io.github.eslamasabry.oc.ui.words.res.filesAddFromPhoneFailed
import io.github.eslamasabry.oc.ui.words.res.filesAddReference
import io.github.eslamasabry.oc.ui.words.res.filesAddedFromPhone
import io.github.eslamasabry.oc.ui.words.res.filesAddingFromPhone
import io.github.eslamasabry.oc.ui.words.res.filesAskAboutFile
import io.github.eslamasabry.oc.ui.words.res.readerUiReferenceAdded
import io.github.eslamasabry.oc.ui.words.res.filesAttachFailed
import io.github.eslamasabry.oc.ui.words.res.filesAttachmentReady
import io.github.eslamasabry.oc.ui.words.res.filesChangeAdded
import io.github.eslamasabry.oc.ui.words.res.filesChangeDeleted
import io.github.eslamasabry.oc.ui.words.res.filesChangeModified
import io.github.eslamasabry.oc.ui.words.res.filesCopyName
import io.github.eslamasabry.oc.ui.words.res.filesHideHidden
import io.github.eslamasabry.oc.ui.words.res.filesLoadFailedTitle
import io.github.eslamasabry.oc.ui.words.res.filesLoadingFolder
import io.github.eslamasabry.oc.ui.words.res.filesMentionFailed
import io.github.eslamasabry.oc.ui.words.res.filesNoTextBody
import io.github.eslamasabry.oc.ui.words.res.filesNoTextTitle
import io.github.eslamasabry.oc.ui.words.res.filesNotConnected
import io.github.eslamasabry.oc.ui.words.res.filesShowingSaved
import io.github.eslamasabry.oc.ui.words.res.filesOnlyHidden
import io.github.eslamasabry.oc.ui.words.res.filesOpenPhone
import io.github.eslamasabry.oc.ui.words.res.filesPreferencesFailed
import io.github.eslamasabry.oc.ui.words.res.filesProjectRoot
import io.github.eslamasabry.oc.ui.words.res.filesReviewStorage
import io.github.eslamasabry.oc.ui.words.res.filesRowActions
import io.github.eslamasabry.oc.ui.words.res.gestureEquivFileRowActions
import io.github.eslamasabry.oc.ui.words.res.filesScopedEmpty
import io.github.eslamasabry.oc.ui.words.res.filesSearchInside
import io.github.eslamasabry.oc.ui.words.res.filesSearchNames
import io.github.eslamasabry.oc.ui.words.res.filesSearchText
import io.github.eslamasabry.oc.ui.words.res.filesSearching
import io.github.eslamasabry.oc.ui.words.res.filesSelectedStorageBody
import io.github.eslamasabry.oc.ui.words.res.filesShowHidden
import io.github.eslamasabry.oc.ui.words.res.filesStorageFailed
import io.github.eslamasabry.oc.ui.words.res.filesStorageRestart
import io.github.eslamasabry.oc.ui.words.res.filesTextHintBody
import io.github.eslamasabry.oc.ui.words.res.filesTextLimited
import io.github.eslamasabry.oc.ui.words.res.filesTextMatchLine
import io.github.eslamasabry.oc.ui.words.res.filesTextSurface
import io.github.eslamasabry.oc.ui.words.res.filesUnavailable
import io.github.eslamasabry.oc.ui.words.res.filesViewOptions
import io.github.eslamasabry.oc.ui.words.res.kitCopyDetails
import io.github.eslamasabry.oc.ui.words.res.kitDetails
import io.github.eslamasabry.oc.ui.words.res.kitTopBarBack
import io.github.eslamasabry.oc.ui.words.res.kitTopBarClose
import io.github.eslamasabry.oc.ui.words.res.kitTopBarMore
import io.github.eslamasabry.oc.ui.words.res.kitTryAgain
import io.github.eslamasabry.oc.ui.words.res.libraryTerminalTitle
import io.github.eslamasabry.oc.ui.words.res.readerUiAttachPrompt
import io.github.eslamasabry.oc.ui.words.res.readerUiChangedCount
import io.github.eslamasabry.oc.ui.words.res.filesMenuChanges
import io.github.eslamasabry.oc.ui.words.res.filesMenuChanges__eq0
import io.github.eslamasabry.oc.ui.words.res.filesMenuChanges__eq1
import io.github.eslamasabry.oc.ui.words.res.projectHubTerminalsRunning
import io.github.eslamasabry.oc.ui.words.res.readerUiCopyPath
import io.github.eslamasabry.oc.ui.words.res.readerUiIndicatorsFailed
import io.github.eslamasabry.oc.ui.words.res.readerUiNoFiles
import io.github.eslamasabry.oc.ui.words.res.readerUiNoSymbols
import io.github.eslamasabry.oc.ui.words.res.readerUiOpenReview
import io.github.eslamasabry.oc.ui.words.res.readerUiSearchFiles
import io.github.eslamasabry.oc.ui.words.res.readerUiSearchSymbols
import io.github.eslamasabry.oc.ui.words.res.readerUiServerOrder
import io.github.eslamasabry.oc.ui.words.res.readerUiSourceFirst
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolClass
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolConstant
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolConstructor
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolEnum
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolEnummember
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolEvent
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolField
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolFile
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolFunction
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolInterface
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolMethod
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolModule
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolNamespace
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolOperator
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolPackage
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolProperty
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolStruct
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolSymbol
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolTypeparameter
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolVariable
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbols
import io.github.eslamasabry.oc.ui.words.res.readerUiSymbolsHint
import io.github.eslamasabry.oc.ui.words.res.readerUiTryFileName
import io.github.eslamasabry.oc.ui.words.res.storageAccessAllow
import io.github.eslamasabry.oc.ui.words.res.storageAccessBody
import io.github.eslamasabry.oc.ui.words.res.storageAccessTitle
import io.github.eslamasabry.oc.ui.words.res.storageAccessWhyAgent
import io.github.eslamasabry.oc.ui.words.res.storageAccessWhyOff
import io.github.eslamasabry.oc.ui.words.res.storageAccessWhyScope
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The bar's Back behaves as the back gesture (Flutter's `maybePop` into the search field's `PopScope`): a shown
 * search is closed first, and only an empty one leaves the folder. Clearing the field searches "" at once, which
 * shows the folder again.
 */
private fun backFromSearch(typed: TextFieldState, state: FolderUi, actions: FolderActions) {
    when {
        typed.text.isNotEmpty() -> typed.clearText()
        state.query != null -> actions.search("")
        else -> actions.back()
    }
}

/** The project's real file, text and symbol reads; every uncommon act also has a visible button. */
@Composable
public fun FolderScreen(state: FolderUi, actions: FolderActions) {
    var viewOptions by rememberSaveable { mutableStateOf(false) }
    var barMenuOpen by rememberSaveable { mutableStateOf(false) }
    // E12-S04: one query for the field and the bar's Back, so Back closes a search before it leaves.
    val typed = rememberTextFieldState()
    val title =
        if (state.path.isEmpty()) state.projectName ?: stringResource(Res.string.filesProjectRoot)
        else state.name
    val loadingSince =
        remember(state.phase, state.query, state.surface, state.searching) {
            kotlin.time.TimeSource.Monotonic.markNow()
        }
    val surfaceLabel =
        stringResource(
            when (state.surface) {
                FileSearchSurface.Files -> Res.string.readerUiSearchFiles
                FileSearchSurface.Text -> Res.string.filesSearchText
                FileSearchSurface.Symbols -> Res.string.readerUiSearchSymbols
            }
        )
    KitClipboardEffect(state.clipId, state.clipText, actions::clipDone, mode = KitClipboardMode.Sensitive)
    val phoneWords = phoneNoticeWords(state)
    KitSheetHost(Modifier.fillMaxSize()) {
        KitScreen(
            topBar = {
                KitTopBar(
                    title = title,
                    subtitle = state.path.ifEmpty { null },
                    exit = KitTopBarExit.Back,
                    exitLabel = stringResource(Res.string.kitTopBarBack),
                    onExit = { backFromSearch(typed, state, actions) },
                    actions = folderBarActions(state, actions) { viewOptions = true },
                    more = { hidden ->
                        val tools = folderToolItems(state, actions) { barMenuOpen = false }
                        if (hidden.isNotEmpty() || tools.isNotEmpty()) {
                            val moreLabel = stringResource(Res.string.kitTopBarMore)
                            KitMenu(
                                expanded = barMenuOpen,
                                // Flutter's ⋯: the project's tools first, then the bar's folded actions.
                                items =
                                    tools + hidden.map { action ->
                                        KitMenuItem(
                                            action.label,
                                            {
                                                barMenuOpen = false
                                                action.onClick()
                                            },
                                            icon = action.icon,
                                            enabled =
                                                KitEnabled.of(
                                                    action.enabled,
                                                    action.disabledReason,
                                                ),
                                        )
                                    },
                                onDismissRequest = { barMenuOpen = false },
                                title = moreLabel,
                            ) {
                                KitIconButton(KitIcons.more, moreLabel, { barMenuOpen = true })
                            }
                        }
                    },
                )
            },
            search =
                if (state.phase == FolderPhase.Ready || state.query != null)
                    ({
                        KitSearchField(
                            surfaceLabel,
                            actions::search,
                            state = typed,
                            activeFilter =
                                if (state.surface == FileSearchSurface.Files) null
                                else surfaceLabel,
                            removeFilterLabel = stringResource(Res.string.filesSearchNames),
                            onClearFilter = { actions.selectSurface(FileSearchSurface.Files) },
                            // E20-S10 (owner's phone): the "Project" title sat almost on the field; the kit's step.
                            modifier = Modifier.padding(top = Space.S2.dp).testTag("files-search"),
                        )
                    })
                else null,
            width = KitScreenWidth.List,
            edges = KitScreenEdges.Bleed,
        ) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.S1.dp), state = kitPageListState()) {
                state.phoneStorage?.let { block ->
                    item("phone-storage", contentType = "phone-storage") {
                        val on = block == FilesStorageBlock.None
                        KitRow(
                            title = stringResource(Res.string.chatsNewPhoneStorage),
                            supporting =
                                stringResource(
                                    if (on) Res.string.chatsNewPhoneStorageOn else Res.string.chatsNewPhoneStorageOff
                                ),
                            supportingMaxLines = PHONE_STORAGE_LINES,
                            leading = KitRowLeading.Glyph(KitIcons.folders),
                            trailing = if (on) KitRowTrailing.None else KitRowTrailing.Chevron,
                            onClick = if (on) null else actions::allowPhoneStorage,
                            modifier = Modifier.testTag("files-phone-storage"),
                        )
                    }
                }
                if (state.actionFailure != null)
                    item("action-failed", contentType = "action-failed") {
                        KitErrorNotice(
                            stringResource(Res.string.filesMentionFailed),
                            failure = state.actionFailure,
                            detailsLabel = stringResource(Res.string.kitDetails),
                            copyLabel = stringResource(Res.string.kitCopyDetails),
                        )
                    }
                if (state.storageResult == FilesStorageResult.Failed)
                    item("storage-failed", contentType = "storage-failed") {
                        KitStateView(
                            KitStateKind.Calm,
                            stringResource(Res.string.filesStorageFailed),
                            primary =
                                KitAction(
                                    stringResource(Res.string.filesReviewStorage),
                                    actions::reviewStorage,
                                ),
                            size = KitStateSize.Inline,
                        )
                    }
                if (state.storageResult == FilesStorageResult.RestartRequired)
                    item("storage-restart", contentType = "storage-restart") {
                        KitStateView(
                            KitStateKind.Calm,
                            stringResource(Res.string.filesStorageRestart),
                            primary =
                                KitAction(
                                    stringResource(Res.string.filesOpenPhone),
                                    actions::openPhone,
                                ),
                            tertiary =
                                listOf(
                                    KitAction(stringResource(Res.string.fileReload), actions::retry)
                                ),
                            size = KitStateSize.Inline,
                        )
                    }
                if (state.offline)
                    item("offline", contentType = "offline") {
                        KitNotice(
                            stringResource(Res.string.filesShowingSaved),
                            tone = StatusTone.Attention,
                            actions = listOf(KitLineAction(stringResource(Res.string.kitTryAgain), actions::retry)),
                            liveRegion = false,
                        )
                    }
                if (state.attachNotice != null)
                    item("attach-notice", contentType = "attach-notice") {
                        KitNotice(
                            when (state.attachNotice) {
                                FileNotice.Attached ->
                                    stringResource(Res.string.filesAttachmentReady)
                                FileNotice.Referenced ->
                                    stringResource(
                                        Res.string.readerUiReferenceAdded,
                                        state.referencedName.orEmpty(),
                                    )
                                FileNotice.MentionFailed ->
                                    stringResource(Res.string.filesMentionFailed)
                                else -> stringResource(Res.string.filesAttachFailed)
                            }
                        )
                    }
                if (phoneWords != null)
                    item("phone-notice", contentType = "phone-notice") {
                        val close = stringResource(Res.string.kitTopBarClose)
                        KitNotice(
                            phoneWords,
                            tone =
                                when {
                                    state.importing -> StatusTone.Progress
                                    state.addFromPhoneFailed -> StatusTone.Attention
                                    else -> StatusTone.Ok
                                },
                            // Waiting is not failing: the copy in progress stays until it ends.
                            dismiss = if (state.importing) null else KitLineAction(close, actions::dismissPhoneNotice),
                        )
                    }
                if (state.preferencesFailed)
                    item("preferences-warning", contentType = "preferences-warning") {
                        KitNotice(stringResource(Res.string.filesPreferencesFailed))
                    }
                if (state.changesFailure != null)
                    item("change-warning", contentType = "change-warning") {
                        KitNotice(stringResource(Res.string.readerUiIndicatorsFailed))
                    }
                when {
                    state.query != null || state.surface != FileSearchSurface.Files ->
                        searchItems(state, actions, loadingSince)
                    state.phase == FolderPhase.Loading ->
                        item("loading", contentType = "loading") {
                            KitStateView(
                                KitStateKind.Loading,
                                stringResource(Res.string.filesLoadingFolder),
                                since = loadingSince,
                                onSlow =
                                    listOf(
                                        KitAction(
                                            stringResource(Res.string.kitTryAgain),
                                            actions::retry,
                                        )
                                    ),
                            )
                        }
                    state.phase == FolderPhase.NotConnected ->
                        item("not-connected", contentType = "not-connected") {
                            KitStateView(
                                KitStateKind.Error,
                                stringResource(Res.string.filesNotConnected),
                                onRetry = actions::retry,
                                retryLabel = stringResource(Res.string.kitTryAgain),
                            )
                        }
                    state.phase == FolderPhase.Unavailable ->
                        item("unavailable", contentType = "unavailable") {
                            KitStateView(
                                KitStateKind.Calm,
                                stringResource(Res.string.filesUnavailable),
                            )
                        }
                    state.phase == FolderPhase.Failed ->
                        item("failed", contentType = "failed") {
                            KitStateView(
                                KitStateKind.Error,
                                stringResource(Res.string.filesLoadFailedTitle),
                                failure = state.failure,
                                onRetry = actions::retry,
                                retryLabel = stringResource(Res.string.kitTryAgain),
                            )
                        }
                    state.storageBlock != FilesStorageBlock.None &&
                        state.storageResult != FilesStorageResult.RestartRequired ->
                        item("storage-access", contentType = "storage-access") {
                            KitStateView(
                                KitStateKind.Calm,
                                stringResource(Res.string.filesAccessNeededTitle),
                                body =
                                    stringResource(
                                        if (state.storageBlock == FilesStorageBlock.SelectedFolder)
                                            Res.string.filesSelectedStorageBody
                                        else Res.string.filesAccessNeededBody
                                    ),
                                primary =
                                    KitAction(
                                        stringResource(Res.string.storageAccessAllow),
                                        actions::allowStorage,
                                        working = state.requestingStorage,
                                    ),
                                secondary =
                                    if (
                                        state.storageBlock == FilesStorageBlock.SelectedFolder &&
                                            state.storageResult != FilesStorageResult.Failed
                                    )
                                        KitAction(
                                            stringResource(Res.string.filesReviewStorage),
                                            actions::reviewStorage,
                                        )
                                    else null,
                                tertiary =
                                    listOf(
                                        KitAction(
                                            stringResource(Res.string.fileReload),
                                            actions::retry,
                                        )
                                    ),
                                size = KitStateSize.Inline,
                            )
                        }
                    state.onlyHidden ->
                        item("only-hidden", contentType = "only-hidden") {
                            KitStateView(
                                KitStateKind.Calm,
                                stringResource(Res.string.filesOnlyHidden),
                                body = stringResource(Res.string.filesScopedEmpty),
                                primary =
                                    KitAction(
                                        stringResource(Res.string.filesShowHidden),
                                        actions::toggleHidden,
                                    ),
                            )
                        }
                    state.empty ->
                        item("empty", contentType = "empty") {
                            KitStateView(
                                KitStateKind.Empty,
                                stringResource(Res.string.chatStartEmptyFolder),
                                body = stringResource(Res.string.filesScopedEmpty),
                                primary =
                                    KitAction(
                                        stringResource(Res.string.fileReload),
                                        actions::retry,
                                    ),
                            )
                        }
                    else -> {
                        val entryKeys = disambiguateKeys(state.entries.map { "entry:${it.path}" })
                        itemsIndexed(
                            state.entries,
                            key = { index, _ -> entryKeys[index] },
                            contentType = { _, _ -> "entry" },
                        ) { _, node ->
                            EntryRow(node, state, actions)
                        }
                    }
                }
            }
        }
        KitConfirm(
            if (state.confirmingStorage)
                KitConfirmSpec(
                    title = stringResource(Res.string.storageAccessTitle),
                    confirmLabel = stringResource(Res.string.storageAccessAllow),
                    kind = KitConfirmKind.Neutral,
                    body = stringResource(Res.string.storageAccessBody),
                    consequences =
                        listOf(
                            stringResource(Res.string.storageAccessWhyScope),
                            stringResource(Res.string.storageAccessWhyAgent),
                            stringResource(Res.string.storageAccessWhyOff),
                        ),
                )
            else null,
            actions::confirmStorage,
            actions::cancelStorage,
        )
        KitSheet(
            visible = viewOptions,
            onDismissRequest = { viewOptions = false },
            title = stringResource(Res.string.filesViewOptions),
            closeLabel = stringResource(Res.string.kitTopBarClose),
        ) {
            Column {
                KitRow(
                    stringResource(Res.string.filesSearchNames),
                    selected = state.surface == FileSearchSurface.Files,
                    onClick = {
                        actions.selectSurface(FileSearchSurface.Files)
                        viewOptions = false
                    },
                )
                if (state.canSearchText)
                    KitRow(
                        stringResource(Res.string.filesTextSurface),
                        selected = state.surface == FileSearchSurface.Text,
                        onClick = {
                            actions.selectSurface(FileSearchSurface.Text)
                            viewOptions = false
                        },
                    )
                if (state.canSearchSymbols)
                    KitRow(
                        stringResource(Res.string.readerUiSymbols),
                        selected = state.surface == FileSearchSurface.Symbols,
                        onClick = {
                            actions.selectSurface(FileSearchSurface.Symbols)
                            viewOptions = false
                        },
                    )
                KitRow(
                    stringResource(
                        if (state.showHidden) Res.string.filesHideHidden
                        else Res.string.filesShowHidden
                    ),
                    onClick = {
                        actions.toggleHidden()
                        viewOptions = false
                    },
                )
                if (state.canOrder)
                    KitRow(
                        stringResource(
                            if (state.sourceFirst) Res.string.readerUiServerOrder
                            else Res.string.readerUiSourceFirst
                        ),
                        onClick = {
                            actions.sourceFirst()
                            viewOptions = false
                        },
                    )
            }
        }
    }
}

private fun LazyListScope.searchItems(
    state: FolderUi,
    actions: FolderActions,
    since: kotlin.time.TimeMark,
) {
    if (state.surface == FileSearchSurface.Files && state.canSearchText && state.query != null)
        item("inside", contentType = "inside") {
            KitRow(
                stringResource(Res.string.filesSearchInside, state.query),
                onClick = { actions.selectSurface(FileSearchSurface.Text) },
            )
        }
    when {
        state.searching ->
            item("searching", contentType = "searching") {
                KitStateView(
                    KitStateKind.Loading,
                    stringResource(Res.string.filesSearching),
                    since = since,
                    onSlow =
                        listOf(KitAction(stringResource(Res.string.kitTryAgain), actions::retry)),
                )
            }
        state.searchFailure != null ->
            item("search-failed", contentType = "search-failed") {
                KitErrorNotice(
                    stringResource(Res.string.filesLoadFailedTitle),
                    failure = state.searchFailure,
                    detailsLabel = stringResource(Res.string.kitDetails),
                    copyLabel = stringResource(Res.string.kitCopyDetails),
                    retry = KitLineAction(stringResource(Res.string.kitTryAgain), actions::retry),
                )
            }
        state.query == null ->
            item("hint", contentType = "hint") {
                KitStateView(
                    KitStateKind.Calm,
                    stringResource(
                        if (state.surface == FileSearchSurface.Symbols)
                            Res.string.readerUiSymbolsHint
                        else Res.string.filesTextHintBody
                    ),
                )
            }
        state.surface == FileSearchSurface.Text -> {
            if (state.textMatches.isEmpty())
                item("empty-text", contentType = "empty-text") {
                    KitStateView(
                        KitStateKind.Empty,
                        stringResource(Res.string.filesNoTextTitle),
                        body = stringResource(Res.string.filesNoTextBody),
                    )
                }
            val matchKeys = disambiguateKeys(state.textMatches.map { "text:${it.path}:${it.lineNumber}:${it.snippet}" })
            itemsIndexed(
                state.textMatches,
                key = { index, _ -> matchKeys[index] },
                contentType = { _, _ -> "text-match" },
            ) { _, match ->
                KitRow(
                    match.snippet.trim().ifEmpty { match.path.substringAfterLast('/') },
                    supporting =
                        stringResource(Res.string.filesTextMatchLine, match.lineNumber) +
                            " · " +
                            match.path,
                    supportingMaxLines = 2,
                    onClick = { actions.openMatch(match) },
                )
            }
            if (state.resultsLimited)
                item("limited", contentType = "limited") {
                    KitNotice(stringResource(Res.string.filesTextLimited, state.textMatches.size))
                }
        }
        state.surface == FileSearchSurface.Symbols -> {
            if (state.symbols.isEmpty())
                item("empty-symbols", contentType = "empty-symbols") {
                    KitStateView(KitStateKind.Empty, stringResource(Res.string.readerUiNoSymbols))
                }
            val symbolKeys =
                disambiguateKeys(state.symbols.map { "symbol:${it.path}:${it.line}:${it.column}:${it.name}" })
            itemsIndexed(
                state.symbols,
                key = { index, _ -> symbolKeys[index] },
                contentType = { _, _ -> "symbol" },
            ) { _, symbol ->
                KitRow(
                    symbol.name,
                    supporting =
                        symbolKind(symbol.kind) +
                            " · ${symbol.path}:${symbol.line}:${symbol.column}",
                    supportingMaxLines = 2,
                    onClick = { actions.openSymbol(symbol) },
                )
            }
        }
        state.results.isEmpty() ->
            item("no-results", contentType = "no-results") {
                KitStateView(
                    KitStateKind.Empty,
                    stringResource(Res.string.readerUiNoFiles),
                    body = stringResource(Res.string.readerUiTryFileName),
                    size = KitStateSize.Inline,
                )
            }
        else -> {
            val resultKeys = disambiguateKeys(state.results.map { "found:" + it.path })
            itemsIndexed(
                state.results,
                key = { index, _ -> resultKeys[index] },
                contentType = { _, _ -> "found" },
            ) { _, node ->
                EntryRow(node, state, actions)
            }
        }
    }
}

@Composable
private fun EntryRow(node: FileNode, state: FolderUi, actions: FolderActions) {
    val change = state.changes[node.path]
    val descendants =
        if (node.isDir) state.changes.keys.count { it.startsWith(node.path + "/") } else 0
    val detail = buildList {
        if (state.query != null) add(node.path)
        if (change != null)
            add(
                stringResource(
                    when (change.status) {
                        "deleted" -> Res.string.filesChangeDeleted
                        "added" -> Res.string.filesChangeAdded
                        else -> Res.string.filesChangeModified
                    }
                )
            )
        else if (descendants > 0)
            add(pluralStringResource(Res.plurals.readerUiChangedCount, descendants, descendants))
    }
        .joinToString(" · ")
        .ifEmpty { null }
    val deleted = change?.status == "deleted"
    val menu = buildList {
        // A project opened without a conversation has no draft to ask in or add to.
        if (!node.isDir && !deleted && state.inConversation) {
            add(
                KitMenuItem(
                    stringResource(Res.string.filesAskAboutFile),
                    actions::ask,
                    icon = KitIcons.chat,
                )
            )
            add(
                KitMenuItem(
                    stringResource(Res.string.filesAddReference),
                    actions::addReference,
                    icon = KitIcons.link,
                )
            )
            if (state.canAttach && !state.attaching)
                add(
                    KitMenuItem(
                        stringResource(Res.string.readerUiAttachPrompt),
                        actions::attach,
                        icon = KitIcons.attach,
                    )
                )
        }
        if (change != null && state.inConversation)
            add(
                KitMenuItem(
                    stringResource(Res.string.readerUiOpenReview),
                    actions::review,
                    icon = KitIcons.review,
                )
            )
        add(
            KitMenuItem(
                stringResource(Res.string.readerUiCopyPath),
                actions::copyPath,
                icon = KitIcons.copy,
            )
        )
        add(
            KitMenuItem(
                stringResource(Res.string.filesCopyName),
                actions::copyName,
                icon = KitIcons.textShort,
            )
        )
    }
    KitMenu(
        expanded = state.actionsFor?.path == node.path,
        items = menu.map { it.copy(dismissal = KitMenuDismissal.AfterSelect) },
        onDismissRequest = actions::closeActions,
    ) {
        KitRow(
            title = node.name,
            modifier = Modifier.testTag("files-entry-${node.path}"),
            leading = KitRowLeading.Glyph(if (node.isDir) KitIcons.folderOpen else KitIcons.file),
            supporting = detail,
            supportingMaxLines = 2,
            titleIsFileName = true,
            // The row's acts behind the same quiet ⋯ as every other list row, not a green word on each row (P-025).
            trailing =
                KitRowTrailing.IconAction(
                    KitLineAction(
                        stringResource(Res.string.filesRowActions),
                        { actions.showActions(node) },
                        semanticsLabel = stringResource(Res.string.gestureEquivFileRowActions, node.name),
                        icon = KitIcons.more,
                    )
                ),
            onClick = { actions.open(node) },
        )
    }
}

@Composable
private fun symbolKind(kind: Int): String =
    stringResource(
        when (kind) {
            1 -> Res.string.readerUiSymbolFile
            2 -> Res.string.readerUiSymbolModule
            3 -> Res.string.readerUiSymbolNamespace
            4 -> Res.string.readerUiSymbolPackage
            5 -> Res.string.readerUiSymbolClass
            6 -> Res.string.readerUiSymbolMethod
            7 -> Res.string.readerUiSymbolProperty
            8 -> Res.string.readerUiSymbolField
            9 -> Res.string.readerUiSymbolConstructor
            10 -> Res.string.readerUiSymbolEnum
            11 -> Res.string.readerUiSymbolInterface
            12 -> Res.string.readerUiSymbolFunction
            13 -> Res.string.readerUiSymbolVariable
            14 -> Res.string.readerUiSymbolConstant
            22 -> Res.string.readerUiSymbolEnummember
            23 -> Res.string.readerUiSymbolStruct
            24 -> Res.string.readerUiSymbolEvent
            25 -> Res.string.readerUiSymbolOperator
            26 -> Res.string.readerUiSymbolTypeparameter
            else -> Res.string.readerUiSymbolSymbol
        }
    )

/**
 * The project's other pages in the ⋯ menu (Flutter project_hub_screen.dart `_toolsMenu`): Project health, Worktrees,
 * Development services and Switch project, each only where the server offers it.
 */
@Composable
internal fun folderToolItems(state: FolderUi, actions: FolderActions, close: () -> Unit): List<KitMenuItem> =
    buildList {
        fun item(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, run: () -> Unit) =
            add(
                KitMenuItem(
                    label,
                    {
                        close()
                        run()
                    },
                    icon = icon,
                )
            )
        val tools = state.tools
        // Flutter's first tool: the whole conversation's (or project's) Changes review, with the count of changed files.
        if (state.phase == FolderPhase.Ready)
            item(
                // Flutter's =0 / =1 forms: "Changes" with nothing changed, never "Changes · 0 files".
                when (val n = state.changes.size) {
                    0 -> stringResource(Res.string.filesMenuChanges__eq0)
                    1 -> stringResource(Res.string.filesMenuChanges__eq1)
                    else -> pluralStringResource(Res.plurals.filesMenuChanges, n, n)
                },
                KitIcons.review,
                actions::reviewChanges,
            )
        if (tools.health) item(
            stringResource(Res.string.e7LibraryProjectHealth),
            KitIcons.diagnostics,
            actions::projectHealth,
        )
        if (tools.worktrees) item(stringResource(Res.string.e7LibraryWorktrees), KitIcons.branch, actions::worktrees)
        if (tools.services) item(stringResource(Res.string.servicesTitle), KitIcons.processor, actions::devServices)
        if (tools.switchProject) item(
            stringResource(Res.string.e7LibrarySwitchProject),
            KitIcons.swap,
            actions::switchProject,
        )
        // Issue 166: a project on this phone takes a file from the phone's storage into the open folder.
        if (state.canImportFromPhone && !state.importing)
            item(stringResource(Res.string.filesAddFromPhone), KitIcons.upload, actions::addFromPhone)
    }

/**
 * The Files bar's actions (B-097): each carries its glyph, so a phone shows icon buttons whose words
 * are what TalkBack says, never words cut to "Ter…" or "Ref…".
 */
@Composable
internal fun folderBarActions(
    state: FolderUi,
    actions: FolderActions,
    onViewOptions: () -> Unit,
): List<KitLineAction> = buildList {
    // The project's terminal, only where the server offers one.
    if (state.canTerminal)
        add(
            KitLineAction(
                state.runningTerminals?.takeIf { it > 0 }?.let {
                    stringResource(Res.string.libraryTerminalTitle) + " · " +
                        pluralStringResource(Res.plurals.projectHubTerminalsRunning, it, it)
                } ?: stringResource(Res.string.libraryTerminalTitle),
                actions::terminal,
                icon = KitIcons.terminal,
            )
        )
    // The single-arrow reload every other list uses: the two-arrow sync glyph read heavier than Back and ⋯ (P-025).
    add(KitLineAction(stringResource(Res.string.fileReload), actions::retry, icon = KitIcons.retry))
    add(
        KitLineAction(
            stringResource(Res.string.filesViewOptions),
            onViewOptions,
            icon = KitIcons.settings,
        )
    )
}

/** Add from phone's one line: adding, added (with the name it got here) or failed; null when nothing to say. */
@Composable
private fun phoneNoticeWords(state: FolderUi): String? =
    when {
        state.importing -> stringResource(Res.string.filesAddingFromPhone)
        state.addFromPhoneFailed -> stringResource(Res.string.filesAddFromPhoneFailed)
        state.addedFromPhone != null -> stringResource(Res.string.filesAddedFromPhone, state.addedFromPhone)
        else -> null
    }

/** The phone-storage row says what the access gives and what a tap opens, so it takes every line it needs. */
private const val PHONE_STORAGE_LINES = Int.MAX_VALUE
