package io.github.eslamasabry.oc.ui.kit.frame

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.testTag
import io.github.eslamasabry.oc.ui.kit.foundation.kitFontScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.layout.WindowClass
import io.github.eslamasabry.oc.ui.design.tokens.KitShapeId
import io.github.eslamasabry.oc.ui.design.generated.FlutterKitTokens
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.design.type.TextTone
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.kit.motion.kitGrowPageTitle
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTextKind
import io.github.eslamasabry.oc.ui.kit.kitTitleLine
import io.github.eslamasabry.oc.ui.kit.action.KitIconButton
import io.github.eslamasabry.oc.ui.kit.foundation.KitEnabled
import io.github.eslamasabry.oc.ui.kit.foundation.KitInlineAction
import io.github.eslamasabry.oc.ui.kit.foundation.KitLineAction
import io.github.eslamasabry.oc.ui.kit.foundation.KitTappable
import io.github.eslamasabry.oc.ui.kit.foundation.kitContentEdge
import io.github.eslamasabry.oc.ui.kit.foundation.kitAssert
import io.github.eslamasabry.oc.ui.kit.foundation.LocalKitPaneColumn
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTokens
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTypography
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitWindow
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import io.github.eslamasabry.oc.ui.design.text.TextScalePolicy
import io.github.eslamasabry.oc.ui.kit.foundation.kitTappable
import io.github.eslamasabry.oc.ui.kit.foundation.shape
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.clearAndSetSemantics
import io.github.eslamasabry.oc.ui.design.style.SurfaceRole
import io.github.eslamasabry.oc.ui.design.tokens.SurfaceLevel
import io.github.eslamasabry.oc.ui.kit.foundation.KitSurfaceInput
import io.github.eslamasabry.oc.ui.kit.foundation.kitSurfaceLook
import io.github.eslamasabry.oc.ui.kit.icon.KitIcon
import io.github.eslamasabry.oc.ui.kit.icon.KitBrandMark
import io.github.eslamasabry.oc.ui.kit.icon.KitIconSize
import io.github.eslamasabry.oc.ui.kit.icon.KitIcons
import io.github.eslamasabry.oc.ui.kit.modal.KitMenu
import io.github.eslamasabry.oc.ui.kit.modal.KitMenuItem
import io.github.eslamasabry.oc.ui.kit.state.KitNeedsYouBadge
import io.github.eslamasabry.oc.ui.kit.state.kitNeedsYouSpan
import io.github.eslamasabry.oc.ui.kit.text.KitBidi
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitAppDensity
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.kitTopBarMore
import io.github.eslamasabry.oc.ui.words.res.kitTopBarSearch
import io.github.eslamasabry.oc.ui.words.res.kitTopBarSwitchProject
import io.github.eslamasabry.oc.ui.words.res.kitTopBarSwitchServer
import io.github.eslamasabry.oc.ui.words.res.librarySettingsTitle
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.unit.Constraints
import io.github.eslamasabry.oc.ui.design.color.StatusTone

/**
 * How the bar leaves the page: Back at the start, Close at the end (LAY-8), or nothing at a root or
 * in a pane.
 */
public enum class KitTopBarExit {
    Back,
    Close,
    None,
}

/** The bar title's size (P-016), pure so it is tested without Compose. */
public object TopBarTitle {
    /**
     * Every pushed page names itself at the headline size with the page-title weight (Flutter `_KitTopBarTitle`:
     * `KitText.styleOf(context, KitTextRole.headline, pageTitle: true)`), switcher or not; the large title belongs
     * to a tab's own body heading (`KitPageHeading`), never to the bar. [switcher] is kept for callers' clarity.
     */
    @Suppress("UNUSED_PARAMETER")
    public fun role(switcher: Boolean): TypeRole = TypeRole.Headline // F: lib/ui/kit/kit_top_bar.dart:591
}

/**
 * The page's bar (Dart `KitTopBar`): the place in the person's words, one quiet line of state, Back
 * at the start or Close at the end, and the page's actions — at most 2 on compact and 3 on medium.
 * Actions past the window's limit, or too wide to stay whole beside the title, go to [more], the one
 * overflow (a `KitRowMenu` from S1-KITA2); a bar with hidden actions and no [more] asserts in debug.
 * Frame text: it never grows past 1.3×, and the title wraps to two lines from 1.3×.
 *
 * An action with an [KitLineAction.icon] is an icon button on phones and tablets (its words are what TalkBack says);
 * wide windows show the words, and where the room cannot hold them the action stays in the bar as its icon button,
 * except on a [backBesideTitle] bar, where it goes to [more] with the rest: that bar never moves. A text action's
 * words are never cut: the actions stay beside the title while
 * their whole labels fit in the room the title keeps — 90 dp at least on a compact window, its whole single
 * line on wider ones — and the rest go to [more] whole. [large] is a hub's bar: the title in the 28 sp large
 * size on its own line, the actions on the title's line at the end (or beside Back).
 *
 * A pushed page's bar (Back, the title and the actions on one row) keeps its 16 dp step between the title's
 * words and the actions. The step gives way only where that is what keeps the title's words whole or one
 * more action in the bar.
 *
 * States: default, subtitle, switcher, disabled (action) Text: frame Cap: Fill Motion: none Hidden:
 * none Replaces: KitTopBar (lib/ui/kit/kit_top_bar.dart)
 */
