package io.github.eslamasabry.oc.quality.journeys

import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.install.AgentAutoUpdater
import io.github.eslamasabry.oc.engine.agents.install.AgentChoiceHost
import io.github.eslamasabry.oc.engine.agents.install.AgentNeedRule
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoiceEngine
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateGroup
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateHost
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateInventory
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateItem
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateJobs
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateNetwork
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateStep
import io.github.eslamasabry.oc.engine.agents.removal.RemovalResult
import io.github.eslamasabry.oc.engine.agents.store.AgentPrefs
import io.github.eslamasabry.oc.engine.agents.store.AgentPrefsEdit
import io.github.eslamasabry.oc.engine.runtime.server.OpenCodeAutoUpdater
import io.github.eslamasabry.oc.engine.runtime.server.OpenCodeHostFacts
import io.github.eslamasabry.oc.engine.runtime.server.OpenCodeUpdateJobs
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloadFact
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloadKind
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloadMapping
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloads
import io.github.eslamasabry.oc.feature.chats.presentation.HomeHelperStep
import io.github.eslamasabry.oc.feature.chats.presentation.HomeInstallPhase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

internal val HELPER: AgentId = AgentId("agent-paseo")
internal val CODEX: AgentId = AgentId("codex")

/**
 * The phone's update side with the REAL engines: [AgentUpdateChoiceEngine] (the sheet's one answer and its mobile
 * yes), [AgentAutoUpdater] (the agents and the helper) and [OpenCodeAutoUpdater] (the phone's server). Only the disk
 * and the install jobs are stood in: an install "finishes" by leaving the inventory, as the phone's next read would.
 */
