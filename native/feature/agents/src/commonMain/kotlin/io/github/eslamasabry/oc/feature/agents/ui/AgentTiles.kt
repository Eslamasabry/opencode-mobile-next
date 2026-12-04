package io.github.eslamasabry.oc.feature.agents.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.engine.agents.persona.AgentPersona
import io.github.eslamasabry.oc.engine.agents.providers.OwnAgentRules
import io.github.eslamasabry.oc.feature.agents.hub.AgentTileAct
import io.github.eslamasabry.oc.feature.agents.hub.AgentTileModel
import io.github.eslamasabry.oc.feature.agents.hub.AgentTileState
import io.github.eslamasabry.oc.feature.agents.hub.AgentsActions
import io.github.eslamasabry.oc.feature.agents.hub.AgentsUi
import io.github.eslamasabry.oc.feature.agents.hub.cardOffersConversation
import io.github.eslamasabry.oc.feature.agents.hub.phoneChatOffered
import io.github.eslamasabry.oc.feature.agents.hub.phoneHelperDown
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentInstallFailure
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentInstallPhase
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentInstallStep
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentRow
import io.github.eslamasabry.oc.feature.agents.hub.agentTile
import io.github.eslamasabry.oc.feature.agents.hub.installed
import io.github.eslamasabry.oc.feature.agents.hub.phoneInstalledAgents
import io.github.eslamasabry.oc.ui.design.color.StatusTone
import io.github.eslamasabry.oc.ui.design.type.TextTone
import io.github.eslamasabry.oc.ui.kit.KitAction
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.agent.KitAgentTile
import io.github.eslamasabry.oc.ui.kit.agent.KitAgentTileAction
import io.github.eslamasabry.oc.ui.kit.agent.KitAgentTileTone
import io.github.eslamasabry.oc.ui.kit.agent.KitAgentTiles
import io.github.eslamasabry.oc.ui.kit.foundation.KitEnabled
import io.github.eslamasabry.oc.ui.kit.foundation.KitLineAction
import io.github.eslamasabry.oc.ui.kit.modal.KitSheet
import io.github.eslamasabry.oc.ui.kit.status.KitStatusLine
import io.github.eslamasabry.oc.ui.kit.icon.KitIcons
import io.github.eslamasabry.oc.ui.kit.state.KitErrorNotice
import io.github.eslamasabry.oc.ui.kit.state.KitProgress
import io.github.eslamasabry.oc.ui.kit.state.KitProgressView
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTokens
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.agentsUpdatingAgent
import io.github.eslamasabry.oc.ui.words.res.agentsOwnProviderAction
import io.github.eslamasabry.oc.ui.words.res.agentsOwnProviderChange
import io.github.eslamasabry.oc.ui.words.res.agentsOwnProviderInUse
import io.github.eslamasabry.oc.ui.words.res.agentsChecking
import io.github.eslamasabry.oc.ui.words.res.agentsChipSignIn
import io.github.eslamasabry.oc.ui.words.res.agentsFailArchitecture
import io.github.eslamasabry.oc.ui.words.res.agentsHelperKeyRefused
import io.github.eslamasabry.oc.ui.words.res.agentsHelperKeyUnreadable
import io.github.eslamasabry.oc.ui.words.res.agentsHelperNoAnswer
import io.github.eslamasabry.oc.ui.words.res.agentsHelperNoLinux
import io.github.eslamasabry.oc.ui.words.res.agentsHelperNotConnected
import io.github.eslamasabry.oc.ui.words.res.agentsHelperNotStarted
import io.github.eslamasabry.oc.ui.words.res.agentsHelperUpdateAction
import io.github.eslamasabry.oc.ui.words.res.agentsHelperUpdateRequired
import io.github.eslamasabry.oc.ui.words.res.agentsInstallAction
import io.github.eslamasabry.oc.ui.words.res.agentsInstallHint
import io.github.eslamasabry.oc.ui.words.res.agentsNewChat
import io.github.eslamasabry.oc.ui.words.res.agentsNewChatWith
import io.github.eslamasabry.oc.ui.words.res.agentsPreviousVersion
import io.github.eslamasabry.oc.ui.words.res.agentsSetupSizeNote
import io.github.eslamasabry.oc.ui.words.res.agentsSignInAction
import io.github.eslamasabry.oc.ui.words.res.agentsSignInDone
import io.github.eslamasabry.oc.ui.words.res.agentsSignOutAction
import io.github.eslamasabry.oc.ui.words.res.agentsStateChecking
import io.github.eslamasabry.oc.ui.words.res.agentsStateLimit
import io.github.eslamasabry.oc.ui.words.res.agentsStateNotInstalled
import io.github.eslamasabry.oc.ui.words.res.agentsStateNotInstalledNoSize
import io.github.eslamasabry.oc.ui.words.res.agentsStatePhoneCheck
import io.github.eslamasabry.oc.ui.words.res.agentsStateReady
import io.github.eslamasabry.oc.ui.words.res.agentsStateSignInNeeded
import io.github.eslamasabry.oc.ui.words.res.agentsStateStopped
import io.github.eslamasabry.oc.ui.words.res.agentsStateSignInNotConfirmed
import io.github.eslamasabry.oc.ui.words.res.agentsStateSignInUnchecked
import io.github.eslamasabry.oc.ui.words.res.agentsStateSetUpAtFirstUse
import io.github.eslamasabry.oc.ui.words.res.agentsChipSetUp
import io.github.eslamasabry.oc.ui.words.res.agentsSetUpAction
import io.github.eslamasabry.oc.ui.words.res.agentsSignInUncheckedBody
import io.github.eslamasabry.oc.ui.words.res.agentsRemoveChip
import io.github.eslamasabry.oc.ui.words.res.agentsRetiredBody
import io.github.eslamasabry.oc.ui.words.res.agentsStateRetired
import io.github.eslamasabry.oc.ui.words.res.agentsStateUnavailable
import io.github.eslamasabry.oc.ui.words.res.agentsHelperStartAgain
import io.github.eslamasabry.oc.ui.words.res.chatsHomeAgentsUnreachable
import io.github.eslamasabry.oc.ui.words.res.agentsCheckDownload
import io.github.eslamasabry.oc.ui.words.res.agentsCheckDownloadUnknown
import io.github.eslamasabry.oc.ui.words.res.agentsInstalling
import io.github.eslamasabry.oc.ui.words.res.agentsTileFailedDownload
import io.github.eslamasabry.oc.ui.words.res.agentsTileFailedOther
import io.github.eslamasabry.oc.ui.words.res.agentsTileFailedSpace
import io.github.eslamasabry.oc.ui.words.res.agentsTileFailedStopped
import io.github.eslamasabry.oc.ui.words.res.agentsTileInstalling
import io.github.eslamasabry.oc.ui.words.res.agentsTileStepHelper
import io.github.eslamasabry.oc.ui.words.res.agentsTileStepLinux
import io.github.eslamasabry.oc.ui.words.res.agentsTileStepRuntime
import io.github.eslamasabry.oc.ui.words.res.agentsTileStillWorking
import io.github.eslamasabry.oc.ui.words.res.kitDetails
import io.github.eslamasabry.oc.ui.words.res.kitCopyDetails
import io.github.eslamasabry.oc.ui.words.res.agentsStateLimitReset
import io.github.eslamasabry.oc.ui.words.res.agentsCheckSignInAgain
import io.github.eslamasabry.oc.ui.words.res.connCheckAgain
import io.github.eslamasabry.oc.ui.words.res.agentsSignInNotConfirmedBody
import io.github.eslamasabry.oc.ui.kit.state.KitDetailsFold
import io.github.eslamasabry.oc.ui.words.res.kitTryAgain
import io.github.eslamasabry.oc.ui.words.res.linuxAgentInstallBackground
import io.github.eslamasabry.oc.ui.words.res.linuxAgentInstallCancel
import io.github.eslamasabry.oc.ui.words.res.linuxAgentInstallDone
import io.github.eslamasabry.oc.ui.words.res.linuxAgentPayloadRemove
import io.github.eslamasabry.oc.ui.words.res.serversWorking
import io.github.eslamasabry.oc.engine.agents.check.PhoneCheckFailure
import io.github.eslamasabry.oc.ui.words.res.agentsChipCheck
import io.github.eslamasabry.oc.ui.words.res.agentsCheckAction
import io.github.eslamasabry.oc.ui.words.res.agentsChipResume
import io.github.eslamasabry.oc.ui.words.res.agentsResumeAction
import io.github.eslamasabry.oc.ui.words.res.agentsCheckRunning
import io.github.eslamasabry.oc.ui.words.res.agentsCheckTitle
import io.github.eslamasabry.oc.ui.words.res.agentsFailBusy
import io.github.eslamasabry.oc.ui.words.res.agentsFailInstall
import io.github.eslamasabry.oc.ui.words.res.agentsFailVersion
import io.github.eslamasabry.oc.ui.words.res.agentsFailDaemon
import io.github.eslamasabry.oc.ui.words.res.agentsFailTimeout
import io.github.eslamasabry.oc.ui.words.res.agentsFailHelperVersion
import io.github.eslamasabry.oc.ui.words.res.agentsFailNeedsSignIn
import io.github.eslamasabry.oc.ui.words.res.agentsFailUnavailable
import io.github.eslamasabry.oc.ui.words.res.agentsFailStorage
import io.github.eslamasabry.oc.ui.words.res.agentsFailStale
import org.jetbrains.compose.resources.stringResource

