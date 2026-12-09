package io.github.eslamasabry.oc.engine.analytics.health

import io.github.eslamasabry.oc.engine.analytics.AgentEventCost
import io.github.eslamasabry.oc.engine.analytics.AnalyticsEvent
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
import io.github.eslamasabry.oc.engine.analytics.product.ProductScreen
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * One screen visit's always-on signals (owner 2026-12-09: smoothness once per screen visit, every visit, in ranges).
 * A visit starts when a page comes into view ([enter]) or the app comes back to the front ([resume]) and ends when
 * another page comes into view or the app goes to the background ([end]); then it sends `screen_smoothness`,
 * `agent_event_cost` and `list_rebuilds` for what it counted. `context_size_mismatch` is sent at once, at most once per
 * visit. Only counts and sums are kept, in memory; any thread may call it (one atomic state, never a lock).
 */
@OptIn(ExperimentalAtomicApi::class)
public class VisitSignals(private val emit: (AnalyticsEvent) -> Unit) {
    private data class Builds(val change: Long, val count: Int, val most: Int)

    private data class Visit(
        val screen: ProductScreen,
        val frames: Int = 0,
        val slow: Int = 0,
        val frozen: Int = 0,
        val events: Int = 0,
        val eventMicros: Long = 0,
        val worstMicros: Long = 0,
        val builds: Map<SignalList, Builds> = emptyMap(),
        val sizesSent: Boolean = false,
    )

    private val state = AtomicReference<Visit?>(null)
    private val last = AtomicReference<ProductScreen?>(null)

    /** [screen] came into view: the visit before it ends. */
    public fun enter(screen: ProductScreen) {
        last.store(screen)
        finish(state.exchange(Visit(screen)))
    }

    /** The app went to the background: the visit ends. */
    public fun end() {
        finish(state.exchange(null))
    }

    /** The app came back to the front: the last page shown starts a new visit. */
    public fun resume() {
        val screen = last.load() ?: return
        state.compareAndSet(null, Visit(screen))
    }

    /** Frames drawn during the visit: [slow] missed one refresh period, [frozen] took 700 ms or more. */
    public fun frames(total: Int, slow: Int, frozen: Int) {
        if (total <= 0) return
        update { it.copy(frames = it.frames + total, slow = it.slow + slow, frozen = it.frozen + frozen) }
    }

    /** One agent event took [micros] of the main thread. */
    public fun agentEvent(micros: Long) {
        val spent = micros.coerceAtLeast(0)
        update {
            it.copy(
                events = it.events + 1,
                eventMicros = it.eventMicros + spent,
                worstMicros = maxOf(it.worstMicros, spent),
            )
        }
    }

    /** [list] was built for the change [change] (a feed revision: one number per change). */
    public fun listBuilt(list: SignalList, change: Long) {
        update { visit ->
            val before = visit.builds[list]
            val next =
                if (before == null || before.change != change) {
                    Builds(change, 1, maxOf(before?.most ?: 0, 1))
                } else {
                    before.copy(count = before.count + 1, most = maxOf(before.most, before.count + 1))
                }
            visit.copy(builds = visit.builds + (list to next))
        }
    }

    /** The context size the app shows and the one the server reports for the same conversation. */
    public fun contextSizes(shown: Long, reported: Long) {
        val differ = shown > 0 && reported > 0 && shown != reported
        if (!differ || !markSizesSent()) return
        val side = if (shown < reported) ShownSize.Smaller else ShownSize.Larger
        emit(ContextSizeMismatch(side, SizeGap.of(shown, reported)))
    }

    /** True the first time in this visit; false with no visit or when the visit already sent its mismatch. */
    private fun markSizesSent(): Boolean {
        while (true) {
            val current = state.load()
            if (current == null || current.sizesSent) return false
            if (state.compareAndSet(current, current.copy(sizesSent = true))) return true
        }
    }

    private fun update(change: (Visit) -> Visit) {
        while (true) {
            val current = state.load() ?: return
            if (state.compareAndSet(current, change(current))) return
        }
    }

    private fun finish(visit: Visit?) {
        if (visit == null) return
        if (visit.frames > 0) {
            emit(
                ScreenSmoothness(
                    visit.screen,
                    SlowShare.of(visit.slow, visit.frames),
                    FrozenFrames.of(visit.frozen),
                ),
            )
        }
        if (visit.events > 0) {
            emit(
                AgentEventCost(
                    visit.screen,
                    MainThreadCost.ofMicros(visit.eventMicros / visit.events),
                    MainThreadCost.ofMicros(visit.worstMicros),
                ),
            )
        }
        for ((list, builds) in visit.builds) emit(ListRebuilds(list, RebuildsPerChange.of(builds.most)))
    }
}
