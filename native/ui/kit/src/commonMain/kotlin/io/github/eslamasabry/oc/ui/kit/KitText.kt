package io.github.eslamasabry.oc.ui.kit

import androidx.compose.ui.text.AnnotatedString
import io.github.eslamasabry.oc.ui.kit.text.kitHighlighted
import io.github.eslamasabry.oc.ui.kit.text.kitWholeWords
import io.github.eslamasabry.oc.ui.kit.effects.kitWordsPlate
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import io.github.eslamasabry.oc.ui.design.layout.CapAlign
import io.github.eslamasabry.oc.ui.design.layout.CapRole
import io.github.eslamasabry.oc.ui.kit.foundation.kitMaxWidth
import io.github.eslamasabry.oc.ui.kit.foundation.kitMayTruncate
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import io.github.eslamasabry.oc.ui.design.type.TextTone
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.design.text.TextScalePolicy
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitAppDensity
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTypography
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitWindow

/** Frame text is capped at 1.3×; reading text follows the person's size up to 2.5× (plan 06 §9). */
public enum class KitTextKind { Frame, Reading }

/**
 * Text in one of the ten roles and seven tones (Dart `KitText`; plan 06 §7.1). Reading text picks its direction per
 * paragraph (an English reply in an Arabic interface reads left to right, K17); frame text follows the app locale.
 *
 * Text: frame or reading, by [kind].
 */
@Composable
public fun KitText(
    text: String,
    modifier: Modifier = Modifier,
    role: TypeRole = TypeRole.Body,
    tone: TextTone = defaultTone(role),
    kind: KitTextKind = KitTextKind.Reading,
    maxLines: Int = Int.MAX_VALUE,
    textAlign: TextAlign? = null,
    pageTitle: Boolean = false,
    sectionLabel: Boolean = false,
    tabular: Boolean = false,
    /** Search's matched words: each word of it is drawn in the accent ink ([kitHighlighted]); null = plain. */
    highlight: String? = null,
    /**
     * A name that must never break inside a word (an agent's name in a narrow tile): when one of its words is wider
     * than the room at this size, the words shrink just enough to keep it whole ([kitWholeWords]).
     */
    wholeWords: Boolean = false,
    /**
     * Frame text whose words a person or a server wrote (a conversation's title in the bar): the line takes the
     * words' own direction, so an English title in an Arabic bar reads left to right and its "…" closes the words
     * (E-4). The frame size is kept.
     */
    ownDirection: Boolean = false,
    minLines: Int = 1,
) {
    // pageTitle / sectionLabel are role hints; the head typography resolves the role alone.
    val base = LocalKitTypography.current.style(role)
    // A value that ends its row, or words centred on a page, keep their edge when the box is wider than the reading measure.
    val align = when (textAlign) {
        TextAlign.End -> CapAlign.End
        TextAlign.Center -> CapAlign.Center
        else -> CapAlign.Start
    }
    // Titles may end in "…" when cut to a few lines; other roles never do (native/docs/kit/LAYOUT-RULES.md §6).
    val titleCut = if (role in TITLE_ROLES) Modifier.kitMayTruncate("title") else Modifier
    // Glass's liquid panes: the words lie on their plate (draws nothing anywhere else).
    val modifier = modifier.kitMaxWidth(CapRole.Reading, align).then(titleCut).kitWordsPlate()
    // A title cut to a few lines must end in "…": the layout marks a cut only inside a line, never at a hard line
    // break, so a cut title's line breaks read as spaces.
    val text = if (maxLines != Int.MAX_VALUE && role in TITLE_ROLES) kitTitleLine(text) else text
    val style =
        base.copy(
            color = kitToneOnGlass(tone),
            textDirection = textDirectionOf(kind, ownDirection),
            textAlign = textAlign ?: TextAlign.Start,
            fontFeatureSettings = if (tabular) "tnum" else base.fontFeatureSettings, // F: lib/ui/kit/kit_text.dart:635-636
        )
    val marked = if (highlight.isNullOrBlank()) AnnotatedString(text) else kitHighlighted(text, highlight)
    if (kind == KitTextKind.Reading) {
        BasicText(
            marked,
            modifier,
            style = style,
            maxLines = maxLines,
            minLines = minLines,
            overflow = TextOverflow.Ellipsis,
            autoSize = wholeWordsSize(wholeWords, style.fontSize),
        )
        return
    }
    // Frame text, the Flutter way: min(platform size at the current scale, 1.3 × spec), per role size. Compose text
    // reads only a density's font scale, so the words are laid out at that exact size under font scale 1 (1 sp = 1 dp),
    // with line height and tracking scaled in proportion. Measured in P7; see KitTextScale.kt.
    val app = LocalKitAppDensity.current ?: LocalDensity.current
    val specSp = style.fontSize.value
    val target = TextScalePolicy.frameDp(specSp, with(app) { specSp.sp.toDp().value })
    val k = target / specSp
    val sized =
        style.copy(
            fontSize = target.sp,
            lineHeight = (style.lineHeight.value * k).sp,
            letterSpacing = (style.letterSpacing.value * k).sp,
        )
    CompositionLocalProvider(LocalDensity provides Density(app.density, 1f)) {
        BasicText(
            marked,
            modifier,
            style = sized,
            maxLines = maxLines,
            minLines = minLines,
            overflow = TextOverflow.Ellipsis,
            autoSize = wholeWordsSize(wholeWords, sized.fontSize),
        )
    }
}

