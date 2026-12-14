package io.github.eslamasabry.oc.feature.chats.presentation

import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.engine.agents.feed.ProjectSummary
import io.github.eslamasabry.oc.engine.agents.feed.ReturnBrief
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf

/** What the Conversations home shows as a whole (07 §5 B01). */
public enum class ChatsPhase {
    /** Reading, nothing known yet: skeleton rows (the opening state, SCREENS-NAV-03). */
    Opening,

    /** Nothing at all on this server: the calm empty state with New conversation. */
    Empty,

    /**
     * B-243: no top-level conversation came back, but the read was cut short or held only sub-conversations. "No
     * conversations yet" would be a lie (the server may hold hundreds): the page says they were not read, with Try
     * again.
     */
    NotRead,

    /** Rows exist but none fit the search or filters. */
    NoMatch,
    List,
}

/** The one status word a row carries (Dart chats home row tags). */
public enum class RowStatus {
    NeedsYou,
    Running,
    Failed,
    Done,
    /** Finished because the person pressed Stop (Flutter: finishedUnseen and stoppedByPerson). */
    Stopped,
    /** The server ended the run (a restart or a newer prompt); open it and send again. */
    Interrupted,
    None,
}

/**
 * One conversation row. [key] is the feed identity (list key); [ref] is the grow key and what
 * opens.
 */
public data class ConversationRowUi(
    val key: String,
    val ref: ConversationRef,
    val title: RowTitle,
    val project: String,
    val status: RowStatus,
    /** How long ago it last moved; null when the clock is unknown. */
    val ago: RelativeAge? = null,
    val running: io.github.eslamasabry.oc.engine.agents.feed.FeedRunning? = null,
    val permission: io.github.eslamasabry.oc.engine.agents.feed.FeedPermission? = null,
    /** H1: a waiting question (answered from the row where one tap answers it) or form (opens the conversation). */
    val question: io.github.eslamasabry.oc.engine.agents.feed.FeedQuestion? = null,
    val form: io.github.eslamasabry.oc.engine.agents.feed.FeedForm? = null,
    val updatedAtMs: Long? = null,
    val canOpen: Boolean = true,
    /** H4: an agent conversation that cannot be reopened; a tap asks "Start a new conversation?" first. */
    val needsNewChat: Boolean = false,
    /** The agent's bundled mark slug (empty: a neutral mark) and its plain name, from the persona table. */
    val agentMark: String = "",
    val agentName: String? = null,
    /** The server's name, set only when the list holds more than one source. */
    val server: String? = null,
    /** The conversation's folder on its server (where its branch is read); null when it has none. */
    val directory: String? = null,
    /** B-161: the folder's git branch; null outside git or until it is known. */
    val branch: String? = null,
    /**
     * A1: the last message, one line of plain words (the list's own, or read lazily for the rows the home shows);
     * null until it is known or where it cannot be had cheaply: the row then says its project and server.
     */
    val preview: String? = null,
)

/**
 * A relative time, localized by the screen (B-L10N-004): under a minute, minutes, hours, then days.
 */
public sealed interface RelativeAge {
    public data object JustNow : RelativeAge

    public data class Minutes(val count: Int) : RelativeAge

    public data class Hours(val count: Int) : RelativeAge

    public data class Days(val count: Int) : RelativeAge

    public companion object {
        public fun of(thenMs: Long, nowMs: Long): RelativeAge? {
            if (nowMs <= 0 || thenMs <= 0) return null
            val minutes = ((nowMs - thenMs).coerceAtLeast(0) / 60_000L).toInt()
            return when {
                minutes < 1 -> JustNow
                minutes < 60 -> Minutes(minutes)
                minutes < 60 * 24 -> Hours(minutes / 60)
                else -> Days(minutes / (60 * 24))
            }
        }
    }
}

/** A recent project chip; [selected] when it is the project filter. */
public data class ProjectChipUi(val directory: String, val name: String, val selected: Boolean)

/**
 * The return brief block (B15). [unknown] = "can't tell what's new", distinct from no brief at all.
 */
public data class BriefUi(
    val rows: ImmutableList<ConversationRowUi>,
    val more: Int,
    val unknown: Boolean,
    val acknowledgement: ReturnBrief = ReturnBrief.None,
    val overflowKeys: ImmutableSet<String> = persistentSetOf(),
)

