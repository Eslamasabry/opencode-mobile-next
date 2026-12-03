package io.github.eslamasabry.oc.feature.chats.presentation

import io.github.eslamasabry.oc.core.common.AppLog
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.label
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.install.AgentKeepBlock
import io.github.eslamasabry.oc.engine.agents.install.AgentRemovalFacts
import io.github.eslamasabry.oc.engine.agents.install.AgentNeedRule
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoice
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoices
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateGroup
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateItem
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateNetwork
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateOffer
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateStarted
import io.github.eslamasabry.oc.engine.agents.removal.RemovalRefusal
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One agent the person decides about: its versions, the choices it allows and the one chosen now. */
public data class AgentUpdateRowUi(
    val id: AgentId,
    val name: String,
    val from: String?,
    val to: String,
    val choice: AgentUpdateChoice,
    /** Update first; Keep only when the old version still runs; Remove only where the app can remove it. */
    val choices: ImmutableList<AgentUpdateChoice>,
    /** Why Keep is not offered (its own words); null when Keep is offered. */
    val keepBlock: AgentKeepBlock?,
    val downloadBytes: Long?,
    val installedBytes: Long?,
)

/** A part the updates need (the agent helper, Node.js): no choice, only what it is, its size and why it is needed. */
public data class AgentNeededRowUi(
    val id: AgentId,
    val name: String,
    val from: String?,
    val to: String,
    val downloadBytes: Long?,
    val why: AgentNeedRule = AgentNeedRule.WithAnyUpdate,
)

/** The confirm before a removal: the agent, what it frees, and whether its accounts and conversations stay. */
public data class AgentRemovalAskUi(
    val id: AgentId,
    val name: String,
    val freesBytes: Long?,
    val keepsAccountsAndConversations: Boolean,
)

/** An agent the person chose to remove that was not removed, and why (the Agents page's own words say it). */
public data class AgentRefusalUi(val name: String, val why: RemovalRefusal)

/** The room the chosen updates need and the room the phone has, when the first is larger. */
public data class AgentUpdateShortSpace(val neededBytes: Long, val freeBytes: Long)

/** How the person submits the update sheet: their per-agent picks, every agent on, or every agent kept. */
public enum class AgentUpdateSubmit { Chosen, UpdateAll, SkipAll }

/** "Updates for your agents": what the sheet shows (no words: the screen owns them). */
public data class AgentUpdateSheetUi(
    val visible: Boolean = false,
    val optional: ImmutableList<AgentUpdateRowUi> = persistentListOf(),
    /** The Needed parts shown now: Always ones, and WithAnyUpdate ones while at least one agent is set to Update. */
    val needed: ImmutableList<AgentNeededRowUi> = persistentListOf(),
    /** Every Needed part in the offer, in offer order, so a sheet opened with all off unfolds them over KitReveal. */
    val allNeeded: ImmutableList<AgentNeededRowUi> = persistentListOf(),
    /** Which sentence says why the Needed parts come: they come with the updates, or they must move regardless. */
    val neededWhy: AgentNeedRule = AgentNeedRule.WithAnyUpdate,
    val downloadBytes: Long = 0,
    /** False when a chosen part's size is not known: the total is then "at least". */
    val downloadKnown: Boolean = true,
    /** Total bytes if every optional agent and needed part updates (for "Update all" when all are off). */
    val allDownloadBytes: Long = 0,
    val allDownloadKnown: Boolean = true,
    val allShort: AgentUpdateShortSpace? = null,
    val freesBytes: Long = 0,
    val freesKnown: Boolean = true,
    val short: AgentUpdateShortSpace? = null,
    /** Free space where agents install, when known: a refusal for room says it with the download's size. */
    val freeBytes: Long? = null,
    val network: AgentUpdateNetwork = AgentUpdateNetwork.Unmetered,
    /** On mobile data: true holds updates until Wi-Fi (default on metered); false downloads on mobile data. */
    val wifiOnly: Boolean = false,
    val updating: Int = 0,
    val removing: Int = 0,
    /** The removal confirm that is open now; nothing is decided until every removal is confirmed. */
    val asking: AgentRemovalAskUi? = null,
    val working: Boolean = false,
    val failure: Failure? = null,
    /** After the answer: the removals that did not happen, each with its reason; the sheet shows only these then. */
    val refused: ImmutableList<AgentRefusalUi> = persistentListOf(),
)

