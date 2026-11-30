package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.attempt
import io.github.eslamasabry.oc.core.common.pace.Visibility
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import io.github.eslamasabry.opencode_mobile.LinuxFastRetry
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * B-486: automatic fast-mode retry over the phone as [Phone] reads and changes it, so every step
 * has unit tests. What may be done is [LinuxFastRetry.autoPlan]'s decision; this only carries it
 * out and falls back to compatible mode silently without ever surfacing a failure.
 */
internal class LinuxFastRetryRun(private val phone: Phone) {
    /** Current compatible-mode state on the phone, read before anything is touched. */
    data class State(
        val compatMarker: Boolean,
        val running: LinuxFastRetry.Running,
        val fastWaiting: Boolean,
    )

    /** The phone's side of automatic fast-mode retry: its Linux, OpenCode, and agents' helper. */
    interface Phone {
        /** Current compatible state; Ok(null) when Linux is not installed. */
        suspend fun state(): Outcome<State?>

        /** Whether the phone's work is idle now: no reply being written and no agent working. */
        suspend fun idle(): Boolean

        /** Bounded test of fast mode; passing leaves fast mode saved for every later start. */
        suspend fun probe(): Outcome<BuiltinLinux.FastModeRetry>

        /** Starts OpenCode again when the phone's work is still idle; false when it did not restart. */
        suspend fun restartOpenCode(): Boolean

        /** Starts the agents' helper again; false when refused (an agent works) or it did not start. */
        suspend fun restartHelper(): Boolean

        /** A restart had to wait after fast mode passed: [left] still runs in compatible mode. */
        suspend fun restartWaits(left: LinuxFastRetry.Running)
    }

    /** How one automatic attempt ended. Never surfaces a user-facing failure. */
    enum class End {
        /** Already fast, or switched to fast and restarted everything that ran in compatible mode. */
        Fast,

        /** Fast mode works and is saved, but something still runs compatible until idle or restart. */
        Waiting,

        /** Fast mode fell back to compatible (or was already tried this run); stay compatible silently. */
        Fallback,

        /** Active work prevented probing/restarting now; retry automatically when idle. */
        Busy,

        /** Linux is not installed or could not be read; silent no-op. */
        Skipped,
    }

    /** Runs one automatic fast-mode attempt; never returns a failure. */
    suspend fun tryAuto(alreadyTriedThisRun: Boolean): End =
        when (val read = phone.state()) {
            is Outcome.Failed -> End.Skipped
            is Outcome.Ok -> evaluate(read.value, alreadyTriedThisRun)
        }

    private suspend fun evaluate(state: State?, alreadyTriedThisRun: Boolean): End =
        when {
            state == null -> End.Skipped
            !state.compatMarker && !state.running.openCodeCompatible && !state.running.helperCompatible -> End.Fast
            else -> runPlanned(state, alreadyTriedThisRun)
        }

    private suspend fun runPlanned(state: State, alreadyTriedThisRun: Boolean): End {
        val anyRunning = state.running.openCodeCompatible || state.running.helperCompatible
        val idle = phone.idle()
        val plan =
            LinuxFastRetry.autoPlan(
                compatMarker = state.compatMarker,
                running = state.running,
                fastWaiting = state.fastWaiting,
                idle = idle,
                alreadyTriedThisRun = alreadyTriedThisRun,
            )
        return when {
            !plan.probe && !plan.restartOpenCode && !plan.restartHelper ->
                if (!idle && anyRunning) End.Busy else End.Fallback
            plan.probe -> probeAndRestart()
            else -> restartRemaining(plan)
        }
    }

    private suspend fun probeAndRestart(): End =
        when (val probe = phone.probe()) {
            is Outcome.Failed -> End.Fallback
            is Outcome.Ok ->
                if (probe.value == BuiltinLinux.FastModeRetry.Fast) restartAfterProbe()
                else End.Fallback
        }

    /** A passed probe can outlast a start. Restart only what the fresh read still shows as compatible. */
    private suspend fun restartAfterProbe(): End {
        val state = (phone.state() as? Outcome.Ok)?.value
        val running = state?.running
        val next =
            LinuxFastRetry.Plan(
                probe = false,
                restartOpenCode = running?.openCodeCompatible == true,
                restartHelper = running?.helperCompatible == true,
            )
        val clear = state != null && !next.restartOpenCode && !next.restartHelper
        return when {
            clear -> End.Fast
            state == null -> End.Waiting
            else -> restartRemaining(next)
        }
    }

    private suspend fun restartRemaining(plan: LinuxFastRetry.Plan): End {
        val openCodeRestarted = plan.restartOpenCode && phone.restartOpenCode()
        val helperRestarted = plan.restartHelper && phone.restartHelper()
        val done =
            (!plan.restartOpenCode || openCodeRestarted) &&
                (!plan.restartHelper || helperRestarted)
        if (done) return End.Fast
        phone.restartWaits(
            LinuxFastRetry.Running(
                openCodeCompatible = plan.restartOpenCode && !openCodeRestarted,
                helperCompatible = plan.restartHelper && !helperRestarted,
            )
        )
        return End.Waiting
    }
}

/**
 * B-486: observes when no agent is working in foreground and automatically upgrades a compatible
 * phone Linux install back to fast mode (or finishes a deferred restart), falling back silently
 * without a user toggle or failure banner.
 */
