package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.Redacted
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.data.kv.PrefType
import io.github.eslamasabry.oc.core.data.kv.PrefValue
import io.github.eslamasabry.oc.core.data.scope.KeyScope
import io.github.eslamasabry.oc.core.data.scope.KeyShape
import io.github.eslamasabry.oc.core.data.scope.ProfileScope
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.AgentKeys
import io.github.eslamasabry.oc.engine.agents.providers.OwnProviderAgents
import io.github.eslamasabry.oc.engine.agents.providers.OwnProviderKeys
import io.github.eslamasabry.oc.engine.agents.providers.OwnProviderProblem
import io.github.eslamasabry.oc.engine.agents.providers.OwnProviderRules
import io.github.eslamasabry.oc.engine.agents.providers.OwnProviderScript
import io.github.eslamasabry.oc.engine.agents.providers.OwnProviderStore
import io.github.eslamasabry.oc.feature.agents.hub.OwnProviderSave
import io.github.eslamasabry.oc.feature.agents.hub.OwnProviderView
import io.github.eslamasabry.oc.feature.agents.hub.PhoneOwnProviders
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Issue 147: "Use your own provider" for Claude Code on this phone. The key goes to the secure store
 * ([OwnProviderStore], `oc.agentProviderKeys.<owner>`) and from there only into Claude Code's own
 * `settings.json` in the agent home, on stdin of a script that prints nothing ([OwnProviderScript]).
 * It is registered with the redactor before anything else, so no log, diagnostics report or
 * analytics text can carry it. Endpoint and model are `oc.agentOwnProviders.<owner>`. Both names
 * are swept with the owner's profile (SecurityFeatureBindings), and the agent home that holds the
 * settings file is erased with it.
 *
 * AUTH-04: a profile linked to another agent home (`oc.phoneAgentOwner.<owner>` names another profile) runs that
 * home's Claude Code, which reads that home's settings. Nothing set under the linked profile would reach it, so
 * [save] and [remove] refuse with [OwnProviderProblem.Linked] before any store or settings write, what the profile
 * saved earlier is kept as it is, and [state] shows none of it as in use.
 */
