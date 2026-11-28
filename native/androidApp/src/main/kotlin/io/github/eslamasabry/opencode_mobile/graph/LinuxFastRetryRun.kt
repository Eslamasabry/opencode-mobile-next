package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import io.github.eslamasabry.opencode_mobile.LinuxFastRetry

/**
 * B-486: the steps behind one tap on "Try fast mode again" (Settings › Help), over the phone as [Phone] reads and
 * changes it, so their order has tests. What may be done is [LinuxFastRetry]'s decision; this only carries it out.
 */
internal class LinuxFastRetryRun(private val phone: Phone) {
    /** The phone's side of the retry: its Linux, its OpenCode and its agents' helper. */
    interface Phone {
        /** What runs in compatible mode now, read before anything is touched; Ok(null) with no Linux installed. */
        suspend fun running(): Outcome<LinuxFastRetry.Running?>

        /** Whether the phone's work is idle now: no reply being written and no agent working. */
        suspend fun idle(): Boolean

        /** The bounded test of fast mode; a test that passes leaves fast mode saved for every later start. */
        suspend fun probe(): Outcome<BuiltinLinux.FastModeRetry>

        /** Starts OpenCode again when the phone's work is still idle; false when it did not start again. */
        suspend fun restartOpenCode(): Boolean

        /** Starts the agents' helper again; false when it was refused (an agent works) or did not start. */
        suspend fun restartHelper(): Boolean

        /** A restart did not happen after a test that passed: [left] still runs in compatible mode. */
        suspend fun restartWaits(left: LinuxFastRetry.Running)
    }

    /** How the tap ended. */
    enum class End {
        /** Fast mode works and everything that ran in compatible mode started again. */
        Fast,

        /** Fast mode works, but something still runs in compatible mode until its next start. */
        Waiting,

        /** Fast mode did not answer: this phone still needs compatible mode. */
        Compatible,

        /** Not tested and nothing touched: the phone's work is not idle. */
        Busy,

        /** Not tested: no Linux on this phone, or the test could not run. */
        NotTested,
    }

    suspend fun run(): Outcome<End> =
        when (val before = phone.running()) {
            is Outcome.Failed -> before
            is Outcome.Ok -> {
                // Decided before anything is touched: what runs compatible, and whether the phone's work is idle.
                val plan = before.value?.let { LinuxFastRetry.plan(it, phone.idle()) }
                when {
                    plan == null -> Outcome.Ok(End.NotTested)
                    !plan.probe -> Outcome.Ok(End.Busy)
                    else -> afterProbe(plan)
                }
            }
        }

    private suspend fun afterProbe(plan: LinuxFastRetry.Plan): Outcome<End> =
        when (val probe = phone.probe()) {
            is Outcome.Failed -> probe
            is Outcome.Ok ->
                when (probe.value) {
                    BuiltinLinux.FastModeRetry.Fast -> Outcome.Ok(restarted(plan))
                    BuiltinLinux.FastModeRetry.Compatible -> Outcome.Ok(End.Compatible)
                    BuiltinLinux.FastModeRetry.Failed -> Outcome.Ok(End.NotTested)
                }
        }

    /**
     * The test passed: what ran in compatible mode starts again, OpenCode first and then a helper that was running.
     * A restart that did not happen (work began meanwhile) stops nothing: the phone is told what still runs in
     * compatible mode ([Phone.restartWaits]) and the tap ends [End.Waiting], since the test itself passed.
     */
    private suspend fun restarted(plan: LinuxFastRetry.Plan): End {
        val openCodeRestarted = plan.restartOpenCode && phone.restartOpenCode()
        val helperRestarted = plan.restartHelper && phone.restartHelper()
        if (LinuxFastRetry.fastReached(plan, openCodeRestarted, helperRestarted)) return End.Fast
        phone.restartWaits(
            LinuxFastRetry.Running(
                openCodeCompatible = plan.restartOpenCode && !openCodeRestarted,
                helperCompatible = plan.restartHelper && !helperRestarted,
            )
        )
        return End.Waiting
    }
}
