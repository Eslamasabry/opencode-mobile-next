package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.ui.kit.foundation.KitAndroidClipboard
import io.github.eslamasabry.oc.ui.kit.foundation.KitClipboardMode
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.widget.Toast
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.github.eslamasabry.oc.core.common.AppBuildInfo
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.common.AppLog
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.attempt
import io.github.eslamasabry.oc.core.security.ExternalLinkOpener
import io.github.eslamasabry.oc.core.security.ExternalLinkPolicy
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.diagnostics.Diagnostics
import io.github.eslamasabry.oc.engine.diagnostics.crash.CrashDiagnosticsState
import io.github.eslamasabry.oc.engine.diagnostics.crash.CrashFile
import io.github.eslamasabry.oc.engine.diagnostics.crash.CrashStartup
import io.github.eslamasabry.oc.engine.diagnostics.crash.CrashStartupEvidence
import io.github.eslamasabry.oc.engine.diagnostics.crash.CrashStore
import io.github.eslamasabry.oc.engine.diagnostics.crashreport.CrashReportBuilder
import io.github.eslamasabry.oc.engine.diagnostics.crashreport.CrashReportPreview
import io.github.eslamasabry.oc.engine.diagnostics.crashreport.CrashReportResult
import io.github.eslamasabry.oc.engine.diagnostics.crashreport.CrashShareResult
import io.github.eslamasabry.oc.engine.diagnostics.crashreport.CrashShareSheet
import io.github.eslamasabry.oc.engine.diagnostics.device.DeviceDiagnostics
import io.github.eslamasabry.oc.engine.diagnostics.device.DeviceExitHistory
import io.github.eslamasabry.oc.engine.diagnostics.exit.ExitHistory
import io.github.eslamasabry.oc.engine.diagnostics.exit.ExitRecord
import io.github.eslamasabry.oc.engine.diagnostics.exit.ExitReason
import io.github.eslamasabry.oc.engine.diagnostics.exit.LifecycleSource
import io.github.eslamasabry.oc.engine.diagnostics.exit.PolicyExitHistory
import io.github.eslamasabry.oc.engine.diagnostics.exit.RawLaunchReport
import io.github.eslamasabry.oc.engine.diagnostics.perf.PerfTrace
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.PerfDebug
import io.github.eslamasabry.oc.android.migration.android.AndroidMigration
import io.github.eslamasabry.oc.android.platform.CrashSanitizer
import io.github.eslamasabry.oc.engine.diagnostics.problem.AttachedError
import io.github.eslamasabry.oc.engine.diagnostics.problem.MigrationCheck
import io.github.eslamasabry.oc.engine.diagnostics.problem.ProblemEventKind
import io.github.eslamasabry.oc.engine.diagnostics.problem.ProblemReport
import io.github.eslamasabry.oc.engine.diagnostics.problem.ProblemReportClipboard
import io.github.eslamasabry.oc.engine.diagnostics.problem.ProblemReportEvent
import io.github.eslamasabry.oc.engine.diagnostics.problem.ProblemReports
import io.github.eslamasabry.oc.engine.diagnostics.report.AppErrorCapture
import io.github.eslamasabry.oc.engine.diagnostics.report.ProblemThermalReadings
import io.github.eslamasabry.oc.engine.diagnostics.report.ProblemEventKind as SavedEventKind
import io.github.eslamasabry.oc.engine.diagnostics.report.ReportProblem
import io.github.eslamasabry.oc.engine.diagnostics.report.ReportProblemStartup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import io.github.eslamasabry.oc.feature.diagnostics.presentation.ReportHeadlines
import io.github.eslamasabry.oc.feature.diagnostics.ui.text
import io.github.eslamasabry.oc.engine.diagnostics.perf.formatMs
import io.github.eslamasabry.oc.feature.diagnostics.presentation.KeptDiagnosticsHost
import io.github.eslamasabry.oc.feature.diagnostics.presentation.KeptErrorRow
import io.github.eslamasabry.oc.feature.diagnostics.presentation.KeptPerfRow
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.reportProblemDiagnosticsCopied
import io.github.eslamasabry.oc.ui.words.res.reportProblemLinkCopiesWhole
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.text.DateFormat
import java.util.Date
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * Unit BUILD-DIAGNOSTICS-ATTENTION: the Android halves of the diagnostics engines. The persisted problem report
 * (ReportProblemStartup over AndroidReportFiles), the opt-in crash store (CrashStartup over app-private files), the
 * exit history (ApplicationExitInfo, API 30+), device diagnostics and the Everything-this-phone-kept host, and the
 * Report a problem › Send as a GitHub issue sender. Started once from OcApplication.
 */