/**
 * The phone's agents as a bento grid (Flutter `KitAgentGrid` look, the Agents page's own tiles): a large mark, the
 * name and one state line per tile, at most one small act, and the whole tile opens the agent's sheet. It stands on its
 * own so the parts of the page around it can change without touching it.
 */
@Composable
internal fun PhoneAgentTiles(state: AgentsUi, actions: AgentsActions, modifier: Modifier = Modifier) {
    val gutter = Modifier.padding(horizontal = LocalKitTokens.current.gutter.dp)
    if (state.phone.agents.isEmpty()) {
        KitText(stringResource(Res.string.agentsChecking), modifier.then(gutter))
        return
    }
    // A person's own agents are listed and managed in their own rows under the tiles (issue 147).
    val tiles = state.phone.agents.filterNot { OwnAgentRules.isOwn(it.id) }.map { tileOf(it, state) }
    // A ready agent starts a conversation once the phone's agents are connected (never beside "did not start").
    val chat = phoneChatOffered(state)
    KitAgentTiles(
        tiles.map { tile -> @Composable { AgentTile(tile, actions, chat, state.checkFailedAgent == tile.agent.id) } },
        modifier.then(gutter),
    )
}

/** A computer's ready agents as tiles, each with New chat on that computer. */
@Composable
internal fun ComputerAgentTiles(id: ProfileId, agents: List<String>, actions: AgentsActions, modifier: Modifier = Modifier) {
    KitAgentTiles(
        agents.map { name ->
            @Composable {
                KitAgentTile(
                    name = name,
                    state = stringResource(Res.string.agentsStateReady),
                    markId = AgentPersona.of(name).markSlug,
                    onClick = { actions.newConversation(id) },
                    ready = true,
                    action =
                        KitAgentTileAction(
                            stringResource(Res.string.agentsNewChat),
                            stringResource(Res.string.agentsNewChatWith, name),
                            icon = KitIcons.chat,
                        ) {
                            actions.newConversation(id)
                        },
                )
            }
        },
        modifier,
    )
}

