package io.github.eslamasabry.oc.feature.chat.world

import io.github.eslamasabry.oc.core.model.CatalogModel
import io.github.eslamasabry.oc.core.model.CatalogSnapshot
import io.github.eslamasabry.oc.engine.integrations.catalog.OPENROUTER_PROVIDER_ID
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteMapping
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteSeen

/**
 * ROUTE-07: what a fresh catalog proves about one OpenRouter route the person agreed to. Nothing is guessed: the base
 * must be the one enabled listed model with exactly the agreed upstream id and level, and the route must be listed
 * once, enabled, under OpenRouter, routing exactly `upstream + suffix` and offering the same level.
 */
internal object ChatRouteSelection {
    /** What the catalog says about the route id itself. */
    enum class Route {
        /** Listed once, enabled, routing exactly the pair, with the level: it may be selected. */
        Listed,

        /** OpenRouter's models are listed and nothing is this route or routes its model. */
        Absent,

        /** No OpenRouter models at all yet: proves nothing. */
        Cold,

        /** Listed but not as written: another entry, twice, switched off, or routing another model. */
        Conflict,

        /** Listed exactly but without the level to keep. */
        VariantUnsupported,
    }

    /** Null when the base the person agreed to is listed exactly; otherwise why not. */
    fun baseProblem(consent: PhoneRouteConsent, catalog: CatalogSnapshot): PhoneRouteProblem? {
        val routers = catalog.providers.filter { it.id == OPENROUTER_PROVIDER_ID }
        val routed = routed(catalog)
        val bases = routed.filter { it.id == consent.baseCatalogId }
        val base = bases.singleOrNull()
        return when {
            routed.isEmpty() -> PhoneRouteProblem.CatalogCold
            routers.size > 1 || bases.size > 1 -> PhoneRouteProblem.Conflict
            routers.singleOrNull()?.enabled != true || base == null || !base.enabled -> PhoneRouteProblem.BaseMissing
            base.upstreamModelId?.trim() != consent.upstream -> PhoneRouteProblem.UpstreamMismatch
            !offers(base, consent.variant) -> PhoneRouteProblem.VariantUnsupported
            else -> null
        }
    }

    /** The route's standing in [catalog]: only [Route.Listed] lets the caller select it. */
    fun route(mapping: OpenRouterRouteMapping, variant: String, catalog: CatalogSnapshot): Route {
        val routed = routed(catalog)
        val named = routed.filter { it.id == mapping.catalogId }
        val routing = routed.filter { it.id != mapping.catalogId && it.upstreamModelId?.trim() == mapping.modelId }
        val only = named.singleOrNull()
        return when {
            routed.isEmpty() -> Route.Cold
            routing.isNotEmpty() -> Route.Conflict
            named.isEmpty() -> Route.Absent
            mapping.seenIn(catalog) != OpenRouterRouteSeen.Listed || only == null -> Route.Conflict
            only.upstreamModelId?.trim() != mapping.modelId || !providerEnabled(catalog) -> Route.Conflict
            !offers(only, variant) -> Route.VariantUnsupported
            else -> Route.Listed
        }
    }

    /**
     * The route as the conversation's published list offers it now (read again just before selecting), or null when
     * that list does not offer exactly it at [variant].
     */
    fun choice(mapping: OpenRouterRouteMapping, variant: String, choices: List<ComposerModel>): ComposerModel? {
        val named = choices.filter { it.providerId == OPENROUTER_PROVIDER_ID && it.modelId == mapping.catalogId }
        val only = named.singleOrNull() ?: return null
        val level = RestoredModelChoice.level(variant)
        val offered = level.isEmpty() || level in only.variants
        return only.takeIf { offered && it.enabled && it.upstreamModelId == mapping.modelId }
    }

    private fun routed(catalog: CatalogSnapshot): List<CatalogModel> =
        catalog.models.filter { it.providerId == OPENROUTER_PROVIDER_ID }

    private fun providerEnabled(catalog: CatalogSnapshot): Boolean =
        catalog.providers.singleOrNull { it.id == OPENROUTER_PROVIDER_ID }?.enabled == true

    private fun offers(model: CatalogModel, variant: String): Boolean {
        val level = RestoredModelChoice.level(variant)
        return level.isEmpty() || model.variants.any { !it.disabled && it.id == level }
    }
}
