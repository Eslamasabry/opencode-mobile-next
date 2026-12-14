package io.github.eslamasabry.oc.feature.chat.world

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.model.CatalogSnapshot
import io.github.eslamasabry.oc.engine.integrations.catalog.OPENROUTER_PROVIDER_ID
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteHost
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteMapping
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteOutcome
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteRequest
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteTarget
import io.github.eslamasabry.oc.engine.integrations.catalog.openRouterRouteMapping
import io.github.eslamasabry.oc.engine.integrations.catalog.registerOpenRouterRoute

/**
 * ROUTE-07: what the registration needs of its conversation. [GraphChatWorld] binds it; tests bind a fake. Every
 * read answers about now, so the coordinator checks the context again before each step that changes something.
 */
internal interface PhoneRoutePort {
    val ref: ConversationRef

    /**
     * The route writer, only while this conversation's server is this phone's own app-managed OpenCode 2, owned by
     * this profile and not the agents' helper (ROUTE-06 checks again at each write); null otherwise.
     */
    fun host(): OpenRouterRouteHost?

    /** The connection and selection now, or null while there is no live connection. */
    fun context(): PhoneRouteContext?

    /**
     * Nothing runs anywhere on this server (a restart stops all of it): no reply or message here, no other
     * conversation or sub-agent, read fresh from the server. False when that cannot be read.
     */
    suspend fun idle(): Boolean

    /** One fresh catalog read, bounded; null when it timed out. */
    suspend fun freshCatalog(): Outcome<CatalogSnapshot>?

    /** ROUTE-06's owner-fenced restart that loads the written route. */
    suspend fun restartForRoute(): Outcome<Unit>

    /** Waits a bounded time for a live connection ([pauseFirst]: after a short pause); false when there was none. */
    suspend fun awaitLive(pauseFirst: Boolean): Boolean

    /** Reads the conversation's model list again (the one the picker and [select] use). */
    suspend fun reloadModels(): Outcome<Unit>

    /** The conversation's published model list and choice. */
    fun models(): ComposerModels

    /** The ordinary verified selection (server write, then readback). */
    suspend fun select(choice: ComposerModel, variant: String): Outcome<Unit>

    fun publish(status: PhoneRouteStatus)
}

/** The connection a step ran on ([attachment] is compared by identity) and the selection revision it saw. */
internal data class PhoneRouteContext(val attachment: Any, val revision: Long)

/**
 * ROUTE-07: one route registration at a time for one conversation. The order is fixed: consent and context, a fresh
 * catalog, the exact base, the write through ROUTE-02's [registerOpenRouterRoute] (never the file directly), the
 * restart only when the write needs loading and nothing runs, a bounded wait for a fresh list that lists the exact
 * route, and only then the ordinary verified selection at the consented level. Nothing falls back, nothing retries a
 * write or a restart, and a step after the write that cannot finish answers [PhoneRouteStatus.Pending].
 */
internal class PhoneRouteCoordinator(private val port: PhoneRoutePort, private val reads: Int = ROUTE_READS) {
    /** True while one registration runs: sends of this conversation wait, a second tap does nothing. */
    var running: Boolean = false
        private set

    suspend fun register(consent: PhoneRouteConsent): PhoneRouteStatus {
        if (running) return PhoneRouteStatus.Failed(PhoneRouteProblem.AlreadyRunning)
        running = true
        val run = Run(consent)
        return try {
            run.finish(run.go())
        } finally {
            // Cancelled midway: say where it stopped; the choice the conversation had stays.
            if (run.ended == null) run.finish(run.end(PhoneRouteProblem.Cancelled))
            running = false
        }
    }