/** The connection the home's server pill names (Flutter `KitShellControls` pill). */
public enum class HomeConnectionState {
    Connected,
    Connecting,
    NotAnswering,

    /** The person stopped This phone's OpenCode: its own state, not a failure. */
    Stopped,
}

/** The pill's words: the server new conversations start on, and how it answers now. */
public data class HomeConnectionUi(val server: String, val state: HomeConnectionState) {
    public companion object {
        /**
         * From the home's sources: the server still opening (Connecting, or Not answering when it failed), else the
         * main source (Not answering while it is unreachable). Null when nothing is saved yet.
         */
        public fun of(extra: ChatsHomeExtraState): HomeConnectionUi? {
            extra.opening?.let { opening ->
                return HomeConnectionUi(
                    opening.serverName,
                    when {
                        opening.phase == ChatsOpeningPhase.Failed && opening.phoneOff -> HomeConnectionState.Stopped
                        opening.phase == ChatsOpeningPhase.Failed -> HomeConnectionState.NotAnswering
                        else -> HomeConnectionState.Connecting
                    },
                )
            }
            val servers = extra.sources.filterNot { it.agents }
            val main = servers.firstOrNull { it.main } ?: servers.firstOrNull() ?: return null
            return HomeConnectionUi(
                main.name,
                when {
                    main.stoppedByPerson -> HomeConnectionState.Stopped
                    main.unreachable -> HomeConnectionState.NotAnswering
                    else -> HomeConnectionState.Connected
                },
            )
        }
    }
}

/** Filters the person chose. Value equality. */
public data class ChatsFilters(
    val projectDirectory: String? = null,
    val running: Boolean = false,
    val needsYou: Boolean = false,
    val query: String = "",
    val identities: ImmutableSet<String>? = null,
    val otherFolders: Boolean = false,
) {
    val any: Boolean
        get() =
            projectDirectory != null ||
                otherFolders ||
                running ||
                needsYou ||
                query.isNotBlank() ||
                identities != null
}

/**
 * The Conversations home (ChatsRoute.Home). No bottom bar: the gear is the way to Settings
 * (B-NAV-037).
 */