@Composable
public fun KitTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    scope: (@Composable () -> Unit)? = null,
    centred: Boolean = false,
    exit: KitTopBarExit = KitTopBarExit.None,
    exitLabel: String? = null,
    onExit: (() -> Unit)? = null,
    onTitleTap: (() -> Unit)? = null,
    titleTapLabel: String? = null,
    actions: List<KitLineAction> = emptyList(),
    large: Boolean = false,
    more: (@Composable (hidden: List<KitLineAction>) -> Unit)? = null,
    /**
     * E20-S13 (the chat header): Back sits on the title's row and the subtitle or scope line right under the title, one
     * compact block instead of three rows. The title then starts beside Back, not on the gutter.
     */
    backBesideTitle: Boolean = false,
    /** The product mark beside the title, at a root only (Dart `brand`: exit none). */
    brand: Boolean = false,
    /** Requests waiting elsewhere: a switcher title carries the amber badge (Dart `needsYou`). */
    needsYou: Int = 0,
    /** The subtitle's state colour (Dart `subtitleTone`): neutral is secondary, progress the accent, ok green. */
    subtitleTone: StatusTone = StatusTone.Neutral,
) {
    // Big screens: in a pane beside a list the list is the way back, so the bar draws no Back (a Close stays).
    @Suppress("NAME_SHADOWING")
    val exit = if (exit == KitTopBarExit.Back && LocalKitPaneColumn.current != null) KitTopBarExit.None else exit
    val colors = LocalKitColors.current
    val tokens = LocalKitTokens.current
    val window = LocalKitWindow.current
    val limit =
        when (window.cls) {
            WindowClass.Compact -> 2
            WindowClass.Medium -> 3
            else -> Int.MAX_VALUE
        }
    if (centred) {
        kitAssert(
            actions.isEmpty() &&
                more == null &&
                subtitle == null &&
                onTitleTap == null
        ) {
            "KitTopBar: a centred title stands alone beside its exit (and, if any, one scope line under it)"
        }
        Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = tokens.rowHeightOne.dp)
                .padding(top = Space.S2.dp, bottom = if (scope == null) Space.S2.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width((tokens.minTarget + Space.S1).dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (exit == KitTopBarExit.Back && onExit != null)
                    ExitButton(ExitGlyph.Back, exitLabel.orEmpty(), onExit, -1f)
            }
            KitText(
                title,
                Modifier.weight(1f).semantics { heading() },
                role = TypeRole.Title,
                kind = KitTextKind.Frame,
                textAlign = TextAlign.Center,
                maxLines = if (LocalKitHeaderCapsule.current) 1 else 2,
            )
            Box(
                Modifier.width((tokens.minTarget + Space.S1).dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                if (exit == KitTopBarExit.Close && onExit != null)
                    ExitButton(ExitGlyph.Close, exitLabel.orEmpty(), onExit, 1f)
            }
        }
        // The scope line (where the work happens) sits under the centred title, inside the exits' room.
        if (scope != null)
            Box(
                Modifier.fillMaxWidth().padding(horizontal = (tokens.minTarget + Space.S1).dp, vertical = Space.S1.dp),
                contentAlignment = Alignment.Center,
            ) { scope() }
        }
        return
    }
    val hasBack = exit == KitTopBarExit.Back && onExit != null
    val hasClose = exit == KitTopBarExit.Close && onExit != null
    val leadDp =
        if (hasBack) FlutterKitTokens.TEXT_RAIL + Space.S1
        else tokens.gutter + Space.S1 + if (hasClose) tokens.minTarget + Space.S1 else 0
    // Flutter's pushed page: Back, the title and the actions share one row (kit_top_bar.dart:346-420).
    val oneRowBack = hasBack && !backBesideTitle && !large
    BoxWithConstraints(modifier.fillMaxWidth()) {
    val barFit =
        TopBarActions.split(
            actions,
            limit,
            more != null,
            title,
            TopBarShape(barWidthDp(window.widthDp), leadDp, large, oneRowBack, !(large && hasBack), backBesideTitle),
        )
    val shown = barFit.shown
    val hidden = barFit.hidden
    val textOverflowed = shown.size < actions.take(limit).size
    kitAssert(exit == KitTopBarExit.None || (exitLabel != null && onExit != null)) {
        "KitTopBar: an exit needs its label and action"
    }
    kitAssert(onTitleTap == null || !titleTapLabel.isNullOrBlank()) {
        "KitTopBar: a switcher title says what it does"
    }
    kitAssert(actions.size <= limit || textOverflowed || more != null) {
        "KitTopBar: ${actions.size - limit} actions past the bar's limit need the overflow"
    }
    val compact = window.cls == WindowClass.Compact
    val icons = compact || window.cls == WindowClass.Medium
    val actionRow: @Composable () -> Unit = {
        if (shown.isNotEmpty()) {
            // The split has already bounded these actions to the room their whole labels need beside the title,
            // so the row lays each out at its full width: a label is never cut.
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                shown.forEach { action ->
                    val glyph = action.icon
                    // A wide window keeps a glyph action whose words did not fit as its icon button (split's asIcons).
                    if (glyph != null && (icons || barFit.asIcons.any { it === action })) {
                        KitIconButton(
                            icon = glyph,
                            label = action.semanticsLabel ?: action.label,
                            onClick = action.onClick,
                            modifier = action.testTag?.let { Modifier.testTag(it) } ?: Modifier,
                            enabled = KitEnabled.of(action.enabled, action.disabledReason),
                        )
                    } else {
                        KitInlineAction(action, maxLines = 1)
                    }
                }
            }
        }
        if (more != null) {
            more.invoke(hidden)
        } else if (hidden.isNotEmpty()) {
            TopBarActions.More(hidden)
        }
    }
    if (large) {
        Column(
            Modifier
                .fillMaxWidth()
                .semantics { isTraversalGroup = true }
                .testTag("kit-top-bar"),
        ) {
            if (exit == KitTopBarExit.Back && onExit != null) Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = tokens.minTarget.dp)
                    .padding(horizontal = Space.S1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (exit == KitTopBarExit.Back && onExit != null)
                    ExitButton(ExitGlyph.Back, exitLabel.orEmpty(), onExit, -1f)
                if (exit == KitTopBarExit.Back && onExit != null) {
                    Box(Modifier.weight(1f))
                    actionRow()
                }
            }
            Row(
                Modifier.fillMaxWidth()
                    .padding(start = tokens.gutter.dp, end = Space.S1.dp, bottom = Space.S2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    KitText(
                        title,
                        Modifier.semantics { heading() }.kitContentEdge("bar-title").kitGrowPageTitle().testTag("kit-top-bar-title"),
                        role = TypeRole.LargeTitle,
                        kind = KitTextKind.Frame,
                        maxLines = if (LocalKitHeaderCapsule.current) 1 else 2,
                        pageTitle = true,
                    )
                    if (scope != null) scope()
                    else subtitle?.let { KitText(it, role = TypeRole.Secondary, tone = TextTone.Secondary, kind = KitTextKind.Frame, maxLines = 1) }
                }
                if (exit != KitTopBarExit.Back || onExit == null) actionRow()
                if (exit == KitTopBarExit.Close && onExit != null)
                    ExitButton(ExitGlyph.Close, exitLabel.orEmpty(), onExit, 1f)
            }
        }
    } else {
    // The title starts on the page gutter (E20-S08: Back, when there is one, takes the line above); the project ·
    // branch line or the subtitle starts under the title's first letter, one left edge for both.
    val back = hasBack
    val besideBack = hasBack && !large
    val titleRole = TopBarTitle.role(switcher = onTitleTap != null)
    // B-KIT-029: the side a Close bar's title words start on (their own direction): their extra room never moves them.
    val wordsRtl = hasClose && titleReadsRtl(title)
    val titleRow: @Composable () -> Unit = {
        Row(
            Modifier.padding(start = Space.S2.dp, end = if (oneRowBack && barFit.tight) 0.dp else Space.S2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.S1.dp),
        ) {
            // Dart brand: the small mark leads the name, the name in the headline size (kit_top_bar.dart:690-708).
            val branded = brand && exit == KitTopBarExit.None
            // space2 to the name: the row's space1 step plus space1 of the mark's own.
            if (branded) KitBrandMark(Modifier.padding(end = Space.S1.dp))
            KitText(
                title,
                Modifier.weight(1f, fill = false)
                    .then(if (hasClose) Modifier.wholeLineRoom(wordsRtl) else Modifier)
                    .semantics { heading() }
                    // A pushed page's title beside Back (oneRowBack or backBesideTitle) or inside a floating capsule
                    // does not sit on the 16 dp page content edge.
                    .then(
                        if (besideBack || LocalKitHeaderCapsule.current) Modifier
                        else Modifier.kitContentEdge("bar-title")
                    )
                    .kitGrowPageTitle()
                    .testTag("kit-top-bar-title"),
                role = if (branded) TypeRole.Headline else titleRole,
                kind = KitTextKind.Frame,
                // Flutter's chat header: a long title takes a second line before it ends in "…" beside the chevron.
                maxLines = if (LocalKitHeaderCapsule.current) 1 else 2,
                pageTitle = true,
                // E-4: a conversation's title reads in its own direction, so its "…" closes the words.
                ownDirection = true,
            )
            if (onTitleTap != null)
                KitExitGlyph(ExitGlyph.Chevron, colors.text2, Modifier.testTag("kit-top-bar-chevron"))
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = if (oneRowBack) 0.dp else Space.S1.dp)
            .semantics { isTraversalGroup = true }
            .testTag("kit-top-bar"),
    ) {
        val hasLine = scope != null || subtitle != null
        val typography = LocalKitTypography.current
        val titleLine = typography.style(titleRole).lineHeight
        val lineLine = typography.style(TypeRole.Secondary).lineHeight
        // E20-S08: the title's words start on the page gutter, the transcript's and the rows' edge, also beside a
        // Back button (they sat 48 dp further in, past it). Back, and the actions, take the line above the title.
        val titleStart = (tokens.gutter - Space.S1 - Space.S2).dp
        val title: @Composable () -> Unit = {
            if (onTitleTap != null) {
                KitNeedsYouBadge(needsYou) {
                    KitTappable(
                        onClick = onTitleTap,
                        onClickLabel = titleTapLabel,
                        shape = KitShapeId.Button,
                    ) {
                        titleRow()
                    }
                }
            } else {
                titleRow()
            }
        }
        val under: (@Composable () -> Unit)? =
            scope
                ?: subtitle?.let {
                    {
                        // Flutter `_KitTopBarTailLine`: a bar that is not a switcher starts its line with the
                        // attention-toned "Needs you · " (the switcher carries the count as a badge instead).
                        val needs = if (needsYou > 0 && onTitleTap == null) kitNeedsYouSpan(needsYou).text else null
                        val subtitleEdge =
                            if (besideBack || LocalKitHeaderCapsule.current) Modifier
                            else Modifier.kitContentEdge("bar-subtitle")
                        Row(Modifier.padding(horizontal = Space.S2.dp).then(subtitleEdge)) {
                            if (needs != null)
                                KitText(needs, role = TypeRole.Secondary, tone = TextTone.Attention, kind = KitTextKind.Frame, maxLines = 1)
                            KitText(
                                it,
                                Modifier.weight(1f, fill = false),
                                role = TypeRole.Secondary,
                                tone = subtitleTone.text,
                                kind = KitTextKind.Frame,
                                maxLines = 1,
                            )
                        }
                    }
                }
        if (back && backBesideTitle) {
            // E20-S13: one block. Back, then the title with its line tight under it (the kit's 2 dp step), then the
            // actions; Back and the actions centre on the block.
            Row(
                Modifier.fillMaxWidth().heightIn(min = tokens.minTarget.dp).testTag("kit-top-bar-compact"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ExitButton(ExitGlyph.Back, exitLabel.orEmpty(), onExit, -1f)
                // Large text: the block outgrows the 48 dp row and its 4 dp step is all that is left above the words (audit
                // 2: at 1.3x the title's first line sat 15 px under the bar's rim); keep the roomier step there.
                Column(Modifier.weight(1f).padding(vertical = if (kitFontScale() >= LARGE_BAR_SCALE) Space.S2.dp else Space.S1.dp)) {
                    Box(
                        if (under != null) Modifier.zIndex(1f).clipToBounds().endUnderText(titleLine, 0.dp)
                        else Modifier
                    ) {
                        title()
                    }
                    if (under != null)
                        Box(
                            Modifier.padding(start = if (scope != null) Space.S1.dp else 0.dp)
                                .riseToText(lineLine, TITLE_LINE_GAP, if (scope != null) Space.S2.dp else 0.dp)
                        ) {
                            under()
                        }
                }
                actionRow()
            }
        } else if (back) {
            // No early return out of this block: leaving a composable lambda half way unwinds its groups by marker.
            // The bar's half of the earlier 16 dp step (F: kit_top_bar.dart:394); the title row keeps the other 8 dp
            // after its words. A tight bar gives both back to the title's words or to an action that fits thanks of it.
            // A row, not a box: the actions and the overflow control stay beside each other, not one over the other.
            // The step is the row's own, and only where the row draws something: what a caller's menu draws is known
            // only once it is laid out, and an empty row must not take the title's room.
            val stepped: @Composable () -> Unit = { Row(Modifier.stepWhereDrawn(Space.S2.dp)) { actionRow() } }
            BackBar(
                exit = { ExitButton(ExitGlyph.Back, exitLabel.orEmpty(), onExit, -1f) },
                // E20-S10: with a line under it, the title's room (and its tap area) ends just under its words, and it
                // stays above the line's targets, so the line sits right under it without taking its taps.
                title = {
                    Box(if (hasLine) Modifier.zIndex(1f).clipToBounds().endUnderText(titleLine, 0.dp) else Modifier) { title() }
                },
                titleLine = titleLine,
                trimmed = hasLine,
                under = under?.let { u ->
                    {
                        // A scope's words keep their own 8 dp inset like the title's; the line's words start the kit's
                        // tight 2 dp step under the title's words, its targets keeping their 48 dp below (E20-S10).
                        Box(
                            Modifier.padding(start = if (scope != null) Space.S1.dp else 0.dp)
                                .riseToText(lineLine, TITLE_LINE_GAP, if (scope != null) Space.S2.dp else 0.dp)
                        ) { u() }
                    }
                },
                actions = if (barFit.tight) actionRow else stepped,
            )
        } else if (under != null && scope == null) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = tokens.minTarget.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.S1.dp),
            ) {
                val vertical = if (kitFontScale() >= LARGE_BAR_SCALE) Space.S2.dp else Space.S1.dp
                Column(Modifier.weight(1f).padding(start = titleStart, top = vertical, bottom = vertical)) {
                    Box(Modifier.zIndex(1f).clipToBounds().endUnderText(titleLine, 0.dp)) {
                        title()
                    }
                    Box(Modifier.riseToText(lineLine, TITLE_LINE_GAP, 0.dp)) {
                        under()
                    }
                }
                actionRow()
                if (exit == KitTopBarExit.Close && onExit != null)
                    ExitButton(ExitGlyph.Close, exitLabel.orEmpty(), onExit, 1f)
            }
        } else {
        Row(
            Modifier.fillMaxWidth().heightIn(min = (if (hasLine) tokens.minTarget else tokens.rowHeightOne).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.S1.dp),
        ) {
            // No exit: the title's words start on the gutter, like the page's first row (Flutter kit_top_bar.dart,
            // "the title starts on the gutter"); the bar's 4 dp and the title row's 8 dp leave 4 dp to add.
            Row(Modifier.weight(1f).padding(start = titleStart), verticalAlignment = Alignment.CenterVertically) {
                title()
            }
            actionRow()
            if (exit == KitTopBarExit.Close && onExit != null)
                ExitButton(ExitGlyph.Close, exitLabel.orEmpty(), onExit, 1f)
        }
        if (under != null) {
            // Under the title's first letter; the scope's own words keep their 8 dp inset like the title's.
            val lead = titleStart + if (scope != null) Space.S1.dp else 0.dp
            // The line's words keep their 48 dp targets, but the targets overlap the bar's empty edges by 8 dp so the
            // line reads as the title's second line (Flutter: "my-app · master" right under the title).
            // N-50: only the scope line has targets to tuck; a plain subtitle takes its own room, so the page's first
            // part never sits on it.
            Box(
                Modifier.fillMaxWidth()
                    .padding(start = lead)
                    .then(
                        when {
                            // E20-S10 (owner's phone: "new · This phone" sat far below "Hi" on a row of its own): under
                            // a Back bar's title the line's words start the kit's tight title/subtitle step under the
                            // title's words, as a hub bar's do; its targets keep their 48 dp below.
                            back -> Modifier.riseToText(lineLine, TITLE_LINE_GAP, if (scope != null) Space.S2.dp else 0.dp)
                            scope != null -> Modifier.tuckedTarget(Space.S2.dp)
                            else -> Modifier
                        }
                    )
            ) {
                under()
            }
        }
        }
    }
    }
    }
}

