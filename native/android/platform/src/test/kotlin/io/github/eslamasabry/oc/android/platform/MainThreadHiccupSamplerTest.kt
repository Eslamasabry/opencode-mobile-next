package io.github.eslamasabry.oc.android.platform

import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.FrameInteraction
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.FrameTagSnapshot
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.PerfDebugRecorder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The main-thread hiccup sampler behind the developer switch `oc.dev.perfDebug`: no thread and no work while the switch
 * is off; when on, a main thread late by more than 60 ms has its top frames taken as `class.method:line` only.
 */
class MainThreadHiccupSamplerTest {
    private fun element(cls: String, method: String, file: String?, line: Int) =
        StackTraceElement(cls, method, file, line)

    @Test
    fun `B-PERFDBG-009 while the switch is off the sampler starts no thread and asks nothing of the main thread`() {
        var on = false
        var threads = 0
        var posts = 0
        var stacks = 0
        val sampler =
            MainThreadHiccupSampler(
                isOn = { on },
                onHiccup = { _, _, _ -> error("no hiccup while off") },
                postToMain = { posts++ },
                mainStack = {
                    stacks++
                    emptyArray()
                },
                nowMs = { 0L },
                startThread = { body ->
                    threads++
                    Thread(body) // never started: the test only counts
                },
            )
        sampler.sync()
        sampler.sync()
        assertEquals(0, threads)
        assertFalse(sampler.running)
        on = true
        sampler.sync()
        sampler.sync()
        assertEquals(1, threads, "one sampler thread, however often the switch is read")
        assertTrue(sampler.running)
        on = false
        sampler.sync()
        assertFalse(sampler.running, "switched off: the thread is told to stop")
        assertEquals(0, posts)
        assertEquals(0, stacks)
    }

    @Test
    fun `B-PERFDBG-010 a stall past 60 ms takes the main stack once and reports its length`() {
        var now = 0L
        var stacks = 0
        val watch =
            HiccupWatch(thresholdMs = 60, nowMs = { now }, stack = {
                stacks++
                listOf("a.B.c:1")
            })
        watch.ping()
        now = 30
        assertFalse(watch.look())
        assertEquals(0, stacks, "30 ms late is not a hiccup")
        now = 61
        assertFalse(watch.look())
        now = 90
        assertFalse(watch.look())
        assertEquals(1, stacks, "the stack is taken once per stall")
        now = 150
        watch.pong.run()
        assertTrue(watch.look())
        val hiccup = watch.hiccup()!!
        assertEquals(150L, hiccup.stallMs)
        assertEquals(listOf("a.B.c:1"), hiccup.frames)
        watch.ping()
        now = 170
        watch.pong.run()
        assertTrue(watch.look())
        assertNull(watch.hiccup(), "a main thread that answers in time is no hiccup")
    }

    @Test
    fun `B-PERFDBG-017 a stall answered at 65 ms, first seen at 70 ms, is kept by its answer time`() {
        var now = 0L
        var stacks = 0
        val watch =
            HiccupWatch(thresholdMs = 60, nowMs = { now }, stack = {
                stacks++
                listOf("a.B.c:1")
            })
        watch.ping()
        now = 60
        assertFalse(watch.look(), "unanswered at 60 ms: not yet past the threshold")
        now = 65
        watch.pong.run()
        now = 70
        assertTrue(watch.look())
        val hiccup = assertNotNull(watch.hiccup(), "the answer came 65 ms after the ping: a hiccup")
        assertEquals(65L, hiccup.stallMs)
        assertEquals(emptyList(), hiccup.frames, "the sampler missed the stack: it stays unavailable")
        assertEquals(0, stacks, "no stack is taken after the main thread has moved on")
    }

    @Test
    fun `B-PERFDBG-023 a stall answered while its stack is being taken keeps its length and drops that stack`() {
        var now = 0L
        lateinit var watch: HiccupWatch
        watch =
            HiccupWatch(thresholdMs = 60, nowMs = { now }, stack = {
                // look() has read "not answered"; the main thread answers before the stack is in hand, so what
                // comes back is the main thread after the stall, not the stall.
                now = 66
                watch.pong.run()
                now = 68
                listOf("after.Stall.next:9")
            })
        watch.ping()
        now = 61
        assertFalse(watch.look(), "61 ms unanswered: look reads no answer and starts taking the stack")
        now = 72
        assertTrue(watch.look())
        val hiccup = assertNotNull(watch.hiccup(), "answered 66 ms after the ping: a hiccup")
        assertEquals(66L, hiccup.stallMs, "the measured answer time is kept")
        assertEquals(emptyList(), hiccup.frames, "a stack taken after the answer is not the stall's: it is dropped")
    }

