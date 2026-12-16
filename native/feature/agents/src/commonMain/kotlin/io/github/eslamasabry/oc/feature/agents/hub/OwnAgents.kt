package io.github.eslamasabry.oc.feature.agents.hub

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.engine.agents.providers.OwnAgentCheckResult
import io.github.eslamasabry.oc.engine.agents.providers.OwnAgentProblem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * "Add your own agent" (issue 147): an ACP program in the phone's Linux, added by name, start command, optional install
 * command and environment values. Bound by the app where the phone's Linux exists. Values never enter any state here:
 * they go from the sheet's fields to [save] and on to the secure store.
 */
public interface PhoneOwnAgents {
    /** The saved own agents; empty while [linked]: none of them is one the helper runs. */
    public val state: StateFlow<ImmutableList<OwnAgentView>>

    /**
     * AUTH-05: true while this profile shares its phone agents with another profile (`oc.phoneAgentOwner.<profile>`
     * names another one). The helper then reads only that profile's own agents, so here [save], [install], [check]
     * and [remove] are refused with [OwnAgentProblem.Linked] before anything is written or run.
     */
    public val linked: StateFlow<Boolean>
        get() = NotLinked

    /** Adds ([id] null) or changes an agent. An empty value for a name the agent already has keeps the saved value. */
    public suspend fun save(
        id: String?,
        name: String,
        start: String,
        install: String,
        env: List<Pair<String, String>>,
    ): Outcome<OwnAgentSave>

    /** Runs the agent's install command in the phone's Linux; true when it ended well. */
    public suspend fun install(id: String): Outcome<OwnAgentAnswer<Boolean>>

    /** Starts the command and asks it to answer as an ACP agent. */
    public suspend fun check(id: String): Outcome<OwnAgentAnswer<OwnAgentCheckResult>>

    public suspend fun remove(id: String): Outcome<OwnAgentAnswer<Unit>>

    /** When the agent helper takes the last change (it reads its agents when it starts); [OwnAgentPickup.None] before any. */
    public val pickup: StateFlow<OwnAgentPickup> get() = NoPickup
}

/** When the phone's agent helper takes a saved or removed own agent (issue 147). */
public enum class OwnAgentPickup {
    None,

    /** Taken now (the helper was idle and started again with it, or it was not running and starts with it). */
    Ready,

    /** A task runs: the helper starts again with it as soon as the agents are idle. */
    WhenIdle,
}

private val NoPickup: StateFlow<OwnAgentPickup> = MutableStateFlow(OwnAgentPickup.None)

private val NotLinked: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

/** An own agent as the page shows it (names of the environment values, never the values). */
public data class OwnAgentView(
    val id: String,
    val name: String,
    val start: String,
    val install: String?,
    val envNames: ImmutableList<String>,
)

/** The answer to a save: saved under its id, or refused before anything was written. */
public sealed interface OwnAgentSave {
    public data class Saved(val id: String) : OwnAgentSave

    /** Refused before anything was written or run; also the refusal of install, check and remove (AUTH-05). */
    public data class Refused(val problem: OwnAgentProblem) : OwnAgentSave, OwnAgentAnswer<Nothing>
}

/** The answer to install, check or remove: [Done] with what it found, or [OwnAgentSave.Refused] (AUTH-05). */
public sealed interface OwnAgentAnswer<out T> {
    public data class Done<out T>(val value: T) : OwnAgentAnswer<T>
}

@dev.zacsweers.metro.ContributesTo(dev.zacsweers.metro.AppScope::class)
public interface PhoneOwnAgentBindings {
    @dev.zacsweers.metro.Multibinds(allowEmpty = true)
    public val phoneOwnAgents: Set<PhoneOwnAgents>
}

/** The own-agent sheet of the Agents page. */
public data class OwnAgentsUi(
    val available: Boolean = false,
    val agents: ImmutableList<OwnAgentView> = persistentListOf(),
    /** The sheet is open: for a new agent ([editingId] null) or for [editingId]. */
    val sheetOpen: Boolean = false,
    val editingId: String? = null,
    val working: Boolean = false,
    val problem: OwnAgentProblem? = null,
    val failure: Failure? = null,
    /** The last check of [editingId] and what it found. */
    val checked: OwnAgentCheckResult? = null,
    /** The last install of [editingId]: true ended well, false did not. */
    val installed: Boolean? = null,
    val checking: Boolean = false,
    val installing: Boolean = false,
    /** After a save on this sheet: when the helper takes it ("Ready to use" / "Will be ready when the running task ends"). */
    val pickup: OwnAgentPickup = OwnAgentPickup.None,
    /**
     * AUTH-05: the profile shares its phone agents with another profile, where its own agents are added; the sheet
     * says so instead of offering Save, Check, Install and Remove, and [agents] stays empty.
     */
    val linked: Boolean = false,
)

public interface OwnAgentActions {
    public fun addOwnAgent()

    public fun editOwnAgent(id: String)

    public fun closeOwnAgent()

    public fun editedOwnAgent()

    /** Saves; when the sheet was for a new agent it then stays open on the saved one, so Check and Install follow. */
    public fun saveOwnAgent(name: String, start: String, install: String, env: List<Pair<String, String>>)

    public fun checkOwnAgent()