/** Everything Home shows about the agents' update choice. */
public data class AgentUpdateHomeUi(
    val sheet: AgentUpdateSheetUi = AgentUpdateSheetUi(),
    /** Home's downloads line says "Agent updates ready · Review": an offer waits for its answer. */
    val pending: Boolean = false,
)

/** The sheet's pure rules: which choices an agent offers, what is chosen, what shows, and the totals. */
public object AgentUpdateSheetRules {
    /** Update always; Keep when the old version still runs; Remove where the app can remove it. */
    public fun choicesFor(item: AgentUpdateItem): List<AgentUpdateChoice> = buildList {
        add(AgentUpdateChoice.Update)
        if (item.keepAllowed) add(AgentUpdateChoice.Keep)
        if (item.removeAllowed && item.group == AgentUpdateGroup.Optional) add(AgentUpdateChoice.Remove)
    }

    /** The person's pick, else the engine's remembered decision, else Update; a choice not allowed is Update. */
    public fun effective(item: AgentUpdateItem, picked: AgentUpdateChoice?): AgentUpdateChoice {
        val choice = picked ?: item.choice ?: AgentUpdateChoice.Update
        return if (choice in choicesFor(item)) choice else AgentUpdateChoice.Update
    }

    /** The answer for decide(): every Optional item with its choice. Needed items carry no choice. */
    public fun decision(
        offer: AgentUpdateOffer,
        picked: Map<AgentId, AgentUpdateChoice>,
    ): Map<AgentId, AgentUpdateChoice> =
        offer.items
            .filter { it.group == AgentUpdateGroup.Optional }
            .associate { it.id to effective(it, picked[it.id]) }

    /** The agents set to Remove, in the sheet's order: each is confirmed before anything is decided. */
    public fun removals(offer: AgentUpdateOffer, picked: Map<AgentId, AgentUpdateChoice>): List<AgentId> =
        decision(offer, picked).filterValues { it == AgentUpdateChoice.Remove }.keys.toList()

    /**
     * Home's Review line shows while an offer waits for a real decision: before any answer, and after Not now (the
     * engine counts Not now as answered, with no choice kept for an Optional agent). On 10110 the line went with
     * `answered`, so after Not now it vanished and nothing led back to the sheet.
     */
    public fun pending(offer: AgentUpdateOffer?): Boolean =
        offer != null &&
            (!offer.answered || offer.items.any { it.group == AgentUpdateGroup.Optional && it.choice == null })

        /** What the sheet shows for [offer] with the person's [picked] answers. */
    public fun sheet(
        offer: AgentUpdateOffer?,
        picked: Map<AgentId, AgentUpdateChoice>,
        visible: Boolean,
        waitForWifi: Boolean = true,
    ): AgentUpdateSheetUi {
        offer ?: return AgentUpdateSheetUi()
        val optional =
            offer.items
                .filter { it.group == AgentUpdateGroup.Optional }
                .map { item ->
                    AgentUpdateRowUi(
                        id = item.id,
                        name = item.name,
                        from = item.fromVersion,
                        to = item.toVersion,
                        choice = effective(item, picked[item.id]),
                        choices = choicesFor(item).toImmutableList(),
                        keepBlock = keepBlock(item),
                        downloadBytes = item.downloadBytes,
                        installedBytes = item.installedBytes,
                    )
                }
        val anyUpdate = optional.any { it.choice == AgentUpdateChoice.Update }
        val allNeededItems = offer.items.filter { it.group == AgentUpdateGroup.Needed }
        val neededItems =
            allNeededItems.filter {
                // A Needed part without a rule comes with the updates, as every one does today (contract §4).
                it.neededWhen == AgentNeedRule.Always || anyUpdate
            }
        val needed = neededItems.map(::neededRowUi)
        val allNeeded = allNeededItems.map(::neededRowUi)
        val updates = optional.filter { it.choice == AgentUpdateChoice.Update }
        val removes = optional.filter { it.choice == AgentUpdateChoice.Remove }
        val downloads = updates.map { it.downloadBytes } + needed.map { it.downloadBytes }
        val download = downloads.sumOf { it ?: 0L }
        val allDownloads = offer.items.map { it.downloadBytes }
        val allDownload = allDownloads.sumOf { it ?: 0L }
        val free = offer.freeBytes
        return AgentUpdateSheetUi(
            visible = visible,
            optional = optional.toImmutableList(),
            needed = needed.toImmutableList(),
            allNeeded = allNeeded.toImmutableList(),
            neededWhy =
                if (allNeededItems.any { it.neededWhen != AgentNeedRule.Always }) AgentNeedRule.WithAnyUpdate
                else AgentNeedRule.Always,
            downloadBytes = download,
            downloadKnown = downloads.all { it != null },
            allDownloadBytes = allDownload,
            allDownloadKnown = allDownloads.all { it != null },
            allShort = if (free != null && allDownload > free) AgentUpdateShortSpace(allDownload, free) else null,
            freesBytes = removes.sumOf { it.installedBytes ?: 0L },
            freesKnown = removes.all { it.installedBytes != null },
            short = if (free != null && download > free) AgentUpdateShortSpace(download, free) else null,
            freeBytes = free,
            network = offer.network,
            wifiOnly = offer.network == AgentUpdateNetwork.Metered && waitForWifi,
            updating = updates.size,
            removing = removes.size,
        )
    }

