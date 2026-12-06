package io.github.eslamasabry.oc.feature.chat.forms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.engine.requests.forms.AnswerPhase
import io.github.eslamasabry.oc.engine.requests.forms.FieldKind
import io.github.eslamasabry.oc.engine.requests.forms.FieldSpec
import io.github.eslamasabry.oc.engine.requests.forms.FormEvaluation
import io.github.eslamasabry.oc.engine.requests.forms.FormRules
import io.github.eslamasabry.oc.engine.requests.forms.FormValue
import io.github.eslamasabry.oc.engine.requests.forms.PendingForm
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.design.type.TextTone
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.KitButton
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTextKind
import io.github.eslamasabry.oc.ui.kit.choice.KitChoiceMark
import io.github.eslamasabry.oc.ui.kit.choice.KitChoiceRow
import io.github.eslamasabry.oc.ui.kit.foundation.KitEnabled
import io.github.eslamasabry.oc.ui.kit.frame.kitFloatingPart
import io.github.eslamasabry.oc.ui.kit.icon.KitIcons
import io.github.eslamasabry.oc.ui.kit.input.KitField
import io.github.eslamasabry.oc.ui.kit.input.KitFieldKind
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirm
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirmKind
import io.github.eslamasabry.oc.ui.kit.modal.KitConfirmSpec
import io.github.eslamasabry.oc.ui.kit.modal.KitSheet
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHeight
import io.github.eslamasabry.oc.ui.kit.state.KitReceipt
import io.github.eslamasabry.oc.ui.kit.state.KitReceiptState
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
        KitSheet(
            visible = state.open,
            onDismissRequest = model::dismiss,
            title = title,
            height =
                if (FormRules.prefersFullHeight(form.spec)) KitSheetHeight.Full
                else KitSheetHeight.Content,
            draft = true,
        ) {
            if (form.spec.isQuestion) {
                QuestionFormSheetBody(form, title, state, model, onOpenLink)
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
    val values = state.draft.mapValues { (_, v) -> v.toKitValue() }.toImmutableMap()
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
            onChange = { field, value -> model.edit(field, value.toFormValue()) },
            onOpenLink = { field -> form.spec.fields.firstOrNull { it.key == field }?.url?.let(onOpenLink) },
            enabled = if (state.ready) KitEnabled.Enabled else KitEnabled.Disabled(notReady),
        )
    }
}

@Composable
private fun QuestionFormSheetBody(
    form: PendingForm,
    title: String,
    state: ChatFormUi,
    model: ChatFormsModel,
    onOpenLink: (String) -> Unit,
) {
    val evaluation = FormRules.evaluate(form.spec, state.draft)
    val activeFields = FormRules.visible(form.spec).filter { it.key in evaluation.active }
    val currentIndex = state.step.coerceIn(0, activeFields.lastIndex.coerceAtLeast(0))
    val currentField = activeFields.getOrNull(currentIndex)
    if (currentField == null) {
        OrdinaryFormSheetBody(form, title, state, model, onOpenLink)
        return
    }
    val isLast = currentIndex >= activeFields.lastIndex
    val invalid = stringResource(Res.string.stateFormInvalid)
    val notReady = stringResource(Res.string.stateFormRestoring)
    val blocked =
        when {
            !state.ready -> notReady
            !isLast && currentField.key in evaluation.problems -> invalid
            isLast && !evaluation.canSend -> invalid
            else -> null
        }
    val stepDescription =
        if (activeFields.size > 1) {
            stringResource(Res.string.activityQuestionProgress, currentIndex + 1, activeFields.size)
        } else {
            form.spec.description
        }
    val sendLabel =
        if (isLast) form.spec.submitLabel?.takeIf { it.isNotBlank() } ?: stringResource(Res.string.stateFormSend)
        else stringResource(Res.string.kitTourNext)
    val declineLabel =
        if (currentIndex > 0) stringResource(Res.string.kitTopBarBack)
        else stringResource(Res.string.stateFormDecline)
    val error =
        state.failure?.let { stringResource(Res.string.stateFormStorageFailed) }
            ?: (state.phase as? AnswerPhase.Refused)?.failure?.let { formFailure(it) }
    KitFormSheetBody(
        title = currentField.label,
        description = stepDescription,
        sendLabel = sendLabel,
        declineLabel = declineLabel,
        onSend = if (isLast) model::send else model::nextStep,
        onDecline = if (currentIndex > 0) model::previousStep else model::askDecline,
        blockedReason = blocked,
        error = error,
    ) {
        key(currentField.key) {
            QuestionStepField(form, currentField, state, evaluation, model, onOpenLink)
        }
    }
}

@Composable
private fun QuestionStepField(
    form: PendingForm,
    field: FieldSpec,
    state: ChatFormUi,
    evaluation: FormEvaluation,
    model: ChatFormsModel,
    onOpenLink: (String) -> Unit,
) {
    val invalid = stringResource(Res.string.stateFormInvalid)
    val notReady = stringResource(Res.string.stateFormRestoring)
    val enabled = if (state.ready) KitEnabled.Enabled else KitEnabled.Disabled(notReady)
    val fieldError = if (field.key in evaluation.problems) invalid else null
    Column(
        Modifier.fillMaxWidth().testTag("kit-form-${field.key}"),
        verticalArrangement = Arrangement.spacedBy(Space.S1.dp),
    ) {
        field.description?.let {
            KitText(it, role = TypeRole.Secondary, tone = TextTone.Secondary, kind = KitTextKind.Reading)
        }
        when {
            field.kind == FieldKind.Select && field.options.isNotEmpty() ->
                QuestionSelectField(form, field, state.draft[field.key], fieldError, enabled, model)
            field.kind == FieldKind.MultiSelect && field.options.isNotEmpty() ->
                QuestionMultiSelectField(form, field, state.draft[field.key], fieldError, enabled, model)
            else ->
                KitForm(
                    persistentListOf(kitFormFieldOf(field, evaluation, invalid)),
                    state.draft.mapValues { (_, v) -> v.toKitValue() }.toImmutableMap(),
                    onChange = { key, value -> model.edit(key, value.toFormValue()) },
                    onOpenLink = { key -> form.spec.fields.firstOrNull { it.key == key }?.url?.let(onOpenLink) },
                    enabled = enabled,
                )
        }
    }
}

