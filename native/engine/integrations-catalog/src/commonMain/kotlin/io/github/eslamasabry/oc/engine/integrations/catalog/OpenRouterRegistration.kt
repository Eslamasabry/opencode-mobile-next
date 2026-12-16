package io.github.eslamasabry.oc.engine.integrations.catalog

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.model.CatalogSnapshot

// ROUTE-02: registers one OpenRouter provider route (`:floor`, the lowest price, or `:nitro`, the fastest) for a
// model the server's catalog already lists, in this phone's own OpenCode 2 settings file. Only the operation lives
// here; the caller (a separate order) asks for consent, runs it, refetches the catalog and only then offers the route.
//
// The caller's contract:
// 1. Pass the target as the app knows it: [OpenRouterRouteTarget.managedOnPhone] (the profile's own flag),
//    [OpenRouterRouteTarget.runsHere] (the profile owns the built-in server) and
//    [OpenRouterRouteTarget.settingsOwned] (`ServerCapabilities.customProviders`). The address is never read.
// 2. Pass the person's explicit yes as [OpenRouterRouteRequest.consented], and the catalog just fetched from that
//    server. An empty or cold catalog is not proof of anything: the operation refuses, it never writes on it.
// 3. [registerOpenRouterRoute] answers [OpenRouterRouteOutcome.Registered] with the exact pair to look for:
//    `providers.openrouter.models.<catalogId>` whose `modelID` (and `name`) is the upstream id plus the suffix.
//    Registered means written to the file only: not loaded, not verified and never selected.
// 4. Restart or refresh through the existing paths (never this operation), refetch the catalog, and use the route
//    only when [OpenRouterRouteMapping.seenIn] answers [OpenRouterRouteSeen.Listed].
//
// Limits: no global default model, no key, package, provider option or price is written; a hand-kept
// `opencode.jsonc` is refused, never edited; a remote server has no host for this operation at all.

/** The provider id OpenCode 2 lists OpenRouter under; nothing else is ever routed. */
public const val OPENROUTER_PROVIDER_ID: String = "openrouter"

/** The two OpenRouter routing shortcuts this app registers; no other suffix is ever written. */
public enum class OpenRouterRoute(public val suffix: String) {
    /** The lowest price first. */
    Floor(":floor"),
    /** The highest throughput first. */
    Nitro(":nitro"),
}

/**
 * The server the route would be written for, as the app verified it. Only a profile managed on this phone, that owns
 * the built-in server and whose settings file the app owns qualifies; [origin] is kept for the record and never
 * decides locality (a loopback address may be a tunnel to another machine).
 */
public data class OpenRouterRouteTarget(
    val origin: String,
    val managedOnPhone: Boolean,
    val runsHere: Boolean,
    val settingsOwned: Boolean,
) {
    internal val verified: Boolean
        get() = managedOnPhone && runsHere && settingsOwned
}

/** One explicit request: the provider, the catalog id it extends, the upstream `vendor/model` and the route. */
public data class OpenRouterRouteRequest(
    val target: OpenRouterRouteTarget,
    val consented: Boolean,
    val providerId: String,
    val baseCatalogId: String,
    val upstream: String,
    val route: OpenRouterRoute,
)

/** What a fresh catalog says about a registered route. */
public enum class OpenRouterRouteSeen {
    /** Listed once, enabled, under OpenRouter: the route may be offered. */
    Listed,
    /** The catalog lists OpenRouter's models and this one is not among them (or is off). */
    Missing,
    /** The answer proves nothing: no OpenRouter rows at all (a cold server), or the id twice. */
    Unverified,
}

