package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.engine.runtime.setup.SetupError
import io.github.eslamasabry.oc.feature.phonesetup.presentation.SystemKill

private val STEP_OTHER = Regex("[^a-z0-9_]")
private val CAMEL = Regex("([a-z0-9])([A-Z])")

/**
 * The keys of one `setup_step_failed` report: which component ([componentId]) and which kind of [error], never the
 * log or any text. [kill] is the closed kind when the phone closed the app (issue #138).
 */
internal fun setupFailureKeys(componentId: String?, error: SetupError?, kill: SystemKill?): Map<String, String> {
    // A start that names its kind is still reported under the word it had before the kind was kept.
    val kind =
        when (error) {
            is SetupError.StartStepFailed -> "CannotStart"
            else -> error?.let { it::class.simpleName } ?: "unknown"
        }
    return buildMap {
        put("step", (componentId ?: "unknown").lowercase().replace(STEP_OTHER, "_"))
        put("error", kind.replace(CAMEL, "$1_$2").lowercase())
        kill?.let { put("kill", it.kind) }
    }
}
