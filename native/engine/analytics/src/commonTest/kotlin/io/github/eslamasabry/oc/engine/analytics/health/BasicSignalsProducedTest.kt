package io.github.eslamasabry.oc.engine.analytics.health

import io.github.eslamasabry.oc.engine.analytics.AgentEventCost
import io.github.eslamasabry.oc.engine.analytics.AnalyticsEvent
import io.github.eslamasabry.oc.engine.analytics.AnalyticsSchema
import io.github.eslamasabry.oc.engine.analytics.AnalyticsTier
import io.github.eslamasabry.oc.engine.analytics.BasicSignals
import io.github.eslamasabry.oc.engine.analytics.ContextSizeMismatch
import io.github.eslamasabry.oc.engine.analytics.FrozenFrames
import io.github.eslamasabry.oc.engine.analytics.ListRebuilds
import io.github.eslamasabry.oc.engine.analytics.MainThreadCost
import io.github.eslamasabry.oc.engine.analytics.RebuildsPerChange
import io.github.eslamasabry.oc.engine.analytics.ScreenSmoothness
import io.github.eslamasabry.oc.engine.analytics.ShownSize
import io.github.eslamasabry.oc.engine.analytics.SignalList
import io.github.eslamasabry.oc.engine.analytics.SizeGap
import io.github.eslamasabry.oc.engine.analytics.SlowShare
import io.github.eslamasabry.oc.engine.analytics.StuckFor
import io.github.eslamasabry.oc.engine.analytics.StuckWork
import io.github.eslamasabry.oc.engine.analytics.WorkStuck
import io.github.eslamasabry.oc.engine.analytics.product.ProductScreen
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * B-ANLY-016 (owner 2026-12-09): the always-on signals for stutter, stuck work and wrong sizes. Each fact the app sees
 * produces exactly one BASIC event of the own-server list, with no switch on: slow frames per screen visit,
 * main-thread time per agent event, list rebuilds per change, a send, a connection, a setup step and a reply turn
 * unsettled at 2 and at 5 minutes, and a shown context size that differs from the reported one.
 */
class BasicSignalsProducedTest {
    @AfterTest fun reset() = AppTelemetry.reset()

    private val seen = mutableListOf<AnalyticsEvent>()
    private val record: (AnalyticsEvent) -> Unit = { seen += it }

    private class NoMemory : SetupJourneyMemory {
        override fun load(): SetupJourneySaved? = null

        override fun save(saved: SetupJourneySaved?) = Unit
    }

    private fun drain(): List<AnalyticsEvent> = seen.toList().also { seen.clear() }

    @Test
    fun `B-ANLY-016 each stutter, stuck-work and wrong-size fact produces one Basic event with no switch on`() {
        // Every switch is off: nothing is installed, the usage list sends nothing; the always-on list still records.
        screenVisits()
        stuckConnection()
        stuckSendAndReply()
        stuckSetupStep()
        everyOneIsOnTheOwnServerList()
    }

    private fun screenVisits() {
        val visits = VisitSignals(record)

        // Slow frames per screen: one event per visit, when the visit ends.
        visits.enter(ProductScreen.Chat)
        visits.frames(total = 100, slow = 20, frozen = 2)
        // Main-thread time per agent event: the usual one (the mean) and the slowest one.
        visits.agentEvent(micros = 500)
        visits.agentEvent(micros = 3_500)
        visits.agentEvent(micros = 20_000)
        // List rebuilds per change: change 7 rebuilt the home list twice, change 8 once: the most is 2.
        visits.listBuilt(SignalList.Home, change = 7)
        visits.listBuilt(SignalList.Home, change = 7)
        visits.listBuilt(SignalList.Home, change = 8)
        // A shown context size that differs from the reported one: once per visit.
        visits.contextSizes(shown = 128_000, reported = 200_000)
        visits.contextSizes(shown = 128_000, reported = 200_000)
        assertEquals(listOf<AnalyticsEvent>(ContextSizeMismatch(ShownSize.Smaller, SizeGap.From10To50)), drain())
        visits.contextSizes(shown = 200_000, reported = 200_000)
        assertEquals(emptyList(), drain(), "equal sizes are no mismatch")

        visits.enter(ProductScreen.Settings)
        assertEquals(
            setOf<AnalyticsEvent>(
                ScreenSmoothness(ProductScreen.Chat, SlowShare.From15To30, FrozenFrames.From1To2),
                AgentEventCost(ProductScreen.Chat, MainThreadCost.From8To16, MainThreadCost.Over16),
                ListRebuilds(SignalList.Home, RebuildsPerChange.Two),
            ),
            drain().toSet(),
        )
        visits.frames(total = 60, slow = 0, frozen = 0)
        visits.end()
        assertEquals(
            listOf<AnalyticsEvent>(ScreenSmoothness(ProductScreen.Settings, SlowShare.Under1, FrozenFrames.None)),
            drain(),
        )
        visits.end()
        assertEquals(emptyList(), drain(), "an ended visit is sent once")
        visits.resume()
        visits.frames(total = 10, slow = 10, frozen = 11)
        visits.end()
        assertEquals(
            listOf<AnalyticsEvent>(ScreenSmoothness(ProductScreen.Settings, SlowShare.Over30, FrozenFrames.Over10)),
            drain(),
            "back from the background, the same screen is a new visit",
        )
    }

