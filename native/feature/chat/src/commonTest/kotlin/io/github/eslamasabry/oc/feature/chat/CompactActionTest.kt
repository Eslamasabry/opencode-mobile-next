package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.model.PromptAttachment
import io.github.eslamasabry.oc.core.model.transcript.MessageInfo
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.model.transcript.MsgTime
import io.github.eslamasabry.oc.core.model.transcript.Part
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.engine.transcript.state.RunFacts
import io.github.eslamasabry.oc.feature.chat.presentation.ChatConfirm
import io.github.eslamasabry.oc.feature.chat.presentation.ChatLauncher
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.presentation.ChatStatusKind
import io.github.eslamasabry.oc.feature.chat.presentation.LiveNoticeUi
import io.github.eslamasabry.oc.feature.chat.presentation.TurnFactsPresenter
import io.github.eslamasabry.oc.feature.chat.world.ChatLink
import io.github.eslamasabry.oc.feature.chat.world.DraftFacts
import io.github.eslamasabry.oc.feature.chat.world.ReadOnlyChat
import io.github.eslamasabry.oc.feature.chat.world.TurnFeedKeeper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * B-CHAT-179: "Shorten conversation" asks first, runs once, and a failure says so in plain words. These guard the
 * chat's existing behaviour; the OpenCode 2 half (the capability and the request) is B-PROTO-179 in :protocol:oc2.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CompactActionTest {
    private class CompactWorld : FakeChatWorld() {
        override val readOnly = MutableStateFlow<ReadOnlyChat?>(null)
        var compacts = 0
        var compactResult: Outcome<Unit> = Outcome.Ok(Unit)
        var compactGate: CompletableDeferred<Unit>? = null

        override suspend fun compact(): Outcome<Unit> {
            compacts++
            compactGate?.await()
            return compactResult
        }
    }

    private val world =
        CompactWorld().also {
            it.transcript.value = stateOf(*turn(1).toTypedArray())
            it.capabilities.value = ServerCapabilities(sessionCompact = true)
        }

    private fun presenter() = ChatPresenter(world, RecordingNavigator(), Immediate)

    @Test
    fun `B-CHAT-179 opening the confirm sends nothing, confirming shortens once and a second confirm sends nothing`() {
        val p = presenter()
        p.compactRequested()
        assertEquals(ChatConfirm.Compact, p.current().confirm)
        assertEquals(0, world.compacts, "asking first sends nothing")
        p.confirmCompact()
        assertNull(p.current().confirm)
        assertEquals(1, world.compacts)
        p.confirmCompact()
        assertEquals(1, world.compacts, "a second confirm does not send again")
    }

    @Test
    fun `B-CHAT-179 a server without the ability offers no confirm and sends nothing`() {
        world.capabilities.value = ServerCapabilities(sessionCompact = false)
        val p = presenter()
        p.compactRequested()
        assertNull(p.current().confirm)
        p.confirmCompact()
        assertEquals(0, world.compacts)
    }

    @Test
    fun `B-CHAT-179 a reply that runs offers no confirm`() {
        world.transcript.value = stateOf(*turn(1).toTypedArray(), run = RunFacts(busy = true))
        val p = presenter()
        p.compactRequested()
        assertNull(p.current().confirm)
        assertEquals(0, world.compacts)
    }

    @Test
    fun `B-CHAT-179 a refused shortening shows the plain action-failed line`() {
        world.compactResult = Outcome.Failed(Failure.Unexpected())
        val p = presenter()
        p.compactRequested()
        p.confirmCompact()
        assertEquals(1, world.compacts)
        assertEquals(ChatStatusKind.ActionFailed, p.current().status?.kind)
    }

    @Test
    fun `B-CHAT-179 a busy chat whose last part is a running shortening says Shortening conversation`() = runTest {
        val sid = Ref.sessionId.raw
        val keeper = TurnFeedKeeper(sid)
        keeper.history(listOf(ask(sid)))
        keeper.link(ChatLink.Live)
        keeper.event(GatewayEvent.RunStarted(SessionId(sid)), 0)
        val clock =
            object : Clock {
                override fun now(): Instant = Instant.fromEpochMilliseconds(testScheduler.currentTime)
            }
        val facts =
            TurnFactsPresenter(clock).states(keeper.feed, flowOf(false), backgroundScope, SharingStarted.Eagerly)
        runCurrent()
        keeper.event(
            GatewayEvent.MessageUpserted(MessageInfo("m2", sid, Role.Assistant, time = MsgTime(2_000, null))),
            2_000,
        )
        keeper.event(
            GatewayEvent.PartUpserted(
                Part(
                    "cmp-1",
                    "m2",
                    sid,
                    PartType.Compaction,
                    "v2:compaction",
                    noticeMetadata = persistentMapOf("kind" to "running"),
                    ended = true,
                )
            ),
            2_000,
        )
        runCurrent()
        assertEquals(LiveNoticeUi.Compacting, facts.value.live)
    }

    @Test
    fun `B-CHAT-179 cancelling confirm leaves newer drafts and attachments untouched and dispatches nothing`() {
        val file = PromptAttachment("text/plain", "notes.txt", "data:text/plain;base64,eA==")
        world.draft.value = DraftFacts(text = "/compact")
        val p = presenter()
        p.compactRequested()
        assertEquals(ChatConfirm.Compact, p.current().confirm)

        world.draft.value = DraftFacts(text = "newer draft", attachments = listOf(file))
        p.dismissConfirm()
        assertNull(p.current().confirm)
        assertEquals(0, world.compacts)
        assertEquals("newer draft", world.draft.value.text)
        assertEquals(listOf(file), world.draft.value.attachments)
        assertEquals(emptyList(), world.calls)
    }

    @Test
    fun `B-CHAT-179 confirm clears compact draft, keeps newer drafts and blocks duplicate compact`() =
        runTest {
            val file = PromptAttachment("text/plain", "keep.txt", "data:text/plain;base64,eA==")
            val p = presenter()

            // Confirming clears plain /compact when no files are attached.
            world.draft.value = DraftFacts(text = "  /compact  ")
            p.compactRequested()
            p.confirmCompact()
            assertEquals(1, world.compacts)
            assertEquals("", world.draft.value.text)

            // Confirming never overwrites a normal/newer draft or drops attachments.
            world.draft.value = DraftFacts(text = "keep this draft", attachments = listOf(file))
            p.compactRequested()
            p.confirmCompact()
            assertEquals(2, world.compacts)
            assertEquals("keep this draft", world.draft.value.text)
            assertEquals(listOf(file), world.draft.value.attachments)

            // In-flight compact blocks duplicate request/confirm until finished.
            val gate = CompletableDeferred<Unit>()
            world.compactGate = gate
            val asyncPresenter =
                ChatPresenter(
                    world,
                    RecordingNavigator(),
                    ChatLauncher { block -> backgroundScope.launch { block() } },
                )
            asyncPresenter.compactRequested()
            asyncPresenter.confirmCompact()
            runCurrent()
            assertEquals(3, world.compacts)

            asyncPresenter.compactRequested()
            assertNull(asyncPresenter.current().confirm, "cannot reopen confirm while compact is in flight")
            asyncPresenter.compactAgain()
            runCurrent()
            assertEquals(3, world.compacts, "cannot start a duplicate compact while one is in flight")

            gate.complete(Unit)
            runCurrent()
            world.compactGate = null
        }

    @Test
    fun `B-CHAT-179 read-only chat offers no compact confirm and sends nothing`() {
        world.readOnly.value = ReadOnlyChat()
        val p = presenter()
        p.compactRequested()
        assertNull(p.current().confirm)
        p.confirmCompact()
        assertEquals(0, world.compacts)
    }

    @Test
    fun `B-SHORTEN-03-01 busy, in-flight, read-only and unavailable refusals are not started and keep the draft`() {
        world.draft.value = DraftFacts(text = "/compact")
        val p = presenter()
        fun refused(why: String) {
            assertFalse(p.confirmCompactStarted(), "$why: Confirm must answer not started")
            assertNull(p.current().confirm)
            assertEquals("/compact", world.draft.value.text, "$why: the typed draft stays")
        }

        p.compactRequested()
        world.transcript.value = stateOf(*turn(1).toTypedArray(), run = RunFacts(busy = true))
        refused("a reply runs")
        world.transcript.value = stateOf(*turn(1).toTypedArray())

        p.compactRequested()
        world.readOnly.value = ReadOnlyChat()
        refused("the chat is read-only")
        world.readOnly.value = null

        p.compactRequested()
        world.capabilities.value = ServerCapabilities(sessionCompact = false)
        refused("the server lost the ability")
        world.capabilities.value = ServerCapabilities(sessionCompact = true)
        assertEquals(0, world.compacts)

        p.compactRequested()
        val gate = CompletableDeferred<Unit>()
        world.compactGate = gate
        p.compactAgain()
        refused("a shortening is already on its way")
        assertEquals(1, world.compacts)
        gate.complete(Unit)
        world.compactGate = null

        refused("no question is open")
        assertEquals(1, world.compacts)
    }

    @Test
    fun `B-SHORTEN-03-02 an accepted confirm answers started once, clears plain compact and shortens once`() {
        world.draft.value = DraftFacts(text = "/compact")
        val p = presenter()
        p.compactRequested()
        assertTrue(p.confirmCompactStarted())
        assertEquals(1, world.compacts)
        assertEquals("", world.draft.value.text)
        assertFalse(p.confirmCompactStarted(), "a repeated confirm is not started again")
        assertEquals(1, world.compacts)
    }

    private fun ask(sid: String) =
        MessageWithParts(
            MessageInfo("m1", sid, Role.User, time = MsgTime(1_000, null)),
            persistentListOf(Part("p1", "m1", sid, PartType.Text, "text", text = "fix the build", ended = true)),
        )
}