public data class ChatsUi(
    val phase: ChatsPhase = ChatsPhase.Opening,
    val nowMs: Long = 0,
    /**
     * Rows lead with their agent's tile only when the home lists more than one agent: one agent's mark on every row
     * says nothing (P-021; Flutter rows have none).
     */
    val showAgents: Boolean = false,
    /** A1 "Right now": every conversation that is working or needs the person, never capped; needs you first. */
    val rightNow: ImmutableList<ConversationRowUi> = persistentListOf(),
    /** A1 "Recent": the [ChatsState.RECENT_ROWS] latest of the rest, newest first. */
    val recent: ImmutableList<ConversationRowUi> = persistentListOf(),
    /**
     * The rest after [recent], newest first. Shown only where the list stands beside a conversation (big screens),
     * where the list is the way between conversations and All conversations is not offered a second time.
     */
    val earlier: ImmutableList<ConversationRowUi> = persistentListOf(),
    /** The rows name their project (a dot and its name) only when the shown list spans more than one. */
    val showProjects: Boolean = false,
    /** Conversations working now among those the filters let through ("Running 2"). */
    val runningShown: Int = 0,
    val needsYou: Int = 0,
    val running: Int = 0,
    val projects: ImmutableList<ProjectChipUi> = persistentListOf(),
    val filters: ChatsFilters = ChatsFilters(),
    val brief: BriefUi? = null,
    /** Connections whose rows did not all load, named in one quiet line. */
    val incomplete: ImmutableList<String> = persistentListOf(),
    val settingsAvailable: Boolean = false,
    /** A newer app release waits (the Flutter gear dot): the bar offers Update. */
    val updateReady: Boolean = false,
    /** The phone's OpenCode refresh or the agents' helper install, held, running or failed; null when nothing is. */
    val download: HomeDownloadFact? = null,
    /** The mobile-data ask is open for this download (opened only from the line's action). */
    val downloadAsk: HomeDownloadKind? = null,
    /** "Updates for your agents": the sheet, Home's Review line and a removal that did not happen. */
    val agentUpdates: AgentUpdateHomeUi = AgentUpdateHomeUi(),
    val projectChoices: ImmutableList<ProjectSummary> = persistentListOf(),
    /** This phone's storage access for the projects sheet's Phone storage row; null: not offered. */
    val phoneStorage: PhoneStorageAccess? = null,
    val projectNeedsYou: ImmutableSet<String> = persistentSetOf(),
    /** G4: kind and git facts of [projectChoices] by directory (glyph and "Git" pill); absent = plain folder. */
    val projectFacts: kotlinx.collections.immutable.ImmutableMap<String, HomeProjectFacts> =
        kotlinx.collections.immutable.persistentMapOf(),
    val allCount: Int = 0,
    /**
     * P5: what the list's "All conversations" row counts when it opens that page narrowed ([ChatsState.allFilter]: the
     * chosen project, else Running), so the number is what the page shows; null when it opens the whole list, and the
     * row counts [allCount].
     */
    val shownCount: Int? = null,
    val otherFoldersCount: Int = 0,
    val otherFoldersSelected: Boolean = false,
    val sheet: ChatsHomeSheet? = null,
    val home: ChatsHomeExtraState = ChatsHomeExtraState(),
    val inbox: ImmutableList<ConversationRowUi> = persistentListOf(),
    val finished: ImmutableList<ConversationRowUi> = persistentListOf(),
    val confirmWatched: ChatsWatchedRequestUi? = null,
    val answering: ImmutableSet<String> = persistentSetOf(),
    val answerFailure: io.github.eslamasabry.oc.core.common.Failure? = null,
    /** Row keys whose server can archive them (OpenCode conversations on a server with `sessionArchive`). */
    val archivable: ImmutableSet<String> = persistentSetOf(),
    /** The one Undo offer after an archive; [ArchiveUndoUi.id] restarts the bar's window. */
    val archiveUndo: ArchiveUndoUi? = null,
    val archiveFailure: io.github.eslamasabry.oc.core.common.Failure? = null,
    /** N-30: which row act [archiveFailure] belongs to (archive, delete or pin), for its words. */
    val archiveFailureAct: RowActFailure = RowActFailure.Archive,
    /** Row keys whose server can rename them: OpenCode conversations on a live connection (N-30). */
    val renamable: ImmutableSet<String> = persistentSetOf(),
    /** N-30: row keys whose server deletes them. */
    val deletable: ImmutableSet<String> = persistentSetOf(),
    /** Row keys whose server makes a share link (`capabilities.sessionShare`): only they are offered Share. */
    val shareable: ImmutableSet<String> = persistentSetOf(),
    /** N-30: row keys that can be pinned on this phone, and those pinned now. */
    val pinnable: ImmutableSet<String> = persistentSetOf(),
    val pinned: ImmutableSet<String> = persistentSetOf(),
    /** True where a running row's menu can Stop it (the app bound the chat's own stop path). */
    val stoppable: Boolean = false,
    /** The rename dialog (N-30: Rename from the row menu), or null. */
    val renaming: RenameUi? = null,
    val renameFailure: io.github.eslamasabry.oc.core.common.Failure? = null,
    /** B-162: today's tightest usage limit for the Usage row's line; null = the row says only "Usage". */
    val usage: HomeUsageLimit? = null,
    /** The server switcher's rows, and the switch in flight (F: lib/ui/widgets/server_switcher_sheet.dart). */
    val switcher: ServerSwitcherUi = ServerSwitcherUi(),
    /** A pull to refresh is reading the list again. */
    val refreshing: Boolean = false,
    /**
     * New conversation was tapped while the server it starts on is still opening or not answering: the home says so
     * and offers the way forward instead of doing nothing. Clears itself once that server answers.
     */
    val newBlocked: Boolean = false,
    /**
     * Cold start: New conversation was tapped while the server it starts on is still opening. The tap is kept: New
     * conversation opens by itself, once, the moment that server answers, while the person is still on the home; the
     * home says so meanwhile, and Cancel (or any other tap or page) drops it.
     */
    val newWaiting: Boolean = false,
    /** Row keys whose waiting permission can be answered Always allow (its server keeps the grant). */
    val alwaysAllowable: ImmutableSet<String> = persistentSetOf(),
    /** The row whose Always allow waits on its confirm, or null. */
    val confirmAlways: ConversationRowUi? = null,
    /**
     * H1: permission answers waiting out their 3 s undo window, by request id. The row shows the held word and Undo
     * instead of the answers (F: chats_host.dart:236-246).
     */
    val held: kotlinx.collections.immutable.ImmutableMap<String, HomeHeldReply> =
        kotlinx.collections.immutable.persistentMapOf(),
    /** H1: question answers inside their undo window, by request id, with the words the person chose. */
    val heldQuestions: kotlinx.collections.immutable.ImmutableMap<String, String> =
        kotlinx.collections.immutable.persistentMapOf(),
    /** H1: question requests whose answer the server did not take; the row says so and offers Try again. */
    val refusedQuestions: ImmutableSet<String> = persistentSetOf(),
    /** H1: question answers on their way to the server (after the undo window). */
    val sendingQuestions: ImmutableSet<String> = persistentSetOf(),
    /**
     * H3: set when no connection can list across projects: the one project the list shows. The projects chip names
     * it ([projectChipName]); there is no separate notice (Flutter's "This server can't list all projects" line was
     * dropped on purpose, owner 2026-11-11: the person cannot act on it).
     */
    val onlyProject: String? = null,
    /** G6: the phone agents' notices (signed out, stopped, plan limit, restart). */
    val agentNotices: HomeAgentNotices = HomeAgentNotices(),
    /** P14: a row's Details, shown over the home (the person asked about the row, not to open it); null = closed. */
    val rowDetails: RowDetailsUi? = null,
) {
    /**
     * The project the projects chip names, or null for "All projects" / "Other folders". A chosen project names itself;
     * with no choice, a source that can only list one project names that one, so the chip never says "All projects"
     * over a list limited to one (owner 2026-11-11).
     */
    val projectChipName: String?
        get() =
            when {
                otherFoldersSelected -> null
                filters.projectDirectory != null ->
                    projectChoices.firstOrNull { it.directory == filters.projectDirectory }?.name
                        ?: filters.projectDirectory.trimEnd('/').substringAfterLast('/')
                else -> onlyProject
            }

    /** The server pill's words; null before anything is saved. */
    val connection: HomeConnectionUi?
        get() = HomeConnectionUi.of(home)

    /** A computer is saved (not only this phone): the first-run page then skips "Connect a computer". */
    val hasComputer: Boolean
        get() = home.sources.any { !it.onThisPhone }
}

