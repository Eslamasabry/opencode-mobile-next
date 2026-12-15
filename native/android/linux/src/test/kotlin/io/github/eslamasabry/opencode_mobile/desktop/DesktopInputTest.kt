package io.github.eslamasabry.opencode_mobile.desktop

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopInputTest {
    @Test
    fun `B-DESKTOP-015 mouse clicks without flags still press drag and release`() {
        assertEquals(1, desktopMouseMask(MotionEvent.ACTION_DOWN, 0, 0))
        assertEquals(1, desktopMouseMask(MotionEvent.ACTION_MOVE, 0, 1))
        assertEquals(0, desktopMouseMask(MotionEvent.ACTION_UP, MotionEvent.BUTTON_PRIMARY, 1))
        assertEquals(0, desktopMouseMask(MotionEvent.ACTION_HOVER_MOVE, 0, 0))
        assertEquals(4, desktopMouseMask(MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_SECONDARY, 0))
    }

    @Test
    fun `B-DESKTOP-011 portrait bars ignore presses but drags release at the desktop edge`() {
        val image = DesktopImage.fit(400, 800, 1600, 900)
        assertNull(image.position(200f, 150f))
        assertEquals(800 to 450, image.position(200f, 400f))
        assertEquals(1599 to 899, image.position(500f, 700f, clamp = true))
        assertEquals(0 to 0, image.position(-1f, 0f, clamp = true))
    }

    @Test
    fun `B-DESKTOP-012 wide displays map through the horizontal offset`() {
        val image = DesktopImage.fit(1200, 600, 800, 600)
        assertNull(image.position(199f, 50f))
        assertEquals(0 to 0, image.position(200f, 0f))
        assertEquals(799 to 599, image.position(999f, 599f))
        assertNull(image.position(1000f, 400f))
    }

    @Test
    fun `B-DESKTOP-013 input preserves Unicode scalar values and terminal keys`() {
        assertEquals(0x61, desktopSymbol('a'.code))
        assertEquals(0xe9, desktopSymbol('é'.code))
        assertEquals(0x01000634, desktopSymbol('ش'.code))
        assertEquals(0x0101f44d, desktopSymbol(0x1f44d))
        assertEquals(0xff0d, desktopSymbol(10))
        assertEquals(0xff09, desktopSymbol(9))
        assertEquals(0, desktopSymbol(0xd800))
        assertEquals(0, desktopSymbol(0))
    }

    @Test
    fun `B-DESKTOP-014 wheel deltas accumulate and keep pressed buttons`() {
        val events = mutableListOf<Int>()
        val wheel = DesktopWheel()
        wheel.scroll(0.25f, 1, events::add)
        assertEquals(emptyList<Int>(), events)
        wheel.scroll(0.75f, 1, events::add)
        wheel.scroll(-2f, 0, events::add)
        assertEquals(listOf(9, 1, 16, 0, 16, 0), events)
    }
}