    @Test
    fun `B-PERFDBG-018 a stall sampled while streaming keeps its streaming tags after the person goes idle`() {
        var now = 0L
        var interaction = FrameInteraction.Streaming
        val watch =
            HiccupWatch(
                thresholdMs = 60,
                nowMs = { now },
                stack = { listOf("a.B.c:1") },
                tag = { FrameTagSnapshot("chat", interaction, "solid") },
            )
        watch.ping()
        now = 70
        assertFalse(watch.look(), "70 ms unanswered: the stack and the tags are taken now")
        interaction = FrameInteraction.Idle
        now = 120
        watch.pong.run()
        now = 130
        assertTrue(watch.look())
        val hiccup = watch.hiccup()!!
        assertEquals(listOf("a.B.c:1"), hiccup.frames)
        assertEquals(FrameTagSnapshot("chat", FrameInteraction.Streaming, "solid"), hiccup.tag)
        val recorder = PerfDebugRecorder(nowMs = { now }).also { it.switch.set(true) }
        recorder.interactionWord = { "idle" }
        recorder.hiccup(hiccup.stallMs, hiccup.frames, hiccup.tag)
        assertEquals(FrameInteraction.Streaming, recorder.hiccups.entries().single().tag.interaction)
    }

    @Test
    fun `B-PERFDBG-011 a stack becomes at most 20 frames of class, method and line, never a file or a message`() {
        val trace =
            Array(25) { i ->
                element("io.example.Chat\$Row", "draw", "PrivateNotes.kt", i + 1)
            }
        trace[0] = element("io.example.Send", "lambda\$0", "Send.kt", -2)
        val frames = MainThreadStack.frames(trace)
        assertEquals(20, frames.size)
        assertEquals("io.example.Send.lambda\$0:-2", frames[0])
        assertEquals("io.example.Chat\$Row.draw:2", frames[1])
        assertTrue(frames.none { ".kt" in it || "PrivateNotes" in it }, frames.toString())
    }

    @Test
    fun `B-PERFDBG-012 switched on, a slow main thread is reported and switching off stops the thread`() {
        var on = true
        val reported = CountDownLatch(1)
        var stall = 0L
        var top: List<String> = emptyList()
        var seenTag = FrameTagSnapshot.Unknown
        var started: Thread? = null
        val sampler =
            MainThreadHiccupSampler(
                isOn = { on },
                onHiccup =
                    object : HiccupSink {
                        override fun hiccup(stallMs: Long, frames: List<String>, tag: FrameTagSnapshot) {
                            stall = stallMs
                            top = frames
                            seenTag = tag
                            reported.countDown()
                        }

                        override fun tagNow() = FrameTagSnapshot("chat", FrameInteraction.Streaming, "solid")
                    },
                // The "main thread" answers 200 ms late.
                postToMain = { pong ->
                    Thread {
                            Thread.sleep(200)
                            pong.run()
                        }
                        .apply { isDaemon = true }
                        .start()
                },
                mainStack = { arrayOf(element("io.example.Slow", "work", "Slow.kt", 9)) },
                nowMs = { System.nanoTime() / 1_000_000 },
                startThread = { body -> MainThreadHiccupSampler.daemonThread(body).also { started = it } },
            )
        sampler.sync()
        assertTrue(reported.await(10, TimeUnit.SECONDS), "a 200 ms stall is reported")
        assertTrue(stall >= 60, "stall $stall ms")
        assertEquals(listOf("io.example.Slow.work:9"), top)
        assertEquals(FrameInteraction.Streaming, seenTag.interaction, "the tags taken during the stall")
        on = false
        sampler.sync()
        started!!.join(5_000)
        assertFalse(started!!.isAlive, "the sampler thread ends once switched off")
    }
}
