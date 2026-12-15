package io.github.eslamasabry.opencode_mobile.desktop

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

internal class DesktopInputPointer(
    private val view: View,
    private val send: (Int, Int, Int) -> Unit,
) {
    private enum class Gesture { NONE, PRESS, DRAG, SCROLL, CONSUMED }

    private val slop = ViewConfiguration.get(view.context).scaledTouchSlop
    private val scrollStep = view.resources.displayMetrics.density * 32f
    private val wheel = DesktopWheel()
    private var gesture = Gesture.NONE
    private var startX = 0f
    private var startY = 0f
    private var scrollY = 0f
    private var cursor = 0 to 0
    private var held = 0
    private val longPress = Runnable {
        if (gesture == Gesture.PRESS) {
            gesture = Gesture.CONSUMED
            buttons(4)
            buttons(0)
            view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        }
    }

    private fun buttons(mask: Int) {
        held = mask
        send(cursor.first, cursor.second, mask)
    }

    fun click() {
        buttons(1)
        buttons(0)
    }

    fun cancel() {
        view.removeCallbacks(longPress)
        gesture = Gesture.NONE
        if (held != 0) buttons(0)
    }

    fun mouse(fit: DesktopImage, event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            cancel()
            return true
        }
        if (action == MotionEvent.ACTION_HOVER_EXIT || action == MotionEvent.ACTION_HOVER_ENTER) return false
        cursor = fit.position(event.x, event.y, clamp = held != 0) ?: return false
        if (action == MotionEvent.ACTION_SCROLL) {
            wheel.scroll(event.getAxisValue(MotionEvent.AXIS_VSCROLL), held, ::buttons)
            return true
        }
        val mask = desktopMouseMask(action, event.buttonState, held)
        buttons(mask)
        return true
    }

    fun touch(fit: DesktopImage, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancel()
                cursor = fit.position(event.x, event.y) ?: return false
                startX = event.x
                startY = event.y
                gesture = Gesture.PRESS
                view.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                cancel()
                gesture = Gesture.SCROLL
                scrollY = midpoint(event)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                gesture = Gesture.CONSUMED
            }
            MotionEvent.ACTION_MOVE -> move(fit, event)
            MotionEvent.ACTION_UP -> {
                if (gesture == Gesture.PRESS) view.performClick()
                cancel()
            }
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }

    private fun move(fit: DesktopImage, event: MotionEvent) {
        if (gesture == Gesture.SCROLL && event.pointerCount >= 2) {
            val next = midpoint(event)
            wheel.scroll((next - scrollY) / scrollStep, 0, ::buttons)
            scrollY = next
            return
        }
        if (gesture == Gesture.PRESS && hypot(event.x - startX, event.y - startY) > slop) {
            view.removeCallbacks(longPress)
            gesture = Gesture.DRAG
            buttons(1)
        }
        if (gesture == Gesture.DRAG) {
            cursor = fit.position(event.x, event.y, clamp = true) ?: return
            buttons(1)
        }
    }

    private fun midpoint(event: MotionEvent): Float = (event.getY(0) + event.getY(1)) / 2f
}

internal fun desktopMouseMask(action: Int, buttonState: Int, held: Int): Int {
    // Some Android mice report a down/up pair without populating buttonState.
    val state = when {
        action == MotionEvent.ACTION_UP -> 0
        buttonState != 0 -> buttonState
        action == MotionEvent.ACTION_DOWN -> MotionEvent.BUTTON_PRIMARY
        action == MotionEvent.ACTION_MOVE && held == 1 -> MotionEvent.BUTTON_PRIMARY
        else -> 0
    }
    var mask = 0
    if (state and MotionEvent.BUTTON_PRIMARY != 0) mask = mask or 1
    if (state and MotionEvent.BUTTON_TERTIARY != 0) mask = mask or 2
    if (state and MotionEvent.BUTTON_SECONDARY != 0) mask = mask or 4
    return mask
}
