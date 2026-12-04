package io.github.eslamasabry.oc.feature.servers.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckReason
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckResult
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckState
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckStep
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckUi
import io.github.eslamasabry.oc.feature.servers.presentation.ServersActions
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.kit.KitButton
import io.github.eslamasabry.oc.ui.kit.KitButtonRole
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.modal.KitSheet
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHeight
import io.github.eslamasabry.oc.ui.kit.row.KitRow
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.connectionCheckAddress
import io.github.eslamasabry.oc.ui.words.res.connectionCheckAgain
import io.github.eslamasabry.oc.ui.words.res.connectionCheckCertChanged
import io.github.eslamasabry.oc.ui.words.res.connectionCheckCertExpired
import io.github.eslamasabry.oc.ui.words.res.connectionCheckCertUntrusted
import io.github.eslamasabry.oc.ui.words.res.connectionCheckChanged
import io.github.eslamasabry.oc.ui.words.res.connectionCheckForbidden
import io.github.eslamasabry.oc.ui.words.res.connectionCheckHostNotAllowed
import io.github.eslamasabry.oc.ui.words.res.connectionCheckLive
import io.github.eslamasabry.oc.ui.words.res.connectionCheckMillis
import io.github.eslamasabry.oc.ui.words.res.connectionCheckNameNotFound
import io.github.eslamasabry.oc.ui.words.res.connectionCheckNeedsPassword
import io.github.eslamasabry.oc.ui.words.res.connectionCheckNoRoute
import io.github.eslamasabry.oc.ui.words.res.connectionCheckNotReady
import io.github.eslamasabry.oc.ui.words.res.connectionCheckNotServer
import io.github.eslamasabry.oc.ui.words.res.connectionCheckOffline
import io.github.eslamasabry.oc.ui.words.res.connectionCheckPassed
import io.github.eslamasabry.oc.ui.words.res.connectionCheckPasswordRejected
import io.github.eslamasabry.oc.ui.words.res.connectionCheckRefused
import io.github.eslamasabry.oc.ui.words.res.connectionCheckReset
import io.github.eslamasabry.oc.ui.words.res.connectionCheckRunning
import io.github.eslamasabry.oc.ui.words.res.connectionCheckSignIn
import io.github.eslamasabry.oc.ui.words.res.connectionCheckSkipped
import io.github.eslamasabry.oc.ui.words.res.connectionCheckSlow
import io.github.eslamasabry.oc.ui.words.res.connectionCheckSpeed
import io.github.eslamasabry.oc.ui.words.res.connectionCheckStreamConnecting
import io.github.eslamasabry.oc.ui.words.res.connectionCheckStreamDown
import io.github.eslamasabry.oc.ui.words.res.connectionCheckStreamUnchecked
import io.github.eslamasabry.oc.ui.words.res.connectionCheckTailnetName
import io.github.eslamasabry.oc.ui.words.res.connectionCheckTailnetUnreachable
import io.github.eslamasabry.oc.ui.words.res.connectionCheckTimedOut
import io.github.eslamasabry.oc.ui.words.res.connectionCheckTitle
import io.github.eslamasabry.oc.ui.words.res.connectionCheckTrust
import io.github.eslamasabry.oc.ui.words.res.connectionCheckUnreachable
import io.github.eslamasabry.oc.ui.words.res.connectionCheckUnsupported
import io.github.eslamasabry.oc.ui.words.res.connectionCheckVersion
import io.github.eslamasabry.oc.ui.words.res.connectionCheckVersionValue
import io.github.eslamasabry.oc.ui.words.res.connectionCheckWaiting
import io.github.eslamasabry.oc.ui.words.res.kitSheetClose
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ConnectionCheckSheet(state: ConnectionCheckUi?, actions: ServersActions) {
    KitSheet(
        visible = state != null,
        onDismissRequest = actions::closeConnectionCheck,
        title = stringResource(Res.string.connectionCheckTitle),
        closeLabel = stringResource(Res.string.kitSheetClose),
        height = KitSheetHeight.Full,
    ) {
        if (state != null) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S3.dp)) {
                KitText(state.serverName)
                for (step in ConnectionCheckStep.entries) {
                    val result = state.results.getValue(step)
                    KitRow(
                        title = stringResource(stepTitleResource(step)),
                        supporting = checkWords(result, step),
                        supportingMaxLines = SUPPORTING_MAX_LINES,
                    )
                }
                if (!state.running) {
                    KitButton(
                        stringResource(Res.string.connectionCheckAgain),
                        { actions.checkConnection(state.id) },
                        role = KitButtonRole.Secondary,
                    )
                }
            }
        }
    }
}

