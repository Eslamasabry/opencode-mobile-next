package io.github.eslamasabry.oc.feature.servers.presentation

import io.github.eslamasabry.oc.core.common.CertificateWhy
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.SignInWhy
import kotlin.time.TimeMark

/** Failure-to-cause mapping and last-check summary helpers for [ConnectionCheckUi]. */
internal object ConnectionCauses {
    fun networkCheckReason(why: NetworkWhy, tailnet: Boolean): ConnectionCheckReason =
        when (why) {
            NetworkWhy.Offline -> ConnectionCheckReason.Offline
            NetworkWhy.Dns ->
                if (tailnet) ConnectionCheckReason.TailnetName
                else ConnectionCheckReason.NameNotFound
            NetworkWhy.Refused -> ConnectionCheckReason.Refused
            NetworkWhy.NoRoute ->
                if (tailnet) ConnectionCheckReason.TailnetUnreachable
                else ConnectionCheckReason.NoRoute
            NetworkWhy.Reset -> ConnectionCheckReason.Reset
            NetworkWhy.Unknown ->
                if (tailnet) ConnectionCheckReason.TailnetUnreachable
                else ConnectionCheckReason.Unreachable
        }

    fun timeoutCheckReason(tailnet: Boolean): ConnectionCheckReason =
        if (tailnet) ConnectionCheckReason.TailnetUnreachable else ConnectionCheckReason.TimedOut

    fun unansweredCheckReason(tailnet: Boolean): ConnectionCheckReason =
        if (tailnet) ConnectionCheckReason.TailnetUnreachable else ConnectionCheckReason.Unreachable

    fun certificateCheckReason(why: CertificateWhy): ConnectionCheckReason =
        when (why) {
            CertificateWhy.Changed -> ConnectionCheckReason.CertificateChanged
            CertificateWhy.Expired -> ConnectionCheckReason.CertificateExpired
            CertificateWhy.Untrusted -> ConnectionCheckReason.CertificateUntrusted
        }

    fun signInCheckReason(why: SignInWhy): ConnectionCheckReason =
        when (why) {
            SignInWhy.PasswordMissing,
            SignInWhy.TokenMissing -> ConnectionCheckReason.NeedsPassword
            SignInWhy.PasswordRejected,
            SignInWhy.TokenRejected -> ConnectionCheckReason.PasswordRejected
            SignInWhy.HostNotAllowed -> ConnectionCheckReason.HostNotAllowed
            SignInWhy.Forbidden -> ConnectionCheckReason.Forbidden
        }

    fun refusalCheckReason(reason: RefusalReason): ConnectionCheckReason =
        if (reason == RefusalReason.CleartextNotConfirmed || reason == RefusalReason.PinNeedsHttps) {
            ConnectionCheckReason.Trust
        } else {
            ConnectionCheckReason.Changed
        }

    fun addressFailureReason(failure: Failure, tailnet: Boolean): ConnectionCheckReason =
        when (failure) {
            is Failure.Certificate -> certificateCheckReason(failure.why)
            is Failure.Refused -> refusalCheckReason(failure.reason)
            is Failure.Network -> networkCheckReason(failure.why, tailnet)
            is Failure.TimedOut -> timeoutCheckReason(tailnet)
            is Failure.ComputerDidNotAnswer -> unansweredCheckReason(tailnet)
            else -> ConnectionCheckReason.NotServer
        }

    fun summarizeLastCheck(
        address: String,
        finished: ConnectionCheckUi,
        facts: ConnectionCheckFacts,
        checkedAt: TimeMark,
    ): ServerLastCheck? {
        val headlineStep =
            ConnectionCheckStep.entries.firstOrNull {
                finished.results[it]?.state == ConnectionCheckState.Fail
            }
                ?: ConnectionCheckStep.entries.firstOrNull {
                    finished.results[it]?.state == ConnectionCheckState.Warn
                }
        val step = headlineStep ?: ConnectionCheckStep.Address
        val result =
            if (headlineStep != null) finished.results.getValue(headlineStep)
            else ConnectionCheckResult(ConnectionCheckState.Pass, ConnectionCheckReason.Ok)
        if (result.reason == ConnectionCheckReason.Changed) return null
        val latencyMs = if (facts.probe is Outcome.Ok) facts.elapsedMs else null
        return ServerLastCheck(
            address = address,
            step = step,
            result = result,
            latencyMs = latencyMs,
            checkedAt = checkedAt,
        )
    }
}

/**
 * Last in-memory connection check for a saved server; never persisted and never leaks [address] in
 * [toString].
 */
public data class ServerLastCheck(
    val address: String,
    val step: ConnectionCheckStep,
    val result: ConnectionCheckResult,
    val latencyMs: Long?,
    val checkedAt: TimeMark,
) {
    override fun toString(): String =
        "ServerLastCheck(step=$step, result=$result, latencyMs=$latencyMs)"
}