/**
 * P14 (F: lib/ui/widgets/session_menu.dart:42-48, Details does not need the open conversation): what the list knows of
 * one conversation, shown in a sheet over the home. Each fact is null when the list does not know it, and its line is
 * then left out (no "Not reported yet" on a conversation that was never opened).
 */
public data class RowDetailsUi(
    val key: String,
    val title: RowTitle,
    val server: String?,
    val project: String?,
    val directory: String?,
    val agent: String?,
    val branch: String?,
) {
    public companion object {
        /** [row]'s facts; its server named as the home's sources name it, else as the row does. */
        public fun of(row: ConversationRowUi, sources: List<ChatsListSourceUi>): RowDetailsUi =
            RowDetailsUi(
                key = row.key,
                title = row.title,
                server = sources.firstOrNull { it.profile == row.ref.profileId }?.name?.takeIf { it.isNotBlank() } ?: row.server,
                project = row.project.takeIf { it.isNotBlank() },
                directory = row.directory,
                agent = row.agentName,
                branch = row.branch,
            )
    }
}

/** The conversation just archived (or, with [deleted], deleted), waiting out its undo window. */
public data class ArchiveUndoUi(val id: Int, val title: RowTitle, val deleted: Boolean = false)

/** N-30: the row act a home failure notice speaks for. */
public enum class RowActFailure { Archive, Delete, Pin }

/**
 * What a list row's menu does beyond Open and Archive (Flutter global-sessions row menu). Each
 * opens the conversation's own page and runs the same act the conversation menu runs, so there is
 * one path to the server for each.
 */
public enum class RowAct(internal val headerAction: String?) {
    Details("Details"),
    Share("Share"),
    /** "Copy handoff": the command that resumes it on a computer. */
    CopyHandoff("ContinueOnComputer"),
    /** "Open related": the parent and sub-agent conversations. */
    OpenRelated(null),
}

/** Opens [ref] for [act]; shared by the home list and All conversations. */
internal fun io.github.eslamasabry.oc.ui.routes.AppNavigator.openRowAct(
    ref: ConversationRef,
    act: RowAct,
) {
    val name = act.headerAction
    if (name == null) open(io.github.eslamasabry.oc.ui.routes.SessionRelationsRoute(ref))
    else open(io.github.eslamasabry.oc.ui.routes.ChatRoute(ref, thenAction = name))
}

