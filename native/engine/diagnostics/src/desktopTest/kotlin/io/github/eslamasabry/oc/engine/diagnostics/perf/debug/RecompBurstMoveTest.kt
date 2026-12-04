package io.github.eslamasabry.oc.engine.diagnostics.perf.debug

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A recomposition burst moves from its open window into the kept history when its second ends. A report taken while
 * that happens must see the finished burst exactly once: never lost between the two, never counted in both.
 */
class RecompBurstMoveTest {
    @Test
    fun `B-PERFDBG-019 a report taken while a finished burst moves into history sees it exactly once`() {
        val switch = PerfDebugSwitch().also { it.set(true) }
        val clock = AtomicLong(0)
        val counter =
            RecompBurstCounter(switch, nowMs = { clock.get() }, thresholdPerSecond = 1, capacity = MOVES + 1)
        val finished = AtomicInteger(0)
        val writing = AtomicBoolean(true)
        val fault = AtomicReference<String?>(null)
        val writer =
            thread(name = "recomposer") {
                repeat(MOVES) { i ->
                    clock.set(i * 1_000L)
                    counter.recomposed("chat.transcript") // closes window i - 1 (a burst) and opens window i
                    counter.recomposed("chat.transcript") // window i is now a burst: 2 is over the threshold of 1
                    finished.set(i + 1)
                }
                writing.set(false)
            }
        while (writing.get() && fault.get() == null) {
            val due = finished.get()
            val seen = counter.burstsWithOpen()
            val twice = seen.size >= 2 && seen[seen.size - 1].atMs == seen[seen.size - 2].atMs
            when {
                twice -> fault.set("burst at ${seen.last().atMs} ms counted twice")
                seen.size < due -> fault.set("$due bursts finished, the report holds ${seen.size}")
            }
        }
        writer.join()
        assertNull(fault.get())
        assertEquals(MOVES, counter.burstsWithOpen().size)
    }

    private companion object {
        const val MOVES = 50_000
    }
}