/** The tile for [agent] on this page: a check or a restart that runs now reads "Checking…" on that tile. */
private fun tileOf(agent: PhoneAgentRow, state: AgentsUi): AgentTileModel =
    agentTile(
        agent,
        state.phone.installation,
        checking = state.checkingAgent == agent.id,
        resuming = state.helperConnecting,
        helperDown = phoneHelperDown(state),
        quiet = state.installQuiet,
    )

@Composable
private fun AgentTile(tile: AgentTileModel, actions: AgentsActions, chat: Boolean, checkFailed: Boolean) {
    val agent = tile.agent
    KitAgentTile(
        name = agent.name,
        state = tileWords(tile),
        markId = agent.id,
        onClick = { actions.openAgent(agent.id) },
        tone =
            when (tile.state) {
                AgentTileState.SignInNeeded,
                AgentTileState.PhoneCheck,
                AgentTileState.InstallFailed -> KitAgentTileTone.NeedsYou
                AgentTileState.CannotRun,
                AgentTileState.Retired,
                AgentTileState.Unavailable -> KitAgentTileTone.Dimmed
                AgentTileState.HelperDown -> KitAgentTileTone.NeedsYou
                else -> KitAgentTileTone.Calm
            },
        progress = if (tile.state == AgentTileState.Installing) tile.progress else null,
        ready = tile.state == AgentTileState.Ready,
        action =
            when (tile.act) {
                AgentTileAct.Install ->
                    KitAgentTileAction(
                        stringResource(Res.string.agentsInstallHint),
                        stringResource(Res.string.agentsInstallAction, agent.name),
                        icon = KitIcons.download,
                    ) {
                        actions.requestInstall(agent.id)
                    }
                AgentTileAct.SignIn ->
                    KitAgentTileAction(
                        stringResource(Res.string.agentsChipSignIn),
                        stringResource(Res.string.agentsSignInAction, agent.name),
                        icon = KitIcons.login,
                        prominent = true,
                    ) {
                        actions.signInPhone(agent.id)
                    }
                // Never seen set up (PhoneAgentRow.needsSetUp): Set up is the card's action. Once seen set up, with
                // conversations on, the card starts one, as it does for a Ready agent (the card and New conversation
                // agree); Set up stays in its sheet.
                AgentTileAct.SetUp ->
                    if (cardOffersConversation(tile, chat))
                        KitAgentTileAction(
                            stringResource(Res.string.agentsNewChat),
                            stringResource(Res.string.agentsNewChatWith, agent.name),
                            icon = KitIcons.chat,
                        ) {
                            actions.newPhoneConversation(agent.id)
                        }
                    else
                        KitAgentTileAction(
                            stringResource(Res.string.agentsChipSetUp),
                            stringResource(Res.string.agentsSetUpAction, agent.name),
                            icon = KitIcons.login,
                            prominent = true,
                        ) {
                            actions.signInPhone(agent.id)
                        }
                AgentTileAct.CheckSignIn ->
                    KitAgentTileAction(
                        stringResource(Res.string.connCheckAgain),
                        stringResource(Res.string.agentsCheckSignInAgain, agent.name),
                        icon = KitIcons.retry,
                        prominent = true,
                    ) {
                        actions.checkPhoneAgents()
                    }
                AgentTileAct.Check ->
                    KitAgentTileAction(
                        stringResource(if (checkFailed) Res.string.kitTryAgain else Res.string.agentsChipCheck),
                        stringResource(Res.string.agentsCheckAction, agent.name),
                        icon = KitIcons.check,
                        prominent = true,
                    ) {
                        actions.checkPhoneAgent(agent.id)
                    }
                AgentTileAct.Resume ->
                    KitAgentTileAction(
                        stringResource(Res.string.agentsChipResume),
                        stringResource(Res.string.agentsResumeAction, agent.name),
                        icon = KitIcons.play,
                        prominent = true,
                    ) {
                        actions.resumePhoneAgent(agent.id)
                    }
                // The helper did not start: Try again starts it again, as the page's own failure line does.
                AgentTileAct.StartAgain ->
                    KitAgentTileAction(
                        stringResource(Res.string.kitTryAgain),
                        stringResource(Res.string.agentsHelperStartAgain),
                        icon = KitIcons.retry,
                        prominent = true,
                    ) {
                        actions.connectPhoneHelper()
                    }
                // Try again opens the install review (as Install does), so it answers at once even while a step runs.
                AgentTileAct.Retry ->
                    KitAgentTileAction(
                        stringResource(Res.string.kitTryAgain),
                        stringResource(Res.string.agentsInstallAction, agent.name),
                        icon = KitIcons.retry,
                        prominent = true,
                    ) {
                        actions.requestInstall(agent.id)
                    }
                // A retired agent's only act: remove its files (the sheet confirms before anything is removed).
                AgentTileAct.Remove ->
                    KitAgentTileAction(
                        stringResource(Res.string.agentsRemoveChip),
                        stringResource(Res.string.linuxAgentPayloadRemove, agent.name),
                        icon = KitIcons.delete,
                    ) {
                        actions.openAgent(agent.id)
                    }
                null ->
                    if (cardOffersConversation(tile, chat))
                        KitAgentTileAction(
                            stringResource(Res.string.agentsNewChat),
                            stringResource(Res.string.agentsNewChatWith, agent.name),
                            icon = KitIcons.chat,
                        ) {
                            actions.newPhoneConversation(agent.id)
                        }
                    else null
            },
    )
}

