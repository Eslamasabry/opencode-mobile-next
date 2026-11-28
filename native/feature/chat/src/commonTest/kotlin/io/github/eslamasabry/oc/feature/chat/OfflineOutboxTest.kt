package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.model.PromptDelivery
import io.github.eslamasabry.oc.core.model.StreamStatus
import io.github.eslamasabry.oc.core.model.transcript.MessageInfo
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.model.transcript.Part
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.engine.delivery.queue.OfflineQueueStore
import io.github.eslamasabry.oc.engine.delivery.queue.QueueLimits
import io.github.eslamasabry.oc.engine.delivery.queue.QueueRead
import io.github.eslamasabry.oc.engine.delivery.queue.QueuedPrompt
import io.github.eslamasabry.oc.engine.requests.consent.AutomationBehavior
import io.github.eslamasabry.oc.engine.requests.consent.AutomationPolicy
import io.github.eslamasabry.oc.engine.requests.consent.AutomationPolicyOwner
import io.github.eslamasabry.oc.feature.chat.inbox.presentation.ChatInboxRow
import io.github.eslamasabry.oc.feature.chat.inbox.presentation.PendingNotice
import io.github.eslamasabry.oc.feature.chat.world.ChatGraphAccessors
import io.github.eslamasabry.oc.feature.chat.world.OutboxEviction
import io.github.eslamasabry.oc.feature.chat.world.PendingSend
import io.github.eslamasabry.oc.feature.chat.world.PendingState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi

@OptIn(ExperimentalCoroutinesApi::class)

internal class OfflineOutboxTest : OfflineOutboxScenario() {
    @Test
    fun `B-500 offline send queues waiting item with attachments instead of failing`() = runTest {
        val f = Fixture(this)
        f.openOnline()
        f.goOffline()
        val pic = image()
        assertIs<Outcome.Ok<Unit>>(f.world.replaceAttachments(listOf(pic)))
        f.world.draftChanged("Hold this until signal returns")
        val sent = f.world.send("Hold this until signal returns")
        runCurrent()
        assertIs<Outcome.Ok<Unit>>(sent, "offline send must hold the message instead of failing")
        val waiting =
            assertNotNull(
                f.world.pending.value.waitingBubble(),
                "waiting bubble must stay visible in the chat while offline",
            )
        assertEquals("Hold this until signal returns", waiting.text)
        assertEquals(listOf("screenshot.png"), waiting.files.map { it.name })
        assertTrue(f.base.sentPrompts.isEmpty(), "nothing sent while offline")
    }

