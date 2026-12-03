package io.github.eslamasabry.opencode_mobile.graph

import android.view.MotionEvent
import io.github.eslamasabry.oc.android.platform.MainThreadHiccupSampler
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.PerfDebug
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * The developer recorder's Android wiring: it follows the switch from the first read on, the scroll watcher it shares
 * with the usage meter stops marking once both are off, and a frame Android gives no deadline is judged by the screen.
 */
class PerfDebugWiringTest {
    @Test
    fun `B-PERFDBG-020 an OFF written while the switch is first read stops the sampler with no later change`() =
        runTest {
            val changes = MutableSharedFlow<Set<String>>(extraBufferCapacity = 64)
            var stored = true
            var reads = 0
            var on = false
            val sampler =
                MainThreadHiccupSampler(
                    isOn = { on },
                    onHiccup = { _, _, _ -> },
                    postToMain = {},
                    mainStack = { emptyArray() },
                    nowMs = { 0L },
                    startThread = { body -> Thread(body) }, // never started: the test only follows the switch
                )
            val read = {
                reads++
                val value = stored
                // The person's OFF lands right after the app's first read, before anything else is written.
                if (reads == 1) {
                    stored = false
                    changes.tryEmit(setOf(PerfDebug.PREF_KEY))
                }
                value
            }
            backgroundScope.launch {
                followPerfSwitch(changes, read) { value ->
                    on = value
                    sampler.sync()
                }
            }
            runCurrent()
            assertFalse(on, "the switch ends off, as stored")
            assertFalse(sampler.running, "the sampler stops without waiting for another preference change")
        }

    @Test
    fun `B-PERFDBG-021 once usage and the recorder are both off, the same window's scroll watcher stops marking`() {
        var watching = true
        var marks = 0
        var t = 0L
        val feed = ScrollFeed(slop = 8, watching = { watching }, now = { t }) { marks++ }

        fun drag() {
            feed.touch(MotionEvent.ACTION_DOWN, 0f, 0f)
            t += 200
            feed.touch(MotionEvent.ACTION_MOVE, 0f, 40f)
            feed.touch(MotionEvent.ACTION_UP, 0f, 40f)
        }
        drag()
        assertEquals(2, marks, "watched: the drag and its lift are marked")
        watching = false
        drag()
        assertEquals(2, marks, "both off: the watcher on the same window only passes touches on")
        watching = true
        drag()
        assertEquals(4, marks, "on again: marked again")
    }

    @Test
    fun `B-PERFDBG-022 a frame Android gives no positive deadline is judged against the refresh period`() {
        val period = 16_666_666L
        assertEquals(period, frameDeadlineNs(deadlineNs = 0L, periodNs = period))
        assertEquals(period, frameDeadlineNs(deadlineNs = -1L, periodNs = period))
        assertEquals(period, frameDeadlineNs(deadlineNs = null, periodNs = period))
        assertEquals(8_333_333L, frameDeadlineNs(deadlineNs = 8_333_333L, periodNs = period))
    }
}
