package io.github.eslamasabry.oc.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
 * runs. Only the person's own close (open, then closed) drops an open question, the sheet's last answer and the
 * conversation's status: the composer mounts the sheet closed after a recreation or a chat return, and that first
 * closed frame puts nothing away. The conversation's own status is noted with the selection it was first seen for.
 */
@Composable
internal fun rememberPhoneRouteFlow(
    scope: CoroutineScope,
    visible: Boolean,
    targetKey: String,
    models: ComposerModels,
): PhoneRouteFlow {
    val flow = remember(targetKey) { PhoneRouteFlow(scope) }
    val latest by rememberUpdatedState(models)
    var opened by remember(flow) { mutableStateOf(false) }
    // Read by the routes in this same pass: a closing sheet keeps its words until it has gone.
    flow.open = visible
    LaunchedEffect(flow, visible) {
        when {
            visible -> opened = true
            opened -> {
                opened = false
                flow.cancel()
                flow.forget(latest)
            }
        }
    }
    LaunchedEffect(flow, models.routeStatus) { flow.saw(latest) }
    return flow
}

/** ROUTE-08: the selection a route status was said for: the chosen model, its thinking level and the revision. */
internal data class RouteShownFor(val provider: String?, val model: String?, val variant: String, val revision: Long) {
    companion object {
        fun of(models: ComposerModels): RouteShownFor =
            RouteShownFor(
                models.selected?.providerId,
                models.selected?.modelId,
                models.variant,
                models.selectionRevision,
            )
    }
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

    /**
     * Whether the sheet is open, set by [rememberPhoneRouteFlow] on each pass before the routes read [shown]. While
     * the sheet closes (still on screen as it leaves) the routes keep what they showed, so putting the status away
     * on the close never makes the notice vanish and the list jump under the leaving sheet.
     */
    var open: Boolean = true

    /** What the routes last showed while the sheet was open. */
    private var held: PhoneRouteStatus = PhoneRouteStatus.Idle

    /** This sheet's last answer, with the selection it was asked for. */
    private var answer by mutableStateOf<Pair<PhoneRouteStatus, RouteShownFor>?>(null)

    /** The conversation's own status the person put away (a new tap, the sheet closed), by identity. */
    private var dismissed by mutableStateOf<PhoneRouteStatus?>(null)

    /** The conversation's own status as first seen here, with the selection shown then. */
    private var seen by mutableStateOf<Pair<PhoneRouteStatus, RouteShownFor>?>(null)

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

    /** A new tap on the routes, or the sheet closed: the last answer and the conversation's status are said. */
    fun forget(models: ComposerModels) {
        answer = null
        dismissed = models.routeStatus
    }

    /** Notes the conversation's status the first time it is seen, with the selection shown then. */
    fun saw(models: ComposerModels) {
        val status = models.routeStatus
        if (seen?.first !== status) seen = status to RouteShownFor.of(models)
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
        val askedFor = RouteShownFor.of(models)
        sending = true
        answer = null
        scope.launch {
            try {
                val status = register(intent.consent.copy(confirmed = true))
                answer = status to askedFor
                if (status is PhoneRouteStatus.Selected) onSelected()
            } finally {
                sending = false
            }
        }
    }

    /**
     * What the routes show: the conversation's own step while one runs; else this sheet's last answer while the same
     * model, level and revision are shown; else the conversation's own failure or pending route (also after a
     * rotation) until the person puts it away or the selection moves on. A pending route the list now offers, and a
     * selected one (the chosen chip says it), show no words.
     */
    fun shown(models: ComposerModels): PhoneRouteStatus {
        if (!open) return held
        held = standing(models)
        return held
    }

    private fun standing(models: ComposerModels): PhoneRouteStatus {
        val status = models.routeStatus
        val now = RouteShownFor.of(models)
        val last = answer?.takeIf { it.second == now }?.first?.takeIf { it !is PhoneRouteStatus.Selected }
        val world = status.takeIf { it is PhoneRouteStatus.Failed || it is PhoneRouteStatus.Pending }
        val stands = world != null && world !== dismissed && current(world, now)
        return when {
            status is PhoneRouteStatus.Working -> status
            sending -> PhoneRouteStatus.Working(PhoneRouteStage.Checking)
            last != null -> unlessListed(last, models)
            stands && world != null -> unlessListed(world, models)
            else -> PhoneRouteStatus.Idle
        }
    }

    /** The conversation's status still belongs to what is shown: not seen yet, or seen for this same selection. */
    private fun current(status: PhoneRouteStatus, now: RouteShownFor): Boolean {
        val first = seen
        return first == null || first.first !== status || first.second == now
    }

    private fun unlessListed(status: PhoneRouteStatus, models: ComposerModels): PhoneRouteStatus {
        val listed =
            status is PhoneRouteStatus.Pending &&
                models.choices.any { it.providerId == OpenRouterRoutes.PROVIDER && it.modelId == status.catalogId }
        return if (listed) PhoneRouteStatus.Idle else status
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