/** The exact pair the caller verifies: the catalog id it will find and the upstream model id it routes to. */
public data class OpenRouterRouteMapping(val catalogId: String, val modelId: String) {
    /** Reads a catalog fetched after the write; only [OpenRouterRouteSeen.Listed] lets the caller use the route. */
    public fun seenIn(fresh: CatalogSnapshot): OpenRouterRouteSeen {
        val routed = fresh.models.filter { it.providerId == OPENROUTER_PROVIDER_ID }
        val matches = routed.filter { it.id == catalogId }
        return when {
            routed.isEmpty() || matches.size > 1 -> OpenRouterRouteSeen.Unverified
            matches.singleOrNull()?.enabled == true -> OpenRouterRouteSeen.Listed
            else -> OpenRouterRouteSeen.Missing
        }
    }
}

/** Why nothing was written. */
public enum class OpenRouterRouteRefusal {
    NoConsent,
    /** Not this phone's own app-managed OpenCode 2. */
    NotThisPhone,
    /** The provider is not exactly `openrouter`. */
    NotOpenRouter,
    BaseInvalid,
    UpstreamInvalid,
    /** The catalog is empty or has no OpenRouter rows yet: nothing can be verified, so nothing is written. */
    CatalogUnverified,
    /** The catalog does not list OpenRouter as an enabled provider. */
    ProviderMissing,
    /** The catalog lists the provider or the base id more than once. */
    Ambiguous,
    /** The base id is not an enabled OpenRouter model of the catalog. */
    BaseNotEnabled,
    NotSetUp,
    Unreadable,
    Unsafe,
    Busy,
    /** The catalog id is already another entry, another entry routes this model, or the server lists it already. */
    Conflict,
    HandManaged,
    /** The file changed while it was being written: the other change was kept. */
    Changed,
    Failed,
}

/** Where a registration ended. There is no selected state: registration never selects. */
public sealed interface OpenRouterRouteOutcome {
    /** In the settings file ([added] false: the exact entry was already there). Not loaded, not verified. */
    public data class Registered(val mapping: OpenRouterRouteMapping, val added: Boolean) : OpenRouterRouteOutcome

    /** Nothing was written. */
    public data class Refused(val reason: OpenRouterRouteRefusal) : OpenRouterRouteOutcome
}

/** Present only for this phone's own OpenCode 2: runs [OpenRouterRegistrationScript] with [input] on stdin. */
public interface OpenRouterRouteHost {
    /** The run's exit status, or a failed run. Its output is never read or logged. */
    public suspend fun register(input: String): Outcome<Int>
}

/** A catalog id: one to four lower-case segments, at least `vendor/model`, never a suffix. */
internal val ROUTE_BASE_ID: Regex = Regex("[a-z0-9][a-z0-9._-]{0,127}(/[a-z0-9][a-z0-9._-]{0,127}){1,3}")

/** An upstream OpenRouter model: exactly `vendor/model`, lower case, no suffix, variant or alias marker. */
internal val ROUTE_UPSTREAM_ID: Regex = Regex("[a-z0-9][a-z0-9._-]{0,63}/[a-z0-9][a-z0-9._-]{0,127}")

/** The deterministic pair for [route], or null when either id is not one this operation writes. */
public fun openRouterRouteMapping(
    baseCatalogId: String,
    upstream: String,
    route: OpenRouterRoute,
): OpenRouterRouteMapping? =
    if (ROUTE_BASE_ID.matches(baseCatalogId) && ROUTE_UPSTREAM_ID.matches(upstream))
        OpenRouterRouteMapping(baseCatalogId + route.suffix, upstream + route.suffix)
    else null

/**
 * Registers [request]'s route on this phone, after every check against [catalog] (the server's catalog, fetched
 * just before): any refusal comes before the host runs. The writer adds the one entry or reuses the exact one.
 */