@SingleIn(AppScope::class)
@Inject
@ContributesIntoSet(AppScope::class, binding = binding<PhoneOwnProviders>())
// One injected part per thing it reaches; only the graph builds it (AUTH-01 added the sign-in refresh).
class AppPhoneOwnProviders @Suppress("LongParameterList") constructor(
    private val app: Application,
    private val dispatchers: AppDispatchers,
    private val stores: PreviewStores,
    // AUTH-02: the phone agents themselves; their registry forgets a changed agent's sign-in before the change.
    private val phone: AppPhoneAgents,
    private val redactor: Redactor,
    private val providerAuth: ProviderAuthRefresh,
    private val appScope: AppCoroutineScope,
) : PhoneOwnProviders {
    private val lane = Mutex()
    private val linux by lazy { BuiltinLinux.get(app) }

    override val supported: Set<String> = OwnProviderAgents.supported.map { it.raw }.toSet()

    private fun store(owner: ProfileId): OwnProviderStore =
        OwnProviderStore(KvAgentPrefs(stores.prefs, stores.lanes.forProfile(owner)), StoreSecrets(stores), redactor::registerSecret)

    override val state: StateFlow<ImmutableMap<String, OwnProviderView>> =
        follow(persistentMapOf()) { owner ->
            owner?.takeIf { linkedTo(it) == null }?.let(::read) ?: persistentMapOf()
        }

    override val linked: StateFlow<Boolean> = follow(false) { owner -> owner?.let(::linkedTo) != null }

    /** [pick] of this phone's agent owner, again on each change of the owner or of the preferences. */
    private fun <T> follow(none: T, pick: (ProfileId?) -> T): StateFlow<T> =
        flow<T> {
                if (stores.warm() is Outcome.Failed) {
                    emit(none)
                    return@flow
                }
                emitAll(owned(pick))
            }
            .stateIn(appScope, SharingStarted.Eagerly, none)

    private fun <T> owned(pick: (ProfileId?) -> T): Flow<T> =
        combine(
            phone.state.map { it.owner }.distinctUntilChanged(),
            stores.prefs.changes.onStart { emit(emptySet()) },
        ) { owner, _ ->
            pick(owner)
        }

    /**
     * The other profile whose agent home [owner]'s phone agents run in, or null when they run in its own: the same
     * rule as [AppPhoneAgents]' agent owner (`oc.phoneAgentOwner.<owner>` when it holds a valid id, else the owner).
     */
    private fun linkedTo(owner: ProfileId): ProfileId? =
        (stores.prefs.get(AgentKeys.phoneAgentOwner(owner)) as? PrefValue.Str)
            ?.value
            ?.takeIf { LINK_ID.matches(it) }
            ?.let(::ProfileId)
            ?.takeIf { it != owner }

    private fun read(owner: ProfileId): ImmutableMap<String, OwnProviderView> =
        store(owner).read(owner).entries.associate { (agent, p) -> agent.raw to OwnProviderView(p.endpoint, p.model) }
            .toImmutableMap()

    override suspend fun save(agent: String, endpoint: String, key: String, model: String): Outcome<OwnProviderSave> =
        lane.withLock {
            if (key.isNotEmpty()) redactor.registerSecret(key)
            val owner = phone.state.value.owner ?: return@withLock Outcome.Failed(Failure.Unexpected())
            // AUTH-04: before any read or write of a store or the agent's settings.
            if (linkedTo(owner) != null) return@withLock Outcome.Ok(OwnProviderSave.Refused(OwnProviderProblem.Linked))
            val id = AgentId(agent)
            val store = store(owner)
            // Saving without replacing the key keeps the saved one.
            val typed =
                key.ifEmpty {
                    when (val kept = store.key(owner, id)) {
                        is Outcome.Failed -> return@withLock kept
                        is Outcome.Ok -> kept.value.orEmpty()
                    }
                }
            OwnProviderRules.problem(id, endpoint, typed, model)?.let {
                return@withLock Outcome.Ok(OwnProviderSave.Refused(it))
            }
            when (val saved = store.save(owner, id, endpoint, typed, model)) {
                is Outcome.Failed -> return@withLock saved
                is Outcome.Ok -> Unit
            }
            val provider = store.read(owner)[id] ?: return@withLock Outcome.Failed(Failure.Unexpected())
            when (val written = writeSettings(owner, id, OwnProviderScript.apply(provider, typed))) {
                is Outcome.Failed -> written
                is Outcome.Ok -> Outcome.Ok(OwnProviderSave.Saved)
            }
        }

    override suspend fun remove(agent: String): Outcome<OwnProviderSave> =
        lane.withLock {
            val owner = phone.state.value.owner ?: return@withLock Outcome.Failed(Failure.Unexpected())
            // AUTH-04: nothing is cleared or forgotten; the settings the agent reads are another profile's.
            if (linkedTo(owner) != null) return@withLock Outcome.Ok(OwnProviderSave.Refused(OwnProviderProblem.Linked))
            val id = AgentId(agent)
            // The agent's settings first: a key left there while the app forgot it could never be removed from here.
            when (val cleared = writeSettings(owner, id, OwnProviderScript.clear())) {
                is Outcome.Failed -> return@withLock cleared
                is Outcome.Ok -> Unit
            }
            when (val removed = store(owner).remove(owner, id)) {
                is Outcome.Failed -> removed
                is Outcome.Ok -> Outcome.Ok(OwnProviderSave.Saved)
            }
        }

    /**
     * Runs the settings script as the agent user; its output is never logged, the values ride on stdin only. However it
     * ends (also cut short), [providerAuth] hears of it: [agent]'s sign-in answers may no longer speak for them.
     * AUTH-02: before it starts, the registry forgets [agent]'s kept sign-in across app starts
     * ([AppPhoneAgents.settingsChanging]); when that cannot be written down, the script does not run.
     */
    private suspend fun writeSettings(owner: ProfileId, agent: AgentId, stdin: String): Outcome<Unit> =
        withContext(dispatchers.io) {
            var exit: Int? = null
            try {
                when (val forgotten = phone.settingsChanging(owner, agent)) {
                    is Outcome.Failed -> return@withContext forgotten
                    is Outcome.Ok -> Unit
                }
                val run =
                    linux.run(
                        OwnProviderScript.script(owner),
                        60,
                        agentUser = true,
                        logOutput = false,
                        stdin = stdin,
                    )
                exit = run.exitCode
                if (run.exitCode == OwnProviderScript.OK) Outcome.Ok(Unit)
                else Outcome.Failed(Failure.Unexpected(redactor.details("own provider settings: exit ${run.exitCode}")))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Outcome.Failed(Failure.Unexpected(Redacted.shape(e)))
            } finally {
                providerAuth.written(owner, agent, exit)
            }
        }
}

/** A profile id as [AppPhoneAgents] accepts one in `oc.phoneAgentOwner.<profile>`; anything else is no link. */
private val LINK_ID = Regex("[A-Za-z0-9_-]{1,80}")

/** The profile deletion finds the own-provider key (secure store) and its endpoint and model (preferences). */
internal object OwnProviderSweep {
    fun register(scope: ProfileScope) {
        scope.registerSecret(OwnProviderKeys.SECRETS_PREFIX, ":engine:agents")
        scope.register(
            KeyShape(
                OwnProviderKeys.PROVIDERS_PREFIX,
                KeyScope.Profile,
                PrefType.Str,
                ":engine:agents",
                "own provider endpoint and model per phone agent (never the key)",
            )
        )
    }
}
