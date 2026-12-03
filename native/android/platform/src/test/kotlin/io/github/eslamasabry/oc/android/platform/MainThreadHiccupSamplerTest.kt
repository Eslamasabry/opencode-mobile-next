package io.github.eslamasabry.oc.android.platform

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
                onHiccup = { _, _ -> error("no hiccup while off") },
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
            HiccupWatch(thresholdMs = 60, nowMs = { now }) {
                stacks++
                listOf("a.B.c:1")
            }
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
    fun `B-PERFDBG-011 a stack becomes at most 20 frames of class, method and line, never a file or a message`() {
        val trace =
            Array(25) { i ->
                element("io.example.Chat\$Row", "draw", "token-sk-ant-api03-FAKEFAKEFAKE.kt", i + 1)
            }
        trace[0] = element("io.example.Send", "lambda\$0", "Send.kt", -2)
        val frames = MainThreadStack.frames(trace)
        assertEquals(20, frames.size)
        assertEquals("io.example.Send.lambda\$0:-2", frames[0])
        assertEquals("io.example.Chat\$Row.draw:2", frames[1])
        assertTrue(frames.none { ".kt" in it || "sk-ant" in it || "FAKE" in it }, frames.toString())
    }

    @Test
    fun `B-PERFDBG-012 switched on, a slow main thread is reported and switching off stops the thread`() {
        var on = true
        val reported = CountDownLatch(1)
        var stall = 0L
        var frames: List<String> = emptyList()
        var started: Thread? = null
        val sampler =
            MainThreadHiccupSampler(
                isOn = { on },
                onHiccup = { ms, top ->
                    stall = ms
                    frames = top
                    reported.countDown()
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
        assertEquals(listOf("io.example.Slow.work:9"), frames)
        on = false
        sampler.sync()
        started!!.join(5_000)
        assertFalse(started!!.isAlive, "the sampler thread ends once switched off")
    }
}
