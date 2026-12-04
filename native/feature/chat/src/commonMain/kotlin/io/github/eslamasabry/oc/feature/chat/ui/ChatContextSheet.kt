package io.github.eslamasabry.oc.feature.chat.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.common.text.Numbers
import io.github.eslamasabry.oc.engine.transcript.turnfacts.ContextLevel
import io.github.eslamasabry.oc.feature.chat.presentation.ContextUi
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.design.type.TextTone
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.modal.KitSheet
import io.github.eslamasabry.oc.ui.kit.row.KitRow
import io.github.eslamasabry.oc.ui.kit.row.KitRowTrailing
import io.github.eslamasabry.oc.ui.kit.row.KitSectionLabel
import io.github.eslamasabry.oc.ui.kitchat.turn.KitContextLevel
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.e7SharedAccumulatedCostReportedByServer
import io.github.eslamasabry.oc.ui.words.res.e7SharedSessionTokensReportedByServer
import io.github.eslamasabry.oc.ui.words.res.e7SharedSessionTotals
import io.github.eslamasabry.oc.ui.words.res.historyLoadedCost
import io.github.eslamasabry.oc.ui.words.res.historyServerTotalsNote
import io.github.eslamasabry.oc.ui.words.res.kitContextSheetTitle
import io.github.eslamasabry.oc.ui.words.res.sessionContextTokens
import org.jetbrains.compose.resources.stringResource

internal fun ContextLevel.toKit(): KitContextLevel =
    when (this) {
        ContextLevel.Calm -> KitContextLevel.Calm
        ContextLevel.Warning -> KitContextLevel.Warning
        ContextLevel.Full -> KitContextLevel.Full
    }

/**
 * C4: what the sheet says about the conversation's totals. The server's figures cover the whole conversation; the
 * loaded cost covers the messages on the phone (Flutter `historyLoadedCost`, `historyServerTotalsNote`).
 */
internal class ContextTotals(val serverCost: Double?, val serverTokens: Long?, val loadedCost: Double) {
    val reportedByServer: Boolean
        get() = serverCost != null || serverTokens != null

    /** The one cost to show: the server's, else the loaded sum; null when there is nothing worth saying. */
    val cost: Double?
        get() = (serverCost ?: loadedCost).takeIf { it > 0.0 }
}

/** The bar opens the context-window summary and, below it, what the conversation has cost so far. */
@Composable
internal fun ChatContextSheet(
    context: ContextUi?,
    visible: Boolean,
    totals: ContextTotals? = null,
    onDismiss: () -> Unit,
) {
    KitSheet(
        visible = visible && context?.sheet?.contextLimit != null,
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.kitContextSheetTitle),
    ) {
        if (context != null) {
            val limit = context.sheet.contextLimit
            if (limit != null) io.github.eslamasabry.oc.ui.kitchat.turn.KitContextSheet(
                tokens = context.sheet.contextTokens,
                limit = limit,
                modelName = context.sheet.modelId.orEmpty(),
                percent = context.percent,
                level = context.level.toKit(),
            )
            ContextTotalsRows(totals)
        }
    }
}

@Composable
private fun ContextTotalsRows(totals: ContextTotals?) {
    if (totals == null) return
    val cost = totals.cost
    if (cost == null && totals.serverTokens == null) return
    KitSectionLabel(stringResource(Res.string.e7SharedSessionTotals), Modifier.testTag("chat-context-totals"))
    if (cost != null)
        KitRow(
            title =
                stringResource(
                    if (totals.serverCost != null) Res.string.e7SharedAccumulatedCostReportedByServer
                    else Res.string.historyLoadedCost
                ),
            trailing = KitRowTrailing.Value("$" + Numbers.decimal(cost, 4), chevron = false),
            modifier = Modifier.testTag("chat-context-cost"),
        )
    totals.serverTokens?.let {
        KitRow(
            title = stringResource(Res.string.e7SharedSessionTokensReportedByServer),
            trailing = KitRowTrailing.Value(stringResource(Res.string.sessionContextTokens, Numbers.format(it)), chevron = false),
            modifier = Modifier.testTag("chat-context-server-tokens"),
        )
    }
    if (totals.reportedByServer)
        KitText(
            stringResource(Res.string.historyServerTotalsNote),
            role = TypeRole.Caption,
            tone = TextTone.Secondary,
            modifier = Modifier.padding(horizontal = Space.S4.dp),
        )
}
