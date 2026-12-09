package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.data.kv.FlutterPrefsCodec
import io.github.eslamasabry.oc.core.data.kv.InMemoryPrefsBackend
import io.github.eslamasabry.oc.core.data.kv.JavaListDecoder
import io.github.eslamasabry.oc.core.data.kv.PrefValue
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
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.ServerPage
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionTime
import io.github.eslamasabry.oc.core.model.StreamStatus
import io.github.eslamasabry.oc.core.model.transcript.MessageInfo
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.model.transcript.MsgTime
import io.github.eslamasabry.oc.core.model.transcript.Part
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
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
import io.github.eslamasabry.oc.engine.delivery.PromptDelivery
import io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueue
import io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueueStore
import io.github.eslamasabry.oc.engine.delivery.queue.QueuedPrompt
import io.github.eslamasabry.oc.engine.delivery.queue.QueuedPromptCodec
import io.github.eslamasabry.oc.engine.delivery.receipts.ProfileDirectory
import io.github.eslamasabry.oc.engine.requests.ConnectionRequests
import io.github.eslamasabry.oc.engine.transcript.KeptTranscript
import io.github.eslamasabry.oc.engine.transcript.TranscriptAccessors
import io.github.eslamasabry.oc.engine.transcript.TranscriptEngine
import io.github.eslamasabry.oc.engine.transcript.TranscriptHandle
import io.github.eslamasabry.oc.engine.transcript.detachedTranscript
import io.github.eslamasabry.oc.feature.chat.inbox.presentation.ChatInboxViewModel
import io.github.eslamasabry.oc.feature.chat.world.ChatGraphAccessors
import io.github.eslamasabry.oc.feature.chat.world.ChatLastKnown
import io.github.eslamasabry.oc.feature.chat.world.ChatLoad
import io.github.eslamasabry.oc.feature.chat.world.ChatWorld
import io.github.eslamasabry.oc.feature.chat.world.GraphChatWorlds
import io.github.eslamasabry.oc.feature.chat.world.PendingState
import io.github.eslamasabry.oc.ui.routes.ChatRoute
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * B-500: a message sent with no connection to an OpenCode server waits in the existing offline queue (one entry,
 * not dispatched), shows as waiting, and goes out exactly once when the connection returns. Two ways to be offline:
 * the stream dropped under an open chat (the connection object stays), and the app opened the chat with the server
 * out of reach (no connection object at all).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OfflineSendWaitsTest {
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

    /** The page this app kept from the last visit, in memory (the shape of OldAgentConversationTest's Kept). */
    private class Kept(val dispatchers: AppDispatchers, val clock: TestClock, val scope: CoroutineScope) :
        ChatLastKnown {
        var page: KeptTranscript? = null

        override fun peek(ref: ConversationRef): KeptTranscript? = page

        override suspend fun read(ref: ConversationRef): KeptTranscript? = page

        override suspend fun keep(ref: ConversationRef, title: String?, messages: List<MessageWithParts>) {
            page = KeptTranscript.fit(title, messages, 512 * 1024)
        }

        override fun detached(ref: ConversationRef): TranscriptHandle =
            detachedTranscript(ref.sessionId.raw, dispatchers, clock, scope)
    }

    private fun keptConversation(): List<MessageWithParts> {
        val user = MessageInfo("u1", ref.sessionId.raw, Role.User, time = MsgTime(10, 14))
        val reply =
            MessageInfo("a1", ref.sessionId.raw, Role.Assistant, time = MsgTime(11, 15)).copy(finish = "stop")
        return listOf(
            MessageWithParts(
                user,
                listOf(Part("u1-t", "u1", ref.sessionId.raw, PartType.Text, "text", text = "Add a test"))
                    .toImmutableList(),
            ),
            MessageWithParts(
                reply,
                listOf(Part("a1-t", "a1", ref.sessionId.raw, PartType.Text, "text", text = "Added the test."))
                    .toImmutableList(),
            ),
        )
    }

    /**
     * A real registry whose OpenCode 2 backend connects [base] unless [refusal] is set (the server out of reach). Every
     * connection's delivery stores its queue through the one app-wide [storage], as the app's graph does. A second
     * fixture over the same [prefs] is the app started again.
     */
    private inner class Fixture(test: TestScope, prefs: InMemoryPrefsBackend = InMemoryPrefsBackend()) {
        val dispatcher = StandardTestDispatcher(test.testScheduler)
        val dispatchers = TestDispatchers(dispatcher)
        val clock = TestClock()
        val app = AppCoroutineScope(test.backgroundScope.coroutineContext)
        val base =
            FakeServerGateway(listOf(Session(ref.sessionId, time = SessionTime(idleMs = 20)))).apply {
                capabilities.value = capabilities.value.copy(offlinePromptQueue = true)
            }
        var refusal: Failure? = null
        var connects = 0

        /** True: every read of the conversation's history from now on never answers (the server went silent). */
        var holdHistory = false

        /** [base], except that its history reads hang while [holdHistory] is true. */
        val live: ServerGateway =
            object : ServerGateway by base {
                override suspend fun messagePage(
                    id: SessionId,
                    cursor: String?,
                    limit: Int,
                ): Outcome<ServerPage<MessageWithParts>> =
                    if (holdHistory) awaitCancellation() else base.messagePage(id, cursor, limit)
            }
        val kv =
            PrefsKeyValueStore(
                prefs,
                FlutterPrefsCodec(JavaListDecoder.Unsupported),
                StateMigrationGate.alwaysOpen(),
                dispatcher,
            )
        val storage = DeliveryStorage(kv, DefaultWriterLanes(), ProfileDirectory { true })
        val kept = Kept(dispatchers, clock, test.backgroundScope)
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

                        override suspend fun connect(spec: GatewaySpec): Outcome<GatewayPair> {
                            connects++
                            refusal?.let { return Outcome.Failed(it) }
                            return Outcome.Ok(GatewayPair(live, FakeOperationsGateway()))
                        }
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
        val worlds =
            GraphChatWorlds(
                registry,
                setOf(drafts),
                clock = clock,
                lastKnown = setOf(kept),
                storages = setOf(storage),
            )

        /** What `oc.offlineQueue` holds now, read from the stored value itself. */
        fun stored(): List<QueuedPrompt> {
            val value = kv.get(OfflineQueueStore.KEY) ?: return emptyList()
            return QueuedPromptCodec.decodeQueue(assertIs<PrefValue.Str>(value).value)
        }

        fun queue(): OfflineQueue =
            assertNotNull((registry.graphFor(ref) as ChatGraphAccessors).chatDelivery.queue)

        fun prompts(): List<String> = base.sentPrompts.map { it.second.text }

        fun drop() {
            base.events.status.value = StreamStatus.Reconnecting(1, null)
        }
    }

    private val offlineWaitMs = PromptDelivery.OFFLINE_WAIT.inWholeMilliseconds

    @Test
    fun `B-CHAT-985 a send after the connection drops waits and goes out once`() = runTest {
        val f = Fixture(this)
        f.base.events.connect()
        assertIs<Outcome.Ok<*>>(f.registry.open(profile))
        val world: ChatWorld = f.worlds.open(ref)
        runCurrent()
        assertEquals(ChatLoad.Live, world.load.value)
        assertTrue(world.draft.value.ready, "the draft is ready")
        val inbox = ChatInboxViewModel(ChatRoute(ref), f.registry, setOf(f.storage))
        runCurrent()

        f.drop()
        runCurrent()
        world.draftChanged("fix the login")
        val sent = async { world.send("fix the login") }
        advanceTimeBy(offlineWaitMs + 1)
        runCurrent()
        assertIs<Outcome.Ok<Unit>>(sent.await())
        runCurrent()

        val waiting = f.queue().entries().single()
        assertEquals("fix the login", waiting.text)
        assertEquals(null, waiting.dispatchedAt)
        assertEquals(listOf("fix the login"), f.stored().map { it.text })
        assertTrue(world.pending.value.none { it.state == PendingState.Failed }, "no failed bubble")
        val row = inbox.state.value.rows.single { it.local }
        assertEquals("fix the login", row.text)
        assertEquals(false, row.dispatched)
        assertEquals(emptyList(), f.prompts(), "nothing went out while offline")

        f.base.events.connect()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("fix the login"), f.prompts())
        assertEquals(emptyList(), f.queue().entries())

        f.drop()
        runCurrent()
        f.base.events.connect()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("fix the login"), f.prompts(), "a second reconnect sends nothing again")
        f.worlds.release(world)
    }

    /** An earlier run of the app reached the server, which said it keeps prompts sent offline; then the app closed. */
    private suspend fun TestScope.earlierRun(prefs: InMemoryPrefsBackend) {
        val earlier = Fixture(this, prefs)
        earlier.base.events.connect()
        assertIs<Outcome.Ok<*>>(earlier.registry.open(profile))
        runCurrent()
        earlier.registry.close(profile.id)
        runCurrent()
    }

    @Test
    fun `B-CHAT-986 a send in a chat opened with no connection waits and goes out once`() = runTest {
        val prefs = InMemoryPrefsBackend()
        earlierRun(prefs)
        val f = Fixture(this, prefs)
        f.refusal = Failure.Network(NetworkWhy.Refused)
        f.kept.page = KeptTranscript.fit("Login work", keptConversation(), 512 * 1024)
        assertIs<Outcome.Failed>(f.registry.open(profile), "the server is out of reach")
        val world: ChatWorld = f.worlds.open(ref)
        runCurrent()
        assertTrue(world.transcript.value.rows.isNotEmpty(), "the kept conversation is on the page")
        val inbox = ChatInboxViewModel(ChatRoute(ref), f.registry, setOf(f.storage))
        runCurrent()

        world.draftChanged("fix the login")
        val sent = async { world.send("fix the login") }
        advanceTimeBy(offlineWaitMs + 1)
        runCurrent()
        assertIs<Outcome.Ok<Unit>>(sent.await(), "the send waits instead of failing")
        runCurrent()
        assertEquals(listOf("fix the login"), f.stored().map { it.text })
        assertEquals(null, f.stored().single().dispatchedAt)
        assertEquals(emptyList(), f.prompts(), "nothing went out while offline")
        val row = inbox.state.value.rows.single { it.local }
        assertEquals("fix the login", row.text, "the device's waiting row shows the words")
        assertEquals(false, row.dispatched)

        f.refusal = null
        f.base.events.connect()
        assertIs<Outcome.Ok<*>>(f.registry.open(profile))
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("fix the login"), f.prompts(), "exactly one prompt reached the server")
        assertEquals(emptyList(), f.stored(), "the waiting entry is gone")
        f.worlds.release(world)
    }

    /**
     * Issue 174: the server took the message, but its copy never shows in the conversation (an event lost, a page
     * that does not list it yet). The bubble must not say "Sending" for good: it settles as sent.
     */
    @Test
    fun `B-STATE-STUCK-5 an accepted message whose copy never shows ends sent, never Sending for good`() = runTest {
        val f = Fixture(this)
        f.base.events.connect()
        assertIs<Outcome.Ok<*>>(f.registry.open(profile))
        val world: ChatWorld = f.worlds.open(ref)
        runCurrent()
        assertEquals(ChatLoad.Live, world.load.value)

        world.draftChanged("fix the login")
        assertIs<Outcome.Ok<Unit>>(world.send("fix the login"))
        runCurrent()
        assertEquals(listOf("fix the login"), f.prompts(), "the server took it")
        assertEquals(PendingState.Sending, world.pending.value.single().state, "no copy has shown yet")

        advanceTimeBy(10 * 60_000L)
        runCurrent()

        assertTrue(world.pending.value.none { it.state == PendingState.Sending }, "never Sending for good")
        assertTrue(world.pending.value.none { it.state == PendingState.Failed }, "it was sent: never Try again")
        assertEquals(listOf("fix the login"), f.prompts(), "sent once")
        f.worlds.release(world)
    }

    @Test
    fun `B-STATE-STUCK-7 an accepted message whose history read never answers ends sent, never Sending for good`() =
        runTest {
            val f = Fixture(this)
            f.base.events.connect()
            assertIs<Outcome.Ok<*>>(f.registry.open(profile))
            val world: ChatWorld = f.worlds.open(ref)
            runCurrent()
            assertEquals(ChatLoad.Live, world.load.value)

            world.draftChanged("fix the login")
            assertIs<Outcome.Ok<Unit>>(world.send("fix the login"))
            runCurrent()
            assertEquals(listOf("fix the login"), f.prompts(), "the server took it")
            assertEquals(PendingState.Sending, world.pending.value.single().state, "no copy has shown yet")
            f.holdHistory = true

            advanceTimeBy(10 * 60_000L)
            runCurrent()

            assertTrue(world.pending.value.none { it.state == PendingState.Sending }, "never Sending for good")
            assertTrue(world.pending.value.none { it.state == PendingState.Failed }, "it was sent: never Try again")
            assertEquals(listOf("fix the login"), f.prompts(), "sent once")
            f.holdHistory = false
            f.worlds.release(world)
        }

    @Test
    fun `B-CHAT-987 a send to a server never reached keeps its words and stores nothing`() = runTest {
        val f = Fixture(this)
        f.refusal = Failure.Network(NetworkWhy.Refused)
        f.kept.page = KeptTranscript.fit("Login work", keptConversation(), 512 * 1024)
        assertIs<Outcome.Failed>(f.registry.open(profile))
        val world: ChatWorld = f.worlds.open(ref)
        runCurrent()

        world.draftChanged("fix the login")
        val sent = async { world.send("fix the login") }
        advanceTimeBy(offlineWaitMs + 1)
        runCurrent()
        assertIs<Outcome.Failed>(sent.await(), "nothing tells this app the server keeps prompts sent offline")
        runCurrent()
        assertEquals(emptyList(), f.stored())
        assertEquals("fix the login", world.draft.value.text, "the words stay in the box")
        f.worlds.release(world)
    }
}