@BindingContainer
@ContributesTo(AppScope::class)
object DiagnosticsAttentionBindings {
    @Provides
    @SingleIn(AppScope::class)
    fun perfTrace(redactor: Redactor, clock: Clock): PerfTrace = PerfTrace(redactor, clock)

    @Provides
    @SingleIn(AppScope::class)
    fun reportProblemStartup(
        application: Application,
        diagnostics: Diagnostics,
        trace: PerfTrace,
        redactor: Redactor,
        clock: Clock,
        dispatchers: AppDispatchers,
    ): ReportProblemStartup =
        ReportProblemStartup(
            { AndroidReportFiles(application.filesDir) },
            diagnostics,
            trace,
            redactor,
            clock,
            thermalReadings = AndroidProblemThermalReadings(application, dispatchers),
        )

    @Provides
    @SingleIn(AppScope::class)
    fun lifecycleSource(
        application: Application,
        gate: io.github.eslamasabry.oc.core.data.migration.MigrationGate,
    ): LifecycleSource = AndroidLifecycleSource(application, gate)

    @Provides
    @SingleIn(AppScope::class)
    fun exitHistory(source: LifecycleSource): ExitHistory = PolicyExitHistory(source)

    @Provides
    @SingleIn(AppScope::class)
    fun crashStartup(
        application: Application,
        source: LifecycleSource,
        diagnostics: Diagnostics,
        clock: Clock,
        appScope: AppCoroutineScope,
        dispatchers: AppDispatchers,
    ): CrashStartup =
        CrashStartup(
            source = {
                val exits = (source.retainedExits() as? Outcome.Ok)?.value.orEmpty()
                Outcome.Ok(
                    CrashStartupEvidence(
                        AndroidCrashStore(File(application.filesDir, "crash")),
                        exits = exits,
                    )
                )
            },
            diagnostics = diagnostics,
            clock = clock,
            scope = appScope,
            dispatchers = dispatchers,
        )

    @Provides
    @SingleIn(AppScope::class)
    fun deviceDiagnostics(
        exits: ExitHistory,
        crash: CrashStartup,
        application: Application,
        dispatchers: AppDispatchers,
    ): DeviceDiagnostics {
        val sheet = CrashShareSheet { text ->
            withContext(dispatchers.main) {
                try {
                    val send =
                        Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, text)
                    application.startActivity(
                        Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    true
                } catch (e: RuntimeException) {
                    AppLog.tagged("Diagnostics").w(e) { "share sheet unavailable" }
                    false
                }
            }
        }
        // Helper deaths need the built-in Linux performance read, which is not exposed to the app
        // graph yet.
        return DeviceDiagnostics(exits, null, CrashReportBuilder({ crash.ready.await() }, sheet))
    }
}

/** Native thermal changes feed the same persisted report as errors, timings and typed exits. */
private class AndroidProblemThermalReadings(
    private val application: Application,
    private val dispatchers: AppDispatchers,
) : ProblemThermalReadings {
    override fun subscribe(onReading: (String, Double?) -> Unit): () -> Unit {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return {}
        val manager = application.getSystemService(PowerManager::class.java) ?: return {}
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            val name =
                when (status) {
                    PowerManager.THERMAL_STATUS_NONE -> "none"
                    PowerManager.THERMAL_STATUS_LIGHT -> "light"
                    PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
                    PowerManager.THERMAL_STATUS_SEVERE -> "severe"
                    PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
                    PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
                    PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown"
                    else -> "unknown"
                }
            onReading(name, null)
        }
        return try {
            manager.addThermalStatusListener(dispatchers.io.asExecutor(), listener)
            val detach: () -> Unit = {
                try {
                    manager.removeThermalStatusListener(listener)
                } catch (_: RuntimeException) {}
            }
            detach
        } catch (_: RuntimeException) {
            {}
        }
    }
}

/**
 * The once-per-process start: the persisted report, the crash store, the framework error hook and
 * the exit entry.
 */
