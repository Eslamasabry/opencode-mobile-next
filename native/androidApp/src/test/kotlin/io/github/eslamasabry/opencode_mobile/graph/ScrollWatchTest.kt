package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import android.view.MotionEvent
import android.view.Window
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The scroll watch stays installed on a window once put there. While the usage meter and the developer recorder are
 * both off it must still hand every touch on, once, and read nothing of it: not its action, not its position.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ScrollWatchTest {
    private var forwarded = 0

    /** The window's own callback: counts the touches handed to it. */
    private val windowCallback =
        Proxy.newProxyInstance(CALLBACK.classLoader, arrayOf(CALLBACK)) { _, m, _ ->
            when {
                m.name == "dispatchTouchEvent" -> {
                    forwarded++
                    true
                }
                m.returnType == Boolean::class.javaPrimitiveType -> false
                else -> null
            }
        } as Window.Callback

    private class CountingReader : TouchReader {
        var reads = 0

        override fun action(event: MotionEvent): Int = event.actionMasked.also { reads++ }

        override fun x(event: MotionEvent): Float = event.x.also { reads++ }

        override fun y(event: MotionEvent): Float = event.y.also { reads++ }
    }

    @Test
    fun `B-PERFDBG-025 switched off on the same window, the watch forwards each touch once and reads none of it`() {
        var watching = true
        var scrolls = 0
        val reader = CountingReader()
        val feed = ScrollFeed(slop = 8, watching = { watching }, now = { 0L }) { scrolls++ }
        val watch = ScrollWatch(windowCallback, feed, reader)

        assertTrue(watch.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 0f, 0f, 0)))
        assertEquals(1, forwarded)
        assertEquals(3, reader.reads, "on: the action and the position are read")

        watching = false
        assertTrue(watch.dispatchTouchEvent(MotionEvent.obtain(0, 16, MotionEvent.ACTION_MOVE, 80f, 0f, 0)))
        assertTrue(watch.dispatchTouchEvent(MotionEvent.obtain(0, 32, MotionEvent.ACTION_UP, 80f, 0f, 0)))
        assertEquals(3, forwarded, "every touch still reaches the window, once")
        assertEquals(3, reader.reads, "off: nothing more of a touch is read")
        assertEquals(0, scrolls, "off: no scroll is marked")
    }

    private companion object {
        val CALLBACK: Class<Window.Callback> = Window.Callback::class.java
    }
}