/** A running install's bar: its share when the job counts it, else waiting. */
private val AgentTileModel.progress: KitProgress
    get() = fraction?.let { KitProgress.Known(it.toFloat()) } ?: KitProgress.Waiting()

/** The tile's one line (Flutter `agentRowLine`). */
@Composable
internal fun tileWords(tile: AgentTileModel): String {
    val agent = tile.agent
    return when (tile.state) {
        AgentTileState.Installing -> installingWords(tile)
        AgentTileState.InstallFailed -> stringResource(installFailedWords(tile))
        AgentTileState.NotInstalled ->
            agent.downloadBytes?.let { stringResource(Res.string.agentsStateNotInstalled, agentPayloadSize(it)) }
                ?: stringResource(Res.string.agentsStateNotInstalledNoSize)
        AgentTileState.CannotRun -> stringResource(Res.string.agentsFailArchitecture)
        AgentTileState.Ready -> stringResource(Res.string.agentsStateReady)
        // No read-only sign-in status exists for it: never "Ready" or "Sign in needed", only what is true.
        AgentTileState.SetUp -> stringResource(Res.string.agentsStateSetUpAtFirstUse)
        // The check could not run (timed out, no answer): nothing is known about the account, so not "Sign in needed".
        AgentTileState.SignInNeeded ->
            if (agent.signInCheckFailed) stringResource(Res.string.agentsStateSignInNotConfirmed)
            else stringResource(Res.string.agentsStateSignInNeeded)
        AgentTileState.Checking -> stringResource(Res.string.agentsStateChecking)
        AgentTileState.PhoneCheck -> stringResource(Res.string.agentsStatePhoneCheck)
        AgentTileState.Stopped -> stringResource(Res.string.agentsStateStopped)
        AgentTileState.Limit ->
            agent.limitResets?.let { stringResource(Res.string.agentsStateLimitReset, it) }
                ?: stringResource(Res.string.agentsStateLimit)
        // Installed, but the app cannot read its sign-in, so it can never start a conversation: say that, not a bare
        // "not available" (device 2026-11-12, Gemini CLI). Signing in or installing again would not change it.
        AgentTileState.HelperDown -> stringResource(Res.string.chatsHomeAgentsUnreachable)
        // Never "Phone check needed" or "install it again": the app no longer offers this agent.
        AgentTileState.Retired -> stringResource(Res.string.agentsStateRetired)
        AgentTileState.Unavailable ->
            if (agent.signInUnchecked) stringResource(Res.string.agentsStateSignInUnchecked)
            else stringResource(Res.string.agentsStateUnavailable)
    }
}

