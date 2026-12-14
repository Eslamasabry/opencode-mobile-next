package io.github.eslamasabry.oc.feature.chat.world

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.model.ModelRef

/**
 * ROUTE-04: whether the model choice a conversation's session holds may be sent as it is. An explicit OpenRouter
 * choice the list no longer offers, offers disabled, or offers without the chosen thinking level is never swapped for
 * a sibling route or sent with its level dropped: the chat says so and waits for a fresh list or a valid pick.
 * Other providers keep [ModelFallback]'s named replacement.
 */
internal object RestoredModelChoice {
    private const val OPENROUTER = "openrouter"

    sealed interface Verdict {
        /** Sendable as it is, or not an OpenRouter choice at all (the ordinary rules apply). */
        data object Usable : Verdict

        /** The list is still empty (a server filling it after start): nothing is judged yet, the intent stays. */
        data object Warming : Verdict

        data class Blocked(val route: BlockedRoute) : Verdict
    }

    fun judge(model: ModelRef?, variant: String, choices: List<ComposerModel>): Verdict {
        val route = model?.takeIf { it.providerId.equals(OPENROUTER, ignoreCase = true) } ?: return Verdict.Usable
        val listed = choices.firstOrNull { it.providerId == route.providerId && it.modelId == route.modelId }
        val level = level(variant)
        val usable = listed != null && listed.enabled && (level.isEmpty() || level in listed.variants)
        return when {
            choices.isEmpty() -> Verdict.Warming
            usable -> Verdict.Usable
            else -> Verdict.Blocked(BlockedRoute(route, variant.trim()))
        }
    }

    /** A thinking level as the server holds it; "default" is none (B-STATE-112). */
    fun level(variant: String): String = variant.trim().let { if (it == "default") "" else it }
}

/** An explicit OpenRouter choice that must not be sent until the list offers it again or another is picked. */
internal data class BlockedRoute(val model: ModelRef, val variant: String) {
    /** The same refusal a pick of a stale model gets: its words already exist, with a way to choose again. */
    val failure: Failure
        get() = Failure.Refused(RefusalReason.StaleScope)
}
