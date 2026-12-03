package io.github.eslamasabry.oc.android.platform

import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.HiccupFrames

/**
 * The main-thread hiccup sampler behind the developer switch `oc.dev.perfDebug`. While [isOn] says no there is no
 * thread and nothing is posted or read. Switched on, one low-priority daemon thread posts a ping to the main thread
 * ([postToMain]) and looks every [tickMs]; a ping unanswered for more than [thresholdMs] has the main thread's top
 * frames taken once ([mainStack], written as `class.method:line` only), and when the ping is answered the stall and
 * those frames go to [onHiccup]. [sync] follows the switch: it starts the thread, or tells it to stop.
 */
public class MainThreadHiccupSampler(
    private val isOn: () -> Boolean,
    private val onHiccup: (stallMs: Long, frames: List<String>) -> Unit,
    private val postToMain: (Runnable) -> Unit,
    private val mainStack: () -> Array<StackTraceElement>,
    private val nowMs: () -> Long,
    private val startThread: (Runnable) -> Thread = ::daemonThread,
    private val thresholdMs: Long = HiccupFrames.THRESHOLD_MS,
    private val tickMs: Long = TICK_MS,
) {
    @Volatile private var thread: Thread? = null

    /** A sampler thread is running (or starting). */
    public val running: Boolean
        get() = thread != null

    /** Reads the switch: starts the one sampler thread when on, stops it when off. Repeat-safe from any thread. */
    @Synchronized
    public fun sync() {
        val current = thread
        if (isOn()) {
            if (current == null) thread = startThread(Runnable { sample() })
        } else if (current != null) {
            thread = null
            current.interrupt()
        }
    }

    private fun sample() {
        val me = Thread.currentThread()
        val watch = HiccupWatch(thresholdMs, nowMs) { MainThreadStack.frames(mainStack()) }
        try {
            while (thread === me) {
                watch.ping()
                postToMain(watch.pong)
                while (thread === me && !watch.look()) Thread.sleep(tickMs)
                watch.hiccup()?.let { onHiccup(it.stallMs, it.frames) }
                Thread.sleep(tickMs)
            }
        } catch (_: InterruptedException) {
            // Switched off while asleep: the thread ends here.
            me.interrupt()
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

/**
 * One ping's bookkeeping, apart from any thread so it can be stepped by hand: [ping] starts a wait, [pong] (run on the
 * main thread) answers it, [look] takes the stack once the wait passes [thresholdMs], and [hiccup] says what the stall
 * was once [look] has seen the answer.
 */
public class HiccupWatch(
    private val thresholdMs: Long,
    private val nowMs: () -> Long,
    private val stack: () -> List<String>,
) {
    public data class Hiccup(val stallMs: Long, val frames: List<String>)

    @Volatile private var answeredAt = NONE
    private var pingAt = NONE
    private var frames: List<String>? = null

    /** Run by the main thread: the ping is answered. */
    public val pong: Runnable = Runnable { answeredAt = nowMs() }

    public fun ping() {
        answeredAt = NONE
        frames = null
        pingAt = nowMs()
    }

    /** True once the main thread answered; before that, takes the main stack once the wait is past the threshold. */
    public fun look(): Boolean {
        if (answeredAt != NONE) return true
        if (frames == null && nowMs() - pingAt > thresholdMs) frames = stack()
        return false
    }

    /** The answered ping as a hiccup, or null when the main thread answered in time. */
    public fun hiccup(): Hiccup? = frames?.let { Hiccup(answeredAt - pingAt, it) }

    private companion object {
        const val NONE = -1L
    }
}

/** A thread's stack as kept: the top [HiccupFrames.MAX_FRAMES] frames, `class.method:line` only. */
public object MainThreadStack {
    public fun frames(trace: Array<StackTraceElement>): List<String> =
        trace.take(HiccupFrames.MAX_FRAMES).map { HiccupFrames.frame(it.className, it.methodName, it.lineNumber) }
}