/**
 * What a running install is doing: its step, the bytes of a download when the job counts them, and after a quiet while
 * that it is still working. Before the job names a step it reads "Installing…".
 */
@Composable
internal fun installingWords(tile: AgentTileModel): String {
    val install = tile.install
    val done = install?.doneBytes
    val total = install?.totalBytes
    // Bytes are named for the agent's own download; the shared steps say which step runs.
    val thing = if (install?.step == PhoneAgentInstallStep.Agent) tile.agent.name else null
    val step =
        when {
            thing != null && done != null && total != null ->
                stringResource(Res.string.agentsCheckDownload, thing, agentPayloadSize(done), agentPayloadSize(total))
            thing != null && done != null ->
                stringResource(Res.string.agentsCheckDownloadUnknown, thing, agentPayloadSize(done))
            else ->
                when (install?.step) {
                    // An agent already on the phone installing again is its update (issue 147): say so.
                    null ->
                        if (tile.agent.status.installed) stringResource(Res.string.agentsUpdatingAgent, tile.agent.name)
                        else stringResource(Res.string.agentsTileInstalling)
                    PhoneAgentInstallStep.Linux -> stringResource(Res.string.agentsTileStepLinux)
                    PhoneAgentInstallStep.Runtime -> stringResource(Res.string.agentsTileStepRuntime)
                    PhoneAgentInstallStep.Helper -> stringResource(Res.string.agentsTileStepHelper)
                    PhoneAgentInstallStep.Agent ->
                        if (tile.agent.status.installed) stringResource(Res.string.agentsUpdatingAgent, tile.agent.name)
                        else stringResource(Res.string.agentsInstalling, tile.agent.name)
                }
        }
    return if (tile.quiet) stringResource(Res.string.agentsTileStillWorking, step) else step
}