@SingleIn(AppScope::class)
@Inject
class DiagnosticsAttentionStartup(
    private val report: ReportProblemStartup,
    private val crash: CrashStartup,
    private val exits: ExitHistory,
    private val diagnostics: Diagnostics,
    private val trace: PerfTrace,
    private val appScope: AppCoroutineScope,
    private val dispatchers: AppDispatchers,
) {
    private var started = false

    fun start() {
        if (started) return
        started = true
        Thread.setDefaultUncaughtExceptionHandler(
            diagnosticsCrashHandler(diagnostics, Thread.getDefaultUncaughtExceptionHandler()) {
                // This device's logcat only (never a report): the one place the message is kept.
                Log.e("NativeCrash", "Uncaught native application error", it)
            }
        )
        crash.start()
        appScope.launch(dispatchers.io) {
            val opening = trace.begin("diagnostics.open")
            val session = report.start()
            opening.finish(error = session == null)
            session ?: return@launch
            exits.launchReport().exit?.let {
                session.recordAndroidExit(it)
            } // B-STATE-077: once per exit
        }
    }
}

/**
 * The process's outermost uncaught-exception handler. The kept report gets the crash's class and top frames, never its
 * message (B-STATE-074: redaction cannot prove a message safe); [AppErrorCapture] adds the category. [previous] (the
 * crash store's handler, then Crashlytics', then Android's) gets [CrashSanitizer]'s copy: every class and frame of the
 * crash, its causes included, and no message. It once got a fresh category error, so Android's crash dropbox read
 * only "RuntimeException: Native application error" with no frames (2026-11-08). [logLocally] writes the original to
 * this device's logcat.
 */
internal fun diagnosticsCrashHandler(
    diagnostics: Diagnostics,
    previous: Thread.UncaughtExceptionHandler?,
    logLocally: (Throwable) -> Unit = {},
): Thread.UncaughtExceptionHandler {
    val capture = AppErrorCapture(diagnostics)
    return Thread.UncaughtExceptionHandler { thread, error ->
        try {
            logLocally(error)
        } catch (_: Throwable) {}
        try {
            diagnostics.record(
                AppErrorCapture.FRAMEWORK_SOURCE,
                error.javaClass.name,
                error.stackTrace.take(15).joinToString("\n") { "at $it" },
            )
        } catch (_: Exception) {
            // A diagnostics failure must not replace the throwable that ended the process.
        }
        capture.capture(error)
        previous?.uncaughtException(thread, CrashSanitizer.sanitize(error))
    }
}

@ContributesTo(AppScope::class)
interface DiagnosticsAttentionAccessors {
    val diagnosticsAttention: DiagnosticsAttentionStartup
}

/** The kinds of saved event the "recent errors" counter counts ([AppKeptDiagnosticsHost.errorsKept]). */
private val KEPT_ERROR_KINDS = setOf(SavedEventKind.Error.wire, SavedEventKind.AndroidExit.wire)

private val ERROR_LOG_JSON = Json { prettyPrint = true }

/**
 * Copy error log (issue #176): the saved report's errors, the same ones the counter counts, each redacted by the
 * report's own export, with the in-memory list's errors beside them under `processMemory`. With no saved error it is
 * the in-memory export, as before.
 */
internal fun keptErrorLogText(saved: ReportProblem?, diagnostics: Diagnostics): String {
    val savedErrors =
        saved?.reportJson()?.get("entries")?.jsonArray.orEmpty().filter {
            it.jsonObject["kind"]?.jsonPrimitive?.contentOrNull in KEPT_ERROR_KINDS
        }
    if (savedErrors.isEmpty()) return diagnostics.reportText()
    val memory = diagnostics.reportJson()
    val recent = memory["entries"]?.jsonArray.orEmpty()
    val log =
        buildJsonObject {
            for ((key, value) in memory) if (key != "entryCount" && key != "entries") put(key, value)
            put("privacy", "redacted-app-local")
            put("entryCount", savedErrors.size)
            put("entries", JsonArray(savedErrors))
            if (recent.isNotEmpty())
                putJsonObject("processMemory") {
                    put("entryCount", recent.size)
                    put("entries", JsonArray(recent))
                }
        }
    return ERROR_LOG_JSON.encodeToString(JsonObject.serializer(), log)
}