    /** A connection still connecting: counted at 2 minutes and again at 5, never twice; a settled one never. */
    private fun stuckConnection() {
        var now = 0L
        val stuck = StuckWatch({ now }, record)
        val connecting = stuck.start(StuckWork.Connection)
        val quick = stuck.start(StuckWork.Connection)
        now = 1_000
        stuck.settle(quick)
        now = 119_999
        stuck.check()
        assertEquals(emptyList(), drain())
        now = 120_000
        stuck.check()
        stuck.check()
        assertEquals(listOf<AnalyticsEvent>(WorkStuck(StuckWork.Connection, StuckFor.TwoMinutes)), drain())
        now = 300_000
        stuck.check()
        stuck.settle(connecting)
        now = 900_000
        stuck.check()
        assertEquals(listOf<AnalyticsEvent>(WorkStuck(StuckWork.Connection, StuckFor.FiveMinutes)), drain())
    }

    /** A send still on Sending, and its reply turn still not ended: both counted by the chat journey's tick. */
    private fun stuckSendAndReply() {
        var chatNow = 10_000L
        val chat = ChatJourney({ chatNow }, HealthFlow(), signals = record)
        chat.sent("s1", onPhone = false)
        chat.busy("s1")
        chatNow += 120_000
        chat.checkStalls()
        val atTwo = drain()
        assertTrue(WorkStuck(StuckWork.Send, StuckFor.TwoMinutes) in atTwo, atTwo.toString())
        assertTrue(WorkStuck(StuckWork.ReplyTurn, StuckFor.TwoMinutes) in atTwo, atTwo.toString())
        chat.settled("s1", accepted = true)
        chatNow += 180_000
        chat.checkStalls()
        val atFive = drain()
        assertTrue(WorkStuck(StuckWork.Send, StuckFor.FiveMinutes) !in atFive, "a settled send is not stuck")
        assertTrue(WorkStuck(StuckWork.ReplyTurn, StuckFor.FiveMinutes) in atFive, atFive.toString())
        chat.ended("s1")
        chatNow += 600_000
        chat.checkStalls()
        assertTrue(drain().none { it is WorkStuck }, "an ended reply turn is not stuck")
    }

    /** A setup step still running. */
    private fun stuckSetupStep() {
        var setupNow = 50_000L
        val setup = SetupJourney({ setupNow }, NoMemory(), HealthFlow(), signals = record)
        setup.observe("job1", SetupJobState.Running, listOf(SetupStepView("node", SetupStepState.Running)), true)
        setupNow += 120_000
        setup.checkStuck()
        assertEquals(listOf<AnalyticsEvent>(WorkStuck(StuckWork.SetupStep, StuckFor.TwoMinutes)), drain())
        setup.observe("job1", SetupJobState.Running, listOf(SetupStepView("node", SetupStepState.Done)), true)
        setupNow += 600_000
        setup.checkStuck()
        assertEquals(emptyList(), drain(), "a finished step is not stuck")
    }

    /** Every one of them is BASIC, on the own-server list, and passes the one check before it may leave. */
    private fun everyOneIsOnTheOwnServerList() {
        val all =
            listOf(
                ScreenSmoothness(ProductScreen.Chat, SlowShare.From15To30, FrozenFrames.From1To2),
                AgentEventCost(ProductScreen.Chat, MainThreadCost.From8To16, MainThreadCost.Over16),
                ListRebuilds(SignalList.Home, RebuildsPerChange.Two),
                WorkStuck(StuckWork.Send, StuckFor.TwoMinutes),
                ContextSizeMismatch(ShownSize.Smaller, SizeGap.From10To50),
            )
        assertEquals(all.map { it.spec.name }.toSet(), AnalyticsSchema.ownServer.map { it.name }.toSet())
        for (event in all) {
            assertEquals(AnalyticsTier.Basic, event.spec.tier, event.spec.name)
            assertNotNull(BasicSignals.wire(event), event.spec.name)
        }
    }
}
