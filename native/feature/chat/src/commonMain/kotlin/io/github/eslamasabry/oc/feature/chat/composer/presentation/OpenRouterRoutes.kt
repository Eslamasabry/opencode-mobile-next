package io.github.eslamasabry.oc.feature.chat.composer.presentation

import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels

/** ROUTE-01: how OpenRouter serves one model. Each route is its own model the server lists, never a built id. */
public enum class OpenRouterRoute(public val suffix: String) {
    Default(""),
    LowestPrice(":floor"),
    Fastest(":nitro"),
}

/** Why a route cannot be chosen; the model stays as it is. */
public enum class OpenRouterRouteRefusal {
    /** The server lists no model for this route. */
    NotListed,

    /** The server lists it, turned off. */
    TurnedOff,

    /** The server lists more than one usable model for it: which one is meant cannot be told. */
    ListedTwice,

    /** The route's model does not offer the thinking level in use (thinking is never dropped silently). */
    ThinkingLevel,

    /** No route is known for the chosen model (it left the list, or a route would stack on another suffix). */
    Unavailable,
}

public sealed interface OpenRouterRouteResult {
    /** [model] is the server's own catalog entry, to be handed unchanged to the existing model choice. */
    public data class Ready(val model: ComposerModel, val variant: String) : OpenRouterRouteResult

    public data object AlreadyChosen : OpenRouterRouteResult

    /**
     * The list is not the server's word yet (empty, being read, a restart preview): nothing is chosen and nothing is
     * called unsupported; the sheet's own loading or Try again row stands.
     */
    public data object Unconfirmed : OpenRouterRouteResult

    public data class Refused(val why: OpenRouterRouteRefusal) : OpenRouterRouteResult
}

/**
 * The id OpenRouter itself knows a catalog model by. A server may list an alias ("low") whose upstream id is
 * `moonshotai/kimi-k2:floor`; the live catalog reports it as [ComposerModel.upstreamModelId] (ROUTE-03) and
 * [OpenRouterRoutes.liveIds] reads it. Null: the model has no known upstream id and never matches a route.
 */
public fun interface UpstreamModelIds {
    public fun of(model: ComposerModel): String?
}

/**
 * The chat's Routing choice, pure. Offered only for a model the person chose (never Server default) whose provider id
 * is exactly `openrouter`. A route resolves only to a model in [ComposerModels.choices] matched by provider id and
 * upstream id (never by its name), so the model sent is always one the server lists; nothing is built or guessed.
 */
public object OpenRouterRoutes {
    public const val PROVIDER: String = "openrouter"

    /** The listed model id as the upstream id (a server that reports none; tests of the match itself). */
    public val listedIds: UpstreamModelIds = UpstreamModelIds { it.modelId }

    /**
     * Production: the upstream id the server reports for the model. Where it reports one, the listed id's suffix
     * counts for nothing (a model listed as `:nitro` but served as the plain model is no Fastest route); where it
     * reports none, the listed id stands, so a server without the field keeps its listed routes.
     */
    public val liveIds: UpstreamModelIds = UpstreamModelIds { it.upstreamModelId ?: it.modelId }

    /** Routing is drawn only over a confirmed list, for a model the person chose from OpenRouter. */
    public fun offered(models: ComposerModels): Boolean = chosenOpenRouter(models) != null && confirmed(models)

    /**
     * The list is the server's live word: not empty (a cold OpenCode 2 first answers with an empty catalog, then its
     * rows), not being read again and not a restart preview. Only such a list can make a route choosable.
     */
    public fun confirmed(models: ComposerModels): Boolean =
        models.choices.isNotEmpty() && !models.loading && !models.displayOnly

    private fun chosenOpenRouter(models: ComposerModels): ComposerModel? =
        models.selected?.takeIf { !models.usesDefault && it.providerId == PROVIDER }

    /** The chosen model's route, or null when Routing is not offered or its upstream id is unknown. */
    public fun current(models: ComposerModels, ids: UpstreamModelIds = liveIds): OpenRouterRoute? =
        models.selected
            ?.takeIf { offered(models) }
            ?.let(ids::of)
            ?.takeIf { it.isNotBlank() }
            ?.let(::routeOf)

    public fun resolve(
        models: ComposerModels,
        route: OpenRouterRoute,
        ids: UpstreamModelIds = liveIds,
    ): OpenRouterRouteResult {
        val upstream = chosenUpstream(models, ids)
        return when {
            chosenOpenRouter(models) == null -> refused(OpenRouterRouteRefusal.Unavailable)
            !confirmed(models) -> OpenRouterRouteResult.Unconfirmed
            upstream == null -> refused(OpenRouterRouteRefusal.Unavailable)
            else -> resolveFrom(models, upstream, route, ids)
        }
    }

    private fun resolveFrom(
        models: ComposerModels,
        upstream: String,
        route: OpenRouterRoute,
        ids: UpstreamModelIds,
    ): OpenRouterRouteResult {
        val now = routeOf(upstream)
        val base = upstream.removeSuffix(now.suffix)
        return when {
            route == now -> OpenRouterRouteResult.AlreadyChosen
            // A route never stacks on another suffix (":free:nitro" is not a route this app offers).
            route != OpenRouterRoute.Default && ':' in base -> refused(OpenRouterRouteRefusal.Unavailable)
            else -> pick(models, base + route.suffix, ids)
        }
    }

    /** The chosen model's upstream id while it is still in the list; null for a stale or unknown choice. */
    private fun chosenUpstream(models: ComposerModels, ids: UpstreamModelIds): String? {
        val selected = models.selected?.takeIf { offered(models) }
        val stillListed =
            selected != null &&
                models.choices.any { it.providerId == selected.providerId && it.modelId == selected.modelId }
        return selected?.takeIf { stillListed }?.let(ids::of)?.takeIf { it.isNotBlank() }
    }

    private fun pick(models: ComposerModels, target: String, ids: UpstreamModelIds): OpenRouterRouteResult {
        val listed = models.choices.filter { it.providerId == PROVIDER && ids.of(it) == target }
        val usable = listed.filter { it.enabled }
        val model = usable.singleOrNull()
        val level = models.variant
        return when {
            usable.size > 1 -> refused(OpenRouterRouteRefusal.ListedTwice)
            model == null && listed.isNotEmpty() -> refused(OpenRouterRouteRefusal.TurnedOff)
            model == null -> refused(OpenRouterRouteRefusal.NotListed)
            level.isNotEmpty() && level !in model.variants -> refused(OpenRouterRouteRefusal.ThinkingLevel)
            else -> OpenRouterRouteResult.Ready(model, level)
        }
    }

    private fun routeOf(upstream: String): OpenRouterRoute =
        OpenRouterRoute.entries.firstOrNull { it.suffix.isNotEmpty() && upstream.endsWith(it.suffix) }
            ?: OpenRouterRoute.Default

    private fun refused(why: OpenRouterRouteRefusal) = OpenRouterRouteResult.Refused(why)
}
