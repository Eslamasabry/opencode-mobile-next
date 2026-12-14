package io.github.eslamasabry.oc.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.feature.chat.composer.presentation.OpenRouterRoute
import io.github.eslamasabry.oc.feature.chat.composer.presentation.OpenRouterRoutes
import io.github.eslamasabry.oc.feature.chat.composer.presentation.addable
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteConsent
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteProblem
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteStage
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteStatus
import io.github.eslamasabry.oc.ui.design.color.StatusTone
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirm
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirmKind
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirmSpec
import io.github.eslamasabry.oc.ui.kit.state.KitNotice
import io.github.eslamasabry.oc.ui.kit.text.KitBidi
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.kitConfirmCancel
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteAddAction
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteAddBody
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteAddBusy
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteAddChanged
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteAddFailed
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteAddNotReady
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteAddTitle
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteAdding
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteChecking
import io.github.eslamasabry.oc.ui.words.res.modelPickerRoutePending
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteRestarting
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteSelecting
import io.github.eslamasabry.oc.ui.words.res.modelPickerRouteVerifying
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * ROUTE-08: the conversation a route added on this phone is agreed for, provided where the composer knows it. Without
 * it nothing is added: a missing route keeps ROUTE-01's refusal.
 */
internal val LocalPhoneRouteRef: ProvidableCompositionLocal<ConversationRef?> = compositionLocalOf { null }

/**
 * ROUTE-08: the sheet's registration, kept with the sheet (not its head), so a closed sheet never cancels one that
 * runs; closing the sheet drops an open question and the sheet's last answer.
 */
@Composable
internal fun rememberPhoneRouteFlow(scope: CoroutineScope, visible: Boolean, targetKey: String): PhoneRouteFlow {
    val flow = remember(targetKey) { PhoneRouteFlow(scope) }
    LaunchedEffect(flow, visible) {
        if (!visible) {
            flow.cancel()
            flow.forget()
        }
    }
    return flow
}

/**
 * ROUTE-08: what the person is asked about, captured when they tap the route: the consent, not confirmed yet, bound to
 * the conversation, the listed base, its upstream id, the route, the thinking level and the selection revision shown.
 */
internal data class PhoneRouteIntent(val consent: PhoneRouteConsent, val model: String, val route: OpenRouterRoute)

internal object PhoneRouteIntents {
    /** The question for [route], or null when this phone may not add it now (see [OpenRouterRoutes.addable]). */
    fun of(models: ComposerModels, route: OpenRouterRoute, ref: ConversationRef?): PhoneRouteIntent? {
        val add = OpenRouterRoutes.addable(models, route)
        return if (add == null || ref == null) null
        else
            PhoneRouteIntent(
                PhoneRouteConsent(
                    ref = ref,
                    baseCatalogId = add.base.modelId,
                    upstream = add.upstream,
                    route = add.phoneRoute,
                    variant = models.variant,
                    selectionRevision = models.selectionRevision,
                    confirmed = false,
                ),
                add.base.label,
                route,
            )
    }

    /** The question still says what is on screen, and no registration runs: otherwise a yes means nothing. */
    fun holds(intent: PhoneRouteIntent, models: ComposerModels, ref: ConversationRef?): Boolean =
        models.routeStatus !is PhoneRouteStatus.Working && of(models, intent.route, ref) == intent
}

/**
 * ROUTE-08: the model sheet's one route registration. It lives with the sheet itself (not its head, which leaves the
 * composition when the sheet closes), so closing the sheet never cancels a registration that runs.
 */
@Stable
internal class PhoneRouteFlow(private val scope: CoroutineScope) {
    var asking: PhoneRouteIntent? by mutableStateOf(null)
        private set

    private var sending by mutableStateOf(false)
    private var answer by mutableStateOf<PhoneRouteStatus?>(null)

    fun running(models: ComposerModels): Boolean = sending || models.routeStatus is PhoneRouteStatus.Working

    /** Opens the question; a registration that runs is never asked about twice. */
    fun ask(intent: PhoneRouteIntent, models: ComposerModels) {
        if (!running(models)) {
            answer = null
            asking = intent
        }
    }

    /** Cancel, Back, the scrim or a changed conversation: the question goes and nothing is sent. */
    fun cancel() {
        asking = null
    }

    /** A new tap on the routes: the last answer of this sheet is said. */
    fun forget() {
        answer = null
    }