/** The short reason on a tile whose last install failed (the full sentence is in its sheet and the page's notice). */
internal fun installFailedWords(tile: AgentTileModel): org.jetbrains.compose.resources.StringResource {
    val install = tile.install
    if (install?.phase == PhoneAgentInstallPhase.Interrupted) return Res.string.agentsTileFailedStopped
    return when (install?.failure) {
        PhoneAgentInstallFailure.Storage -> Res.string.agentsTileFailedSpace
        // A download that was not the expected file is a failed download to the person (the sheet says which).
        PhoneAgentInstallFailure.Download,
        PhoneAgentInstallFailure.Checksum -> Res.string.agentsTileFailedDownload
        PhoneAgentInstallFailure.Interrupted -> Res.string.agentsTileFailedStopped
        else -> Res.string.agentsTileFailedOther
    }
}

/**
 * The one quiet line after a real failed connection, with the reason in plain words and a single Try again. Nothing
 * while no agent is installed (nothing was tried), while connecting, or once connected.
 */
@Composable
internal fun PhoneAgentConnectLine(state: AgentsUi, actions: AgentsActions, modifier: Modifier = Modifier) {
    if (!state.helperConnectFailed || state.helperConnecting) return
    if (phoneInstalledAgents(state.phone).isEmpty() || state.phone.needsRestart) return
    // A helper that is missing or too old cannot start by trying again: its way forward is the update.
    val needsUpdate = (state.helperConnectFailure as? Failure.Runtime)?.problem == RuntimeProblem.HelperUpdateRequired
    KitStatusLine(
        connectFailureWords(state.helperConnectFailure),
        modifier,
        tone = StatusTone.Attention,
        action =
            if (needsUpdate)
                // The update is a page step: while another runs it reads as waiting for it, never a dropped press.
                KitLineAction(
                    stringResource(Res.string.agentsHelperUpdateAction),
                    actions::updatePhoneHelper,
                    enabled = !state.busy,
                    disabledReason = if (state.busy) stringResource(Res.string.serversWorking) else null,
                )
            else KitLineAction(stringResource(Res.string.kitTryAgain), actions::connectPhoneHelper),
        quiet = true,
    )
}

/** The real reason a connection failed, in plain words; the technical text never shows. */
@Composable
private fun connectFailureWords(failure: Failure?): String =
    stringResource(
        when (failure) {
            is Failure.Network,
            is Failure.TimedOut,
            is Failure.ComputerDidNotAnswer -> Res.string.agentsHelperNoAnswer
            is Failure.SignIn -> Res.string.agentsHelperKeyRefused
            is Failure.SecretUnavailable,
            is Failure.StorageRefused -> Res.string.agentsHelperKeyUnreadable
            is Failure.Runtime ->
                when (failure.problem) {
                    RuntimeProblem.NotInstalled -> Res.string.agentsHelperNoLinux
                    RuntimeProblem.HelperUpdateRequired -> Res.string.agentsHelperUpdateRequired
                    else -> Res.string.agentsHelperNotStarted
                }
            else -> Res.string.agentsHelperNotConnected
        }
    )

/**
 * The agent's sheet: where it stands, and every act it has (install, sign in, cancel an install, sign out, use the
 * earlier version, remove). An install that finished but still needs sign-in and the phone check says so here, not as
 * a notice floating over the page.
 */