/** Methods are intents, never widget names (ADR §9.1). */
public interface ChatsActions {
    /** A row's menu act other than Open and Archive; no-op where the list cannot offer it. */
    public fun rowAct(row: ConversationRowUi, act: RowAct) {}

    /** Closes a row's Details ([ChatsUi.rowDetails]). */
    public fun closeRowDetails() {}

    public fun answerPermission(row: ConversationRowUi, allow: Boolean) {}

    /** H1: takes back a permission answer still inside its undo window; nothing was sent. */
    public fun undoAnswer(row: ConversationRowUi) {}

    /**
     * H1: answers the row's waiting question with [answers] (one list per prompt). Held [ANSWER_HOLD_MS] with Undo,
     * then sent through the conversation's own requests engine. [shown] is the words the held row repeats.
     */
    public fun answerQuestion(row: ConversationRowUi, answers: List<List<String>>, shown: String) {}

    /** H1: resend the question answer the server did not take. */
    public fun retryQuestion(row: ConversationRowUi) {}

    /** H1: a question or form that is answered in the conversation: opens it. */
    public fun openRequest(row: ConversationRowUi) {}

    /** H3: "Try again" on the list's quiet line: asks every connection that did not answer, then reads the list. */
    public fun retryList() {}

    /** G6: a home agent notice's action (Sign in to {agent}, Resume {agent}): the Agents page, where it is done. */
    public fun openAgents() {}

    /** A plan-limit line's action: that agent's own page, where its plan and usage are. */
    public fun openAgent(agentId: String) {}

    /** Always allow on a row's waiting permission: asks first ([ChatsUi.confirmAlways]), as Flutter's list does. */
    public fun askAlwaysAllow(row: ConversationRowUi) {}

    /** The confirm said yes: answer the request Always allow. */
    public fun confirmAlwaysAllow() {}

    public fun cancelAlwaysAllow() {}

    /** Pull to refresh: read every source of the list again (Flutter KitRefresh → refreshChatFeed). */
    public fun refreshList() {}
    public fun openInbox() {}

    public fun openConversation(ref: ConversationRef)

    /** Hides the row at once and archives it when the undo window ends; one offer at a time. */
    public fun archive(row: ConversationRowUi) {}

    /** Brings the row back and cancels its archive. */
    public fun undoArchive() {}

    /** The undo window ended (or another offer replaced it): send the archive now. */
    public fun commitArchive() {}

    public fun dismissArchiveFailure() {}

    /** Opens the rename dialog for [row]; no-op where its server cannot rename. */
    public fun rename(row: ConversationRowUi) {}

    /** The dialog's answer: the new title, or null when the person cancelled. */
    public fun finishRename(title: String?) {}

    public fun dismissRenameFailure() {}

    /** N-30: hides the row at once and deletes it when the undo window ends (the same window as archive). */
    public fun delete(row: ConversationRowUi) {}

    /** N-30: pins or unpins the row's conversation on this phone (the same pins as All conversations). */
    public fun togglePin(row: ConversationRowUi) {}

    /** Stops the running conversation of [row] by the chat's own stop path; no-op where none is bound. */
    public fun stopRow(row: ConversationRowUi) {}

    public fun newConversation()

    /** Closes the notice [ChatsUi.newBlocked] shows, and drops a kept New conversation tap ([ChatsUi.newWaiting]). */
    public fun dismissNewBlocked() {}

    /** The opening card's Start, when this phone's OpenCode was stopped by the person. */
    public fun startOpeningPhoneServer() {}

    public fun openSettings()

    /** Opens the Updates page (only offered while [ChatsUi.updateReady]). */
    public fun openUpdate() {}

    /** The line's action: opens the mobile-data ask for the waiting download, or starts a failed one again. */
    public fun actOnDownload() {}

    /** Opens the page that shows the update that runs on its own (the phone's setup job and its progress). */
    public fun openProgress() {}

    /** The ask's Download now: that one download runs on this network, once. */
    public fun downloadNow() {}

    /** The ask's Wait for Wi-Fi: closes it; the hold stays. */
    public fun waitForWifi() {}