/** The bar's own width in dp when its box is bounded (e.g. a narrow pane inside a wide window), else [fallback]. */
private fun BoxWithConstraintsScope.barWidthDp(fallback: Float): Float =
    if (constraints.hasBoundedWidth) maxWidth.value else fallback

/**
 * The one exit control of every bar: a bare glyph on a 48 dp circle target. Pressing fills the circle; keyboard
 * focus draws a ring instead of a resting fill, so Back looks the same on every screen however it was reached.
 */
@Composable
private fun ExitButton(glyph: ExitGlyph, label: String, onExit: () -> Unit, order: Float) {
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val colors = LocalKitColors.current
    Box(
        Modifier.semantics {
                contentDescription = label
                traversalIndex = order
            }
            .testTag("kit-top-bar-exit")
            .kitTappable(
                onClick = onExit,
                shape = KitShapeId.Circle,
                interactionSource = interactions,
                focusFill = false,
            )
            .then(if (focused) Modifier.border(2.dp, colors.accent, KitShapeId.Circle.shape()) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        KitExitGlyph(glyph, colors.text1)
    }
}

/**
 * A pushed page's bar (Dart `KitTopBar`, kit_top_bar.dart:346-420): one row of Back, the title block and the actions.
 * The title's words start on the page's text rail (56 dp: `textRail - minTarget` after Back, less the 8 dp the title
 * row pads itself), its line under it. The title's first line and the buttons share one centre: a line shorter than a
 * touch target moves down onto the buttons' centre, a taller one (large text) moves the buttons down instead. The row
 * sits in the bar's 4 dp step above and below (min height a touch target plus two steps), and ends 4 dp from the edge.
 */
@Composable
private fun BackBar(
    exit: @Composable () -> Unit,
    title: @Composable () -> Unit,
    titleLine: androidx.compose.ui.unit.TextUnit,
    trimmed: Boolean,
    under: (@Composable () -> Unit)?,
    actions: @Composable () -> Unit,
) {
    val tokens = LocalKitTokens.current
    Layout(
        contents = listOf(exit, title, { if (under != null) under() }, { Row(verticalAlignment = Alignment.CenterVertically) { actions() } }),
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = (tokens.minTarget + 2 * Space.S1).dp) // F: lib/ui/kit/kit_top_bar.dart:270
            .padding(vertical = Space.S1.dp), // F: lib/ui/kit/kit_top_bar.dart:414
    ) { (exitM, titleM, underM, actionsM), constraints ->
        val width = constraints.maxWidth
        val loose = Constraints(maxWidth = width)
        val exitP = exitM.map { it.measure(loose) }
        // The split has already bounded the actions to the room their whole labels need beside the title.
        val actionsP = actionsM.map { it.measure(loose) }
        val exitW = exitP.maxOfOrNull { it.width } ?: 0
        val actionsW = actionsP.maxOfOrNull { it.width } ?: 0
        // The step between the title and the actions, where it stays, is the actions row's own start padding, so the
        // layout never adds one: an action row that draws nothing takes no room from the title either.
        val gap = 0
        val end = Space.S1.dp.roundToPx() // F: kit_top_bar.dart:446 (_endRoom without a last glyph)
        // The title row pads its words by space 2 itself: its box starts that much before the 56 dp text rail.
        // The title row's own 8 dp start padding may lie over Back's last 4 dp of empty target edge.
        val titleX = maxOf(exitW + (Space.S1 - Space.S2).dp.roundToPx(), (FlutterKitTokens.TEXT_RAIL - Space.S2).dp.roundToPx()) // F: kit_top_bar.dart:362-370
        val titleW = (width - titleX - gap - actionsW - end).coerceAtLeast(0)
        val titleP = titleM.map { it.measure(Constraints(maxWidth = titleW)) }
        val underP = underM.map { it.measure(Constraints(maxWidth = titleW)) }
        val t = titleP.firstOrNull()
        // The first line's centre. The words sit centred in the title's box (a switcher's is a touch target tall); a
        // title [trimmed] to end under its words keeps the words' bottom as its own.
        val lineCentre =
            if (t == null) 0
            else {
                val first = t[FirstBaseline]
                val last = t[LastBaseline]
                val line = if (titleLine.isSp) titleLine.roundToPx() else t.height
                val words = if (first != AlignmentLine.Unspecified && last != AlignmentLine.Unspecified) (last - first) + line else t.height
                val wordsTop = if (trimmed) t.height - words else (t.height - words) / 2
                (wordsTop + line / 2).coerceAtLeast(0)
            }
        val lift = tokens.minTarget.dp.roundToPx() / 2 - lineCentre // F: kit_top_bar.dart:332
        val titleTop = lift.coerceAtLeast(0)
        val controlsTop = (-lift).coerceAtLeast(0)
        val titleH = (t?.height ?: 0) + underP.sumOf { it.height }
        val controlsH = maxOf(exitP.maxOfOrNull { it.height } ?: 0, actionsP.maxOfOrNull { it.height } ?: 0)
        val height = maxOf(titleTop + titleH, controlsTop + controlsH, constraints.minHeight)
        layout(width, height) {
            // Flutter puts Back flush on the window edge; native keeps the kit's 4 dp from the edge for a control (layout
            // guard edge-tap). The glyph lands 4 dp further in; the title stays on the text rail.
            exitP.forEach { it.placeRelative(Space.S1.dp.roundToPx(), controlsTop + (tokens.minTarget.dp.roundToPx() - it.height).coerceAtLeast(0) / 2) }
            titleP.forEach { it.placeRelative(titleX, titleTop) }
            var y = titleTop + (t?.height ?: 0)
            underP.forEach {
                it.placeRelative(titleX, y)
                y += it.height
            }
            actionsP.forEach { it.placeRelative(width - end - it.width, controlsTop + (tokens.minTarget.dp.roundToPx() - it.height).coerceAtLeast(0) / 2) }
        }
    }
}