    /**
     * The affirmative tap: the captured intent, confirmed, is sent once. A second tap, a running registration or any
     * change since the question was asked sends nothing. Only a verified selection calls [onSelected].
     */
    fun confirm(
        models: ComposerModels,
        ref: ConversationRef?,
        register: suspend (PhoneRouteConsent) -> PhoneRouteStatus,
        onSelected: () -> Unit,
    ) {
        val intent = asking
        asking = null
        if (intent == null || running(models) || !PhoneRouteIntents.holds(intent, models, ref)) return
        sending = true
        answer = null
        scope.launch {
            try {
                val status = register(intent.consent.copy(confirmed = true))
                answer = status
                if (status is PhoneRouteStatus.Selected) onSelected()
            } finally {
                sending = false
            }
        }
    }

    /**
     * What the routes show: the conversation's own step while one runs, else this sheet's last answer, else a route
     * saved on this phone that the list does not offer yet. A selected route shows as the chosen chip, no words.
     */
    fun shown(models: ComposerModels): PhoneRouteStatus {
        val status = models.routeStatus
        val last = answer
        val waiting =
            status is PhoneRouteStatus.Pending &&
                models.choices.none { it.providerId == OpenRouterRoutes.PROVIDER && it.modelId == status.catalogId }
        return when {
            status is PhoneRouteStatus.Working -> status
            sending -> PhoneRouteStatus.Working(PhoneRouteStage.Checking)
            last != null -> last
            waiting -> status
            else -> PhoneRouteStatus.Idle
        }
    }
}

/**
 * ROUTE-08: "Add Fastest for <model> on this phone?" with the one settings entry and the restart named. A stop kind:
 * Enter never confirms and Cancel is the filled answer. Shown only while the question still holds.
 */
@Composable
internal fun PhoneRouteQuestion(
    flow: PhoneRouteFlow,
    models: ComposerModels,
    ref: ConversationRef?,
    onAdd: () -> Unit,
) {
    val intent = flow.asking
    val holds = intent != null && PhoneRouteIntents.holds(intent, models, ref)
    LaunchedEffect(intent, holds) { if (intent != null && !holds) flow.cancel() }
    if (intent == null || !holds) return
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val model = if (rtl) KitBidi.auto(intent.model) else intent.model
    KitConfirm(
        spec =
            KitConfirmSpec(
                title = stringResource(Res.string.modelPickerRouteAddTitle, routeWords(intent.route), model),
                body = stringResource(Res.string.modelPickerRouteAddBody),
                confirmLabel = stringResource(Res.string.modelPickerRouteAddAction),
                cancelLabel = stringResource(Res.string.kitConfirmCancel),
                kind = KitConfirmKind.Stop,
            ),
        onConfirm = onAdd,
        onCancel = flow::cancel,
    )
}

/** ROUTE-08: where a route registration stands, under the routes; nothing while idle or once selected. */
@Composable
internal fun PhoneRouteProgress(status: PhoneRouteStatus) {
    val (words, tone) =
        when (status) {
            PhoneRouteStatus.Idle,
            is PhoneRouteStatus.Selected -> return
            is PhoneRouteStatus.Working -> stageWords(status.stage) to StatusTone.Progress
            is PhoneRouteStatus.Pending -> stringResource(Res.string.modelPickerRoutePending) to StatusTone.Attention
            is PhoneRouteStatus.Failed -> failedWords(status.problem)
        }
    KitNotice(message = words, tone = tone)
}

@Composable
private fun stageWords(stage: PhoneRouteStage): String =
    when (stage) {
        PhoneRouteStage.Checking -> stringResource(Res.string.modelPickerRouteChecking)
        PhoneRouteStage.Registering -> stringResource(Res.string.modelPickerRouteAdding)
        PhoneRouteStage.Restarting -> stringResource(Res.string.modelPickerRouteRestarting)
        PhoneRouteStage.Verifying -> stringResource(Res.string.modelPickerRouteVerifying)
        PhoneRouteStage.Selecting -> stringResource(Res.string.modelPickerRouteSelecting)
    }

/** Nothing was written: plain words and the way on; the technical reason stays out of the copy. */
@Composable
private fun failedWords(problem: PhoneRouteProblem): Pair<String, StatusTone> =
    when (problem) {
        PhoneRouteProblem.Busy,
        PhoneRouteProblem.AlreadyRunning ->
            stringResource(Res.string.modelPickerRouteAddBusy) to StatusTone.Attention
        PhoneRouteProblem.Stale,
        PhoneRouteProblem.NoConsent,
        PhoneRouteProblem.Cancelled ->
            stringResource(Res.string.modelPickerRouteAddChanged) to StatusTone.Attention
        PhoneRouteProblem.Offline,
        PhoneRouteProblem.CatalogUnavailable,
        PhoneRouteProblem.CatalogCold ->
            stringResource(Res.string.modelPickerRouteAddNotReady) to StatusTone.Attention
        else -> stringResource(Res.string.modelPickerRouteAddFailed) to StatusTone.Failure
    }
