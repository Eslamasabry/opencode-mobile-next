package io.github.eslamasabry.oc.engine.diagnostics.perf.debug

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The hiccup sampler and the frame lane stamp entries on two threads at once. Each entry's interaction must be the one
 * observed for that entry: a stall seen while a reply streams says streaming even while an idle frame is stamped beside
 * it, and that frame says idle.
 */
class InteractionStampTest {
    @Test
    fun `B-PERFDBG-024 a streaming hiccup and an idle frame stamped side by side each keep their own interaction`() {
        val recorder = PerfDebugRecorder(nowMs = { 0L }).also { it.switch.set(true) }
        // What the person is doing, as each thread observes it: the stalled moment streams, the frame lane sees idle.
        recorder.interactionWord = { if (Thread.currentThread().name == STALL) "streaming" else "idle" }
        val late = FrameStages(totalNs = 40_000_000, deadlineNs = 16_600_000, drawNs = 30_000_000)
        val start = CountDownLatch(1)
        val wrongHiccups = AtomicInteger(0)
        val wrongFrames = AtomicInteger(0)
        val stall =
            thread(name = STALL) {
                start.await()
                repeat(ROUNDS) {
                    recorder.hiccup(stallMs = 90, frames = listOf("a.B.c:1"), tag = recorder.tagNow())
                    val kept = recorder.hiccups.entries().last().tag.interaction
                    if (kept != FrameInteraction.Streaming) wrongHiccups.incrementAndGet()
                }
            }
        val frames =
            thread(name = FRAMES) {
                start.await()
                repeat(ROUNDS) {
                    recorder.frame(late)
                    val kept = recorder.frames.entries().last().tag.interaction
                    if (kept != FrameInteraction.Idle) wrongFrames.incrementAndGet()
                }
            }
        start.countDown()
        stall.join()
        frames.join()
        assertEquals(0, wrongHiccups.get(), "hiccups stamped with the frame lane's idle")
        assertEquals(0, wrongFrames.get(), "frames stamped with the stall's streaming")
    }

    private companion object {
        const val STALL = "oc-test-stall"
        const val FRAMES = "oc-test-frames"
        const val ROUNDS = 50_000
    }
}
