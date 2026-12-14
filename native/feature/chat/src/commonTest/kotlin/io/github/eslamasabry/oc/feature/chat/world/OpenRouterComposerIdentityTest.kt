package io.github.eslamasabry.oc.feature.chat.world

import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.common.ok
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
import io.github.eslamasabry.oc.core.model.ModelCost
import io.github.eslamasabry.oc.core.model.ModelRef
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
import io.github.eslamasabry.oc.engine.connection.ConnectionGraph
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.engine.connection.ConnectionSession
import io.github.eslamasabry.oc.engine.delivery.ConnectionDelivery
import io.github.eslamasabry.oc.engine.requests.ConnectionRequests
import io.github.eslamasabry.oc.engine.transcript.TranscriptAccessors
import io.github.eslamasabry.oc.engine.transcript.TranscriptEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject

/**
 * ROUTE-03: live chat picker (`GraphChatWorld.loadModels` / `selectModel` / remote updates)
 * exposes upstream `modelID` alongside the unchanged canonical catalog ID, preserving variants,
 * disabled guards, duplicates, missing upstreams and non-OpenRouter controls.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenRouterComposerIdentityTest {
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

    private data class ModelSpec(
        val id: String,
        val provider: String = "openrouter",
        val name: String = id,
        val enabled: Boolean = true,
        val variants: List<CatalogVariant> = emptyList(),
        val cost: ModelCost? = null,
        val upstreamModelId: String? = null,
    )

    private fun catalogModel(spec: ModelSpec): CatalogModel =
        CatalogModel(
            id = spec.id,
            providerId = spec.provider,
            name = spec.name,
            family = null,
            enabled = spec.enabled,
            status = "active",
            contextLimit = 128_000,
            outputLimit = 4_096,
            reasoning = false,
            attachments = true,
            tools = true,
            variants = spec.variants.toImmutableList(),
            cost = spec.cost,
            releasedAtMs = null,
            upstreamModelId = spec.upstreamModelId,
        )

    private fun variant(id: String, disabled: Boolean = false): CatalogVariant =
        CatalogVariant(id = id, disabled = disabled, options = JsonObject(emptyMap()))

    private fun sampleSnapshot(): CatalogSnapshot =
        CatalogSnapshot(
            providers =
                persistentListOf(
                    CatalogProvider("openrouter", "OpenRouter", true, null),
                    CatalogProvider("anthropic", "Anthropic", true, null),
                    CatalogProvider("openai", "OpenAI", true, null),
                ),
            models =
                persistentListOf(
                    catalogModel(
                        ModelSpec(
                            id = "low",
                            name = "Kimi Low",
                            variants =
                                listOf(
                                    variant("high"),
                                    variant("medium"),
                                    variant("legacy", disabled = true),
                                ),
                            cost = ModelCost(0.6, 2.5, 0.15, 0.3),
                            upstreamModelId = "moonshotai/kimi-k2:floor",
                        )
                    ),
                    catalogModel(
                        ModelSpec(
                            id = "low-alt",
                            name = "Kimi Low Backup",
                            variants = listOf(variant("high")),
                            upstreamModelId = "moonshotai/kimi-k2:floor",
                        )
                    ),
                    catalogModel(
                        ModelSpec(
                            id = "fast",
                            name = "Kimi Fast",
                            variants = listOf(variant("high")),
                            upstreamModelId = "moonshotai/kimi-k2:nitro",
                        )
                    ),
                    catalogModel(
                        ModelSpec(
                            id = "moonshotai/kimi-k2",
                            name = "Kimi K2",
                            upstreamModelId = "moonshotai/kimi-k2",
                        )
                    ),
                    catalogModel(ModelSpec(id = "no-up", name = "No Upstream")),
                    catalogModel(
                        ModelSpec(
                            id = "disabled-low",
                            name = "Disabled Low",
                            enabled = false,
                            upstreamModelId = "moonshotai/kimi-k2:floor",
                        )
                    ),
                    catalogModel(
                        ModelSpec(
                            id = "claude-fable-5-2-fast",
                            provider = "anthropic",
                            name = "Claude Fable 5.2 Fast",
                            variants = listOf(variant("high")),
                            upstreamModelId = "claude-fable-5-2",
                        )
                    ),
                    CatalogModel(
                        id = "gpt-5",
                        providerId = "openai",
                        name = "GPT-5",
                        family = null,
                        enabled = true,
                        status = "active",
                        contextLimit = 128_000,
                        outputLimit = 4_096,
                        reasoning = false,
                        attachments = true,
                        tools = true,
                        variants = persistentListOf(),
                        cost = null,
                        releasedAtMs = null,
                    ),
                ),
            agents = persistentListOf(),
        )

    private class MemoryBacking(var savedSession: SavedSessionModel? = null) : RecentModelsBacking {
        private val recent = HashMap<String, List<Pair<String, String>>>()
        private val favs = HashMap<String, MutableList<Pair<String, String>>>()

        override fun load(profile: String): List<Pair<String, String>> = recent[profile].orEmpty()

        override fun save(profile: String, recent: List<Pair<String, String>>) {
            this.recent[profile] = recent
        }

        override fun session(profile: String, session: String): SavedSessionModel? = savedSession

        override suspend fun rememberSession(
            profile: String,
            session: String,
            choice: SavedSessionModel?,
        ): Outcome<Unit> {
            savedSession = choice
            return Unit.ok()
        }

        override fun favorites(profile: String): List<Pair<String, String>> =
            favs[profile].orEmpty()

        override suspend fun toggleFavorite(
            profile: String,
            provider: String,
            model: String,
        ): Outcome<Unit> {
            val list = favs.getOrPut(profile) { mutableListOf() }
            val key = provider to model
            if (!list.remove(key)) list.add(key)
            return Unit.ok()
        }
    }

    private class ScriptedOperations(
        var snapshot: CatalogSnapshot,
        var defaultModel: ModelRef? = null,
    ) : FakeOperationsGateway() {
        var catalogGate: CompletableDeferred<Unit>? = null

        override suspend fun catalog(): Outcome<CatalogSnapshot> {
            catalogGate?.await()
            return Outcome.Ok(snapshot)
        }

        override suspend fun chatDefaults(): Outcome<ChatDefaults> =
            Outcome.Ok(ChatDefaults(defaultModel, null))
    }

    private class SelectionGateway(
        val base: FakeServerGateway,
        var applied: ModelRef?,
        var appliedVariant: String = "",
    ) : ServerGateway by base, SessionSelectionGateway {
        val calls = mutableListOf<Pair<ModelRef, String>>()

        override suspend fun setSessionModel(
            session: SessionId,
            model: ModelRef,
            variant: String,
        ): Outcome<Unit> {
            calls += model to variant
            applied = model
            appliedVariant = variant
            return Unit.ok()
        }

        override suspend fun setSessionAgent(session: SessionId, agent: String): Outcome<Unit> =
            Unit.ok()

        override suspend fun createSelectedSession(defaults: SessionSelection): Outcome<Session> =
            base.createSession(NewSession())

        override suspend fun session(id: SessionId): Outcome<Session> =
            when (val read = base.session(id)) {
                is Outcome.Failed -> read
                is Outcome.Ok ->
                    Outcome.Ok(
                        read.value.copy(
                            selection =
                                SessionSelection(applied, appliedVariant, null, true, true)
                        )
                    )
            }
    }

    private inner class Fixture(
        private val test: TestScope,
        applied: ModelRef? = null,
        appliedVariant: String = "",
        defaultModel: ModelRef? = ModelRef("openrouter", "fast"),
        val backing: MemoryBacking = MemoryBacking(),
    ) {
        val base = FakeServerGateway(listOf(Session(ref.sessionId, time = SessionTime(idleMs = 20))))
        val gateway = SelectionGateway(base, applied, appliedVariant)
        val operations = ScriptedOperations(sampleSnapshot(), defaultModel)
        private val dispatcher = StandardTestDispatcher(test.testScheduler)
        private val dispatchers = TestDispatchers(dispatcher)
        private val clock = TestClock()
        private val app = AppCoroutineScope(test.backgroundScope.coroutineContext)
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
                            ConnectionDelivery(pair.live, p, scope, clock, emptySet(), dispatchers)
                        override val chatRequests =
                            ConnectionRequests(pair.live, scope, dispatchers, clock)
                        override val chatGateway = pair.live
                        override val chatOperations = pair.operations
                        override val transcriptEngine =
                            TranscriptEngine(pair.live, dispatchers, clock, scope)
                    }
                },
                app,
                dispatchers,
            )
        private val worlds = GraphChatWorlds(registry, recentBackings = setOf(backing))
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
    }

    @Test
    fun `B-ROUTE-03-04 live picker carries upstream identity across choices selection defaults and cache`() =
        runTest {
            val f =
                Fixture(
                    this,
                    applied = ModelRef("openrouter", "low"),
                    appliedVariant = "high",
                    backing = MemoryBacking(SavedSessionModel("openrouter", "low", "high")),
                )
            val gate = CompletableDeferred<Unit>()
            f.operations.catalogGate = gate
            f.open()
            val load = async { f.world.loadModels() }
            runCurrent()
            assertTrue(f.world.models.value.displayOnly)
            assertEquals("low", f.world.models.value.selected?.modelId)
            assertNull(f.world.models.value.selected?.upstreamModelId)

            gate.complete(Unit)
            assertIs<Outcome.Ok<Unit>>(load.await())
            val state = f.world.models.value
            assertFalse(state.displayOnly)
            val byKey = state.choices.associateBy { it.providerId to it.modelId }
            assertEquals("moonshotai/kimi-k2:floor", byKey.getValue("openrouter" to "low").upstreamModelId)
            assertEquals("moonshotai/kimi-k2:floor", byKey.getValue("openrouter" to "low-alt").upstreamModelId)
            assertEquals("moonshotai/kimi-k2:nitro", byKey.getValue("openrouter" to "fast").upstreamModelId)
            assertEquals("moonshotai/kimi-k2", byKey.getValue("openrouter" to "moonshotai/kimi-k2").upstreamModelId)
            assertNull(byKey.getValue("openrouter" to "no-up").upstreamModelId)
            assertFalse(byKey.getValue("openrouter" to "disabled-low").enabled)
            assertEquals("moonshotai/kimi-k2:floor", byKey.getValue("openrouter" to "disabled-low").upstreamModelId)
            assertEquals("claude-fable-5-2", byKey.getValue("anthropic" to "claude-fable-5-2-fast").upstreamModelId)
            assertNull(byKey.getValue("openai" to "gpt-5").upstreamModelId)
            val selected = assertNotNull(state.selected)
            assertEquals("low", selected.modelId)
            assertEquals("moonshotai/kimi-k2:floor", selected.upstreamModelId)
            assertEquals(0.6, selected.inputCost)
            assertEquals(2.5, selected.outputCost)
            assertEquals(listOf("high", "medium"), selected.variants)
            assertEquals("high", state.variant)
            assertEquals("moonshotai/kimi-k2:nitro", state.serverDefault?.upstreamModelId)
        }

    @Test
    fun `B-ROUTE-03-04 selecting aliases keeps exact catalog id variant and recents`() = runTest {
        val f = Fixture(this, applied = ModelRef("openrouter", "low"), appliedVariant = "high")
        f.open()
        assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
        val byKey = f.world.models.value.choices.associateBy { it.providerId to it.modelId }

        assertIs<Outcome.Ok<Unit>>(f.world.selectModel(byKey.getValue("openrouter" to "low-alt"), "high"))
        assertEquals("low-alt", f.world.models.value.selected?.modelId)
        assertEquals("moonshotai/kimi-k2:floor", f.world.models.value.selected?.upstreamModelId)

        assertIs<Outcome.Ok<Unit>>(f.world.selectModel(byKey.getValue("openrouter" to "fast"), "default"))
        assertEquals("fast", f.world.models.value.selected?.modelId)
        assertEquals("moonshotai/kimi-k2:nitro", f.world.models.value.selected?.upstreamModelId)
        assertEquals("", f.world.models.value.variant)

        assertIs<Outcome.Ok<Unit>>(f.world.selectModel(byKey.getValue("openrouter" to "moonshotai/kimi-k2"), ""))
        assertEquals("moonshotai/kimi-k2", f.world.models.value.selected?.upstreamModelId)

        assertIs<Outcome.Ok<Unit>>(
            f.world.selectModel(byKey.getValue("anthropic" to "claude-fable-5-2-fast"), "high")
        )
        assertEquals("claude-fable-5-2", f.world.models.value.selected?.upstreamModelId)

        assertEquals(
            listOf(
                ModelRef("openrouter", "low-alt") to "high",
                ModelRef("openrouter", "fast") to "",
                ModelRef("openrouter", "moonshotai/kimi-k2") to "",
                ModelRef("anthropic", "claude-fable-5-2-fast") to "high",
            ),
            f.gateway.calls,
        )
        assertEquals(
            listOf("claude-fable-5-2", "moonshotai/kimi-k2", "moonshotai/kimi-k2:nitro", "moonshotai/kimi-k2:floor"),
            f.world.models.value.recent.map { it.upstreamModelId },
        )
    }

    @Test
    fun `B-ROUTE-03-04 disabled entry unsupported variant favorites remote sync and defaults stay intact`() =
        runTest {
            val legacy = ComposerModel("openai", "gpt-5", "GPT-5", supportsAttachments = true)
            assertNull(legacy.upstreamModelId)

            val f = Fixture(this, applied = null, defaultModel = ModelRef("openrouter", "fast"))
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
            assertTrue(f.world.models.value.usesDefault)
            assertEquals("fast", f.world.models.value.selected?.modelId)
            assertEquals("moonshotai/kimi-k2:nitro", f.world.models.value.selected?.upstreamModelId)

            val byKey = f.world.models.value.choices.associateBy { it.providerId to it.modelId }
            val low = byKey.getValue("openrouter" to "low")
            val disabled = byKey.getValue("openrouter" to "disabled-low")

            assertEquals(
                Failure.Refused(RefusalReason.StaleScope),
                assertIs<Outcome.Failed>(f.world.selectModel(disabled, "")).failure,
            )
            assertEquals(
                Failure.Refused(RefusalReason.StaleScope),
                assertIs<Outcome.Failed>(f.world.selectModel(low, "ultra")).failure,
            )
            assertEquals(emptyList(), f.gateway.calls)

            assertIs<Outcome.Ok<Unit>>(f.world.toggleModelFavorite(low))
            assertEquals(
                listOf("moonshotai/kimi-k2:floor"),
                f.world.models.value.favorites.map { it.upstreamModelId },
            )

            f.base.events.emit(
                GatewayEvent.SessionSelection(ref.sessionId, ModelRef("openrouter", "low"), null, "medium")
            )
            runCurrent()
            assertEquals("low", f.world.models.value.selected?.modelId)
            assertEquals("moonshotai/kimi-k2:floor", f.world.models.value.selected?.upstreamModelId)
            assertEquals("medium", f.world.models.value.variant)
        }

    @Test
    fun `B-ROUTE-03-04 empty catalog then catalog refresh hint populates upstream identity and configured costs`() =
        runTest {
            val f =
                Fixture(
                    this,
                    applied = ModelRef("openrouter", "low"),
                    appliedVariant = "high",
                    defaultModel = ModelRef("openrouter", "fast"),
                )
            f.operations.snapshot = CatalogSnapshot(persistentListOf(), persistentListOf(), persistentListOf())
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
            assertTrue(f.world.models.value.choices.isEmpty())
            assertNull(f.world.models.value.selected)
            assertEquals(SavedSessionModel("openrouter", "low", "high"), f.backing.savedSession)

            f.operations.snapshot = sampleSnapshot()
            f.base.events.emit(GatewayEvent.RefreshHint(HintKind("catalog")))
            runCurrent()

            val state = f.world.models.value
            val selected = assertNotNull(state.selected)
            assertEquals("openrouter", selected.providerId)
            assertEquals("low", selected.modelId)
            assertEquals("moonshotai/kimi-k2:floor", selected.upstreamModelId)
            assertTrue(selected.enabled)
            assertEquals(0.6, selected.inputCost)
            assertEquals(2.5, selected.outputCost)
            assertEquals(listOf("high", "medium"), selected.variants)
            assertEquals("high", state.variant)
            assertEquals("moonshotai/kimi-k2:nitro", state.serverDefault?.upstreamModelId)
        }
}