    /** The agents' update sheet and Home's line about it; none by default (Home's entry joins the sheet's own). */
    public val agentUpdates: AgentUpdateActions
        get() = NoAgentUpdateActions

    public fun search(query: String)

    public fun toggleRunning()

    public fun toggleNeedsYou()

    /** Filters to [directory]; the same project again clears the filter. */
    public fun chooseProject(directory: String)

    public fun clearFilters()

    public fun dismissBrief(shown: ReturnBrief)

    public fun showBriefOverflow(shown: BriefUi)

    public fun showAll()

    /** B-162: the Usage page (the quiet row at the end of the list). */
    public fun openUsage() {}

    /** Search conversations across the server (unit P12-SEARCH-USAGE). */
    public fun openSearch() {}

    /**
     * The Projects page (P12): New project, Open a folder, Opened before, then the server's
     * projects.
     */
    public fun openAttention() {}

    public fun openProjects()

    public fun showProjectChoices() {}

    public fun showSources() {}

    public fun showInbox() {}

    public fun closeHomeSheet() {}

    public fun allProjects() {}

    public fun otherFolders() {}

    public fun showSource(
        profile: io.github.eslamasabry.oc.core.common.ids.ProfileId,
        shown: Boolean,
    ) {}

    public fun retrySource(profile: io.github.eslamasabry.oc.core.common.ids.ProfileId) {}

    /** "Start OpenCode" on the line that says the person stopped This phone's OpenCode. */
    public fun startPhoneServer(profile: io.github.eslamasabry.oc.core.common.ids.ProfileId) {}

    public fun retryOpening() {}

    public fun openServers() {}

    /** The server pill: the one-tap switcher sheet. */
    public fun openServerSwitcher() {}

    /** A switcher row: switch to [profile] (the one in use only closes the sheet). */
    public fun switchServer(profile: io.github.eslamasabry.oc.core.common.ids.ProfileId) {}

    /** The in-use server's "Disconnect from <name>", after the person confirmed it. */
    public fun disconnectServer(profile: io.github.eslamasabry.oc.core.common.ids.ProfileId) {}

    /** The opening-failure card's "Restart phone server", after the person confirmed it. */
    public fun restartOpeningPhoneServer() {}

    /** The switcher's "Add a server". */
    public fun addServer() {}

    /** The in-use row's menu: that server's own settings. */
    public fun serverSettings(profile: io.github.eslamasabry.oc.core.common.ids.ProfileId) {}

    /** Edit the sign-in (password or token) of the server that is failing to open, inline in its form. */
    public fun editOpeningServer() {}

    /** The opening-failure card's "Set up Tailscale" (the address is a Tailscale one and nothing answered). */
    public fun openTailscale() {}

    /**
     * The switcher's Allow once on another server's single waiting command: held a few seconds so a slip can be
     * undone, then sent (F: DelayedAnswers, 3 s).
     */
    public fun allowSwitcherRequest(
        ref: io.github.eslamasabry.oc.core.common.ids.ConversationRef,
        requestId: String,
    ) {}

    /** Undo for an Allow once that is still held. */
    public fun undoSwitcherRequest(requestId: String) {}

    /** The switcher's Open on a waiting request: that conversation, where the full card lives. */
    public fun openSwitcherRequest(ref: io.github.eslamasabry.oc.core.common.ids.ConversationRef) {}
    /** First run: add a computer (the server form). */
    public fun connectComputer() {}

    /** First run: the offline example conversation. */
    public fun openDemo() {}

    public fun openFilterProject() {}

    /** The projects sheet's Phone storage row without access: opens Android's page for it. */
    public fun requestPhoneStorage() {}

    /** The projects sheet's Phone storage row with access: This phone's folder browser, on This phone's server. */
    public fun browsePhoneStorage() {}

    public fun finishFilterProject(directory: String?) {}

    public fun showMonitoring() {}

    public fun setWatched(
        profile: io.github.eslamasabry.oc.core.common.ids.ProfileId,
        enabled: Boolean,
    ) {}

    public fun refreshWatched() {}

    public fun openWatched(key: String) {}

    public fun confirmWatched() {}

    public fun dismissWatched() {}
}

/** P2 proof page for ChatRoute until :feature:chat installs the real one. */
public data class ChatPreviewUi(
    val ref: ConversationRef,
    val title: String,
    val lines: ImmutableList<String>,
)

public interface ChatPreviewActions {
    public fun back()
}
