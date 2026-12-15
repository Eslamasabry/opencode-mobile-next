package io.github.eslamasabry.opencode_mobile.desktop

import kotlin.math.min

/** Uniform fit. The same rectangle drives drawing and the inverse pointer transform. */
internal class DesktopImage private constructor(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    private val width: Int,
    private val height: Int,
) {
    fun position(x: Float, y: Float, clamp: Boolean = false): Pair<Int, Int>? {
        if (!clamp && (x < left || x >= right || y < top || y >= bottom)) return null
        val column = ((x - left) * width / (right - left)).toInt().coerceIn(0, width - 1)
        val row = ((y - top) * height / (bottom - top)).toInt().coerceIn(0, height - 1)
        return column to row
    }

    companion object {
        fun fit(viewWidth: Int, viewHeight: Int, width: Int, height: Int): DesktopImage {
            val scale = min(viewWidth.toFloat() / width, viewHeight.toFloat() / height)
            val x = (viewWidth - width * scale) / 2
            val y = (viewHeight - height * scale) / 2
            return DesktopImage(x, y, viewWidth - x, viewHeight - y, width, height)
        }
    }
}

/** X11 uses Latin-1 keysyms directly, with a distinct range for Unicode. */
internal fun desktopSymbol(code: Int): Int = when (code) {
    8 -> 0xff08
    9 -> 0xff09
    10, 13 -> 0xff0d
    27 -> 0xff1b
    127 -> 0xffff
    in 32..126, in 160..255 -> code
    in 0x100..0xd7ff, in 0xe000..0x10ffff -> 0x01000000 or code
    else -> 0
}

/** RFB encodes each scroll step as a momentary button press. */
internal class DesktopWheel {
    private var remainder = 0f

    fun scroll(delta: Float, held: Int, send: (Int) -> Unit) {
        if (!delta.isFinite()) return
        remainder += delta.coerceIn(-24f, 24f)
        val steps = remainder.toInt()
        remainder -= steps
        repeat(kotlin.math.abs(steps)) {
            send(held or if (steps > 0) 8 else 16)
            send(held)
        }
    }
}
