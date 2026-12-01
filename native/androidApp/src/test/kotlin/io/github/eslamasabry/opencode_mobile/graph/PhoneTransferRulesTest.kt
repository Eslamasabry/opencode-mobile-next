package io.github.eslamasabry.opencode_mobile.graph

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException

/** Issue 166: Save to phone and Add from phone touch only this phone's own project files, never through a link. */
class PhoneTransferRulesTest {
    private val made = mutableListOf<File>()

    private fun temp(): File = Files.createTempDirectory("oc-transfer").toFile().also { made += it }

    @AfterTest
    fun clean() {
        made.forEach { it.deleteRecursively() }
    }

    @Test
    fun `I166-FILES-ADD a picked name never carries a path, a control character or a leading dot`() {
        assertEquals("passwd", PhoneTransferRules.safeName("../../etc/passwd"))
        assertEquals("evil.apk", PhoneTransferRules.safeName("dir\\evil.apk"))
        assertEquals(PhoneTransferRules.FALLBACK_NAME, PhoneTransferRules.safeName(".."))
        assertEquals(PhoneTransferRules.FALLBACK_NAME, PhoneTransferRules.safeName("."))
        assertEquals(PhoneTransferRules.FALLBACK_NAME, PhoneTransferRules.safeName(null))
        assertEquals(PhoneTransferRules.FALLBACK_NAME, PhoneTransferRules.safeName("   "))
        assertEquals("hidden", PhoneTransferRules.safeName(".hidden"))
        assertEquals("ab.txt", PhoneTransferRules.safeName("a\u0000b\n.txt"))
        assertEquals("photo.jpg", PhoneTransferRules.safeName("photo.jpg"))
        val long = PhoneTransferRules.safeName("a".repeat(300) + ".txt")
        assertTrue(long.toByteArray().size <= 255 && long.endsWith(".txt"), long)
    }

    @Test
    fun `I166-FILES-ADD a picked name never ends in a space or a dot`() {
        assertEquals("foo", PhoneTransferRules.safeName("foo ."))
        assertEquals("foo", PhoneTransferRules.safeName("foo. ."))
        assertEquals("report.pdf", PhoneTransferRules.safeName("report.pdf . "))
        assertEquals("a b", PhoneTransferRules.safeName("a b\t."))
        assertEquals(PhoneTransferRules.FALLBACK_NAME, PhoneTransferRules.safeName(" . . "))
    }

    @Test
    fun `I166-FILES-ADD an existing name is never overwritten, the copy takes the next free name`() {
        val taken = setOf("photo.jpg", "photo (2).jpg")
        assertEquals("photo (3).jpg", PhoneTransferRules.freeName("photo.jpg", taken::contains))
        assertEquals("README (2)", PhoneTransferRules.freeName("README", setOf("README")::contains))
        assertEquals("new.txt", PhoneTransferRules.freeName("new.txt") { false })
        assertNull(PhoneTransferRules.freeName("x") { true })
    }

    @Test
    fun `I166-FILES-SAVE a path outside the project is refused before any file is read`() {
        val app = "/root/projects/app"
        assertEquals("$app/build/app.apk", PhoneTransferRules.inside(app, "build/app.apk", allowRoot = false))
        assertEquals("$app/a.apk", PhoneTransferRules.inside(app, "$app/a.apk", allowRoot = false))
        assertNull(PhoneTransferRules.inside(app, "../other/x", allowRoot = false))
        assertNull(PhoneTransferRules.inside(app, "/root/.oc-builtin/secret", allowRoot = false))
        assertNull(PhoneTransferRules.inside(app, "/root/projects/apple/x", allowRoot = false))
        assertNull(PhoneTransferRules.inside(app, "a\u0000b", allowRoot = false))
        assertNull(PhoneTransferRules.inside(app, "", allowRoot = false))
        assertEquals(app, PhoneTransferRules.inside(app, "", allowRoot = true))
        assertEquals("$app/lib", PhoneTransferRules.inside(app, "lib/", allowRoot = true))
    }

