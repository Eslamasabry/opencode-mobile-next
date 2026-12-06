package io.github.eslamasabry.opencode_mobile

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileWriter
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Fresh storage admission for setup and the private agent host. */
object SetupDiskSpace {
    const val MIN_INSTALL_BYTES = 300_000_000L
    const val MIN_LAUNCH_BYTES = 128_000_000L
    private const val LOW_SPACE =
        "There is not enough free space on this phone. Free some storage and try again."

    fun requiredInstallBytes(downloadBytes: Long): Long {
        val nonnegative = downloadBytes.coerceAtLeast(0L)
        val doubled = if (nonnegative > Long.MAX_VALUE / 2L) Long.MAX_VALUE else nonnegative * 2L
        return maxOf(doubled, MIN_INSTALL_BYTES)
    }

    fun error(directory: File, requiredBytes: Long): String? {
        var existing = directory
        while (!existing.exists()) {
            existing = existing.parentFile ?: return LOW_SPACE
        }
        return if (existing.usableSpace >= requiredBytes) null else LOW_SPACE
    }
}

/**
 * Runs a phone setup job (docs/design/phone-setup-v2-2026-09-24.md, "Running a
 * setup job"): the components the app asked for, in order, on one background
 * thread of this process, under a foreground service so it survives the app
 * leaving the screen.
 *
 * The app decides what to run and hands over finished scripts; this class
 * only runs them, reads their `::oc` lines, and keeps `files/linux/setup.json`
 * current so the job's state outlives the process. Three kinds of component:
 * - `native`: the Linux base itself, downloaded and unpacked here;
 * - `step`: done by the app (starting OpenCode); the job waits for
 *   [completeStep];
 * - anything else: a script run inside Ubuntu.
 * A component the app found installed arrives as `skipped` and is only
 * recorded, so the checklist and the percent cover the whole job.
 */
class SetupRunner private constructor(private val env: SetupRunnerEnv) {
    class Spec(
        val id: String,
        val script: String?,
        val native: Boolean,
        val step: Boolean,
        val weight: Double,
        val skipped: Boolean,
        val version: String?,
        val stage: String?,
        val labels: Map<String, String>,
        val data: Map<String, String>,
        val agentUser: Boolean = false,
    )

    /** What the ongoing notification says; the app sends it localised. */
    class Texts(
        val channel: String,
        val title: String,
        /** Holds `{percent}`. */
        val progress: String,
        val done: String,
        val stopped: String,
    )

    private val context: Context? = env.context
    private val linux: BuiltinLinux by lazy(env.linux)
    private val file = File(env.home, "setup.json")
    val logFile = File(env.home, "setup.log")

    private val lock = Object()
    private var job: SetupJobState? = null
    private var params: JSONObject? = null
    private var texts: Texts? = null
    private var worker: Thread? = null
    private var process: Process? = null
    @Volatile private var cancelled = false
    private var stepResult: Pair<Boolean, String?>? = null
    private var stepVersion: String? = null
    private val tail = LogTail()
    private var log: FileWriter? = null

    // setup.json is written at most four times a second, the notification
    // at most once a second; state changes are written at once.
    private var dirty = false
    private var lastNotified = 0L
    private var lastNotifiedText = ""

    init {
        // A job this process did not start cannot be running: the process
        // that ran it is gone. Say so on disk before anyone reads it.
        read()?.let { stale ->
            if (stale.state == "running") {
                stale.markInterrupted(env.clock())
                job = stale
                try {
                    synchronized(lock) { writeFile(stale, params) }
                } catch (_: SetupPersistenceException) {
                    persistenceFailed()
                }
            }
        }
    }

    val running: Boolean get() = synchronized(lock) { worker?.isAlive == true }

    /** The live job while one runs, else what setup.json says; null for none. */
    fun status(): String? = synchronized(lock) {
        val live = job
        if (live != null && (worker?.isAlive == true || live.errorCode == SetupPersistenceException.CODE)) {
            live.logTail = tail.value()
            return setupJobJson(live, params).toString()
        }
        return if (file.isFile) file.readText() else null
    }