    /**
     * The removals asked for that did not happen, each with the engine's reason; one that is neither removed nor
     * refused is told as Failed, so a removal never goes silently missing.
     */
    public fun refused(
        offer: AgentUpdateOffer,
        decision: Map<AgentId, AgentUpdateChoice>,
        started: AgentUpdateStarted,
    ): List<AgentRefusalUi> =
        decision
            .filterValues { it == AgentUpdateChoice.Remove }
            .keys
            .filter { it !in started.removing }
            .map { id ->
                val name = offer.items.firstOrNull { it.id == id }?.name ?: id.raw
                AgentRefusalUi(name, started.refused[id] ?: RemovalRefusal.Failed)
            }

    /** A refusal for room is old once the engine reads a different free space (the person freed some, or used some). */
    public fun roomRefusalOld(failure: Failure?, offer: AgentUpdateOffer?, failedAtFree: Long?): Boolean =
        (failure as? Failure.Media)?.problem == io.github.eslamasabry.oc.core.common.MediaProblem.DownloadNoSpace &&
            offer != null &&
            offer.freeBytes != failedAtFree

    /** Why Keep is not offered; null when it is. */
    private fun keepBlock(item: AgentUpdateItem): AgentKeepBlock? =
        if (item.keepAllowed) null else item.notKeptReason ?: AgentKeepBlock.NotSupportedAnyMore

    private fun neededRowUi(item: AgentUpdateItem): AgentNeededRowUi =
        AgentNeededRowUi(
            id = item.id,
            name = item.name,
            from = item.fromVersion,
            to = item.toVersion,
            downloadBytes = item.downloadBytes,
            why = item.neededWhen ?: AgentNeedRule.WithAnyUpdate,
        )
}

/**
 * The sheet's state and its answers, for Home's ViewModel: the person's picks stay here until the answer; the engine
 * owns the offer, the decision and whether the sheet is due. [choices] null: no offer ever (tests, previews, desktop).
 */
public class AgentUpdateSheetModel(private val choices: AgentUpdateChoices?, private val scope: CoroutineScope) {
    private val local = MutableStateFlow(SheetLocal())
    private val offers: StateFlow<AgentUpdateOffer?> = choices?.offer ?: MutableStateFlow(null)

    private val chain = AgentUpdateChainLog()
    private val bound = choices != null && choices !== NoAgentUpdateChoices

    public val ui: Flow<AgentUpdateHomeUi> =
        combine(offers, local) { offer, now ->
            buildHomeUi(offer, now).also { chain.told(offer, it, bound) }
        }

    public fun current(): AgentUpdateHomeUi = buildHomeUi(offers.value, local.value)

    public fun choose(id: AgentId, choice: AgentUpdateChoice) {
        local.update { it.copy(picked = it.picked + (id to choice), failure = null) }
    }

    public fun chooseWifiOnly(waitForWifi: Boolean) {
        local.update { it.copy(wifiOnly = waitForWifi, failure = null) }
    }

