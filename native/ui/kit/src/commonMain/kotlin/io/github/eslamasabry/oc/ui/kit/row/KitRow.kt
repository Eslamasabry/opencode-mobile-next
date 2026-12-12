package io.github.eslamasabry.oc.ui.kit.row

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import io.github.eslamasabry.oc.ui.design.layout.CapRole
import io.github.eslamasabry.oc.ui.design.text.TextScalePolicy
import io.github.eslamasabry.oc.ui.design.tokens.KitShapeId
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.design.type.TextTone
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTextKind
import io.github.eslamasabry.oc.ui.kit.foundation.KitInlineAction
import io.github.eslamasabry.oc.ui.kit.foundation.KitEnabled
import io.github.eslamasabry.oc.ui.kit.action.KitIconButton
import io.github.eslamasabry.oc.ui.kit.icon.KitIcons
import io.github.eslamasabry.oc.ui.kit.modal.KitMenu
import io.github.eslamasabry.oc.ui.kit.foundation.KitLineAction
import io.github.eslamasabry.oc.ui.kit.modal.KitMenuItem
import io.github.eslamasabry.oc.ui.kit.foundation.KitTappableRole
import io.github.eslamasabry.oc.ui.kit.foundation.kitAssert
import io.github.eslamasabry.oc.ui.kit.foundation.kitMaxWidth
import io.github.eslamasabry.oc.ui.kit.foundation.kitMayTruncate
import io.github.eslamasabry.oc.ui.kit.foundation.kitTappable
import io.github.eslamasabry.oc.ui.kit.foundation.kitTextScale
import io.github.eslamasabry.oc.ui.kit.foundation.kitFontScale
import io.github.eslamasabry.oc.ui.kit.motion.kitGrowSource
import io.github.eslamasabry.oc.ui.kit.motion.kitGrowTitle
import io.github.eslamasabry.oc.ui.kit.icon.KitIconSize
import io.github.eslamasabry.oc.ui.kit.logo.KitProviderLogo
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTokens
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTypography

/** The supporting lines a row allows (Dart A11Y-8): 1 at normal size, 2 from 1.3×, 3 from 2.0×. */
public fun kitRowSupportingLines(textScale: Float, asked: Int = 1): Int =
    when {
        textScale >= 2.0f -> maxOf(asked, 3)
        TextScalePolicy.isLargeText(textScale) -> maxOf(asked, 2)
        else -> asked
    }

/**
 * A row title: two lines at every size, never "…" while a second line is free (audit 2: "Permissions and automati…"
 * beside its value). A caller may ask for more; the full value stays in semantics.
 */
public fun kitRowTitleLines(@Suppress("UNUSED_PARAMETER") textScale: Float, asked: Int = 1): Int = maxOf(asked, 2)

/**
 * A file name that wraps only after `_`, `-` or before the extension's dot, never mid-word (Dart `kitBreakableFileName`).
 * The break chances are zero-width spaces; semantics read the plain name.
 */
public fun kitBreakableFileName(name: String): String {
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: -1
    val out = StringBuilder()
    name.forEachIndexed { i, c ->
        if (i == dot) out.append('​')
        out.append(c)
        if (c == '_' || c == '-') out.append('​')
    }
    return out.toString()
}