    fun start(jobId: String, specs: List<Spec>, params: JSONObject?, texts: Texts) {
        synchronized(env.startLock) {
            synchronized(lock) {
                if (worker?.isAlive == true) {
                    if (job?.jobId == jobId) return
                    error("A setup job is already running")
                }
                val now = env.clock()
                val state = SetupJobState(
                    jobId = jobId,
                    state = "running",
                    components = specs.map { spec ->
                        SetupComponentStatus(
                            id = spec.id,
                            state = if (spec.skipped) "skipped" else "pending",
                            weight = spec.weight,
                            version = spec.version,
                            data = spec.data,
                        )
                    },
                    startedAt = now,
                )
                job = state
                this.params = params
                this.texts = texts
                cancelled = false
                stepResult = null
                tail.clear()
                try { log?.close() } catch (_: Exception) { }
                // Open the optional details log only once storage admission
                // succeeds. The durable state writer creates the home first.
                log = null
                try {
                    writeNow()
                } catch (error: SetupPersistenceException) {
                    persistenceFailed()
                    throw error
                }
                lastNotifiedText = progressText(state.overall())
                lastNotified = env.clock()
                var workScope: SetupWorkScopes.Scope? = null
                try {
                    worker = env.launchWorker?.invoke(specs, texts) ?: startWorker(specs, texts) { workScope = it }
                } catch (_: Throwable) {
                    workScope?.let { linux.closeSetupWork(it) }
                    state.state = "failed"
                    state.error = "The phone setup could not start. Try again."
                    try { writeNow() } catch (_: SetupPersistenceException) { persistenceFailed() }
                    try { log?.close() } catch (_: Exception) { }
                    log = null
                    context?.let { try { SetupService.stop(it) } catch (_: Throwable) { } }
                    throw IllegalStateException("The phone setup could not start. Try again.")
                }
            }
        }
    }

    /**
     * Prepares the setup work and starts the job's worker. A failure is logged by exception class and fixed token only
     * (it used to vanish) and thrown on to the caller, which marks the job failed.
     */
    private fun startWorker(specs: List<Spec>, texts: Texts, prepared: (SetupWorkScopes.Scope) -> Unit): Thread =
        runCatching {
                val scope = linux.prepareSetupWork()
                prepared(scope)
                SetupService.start(requireNotNull(context), texts.channel, texts.title, lastNotifiedText)
                val job = { linux.withSetupWork(scope) { runJob(specs) } }
                Thread(job, "oc-setup").apply { start() }
            }
            .onFailure { Log.w(BuiltinLinux.TAG, "setup could not start: ${BuiltinLinux.failureShape(it)}") }
            .getOrThrow()

    fun cancel() {
        val running: Process?
        synchronized(lock) {
            if (worker?.isAlive != true) return
            cancelled = true
            running = process
            (lock as Object).notifyAll()
        }
        // The script and everything it started (npm, curl, apt) end with it.
        running?.let { try { linux.stopInstaller(it) } catch (_: Exception) { } }
    }

    /** The app finished (or failed) a `step` component of [jobId]. */
    fun completeStep(jobId: String, id: String, ok: Boolean, error: String?, version: String?) {
        synchronized(lock) {
            val current = job ?: return
            if (current.jobId != jobId || current.current != id) return
            stepResult = ok to error
            stepVersion = version
            (lock as Object).notifyAll()
        }
    }

    // ---- the job thread ----------------------------------------------------

