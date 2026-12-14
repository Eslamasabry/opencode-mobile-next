package io.github.eslamasabry.oc.feature.chat.world

import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.data.kv.FlutterPrefsCodec
import io.github.eslamasabry.oc.core.data.kv.InMemoryPrefsBackend
import io.github.eslamasabry.oc.core.data.kv.JavaListDecoder
import io.github.eslamasabry.oc.core.data.kv.PrefsKeyValueStore
import io.github.eslamasabry.oc.core.data.lane.DefaultWriterLanes
import io.github.eslamasabry.oc.core.data.migration.StateMigrationGate
import io.github.eslamasabry.oc.core.domain.GatewayFactory
import io.github.eslamasabry.oc.core.domain.GatewayPair
import io.github.eslamasabry.oc.core.domain.GatewaySpec
import io.github.eslamasabry.oc.core.domain.ProbeResult
import io.github.eslamasabry.oc.core.domain.ProbeTarget
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.domain.SessionSelectionGateway
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.CatalogModel
import io.github.eslamasabry.oc.core.model.CatalogProvider
import io.github.eslamasabry.oc.core.model.CatalogSnapshot
import io.github.eslamasabry.oc.core.model.CatalogVariant
import io.github.eslamasabry.oc.core.model.ChatDefaults
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.model.ModelSelection
import io.github.eslamasabry.oc.core.model.NewSession
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionSelection
import io.github.eslamasabry.oc.core.model.SessionStatus
import io.github.eslamasabry.oc.core.model.SessionTime
import io.github.eslamasabry.oc.core.testing.FakeOperationsGateway
import io.github.eslamasabry.oc.core.testing.FakeServerGateway
import io.github.eslamasabry.oc.core.testing.TestClock
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.engine.composer.drafts.ConversationDrafts
import io.github.eslamasabry.oc.engine.composer.drafts.Drafts
import io.github.eslamasabry.oc.engine.composer.store.ComposerProfiles
import io.github.eslamasabry.oc.engine.composer.store.MemoryComposerPrefs
import io.github.eslamasabry.oc.engine.composer.vault.AttachmentVault
import io.github.eslamasabry.oc.engine.composer.vault.MemoryPayloadStore
import io.github.eslamasabry.oc.engine.connection.ConnectionGraph
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.engine.connection.ConnectionSession
import io.github.eslamasabry.oc.engine.delivery.ConnectionDelivery
import io.github.eslamasabry.oc.engine.delivery.DeliveryStorage
import io.github.eslamasabry.oc.engine.delivery.receipts.ProfileDirectory
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRoute
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteHost
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteRefusal
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteWrite
import io.github.eslamasabry.oc.engine.requests.ConnectionRequests
import io.github.eslamasabry.oc.engine.transcript.TranscriptAccessors
import io.github.eslamasabry.oc.engine.transcript.TranscriptEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject

