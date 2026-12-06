package io.github.eslamasabry.oc.feature.chat.forms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.engine.requests.forms.AnswerPhase
import io.github.eslamasabry.oc.engine.requests.forms.FieldKind
import io.github.eslamasabry.oc.engine.requests.forms.FieldProblem
import io.github.eslamasabry.oc.engine.requests.forms.FieldSpec
import io.github.eslamasabry.oc.engine.requests.forms.FormEvaluation
import io.github.eslamasabry.oc.engine.requests.forms.FormRules
import io.github.eslamasabry.oc.engine.requests.forms.FormValue
import io.github.eslamasabry.oc.engine.requests.forms.PendingForm
import io.github.eslamasabry.oc.ui.design.generated.FlutterKitTokens
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.design.tokens.Tokens
import io.github.eslamasabry.oc.ui.design.type.TextTone
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.KitButton
import io.github.eslamasabry.oc.ui.kit.KitButtonRole
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTextKind
import io.github.eslamasabry.oc.ui.kit.foundation.KitEnabled
import io.github.eslamasabry.oc.ui.kit.frame.kitFloatingPart
import io.github.eslamasabry.oc.ui.kit.frame.kitPageScrollState
import io.github.eslamasabry.oc.ui.kit.icon.KitIcons
import io.github.eslamasabry.oc.ui.kit.input.KitField
import io.github.eslamasabry.oc.ui.kit.input.KitFieldKind
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirm
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirmKind
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirmSpec
import io.github.eslamasabry.oc.ui.kit.modal.KitSheet
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHeight
import io.github.eslamasabry.oc.ui.kit.row.KitRow
import io.github.eslamasabry.oc.ui.kit.row.KitRowGroup
import io.github.eslamasabry.oc.ui.kit.state.KitErrorNotice
import io.github.eslamasabry.oc.ui.kit.state.KitReceipt
import io.github.eslamasabry.oc.ui.kit.state.KitReceiptState
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTokens
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitWindow
import io.github.eslamasabry.oc.ui.kit.wait.KitWaitKind
import io.github.eslamasabry.oc.ui.kit.wait.KitWaitMarkHere
import io.github.eslamasabry.oc.ui.kitchat.form.KitForm
import io.github.eslamasabry.oc.ui.kitchat.form.KitFormCard
import io.github.eslamasabry.oc.ui.kitchat.form.KitFormField
import io.github.eslamasabry.oc.ui.kitchat.form.KitFormFieldKind
import io.github.eslamasabry.oc.ui.kitchat.form.KitFormOption
import io.github.eslamasabry.oc.ui.kitchat.form.KitFormSheetBody
import io.github.eslamasabry.oc.ui.kitchat.form.KitFormValue
import io.github.eslamasabry.oc.ui.words.res.*
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.jetbrains.compose.resources.stringResource

/**
 * Visible Answer opens the kit's sheet; requests never open a modal or move focus by themselves.
 */