/** Everything this phone kept over the real engines. */
@OptIn(ExperimentalCoroutinesApi::class)
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class AppKeptDiagnosticsHost(
    private val crashStartup: CrashStartup,
    private val device: DeviceDiagnostics,
    private val report: ReportProblemStartup,
    private val diagnostics: Diagnostics,
    private val trace: PerfTrace,
    private val dispatchers: AppDispatchers,
    private val redactor: Redactor,
    appScope: AppCoroutineScope,
) : KeptDiagnosticsHost {
    private val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)

    override val crash: StateFlow<CrashDiagnosticsState?> =
        crashStartup.current
            .flatMapLatest { controller -> controller?.state ?: flowOf(null) }
            .stateIn(appScope, SharingStarted.Eagerly, crashStartup.current.value?.state?.value)

    override val errorsKept: StateFlow<Int> =
        report.sessions
            .flatMapLatest { session ->
                session?.report?.state?.map { s ->
                    s.entries.count { it.kind.name == "Error" || it.kind.name == "AndroidExit" }
                } ?: diagnostics.errors.map { it.size }
            }
            .stateIn(appScope, SharingStarted.Eagerly, diagnostics.errors.value.size)

    override suspend fun setCrashCapture(on: Boolean): Boolean =
        crashStartup.ready.await()?.setEnabled(on) ?: false

    override suspend fun deleteCrashReports(): Boolean =
        crashStartup.ready.await()?.clear() ?: false

    override suspend fun exitHistory(): DeviceExitHistory =
        withContext(dispatchers.io) { device.exitHistory() }

    override suspend fun previewCrashReport(): CrashReportResult = device.previewCrashReport()

    override suspend fun shareCrashReport(preview: CrashReportPreview): CrashShareResult =
        device.shareCrashReport(preview)

    override suspend fun clearErrors(): Outcome<Unit> =
        withContext(dispatchers.io) {
            // One deletion through the capture listener: a second clear could hide a later storage
            // failure.
            val session = report.start()
            diagnostics.clear()
            if (session == null || session.report.storageFailed)
                Outcome.Failed(Failure.StorageRefused())
            else Outcome.Ok(Unit)
        }

    override fun timeLabel(at: Instant): String = format.format(Date(at.toEpochMilliseconds()))

    /**
     * The kept errors the counter counts, with the in-memory ones beside them (the same redaction as every report),
     * and the developer recorder's slow frames, hiccups and bursts under `perfDebug` when it kept any.
     */
    override fun errorLogText(): String =
        withPerfDebugJson(
            keptErrorLogText(report.sessions.value?.report, diagnostics),
            PerfDebug.recorder.reportJson(redactor),
        )

    /** The ring's entries, newest first; the engine already redacted every field. */
    override fun errorEntries(): List<KeptErrorRow> =
        diagnostics.errors.value.asReversed().map {
            KeptErrorRow(it.id, timeLabel(it.at), it.source, it.message, it.stack, it.occurrences)
        }

    override fun performanceSteps(): List<KeptPerfRow> =
        trace.stats().map {
            KeptPerfRow(
                it.name,
                it.count,
                it.errors,
                formatMs(it.p50Ms),
                formatMs(it.p95Ms),
                formatMs(it.maxMs),
            )
        }

    /** The trace, then the developer recorder's report when it kept anything (the jank report). */
    override fun performanceReport(): String =
        withPerfDebugText(trace.reportText(), PerfDebug.recorder.reportJson(redactor))

    override fun clearPerformance() {
        trace.clear()
        PerfDebug.recorder.clear()
    }
}

/**
 * Report a problem › Send as a GitHub issue (B-SEC-129): the report is built here with no address,
 * name or credential (B-SEC-128); a short one is prefilled whole in the app-authored link, a long
 * one is copied first and the form says to paste. The link goes through ExternalLinkPolicy →
 * ExternalLinkOpener; nothing is filed until the person submits.
 */
