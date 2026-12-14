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
import io.github.eslamasabry.oc.core.domain.events.HintKind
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
import io.github.eslamasabry.oc.engine.requests.ConnectionRequests
import io.github.eslamasabry.oc.engine.transcript.TranscriptAccessors
import io.github.eslamasabry.oc.engine.transcript.TranscriptEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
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
 * ROUTE-04: a reopened chat keeps the exact model and thinking level its session holds. An explicit OpenRouter
 * choice the list no longer offers (gone, disabled, or without that level) never sends under a sibling route or
 * with its level dropped; a fresh list or a valid pick lets it send again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GraphRouteRestoreTest {
    private val ref = ConversationRef(ProfileId("p"), SessionId("s"))
    private val profile =
        ServerProfile(
            ref.profileId,
            "Fixture",
            BackendKind.OpenCode2,
            ServerOrigin("https", "example.invalid", 443),
            ProfileTrust(null, null),
            false,
            null,
        )

    private val profiles =
        object : ComposerProfiles {
            override fun exists(profileId: String): Boolean = profileId == "p"

            override fun count(): Int = 1
        }

    private fun model(
        id: String,
        provider: String = "openrouter",
        enabled: Boolean = true,
        variants: List<String> = emptyList(),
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
        )

    /** "plain" is listed first and offers no thinking level: the sibling a silent fallback would take. */
    private fun snapshot(offEnabled: Boolean = false): CatalogSnapshot =
        CatalogSnapshot(
            providers =
                persistentListOf(
                    CatalogProvider("openrouter", "OpenRouter", true, null),
                    CatalogProvider("anthropic", "Anthropic", true, null),
                ),
            models =
                persistentListOf(
                    model("plain"),
                    model("low", variants = listOf("high", "medium")),
                    model("off", enabled = offEnabled, variants = listOf("high")),
                    model("sonnet", provider = "anthropic", variants = listOf("high")),
                    model("haiku", provider = "anthropic"),
                ),
            agents = persistentListOf(),
        )

    private fun empty(): CatalogSnapshot =
        CatalogSnapshot(persistentListOf(), persistentListOf(), persistentListOf())

    private class MemoryBacking(var savedSession: SavedSessionModel? = null) : RecentModelsBacking {
        override fun load(profile: String): List<Pair<String, String>> = emptyList()

        override fun save(profile: String, recent: List<Pair<String, String>>) = Unit

        override fun session(profile: String, session: String): SavedSessionModel? = savedSession

        override suspend fun rememberSession(
            profile: String,
            session: String,
            choice: SavedSessionModel?,
        ): Outcome<Unit> {
            savedSession = choice
            return Unit.ok()
        }
    }

    private class ScriptedOperations(var snapshot: CatalogSnapshot, val defaultModel: ModelRef?) :
        FakeOperationsGateway() {
        var catalogGate: CompletableDeferred<Unit>? = null

        /** A read that fails (after its gate, when one is set). */
        var catalogFailure: Failure? = null

        override suspend fun catalog(): Outcome<CatalogSnapshot> {
            catalogGate?.await()
            return catalogFailure?.let { Outcome.Failed(it) } ?: Outcome.Ok(snapshot)
        }

        override suspend fun chatDefaults(): Outcome<ChatDefaults> = Outcome.Ok(ChatDefaults(defaultModel, null))
    }

    /** The server session: setSessionModel records each call; reads answer what it holds now. */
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
                    Outcome.Ok(
                        read.value.copy(selection = SessionSelection(applied, appliedVariant, null, true, true))
                    )
            }
    }

    private inner class Fixture(
        private val test: TestScope,
        applied: ModelRef?,
        appliedVariant: String = "",
        defaultModel: ModelRef? = null,
        val backing: MemoryBacking = MemoryBacking(),
    ) {
        val base = FakeServerGateway(listOf(Session(ref.sessionId, time = SessionTime(idleMs = 20))))
        val gateway = SelectionGateway(base, applied, appliedVariant)
        val operations = ScriptedOperations(snapshot(), defaultModel)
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

                        override suspend fun connect(spec: GatewaySpec) =
                            Outcome.Ok(GatewayPair(gateway, operations))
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
        private val worlds = GraphChatWorlds(registry, setOf(drafts), setOf(backing))
        val world: ChatWorld by lazy { worlds.open(ref) }

        suspend fun open() {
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
        }

        /** Types [words] and sends them as the Send button does; the prompt is given time to reach the server. */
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

        fun choice(provider: String, id: String): ComposerModel =
            world.models.value.choices.first { it.providerId == provider && it.modelId == id }
    }

    @Test
    fun `B-ROUTE-04-01 a verified remote model event keeps its exact thinking level on a cold reopen`() = runTest {
        val backing = MemoryBacking()
        val f = Fixture(this, applied = ModelRef("openrouter", "plain"), backing = backing)
        f.open()
        assertIs<Outcome.Ok<Unit>>(f.world.loadModels())

        // Another client picks low at high; the server now holds exactly that.
        f.gateway.applied = ModelRef("openrouter", "low")
        f.gateway.appliedVariant = "high"
        f.base.events.emit(GatewayEvent.SessionSelection(ref.sessionId, ModelRef("openrouter", "low"), null, "high"))
        runCurrent()
        assertEquals("low", f.world.models.value.selected?.modelId)
        assertEquals("high", f.world.models.value.variant)
        assertEquals(SavedSessionModel("openrouter", "low", "high"), backing.savedSession)

        // An agent-only event changes no saved model.
        f.base.events.emit(GatewayEvent.SessionSelection(ref.sessionId, null, "plan", ""))
        runCurrent()
        assertEquals(SavedSessionModel("openrouter", "low", "high"), backing.savedSession)

        // Cold reopen: before the list arrives the chip already shows the saved level.
        val cold = Fixture(this, ModelRef("openrouter", "low"), "high", backing = backing)
        val gate = CompletableDeferred<Unit>()
        cold.operations.catalogGate = gate
        cold.open()
        val load = async { cold.world.loadModels() }
        runCurrent()
        assertTrue(cold.world.models.value.displayOnly)
        assertEquals("low", cold.world.models.value.selected?.modelId)
        assertEquals("high", cold.world.models.value.variant)

        gate.complete(Unit)
        assertIs<Outcome.Ok<Unit>>(load.await())
        assertFalse(cold.world.models.value.displayOnly)
        assertEquals("high", cold.world.models.value.variant)
        assertEquals(emptyList(), cold.gateway.calls, "a reopen asks the server for no model change")
    }

    @Test
    fun `B-ROUTE-04-02 a missing OpenRouter alias never sends on its first sibling and a valid pick recovers`() =
        runTest {
            val saved = SavedSessionModel("openrouter", "gone", "high")
            val f = Fixture(this, ModelRef("openrouter", "gone"), "high", backing = MemoryBacking(saved))
            f.open()

            val load = assertIs<Outcome.Failed>(f.world.loadModels())
            val state = f.world.models.value
            assertEquals(load.failure, state.failure, "the chat says the choice cannot be used")
            assertNotEquals("plain", state.selected?.modelId, "no sibling route is put in its place")
            assertNull(state.replaced)

            assertIs<Outcome.Failed>(f.send("hello"))
            assertEquals(emptyList(), f.sentModels(), "nothing was sent")
            assertEquals(emptyList(), f.gateway.calls, "no model was set on the server")
            assertEquals(saved, f.backing.savedSession, "the saved intent is kept, never a guess")

            // A valid pick (with a level that model offers) lets the chat send again.
            assertIs<Outcome.Ok<Unit>>(f.world.selectModel(f.choice("openrouter", "low"), "high"))
            assertNull(f.world.models.value.failure)
            assertIs<Outcome.Ok<Unit>>(f.send("hello"))
            assertEquals(listOf(ModelSelection(ModelRef("openrouter", "low"), "high")), f.sentModels())
        }

    @Test
    fun `B-ROUTE-04-03 a disabled OpenRouter choice cannot send until a fresh list enables it`() = runTest {
        val f = Fixture(this, ModelRef("openrouter", "off"), "high")
        f.open()

        assertIs<Outcome.Failed>(f.world.loadModels())
        assertNotNull(f.world.models.value.failure)
        assertIs<Outcome.Failed>(f.send("hello"))
        assertEquals(emptyList(), f.sentModels())
        assertEquals(emptyList(), f.gateway.calls)

        // The server lists the model enabled again: the same choice sends, at its own level.
        f.operations.snapshot = snapshot(offEnabled = true)
        f.base.events.emit(GatewayEvent.RefreshHint(HintKind("catalog")))
        runCurrent()
        assertNull(f.world.models.value.failure)
        assertEquals("off", f.world.models.value.selected?.modelId)
        assertIs<Outcome.Ok<Unit>>(f.send("hello"))
        assertEquals(listOf(ModelSelection(ModelRef("openrouter", "off"), "high")), f.sentModels())
        // The only model request is the send applying its own choice, never a sibling route.
        assertEquals(listOf(ModelRef("openrouter", "off") to "high"), f.gateway.calls)
    }

    @Test
    fun `B-ROUTE-04-04 an OpenRouter level the model lacks is not dropped and a remote pick recovers`() = runTest {
        val f = Fixture(this, ModelRef("openrouter", "plain"), "high")
        f.open()

        assertIs<Outcome.Failed>(f.world.loadModels())
        assertIs<Outcome.Failed>(f.send("hello"))
        assertEquals(emptyList(), f.sentModels(), "never sent without the level that was chosen")

        // A remote event naming a disabled route is not adopted: the chat re-reads and still refuses.
        f.gateway.applied = ModelRef("openrouter", "off")
        f.base.events.emit(GatewayEvent.SessionSelection(ref.sessionId, ModelRef("openrouter", "off"), null, "high"))
        runCurrent()
        assertNotNull(f.world.models.value.failure)
        assertIs<Outcome.Failed>(f.send("hello"))
        assertEquals(emptyList(), f.sentModels())

        // Another client picks a valid route and level: the chat follows it and sends.
        f.gateway.applied = ModelRef("openrouter", "low")
        f.base.events.emit(GatewayEvent.SessionSelection(ref.sessionId, ModelRef("openrouter", "low"), null, "high"))
        runCurrent()
        assertNull(f.world.models.value.failure)
        assertIs<Outcome.Ok<Unit>>(f.send("hello"))
        assertEquals(listOf(ModelSelection(ModelRef("openrouter", "low"), "high")), f.sentModels())
        assertEquals(listOf(ModelRef("openrouter", "low") to "high"), f.gateway.calls, "only the send's own choice")
    }

    @Test
    fun `B-ROUTE-04-05 a warming list keeps the saved intent and other providers keep their fallback`() = runTest {
        val saved = SavedSessionModel("openrouter", "low", "high")
        val f = Fixture(this, ModelRef("openrouter", "low"), "high", backing = MemoryBacking(saved))
        f.operations.snapshot = empty()
        f.open()
        assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
        assertNull(f.world.models.value.failure, "an empty list is not yet a refusal")
        assertEquals(saved, f.backing.savedSession)
        f.operations.snapshot = snapshot()
        f.base.events.emit(GatewayEvent.RefreshHint(HintKind("catalog")))
        runCurrent()
        assertEquals("low", f.world.models.value.selected?.modelId)
        assertEquals("high", f.world.models.value.variant)
        assertIs<Outcome.Ok<Unit>>(f.send("hello"))
        assertEquals(listOf(ModelSelection(ModelRef("openrouter", "low"), "high")), f.sentModels())

        // Another provider's gone model keeps its listed fallback, named on screen.
        val other = Fixture(this, ModelRef("anthropic", "gone"))
        other.open()
        assertIs<Outcome.Ok<Unit>>(other.world.loadModels())
        assertEquals("sonnet", other.world.models.value.selected?.modelId)
        assertNotNull(other.world.models.value.replaced)
        assertNull(other.world.models.value.failure)

        // The ordinary server default still applies when the session names no model.
        val fresh = Fixture(this, applied = null, defaultModel = ModelRef("openrouter", "low"))
        fresh.open()
        assertIs<Outcome.Ok<Unit>>(fresh.world.loadModels())
        assertTrue(fresh.world.models.value.usesDefault)
        assertEquals("low", fresh.world.models.value.selected?.modelId)
        assertNull(fresh.world.models.value.failure)
    }

    @Test
    fun `B-ROUTE-04-07 an unusable remote OpenRouter pick blocks sends at once while its refresh waits or fails`() =
        runTest {
            val f = Fixture(this, ModelRef("openrouter", "low"), "high")
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
            assertNull(f.world.models.value.failure, "the old choice is valid")

            // Another client picks a switched-off route; the re-read it causes is held, then fails.
            val gate = CompletableDeferred<Unit>()
            f.operations.catalogGate = gate
            f.operations.catalogFailure = Failure.Network(NetworkWhy.Refused)
            val off = ModelRef("openrouter", "off")
            f.gateway.applied = off
            f.base.events.emit(GatewayEvent.SessionSelection(ref.sessionId, off, null, "high"))
            runCurrent()
            assertNotNull(f.world.models.value.failure, "blocked before the re-read answers")
            assertIs<Outcome.Failed>(f.send("hello"))
            assertEquals("hello", f.world.draft.value.text, "the words stay in the box")

            gate.complete(Unit)
            runCurrent()
            assertIs<Outcome.Failed>(f.send("hello"))
            assertEquals("hello", f.world.draft.value.text)
            assertEquals(emptyList(), f.sentModels(), "no prompt under the old or the off route")
            assertTrue(f.world.pending.value.isEmpty(), "nothing waits in a queue")
            assertEquals(emptyList(), f.gateway.calls, "no model was set on the server")

            // A verified re-read that finds a route the list serves lets the chat send again.
            f.operations.catalogGate = null
            f.operations.catalogFailure = null
            f.gateway.applied = ModelRef("openrouter", "low")
            f.base.events.emit(GatewayEvent.RefreshHint(HintKind("catalog")))
            runCurrent()
            assertNull(f.world.models.value.failure)
            assertEquals("low", f.world.models.value.selected?.modelId)
            assertIs<Outcome.Ok<Unit>>(f.send("hello"))
            assertEquals(listOf(ModelSelection(ModelRef("openrouter", "low"), "high")), f.sentModels())
        }
}
