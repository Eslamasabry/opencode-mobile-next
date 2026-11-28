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
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.OutgoingPrompt
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.PromptAdmission
import io.github.eslamasabry.oc.core.model.PromptAttachment
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.ServerPage
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionTime
import io.github.eslamasabry.oc.core.model.StreamStatus
import io.github.eslamasabry.oc.core.model.transcript.MessageInfo
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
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
import io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueueStore
import io.github.eslamasabry.oc.engine.delivery.queue.QueueRead
import io.github.eslamasabry.oc.engine.delivery.queue.QueuedPrompt
import io.github.eslamasabry.oc.engine.delivery.receipts.ProfileDirectory
import io.github.eslamasabry.oc.engine.requests.ConnectionRequests
import io.github.eslamasabry.oc.engine.transcript.TranscriptAccessors
import io.github.eslamasabry.oc.engine.transcript.TranscriptEngine
import io.github.eslamasabry.oc.feature.chat.world.ChatGraphAccessors
import io.github.eslamasabry.oc.feature.chat.world.ChatWorld
import io.github.eslamasabry.oc.feature.chat.world.GraphChatWorlds
import io.github.eslamasabry.oc.feature.chat.world.PendingSend
import io.github.eslamasabry.oc.feature.chat.world.PendingState
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.assertIs
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

/** The one saved queue, gateway and worlds the B-500 tests of the offline outbox run against. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalEncodingApi::class)
internal abstract class OfflineOutboxScenario {

    protected val ref = ConversationRef(ProfileId("p1"), SessionId("s1"))
    protected val profile =
        ServerProfile(
            ref.profileId,
            "Home server",
            BackendKind.OpenCode2,
            ServerOrigin("https", "example.invalid", 443),
            ProfileTrust(null, null),
            false,
            null,
        )

    protected val profiles =
        object : ComposerProfiles {
            override fun exists(profileId: String): Boolean = profileId == "p1"

            override fun count(): Int = 1
        }

    protected fun image(name: String = "screenshot.png") =
        PromptAttachment(
            mime = "image/png",
            filename = name,
            url = "data:image/png;base64," + Base64.encode(byteArrayOf(1, 2, 3, 4)),
        )

    /** What a restart would find in the saved queue (read only). */
    protected fun saved(f: Fixture): List<QueuedPrompt> =
        assertIs<QueueRead.Readable>(OfflineQueueStore(f.kv, f.storage.lanes.app).load()).entries

    /** The engine queue of [f]'s connection: what the waiting-sends page and a move write through. */
    protected fun queueOf(f: Fixture) =
        (f.registry.graphFor(ref) as ChatGraphAccessors).chatDelivery.queue!!

    protected class Stores(
        val prefsBackend: InMemoryPrefsBackend = InMemoryPrefsBackend(),
        val composerPrefs: MemoryComposerPrefs = MemoryComposerPrefs(),
        val payloads: MemoryPayloadStore = MemoryPayloadStore(),
    )

    protected class ScriptedGateway(
        private val delegate: FakeServerGateway,
        var history: List<MessageWithParts> = emptyList(),
        var onPrompt: (suspend (SessionId, OutgoingPrompt) -> Outcome<PromptAdmission>?)? = null,
    ) : ServerGateway by delegate {
        val promptAttempts = mutableListOf<OutgoingPrompt>()

        override suspend fun messagePage(
            id: SessionId,
            cursor: String?,
            limit: Int,
        ): Outcome<ServerPage<MessageWithParts>> =
            if (history.isEmpty()) delegate.messagePage(id, cursor, limit)
            else Outcome.Ok(ServerPage(history.toImmutableList(), null))

        override suspend fun prompt(
            session: SessionId,
            prompt: OutgoingPrompt,
            commandId: String?,
        ): Outcome<PromptAdmission> {
            promptAttempts += prompt
            return onPrompt?.invoke(session, prompt) ?: delegate.prompt(session, prompt, commandId)
        }
    }

    protected inner class Fixture(
        val test: TestScope,
        val stores: Stores = Stores(),
        offlineQueueCapable: Boolean = true,
        history: List<MessageWithParts> = emptyList(),
    ) {
        val base =
            FakeServerGateway(listOf(Session(ref.sessionId, time = SessionTime(idleMs = 20)))).apply {
                capabilities.value =
                    capabilities.value.copy(
                        offlinePromptQueue = offlineQueueCapable,
                        promptSteering = true,
                        promptAttachments = true,
                    )
            }
        val gateway = ScriptedGateway(base, history = history)
        val operations = FakeOperationsGateway()
        val dispatcher = StandardTestDispatcher(test.testScheduler)
        val dispatchers = TestDispatchers(dispatcher)
        val clock = TestClock()
        val app = AppCoroutineScope(test.backgroundScope.coroutineContext)
        val kv =
            PrefsKeyValueStore(
                stores.prefsBackend,
                FlutterPrefsCodec(JavaListDecoder.Unsupported),
                StateMigrationGate.alwaysOpen(),
                dispatcher,
            )
        val storage = DeliveryStorage(kv, DefaultWriterLanes(), ProfileDirectory { true })
        val drafts =
            ConversationDrafts(
                Drafts(stores.composerPrefs, AttachmentVault(stores.payloads), profiles, TestClock()),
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
                                setOf(storage),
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
        val worlds = GraphChatWorlds(registry, setOf(drafts), clock = clock, storages = setOf(storage))
        val world: ChatWorld by lazy { worlds.open(ref) }

        suspend fun openOnline() {
            base.events.connect()
            registry.open(profile)
            world
            test.runCurrent()
        }

        fun goOffline() {
            base.events.status.value = StreamStatus.WaitingForNetwork
            test.runCurrent()
        }

        fun reconnect() {
            base.events.connect()
            test.runCurrent()
        }

        fun echoUser(id: String, text: String) {
            base.events.emit(GatewayEvent.MessageUpserted(MessageInfo(id, ref.sessionId.raw, Role.User)))
            base.events.emit(
                GatewayEvent.PartUpserted(Part("p-$id", id, ref.sessionId.raw, PartType.Text, "text", text))
            )
            test.advanceTimeBy(60)
            test.runCurrent()
        }
    }

    protected fun List<PendingSend>.waitingBubble(): PendingSend? =
        firstOrNull { it.state == PendingState.WaitingForConnection }
}