@Composable
public fun ChatFormSlot(
    state: ChatFormUi,
    model: ChatFormsModel,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val form = state.form
    if (form == null) {
        if (state.notice != null)
            Row(
                modifier.fillMaxWidth().kitFloatingPart(Space.S3.dp),
                horizontalArrangement = Arrangement.spacedBy(Space.S2.dp),
            ) {
                KitReceipt(KitReceiptState.AnsweredElsewhere())
                KitButton(
                    stringResource(Res.string.stateFormDismiss),
                    onClick = model::acknowledgeNotice,
                )
            }
        return
    }
    val title = form.spec.title.ifBlank { stringResource(Res.string.stateFormTitle) }
    val phase = state.phase
    key(form.id, form.spec.revision) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.S2.dp)) {
            when (phase) {
                is AnswerPhase.Held ->
                    Row(
                        Modifier.kitFloatingPart(Space.S3.dp),
                        horizontalArrangement = Arrangement.spacedBy(Space.S2.dp),
                    ) {
                        KitText(
                            stringResource(Res.string.stateFormHeld),
                            Modifier.weight(1f),
                            role = TypeRole.Body,
                        )
                        KitButton(
                            stringResource(Res.string.stateFormUndo),
                            onClick = { model.undo(form.id, form.spec.revision) },
                        )
                    }
                is AnswerPhase.Sending ->
                    Row(
                        Modifier.kitFloatingPart(Space.S3.dp),
                        horizontalArrangement = Arrangement.spacedBy(Space.S2.dp),
                    ) {
                        KitText(title, Modifier.weight(1f), role = TypeRole.Body)
                        if (phase.slow)
                            KitText(
                                stringResource(Res.string.stateFormUncertain),
                                role = TypeRole.Secondary,
                            )
                        else KitWaitMarkHere(KitWaitKind.Sending) { KitReceipt(KitReceiptState.Sending) }
                    }
                else ->
                    KitFormCard(
                        title = title,
                        summary = form.spec.description,
                        answerLabel = stringResource(Res.string.stateFormAnswer),
                        onAnswer = { model.open(form.id, form.spec.revision) },
                        error = (phase as? AnswerPhase.Refused)?.failure?.let { formFailure(it) },
                    )
            }
        }
        val questionSheet = form.spec.isQuestion
        val header =
            if (questionSheet) QuestionSheetHeight.header(form, state, title)
            else title to null
        KitSheet(
            visible = state.open,
            onDismissRequest = model::dismiss,
            title = header.first,
            subtitle = header.second,
            height =
                if (!questionSheet && FormRules.prefersFullHeight(form.spec)) KitSheetHeight.Full
                else KitSheetHeight.Content,
            draft = true,
        ) {
            if (questionSheet) {
                QuestionFormSheetBody(QuestionSheetInput(form, title, state, model), onOpenLink)
            } else {
                OrdinaryFormSheetBody(form, title, state, model, onOpenLink)
            }
        }
        KitConfirm(
            spec =
                if (state.confirmDecline)
                    KitConfirmSpec(
                        title = stringResource(Res.string.stateFormDeclineTitle),
                        body = stringResource(Res.string.stateFormDeclineBody),
                        confirmLabel = stringResource(Res.string.stateFormDecline),
                        kind = KitConfirmKind.Destructive,
                        icon = KitIcons.close,
                        cancelLabel = stringResource(Res.string.stateFormKeepEditing),
                    )
                else null,
            onConfirm = model::confirmDecline,
            onCancel = model::cancelDecline,
        )
    }
}

@Composable
private fun OrdinaryFormSheetBody(
    form: PendingForm,
    title: String,
    state: ChatFormUi,
    model: ChatFormsModel,
    onOpenLink: (String) -> Unit,
) {
    val evaluation = FormRules.evaluate(form.spec, state.draft)
    val invalid = stringResource(Res.string.stateFormInvalid)
    val fields = FormRules.visible(form.spec).map { kitFormFieldOf(it, evaluation, invalid) }.toImmutableList()
    val values = state.draft.mapValues { (_, v) -> QuestionChoiceText.toKitValue(v) }.toImmutableMap()
    val notReady = stringResource(Res.string.stateFormRestoring)
    val error =
        state.failure?.let { stringResource(Res.string.stateFormStorageFailed) }
            ?: (state.phase as? AnswerPhase.Refused)?.failure?.let { formFailure(it) }
    KitFormSheetBody(
        title = title,
        description = form.spec.description,
        sendLabel = form.spec.submitLabel?.takeIf { it.isNotBlank() } ?: stringResource(Res.string.stateFormSend),
        declineLabel = stringResource(Res.string.stateFormDecline),
        onSend = model::send,
        onDecline = model::askDecline,
        blockedReason = if (!state.ready) notReady else if (!evaluation.canSend) invalid else null,
        error = error,
    ) {
        KitForm(
            fields,
            values,
            onChange = { field, value -> model.edit(field, QuestionChoiceText.toFormValue(value)) },
            onOpenLink = { field -> form.spec.fields.firstOrNull { it.key == field }?.url?.let(onOpenLink) },
            enabled = if (state.ready) KitEnabled.Enabled else KitEnabled.Disabled(notReady),
        )
    }
}

private data class QuestionSheetInput(
    val form: PendingForm,
    val title: String,
    val state: ChatFormUi,
    val model: ChatFormsModel,
)

private data class QuestionStepContext(
    val form: PendingForm,
    val field: FieldSpec,
    val state: ChatFormUi,
    val evaluation: FormEvaluation,
    val model: ChatFormsModel,
)

