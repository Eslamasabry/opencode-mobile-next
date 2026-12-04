package io.github.eslamasabry.oc.feature.agents.hub

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.Redacted
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.label
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.agents.account.AgentAccountController
import io.github.eslamasabry.oc.engine.agents.check.PhoneCheckFailure
import kotlin.time.Clock
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The Agents hub's logic (no Compose, no platform types). One tap admits one operation; a failed
 * step never navigates or retries on its own. A computer is saved only when the person taps Save —
 * the check alone saves nothing (Flutter `probePaseoConnection` then save).
 */
public class AgentsPresenter(
    private val scope: CoroutineScope,
    private val computers: AgentComputers,
    private val phone: PhoneAgents,
    private val onBack: () -> Unit,
    private val openChat: (ConversationRef) -> Unit,
    private val openComputerPage: (ProfileId) -> Unit = {},
    private val phoneHost: PhoneAgentHostStarter? = null,
    private val checker: PhoneAgentChecker? = null,
    private val accounts: AgentAccounts? = null,
    private val clock: Clock? = null,
    private val drafts: AgentHandoffDrafts? = null,
    /** Opens New conversation on the phone's server with an agent chosen (profile null = the form picks its server). */
    private val openNewChat: (ProfileId?, String) -> Unit = { _, _ -> },
    /** Opens the agent's sign-in page on the phone's runtime owner. */
    private val openSignIn: (ProfileId, String) -> Unit = { _, _ -> },
) : AgentsActions {
    private val local = MutableStateFlow(AgentsUi(helperOffered = phoneHost != null))

    /** The running helper connection, the installed agents it was last tried for, and a wish to run once more. */
    private var connectJob: Job? = null
    private var triedFor: Set<String> = emptySet()
    private var restartedStopped = false
    private var connectAgain = false

    /** The one automatic retry of a start that did not start is spent; a start that connects earns it back. */
    /** Automatic retries of a start that did not start, spent in [START_RETRY_MS] order; a start that connects resets it. */
    private var startRetries = 0
    private var startRetryJob: Job? = null
    private var followJob: Job? = null

    /** The agent whose running install the page is following, to notice an install that ends with no result. */
    private var followed: String? = null
    private var readJob: Job? = null
    private var phoneRead: Job? = null
    private var readPhoneAgain = false

    /** Counts the page's real steps; a read that ends after a newer step began leaves that step's notice alone. */
    private var steps = 0
    private var starting: Job? = null

    init {
        refreshPhone()
        // Phone agents connect on their own, as in Flutter: when the page opens with an agent installed, and again when
        // another agent finishes installing. Nothing is tried, and so nothing fails, while no agent is installed.
        if (phoneHost != null) scope.launch { phone.state.collect(::connectWhenInstalled) }
        // No Refresh button: while an agent installs, its tile follows the install on its own.
        scope.launch { phone.state.collect(::followInstall) }
    }

    private fun installing(phoneState: PhoneAgentsState): Boolean =
        phoneState.installation?.phase == PhoneAgentInstallPhase.Installing

    /**
     * Reads a running install every [INSTALL_FOLLOW_MS] until it ends (done, failed, interrupted, or its job gone:
     * each of those leaves its own answer on the tile). When no new step or byte arrives for [INSTALL_QUIET_MS] the
     * tile says it is still working, so a long quiet step (a package download inside the phone's Linux) never reads as
     * stuck.
     */
    private fun followInstall(phoneState: PhoneAgentsState) {
        if (!installing(phoneState)) {
            followed?.let { id ->
                followed = null
                noteLostInstall(id, phoneState)
            }
            if (local.value.installQuiet) local.update { it.copy(installQuiet = false) }
            return
        }
        val id = phoneState.installation?.id
        followed = id
        if (local.value.lostInstall == id) local.update { it.copy(lostInstall = null) }
        if (followJob?.isActive == true) return
        followJob =
            scope.launch {
                var mark = progressMark(phone.state.value)
                var quietFor = 0L
                while (installing(phone.state.value)) {
                    delay(INSTALL_FOLLOW_MS)
                    phone.refresh()
                    val now = progressMark(phone.state.value)
                    if (now != mark) {
                        mark = now
                        quietFor = 0L
                    } else {
                        quietFor += INSTALL_FOLLOW_MS
                    }
                    val quiet = quietFor >= INSTALL_QUIET_MS && installing(phone.state.value)
                    if (local.value.installQuiet != quiet) local.update { it.copy(installQuiet = quiet) }
                }
                local.update { it.copy(installQuiet = false) }
            }
    }

    /**
     * The install of [id] stopped running. A result (done, failed, interrupted) speaks for itself, and an agent that
     * now reads installed needs no word; an install that left nothing while its agent is still not installed would go
     * back to a plain "Not installed" without a sign, so the page keeps it as interrupted until Try again or Dismiss.
     */
    private fun noteLostInstall(id: String, phoneState: PhoneAgentsState) {
        if (phoneState.installation?.id == id) return
        val row = phoneState.agents.firstOrNull { it.id == id } ?: return
        if (row.status != PhoneAgentStatus.NotInstalled) return
        local.update { it.copy(lostInstall = id) }
    }

    /** What moves while an install works: its agent, its step and its counted bytes. */
    private fun progressMark(phoneState: PhoneAgentsState): Triple<String, PhoneAgentInstallStep?, Long?>? =
        phoneState.installation?.let { Triple(it.id, it.step, it.doneBytes) }

    override fun selectTab(tab: AgentsTab) {
        local.update { it.copy(tab = tab) }
        if (tab == AgentsTab.Computers) readComputers(force = false)
    }

    override fun pullRefresh() {
        if (local.value.refreshing) return
        local.update { it.copy(refreshing = true) }
        scope.launch {
            try {
                phone.refresh()
                if (local.value.tab == AgentsTab.Computers) readComputers(force = true)?.join()
            } finally {
                local.update { it.copy(refreshing = false) }
            }
        }
    }

    override fun newPhoneConversation(agent: String) {
        if (phone.state.value.agents.none { it.id == agent }) return
        local.update { it.copy(sheetAgent = null) }
        openNewChat(phone.state.value.owner, agent)
    }

    /** Reads each computer's ready agents (not the phone's own helper profile), without blocking the page. */
    private fun readComputers(force: Boolean): Job? {
        if (readJob?.isActive == true) return readJob
        val phoneProfile = phone.state.value.conversations
        val targets =
            computers.computers.value.filter {
                it.id != phoneProfile && (force || it.id !in local.value.ready)
            }
        if (targets.isEmpty()) return null
        readJob =
            scope.launch {
                for (computer in targets) {
                    when (val result = computers.agents(computer.id)) {
                        is Outcome.Ok ->
                            local.update {
                                it.copy(
                                    ready = (it.ready + (computer.id to result.value)).toPersistentMap(),
                                    unreadComputers = (it.unreadComputers - computer.id).toPersistentSet(),
                                )
                            }
                        is Outcome.Failed ->
                            local.update { it.copy(unreadComputers = (it.unreadComputers + computer.id).toPersistentSet()) }
                    }
                }
            }
        return readJob
    }

    public val state: StateFlow<AgentsUi> =
        combine(local, computers.computers, phone.state) { own, saved, phoneState ->
                // The helper connected another way since the page's own start failed (New conversation starts it
                // too): the failure line would contradict it, so it goes.
                val live = saved.any { it.id == phoneState.conversations && it.connected }
                own.copy(
                    computers = saved,
                    // While the page is starting the helper the recorded stop is already being answered.
                    phone =
                        phoneState
                            .withoutStaleStop(own.helperConnectFailed || own.helperConnecting)
                            .withLostInstall(own.lostInstall),
                    helperConnectFailed = own.helperConnectFailed && !live,
                    helperConnectFailure = if (own.helperConnectFailed && !live) own.helperConnectFailure else null,
                )
            }
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                local.value.copy(computers = computers.computers.value, phone = phone.state.value),
            )

    /** An install that ended with no result reads as interrupted, while nothing else is shown for the install. */
    private fun PhoneAgentsState.withLostInstall(id: String?): PhoneAgentsState =
        if (
            id == null ||
                installation != null ||
                agents.none { it.id == id && it.status == PhoneAgentStatus.NotInstalled }
        )
            this
        else
            copy(
                installation =
                    PhoneAgentInstallation(
                        id,
                        PhoneAgentInstallPhase.Interrupted,
                        null,
                        failure = PhoneAgentInstallFailure.Interrupted,
                    )
            )

    /**
     * "The helper stopped" is a saved record of an earlier exit. Once a start after it failed, the page names that
     * failure instead (Flutter showed the record only while no helper ran and nothing newer had happened).
     */
    private fun PhoneAgentsState.withoutStaleStop(startFailed: Boolean): PhoneAgentsState =
        if (startFailed && (helperStoppedUnexpectedly || helperMayHaveBeenStoppedByAndroid))
            copy(helperStoppedUnexpectedly = false, helperMayHaveBeenStoppedByAndroid = false)
        else this

    private var accountController: AgentAccountController? = null
    private var accountCollection: Job? = null
    private var accountGeneration = 0
    private var draftGeneration = 0

    init {
        drafts?.let { source ->
            scope.launch {
                source.sources.collect { targets ->
                    local.update { it.copy(draftSources = targets) }
                    val selected = local.value.draftSource
                    if (selected != null && targets.none { it.id == selected.id }) closeDrafts()
                }
            }
        }
        accounts?.let { source ->
            scope.launch {
                source.accounts.collect { targets ->
                    local.update { it.copy(accounts = targets) }
                    val selected = local.value.accountTarget
                    if (selected != null && targets.none { it.id == selected.id }) closeAccount()
                }
            }
        }
    }

    override fun back() {
        when {
            local.value.sheetAgent != null -> closeAgent()
            local.value.installingAgent != null -> dismissInstall()
            local.value.draftSource != null -> closeDrafts()
            local.value.accountTarget != null -> closeAccount()
            else -> onBack()
        }
    }

    override fun openAccount(id: ProfileId) {
        val source = accounts ?: return
        val time = clock ?: return
        val target = source.accounts.value.firstOrNull { it.id == id } ?: return
        closeAccount()
        val generation = ++accountGeneration
        local.update {
            it.copy(accountTarget = target, accountOpening = true, accountFailed = false)
        }
        scope.launch {
            when (val opened = source.open(id)) {
                is Outcome.Failed ->
                    if (generation == accountGeneration) {
                        local.update { it.copy(accountOpening = false, accountFailed = true) }
                    }
                is Outcome.Ok -> {
                    if (generation != accountGeneration) {
                        opened.value.close()
                        return@launch
                    }
                    val controller = AgentAccountController(opened.value, scope, time)
                    accountController = controller
                    accountCollection = scope.launch {
                        controller.state.collect { panel ->
                            if (generation == accountGeneration)
                                local.update {
                                    it.copy(accountPanel = panel, accountOpening = false)
                                }
                        }
                    }
                    controller.refresh()
                }
            }
        }
    }

    override fun closeAccount() {
        ++accountGeneration
        accountController?.close()
        accountController = null
        accountCollection?.cancel()
        accountCollection = null
        local.update {
            it.copy(
                accountTarget = null,
                accountPanel = null,
                accountOpening = false,
                accountFailed = false,
            )
        }
    }

    override fun refreshAccount() {
        val controller = accountController ?: return
        scope.launch { controller.refresh() }
    }

    override fun signInAccount() {
        val controller = accountController ?: return
        scope.launch { controller.signIn() }
    }

    override fun cancelAccountSignIn() {
        val controller = accountController ?: return
        scope.launch { controller.cancel() }
    }

    override fun openAccountSignIn() {
        val code = accountController?.state?.value?.deviceCode ?: return
        val source = accounts ?: return
        val generation = accountGeneration
        scope.launch {
            if (
                generation != accountGeneration ||
                    accountController?.state?.value?.deviceCode !== code
            )
                return@launch
            val result = source.openSignIn(code.verificationUrl)
            if (generation == accountGeneration && result is Outcome.Failed) {
                local.update { it.copy(accountFailed = true) }
            }
        }
    }

    public fun close() {
        closeAccount()
        closeDrafts()
    }

    override fun openDrafts(id: ProfileId) {
        val source = drafts ?: return
        val target = source.sources.value.firstOrNull { it.id == id } ?: return
        closeDrafts()
        val generation = ++draftGeneration
        local.update { it.copy(draftSource = target, draftLoading = true) }
        scope.launch {
            val result = source.conversations(id)
            if (generation != draftGeneration) return@launch
            when (result) {
                is Outcome.Ok ->
                    local.update {
                        it.copy(draftConversations = result.value, draftLoading = false)
                    }
                is Outcome.Failed ->
                    local.update { it.copy(draftFailed = true, draftLoading = false) }
            }
        }
    }

    override fun closeDrafts() {
        ++draftGeneration
        local.update {
            it.copy(
                draftSource = null,
                draftConversations = kotlinx.collections.immutable.persistentListOf(),
                draftRecord = null,
                draftLoading = false,
                draftFailed = false,
                draftTooLarge = false,
                draftCopied = false,
            )
        }
    }

    override fun prepareDraft(id: SessionId) {
        val source = drafts ?: return
        val target = local.value.draftSource ?: return
        if (local.value.draftLoading || local.value.draftConversations.none { it.id == id }) return
        val generation = ++draftGeneration
        local.update {
            it.copy(
                draftLoading = true,
                draftRecord = null,
                draftCopied = false,
                draftFailed = false,
                draftTooLarge = false,
            )
        }
        scope.launch {
            val result = source.prepare(target.id, id)
            if (generation != draftGeneration) return@launch
            when (result) {
                is Outcome.Ok ->
                    local.update { it.copy(draftRecord = result.value, draftLoading = false) }
                is Outcome.Failed -> {
                    val failure = result.failure
                    val oversized =
                        failure is Failure.Rejected &&
                            failure.status == 413 &&
                            failure.tag?.raw == "handoff_record_too_large"
                    local.update {
                        it.copy(
                            draftFailed = !oversized,
                            draftTooLarge = oversized,
                            draftLoading = false,
                        )
                    }
                }
            }
        }
    }

    override fun copyDraft() {
        val record = local.value.draftRecord ?: return
        val copied = drafts?.copy(record.markdown) == true
        local.update { it.copy(draftCopied = copied, draftFailed = !copied) }
    }

    override fun selectComputerKind(kind: AgentComputerKind) {
        if (!local.value.busy)
            local.update { it.copy(computerKind = kind, check = null, issue = null) }
    }

    override fun startAdding() {
        local.update { it.copy(adding = true, check = null, issue = null) }
    }

    override fun cancelAdding() {
        if (local.value.busy) return
        local.update { it.copy(adding = false, check = null, issue = null) }
    }

    override fun edited() {
        if (local.value.check != null) local.update { it.copy(check = null) }
    }

    override fun check(address: String, password: String, folder: String): Unit = operation {
        when (
            val result =
                computers.check(address.trim(), password, folder.trim(), local.value.computerKind)
        ) {
            is Outcome.Ok -> local.update { it.copy(check = result.value) }
            is Outcome.Failed -> failed(AgentsIssue.CheckFailed, result.failure)
        }
    }

    override fun add(name: String, address: String, password: String, folder: String): Unit =
        operation {
            when (
                val result =
                    computers.add(
                        name.trim(),
                        address.trim(),
                        password,
                        folder.trim(),
                        local.value.computerKind,
                    )
            ) {
                is Outcome.Ok -> {
                    val ready = (local.value.check as? ComputerCheck.Ready)?.agents
                    local.update {
                        it.copy(
                            adding = false,
                            check = null,
                            savedGeneration = it.savedGeneration + 1,
                            issue = AgentsProblem(AgentsIssue.Added),
                            ready =
                                if (ready != null)
                                    (it.ready + (result.value to ready)).toPersistentMap()
                                else it.ready,
                        )
                    }
                }
                is Outcome.Failed -> failed(AgentsIssue.AddFailed, result.failure)
            }
        }

    override fun checkPhoneAgents(): Unit = operation {
        val result = phone.refresh()
        if (result is Outcome.Failed) failed(AgentsIssue.AgentsFailed, result.failure)
    }

    override fun readAgents(id: ProfileId): Unit = operation {
        when (val result = computers.agents(id)) {
            is Outcome.Ok ->
                local.update {
                    it.copy(ready = (it.ready + (id to result.value)).toPersistentMap())
                }
            is Outcome.Failed -> failed(AgentsIssue.AgentsFailed, result.failure)
        }
    }

    /**
     * A computer tile's New chat. Not an operation: the page's one-operation lock is held for as long as a phone step
     * waits for the phone (up to a minute while a read probes sign-ins), and New chat on a computer has nothing to do
     * with the phone, so a press there was dropped without a sign. One start at a time: a second press while the
     * first conversation is being made is the same wish, and the chat it makes opens.
     */
    override fun newConversation(id: ProfileId) {
        if (starting?.isActive == true) return
        local.update { it.copy(issue = null) }
        starting =
            scope.launch {
                when (val result = computers.newConversation(id)) {
                    is Outcome.Ok -> openChat(result.value)
                    is Outcome.Failed -> failed(AgentsIssue.StartFailed, result.failure)
                }
            }
    }

    override fun openComputer(id: ProfileId): Unit = openComputerPage(id)

    /**
     * The tile's Install opens the install review at once, also while another step runs: the review's Install then
     * shows that step working and starts nothing until it ends (a tap is never silently dropped).
     */
    override fun requestInstall(id: String) {
        val agent =
            phone.state.value.agents.firstOrNull {
                it.id == id &&
                    it.supportedInstallation &&
                    it.status == PhoneAgentStatus.NotInstalled
            } ?: return
        local.update { it.copy(installingAgent = agent, installIssue = null, installSpace = null, sheetAgent = null) }
        // The review says at once when this phone is short of space for the install (it reads no Linux, takes no lane).
        scope.launch {
            val space = phone.installSpace(id)
            local.update { if (it.installingAgent?.id == id) it.copy(installSpace = space) else it }
        }
    }

    /**
     * The tile's Sign in opens the agent's sign-in page. While another step runs (an install starting, a sign-out) the
     * agent's sheet opens instead, its Sign in showing that step working, so the tap answers at once and the person
     * signs in from there when it ends.
     */
    override fun signInPhone(id: String) {
        val owner = phone.state.value.owner ?: return
        if (phone.state.value.agents.none { it.id == id && it.signInAvailable }) return
        if (local.value.busy) {
            openAgent(id)
            return
        }
        local.update { it.copy(sheetAgent = null) }
        openSignIn(owner, id)
    }

    /** Closing the review changes nothing that runs: it always closes, a press in flight included. */
    override fun dismissInstall() {
        local.update { it.copy(installingAgent = null) }
    }

    override fun installPhone(id: String): Unit = operation {
        // Try again after a failed install is allowed even when the agent is partly there.
        val retrying = phone.state.value.installation?.let { it.id == id && it.phase != PhoneAgentInstallPhase.Installing } == true
        if (phone.state.value.agents.none { it.id == id && (it.installable || retrying) }) {
            // Not installable now (another install runs, or the agent is no longer missing): say why, never nothing.
            val busy = phone.state.value.installation?.phase == PhoneAgentInstallPhase.Installing
            local.update {
                it.copy(installIssue = if (busy) PhoneAgentInstallIssue.Busy else PhoneAgentInstallIssue.Unavailable)
            }
            return@operation
        }
        // Space is read again at the press: an install that cannot fit never starts, and the review says why.
        val space = phone.installSpace(id)
        if (space?.short == true) {
            local.update {
                it.copy(
                    installIssue = PhoneAgentInstallIssue.Space,
                    installSpace = if (it.installingAgent?.id == id) space else it.installSpace,
                )
            }
            return@operation
        }
        val answer =
            when (val started = phone.install(id)) {
                is Outcome.Ok -> started.value
                is Outcome.Failed ->
                    PhoneAgentInstallResult.Refused(PhoneAgentInstallIssue.Unavailable)
            }
        local.update {
            it.copy(
                installIssue = (answer as? PhoneAgentInstallResult.Refused)?.issue,
                // Only this agent's review closes: one opened for another agent meanwhile stays open.
                installingAgent =
                    if (answer == PhoneAgentInstallResult.Started && it.installingAgent?.id == id) null
                    else it.installingAgent,
            )
        }
    }

    /**
     * "Update the agent helper": the install that sets up the helper again, run for an agent that is already there (its
     * own steps are skipped when they are in place).
     */
    override fun updatePhoneHelper(): Unit = operation {
        val id = phoneInstalledAgents(phone.state.value).sorted().firstOrNull() ?: return@operation
        val answer =
            when (val started = phone.install(id)) {
                is Outcome.Ok -> started.value
                is Outcome.Failed -> PhoneAgentInstallResult.Refused(PhoneAgentInstallIssue.Unavailable)
            }
        local.update { it.copy(installIssue = (answer as? PhoneAgentInstallResult.Refused)?.issue) }
    }

    override fun dismissInstallResult(): Unit = operation {
        local.update { it.copy(lostInstall = null) }
        phone.dismissInstallResult()
        phone.refresh()
    }

    override fun cancelPhoneInstall(): Unit = operation {
        // A cancel the person asked for ends the install on purpose: not a lost one.
        followed = null
        when (phone.cancelInstall()) {
            is Outcome.Ok -> local.update { it.copy(installIssue = null) }
            is Outcome.Failed ->
                local.update { it.copy(installIssue = PhoneAgentInstallIssue.Unavailable) }
        }
    }

    /**
     * Reads this phone's agents again (the page opening, coming back to it, a server switch). A read, not an
     * operation: it never takes the page's one-operation lock. On a phone it probes every installed agent's sign-in,
     * which takes up to a minute while the helper does not answer, and while it held the lock every Install and
     * Sign in tap was dropped without a sign (owner 2026-11-11: "I had to press 4 times"). A read asked for while
     * one runs runs once more after it.
     */
    override fun refreshPhone() {
        // The page calls this each time it is shown (its resume effect): the moment to try a failed start once more.
        retryFailedStart()
        if (!local.value.busy) local.update { it.copy(issue = null) }
        if (phoneRead?.isActive == true) {
            readPhoneAgain = true
            return
        }
        phoneRead =
            scope.launch {
                do {
                    readPhoneAgain = false
                    val since = steps
                    when (phone.refresh()) {
                        is Outcome.Ok -> Unit
                        // A read runs beside the page's steps now: one that failed after a removal (or any step)
                        // began must not put "could not be read or removed" over that step's own answer.
                        is Outcome.Failed ->
                            if (since == steps && !local.value.busy)
                                local.update {
                                    it.copy(removal = PhoneAgentRemoval.Refused(PhoneAgentRemovalIssue.Unavailable))
                                }
                    }
                } while (readPhoneAgain)
            }
    }

    override fun requestPreviousVersion(id: String) {
        if (local.value.busy) return
        val agent =
            phone.state.value.agents.firstOrNull { it.id == id && it.previousVersionAvailable }
                ?: return
        local.update {
            it.copy(
                sheetAgent = null,
                revertingAgent = agent,
                previousVersionFailed = false,
                previousVersionRestored = false,
            )
        }
    }

    override fun cancelPreviousVersion() {
        if (!local.value.busy) local.update { it.copy(revertingAgent = null) }
    }

    override fun confirmPreviousVersion() {
        val agent = local.value.revertingAgent ?: return
        operation {
            local.update { it.copy(revertingAgent = null) }
            val result = phone.usePreviousVersion(agent.id)
            local.update {
                it.copy(
                    previousVersionFailed = result is Outcome.Failed,
                    previousVersionRestored = result is Outcome.Ok,
                )
            }
            // The helper stopped for the switch: phone agents connect again on their own.
            if (result is Outcome.Ok && connectable(phone.state.value)) connectHelper()
        }
    }

    override fun openAgent(id: String) {
        if (phone.state.value.agents.any { it.id == id }) local.update { it.copy(sheetAgent = id) }
    }

    override fun closeAgent() {
        local.update { it.copy(sheetAgent = null) }
    }

    /** "Try again" on the failure line: the same connection the page makes on its own. */
    override fun connectPhoneHelper() {
        if (phoneHost == null || !connectable(phone.state.value)) return
        connectHelper()
    }

    private fun connectWhenInstalled(phoneState: PhoneAgentsState) {
        if (!connectable(phoneState)) return
        val installed = phoneInstalledAgents(phoneState)
        if (triedFor.containsAll(installed)) {
            restartStoppedOnce(phoneState)
            return
        }
        triedFor = triedFor + installed
        connectHelper()
    }

    /**
     * The helper was connected and then stopped on its own (Android ended it): the page starts it again by itself,
     * once. A second stop is left to the notice's own "Start the agent helper", so a phone that keeps ending the
     * helper is never restarted in a loop.
     */
    private fun restartStoppedOnce(phoneState: PhoneAgentsState) {
        val stopped =
            phoneState.helperStoppedUnexpectedly ||
                phoneState.helperMayHaveBeenStoppedByAndroid ||
                phoneState.agents.any { it.status == PhoneAgentStatus.Stopped }
        if (!stopped || restartedStopped || connectJob?.isActive == true || local.value.helperConnectFailed) return
        restartedStopped = true
        connectHelper()
    }

    /**
     * "Resume {agent}": the person's own tap starts the helper again, whatever the page tried before (the one automatic
     * restart is spent or not, this is the way forward after it).
     */
    override fun resumePhoneAgent(id: String) {
        if (phoneHost == null || !connectable(phone.state.value)) return
        if (phone.state.value.agents.none { it.id == id && it.status == PhoneAgentStatus.Stopped }) return
        local.update { it.copy(sheetAgent = null) }
        connectHelper()
    }

    /**
     * "Check {agent}": the phone check for one agent that is not yet qualified. One check runs at a time; a failed one
     * names why (the sheet shows it) and the same act tries again. Nothing else on the page waits for it.
     */
    override fun checkPhoneAgent(id: String) {
        val run = checker ?: return
        if (phone.state.value.agents.none { it.id == id && it.status == PhoneAgentStatus.PhoneCheck }) return
        if (local.value.checkingAgent != null || local.value.busy) {
            // Another check or step runs: the agent's sheet answers the tap, its Check waiting until that ends.
            if (local.value.checkingAgent != id) openAgent(id)
            return
        }
        local.update { it.copy(checkingAgent = id, checkFailedAgent = null, checkFailure = null) }
        scope.launch {
            val answer =
                when (val result = run.check(id)) {
                    is Outcome.Ok -> result.value
                    is Outcome.Failed -> PhoneCheckFailure.Unavailable
                }
            local.update {
                it.copy(
                    checkingAgent = null,
                    checkFailedAgent = if (answer != null) id else null,
                    checkFailure = answer,
                )
            }
            phone.refresh()
            // The check started the helper: the conversations connect as they do after an install.
            if (answer == null && connectable(phone.state.value)) connectHelper()
        }
    }

    /**
     * The page's own start of the helper did not start: it starts it again by itself, after 10, 30 and 90 seconds
     * ([scheduleStartRetry]) or at once when the page is shown again, three times in all. The
     * phone's runtime refuses a helper start while another change of that runtime is under way, and that refusal passes
     * on its own: the start's admission ticket is taken before the start and checked again when the helper is launched
     * and tracked (BuiltinLinux captureAgentHostStart, withAgentHostStart, trackPrivateAgentService), and the app going
     * to the background and back, the phone server's own start (setServerWanted) or an idle resume still running
     * (tokenless admission needs the helper not idle-stopped; PhoneAgentHost refuses a second start while one runs)
     * makes it stale. Before, nothing but Try again started it again. After the third failure the warning and its
     * Try again stay; a helper that needs an update or a phone without its Linux is not retried.
     */
    private fun retryFailedStart() {
        val shown = local.value
        if (startRetries >= START_RETRY_MS.size || !shown.helperConnectFailed || connectJob?.isActive == true) return
        val failure = shown.helperConnectFailure as? Failure.Runtime ?: return
        if (failure.problem == RuntimeProblem.NotInstalled || failure.problem == RuntimeProblem.HelperUpdateRequired)
            return
        val phoneState = phone.state.value
        // Connected another way meanwhile (New conversation starts it too): nothing to retry.
        if (computers.computers.value.any { it.id == phoneState.conversations && it.connected }) return
        if (phoneHost == null || !connectable(phoneState)) return
        startRetryJob?.cancel()
        startRetries++
        connectHelper()
    }

    /** After a failed start: the next automatic try waits 10, 30, then 90 seconds; then only Try again. */
    private fun scheduleStartRetry() {
        if (startRetries >= START_RETRY_MS.size || startRetryJob?.isActive == true) return
        val wait = START_RETRY_MS[startRetries]
        startRetryJob =
            scope.launch {
                delay(wait)
                retryFailedStart()
            }
    }

    private fun connectable(phoneState: PhoneAgentsState): Boolean =
        phoneState.available && !phoneState.needsRestart && phoneInstalledAgents(phoneState).isNotEmpty()

    private fun connectHelper() {
        val host = phoneHost ?: return
        if (connectJob?.isActive == true) {
            connectAgain = true
            return
        }
        connectJob =
            scope.launch {
                // A connect asked for while one runs (Try again, another install) runs once more after it.
                do {
                    connectAgain = false
                    local.update { it.copy(helperConnecting = true, helperConnectFailed = false, helperConnectFailure = null) }
                    var result = host.connect()
                    // A helper that was only just started can refuse its first look and answer a moment later: look
                    // again a few times before the page says "not connected" (a manual Try again used to fix it).
                    var again = 0
                    while (
                        result is Outcome.Failed &&
                            result.failure.mayAnswerSoon() &&
                            again < AUTO_RETRIES &&
                            connectable(phone.state.value)
                    ) {
                        again++
                        delay(AUTO_RETRY_MS)
                        result = host.connect()
                    }
                    if (result is Outcome.Ok) {
                        startRetries = 0
                        startRetryJob?.cancel()
                    }
                    local.update {
                        it.copy(
                            helperConnecting = false,
                            helperConnectFailed = result is Outcome.Failed,
                            helperConnectFailure = (result as? Outcome.Failed)?.failure,
                            helperConnected = result is Outcome.Ok,
                        )
                    }
                    phone.refresh()
                    if (result is Outcome.Failed && !connectAgain) scheduleStartRetry()
                } while (connectAgain && connectable(phone.state.value))
            }
    }

    /** The ⋯ menu's reset opens its review at once; while a step runs the review's buttons wait for it. */
    override fun requestSignInReset() {
        local.update { it.copy(resettingSignIns = true, resetFailed = false) }
    }

    override fun cancelSignInReset() {
        if (!local.value.busy) local.update { it.copy(resettingSignIns = false) }
    }

    override fun confirmSignInReset(): Unit = operation {
        local.update { it.copy(resettingSignIns = false) }
        val answer = phone.resetSavedSignIns()
        local.update {
            it.copy(
                resetFailed = answer is Outcome.Failed,
                ready = kotlinx.collections.immutable.persistentMapOf(),
            )
        }
    }

    override fun requestSignOut(id: String) {
        if (local.value.busy) return
        val agent =
            phone.state.value.agents.firstOrNull { it.id == id && it.signOutAvailable } ?: return
        local.update { it.copy(signingOutAgent = agent, signOutFailed = null, sheetAgent = null) }
    }

    override fun cancelSignOut() {
        if (!local.value.busy) local.update { it.copy(signingOutAgent = null) }
    }

    override fun confirmSignOut() {
        val agent = local.value.signingOutAgent ?: return
        operation {
            local.update { it.copy(signingOutAgent = null, signOutFailed = null) }
            val answer = phone.signOut(agent.id)
            if (answer !is Outcome.Ok || !answer.value)
                local.update { it.copy(signOutFailed = agent.name) }
            // Re-read the real state either way; the status check decides, not the logout.
            phone.refresh()
        }
    }

    override fun requestRemoval(id: String) {
        if (local.value.busy) return
        val agent = phone.state.value.agents.firstOrNull { it.id == id && it.removable } ?: return
        local.update { it.copy(removingAgent = agent, removal = null, removedName = null, sheetAgent = null) }
    }

    override fun cancelRemoval() {
        if (!local.value.busy) local.update { it.copy(removingAgent = null) }
    }

    override fun confirmRemoval() {
        val agent = local.value.removingAgent ?: return
        operation {
            local.update {
                it.copy(removingAgent = null, removal = null, removingNow = agent.name, removedName = null)
            }
            val result =
                when (val removed = phone.remove(agent.id)) {
                    is Outcome.Ok -> removed.value
                    is Outcome.Failed ->
                        PhoneAgentRemoval.Refused(PhoneAgentRemovalIssue.Unavailable)
                }
            local.update { it.copy(removal = result, removingNow = null, removedName = agent.name) }
        }
    }

    private fun operation(block: suspend () -> Unit) {
        if (local.value.busy) return
        steps++
        local.update { it.copy(busy = true, issue = null) }
        scope.launch {
            try {
                block()
            } finally {
                local.update { it.copy(busy = false) }
            }
        }
    }

    private fun failed(kind: AgentsIssue, failure: Failure) {
        local.update { it.copy(issue = AgentsProblem(kind, failure)) }
    }

    private companion object {
        /** How often a running install is read again (the old "Tap Refresh to read its latest progress"). */
        const val INSTALL_FOLLOW_MS = 2_000L

        /** How long a running install may show nothing new before its tile says it is still working. */
        const val INSTALL_QUIET_MS = 30_000L
        const val AUTO_RETRIES = 3

        /** The waits before each automatic retry of a start that did not start (the other builder's request). */
        val START_RETRY_MS: List<Long> = listOf(10_000L, 30_000L, 90_000L)
        const val AUTO_RETRY_MS = 5_000L
    }
}

/** Technical text for Details; falls back to issue kind and failure label when details are absent. */
internal fun agentsProblemDetails(issue: AgentsProblem): Redacted =
    issue.failure?.details?.takeIf { it.text.isNotBlank() }
        ?: Redactor().details(listOfNotNull(issue.kind.name, issue.failure?.label()).joinToString("\n"))