    private inner class Run(val consent: PhoneRouteConsent) {
        val level = RestoredModelChoice.level(consent.variant)
        private var mapping: OpenRouterRouteMapping? = null
        private var written = false
        var ended: PhoneRouteStatus? = null
            private set

        fun finish(status: PhoneRouteStatus): PhoneRouteStatus {
            ended = status
            port.publish(status)
            return status
        }

        /** Before the write nothing changed ([PhoneRouteStatus.Failed]); after it the route waits on this phone. */
        fun end(problem: PhoneRouteProblem): PhoneRouteStatus {
            val id = mapping?.catalogId
            return if (written && id != null) PhoneRouteStatus.Pending(id, problem)
            else PhoneRouteStatus.Failed(problem)
        }

        suspend fun go(): PhoneRouteStatus {
            val first = port.context()
            val refusal = admission(first)
            return if (refusal != null || first == null) PhoneRouteStatus.Failed(refusal ?: PhoneRouteProblem.Offline)
            else checked(first)
        }

        /** The person's explicit, current yes for this conversation, on its own phone server, with nothing running. */
        private suspend fun admission(context: PhoneRouteContext?): PhoneRouteProblem? =
            when {
                !consent.confirmed -> PhoneRouteProblem.NoConsent
                consent.ref != port.ref -> PhoneRouteProblem.Stale
                port.host() == null -> PhoneRouteProblem.Unavailable
                context == null -> PhoneRouteProblem.Offline
                context.revision != consent.selectionRevision -> PhoneRouteProblem.Stale
                !port.idle() -> PhoneRouteProblem.Busy
                else -> null
            }

        /** Null while [seen] still holds: the same connection, revision and owner, and an idle conversation. */
        suspend fun changed(seen: PhoneRouteContext): PhoneRouteProblem? {
            val now = port.context()
            return when {
                port.host() == null -> PhoneRouteProblem.Stale
                now == null || now.attachment !== seen.attachment || now.revision != seen.revision ->
                    PhoneRouteProblem.Stale
                !port.idle() -> PhoneRouteProblem.Busy
                else -> null
            }
        }

        /** A fresh catalog must list the exact base; an empty or cold one proves nothing and writes nothing. */
        private suspend fun checked(first: PhoneRouteContext): PhoneRouteStatus {
            port.publish(PhoneRouteStatus.Working(PhoneRouteStage.Checking))
            val catalog = (port.freshCatalog() as? Outcome.Ok)?.value
            val problem =
                if (catalog == null) PhoneRouteProblem.CatalogUnavailable
                else changed(first) ?: ChatRouteSelection.baseProblem(consent, catalog)
            val pair = openRouterRouteMapping(consent.baseCatalogId, consent.upstream, consent.route)
            mapping = pair
            return when {
                problem != null -> end(problem)
                catalog == null || pair == null -> end(PhoneRouteProblem.BaseMissing)
                else -> byRoute(pair, catalog, first)
            }
        }

        private suspend fun byRoute(
            pair: OpenRouterRouteMapping,
            catalog: CatalogSnapshot,
            first: PhoneRouteContext,
        ): PhoneRouteStatus =
            when (ChatRouteSelection.route(pair, level, catalog)) {
                // The exact enabled pair is already listed: nothing to write and nothing to restart.
                ChatRouteSelection.Route.Listed -> Selection(this, pair).select(first)
                ChatRouteSelection.Route.Absent -> write(pair, catalog, first)
                ChatRouteSelection.Route.Cold -> end(PhoneRouteProblem.CatalogCold)
                ChatRouteSelection.Route.Conflict -> end(PhoneRouteProblem.Conflict)
                ChatRouteSelection.Route.VariantUnsupported -> end(PhoneRouteProblem.VariantUnsupported)
            }

        private suspend fun write(
            pair: OpenRouterRouteMapping,
            catalog: CatalogSnapshot,
            seen: PhoneRouteContext,
        ): PhoneRouteStatus {
            val problem = changed(seen)
            val host = port.host()
            return if (problem != null || host == null) end(problem ?: PhoneRouteProblem.Stale)
            else registered(pair, catalog, seen, host)
        }

        /** Only the validated intent reaches ROUTE-02's writer; a refusal restarts nothing. */
        private suspend fun registered(
            pair: OpenRouterRouteMapping,
            catalog: CatalogSnapshot,
            seen: PhoneRouteContext,
            host: OpenRouterRouteHost,
        ): PhoneRouteStatus {
            port.publish(PhoneRouteStatus.Working(PhoneRouteStage.Registering))
            val request =
                OpenRouterRouteRequest(
                    // The address is never read: only the app's own records decide that this is the phone's server.
                    target = OpenRouterRouteTarget("", managedOnPhone = true, runsHere = true, settingsOwned = true),
                    consented = consent.confirmed,
                    providerId = OPENROUTER_PROVIDER_ID,
                    baseCatalogId = consent.baseCatalogId,
                    upstream = consent.upstream,
                    route = consent.route,
                )
            return when (val wrote = registerOpenRouterRoute(request, catalog, host)) {
                is OpenRouterRouteOutcome.Refused -> PhoneRouteStatus.Failed(PhoneRouteProblem.Refused, wrote.reason)
                is OpenRouterRouteOutcome.Registered -> {
                    written = true
                    restarted(pair, seen)
                }
            }
        }

        /** Never interrupts work that started meanwhile, never restarts another owner's server, never twice. */
        private suspend fun restarted(pair: OpenRouterRouteMapping, seen: PhoneRouteContext): PhoneRouteStatus =
            changed(seen)?.let(::end)
                ?: run {
                    port.publish(PhoneRouteStatus.Working(PhoneRouteStage.Restarting))
                    if (port.restartForRoute() is Outcome.Failed) end(PhoneRouteProblem.RestartFailed)
                    else {
                        port.publish(PhoneRouteStatus.Working(PhoneRouteStage.Verifying))
                        Selection(this, pair).verify()
                    }
                }
    }