/**
 * Reading text, and frame text a person or a server wrote, take the words' own direction; other frame text takes
 * the page's.
 */
private fun textDirectionOf(kind: KitTextKind, ownDirection: Boolean) =
    if (kind == KitTextKind.Reading || ownDirection) TextDirection.Content else TextDirection.Unspecified

/** [KitText]'s `wholeWords`: the shrink-to-whole-words size rule when asked for, else none. */
private fun wholeWordsSize(on: Boolean, size: androidx.compose.ui.unit.TextUnit) = if (on) kitWholeWords(size) else null

private val TITLE_ROLES = setOf(TypeRole.LargeTitle, TypeRole.Title, TypeRole.Headline, TypeRole.RowTitle)

private val LINE_BREAKS = Regex("\\s*[\\r\\n\\u2028\\u2029]+\\s*")

/** [text] as one paragraph: each run of line breaks (and the spaces around it) becomes one space. */
public fun kitTitleLine(text: String): String =
    if (text.none { it == '\n' || it == '\r' || it == '\u2028' || it == '\u2029' }) text
    else text.replace(LINE_BREAKS, " ").trim()

/** The tone a role takes when none is given: secondary for [TypeRole.Secondary], [TypeRole.Label] and [TypeRole.Caption] (Dart `KitText.defaultTone`). */
public fun defaultTone(role: TypeRole): TextTone =
    when (role) {
        TypeRole.Secondary, TypeRole.Label, TypeRole.Caption -> TextTone.Secondary
        else -> TextTone.Primary
    }

/** What [KitMonoText] does when the value does not fit (Dart `KitMonoCut`): wrap, one line with an end ellipsis, or a middle one. */
public enum class KitMonoCut { Wrap, End, Middle }

/**
 * A technical value the app did not write: a path, command, host, id, branch, URL or version (Dart `KitText.mono`). It
 * uses the mono role and is laid out left to right whatever the reading direction, aligned to the start of the ambient
 * direction. [KitMonoCut.Middle] keeps a path's root and its file name.
 *
 * Text: reading. Cap: reading (720).
 */