/**
 * The one list row (Dart `KitRow`; plan 06 §16.2): what it is, one supporting line, and its value, chevron or one act.
 * 56 dp (one line) or 64 dp (two lines), growing with text; the title wraps from 1.3× and the supporting line takes 2
 * lines from 1.3× and 3 from 2.0×. A disabled row says why: [disabledReason] replaces the supporting line and is told
 * to TalkBack once; title and glyph go to `text3` (never through alpha). [selected] is the row shown in the detail
 * pane. [server] prefixes the supporting line ("laptop · …"). A long-press opens the row's menu (S1-KITA2's
 * `KitMenu`); every menu item must also be reachable another way.
 *
 * States: default, two-line, disabled, selected
 * (A destructive row goes in `KitRowGroup`'s destructive slot, last; its words name the act — no red, LOOK-5.)
 * Text: reading
 * Cap: List
 * Motion: pressed fill ≥ PRESS_HOLD (KitTappable); with [growKey] the opened page grows out of the row (Full only)
 * Hidden: long-press when [onLongClick] is set (the caller registers its tip and its visible twin)
 * Feed rows (Dart `KitFeedItem`): [state] puts its word in its colour at the start of the supporting line ("Needs
 * you · shopfront · Allow running the tests?") and, for needs-you and running, a mark in the lead column (an amber
 * dot, a mint ring), so a list of feed rows keeps one aligned lead column. [meta] is the row's time or count, in the
 * 12 sp meta size at the end of the title line, so times line up in one column.
 *
 * Unavailable (Dart `KitRow.unavailable`): [unavailableReason] dims the title and glyph and wraps the reason whole;
 * [enable] trails as the way forward, and a tap anywhere on the row runs it. [menu] opens on a long-press (Dart
 * `KitRow.menu`); every item must also be reachable another way. [leadingTone] inks a bare leading glyph in another
 * tone (Dart `KitRow.icon(color:)`; a destructive row's glyph in `text1`).
 *
 * Replaces: KitRow (lib/ui/kit/kit_row.dart), KitFeedItem (lib/ui/kit/kit_feed_item.dart)
 */