/**
 * ROUTE-07 through the real chat world: a consented OpenRouter route on this phone's own OpenCode 2 is written once,
 * loaded by the owner-fenced restart, verified in a fresh list and only then selected at the kept level, read back from
 * the server. Every other server never offers it, and the existing chat (sends, selections) keeps its rules.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GraphRouteSelectionTest {
    private val ref = ConversationRef(ProfileId("phone"), SessionId("s"))
    private val baseId = "anthropic/claude-sonnet-4"
    private val floor = "$baseId:floor"
    private val nitro = "$baseId:nitro"

    /** Every profile here has a loopback address: only the profile's own flag says the app runs it on this phone. */
    private fun profile(managedOnPhone: Boolean, backend: BackendKind) =
        ServerProfile(
            ref.profileId,
            "Fixture",
            backend,
            ServerOrigin("http", "127.0.0.1", 4096),
            ProfileTrust(null, null),
            managedOnPhone,
            null,
        )

    private val profiles =
        object : ComposerProfiles {
            override fun exists(profileId: String): Boolean = profileId == ref.profileId.raw

            override fun count(): Int = 1
        }

    private fun model(id: String, upstream: String? = id, variants: List<String> = listOf("high")): CatalogModel =
        CatalogModel(
            id = id,
            providerId = "openrouter",
            name = id,
            family = null,
            enabled = true,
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

    private fun catalog(vararg extra: CatalogModel): CatalogSnapshot =
        CatalogSnapshot(
            providers = persistentListOf(CatalogProvider("openrouter", "OpenRouter", true, null)),
            models = persistentListOf(model(baseId), model("openai/gpt-5"), *extra),
            agents = persistentListOf(),
        )

    private val cold = CatalogSnapshot(persistentListOf(), persistentListOf(), persistentListOf())

    private class Operations(var snapshot: CatalogSnapshot) : FakeOperationsGateway() {
        /** Answers served in order before [snapshot] (a restarted server filling its list). */
        val queued = ArrayDeque<CatalogSnapshot>()

        override suspend fun catalog(): Outcome<CatalogSnapshot> {
            if (queued.isNotEmpty()) snapshot = queued.removeFirst()
            return Outcome.Ok(snapshot)
        }

        override suspend fun chatDefaults(): Outcome<ChatDefaults> = Outcome.Ok(ChatDefaults(null, null))
    }

    private class Host(var exit: Int = OpenRouterRouteWrite.Added.code) : OpenRouterRouteHost {
        val inputs = mutableListOf<String>()
        var onRegister: () -> Unit = {}

        override suspend fun register(input: String): Outcome<Int> {
            inputs += input
            onRegister()
            return Outcome.Ok(exit)
        }
    }

    /** This phone's own server: the route host while it owns it, and the restart that loads [loads]. */
    private class Phone(val operations: Operations) : ChatPhoneServer {
        var owner = true
        var helper = false

        /** As ROUTE-06 answers for a server that is not this phone's own OpenCode 2: no route host at all. */
        var hostless = false
        val host = Host()
        var routeRestarts = 0
        var ordinaryRestarts = 0
        var restartGate: CompletableDeferred<Unit>? = null
        var loads: List<CatalogSnapshot> = emptyList()

        override fun runsHere(profile: ProfileId): Boolean = owner

        override suspend fun restart(profile: ProfileId): Outcome<Unit> {
            ordinaryRestarts++
            return Unit.ok()
        }

        override fun isAgentHelper(profile: ProfileId): Boolean = helper

        override fun openRouterRouteHost(profile: ProfileId): OpenRouterRouteHost? =
            host.takeIf { owner && !helper && !hostless }

        override suspend fun restartForRoute(profile: ProfileId): Outcome<Unit> {
            routeRestarts++
            restartGate?.await()
            operations.queued.addAll(loads)
            return Unit.ok()
        }
    }

    private class SelectionGateway(val base: FakeServerGateway, var applied: ModelRef?, var appliedVariant: String) :
        ServerGateway by base, SessionSelectionGateway {
        val calls = mutableListOf<Pair<ModelRef, String>>()

        override suspend fun setSessionModel(session: SessionId, model: ModelRef, variant: String): Outcome<Unit> {
            calls += model to variant
            applied = model
            appliedVariant = variant
            return Unit.ok()
        }

        override suspend fun setSessionAgent(session: SessionId, agent: String): Outcome<Unit> = Unit.ok()

        override suspend fun createSelectedSession(defaults: SessionSelection): Outcome<Session> =
            base.createSession(NewSession())

        override suspend fun session(id: SessionId): Outcome<Session> =
            when (val read = base.session(id)) {
                is Outcome.Failed -> read
                is Outcome.Ok ->
                    Outcome.Ok(read.value.copy(selection = SessionSelection(applied, appliedVariant, null, true, true)))
            }
    }

    private inner class Fixture(
        private val test: TestScope,
        managedOnPhone: Boolean = true,
        withPhone: Boolean = true,
        backend: BackendKind = BackendKind.OpenCode2,
    ) {
        private val profile = profile(managedOnPhone, backend)
        val base = FakeServerGateway(listOf(Session(ref.sessionId, time = SessionTime(idleMs = 20))))
        val gateway = SelectionGateway(base, ModelRef("openrouter", baseId), "high")
        val operations = Operations(catalog())
        val phone = Phone(operations)
        private val dispatcher = StandardTestDispatcher(test.testScheduler)
        private val dispatchers = TestDispatchers(dispatcher)
        private val clock = TestClock()
        private val app = AppCoroutineScope(test.backgroundScope.coroutineContext)
        private val kv =
            PrefsKeyValueStore(
                InMemoryPrefsBackend(),
                FlutterPrefsCodec(JavaListDecoder.Unsupported),
                StateMigrationGate.alwaysOpen(),
                dispatcher,
            )
        private val storage = DeliveryStorage(kv, DefaultWriterLanes(), ProfileDirectory { true })
        private val drafts =
            ConversationDrafts(
                Drafts(MemoryComposerPrefs(), AttachmentVault(MemoryPayloadStore()), profiles, TestClock()),
                app,
                dispatchers,
            )
        private val registry =
            ConnectionRegistry(
                setOf(
                    object : GatewayFactory {
                        override val backend = profile.backend

                        override suspend fun probe(target: ProbeTarget): Outcome<ProbeResult> =
                            Outcome.Failed(Failure.Network(NetworkWhy.Refused))

                        override suspend fun connect(spec: GatewaySpec) = Outcome.Ok(GatewayPair(gateway, operations))
                    }
                ),
                { p, pair, scope ->
                    object : ConnectionGraph, ChatGraphAccessors, TranscriptAccessors {
                        override val profile = p
                        override val scope = scope
                        override val session = ConnectionSession(p, pair.live, scope)
                        override val chatDelivery =
                            ConnectionDelivery(pair.live, p, scope, clock, setOf(storage), dispatchers)
                        override val chatRequests = ConnectionRequests(pair.live, scope, dispatchers, clock)
                        override val chatGateway = pair.live
                        override val chatOperations = pair.operations
                        override val transcriptEngine = TranscriptEngine(pair.live, dispatchers, clock, scope)
                    }
                },
                app,
                dispatchers,
            )
        private val worlds =
            GraphChatWorlds(registry, setOf(drafts), phoneServers = if (withPhone) setOf(phone) else emptySet())
        val world: ChatWorld by lazy { worlds.open(ref) }

        /** [listed]: the model list must load (another backend's list may not; the route never depends on it). */
        suspend fun open(listed: Boolean = true) {
            base.capabilities.value =
                base.capabilities.value.copy(
                    serverCatalog = true,
                    sessionModelProviderSwitching = true,
                    agentSelection = true,
                )
            base.events.connect()
            registry.open(profile)
            world
            test.runCurrent()
            val models = world.loadModels()
            if (listed) assertIs<Outcome.Ok<Unit>>(models)
        }

        fun consent(
            route: OpenRouterRoute = OpenRouterRoute.Floor,
            variant: String = "high",
            confirmed: Boolean = true,
            revision: Long = world.models.value.selectionRevision,
        ): PhoneRouteConsent = PhoneRouteConsent(ref, baseId, baseId, route, variant, revision, confirmed)

        suspend fun send(words: String): Outcome<Unit> {
            world.draftChanged(words)
            test.runCurrent()
            val sent = world.send(words)
            test.runCurrent()
            test.advanceTimeBy(60)
            test.runCurrent()
            return sent
        }

        fun sentModels(): List<ModelSelection?> = base.sentPrompts.map { it.second.model }

        fun nothingChanged(why: String) {
            assertEquals(emptyList(), phone.host.inputs, "$why: nothing written")
            assertEquals(0, phone.routeRestarts, "$why: nothing restarted")
            assertEquals(0, phone.ordinaryRestarts, "$why: the ordinary restart is never used")
            assertEquals(emptyList(), gateway.calls, "$why: no model set on the server")
        }
    }

    @Test
    fun `B-ROUTE-07-01 only this phone's own app-managed OpenCode offers a route and only with the person's yes`() =
        runTest {
            val eligible = Fixture(this)
            eligible.open()
            assertTrue(eligible.world.models.value.canRegisterOpenRouterRoute)
            assertEquals(
                PhoneRouteStatus.Failed(PhoneRouteProblem.NoConsent),
                eligible.world.registerOpenRouterRoute(eligible.consent(confirmed = false)),
            )
            eligible.nothingChanged("no yes")

            // A loopback address alone is never this phone: a saved remote server (a tunnel) is not offered.
            val tunnel = Fixture(this, managedOnPhone = false)
            tunnel.open()
            // A desktop or remote server has no phone binding at all.
            val desktop = Fixture(this, withPhone = false)
            desktop.open()
            // The agents' helper and a server another profile now owns are not offered either.
            val helper = Fixture(this).apply { phone.helper = true }
            helper.open()
            val moved = Fixture(this).apply { phone.owner = false }
            moved.open()
            for ((why, f) in listOf("tunnel" to tunnel, "desktop" to desktop, "helper" to helper, "moved" to moved)) {
                assertFalse(f.world.models.value.canRegisterOpenRouterRoute, why)
                assertEquals(
                    PhoneRouteStatus.Failed(PhoneRouteProblem.Unavailable),
                    f.world.registerOpenRouterRoute(f.consent()),
                    why,
                )
                f.nothingChanged(why)
            }
            // The default chat world offers nothing.
            assertFalse(ComposerModels().canRegisterOpenRouterRoute)
        }

    @Test
    fun `B-ROUTE-07-02 a consented route is written once, loaded, verified fresh and selected at the kept level`() =
        runTest {
            val f = Fixture(this)
            f.open()
            // The restarted server answers with an empty list first, then lists the route.
            f.phone.loads = listOf(cold, catalog(model(floor)))

            val result = f.world.registerOpenRouterRoute(f.consent())

            assertEquals(PhoneRouteStatus.Selected(floor, "high"), result)
            assertEquals(1, f.phone.host.inputs.size, "one write")
            assertEquals(1, f.phone.routeRestarts, "one owner-fenced restart")
            assertEquals(0, f.phone.ordinaryRestarts)
            assertEquals(listOf(ModelRef("openrouter", floor) to "high"), f.gateway.calls, "the exact route and level")
            val models = f.world.models.value
            assertEquals(floor, models.selected?.modelId)
            assertEquals(floor, models.selected?.upstreamModelId)
            assertEquals("high", models.variant)
            assertEquals(PhoneRouteStatus.Selected(floor, "high"), models.routeStatus)

            // Asked again: the listed exact pair needs no write and no restart, and stays selected.
            assertEquals(PhoneRouteStatus.Selected(floor, "high"), f.world.registerOpenRouterRoute(f.consent()))
            assertEquals(1, f.phone.host.inputs.size)
            assertEquals(1, f.phone.routeRestarts)

            // The chat sends on it as on any verified choice.
            assertIs<Outcome.Ok<Unit>>(f.send("hello"))
            assertEquals(listOf(ModelSelection(ModelRef("openrouter", floor), "high")), f.sentModels())
        }

    @Test
    fun `B-ROUTE-07-03 sends wait and a second tap does nothing while a route registers, a refusal restarts nothing`() =
        runTest {
            val f = Fixture(this)
            f.open()
            f.phone.loads = listOf(catalog(model(floor)))
            f.phone.restartGate = CompletableDeferred()
            val run = async { f.world.registerOpenRouterRoute(f.consent()) }
            runCurrent()
            assertIs<PhoneRouteStatus.Working>(f.world.models.value.routeStatus)

            assertIs<Outcome.Failed>(f.send("hello"), "no message leaves while the server may restart")
            assertEquals("hello", f.world.draft.value.text, "the words stay in the box")
            assertEquals(emptyList(), f.sentModels())
            assertEquals(
                PhoneRouteStatus.Failed(PhoneRouteProblem.AlreadyRunning),
                f.world.registerOpenRouterRoute(f.consent()),
            )

            f.phone.restartGate?.complete(Unit)
            assertEquals(PhoneRouteStatus.Selected(floor, "high"), run.await())
            assertEquals(1, f.phone.host.inputs.size, "one write for two taps")
            assertEquals(1, f.phone.routeRestarts)

            // The writer refuses the other route: nothing restarts and the chosen route stays.
            f.phone.host.exit = OpenRouterRouteWrite.HandManaged.code
            assertEquals(
                PhoneRouteStatus.Failed(PhoneRouteProblem.Refused, OpenRouterRouteRefusal.HandManaged),
                f.world.registerOpenRouterRoute(f.consent(route = OpenRouterRoute.Nitro)),
            )
            assertEquals(2, f.phone.host.inputs.size)
            assertEquals(1, f.phone.routeRestarts, "no restart after a refusal")
            assertEquals(floor, f.world.models.value.selected?.modelId)
            assertTrue(nitro !in f.gateway.calls.map { it.first.modelId })

            assertIs<Outcome.Ok<Unit>>(f.send("hello"), "sends go again once it ended")
            assertEquals(listOf(ModelSelection(ModelRef("openrouter", floor), "high")), f.sentModels())
        }

    @Test
    fun `B-ROUTE-07-09 a consent for an older selection or one overtaken during the restart never selects the route`() =
        runTest {
            val f = Fixture(this)
            f.open()
            val seen = f.consent()

            // Another client picks a listed model: the person's yes was for the choice before it.
            val other = ModelRef("openrouter", "openai/gpt-5")
            f.gateway.applied = other
            f.base.events.emit(GatewayEvent.SessionSelection(ref.sessionId, other, null, "high"))
            runCurrent()
            assertEquals(PhoneRouteStatus.Failed(PhoneRouteProblem.Stale), f.world.registerOpenRouterRoute(seen))
            f.nothingChanged("older selection")

            // A pick made while the server restarts wins: the route waits on the phone, unselected.
            f.phone.loads = listOf(catalog(model(floor)))
            f.phone.restartGate = CompletableDeferred()
            val run = async { f.world.registerOpenRouterRoute(f.consent()) }
            runCurrent()
            val back = ModelRef("openrouter", baseId)
            f.gateway.applied = back
            f.base.events.emit(GatewayEvent.SessionSelection(ref.sessionId, back, null, "high"))
            runCurrent()
            f.phone.restartGate?.complete(Unit)
            assertEquals(PhoneRouteStatus.Pending(floor, PhoneRouteProblem.Stale), run.await())
            assertEquals(1, f.phone.host.inputs.size)
            assertEquals(1, f.phone.routeRestarts, "no second restart")
            assertEquals(emptyList(), f.gateway.calls, "the route was never selected")
            assertEquals(baseId, f.world.models.value.selected?.modelId, "the newer choice stays")
        }

    @Test
    fun `B-ROUTE-07-11 work anywhere on the phone's server, unread statuses or another backend stop the route`() =
        runTest {
            val other = SessionId("other")
            // Another conversation of the same server runs a reply: restarting would cut it off.
            val elsewhere = Fixture(this)
            elsewhere.open()
            elsewhere.base.statuses = persistentMapOf(other to SessionStatus.Busy)
            assertEquals(
                PhoneRouteStatus.Failed(PhoneRouteProblem.Busy),
                elsewhere.world.registerOpenRouterRoute(elsewhere.consent()),
            )
            elsewhere.nothingChanged("another conversation runs")

            // A sub-agent started (seen from the live events, before any status read says so).
            val child = Fixture(this)
            child.open()
            child.base.events.emit(GatewayEvent.RunStarted(other))
            runCurrent()
            assertEquals(
                PhoneRouteStatus.Failed(PhoneRouteProblem.Busy),
                child.world.registerOpenRouterRoute(child.consent()),
            )
            child.nothingChanged("a sub-agent runs")

            // The server's status list cannot be read: unknown is never taken for idle.
            val unread = Fixture(this)
            unread.open()
            unread.base.failNext = Failure.Network(NetworkWhy.Refused)
            assertEquals(
                PhoneRouteStatus.Failed(PhoneRouteProblem.Busy),
                unread.world.registerOpenRouterRoute(unread.consent()),
            )
            unread.nothingChanged("statuses unread")

            // Work starts while the route is written: written, but the server is not restarted under it.
            val late = Fixture(this)
            late.open()
            late.phone.loads = listOf(catalog(model(floor)))
            late.phone.host.onRegister = { late.base.statuses = persistentMapOf(other to SessionStatus.Retry) }
            assertEquals(
                PhoneRouteStatus.Pending(floor, PhoneRouteProblem.Busy),
                late.world.registerOpenRouterRoute(late.consent()),
            )
            assertEquals(1, late.phone.host.inputs.size)
            assertEquals(0, late.phone.routeRestarts, "no restart while work runs")
            assertEquals(emptyList(), late.gateway.calls)

            // Another backend saved as this phone's server: the phone hands out no route host for it, and the chat
            // offers nothing although the server runs here, is managed on this phone and switches models.
            val paseo = Fixture(this, backend = BackendKind.Paseo).apply { phone.hostless = true }
            paseo.open(listed = false)
            assertTrue(paseo.world.serverOnThisPhone)
            assertFalse(paseo.world.models.value.canRegisterOpenRouterRoute)
            assertEquals(
                PhoneRouteStatus.Failed(PhoneRouteProblem.Unavailable),
                paseo.world.registerOpenRouterRoute(paseo.consent()),
            )
            paseo.nothingChanged("another backend")

            // An OpenCode 2 row the phone gives no host for (a move still pending, say): the same refusal.
            val hostless = Fixture(this).apply { phone.hostless = true }
            hostless.open()
            assertTrue(hostless.world.capabilities.value.sessionModelProviderSwitching)
            assertFalse(hostless.world.models.value.canRegisterOpenRouterRoute)
            assertEquals(
                PhoneRouteStatus.Failed(PhoneRouteProblem.Unavailable),
                hostless.world.registerOpenRouterRoute(hostless.consent()),
            )
            hostless.nothingChanged("no route host")
        }
}
