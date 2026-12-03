package io.github.eslamasabry.oc.engine.diagnostics.perf.debug

import kotlinx.collections.immutable.PersistentMap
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
 * volatile read: no window is opened and nothing is allocated.
 */
public class RecompBurstCounter(
    private val switch: PerfDebugSwitch,
    private val nowMs: () -> Long,
    private val tag: () -> FrameTagSnapshot = { FrameTagSnapshot.Unknown },
    public val thresholdPerSecond: Int = THRESHOLD_PER_SECOND,
    capacity: Int = CAPACITY,
) {
    private class Window(val startMs: Long, val count: Int, val tag: FrameTagSnapshot)

    private val windows = AtomicReference<PersistentMap<String, Window>>(persistentMapOf())
    private val bursts = DebugRing<RecompBurst>(capacity)

    /** Surfaces with an open window (zero while the switch has stayed off). */
    public val trackedSurfaces: Int
        get() = windows.load().size

    /** One composition of [surface] (a fixed name). */
    public fun recomposed(surface: String) {
        if (!switch.on) return
        val now = nowMs()
        while (true) {
            val current = windows.load()
            val open = current[surface]
            val ended = open?.takeIf { now - it.startMs >= WINDOW_MS }
            val next =
                if (open == null || ended != null) Window(now, 1, tag())
                else Window(open.startMs, open.count + 1, open.tag)
            if (windows.compareAndSet(current, current.put(surface, next))) {
                ended?.let { close(surface, it) }
                return
            }
        }
    }

    /** The closed bursts, oldest first. */
    public fun bursts(): List<RecompBurst> = bursts.entries()

    /**
     * The closed bursts, then every open window already over the threshold, read without closing it: a report taken
     * mid-second neither loses a burst still running nor splits its second in two.
     */
    public fun burstsWithOpen(): List<RecompBurst> {
        val open =
            windows.load().filter { (_, window) -> window.count > thresholdPerSecond }
                .map { (surface, window) -> RecompBurst(window.startMs, surface, window.count, window.tag) }
        return bursts.entries() + open
    }

    public fun clear() {
        windows.store(persistentMapOf())
        bursts.clear()
    }

    private fun close(surface: String, window: Window) {
        if (window.count <= thresholdPerSecond) return
        bursts.add(RecompBurst(window.startMs, surface, window.count, window.tag))
    }

    public companion object {
        /** More compositions than this in one second is a burst. */
        public const val THRESHOLD_PER_SECOND: Int = 30
        public const val CAPACITY: Int = 64
        private const val WINDOW_MS = 1_000L
    }
}
