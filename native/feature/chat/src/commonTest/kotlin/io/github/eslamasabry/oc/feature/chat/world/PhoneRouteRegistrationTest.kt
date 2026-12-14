package io.github.eslamasabry.oc.feature.chat.world

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.model.CatalogModel
import io.github.eslamasabry.oc.core.model.CatalogProvider
import io.github.eslamasabry.oc.core.model.CatalogSnapshot
import io.github.eslamasabry.oc.core.model.CatalogVariant
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRoute
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteHost
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteRefusal
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteWrite
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject

/**
 * ROUTE-07: the consented OpenRouter route registration, step by step, against a fake phone (host, restart, catalog
 * and selection). Nothing is written or restarted without the person's current yes on this phone's own idle server;
 * nothing is selected before a fresh list shows the exact route; every failure and race ends in a typed result.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneRouteRegistrationTest {
    private val ref = ConversationRef(ProfileId("phone"), SessionId("s"))
    private val base = "anthropic/claude-sonnet-4"
    private val alias = "$base:floor"

    private fun model(
        id: String,
        upstream: String? = id,
        enabled: Boolean = true,
        variants: List<String> = listOf("high"),
        provider: String = "openrouter",
    ): CatalogModel =
        CatalogModel(
            id = id,
            providerId = provider,
            name = id,
            family = null,
            enabled = enabled,
            status = "active",
            contextLimit = 128_000,
            outputLimit = 4_096,
            reasoning = variants.isNotEmpty(),
            attachments = true,
            tools = true,
            variants =
                variants.map { CatalogVariant(id = it, disabled = false, options = JsonObject(emptyMap())) }
                    .toImmutableList(),
            cost = null,
            releasedAtMs = null,
            upstreamModelId = upstream,
        )

    private fun catalog(vararg models: CatalogModel): CatalogSnapshot =
        CatalogSnapshot(
            providers = persistentListOf(CatalogProvider("openrouter", "OpenRouter", true, null)),
            models = persistentListOf(*models),
            agents = persistentListOf(),
        )

    private fun listed(): CatalogSnapshot = catalog(model(base), model("openai/gpt-5"))

    private fun withRoute(variants: List<String> = listOf("high")): CatalogSnapshot =
        catalog(model(base), model("openai/gpt-5"), model(alias, upstream = alias, variants = variants))

    private val cold = CatalogSnapshot(persistentListOf(), persistentListOf(), persistentListOf())

    private class FakeHost(var exit: Int = OpenRouterRouteWrite.Added.code) : OpenRouterRouteHost {
        val inputs = mutableListOf<String>()
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun register(input: String): Outcome<Int> {
            inputs += input
            gate?.await()
            return Outcome.Ok(exit)
        }
    }

    /** A conversation on this phone's own server, as the coordinator sees it. */
    private inner class FakePort : PhoneRoutePort {
        override val ref: ConversationRef = this@PhoneRouteRegistrationTest.ref
        val writer = FakeHost()
        var owner = true
        var attachment: Any = Any()
        var revision = 7L
        var live = true
        var idle = true

        /** Catalog answers in order (the last one repeats); null = the read timed out. */
        val reads = ArrayDeque<Outcome<CatalogSnapshot>?>(listOf(Outcome.Ok(listed())))
        var current: Outcome<CatalogSnapshot>? = Outcome.Ok(listed())

        /** What reads answer after the restart. */
        var afterRestart: List<Outcome<CatalogSnapshot>?> = listOf(Outcome.Ok(withRoute()))
        var restartResult: Outcome<Unit> = Outcome.Ok(Unit)
        var restartGate: CompletableDeferred<Unit>? = null
        var liveAfterRestart = true
        var restarts = 0
        var catalogReads = 0
        var onRead: (Int) -> Unit = {}
        var liveWaits = 0
        var selectResult: Outcome<Unit> = Outcome.Ok(Unit)

        /** What the conversation holds after a selection the server acknowledged. */
        var holds: (ComposerModel, String) -> ComposerModels = { choice, variant ->
            models.copy(selected = choice, variant = variant)
        }
        val selections = mutableListOf<Pair<String, String>>()
        var models = ComposerModels()
        val published = mutableListOf<PhoneRouteStatus>()

        override fun host(): OpenRouterRouteHost? = writer.takeIf { owner }

        override fun context(): PhoneRouteContext? = if (live) PhoneRouteContext(attachment, revision) else null

        override suspend fun idle(): Boolean = idle

        override suspend fun freshCatalog(): Outcome<CatalogSnapshot>? {
            catalogReads++
            if (reads.isNotEmpty()) current = reads.removeFirst()
            onRead(catalogReads)
            return current
        }

        override suspend fun restartForRoute(): Outcome<Unit> {
            restarts++
            restartGate?.await()
            live = liveAfterRestart
            reads.clear()
            reads.addAll(afterRestart)
            return restartResult
        }

        override suspend fun awaitLive(pauseFirst: Boolean): Boolean {
            liveWaits++
            return live
        }

        override suspend fun reloadModels(): Outcome<Unit> {
            val snapshot = (current as? Outcome.Ok)?.value ?: return Outcome.Failed(Failure.Network(NetworkWhy.Offline))
            models =
                models.copy(
                    choices =
                        snapshot.models.map {
                            ComposerModel(
                                it.providerId,
                                it.id,
                                it.name,
                                supportsAttachments = true,
                                variants = it.variants.map { v -> v.id },
                                enabled = it.enabled,
                                upstreamModelId = it.upstreamModelId,
                            )
                        }
                )
            return Outcome.Ok(Unit)
        }

        override fun models(): ComposerModels = models

        override suspend fun select(choice: ComposerModel, variant: String): Outcome<Unit> {
            selections += choice.modelId to variant
            if (selectResult is Outcome.Ok) models = holds(choice, variant)
            return selectResult
        }

        override fun publish(status: PhoneRouteStatus) {
            published += status
        }
    }

    /** The person's yes to the `:floor` route at the high level, as the picker would build it. */
    private fun FakePort.consent(
        confirmed: Boolean = true,
        revision: Long = this.revision,
        upstream: String = base,
        on: ConversationRef = ref,
    ): PhoneRouteConsent = PhoneRouteConsent(on, base, upstream, OpenRouterRoute.Floor, "high", revision, confirmed)

    private fun FakePort.nothingChanged(why: String) {
        assertEquals(emptyList(), writer.inputs, "$why: nothing written")
        assertEquals(0, restarts, "$why: nothing restarted")
        assertEquals(emptyList(), selections, "$why: nothing selected")
    }

    @Test
    fun `B-ROUTE-07-05 only an explicit current yes on this phone's own idle server reaches the writer`() = runTest {
        val cases =
            listOf<Triple<String, (FakePort) -> PhoneRouteConsent, PhoneRouteProblem>>(
                Triple("no consent", { it.consent(confirmed = false) }, PhoneRouteProblem.NoConsent),
                Triple("another conversation", {
                    it.consent(on = ConversationRef(ref.profileId, SessionId("other")))
                }, PhoneRouteProblem.Stale),
                Triple("remote, helper or another owner", {
                    it.owner = false
                    it.consent()
                }, PhoneRouteProblem.Unavailable),
                Triple("offline", {
                    it.live = false
                    it.consent()
                }, PhoneRouteProblem.Offline),
                Triple("an older selection", { it.consent(revision = it.revision - 1) }, PhoneRouteProblem.Stale),
                Triple("work runs", {
                    it.idle = false
                    it.consent()
                }, PhoneRouteProblem.Busy),
            )
        for ((why, consent, problem) in cases) {
            val port = FakePort()
            val coordinator = PhoneRouteCoordinator(port)
            val result = coordinator.register(consent(port))
            assertEquals(PhoneRouteStatus.Failed(problem), result, why)
            assertEquals(0, port.catalogReads, "$why: refused before any read")
            port.nothingChanged(why)
            assertEquals(result, port.published.last(), "$why: the picker reads the same answer")
            assertFalse(coordinator.running, why)
        }
    }

    @Test
    fun `B-ROUTE-07-06 a cold, unread or contradicting catalog writes nothing and guesses no id`() = runTest {
        val cases =
            listOf<Triple<String, Outcome<CatalogSnapshot>?, PhoneRouteProblem>>(
                Triple("empty list", Outcome.Ok(cold), PhoneRouteProblem.CatalogCold),
                Triple("no OpenRouter rows yet", Outcome.Ok(catalog(model("x/y", provider = "anthropic"))),
                    PhoneRouteProblem.CatalogCold),
                Triple("read timed out", null, PhoneRouteProblem.CatalogUnavailable),
                Triple("read failed", Outcome.Failed(Failure.Network(NetworkWhy.Refused)),
                    PhoneRouteProblem.CatalogUnavailable),
                Triple("base gone", Outcome.Ok(catalog(model("openai/gpt-5"))), PhoneRouteProblem.BaseMissing),
                Triple("base off", Outcome.Ok(catalog(model(base, enabled = false))), PhoneRouteProblem.BaseMissing),
                Triple("base listed twice", Outcome.Ok(catalog(model(base), model(base))), PhoneRouteProblem.Conflict),
                Triple("base routes another upstream", Outcome.Ok(catalog(model(base, upstream = "anthropic/other"))),
                    PhoneRouteProblem.UpstreamMismatch),
                Triple("base without its upstream id", Outcome.Ok(catalog(model(base, upstream = null))),
                    PhoneRouteProblem.UpstreamMismatch),
                Triple("base without the level", Outcome.Ok(catalog(model(base, variants = listOf("low")))),
                    PhoneRouteProblem.VariantUnsupported),
                Triple("the route id is switched off",
                    Outcome.Ok(catalog(model(base), model(alias, upstream = alias, enabled = false))),
                    PhoneRouteProblem.Conflict),
                Triple("the route id routes another model",
                    Outcome.Ok(catalog(model(base), model(alias, upstream = "openai/gpt-5:floor"))),
                    PhoneRouteProblem.Conflict),
                Triple("another id routes this model",
                    Outcome.Ok(catalog(model(base), model("mine/fast", upstream = alias))),
                    PhoneRouteProblem.Conflict),
                Triple("the route id listed twice",
                    Outcome.Ok(catalog(model(base), model(alias, upstream = alias), model(alias, upstream = alias))),
                    PhoneRouteProblem.Conflict),
            )
        for ((why, answer, problem) in cases) {
            val port = FakePort()
            port.reads.clear()
            port.reads.add(answer)
            val result = PhoneRouteCoordinator(port).register(port.consent())
            assertEquals(PhoneRouteStatus.Failed(problem), result, why)
            port.nothingChanged(why)
        }
        // An upstream id the person did not agree to is never taken from the list in its place.
        val port = FakePort()
        val result = PhoneRouteCoordinator(port).register(port.consent(upstream = "anthropic/claude-opus-4"))
        assertEquals(PhoneRouteStatus.Failed(PhoneRouteProblem.UpstreamMismatch), result)
        port.nothingChanged("another upstream")
    }

    @Test
    fun `B-ROUTE-07-07 refusals, restart failure, a list that never shows the route and a level it lacks end typed`() =
        runTest {
            // The writer refuses: nothing restarts, the refusal is kept.
            val refused = FakePort().apply { writer.exit = OpenRouterRouteWrite.Conflict.code }
            assertEquals(
                PhoneRouteStatus.Failed(PhoneRouteProblem.Refused, OpenRouterRouteRefusal.Conflict),
                PhoneRouteCoordinator(refused).register(refused.consent()),
            )
            assertEquals(1, refused.writer.inputs.size)
            assertEquals(0, refused.restarts, "no restart on a refusal")

            // The restart fails: written, pending, never restarted twice and never selected.
            val broken = FakePort().apply { restartResult = Outcome.Failed(Failure.Unavailable(FeatureId("x"))) }
            assertEquals(
                PhoneRouteStatus.Pending(alias, PhoneRouteProblem.RestartFailed),
                PhoneRouteCoordinator(broken).register(broken.consent()),
            )
            assertEquals(1, broken.restarts)
            assertEquals(emptyList(), broken.selections)

            // The list never shows the route: a bounded number of reads, then pending; nothing selected.
            val never = FakePort().apply { afterRestart = listOf(Outcome.Ok(cold), Outcome.Ok(listed())) }
            assertEquals(
                PhoneRouteStatus.Pending(alias, PhoneRouteProblem.NotListed),
                PhoneRouteCoordinator(never, reads = 4).register(never.consent()),
            )
            assertEquals(1 + 4, never.catalogReads, "one read before the write, four bounded reads after")
            assertEquals(1, never.restarts)
            assertEquals(emptyList(), never.selections)

            // The connection never comes back: one bounded wait ends it, and no read is taken from a dead link.
            val dark = FakePort().apply { liveAfterRestart = false }
            assertEquals(
                PhoneRouteStatus.Pending(alias, PhoneRouteProblem.Offline),
                PhoneRouteCoordinator(dark, reads = 3).register(dark.consent()),
            )
            assertEquals(1, dark.liveWaits, "one reconnect wait, not one per read")
            assertEquals(1, dark.catalogReads, "only the read before the write")
            assertEquals(emptyList(), dark.selections)

            // The route is listed without the level the person kept: no fallback, no level dropped.
            val lacking = FakePort().apply { afterRestart = listOf(Outcome.Ok(withRoute(variants = listOf("low")))) }
            assertEquals(
                PhoneRouteStatus.Pending(alias, PhoneRouteProblem.VariantUnsupported),
                PhoneRouteCoordinator(lacking).register(lacking.consent()),
            )
            assertEquals(emptyList(), lacking.selections)

            // The selection itself fails: pending, the old choice stays.
            val unsettled = FakePort().apply { selectResult = Outcome.Failed(Failure.Network(NetworkWhy.Refused)) }
            assertEquals(
                PhoneRouteStatus.Pending(alias, PhoneRouteProblem.SelectFailed),
                PhoneRouteCoordinator(unsettled).register(unsettled.consent()),
            )
            assertNull(unsettled.models.selected)
        }

    @Test
    fun `B-ROUTE-07-08 races after the write stop before the restart or the selection and cancel cleanly`() = runTest {
        // Work starts while the route is written: the running work is never interrupted.
        val working = FakePort()
        working.writer.gate = CompletableDeferred()
        val workingCoordinator = PhoneRouteCoordinator(working)
        val run = async { workingCoordinator.register(working.consent()) }
        runCurrent()
        assertTrue(workingCoordinator.running)
        assertEquals(PhoneRouteStatus.Failed(PhoneRouteProblem.AlreadyRunning),
            workingCoordinator.register(working.consent()), "a second tap writes nothing")
        working.idle = false
        working.writer.gate?.complete(Unit)
        assertEquals(PhoneRouteStatus.Pending(alias, PhoneRouteProblem.Busy), run.await())
        assertEquals(1, working.writer.inputs.size, "one write for two taps")
        assertEquals(0, working.restarts)

        // The server changes owner after the write: no restart for another owner.
        val moved = FakePort()
        moved.writer.gate = CompletableDeferred()
        val movedRun = async { PhoneRouteCoordinator(moved).register(moved.consent()) }
        runCurrent()
        moved.owner = false
        moved.writer.gate?.complete(Unit)
        assertEquals(PhoneRouteStatus.Pending(alias, PhoneRouteProblem.Stale), movedRun.await())
        assertEquals(0, moved.restarts)

        // Another choice is made while the restarted list is read: the newer choice stays, nothing is selected.
        val superseded = FakePort()
        superseded.onRead = { if (it == 2) superseded.revision++ }
        assertEquals(
            PhoneRouteStatus.Pending(alias, PhoneRouteProblem.Stale),
            PhoneRouteCoordinator(superseded).register(superseded.consent()),
        )
        assertEquals(emptyList(), superseded.selections)

        // Cancelled during the restart: said as pending, the next tap is not refused as running.
        val cancelled = FakePort()
        cancelled.restartGate = CompletableDeferred()
        val cancelledCoordinator = PhoneRouteCoordinator(cancelled)
        val cancelledRun = async { cancelledCoordinator.register(cancelled.consent()) }
        runCurrent()
        cancelledRun.cancel()
        runCurrent()
        assertEquals(PhoneRouteStatus.Pending(alias, PhoneRouteProblem.Cancelled), cancelled.published.last())
        assertFalse(cancelledCoordinator.running)
        assertEquals(emptyList(), cancelled.selections)
    }

    @Test
    fun `B-ROUTE-07-12 verification stops when the owner or choice changes and a blocked readback never counts`() =
        runTest {
            // The owner changes while the restarted list is still empty: no more reads, nothing selected.
            val moved = FakePort().apply { afterRestart = listOf(Outcome.Ok(cold), Outcome.Ok(withRoute())) }
            moved.onRead = { if (it == 2) moved.owner = false }
            assertEquals(
                PhoneRouteStatus.Pending(alias, PhoneRouteProblem.Stale),
                PhoneRouteCoordinator(moved).register(moved.consent()),
            )
            assertEquals(2, moved.catalogReads, "no read after the owner changed")
            assertEquals(emptyList(), moved.selections)

            // Another choice is made while the list is still empty: the same.
            val overtaken = FakePort().apply { afterRestart = listOf(Outcome.Ok(cold), Outcome.Ok(withRoute())) }
            overtaken.onRead = { if (it == 2) overtaken.revision++ }
            assertEquals(
                PhoneRouteStatus.Pending(alias, PhoneRouteProblem.Stale),
                PhoneRouteCoordinator(overtaken).register(overtaken.consent()),
            )
            assertEquals(2, overtaken.catalogReads)
            assertEquals(emptyList(), overtaken.selections)

            // The server acknowledged, but the conversation holds the route blocked, switched off or routed elsewhere.
            val held =
                listOf<Pair<String, (ComposerModel, String) -> ComposerModels>>(
                    "display only" to { c, v -> ComposerModels(selected = c, variant = v, displayOnly = true) },
                    "switched off" to { c, v -> ComposerModels(selected = c.copy(enabled = false), variant = v) },
                    "routes elsewhere" to { c, v ->
                        ComposerModels(selected = c.copy(upstreamModelId = "openai/gpt-5:floor"), variant = v)
                    },
                )
            for ((why, holds) in held) {
                val port = FakePort().apply { this.holds = holds }
                assertEquals(
                    PhoneRouteStatus.Pending(alias, PhoneRouteProblem.Stale),
                    PhoneRouteCoordinator(port).register(port.consent()),
                    why,
                )
            }
        }

    @Test
    fun `B-ROUTE-07-04 the exact listed route is selected at the kept level once and a listed pair needs no write`() =
        runTest {
            val port = FakePort()
            // The restarted server answers empty first, then fills its list.
            port.afterRestart = listOf(Outcome.Ok(cold), Outcome.Ok(withRoute()))
            val coordinator = PhoneRouteCoordinator(port)
            assertEquals(PhoneRouteStatus.Selected(alias, "high"), coordinator.register(port.consent()))
            assertEquals(1, port.writer.inputs.size)
            assertEquals(1, port.restarts)
            assertEquals(listOf(alias to "high"), port.selections, "the exact route at the kept level")
            assertEquals(
                listOf(
                    PhoneRouteStage.Checking,
                    PhoneRouteStage.Registering,
                    PhoneRouteStage.Restarting,
                    PhoneRouteStage.Verifying,
                    PhoneRouteStage.Selecting,
                ),
                port.published.filterIsInstance<PhoneRouteStatus.Working>().map { it.stage },
            )
            assertEquals(PhoneRouteStatus.Selected(alias, "high"), port.published.last())

            // Asked again for the same, already listed pair: selected with no write and no restart.
            port.revision++
            assertEquals(PhoneRouteStatus.Selected(alias, "high"), coordinator.register(port.consent()))
            assertEquals(1, port.writer.inputs.size)
            assertEquals(1, port.restarts)
        }
}