private data class QuestionFooterState(
    val sendLabel: String,
    val declineLabel: String,
    val blocked: String?,
    val error: String?,
    val onSend: () -> Unit,
    val onDecline: () -> Unit,
)

private data class QuestionBlockedCopy(
    val notReady: String,
    val chooseOne: String,
    val enterAnswer: String,
    val answerEvery: String,
    val invalid: String,
)

@Composable
private fun QuestionFormSheetBody(
    input: QuestionSheetInput,
    onOpenLink: (String) -> Unit,
) {
    val form = input.form
    val state = input.state
    val model = input.model
    val evaluation = FormRules.evaluate(form.spec, state.draft)
    val activeFields = FormRules.visible(form.spec).filter { it.key in evaluation.active }
    val currentIndex = state.step.coerceIn(0, activeFields.lastIndex.coerceAtLeast(0))
    val currentField = activeFields.getOrNull(currentIndex)
    if (currentField == null) {
        OrdinaryFormSheetBody(form, input.title, state, model, onOpenLink)
        return
    }
    val stepCtx = QuestionStepContext(form, currentField, state, evaluation, model)
    val bodyHeight =
        QuestionSheetHeight.steadyBodyHeight(
            form = form,
            windowWidthDp = LocalKitWindow.current.widthDp,
            windowHeightDp = LocalKitWindow.current.heightDp,
            fontScale = LocalDensity.current.fontScale,
            tokens = LocalKitTokens.current,
        )
    Column(Modifier.fillMaxWidth().height(bodyHeight)) {
        key(currentField.key) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(kitPageScrollState()),
                verticalArrangement = Arrangement.spacedBy(Space.S2.dp),
            ) {
                QuestionStepField(stepCtx, onOpenLink)
            }
        }
        QuestionStepFooter(QuestionChoiceText.footerState(stepCtx, currentIndex, activeFields.lastIndex))
    }
}

@Composable
private fun QuestionStepFooter(footer: QuestionFooterState) {
    Column(
        Modifier.fillMaxWidth().padding(top = Space.S2.dp),
        verticalArrangement = Arrangement.spacedBy(Space.S2.dp),
    ) {
        footer.error?.let { KitErrorNotice(it) }
        footer.blocked?.let {
            KitText(
                it,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                role = TypeRole.Secondary,
                tone = TextTone.Secondary,
                kind = KitTextKind.Frame,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S2.dp), verticalAlignment = Alignment.CenterVertically) {
            KitButton(
                label = footer.declineLabel,
                onClick = footer.onDecline,
                modifier = Modifier.weight(1f),
                role = KitButtonRole.Tertiary,
            )
            KitButton(
                label = footer.sendLabel,
                onClick = footer.onSend,
                modifier = Modifier.weight(1f),
                enabled = footer.blocked?.let { KitEnabled.Disabled(it) } ?: KitEnabled.Enabled,
            )
        }
    }
}

@Composable
private fun QuestionStepField(ctx: QuestionStepContext, onOpenLink: (String) -> Unit) {
    val invalid = stringResource(Res.string.stateFormInvalid)
    val notReady = stringResource(Res.string.stateFormRestoring)
    val enabled = if (ctx.state.ready) KitEnabled.Enabled else KitEnabled.Disabled(notReady)
    Column(
        Modifier.fillMaxWidth().testTag("kit-form-${ctx.field.key}"),
        verticalArrangement = Arrangement.spacedBy(Space.S2.dp),
    ) {
        ctx.field.description?.let {
            KitText(it, role = TypeRole.Secondary, tone = TextTone.Secondary, kind = KitTextKind.Reading)
        }
        when {
            ctx.field.kind == FieldKind.Select && ctx.field.options.isNotEmpty() ->
                QuestionSelectField(ctx, enabled)
            ctx.field.kind == FieldKind.MultiSelect && ctx.field.options.isNotEmpty() ->
                QuestionMultiSelectField(ctx, enabled)
            else -> {
                val baseField = kitFormFieldOf(ctx.field, ctx.evaluation, invalid)
                val problem = ctx.evaluation.problems[ctx.field.key]
                val formField =
                    if (problem != null && QuestionChoiceText.isMissingAnswer(problem)) baseField.copy(error = null)
                    else baseField
                KitForm(
                    persistentListOf(formField),
                    ctx.state.draft.mapValues { (_, v) -> QuestionChoiceText.toKitValue(v) }.toImmutableMap(),
                    onChange = { key, value -> ctx.model.edit(key, QuestionChoiceText.toFormValue(value)) },
                    onOpenLink = { key -> ctx.form.spec.fields.firstOrNull { it.key == key }?.url?.let(onOpenLink) },
                    enabled = enabled,
                )
            }
        }
    }
}