/** From this text scale the compact bar keeps a step of space2, not space1, above and below its words. */
private const val LARGE_BAR_SCALE = 1.2f

/** The minimum width (dp) the bar title keeps on a compact window beside text actions. */
private const val MIN_TITLE_WIDTH_DP = 90

/**
 * A one-row Back bar's step between the title's words and the actions: the title row's own 8 dp after its words and
 * the bar's 8 dp after that box (the earlier spacing, F: kit_top_bar.dart:394).
 */
private val TITLE_ACTIONS_STEP = (Space.S2 + Space.S2).dp

/** Any other bar's step between the title's box and the actions: its row's space1. */
private val ROW_STEP = Space.S1.dp

/** Where a bar's words split: each of the pieces is laid out on a line of its own where it fits. */
private val WHITE_SPACE = Regex("\\s+")

/** The bar a split works for. */
private data class TopBarShape(
    /** The bar's own width in dp: its box's width when bounded, else the window's width. */
    val widthDp: Float,
    /** The room before the title's box: Back's 56 dp rail, or the gutter and, if any, a Close button. */
    val leadDp: Int,
    val largeTitle: Boolean,
    /** Back, the title and the actions share one row, so the title and the actions share the room. */
    val oneRow: Boolean,
    /** Whether the actions sit beside the title at all (a large bar with Back keeps them on Back's own row). */
    val titleBesideActions: Boolean,
    /** The compact block beside Back (E20-S13, the chat bar): one block, whose menu lists what the bar hides. */
    val backBesideTitle: Boolean,
)

