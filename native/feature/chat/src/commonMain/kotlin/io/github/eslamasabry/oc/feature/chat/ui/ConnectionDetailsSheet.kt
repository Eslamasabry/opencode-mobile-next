package io.github.eslamasabry.oc.feature.chat.ui

import androidx.compose.runtime.Composable
import io.github.eslamasabry.oc.core.domain.LinkAsk
import io.github.eslamasabry.oc.core.domain.LinkEndReason
import io.github.eslamasabry.oc.core.domain.LinkEndWho
import io.github.eslamasabry.oc.feature.chat.presentation.ChatActions
import io.github.eslamasabry.oc.feature.chat.presentation.ChatStatusKind
import io.github.eslamasabry.oc.feature.chat.presentation.ChatStatusUi
import io.github.eslamasabry.oc.ui.design.type.TextTone
import io.github.eslamasabry.oc.ui.kit.KitAction
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.modal.KitSheet
import io.github.eslamasabry.oc.ui.kit.state.KitDetailsFold
import io.github.eslamasabry.oc.ui.kit.text.kitClock
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.chatsNewPhoneFolderRestartAgentsAction
import io.github.eslamasabry.oc.ui.words.res.connectionRestartPhoneServer
import io.github.eslamasabry.oc.ui.words.res.e7BannerCheckingExplanation
import io.github.eslamasabry.oc.ui.words.res.e7BannerLost
import io.github.eslamasabry.oc.ui.words.res.e7BannerStaleExplanation
import io.github.eslamasabry.oc.ui.words.res.isolatedTaskRetryOpen
import io.github.eslamasabry.oc.ui.words.res.kitCopyAll
import io.github.eslamasabry.oc.ui.words.res.kitDetails
import io.github.eslamasabry.oc.ui.words.res.linkEndAt
import io.github.eslamasabry.oc.ui.words.res.linkEndCheckReconnected
import io.github.eslamasabry.oc.ui.words.res.linkEndCheckRefused
import io.github.eslamasabry.oc.ui.words.res.linkEndCheckSilent
import io.github.eslamasabry.oc.ui.words.res.linkEndHistoryRefused
import io.github.eslamasabry.oc.ui.words.res.linkEndHistorySilent
import io.github.eslamasabry.oc.ui.words.res.linkEndStreamClosed
import io.github.eslamasabry.oc.ui.words.res.linkEndStreamSilent
import io.github.eslamasabry.oc.ui.words.res.mcpReconnecting
import io.github.eslamasabry.oc.ui.words.res.productStatesSwitchServer
import org.jetbrains.compose.resources.stringResource

/**
 * Flutter `showConnectionDetailsSheet`: what the connection line means in plain words, with the ways out
 * (Try again, Restart this phone's server, Switch server). Never the raw error text.
 */
@Composable
internal fun ConnectionDetailsSheet(
    visible: Boolean,
    line: ChatStatusUi?,
    actions: ChatActions,
    onDismiss: () -> Unit,
) {
    val reconnecting = line?.kind == ChatStatusKind.Connecting
    KitSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = stringResource(if (reconnecting) Res.string.mcpReconnecting else Res.string.e7BannerLost),
        primary =
            if (reconnecting) null
            else
                KitAction(stringResource(Res.string.isolatedTaskRetryOpen), {
                    onDismiss()
                    if (line?.retryInSeconds != null) actions.tryLinkNow() else actions.retryLoad()
                }),
        tertiary =
            listOfNotNull(
                // The helper runs every agent of this phone: the action names the phone's agents, as the line does
                // (owner 2026-12-05: a Gemini conversation's details offered "Restart Claude Code").
                if (line?.canRestartAgent == true && !reconnecting)
                    KitAction(stringResource(Res.string.chatsNewPhoneFolderRestartAgentsAction), {
                        onDismiss()
                        actions.restartAgent()
                    })
                else if (line?.canRestart == true && !reconnecting)
                    KitAction(stringResource(Res.string.connectionRestartPhoneServer), {
                        onDismiss()
                        actions.restartPhoneServer()
                    })
                else null,
                if (!reconnecting)
                    KitAction(stringResource(Res.string.productStatesSwitchServer), {
                        onDismiss()
                        actions.openServers()
                    })
                else null,
            ),
    ) {
        KitText(
            stringResource(
                if (reconnecting) Res.string.e7BannerCheckingExplanation else Res.string.e7BannerStaleExplanation
            ),
            tone = TextTone.Secondary,
        )
        line?.linkEnd?.let { LinkEndDetails(it) }
    }
}

/**
 * Why the link last ended (owner 2026-12-06: no reason anywhere on screen): under the kit's Details fold, closed at
 * first, a plain sentence and the time, then the technical line. Never raw error text outside the fold.
 */
@Composable
private fun LinkEndDetails(reason: LinkEndReason) {
    val seconds = reason.seconds.toString()
    val sentence =
        when (reason.ask) {
            LinkAsk.Events ->
                if (reason.who == LinkEndWho.AppTimeout) stringResource(Res.string.linkEndStreamSilent, seconds)
                else stringResource(Res.string.linkEndStreamClosed)
            LinkAsk.StatusCheck ->
                when (reason.who) {
                    LinkEndWho.AppDecision -> stringResource(Res.string.linkEndCheckReconnected, seconds)
                    LinkEndWho.AppTimeout -> stringResource(Res.string.linkEndCheckSilent, seconds)
                    LinkEndWho.Server -> stringResource(Res.string.linkEndCheckRefused)
                }
            LinkAsk.History ->
                if (reason.who == LinkEndWho.AppTimeout) stringResource(Res.string.linkEndHistorySilent, seconds)
                else stringResource(Res.string.linkEndHistoryRefused)
        }
    val time = kitClock(reason.atMs) ?: UtcClock.utc(reason.atMs)
    KitDetailsFold(
        label = stringResource(Res.string.kitDetails),
        copyLabel = stringResource(Res.string.kitCopyAll),
        notes = listOf(sentence, stringResource(Res.string.linkEndAt, time)),
        text = reason.technical,
    )
}

/** The time of day in UTC where the platform has no clock format (never on a phone). */
private object UtcClock {
    private const val DAY_MS = 86_400_000L
    private const val HOUR_MS = 3_600_000L
    private const val MINUTE_MS = 60_000L

    fun utc(atMs: Long): String {
        val ms = atMs.mod(DAY_MS)
        fun two(v: Long) = v.toString().padStart(2, '0')
        return "${two(ms / HOUR_MS)}:${two(ms % HOUR_MS / MINUTE_MS)} UTC"
    }
}
