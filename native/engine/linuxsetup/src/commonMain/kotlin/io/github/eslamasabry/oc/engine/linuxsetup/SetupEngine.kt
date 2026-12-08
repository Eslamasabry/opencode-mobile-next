package io.github.eslamasabry.oc.engine.linuxsetup

import io.github.eslamasabry.oc.core.security.Redactor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

/** What the tools inventory knows: the installed optional ids, or that the phone could not be asked. */
public sealed interface SetupInventory {
    public data class Known(val ids: Set<String>) : SetupInventory

    /** A busy, failed or incomplete probe: never an empty inventory, never a removal of prior tools. */
    public data object Unknown : SetupInventory
}

/** Why [SetupEngine.run] refused before anything ran. */
public data class SetupRunRefusal(val code: String)

/** Details of a start the runner refused with nothing running: plain words, never the host's own text. */
private const val START_REFUSED = "The phone setup could not start. Try again."

/** Details when setup.json or the Linux status could not be read before a start. */
private const val STATUS_UNREADABLE = "The phone could not read the setup's state. Try again."

/**
 * The phone setup engine's portable core (port of ChannelSetupEngine in lib/builtin/setup/setup_engine.dart): starting
 * a job (check first, hand the rest to the native runner), turning setup.json into [progress], timing finished steps,
 * and the shared tools inventory. Polling and the app-side voice step stay with the Android wiring.
 */