/**
 * What the bar does with its actions: what stays beside the title, what the overflow holds, and whether a one-row Back
 * bar's step between the title and the actions gave way.
 */
private data class TopBarSplit(
    val shown: List<KitLineAction>,
    val hidden: List<KitLineAction>,
    /** A one-row Back bar only: the step gave way because that kept the title's words whole or an action in the bar. */
    val tight: Boolean,
    /** A wide window only: these shown actions' words did not fit, so they draw as their 48 dp icon buttons. */
    val asIcons: List<KitLineAction> = emptyList(),
)

/**
 * The measurer and the frame sizes a bar's words are laid out at: the size KitText gives frame text (the platform's
 * size at the current scale, never past 1.3 × the spec).
 */
private class BarText(private val measurer: TextMeasurer, private val density: Density, val minTargetPx: Int) {
    /** An inline action pads its words by 12 dp on each side. */
    private val actionPadPx: Int = with(density) { (Space.S3 + Space.S3).dp.roundToPx() }

    /** [base] as KitText sizes frame text. */
    fun style(base: TextStyle, app: Density): TextStyle {
        val specSp = base.fontSize.value
        val target = TextScalePolicy.frameDp(specSp, with(app) { specSp.sp.toDp().value })
        val scale = target / specSp
        return base.copy(
            fontSize = target.sp,
            lineHeight = (base.lineHeight.value * scale).sp,
            letterSpacing = (base.letterSpacing.value * scale).sp,
        )
    }

    /** The words on one line, unwrapped: as wide as KitText lays them out. */
    fun width(words: String, style: TextStyle): Int =
        measurer
            .measure(AnnotatedString(words), style, softWrap = false, maxLines = 1, density = density)
            .size
            .width

    /**
     * Whether the words stay whole in [room] px, wrapped to their [lines]: every line fits the room and none ends in an
     * ellipsis. The layout's overflow flag shows neither on a last line: a word too long for it simply runs past the
     * room on desktop, and neither a flag nor the line's extent shows that, so a word wider than the room is itself
     * the proof of a cut.
     */
    fun whole(words: String, style: TextStyle, room: Int, lines: Int): Boolean {
        val layout =
            measurer.measure(
                AnnotatedString(words),
                style,
                constraints = Constraints(maxWidth = room),
                softWrap = true,
                maxLines = lines,
                overflow = TextOverflow.Ellipsis,
                density = density,
            )
        val cut =
            (0 until layout.lineCount).any {
                layout.isLineEllipsized(it) ||
                    layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width
            }
        return !layout.hasVisualOverflow && !cut && words.split(WHITE_SPACE).all { width(it, style) <= room }
    }

    /** Each action's whole width in px: a 48 dp icon button for a glyph drawn as one, else its padded words. */
    fun widths(candidates: List<KitLineAction>, glyphIsIcon: Boolean, style: TextStyle): List<Int> =
        candidates.map { action ->
            if (action.icon != null && glyphIsIcon) minTargetPx
            else maxOf(minTargetPx, width(action.label, style) + actionPadPx)
        }

    /**
     * The title's share of the room in px: its minimum on a compact window (it may wrap), its whole single line on
     * wider ones, and none where the actions do not sit beside it.
     */
    fun titleShare(cls: WindowClass, words: String, style: TextStyle, beside: Boolean): Int =
        when {
            !beside -> 0
            cls == WindowClass.Compact -> with(density) { MIN_TITLE_WIDTH_DP.dp.roundToPx() }
            else -> width(words, style)
        }
}

/**
 * One bar's measured pieces, in px: each action's whole width, and which of them fit beside the title's room.
 * Where [glyphsStay], a wide window keeps any glyph action whose words do not fit in the bar as a [minTarget] icon
 * button, so its width is still counted against the bar's room and only text-only actions move to the overflow.
 */
