package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.common.AppCoroutineScope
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
import io.github.eslamasabry.oc.core.domain.ServerGateway
import io.github.eslamasabry.oc.core.domain.SessionSelectionGateway
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.CatalogModel
import io.github.eslamasabry.oc.core.model.CatalogProvider
import io.github.eslamasabry.oc.core.model.CatalogSnapshot
import io.github.eslamasabry.oc.core.model.ChatDefaults
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.PromptAdmission
import io.github.eslamasabry.oc.core.model.PromptAttachment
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
import io.github.eslamasabry.oc.engine.delivery.SendRequest
import io.github.eslamasabry.oc.engine.delivery.receipts.ProfileDirectory
import io.github.eslamasabry.oc.engine.requests.ConnectionRequests
import io.github.eslamasabry.oc.engine.transcript.TranscriptAccessors
import io.github.eslamasabry.oc.engine.transcript.TranscriptEngine
import io.github.eslamasabry.oc.engine.transcript.state.PromptRow
import io.github.eslamasabry.oc.feature.chat.world.ChatGraphAccessors
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRoute
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerActions
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerViewModel
import io.github.eslamasabry.oc.feature.chat.world.ChatWorld
import io.github.eslamasabry.oc.feature.chat.world.ChatWorlds
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteConsent
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteProblem
import io.github.eslamasabry.oc.feature.chat.world.PhoneRouteStatus
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.DraftFacts
import io.github.eslamasabry.oc.feature.chat.world.GraphChatWorlds
import io.github.eslamasabry.oc.feature.chat.world.PendingState
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.model.transcript.MessageInfo
import io.github.eslamasabry.oc.core.model.transcript.Part
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * The world slice of the native composer contract (2026-11-02): model choices live in the server
 * session, files ride the same immutable snapshot as the text, and unknown acknowledgements never
 * duplicate a file-only send.
 */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalEncodingApi::class)
class WorldComposerFilesModelsTest {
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
            override fun exists(profileId: String): Boolean = profileId in setOf("p", "p2")

