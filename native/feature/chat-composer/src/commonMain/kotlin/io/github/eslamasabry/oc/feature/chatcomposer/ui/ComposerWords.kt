package io.github.eslamasabry.oc.feature.chatcomposer.ui

import androidx.compose.runtime.Composable
import io.github.eslamasabry.oc.core.model.ModelEffort
import io.github.eslamasabry.oc.feature.chatcomposer.presentation.ComposerChip
import io.github.eslamasabry.oc.feature.chatcomposer.presentation.EffortWord
import io.github.eslamasabry.oc.feature.chatcomposer.presentation.ModelLabel
import io.github.eslamasabry.oc.ui.words.modelEffortWords
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.agentsModelLoading
import io.github.eslamasabry.oc.ui.words.res.chatNoModelSignedIn
import io.github.eslamasabry.oc.ui.words.res.modelNewBadge
import org.jetbrains.compose.resources.stringResource

/** The model chip's text: name, then effort as a word, then the "New" mark, joined with " · " (plan 09 §10.3). */
@Composable
internal fun modelChipWords(chip: ComposerChip.Model): String {
    val label = modelLabelWords(chip.label)
    // The model and its effort are said once, by the one formatter (a name that ends "(High)" says it already).
    val named =
        chip.effort?.let {
            val id = effortId(it)
            ModelEffort.label(label, id, modelEffortWords(id))
        } ?: label
    val parts = mutableListOf(named)
    if (chip.isNew) parts += stringResource(Res.string.modelNewBadge)
    return parts.joinToString(" · ")
}

@Composable
internal fun modelLabelWords(label: ModelLabel): String =
    when (label) {
        is ModelLabel.Named -> label.name
        // TODO(words): plan 09 §10.3 says "Loading…"; the closest existing key is used until :ui:words adds one.
        ModelLabel.Loading -> stringResource(Res.string.agentsModelLoading)
        ModelLabel.NoModelSignedIn -> stringResource(Res.string.chatNoModelSignedIn)
    }

private fun effortId(effort: EffortWord): String =
    when (effort) {
        EffortWord.Known.None -> "none"
        EffortWord.Known.Minimal -> "minimal"
        EffortWord.Known.Low -> "low"
        EffortWord.Known.Medium -> "medium"
        EffortWord.Known.High -> "high"
        EffortWord.Known.ExtraHigh -> "xhigh"
        EffortWord.Known.Max -> "max"
        is EffortWord.Other -> effort.raw
    }
