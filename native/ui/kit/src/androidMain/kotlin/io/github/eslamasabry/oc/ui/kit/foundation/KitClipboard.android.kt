package io.github.eslamasabry.oc.ui.kit.foundation

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import android.os.TransactionTooLargeException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.AndroidClipboard
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString

/**
 * All Android text writes, including sign-in and terminal OSC 52, end here. No payload is logged; texts up to
 * [FIRST_CUT_CHARS] UTF-16 units are copied unchanged, longer texts are always cut to their start before reaching
 * Binder, and a refused copy falls back to a shorter start (see [setWithinBinder]).
 */
public object KitAndroidClipboard {
    public fun write(context: Context, text: String, mode: KitClipboardMode, label: CharSequence? = "") {
        val clip = ClipData.newPlainText(label, text)
        protect(clip, mode)
        val manager = requireNotNull(context.getSystemService(ClipboardManager::class.java))
        setWithinBinder(clip) { manager.setPrimaryClip(it) }
    }

    internal fun protect(clip: ClipData, mode: KitClipboardMode) {
        // The key is inlined on older Android versions; the extras are harmless there (minSdk 26).
        clip.description.extras = (clip.description.extras ?: PersistableBundle()).apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, mode == KitClipboardMode.Sensitive)
        }
    }
}

/**
 * Cap applied before a copy reaches the process's 1 MB Binder buffer: 200 000 UTF-16 units is about 400 KB, and
 * [LAST_CUT_CHARS] is the shorter start tried if even the capped copy is refused because the buffer is busy.
 */
private const val FIRST_CUT_CHARS = 200_000
private const val LAST_CUT_CHARS = 20_000

/**
 * Sets [clip] through [set]. Texts over [FIRST_CUT_CHARS] units are always cut to their start before reaching Binder,
 * under the same description (label, Sensitive flag); if the capped clip is still too large for one Binder
 * transaction, [LAST_CUT_CHARS] is tried once, and if that is also refused nothing is copied and the app runs on. Any
 * other failure is thrown as before. No text is logged.
 */
private inline fun setWithinBinder(clip: ClipData, set: (ClipData) -> Unit) {
    val capped = startOf(clip, FIRST_CUT_CHARS) ?: clip
    if (trySet(capped, set)) return
    val shorter = startOf(clip, LAST_CUT_CHARS) ?: return
    trySet(shorter, set)
}

/** False when the transaction was too large; Android wraps that refusal in a RuntimeException, older paths do not. */
private inline fun trySet(clip: ClipData, set: (ClipData) -> Unit): Boolean =
    try {
        set(clip)
        true
    } catch (expected: TransactionTooLargeException) {
        false
    } catch (expected: RuntimeException) {
        if (!expected.isTooLarge()) throw expected
        false
    }

private fun Throwable.isTooLarge(): Boolean =
    generateSequence(this) { it.cause }.take(MAX_CAUSE_DEPTH).any { it is TransactionTooLargeException }

private const val MAX_CAUSE_DEPTH = 8

/** The clip's first text cut to at most [chars] units, never inside a surrogate pair; null if nothing to cut. */
private fun startOf(clip: ClipData, chars: Int): ClipData? {
    val text = clip.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
    if (text == null || text.length <= chars) return null
    val end = if (text[chars - 1].isHighSurrogate()) chars - 1 else chars
    return ClipData(clip.description, ClipData.Item(text.subSequence(0, end)))
}

// Nested policies always delegate to the original platform clipboard, not a parent's policy wrapper.
// Otherwise a Public parent would overwrite a secret field's Sensitive metadata (or vice versa).
@Suppress("DEPRECATION")
private class KitClipboardSource(val clipboard: Clipboard, val legacy: androidx.compose.ui.platform.ClipboardManager)
private val LocalKitClipboardSource = staticCompositionLocalOf<KitClipboardSource?> { null }

/** Compose's native selection/cut menus also write the clipboard; protect those implicit text writes. */
@Composable
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
internal fun KitAndroidClipboardBoundary(context: Context, mode: KitClipboardMode, content: @Composable () -> Unit) {
    val current = LocalClipboard.current
    val legacy = LocalClipboardManager.current
    val source = LocalKitClipboardSource.current ?: remember(current, legacy) { KitClipboardSource(current, legacy) }
    val original = source.clipboard
    val clipboard = remember(original, mode) { policyClipboard(original, mode) }
    val manager = remember(source, context, mode) {
        object : androidx.compose.ui.platform.ClipboardManager by source.legacy {
            override fun setText(annotatedString: AnnotatedString) {
                KitAndroidClipboard.write(context, annotatedString.text, mode)
            }
        }
    }
    CompositionLocalProvider(LocalKitClipboardSource provides source, LocalClipboard provides clipboard, LocalClipboardManager provides manager, content = content)
}

/**
 * The policy wrapper must stay an [AndroidClipboard]: Compose's text fields read the platform manager through
 * `getNativeClipboardManager`, which throws for any other [Clipboard]: a plain wrapper crashed every text field's
 * selection toolbar.
 */
private fun policyClipboard(original: Clipboard, mode: KitClipboardMode): Clipboard {
    val platform = original as? AndroidClipboard ?: return object : Clipboard by original {
        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            setProtected(clipEntry, mode) { original.setClipEntry(it) }
        }
    }
    return object : AndroidClipboard {
        override val clipboardManager: ClipboardManager get() = platform.clipboardManager

        override suspend fun getClipEntry(): ClipEntry? = platform.getClipEntry()

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            setProtected(clipEntry, mode) { platform.setClipEntry(it) }
        }
    }
}

/** Marks a native selection/cut clip with [mode] and keeps it within the Binder limit; a clear passes through. */
private inline fun setProtected(clipEntry: ClipEntry?, mode: KitClipboardMode, set: (ClipEntry?) -> Unit) {
    val clip = clipEntry?.clipData ?: return set(clipEntry)
    KitAndroidClipboard.protect(clip, mode)
    setWithinBinder(clip) { set(if (it === clip) clipEntry else ClipEntry(it)) }
}