@Composable
private fun QuestionSelectField(ctx: QuestionStepContext, enabled: KitEnabled) {
    val field = ctx.field
    val recommended = QuestionChoiceText.recommendedValues(ctx.form, field.key)
    val current = (ctx.state.draft[field.key] as? FormValue.Text)?.text
    val offered = field.options.any { it.value == current }
    val ownOn = field.custom && current != null && !offered
    val recTag = stringResource(Res.string.kitChoiceRecommended)
    KitRowGroup {
        field.options.forEach { option ->
            val (cleanLabel, isRecommended) = QuestionChoiceText.display(option.label, option.value in recommended)
            val picked = option.value == current
            val supporting = QuestionChoiceText.supporting(option.description, isRecommended, recTag)
            KitRow(
                title = cleanLabel,
                modifier = Modifier.semantics { selected = picked },
                supporting = supporting,
                titleMaxLines = QuestionSheetHeight.MAX_OPTION_LINES,
                enabled = enabled.isEnabled,
                disabledReason = enabled.reason,
                selected = picked,
                onClick = { ctx.model.chooseQuestionOption(field.key, option.value) },
            )
        }
        if (field.custom) {
            KitRow(
                title = stringResource(Res.string.stateFormOther),
                modifier = Modifier.semantics { selected = ownOn },
                enabled = enabled.isEnabled,
                disabledReason = enabled.reason,
                selected = ownOn,
                onClick = { if (!ownOn) ctx.model.edit(field.key, FormValue.Text("")) },
            )
        }
    }
    if (ownOn) {
        val fieldLabel = stringResource(Res.string.chatRequestOtherField)
        QuestionOwnWords(field.key, fieldLabel, current.orEmpty(), enabled) {
            ctx.model.edit(field.key, FormValue.Text(it))
        }
    }
}

@Composable
private fun QuestionMultiSelectField(ctx: QuestionStepContext, enabled: KitEnabled) {
    val field = ctx.field
    val recommended = QuestionChoiceText.recommendedValues(ctx.form, field.key)
    val chosen = (ctx.state.draft[field.key] as? FormValue.Choices)?.values.orEmpty()
    val offeredValues = field.options.map { it.value }
    val own = chosen.firstOrNull { it !in offeredValues }
    val recTag = stringResource(Res.string.kitChoiceRecommended)
    fun emit(picked: List<String>, ownWords: String?) {
        val trimmed = ownWords?.trim()?.takeIf { it.isNotEmpty() }
        val ordered = offeredValues.filter { it in picked } + listOfNotNull(trimmed)
        ctx.model.edit(field.key, FormValue.Choices(ordered.toImmutableList()))
    }
    KitRowGroup {
        field.options.forEach { option ->
            val on = option.value in chosen
            val (cleanLabel, isRecommended) = QuestionChoiceText.display(option.label, option.value in recommended)
            val supporting = QuestionChoiceText.supporting(option.description, isRecommended, recTag)
            KitRow(
                title = cleanLabel,
                modifier = Modifier.semantics { selected = on },
                supporting = supporting,
                titleMaxLines = QuestionSheetHeight.MAX_OPTION_LINES,
                enabled = enabled.isEnabled,
                disabledReason = enabled.reason,
                selected = on,
                onClick = { emit(if (on) chosen - option.value else chosen + option.value, own) },
            )
        }
    }
    if (field.custom) {
        val fieldLabel = stringResource(Res.string.chatRequestOtherField)
        QuestionOwnWords(field.key, fieldLabel, own.orEmpty(), enabled) { words ->
            emit(chosen.filter { it in offeredValues }, words)
        }
    }
}