            override fun count(): Int = 2
        }

    private fun file(name: String, text: String = "payload") =
        PromptAttachment(
            mime = "text/plain",
            filename = name,
            url = "data:text/plain;base64," + Base64.encode(text.encodeToByteArray()),
        )

    private fun catalogModel(
        id: String,
        provider: String = "prov",
        enabled: Boolean = true,
        attachments: Boolean = true,
        name: String = id,
    ) = CatalogModel(
        id = id,
        providerId = provider,
        name = name,
        family = null,
        enabled = enabled,
        status = "available",
        contextLimit = 128_000,
        outputLimit = 4_096,
        reasoning = false,
        attachments = attachments,
        tools = true,
        variants = persistentListOf(),
        cost = null,
        releasedAtMs = null,
    )

    private fun snapshot(vararg models: CatalogModel) =
        CatalogSnapshot(
            persistentListOf(
                CatalogProvider("prov", "Prov", true, null),
                CatalogProvider("off", "Off", false, null),
            ),
            models.toList().toImmutableList(),
            persistentListOf(),
        )

    private class ScriptedOperations : FakeOperationsGateway() {
        var catalog: Outcome<CatalogSnapshot> =
            Outcome.Failed(Failure.Unavailable(FeatureId("serverCatalog")))
        var defaults: Outcome<ChatDefaults> = Outcome.Ok(ChatDefaults(null, null))
        var commands: Outcome<kotlinx.collections.immutable.ImmutableList<io.github.eslamasabry.oc.core.model.CommandInfo>> =
            Outcome.Ok(persistentListOf())

        override suspend fun commands() = commands

        /** Holds the catalog read back until completed (null answers at once). */
        var catalogGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

        /** How often the catalog was read. */
        var catalogReads = 0

        override suspend fun catalog(): Outcome<CatalogSnapshot> {
            catalogReads++
            catalogGate?.await()
            return catalog
        }

        override suspend fun chatDefaults(): Outcome<ChatDefaults> = defaults
    }

    /** The session selection facet: setSessionModel records every call; the readback answers [applied]. */
    private open class SelectionGateway(
        val base: FakeServerGateway,
        var applied: ModelRef?,
    ) : ServerGateway by base, SessionSelectionGateway {
        val modelCalls = mutableListOf<ModelRef>()
        var acknowledge: Boolean = true
        var failNextPrompt: Boolean = false
        /** What the refused prompt answers (a phone agent's own refusal carries its words in details). */
        var refusal: Failure = Failure.Unavailable(FeatureId("prompt"))

        /** Holds the next prompt POST before it answers (a slow server). */
        var holdNextPrompt: kotlinx.coroutines.CompletableDeferred<Unit>? = null

        override suspend fun setSessionModel(
            session: SessionId,
            model: ModelRef,
            variant: String,
        ): Outcome<Unit> {
            modelCalls += model
            if (acknowledge) applied = model
            return Outcome.Ok(Unit)
        }

        override suspend fun setSessionAgent(session: SessionId, agent: String): Outcome<Unit> {
            appliedAgent = agent
            return Outcome.Ok(Unit)
        }

        var appliedAgent: String? = null

        override suspend fun createSelectedSession(defaults: SessionSelection): Outcome<Session> =
            base.createSession(io.github.eslamasabry.oc.core.model.NewSession())

        /** Holds the next session read after it captured its (then current) answer. */
        var holdNextRead: kotlinx.coroutines.CompletableDeferred<Unit>? = null
        var failReads: Boolean = false

        override suspend fun session(id: SessionId): Outcome<Session> {
            if (failReads) return Outcome.Failed(Failure.Network(NetworkWhy.Refused))
            val answer =
                when (val read = base.session(id)) {
                    is Outcome.Failed -> read
                    is Outcome.Ok ->
                        Outcome.Ok(
                            read.value.copy(
                                selection =
                                    applied?.let { SessionSelection(it, "", appliedAgent, true, true) }
                            )
                        )
                }
            holdNextRead?.let {
                holdNextRead = null
                it.await()
            }
            return answer
        }

        override suspend fun prompt(
            session: SessionId,
            prompt: io.github.eslamasabry.oc.core.model.OutgoingPrompt,
            commandId: String?,
        ): Outcome<PromptAdmission> {
            holdNextPrompt?.let {
                holdNextPrompt = null
                it.await()
            }
            if (failNextPrompt) {
                failNextPrompt = false
                // A refusal proves nothing left (a network failure may have: that stays unconfirmed).
                return Outcome.Failed(refusal)
            }
            return base.prompt(session, prompt, commandId)
        }
    }

    /** OpenCode 2's exact dispatch correlation: the server's user message carries the id the client chose. */
    private class CorrelatedGateway(base: FakeServerGateway, applied: ModelRef?) :
        SelectionGateway(base, applied), io.github.eslamasabry.oc.core.domain.CorrelatedPromptGateway {
        private var next = 0

        override fun createPromptMessageId() =
            io.github.eslamasabry.oc.core.common.ids.MessageId("msg_client_${++next}")

        override suspend fun promptWithMessageId(
            session: SessionId,
            messageId: io.github.eslamasabry.oc.core.common.ids.MessageId,
            prompt: io.github.eslamasabry.oc.core.model.OutgoingPrompt,
            beforeSend: () -> Boolean,
        ): Outcome<PromptAdmission> {
            if (!beforeSend()) return Outcome.Failed(Failure.Unavailable(FeatureId("prompt")))
            return when (val sent = prompt(session, prompt, null)) {
                is Outcome.Failed -> sent
                is Outcome.Ok -> Outcome.Ok(PromptAdmission.Confirmed(messageId.raw))
            }
        }
    }

    /**
     * The phone's immediate main dispatcher on the test's virtual clock (F2 r2, build 10114): work posted to the main
     * thread runs as its own task; a coroutine of the main context resumed FROM a main task runs at once, in place
     * (nested inside the code that resumed it), and a resume from any other lane is posted. `yield()` posts, as on the
     * phone. This is what let the delivery engine's `reconciled` run the world's settle again in the middle of a
     * settle.
     */
    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class, ExperimentalCoroutinesApi::class)
    private class DeviceMain(private val inner: kotlinx.coroutines.test.TestDispatcher) :
        kotlinx.coroutines.CoroutineDispatcher(), kotlinx.coroutines.Delay {
        private var onMain = false

        private fun asMain(block: Runnable): Runnable =
            object : Runnable {
                override fun run() {
                    val was = onMain
                    onMain = true
                    try {
                        block.run()
                    } finally {
                        onMain = was
                    }
                }
            }

        private fun mainTask(block: () -> Unit): Runnable =
            asMain(
                object : Runnable {
                    override fun run() = block()
                }
            )

        override fun isDispatchNeeded(context: kotlin.coroutines.CoroutineContext): Boolean = !onMain

        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) =
            inner.dispatch(context, asMain(block))

        override fun scheduleResumeAfterDelay(
            timeMillis: Long,
            continuation: kotlinx.coroutines.CancellableContinuation<Unit>,
        ) {
            val handle =
                inner.invokeOnTimeout(
                    timeMillis,
                    mainTask { with(continuation) { this@DeviceMain.resumeUndispatched(Unit) } },
                    continuation.context,
                )
            continuation.invokeOnCancellation { handle.dispose() }
        }

        override fun invokeOnTimeout(
            timeMillis: Long,
            block: Runnable,
            context: kotlin.coroutines.CoroutineContext,
        ): kotlinx.coroutines.DisposableHandle = inner.invokeOnTimeout(timeMillis, asMain(block), context)
    }

    /**
     * A server that cannot switch a conversation's runtime (Paseo) names the one this conversation
     * runs on, as `PaseoGateway.providerIdForSession` does.
     */
    private class BoundRuntimeGateway(base: FakeServerGateway, applied: ModelRef?, val runtime: String) :
        SelectionGateway(base, applied), io.github.eslamasabry.oc.core.domain.AgentFeaturesGateway {
        override fun providerIdForSession(session: SessionId): String? = runtime

        override suspend fun agentFeatures(session: SessionId) =
            Outcome.Failed(Failure.Unavailable(FeatureId("agentFeatures")))

        override suspend fun setAgentFeature(
            session: SessionId,
            featureId: String,
            value: kotlinx.serialization.json.JsonPrimitive,
        ) = Outcome.Failed(Failure.Unavailable(FeatureId("agentFeatures")))
    }

    /** What a restart keeps: a second fixture made with the first one's [Stores] reads what the first one wrote. */
    private class Stores(
        val prefsBackend: InMemoryPrefsBackend = InMemoryPrefsBackend(),
        val composerPrefs: MemoryComposerPrefs = MemoryComposerPrefs(),
        val payloads: MemoryPayloadStore = MemoryPayloadStore(),
    )

    private inner class Fixture(
        val test: TestScope,
        selection: ModelRef? = null,
        runtime: String? = null,
        val stores: Stores = Stores(),
        /**
         * As on the phone (F2 r2): the server keeps the client's message id (OpenCode 2), so a bubble knows its row
         * before the echo, and the world's main context behaves as the phone's immediate main dispatcher
         * ([DeviceMain]).
         */
        phone: Boolean = false,
    ) {
        val prefsBackend = stores.prefsBackend
        val composerPrefs = stores.composerPrefs
        val payloads = stores.payloads
        val base =
            FakeServerGateway(listOf(Session(ref.sessionId, time = SessionTime(idleMs = 20))))
        val gateway =
            when {
                runtime != null -> BoundRuntimeGateway(base, selection, runtime)
                phone -> CorrelatedGateway(base, selection)
                else -> SelectionGateway(base, selection)
            }
        val operations = ScriptedOperations()
        val dispatcher = StandardTestDispatcher(test.testScheduler)
        val main: kotlinx.coroutines.CoroutineDispatcher = if (phone) DeviceMain(dispatcher) else dispatcher
        val dispatchers: io.github.eslamasabry.oc.core.common.AppDispatchers =
            if (!phone) TestDispatchers(dispatcher)
            else
                object : io.github.eslamasabry.oc.core.common.AppDispatchers {
                    override val main = this@Fixture.main
                    override val default = dispatcher
                    override val io = dispatcher

                    override fun serial(name: String) = dispatcher
                }

        init {
            if (phone) base.capabilities.value = base.capabilities.value.copy(clientPromptMessageID = true)
        }
        val clock = TestClock()
        val app = AppCoroutineScope(test.backgroundScope.coroutineContext)
        val kv =
            PrefsKeyValueStore(
                prefsBackend,
                FlutterPrefsCodec(JavaListDecoder.Unsupported),
                StateMigrationGate.alwaysOpen(),
                dispatcher,
            )
        val drafts =
            ConversationDrafts(
                Drafts(composerPrefs, AttachmentVault(payloads), profiles, TestClock()),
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
                            ConnectionDelivery(
                                pair.live,
                                p,
                                scope,
                                clock,
                                setOf(
                                    DeliveryStorage(
                                        kv,
                                        DefaultWriterLanes(),
                                        ProfileDirectory { true },
                                    )
                                ),
                                dispatchers,
                            )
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
        val worlds = GraphChatWorlds(registry, setOf(drafts))
        val world: ChatWorld by lazy { worlds.open(ref) }

        /**
         * The fake gateway starts with no confirmed capability (ServerCapabilities.Unknown, as a
         * real connection before its flags are read); each test confirms what its server offers.
         */
        fun switchesModels() {
            base.capabilities.value =
                base.capabilities.value.copy(
                    serverCatalog = true,
                    sessionModelProviderSwitching = true,
                    agentSelection = true,
                    promptAgentMentions = true,
                )
        }

        fun runsCommands() {
            base.capabilities.value = base.capabilities.value.copy(slashCommands = true)
        }

        fun queuesPrompts() {
            base.capabilities.value = base.capabilities.value.copy(offlinePromptQueue = true)
        }

        suspend fun open() {
            base.events.connect()
            registry.open(profile)
            world
            test.runCurrent()
        }

        /** The connection is up, but no chat is reading yet (the New-conversation page sends first). */
        suspend fun connect() {
            base.events.connect()
            registry.open(profile)
            test.runCurrent()
        }

        fun engine(): io.github.eslamasabry.oc.engine.delivery.PromptDelivery =
            assertNotNull((registry.graphFor(ref) as ChatGraphAccessors).chatDelivery.engine)
    }

    // ---- The first message from the New-conversation page (it opens the chat after admission) ----

    private val phoneOwner =
        object : io.github.eslamasabry.oc.feature.chat.presentation.ChatOutside {
            override fun phoneAgentOwner(ref: ConversationRef): ProfileId = ProfileId("phone")

            override fun mask(text: String): String = text

            override fun copy(text: String): Boolean = false

            override fun share(text: String): Boolean = false

            override fun checkLink(url: String) =
                io.github.eslamasabry.oc.feature.chat.presentation.LinkCheck.Refused

            override fun openLink(url: String): Boolean = false
        }

    @OptIn(io.github.eslamasabry.oc.core.common.RedactorApi::class)
    @Test
    fun `First message (a) a send that failed before the chat was reading opens as a failed bubble with its words`() =
        runTest {
            val f = Fixture(this, runtime = "qwen")
            f.gateway.refusal =
                Failure.Unavailable(
                    FeatureId("agentStart"),
                    io.github.eslamasabry.oc.core.common.Redacted("AuthRequired"),
                )
            f.gateway.failNextPrompt = true
            f.connect()
            val engine = f.engine()
            assertIs<Outcome.Ok<*>>(engine.send(SendRequest(ref, "fix the tests")))
            runCurrent()
            advanceTimeBy(60)
            runCurrent()
            assertTrue(engine.pending.value.none { it.ref == ref }, "the send failed before any chat read it")
            // Only now does the chat open.
            f.world
            runCurrent()
            val bubble = f.world.pending.value.single()
            assertEquals("fix the tests", bubble.text)
            assertEquals(PendingState.Failed, bubble.state)
            val shown =
                io.github.eslamasabry.oc.feature.chat.presentation
                    .ChatPresenter(f.world, RecordingNavigator(), Immediate, outside = phoneOwner)
                    .current()
                    .pending
                    .single()
            assertEquals(
                io.github.eslamasabry.oc.feature.chat.world.AgentSetUpNeed("qwen", "Qwen Code"),
                shown.setUp,
            )
            // Try again sends the same words once.
            assertIs<Outcome.Ok<Unit>>(f.world.retrySend(bubble.localId))
            runCurrent()
            assertEquals(listOf("fix the tests"), f.base.sentPrompts.map { it.second.text })
        }

    @Test
    fun `First message (b) a result taken away before the chat read it is not a spinner without end`() =
        runTest {
            val f = Fixture(this)
            val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
            f.gateway.holdNextPrompt = hold
            f.gateway.failNextPrompt = true
            f.connect()
            val engine = f.engine()
            assertIs<Outcome.Ok<*>>(engine.send(SendRequest(ref, "hello")))
            runCurrent()
            f.world
            runCurrent()
            assertEquals(PendingState.Sending, f.world.pending.value.single().state, "the chat took the bubble over")
            // The New-conversation page acknowledges the result the moment it appears, before the chat reads it.
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                engine.outcomes.collect { list -> list.filter { it.ref == ref }.forEach { engine.acknowledge(it.id) } }
            }
            hold.complete(Unit)
            runCurrent()
            advanceTimeBy(60)
            runCurrent()
            assertTrue(engine.outcomes.value.none { it.ref == ref })
            val bubble = f.world.pending.value.single()
            assertEquals(PendingState.Unconfirmed, bubble.state)
            assertEquals("hello", bubble.text)
            assertFalse(bubble.reviewable, "its own Send again, which asks first")
        }

    @Test
    fun `First message (c) the normal order shows exactly one bubble`() =
        runTest {
            val f = Fixture(this)
            val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
            f.gateway.holdNextPrompt = hold
            f.gateway.failNextPrompt = true
            f.connect()
            val engine = f.engine()
            assertIs<Outcome.Ok<*>>(engine.send(SendRequest(ref, "hello")))
            runCurrent()
            f.world
            runCurrent()
            hold.complete(Unit)
            runCurrent()
            advanceTimeBy(60)
            runCurrent()
            // A transcript change runs the delivery sync again: still one bubble.
            f.base.events.emit(GatewayEvent.SessionUpserted(Session(ref.sessionId, title = "hello")))
            runCurrent()
            assertEquals(listOf(PendingState.Failed), f.world.pending.value.map { it.state })
            assertEquals(listOf("hello"), f.world.pending.value.map { it.text })
        }

    /** The person's own words as one frame of the chat draws them: the server's prompt rows and the bubbles. */
    private fun drawnPrompts(world: ChatWorld): List<String> {
        val ui =
            io.github.eslamasabry.oc.feature.chat.presentation
                .ChatPresenter(world, RecordingNavigator(), Immediate)
                .current()
        return ui.rows.filterIsInstance<PromptRow>().map { it.text } +
            ui.pending.map { it.text }
    }

    @Test
    fun `B-CHAT-ONCE-001 the first message is drawn once while the server's copy lands before the send's answer`() =
        runTest {
            // D8 (build 10113, frame 75): New conversation sends, the chat opens on the bubble, the run starts, the
            // server's copy of the message arrives, and the send's answer comes a moment later.
            val f = Fixture(this)
            val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
            f.gateway.holdNextPrompt = hold
            f.connect()
            val engine = f.engine()
            assertIs<Outcome.Ok<*>>(engine.send(SendRequest(ref, "hello d8")))
            runCurrent()
            f.world
            runCurrent()
            assertEquals(listOf("hello d8"), drawnPrompts(f.world), "the chat opens on the bubble")
            f.base.events.emit(GatewayEvent.RunStarted(ref.sessionId))
            f.base.events.emit(GatewayEvent.MessageUpserted(MessageInfo("u1", ref.sessionId.raw, Role.User)))
            f.base.events.emit(
                GatewayEvent.PartUpserted(Part("t1", "u1", ref.sessionId.raw, PartType.Text, "text", "hello d8"))
            )
            // The transcript publishes the server's row; the send's answer is still held.
            advanceTimeBy(60)
            runCurrent()
            assertTrue(
                f.world.transcript.value.rows.any { it is PromptRow && it.text == "hello d8" },
                "the server's row is on the page",
            )
            assertEquals(
                listOf("hello d8"),
                drawnPrompts(f.world),
                "the server's copy and the bubble are one message: drawn once while the answer is on its way",
            )
            hold.complete(Unit)
            advanceTimeBy(60)
            runCurrent()
            assertEquals(listOf("hello d8"), drawnPrompts(f.world), "and once after it")
            assertTrue(f.world.pending.value.isEmpty(), "the bubble settled on the server's copy")
        }

    @Test
    fun `B-CHAT-ONCE-006 a send in an existing conversation is drawn once while the server's copy lands before the answer`() =
        runTest {
            // F22 (build 10113, edge-a-d 90.08 s): a send in a conversation with earlier turns, keyboard up, drew the
            // new bubble twice for one frame. Same order as D8: the server's copy lands, the send's answer later.
            val f = Fixture(this)
            f.open()
            f.base.events.emit(GatewayEvent.MessageUpserted(MessageInfo("u0", ref.sessionId.raw, Role.User)))
            f.base.events.emit(
                GatewayEvent.PartUpserted(Part("t0", "u0", ref.sessionId.raw, PartType.Text, "text", "first ask"))
            )
            f.base.events.emit(GatewayEvent.MessageUpserted(MessageInfo("a0", ref.sessionId.raw, Role.Assistant)))
            f.base.events.emit(
                GatewayEvent.PartUpserted(Part("r0", "a0", ref.sessionId.raw, PartType.Text, "text", "first answer"))
            )
            advanceTimeBy(60)
            runCurrent()
            val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
            f.gateway.holdNextPrompt = hold
            f.world.draftChanged("second ask")
            assertIs<Outcome.Ok<Unit>>(f.world.send("second ask"))
            runCurrent()
            assertEquals(listOf("first ask", "second ask"), drawnPrompts(f.world).sorted(), "the bubble on its way")
            f.base.events.emit(GatewayEvent.MessageUpserted(MessageInfo("u1", ref.sessionId.raw, Role.User)))
            f.base.events.emit(
                GatewayEvent.PartUpserted(Part("t1", "u1", ref.sessionId.raw, PartType.Text, "text", "second ask"))
            )
            advanceTimeBy(60)
            runCurrent()
            assertTrue(
                f.world.transcript.value.rows.any { it is PromptRow && it.text == "second ask" },
                "the server's row is on the page",
            )
            assertEquals(
                1,
                drawnPrompts(f.world).count { it == "second ask" },
                "the new message is drawn once while the answer is on its way",
            )
            hold.complete(Unit)
            advanceTimeBy(60)
            runCurrent()
            assertEquals(1, drawnPrompts(f.world).count { it == "second ask" }, "and once after it")
            assertTrue(f.world.pending.value.isEmpty(), "the bubble settled on the server's copy")
        }

    /**
     * F2 r2 (build 10114, journey 2, lines of the AppLog tag chat-send): New conversation sends; the chat opens on the
     * bubble; the send goes out with the client's message id (the bubble now knows its row); the server admits it; the
     * run starts; the server's copy arrives under that id and the bubble settles. Up to here one frame per state.
     */
    private suspend fun TestScope.firstSendThroughSettle(
        f: Fixture,
        words: String,
        watch: () -> Unit,
    ) {
        val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
        f.gateway.holdNextPrompt = hold
        f.connect()
        val engine = f.engine()
        assertIs<Outcome.Ok<*>>(engine.send(SendRequest(ref, words)))
        runCurrent()
        f.world
        runCurrent()
        val clientId =
            assertNotNull(
                    engine.pending.value.single().dispatchedMessageId,
                    "the send went out with the client's own message id",
                )
                .raw
        watch()
        runCurrent()
        // The send's answer: admitted (device line 3) before the server's copy is read.
        hold.complete(Unit)
        advanceTimeBy(60)
        runCurrent()
        f.base.events.emit(GatewayEvent.RunStarted(ref.sessionId))
        f.base.events.emit(GatewayEvent.MessageUpserted(MessageInfo(clientId, ref.sessionId.raw, Role.User)))
        f.base.events.emit(
            GatewayEvent.PartUpserted(Part("t1", clientId, ref.sessionId.raw, PartType.Text, "text", words))
        )
        advanceTimeBy(60)
        runCurrent()
        assertTrue(f.world.pending.value.isEmpty(), "the bubble settled on the server's copy")
        assertEquals(listOf(words), drawnPrompts(f.world), "one message after the hand-over")
    }

    @Test
    fun `B-CHAT-ONCE-007 every state the world publishes while the first bubble settles draws the message once`() =
        runTest {
            // Device line 5, 1 ms after "settled": the delivery engine's reconciled ran the world's settle again in the
            // middle of the settle, on the bubble already stripped of its client id, and that run published the bubble
            // without its row while the row was shown. Each state is read the moment it is published.
            val f = Fixture(this, phone = true)
            val frames = mutableListOf<List<String>>()
            firstSendThroughSettle(f, "hello d8") {
                backgroundScope.launch(f.main) { f.world.pending.collect { frames += drawnPrompts(f.world) } }
                backgroundScope.launch(f.main) { f.world.transcript.collect { frames += drawnPrompts(f.world) } }
            }
            val twice = frames.withIndex().filter { (_, drawn) -> drawn.count { it == "hello d8" } != 1 }
            assertTrue(frames.size > 2, "the states were read: $frames")
            assertTrue(twice.isEmpty(), "states drawing the message other than once: $twice of ${frames.size}")
        }

    @Test
    fun `B-CHAT-ONCE-008 every chat state the screen is given draws the first message once through the hand-over`() =
        runTest {
            // The screen's own pairing (ChatPresenter.states): the rows and the bubbles reach it as separate values, so
            // any state the world publishes, even for a moment, can be drawn for a frame.
            val f = Fixture(this, phone = true)
            val frames = mutableListOf<List<String>>()
            firstSendThroughSettle(f, "hello d8") {
                val screen = kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + f.main)
                val states =
                    io.github.eslamasabry.oc.feature.chat.presentation
                        .ChatPresenter(f.world, RecordingNavigator(), Immediate)
                        .states(screen, f.dispatcher, kotlinx.coroutines.flow.SharingStarted.Eagerly)
                backgroundScope.launch(f.main) {
                    states.collect { ui ->
                        frames += ui.rows.filterIsInstance<PromptRow>().map { it.text } + ui.pending.map { it.text }
                    }
                }
            }
            val twice = frames.withIndex().filter { (_, drawn) -> drawn.count { it == "hello d8" } > 1 }
            assertTrue(frames.isNotEmpty(), "the screen was given states")
            assertTrue(twice.isEmpty(), "screen states drawing the message twice: $twice of ${frames.size}")
        }

    @Test
    fun `B-CHAT-ONCE-009 a send in an existing conversation draws once in every state of its settle`() =
        runTest {
            // J22 (build 10114, 24.135 s): a send in a conversation with earlier turns drew its bubble twice for a
            // frame, "Sending" under it, the shape of journey 2: the same settle run again in the middle of the settle.
            val f = Fixture(this, phone = true)
            f.open()
            f.base.events.emit(GatewayEvent.MessageUpserted(MessageInfo("u0", ref.sessionId.raw, Role.User)))
            f.base.events.emit(
                GatewayEvent.PartUpserted(Part("t0", "u0", ref.sessionId.raw, PartType.Text, "text", "first ask"))
            )
            f.base.events.emit(GatewayEvent.MessageUpserted(MessageInfo("a0", ref.sessionId.raw, Role.Assistant)))
            f.base.events.emit(
                GatewayEvent.PartUpserted(Part("r0", "a0", ref.sessionId.raw, PartType.Text, "text", "first answer"))
            )
            advanceTimeBy(60)
            runCurrent()
            val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
            f.gateway.holdNextPrompt = hold
            f.world.draftChanged("second ask")
            assertIs<Outcome.Ok<Unit>>(f.world.send("second ask"))
            runCurrent()
            val clientId =
                assertNotNull(
                        f.engine().pending.value.single().dispatchedMessageId,
                        "the send went out with the client's own message id",
                    )
                    .raw
            val frames = mutableListOf<List<String>>()
            backgroundScope.launch(f.main) { f.world.pending.collect { frames += drawnPrompts(f.world) } }
            backgroundScope.launch(f.main) { f.world.transcript.collect { frames += drawnPrompts(f.world) } }
            runCurrent()
            hold.complete(Unit)
            advanceTimeBy(60)
            runCurrent()
            f.base.events.emit(GatewayEvent.RunStarted(ref.sessionId))
            f.base.events.emit(GatewayEvent.MessageUpserted(MessageInfo(clientId, ref.sessionId.raw, Role.User)))
            f.base.events.emit(
                GatewayEvent.PartUpserted(Part("t1", clientId, ref.sessionId.raw, PartType.Text, "text", "second ask"))
            )
            advanceTimeBy(60)
            runCurrent()
            assertTrue(f.world.pending.value.isEmpty(), "the bubble settled on the server's copy")
            assertEquals(1, drawnPrompts(f.world).count { it == "second ask" }, "one message after the hand-over")
            val twice = frames.withIndex().filter { (_, drawn) -> drawn.count { it == "second ask" } != 1 }
            assertTrue(frames.size > 2, "the states were read: $frames")
            assertTrue(twice.isEmpty(), "states drawing the new message other than once: $twice of ${frames.size}")
        }

    @Test
    fun `B-CHAT-ONCE-002 the same words sent before are not taken for the message on its way`() =
        runTest {
            val f = Fixture(this)
            f.open()
            f.base.events.emit(GatewayEvent.MessageUpserted(MessageInfo("u0", ref.sessionId.raw, Role.User)))
            f.base.events.emit(
                GatewayEvent.PartUpserted(Part("t0", "u0", ref.sessionId.raw, PartType.Text, "text", "yes"))
            )
            advanceTimeBy(60)
            runCurrent()
            val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
            f.gateway.holdNextPrompt = hold
            f.world.draftChanged("yes")
            assertIs<Outcome.Ok<Unit>>(f.world.send("yes"))
            runCurrent()
            assertEquals(listOf("yes", "yes"), drawnPrompts(f.world), "the earlier yes and the one on its way")
            hold.complete(Unit)
            advanceTimeBy(60)
            runCurrent()
        }

    // ---- Model choices ----

    @Test
    fun `B-CHAT-105 loadModels maps models of enabled providers, marks disabled ones, never raw config`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("prov", "m1"))
            f.operations.catalog =
                Outcome.Ok(
                    snapshot(
                        catalogModel("m1", name = "Model One"),
                        catalogModel("m2", enabled = false),
                        catalogModel("m3", provider = "off"),
                    )
                )
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
            f.switchesModels()
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
            val models = f.world.models.value
            // Flutter's model picker (pickers_catalog_models.dart) lists a disabled model greyed out with
            // "unavailable"; a model of a disabled provider is not listed at all.
            assertEquals(listOf("m1", "m2"), models.choices.map { it.modelId })
            val one = models.choices.first { it.modelId == "m1" }
            assertEquals("prov", one.providerId)
            assertEquals("Model One", one.label)
            assertTrue(one.supportsAttachments)
            assertTrue(one.enabled)
            assertFalse(models.choices.first { it.modelId == "m2" }.enabled)
            assertEquals("m1", models.selected?.modelId)
            assertFalse(models.loading)
            assertNull(models.failure)
        }

    @Test
    fun `B-CHAT-105 an absent session model resolves to the catalog default`() = runTest {
        val f = Fixture(this, selection = null)
        f.operations.catalog =
            Outcome.Ok(snapshot(catalogModel("m1"), catalogModel("m2", attachments = false)))
        f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m2"), null))
        f.switchesModels()
        f.open()
        assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
        val selected = f.world.models.value.selected
        assertEquals("m2", selected?.modelId)
        assertFalse(selected!!.supportsAttachments)
    }

    @Test
    fun `B-CHAT-105 a failed catalog load keeps the previous choices and surfaces the failure`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("prov", "m1"))
            f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1")))
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
            f.switchesModels()
            f.open()
            f.world.loadModels()
            f.operations.catalog =
                Outcome.Failed(Failure.Network(NetworkWhy.Refused))
            assertIs<Outcome.Failed>(f.world.loadModels())
            assertEquals(listOf("m1"), f.world.models.value.choices.map { it.modelId })
            assertNotNull(f.world.models.value.failure)
            assertFalse(f.world.models.value.loading)
        }

    /** The model sheets' `loading` (ModelSheet, SwitchModelSheet) is this flag: true only while the read runs. */
    @Test
    fun `the models' loading flag is true only while the catalog read runs, false after success and failure`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("prov", "m1"))
            f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1")))
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
            f.switchesModels()
            f.open()
            runCurrent()
            assertFalse(f.world.models.value.loading)
            var gate = kotlinx.coroutines.CompletableDeferred<Unit>()
            f.operations.catalogGate = gate
            var load = async { f.world.loadModels() }
            runCurrent()
            assertTrue(f.world.models.value.loading, "the read is on its way")
            gate.complete(Unit)
            assertIs<Outcome.Ok<Unit>>(load.await())
            assertFalse(f.world.models.value.loading, "a read that succeeded ended")
            // A refresh behind the kept list: the list stays and the flag marks the read.
            gate = kotlinx.coroutines.CompletableDeferred()
            f.operations.catalogGate = gate
            f.operations.catalog = Outcome.Failed(Failure.Network(NetworkWhy.Refused))
            load = async { f.world.loadModels() }
            runCurrent()
            assertTrue(f.world.models.value.loading)
            assertEquals(listOf("m1"), f.world.models.value.choices.map { it.modelId })
            gate.complete(Unit)
            assertIs<Outcome.Failed>(load.await())
            assertFalse(f.world.models.value.loading, "a failed read ended")
        }

    @Test
    fun `B-CHAT-105 a choice is published only after the session readback acknowledges it`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("prov", "m1"))
            f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1"), catalogModel("m2")))
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
            f.switchesModels()
            f.open()
            f.world.loadModels()
            val m2 = f.world.models.value.choices.single { it.modelId == "m2" }
            f.gateway.acknowledge = false
            assertIs<Outcome.Failed>(f.world.selectModel(m2))
            assertEquals("m1", f.world.models.value.selected?.modelId)
            f.gateway.acknowledge = true
            assertIs<Outcome.Ok<Unit>>(f.world.selectModel(m2))
            assertEquals(listOf(ModelRef("prov", "m2"), ModelRef("prov", "m2")), f.gateway.modelCalls)
            assertEquals("m2", f.world.models.value.selected?.modelId)
        }

    @Test
    fun `B-NEXT-040 a model or agent the person switched is counted once, a refused or repeated pick is not`() =
        runTest {
            val rec = FeatureRecorder(this)
            try {
                val f = Fixture(this, selection = ModelRef("prov", "m1"))
                f.gateway.appliedAgent = "build"
                f.operations.catalog =
                    Outcome.Ok(
                        snapshot(catalogModel("m1"), catalogModel("m2")).copy(
                            agents = persistentListOf(
                                io.github.eslamasabry.oc.core.model.CatalogAgent("build", "primary", null, false, null, null, null),
                                io.github.eslamasabry.oc.core.model.CatalogAgent("plan", "primary", null, false, null, null, null),
                            ),
                        ),
                    )
                f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
                f.switchesModels()
                f.open()
                f.world.loadModels()
                assertEquals(emptyList(), rec.features(), "loading what was chosen before is not a switch")

                val m2 = f.world.models.value.choices.single { it.modelId == "m2" }
                f.gateway.acknowledge = false
                assertIs<Outcome.Failed>(f.world.selectModel(m2))
                assertEquals(emptyList(), rec.features(), "a refused switch counts nothing")

                f.gateway.acknowledge = true
                assertIs<Outcome.Ok<Unit>>(f.world.selectModel(m2))
                assertIs<Outcome.Ok<Unit>>(f.world.selectModel(m2))
                assertEquals(listOf("model_switch"), rec.features(), "the same pick again is not a second switch")

                assertIs<Outcome.Ok<Unit>>(f.world.selectAgent("plan"))
                assertIs<Outcome.Ok<Unit>>(f.world.selectAgent("plan"))
                assertEquals(listOf("model_switch", "agent_switch"), rec.features())
            } finally {
                rec.stop()
            }
        }

    @Test
    fun `B-CHAT-105 a choice outside the loaded catalog fails closed without a server call`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("prov", "m1"))
            f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1")))
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
            f.switchesModels()
            f.open()
            f.world.loadModels()
            assertIs<Outcome.Failed>(
                f.world.selectModel(ComposerModel("ghost", "ghost", "Ghost", true))
            )
            assertTrue(f.gateway.modelCalls.isEmpty())
            assertEquals("m1", f.world.models.value.selected?.modelId)
        }

    @Test
    fun `B-CHAT-105 a null selection resolves the concrete catalog default or fails closed`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("prov", "m1"))
            f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1"), catalogModel("m2")))
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m2"), null))
            f.switchesModels()
            f.open()
            f.world.loadModels()
            assertIs<Outcome.Ok<Unit>>(f.world.selectModel(null))
            assertEquals(listOf(ModelRef("prov", "m2")), f.gateway.modelCalls)
            assertEquals("m2", f.world.models.value.selected?.modelId)

            val other = Fixture(this, selection = ModelRef("prov", "m1"))
            other.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1")))
            other.operations.defaults = Outcome.Ok(ChatDefaults(null, null))
            other.switchesModels()
            other.open()
            other.world.loadModels()
            assertIs<Outcome.Failed>(other.world.selectModel(null))
            assertTrue(other.gateway.modelCalls.isEmpty())
            assertEquals("m1", other.world.models.value.selected?.modelId)
        }

    @Test
    fun `B-CHAT-105 without session model switching and without a catalog of its own nothing loads`() = runTest {
        // PZ4 changed this on purpose: a non-switching server that HAS a catalog (Paseo) now offers
        // its conversation's runtime (next test); one without a catalog still offers nothing.
        val f = Fixture(this, selection = ModelRef("prov", "m1"))
        f.operations.catalog = Outcome.Failed(Failure.Unavailable(FeatureId("serverCatalog")))
        f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
        f.open()
        f.base.capabilities.value =
            io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities(
                sessionModelProviderSwitching = false
            )
        assertIs<Outcome.Failed>(f.world.loadModels())
        assertTrue(f.world.models.value.choices.isEmpty())
        assertIs<Outcome.Failed>(f.world.selectModel(null))
        assertTrue(f.gateway.modelCalls.isEmpty())
    }

    @Test
    fun `PZ4 without runtime switching the model sheet offers the conversation's own runtime and refuses another`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("opencode", "opencode/big-pickle"), runtime = "opencode")
            f.operations.catalog =
                Outcome.Ok(
                    CatalogSnapshot(
                        persistentListOf(
                            CatalogProvider("opencode", "OpenCode", true, null),
                            CatalogProvider("prov", "Prov", true, null),
                        ),
                        persistentListOf(
                            catalogModel("opencode/big-pickle", provider = "opencode", name = "Big Pickle"),
                            catalogModel("opencode/beam-free", provider = "opencode", name = "Beam Free"),
                            catalogModel("m1"),
                        ),
                        persistentListOf(),
                    )
                )
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("opencode", "opencode/big-pickle"), null))
            f.open()
            f.base.capabilities.value =
                io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities(
                    serverCatalog = true,
                    sessionModelProviderSwitching = false,
                )
            // Before: refused outright, the sheet said "No models are available right now." for ever.
            assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
            val models = f.world.models.value
            assertEquals(listOf("opencode/big-pickle", "opencode/beam-free"), models.choices.map { it.modelId })
            assertEquals(listOf("Big Pickle", "Beam Free"), models.choices.map { it.label })
            assertNull(models.failure)
            // Another runtime's model is refused without a server call.
            val other = assertIs<Outcome.Failed>(f.world.selectModel(ComposerModel("prov", "m1", "m1", true)))
            assertIs<Failure.Unavailable>(other.failure)
            assertTrue(f.gateway.modelCalls.isEmpty())
            // The runtime's own other model is chosen as usual.
            val beam = models.choices.single { it.modelId == "opencode/beam-free" }
            assertIs<Outcome.Ok<Unit>>(f.world.selectModel(beam))
            assertEquals(listOf(ModelRef("opencode", "opencode/beam-free")), f.gateway.modelCalls)
        }

    // ---- Files on the send path ----

    @Test
    fun `B-CHAT-106 the send captures the exact attachment snapshot with its text`() = runTest {
        val f = Fixture(this)
        f.open()
        f.world.draftChanged("with a file")
        assertIs<Outcome.Ok<Unit>>(f.world.replaceAttachments(listOf(file("notes.txt"))))
        assertIs<Outcome.Ok<Unit>>(f.world.send("with a file"))
        runCurrent()
        val prompt = f.base.sentPrompts.single().second
        assertEquals("with a file", prompt.text)
        assertEquals(listOf("notes.txt"), prompt.attachments.map { it.filename })
    }

    @Test
    fun `B-CHAT-106 an attachment-only send is admitted with empty text`() = runTest {
        val f = Fixture(this)
        f.open()
        assertIs<Outcome.Ok<Unit>>(f.world.replaceAttachments(listOf(file("only.txt"))))
        assertIs<Outcome.Ok<Unit>>(f.world.send(""))
        runCurrent()
        val prompt = f.base.sentPrompts.single().second
        assertTrue(prompt.text.isEmpty())
        assertEquals(listOf("only.txt"), prompt.attachments.map { it.filename })
    }

    @Test
    fun `09-4_2 a blank send without files is refused and never reaches the transport`() = runTest {
        val f = Fixture(this)
        f.open()
        assertIs<Outcome.Failed>(f.world.send("   "))
        assertTrue(f.base.sentPrompts.isEmpty())
        assertTrue(f.world.pending.value.isEmpty())
    }

    @Test
    fun `B-CHAT-107 retry reuses the original files and model, not the current composer`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("prov", "m1"))
            f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1"), catalogModel("m2")))
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
            f.switchesModels()
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
            f.world.draftChanged("original words")
            assertIs<Outcome.Ok<Unit>>(f.world.replaceAttachments(listOf(file("first.txt"))))
            f.gateway.failNextPrompt = true
            assertIs<Outcome.Ok<Unit>>(f.world.send("original words"))
            runCurrent()
            advanceTimeBy(60)
            runCurrent()
            val bubble = f.world.pending.value.single { it.state == PendingState.Failed }
            // The person changes everything before tapping Try again.
            f.world.draftChanged("changed mind")
            assertIs<Outcome.Ok<Unit>>(f.world.replaceAttachments(listOf(file("second.txt"))))
            val m2 = f.world.models.value.choices.single { it.modelId == "m2" }
            assertIs<Outcome.Ok<Unit>>(f.world.selectModel(m2))
            assertIs<Outcome.Ok<Unit>>(f.world.retrySend(bubble.localId))
            runCurrent()
            val retry = f.base.sentPrompts.single().second
            assertEquals("original words", retry.text)
            assertEquals(listOf("first.txt"), retry.attachments.map { it.filename })
            assertEquals(ModelRef("prov", "m1"), retry.model?.model)
        }

    @Test
    fun `Paseo fault 6 the header takes the title the server gives the conversation by an update`() =
        runTest {
            val f = Fixture(this)
            f.open()
            // Paseo names a new conversation by an agent update (SessionUpserted), never SessionChanged.
            f.base.events.emit(GatewayEvent.SessionUpserted(Session(ref.sessionId, title = "say hi")))
            runCurrent()
            assertEquals("say hi", f.world.title.value)
            // A later name by update follows too, while no SessionChanged named it.
            f.base.events.emit(GatewayEvent.SessionUpserted(Session(ref.sessionId, title = "Say hi greeting")))
            runCurrent()
            assertEquals("Say hi greeting", f.world.title.value)
        }

    @Test
    fun `a server that renames by SessionChanged keeps that title when an older upsert arrives`() =
        runTest {
            val f = Fixture(this)
            f.open()
            f.base.events.emit(
                GatewayEvent.SessionChanged(ref.sessionId, "Renamed", null, null, replacesLocation = false)
            )
            runCurrent()
            assertEquals("Renamed", f.world.title.value)
            // OpenCode 2's SessionCreated arrives as an upsert with the first title: it never undoes the rename.
            f.base.events.emit(GatewayEvent.SessionUpserted(Session(ref.sessionId, title = "New session")))
            runCurrent()
            assertEquals("Renamed", f.world.title.value)
        }

    @Test
    fun `Paseo fault 2 an unconfirmed send with nothing on the waiting page offers Send again, not an empty Review`() =
        runTest {
            // A server with no offline queue (Paseo): no dispatch marker, so the waiting-sends page has nothing.
            val f = Fixture(this)
            f.base.admission = PromptAdmission.Uncertain
            f.open()
            f.world.draftChanged("say hi")
            assertIs<Outcome.Ok<Unit>>(f.world.send("say hi"))
            runCurrent()
            val bubble = f.world.pending.value.single()
            assertEquals(PendingState.Unconfirmed, bubble.state)
            assertFalse(bubble.reviewable, "Review would open an empty Waiting to send page")
            // Send again is the person's own tap: the same words go once more.
            f.base.admission = PromptAdmission.Confirmed(null)
            assertIs<Outcome.Ok<Unit>>(f.world.retrySend(bubble.localId))
            runCurrent()
            assertEquals(listOf("say hi", "say hi"), f.base.sentPrompts.map { it.second.text })
        }

    @Test
    fun `Paseo fault 2 an unconfirmed send with a waiting record is reviewed there, never resent from the bubble`() =
        runTest {
            val f = Fixture(this)
            f.base.admission = PromptAdmission.Uncertain
            f.queuesPrompts()
            f.open()
            f.world.draftChanged("say hi")
            assertIs<Outcome.Ok<Unit>>(f.world.send("say hi"))
            runCurrent()
            val bubble = f.world.pending.value.single()
            assertEquals(PendingState.Unconfirmed, bubble.state)
            assertTrue(bubble.reviewable)
            assertIs<Outcome.Ok<Unit>>(f.world.retrySend(bubble.localId))
            runCurrent()
            assertEquals(1, f.base.sentPrompts.size)
        }

    @Test
    fun `09-4_6 a file-only unconfirmed send never settles on a blank row or duplicates`() =
        runTest {
            val f = Fixture(this)
            f.base.admission = PromptAdmission.Uncertain
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.replaceAttachments(listOf(file("unsent.txt"))))
            assertIs<Outcome.Ok<Unit>>(f.world.send(""))
            runCurrent()
            assertEquals(PendingState.Unconfirmed, f.world.pending.value.single().state)
            // A blank-text history row (a file-only prompt from anywhere) must not settle it.
            f.base.events.emit(
                GatewayEvent.MessageUpserted(
                    MessageInfo("blank", ref.sessionId.raw, Role.User)
                )
            )
            f.base.events.emit(
                GatewayEvent.PartUpserted(
                    Part("bp", "blank", ref.sessionId.raw, PartType.Text, "text", "")
                )
            )
            advanceTimeBy(60)
            runCurrent()
            assertEquals(1, f.world.pending.value.size)
            assertEquals(PendingState.Unconfirmed, f.world.pending.value.single().state)
            // The still-attached file cannot be dispatched a second time by accident.
            assertTrue(f.world.draft.value.sendBlocked)
            assertIs<Outcome.Ok<Unit>>(f.world.replaceAttachments(emptyList()))
            assertFalse(f.world.draft.value.sendBlocked)
        }

    // ---- Draft attachment facts ----

    @Test
    fun `09-10_6 replaceAttachments publishes the acknowledged snapshot and unsaved compares files`() =
        runTest {
            val f = Fixture(this)
            f.open()
            f.world.draftChanged("keep")
            advanceTimeBy(600)
            runCurrent()
            assertFalse(f.world.draft.value.unsaved)
            assertIs<Outcome.Ok<Unit>>(f.world.replaceAttachments(listOf(file("notes.txt"))))
            assertEquals(listOf("notes.txt"), f.world.draft.value.attachments.map { it.filename })
            assertEquals(
                f.world.draft.value.attachments,
                f.world.draft.value.savedAttachments,
                "only the acknowledged snapshot is published",
            )
            assertFalse(
                f.world.draft.value.toString().contains("notes.txt"),
                "draft facts stay content-free",
            )
            // The Back guard compares text AND files (07 §3.4): files alone are work to lose.
            val stored = file("stored.txt")
            assertFalse(
                DraftFacts(text = "a", saved = "a", attachments = listOf(stored), savedAttachments = listOf(stored)).unsaved
            )
            assertTrue(
                DraftFacts(text = "a", saved = "a", attachments = listOf(stored), savedAttachments = emptyList()).unsaved
            )
            assertFalse(
                DraftFacts(text = "", saved = "", attachments = emptyList(), savedAttachments = emptyList()).unsaved
            )
        }

    // ---- RUNBOOK §7 review findings (red against the GLM patch) ----

    @Test
    fun `B-CHAT-105 finding 4 an older model load never overwrites a newer verified choice`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("prov", "m1"))
            f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1"), catalogModel("m2")))
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
            f.switchesModels()
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
            val m2 = f.world.models.value.choices.single { it.modelId == "m2" }
            // A reload reads the session (still m1) and stalls before publishing.
            val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
            f.gateway.holdNextRead = hold
            val reload = async { f.world.loadModels() }
            runCurrent()
            assertIs<Outcome.Ok<Unit>>(f.world.selectModel(m2))
            assertEquals("m2", f.world.models.value.selected?.modelId)
            hold.complete(Unit)
            reload.await()
            assertEquals("m2", f.world.models.value.selected?.modelId, "the verified m2 stays")
        }

    @Test
    fun `B-CHAT-105 finding 4 a failed session read never claims the catalog default as the choice`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("prov", "m2"))
            f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1"), catalogModel("m2")))
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
            f.open()
            f.gateway.failReads = true
            f.switchesModels() // after the failing read is set: no earlier load may know the choice
            assertIs<Outcome.Failed>(f.world.loadModels())
            assertNull(f.world.models.value.selected, "the real choice is unknown, not the default")
            assertNotNull(f.world.models.value.failure)
            assertFalse(f.world.models.value.loading)
        }

    @Test
    fun `B-CHAT-105 finding 4 a failed default read is surfaced when the session names no model`() =
        runTest {
            val f = Fixture(this, selection = null)
            f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1")))
            f.operations.defaults = Outcome.Failed(Failure.Network(NetworkWhy.Refused))
            f.switchesModels()
            f.open()
            assertIs<Outcome.Failed>(f.world.loadModels())
            assertNull(f.world.models.value.selected)
            assertNotNull(f.world.models.value.failure)
        }

    @Test
    fun `B-CHAT-105 finding 4 a refused selection keeps the previous choice and says so`() = runTest {
        val f = Fixture(this, selection = ModelRef("prov", "m1"))
        f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1"), catalogModel("m2")))
        f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
        f.switchesModels()
        f.open()
        f.world.loadModels()
        val m2 = f.world.models.value.choices.single { it.modelId == "m2" }
        f.gateway.acknowledge = false
        assertIs<Outcome.Failed>(f.world.selectModel(m2))
        assertEquals("m1", f.world.models.value.selected?.modelId)
        assertNotNull(f.world.models.value.failure, "the person sees the change did not happen")
        f.gateway.acknowledge = true
        assertIs<Outcome.Ok<Unit>>(f.world.selectModel(m2))
        assertNull(f.world.models.value.failure)
    }

    @Test
    fun `B-STATE-043 finding 5 an accepted file-only send settles on its canonical user message`() =
        runTest {
            val f = Fixture(this)
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.replaceAttachments(listOf(file("only.txt"))))
            assertIs<Outcome.Ok<Unit>>(f.world.send(""))
            runCurrent()
            assertEquals(1, f.world.pending.value.size)
            f.base.events.emit(
                GatewayEvent.MessageUpserted(MessageInfo("u1", ref.sessionId.raw, Role.User))
            )
            f.base.events.emit(
                GatewayEvent.PartUpserted(
                    Part("fp", "u1", ref.sessionId.raw, PartType.File, "file", filename = "only.txt")
                )
            )
            advanceTimeBy(60)
            runCurrent()
            assertTrue(f.world.pending.value.isEmpty(), "no empty Sending bubble is left behind")
        }

    @Test
    fun `B-STATE-043 finding 6 a different file with the same name is not the unconfirmed send`() =
        runTest {
            val f = Fixture(this)
            f.base.admission = PromptAdmission.Uncertain
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.replaceAttachments(listOf(file("a.txt", "first"))))
            assertIs<Outcome.Ok<Unit>>(f.world.send(""))
            runCurrent()
            assertEquals(PendingState.Unconfirmed, f.world.pending.value.single().state)
            assertTrue(f.world.draft.value.sendBlocked)
            assertIs<Outcome.Ok<Unit>>(f.world.replaceAttachments(listOf(file("a.txt", "second"))))
            assertFalse(f.world.draft.value.sendBlocked, "another payload is another send")
        }

    @Test
    fun `B-STATE-043 finding 6 after a restart equal text with different files is not blocked`() =
        runTest {
            val first = Fixture(this)
            first.base.admission = PromptAdmission.Uncertain
            first.queuesPrompts()
            first.open()
            first.world.draftChanged("same words")
            assertIs<Outcome.Ok<Unit>>(first.world.replaceAttachments(listOf(file("a.txt", "one"))))
            assertIs<Outcome.Ok<Unit>>(first.world.send("same words"))
            runCurrent()
            assertEquals(PendingState.Unconfirmed, first.world.pending.value.single().state)
            assertIs<Outcome.Ok<Unit>>(first.world.replaceAttachments(listOf(file("b.txt", "two"))))
            advanceTimeBy(600)
            runCurrent()
            val second =
                Fixture(
                    this,
                    stores = first.stores,
                )
            second.queuesPrompts()
            second.open()
            advanceTimeBy(600)
            runCurrent()
            assertEquals(PendingState.Unconfirmed, second.world.pending.value.single().state)
            assertEquals("same words", second.world.draft.value.text)
            assertEquals(listOf("b.txt"), second.world.draft.value.attachments.map { it.filename })
            assertFalse(second.world.draft.value.sendBlocked, "files decide as much as words")
        }

    @Test
    fun `B-STATE-043 finding 6 after a restart an attachment-only unknown receipt blocks the same files`() =
        runTest {
            val first = Fixture(this)
            first.base.admission = PromptAdmission.Uncertain
            first.queuesPrompts()
            first.open()
            assertIs<Outcome.Ok<Unit>>(first.world.replaceAttachments(listOf(file("a.txt", "one"))))
            assertIs<Outcome.Ok<Unit>>(first.world.send(""))
            runCurrent()
            advanceTimeBy(600)
            runCurrent()
            val second =
                Fixture(
                    this,
                    stores = first.stores,
                )
            second.queuesPrompts()
            second.open()
            advanceTimeBy(600)
            runCurrent()
            assertEquals(PendingState.Unconfirmed, second.world.pending.value.single().state)
            assertEquals(listOf("a.txt"), second.world.draft.value.attachments.map { it.filename })
            assertTrue(second.world.draft.value.sendBlocked)
            assertIs<Outcome.Failed>(second.world.send(""))
            runCurrent()
            assertTrue(second.base.sentPrompts.isEmpty())
        }

    // ---- P12: staged @ files and server commands ----

    @Test
    fun `B-CHAT-087 a picked project file rides with its mention range and is dropped with its words`() =
        runTest {
            val f = Fixture(this)
            f.base.setLocation(io.github.eslamasabry.oc.core.model.ServerLocation(directory = "/work"))
            f.open()
            f.world.draftChanged("see @src/a.kt now")
            assertIs<Outcome.Ok<Unit>>(f.world.mentionFile("src/a.kt"))
            val staged = f.world.draft.value.attachments.single()
            assertEquals("file:///work/src/a.kt", staged.url)
            assertIs<Outcome.Ok<Unit>>(f.world.send("see @src/a.kt now"))
            runCurrent()
            val sent = f.base.sentPrompts.single().second.attachments.single()
            assertEquals(4, sent.mentionStart)
            assertEquals(13, sent.mentionEnd)
            assertEquals("file:///work/src/a.kt", sent.url)
        }

    @Test
    fun `Paseo fault 3 on a pictures-only server a picked project file is named in the words, never staged as a file`() =
        runTest {
            val f = Fixture(this)
            f.base.setLocation(io.github.eslamasabry.oc.core.model.ServerLocation(directory = "/work/project"))
            // Paseo's flags (PaseoCapabilities): pictures go with a message, other files do not.
            f.base.capabilities.value =
                f.base.capabilities.value.copy(promptAttachments = true, promptImagesOnly = true)
            f.open()
            f.world.draftChanged("summarize @readme.txt")
            assertIs<Outcome.Ok<Unit>>(f.world.mentionFile("readme.txt"))
            // Before: a file:// part was staged and every send failed "Unavailable.promptAttachments".
            assertTrue(f.world.draft.value.attachments.isEmpty())
            assertIs<Outcome.Ok<Unit>>(f.world.send("summarize @readme.txt"))
            runCurrent()
            val sent = f.base.sentPrompts.single().second
            assertEquals("summarize @readme.txt", sent.text)
            assertTrue(sent.attachments.isEmpty())
        }

    @Test
    fun `B-CHAT-087 a mention whose words were deleted sends no file`() = runTest {
        val f = Fixture(this)
        f.base.setLocation(io.github.eslamasabry.oc.core.model.ServerLocation(directory = "/work"))
        f.open()
        f.world.draftChanged("see @src/a.kt")
        assertIs<Outcome.Ok<Unit>>(f.world.mentionFile("src/a.kt"))
        f.world.draftChanged("never mind")
        assertIs<Outcome.Ok<Unit>>(f.world.send("never mind"))
        runCurrent()
        assertTrue(f.base.sentPrompts.single().second.attachments.isEmpty())
    }

    @Test
    fun `B-NAV-051 server commands load for the conversation and a command line runs as a command`() =
        runTest {
            val f = Fixture(this)
            f.operations.commands =
                Outcome.Ok(
                    persistentListOf(
                        io.github.eslamasabry.oc.core.model.CommandInfo("review", "Review", null, false)
                    )
                )
            f.runsCommands()
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.loadCommands())
            assertEquals(listOf("review"), f.world.commands.value.map { it.name })
            f.world.draftChanged("/review now")
            assertIs<Outcome.Ok<Unit>>(f.world.send("/review now"))
            runCurrent()
            assertTrue(f.base.sentPrompts.isEmpty(), "a command never goes out as a prompt")
            assertTrue(f.base.calls.any { it.startsWith("slashCommand") })
        }

    // ---- Codex chat-header review ----

    @Test
    fun `B-AGENT-223 Codex header 2 the production port knows a child's parent before its ask is offered`() = runTest {
        val f = Fixture(this)
        val child = SessionId("child")
        f.base.sessionList = (f.base.sessionList + Session(child, parentId = ref.sessionId)).toImmutableList()
        f.open()
        val port =
            io.github.eslamasabry.oc.feature.chat.header.world.GraphChatHeaderPort(
                ref,
                f.registry,
                f.dispatchers,
                importFiles = null,
                context = NoContextHistory,
            )
        port.attach()
        runCurrent()
        f.base.events.emit(
            GatewayEvent.PermissionAsked(
                io.github.eslamasabry.oc.core.model.PermissionRequest(
                    io.github.eslamasabry.oc.core.common.ids.RequestId("r1"), child, "bash", persistentListOf(),
                    kotlinx.serialization.json.JsonObject(emptyMap()), persistentListOf(), null, false, null,
                )
            )
        )
        runCurrent()
        assertEquals(listOf("r1"), port.approvals.waiting.value.map { it.id.raw })
        assertEquals(ref.sessionId, port.approvals.parentOf(child), "inheritance sees the real parent")
        assertNull(port.approvals.parentOf(ref.sessionId), "the conversation itself is top level")
    }

    @Test
    fun `B-AGENT-225 Codex header 4 saved auto-approval answers with no chat open`() = runTest {
        val f = Fixture(this)
        f.base.capabilities.value = f.base.capabilities.value.copy(permissionRequests = true)
        val store = io.github.eslamasabry.oc.feature.chat.header.MemoryApprovalStore()
        store.set(
            ref.profileId,
            ref.sessionId.raw,
            io.github.eslamasabry.oc.engine.requests.consent.SessionApproval(
                io.github.eslamasabry.oc.engine.requests.consent.ApprovalMode.AutoOnce
            ),
        )
        // The ask below is a shell command with no folder to judge: "Approve too" lets Auto-approve answer it.
        store.setLimits(
            ref.profileId,
            io.github.eslamasabry.oc.engine.requests.consent.FolderLimits(approveOutside = true),
        )
        io.github.eslamasabry.oc.feature.chat.header.approval.ConnectionAutoApprovals(f.registry, store, TestClock()).start()
        // The server is connected; no conversation is open.
        f.base.events.connect()
        f.registry.open(profile)
        runCurrent()
        f.base.events.emit(
            GatewayEvent.PermissionAsked(
                io.github.eslamasabry.oc.core.model.PermissionRequest(
                    io.github.eslamasabry.oc.core.common.ids.RequestId("r1"), ref.sessionId, "bash", persistentListOf(),
                    kotlinx.serialization.json.JsonObject(emptyMap()), persistentListOf(), null, false, null,
                )
            )
        )
        runCurrent()
        assertTrue(f.base.calls.any { it.startsWith("replyPermission r1") }, "${f.base.calls}")
    }

    // ---- B-169: switch model when a limit stops a reply ----

    @Test
    fun `B-169-030 the stopped prompt goes again with its words, file, mention and agent on the chosen model`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("prov", "m1"))
            f.gateway.appliedAgent = "build"
            f.operations.catalog =
                Outcome.Ok(
                    snapshot(catalogModel("m1"), catalogModel("m2")).copy(
                        agents = persistentListOf(
                            io.github.eslamasabry.oc.core.model.CatalogAgent("build", "primary", null, false, null, null, null),
                            io.github.eslamasabry.oc.core.model.CatalogAgent("plan", "primary", null, false, null, null, null),
                            io.github.eslamasabry.oc.core.model.CatalogAgent("helper", "subagent", null, false, null, null, null),
                        ),
                    ),
                )
            f.switchesModels()
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
            val sid = ref.sessionId.raw
            val shot = file("shot.txt")
            f.base.events.emit(GatewayEvent.MessageUpserted(MessageInfo("u1", sid, Role.User, agent = "plan")))
            f.base.events.emit(GatewayEvent.PartUpserted(Part("t1", "u1", sid, PartType.Text, "text", text = "@helper fix it")))
            f.base.events.emit(
                GatewayEvent.PartUpserted(
                    Part("f1", "u1", sid, PartType.File, "file", mime = shot.mime, filename = shot.filename, url = shot.url)
                )
            )
            f.base.events.emit(
                GatewayEvent.MessageUpserted(
                    MessageInfo(
                        "a1",
                        sid,
                        Role.Assistant,
                        providerId = "prov",
                        modelId = "m1",
                        parentId = "u1",
                        errorText = "Rate limit exceeded: free-models-per-day (429)",
                    )
                )
            )
            f.base.events.emit(
                GatewayEvent.PartUpserted(
                    Part(
                        "k1",
                        "a1",
                        sid,
                        PartType.Tool,
                        "tool",
                        toolName = "edit",
                        tool = io.github.eslamasabry.oc.core.model.transcript.ToolState(
                            io.github.eslamasabry.oc.core.model.transcript.ToolStatus.Completed
                        ),
                    )
                )
            )
            advanceTimeBy(60)
            runCurrent()
            val stopped = assertNotNull(f.world.stoppedPrompt("u1"))
            assertEquals("@helper fix it", stopped.text)
            assertEquals(listOf("shot.txt"), stopped.attachments.map { it.filename })
            assertEquals("plan", stopped.agent)
            assertEquals(io.github.eslamasabry.oc.feature.chat.world.ModelKey("prov", "m1"), stopped.model)
            assertEquals(1, stopped.toolSteps)

            val m2 = f.world.models.value.choices.single { it.modelId == "m2" }
            assertIs<Outcome.Ok<Unit>>(f.world.selectModel(m2))
            assertIs<Outcome.Ok<Unit>>(f.world.sendAgainWith(stopped))
            advanceTimeBy(60)
            runCurrent()
            val sent = f.base.sentPrompts.last().second
            assertEquals("@helper fix it", sent.text)
            assertEquals(listOf("shot.txt"), sent.attachments.map { it.filename })
            assertEquals(listOf("helper"), sent.mentions.map { it.name })
            assertEquals(ModelRef("prov", "m2"), sent.model?.model)
            assertEquals("plan", f.gateway.appliedAgent)
        }

    // ---- QA wave 4 / Codex composer review ----

    @Test
    fun `Codex composer 6 an at-mention of a sub-agent rides the prompt`() = runTest {
        val f = Fixture(this, selection = ModelRef("prov", "m1"))
        f.operations.catalog =
            Outcome.Ok(
                snapshot(catalogModel("m1")).copy(
                    agents = persistentListOf(
                        io.github.eslamasabry.oc.core.model.CatalogAgent("build", "primary", null, false, null, null, null),
                        io.github.eslamasabry.oc.core.model.CatalogAgent("helper", "subagent", null, false, null, null, null),
                    ),
                ),
            )
        f.switchesModels()
        f.open()
        assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
        f.world.draftChanged("@helper look at this")
        assertIs<Outcome.Ok<Unit>>(f.world.send("@helper look at this"))
        advanceTimeBy(60)
        runCurrent()
        val mentions = f.base.sentPrompts.single().second.mentions
        assertEquals(listOf("helper"), mentions.map { it.name })
        assertEquals(0, mentions.single().start)
    }

    @Test
    fun `B-CHAT-087 the at strip gets visible sub-agents only where the server takes agent mentions`() = runTest {
        val f = Fixture(this, selection = ModelRef("prov", "m1"))
        f.operations.catalog =
            Outcome.Ok(
                snapshot(catalogModel("m1")).copy(
                    agents = persistentListOf(
                        io.github.eslamasabry.oc.core.model.CatalogAgent("build", "primary", null, false, null, null, null),
                        io.github.eslamasabry.oc.core.model.CatalogAgent("reviewer", "subagent", null, false, null, null, null),
                        io.github.eslamasabry.oc.core.model.CatalogAgent("explore", "subagent", null, false, null, null, null),
                        io.github.eslamasabry.oc.core.model.CatalogAgent("secret", "subagent", null, true, null, null, null),
                    ),
                ),
            )
        f.switchesModels()
        f.open()
        assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
        assertEquals(listOf("explore", "reviewer"), f.world.models.value.subagents.map { it.id })
        f.base.capabilities.value = f.base.capabilities.value.copy(promptAgentMentions = false)
        runCurrent()
        f.world.loadModels()
        assertEquals(emptyList(), f.world.models.value.subagents)
    }

    @Test
    fun `B-STATE-118 Codex composer 4 a model changed by another client becomes the chip's choice`() = runTest {
        val f = Fixture(this, selection = ModelRef("prov", "m1"))
        f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1"), catalogModel("m2")))
        f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
        f.switchesModels()
        f.open()
        assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
        assertEquals("m1", f.world.models.value.selected?.modelId)
        f.base.events.emit(GatewayEvent.SessionSelection(ref.sessionId, ModelRef("prov", "m2"), "plan"))
        runCurrent()
        assertEquals("m2", f.world.models.value.selected?.modelId)
        assertEquals("plan", f.world.models.value.agent)
    }

    @Test
    fun `B-ROUTE-07-10 the composer holds Send and a second route action while a route registers`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val answer = CompletableDeferred<PhoneRouteStatus>()
            val world =
                object : FakeChatWorld() {
                    val consents = mutableListOf<PhoneRouteConsent>()

                    override suspend fun registerOpenRouterRoute(consent: PhoneRouteConsent): PhoneRouteStatus {
                        consents += consent
                        return answer.await()
                    }
                }
            val worlds =
                object : ChatWorlds {
                    override fun open(ref: ConversationRef): ChatWorld = world

                    override fun release(world: ChatWorld) = Unit
                }
            val vm = BasicComposerViewModel(ComposerTarget(world.ref.profileId.raw, world.ref.sessionId.raw), worlds)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
            val consent =
                PhoneRouteConsent(world.ref, "a/b", "a/b", OpenRouterRoute.Floor, "high", 3, confirmed = true)
            assertTrue(vm.state.value.available)

            val run = async { vm.registerOpenRouterRoute(consent) }
            runCurrent()
            assertFalse(vm.state.value.available, "Send waits while the route registers")
            assertFalse(vm.send("hello"))
            assertEquals(PhoneRouteStatus.Failed(PhoneRouteProblem.Busy), vm.registerOpenRouterRoute(consent))
            assertEquals(listOf(consent), world.consents, "one action for two taps, passed on as given")
            assertTrue(world.calls.none { it.startsWith("send") }, "nothing was sent")

            answer.complete(PhoneRouteStatus.Selected("a/b:floor", "high"))
            assertEquals(PhoneRouteStatus.Selected("a/b:floor", "high"), run.await())
            runCurrent()
            assertTrue(vm.state.value.available, "Send is back once it ended")

            // Without a phone route binding the default world and composer offer nothing.
            assertEquals(
                PhoneRouteStatus.Failed(PhoneRouteProblem.Unavailable),
                FakeChatWorld().registerOpenRouterRoute(consent),
            )
            val bare =
                object : BasicComposerActions {
                    override fun draftChanged(text: String) = Unit

                    override suspend fun send(text: String): Boolean = false
                }
            assertEquals(PhoneRouteStatus.Failed(PhoneRouteProblem.Unavailable), bare.registerOpenRouterRoute(consent))
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `B-STATE-041 Codex composer 1 a second Send before the server answers sends nothing`() = runTest {
        val f = Fixture(this)
        f.open()
        val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
        f.gateway.holdNextPrompt = hold
        f.world.draftChanged("only once please")
        assertIs<Outcome.Ok<Unit>>(f.world.send("only once please"))
        runCurrent()
        assertTrue(f.world.draft.value.sendBlocked, "the same words cannot go out while the first send is on its way")
        assertIs<Outcome.Failed>(f.world.send("only once please"))
        hold.complete(Unit)
        advanceTimeBy(60)
        runCurrent()
        assertEquals(1, f.base.sentPrompts.size)
    }

    @Test
    fun `N5 QA wave4 sending again from the box retires the not-sent bubble so it cannot be sent twice`() = runTest {
        val f = Fixture(this)
        f.open()
        f.world.draftChanged("send me once")
        f.gateway.failNextPrompt = true
        assertIs<Outcome.Ok<Unit>>(f.world.send("send me once"))
        runCurrent()
        val failed = f.world.pending.value.single()
        assertEquals(PendingState.Failed, failed.state)
        val hold = kotlinx.coroutines.CompletableDeferred<Unit>()
        f.gateway.holdNextPrompt = hold
        assertIs<Outcome.Ok<Unit>>(f.world.send("send me once"))
        runCurrent()
        assertTrue(f.world.pending.value.none { it.localId == failed.localId }, "one copy on screen")
        // Its Try again is gone with it: tapping it sends nothing.
        assertIs<Outcome.Ok<Unit>>(f.world.retrySend(failed.localId))
        hold.complete(Unit)
        advanceTimeBy(60)
        runCurrent()
        assertEquals(1, f.base.sentPrompts.size)
    }

    @Test
    fun `B-NAV-051 Codex composer 2 a command that ran leaves the box empty`() = runTest {
        val f = Fixture(this)
        f.operations.commands =
            Outcome.Ok(persistentListOf(io.github.eslamasabry.oc.core.model.CommandInfo("review", "Review", null, false)))
        f.runsCommands()
        f.open()
        assertIs<Outcome.Ok<Unit>>(f.world.loadCommands())
        f.world.draftChanged("/review now")
        assertIs<Outcome.Ok<Unit>>(f.world.send("/review now"))
        advanceTimeBy(60)
        runCurrent()
        assertTrue(f.base.calls.any { it.startsWith("slashCommand") })
        assertEquals("", f.world.draft.value.text, "the words of a command that ran never wait to run again")
    }

    // ---- QA wave 1 ----

    @Test
    fun `B11 QA wave1 a delivered resend retires the earlier not-sent bubble of the same words`() =
        runTest {
            val f = Fixture(this)
            f.open()
            f.world.draftChanged("Actually make it about tunnels instead")
            f.gateway.failNextPrompt = true
            assertIs<Outcome.Ok<Unit>>(f.world.send("Actually make it about tunnels instead"))
            runCurrent()
            assertEquals(PendingState.Failed, f.world.pending.value.single().state)
            // The person taps again with the same words; this time the server takes them.
            f.world.draftChanged("Actually make it about tunnels instead")
            assertIs<Outcome.Ok<Unit>>(f.world.send("Actually make it about tunnels instead"))
            runCurrent()
            assertEquals(1, f.base.sentPrompts.size, "delivered once")
            assertTrue(
                f.world.pending.value.none { it.state == PendingState.Failed },
                "no 'wasn't sent' with Try again for words the server has: ${f.world.pending.value}",
            )
            f.base.events.emit(GatewayEvent.MessageUpserted(MessageInfo("u9", ref.sessionId.raw, Role.User)))
            f.base.events.emit(
                GatewayEvent.PartUpserted(
                    Part("t9", "u9", ref.sessionId.raw, PartType.Text, "text", "Actually make it about tunnels instead")
                )
            )
            advanceTimeBy(60)
            runCurrent()
            assertTrue(f.world.pending.value.isEmpty(), "the delivered bubble settles on the server's copy")
            assertEquals(1, f.base.sentPrompts.size, "never resent")
        }

    @Test
    fun `B13 QA wave1 the chip names the session's model on open without opening the picker`() = runTest {
        val f = Fixture(this, selection = ModelRef("prov", "m1"))
        f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1", name = "GLM-5.3-Flash"), catalogModel("m2")))
        f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m2"), null))
        f.open()
        assertNull(f.world.models.value.selected, "nothing is read before the server's flags are known")
        f.base.capabilities.value =
            io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities(promptSteering = true)
        runCurrent()
        assertEquals("m1", f.world.models.value.selected?.modelId, "after a restart the chip says the real model")
        assertFalse(f.world.models.value.usesDefault)
        assertEquals("Prov", f.world.models.value.selected?.providerName, "B3: the provider's name rides along")
    }

    @Test
    fun `B3 QA wave1 a verified pick becomes the first recent model`() = runTest {
        val f = Fixture(this, selection = ModelRef("prov", "m1"))
        f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1"), catalogModel("m2")))
        f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
        f.switchesModels()
        f.open()
        assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
        val m2 = f.world.models.value.choices.single { it.modelId == "m2" }
        assertIs<Outcome.Ok<Unit>>(f.world.selectModel(m2))
        assertEquals(listOf("m2"), f.world.models.value.recent.map { it.modelId })
    }

    // ---- OpenCode 2.4: the lists fill after startup (`model.updated` and `provider.updated` are "catalog" hints) ----

    private fun catalogHint() =
        GatewayEvent.RefreshHint(io.github.eslamasabry.oc.core.domain.events.HintKind("catalog"))

    private suspend fun TestScope.openedWith(vararg models: CatalogModel): Fixture {
        val f = Fixture(this, selection = ModelRef("prov", "m1"))
        f.operations.catalog = Outcome.Ok(snapshot(*models))
        f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "m1"), null))
        f.switchesModels()
        f.open()
        runCurrent()
        return f
    }

    @Test
    fun `B-CHAT-105 an empty startup list fills by itself when the server says its catalog changed`() = runTest {
        val f = openedWith()
        assertEquals(emptyList(), f.world.models.value.choices)
        f.operations.catalog = Outcome.Ok(snapshot(catalogModel("m1"), catalogModel("m2")))
        f.base.events.emit(catalogHint())
        runCurrent()
        val models = f.world.models.value
        assertEquals(listOf("m1", "m2"), models.choices.map { it.modelId })
        assertEquals("m1", models.selected?.modelId)
        assertFalse(models.loading)
        assertNull(models.failure)
    }

    @Test
    fun `B-CHAT-105 catalog changes told during a read cause one more read once it ended`() = runTest {
        val f = openedWith()
        val before = f.operations.catalogReads
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        f.operations.catalogGate = gate
        val load = async { f.world.loadModels() }
        runCurrent()
        repeat(3) { f.base.events.emit(catalogHint()) }
        runCurrent()
        assertEquals(before + 1, f.operations.catalogReads, "no second read beside the one on its way")
        f.operations.catalogGate = null
        gate.complete(Unit)
        load.await()
        runCurrent()
        assertEquals(before + 2, f.operations.catalogReads, "the burst shares one read")
    }

    @Test
    fun `B-CHAT-105 a catalog refresh nobody asked for that fails keeps the list and says nothing`() = runTest {
        val f = openedWith(catalogModel("m1"))
        val before = f.operations.catalogReads
        f.operations.catalog = Outcome.Failed(Failure.Network(NetworkWhy.Refused))
        f.base.events.emit(catalogHint())
        runCurrent()
        assertEquals(before + 1, f.operations.catalogReads, "the change was followed")
        val models = f.world.models.value
        assertEquals(listOf("m1"), models.choices.map { it.modelId })
        assertEquals("m1", models.selected?.modelId)
        assertNull(models.failure)
        assertFalse(models.loading)
    }

    // ---- SEND-STALE: a phone agent's conversation opens at Accepted (one operation); its second message is sent ----

    private fun agentSnapshot() =
        CatalogSnapshot(
            persistentListOf(CatalogProvider("antigravity", "Antigravity", true, null)),
            persistentListOf(catalogModel("flash", provider = "antigravity", name = "Gemini Flash (High)")),
            persistentListOf(),
        )

    private suspend fun TestScope.secondSendAfter(opensBeforeAccepted: Boolean): List<String> {
        val f = Fixture(this, selection = ModelRef("antigravity", "flash"), runtime = "antigravity")
        f.operations.catalog = Outcome.Ok(agentSnapshot())
        f.operations.defaults = Outcome.Ok(ChatDefaults(null, null))
        f.base.capabilities.value = f.base.capabilities.value.copy(serverCatalog = true, promptSteering = true)
        f.connect()
        val engine = f.engine()
        val first =
            SendRequest(
                ref,
                "Hi test",
                model = io.github.eslamasabry.oc.core.model.ModelSelection(ModelRef("antigravity", "flash")),
            )
        assertIs<Outcome.Ok<*>>(engine.send(first))
        if (opensBeforeAccepted) {
            f.world
            runCurrent()
        }
        runCurrent()
        advanceTimeBy(60)
        runCurrent()
        // New conversation takes the Accepted result, then (one operation) opens the page.
        engine.outcomes.value.filter { it.ref == ref }.forEach { engine.acknowledge(it.id) }
        f.world
        runCurrent()
        f.base.events.emit(GatewayEvent.MessageUpserted(MessageInfo("u1", ref.sessionId.raw, Role.User)))
        f.base.events.emit(GatewayEvent.PartUpserted(Part("t1", "u1", ref.sessionId.raw, PartType.Text, "text", "Hi test")))
        runCurrent()
        advanceTimeBy(60)
        runCurrent()
        f.world.loadModels()
        runCurrent()
        f.world.draftChanged("Hi")
        val sent = f.world.send("Hi")
        runCurrent()
        advanceTimeBy(60)
        runCurrent()
        return listOf("send=$sent") +
            f.world.pending.value.map { "${it.text}:${it.state}:${it.failure}" } +
            f.base.sentPrompts.map { "wire:${it.second.text}" }
    }

    @Test
    fun `SEND-STALE-1e a page opened once the first message was Accepted sends the second message`() = runTest {
        val seen = secondSendAfter(opensBeforeAccepted = false)
        assertTrue(seen.contains("wire:Hi"), seen.toString())
    }

    @Test
    fun `SEND-STALE-1f a page opened while the first message was on its way sends the second message`() = runTest {
        val seen = secondSendAfter(opensBeforeAccepted = true)
        assertTrue(seen.contains("wire:Hi"), seen.toString())
    }

    @Test
    fun `B-523-005 an unlisted session model falls back to the provider's first enabled model and rides the send`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("prov", "gone"))
            f.operations.catalog =
                Outcome.Ok(
                    snapshot(
                        catalogModel("m1", enabled = false),
                        catalogModel("m2", enabled = true),
                        catalogModel("m3", enabled = true),
                    )
                )
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "gone"), null))
            f.switchesModels()
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
            val models = f.world.models.value
            assertEquals("m2", models.selected?.modelId)
            assertFalse(models.usesDefault)
            assertFalse(models.displayOnly)
            f.world.draftChanged("hi")
            assertIs<Outcome.Ok<Unit>>(f.world.send("hi"))
            runCurrent()
            assertEquals(ModelRef("prov", "m2"), f.base.sentPrompts.single().second.model?.model)
        }

    @Test
    fun `B-523-006 an unlisted server default is replaced, while a provider with no listed model stays null`() =
        runTest {
            val f = Fixture(this, selection = null)
            f.operations.catalog =
                Outcome.Ok(snapshot(catalogModel("m1", enabled = false), catalogModel("m2", enabled = true)))
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "gone"), null))
            f.switchesModels()
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
            val models = f.world.models.value
            assertEquals("m2", models.selected?.modelId)
            assertFalse(models.usesDefault)
            assertFalse(models.displayOnly)

            val stale = Fixture(this, selection = ModelRef("other", "gone"))
            stale.operations.catalog = Outcome.Ok(snapshot(catalogModel("m2", enabled = true)))
            stale.operations.defaults = Outcome.Ok(ChatDefaults(null, null))
            stale.switchesModels()
            stale.open()
            assertIs<Outcome.Ok<Unit>>(stale.world.loadModels())
            assertNull(stale.world.models.value.selected)
        }

    @Test
    fun `B-523-010 loadModels records replaced model on stale fallback and clears it on send or selectModel`() =
        runTest {
            val f = Fixture(this, selection = ModelRef("prov", "gone"))
            f.operations.catalog =
                Outcome.Ok(snapshot(catalogModel("m1", enabled = false), catalogModel("m2", name = "Model Two")))
            f.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "gone"), null))
            f.switchesModels()
            f.open()
            assertIs<Outcome.Ok<Unit>>(f.world.loadModels())
            assertEquals(
                io.github.eslamasabry.oc.feature.chat.world.ReplacedModel("Gone", "Model Two"),
                f.world.models.value.replaced,
            )
            f.world.draftChanged("hi")
            assertIs<Outcome.Ok<Unit>>(f.world.send("hi"))
            runCurrent()
            assertNull(f.world.models.value.replaced)

            val byDefault = Fixture(this, selection = null)
            byDefault.operations.catalog =
                Outcome.Ok(snapshot(catalogModel("m2", name = "Model Two"), catalogModel("m3", name = "Model Three")))
            byDefault.operations.defaults = Outcome.Ok(ChatDefaults(ModelRef("prov", "old-free"), null))
            byDefault.switchesModels()
            byDefault.open()
            assertIs<Outcome.Ok<Unit>>(byDefault.world.loadModels())
            assertEquals(
                io.github.eslamasabry.oc.feature.chat.world.ReplacedModel("Old Free", "Model Two"),
                byDefault.world.models.value.replaced,
            )
            val m3 = byDefault.world.models.value.choices.first { it.modelId == "m3" }
            assertIs<Outcome.Ok<Unit>>(byDefault.world.selectModel(m3))
            assertNull(byDefault.world.models.value.replaced)
        }
}

/** The header port's context-usage memory, unused by these tests. */
private object NoContextHistory : io.github.eslamasabry.oc.engine.settings.context.ContextUsageHistory {
    override fun fraction(
        profile: io.github.eslamasabry.oc.core.common.ids.ProfileId,
        session: String,
    ): Double? = null

    override suspend fun remember(
        profile: io.github.eslamasabry.oc.core.common.ids.ProfileId,
        session: String,
        fraction: Double?,
    ): io.github.eslamasabry.oc.core.common.Outcome<Unit> = io.github.eslamasabry.oc.core.common.Outcome.Ok(Unit)
}