@Composable
public fun KitRow(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    leading: KitRowLeading? = null,
    trailing: KitRowTrailing = KitRowTrailing.None,
    server: String? = null,
    titleIsFileName: Boolean = false,
    supportingMaxLines: Int = 1,
    enabled: Boolean = true,
    disabledReason: String? = null,
    selected: Boolean = false,
    growKey: Any? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    state: KitRowState? = null,
    meta: String? = null,
    titleMaxLines: Int = 1,
    titleAccent: Boolean = false,
    unavailableReason: String? = null,
    enable: KitLineAction? = null,
    menu: List<KitMenuItem> = emptyList(),
    leadingTone: TextTone? = null,
    padding: PaddingValues? = null,
    /** Search's matched words, marked in the title and the supporting line in the accent ink ([KitHighlight]). */
    highlight: String? = null,
    onClick: (() -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val longClick = if (menu.isNotEmpty()) ({ menuOpen = true }) else onLongClick
    val unavailable = unavailableReason != null
    val body = @Composable {
    RowBody(
        title = title, modifier = modifier, supporting = if (unavailable) unavailableReason else supporting, leading = leading,
        trailingGiven = if (unavailable && enable != null) KitRowTrailing.Action(enable) else trailing,
        server = server, titleIsFileName = titleIsFileName, supportingMaxLines = supportingMaxLines,
        enabled = enabled, disabledReason = disabledReason, selected = selected, growKey = growKey,
        onClickLabel = onClickLabel, onLongClick = longClick, onLongClickLabel = onLongClickLabel,
        state = state, meta = meta, onClick = if (unavailable) enable?.onClick else onClick,
        titleMaxLines = titleMaxLines, titleAccent = titleAccent, padding = padding,
        unavailable = unavailable,
        leadingTone = leadingTone,
        highlight = highlight,
    )
    }
    if (menu.isEmpty()) body()
    else KitMenu(expanded = menuOpen, items = menu, onDismissRequest = { menuOpen = false }) { body() }
}

@Composable
public fun KitRow(
    title: String,
    supporting: AnnotatedString,
    modifier: Modifier = Modifier,
    leading: KitRowLeading? = null,
    trailing: KitRowTrailing = KitRowTrailing.None,
    supportingMaxLines: Int = 1,
    enabled: Boolean = true,
    disabledReason: String? = null,
    selected: Boolean = false,
    state: KitRowState? = null,
    onClick: (() -> Unit)? = null,
) {
    RowBody(
        title = title,
        modifier = modifier,
        supporting = supporting.text,
        leading = leading,
        trailingGiven = trailing,
        supportingMaxLines = supportingMaxLines,
        enabled = enabled,
        disabledReason = disabledReason,
        selected = selected,
        state = state,
        onClick = onClick,
        supportingSpan = supporting,
    )
}

@Composable
private fun RowBody(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    leading: KitRowLeading? = null,
    trailingGiven: KitRowTrailing = KitRowTrailing.None,
    server: String? = null,
    titleIsFileName: Boolean = false,
    supportingMaxLines: Int = 1,
    enabled: Boolean = true,
    disabledReason: String? = null,
    selected: Boolean = false,
    growKey: Any? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    state: KitRowState? = null,
    meta: String? = null,
    onClick: (() -> Unit)? = null,
    titleMaxLines: Int = 1,
    titleAccent: Boolean = false,
    supportingSpan: AnnotatedString? = null,
    unavailable: Boolean = false,
    leadingTone: TextTone? = null,
    padding: PaddingValues? = null,
    highlight: String? = null,
) {
    // C04: a chosen row says so with a check at its trailing edge when it has nothing else there.
    val trailing = if (selected && trailingGiven == KitRowTrailing.None) KitRowTrailing.Check else trailingGiven
    kitAssert(title.isNotBlank()) { "KitRow: a row needs a title" }
    kitAssert(enabled || !disabledReason.isNullOrBlank()) { "KitRow: a disabled row must say why (B-KIT-051)" }
    val colors = LocalKitColors.current
    val tokens = LocalKitTokens.current
    val scale = kitTextScale()
    // Rules read the chosen size ([kitFontScale]); glyphs keep the drawn one ([scale]).
    val chosen = kitFontScale()
    val large = TextScalePolicy.isLargeText(chosen)
    val supportLine =
        when {
            !enabled -> disabledReason
            server != null && supporting != null -> "$server · $supporting"
            server != null -> server
            else -> supporting
        }
    val value = trailing as? KitRowTrailing.Value
    val action = (trailing as? KitRowTrailing.Action)?.action?.let {
        if (enabled) it else it.copy(enabled = false, disabledReason = disabledReason, onClick = {})
    }
    val iconAction = (trailing as? KitRowTrailing.IconAction)?.action?.let {
        if (enabled) it else it.copy(enabled = false, disabledReason = disabledReason, onClick = {})
    }
    val actionBelow = action != null && large
    // A caret ends its ink on the row's end rail (KitChevron in a row, kit_row_parts.dart:181-198): the row pads its
    // end by space1 and the caret's slot leaves the rest of the rail minus the glyph's own ink inset.
    val chevronEnds = (trailing == KitRowTrailing.Chevron || (value != null && value.chevron)) && kitRowGutter() > 0.dp
    val tappable = onClick != null || onLongClick != null
    val base =
        modifier
            .kitMaxWidth(CapRole.List)
            .fillMaxWidth()
            .kitGrowSource(growKey)
            // The one chosen look (ChosenFaceRules): before the tap target, which clips to the row's box, because the
            // face reaches to its container's edge (a sheet's, a panel's), with the lead icon and the check inside it.
            .kitChosenFace(selected)
            .then(
                if (tappable) {
                    Modifier.kitTappable(
                        onClick = onClick ?: {},
                        enabled = enabled,
                        disabledReason = disabledReason,
                        role = KitTappableRole.Row,
                        onClickLabel = onClickLabel,
                        onLongClick = onLongClick,
                        onLongClickLabel = onLongClickLabel,
                        shape = KitShapeId.Square,
                    )
                } else {
                    Modifier
                },
            )
            .semantics(mergeDescendants = true) {
                if (selected) this.selected = true
                if (titleIsFileName) contentDescription = title
            }
            .heightIn(min = (if (supportLine != null || state != null) tokens.rowHeightTwo else tokens.rowHeightOne).dp)
            // A row's 48 dp glyph target (its ⋯ menu or a labelled glyph) ends near the edge, so its glyph lines up
            // with the chevrons of the rows around it and with the top bar's ⋯ (P-112: Files' row ⋯ sat 12 dp in).
            // Dart `KitRow.padding`: a row with its own padding lays out as given (no rails, no space2 around the words),
            // e.g. a sheet's body rows `EdgeInsets.symmetric(vertical: 8)` (kit_row.dart:491-513).
            .then(if (padding != null) Modifier.padding(padding) else Modifier.padding(
                start = kitRowGutter(),
                // A 48 dp target (⋯, a glyph act, a text act) reaches to space1 from the end; a chevron or a value ends its
                // ink on the row's end rail itself (Dart `trailingRailOf`), so the row keeps the gutter for them.
                end = if (rowTargetOnEdge(trailing) || action != null || chevronEnds) Space.S1.dp else kitRowGutter(),
            ))
            .testTag("kit-row")
    val density = LocalDensity.current
    val titleCenterPx = with(density) {
        (LocalKitTypography.current.style(TypeRole.RowTitle).lineHeight.toPx() / 2f).roundToInt()
    }
    val ownTopPx = with(density) { if (padding == null) Space.S2.dp.roundToPx() else 0 }
    // Only a bare glyph lines up with the title's first line; every other row centres its parts (NIGHT-03).
    val glyphLead = leading is KitRowLeading.Glyph && !leading.tile
    // A Row lays the children it aligns by a line from its top, so under `heightIn(min)` every spare dp fell below
    // them. The Row takes its natural height and that group is centred in the minimum height; the tap target and the
    // semantics sit on the modifiers before this one and keep the full height (NIGHT-03).
    Row(base.wrapContentHeight(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
        // Dart `padded`: the leading mark and the words keep space 2 above and below only on a row without its own
        // padding; a row with its own padding lays out as given (kit_row.dart:491-498).
        val own = padding == null
        val lead = if (own) Modifier.padding(vertical = Space.S2.dp) else Modifier
        when {
            glyphLead && leading is KitRowLeading.Glyph -> {
                // No `lead` padding here: the glyph sits on the title's first line, which the words' own space 2
                // already holds; the padding made its box overhang that line by 3 dp and the row grow (NIGHT-03).
                Box(
                    Modifier.alignBy { it.measuredHeight / 2 }
                        .size((tokens.iconTile * minOf(scale, TextScalePolicy.ICON_CAP)).dp)
                        .clearAndSetSemantics {},
                    contentAlignment = Alignment.Center,
                ) {
                    // The platform's list icon (KitRowIconBare.size, kit_row.dart:1085) drawn from the glyph font as
                    // Flutter's Icon is, growing with the text up to the icon cap.
                    io.github.eslamasabry.oc.ui.kit.icon.KitIcon(
                        leading.icon,
                        size = io.github.eslamasabry.oc.ui.kit.icon.KitIconSize.Large,
                        tone = if (!enabled || unavailable) TextTone.Tertiary else if (leading.current) TextTone.Accent else leadingTone ?: TextTone.Secondary,
                        growsWithText = true,
                    )
                }
            }
            leading is KitRowLeading.Logo && leading.bare -> {
                // A bare mark (Search's rows): the agent's or provider's mark at the list icon size, no tile behind it.
                val grow = minOf(scale, TextScalePolicy.ICON_CAP)
                val icon = (KitIconSize.Large.dp * grow).dp
                Box(lead.size((tokens.iconTile * grow).dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    val mark = if (leading.agent) maxOf(icon, 28.dp) else icon // owner 2026-11-09: an agent's logo reads clearly
                    KitProviderLogo(leading.id, leading.name, leading.agent, Modifier.size(mark), markSize = mark)
                }
            }
            leading != null -> Box(lead) { RowLeadingTile(leading, dim = !enabled || unavailable, selected = selected) }
            state != null && state.lead -> Box(lead) { RowStateMark(state.tone) }
        }
        if (leading != null || (state != null && state.lead)) Spacer(Modifier.width(Space.S3.dp))
        val middle: @Composable (Modifier, Boolean) -> Unit = { middleModifier, valueBelow ->
            // The text never runs into what trails it: space2 before the trailing part (kit_row.dart:640).
            Row(middleModifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.S2.dp)) {
                Column(
                    Modifier.weight(1f).then(if (own) Modifier.padding(vertical = Space.S2.dp) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(2.dp), // F: lib/ui/kit/kit_tokens.dart:398
                ) {
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Space.S3.dp)) {
                        KitText(
                            if (titleIsFileName) kitBreakableFileName(title) else title,
                            Modifier.weight(1f)
                                .layout { measurable, constraints ->
                                    val placeable = measurable.measure(constraints)
                                    val line = minOf(titleCenterPx, placeable.height / 2)
                                    layout(placeable.width, placeable.height, mapOf(RowTitleCenter to line)) {
                                        placeable.place(0, 0)
                                    }
                                }
                                .kitGrowTitle(growKey)
                                .testTag("kit-row-title"),
                            role = TypeRole.RowTitle,
                            tone = if (!enabled || unavailable) TextTone.Tertiary else if (titleAccent) TextTone.Accent else TextTone.Primary,
                            maxLines =
                                if (titleIsFileName && large) Int.MAX_VALUE
                                else kitRowTitleLines(chosen, titleMaxLines),
                            highlight = highlight,
                            // Flutter lays a row title out in the ambient direction, so an Arabic title in an English
                            // list starts on the reading edge (kit_sheet_default: "العربية"); never at the row's end.
                            textAlign = if (LocalLayoutDirection.current == LayoutDirection.Ltr) TextAlign.Left else TextAlign.Right,
                        )
                        meta?.let {
                            KitText(
                                it,
                                Modifier.padding(top = 2.dp).testTag("kit-row-meta"),
                                role = TypeRole.Caption,
                                tone = TextTone.Tertiary,
                                kind = KitTextKind.Frame,
                                maxLines = 1,
                            )
                        }
                    }
                    val stateWord = state?.takeIf { enabled }
                    val word = stateWord?.word
                    if (enabled && supportingSpan != null) {
                        BasicText(
                            supportingSpan,
                            Modifier.kitMaxWidth(CapRole.Reading).testTag("kit-row-supporting")
                                .kitMayTruncate("row-supporting"),
                            style = LocalKitTypography.current.style(TypeRole.Secondary).copy(
                                color = colors.text2,
                                textDirection = TextDirection.Content,
                                fontFeatureSettings = "tnum",
                            ),
                            maxLines = kitRowSupportingLines(chosen, supportingMaxLines),
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (stateWord != null && word != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            KitText(
                                word,
                                Modifier.testTag("kit-row-state"),
                                role = TypeRole.Secondary,
                                tone =
                                    when (stateWord.tone) {
                                        KitRowStateTone.NeedsYou -> TextTone.Attention
                                        KitRowStateTone.Running -> TextTone.Accent
                                        else -> TextTone.Secondary
                                    },
                                maxLines = 1,
                            )
                            supportLine?.let {
                                KitText(
                                    " · $it",
                                    Modifier.weight(1f, fill = false).testTag("kit-row-supporting")
                                        .kitMayTruncate("row-supporting"),
                                    role = TypeRole.Secondary,
                                    tone = TextTone.Secondary,
                                    maxLines = 1,
                                    highlight = highlight,
                                    tabular = true,
                                )
                            }
                        }
                    } else {
                        supportLine?.let {
                            KitText(
                                it,
                                Modifier.testTag("kit-row-supporting").kitMayTruncate("row-supporting"),
                                role = TypeRole.Secondary,
                                tone = TextTone.Secondary,
                                maxLines =
                                    if (!enabled || unavailable) Int.MAX_VALUE
                                    else kitRowSupportingLines(chosen, supportingMaxLines),
                                highlight = highlight.takeIf { enabled && !unavailable },
                                tabular = true,
                            )
                        }
                    }
                    if (valueBelow && value != null) RowValue(value.copy(chevron = false))
                    if (actionBelow) KitInlineAction(action)
                }
                when {
                    iconAction != null -> KitIconButton(
                        icon = requireNotNull(iconAction.icon),
                        label = iconAction.semanticsLabel ?: iconAction.label,
                        onClick = iconAction.onClick,
                        modifier = Modifier.testTag(iconAction.testTag ?: "kit-row-icon-action"),
                        enabled = KitEnabled.of(iconAction.enabled, iconAction.disabledReason),
                    )
                    trailing is KitRowTrailing.Menu -> RowMenu(trailing, enabled, disabledReason)
                    value != null && !valueBelow ->
                        if (chevronEnds) Box(Modifier.padding(end = chevronEndPad(tokens.smallIcon * minOf(scale, TextScalePolicy.FRAME_CAP)))) { RowValue(value) }
                        else RowValue(value)
                    value != null && valueBelow && value.chevron ->
                        if (chevronEnds) {
                            val pad = chevronEndPad(tokens.smallIcon * minOf(scale, TextScalePolicy.FRAME_CAP))
                            Box(Modifier.padding(end = pad)) { RowChevron() }
                        } else RowChevron()
                    // One tertiary button, trailing (Dart `KitButton.fromAction(enable, role: tertiary, expand: false)`); it
                    // keeps its own side padding beside the words.
                    // Its words end on the row's end rail like a chevron's ink does (audit 2: "Update and import" ended 12 dp in,
                    // a gutter's 4 dp short): the row keeps space1 at its end, the box the rest of the gutter.
                    action != null && !actionBelow -> Box(Modifier.padding(start = Space.S2.dp, end = maxOf(Space.S2.dp, kitRowGutter() - Space.S1.dp))) {
                        io.github.eslamasabry.oc.ui.kit.KitButton(
                            io.github.eslamasabry.oc.ui.kit.KitAction(
                                action.label, action.onClick,
                                enabled = io.github.eslamasabry.oc.ui.kit.foundation.KitEnabled.of(action.enabled, action.disabledReason),
                                icon = action.icon, semanticsLabel = action.semanticsLabel,
                            ),
                            Modifier.testTag(action.testTag ?: "kit-row-action"),
                            io.github.eslamasabry.oc.ui.kit.KitButtonRole.Tertiary,
                        )
                    }
                    trailing is KitRowTrailing.Locked -> RowLockedValue(trailing)
                    trailing is KitRowTrailing.Copy && enabled ->
                        io.github.eslamasabry.oc.ui.kit.action.KitIconButtonCopy(
                            text = { trailing.text },
                            label = trailing.label,
                        )
                    trailing is KitRowTrailing.Chip ->
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.S2.dp), verticalAlignment = Alignment.CenterVertically) {
                            io.github.eslamasabry.oc.ui.kit.chip.KitChip(trailing.label, icon = trailing.icon)
                            if (trailing.checked)
                                io.github.eslamasabry.oc.ui.kit.icon.KitIcon(
                                    io.github.eslamasabry.oc.ui.kit.icon.KitIcons.check,
                                    Modifier.testTag("kit-row-check"),
                                    size = io.github.eslamasabry.oc.ui.kit.icon.KitIconSize.Small,
                                )
                        }
                    trailing == KitRowTrailing.Chevron ->
                        if (chevronEnds) Box(Modifier.padding(end = chevronEndPad(tokens.smallIcon * minOf(scale, TextScalePolicy.FRAME_CAP)))) { RowChevron() }
                        else RowChevron()
                    // Glass marks the chosen row in the accent: its frost, its rim and its check (C04).
                    trailing == KitRowTrailing.Check -> KitSelectedCheck(Modifier.testTag("kit-row-check"))
                    else -> Unit
                }
            }
        }
        // Trade-off: toggling `value == null` or crossing `large` moves `middle` between these two call sites, so
        // remembered state inside the row restarts once rather than paying a per-row `movableContentOf` allocation.
        if (value == null || large) {
            val toGlyph = if (glyphLead) Modifier.alignBy(RowTitleCenter) else Modifier
            middle(Modifier.weight(1f).then(toGlyph), value != null)
        } else {
            BoxWithConstraints(
                Modifier.weight(1f).then(
                    if (!glyphLead) Modifier
                    else Modifier.alignBy {
                        if (supportLine != null || state != null) ownTopPx + titleCenterPx else it.measuredHeight / 2
                    },
                ),
            ) {
                val measurer = rememberTextMeasurer()
                val typography = LocalKitTypography.current
                val density = LocalDensity.current
                // Budget the actual title, value, gap and chevron after the leading tile has been measured.
                val titleWidth = measurer.measure(
                    title, style = typography.style(TypeRole.RowTitle).copy(textDirection = TextDirection.Content),
                    softWrap = false, maxLines = 1,
                ).size.width
                val valueRole = if (value.prominent) TypeRole.Body else TypeRole.Secondary
                val valueWidth = measurer.measure(
                    value.text,
                    style = typography.style(valueRole).copy(textDirection = TextDirection.Content),
                    softWrap = false, maxLines = 1,
                ).size.width
                val chevron = if (value.chevron) {
                    (Space.S1 + tokens.smallIcon * minOf(scale, TextScalePolicy.FRAME_CAP)).dp
                } else 0.dp
                val gapsAndChevron = with(density) { (Space.S3.dp + chevron).roundToPx() }
                val valueBelow = titleWidth.toLong() + valueWidth + gapsAndChevron > constraints.maxWidth
                middle(Modifier, valueBelow)
            }
        }
    }
}