private class BarFit(
    val available: Int,
    private val minTarget: Int,
    private val widths: List<Int>,
    private val actions: List<KitLineAction>,
    /** Whether a glyph action past the kept ones stays in the bar as its icon button, not in the overflow. */
    private val glyphsStay: Boolean,
    private val hasMore: Boolean,
) {
    /** Actions past [k] that carry a glyph: where glyphs stay, they stay in the bar as [minTarget] icon buttons. */
    private fun iconCount(k: Int): Int =
        if (glyphsStay) actions.drop(k).count { it.icon != null } else 0

    /** Whether anything past [k] moves to the overflow: all of them, or only the text-only ones where glyphs stay. */
    private fun hasHidden(k: Int): Boolean =
        if (glyphsStay) actions.drop(k).any { it.icon == null } else k < actions.size

    /** Total width of the actions that stay beside the title when [k] actions keep their primary width. */
    private fun actionsWidth(k: Int): Int = widths.take(k).sum() + iconCount(k) * minTarget

    /** The overflow's own place when [k] actions stay: none when nothing overflows and the caller brings no menu. */
    private fun overflow(k: Int): Int = if (hasHidden(k) || hasMore) minTarget else 0

    /** The most of the actions that fit in [room] beside [step] px between them and the title's box. */
    fun kept(room: Int, step: Int): Int {
        for (k in widths.size downTo 1) {
            if (actionsWidth(k) + step + overflow(k) <= room) return k
        }
        return 0
    }

    /**
     * The title's own room beside [k] actions and [step] px in a one-row Back bar: all the width that is neither the
     * lead (the title's box starts 48 dp in, its words 8 dp after that, and the bar ends 4 dp after the actions), the
     * actions and their overflow, nor the step.
     */
    fun titleRoom(k: Int, step: Int): Int =
        (available - actionsWidth(k) - overflow(k) - step).coerceAtLeast(0)

    /** Builds the bar's split: primary actions up to [kept], trailing glyphs as icons where they stay, rest hidden. */
    fun split(kept: Int, tight: Boolean): TopBarSplit {
        val rest = actions.drop(kept)
        val asIcons = if (glyphsStay) rest.filter { it.icon != null } else emptyList()
        val hidden = if (glyphsStay) rest.filter { it.icon == null } else rest
        return TopBarSplit(actions.take(kept) + asIcons, hidden, tight = tight, asIcons = asIcons)
    }
}

private object TopBarActions {
    /**
     * Which actions stay beside the title and which go to the overflow. An action with a glyph is a 48 dp icon button
     * on compact and medium windows; a wide window shows its words, and where those do not fit it keeps the action as
     * its icon button instead of moving it to the overflow, except on the compact block beside Back (the chat bar),
     * where it goes to the overflow with the rest. A text action's words are never cut: the actions stay, in the
     * caller's order, while their whole labels fit in the room the title keeps, and the rest go to the overflow, whole.
     *
     * A one-row Back bar keeps its earlier step between the title and the actions. The step gives way only where that
     * is what keeps the title's words whole beside the actions that stay, or what lets one more action stay in the bar.
     */
    @Composable
    fun split(
        actions: List<KitLineAction>,
        limit: Int,
        hasMore: Boolean,
        title: String,
        shape: TopBarShape,
    ): TopBarSplit {
        val window = LocalKitWindow.current
        val candidates = actions.take(limit)
        // A glyph is a fixed 48 dp button on compact and medium windows, so an all-glyph set is already bounded there.
        // A wide window draws a glyph's words, so even an all-glyph set must be measured there: unbounded, the row
        // starves the title's room and every change to the actions re-places the bar (the chat header's live words).
        val glyphIsIcon = window.cls == WindowClass.Compact || window.cls == WindowClass.Medium
        if (glyphIsIcon && candidates.none { it.icon == null }) {
            return TopBarSplit(candidates, actions.drop(limit), tight = false)
        }
        val tokens = LocalKitTokens.current
        val app = LocalKitAppDensity.current ?: LocalDensity.current
        val typography = LocalKitTypography.current
        val frameDensity = Density(app.density, 1f)
        val minTargetPx = with(frameDensity) { tokens.minTarget.dp.roundToPx() }
        val text = BarText(rememberTextMeasurer(), frameDensity, minTargetPx)
        val labelStyle = text.style(typography.style(TypeRole.Button), app).copy(fontFeatureSettings = "tnum")
        val titleRole = if (shape.largeTitle) TypeRole.LargeTitle else TypeRole.Headline
        val titleStyle = text.style(typography.style(titleRole), app)
        val words = kitTitleLine(title)
        val lines = if (LocalKitHeaderCapsule.current) 1 else 2
        return with(frameDensity) {
            val fit =
                BarFit(
                    available = shape.widthDp.dp.roundToPx() - shape.leadDp.dp.roundToPx(),
                    minTarget = text.minTargetPx,
                    widths = text.widths(candidates, glyphIsIcon, labelStyle),
                    actions = actions,
                    // A wide window keeps a glyph action whose words do not fit as its icon button, but not in the
                    // compact block beside Back (the chat bar): there it waits in the bar's menu, which lists it by
                    // name, and the bar's row stays put while its actions come and go.
                    glyphsStay = !glyphIsIcon && !shape.backBesideTitle,
                    hasMore = hasMore,
                )
            val titleShare = text.titleShare(window.cls, words, titleStyle, shape.titleBesideActions)
            val room = fit.available - titleShare
            // What the bar keeps between the title's box and the actions: its earlier step, which a one-row Back bar
            // may give back to a fit.
            val step = (if (shape.oneRow) TITLE_ACTIONS_STEP else ROW_STEP).roundToPx()
            val withStep = fit.kept(room, step)
            val kept = if (shape.oneRow) fit.kept(room, 0) else withStep
            val titleRoom = fit.titleRoom(withStep, step)
            val whole = !shape.oneRow || text.whole(words, titleStyle, titleRoom, lines)
            fit.split(kept, tight = kept > withStep || !whole)
        }
    }

    @Composable
    fun More(hidden: List<KitLineAction>) {
        var open by remember { mutableStateOf(false) }
        val moreLabel = stringResource(Res.string.kitTopBarMore)
        KitMenu(
            expanded = open,
            items =
                hidden.map { action ->
                    KitMenuItem(
                        label = action.label,
                        onSelect = {
                            open = false
                            action.onClick()
                        },
                        icon = action.icon,
                        enabled = KitEnabled.of(action.enabled, action.disabledReason),
                    )
                },
            onDismissRequest = { open = false },
            title = moreLabel,
        ) {
            KitIconButton(
                icon = KitIcons.more,
                label = moreLabel,
                onClick = { open = true },
                modifier = Modifier.testTag("kit-top-bar-more"),
            )
        }
    }
}

/** The kit's tight title/subtitle step (a hub bar's title column): the line's words this far under the title's. */
private val TITLE_LINE_GAP = 2.dp

/**
 * How tall the words inside [p] are, from its first and last baselines and one [line] height, or null when it has no
 * baselines. A frame text capped below the window's font scale makes this a little too tall, never too short.
 */
