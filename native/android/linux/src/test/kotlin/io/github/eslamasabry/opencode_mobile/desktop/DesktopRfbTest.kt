package io.github.eslamasabry.opencode_mobile.desktop

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DesktopRfbTest {
    private fun server(
        security: Int = 1,
        width: Int = 2,
        height: Int = 1,
        messages: DataOutputStream.() -> Unit = {},
    ): ByteArray = ByteArrayOutputStream().apply {
        DataOutputStream(this).apply {
            writeBytes("RFB 003.008\n")
            writeByte(1)
            writeByte(security)
            writeInt(0)
            writeShort(width)
            writeShort(height)
            write(ByteArray(16))
            writeInt(4)
            writeBytes("test")
            messages()
        }
    }.toByteArray()

    private fun DataOutputStream.update(x: Int, vararg colors: Int) {
        writeInt(1) // FramebufferUpdate with one rectangle
        writeShort(x)
        writeShort(0)
        writeShort(colors.size)
        writeShort(1)
        writeInt(0)
        colors.forEach { writeInt(Integer.reverseBytes(it)) }
    }

    @Test
    fun `B-DESKTOP-101 raw updates preserve untouched pixels and skip guest clipboard`() {
        val input = server {
            update(0, 0x123456, 0xabcdef)
            writeByte(2) // Bell
            writeInt(3 shl 24) // ServerCutText
            writeInt(3)
            writeBytes("abc")
            update(1, 0x102030)
        }
        val frames = mutableListOf<IntArray>()
        val client = ByteArrayOutputStream()
        val rfb = DesktopRfb(input.inputStream(), client) { w, h, pixels ->
            assertEquals(2, w)
            assertEquals(1, h)
            frames += pixels.copyOf()
        }
        assertThrows(EOFException::class.java) { rfb.run() }
        assertEquals(2, frames.size)
        assertArrayEquals(intArrayOf(0xff123456.toInt(), 0xffabcdef.toInt()), frames[0])
        assertArrayEquals(intArrayOf(0xff123456.toInt(), 0xff102030.toInt()), frames[1])
        val wire = client.toByteArray()
        assertEquals("RFB 003.008\n", String(wire, 0, 12, Charsets.US_ASCII))
        assertEquals(1, wire[12].toInt())
        assertArrayEquals(byteArrayOf(32, 24, 0, 1), wire.copyOfRange(18, 22))
        assertArrayEquals(byteArrayOf(2, 0, 0, 1, 0, 0, 0, 0), wire.copyOfRange(34, 42))
        assertArrayEquals(byteArrayOf(3, 0, 0, 0, 0, 0, 0, 2, 0, 1), wire.copyOfRange(42, 52))
        assertArrayEquals(byteArrayOf(3, 1, 0, 0, 0, 0, 0, 2, 0, 1), wire.copyOfRange(52, 62))
    }

    @Test
    fun `B-DESKTOP-102 key press release and mouse button mask use network byte order`() {
        val out = ByteArrayOutputStream()
        lateinit var rfb: DesktopRfb
        val input = server(width = 800, height = 600) { update(0, 0) }
        rfb = DesktopRfb(input.inputStream(), out) { _, _, _ ->
            rfb.key(0xff0d, true)
            rfb.key(0xff0d, false)
            rfb.pointer(400, 257, 4)
        }
        assertThrows(EOFException::class.java) { rfb.run() }
        assertArrayEquals(
            byteArrayOf(4, 1, 0, 0, 0, 0, -1, 13, 4, 0, 0, 0, 0, 0, -1, 13, 5, 4, 1, -112, 1, 1),
            out.toByteArray().copyOfRange(52, 74),
        )
    }

    @Test
    fun `B-DESKTOP-103 reject invalid framing before publishing pixels`() {
        val malformed = listOf(
            server(security = 2),
            server(width = 65535, height = 65535),
            server { update(1, 1, 2) },
            server { writeByte(3); write(ByteArray(3)); writeInt(-1) },
            server { update(0, 1, 2) }.dropLast(1).toByteArray(),
        )
        malformed.forEach { bytes ->
            val rfb = DesktopRfb(bytes.inputStream(), ByteArrayOutputStream()) { _, _, _ -> error("Invalid frame") }
            val failure = assertThrows(IOException::class.java) { rfb.run() }
            if (bytes !== malformed.last()) assertEquals(false, failure is EOFException)
        }
    }
}
