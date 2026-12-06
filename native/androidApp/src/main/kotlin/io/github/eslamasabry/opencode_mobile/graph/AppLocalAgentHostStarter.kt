package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.common.BusyKind
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.data.kv.PrefValue
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.agents.catalog.AgentPins
import io.github.eslamasabry.oc.engine.connection.ServerConnections
import io.github.eslamasabry.oc.engine.profiles.SecretEdit
import io.github.eslamasabry.oc.engine.profiles.StoredProfile
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentHostStarter
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgents
import io.github.eslamasabry.oc.feature.agents.hub.phoneInstalledAgents
import io.github.eslamasabry.oc.protocol.paseo.gateway.PaseoProbeResult
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.agentsPhoneHelperProfile
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import io.github.eslamasabry.opencode_mobile.PhoneAgentHost
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString

/**
 * Starts the phone agent helper and connects its conversations. The Agents page calls it on its own once an agent is
 * installed; creating the binding never launches a process or changes a profile. Each failure names its real reason
 * (no built-in Linux, a helper that did not start, a key that could not be read, a helper that did not answer).
 */
@SingleIn(AppScope::class)
@Inject
@ContributesIntoSet(AppScope::class, binding = binding<PhoneAgentHostStarter>())
class AppLocalAgentHostStarter(
    private val app: Application,
    private val stores: PreviewStores,
    private val dispatchers: AppDispatchers,
    private val redactor: Redactor,
    private val phone: PhoneAgents,
    private val connections: ServerConnections,
    private val factory: AppPaseoGatewayFactory,
    private val stages: LaunchStages,
) : PhoneAgentHostStarter {
    private val lane = Mutex()

    /** The Paseo version the helper last answered with (a verified wire check). */
    @Volatile private var answeredVersion: String? = null

    /**
     * The phone check's connection steps: starts the helper like any connect (without saving the "Phone agents"
     * server) and answers the Paseo version it reported. A helper that already runs the expected version is kept.
     */
    suspend fun checkHelper(): Outcome<String?> {
        answeredVersion = null
        return when (val prepared = prepare(save = false, budgetMs = GATE_BUDGET_MS)) {
            is Outcome.Failed -> prepared
            is Outcome.Ok -> Outcome.Ok(answeredVersion)
        }
    }

    /**
     * After an automatic agent update: a running helper of another version than the pin is replaced by the pinned one
     * (the start refuses while the phone's work is not idle). Nothing is saved, and a helper that does not run is not
     * started: it runs the pinned version at its next start.
     */
    suspend fun restartForUpdate(): Outcome<Unit> =
        when (val prepared = prepare(save = false, budgetMs = GATE_BUDGET_MS, upgrade = true)) {
            is Outcome.Failed -> prepared
            is Outcome.Ok -> Outcome.Ok(Unit)
        }

    /**
     * Issue 147: a folder chosen in the phone's storage after the helper started is bound only by a new start. Replaces
     * the running helper (refused with Busy while an agent works) so the folder is there for every phone agent. Nothing
     * is saved.
     */
    suspend fun restartForFolder(): Outcome<Unit> =
        when (val prepared = prepare(save = false, budgetMs = GATE_BUDGET_MS, forceRestart = true)) {
            is Outcome.Failed -> prepared
            is Outcome.Ok -> Outcome.Ok(Unit)
        }

    override suspend fun connect(): Outcome<Unit> {
        // The lock covers the helper and the saved profile only: connecting the profile asks [ensureHelper] again
        // (it is the same path any later connection of this server takes), so it must not run under the lock.
        val id =
            when (val prepared = prepare(save = true, budgetMs = HelperAnswerWait.BUDGET_MS)) {
                is Outcome.Failed -> return prepared
                is Outcome.Ok -> prepared.value
            }
        // In the background: the Agents page must not change which server the home shows.
        return connections.connectInBackground(id)
    }

    /**
     * Cold start (Flutter built its agent sources from the phone profile with no visit to the Agents page): when an
     * agent is installed and no "Phone agents" source is saved, starts the helper and saves that source, without
     * connecting it or making it the active server. Ok(null) when nothing needed doing. Reads the install state only.
     */
    suspend fun adoptSource(): Outcome<ProfileId?> {
        when (val warm = stores.warm()) {
            is Outcome.Failed -> return warm
            is Outcome.Ok -> Unit
        }
        val saved =
            stores.profiles.profiles.value.any {
                it.profile.backend == BackendKind.Paseo &&
                    PhoneAgentRules.isHelperProfile(
                        it.id.raw,
                        (stores.prefs.get("oc.phoneAgentOwner.${it.id.raw}") as? PrefValue.Str)?.value,
                    )
            }
        // The rows are read at every start, saved source or not: New conversation lists the phone's agents from them,
        // and without this read they stayed empty until the Agents page was opened. What the saved registry knows is
        // published first, so no reader waits for the read's checks.
        phone.recall()
        phone.refresh()
        if (saved) return Outcome.Ok(null)
        val state = phone.state.value
        if (
            !PhoneConversationRules.shouldAdopt(
                state.available,
                state.needsRestart,
                phoneInstalledAgents(state).size,
                alreadySaved = false,
            )
        )
            return Outcome.Ok(null)
        return when (val prepared = prepare(save = true, budgetMs = GATE_BUDGET_MS)) {
            is Outcome.Failed -> prepared
            is Outcome.Ok -> Outcome.Ok(prepared.value)
        }
    }

    /**
     * Makes sure the helper behind the saved "Phone agents" server [id] runs and answers, starting it when it does
     * not (Flutter started it whenever that server was needed, not only from the Agents page). Nothing is saved.
     * Ok for any other server: only this one is the helper's own.
     */
    suspend fun ensureHelper(id: ProfileId): Outcome<Unit> {
        val owned = (stores.prefs.get("oc.phoneAgentOwner.${id.raw}") as? PrefValue.Str)?.value
        if (!PhoneAgentRules.isHelperProfile(id.raw, owned)) return Outcome.Ok(Unit)
        return when (val prepared = prepare(save = false, budgetMs = GATE_BUDGET_MS)) {
            is Outcome.Failed -> prepared
            is Outcome.Ok -> if (prepared.value == id) Outcome.Ok(Unit) else unavailable()
        }
    }

    /**
     * Stops and starts the helper behind the saved "Phone agents" server [id] again (refused with Busy while an agent
     * works). Nothing is saved. Unavailable for any other server.
     */
    suspend fun restartHelper(id: ProfileId): Outcome<Unit> {
        val owned = (stores.prefs.get("oc.phoneAgentOwner.${id.raw}") as? PrefValue.Str)?.value
        if (!PhoneAgentRules.isHelperProfile(id.raw, owned)) {
            return Outcome.Failed(Failure.Unavailable(FeatureId("restartAgentHelper")))
        }
        return when (val prepared = prepare(save = false, budgetMs = GATE_BUDGET_MS, forceRestart = true)) {
            is Outcome.Failed -> prepared
            is Outcome.Ok -> if (prepared.value == id) Outcome.Ok(Unit) else unavailable()
        }
    }

    private suspend fun prepare(
        save: Boolean,
        budgetMs: Long,
        upgrade: Boolean = false,
        forceRestart: Boolean = false,
    ): Outcome<ProfileId> = lane.withLock {
        if (phone.state.value.needsRestart) return@withLock unavailable()
        when (val warm = stores.warm()) {
            is Outcome.Failed -> return@withLock warm
            is Outcome.Ok -> Unit
        }
        val profile =
            (stores.prefs.get("oc.builtinServerOwner") as? PrefValue.Str)
                ?.value
                ?.takeIf { ID.matches(it) }
                ?.let(::ProfileId) ?: return@withLock unavailable()
        if (stores.profiles.profile(profile) == null) return@withLock unavailable()
        val owner =
            (stores.prefs.get("oc.phoneAgentOwner.${profile.raw}") as? PrefValue.Str)
                ?.value
                ?.takeIf { ID.matches(it) }
                ?.let(::ProfileId) ?: profile
        val key = "oc.agentHostSecret.${owner.raw}"
        val read =
            when (val value = stores.secrets.read(key)) {
                is Outcome.Failed -> return@withLock value
                is Outcome.Ok -> value.value
            }
        if (read != null && !PASSWORD.matches(read)) return@withLock unavailable()
        val password =
            read
                ?: ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") {
                    "%02x".format(it)
                }
        redactor.registerSecret(password)
        if (read == null)
            when (val saved = stores.secrets.write(key, password)) {
                is Outcome.Failed -> return@withLock saved
                is Outcome.Ok -> Unit
            }
        // Issue 147: the person's own agents join the catalog's in the helper's config.
        val config = phoneHelperConfig(stores, owner.raw, redactor::registerSecret)
        // The stage source: the helper's own start, from here until it answers.
        val stageId = ProfileId("${owner.raw}$SUFFIX")
        stages.helperStarting(stageId, true)
        try {
            val started =
                withContext(dispatchers.io) {
                    try {
                        val linux = BuiltinLinux.get(app)
                        if (!linux.installed) Outcome.Failed(Failure.Runtime(RuntimeProblem.NotInstalled))
                        else if (phone.state.value.needsRestart) unavailable()
                        else {
                            linux.startPhoneAgentHelper(
                                owner.raw,
                                password,
                                config,
                                expectedHelperVersion = AgentPins.builtIn.paseo.version,
                                // As the Flutter app's ordinary start: an older tested helper runs as it is. The automatic
                                // update asks for the pinned one instead (no tested older version stands in for it).
                                testedHelperVersions =
                                    if (upgrade) emptySet() else AgentPins.builtIn.paseoTestedVersions.toSet(),
                                restartIfVersionChanged = upgrade,
                                forceRestart = forceRestart,
                            )
                            Outcome.Ok(Unit)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // A helper that is missing or too old to run is its own reason, with its own way forward; an agent
                        // still working refuses a restart until it is done.
                        Outcome.Failed(
                            when (PhoneAgentHost.failureCode(e)) {
                                "helper_update_required" -> Failure.Runtime(RuntimeProblem.HelperUpdateRequired)
                                "agent_host_busy" -> Failure.Busy(BusyKind.SessionBusy)
                                else -> Failure.Runtime(RuntimeProblem.ServerStartUnavailable)
                            }
                        )
                    }
                }
            if (started is Outcome.Failed) return@withLock started
            // A live authenticated wire check, rather than a process handle, admits the connection.
            // The helper may still be starting (20 s or more on a slow phone): ask again as the Flutter app did.
            val answer =
                HelperAnswerWait.until(
                    now = { android.os.SystemClock.elapsedRealtime() },
                    pause = { kotlinx.coroutines.delay(it) },
                    done = { it !is PaseoProbeResult.Refused || !HelperAnswerWait.stillStarting(it.failure) },
                    budgetMs = budgetMs,
                ) {
                    factory.paseo.checkConnection(ADDRESS, password, FOLDER)
                }
            when (val checked = answer) {
                is PaseoProbeResult.Refused -> return@withLock Outcome.Failed(checked.failure)
                is PaseoProbeResult.InvalidInput -> return@withLock unavailable()
                is PaseoProbeResult.Verified -> answeredVersion = checked.version
            }
            if (phone.state.value.needsRestart || stores.profiles.profile(profile) == null)
                return@withLock unavailable()
        } finally {
            stages.helperStarting(stageId, false)
        }
        val id = ProfileId("${owner.raw}$SUFFIX")
        if (!save) return@withLock Outcome.Ok(id)
        val existing = stores.profiles.profile(id)?.profile
        if (
            existing != null &&
                (existing.backend != BackendKind.Paseo ||
                    existing.baseUrl != ADDRESS ||
                    existing.codexDirectory != FOLDER)
        )
            return@withLock unavailable()
        when (
            val mapped =
                stores.prefs.commit(stores.lanes.forProfile(id)) {
                    putString("oc.phoneAgentOwner.${id.raw}", owner.raw)
                }
        ) {
            is Outcome.Failed -> return@withLock mapped
            is Outcome.Ok -> Unit
        }
        // Saved under the phone's own name: the helper is part of This phone, and every place that names a connection
        // (a chat's header, an alert, All conversations) must read This phone, never a second server.
        val name = stores.helperName(profile, getString(Res.string.agentsPhoneHelperProfile))
        when (
            val saved =
                stores.profiles.upsert(
                    existing?.copy(name = name)
                        ?: StoredProfile(
                            id,
                            name,
                            ADDRESS,
                            backend = BackendKind.Paseo,
                            codexDirectory = FOLDER,
                        ),
                    SecretEdit.Set(password),
                )
        ) {
            is Outcome.Failed -> return@withLock saved
            is Outcome.Ok -> Unit
        }
        Outcome.Ok(id)
    }

    private fun unavailable(): Outcome.Failed =
        Outcome.Failed(Failure.Runtime(RuntimeProblem.Generic))

    companion object {
        /** The saved helper profile is `<owner>-agents`. */
        const val SUFFIX = "-agents"
        private const val GATE_BUDGET_MS = 30_000L
        private const val ADDRESS = "ws://127.0.0.1:4099"
        private const val FOLDER = "/root/projects"
        private val ID = Regex("[A-Za-z0-9_-]{1,80}")
        private val PASSWORD = Regex("[a-f0-9]{64}")
    }
}
