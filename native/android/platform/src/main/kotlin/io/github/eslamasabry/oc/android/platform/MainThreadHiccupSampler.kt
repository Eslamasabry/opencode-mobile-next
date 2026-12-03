package io.github.eslamasabry.oc.android.platform

import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.FrameTagSnapshot
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.HiccupFrames

/**
 * The main-thread hiccup sampler behind the developer switch `oc.dev.perfDebug`. While [isOn] says no there is no
 * thread and nothing is posted or read. Switched on, one low-priority daemon thread posts a ping to the main thread
 * ([postToMain]) and looks every 10 ms; a ping unanswered for more than [HiccupFrames.THRESHOLD_MS] has its top
 * frames taken once ([mainStack], written as `class.method:line` only) together with the tags of that moment
 * ([HiccupSink.tagNow]), and when the ping is answered the stall, those frames and those tags go to [onHiccup]. [sync]
 * follows the switch: it starts the thread, or tells it to stop.
 */
public class MainThreadHiccupSampler(
    private val isOn: () -> Boolean,
    private val onHiccup: HiccupSink,
    private val postToMain: (Runnable) -> Unit,
    private val mainStack: () -> Array<StackTraceElement>,
    private val nowMs: () -> Long,
    private val startThread: (Runnable) -> Thread = ::daemonThread,
) {
    /**
     * One run of the sampler thread. It is live before its thread starts: the thread may run before [startThread]
     * returns, so it must never wait to learn which thread it is.
     */
    private class Run {
        @Volatile var live = true

        @Volatile var thread: Thread? = null
    }

    @Volatile private var run: Run? = null

    /** A sampler thread is running (or starting). */
    public val running: Boolean
        get() = run != null

    /** Reads the switch: starts the one sampler thread when on, stops it when off. Repeat-safe from any thread. */
    @Synchronized
    public fun sync() {
        val current = run
        if (isOn()) {
            if (current == null) {
                val next = Run()
                run = next
                next.thread = startThread(Runnable { sample(next) })
            }
        } else if (current != null) {
            run = null
            current.live = false
            current.thread?.interrupt()
        }
    }

    private fun sample(run: Run) {
        val watch =
            HiccupWatch(
                HiccupFrames.THRESHOLD_MS,
                nowMs,
                stack = { MainThreadStack.frames(mainStack()) },
                tag = onHiccup::tagNow,
            )
        try {
            while (run.live) {
                watch.ping()
                postToMain(watch.pong)
                while (run.live && !watch.look()) Thread.sleep(TICK_MS)
                watch.hiccup()?.let { onHiccup.hiccup(it.stallMs, it.frames, it.tag) }
                Thread.sleep(TICK_MS)
            }
        } catch (_: InterruptedException) {
            // Switched off while asleep: the thread ends here.
            Thread.currentThread().interrupt()
        }
    }

    public companion object {
        private const val TICK_MS = 10L

        /** A started daemon thread at the lowest priority, named for a thread dump. */
        public fun daemonThread(body: Runnable): Thread =
            Thread(body, "oc-hiccup-sampler").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
                start()
            }
    }
}

/** Where the sampler's stalls go, and the tags it takes with a stalled stack (none known by default). */
public fun interface HiccupSink {
    public fun hiccup(stallMs: Long, frames: List<String>, tag: FrameTagSnapshot)

    public fun tagNow(): FrameTagSnapshot = FrameTagSnapshot.Unknown
}

/**
 * One ping's bookkeeping, apart from any thread so it can be stepped by hand: [ping] starts a wait, [pong] (run on the
 * main thread) answers it with the time it ran, [look] takes the stack and the [tag]s together once the wait passes
 * [thresholdMs], and [hiccup] says what the stall was once [look] has seen the answer. Whether a stall is kept depends
 * only on the measured answer time; a stall answered before any look saw it running, or while its stack was being
 * taken, has no stack (an empty list).
 */
public class HiccupWatch(
    private val thresholdMs: Long,
    private val nowMs: () -> Long,
    private val stack: () -> List<String>,
    private val tag: () -> FrameTagSnapshot = { FrameTagSnapshot.Unknown },
) {
    /** A kept stall: its length, its top frames (empty when the stack was missed) and the tags taken with them. */
    public data class Hiccup(val stallMs: Long, val frames: List<String>, val tag: FrameTagSnapshot)

    @Volatile private var answeredAt = NONE
    private var pingAt = NONE
    private var frames: List<String>? = null
    private var stallTag: FrameTagSnapshot? = null

    /** Run by the main thread: the ping is answered. */
    public val pong: Runnable = Runnable { answeredAt = nowMs() }

    public fun ping() {
        answeredAt = NONE
        frames = null
        stallTag = null
        pingAt = nowMs()
    }

    /**
     * True once the main thread answered; before that, takes the main stack and the tags once the wait is past the
     * threshold. A missed stack's stall takes its tags when the answer is first seen, the nearest moment left.
     */
    public fun look(): Boolean {
        if (answeredAt != NONE) {
            if (stallTag == null && answeredAt - pingAt > thresholdMs) stallTag = tag()
            return true
        }
        if (frames == null && nowMs() - pingAt > thresholdMs) {
            stallTag = tag()
            val taken = stack()
            val takenBy = nowMs()
            // The main thread may answer after the read above and before the stack is in hand: that stack shows the
            // main thread after the stall, so it is dropped (the stall's measured length is kept).
            val answered = answeredAt
            frames = if (answered != NONE && answered <= takenBy) emptyList() else taken
        }
        return false
    }

    /** The answered ping as a hiccup when it took longer than the threshold, or null when it answered in time. */
    public fun hiccup(): Hiccup? {
        val stallMs = answeredAt - pingAt
        if (answeredAt == NONE || stallMs <= thresholdMs) return null
        return Hiccup(stallMs, frames.orEmpty(), stallTag ?: tag())
    }

    private companion object {
        const val NONE = -1L
    }
}

/** A thread's stack as kept: the top [HiccupFrames.MAX_FRAMES] frames, `class.method:line` only. */
public object MainThreadStack {
    public fun frames(trace: Array<StackTraceElement>): List<String> =
        trace.take(HiccupFrames.MAX_FRAMES).map { HiccupFrames.frame(it.className, it.methodName, it.lineNumber) }
}