@Composable
public fun KitMonoText(
    text: String,
    modifier: Modifier = Modifier,
    tone: TextTone = TextTone.Primary,
    cut: KitMonoCut = KitMonoCut.Wrap,
    maxLines: Int = Int.MAX_VALUE,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val style =
        LocalKitTypography.current.style(TypeRole.Mono).copy(
            color = kitToneOnGlass(tone),
            textDirection = TextDirection.Ltr,
            textAlign = if (rtl) TextAlign.Right else TextAlign.Left,
        )
    // A value cut on purpose may end in "…" (native/docs/kit/LAYOUT-RULES.md §6).
    val cutMark = if (cut != KitMonoCut.Wrap) Modifier.kitMayTruncate("mono-cut") else Modifier
    val box = modifier.kitMaxWidth(CapRole.Reading, CapAlign.Start)
    when (cut) {
        KitMonoCut.Wrap -> BasicText(
            text,
            box,
            style = style,
            maxLines = maxLines,
            overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
        )
        KitMonoCut.End -> BasicText(
            text,
            box.then(cutMark),
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        KitMonoCut.Middle -> {
            val measurer = rememberTextMeasurer()
            BoxWithConstraints(box) {
                val display =
                    if (constraints.hasBoundedWidth) {
                        kitMonoTruncate(
                            text,
                            { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width.toFloat() },
                            constraints.maxWidth.toFloat(),
                            keepTail = true,
                        )
                    } else text
                BasicText(
                    display,
                    cutMark,
                    style = style,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private const val MONO_ELLIPSIS = "…"

/** `_kitMonoTruncate` of kit_text.dart: the longest [text] that fits [maxWidth], cut at the end or in the middle. */
internal fun kitMonoTruncate(text: String, widthOf: (String) -> Float, maxWidth: Float, keepTail: Boolean): String {
    if (widthOf(text) <= maxWidth) return text
    if (!keepTail) {
        var low = 0
        var high = text.length
        var best = MONO_ELLIPSIS
        while (low <= high) {
            val mid = (low + high) / 2 // F: lib/ui/kit/kit_text.dart:1016
            val candidate = text.substring(0, mid) + MONO_ELLIPSIS
            if (widthOf(candidate) <= maxWidth) {
                best = candidate
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return best
    }
    // The last segment with its separator ('/main.dart'), or nothing when the value has no separator.
    val lastSeparator = text.lastIndexOfAny(charArrayOf('/', '\\'))
    val fileName = if (lastSeparator > 0) text.length - lastSeparator else 0
    fun candidateOf(kept: Int): String {
        val even = kept - kept / 2 // F: lib/ui/kit/kit_text.dart:1033
        val tail = if (kept <= 1) 0 else (if (fileName < kept) fileName else kept - 1).coerceIn(even, kept - 1)
        val head = kept - tail
        return text.substring(0, head) + MONO_ELLIPSIS + text.substring(text.length - tail)
    }
    var low = 1
    var high = text.length - 1
    var best = MONO_ELLIPSIS
    while (low <= high) {
        val mid = (low + high) / 2 // F: lib/ui/kit/kit_text.dart:1046
        val candidate = candidateOf(mid)
        if (widthOf(candidate) <= maxWidth) {
            best = candidate
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return best
}

/** Lays [content] out left to right whatever the reading direction (Dart `KitLtr`): a path or a command never reorders. */
@Composable
public fun KitLtr(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)
}

/** How a [KitSelectable] region turns on: always, or only while a fine pointer is in use (Dart `KitSelectMode`). */
public enum class KitSelectMode { Always, FinePointer }

/** Makes the text under it selectable and copyable (Dart `KitSelectable`); long-press on touch, drag with a mouse. */
@Composable
public fun KitSelectable(modifier: Modifier = Modifier, mode: KitSelectMode = KitSelectMode.Always, content: @Composable () -> Unit) {
    val active = mode == KitSelectMode.Always || LocalKitWindow.current.finePointer
    // Match SelectionContainer's box-like layout wrapper even when off so modifier or pointer changes never reflow children.
    if (active) {
        SelectionContainer(modifier) { content() }
    } else {
        Box(modifier, propagateMinConstraints = true) { content() }
    }
}

/** Text under it is left out of selection (Dart `KitSelectable.excluded`). */
@Composable
public fun KitSelectableExcluded(content: @Composable () -> Unit) {
    DisableSelection(content)
}

/** Slice-0 roles the first feature screens use. Kept so P1's screens compile; new code passes a [TypeRole]. */
public enum class KitTextRole { Title, Body, Supporting }

@Composable
public fun KitText(text: String, role: KitTextRole, modifier: Modifier = Modifier) {
    when (role) {
        KitTextRole.Title -> KitText(text, modifier, TypeRole.Title, kind = KitTextKind.Frame)
        KitTextRole.Body -> KitText(text, modifier, TypeRole.Body)
        KitTextRole.Supporting -> KitText(text, modifier, TypeRole.Secondary, TextTone.Secondary)
    }
}

/**
 * [tone]'s ink here: on a liquid pane ([io.github.eslamasabry.oc.ui.kit.effects.LocalKitOnLiquidGlass]) the second line
 * is brighter than on the page (owner 2026-11-11: the bar's second line did not read over an orange photo); on a Glass
 * page painted with light ([io.github.eslamasabry.oc.ui.kit.live.LocalKitPageInkLift], glass-in-the-kit 1b') the second
 * and third lines are lifted toward the first. The two lifts never stack: the larger one applies.
 */
@Composable
internal fun kitToneOnGlass(tone: TextTone): androidx.compose.ui.graphics.Color {
    val colors = LocalKitColors.current
    val ink = colors.tone(tone)
    val lift = kitToneLift(tone, io.github.eslamasabry.oc.ui.kit.live.LocalKitPageInkLift.current, io.github.eslamasabry.oc.ui.kit.effects.LocalKitOnLiquidGlass.current)
    return if (lift <= 0f) ink else androidx.compose.ui.graphics.lerp(ink, colors.text1, lift)
}

/** How far [tone] moves toward the primary ink: the page's [pageLift] or a liquid pane's second-line lift, the larger. */
internal fun kitToneLift(tone: TextTone, pageLift: Float, onLiquid: Boolean): Float =
    when (tone) {
        TextTone.Secondary -> maxOf(pageLift, if (onLiquid) io.github.eslamasabry.oc.ui.design.effects.LiquidJoin.SECOND_INK_ON_GLASS else 0f)
        TextTone.Tertiary -> pageLift
        else -> 0f
    }