    private fun runJob(specs: List<Spec>) {
        val writer = Thread({ flushLoop() }, "oc-setup-writer").apply { isDaemon = true }
        var failure: String? = null
        var logOpened = false
        var probedInJob = false
        try {
            writer.start()
            for (spec in specs) {
                if (spec.skipped) continue
                if (cancelled) break
                val requiredBytes = spec.data["requiredFreeBytes"]?.toLongOrNull()
                    ?.takeIf { it >= SetupDiskSpace.MIN_INSTALL_BYTES }
                    ?: SetupDiskSpace.MIN_INSTALL_BYTES
                val storageError = SetupDiskSpace.error(linux.home, requiredBytes)
                if (storageError != null) {
                    synchronized(lock) {
                        job!!.current = spec.id
                        job!!.component(spec.id).apply {
                            state = "failed"
                            error = storageError
                            endedAt = System.currentTimeMillis()
                        }
                    }
                    failure = storageError
                    break
                }
                if (!logOpened) {
                    synchronized(lock) {
                        log = try { FileWriter(logFile, false) } catch (_: Exception) { null }
                    }
                    logOpened = true
                }
                val component = synchronized(lock) {
                    job!!.current = spec.id
                    job!!.component(spec.id).apply {
                        state = "running"
                        stage = spec.stage
                        done = null
                        total = null
                        percent = null
                        error = null
                        startedAt = System.currentTimeMillis()
                        endedAt = null
                    }
                }
                writeNow()
                val error = try {
                    when {
                        spec.native -> runNative(spec, component).also { if (it == null) probedInJob = true }
                        spec.step -> waitForStep(spec, component)
                        else -> {
                            val probeError = if (probedInJob) null else {
                                probedInJob = true
                                probeLinux(spec, component, freshInstall = false)
                            }
                            probeError ?: runScriptRetrying(spec, component)
                        }
                    }
                } catch (error: SetupPersistenceException) {
                    throw error
                } catch (e: Throwable) {
                    // Agent process exceptions can include private home paths.
                    val shape = BuiltinLinux.failureShape(e)
                    Log.e(BuiltinLinux.TAG, "setup component ${spec.id} failed: $shape")
                    if (NativeRuntimeOwnership.isUnknownFailure(e)) NativeRuntimeOwnership.UNKNOWN_CODE
                    else "The setup step could not finish. Try again."
                }
                synchronized(lock) {
                    component.endedAt = System.currentTimeMillis()
                    when {
                        cancelled -> component.state = "pending"
                        error == null -> component.state = "done"
                        else -> {
                            component.state = "failed"
                            component.error = error
                        }
                    }
                }
                if (cancelled) break
                if (error != null) {
                    failure = error
                    break
                }
            }
        } catch (_: SetupPersistenceException) {
            persistenceFailed()
        } catch (_: Throwable) {
            failure = "The setup step could not finish. Try again."
            synchronized(lock) {
                job?.components?.filter { it.state == "running" }?.forEach {
                    it.state = "failed"
                    it.error = failure
                    it.endedAt = System.currentTimeMillis()
                }
            }
        } finally {
            // Stop admission and drain the periodic owner before the terminal
            // snapshot. interrupt alone cannot cancel file IO already in flight.
            writer.interrupt()
            try { writer.join() } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        }
        synchronized(lock) {
            val state = job!!
            if (state.state == "running") {
                state.state = when {
                    cancelled -> "cancelled"
                    failure != null -> "failed"
                    else -> "done"
                }
                state.error = failure
                if (state.state == "done") state.current = null
                // Which part ended it, by component id and state only: no job text, path or argument.
                if (state.state == "failed") {
                    Log.w(BuiltinLinux.TAG, "setup job failed at ${state.current}: ${setupComponentStates(state)}")
                }
            }
        }
        try {
            writeNow()
        } catch (_: SetupPersistenceException) {
            persistenceFailed()
        }
        val ended = synchronized(lock) { job!!.state }
        val words = texts
        val ctx = context
        if (ctx != null) {
            try {
                if (words == null || ended == "cancelled") {
                    SetupService.stop(ctx)
                } else {
                    SetupService.finish(
                        ctx,
                        words.channel,
                        if (ended == "done") words.done else words.stopped,
                        done = ended == "done",
                    )
                }
            } catch (_: Throwable) {
                // Durable terminal truth is already stored; notification denial
                // must never escape the worker and crash the foreground app.
            }
        }
        synchronized(lock) {
            try {
                log?.close()
            } catch (_: Exception) {
            }
            log = null
        }
    }