@Composable
private fun QuestionOwnWords(
    fieldKey: String,
    label: String,
    initial: String,
    enabled: KitEnabled,
    onWords: (String) -> Unit,
) {
    val fieldState = rememberTextFieldState(initial)
    val report by rememberUpdatedState(onWords)
    LaunchedEffect(fieldState) {
        var last = fieldState.text.toString()
        snapshotFlow { fieldState.text.toString() }.collect { now ->
            if (now != last) {
                last = now
                report(now)
            }
        }
    }
    KitField(
        state = fieldState,
        label = label,
        modifier = Modifier.padding(start = Space.S2.dp).testTag("kit-form-$fieldKey-own"),
        kind = KitFieldKind.Text,
        enabled = enabled,
    )
}

@Composable
private fun kitFormFieldOf(
    field: FieldSpec,
    evaluation: FormEvaluation,
    invalid: String,
): KitFormField =
    KitFormField(
        key = field.key,
        label = field.label,
        kind = KitFormFieldKind.valueOf(field.kind.name),
        description = field.description,
        placeholder = field.placeholder,
        options = field.options.map { KitFormOption(it.value, it.label, it.description) }.toImmutableList(),
        active = field.key in evaluation.active,
        sensitive = FormRules.isSensitive(field),
        error = if (field.key in evaluation.problems) invalid else null,
        maxLength = field.maxLength,
        ownLabel = if (field.custom) stringResource(Res.string.stateFormOther) else null,
        linkLabel = if (field.url != null) stringResource(Res.string.stateFormOpenLink) else null,
    )

private object QuestionSheetHeight {
    const val MAX_OPTION_LINES = 3
    private const val MAX_DESC_LINES = 2
    private const val SHEET_MAX_DP = 640f
    private const val SHEET_SHARE = 0.9f
    private const val FRAME_CAP = 1.3f
    private const val ROW_END_RESERVE_DP = 32f
    private const val MIN_TEXT_WIDTH_DP = 160f
    private const val MIN_OPTION_TEXT_WIDTH_DP = 120f
    private const val FOOTER_HINT_DP = 22f
    private const val FOOTER_GAP_DP = 24f
    private const val HEADER_FIXED_DP = 76f
    private const val HEADER_LINE_DP = 32f
    private const val HEADER_SUBTITLE_DP = 24f
    private const val HEADER_CHAR_DP = 12f
    private const val HEADER_CLOSE_DP = 56f
    private const val MIN_BODY_DP = 220f
    private const val NON_CHOICE_BODY_DP = 120f
    private const val TITLE_CHAR_DP = 8.4f
    private const val TITLE_LINE_DP = 22f
    private const val DESC_CHAR_DP = 7.2f
    private const val DESC_LINE_DP = 20f
    private const val ROW_VERTICAL_PAD_DP = 16f
    private const val MULTI_OWN_WORDS_DP = 84f
    private const val FIELD_DESC_LINE_DP = 24f
    private const val FIELD_DESC_GAP_DP = 8f

    @Composable
    fun header(form: PendingForm, state: ChatFormUi, fallbackTitle: String): Pair<String, String?> {
        val evaluation = FormRules.evaluate(form.spec, state.draft)
        val activeFields = FormRules.visible(form.spec).filter { it.key in evaluation.active }
        val currentIndex = state.step.coerceIn(0, activeFields.lastIndex.coerceAtLeast(0))
        val currentField = activeFields.getOrNull(currentIndex)
        val title = currentField?.label?.takeIf { it.isNotBlank() } ?: fallbackTitle
        val subtitle =
            when {
                currentField == null -> null
                activeFields.size > 1 ->
                    stringResource(Res.string.activityQuestionProgress, currentIndex + 1, activeFields.size)
                else -> form.spec.description
            }
        return title to subtitle
    }