public suspend fun registerOpenRouterRoute(
    request: OpenRouterRouteRequest,
    catalog: CatalogSnapshot,
    host: OpenRouterRouteHost,
): OpenRouterRouteOutcome {
    val mapping = openRouterRouteMapping(request.baseCatalogId, request.upstream, request.route)
    val refusal = requestRefusal(request) ?: catalogRefusal(request.baseCatalogId, catalog)
    if (refusal != null || mapping == null) {
        return OpenRouterRouteOutcome.Refused(refusal ?: OpenRouterRouteRefusal.Failed)
    }
    // An id the server lists already may only be this app's exact entry; anything else is not ours to touch.
    val listed = catalog.models.any { it.providerId == OPENROUTER_PROVIDER_ID && it.id == mapping.catalogId }
    return when (val ran = host.register(OpenRouterRegistrationScript.input(mapping, requireExisting = listed))) {
        is Outcome.Failed -> OpenRouterRouteOutcome.Refused(OpenRouterRouteRefusal.Failed)
        is Outcome.Ok -> OpenRouterRouteWrite.ofExitCode(ran.value).outcome(mapping)
    }
}

private fun requestRefusal(request: OpenRouterRouteRequest): OpenRouterRouteRefusal? =
    when {
        !request.consented -> OpenRouterRouteRefusal.NoConsent
        !request.target.verified -> OpenRouterRouteRefusal.NotThisPhone
        request.providerId != OPENROUTER_PROVIDER_ID -> OpenRouterRouteRefusal.NotOpenRouter
        !ROUTE_BASE_ID.matches(request.baseCatalogId) -> OpenRouterRouteRefusal.BaseInvalid
        !ROUTE_UPSTREAM_ID.matches(request.upstream) -> OpenRouterRouteRefusal.UpstreamInvalid
        else -> null
    }

/** The base must be positively listed: an empty or cold catalog refuses, never "missing, so write". */
private fun catalogRefusal(base: String, catalog: CatalogSnapshot): OpenRouterRouteRefusal? {
    val routers = catalog.providers.filter { it.id == OPENROUTER_PROVIDER_ID }
    val routed = catalog.models.filter { it.providerId == OPENROUTER_PROVIDER_ID }
    val bases = routed.filter { it.id == base }
    return when {
        catalog.providers.isEmpty() || routed.isEmpty() -> OpenRouterRouteRefusal.CatalogUnverified
        routers.size > 1 || bases.size > 1 -> OpenRouterRouteRefusal.Ambiguous
        routers.singleOrNull()?.enabled != true -> OpenRouterRouteRefusal.ProviderMissing
        bases.singleOrNull()?.enabled != true -> OpenRouterRouteRefusal.BaseNotEnabled
        else -> null
    }
}

private fun OpenRouterRouteWrite.outcome(mapping: OpenRouterRouteMapping): OpenRouterRouteOutcome =
    when (this) {
        OpenRouterRouteWrite.Added -> OpenRouterRouteOutcome.Registered(mapping, added = true)
        OpenRouterRouteWrite.AlreadyRegistered -> OpenRouterRouteOutcome.Registered(mapping, added = false)
        OpenRouterRouteWrite.NotSetUp -> OpenRouterRouteOutcome.Refused(OpenRouterRouteRefusal.NotSetUp)
        OpenRouterRouteWrite.Unreadable -> OpenRouterRouteOutcome.Refused(OpenRouterRouteRefusal.Unreadable)
        OpenRouterRouteWrite.Unsafe -> OpenRouterRouteOutcome.Refused(OpenRouterRouteRefusal.Unsafe)
        OpenRouterRouteWrite.Busy -> OpenRouterRouteOutcome.Refused(OpenRouterRouteRefusal.Busy)
        OpenRouterRouteWrite.Conflict -> OpenRouterRouteOutcome.Refused(OpenRouterRouteRefusal.Conflict)
        OpenRouterRouteWrite.HandManaged -> OpenRouterRouteOutcome.Refused(OpenRouterRouteRefusal.HandManaged)
        OpenRouterRouteWrite.Changed -> OpenRouterRouteOutcome.Refused(OpenRouterRouteRefusal.Changed)
        OpenRouterRouteWrite.Failed -> OpenRouterRouteOutcome.Refused(OpenRouterRouteRefusal.Failed)
    }