    private fun runNative(spec: Spec, component: SetupComponentStatus): String? {
        if (spec.id != "linux") return "Unknown native component ${spec.id}"
        val downloading = spec.labels["download"] ?: "Downloading Linux base"
        val unpacking = spec.labels["unpack"] ?: "Unpacking Linux base"
        linux.install(
            progress = object : BuiltinLinux.InstallProgress {
                override fun stage(which: BuiltinLinux.InstallStage) {
                    val label = if (which == BuiltinLinux.InstallStage.DOWNLOAD) downloading else unpacking
                    logLine("==> $label")
                    event(component, SetupProtocol.Event.Stage(label))
                }

                override fun bytes(done: Long, total: Long) =
                    event(component, SetupProtocol.Event.Bytes(done, total))

                override fun log(line: String) = logLine(line)

                override val cancelled: Boolean get() = this@SetupRunner.cancelled
            },
        )
        if (cancelled) return "cancelled"
        val probeError = probeLinux(spec, component, freshInstall = true)
        if (probeError != null) return probeError
        event(component, SetupProtocol.Event.Version(BuiltinLinux.VERSION))
        return null
    }

    private fun probeLinux(spec: Spec, component: SetupComponentStatus, freshInstall: Boolean): String? {
        val cached = if (freshInstall) null else linux.consumeRecentProotProbe()
        val result =
            cached
                ?: run {
                    val probeLabel = spec.labels["probe"] ?: LinuxProotProbe.STAGE_FALLBACK
                    val compatLabel = spec.labels["compat"] ?: "Trying again in compatibility mode"
                    linux.probeProotLiveness(
                        isCancelled = { cancelled },
                        onStage = { compatRetry ->
                            val label = if (compatRetry) compatLabel else probeLabel
                            logLine("==> $label")
                            event(component, SetupProtocol.Event.Stage(label))
                        },
                    )
                }
        return when (result) {
            is LinuxProotProbe.Result.Ready -> {
                logLine(result.detailLine)
                null
            }
            LinuxProotProbe.Result.Cancelled -> "cancelled"
            is LinuxProotProbe.Result.Failed -> {
                logLine(result.detailLine)
                result.failure
            }
        }
    }

    /**
     * [runScript], looked at again a few times, a few seconds apart, when the ownership proof fails: a process of this
     * app that is still ending can make it fail for a moment. After the last look the failure ends the step as before
     * (never a silent wait).
     */
    private fun runScriptProven(spec: Spec, component: SetupComponentStatus, compatible: Boolean): String? {
        var tries = 1
        while (true) {
            try {
                return runScript(spec, component, compatible)
            } catch (e: IllegalStateException) {
                if (!NativeRuntimeOwnership.isUnknownFailure(e) || cancelled || tries >= OWNERSHIP_TRIES) throw e
            }
            tries++
            Log.w(BuiltinLinux.TAG, "setup step ${spec.id}: ownership not proven; looking again")
            synchronized(lock) { (lock as Object).wait(OWNERSHIP_PAUSE_MS) }
        }
    }

    /**
     * [runScript], run again (up to [SetupStepRetry.ATTEMPTS] times) when it
     * was interrupted rather than failed, so a stop the person did not ask
     * for never needs Continue setup or a force stop. The row says so.
     */
    private fun runScriptRetrying(spec: Spec, component: SetupComponentStatus): String? =
        SetupCompatFallback.runRetrying(
            stepId = spec.id,
            currentCompat = { linux.serverCompat() },
            hooks = compatHooks(spec, component),
            logDetail = ::logLine,
            onInterruptRetry = { attempt -> notifyInterruptRetry(spec, component, attempt) },
        )

    private fun notifyInterruptRetry(spec: Spec, component: SetupComponentStatus, attempt: Int) {
        Log.w(
            BuiltinLinux.TAG,
            "setup step ${spec.id} interrupted; running it again ($attempt of ${SetupStepRetry.ATTEMPTS})",
        )
        val label = spec.labels["retry"] ?: "Interrupted. Trying again"
        logLine("==> $label ($attempt/${SetupStepRetry.ATTEMPTS})")
        event(component, SetupProtocol.Event.Stage(label))
    }