private fun androidx.compose.ui.layout.MeasureScope.wordsHeight(
    p: androidx.compose.ui.layout.Placeable,
    line: androidx.compose.ui.unit.TextUnit,
): Int? {
    val first = p[androidx.compose.ui.layout.FirstBaseline]
    val last = p[androidx.compose.ui.layout.LastBaseline]
    if (first == androidx.compose.ui.layout.AlignmentLine.Unspecified || last == androidx.compose.ui.layout.AlignmentLine.Unspecified || !line.isSp) return null
    return (last - first) + line.roundToPx()
}

/**
 * E20-S10: reports the content's height only down to the bottom of its vertically centred words (below [top], the
 * padding above the centred area), so what follows starts right under them. Unchanged without baselines.
 */
private fun Modifier.endUnderText(line: androidx.compose.ui.unit.TextUnit, top: androidx.compose.ui.unit.Dp): Modifier =
    layout { measurable, constraints ->
        val p = measurable.measure(constraints)
        val pad = top.roundToPx()
        val words = wordsHeight(p, line)
        val inner = (p.height - pad).coerceAtLeast(0)
        val bottom = if (words == null) p.height else pad + (inner + words.coerceAtMost(inner)) / 2
        layout(p.width, bottom.coerceIn(0, p.height)) { p.place(0, 0) }
    }

/**
 * E20-S10: rises so the content's vertically centred words start [gap] under what is above it, and reports [bottom]
 * less height below (a target overlapping the empty edge under the bar). Unchanged without baselines.
 */
private fun Modifier.riseToText(
    line: androidx.compose.ui.unit.TextUnit,
    gap: androidx.compose.ui.unit.Dp,
    bottom: androidx.compose.ui.unit.Dp,
): Modifier =
    layout { measurable, constraints ->
        val p = measurable.measure(constraints)
        val words = wordsHeight(p, line)
        val slack = if (words == null) 0 else ((p.height - words) / 2).coerceAtLeast(0)
        val rise = (slack - gap.roundToPx()).coerceAtLeast(-gap.roundToPx())
        val height = (p.height - rise - bottom.roundToPx()).coerceAtLeast(0)
        layout(p.width, height) { p.place(0, -rise) }
    }

/** Reports [by] less height above and below than the content takes, so a 48 dp target can overlap empty edges. */
private fun Modifier.tuckedTarget(by: androidx.compose.ui.unit.Dp): Modifier =
    layout { measurable, constraints ->
        val inset = by.roundToPx()
        val placeable = measurable.measure(constraints)
        layout(placeable.width, (placeable.height - 2 * inset).coerceAtLeast(0)) { placeable.place(0, -inset) }
    }

/**
 * B-KIT-029: a Close bar's title words are laid out in their measured line plus [TITLE_LINE_SLACK] (never past the
 * room), while the title's box stays as wide as the measured line. In a loose box text is laid out at its measured
 * one-line width, and at a fractional size with tracking (text 1.3: 20.8 sp, -0.22 sp) that width falls a fraction of
 * a pixel short of the line itself, so a short title ("Port 5173") broke onto two lines, or ended in "…" in the
 * capsule, beside an empty bar. The box keeps its width, so what follows it (a switcher's chevron) stays where it
 * was; a title wider than its room still gets the whole room and wraps there, as before. The words keep the edge they
 * start on ([wordsRtl]: their own direction, which may differ from the bar's), so the extra room lies after their
 * end and a title that already fit sits exactly where it did.
 */
private fun Modifier.wholeLineRoom(wordsRtl: Boolean): Modifier =
    layout { measurable, constraints ->
        if (!constraints.hasBoundedWidth) {
            val p = measurable.measure(constraints)
            layout(p.width, p.height) { p.placeRelative(0, 0) }
        } else {
            val words = measurable.maxIntrinsicWidth(Constraints.Infinity)
            val box = words.coerceIn(constraints.minWidth, constraints.maxWidth)
            // The extra room stops where the words can use it: never past the reading cap KitText keeps them in, so
            // where that cap binds (a long title in a wide bar) the words' box is exactly the title box, as before.
            val usable = maxOf(box, minOf(constraints.maxWidth, TITLE_WORDS_CAP.roundToPx()))
            val line = (words + TITLE_LINE_SLACK.roundToPx()).coerceIn(box, usable)
            val p = measurable.measure(constraints.copy(minWidth = line))
            // Placed in absolute terms: LTR words start on the box's left edge, RTL words end on its right one.
            layout(box, p.height) { p.place(if (wordsRtl) box - p.width else 0, 0) }
        }
    }

/**
 * Whether [title]'s words read right to left as its frame text lays them out (their own direction, the bar's where
 * they have no strong letter): the same answer the title's line gives, measured once per title and direction.
 */
@Composable
private fun titleReadsRtl(title: String): Boolean {
    val direction = LocalLayoutDirection.current
    val measurer = rememberTextMeasurer()
    return remember(title, direction, measurer) {
        val words = kitTitleLine(title)
        if (words.isEmpty()) {
            direction == LayoutDirection.Rtl
        } else {
            val style = TextStyle(textDirection = TextDirection.Content)
            measurer.measure(words, style, maxLines = 1, layoutDirection = direction)
                .getParagraphDirection(0) == ResolvedTextDirection.Rtl
        }
    }
}

/** How far past its measured line a title's words may run: more than rounding and tracking fall short by. */
private val TITLE_LINE_SLACK = 2.dp

/** The widest a title's words are laid out: KitText's reading cap (CapRole.Reading, start-aligned). */
private val TITLE_WORDS_CAP = io.github.eslamasabry.oc.ui.design.layout.Layout.READING_WIDTH.dp

/** [by] of room before the content, only where the content takes a width: an empty row takes none of it. */
private fun Modifier.stepWhereDrawn(by: androidx.compose.ui.unit.Dp): Modifier =
    layout { measurable, constraints ->
        val p = measurable.measure(constraints)
        val step = if (p.width > 0) by.roundToPx() else 0
        layout(p.width + step, p.height) { p.placeRelative(step, 0) }
    }

/** Where the shell's controls sit (Dart `KitShellControlsLayout`). */
public enum class KitShellControlsLayout {
    /** One row: the server pill at the start; search and, on a phone, the Settings gear at the end. */
    Bar,

    /** The PC sidebar header: the server pill, the project switcher, then a full-width search that looks like a field. */
    Sidebar,
}

/**
 * The shell's top controls (Dart `KitShellControls`, kit_top_bar.dart): the server pill, search and, on a phone, the
 * Settings gear. In the bar the pill is one line at the start ("name · state"); search and the gear are round icon
 * buttons at the end. In the sidebar the name is never cut and the state is a second line ("Connected" is left to the
 * green dot there and stays in the spoken label); the project switcher and a field-like search follow.
 *
 * States: connected, reconnecting, not answering, needs-you badge Text: frame Cap: Fill Motion: the pill's mark only
 * Replaces: KitShellControls (lib/ui/kit/kit_top_bar.dart)
 */
