package io.github.eslamasabry.oc.feature.servers.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.engine.connection.SavedServer
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckState
import io.github.eslamasabry.oc.feature.servers.presentation.ServersActions
import io.github.eslamasabry.oc.feature.servers.presentation.ServersUi
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.KitButton
import io.github.eslamasabry.oc.ui.kit.KitButtonRole
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.foundation.KitEnabled
import io.github.eslamasabry.oc.ui.kit.text.kitRelativeAgeFromMinutes
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.connectionCheckAction
import io.github.eslamasabry.oc.ui.words.res.connectionCheckMillis
import io.github.eslamasabry.oc.ui.words.res.connectionCheckSpeed
import io.github.eslamasabry.oc.ui.words.res.serverDetailsConnection
import io.github.eslamasabry.oc.ui.words.res.serverDetailsHealthy
import io.github.eslamasabry.oc.ui.words.res.serverDetailsLastChecked
import io.github.eslamasabry.oc.ui.words.res.serverDetailsNotChecked
import io.github.eslamasabry.oc.ui.words.res.serversWorking
import org.jetbrains.compose.resources.stringResource

/** In-memory connection health readout and Check connection action inside ServerDetailsSheet. */
@Composable
internal fun ServerDetailsDiagnostics(
    server: SavedServer,
    state: ServersUi,
    actions: ServersActions,
    onClose: () -> Unit,
) {
    val last = state.lastCheckFor(server)
    if (!state.connectionCheckAvailable && last == null) return
    val enabled = KitEnabled.of(!state.busy, stringResource(Res.string.serversWorking))
    Spacer(Modifier.height(Space.S3.dp))
    KitText(stringResource(Res.string.serverDetailsConnection), role = TypeRole.Label)
    if (last == null) {
        KitText(stringResource(Res.string.serverDetailsNotChecked))
    } else {
        val summary =
            if (last.result.state == ConnectionCheckState.Pass) {
                stringResource(Res.string.serverDetailsHealthy)
            } else {
                checkWords(last.result, last.step)
            }
        KitText(summary)
        last.latencyMs?.let { ms ->
            Spacer(Modifier.height(Space.S3.dp))
            KitText(stringResource(Res.string.connectionCheckSpeed), role = TypeRole.Label)
            KitText(stringResource(Res.string.connectionCheckMillis, ms.toString()))
        }
        Spacer(Modifier.height(Space.S3.dp))
        KitText(stringResource(Res.string.serverDetailsLastChecked), role = TypeRole.Label)
        KitText(kitRelativeAgeFromMinutes(last.checkedAt.elapsedNow().inWholeMinutes))
    }
    if (state.connectionCheckAvailable) {
        Spacer(Modifier.height(Space.S4.dp))
        KitButton(
            label = stringResource(Res.string.connectionCheckAction),
            onClick = {
                onClose()
                actions.checkConnection(server.id)
            },
            role = KitButtonRole.Secondary,
            enabled = enabled,
        )
    }
}