    private fun compatHooks(spec: Spec, component: SetupComponentStatus): SetupCompatFallback.Hooks =
        SetupCompatFallback.hooks(
            isCancelled = { cancelled },
            onCompatRetry = { reason -> notifyCompatRetry(spec, component, reason) },
            runOnce = { compat -> runAttempt(spec, component, compat) },
        )

    private fun notifyCompatRetry(spec: Spec, component: SetupComponentStatus, reasonLine: String) {
        Log.w(BuiltinLinux.TAG, "setup step ${spec.id} retrying in compatibility mode")
        logLine(reasonLine)
        val label = spec.labels["compat"] ?: "Trying again in compatibility mode"
        logLine("==> $label")
        event(component, SetupProtocol.Event.Stage(label))
    }

    private fun runAttempt(spec: Spec, component: SetupComponentStatus, compatible: Boolean):
        SetupCompatFallback.StepAttempt {
        lastExitCode = null
        lastStalled = false
        val failure = runScriptProven(spec, component, compatible)
        return SetupCompatFallback.StepAttempt(failure, lastExitCode, lastStalled)
    }

    /** The exit status of the last script run (the guest's own result when it reported one). */
    @Volatile private var lastExitCode: Int? = null

    /** Whether the last script run was stopped by the silence watchdog (B-488). */
    @Volatile private var lastStalled: Boolean = false

    private fun runScript(spec: Spec, component: SetupComponentStatus, compatible: Boolean = false): String? {
        val script = spec.script
        return when {
            !linux.installed -> "The Linux base is not installed"
            script == null -> "No script for ${spec.id}"
            else -> runInstallerProcess(spec, component, script, compatible)
        }
    }

    private fun runInstallerProcess(spec: Spec, component: SetupComponentStatus, script: String, compatible: Boolean):
        String? {
        val completion = SetupScriptCompletion()
        val started = startWhenSlotFree {
            linux.startInstaller(
                completion.wrap(script), NativeInstallerOwnership.targetsForComponent(spec.id),
                InstallerOperation.INSTALL, InstallerOptions(agentUser = spec.agentUser, compat = compatible))
        }
        return try { runInstallerScript(spec, component, started, completion, compatible) }
        finally { linux.finishInstaller(started) }
    }

    /**
     * The one installer slot is shared with the phone's reads: a read that holds it when a component starts is
     * WAITED for (bounded), never a failure of the component (the job died at agent-node with "IllegalStateException"
     * because a version read held the slot for a moment).
     */
    private fun startWhenSlotFree(start: () -> Process): Process {
        val deadline = System.currentTimeMillis() + SLOT_WAIT_MS
        while (true) {
            try {
                return start()
            } catch (e: IllegalStateException) {
                if (!linux.installerSlotBusy() || System.currentTimeMillis() >= deadline) throw e
                Thread.sleep(SLOT_POLL_MS)
            }
        }
    }

    private fun runInstallerScript(
        spec: Spec, component: SetupComponentStatus, started: Process,
        completion: SetupScriptCompletion, compatible: Boolean,
    ): String? {
        val wasCancelled = synchronized(lock) { process = started; cancelled }
        if (wasCancelled) {
            linux.stopInstaller(started)
            return "cancelled"
        }
        val silence = SetupStepSilence(timeoutMs = SetupCompatFallback.timeoutForMode(compatible))
        val watchdog = SetupSilenceWatchdog(
            silence, { cancelled }, { linux.stopInstaller(started) },
            isBusy = { isInstallerTreeBusy(linux, started) },
        )
        val run = SetupScriptRun(completion, watchdog)
        val code =
            try {
                watchdog.guardUntilExit(
                    readOutput = {
                        try {
                            started.outputStream.close()
                            started.inputStream.bufferedReader().forEachLine { line ->
                                handleScriptLine(spec, component, run, line)
                            }
                        } catch (error: SetupPersistenceException) {
                            linux.stopInstaller(started)
                            throw error
                        } catch (_: Exception) {
                            // A failed/closed pipe must not leak a running child.
                            try { linux.stopInstaller(started) } catch (_: Exception) { }
                        }
                    },
                    waitForExit = { started.waitFor() },
                )
            } finally {
                synchronized(lock) { process = null }
            }
        lastExitCode = SetupStepRetry.crashExit(completion.exitCode ?: code, run.sawSegfault)
        lastStalled = watchdog.isStalled && completion.exitCode != 0
        return SetupCompatFallback.resolveScriptFailure(cancelled, completion.exitCode, lastStalled, compatible) {
            if (code == 0 && completion.exitCode != 0) SetupStepRetry.missingResult(run.last)
            else installerFailure(spec, component, code, run.last)
        }
    }

