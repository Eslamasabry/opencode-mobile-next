package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.data.kv.PrefValue
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.OwnerId
import io.github.eslamasabry.oc.engine.agents.catalog.AgentCatalog
import io.github.eslamasabry.oc.engine.agents.guard.AgentInstallGuard
import io.github.eslamasabry.oc.engine.agents.guard.requiredSetupFreeBytes
import io.github.eslamasabry.oc.engine.agents.install.AgentSetupComponent
import io.github.eslamasabry.oc.engine.agents.install.AgentSetupFailure
import io.github.eslamasabry.oc.engine.agents.install.AgentSetupJob
import io.github.eslamasabry.oc.engine.agents.install.AgentSetupJobState
import io.github.eslamasabry.oc.engine.agents.install.AgentSetupJobs
import io.github.eslamasabry.oc.engine.agents.scripts.AgentPackageStep
import io.github.eslamasabry.oc.engine.agents.scripts.AgentPhoneScripts
import io.github.eslamasabry.oc.engine.agents.scripts.PaseoLockCodec
import io.github.eslamasabry.oc.engine.agents.scripts.PaseoPhoneScripts
import io.github.eslamasabry.oc.engine.agents.scripts.SetupPrelude
import io.github.eslamasabry.oc.engine.profiles.ProfileCloser
import io.github.eslamasabry.oc.ui.words.res.*
import io.github.eslamasabry.opencode_mobile.BuildConfig
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import io.github.eslamasabry.opencode_mobile.SetupDiskSpace
import io.github.eslamasabry.opencode_mobile.SetupRunner
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import org.json.JSONObject

/**
 * Durable setup in the existing native job runner. It shares the global installer slot with phone
 * setup.
 */