public class SetupEngine(
    private val host: SetupLinuxHost,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val toolsChanged: SetupToolsChanged,
    public val kind: SetupHostKind = SetupHostKind.Builtin,
    private val components: (Map<String, Map<String, String>>) -> List<SetupComponent> = { setupComponentRegistry(params = it) },
    private val trace: SetupTrace = SetupTrace.None,
    private val log: (() -> String) -> Unit = {},
    private val redactor: Redactor = Redactor(),
    private val wrapper: SetupScriptWrapper = SetupScriptWrapper { it },
    private val titles: SetupComponentTitles = SetupComponentTitles(),
    private val texts: SetupNotificationTexts = SetupNotificationTexts(),
) {
    private val state = MutableStateFlow(SetupProgress.Idle)
    public val progress: StateFlow<SetupProgress> = state.asStateFlow()

    public val registry: List<SetupComponent> get() = components(emptyMap())

    private var jobComponents: List<SetupComponent> = emptyList()
    private val floors = mutableMapOf<String, Double>()
    private var floorsJob: String? = null
    private val traced = mutableSetOf<String>()

    private fun publish(next: SetupProgress) {
        val previous = state.value
        state.value = next
        if (next.ended && (!previous.ended || previous.jobId != next.jobId)) toolsChanged.bump()
    }

    // ---- start ---------------------------------------------------------------------------------------------------

    /** The run() still going: a second start waits for it instead of handing a second job to the phone. */
    private var inFlight: CompletableDeferred<Unit>? = null

    /** The app-run steps a page has claimed, by job id: one page runs a job's "Start OpenCode" step. */
    private val claimedSteps = mutableSetOf<String>()

    /**
     * Starts (or continues) a job for [ids] plus what they depend on. A running job is watched, never restarted; a
     * start while another run() is unfinished joins it (one job, one hand-over) and returns when it ends.
     * Unexpected failures publish a failed job whose Details are plain words; they are never thrown at the caller.
     */
    public suspend fun run(ids: Set<String>, params: Map<String, Map<String, String>> = emptyMap()): SetupRunRefusal? {
        val running = inFlight
        if (running != null) {
            running.await()
        } else {
            val mine = CompletableDeferred<Unit>()
            inFlight = mine
            try {
                startOrWatch(ids, params)
            } finally {
                inFlight = null
                mine.complete(Unit)
            }
        }
        return null
    }

    /** Claims the app-run step of [jobId] for one page: false when another page already runs it. */
    public fun claimStep(jobId: String): Boolean = claimedSteps.add(jobId)

    /** Gives a claim back: the page running the step closed before it returned, so another page may run it. */
    public fun releaseStep(jobId: String) {
        claimedSteps.remove(jobId)
    }

    /** Why setup.json or the Linux status could not be read before a start; [code] is the host's code, if any. */
    private class Unreadable(val code: String?)

    private suspend fun startOrWatch(ids: Set<String>, params: Map<String, Map<String, String>>) {
        val (last, unreadable) = readLastJob()
        when {
            unreadable != null -> failStart(unreadable.code, STATUS_UNREADABLE)
            last != null && last.state == "running" -> show(last)
            else -> startJob(ids, effectiveJobParams(params, last))
        }
    }

    /** The last job on the phone, and why it could not be read (then nothing may start). */
    private suspend fun readLastJob(): Pair<SetupJobRecord?, Unreadable?> {
        val read = host.setupStatus()
        val text = (read as? HostReply.Ok)?.value
        val record = SetupJobRecord.parse(text)
        val unreadable =
            when {
                read is HostReply.Refused -> Unreadable(read.code ?: read.message)
                text != null && record == null -> Unreadable(null)
                record == null -> (host.status() as? HostReply.Refused)?.let { Unreadable(it.code ?: it.message) }
                else -> null
            }
        return record to unreadable
    }

    private suspend fun startJob(ids: Set<String>, effective: Map<String, Map<String, String>>) {
        val job = selection(effective, ids) ?: return
        jobComponents = job
        val jobId = "setup-${clock.now().toEpochMilliseconds()}"
        resetFloors(jobId)
        emitLocal(jobId, job.associate { it.id to ComponentProgress(it.id, ComponentState.Checking) })
        val checks = check(job, requireComplete = false) ?: emptyMap()
        emitLocal(jobId, afterChecks(job, checks))
        val specs = planSetupJob(components(effective), ids, checks, effective, wrapper, titles).specs
        handOver(jobId, specs, effective)
    }

    /** The job for [ids]; null (and a failed start) when the registry could not be expanded. */
    private fun selection(effective: Map<String, Map<String, String>>, ids: Set<String>): List<SetupComponent>? =
        try {
            expandSelection(components(effective), ids)
        } catch (error: RuntimeException) {
            val details = redactor.redact("${error::class.simpleName}: ${error.message}")
            log { "setup: start failed $details" }
            failStart(null, START_REFUSED)
            null
        }

    private fun afterChecks(job: List<SetupComponent>, checks: Map<String, SetupCheckResult>) =
        job.associate { component ->
            val check = checks[component.id]
            component.id to
                if (check?.ok == true) {
                    ComponentProgress(component.id, ComponentState.Skipped, version = check.version)
                } else {
                    ComponentProgress(component.id, ComponentState.Pending)
                }
        }

    /**
     * Hands the job to the runner. The runner takes one job at a time: when it refused because a job is already
     * running (another start got there first), that job is shown as running, never as failed.
     */
    private suspend fun handOver(
        jobId: String,
        specs: List<SetupRunnerSpec>,
        effective: Map<String, Map<String, String>>,
    ) {
        val handed = host.startSetup(jobId, specs, effective, texts) as? HostReply.Refused ?: return
        val now = SetupJobRecord.parse((host.setupStatus() as? HostReply.Ok)?.value)
        if (now != null && now.state == "running") {
            show(now)
        } else {
            log { "setup: start refused ${redactor.redact(handed.message)}" }
            failStart(handed.code, START_REFUSED)
        }
    }

    private fun failStart(code: String?, details: String) {
        val problem =
            if (isRuntimeOwnershipFailure(code)) SetupProblem.RuntimeOwnershipUnknown else SetupProblem.StartFailed(redactor.redact(details))
        val shown = state.value.components.associateBy { it.id }
        val rows = jobComponents.map { shown[it.id] ?: ComponentProgress(it.id, ComponentState.Pending) }
        publish(
            SetupProgress(
                jobId = state.value.jobId ?: "setup-${clock.now().toEpochMilliseconds()}",
                state = SetupState.Failed,
                components = rows,
                overall = overallFraction(jobComponents, rows, floors),
                error = problem,
            ),
        )
    }

    private fun emitLocal(jobId: String, rows: Map<String, ComponentProgress>) {
        val list = jobComponents.map { rows[it.id] ?: ComponentProgress(it.id, ComponentState.Pending) }
        publish(
            SetupProgress(
                jobId = jobId, state = SetupState.Running, components = list,
                overall = overallFraction(jobComponents, list, floors),
            ),
        )
    }

    /**
     * Checks [job]: the Linux base by asking Android whether it is installed, the rest in one run. Null when the phone
     * could not be asked completely and [requireComplete] (an incomplete probe is not evidence of absence).
     */
    private suspend fun check(job: List<SetupComponent>, requireComplete: Boolean): Map<String, SetupCheckResult>? {
        val started = clock.now()
        val result = checkUntraced(job, requireComplete)
        trace.recordDuration(
            "setup.check", (clock.now() - started).inWholeMilliseconds,
            mapOf("components" to "${job.size}"), result == null,
        )
        return result
    }

    private suspend fun checkUntraced(job: List<SetupComponent>, requireComplete: Boolean): Map<String, SetupCheckResult>? {
        val status = host.status()
        if (status is HostReply.Refused) return if (requireComplete) null else emptyMap()
        if (!(status as HostReply.Ok).value.installed) return emptyMap()
        val scripts =
            job.filter { !it.jobStep && !it.app && it.checkScript.isNotBlank() }.associate { it.id to it.checkScript }
        val results = linkedMapOf<String, SetupCheckResult>()
        if (scripts.isNotEmpty()) {
            when (val run = host.run(combinedCheckScript(scripts))) {
                is HostReply.Refused -> if (requireComplete) return null
                is HostReply.Ok -> {
                    val checks = parseCombinedChecks(run.value.output)
                    if (requireComplete && (!run.value.ok || scripts.keys.any { it !in checks })) return null
                    results.putAll(checks)
                }
            }
        }
        // Android's own marker is the truth for the base; its script only supplies the version.
        for (component in job.filter { it.native }) {
            results[component.id] = SetupCheckResult(true, results[component.id]?.version)
        }
        return results
    }

    // ---- restore ----------------------------------------------------------------------------------------------------

    /**
     * Reads the persisted job (after an app restart) into [progress]. A job gone from disk is no longer shown. While a
     * run() is unfinished it owns [progress], so nothing changes (checked again after the read, which suspends).
     */
    public suspend fun restore() {
        if (inFlight != null) return
        val read = host.setupStatus() as? HostReply.Ok ?: return
        if (inFlight == null) showRead(read.value)
    }

    private fun showRead(text: String?) {
        val record = SetupJobRecord.parse(text)
        if (record != null) {
            show(record)
        } else {
            val held = state.value.state
            if (held != SetupState.Idle && held != SetupState.Running) publish(SetupProgress.Idle)
        }
    }

    private fun show(record: SetupJobRecord) {
        if (jobComponents.isEmpty() || state.value.jobId != record.jobId || jobComponents.size != record.components.size) {
            val all = components(record.params).associateBy { it.id }
            jobComponents = record.components.map { all[it.id] ?: SetupComponent(id = it.id) }
        }
        resetFloors(record.jobId)
        traceFinished(record)
        publish(progressFromRecord(record, jobComponents, clock.now(), redactor, floors))
    }

    /** Each finished component, and the finished job, as spans timed by the native runner's own clock, once. */
    private fun traceFinished(record: SetupJobRecord) {
        for (component in record.components) {
            val started = component.startedAt ?: continue
            val ended = component.endedAt ?: continue
            if (component.state != "done" && component.state != "failed") continue
            if (!traced.add("${record.jobId}/${component.id}")) continue
            trace.recordDuration("setup.component", ended - started, mapOf("id" to component.id), component.state == "failed")
        }
        if (record.state != "running" && record.startedAt > 0 && record.updatedAt >= record.startedAt &&
            traced.add("${record.jobId}/")
        ) {
            trace.recordDuration(
                "setup.job", record.updatedAt - record.startedAt, mapOf("state" to record.state), record.state != "done",
            )
        }
    }

    private fun resetFloors(jobId: String) {
        if (floorsJob == jobId) return
        floorsJob = jobId
        floors.clear()
    }

    // ---- inventory --------------------------------------------------------------------------------------------------

    private class PendingRead(val revision: Int, val read: Deferred<SetupInventory>)

    private val inventoryLock = Mutex()
    private var pending: PendingRead? = null
    private var lastRead: Pair<Int, SetupInventory>? = null

    /**
     * Ids of optional components installed now, from the host's checks. Concurrent consumers share one live probe; a
     * completed read is not cached; a tools change discards an older in-flight read. A busy, failed or incomplete
     * probe is [SetupInventory.Unknown]; a missing Linux is an authoritative empty inventory.
     */
    public suspend fun installedOptional(): SetupInventory {
        var retry = false
        while (true) {
            val revision = toolsChanged.revision.value
            val read =
                inventoryLock.withLock {
                    val done = lastRead
                    val current = pending
                    when {
                        // A read that went stale takes a newer read of the current revision, never a third probe.
                        retry && done != null && done.first == revision -> return done.second
                        current != null && current.revision == revision -> current.read
                        else -> scope.async { readInstalledOptional() }.also { pending = PendingRead(revision, it) }
                    }
                }
            val result = read.await()
            inventoryLock.withLock {
                if (pending?.read === read) {
                    pending = null
                    lastRead = revision to result
                }
            }
            if (revision == toolsChanged.revision.value) return result
            retry = true
        }
    }

    private suspend fun readInstalledOptional(): SetupInventory {
        val optional = registry.filter { !it.required && !it.jobStep && !it.app }
        if (optional.isEmpty()) return SetupInventory.Known(emptySet())
        val checks = check(optional, requireComplete = true) ?: return SetupInventory.Unknown
        return SetupInventory.Known(optional.filter { checks[it.id]?.ok == true }.map { it.id }.toSet())
    }
}