    fun steadyBodyHeight(
        form: PendingForm,
        windowWidthDp: Float,
        windowHeightDp: Float,
        fontScale: Float,
        tokens: Tokens,
    ): Dp {
        val sheetW = minOf(windowWidthDp, SHEET_MAX_DP)
        val textW = (sheetW - 2f * FlutterKitTokens.RAIL - ROW_END_RESERVE_DP).coerceAtLeast(MIN_TEXT_WIDTH_DP)
        val tallest =
            FormRules.visible(form.spec).maxOfOrNull { field ->
                fieldHeight(form, field, textW, fontScale, tokens)
            } ?: tokens.rowHeightOne.toFloat()
        val frameScale = minOf(fontScale, FRAME_CAP)
        val footerDp = (FOOTER_HINT_DP + tokens.buttonHeight + FOOTER_GAP_DP) * frameScale
        val headerW = (sheetW - 2f * FlutterKitTokens.RAIL - HEADER_CLOSE_DP).coerceAtLeast(MIN_OPTION_TEXT_WIDTH_DP)
        val longestPrompt = FormRules.visible(form.spec).maxOfOrNull { it.label.length } ?: 0
        val headerLines = ((longestPrompt * HEADER_CHAR_DP * frameScale + headerW - 1f) / headerW)
            .toInt()
            .coerceIn(1, MAX_OPTION_LINES)
        val headerDp = HEADER_FIXED_DP + (headerLines * HEADER_LINE_DP + HEADER_SUBTITLE_DP) * frameScale
        val maxBody = (windowHeightDp * SHEET_SHARE - headerDp).coerceAtLeast(MIN_BODY_DP)
        return minOf(tallest + footerDp, maxBody).dp
    }

    private fun fieldHeight(
        form: PendingForm,
        field: FieldSpec,
        textW: Float,
        scale: Float,
        tokens: Tokens,
    ): Float {
        val isChoice =
            (field.kind == FieldKind.Select || field.kind == FieldKind.MultiSelect) && field.options.isNotEmpty()
        if (!isChoice) return NON_CHOICE_BODY_DP * scale
        val recommended = QuestionChoiceText.recommendedValues(form, field.key)
        val minOne = tokens.rowHeightOne.toFloat()
        val minTwo = tokens.rowHeightTwo.toFloat()
        val rows =
            field.options.sumOf { option ->
                val (clean, isRec) = QuestionChoiceText.display(option.label, option.value in recommended)
                val lines = ((clean.length * TITLE_CHAR_DP * scale + textW - 1f) / textW)
                    .toInt()
                    .coerceIn(1, MAX_OPTION_LINES)
                val desc = option.description
                val descLines =
                    when {
                        desc != null ->
                            ((desc.length * DESC_CHAR_DP * scale + textW - 1f) / textW)
                                .toInt()
                                .coerceIn(1, MAX_DESC_LINES)
                        isRec -> 1
                        else -> 0
                    }
                val minH = if (descLines > 0) minTwo else minOne
                maxOf(minH, lines * TITLE_LINE_DP * scale + descLines * DESC_LINE_DP * scale + ROW_VERTICAL_PAD_DP)
                    .toDouble()
            }.toFloat()
        val customH =
            when {
                !field.custom -> 0f
                field.kind == FieldKind.MultiSelect -> MULTI_OWN_WORDS_DP * scale
                else -> minOne
            }
        val descH = if (field.description != null) FIELD_DESC_LINE_DP * scale + FIELD_DESC_GAP_DP else 0f
        return rows + customH + descH
    }
}

private object QuestionChoiceText {
    private val PREFIX = Regex("^\\s*\\(\\s*recommended\\s*\\)\\s*", RegexOption.IGNORE_CASE)
    private val SUFFIX = Regex("\\s*\\(\\s*recommended\\s*\\)\\s*$", RegexOption.IGNORE_CASE)

    @Composable
    fun footerState(ctx: QuestionStepContext, currentIndex: Int, lastIndex: Int): QuestionFooterState {
        val isLast = currentIndex >= lastIndex
        val copy =
            QuestionBlockedCopy(
                notReady = stringResource(Res.string.stateFormRestoring),
                chooseOne = stringResource(Res.string.kitRequestChooseOneReason),
                enterAnswer = stringResource(Res.string.monitor40Required),
                answerEvery = stringResource(Res.string.activityAnswerEveryQuestion),
                invalid = stringResource(Res.string.stateFormInvalid),
            )
        val blocked = blockedReason(ctx, isLast, copy)
        val submit = ctx.form.spec.submitLabel?.takeIf { it.isNotBlank() }
        val sendLabel =
            if (isLast) submit ?: stringResource(Res.string.stateFormSend)
            else stringResource(Res.string.kitTourNext)
        val declineLabel =
            if (currentIndex > 0) stringResource(Res.string.kitTopBarBack)
            else stringResource(Res.string.stateFormDecline)
        val error =
            ctx.state.failure?.let { stringResource(Res.string.stateFormStorageFailed) }
                ?: (ctx.state.phase as? AnswerPhase.Refused)?.failure?.let { formFailure(it) }
        return QuestionFooterState(
            sendLabel = sendLabel,
            declineLabel = declineLabel,
            blocked = blocked,
            error = error,
            onSend = if (isLast) ctx.model::send else ctx.model::nextStep,
            onDecline = if (currentIndex > 0) ctx.model::previousStep else ctx.model::askDecline,
        )
    }

