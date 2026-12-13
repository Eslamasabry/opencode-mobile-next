package io.github.eslamasabry.oc.ui.words

import androidx.compose.runtime.Composable
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.modelEffortExtraHigh
import io.github.eslamasabry.oc.ui.words.res.modelEffortHigh
import io.github.eslamasabry.oc.ui.words.res.modelEffortLow
import io.github.eslamasabry.oc.ui.words.res.modelEffortMax
import io.github.eslamasabry.oc.ui.words.res.modelEffortMedium
import io.github.eslamasabry.oc.ui.words.res.modelEffortMinimal
import io.github.eslamasabry.oc.ui.words.res.modelEffortNone
import io.github.eslamasabry.oc.ui.words.res.modelEffortPersistent
import io.github.eslamasabry.oc.ui.words.res.modelEffortUltra
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A thinking-effort id as people read it in the app's language ("Extra high" for `xhigh`, "Ultra" for `ultra`,
 * "Persistent" for `persistent`). Known ids match after trim and lowercase; any unknown id is returned verbatim.
 */
@Composable
public fun modelEffortWords(id: String): String =
    modelEffortResource(id)?.let { stringResource(it) } ?: id

private fun modelEffortResource(id: String): StringResource? =
    when (id.trim().lowercase()) {
        "none" -> Res.string.modelEffortNone
        "minimal" -> Res.string.modelEffortMinimal
        "low" -> Res.string.modelEffortLow
        "medium" -> Res.string.modelEffortMedium
        "high" -> Res.string.modelEffortHigh
        "xhigh" -> Res.string.modelEffortExtraHigh
        "max" -> Res.string.modelEffortMax
        "ultra" -> Res.string.modelEffortUltra
        "persistent" -> Res.string.modelEffortPersistent
        else -> null
    }