    private fun handleScriptLine(spec: Spec, component: SetupComponentStatus, run: SetupScriptRun, line: String) {
        if (run.completion.accept(line)) return
        if (SetupStepRetry.reportsSegfault(line)) run.sawSegfault = true
        val parsed = SetupProtocol.parse(line)
        val event = installerEvent(spec, parsed)
        when {
            parsed is SetupProtocol.Event.Fetch -> appFetch(component, parsed, spec.agentUser, run.watchdog)
            parsed is SetupProtocol.Event.Unpack -> appUnpack(parsed, spec.agentUser, run.watchdog)
            event != null -> {
                run.watchdog.silence.recordEvent(event)
                if (event is SetupProtocol.Event.Stage) logLine("==> ${event.label}")
                event(component, event)
            }
            !spec.agentUser -> {
                run.watchdog.silence.recordOutput(line)
                logLine(line)
                if (line.isNotBlank()) run.last = line.trim()
            }
            // An agent step's output is not logged; only its fixed marker lines are kept, so a failure can say why.
            else -> {
                run.watchdog.silence.recordOutput(line)
                SetupStepRetry.agentLine(line)?.let { run.last = it }
            }
        }
    }

    /**
     * The script's download tool crashed and it asked us to download instead
     * (issue #117). Android's own networking fills the file the script then
     * checks against its pinned checksum.
     */
    private fun appFetch(
        component: SetupComponentStatus,
        request: SetupProtocol.Event.Fetch,
        agentUser: Boolean,
        watchdog: SetupSilenceWatchdog,
    ) {
        watchdog.silence.touch()
        logLine("==> The app is downloading this itself")
        SetupAppFetch(linux.rootfs, allowed = agentFolders(agentUser))
            .run(request, { watchdog.isStopped() }) { done, total ->
                val bytesEvent = SetupProtocol.Event.Bytes(done, total)
                watchdog.silence.recordEvent(bytesEvent)
                event(component, bytesEvent)
            }
        watchdog.silence.touch()
    }

    /**
     * The script's `tar` crashed and it asked us to unpack instead (issue
     * #117). The script checked the archive's checksum before this point.
     */
    private fun appUnpack(request: SetupProtocol.Event.Unpack, agentUser: Boolean, watchdog: SetupSilenceWatchdog) {
        watchdog.silence.touch()
        logLine("==> The app is unpacking this itself")
        SetupAppUnpack(linux.rootfs, agentFolders(agentUser), onProgress = { watchdog.silence.touch() })
            .run(request) { watchdog.isStopped() }
        watchdog.silence.touch()
    }