@Composable
internal fun PhoneAgentSheet(
    state: AgentsUi,
    actions: AgentsActions,
    enabled: KitEnabled,
    own: io.github.eslamasabry.oc.feature.agents.hub.OwnProviderUi? = null,
    ownActions: io.github.eslamasabry.oc.feature.agents.hub.OwnProviderActions? = null,
) {
    val agent = state.sheetAgent?.let { id -> state.phone.agents.firstOrNull { it.id == id } }
    val tile = agent?.let { tileOf(it, state) }
    val working = KitEnabled.Disabled(stringResource(Res.string.serversWorking))
    val can = if (state.busy) working else enabled
    KitSheet(
        visible = tile != null,
        onDismissRequest = actions::closeAgent,
        title = agent?.name ?: stringResource(Res.string.agentsStateReady),
        // Where it stands, and the version that runs: so "updated or not" is visible.
        subtitle = tile?.let { words -> tileWords(words).let { w -> agent?.installedVersion?.let { "$w · $it" } ?: w } },
        primary =
            when (tile?.act) {
                AgentTileAct.Install ->
                    KitAction(
                        stringResource(Res.string.agentsInstallAction, tile.agent.name),
                        { actions.requestInstall(tile.agent.id) },
                        enabled = can,
                        working = state.busy,
                    )
                AgentTileAct.SignIn ->
                    KitAction(
                        stringResource(Res.string.agentsSignInAction, tile.agent.name),
                        { actions.signInPhone(tile.agent.id) },
                        enabled = can,
                        working = state.busy,
                    )
                AgentTileAct.SetUp ->
                    KitAction(
                        stringResource(Res.string.agentsSetUpAction, tile.agent.name),
                        { actions.signInPhone(tile.agent.id) },
                        enabled = can,
                        working = state.busy,
                    )
                // Runs the sign-in checks now (the page's read); a "signed in" answer is never reused for a row that
                // could not be confirmed.
                AgentTileAct.CheckSignIn ->
                    KitAction(
                        stringResource(Res.string.agentsCheckSignInAgain, tile.agent.name),
                        actions::checkPhoneAgents,
                        enabled = can,
                        working = state.busy,
                    )
                AgentTileAct.Check ->
                    KitAction(
                        stringResource(Res.string.agentsCheckAction, tile.agent.name),
                        { actions.checkPhoneAgent(tile.agent.id) },
                        // One phone check at a time: another agent's running check holds this one.
                        enabled = if (state.checkingAgent != null && state.checkingAgent != tile.agent.id) working else can,
                        working = state.busy || state.checkingAgent != null,
                    )
                AgentTileAct.Resume ->
                    KitAction(
                        stringResource(Res.string.agentsResumeAction, tile.agent.name),
                        { actions.resumePhoneAgent(tile.agent.id) },
                        enabled = can,
                    )
                AgentTileAct.StartAgain ->
                    KitAction(stringResource(Res.string.agentsHelperStartAgain), actions::connectPhoneHelper, enabled = can)
                // A retired agent offers Remove and nothing else.
                AgentTileAct.Remove ->
                    KitAction(
                        stringResource(Res.string.linuxAgentPayloadRemove, tile.agent.name),
                        { actions.requestRemoval(tile.agent.id) },
                        enabled = can,
                        working = state.busy,
                        destructive = true,
                    )
                // The failed install's way forward: the install review again (it reads the space again first).
                AgentTileAct.Retry ->
                    KitAction(
                        stringResource(Res.string.agentsInstallAction, tile.agent.name),
                        { actions.requestInstall(tile.agent.id) },
                        enabled = can,
                        working = state.busy,
                    )
                null ->
                    when (tile?.state) {
                        AgentTileState.Installing ->
                            KitAction(
                                stringResource(Res.string.linuxAgentInstallCancel),
                                actions::cancelPhoneInstall,
                                enabled = can,
                                destructive = true,
                            )
                        // Flutter's "Use {agent}": choose it and open New conversation with it selected.
                        AgentTileState.Ready ->
                            KitAction(
                                stringResource(Res.string.agentsSignInDone, tile.agent.name),
                                { actions.newPhoneConversation(tile.agent.id) },
                                enabled = can,
                            )
                        else -> null
                    }
            },
        tertiary =
            buildList {
                val a = agent ?: return@buildList
                // A retired agent: Remove is its primary act; nothing else is offered.
                if (tile?.state == AgentTileState.Retired) return@buildList
                // signin-truth: "Sign in needed" may rest on an old report; the check asks the agent itself now.
                if (tile?.act == AgentTileAct.SignIn)
                    add(
                        KitAction(
                            stringResource(Res.string.agentsCheckSignInAgain, a.name),
                            actions::checkPhoneAgents,
                            enabled = can,
                        )
                    )
                // Issue 147: an installed agent that takes an own provider offers it here, beside its sign-in.
                if (ownActions != null && own != null && a.id in own.supported && a.status.installed)
                    add(
                        KitAction(
                            stringResource(
                                if (a.id in own.saved) Res.string.agentsOwnProviderChange
                                else Res.string.agentsOwnProviderAction
                            ),
                            {
                                actions.closeAgent()
                                ownActions.openOwnProvider(a.id)
                            },
                            enabled = can,
                        )
                    )
                if (a.signOutAvailable)
                    add(KitAction(stringResource(Res.string.agentsSignOutAction, a.name), { actions.requestSignOut(a.id) }, enabled = can))
                if (a.previousVersionAvailable)
                    add(
                        KitAction(
                            stringResource(Res.string.agentsPreviousVersion, a.name),
                            { actions.requestPreviousVersion(a.id) },
                            enabled = can,
                        )
                    )
                if (a.removable)
                    add(
                        KitAction(
                            stringResource(Res.string.linuxAgentPayloadRemove, a.name),
                            { actions.requestRemoval(a.id) },
                            enabled = can,
                            destructive = true,
                        )
                    )
            },
    ) {
        // No early return out of a composable block: the rest of the body sits inside this if.
        if (tile != null) {
        when {
            tile.state == AgentTileState.Installing -> {
                KitProgressView(tile.progress)
                KitText(stringResource(Res.string.linuxAgentInstallBackground))
            }
            tile.state == AgentTileState.Retired -> KitText(stringResource(Res.string.agentsRetiredBody, tile.agent.name))
            // Why it did not install, in full, with what the phone reported under Details.
            tile.state == AgentTileState.InstallFailed ->
                tile.install?.let { install ->
                    KitErrorNotice(
                        installResultWords(install, tile.agent.name),
                        details = install.details,
                        detailsLabel = stringResource(Res.string.kitDetails),
                    )
                }
            state.checkingAgent == tile.agent.id -> {
                KitProgressView(KitProgress.Waiting())
                KitText(stringResource(Res.string.agentsCheckRunning, tile.agent.name))
            }
            tile.state == AgentTileState.PhoneCheck && state.checkFailedAgent == tile.agent.id ->
                state.checkFailure?.let { KitText(stringResource(checkFailureWords(it))) }
            tile.justInstalled -> KitText(stringResource(Res.string.linuxAgentInstallDone, tile.agent.name))
            tile.state == AgentTileState.PhoneCheck ->
                KitText(stringResource(Res.string.agentsCheckTitle))
            tile.state == AgentTileState.NotInstalled ->
                tile.agent.downloadBytes?.let { KitText(stringResource(Res.string.agentsSetupSizeNote, agentPayloadSize(it))) }
            // Installed, but its sign-in cannot be read: what that means and the one thing that can be done here.
            tile.state == AgentTileState.Unavailable && tile.agent.signInUnchecked ->
                KitText(stringResource(Res.string.agentsSignInUncheckedBody))
            // signin-truth: the app cannot tell. It says so, and the one way forward is the check.
            tile.act == AgentTileAct.CheckSignIn ->
                KitText(stringResource(Res.string.agentsSignInNotConfirmedBody, tile.agent.name))
            else -> Unit
        }
        // Where the sign-in state comes from (the check's answer and time, a reported lapse): technical, under Details.
        if (tile.state == AgentTileState.SignInNeeded || tile.state == AgentTileState.Limit)
            tile.agent.signInEvidence?.let { evidence ->
                KitDetailsFold(
                    label = stringResource(Res.string.kitDetails),
                    copyLabel = stringResource(Res.string.kitCopyDetails),
                    text = evidence,
                )
            }
        // Which provider it uses, when it is the person's own (never the key).
        own?.saved?.get(tile.agent.id)?.let { saved ->
            KitText(stringResource(Res.string.agentsOwnProviderInUse, saved.endpoint), tone = TextTone.Secondary)
        }
        }
    }
}

/** Why a phone check did not pass, in plain words (Flutter `AgentHostFailure` sentences). */
internal fun checkFailureWords(failure: PhoneCheckFailure): org.jetbrains.compose.resources.StringResource =
    when (failure) {
        PhoneCheckFailure.Busy -> Res.string.agentsFailBusy
        PhoneCheckFailure.WrongArchitecture -> Res.string.agentsFailArchitecture
        PhoneCheckFailure.Install -> Res.string.agentsFailInstall
        PhoneCheckFailure.Version -> Res.string.agentsFailVersion
        PhoneCheckFailure.Daemon -> Res.string.agentsFailDaemon
        PhoneCheckFailure.Timeout -> Res.string.agentsFailTimeout
        PhoneCheckFailure.HelperVersion -> Res.string.agentsFailHelperVersion
        PhoneCheckFailure.NeedsSignIn -> Res.string.agentsFailNeedsSignIn
        PhoneCheckFailure.Unavailable -> Res.string.agentsFailUnavailable
        PhoneCheckFailure.Storage -> Res.string.agentsFailStorage
        PhoneCheckFailure.Stale -> Res.string.agentsFailStale
    }