    @Test
    fun `B-500 reconnect sends waiting message once automatically with no duplicate`() = runTest {
        val f = Fixture(this)
        f.openOnline()
        f.goOffline()
        f.world.draftChanged("Send once on reconnect")
        assertIs<Outcome.Ok<Unit>>(f.world.send("Send once on reconnect"))
        runCurrent()
        assertNotNull(f.world.pending.value.waitingBubble(), "must wait in chat while offline")
        assertTrue(f.base.sentPrompts.isEmpty())

        f.reconnect()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("Send once on reconnect"), f.base.sentPrompts.map { it.second.text })
        f.echoUser("u-reconnected", "Send once on reconnect")
        assertTrue(f.world.pending.value.isEmpty(), "bubble settles cleanly with no duplicate")
    }

    @Test
    fun `B-500 reopen restores waiting message across restart and sends on reconnect`() = runTest {
        val stores = Stores()
        val first = Fixture(this, stores = stores)
        first.openOnline()
        first.goOffline()
        first.world.draftChanged("Survives app restart")
        assertIs<Outcome.Ok<Unit>>(first.world.send("Survives app restart"))
        runCurrent()
        assertNotNull(first.world.pending.value.waitingBubble(), "held in outbox before close")
        first.worlds.release(first.world)

        val reopened = Fixture(this, stores = stores)
        reopened.world
        runCurrent()
        val restored =
            assertNotNull(
                reopened.world.pending.value.waitingBubble(),
                "waiting message must be restored after app restart while still offline",
            )
        assertEquals("Survives app restart", restored.text)

        reopened.openOnline()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("Survives app restart"), reopened.base.sentPrompts.map { it.second.text })
    }

    @Test
    fun `B-500 online send during active reply steers immediately and never queues`() = runTest {
        val f = Fixture(this)
        f.openOnline()
        f.base.events.emit(GatewayEvent.RunStarted(ref.sessionId))
        advanceTimeBy(60)
        runCurrent()
        assertTrue(f.world.transcript.value.run.busy)

        f.world.draftChanged("Change direction now")
        assertIs<Outcome.Ok<Unit>>(f.world.send("Change direction now"))
        runCurrent()
        assertEquals(listOf("Change direction now"), f.base.sentPrompts.map { it.second.text })
        assertEquals(PromptDelivery.Steer, f.base.sentPrompts.single().second.delivery)
        assertEquals(null, f.world.pending.value.waitingBubble(), "online steer must never queue")
    }

    @Test
    fun `B-500 cancel drops waiting item so reconnect sends nothing`() = runTest {
        val f = Fixture(this)
        f.openOnline()
        f.goOffline()
        f.world.draftChanged("Do not send this")
        assertIs<Outcome.Ok<Unit>>(f.world.send("Do not send this"))
        runCurrent()
        val waiting =
            assertNotNull(
                f.world.pending.value.waitingBubble(),
                "waiting item must exist before cancel",
            )
        assertEquals("Do not send this", waiting.text)

        assertIs<Outcome.Ok<Unit>>(f.world.cancelWaitingSend(waiting.localId))
        runCurrent()
        assertTrue(f.world.pending.value.isEmpty(), "cancelled waiting item must disappear")

        f.reconnect()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(f.base.sentPrompts.isEmpty(), "cancelled item must never send on reconnect")
    }

    @Test
    fun `B-500 server without offline queue capability still holds offline message and sends once`() =
        runTest {
            val f = Fixture(this, offlineQueueCapable = false)
            f.openOnline()
            f.goOffline()
            f.world.draftChanged("Hold on non-queue backend")
            assertIs<Outcome.Ok<Unit>>(f.world.send("Hold on non-queue backend"))
            runCurrent()
            val waiting =
                assertNotNull(
                    f.world.pending.value.waitingBubble(),
                    "waiting item must be held while offline",
                )
            assertEquals("Hold on non-queue backend", waiting.text)
            assertTrue(f.base.sentPrompts.isEmpty())

            f.reconnect()
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(listOf("Hold on non-queue backend"), f.base.sentPrompts.map { it.second.text })
            f.echoUser("u-nonqueue", "Hold on non-queue backend")
            assertTrue(f.world.pending.value.isEmpty(), "bubble settles cleanly with no duplicate")
        }

    @Test
    fun `B-500 presenter keeps waiting message visible offline and forwards cancel`() {
        val world = FakeChatWorld()
        val nav = RecordingNavigator()
        world.load.value = io.github.eslamasabry.oc.feature.chat.world.ChatLoad.Failed(
            Failure.Network(NetworkWhy.Offline),
        )
        world.link.value = io.github.eslamasabry.oc.feature.chat.world.ChatLink.Offline
        world.pending.value =
            kotlinx.collections.immutable.persistentListOf(
                PendingSend(42L, "Held offline", PendingState.WaitingForConnection),
            )
        val presenter =
            io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter(
                world,
                nav,
                Immediate,
            )
        val ui = presenter.current()
        assertEquals(io.github.eslamasabry.oc.feature.chat.presentation.ChatPhase.Live, ui.phase)
        assertEquals(listOf(42L), ui.pending.map { it.localId })
        presenter.cancelWaitingSend(42L)
        assertEquals(listOf("cancelWaitingSend 42"), world.calls)
    }

    @Test
    fun `B-500 no-connection offline send respects closed profile and cancel removes entry`() =
        runTest {
            val f = Fixture(this)
            f.world
            runCurrent()
            f.world.draftChanged("Typed while cold offline")
            assertIs<Outcome.Ok<Unit>>(f.world.send("Typed while cold offline"))
            runCurrent()
            val waiting =
                assertNotNull(
                    f.world.pending.value.waitingBubble(),
                    "waiting bubble must appear even before any connection graph exists",
                )
            val stored =
                assertIs<QueueRead.Readable>(OfflineQueueStore(f.kv, f.storage.lanes.app).load())
            assertEquals(listOf("Typed while cold offline"), stored.entries.map { it.text })

            assertIs<Outcome.Ok<Unit>>(f.world.cancelWaitingSend(waiting.localId))
            runCurrent()
            assertTrue(f.world.pending.value.isEmpty(), "cancelled no-connection bubble must clear")
            val afterCancel =
                assertIs<QueueRead.Readable>(OfflineQueueStore(f.kv, f.storage.lanes.app).load())
            assertTrue(afterCancel.entries.isEmpty(), "cancelled no-connection entry must leave store")

            f.storage.journals.closeProfile(ref.profileId)
            f.world.draftChanged("Blocked after profile close")
            val refused = f.world.send("Blocked after profile close")
            runCurrent()
            val failed =
                assertIs<Outcome.Failed>(
                    refused,
                    "closed profile must refuse offline send through engine queue",
                )
            assertEquals(Failure.Refused(RefusalReason.ProfileClosing), failed.failure)
            assertEquals(
                null,
                f.world.pending.value.waitingBubble(),
                "refused send must not add a waiting bubble",
            )
            val failedBubble =
                assertNotNull(
                    f.world.pending.value.singleOrNull(),
                    "refused offline hold must record a Failed bubble",
                )
            assertEquals(PendingState.Failed, failedBubble.state)
            assertEquals(Failure.Refused(RefusalReason.ProfileClosing), failedBubble.failure)
        }

    @Test
    fun `B-500 non-queue backend keeps saved offline entry if dispatch fails on reconnect`() =
        runTest {
            val f = Fixture(this, offlineQueueCapable = false)
            f.openOnline()
            f.goOffline()
            f.world.draftChanged("Survive failed reconnect dispatch")
            assertIs<Outcome.Ok<Unit>>(f.world.send("Survive failed reconnect dispatch"))
            runCurrent()

            f.gateway.onPrompt = { _, _ ->
                Outcome.Failed(Failure.Refused(RefusalReason.StaleScope))
            }
            f.reconnect()
            advanceTimeBy(1_000)
            runCurrent()
            val saved =
                assertIs<QueueRead.Readable>(OfflineQueueStore(f.kv, f.storage.lanes.app).load())
            assertEquals(
                listOf("Survive failed reconnect dispatch"),
                saved.entries.map { it.text },
                "failed dispatch must never delete the saved offline entry",
            )
            assertNotNull(
                f.world.pending.value.waitingBubble(),
                "failed pre-wire dispatch must remain waiting for next reconnect",
            )

            f.goOffline()
            f.gateway.onPrompt = null
            f.reconnect()
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(
                listOf("Survive failed reconnect dispatch"),
                f.base.sentPrompts.map { it.second.text },
            )
            val afterSent =
                assertIs<QueueRead.Readable>(OfflineQueueStore(f.kv, f.storage.lanes.app).load())
            assertTrue(afterSent.entries.isEmpty(), "saved entry is removed only after dispatch accepts")
        }

    @Test
    fun `B-500 non-queue backend honors disabled automatic queued sends policy`() = runTest {
        val f = Fixture(this, offlineQueueCapable = false)
        val policyJson =
            AutomationPolicy()
                .withBehavior(AutomationBehavior.ReconcileQueuedSends, false)
                .toJson()
                .toString()
        f.kv.commit(f.storage.lanes.app) {
            putString(AutomationPolicyOwner.keyFor(ref.profileId.raw), policyJson)
        }
        f.openOnline()
        f.goOffline()
        f.world.draftChanged("Respect policy off")
        assertIs<Outcome.Ok<Unit>>(f.world.send("Respect policy off"))
        runCurrent()

        f.reconnect()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(
            f.base.sentPrompts.isEmpty(),
            "disabled reconcileQueuedSends must not auto-send on reconnect",
        )
        val saved = assertNotNull(f.world.pending.value.singleOrNull(), "message must remain saved")
        assertEquals(
            "SavedAutomaticOff",
            saved.state.name,
            "with the connection up and automatic sending off, the bubble says so and never waits for a connection",
        )

        assertIs<Outcome.Ok<Unit>>(f.world.retrySend(saved.localId))
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(
            listOf("Respect policy off"),
            f.base.sentPrompts.map { it.second.text },
            "Send now sends the saved message once, whatever the automatic choice is",
        )
        f.echoUser("u-send-now", "Respect policy off")
        assertTrue(f.world.pending.value.isEmpty(), "the bubble settles once the server shows it")
    }

    @Test
    fun `B-500 cancelling waiting item while another send is on wire drops bubble`() = runTest {
        val f = Fixture(this, offlineQueueCapable = true)
        f.openOnline()
        f.goOffline()
        f.world.draftChanged("First on wire")
        assertIs<Outcome.Ok<Unit>>(f.world.send("First on wire"))
        runCurrent()
        f.world.draftChanged("Second to cancel")
        assertIs<Outcome.Ok<Unit>>(f.world.send("Second to cancel"))
        runCurrent()

        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        f.gateway.onPrompt = { _, prompt ->
            if (prompt.text == "First on wire") {
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
            null
        }

        f.reconnect()
        runCurrent()
        firstStarted.await()

        val queue = (f.registry.graphFor(ref) as ChatGraphAccessors).chatDelivery.queue!!
        val secondId = queue.entries().first { it.text == "Second to cancel" }.id
        assertEquals(Outcome.Ok(true), queue.remove(secondId))
        runCurrent()

        assertTrue(
            f.world.pending.value.none { it.text == "Second to cancel" },
            "cancelled entry must be dropped instead of stuck Sending while another send is on wire",
        )
        releaseFirst.complete(Unit)
        runCurrent()
    }

    @Test
    fun `B-500 reopened waiting message with same text as prior history refreshes baseline`() =
        runTest {
            val stores = Stores()
            val prior =
                MessageWithParts(
                    MessageInfo("u-old", ref.sessionId.raw, Role.User),
                    persistentListOf(
                        Part("p-old", "u-old", ref.sessionId.raw, PartType.Text, "text", "Run the tests"),
                    ),
                )
            val first = Fixture(this, stores = stores, history = listOf(prior))
            first.openOnline()
            first.goOffline()
            first.world.draftChanged("Run the tests")
            assertIs<Outcome.Ok<Unit>>(first.world.send("Run the tests"))
            runCurrent()
            first.worlds.release(first.world)

            val reopened = Fixture(this, stores = stores, history = listOf(prior))
            reopened.world
            runCurrent()
            assertNotNull(reopened.world.pending.value.waitingBubble())

            reopened.base.events.status.value = StreamStatus.WaitingForNetwork
            reopened.registry.open(profile)
            runCurrent()
            assertTrue(
                reopened.world.transcript.value.rows.isNotEmpty(),
                "prior history must load before reconnect flush",
            )

            reopened.reconnect()
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(listOf("Run the tests"), reopened.base.sentPrompts.map { it.second.text })
            val sending = reopened.world.pending.value.singleOrNull()
            assertNotNull(
                sending,
                "sending bubble must not prematurely settle against prior u-old history row",
            )
            assertEquals(PendingState.Sending, sending.state)

            reopened.echoUser("u-new", "Run the tests")
            assertTrue(reopened.world.pending.value.isEmpty(), "bubble settles once u-new arrives")
        }

    private suspend fun seedQueue(f: Fixture, count: Int, startCreatedAt: Long) {
        val store = OfflineQueueStore(f.kv, f.storage.lanes.app)
        val entries =
            List(count) { i ->
                QueuedPrompt(
                    id = "seed-$i",
                    profileId = ref.profileId,
                    sessionId = SessionId("other-session"),
                    text = "Seeded prompt $i",
                    createdAt = startCreatedAt + i,
                )
            }
        assertTrue(store.save(entries), "seeding $count queue entries must succeed")
    }

    @Test
    fun `B-500 non-queue backend retry after server refusal clears saved queue before restart`() =
        runTest {
            val stores = Stores()
            val f = Fixture(this, stores = stores, offlineQueueCapable = false)
            f.openOnline()
            f.goOffline()
            f.world.draftChanged("Retry after refusal")
            assertIs<Outcome.Ok<Unit>>(f.world.send("Retry after refusal"))
            runCurrent()

            f.gateway.onPrompt = { _, _ -> Outcome.Failed(Failure.Rejected(status = 400)) }
            f.reconnect()
            advanceTimeBy(1_000)
            runCurrent()
            val failedBubble =
                assertNotNull(
                    f.world.pending.value.singleOrNull(),
                    "server refusal with status must leave a Failed bubble",
                )
            assertEquals(PendingState.Failed, failedBubble.state)

            f.gateway.onPrompt = null
            assertIs<Outcome.Ok<Unit>>(f.world.retrySend(failedBubble.localId))
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(
                listOf("Retry after refusal"),
                f.base.sentPrompts.map { it.second.text },
                "Try again must send the refused prompt",
            )
            f.echoUser("u-retried", "Retry after refusal")
            assertTrue(f.world.pending.value.isEmpty(), "retried bubble must settle cleanly")

            val fresh = Fixture(this, stores = stores, offlineQueueCapable = false)
            fresh.openOnline()
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(
                null,
                fresh.world.pending.value.waitingBubble(),
                "no waiting bubble after restart once Try again succeeded",
            )
            val saved =
                assertIs<QueueRead.Readable>(OfflineQueueStore(fresh.kv, fresh.storage.lanes.app).load())
            assertTrue(saved.entries.isEmpty(), "saved queue must be empty after Try again accepted")
            assertTrue(
                fresh.gateway.promptAttempts.isEmpty(),
                "nothing more may be sent after restart",
            )
        }

    @Test
    fun `B-500 refused offline hold records Failed bubble with reason`() = runTest {
        val fullFixture = Fixture(this)
        seedQueue(
            fullFixture,
            count = QueueLimits.MAX_ENTRIES,
            startCreatedAt = fullFixture.clock.now().toEpochMilliseconds() + 1_000L,
        )
        fullFixture.world
        runCurrent()
        fullFixture.world.draftChanged("51st refused when full")
        val fullResult = fullFixture.world.send("51st refused when full")
        runCurrent()
        assertEquals(
            Failure.Refused(RefusalReason.OfflineQueueFull),
            assertIs<Outcome.Failed>(fullResult).failure,
        )
        val fullBubble =
            assertNotNull(
                fullFixture.world.pending.value.firstOrNull { it.text == "51st refused when full" },
                "full-queue refusal must record a Failed bubble",
            )
        assertEquals(PendingState.Failed, fullBubble.state)
        assertEquals(Failure.Refused(RefusalReason.OfflineQueueFull), fullBubble.failure)

        val slashFixture = Fixture(this)
        slashFixture.openOnline()
        slashFixture.goOffline()
        slashFixture.world.draftChanged("/compact")
        val slashResult = slashFixture.world.send("/compact")
        runCurrent()
        assertEquals(
            Failure.Network(NetworkWhy.Offline),
            assertIs<Outcome.Failed>(slashResult).failure,
        )
        val slashBubble =
            assertNotNull(
                slashFixture.world.pending.value.singleOrNull(),
                "offline slash command must record a Failed bubble",
            )
        assertEquals(PendingState.Failed, slashBubble.state)
        assertEquals(Failure.Network(NetworkWhy.Offline), slashBubble.failure)
    }

    @Test
    fun `B-500 waiting notice omits held offline bubble words while keeping others`() {
        val held = ChatInboxRow("q1", "Hold this offline", local = true, dispatched = false)
        val other = ChatInboxRow("q2", "Another waiting note", local = true, dispatched = false)
        val bubble = PendingSend(1L, "Hold this offline", PendingState.WaitingForConnection)
        assertEquals(
            listOf(other),
            PendingNotice.unsaid(listOf(held, other), listOf(bubble)),
            "waiting line must not repeat words already shown on a held offline bubble",
        )
        val forUndo = ChatInboxRow("q3", "After the undo", local = true, dispatched = false)
        val saved = ChatInboxRow("q4", "Saved for later", local = true, dispatched = false)
        val bubbles =
            listOf(
                PendingSend(2L, "After the undo", PendingState.WaitingForUndo),
                PendingSend(3L, "Saved for later", PendingState.SavedAutomaticOff),
            )
        assertEquals(
            listOf(other),
            PendingNotice.unsaid(listOf(forUndo, other, saved), bubbles),
            "a message held for an undo or by the automatic choice is said by its own bubble too",
        )
    }

    @Test
    fun `B-500 no-connection 51st entry evicts oldest and eviction notice can be read once`() =
        runTest {
            val f = Fixture(this)
            seedQueue(
                f,
                count = QueueLimits.MAX_ENTRIES,
                startCreatedAt = f.clock.now().toEpochMilliseconds() - 10_000L,
            )
            f.world
            runCurrent()
            f.world.draftChanged("51st evicts oldest")
            assertIs<Outcome.Ok<Unit>>(f.world.send("51st evicts oldest"))
            runCurrent()

            val stored =
                assertIs<QueueRead.Readable>(OfflineQueueStore(f.kv, f.storage.lanes.app).load())
            assertEquals(QueueLimits.MAX_ENTRIES, stored.entries.size)
            assertTrue(stored.entries.none { it.id == "seed-0" }, "oldest entry must be evicted")
            assertTrue(stored.entries.any { it.text == "51st evicts oldest" })

            val expected = OutboxEviction(tooOld = 0, overLimit = 1)
            assertEquals(expected, f.world.outboxEviction.value, "detached eviction must be readable")
            val presenter =
                io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter(
                    f.world,
                    RecordingNavigator(),
                    Immediate,
                )
            assertEquals(expected, presenter.current().outboxEviction)
            presenter.dismissOutboxEviction()
            assertEquals(null, f.world.outboxEviction.value, "eviction notice must clear once dismissed")
            assertEquals(null, presenter.current().outboxEviction)
        }
}
