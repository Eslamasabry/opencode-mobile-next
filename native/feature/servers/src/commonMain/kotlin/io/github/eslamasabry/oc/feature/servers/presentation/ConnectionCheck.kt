package io.github.eslamasabry.oc.feature.servers.presentation

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.domain.ProbeResult
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** One explicit saved-server check; secrets and server error text never enter display facts. */
public fun interface ServerConnectionCheck {
    public suspend fun inspect(id: ProfileId): Outcome<ConnectionCheckFacts>

    public fun now(): TimeMark = TimeSource.Monotonic.markNow()
}

@ContributesTo(AppScope::class)
public interface ServerConnectionCheckBindings {
    @Multibinds(allowEmpty = true) public val serverConnectionChecks: Set<ServerConnectionCheck>
}

public enum class ConnectionCheckStep {
    Address,
    SignIn,
    Version,
    LiveUpdates,
    Speed,
}

public enum class ConnectionCheckState {
    Waiting,
    Running,
    Pass,
    Warn,
    Fail,
    Skipped,
}

public enum class ConnectionCheckStream {
    NotConnected,
    Connecting,
    Live,
    Down,
}

public enum class ConnectionCheckReason {
    Ok,
    Unreachable,
    Offline,
    NameNotFound,
    TailnetName,
    Refused,
    NoRoute,
    TailnetUnreachable,
    TimedOut,
    Reset,
    NotServer,
    NeedsPassword,
    PasswordRejected,
    HostNotAllowed,
    Forbidden,
    VersionUnsupported,
    VersionNotReady,
    StreamNotChecked,
    StreamConnecting,
    StreamDown,
    Slow,
    EarlierFailed,
    Trust,
    CertificateChanged,
    CertificateExpired,
    CertificateUntrusted,
    Changed,
}

public data class ConnectionCheckFacts(
    val probe: Outcome<ProbeResult>,
    val stream: ConnectionCheckStream,
    val elapsedMs: Long,
)

public data class ConnectionCheckResult(
    val state: ConnectionCheckState = ConnectionCheckState.Waiting,
    val reason: ConnectionCheckReason = ConnectionCheckReason.Ok,
    val value: String? = null,
)

public data class ConnectionCheckUi(
    val id: ProfileId,
    val serverName: String,
    val running: Boolean = true,
    val results: Map<ConnectionCheckStep, ConnectionCheckResult> =
        ConnectionCheckStep.entries.associateWith {
            ConnectionCheckResult(
                if (it == ConnectionCheckStep.Address) ConnectionCheckState.Running
                else ConnectionCheckState.Waiting
            )
        },
    val tailnet: Boolean = false,
) {
    public fun finish(facts: ConnectionCheckFacts): ConnectionCheckUi {
        val rows =
            ConnectionCheckStep.entries
                .associateWith {
                    ConnectionCheckResult(
                        ConnectionCheckState.Skipped,
                        ConnectionCheckReason.EarlierFailed,
                    )
                }
                .toMutableMap()
        when (val probe = facts.probe) {
            is Outcome.Failed -> applyFailure(rows, probe.failure)
            is Outcome.Ok -> applySuccess(rows, probe.value, facts)
        }
        return copy(running = false, results = rows)
    }

    private fun applyFailure(
        rows: MutableMap<ConnectionCheckStep, ConnectionCheckResult>,
        failure: Failure,
    ) {
        fun set(
            step: ConnectionCheckStep,
            state: ConnectionCheckState,
            reason: ConnectionCheckReason = ConnectionCheckReason.Ok,
        ) {
            rows[step] = ConnectionCheckResult(state, reason)
        }
        when (failure) {
            is Failure.SecretUnavailable -> {
                set(ConnectionCheckStep.Address, ConnectionCheckState.Skipped, ConnectionCheckReason.NeedsPassword)
                set(ConnectionCheckStep.SignIn, ConnectionCheckState.Fail, ConnectionCheckReason.NeedsPassword)
            }
            is Failure.SignIn -> {
                set(ConnectionCheckStep.Address, ConnectionCheckState.Pass)
                set(ConnectionCheckStep.SignIn, ConnectionCheckState.Fail, ConnectionCheckReason.PasswordRejected)
            }
            is Failure.Certificate ->
                set(ConnectionCheckStep.Address, ConnectionCheckState.Fail, ConnectionCheckReason.Trust)
            is Failure.Network,
            is Failure.TimedOut,
            is Failure.ComputerDidNotAnswer ->
                set(ConnectionCheckStep.Address, ConnectionCheckState.Fail, ConnectionCheckReason.Unreachable)
            is Failure.Incompatible -> {
                set(ConnectionCheckStep.Address, ConnectionCheckState.Pass)
                set(ConnectionCheckStep.SignIn, ConnectionCheckState.Pass)
                set(ConnectionCheckStep.Version, ConnectionCheckState.Fail, ConnectionCheckReason.VersionUnsupported)
            }
            is Failure.Busy,
            is Failure.Server -> {
                set(ConnectionCheckStep.Address, ConnectionCheckState.Pass)
                set(ConnectionCheckStep.SignIn, ConnectionCheckState.Pass)
                set(ConnectionCheckStep.Version, ConnectionCheckState.Warn, ConnectionCheckReason.VersionNotReady)
            }
            else -> set(ConnectionCheckStep.Address, ConnectionCheckState.Fail, addressFailureReason(failure, tailnet))
        }
    }

    private fun applySuccess(
        rows: MutableMap<ConnectionCheckStep, ConnectionCheckResult>,
        probe: ProbeResult,
        facts: ConnectionCheckFacts,
    ) {
        rows[ConnectionCheckStep.Address] = ConnectionCheckResult(ConnectionCheckState.Pass)
        rows[ConnectionCheckStep.SignIn] = ConnectionCheckResult(ConnectionCheckState.Pass)
        rows[ConnectionCheckStep.Version] =
            ConnectionCheckResult(ConnectionCheckState.Pass, value = probe.serverVersion)
        val (state, reason) =
            when (facts.stream) {
                ConnectionCheckStream.Live -> ConnectionCheckState.Pass to ConnectionCheckReason.Ok
                ConnectionCheckStream.Connecting ->
                    ConnectionCheckState.Warn to ConnectionCheckReason.StreamConnecting
                ConnectionCheckStream.Down ->
                    ConnectionCheckState.Fail to ConnectionCheckReason.StreamDown
                ConnectionCheckStream.NotConnected ->
                    ConnectionCheckState.Skipped to ConnectionCheckReason.StreamNotChecked
            }
        rows[ConnectionCheckStep.LiveUpdates] = ConnectionCheckResult(state, reason)
        val slow = facts.elapsedMs > SLOW_THRESHOLD_MS
        rows[ConnectionCheckStep.Speed] =
            ConnectionCheckResult(
                if (slow) ConnectionCheckState.Warn else ConnectionCheckState.Pass,
                if (slow) ConnectionCheckReason.Slow else ConnectionCheckReason.Ok,
                facts.elapsedMs.toString(),
            )
    }

    private companion object {
        const val SLOW_THRESHOLD_MS = 1500L
    }
}