    fun blockedReason(ctx: QuestionStepContext, isLast: Boolean, copy: QuestionBlockedCopy): String? {
        if (!ctx.state.ready) return copy.notReady
        val currentProblem = ctx.evaluation.problems[ctx.field.key]
        return when {
            currentProblem != null -> problemMessage(ctx, currentProblem, copy)
            isLast && !ctx.evaluation.canSend ->
                if (ctx.evaluation.problems.values.all(::isMissingAnswer)) copy.answerEvery else copy.invalid
            else -> null
        }
    }

    private fun problemMessage(ctx: QuestionStepContext, problem: FieldProblem, copy: QuestionBlockedCopy): String {
        if (!isMissingAnswer(problem)) return copy.invalid
        val field = ctx.field
        val hasChoices =
            (field.kind == FieldKind.Select || field.kind == FieldKind.MultiSelect) && field.options.isNotEmpty()
        val currentText = (ctx.state.draft[field.key] as? FormValue.Text)?.text
        val ownOpen =
            field.kind == FieldKind.Select && field.custom && currentText != null &&
                field.options.none { it.value == currentText }
        return if (hasChoices && !ownOpen) copy.chooseOne else copy.enterAnswer
    }

    fun isMissingAnswer(problem: FieldProblem): Boolean =
        problem is FieldProblem.Required || problem is FieldProblem.TooFewItems

    fun recommendedValues(form: PendingForm, key: String): Set<String> =
        (form.wire.fields.firstOrNull { it.key == key }?.raw?.get("options") as? JsonArray)
            .orEmpty()
            .mapNotNull { option ->
                val obj = option as? JsonObject
                val rec = (obj?.get("recommended") as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true
                if (rec) (obj?.get("value") as? JsonPrimitive)?.takeIf { it.isString }?.content else null
            }
            .toSet()

    fun display(label: String, rawRecommended: Boolean): Pair<String, Boolean> {
        val marked = rawRecommended || PREFIX.containsMatchIn(label) || SUFFIX.containsMatchIn(label)
        val cleaned = label.replace(PREFIX, "").replace(SUFFIX, "").trim()
        return cleaned.ifEmpty { label.trim() } to marked
    }

    fun supporting(description: String?, isRecommended: Boolean, recTag: String): String? =
        when {
            isRecommended && !description.isNullOrBlank() -> "$recTag · $description"
            isRecommended -> recTag
            else -> description
        }

    fun toKitValue(value: FormValue): KitFormValue =
        when (value) {
            is FormValue.Text -> KitFormValue.Text(value.text)
            is FormValue.Number -> KitFormValue.Text(value.value.toString())
            is FormValue.Toggle -> KitFormValue.Toggle(value.on)
            is FormValue.Choices -> KitFormValue.Choices(value.values)
        }

    fun toFormValue(value: KitFormValue): FormValue =
        when (value) {
            is KitFormValue.Text -> FormValue.Text(value.text)
            is KitFormValue.Toggle -> FormValue.Toggle(value.on)
            is KitFormValue.Choices -> FormValue.Choices(value.values)
        }
}

@Composable
private fun formFailure(failure: Failure): String =
    stringResource(
        when {
            failure is Failure.Refused && failure.reason == RefusalReason.DispatchUncertain ->
                Res.string.stateFormUncertain
            failure is Failure.Refused && failure.reason == RefusalReason.StaleScope ->
                Res.string.stateFormChanged
            else -> Res.string.stateFormNotAccepted
        }
    )
