package io.github.eslamasabry.opencode_mobile.desktop

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.input.InputManager
import android.text.InputType
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager

/** The decoder can publish on its worker. Input callbacks must enqueue work off the UI thread. */
public class DesktopCanvas(
    context: Context,
    sendKey: (Int, Boolean) -> Unit,
    sendPointer: (Int, Int, Int) -> Unit,
) : View(context) {
    private val keys = DesktopInputKeys(sendKey)
    private val pointer = DesktopInputPointer(this, sendPointer)
    private val devices = context.getSystemService(InputManager::class.java)
    private val disconnect = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = Unit

        override fun onInputDeviceChanged(deviceId: Int) = Unit

        override fun onInputDeviceRemoved(deviceId: Int) {
            // Bluetooth and USB keyboards can disappear without sending key-up events.
            resetInput()
        }
    }
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val frameLock = Any()
    private var front: Bitmap? = null
    private var image: DesktopImage? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
    }

    /** Copy synchronously into reusable storage. Skip intermediate draws when the decoder gets ahead. */
    public fun frame(width: Int, height: Int, pixels: IntArray) {
        synchronized(frameLock) {
            val bitmap = front?.takeIf { it.width == width && it.height == height }
                ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { front = it }
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        }
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        if (width <= 0 || height <= 0) return
        synchronized(frameLock) {
            val bitmap = front ?: return
            val fit = DesktopImage.fit(width, height, bitmap.width, bitmap.height)
            image = fit
            bounds.set(fit.left, fit.top, fit.right, fit.bottom)
            canvas.drawBitmap(bitmap, null, bounds, imagePaint)
        }
    }

    public fun showKeyboard() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
            EditorInfo.IME_FLAG_NO_ENTER_ACTION
        return keys.connection(this)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = keys.handle(event) || super.dispatchKeyEvent(event)

    override fun performClick(): Boolean {
        if (image == null || !isEnabled) return false
        pointer.click()
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val fit = image ?: return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) requestFocus()
        return if (event.isFromSource(InputDevice.SOURCE_MOUSE)) pointer.mouse(fit, event) else pointer.touch(fit, event)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) && image?.let { pointer.mouse(it, event) } == true) return true
        return super.onHoverEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_CLASS_POINTER) && image?.let { pointer.mouse(it, event) } == true) return true
        return super.onGenericMotionEvent(event)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus) resetInput()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) resetInput()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        devices?.registerInputDeviceListener(disconnect, handler)
    }

    override fun onDetachedFromWindow() {
        devices?.unregisterInputDeviceListener(disconnect)
        resetInput()
        super.onDetachedFromWindow()
    }

    private fun resetInput() {
        keys.release()
        pointer.cancel()
    }
}