    /**
     * Waits for the app to report the step: ten minutes, or the step's own
     * `waitMinutes` (an app-side download, up to four hours).
     */
    private fun waitForStep(spec: Spec, component: SetupComponentStatus): String? {
        val minutes = spec.data["waitMinutes"]?.toLongOrNull()?.coerceIn(1L, 240L) ?: 10L
        val deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(minutes)
        synchronized(lock) {
            while (stepResult == null && !cancelled) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) return "The app did not finish this step"
                (lock as Object).wait(left)
            }
            if (cancelled) return "cancelled"
            val (ok, error) = stepResult!!
            stepVersion?.let { component.version = it }
            stepResult = null
            return if (ok) null else (error ?: "failed")
        }
    }

    private fun event(component: SetupComponentStatus, event: SetupProtocol.Event) {
        val changed = synchronized(lock) {
            component.applyIfChanged(event).also { updated ->
                if (updated) { job?.updatedAt = System.currentTimeMillis(); dirty = true }
            }
        }
        if (changed && event is SetupProtocol.Event.Stage) writeNow()
    }

    private fun logLine(line: String) {
        tail.append(line)
        synchronized(lock) {
            dirty = true
            try {
                log?.apply {
                    write(line)
                    write("\n")
                    flush()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun flushLoop() {
        try {
            while (true) {
                Thread.sleep(WRITE_INTERVAL_MS)
                val due = synchronized(lock) { dirty }
                if (due) writeNow() else notifyProgress()
            }
        } catch (_: InterruptedException) {
        } catch (_: SetupPersistenceException) {
            persistenceFailed()
        } catch (_: Throwable) {
            // A notification update is optional; unexpected writer failure
            // leaves a durable failure rather than an uncaught JVM exception.
            persistenceFailed()
        }
    }

    private fun persistenceFailed() {
        val running = synchronized(lock) {
            cancelled = true
            job?.apply {
                state = "failed"
                errorCode = SetupPersistenceException.CODE
                error = null
                components.filter { it.state == "running" }.forEach { it.state = "pending" }
                updatedAt = System.currentTimeMillis()
            }
            (lock as Object).notifyAll()
            process
        }
        running?.let { try { linux.stopInstaller(it) } catch (_: Exception) { } }
    }

    private fun writeNow() {
        // One owner covers both the snapshot and the entire atomic commit.
        // A mutable job reference must never escape this lock to a writer.
        synchronized(lock) {
            val snapshot = job ?: return
            snapshot.updatedAt = env.clock()
            snapshot.logTail = tail.value()
            writeFile(snapshot, params)
            dirty = false
        }
        notifyProgress()
    }

    /**
     * Mirrors the percent in the notification, at most once a second and
     * only when it changed. Also called when nothing was written: a new
     * stage can move the percent without any further output.
     */
    private fun notifyProgress() {
        val text: String
        synchronized(lock) {
            val state = job ?: return
            val now = env.clock()
            if (state.state != "running" || now - lastNotified < NOTIFY_INTERVAL_MS) return
            text = progressText(state.overall())
            if (text == lastNotifiedText) return
            lastNotified = now
            lastNotifiedText = text
        }
        val words = texts ?: return
        val ctx = context ?: return
        try { SetupService.update(ctx, words.channel, words.title, text) }
        catch (_: Throwable) { /* Progress notifications are best effort. */ }
    }

    private fun progressText(overall: Double): String {
        val words = texts ?: return ""
        return words.progress.replace("{percent}", (overall * 100).roundToInt().coerceIn(0, 100).toString())
    }

    private fun writeFile(state: SetupJobState, params: JSONObject?) {
        check(Thread.holdsLock(lock))
        val text = setupJobJson(state, params).toString()
        if (context != null) SetupPersistence.replace(file, text)
        else {
            file.parentFile?.mkdirs()
            file.writeText(text)
        }
    }

    private fun read(): SetupJobState? = try {
        if (file.isFile) {
            val json = JSONObject(file.readText())
            params = json.optJSONObject("params")
            SetupJobState.fromJson(json)
        } else {
            null
        }
    } catch (error: Exception) {
        Log.w(BuiltinLinux.TAG, "setup.json unreadable", error)
        null
    }

    companion object {
        private const val SLOT_WAIT_MS = 90_000L
        private const val SLOT_POLL_MS = 250L
        /** An unproven ownership is looked at this many times in all (the first try included), this far apart. */
        private const val OWNERSHIP_TRIES = 3
        private const val OWNERSHIP_PAUSE_MS = 3000L
        private const val WRITE_INTERVAL_MS = 250L
        private const val NOTIFY_INTERVAL_MS = 1000L

        @Volatile private var instance: SetupRunner? = null

        fun get(context: Context): SetupRunner =
            instance ?: synchronized(this) {
                instance ?: SetupRunner(SetupRunnerEnv.of(context.applicationContext)).also { instance = it }
            }

        internal fun forTest(
            home: File,
            clock: () -> Long = System::currentTimeMillis,
            launchWorker: (List<Spec>, Texts) -> Thread,
        ): SetupRunner = SetupRunner(SetupRunnerEnv.forTest(home, clock, launchWorker))
    }
}

internal class SetupRunnerEnv(
    val context: Context?,
    val home: File,
    val startLock: Any,
    val linux: () -> BuiltinLinux,
    val clock: () -> Long,
    val launchWorker: ((List<SetupRunner.Spec>, SetupRunner.Texts) -> Thread)?,
) {
    companion object {
        fun of(context: Context): SetupRunnerEnv {
            val runtime = BuiltinLinux.get(context)
            return SetupRunnerEnv(
                context = context,
                home = runtime.home,
                startLock = runtime,
                linux = { runtime },
                clock = System::currentTimeMillis,
                launchWorker = null,
            )
        }

        fun forTest(
            home: File,
            clock: () -> Long,
            launchWorker: (List<SetupRunner.Spec>, SetupRunner.Texts) -> Thread,
        ): SetupRunnerEnv = SetupRunnerEnv(
            context = null,
            home = home,
            startLock = Any(),
            linux = { error("linux unavailable in unit test") },
            clock = clock,
            launchWorker = launchWorker,
        )
    }
}

private const val MAX_INSTALLER_ERROR_CHARS = 300

private val PASEO_CHECK_STAGES = setOf(
    "Checking Paseo checksum", "Checking Paseo launch command", "Checking Paseo version",
)

private val FIXED_STAGE =
    Regex("^(Downloading|Unpacking|Preparing|Checking|Updating|Repairing)[A-Za-z0-9 .+_-]{0,60}$")

/** A step running as the agent user may only have the app write where agents install. */
private fun agentFolders(agentUser: Boolean): List<String>? =
    if (agentUser) RootfsPaths.AGENT_USER_FOLDERS else null

private fun installerFailure(spec: SetupRunner.Spec, component: SetupComponentStatus, code: Int, last: String?):
    String? =
    if (code == 0) null else if (spec.agentUser) {
        // A fixed marker line from the script says more than the generic sentence and keeps retries working.
        if (last != null) last.take(MAX_INSTALLER_ERROR_CHARS)
        else if (spec.id == "agent-paseo") when (component.stage) {
            "Checking Paseo checksum" -> "Paseo did not pass its checksum check. Run setup again."
            "Checking Paseo launch command" -> "Paseo did not pass its launch command check. Run setup again."
            "Checking Paseo version" -> "Paseo did not pass its version check. Run setup again."
            else -> "The agent setup could not finish. Try again."
        } else "The agent setup could not finish. Try again."
    } else (last ?: "exit $code").take(MAX_INSTALLER_ERROR_CHARS)

private fun installerEvent(spec: SetupRunner.Spec, parsed: SetupProtocol.Event?): SetupProtocol.Event? =
    if (!spec.agentUser) parsed else when (parsed) {
        is SetupProtocol.Event.Stage -> SetupProtocol.Event.Stage(
            // The scripts' own fixed stage words (a download, an unpacking) pass; anything else is scrubbed (an
            // agent's output can carry a private path).
            if ((spec.id == "agent-paseo" && parsed.label in PASEO_CHECK_STAGES) ||
                FIXED_STAGE.matches(parsed.label)
            )
                parsed.label else spec.stage ?: "Installing agent",
        )
        is SetupProtocol.Event.Version -> if (parsed.text == spec.version) parsed else null
        else -> parsed
    }

/** Per-run output state and silence watchdog for a setup script. */
private class SetupScriptRun(
    val completion: SetupScriptCompletion,
    val watchdog: SetupSilenceWatchdog,
) {
    var last: String? = null
    var sawSegfault = false
}

private fun setupComponentStates(job: SetupJobState): String =
    job.components.joinToString(" ") { "${it.id}=${it.state}" }

private fun setupJobJson(state: SetupJobState, params: JSONObject?): JSONObject =
    state.toJson().apply { put("params", params ?: JSONObject()) }

private fun isInstallerTreeBusy(linux: BuiltinLinux, process: Process): Boolean =
    ProcessTreeCpu.sampleBusy({ linux.processTreePids(process) }, SetupSilenceWatchdog.DEFAULT_POLL_MS)