private fun stepTitleResource(step: ConnectionCheckStep): StringResource =
    when (step) {
        ConnectionCheckStep.Address -> Res.string.connectionCheckAddress
        ConnectionCheckStep.SignIn -> Res.string.connectionCheckSignIn
        ConnectionCheckStep.Version -> Res.string.connectionCheckVersion
        ConnectionCheckStep.LiveUpdates -> Res.string.connectionCheckLive
        ConnectionCheckStep.Speed -> Res.string.connectionCheckSpeed
    }

@Composable
internal fun checkWords(result: ConnectionCheckResult, step: ConnectionCheckStep): String =
    when {
        result.state == ConnectionCheckState.Waiting ->
            stringResource(Res.string.connectionCheckWaiting)
        result.state == ConnectionCheckState.Running ->
            stringResource(Res.string.connectionCheckRunning)
        result.reason == ConnectionCheckReason.Slow ->
            stringResource(Res.string.connectionCheckSlow, result.value.orEmpty())
        result.reason == ConnectionCheckReason.Ok && step == ConnectionCheckStep.Speed ->
            stringResource(Res.string.connectionCheckMillis, result.value.orEmpty())
        result.reason == ConnectionCheckReason.Ok &&
            step == ConnectionCheckStep.Version &&
            !result.value.isNullOrBlank() ->
            stringResource(Res.string.connectionCheckVersionValue, result.value)
        else -> stringResource(reasonResource(result.reason))
    }

private fun reasonResource(reason: ConnectionCheckReason): StringResource =
    REASON_RESOURCES.getValue(reason)

private const val SUPPORTING_MAX_LINES: Int = 6

private val REASON_RESOURCES: Map<ConnectionCheckReason, StringResource> =
    mapOf(
        ConnectionCheckReason.Ok to Res.string.connectionCheckPassed,
        ConnectionCheckReason.Unreachable to Res.string.connectionCheckUnreachable,
        ConnectionCheckReason.Offline to Res.string.connectionCheckOffline,
        ConnectionCheckReason.NameNotFound to Res.string.connectionCheckNameNotFound,
        ConnectionCheckReason.TailnetName to Res.string.connectionCheckTailnetName,
        ConnectionCheckReason.Refused to Res.string.connectionCheckRefused,
        ConnectionCheckReason.NoRoute to Res.string.connectionCheckNoRoute,
        ConnectionCheckReason.TailnetUnreachable to Res.string.connectionCheckTailnetUnreachable,
        ConnectionCheckReason.TimedOut to Res.string.connectionCheckTimedOut,
        ConnectionCheckReason.Reset to Res.string.connectionCheckReset,
        ConnectionCheckReason.NotServer to Res.string.connectionCheckNotServer,
        ConnectionCheckReason.NeedsPassword to Res.string.connectionCheckNeedsPassword,
        ConnectionCheckReason.PasswordRejected to Res.string.connectionCheckPasswordRejected,
        ConnectionCheckReason.HostNotAllowed to Res.string.connectionCheckHostNotAllowed,
        ConnectionCheckReason.Forbidden to Res.string.connectionCheckForbidden,
        ConnectionCheckReason.VersionUnsupported to Res.string.connectionCheckUnsupported,
        ConnectionCheckReason.VersionNotReady to Res.string.connectionCheckNotReady,
        ConnectionCheckReason.StreamNotChecked to Res.string.connectionCheckStreamUnchecked,
        ConnectionCheckReason.StreamConnecting to Res.string.connectionCheckStreamConnecting,
        ConnectionCheckReason.StreamDown to Res.string.connectionCheckStreamDown,
        ConnectionCheckReason.Slow to Res.string.connectionCheckSlow,
        ConnectionCheckReason.EarlierFailed to Res.string.connectionCheckSkipped,
        ConnectionCheckReason.Trust to Res.string.connectionCheckTrust,
        ConnectionCheckReason.CertificateChanged to Res.string.connectionCheckCertChanged,
        ConnectionCheckReason.CertificateExpired to Res.string.connectionCheckCertExpired,
        ConnectionCheckReason.CertificateUntrusted to Res.string.connectionCheckCertUntrusted,
        ConnectionCheckReason.Changed to Res.string.connectionCheckChanged,
    )
