package io.github.eslamasabry.oc.engine.delivery

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest

/**
 * The sends in flight are changed on the engine lane but read from any thread (the chat's bubbles, the background
 * send): a read while an online send starts or finishes must never throw (Crashlytics: NoSuchElementException).
 */
class OnlineInFlightReadTest {
    @Test
    fun `B-STATE-041 reading the sends in flight from another thread never throws`() = runTest(timeout = 5.minutes) {
        val w = World(Disk(), this)
        val done = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val readers = List(READERS) {
            thread(start = false) { while (!done.get()) w.queue.onlineInFlight() }.apply {
                setUncaughtExceptionHandler { _, e -> failure.compareAndSet(null, e) }
            }
        }
        readers.forEach { it.start() }
        try {
            var round = 0
            while (round < ROUNDS && failure.get() == null) {
                assertTrue(w.queue.holdOnline(prompt("a", dispatchedAt = NOW_MS)))
                w.queue.finishOnline("a", dispatched = true, accepted = true, error = null)
                round++
            }
        } finally {
            done.set(true)
            readers.forEach { it.join() }
        }
        assertNull(failure.get(), "a read of the sends in flight threw")
    }

    private companion object {
        const val READERS = 3
        const val ROUNDS = 20_000
    }
}