@Composable
public fun KitShellControls(
    server: String,
    serverStatus: String,
    serverTone: KitConnectionTone,
    onServer: () -> Unit,
    modifier: Modifier = Modifier,
    needsYou: Int = 0,
    project: String? = null,
    onProject: (() -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    showServer: Boolean = true,
    layout: KitShellControlsLayout = KitShellControlsLayout.Bar,
) {
    val tokens = LocalKitTokens.current
    val switchServer = stringResource(Res.string.kitTopBarSwitchServer)
    val searchLabel = stringResource(Res.string.kitTopBarSearch)
    if (layout == KitShellControlsLayout.Bar) {
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Dart: Flexible(Align(centerStart, pill)), or a Spacer without the pill.
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (showServer) {
                    KitNeedsYouBadge(needsYou) {
                        KitConnectionPill(server, serverStatus, serverTone, switchServer, onServer)
                    }
                }
            }
            if (onSearch != null || onSettings != null) {
                Box(Modifier.width(Space.S2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.S4.dp), verticalAlignment = Alignment.CenterVertically) { // F: lib/ui/kit/kit_top_bar.dart:1194
                    if (onSearch != null)
                        KitIconButton(
                            icon = KitIcons.search,
                            label = searchLabel,
                            onClick = onSearch,
                            round = true,
                            size = if (onSettings != null) 22 else 24, // F: lib/ui/kit/kit_top_bar.dart:1164
                        )
                    if (onSettings != null)
                        KitIconButton(
                            icon = KitIcons.settingsGear,
                            label = stringResource(Res.string.librarySettingsTitle),
                            onClick = onSettings,
                            round = true,
                            size = 24, // F: lib/ui/kit/kit_top_bar.dart:1173
                        )
                }
            }
        }
        return
    }
    // The sidebar's words grow with the text size without a cap (Dart KitText.capScale max: infinity).
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.S2.dp)) { // F: lib/ui/kit/kit_top_bar.dart:1205
        KitNeedsYouBadge(needsYou) { SidebarServerPill(server, serverStatus, serverTone, "$server, $serverStatus, $switchServer", onServer) }
        if (project != null && onProject != null) {
            val switchProject = stringResource(Res.string.kitTopBarSwitchProject)
            KitTappable(
                onClick = onProject,
                modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$project, $switchProject" }, // NV: Dart joins the name and its l10n words with ", " (kit_top_bar.dart:1215)
                shape = KitShapeId.Button,
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = tokens.minTarget.dp).padding(horizontal = Space.S3.dp, vertical = Space.S1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KitText(KitBidi.auto(project), Modifier.weight(1f), role = TypeRole.Headline, maxLines = 2) // F: lib/ui/kit/kit_top_bar.dart:1232
                    Box(Modifier.width(Space.S1.dp))
                    KitIcon(KitIcons.chevronDown, size = KitIconSize.Small, tone = TextTone.Secondary, growsWithText = true)
                }
            }
        }
        if (onSearch != null) {
            ShellPillSurface(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth()
                        .kitTappable(onClick = onSearch, shape = KitShapeId.Pill)
                        .clearAndSetSemantics { contentDescription = searchLabel }
                        .heightIn(min = tokens.minTarget.dp)
                        .padding(horizontal = Space.S3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KitIcon(KitIcons.search, size = KitIconSize.Small, tone = TextTone.Secondary, growsWithText = true)
                    Box(Modifier.width(Space.S2.dp))
                    KitText(searchLabel, Modifier.weight(1f), role = TypeRole.Label, tone = TextTone.Secondary, maxLines = 1)
                }
            }
        }
    }
}

/** The pill's surface: `surface2` as a control, the style's own look (Dart `KitTappable(surface: surface2)` on KitGlass). */
@Composable
private fun ShellPillSurface(modifier: Modifier, content: @Composable () -> Unit) {
    val colors = LocalKitColors.current
    val look = kitSurfaceLook(KitSurfaceInput(SurfaceRole.Control, KitShapeId.Pill, SurfaceLevel.Surface2, ownFill = colors.surface2))
    Box(modifier.then(look.modifier)) { content() }
}

/** The sidebar's server pill (Dart `_KitServerPillContent`, expand): the mark, the whole name, the state word under it unless ok. */
@Composable
private fun SidebarServerPill(server: String, status: String, tone: KitConnectionTone, spoken: String, onClick: () -> Unit) {
    val tokens = LocalKitTokens.current
    val colors = LocalKitColors.current
    ShellPillSurface(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .kitTappable(onClick = onClick, shape = KitShapeId.Pill)
                .clearAndSetSemantics { contentDescription = spoken }
                .heightIn(min = tokens.minTarget.dp)
                .padding(start = Space.S3.dp, end = Space.S2.dp, top = Space.S1.dp, bottom = Space.S1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val dot =
                when (tone) {
                    KitConnectionTone.Ok -> colors.success
                    KitConnectionTone.Working -> colors.accent
                    KitConnectionTone.Problem -> colors.attention
                    KitConnectionTone.Off -> colors.text3
                }
            Box(Modifier.size(tokens.smallIcon.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(Space.S2.dp).drawBehind { drawCircle(dot) })
            }
            Box(Modifier.width(Space.S2.dp))
            Column(Modifier.weight(1f)) {
                KitText(KitBidi.auto(server), role = TypeRole.RowTitle)
                if (tone != KitConnectionTone.Ok) KitText(status, role = TypeRole.Caption, tone = TextTone.Secondary)
            }
            Box(Modifier.width(Space.S1.dp))
            KitIcon(KitIcons.chevronDown, size = KitIconSize.Small, tone = TextTone.Secondary, growsWithText = true)
        }
    }
}

/**
 * The shell's bar on compact and medium windows (Dart `KitTopBar.shell`): [controls] (a [KitShellControls] in its bar
 * layout), then the page's [trailing] actions, on the gutter with space4 above, a step below and a touch target's
 * height at least.
 *
 * Text: frame Cap: Fill Motion: none Replaces: KitTopBar.shell (lib/ui/kit/kit_top_bar.dart)
 */
@Composable
public fun KitShellTopBar(
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    controls: @Composable () -> Unit,
) {
    val tokens = LocalKitTokens.current
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = tokens.gutter.dp, end = tokens.gutter.dp, top = Space.S4.dp, bottom = Space.S1.dp) // F: lib/ui/kit/kit_top_bar.dart:353
            .heightIn(min = tokens.minTarget.dp)
            .semantics { isTraversalGroup = true }
            .testTag("kit-shell-top-bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) { controls() }
        if (trailing != null) {
            Box(Modifier.width(Space.S2.dp))
            trailing()
        }
    }
}