/** [KitRowTrailing.Menu]: the ⋯ button and its menu, owned by the row so the highlight covers both. */
@Composable
private fun RowMenu(menu: KitRowTrailing.Menu, enabled: Boolean, disabledReason: String?) {
    var open by remember { mutableStateOf(false) }
    KitMenu(expanded = open, items = menu.items, onDismissRequest = { open = false }, title = menu.title) {
        KitIconButton(
            KitIcons.more,
            menu.label,
            { open = true },
            Modifier.testTag("kit-row-menu"),
            enabled = KitEnabled.of(enabled, disabledReason),
        )
    }
}

/**
 * The room after a caret's box so its ink ends on the row's end rail (Dart `KitOptical.endPad` with the row's
 * `trailingRail` = space4 - space1): the caret-right glyph's ink ends .28125 of its size short of its box.
 */
internal fun chevronEndPad(size: Float): androidx.compose.ui.unit.Dp =
    maxOf(0f, (Space.S4 - Space.S1) - CARET_INK_END * size).dp // F: lib/ui/kit/kit_optical.dart:53 lib/ui/kit/kit_row.dart:664

/** A chosen row's wash: a breath of the accent, never a slab (audit 2026-11-09, C04). */
internal const val CHOSEN_ROW_TINT: Float = 0.06f

private const val CARET_INK_END = .28125f // F: lib/ui/kit/kit_optical.dart:26

/** Aligns a bare leading glyph to the title's first-line centre on multi-line rows (ALIGN-RULES icon-label). */
private val RowTitleCenter: HorizontalAlignmentLine = HorizontalAlignmentLine(::minOf)

/** True when [trailing] is a 48 dp glyph target that ends near the row's edge, on the top bar's ⋯ line (P-112). */
internal fun rowTargetOnEdge(trailing: KitRowTrailing?): Boolean =
    trailing is KitRowTrailing.Menu || trailing is KitRowTrailing.IconAction