    /** ROUTE-07: after the write (or for a route already listed), the fresh proof and the verified selection. */
    private inner class Selection(private val run: Run, private val pair: OpenRouterRouteMapping) {
        /**
         * Bounded reads after the restart: an empty or cold list is read again, never taken as an answer. One
         * reconnect wait that ends without a connection, a new owner or a newer choice ends it at once.
         */
        suspend fun verify(): PhoneRouteStatus {
            var found: ChatRouteSelection.Route? = null
            var stop: PhoneRouteProblem? = null
            var attempt = 0
            while (stop == null && attempt < reads && found.waiting()) {
                stop = interrupted(pauseFirst = attempt > 0)
                if (stop == null) {
                    val fresh = port.freshCatalog()
                    found = (fresh as? Outcome.Ok)?.value?.let { ChatRouteSelection.route(pair, run.level, it) }
                }
                attempt++
            }
            return stop?.let(run::end) ?: verdict(found)
        }

        /** Why verification cannot go on now, or null when the same owner's server is live for the same choice. */
        private suspend fun interrupted(pauseFirst: Boolean): PhoneRouteProblem? =
            when {
                port.host() == null -> PhoneRouteProblem.Stale
                !port.awaitLive(pauseFirst) -> PhoneRouteProblem.Offline
                port.context()?.revision != run.consent.selectionRevision -> PhoneRouteProblem.Stale
                else -> null
            }

        private suspend fun verdict(found: ChatRouteSelection.Route?): PhoneRouteStatus =
            when (found) {
                ChatRouteSelection.Route.Listed ->
                    port.context()?.let { select(it) } ?: run.end(PhoneRouteProblem.Stale)
                ChatRouteSelection.Route.Conflict -> run.end(PhoneRouteProblem.Conflict)
                ChatRouteSelection.Route.VariantUnsupported -> run.end(PhoneRouteProblem.VariantUnsupported)
                else -> run.end(PhoneRouteProblem.NotListed)
            }

        private fun ChatRouteSelection.Route?.waiting(): Boolean =
            this == null || this == ChatRouteSelection.Route.Absent || this == ChatRouteSelection.Route.Cold

        /** The selection the person agreed to must still be the one shown, on the same connection and owner. */
        suspend fun select(seen: PhoneRouteContext): PhoneRouteStatus {
            val superseded = seen.revision != run.consent.selectionRevision
            val problem = if (superseded) PhoneRouteProblem.Stale else run.changed(seen)
            return if (problem != null) run.end(problem) else reloaded(seen)
        }

        /** The list is read again and the route checked in it once more; then the ordinary verified selection. */
        private suspend fun reloaded(seen: PhoneRouteContext): PhoneRouteStatus {
            port.publish(PhoneRouteStatus.Working(PhoneRouteStage.Selecting))
            port.reloadModels()
            val problem = run.changed(seen)
            val choice = ChatRouteSelection.choice(pair, run.level, port.models().choices)
            return when {
                problem != null -> run.end(problem)
                choice == null -> run.end(PhoneRouteProblem.NotListed)
                port.select(choice, run.level) is Outcome.Failed -> run.end(PhoneRouteProblem.SelectFailed)
                else -> readBack()
            }
        }

        /**
         * Selected only when the conversation now holds exactly the route at the consented level, usable: not a
         * blocked or display-only choice, enabled, and routing exactly the agreed upstream model.
         */
        private fun readBack(): PhoneRouteStatus {
            val held = port.models()
            val selected = held.selected
            val route =
                selected != null && selected.providerId == OPENROUTER_PROVIDER_ID && selected.modelId == pair.catalogId
            val usable = selected != null && selected.enabled && selected.upstreamModelId == pair.modelId
            val shown = !held.displayOnly && held.variant == run.level
            return if (route && usable && shown) PhoneRouteStatus.Selected(pair.catalogId, run.level)
            else run.end(PhoneRouteProblem.Stale)
        }
    }

    companion object {
        /** Catalog reads after a restart before the route counts as not listed (each one bounded by the port). */
        const val ROUTE_READS: Int = 8
    }
}