@SingleIn(AppScope::class)
@Inject
class GitHubProblemReporter(
    private val application: Application,
    private val redactor: Redactor,
    private val diagnostics: Diagnostics,
    private val report: ReportProblemStartup,
    private val opener: ExternalLinkOpener,
    private val build: AppBuildInfo,
    private val agentUpdate: PhoneAgentUpdateStatus,
    private val dispatchers: AppDispatchers,
    appScope: AppCoroutineScope,
) {
    private val scope = CoroutineScope(appScope.coroutineContext)
    private val policy = ExternalLinkPolicy()

    /** E00-S15: the update's counts beside the bridge census, read once off the main thread; null = no section. */
    @Volatile private var updateCheck: MigrationCheck? = null

    init {
        scope.launch(dispatchers.io) {
            val (audit, census) = AndroidMigration.updateCheckFiles(application)
            updateCheck = MigrationCheck.of(audit, census)
            prepared = null
        }
    }

    /**
     * The errors Report a problem lists, oldest first: the persisted report's (they survive a
     * restart, B-STATE-075), else null so the caller keeps this run's ring. Each is (time, source,
     * message), already redacted.
     */
    fun keptErrors(): List<Triple<String, String, String>>? =
        report.current
            ?.report
            ?.entries
            ?.filter { it.kind.name == "Error" || it.kind.name == "AndroidExit" }
            ?.map { Triple(it.at.toString(), it.source, it.message) }

    private data class Prepared(val description: String, val problem: ProblemReport)

    @Volatile private var prepared: Prepared? = null
    @Volatile private var attachment: AttachedError? = null

    /** A failed job's report keeps its own log and excludes unrelated timing traces. */
    fun attachFailure(title: String, details: String?, source: String, log: String? = null) {
        attachment =
            AttachedError(
                title = ProblemReports.scrub(redactor, title),
                details = details?.let { ProblemReports.scrub(redactor, it) },
                source = ProblemReports.scrub(redactor, source),
                log = log?.let { redactor.excerpt(it) },
            )
        prepared = null
    }

    fun clearAttachment() {
        attachment = null
        prepared = null
    }

    /** The preview and the eventual issue link share this immutable, already scrubbed report. */
    suspend fun preview(connection: String?, description: String = ""): String {
        val current = prepare(connection, description)
        prepared = current
        return current.problem.text
    }

    private suspend fun prepare(connection: String?, description: String): Prepared {
        val stored =
            report.current?.report?.entries?.map { e ->
                ProblemReportEvent(
                    ProblemEventKind.entries.first { it.name == e.kind.name },
                    e.at,
                    e.source,
                    e.message,
                    e.stack,
                    e.count, // B-332: a folded repeat says ×N once instead of N lines
                )
            }
        val events = ProblemReports.events(stored, diagnostics.errors.value)
        // E19-S04: the title is plain words for the newest real problem (a force-stop or an update is
        // none); the raw exit record stays only under Diagnostics.
        val headline = if (attachment == null) ReportHeadlines.newest(events)?.text() else null
        val problem =
            ProblemReport.build(
                redactor = redactor,
                description = description,
                version =
                    build.versionName.takeIf { it.isNotBlank() }?.let { "$it+${build.versionCode}" }
                        ?: ProblemReports.UNKNOWN_VERSION,
                platform = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                connection = connection,
                // Like Flutter: only the surface's own error is attached; the newest kept error
                // only titles a report that has neither an attachment nor a description.
                error = attachment,
                fallbackTitle = headline,
                events = events,
                update = updateCheck,
                agentUpdate = agentUpdate.line(),
            )
        return Prepared(description, problem)
    }

    fun send(connection: String?) {
        scope.launch { sendReport(connection, "") }
    }

    suspend fun sendReport(connection: String?, description: String): Outcome<Unit> {
        val current =
            prepared?.takeIf { it.description == description }
                ?: prepare(connection, description).also { prepared = it }
        val link = current.problem.link()
        val approved =
            ProblemReports.approve(policy, link) ?: return Outcome.Failed(Failure.Device())
        return withContext(dispatchers.main) {
            link.clipboardText?.let { text ->
                val copied =
                    attempt({ Failure.StorageRefused() }) {
                        KitAndroidClipboard.write(application, text, KitClipboardMode.Sensitive, "OpenCode Mobile report")
                    }
                if (copied is Outcome.Failed) return@withContext copied
                val words =
                    when (link.clipboard) {
                        ProblemReportClipboard.Whole ->
                            getString(Res.string.reportProblemLinkCopiesWhole)
                        else -> getString(Res.string.reportProblemDiagnosticsCopied)
                    }
                Toast.makeText(application, words, Toast.LENGTH_LONG).show()
            }
            opener.open(approved.link)
        }
    }
}

