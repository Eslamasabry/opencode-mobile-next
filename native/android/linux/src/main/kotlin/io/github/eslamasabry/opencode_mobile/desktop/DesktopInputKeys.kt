package io.github.eslamasabry.opencode_mobile.desktop

import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputConnection

/** Remember the symbol sent on key-down. The user may release Shift before releasing that key. */
internal class DesktopInputKeys(private val send: (Int, Boolean) -> Unit) {
    private val held = mutableMapOf<Int, Int>()

    fun release() {
        held.values.forEach { send(it, false) }
        held.clear()
    }

    fun handle(event: KeyEvent): Boolean {
        val key = event.keyCode
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                val symbol = held[key] ?: symbol(event)
                if (symbol == 0) return false
                held[key] = symbol
                send(symbol, true)
            }
            KeyEvent.ACTION_UP -> send(held.remove(key) ?: return false, false)
            else -> return false
        }
        return true
    }

    private fun symbol(event: KeyEvent): Int = when (val code = event.keyCode) {
        KeyEvent.KEYCODE_ESCAPE -> 0xff1b
        KeyEvent.KEYCODE_TAB -> 0xff09
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> 0xff0d
        KeyEvent.KEYCODE_DEL -> 0xff08
        KeyEvent.KEYCODE_FORWARD_DEL -> 0xffff
        KeyEvent.KEYCODE_INSERT -> 0xff63
        KeyEvent.KEYCODE_MOVE_HOME -> 0xff50
        KeyEvent.KEYCODE_MOVE_END -> 0xff57
        KeyEvent.KEYCODE_PAGE_UP -> 0xff55
        KeyEvent.KEYCODE_PAGE_DOWN -> 0xff56
        KeyEvent.KEYCODE_DPAD_LEFT -> 0xff51
        KeyEvent.KEYCODE_DPAD_UP -> 0xff52
        KeyEvent.KEYCODE_DPAD_RIGHT -> 0xff53
        KeyEvent.KEYCODE_DPAD_DOWN -> 0xff54
        KeyEvent.KEYCODE_SHIFT_LEFT -> 0xffe1
        KeyEvent.KEYCODE_SHIFT_RIGHT -> 0xffe2
        KeyEvent.KEYCODE_CTRL_LEFT -> 0xffe3
        KeyEvent.KEYCODE_CTRL_RIGHT -> 0xffe4
        KeyEvent.KEYCODE_CAPS_LOCK -> 0xffe5
        KeyEvent.KEYCODE_ALT_LEFT -> 0xffe9
        KeyEvent.KEYCODE_ALT_RIGHT -> 0xffea
        KeyEvent.KEYCODE_META_LEFT -> 0xffeb
        KeyEvent.KEYCODE_META_RIGHT -> 0xffec
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 0xffbe + code - KeyEvent.KEYCODE_F1
        else -> {
            // The desktop applies Ctrl and Alt itself. Keeping Ctrl here turns Ctrl+C into U+0003.
            val printable = KeyEvent.META_SHIFT_ON or KeyEvent.META_CAPS_LOCK_ON or KeyEvent.META_NUM_LOCK_ON
            desktopSymbol(event.getUnicodeChar(event.metaState and printable))
        }
    }

    private fun stroke(symbol: Int) {
        if (symbol != 0) {
            send(symbol, true)
            send(symbol, false)
        }
    }

    fun connection(view: View): InputConnection = object : BaseInputConnection(view, false) {
        private var composing = ""

        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
            composing = text?.toString().orEmpty()
            return true
        }

        override fun finishComposingText(): Boolean = commitText(composing, 1)

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            composing = ""
            if (text != null) {
                var at = 0
                while (at < text.length) {
                    val code = Character.codePointAt(text, at)
                    stroke(desktopSymbol(code))
                    at += Character.charCount(code)
                }
            }
            return true
        }

        override fun performEditorAction(actionCode: Int): Boolean {
            stroke(0xff0d)
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            repeat(beforeLength.coerceIn(0, 256)) { stroke(0xff08) }
            repeat(afterLength.coerceIn(0, 256)) { stroke(0xffff) }
            return true
        }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
            deleteSurroundingText(beforeLength, afterLength)

        override fun sendKeyEvent(event: KeyEvent): Boolean = handle(event) || super.sendKeyEvent(event)
    }
}
