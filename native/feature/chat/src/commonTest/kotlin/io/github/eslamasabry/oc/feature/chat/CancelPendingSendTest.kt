package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.Failure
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
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.OutgoingPrompt
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.PromptAdmission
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
import io.github.eslamasabry.oc.feature.chat.world.ChatLoad
import io.github.eslamasabry.oc.feature.chat.world.ChatWorld
import io.github.eslamasabry.oc.feature.chat.world.GraphChatWorlds
import io.github.eslamasabry.oc.feature.chat.world.PendingState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * Cancel on a message still sending, through the chat (the shape of OfflineSendWaitsTest). One still waiting goes:
 * its bubble leaves and its words are in the box again, where Stop's put-back leaves them. One already on its way
 * cannot be unsent: its bubble says it stopped waiting (unconfirmed, it may still arrive).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CancelPendingSendTest {
    private val ref = ConversationRef(ProfileId("p"), SessionId("s"))
    private val profile =
        ServerProfile(
            ref.profileId,
            "Laptop",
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

    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun reset() = Dispatchers.resetMain()

    /** The server, with its transport and its answer to a prompt held until the test lets them go. */
    private class HeldGateway(val base: FakeServerGateway) : ServerGateway by base {
        var transport: CompletableDeferred<Unit>? = null
        var answer: CompletableDeferred<Unit>? = null

        override suspend fun awaitActionTransport(): Outcome<Unit> {
            transport?.await()
            return Outcome.Ok(Unit)
        }

        override suspend fun prompt(
            session: SessionId,
            prompt: OutgoingPrompt,
            commandId: String?,
        ): Outcome<PromptAdmission> {
            answer?.await()
            return base.prompt(session, prompt, commandId)
        }
    }

    private inner class Fixture(test: TestScope) {
        val dispatcher = StandardTestDispatcher(test.testScheduler)
        val dispatchers = TestDispatchers(dispatcher)
        val clock = TestClock()
        val app = AppCoroutineScope(test.backgroundScope.coroutineContext)
        val base =
            FakeServerGateway(listOf(Session(ref.sessionId, time = SessionTime(idleMs = 20)))).apply {
                capabilities.value = capabilities.value.copy(offlinePromptQueue = true)
            }
        val held = HeldGateway(base)
        val kv =
            PrefsKeyValueStore(
                InMemoryPrefsBackend(),
                FlutterPrefsCodec(JavaListDecoder.Unsupported),
                StateMigrationGate.alwaysOpen(),
                dispatcher,
            )
        val storage = DeliveryStorage(kv, DefaultWriterLanes(), ProfileDirectory { true })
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
                        override val backend = BackendKind.OpenCode2

                        override suspend fun probe(target: ProbeTarget): Outcome<ProbeResult> =
                            Outcome.Failed(Failure.Network(NetworkWhy.Refused))

                        override suspend fun connect(spec: GatewaySpec): Outcome<GatewayPair> =
                            Outcome.Ok(GatewayPair(held, FakeOperationsGateway()))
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
        val worlds = GraphChatWorlds(registry, setOf(drafts), clock = clock, storages = setOf(storage))

        fun prompts(): List<String> = base.sentPrompts.map { it.second.text }

        suspend fun TestScope.openLive(): ChatWorld {
            base.events.connect()
            assertIs<Outcome.Ok<*>>(registry.open(profile))
            val world: ChatWorld = worlds.open(ref)
            runCurrent()
            assertEquals(ChatLoad.Live, world.load.value)
            return world
        }
    }

    @Test
    fun `B-CHAT-CANCEL-1 Cancel on a waiting message removes its bubble and puts its words back in the box`() =
        runTest {
            val f = Fixture(this)
            f.held.transport = CompletableDeferred()
            val world = with(f) { openLive() }
            world.draftChanged("fix the login")
            assertIs<Outcome.Ok<Unit>>(world.send("fix the login"))
            runCurrent()
            val bubble = world.pending.value.single()
            assertEquals(PendingState.Sending, bubble.state)

            assertIs<Outcome.Ok<Unit>>(world.cancelSend(bubble.localId))
            f.held.transport?.complete(Unit)
            runCurrent()

            assertTrue(world.pending.value.isEmpty(), "the bubble is gone")
            assertEquals("fix the login", world.draft.value.text, "the words are in the box")
            assertEquals(false, world.draft.value.sendInFlight, "nothing is on its way any more")
            assertEquals(false, world.draft.value.sendBlocked, "the words can be sent again")
            assertEquals(emptyList(), f.prompts(), "nothing reached the server")
            f.worlds.release(world)
        }

    @Test
    fun `B-CHAT-CANCEL-2 Cancel on a message already on its way says it stopped waiting, sent once`() = runTest {
        val f = Fixture(this)
        f.held.answer = CompletableDeferred()
        val world = with(f) { openLive() }
        world.draftChanged("fix the login")
        assertIs<Outcome.Ok<Unit>>(world.send("fix the login"))
        runCurrent()
        val bubble = world.pending.value.single()
        assertEquals(PendingState.Sending, bubble.state)

        assertIs<Outcome.Ok<Unit>>(world.cancelSend(bubble.localId))
        runCurrent()

        val after = world.pending.value.single { it.localId == bubble.localId }
        assertEquals(PendingState.Unconfirmed, after.state, "it may still arrive: never put back as not sent")
        assertTrue(after.stoppedWaiting, "the bubble says it stopped waiting")
        f.held.answer?.complete(Unit)
        runCurrent()
        assertEquals(listOf("fix the login"), f.prompts(), "the request was never cancelled or repeated")
        assertTrue(world.pending.value.none { it.state == PendingState.Sending }, "never Sending again")
        f.worlds.release(world)
    }
}