    /** The sheet's submit action: confirms removals and starts chosen work, updates all, or skips all versions. */
    public fun applyChoices(submit: AgentUpdateSubmit = AgentUpdateSubmit.Chosen) {
        val offer = offers.value ?: return
        val now = local.value
        val engine = choices
        if (now.working || engine == null) return
        when (submit) {
            AgentUpdateSubmit.UpdateAll -> {
                val all = allOptional(offer, AgentUpdateChoice.Update)
                val choiceVisible = wifiChoiceVisible(offer, now.copy(picked = all))
                local.update {
                    it.copy(
                        picked = all,
                        wifiOnly = if (choiceVisible) it.wifiOnly else true,
                        toConfirm = emptyList(),
                        failure = null,
                    )
                }
                start(allowMobileData = choiceVisible && !now.wifiOnly)
            }
            AgentUpdateSubmit.SkipAll -> {
                val keep = skipAllPicks(offer)
                if (keep != null) {
                    local.update { it.copy(picked = keep, toConfirm = emptyList(), failure = null) }
                    start(allowMobileData = false)
                }
            }
            AgentUpdateSubmit.Chosen -> {
                val asks = removalAsks(offer, now.picked, engine)
                if (asks.isEmpty()) start(allowMobileData = wifiChoiceVisible(offer, now) && !now.wifiOnly)
                else local.update { it.copy(toConfirm = asks, failure = null) }
            }
        }
    }

    /** The open removal is confirmed: the next one is asked, or, when none is left, the decision starts. */
    public fun confirmRemoval() {
        val rest = local.value.toConfirm.drop(1)
        local.update { it.copy(toConfirm = rest) }
        if (rest.isEmpty()) {
            val allowMobile = offers.value?.let { wifiChoiceVisible(it, local.value) && !local.value.wifiOnly } == true
            start(allowMobileData = allowMobile)
        }
    }

    /** A removal not confirmed: nothing is decided; the sheet stays as it was. */
    public fun cancelRemoval() {
        local.update { it.copy(toConfirm = emptyList()) }
    }

    private fun start(allowMobileData: Boolean = false) {
        val engine = choices ?: return
        val offer = offers.value ?: return
        val decision = AgentUpdateSheetRules.decision(offer, local.value.picked)
        // Only grant mobile-data consent when the person saw the choice and turned Wi-Fi only off.
        val waitForWifi = !allowMobileData
        log.i { "update sheet: decided " + decision.entries.joinToString { "${it.key.raw}=${it.value}" } }
        local.update { it.copy(working = true, failure = null) }
        scope.launch {
            val outcome = engine.decide(decision, waitForWifi = waitForWifi)
            AgentUpdateChainLog.log.i { "update sheet: " + AgentUpdateChainLog.outcome(outcome) }
            when (outcome) {
                is Outcome.Ok -> {
                    val refused = AgentUpdateSheetRules.refused(offer, decision, outcome.value)
                    local.update { it.copy(working = false, closedAt = offer, refused = refused) }
                }
                is Outcome.Failed ->
                    // Busy is waiting, not failing: the choice is kept and applied when the phone is free.
                    if ((outcome.failure as? Failure.Runtime)?.problem == RuntimeProblem.SlotBusy) {
                        local.update { it.copy(working = false, closedAt = offer) }
                    } else {
                        local.update {
                            it.copy(working = false, failure = outcome.failure, failedAtFree = offer.freeBytes)
                        }
                    }
            }
        }
    }

    /** Not now (and closing the sheet): nothing downloads until Review. */
    public fun notNow() {
        val offer = offers.value
        if (choices == null || offer == null || local.value.working) return
        local.update { it.copy(closedAt = offer, toConfirm = emptyList(), failure = null) }
        log.i { "update sheet: not now" }
        scope.launch { choices.notNow() }
    }

    /** Home's Review: the sheet shows again for the current offer. */
    /**
     * Home's Review: the sheet shows again for the current offer. [reread] (the open sheet's timer): only the engine's
     * reading is asked again (free space, versions), so the room line and the button follow by themselves; a refusal
     * on screen stays until the reading changes.
     */
    public fun review(reread: Boolean = false) {
        val engine = choices ?: return
        if (!reread) local.update { it.copy(closedAt = null, failure = null) }
        // The timer's reading never raises the sheet; only a person's Review does.
        scope.launch { engine.review(raise = !reread) }
    }