@SingleIn(AppScope::class)
@Inject
class LinuxFastAutoRetry(
    private val application: Application,
    private val dispatchers: AppDispatchers,
    private val appScope: AppCoroutineScope,
    private val builtinRuntime: Lazy<BuiltinRuntime>,
    private val agentHost: Lazy<AppLocalAgentHostStarter>,
    private val visibility: AppVisibility,
) {
    private val lane = Mutex()
    private val changes = MutableStateFlow(0L)
    @Volatile private var started = false

    /** Increments whenever an automatic retry finishes so Settings › Help refreshes its row. */
    val modeChanges: StateFlow<Long> = changes.asStateFlow()

    private val linux: BuiltinLinux
        get() = BuiltinLinux.get(application)

    private val phone =
        object : LinuxFastRetryRun.Phone {
            override suspend fun state(): Outcome<LinuxFastRetryRun.State?> =
                withContext(dispatchers.io) {
                    attempt(::classifyRuntime) {
                        val current = linux
                        if (!current.installed) null
                        else
                            LinuxFastRetryRun.State(
                                compatMarker = current.serverCompat(),
                                running = current.compatibleRunning(),
                                fastWaiting = current.fastModeWaiting(),
                            )
                    }
                }

            override suspend fun idle(): Boolean = phoneIdle()

            override suspend fun probe(): Outcome<BuiltinLinux.FastModeRetry> =
                withContext(dispatchers.io) {
                    markCooldown()
                    attempt(::classifyRuntime) { linux.retryFastProotMode() }
                }

            override suspend fun restartOpenCode(): Boolean {
                val runtime = builtinRuntime.value
                val allowed =
                    LinuxFastRetry.openCodeRestartAllowed(runtime.agentWorkBusy(), runtime.mayUpdate())
                if (!allowed || runtime.agentWorkBusy()) return false
                return runtime.stopToReplace() is Outcome.Ok && runtime.startServer() is Outcome.Ok
            }

            override suspend fun restartHelper(): Boolean =
                phoneIdle() && agentHost.value.restartForFolder() is Outcome.Ok

            /** Idle only when no agent works, and a running OpenCode is itself idle. */
            private suspend fun phoneIdle(): Boolean {
                val runtime = builtinRuntime.value
                val status = (runtime.runtimeStatus() as? Outcome.Ok)?.value
                return status != null &&
                    LinuxFastRetry.phoneIdle(
                        serverRunning = status.serverRunning,
                        serverIdle = runtime.mayUpdate(),
                        agentBusy = runtime.agentWorkBusy(),
                    )
            }

            override suspend fun restartWaits(left: LinuxFastRetry.Running) {
                withContext(dispatchers.io) { linux.fastModeWaits(left) }
            }
        }

    private val runner = LinuxFastRetryRun(phone)

    /** Watches idle/foreground/server transitions once per process to retry fast mode automatically. */
    fun start() {
        if (started) return
        started = true
        val runtime = builtinRuntime.value
        appScope.launch {
            merge(
                    runtime.workBusy.map { Unit },
                    visibility.state.map { Unit },
                    runtime.serverFacts.map { it.status?.serverRunning }.distinctUntilChanged().map { Unit },
                )
                .collect { tryNow() }
        }
    }

    /** Triggers one non-blocking automatic check (e.g. when Settings › Help opens). */
    fun poke() {
        appScope.launch { tryNow() }
    }

    private suspend fun tryNow() {
        if (visibility.state.value != Visibility.Foreground) return
        if (!lane.tryLock()) return
        try {
            val cooled = withContext(dispatchers.io) { cooldownBlocks() }
            val end = runner.tryAuto(alreadyTriedThisRun = cooled)
            if (end == LinuxFastRetryRun.End.Fast || end == LinuxFastRetryRun.End.Waiting) {
                changes.update { it + 1 }
            }
        } finally {
            lane.unlock()
        }
    }

    private fun cooldownFile(): File = File(application.filesDir, "oc.fast-retry-cooldown")

    /** True when a saved attempt for this app version is still inside the 7-day window. */
    private fun cooldownBlocks(): Boolean {
        val version = installedVersion() ?: return true
        val saved = LinuxFastRetry.cooldownOf(LinuxFastRetry.readCooldownText(cooldownFile()))
        return !LinuxFastRetry.cooldownAllows(saved, version.first, version.second, System.currentTimeMillis())
    }

    /** Records the attempt before the probe, so a kill during the probe cannot reset the cooldown. */
    private fun markCooldown() {
        val version = installedVersion() ?: return
        LinuxFastRetry.writeCooldown(cooldownFile(), version.first, version.second, System.currentTimeMillis())
    }

    private fun installedVersion(): Pair<String, Int>? =
        try {
            val info = application.packageManager.getPackageInfo(application.packageName, 0)
            val name = info.versionName?.takeIf { it.isNotEmpty() } ?: return null
            @Suppress("DEPRECATION")
            val code =
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    info.longVersionCode.toInt()
                } else {
                    info.versionCode
                }
            name to code
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            null
        }
}

@ContributesTo(AppScope::class)
interface LinuxFastAutoRetryAccessors {
    val linuxFastAutoRetry: LinuxFastAutoRetry
}