/**
 * The crash store's four app-private files; atomic writes, size-capped reads, no symbolic links
 * followed.
 */
class AndroidCrashStore(private val dir: File) : CrashStore {
    private fun target(file: CrashFile): File {
        if (Files.isSymbolicLink(dir.toPath())) throw java.io.IOException("refused")
        if (!dir.isDirectory && !dir.mkdirs()) throw java.io.IOException("unavailable")
        val f = File(dir, "${file.name.lowercase()}.json")
        if (Files.isSymbolicLink(f.toPath())) throw java.io.IOException("refused")
        return f
    }

    override suspend fun read(file: CrashFile, maxBytes: Int): Outcome<String?> {
        val f = attempt({ Failure.StorageRefused() }) { target(file) }
        if (f !is Outcome.Ok) return f as Outcome.Failed
        if (!Files.exists(f.value.toPath(), LinkOption.NOFOLLOW_LINKS)) return Outcome.Ok(null)
        if (f.value.length() > maxBytes) return Outcome.Failed(Failure.UnreadableReply())
        return attempt({ Failure.StorageRefused() }) { f.value.readText() }
    }

    override suspend fun write(file: CrashFile, text: String): Outcome<Unit> =
        attempt({ Failure.StorageRefused() }) {
            val f = target(file)
            val pending = File(f.parentFile, f.name + ".pending")
            FileOutputStream(pending).use { out ->
                out.write(text.encodeToByteArray())
                out.fd.sync()
            }
            Files.move(
                pending.toPath(),
                f.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        }

    override suspend fun delete(file: CrashFile): Outcome<Unit> =
        attempt({ Failure.StorageRefused() }) { Files.deleteIfExists(target(file).toPath()) }
}

/**
 * Android's record of each time the app's process ended (ApplicationExitInfo, API 30+). The launch
 * report is the newest exit not reported before; the last reported time is kept app-wide (not per
 * profile) in `oc.diag.lastExitSeen`.
 */
class AndroidLifecycleSource(
    private val application: Application,
    private val gate: io.github.eslamasabry.oc.core.data.migration.MigrationGate,
) : LifecycleSource {
    private val launchLock = Mutex()
    private var launch: RawLaunchReport? = null

    override val exitHistorySupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    override val mainProcessName: String = application.packageName

    override suspend fun retainedExits(): Outcome<List<ExitRecord>> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return Outcome.Ok(emptyList())
        return attempt({ Failure.StorageRefused() }) {
            val am = application.getSystemService(ActivityManager::class.java)
            am.getHistoricalProcessExitReasons(application.packageName, 0, 0).map { info ->
                ExitRecord(
                    reason = info.reason,
                    timestampMs = info.timestamp,
                    // Without it a force stop by sub-reason, an update and a memory trim all looked unknown.
                    subReason = ExitReason.subReasonIn(info.toString()),
                    status = info.status,
                    importance = info.importance,
                    processName = info.processName,
                    description = info.description,
                )
            }
        }
    }

    override suspend fun launchReport(): Outcome<RawLaunchReport> {
        // This source reads the retained Flutter service receipt only after migration's byte
        // backup/adoption (ANDR-1).
        gate.awaitOpen()
        return launchLock.withLock<Outcome<RawLaunchReport>> {
            launch?.let {
                return@withLock Outcome.Ok(it)
            }
            val all =
                when (val read = retainedExits()) {
                    is Outcome.Failed -> return@withLock read
                    is Outcome.Ok -> read.value
                }
            attempt({ Failure.StorageRefused() }) {
                val prefs = application.getSharedPreferences("oc.diag", Context.MODE_PRIVATE)
                val seen = prefs.getLong("oc.diag.lastExitSeen", 0L)
                val newest =
                    all.filter { it.processName == mainProcessName }.maxByOrNull { it.timestampMs }
                val report =
                    RawLaunchReport(
                        exit = newest?.takeIf { it.timestampMs > seen },
                        previousServices =
                            io.github.eslamasabry.opencode_mobile.AppLifecycle.previousServices(
                                application
                            ),
                    )
                val exit = report.exit
                if (
                    exit != null &&
                        !prefs.edit().putLong("oc.diag.lastExitSeen", exit.timestampMs).commit()
                ) {
                    throw java.io.IOException("unavailable")
                }
                launch = report
                report
            }
        }
    }
}