    private companion object {
        val log = AgentUpdateChainLog.log
    }

    /** The refused removals were read: the sheet closes. */
    public fun closeResult() {
        local.update { it.copy(refused = emptyList()) }
    }
}

/** What the person can do on the sheet and on Home's line about it (intents; no-ops where nothing is bound). */
public interface AgentUpdateActions {
    /** [choice] for the agent [id] (Update, Keep or Remove). */
    public fun chooseAgentUpdate(id: AgentId, choice: AgentUpdateChoice) {}

    /** On mobile data: whether chosen updates wait for Wi-Fi (true by default) or download now. */
    public fun chooseAgentUpdateWifi(waitForWifi: Boolean) {}

    /** The sheet's submit action: starts chosen work, updates all, or skips these versions. */
    public fun proceedAgentUpdates(submit: AgentUpdateSubmit = AgentUpdateSubmit.Chosen) {}

    /** The removal confirm's Remove. */
    public fun confirmAgentRemoval() {}

    /** The removal confirm's Cancel: nothing is decided. */
    public fun cancelAgentRemoval() {}

    /** The sheet's Not now (and closing it): nothing downloads until Review. */
    public fun agentUpdatesNotNow() {}

    /** Home's "Agent updates ready · Review": the sheet shows again. */
    public fun reviewAgentUpdates() {}

    /** "Remove it in Agents" (on the sheet, and after a removal that did not happen): the Agents page. */
    public fun openAgentsFromUpdates() {}

    /** "Update them in Linux › Packages": the Linux Packages page. */
    public fun openLinuxPackages() {}

    /** Done on the sheet's result (the removals that did not happen): the sheet closes. */
    public fun closeAgentUpdateResult() {}
}

/** No sheet: every answer does nothing. */
public object NoAgentUpdateActions : AgentUpdateActions

/** No engine bound (desktop, previews): never an offer, so no sheet and no Home line; answers do nothing. */
public object NoAgentUpdateChoices : AgentUpdateChoices {
    override val offer: StateFlow<AgentUpdateOffer?> = MutableStateFlow(null)

    override suspend fun decide(
        choices: Map<AgentId, AgentUpdateChoice>,
        waitForWifi: Boolean,
    ): Outcome<AgentUpdateStarted> =
        Outcome.Failed(Failure.Unavailable(FeatureId("agentUpdateChoices")))

    override suspend fun notNow(): Outcome<Unit> = Outcome.Ok(Unit)

    override fun removalFacts(id: AgentId): AgentRemovalFacts =
        AgentRemovalFacts(null, keepsSignIn = true, keepsConversations = true)

    override suspend fun review(raise: Boolean): Outcome<Unit> = Outcome.Ok(Unit)
}

/**
 * The chain from the engine's offer to the sheet, one AppLog line per step and per change, so a look on a phone says
 * where it stops: the offer Home reads, the Review row, the sheet opening. Ids, counts and flags only; no secrets.
 */
internal class AgentUpdateChainLog {
    private var offerLine: String? = null
    private var rowLine: String? = null
    private var open = false

    fun told(offer: AgentUpdateOffer?, home: AgentUpdateHomeUi, bound: Boolean) {
        val line =
            if (offer == null) "home: update offer none (engine bound=$bound)"
            else "home: update offer rows=${offer.items.size} due=${offer.sheetDue} answered=${offer.answered}"
        if (line != offerLine) {
            offerLine = line
            log.i { line }
        }
        // The Review line's decision, said on every launch and on every change.
        val row =
            when {
                home.pending && !home.sheet.visible -> "home: review row shown"
                home.sheet.visible -> "home: review row hidden (sheet open)"
                offer == null -> "home: review row hidden (no offer)"
                else -> "home: review row hidden (every agent decided)"
            }
        if (row != rowLine) {
            rowLine = row
            log.i { row }
        }
        if (home.sheet.visible && !open) log.i { "update sheet: opened" }
        open = home.sheet.visible
    }

