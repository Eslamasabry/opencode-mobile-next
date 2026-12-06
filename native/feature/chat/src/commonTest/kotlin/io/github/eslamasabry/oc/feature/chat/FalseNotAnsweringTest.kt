package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.common.BusyKind
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.testing.TestClock
import io.github.eslamasabry.oc.engine.transcript.state.RunFacts
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.presentation.ChatStatusKind
import io.github.eslamasabry.oc.feature.chat.world.ChatLink
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The owner's phone, 2026-12-06: a chat that was working showed "isn't answering / trying again in 11 s / Try now"
 * while its replies streamed. The connection line is shown only when this chat's link is really down; Try now retries
 * this link, and Restart agent restarts the helper instead of only making sure it runs.
 */
class FalseNotAnsweringTest {
    private companion object {
        const val NOW = 1_767_225_600_000L
    }

    /** A chat on the phone agents' helper; every call it answers is recorded in [calls]. */
    private class HelperWorld(ref: ConversationRef = Ref) : FakeChatWorld(ref) {
        var helper = true
        var startResult: Outcome<Unit> = Outcome.Ok(Unit)
        var restartResult: Outcome<Unit> = Outcome.Ok(Unit)
        override val serverIsAgentHelper: Boolean
            get() = helper
        override val linkRetryAtMs = MutableStateFlow<Long?>(null)
        override val models = MutableStateFlow(ComposerModels(agent = "Antigravity"))
        override val lastEventAtMs = MutableStateFlow<Long?>(null)

        override fun tryLinkNow() {
            calls += "tryLinkNow"
        }

        override suspend fun startAgentHelper(): Outcome<Unit> {
            calls += "startHelper"
            return startResult
        }

        override suspend fun restartAgentHelper(): Outcome<Unit> {
            calls += "restartHelper"
            return restartResult
        }
    }

    private fun presenter(world: HelperWorld) =
        ChatPresenter(world, RecordingNavigator(), Immediate, clock = TestClock(Instant.fromEpochMilliseconds(NOW)))

    @Test
    fun `B-CHAT-NOANS-02 events of this chat arriving keep the not-answering line away`() {
        val world = HelperWorld()
        val presenter = presenter(world)
        world.linkRetryAtMs.value = NOW + 11_000
        world.lastEventAtMs.value = NOW - 2_000
        for (link in listOf(ChatLink.Connecting, ChatLink.Offline)) {
            world.link.value = link
            assertNull(presenter.current().status, "an event of this chat arrived 2 s ago: no $link line")
        }
    }

    @Test
    fun `B-CHAT-NOANS-03 a stream back to Connected leaves no line and no retry time`() {
        val world = HelperWorld()
        val presenter = presenter(world)
        world.link.value = ChatLink.Connecting
        world.linkRetryAtMs.value = NOW + 11_000
        assertEquals(11, assertNotNull(presenter.current().status).retryInSeconds)
        world.link.value = ChatLink.Live
        world.linkRetryAtMs.value = null
        assertNull(presenter.current().status, "the stream is back: neither the line nor its countdown stays")
    }

    @Test
    fun `B-CHAT-NOANS-04 a link really down with no event for 5 s shows this chat's agent line`() {
        val world = HelperWorld()
        val presenter = presenter(world)
        world.transcript.value = stateOf(*turn(1).toTypedArray(), run = RunFacts(busy = true))
        world.link.value = ChatLink.Offline
        world.linkRetryAtMs.value = NOW + 11_000
        world.lastEventAtMs.value = NOW - 5_000
        val line = assertNotNull(presenter.current().status)
        assertEquals(ChatStatusKind.Offline, line.kind)
        assertTrue(line.canRestartAgent)
        assertEquals(11, line.retryInSeconds)
        assertEquals("Antigravity", presenter.current().live?.agentName, "the page names this chat's own agent")
    }

    @Test
    fun `B-CHAT-NOANS-05 another profile's stream going down shows nothing in this chat`() {
        val other = HelperWorld(ConversationRef(ProfileId("p2"), SessionId("s2")))
        other.link.value = ChatLink.Offline
        other.linkRetryAtMs.value = NOW + 11_000
        assertNotNull(presenter(other).current().status, "that profile's own page shows its line")
        val world = HelperWorld()
        assertNull(presenter(world).current().status, "this chat's own link is live; another link is not its news")
    }

    @Test
    fun `B-CHAT-NOANS-06 Restart agent restarts the helper, then retries this link`() {
        val world = HelperWorld().also { it.link.value = ChatLink.Offline }
        presenter(world).restartAgent()
        assertEquals(listOf("restartHelper", "tryLinkNow"), world.calls)
    }

    @Test
    fun `B-CHAT-NOANS-07 Try now starts a stopped helper, then retries this link`() {
        val world = HelperWorld().also { it.link.value = ChatLink.Offline }
        presenter(world).tryLinkNow()
        assertEquals(listOf("startHelper", "tryLinkNow"), world.calls)
    }

    @Test
    fun `B-CHAT-NOANS-08 a restart that fails says so and keeps the action`() {
        val world =
            HelperWorld().also {
                it.link.value = ChatLink.Offline
                it.restartResult = Outcome.Failed(Failure.Busy(BusyKind.SessionBusy))
            }
        val presenter = presenter(world)
        presenter.restartAgent()
        assertEquals(listOf("restartHelper"), world.calls)
        val line = assertNotNull(presenter.current().status)
        assertTrue(line.agentFailed)
        assertTrue(line.canRestartAgent)
        assertFalse(line.startingAgent)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `B-CHAT-NOANS-09 states suppress the line for 5 s with no extra revisions then show it`() =
        runTest {
            val clock = TestClock(Instant.fromEpochMilliseconds(NOW))
            val world = HelperWorld()
            world.lastEventAtMs.value = NOW - 2_000
            world.link.value = ChatLink.Offline
            val presenter = ChatPresenter(world, RecordingNavigator(), Immediate, clock = clock)
            val states =
                presenter.states(backgroundScope, UnconfinedTestDispatcher(testScheduler), SharingStarted.Eagerly)
            runCurrent()
            assertNull(states.value.status, "within 5 s of last event: still suppressed")
            val revWhileSuppressed = states.value.revision
            clock.advance(2_000.milliseconds)
            advanceTimeBy(2_000)
            runCurrent()
            assertNull(states.value.status, "at 4 s: still suppressed")
            assertEquals(revWhileSuppressed, states.value.revision, "ticks inside the grace window bump nothing")
            clock.advance(1_000.milliseconds)
            advanceTimeBy(1_000)
            runCurrent()
            val line = assertNotNull(states.value.status, "at 5 s with no new events: line appears")
            assertEquals(ChatStatusKind.Offline, line.kind)
            assertTrue(line.canRestartAgent)
        }
}
