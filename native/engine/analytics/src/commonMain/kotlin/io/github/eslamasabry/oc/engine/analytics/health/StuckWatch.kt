package io.github.eslamasabry.oc.engine.analytics.health

import io.github.eslamasabry.oc.engine.analytics.AnalyticsEvent
import io.github.eslamasabry.oc.engine.analytics.StuckFor
import io.github.eslamasabry.oc.engine.analytics.StuckWork
import io.github.eslamasabry.oc.engine.analytics.WorkStuck
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * Work the app started that has no tick of its own (a connection attempt): [start] it, [settle] it when it ends, and
 * [check] on the journey tick sends `work_stuck` once at 2 minutes and once at 5 for each piece still unsettled. Only
 * a counter and the start time are kept, in memory; nothing about the work is named. Any thread may call it.
 */
@OptIn(ExperimentalAtomicApi::class)
public class StuckWatch(private val now: () -> Long, private val emit: (AnalyticsEvent) -> Unit) {
    private data class Open(val work: StuckWork, val startMs: Long, val counted: Int = 0)

    private val next = AtomicLong(0)
    private val open = AtomicReference<Map<Long, Open>>(emptyMap())

    /** The work started now; returns its token for [settle]. At most [MAX_OPEN] are watched, the oldest leave first. */
    public fun start(work: StuckWork): Long {
        val token = next.incrementAndFetch()
        change { it + (token to Open(work, now())) - it.keys.sorted().take((it.size + 1 - MAX_OPEN).coerceAtLeast(0)) }
        return token
    }

    public fun settle(token: Long) {
        change { it - token }
    }

    /** Sends every step newly reached by unsettled work; a piece past its last step is no longer watched. */
    public fun check() {
        val at = now()
        val due = ArrayList<WorkStuck>()
        change { map ->
            due.clear()
            map.mapNotNull { (token, piece) ->
                val reached = StuckFor.reached(at - piece.startMs, piece.counted)
                reached.forEach { due += WorkStuck(piece.work, it) }
                val counted = piece.counted + reached.size
                if (counted >= StuckFor.entries.size) null else token to piece.copy(counted = counted)
            }.toMap()
        }
        due.forEach(emit)
    }

    private fun change(transform: (Map<Long, Open>) -> Map<Long, Open>) {
        while (true) {
            val current = open.load()
            if (open.compareAndSet(current, transform(current))) return
        }
    }

    private companion object {
        const val MAX_OPEN = 64
    }
}
