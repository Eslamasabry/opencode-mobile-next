package io.github.eslamasabry.oc.ui.kit

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.TransactionTooLargeException
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.eslamasabry.oc.ui.kit.foundation.KitAndroidClipboard
import io.github.eslamasabry.oc.ui.kit.foundation.KitAndroidClipboardBoundary
import io.github.eslamasabry.oc.ui.kit.foundation.KitClipboardMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLog

/** A clipboard service behind a Binder buffer of [limit] UTF-16 units: a longer text is refused with [failure]. */
@Implements(ClipboardManager::class)
class TightBinderClipboard {
    @Implementation
    fun setPrimaryClip(clip: ClipData) {
        val length = clip.getItemAt(0).text?.length ?: 0
        if (length > limit) throw failure()
        stored = clip
    }

    companion object {
        /** 1 MB of UTF-16, the whole process's Binder buffer. */
        const val BINDER_CHARS: Int = 500_000

        var limit: Int = BINDER_CHARS
        var failure: () -> Exception = { wrapped() }
        var stored: ClipData? = null

        /** What `ClipboardManager.setPrimaryClip` really throws: the system server's RemoteException, rethrown. */
        fun wrapped(): Exception = RuntimeException(TransactionTooLargeException("data parcel size 4000000 bytes"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [TightBinderClipboard::class])
class KitClipboardTooLargeTest {
    @get:Rule val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()

    @Before
    fun freshClipboard() {
        TightBinderClipboard.limit = TightBinderClipboard.BINDER_CHARS
        TightBinderClipboard.failure = { TightBinderClipboard.wrapped() }
        TightBinderClipboard.stored = null
    }

    private fun storedText(): String = TightBinderClipboard.stored!!.getItemAt(0).text.toString()

    private fun storedSensitive(): Boolean =
        TightBinderClipboard.stored!!.description.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE)

    /** The start of [original], long enough to be useful, ending on a whole character. */
    private fun assertCleanStart(original: String) {
        val copied = storedText()
        assertTrue("The start of the text must be copied", copied.length >= MIN_USEFUL_CHARS)
        assertTrue("Only the end may be missing", original.length > copied.length && original.startsWith(copied))
        assertFalse("A surrogate pair was split", copied.last().isHighSurrogate())
    }

    @Test
    fun `B-SEC-145 a text too large for one transaction copies its start and stays Sensitive`() {
        val text = "line of a long log\n".repeat(200_000)
        KitAndroidClipboard.write(app, text, KitClipboardMode.Sensitive)
        assertCleanStart(text)
        assertTrue(storedSensitive())
    }

    @Test
    fun `B-SEC-145 a text too large for one transaction stays Public when the copy was Public`() {
        val text = "word ".repeat(400_000)
        KitAndroidClipboard.write(app, text, KitClipboardMode.Public, "OpenCode Mobile")
        assertCleanStart(text)
        assertFalse(storedSensitive())
        assertEquals("OpenCode Mobile", TightBinderClipboard.stored!!.description.label.toString())
    }

    @Test
    fun `B-SEC-145 a transaction failure thrown unwrapped does not crash the copy either`() {
        TightBinderClipboard.failure = { TransactionTooLargeException() }
        val text = "x".repeat(2_000_000)
        KitAndroidClipboard.write(app, text, KitClipboardMode.Sensitive)
        assertCleanStart(text)
        assertTrue(storedSensitive())
    }

    @Test
    fun `B-SEC-145 a cut text never ends inside a surrogate pair at either alignment`() {
        for (lead in listOf("", "x")) {
            val text = lead + FACE.repeat(1_000_000)
            KitAndroidClipboard.write(app, text, KitClipboardMode.Public)
            assertCleanStart(text)
        }
    }

    @Test
    fun `B-SEC-145 a clipboard that refuses even the start leaves the app running`() {
        TightBinderClipboard.limit = 0
        KitAndroidClipboard.write(app, "y".repeat(2_000_000), KitClipboardMode.Sensitive)
        assertNull(TightBinderClipboard.stored)
    }

    @Test
    fun `B-SEC-145 a text that fits is copied whole and verbatim`() {
        for (text in listOf("", "  a reply\n\twith space  $FACE", FACE.repeat(50_000))) {
            KitAndroidClipboard.write(app, text, KitClipboardMode.Sensitive)
            assertEquals(text, storedText())
            assertTrue(storedSensitive())
        }
    }

    @Test
    fun `B-SEC-145 a failure that is not about size is not hidden`() {
        TightBinderClipboard.limit = 0
        TightBinderClipboard.failure = { SecurityException("not allowed") }
        assertThrows(SecurityException::class.java) {
            KitAndroidClipboard.write(app, "short", KitClipboardMode.Public)
        }
    }

    @Test
    fun `B-SEC-145 a native selection too large for one transaction copies its start and stays Sensitive`() = runTest {
        var clipboard: Clipboard? = null
        compose.setContent {
            KitAndroidClipboardBoundary(app, KitClipboardMode.Sensitive) { clipboard = LocalClipboard.current }
        }
        compose.waitForIdle()
        val text = "selected file contents\n".repeat(100_000)
        clipboard!!.setClipEntry(ClipEntry(ClipData.newPlainText("", text)))
        assertCleanStart(text)
        assertTrue(storedSensitive())
    }

    @Test
    fun `B-SEC-145 a long copy is capped before it reaches the clipboard`() {
        TightBinderClipboard.limit = Int.MAX_VALUE
        KitAndroidClipboard.write(app, "a".repeat(300_000), KitClipboardMode.Sensitive)
        assertEquals(CAP_CHARS, storedText().length)
        assertTrue(storedSensitive())
        val atCap = "b".repeat(CAP_CHARS)
        KitAndroidClipboard.write(app, atCap, KitClipboardMode.Sensitive)
        assertEquals(atCap, storedText())
        KitAndroidClipboard.write(app, "x" + FACE.repeat(150_000), KitClipboardMode.Sensitive)
        assertEquals(CAP_CHARS - 1, storedText().length)
        assertFalse("A surrogate pair was split", storedText().last().isHighSurrogate())
    }

    @Test
    fun `B-SEC-145 a long native selection is capped before it reaches the clipboard`() = runTest {
        TightBinderClipboard.limit = Int.MAX_VALUE
        var clipboard: Clipboard? = null
        compose.setContent {
            KitAndroidClipboardBoundary(app, KitClipboardMode.Sensitive) { clipboard = LocalClipboard.current }
        }
        compose.waitForIdle()
        clipboard!!.setClipEntry(ClipEntry(ClipData.newPlainText("", "s".repeat(300_000))))
        assertEquals(CAP_CHARS, storedText().length)
        assertTrue(storedSensitive())
    }

    @Test
    fun `B-SEC-145 a refused capped copy falls back to a shorter start`() {
        TightBinderClipboard.limit = 50_000
        KitAndroidClipboard.write(app, "c".repeat(300_000), KitClipboardMode.Sensitive)
        assertEquals(SHORT_CHARS, storedText().length)
        assertTrue(storedSensitive())
    }

    @Test
    fun `B-SEC-145 a copy that is too large never writes its text to the log`() {
        val marker = "zq-clipboard-payload"
        for (limit in listOf(TightBinderClipboard.BINDER_CHARS, 0)) {
            TightBinderClipboard.limit = limit
            KitAndroidClipboard.write(app, marker.repeat(100_000), KitClipboardMode.Sensitive)
        }
        assertTrue(ShadowLog.getLogs().none { marker in it.msg.orEmpty() || marker in it.throwable?.message.orEmpty() })
    }

    private companion object {
        /** One character outside the BMP: two UTF-16 units. */
        const val FACE = "😀"

        const val MIN_USEFUL_CHARS = 100_000

        /** The most any copy may send: about 400 KB of a 1 MB Binder buffer. */
        const val CAP_CHARS = 200_000

        /** The start tried when the capped copy is refused. */
        const val SHORT_CHARS = 20_000
    }
}
