package io.github.eslamasabry.oc.ui.kit.content.terminal

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The scrolled-up terminal grid stays drawable when its history shrinks under it: the alternate screen, a resize, a
 * cleared scrollback. The emulator's renderer throws on a row outside the screen and its transcript.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37],qualifiers = "w360dp-h800dp-xxhdpi")
class AndroidRemoteTerminalViewportTest {
    private var rows = 0
    private val view =
        AndroidRemoteTerminalView(
            ApplicationProvider.getApplicationContext(),
            send = {},
            resize = { newRows, _ -> rows = newRows },
        )

    @Test
    fun `B-TERM-VIEW-001 the alternate screen opening over scrolled-up history draws in selection mode`() {
        showHistory()
        scrollToOldest()
        view.selectText(true)
        view.append("\u001b[?1049h")
        draw()
    }

    @Test
    fun `B-TERM-VIEW-001 the alternate screen opening over selected history draws and drops that selection`() {
        showHistory()
        scrollToOldest()
        selectAcross(0f, TOP_EDGE, RIGHT_EDGE, TOP_EDGE)
        assertEquals("line 000", view.selectedText().trim())
        view.append("\u001b[?1049h")
        draw()
        assertEquals("", view.selectedText())
    }

    @Test
    fun `B-TERM-VIEW-002 a taller view after scrolling up draws`() {
        showHistory()
        scrollToOldest()
        size(WIDTH, HEIGHT * 2)
        draw()
    }

    @Test
    fun `B-TERM-VIEW-002 a wider view that rejoins wrapped history draws after scrolling up`() {
        size(NARROW, HEIGHT)
        repeat(LINES) { view.append("x".repeat(LONG_LINE) + "\r\n") }
        scrollToOldest()
        size(WIDTH * 2, HEIGHT)
        draw()
    }

    @Test
    fun `B-TERM-VIEW-002 a smaller view after scrolling up draws`() {
        showHistory()
        scrollToOldest()
        size(NARROW, HEIGHT / 2)
        draw()
    }

    @Test
    fun `B-TERM-VIEW-003 clearing the scrollback under a scrolled-up selection mode draws`() {
        showHistory()
        scrollToOldest()
        view.selectText(true)
        view.append(CLEAR_SCROLLBACK)
        draw()
    }

    @Test
    fun `B-TERM-VIEW-003 a selection running from history to the screen keeps only the rows that still exist`() {
        size(WIDTH, HEIGHT)
        view.publishSize()
        lines(rows + FEW)
        scrollToOldest()
        selectAcross(WIDTH / 2f, TOP_EDGE, RIGHT_EDGE, HEIGHT - 1f)
        view.append(CLEAR_SCROLLBACK)
        draw()
        val kept = view.selectedText().trim().lines()
        assertTrue("the screen's first row is whole: ${kept.first()}", kept.first().startsWith("line 0"))
        assertFalse("the cleared history is gone", kept.contains("line 000"))
    }

    @Test
    fun `B-TERM-VIEW-004 a selection in history stays pinned while its rows still exist`() {
        showHistory()
        scrollToOldest()
        selectAcross(0f, TOP_EDGE, RIGHT_EDGE, TOP_EDGE)
        view.append("still running")
        draw()
        assertEquals("line 000", view.selectedText().trim())
        selectAcross(0f, TOP_EDGE, RIGHT_EDGE, TOP_EDGE)
        assertEquals("the view did not move", "line 000", view.selectedText().trim())
    }

    @Test
    fun `B-TERM-VIEW-004 scrolled-up history draws and is still there after a redraw`() {
        showHistory()
        scrollToOldest()
        draw()
        draw()
        selectAcross(0f, TOP_EDGE, RIGHT_EDGE, TOP_EDGE)
        assertEquals("line 000", view.selectedText().trim())
    }

    @Test
    fun `B-TERM-VIEW-005 dragging on after the selected rows went starts a fresh selection`() {
        showHistory()
        scrollToOldest()
        view.selectText(true)
        touch(MotionEvent.ACTION_DOWN, 0f, TOP_EDGE)
        touch(MotionEvent.ACTION_MOVE, RIGHT_EDGE, TOP_EDGE)
        view.append(CLEAR_SCROLLBACK)
        touch(MotionEvent.ACTION_MOVE, 0f, TOP_EDGE)
        touch(MotionEvent.ACTION_MOVE, RIGHT_EDGE, TOP_EDGE)
        draw()
        assertTrue("the visible row is selected", view.selectedText().trim().startsWith("line "))
    }

    private fun showHistory() {
        size(WIDTH, HEIGHT)
        lines(LINES)
    }

    private fun lines(count: Int) = repeat(count) { view.append("line %03d\r\n".format(it)) }

    private fun size(width: Int, height: Int) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
    }

    /** One long downward drag: the scroll stops at the oldest row. */
    private fun scrollToOldest() {
        touch(MotionEvent.ACTION_DOWN, 0f, 0f)
        touch(MotionEvent.ACTION_MOVE, 0f, FAR_DRAG)
        touch(MotionEvent.ACTION_MOVE, 0f, FAR_DRAG * 2)
        touch(MotionEvent.ACTION_CANCEL, 0f, FAR_DRAG * 2)
    }

    private fun selectAcross(fromX: Float, fromY: Float, toX: Float, toY: Float) {
        view.selectText(true)
        touch(MotionEvent.ACTION_DOWN, fromX, fromY)
        touch(MotionEvent.ACTION_MOVE, toX, toY)
        touch(MotionEvent.ACTION_UP, toX, toY)
    }

    private fun touch(action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(0L, 0L, action, x, y, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun draw() = view.draw(Canvas(Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)))

    private companion object {
        const val WIDTH = 1080
        const val HEIGHT = 1500
        const val NARROW = 400
        const val LINES = 200
        const val FEW = 5
        const val LONG_LINE = 60
        const val TOP_EDGE = 1f
        const val RIGHT_EDGE = 1079f
        const val FAR_DRAG = 100_000f
        const val CLEAR_SCROLLBACK = "\u001b[3J"
    }
}