internal class JourneyUpdates(
    @Volatile var network: AgentUpdateNetwork,
    private val scope: AppCoroutineScope,
    behindPins: Boolean,
) {
    private val rows =
        Collections.synchronizedList(
            if (behindPins) mutableListOf(helperRow(), openCodeRow(), claudeRow(), codexRow()) else mutableListOf(),
        )

    /** Every install job the engines started, in order, by agent id. */
    val started: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** Home's "Download now" / "Download on mobile data": every second ask the person answered (must stay empty). */
    val secondAsks: MutableList<String> = Collections.synchronizedList(mutableListOf())

    val engine: AgentUpdateChoiceEngine = AgentUpdateChoiceEngine("journey-10200", MemoryAgentPrefs(), ChoiceDisk())

    val openCode: OpenCodeAutoUpdater = OpenCodeAutoUpdater(OpenCodeFacts(), OpenCodeJobs(), workBusy = { false })

    val agents: AgentAutoUpdater = AgentAutoUpdater(AgentFacts(), AgentJobs(), workBusy = { false })

    /** Home's downloads line, made from what the two real updaters say (the mapping is the app's own). */
    val downloads: HomeDownloads = JourneyDownloads()

    /** The rows still behind (what the next inventory read reports). */
    fun behind(): List<AgentId> = synchronized(rows) { rows.map { it.id } }

    /**
     * What the phone's timers do after an answer, look after look: the shared parts' own job (only when the answer
     * allowed mobile data; on Wi-Fi the first agent's install brings them), each agent, and OpenCode once the shared
     * parts are in place. Every start must come from the sheet's one answer.
     */
    suspend fun drain() {
        repeat(DRAIN_LOOKS) {
            if (behind().isEmpty()) return
            engine.startShared(meteredAllowed = false) { finish(HELPER) }
            settle()
            agents.changed()
            agents.decision.value.agent?.let(agents::finished)
            settle()
            openCode.changed()
            settle()
        }
    }

    /** The phone reads its versions again; a wave that raised the sheet again would be a second ask. */
    private suspend fun settle() {
        engine.refresh()
        if (engine.offer.value?.sheetDue == true) secondAsks += "sheet again after ${started.lastOrNull()}"
    }

    private fun finish(id: AgentId): Boolean {
        synchronized(rows) {
            // An agent's install brings the shared parts it needs (the helper) when they are still behind.
            val agent = id != HELPER && id != AgentId.OPENCODE
            if (agent && rows.removeAll { it.id == HELPER }) started += HELPER.raw
            started += id.raw
            rows.removeAll { it.id == id }
        }
        return true
    }

    private fun metered(): Boolean = network != AgentUpdateNetwork.Unmetered

    private inner class ChoiceDisk : AgentChoiceHost {
        override suspend fun inventory() = AgentUpdateInventory(synchronized(rows) { rows.toList() }, network, null)

        override suspend fun hasRoom(id: AgentId) = true

        override suspend fun busy() = false

        override suspend fun remove(id: AgentId): Outcome<RemovalResult> {
            synchronized(rows) { rows.removeAll { it.id == id } }
            return RemovalResult.Removed(REMOVED_BYTES).ok()
        }
    }

    private inner class OpenCodeFacts : OpenCodeHostFacts {
        override val updateAllowed: Boolean get() = engine.allowed(AgentId.OPENCODE)
        override val installedVersion: String get() = if (AgentId.OPENCODE in behind()) FROM else TO
        override val pinnedVersion: String = TO
        override val runtime: String = "journey-runtime"
        override val switchPending: Boolean = false
        override val installProblem: Boolean = false
        override val metered: Boolean get() = metered()
        override val meteredYes: Boolean get() = engine.mobile.covers(AgentId.OPENCODE)

        override suspend fun refresh() = Unit

        override fun spendMeteredYes() = engine.mobile.spend(AgentId.OPENCODE)
    }

    private inner class OpenCodeJobs : OpenCodeUpdateJobs {
        override val running: Boolean = false
        override val failed: Boolean = false

        override suspend fun updateOpenCode(runtime: String): Boolean =
            engine.startIfChosen(AgentId.OPENCODE) { finish(AgentId.OPENCODE) }
    }

    private inner class AgentFacts : AgentUpdateHost {
        override val readDue: Boolean = false
        override val installed: List<AgentId> = listOf(AgentId.CLAUDE, CODEX)
        override val behind: Set<AgentId> get() = behind().filter { it in installed }.toSet()
        override val helperBehind: Boolean get() = HELPER in behind()
        override val pinKey: String = "journey-pins"
        override val switchPending: Boolean = false
        override val installProblem: Boolean = false
        override val metered: Boolean get() = metered()

        override fun updateAllowed(agent: AgentId): Boolean = engine.allowed(agent)

        override fun meteredYes(agent: AgentId): Boolean = engine.mobile.covers(agent)

        override fun spendMeteredYes(agent: AgentId) = engine.mobile.spend(agent)

        override suspend fun refresh() = Unit

        override suspend fun read() = Unit
    }

    private inner class AgentJobs : AgentUpdateJobs {
        override val running: Boolean = false
        override val failed: Boolean = false

        override suspend fun update(agent: AgentId): Boolean = engine.startIfChosen(agent) { finish(agent) }
    }

    private inner class JourneyDownloads : HomeDownloads {
        override val facts: StateFlow<List<HomeDownloadFact>> =
            combine(openCode.waitingForUnmetered, agents.decision) { openCodeWaiting, decision ->
                HomeDownloadMapping.facts(
                    openCodeWaiting = openCodeWaiting, openCodeRunning = false, openCodeFailed = false,
                    openCodePercent = null, helper = helperStep(decision.step), helperInstall = HomeInstallPhase.None,
                    helperPercent = null,
                )
            }.stateIn(scope, SharingStarted.Eagerly, emptyList())

        override fun downloadNow(kind: HomeDownloadKind) {
            secondAsks += kind.name
        }

        override fun tryAgain(kind: HomeDownloadKind): Boolean = true.also { secondAsks += "retry ${kind.name}" }

        override fun downloadHeldAgents() {
            secondAsks += "held agents"
        }
    }

    private companion object {
        const val FROM = "1.0.0"
        const val TO = "2.0.0"
        const val REMOVED_BYTES = 200_000_000L

        /** Looks enough for every row of one batch; a row still behind after them is a split wave. */
        const val DRAIN_LOOKS = 3

        fun helperStep(step: AgentUpdateStep): HomeHelperStep =
            when (step) {
                AgentUpdateStep.WaitingMetered -> HomeHelperStep.Waiting
                AgentUpdateStep.Updating -> HomeHelperStep.Updating
                AgentUpdateStep.Failed -> HomeHelperStep.Failed
                else -> HomeHelperStep.None
            }

        fun row(id: AgentId, name: String, megabytes: Long, group: AgentUpdateGroup = AgentUpdateGroup.Optional) =
            AgentUpdateItem(
                id = id, name = name, fromVersion = FROM, toVersion = TO, downloadBytes = megabytes * MB,
                installedBytes = REMOVED_BYTES, group = group, keepAllowed = true,
                removeAllowed = group == AgentUpdateGroup.Optional && id != AgentId.OPENCODE, notKeptReason = null,
                choice = null, neededWhen = if (group == AgentUpdateGroup.Needed) AgentNeedRule.WithAnyUpdate else null,
            )

        fun helperRow() = row(HELPER, "Agent helper", HELPER_MB, AgentUpdateGroup.Needed)

        fun openCodeRow() = row(AgentId.OPENCODE, "OpenCode", OPEN_CODE_MB)

        fun claudeRow() = row(AgentId.CLAUDE, "Claude Code", CLAUDE_MB)

        fun codexRow() = row(CODEX, "Codex", CODEX_MB)

        const val MB = 1_000_000L
        const val HELPER_MB = 330L
        const val OPEN_CODE_MB = 130L
        const val CLAUDE_MB = 60L
        const val CODEX_MB = 40L
    }
}

/** The engine's decisions store, in memory (the app's is the phone's preferences file). */
internal class MemoryAgentPrefs : AgentPrefs {
    private val values = ConcurrentHashMap<String, Any>()
    private val changed = MutableSharedFlow<Set<String>>(extraBufferCapacity = 64)

    override fun string(key: String): String? = values[key] as? String

    override fun bool(key: String): Boolean? = values[key] as? Boolean

    override fun stringList(key: String): List<String>? = (values[key] as? List<*>)?.filterIsInstance<String>()

    override fun keys(prefix: String): Set<String> = values.keys.filter { it.startsWith(prefix) }.toSet()

    override val changes: Flow<Set<String>> get() = changed

    override suspend fun commit(edit: AgentPrefsEdit.() -> Unit): Outcome<Unit> {
        val pending = mutableMapOf<String, Any?>()
        PendingEdit(pending).edit()
        pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
        changed.tryEmit(pending.keys)
        return Unit.ok()
    }

    private class PendingEdit(private val pending: MutableMap<String, Any?>) : AgentPrefsEdit {
        override fun putString(key: String, value: String) {
            pending[key] = value
        }

        override fun putBool(key: String, value: Boolean) {
            pending[key] = value
        }

        override fun putStringList(key: String, value: List<String>) {
            pending[key] = value.toList()
        }

        override fun remove(key: String) {
            pending[key] = null
        }
    }
}