    companion object {
        val log = AppLog.tagged("AgentUpdates")

        /** What decide() answered, in one line: what started, or the kind of refusal (no text from the failure). */
        fun outcome(outcome: Outcome<AgentUpdateStarted>): String =
            when (outcome) {
                is Outcome.Ok ->
                    "started updating=${outcome.value.updating.size} removing=${outcome.value.removing.size} " +
                        "kept=${outcome.value.kept.size} refused=${outcome.value.refused.size}"
                is Outcome.Failed ->
                    "refused " + outcome.failure.label()
            }
    }
}

private data class SheetLocal(
    val picked: Map<AgentId, AgentUpdateChoice> = emptyMap(),
    val wifiOnly: Boolean = true,
    /** Removals still to confirm, the open one first. */
    val toConfirm: List<AgentRemovalAskUi> = emptyList(),
    val working: Boolean = false,
    val failure: Failure? = null,
    /** The free space the engine reported when it refused for room: a fresh reading makes that refusal old. */
    val failedAtFree: Long? = null,
    /** The offer answered here: the sheet stays closed for it until a new offer (a Review) comes. */
    val closedAt: AgentUpdateOffer? = null,
    /** The removals the engine refused in the last answer: told on the sheet until the person closes it. */
    val refused: List<AgentRefusalUi> = emptyList(),
)

private fun allOptional(offer: AgentUpdateOffer, choice: AgentUpdateChoice): Map<AgentId, AgentUpdateChoice> =
    offer.items.filter { it.group == AgentUpdateGroup.Optional }.associate { it.id to choice }

private fun skipAllPicks(offer: AgentUpdateOffer): Map<AgentId, AgentUpdateChoice>? {
    val optional = offer.items.filter { it.group == AgentUpdateGroup.Optional }
    return if (optional.isNotEmpty() && optional.all { it.keepAllowed }) {
        optional.associate { it.id to AgentUpdateChoice.Keep }
    } else {
        null
    }
}

private fun wifiChoiceVisible(offer: AgentUpdateOffer, now: SheetLocal): Boolean {
    if (offer.network != AgentUpdateNetwork.Metered) return false
    val before = AgentUpdateSheetRules.sheet(offer, now.picked, visible = true, waitForWifi = now.wifiOnly)
    return before.updating > 0 || before.needed.isNotEmpty()
}

private fun removalAsks(
    offer: AgentUpdateOffer,
    picked: Map<AgentId, AgentUpdateChoice>,
    engine: AgentUpdateChoices,
): List<AgentRemovalAskUi> =
    AgentUpdateSheetRules.removals(offer, picked).map { id ->
        val item = offer.items.first { it.id == id }
        val facts = engine.removalFacts(id)
        AgentRemovalAskUi(
            id = id,
            name = item.name,
            freesBytes = facts.freesBytes ?: item.installedBytes,
            keepsAccountsAndConversations = facts.keepsSignIn && facts.keepsConversations,
        )
    }

private fun buildHomeUi(offer: AgentUpdateOffer?, now: SheetLocal): AgentUpdateHomeUi {
    // Closed for exactly the offer it was answered on: a Review (here, or from the Agents page) brings a new offer
    // and the sheet opens again, even when this page outlived the answer.
    val due = offer != null && offer.sheetDue && !sameQuestion(offer, now.closedAt)
    val sheet =
        AgentUpdateSheetRules.sheet(offer, now.picked, due || now.refused.isNotEmpty(), now.wifiOnly)
            .copy(
                asking = now.toConfirm.firstOrNull(),
                working = now.working,
                failure =
                    now.failure.takeUnless { AgentUpdateSheetRules.roomRefusalOld(it, offer, now.failedAtFree) },
            )
    return AgentUpdateHomeUi(
        sheet = sheet.copy(visible = due || now.refused.isNotEmpty(), refused = now.refused.toImmutableList()),
        pending = AgentUpdateSheetRules.pending(offer),
    )
}

/**
 * Closed for the question answered: the same build, agents, versions and answer state; only room and network may
 * move (a Review or an answer still makes a different offer and opens it again).
 */
private fun sameQuestion(offer: AgentUpdateOffer, closed: AgentUpdateOffer?): Boolean =
    closed != null && closed.appUpdateKey == offer.appUpdateKey && closed.sheetDue == offer.sheetDue &&
        closed.answered == offer.answered &&
        closed.items.map { Triple(it.id, it.fromVersion, it.toVersion) } ==
        offer.items.map { Triple(it.id, it.fromVersion, it.toVersion) }
