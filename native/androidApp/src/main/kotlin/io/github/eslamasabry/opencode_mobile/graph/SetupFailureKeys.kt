package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.engine.runtime.setup.SetupError
import io.github.eslamasabry.oc.engine.runtime.setup.StartStepKind
import io.github.eslamasabry.oc.feature.phonesetup.presentation.SystemKill

private val STEP_OTHER = Regex("[^a-z0-9_]")

/**
 * The keys of one `setup_step_failed` report: which component ([componentId]) and which kind of [error], never the
 * log or any text. A failed start adds its `start_kind`; [kill] is the closed kind when the phone closed the app
 * (issue #138).
 */
internal fun setupFailureKeys(componentId: String?, error: SetupError?, kill: SystemKill?): Map<String, String> =
    buildMap {
        put("step", (componentId ?: "unknown").lowercase().replace(STEP_OTHER, "_"))
        put("error", error?.let(::setupErrorWord) ?: "unknown")
        if (error is SetupError.StartStepFailed) put("start_kind", startKindWord(error.kind))
        kill?.let { put("kill", it.kind) }
    }

/**
 * One fixed word per setup error, never its class name (R8 renames classes) nor anything it carries (a port, a
 * title). A start that names its kind keeps `cannot_start`, so dashboards go on counting it. No else branch: a new
 * error does not compile until it has its word.
 */
@Suppress("CyclomaticComplexMethod") // One flat branch per error: the exhaustive list is the point.
private fun setupErrorWord(error: SetupError): String =
    when (error) {
        SetupError.OwnershipUnknown -> "ownership_unknown"
        SetupError.StatusUnreadable -> "status_unreadable"
        SetupError.HostMismatch -> "host_mismatch"
        SetupError.ToolsUncheckable -> "tools_uncheckable"
        SetupError.PersistenceFailure -> "persistence_failure"
        SetupError.PackageRepair -> "package_repair"
        SetupError.CannotStart -> "cannot_start"
        is SetupError.StartStepFailed -> "cannot_start"
        is SetupError.PortBusy -> "port_busy"
        SetupError.OpenCodeNoProgram -> "open_code_no_program"
        SetupError.OpenCodeWontRun -> "open_code_wont_run"
        SetupError.OpenCodeNoStart -> "open_code_no_start"
        SetupError.NodeCannotRun -> "node_cannot_run"
        SetupError.LinuxNotRoot -> "linux_not_root"
        SetupError.Interrupted -> "interrupted"
        is SetupError.StepTimedOut -> "step_timed_out"
        SetupError.NoInternet -> "no_internet"
        is SetupError.NoSpace -> "no_space"
        is SetupError.Offline -> "offline"
        is SetupError.Checksum -> "checksum"
        is SetupError.Install -> "install"
        SetupError.HostRefused -> "host_refused"
        SetupError.Unexpected -> "unexpected"
    }

/**
 * One fixed word per start kind. [StartStepKind.Password] reads `sign_in`: the crash reporter's gate drops any value
 * with the word password in it.
 */
private fun startKindWord(kind: StartStepKind): String =
    when (kind) {
        StartStepKind.TimedOut -> "timed_out"
        StartStepKind.Ownership -> "ownership"
        StartStepKind.Exited -> "exited"
        StartStepKind.Refused -> "refused"
        StartStepKind.Password -> "sign_in"
        StartStepKind.Withdrawn -> "withdrawn"
        StartStepKind.Profile -> "profile"
        StartStepKind.Recovery -> "recovery"
        StartStepKind.Store -> "store"
        StartStepKind.Prepare -> "prepare"
        StartStepKind.Confirm -> "confirm"
        StartStepKind.Save -> "save"
        StartStepKind.Connect -> "connect"
    }
