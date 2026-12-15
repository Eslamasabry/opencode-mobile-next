package io.github.eslamasabry.opencode_mobile.desktop

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ProtocolException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * RFB 3.8 (RFC 6143), exclusively for the app's private desktop Unix socket.
 * The caller owns the socket. No credentials, remote endpoints or clipboard sharing.
 * The reader reuses the ARGB buffer. Copy its pixels before the callback returns.
 */
public class DesktopRfb(
    input: InputStream,
    output: OutputStream,
    private val onFrame: (width: Int, height: Int, pixels: IntArray) -> Unit,
) {
    private val source = DataInputStream(input.buffered())
    private val sink = DataOutputStream(output.buffered())
    private var width = 0
    private var height = 0
    private var ready = false

    /** Run once on a worker thread. Closing the underlying socket interrupts the reader. */
    @Throws(IOException::class)
    public fun run() {
        handshake()
        val pixels = IntArray(width * height)
        val row = ByteArray(width * BYTES_PER_PIXEL)
        val colors = ByteBuffer.wrap(row).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        try {
            synchronized(sink) {
                requestUpdate(incremental = false)
                ready = true
            }
            while (true) {
                when (source.readUnsignedByte()) {
                    0 -> {
                        source.readUnsignedByte()
                        val count = source.readUnsignedShort()
                        validate(count <= MAX_RECTS)
                        var remaining = MAX_PIXELS * 2
                        repeat(count) {
                            val x = source.readUnsignedShort()
                            val y = source.readUnsignedShort()
                            val w = source.readUnsignedShort()
                            val h = source.readUnsignedShort()
                            validate(x + w <= width && y + h <= height && source.readInt() == RAW)
                            remaining -= w * h
                            validate(remaining >= 0)
                            repeat(h) { line ->
                                source.readFully(row, 0, w * BYTES_PER_PIXEL)
                                val start = (y + line) * width + x
                                for (pixel in 0 until w) pixels[start + pixel] = colors.get(pixel) or OPAQUE
                            }
                        }
                        if (count > 0) onFrame(width, height, pixels)
                        synchronized(sink) { requestUpdate(incremental = true) }
                    }
                    2 -> Unit // Bell
                    3 -> {
                        source.readFully(row, 0, 3)
                        discard(source.readInt(), MAX_CUT_TEXT)
                    }
                    else -> throw ProtocolException("Unsupported desktop message")
                }
            }
        } finally {
            synchronized(sink) { ready = false }
        }
    }

    private fun handshake() {
        val banner = ByteArray(VERSION.size)
        source.readFully(banner)
        validate(banner.contentEquals(VERSION))
        sink.write(VERSION)
        sink.flush()
        val offered = ByteArray(source.readUnsignedByte())
        source.readFully(offered)
        validate(offered.contains(NONE.toByte()))
        sink.writeByte(NONE)
        sink.flush()
        validate(source.readInt() == 0)
        sink.writeByte(1) // Shared session, never disconnect existing clients
        sink.flush()

        width = source.readUnsignedShort()
        height = source.readUnsignedShort()
        validate(width in 1..MAX_EDGE && height in 1..MAX_EDGE && width * height <= MAX_PIXELS)
        discard(16, 16) // Default pixel format
        discard(source.readInt(), MAX_NAME)
        // SetPixelFormat: 32 bpp, depth 24, little endian, true color, red/green/blue shifts 16/8/0.
        sink.write(byteArrayOf(0, 0, 0, 0, 32, 24, 0, 1, 0, -1, 0, -1, 0, -1, 16, 8, 0, 0, 0, 0))
        sink.write(byteArrayOf(2, 0, 0, 1)) // SetEncodings
        sink.writeInt(RAW)
    }

    private fun discard(length: Int, limit: Int) {
        validate(length in 0..limit)
        var left = length
        val scratch = ByteArray(minOf(left, 4096))
        while (left > 0) {
            val chunk = minOf(left, scratch.size)
            source.readFully(scratch, 0, chunk)
            left -= chunk
        }
    }

    private fun requestUpdate(incremental: Boolean) {
        sink.writeByte(3)
        sink.writeBoolean(incremental)
        sink.writeInt(0)
        sink.writeShort(width)
        sink.writeShort(height)
        sink.flush()
    }

    /** Send from an ordered input worker, never from the UI event loop. */
    @Throws(IOException::class)
    public fun key(keysym: Int, down: Boolean) {
        synchronized(sink) {
            if (!ready) return
            sink.writeByte(4)
            sink.writeBoolean(down)
            sink.writeShort(0)
            sink.writeInt(keysym)
            sink.flush()
        }
    }

    /** Absolute framebuffer coordinates and RFB button bit mask. */
    @Throws(IOException::class)
    public fun pointer(x: Int, y: Int, buttons: Int) {
        synchronized(sink) {
            if (!ready) return
            sink.writeByte(5)
            sink.writeByte(buttons)
            sink.writeShort(x.coerceIn(0, width - 1))
            sink.writeShort(y.coerceIn(0, height - 1))
            sink.flush()
        }
    }

    private fun validate(ok: Boolean) {
        if (!ok) throw ProtocolException("Invalid desktop stream")
    }

    private companion object {
        val VERSION = "RFB 003.008\n".toByteArray(Charsets.US_ASCII)
        const val NONE = 1
        const val RAW = 0
        const val OPAQUE = -0x1000000
        const val MAX_PIXELS = 4096 * 2160
        const val MAX_EDGE = 4096
        const val MAX_RECTS = 16384
        const val BYTES_PER_PIXEL = 4
        const val MAX_NAME = 65536
        const val MAX_CUT_TEXT = 1024 * 1024
    }
}
