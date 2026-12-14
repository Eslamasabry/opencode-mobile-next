package io.github.eslamasabry.oc.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.feature.chat.composer.presentation.OpenRouterRoute
import io.github.eslamasabry.oc.feature.chat.composer.presentation.OpenRouterRouteRefusal
import io.github.eslamasabry.oc.feature.chat.composer.presentation.OpenRouterRouteResult
import io.github.eslamasabry.oc.feature.chat.composer.presentation.OpenRouterRoutes
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.ui.design.color.StatusTone
import io.github.eslamasabry.oc.ui.kit.chip.KitChip
import io.github.eslamasabry.oc.ui.kit.chip.KitChipKind
import io.github.eslamasabry.oc.ui.kit.chip.KitChipWrap
import io.github.eslamasabry.oc.ui.kit.row.KitSectionLabel
import io.github.eslamasabry.oc.ui.kit.state.KitNotice
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTokens
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteDefault
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteFastest
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteListedTwice
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteLowestPrice
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteNotListed
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteSpoken
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteThinking
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteTurnedOff
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteUnavailable
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouting
import org.jetbrains.compose.resources.stringResource

/**
 * ROUTE-01: "Routing" in the model sheet's head, under Thinking, for a model the person chose from OpenRouter only.
 * Default, Lowest price and Fastest each hand the exact model this server lists to [onChoose] (the existing model
 * choice) with the thinking level in use. A route that cannot be resolved cleanly shows why under the chips and
 * changes nothing. The route is the conversation's chosen model itself: no other state is kept.
 *
 * ROUTE-08: on this phone's own server ([phone], with the conversation [ref]), a missing Lowest price or Fastest that
 * this phone may add asks first ([PhoneRouteQuestion]) instead of being refused; where it stands shows under the chips.
 */
@Composable
internal fun OpenRouterRouting(
    models: ComposerModels,
    hasThinking: Boolean,
    phone: PhoneRouteFlow? = null,
    ref: ConversationRef? = null,
    onChoose: (ComposerModel, String) -> Unit,
) {
    if (!OpenRouterRoutes.offered(models)) return
    val current = OpenRouterRoutes.current(models)
    var refused by
        remember(models.selected, models.choices, models.variant) {
            mutableStateOf<Pair<OpenRouterRoute, OpenRouterRouteRefusal>?>(null)
        }
    // The gap above the label is set from the first frame: under Thinking it is the section gap, at the head's top none
    // (left to the label, it would measure what is above it and drop by that gap on the next frame).
    val gap = if (hasThinking) LocalKitTokens.current.sectionGap.dp else 0.dp
    KitSectionLabel(stringResource(Res.string.modelPickerRouting), gapBefore = gap)
    KitChipWrap(Modifier.testTag("chat-routing-choices")) {
        OpenRouterRoute.entries.forEach { route ->
            val label = routeWords(route)
            KitChip(
                label = label,
                kind = KitChipKind.Action,
                selected = route == current,
                spoken = stringResource(Res.string.modelPickerRouteSpoken, label),
                onClick = {
                    phone?.forget(models)
                    when (val result = OpenRouterRoutes.resolve(models, route)) {
                        is OpenRouterRouteResult.Ready -> {
                            refused = null
                            onChoose(result.model, result.variant)
                        }
                        OpenRouterRouteResult.AlreadyChosen,
                        OpenRouterRouteResult.Unconfirmed -> refused = null
                        is OpenRouterRouteResult.Refused -> {
                            val ask = phone?.let { PhoneRouteIntents.of(models, route, ref) }
                            refused = if (ask == null) route to result.why else null
                            if (ask != null) phone?.ask(ask, models)
                        }
                    }
                },
            )
        }
    }
    refused?.let { (route, why) ->
        KitNotice(message = refusalWords(why, routeWords(route)), tone = StatusTone.Attention)
    }
    phone?.let { PhoneRouteProgress(it.shown(models)) }
}

@Composable
internal fun routeWords(route: OpenRouterRoute): String =
    when (route) {
        OpenRouterRoute.Default -> stringResource(Res.string.modelPickerRouteDefault)
        OpenRouterRoute.LowestPrice -> stringResource(Res.string.modelPickerRouteLowestPrice)
        OpenRouterRoute.Fastest -> stringResource(Res.string.modelPickerRouteFastest)
    }

@Composable
private fun refusalWords(why: OpenRouterRouteRefusal, route: String): String =
    when (why) {
        OpenRouterRouteRefusal.NotListed -> stringResource(Res.string.modelPickerRouteNotListed, route)
        OpenRouterRouteRefusal.TurnedOff -> stringResource(Res.string.modelPickerRouteTurnedOff, route)
        OpenRouterRouteRefusal.ListedTwice -> stringResource(Res.string.modelPickerRouteListedTwice, route)
        OpenRouterRouteRefusal.ThinkingLevel -> stringResource(Res.string.modelPickerRouteThinking, route)
        OpenRouterRouteRefusal.Unavailable -> stringResource(Res.string.modelPickerRouteUnavailable)
    }