@SingleIn(AppScope::class)
@Inject
@ContributesIntoSet(AppScope::class, binding = binding<ProfileCloser>())
class NativeAgentSetupJobs(
    private val app: Application,
    private val stores: PreviewStores,
    private val dispatchers: AppDispatchers,
    private val payloads: PhonePayloadGuard,
) : AgentSetupJobs, ProfileCloser {
    override val owner: String = ":engine:agents"
    private val denied = ConcurrentHashMap.newKeySet<ProfileId>()
    private val admission = Any()
    private val linux by lazy { BuiltinLinux.get(app) }
    private val runner by lazy { SetupRunner.get(app) }
    val guard = AgentInstallGuard(BuildConfig.AGENT_INSTALL_MIN_FREE_BYTES)

    override suspend fun anySetupRunning(): Boolean? =
        (native { runner.running || status()?.optString("state") == "running" } as? Outcome.Ok)
            ?.value

    override suspend fun freeBytes(): Long? =
        (native { app.filesDir.usableSpace.coerceAtLeast(0L) } as? Outcome.Ok)?.value

    override suspend fun start(
        owner: OwnerId,
        agent: AgentId,
        components: List<AgentSetupComponent>,
    ): Outcome<Unit> {
        val texts =
            SetupRunner.Texts(
                getString(Res.string.phoneSetupNotificationChannel),
                getString(Res.string.phoneSetupNotificationTitle),
                getString(Res.string.phoneSetupNotificationProgress, "{percent}"),
                getString(Res.string.phoneSetupNotificationDone),
                getString(Res.string.phoneSetupNotificationStopped),
            )
        val packageNames = mapOf(
            AgentPackageStep.Essentials to getString(Res.string.phoneSetupEssentialsShort),
            AgentPackageStep.Python to getString(Res.string.linuxRuntimePythonTitle),
        )
        // The start phase holds the one install gate (the setup engine's checks hold it too): busy keeps the try.
        if (!payloads.installGate.tryLock()) return Outcome.Failed(Failure.Runtime(RuntimeProblem.SlotBusy))
        try {
            val handed =
                native {
                    check(admitted(owner)) { "unavailable" }
                    val descriptor = AgentCatalog.builtIn.byId(agent) ?: error("unavailable")
                    val estimate = guard.downloadBytesFor(descriptor) ?: error("unavailable")
                    val installed =
                        descriptor.recipe?.artifacts?.values?.mapNotNull { it.installedBytes }?.maxOrNull()
                    val required = if (components.any { it.id == "agent-${agent.raw}" }) {
                        requiredSetupFreeBytes(estimate, installed)
                    } else SetupDiskSpace.MIN_INSTALL_BYTES
                    check(app.filesDir.usableSpace >= required) { "storage" }
                    val lock =
                        app.assets.open("agents/paseo-package-lock.json").bufferedReader().use {
                            it.readText()
                        }
                    val paseo =
                        PaseoPhoneScripts.install(
                            lock,
                            object : PaseoLockCodec {
                                override fun sha256Hex(bytes: ByteArray): String =
                                    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
                                        "%02x".format(it)
                                    }

                                override fun gzip(bytes: ByteArray): ByteArray =
                                    ByteArrayOutputStream().use { out ->
                                        GZIPOutputStream(out).use { it.write(bytes) }
                                        out.toByteArray()
                                    }
                            },
                        )
                    // Flutter ran each component's own check first: a step already in place is not run again (the Node
                    // download and Paseo's `npm ci` are the long ones). A check that cannot run leaves the step to run.
                    val inPlace =
                        if (!linux.installed) emptySet()
                        else
                            PhoneAgentRules.satisfiedSteps(
                                buildMap {
                                    AgentPackageStep.entries.forEach { put(it.id, it.check) }
                                    put("agent-node", PaseoPhoneScripts.nodeCheck)
                                    put("agent-paseo", PaseoPhoneScripts.check)
                                    put("agent-${agent.raw}", AgentPhoneScripts.check(descriptor))
                                }.filterKeys { id -> components.any { it.id == id } }
                            ) { script ->
                                try {
                                    linux.run(script, 120, agentUser = true, logOutput = false).exitCode
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    null
                                }
                            }
                    val specs = components.map { component ->
                        val packageStep = AgentPackageStep.entries.firstOrNull { it.id == component.id }
                        val script = packageStep?.install ?:
                            when (component.id) {
                                "linux" -> null
                                "agent-user" -> AgentPhoneScripts.bootstrapUser
                                "agent-node" -> PaseoPhoneScripts.nodeInstall
                                "agent-paseo" -> paseo
                                "agent-${agent.raw}" -> AgentPhoneScripts.install(descriptor)
                                else -> error("unavailable")
                            }
                        SetupRunner.Spec(
                            id = component.id,
                            script = script?.let(SetupPrelude::with),
                            native = component.id == "linux",
                            step = false,
                            weight = 1.0,
                            skipped = (component.id == "linux" && linux.installed) || component.id in inPlace,
                            version = null,
                            stage = packageNames[packageStep],
                            labels = emptyMap(),
                            data = buildMap {
                                put("requiredFreeBytes", required.toString())
                                if (packageStep != null) {
                                    val estimateBytes = if (component.id in inPlace) 0L else packageStep.downloadBytes
                                    put("downloadBytes", estimateBytes.toString())
                                }
                            },
                            agentUser = component.agentUser,
                        )
                    }
                    // Deletion revokes and drains the same admission lock before the profile sweep.
                    val mutation =
                        when (val claim = payloads.beginMutation(owner)) {
                            is Outcome.Failed -> error("busy")
                            is Outcome.Ok -> claim.value
                        }
                    try {
                        synchronized(admission) {
                            check(admitted(owner)) { "unavailable" }
                            handOffAgentStart(
                                owner = owner,
                                agent = agent,
                                isRunning = { runner.running },
                                runningJob = { currentRunningJob() },
                                startRunner = { jobId ->
                                    runner.start(
                                        jobId,
                                        specs,
                                        JSONObject().put("agentOwner", owner.raw).put("agentId", agent.raw),
                                        texts,
                                    )
                                },
                            )
                        }
                    } finally {
                        mutation.release()
                    }
                }
            return when (handed) {
                is Outcome.Ok -> handed.value
                is Outcome.Failed -> handed
            }
        } finally {
            payloads.installGate.unlock()
        }
    }

    override suspend fun job(owner: OwnerId): Outcome<AgentSetupJob?> = native {
        val snapshot = status() ?: return@native null
        val params = snapshot.optJSONObject("params") ?: return@native null
        if (params.optString("agentOwner") != owner.raw) return@native null
        val agent = AgentId(params.optString("agentId"))
        check(AgentCatalog.builtIn.byId(agent) != null) { "unavailable" }
        val current = snapshot.optString("current").takeIf { it.isNotEmpty() && it != "null" }
        val component = current?.let { snapshot.optJSONObject("components")?.optJSONObject(it) }
        AgentSetupJob(
            agent,
            when (snapshot.optString("state")) {
                "running" -> AgentSetupJobState.Running
                "done" -> AgentSetupJobState.Done
                "failed" -> AgentSetupJobState.Failed
                else -> AgentSetupJobState.Interrupted
            },
            current,
            component?.optLong("done", -1L)?.takeIf { it >= 0 },
            component?.optLong("total", -1L)?.takeIf { it > 0 },
            if (snapshot.optString("state") == "failed") failure(snapshot) else null,
        )
    }

    override suspend fun cancel(owner: OwnerId, agent: AgentId): Outcome<Unit> = stop(owner, agent)

    private suspend fun stop(profile: ProfileId, agent: AgentId?): Outcome<Unit> {
        val stopped = native {
            val snapshot = status() ?: return@native false
            val params = snapshot.optJSONObject("params") ?: return@native false
            if (
                params.optString("agentOwner") != profile.raw ||
                    (agent != null && params.optString("agentId") != agent.raw)
            )
                return@native false
            runner.cancel()
            true
        }
        if (stopped is Outcome.Failed) return stopped
        if ((stopped as Outcome.Ok).value) {
            val ended =
                withTimeoutOrNull(15_000) {
                    while (withContext(dispatchers.io) { runner.running }) delay(100)
                    true
                } ?: false
            if (!ended) return Outcome.Failed(Failure.Runtime(RuntimeProblem.SlotBusy))
        }
        return Outcome.Ok(Unit)
    }

    private fun status(): JSONObject? = runner.status()?.let(::JSONObject)

    private fun currentRunningJob(): RunningAgentJob? =
        status()?.let { snapshot ->
            val params = snapshot.optJSONObject("params")
            RunningAgentJob(
                state = snapshot.optString("state"),
                agentOwner = params?.optString("agentOwner")?.takeIf { it.isNotEmpty() },
                agentId = params?.optString("agentId")?.takeIf { it.isNotEmpty() },
            )
        }

    /** The last failed job's fixed message, for Details; null when the last job did not fail. */
    fun lastFailureText(): String? =
        try {
            status()?.takeIf { it.optString("state") == "failed" }?.optString("error")?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }

    private fun admitted(profile: ProfileId): Boolean =
        profile !in denied &&
            stores.profiles.profile(profile) != null &&
            (stores.prefs.get("oc.builtinServerOwner") as? PrefValue.Str)?.value == profile.raw

    // AgentInstallFailureRules reads the agent's own version check first (AgentVersionCheck), then the job's words.
    private fun failure(snapshot: JSONObject): AgentSetupFailure =
        AgentInstallFailureRules.of(
            snapshot.optString("error"),
            snapshot.optString("logTail"),
            snapshot.optString("errorCode").takeIf { !snapshot.isNull("errorCode") },
        )

    override fun stopAdmission(profile: ProfileId) {
        synchronized(admission) { denied.add(profile) }
    }

    override suspend fun drain(profile: ProfileId): Outcome<Unit> = stop(profile, null)

    override fun reopen(profile: ProfileId) {
        synchronized(admission) { denied.remove(profile) }
    }

    private suspend fun <T> native(block: () -> T): Outcome<T> =
        withContext(dispatchers.io) {
            try {
                Outcome.Ok(block())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Outcome.Failed(Failure.Runtime(RuntimeProblem.Generic))
            }
        }

    internal data class RunningAgentJob(
        val state: String,
        val agentOwner: String?,
        val agentId: String?,
    )

    internal companion object {
        internal fun handOffAgentStart(
            owner: OwnerId,
            agent: AgentId,
            isRunning: () -> Boolean,
            runningJob: () -> RunningAgentJob?,
            startRunner: (jobId: String) -> Unit,
        ): Outcome<Unit> {
            val active = runningJob()?.takeIf { it.state == "running" }
            if (isRunning() || active != null) {
                val sameAgent = active != null && active.agentOwner == owner.raw && active.agentId == agent.raw
                return if (sameAgent) Outcome.Ok(Unit) else Outcome.Failed(Failure.Runtime(RuntimeProblem.SlotBusy))
            }
            startRunner("agent-${UUID.randomUUID()}")
            return Outcome.Ok(Unit)
        }
    }
}