    @Test
    fun `I166-FILES-SAVE only this phone's project folders map to its files, never the server's home`() {
        val files = temp()
        val shared = File("/storage/emulated/0")
        val ubuntu = PhoneTransferRules.host("/root/projects/app", "/root/projects/app/b/x.apk", files, shared)
        assertEquals(files, ubuntu?.base)
        assertEquals(listOf("linux", "ubuntu", "root", "projects", "app", "b", "x.apk"), ubuntu?.segments)
        File(files, "projects").mkdirs()
        val kept = PhoneTransferRules.host("/root/projects/app", "/root/projects/app/b/x.apk", files, shared)
        assertEquals(listOf("projects", "app", "b", "x.apk"), kept?.segments)
        assertNull(PhoneTransferRules.host("/root", "/root/.bashrc", files, shared))
        assertNull(PhoneTransferRules.host("/root/projects", "/root/projects/x", files, shared))
        assertNull(PhoneTransferRules.host("/home/me/app", "/home/me/app/x", files, shared))
        val card = PhoneTransferRules.host("/sdcard/Proj", "/sdcard/Proj/out/x.apk", files, shared)
        assertEquals(shared, card?.base)
        assertEquals(listOf("Proj", "out", "x.apk"), card?.segments)
        assertNull(PhoneTransferRules.host("/sdcard/Android/data", "/sdcard/Android/data/x", files, shared))
    }

    @Test
    fun `I166-FILES-SAVE a link anywhere on the way is never followed`() {
        val files = temp()
        val outside = temp()
        val app = File(files, "projects/app").also { it.mkdirs() }
        File(app, "real.apk").writeText("apk")
        val secret = File(outside, "secret").also { it.writeText("key") }
        Files.createSymbolicLink(File(app, "link.apk").toPath(), secret.toPath())
        Files.createSymbolicLink(File(app, "sub").toPath(), outside.toPath())
        fun place(vararg tail: String) = HostPlace(files, listOf("projects", "app") + tail)
        assertEquals(File(app, "real.apk").absoluteFile, PhoneTransferRules.walk(place("real.apk"), file = true))
        assertNull(PhoneTransferRules.walk(place("link.apk"), file = true))
        assertNull(PhoneTransferRules.walk(place("sub", "secret"), file = true))
        assertNull(PhoneTransferRules.walk(place("sub"), file = false))
        assertNull(PhoneTransferRules.walk(place(), file = true), "a folder is not a file")
        assertEquals(app.absoluteFile, PhoneTransferRules.walk(place(), file = false))
        assertNull(PhoneTransferRules.walk(place("missing.apk"), file = true))
    }

    @Test
    fun `I166-FILES-ADD a copy lands under a free name and leaves no part file when it fails`() {
        val folder = temp()
        File(folder, "photo.jpg").writeText("old")
        val landed = PhoneTransferRules.receive(folder, "photo.jpg", ByteArrayInputStream("new".toByteArray()), 100) {}
        assertEquals("photo (2).jpg", landed.name)
        assertEquals("new", landed.readText())
        assertEquals("old", File(folder, "photo.jpg").readText())
        assertFailsWith<IOException> {
            PhoneTransferRules.receive(folder, "big.bin", ByteArrayInputStream(ByteArray(10)), 4) {}
        }
        assertFailsWith<CancellationException> {
            PhoneTransferRules.receive(folder, "late.bin", ByteArrayInputStream(ByteArray(10)), 100) {
                throw CancellationException("left")
            }
        }
        assertEquals(setOf("photo.jpg", "photo (2).jpg"), folder.list()!!.toSet())
    }

    @Test
    fun `I166-FILES-SAVE the bytes stream through in chunks, past the viewer's 16 MiB cap`() {
        val big = ByteArray(17 * 1024 * 1024) { (it % 251).toByte() }
        val out = ByteArrayOutputStream()
        val copied = PhoneTransferRules.copy(ByteArrayInputStream(big), out, Long.MAX_VALUE) {}
        assertEquals(big.size.toLong(), copied)
        assertContentEquals(big, out.toByteArray())
        assertFailsWith<IOException> {
            PhoneTransferRules.copy(ByteArrayInputStream(big), ByteArrayOutputStream(), 10) {}
        }
    }
}
