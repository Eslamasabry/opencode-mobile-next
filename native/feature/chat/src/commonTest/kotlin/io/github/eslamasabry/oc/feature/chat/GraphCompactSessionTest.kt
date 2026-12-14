package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.BusyKind
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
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
import io.github.eslamasabry.oc.core.domain.ServerOperationsGateway
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.CatalogModel
import io.github.eslamasabry.oc.core.model.CatalogProvider
import io.github.eslamasabry.oc.core.model.CatalogSnapshot
import io.github.eslamasabry.oc.core.model.ChatDefaults
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.core.model.Session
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
import io.github.eslamasabry.oc.feature.chat.world.ChatGraphAccessors
import io.github.eslamasabry.oc.feature.chat.world.ChatWorld
import io.github.eslamasabry.oc.feature.chat.world.GraphChatWorlds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * SHORTEN-02: GraphChatWorld.compact through a real connection graph and a recording operations gateway. OpenCode 2
 * picks its own model for a compaction (its compact body has no model), so a conversation with no model chosen on the
 * phone shortens; a backend that needs the caller's model is never handed a made-up one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GraphCompactSessionTest {
    private val ref = ConversationRef(ProfileId("p"), SessionId("ses_a1"))
    private val other = ConversationRef(ProfileId("p"), SessionId("ses_b2"))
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

    /** OpenCode 2's operations as the chat sees them: both compact calls are recorded with their session. */
    private open class RecordingOperations : FakeOperationsGateway() {
        val calls = mutableListOf<String>()
        var answer: Outcome<Unit> = Outcome.Ok(Unit)
        var catalog: Outcome<CatalogSnapshot> = Outcome.Failed(Failure.Unavailable(FeatureId("serverCatalog")))
        var defaults: Outcome<ChatDefaults> = Outcome.Ok(ChatDefaults(null, null))

        override suspend fun catalog(): Outcome<CatalogSnapshot> = catalog

        override suspend fun chatDefaults(): Outcome<ChatDefaults> = defaults

        override suspend fun compactSession(id: SessionId, model: ModelRef): Outcome<Unit> {
            calls += "${id.raw} with ${model.providerId}/${model.modelId}"
            return answer
        }

        override suspend fun compactSessionWithServerModel(id: SessionId): Outcome<Unit> {
            calls += "${id.raw} with the server's model"
            return answer
        }
    }

    /** A backend that can only shorten with the caller's model: it keeps the interface default for the other call. */
    private class ModelOnlyOperations : FakeOperationsGateway() {
        val calls = mutableListOf<String>()

        override suspend fun compactSession(id: SessionId, model: ModelRef): Outcome<Unit> {
            calls += "${id.raw} with ${model.providerId}/${model.modelId}"
            return Outcome.Ok(Unit)
        }
    }

    private inner class Fixture(val test: TestScope, val operations: ServerOperationsGateway = RecordingOperations()) {
        val base =
            FakeServerGateway(
                listOf(
                    Session(ref.sessionId, time = SessionTime(idleMs = 20)),
                    Session(other.sessionId, time = SessionTime(idleMs = 20)),
                )
            )
        val dispatcher = StandardTestDispatcher(test.testScheduler)
        val dispatchers = TestDispatchers(dispatcher)
        val clock = TestClock()
        val app = AppCoroutineScope(test.backgroundScope.coroutineContext)
        val kv =
            PrefsKeyValueStore(
                InMemoryPrefsBackend(),
                FlutterPrefsCodec(JavaListDecoder.Unsupported),
                StateMigrationGate.alwaysOpen(),
                dispatcher,
            )
        val drafts =
            ConversationDrafts(
                Drafts(MemoryComposerPrefs(), AttachmentVault(MemoryPayloadStore()), profiles, TestClock()),
                app,
                dispatchers,
            )
        val registry =
            ConnectionRegistry(
                setOf(
                    object : GatewayFactory {
                        override val backend = profile.backend

                        override suspend fun probe(target: ProbeTarget): Outcome<ProbeResult> =
                            Outcome.Failed(Failure.Network(NetworkWhy.Refused))

                        override suspend fun connect(spec: GatewaySpec) = Outcome.Ok(GatewayPair(base, operations))
                    }
                ),
                { p, pair, scope ->
                    object : ConnectionGraph, ChatGraphAccessors, TranscriptAccessors {
                        override val profile = p
                        override val scope = scope
                        override val session = ConnectionSession(p, pair.live, scope)
                        override val chatDelivery =
                            ConnectionDelivery(
                                pair.live,
                                p,
                                scope,
                                clock,
                                setOf(DeliveryStorage(kv, DefaultWriterLanes(), ProfileDirectory { true })),
                                dispatchers,
                            )
                        override val chatRequests = ConnectionRequests(pair.live, scope, dispatchers, clock)
                        override val chatGateway = pair.live
                        override val chatOperations = pair.operations
                        override val transcriptEngine = TranscriptEngine(pair.live, dispatchers, clock, scope)
                    }
                },
                app,
                dispatchers,
            )
        val worlds = GraphChatWorlds(registry, setOf(drafts))
        val world: ChatWorld by lazy { worlds.open(ref) }

        /** OpenCode 2 advertises Shorten conversation (Oc2Gateway.Capabilities.sessionCompact). */
        fun shortens(on: Boolean = true) {
            base.capabilities.value = base.capabilities.value.copy(sessionCompact = on)
        }

        suspend fun open() {
            base.events.connect()
            registry.open(profile)
            world
            test.runCurrent()
        }
    }

    /** Every compact request the fixture's operations saw, in order. */
    private fun Fixture.recorded(): List<String> =
        when (val ops = operations) {
            is RecordingOperations -> ops.calls
            is ModelOnlyOperations -> ops.calls
            else -> emptyList()
        }

    private fun model(id: String) =
        CatalogModel(
            id = id,
            providerId = "prov",
            name = id,
            family = null,
            enabled = true,
            status = "available",
            contextLimit = 128_000,
            outputLimit = 4_096,
            reasoning = false,
            attachments = true,
            tools = true,
            variants = persistentListOf(),
            cost = null,
            releasedAtMs = null,
        )

    @Test
    fun `B-CHAT-179 a supported idle OpenCode 2 conversation shortens once with no model chosen on the phone`() =
        runTest {
            val f = Fixture(this)
            f.shortens()
            f.open()
            assertNull(f.world.models.value.selected, "no model is chosen on the phone")
            assertTrue(!f.world.transcript.value.run.busy, "the conversation is idle")

            assertEquals(Outcome.Ok(Unit), f.world.compact())
            assertEquals(
                listOf("ses_a1 with the server's model"),
                f.recorded(),
                "one compact request for this conversation, the server picks the model",
            )
        }

    @Test
    fun `B-CHAT-179 a model chosen on the phone still rides the model call, and only for its own conversation`() =
        runTest {
            val f = Fixture(this)
            val ops = f.operations as RecordingOperations
            ops.catalog =
                Outcome.Ok(
                    CatalogSnapshot(
                        persistentListOf(CatalogProvider("prov", "Prov", true, null)),
                        persistentListOf(model("m1")),
                        persistentListOf(),
                    )
                )
            ops.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
            f.base.capabilities.value =
                f.base.capabilities.value.copy(
                    sessionCompact = true,
                    serverCatalog = true,
                    sessionModelProviderSwitching = true,
                )
            f.open()
            val second = f.worlds.open(other)
            runCurrent()
            assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
            assertEquals("m1", f.world.models.value.selected?.modelId, "the phone shows a chosen model")
            runCurrent()

            assertEquals(Outcome.Ok(Unit), f.world.compact())
            assertEquals(
                listOf("ses_a1 with prov/m1"),
                f.recorded(),
                "the chosen model, this conversation only: the other open conversation is not shortened",
            )

            val secondModel = second.models.value.selected
            assertEquals(Outcome.Ok(Unit), second.compact())
            assertEquals(
                listOf(
                    "ses_a1 with prov/m1",
                    if (secondModel == null) "ses_b2 with the server's model"
                    else "ses_b2 with ${secondModel.providerId}/${secondModel.modelId}",
                ),
                f.recorded(),
                "the other conversation shortens on its own id, with its own choice",
            )
        }

    @Test
    fun `B-CHAT-179 unsupported, busy, offline and refused shortening stay honest and send nothing they should not`() =
        runTest {
            // A backend that needs the caller's model, with none chosen: unavailable, and no made-up model is sent.
            val modelOnly = Fixture(this, ModelOnlyOperations())
            modelOnly.shortens()
            modelOnly.open()
            val unsupported = assertIs<Outcome.Failed>(modelOnly.world.compact())
            assertEquals(Failure.Unavailable(FeatureId("sessionCompact")), unsupported.failure)
            assertEquals(emptyList(), modelOnly.recorded(), "no compact request without a model it needs")

            // A server without the ability: refused before any request.
            val off = Fixture(this)
            off.shortens(on = false)
            off.open()
            assertIs<Outcome.Failed>(off.world.compact())
            assertEquals(emptyList(), off.recorded())

            // A running turn: busy, no request.
            val busy = Fixture(this)
            busy.shortens()
            busy.open()
            busy.base.events.emit(GatewayEvent.RunStarted(ref.sessionId))
            advanceTimeBy(60)
            runCurrent()
            assertTrue(busy.world.transcript.value.run.busy, "a turn is running")
            assertEquals(Failure.Busy(BusyKind.Starting), assertIs<Outcome.Failed>(busy.world.compact()).failure)
            assertEquals(emptyList(), busy.recorded())

            // No connection yet: offline, no request.
            val offline = Fixture(this)
            offline.shortens()
            offline.world
            runCurrent()
            assertEquals(
                Failure.Network(NetworkWhy.Offline),
                assertIs<Outcome.Failed>(offline.world.compact()).failure,
            )
            assertEquals(emptyList(), offline.recorded())

            // The server refuses: the refusal comes back as it is, after exactly one request.
            val refused = Fixture(this)
            (refused.operations as RecordingOperations).answer = Outcome.Failed(Failure.Network(NetworkWhy.Refused))
            refused.shortens()
            refused.open()
            assertEquals(
                Failure.Network(NetworkWhy.Refused),
                assertIs<Outcome.Failed>(refused.world.compact()).failure,
            )
            assertEquals(listOf("ses_a1 with the server's model"), refused.recorded())
        }
}
