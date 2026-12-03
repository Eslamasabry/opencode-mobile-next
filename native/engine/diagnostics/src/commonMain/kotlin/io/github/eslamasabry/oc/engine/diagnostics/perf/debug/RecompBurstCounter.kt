package io.github.eslamasabry.oc.engine.diagnostics.perf.debug

import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlin.concurrent.atomics.AtomicReference

/** A surface that recomposed more than the threshold within one second: when it began and how many times. */
public data class RecompBurst(
    val atMs: Long,
    val surface: String,
    val perSecond: Int,
    val tag: FrameTagSnapshot,
)

/**
 * Counts the compositions of a few hot surfaces (the chat transcript, a turn's work rows, Home's Right now and Recent)
 * in one-second windows and keeps a [RecompBurst] for each window over [thresholdPerSecond]. Off, [recomposed] is one
 * volatile read: no window is opened and nothing is allocated. The open windows and the kept bursts are one value
 * swapped as a whole, so a finished burst moves into the history in the same step that closes its window: a reader
 * sees it open or kept, never neither and never both.
 */
public class RecompBurstCounter(
    private val switch: PerfDebugSwitch,
    private val nowMs: () -> Long,
    private val tag: () -> FrameTagSnapshot = { FrameTagSnapshot.Unknown },
    public val thresholdPerSecond: Int = THRESHOLD_PER_SECOND,
    private val capacity: Int = CAPACITY,
) {
    private class Window(val startMs: Long, val count: Int, val tag: FrameTagSnapshot)

    private class State(val windows: PersistentMap<String, Window>, val bursts: PersistentList<RecompBurst>)

    private val state = AtomicReference(EMPTY)

    /** Surfaces with an open window (zero while the switch has stayed off). */
    public val trackedSurfaces: Int
        get() = state.load().windows.size

    /** One composition of [surface] (a fixed name). */
    public fun recomposed(surface: String) {
        if (!switch.on) return
        val now = nowMs()
        while (true) {
            val current = state.load()
            val open = current.windows[surface]
            val ended = open?.takeIf { now - it.startMs >= WINDOW_MS }
            val next =
                if (open == null || ended != null) Window(now, 1, tag())
                else Window(open.startMs, open.count + 1, open.tag)
            val bursts = ended?.let { keep(current.bursts, surface, it) } ?: current.bursts
            if (state.compareAndSet(current, State(current.windows.put(surface, next), bursts))) return
        }
    }

    /** The closed bursts, oldest first. */
    public fun bursts(): List<RecompBurst> = state.load().bursts

    /**
     * The closed bursts, then every open window already over the threshold, read from one value without closing any:
     * a report taken mid-second neither loses a burst still running nor splits its second in two.
     */
    public fun burstsWithOpen(): List<RecompBurst> {
        val current = state.load()
        val open =
            current.windows.filter { (_, window) -> window.count > thresholdPerSecond }
                .map { (surface, window) -> burst(surface, window) }
        return current.bursts + open
    }

    public fun clear() {
        state.store(EMPTY)
    }

    /** [bursts] with [window] added when it was a burst, the oldest dropped past [capacity]. */
    private fun keep(
        bursts: PersistentList<RecompBurst>,
        surface: String,
        window: Window,
    ): PersistentList<RecompBurst> {
        if (window.count <= thresholdPerSecond) return bursts
        val next = bursts.add(burst(surface, window))
        return if (next.size > capacity) next.removeAt(0) else next
    }

    private fun burst(surface: String, window: Window) = RecompBurst(window.startMs, surface, window.count, window.tag)

    public companion object {
        /** More compositions than this in one second is a burst. */
        public const val THRESHOLD_PER_SECOND: Int = 30
        public const val CAPACITY: Int = 64
        private const val WINDOW_MS = 1_000L
        private val EMPTY = State(persistentMapOf(), persistentListOf())
    }
}