@Composable
private fun QuestionSelectField(
    form: PendingForm,
    field: FieldSpec,
    value: FormValue?,
    error: String?,
    enabled: KitEnabled,
    model: ChatFormsModel,
) {
    val recommended = QuestionChoiceText.recommendedValues(form, field.key)
    val current = (value as? FormValue.Text)?.text
    val offered = field.options.any { it.value == current }
    val ownOn = field.custom && current != null && !offered
    val recTag = stringResource(Res.string.kitChoiceRecommended)
    field.options.forEach { option ->
        val (cleanLabel, isRecommended) = QuestionChoiceText.display(option.label, option.value in recommended)
        KitChoiceRow(
            title = cleanLabel,
            selected = option.value == current,
            supporting = option.description,
            mark = KitChoiceMark.Radio,
            tag = if (isRecommended) recTag else null,
            enabled = enabled,
            onClick = { model.chooseQuestionOption(field.key, option.value) },
        )
    }
    if (field.custom) {
        val ownLabel = stringResource(Res.string.stateFormOther)
        KitChoiceRow(
            title = ownLabel,
            selected = ownOn,
            mark = KitChoiceMark.Radio,
            enabled = enabled,
            onClick = { if (!ownOn) model.edit(field.key, FormValue.Text("")) },
        )
        if (ownOn) {
            QuestionOwnWords(field.key, ownLabel, current.orEmpty(), enabled) {
                model.edit(field.key, FormValue.Text(it))
            }
        }
    }
    error?.let { KitText(it, role = TypeRole.Secondary, tone = TextTone.Primary, kind = KitTextKind.Frame) }
}

@Composable
private fun QuestionMultiSelectField(
    form: PendingForm,
    field: FieldSpec,
    value: FormValue?,
    error: String?,
    enabled: KitEnabled,
    model: ChatFormsModel,
) {
    val recommended = QuestionChoiceText.recommendedValues(form, field.key)
    val chosen = (value as? FormValue.Choices)?.values.orEmpty()
    val offeredValues = field.options.map { it.value }
    val own = chosen.firstOrNull { it !in offeredValues }
    val recTag = stringResource(Res.string.kitChoiceRecommended)
    fun emit(picked: List<String>, ownWords: String?) {
        val trimmed = ownWords?.trim()?.takeIf { it.isNotEmpty() }
        val ordered = offeredValues.filter { it in picked } + listOfNotNull(trimmed)
        model.edit(field.key, FormValue.Choices(ordered.toImmutableList()))
    }
    field.options.forEach { option ->
        val on = option.value in chosen
        val (cleanLabel, isRecommended) = QuestionChoiceText.display(option.label, option.value in recommended)
        KitChoiceRow(
            title = cleanLabel,
            selected = on,
            supporting = option.description,
            mark = KitChoiceMark.Check,
            tag = if (isRecommended) recTag else null,
            enabled = enabled,
            onClick = { emit(if (on) chosen - option.value else chosen + option.value, own) },
        )
    }
    if (field.custom) {
        val ownLabel = stringResource(Res.string.stateFormOther)
        QuestionOwnWords(field.key, ownLabel, own.orEmpty(), enabled) { words ->
            emit(chosen.filter { it in offeredValues }, words)
        }
    }
    error?.let { KitText(it, role = TypeRole.Secondary, tone = TextTone.Primary, kind = KitTextKind.Frame) }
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

private object QuestionChoiceText {
    private val PREFIX = Regex("^\\s*\\(\\s*recommended\\s*\\)\\s*", RegexOption.IGNORE_CASE)
    private val SUFFIX = Regex("\\s*\\(\\s*recommended\\s*\\)\\s*$", RegexOption.IGNORE_CASE)

    fun recommendedValues(form: PendingForm, key: String): Set<String> {
        val rawField = form.wire.fields.firstOrNull { it.key == key }?.raw ?: return emptySet()
        val rawOptions = rawField["options"] as? JsonArray ?: return emptySet()
        return rawOptions
            .mapNotNull { option ->
                val obj = option as? JsonObject ?: return@mapNotNull null
                val rec = (obj["recommended"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true
                val value = (obj["value"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (rec) value else null
            }
            .toSet()
    }

    fun display(label: String, rawRecommended: Boolean): Pair<String, Boolean> {
        val marked = rawRecommended || PREFIX.containsMatchIn(label) || SUFFIX.containsMatchIn(label)
        val cleaned = label.replace(PREFIX, "").replace(SUFFIX, "").trim()
        return cleaned.ifEmpty { label.trim() } to marked
    }
}

private fun FormValue.toKitValue(): KitFormValue =
    when (this) {
        is FormValue.Text -> KitFormValue.Text(text)
        is FormValue.Number -> KitFormValue.Text(value.toString())
        is FormValue.Toggle -> KitFormValue.Toggle(on)
        is FormValue.Choices -> KitFormValue.Choices(values)
    }

private fun KitFormValue.toFormValue(): FormValue =
    when (this) {
        is KitFormValue.Text -> FormValue.Text(text)
        is KitFormValue.Toggle -> FormValue.Toggle(on)
        is KitFormValue.Choices -> FormValue.Choices(values)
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