    public fun installOwnAgent()

    public fun removeOwnAgent()
}

/** One operation at a time; nothing navigates. */
public class OwnAgentsPresenter(
    private val scope: CoroutineScope,
    private val port: PhoneOwnAgents?,
    private val refreshPhone: suspend () -> Unit,
) : OwnAgentActions {
    private val local = MutableStateFlow(OwnAgentsUi(available = port != null))

    /** A save on the open sheet: only then does the sheet say when the helper takes it. */
    private val savedOnSheet = MutableStateFlow(false)

    public val state: StateFlow<OwnAgentsUi> =
        combine(
            local,
            port?.state ?: flowOf(persistentListOf()),
            port?.pickup ?: flowOf(OwnAgentPickup.None),
            savedOnSheet,
            port?.linked ?: flowOf(false),
        ) { own, agents, pickup, savedHere, linked ->
            shown(own, agents, if (savedHere && own.sheetOpen) pickup else OwnAgentPickup.None, linked)
        }
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                shown(
                    local.value,
                    port?.state?.value ?: persistentListOf(),
                    OwnAgentPickup.None,
                    port?.linked?.value ?: false,
                ),
            )

    /** A linked profile's saved agents are not the ones its helper runs, so none is listed (AUTH-05). */
    private fun shown(
        own: OwnAgentsUi,
        agents: ImmutableList<OwnAgentView>,
        pickup: OwnAgentPickup,
        linked: Boolean,
    ): OwnAgentsUi =
        own.copy(agents = if (linked) persistentListOf() else agents, pickup = pickup, linked = linked)

    override fun addOwnAgent() {
        if (port == null || local.value.working) return
        savedOnSheet.value = false
        local.update { OwnAgentsUi(available = true, sheetOpen = true) }
    }

    override fun editOwnAgent(id: String) {
        if (port == null || local.value.working) return
        savedOnSheet.value = false
        local.update { OwnAgentsUi(available = true, sheetOpen = true, editingId = id) }
    }

    override fun closeOwnAgent() {
        if (local.value.working) return
        local.update { OwnAgentsUi(available = it.available) }
    }

    override fun editedOwnAgent() {
        val now = local.value
        if (now.problem != null || now.failure != null || now.checked != null)
            local.update { it.copy(problem = null, failure = null, checked = null) }
    }

    private fun step(
        mark: (OwnAgentsUi) -> OwnAgentsUi,
        unmark: (OwnAgentsUi) -> OwnAgentsUi,
        work: suspend () -> Unit,
    ) {
        if (port == null || local.value.working) return
        local.update { mark(it.copy(working = true, failure = null, problem = null)) }
        scope.launch {
            try {
                work()
            } finally {
                local.update { unmark(it.copy(working = false)) }
            }
        }
    }

    override fun saveOwnAgent(name: String, start: String, install: String, env: List<Pair<String, String>>) {
        val p = port ?: return
        val id = local.value.editingId
        step({ it }, { it }) {
            when (val saved = p.save(id, name, start, install, env)) {
                is Outcome.Failed -> local.update { it.copy(failure = saved.failure) }
                is Outcome.Ok -> when (val answer = saved.value) {
                    is OwnAgentSave.Refused -> local.update { it.copy(problem = answer.problem) }
                    is OwnAgentSave.Saved -> {
                        savedOnSheet.value = true
                        local.update { it.copy(editingId = answer.id, checked = null, installed = null) }
                        refreshPhone()
                    }
                }
            }
        }
    }

    override fun checkOwnAgent() {
        val p = port ?: return
        val id = local.value.editingId ?: return
        step({ it.copy(checking = true, checked = null) }, { it.copy(checking = false) }) {
            when (val result = p.check(id)) {
                is Outcome.Failed -> local.update { it.copy(failure = result.failure) }
                is Outcome.Ok -> when (val answer = result.value) {
                    is OwnAgentSave.Refused -> local.update { it.copy(problem = answer.problem) }
                    is OwnAgentAnswer.Done -> local.update { it.copy(checked = answer.value) }
                }
            }
        }
    }

    override fun installOwnAgent() {
        val p = port ?: return
        val id = local.value.editingId ?: return
        step({ it.copy(installing = true, installed = null) }, { it.copy(installing = false) }) {
            when (val result = p.install(id)) {
                is Outcome.Failed -> local.update { it.copy(failure = result.failure) }
                is Outcome.Ok -> when (val answer = result.value) {
                    is OwnAgentSave.Refused -> local.update { it.copy(problem = answer.problem) }
                    is OwnAgentAnswer.Done -> local.update { it.copy(installed = answer.value) }
                }
            }
        }
    }

    override fun removeOwnAgent() {
        val p = port ?: return
        val id = local.value.editingId ?: return
        step({ it }, { it }) {
            when (val result = p.remove(id)) {
                is Outcome.Failed -> local.update { it.copy(failure = result.failure) }
                is Outcome.Ok -> when (val answer = result.value) {
                    is OwnAgentSave.Refused -> local.update { it.copy(problem = answer.problem) }
                    is OwnAgentAnswer.Done -> {
                        local.update { OwnAgentsUi(available = true) }
                        refreshPhone()
                    }
                }
            }
        }
    }
}
