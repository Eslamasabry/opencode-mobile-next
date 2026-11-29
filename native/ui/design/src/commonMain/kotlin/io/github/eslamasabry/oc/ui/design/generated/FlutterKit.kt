// Hand-owned since 2026-11-13: edit the values here. They were generated once from the Flutter kit
// (mobile-next/master 9c50bd5ed: kit_tokens, kit_text, kit_motion, theme_roles, kit_style*) by gen_tokens.py,
// which was retired with the Flutter app; nothing regenerates this file any more.
@file:Suppress("unused", "MagicNumber")

package io.github.eslamasabry.oc.ui.design.generated

import io.github.eslamasabry.oc.ui.design.color.Argb
import io.github.eslamasabry.oc.ui.design.color.Roles
import io.github.eslamasabry.oc.ui.design.color.argb
import io.github.eslamasabry.oc.ui.design.type.TypeFamily
import io.github.eslamasabry.oc.ui.design.type.TypeRole
import io.github.eslamasabry.oc.ui.design.type.TypeSpec

/** `KitTokens.fallback` (lib/ui/kit/kit_tokens.dart): sizes, radii and spacing in logical pixels (dp). */
public object FlutterKitTokens {
    public const val BUTTON_HEIGHT: Int = 52
    public const val BUTTON_RADIUS: Int = 14
    public const val CARD_RADIUS: Int = 22
    public const val CODE_RADIUS: Int = 14
    public const val COMPOSER_RADIUS: Int = 26
    public const val COMPOSER_RADIUS_WIDE: Int = 18
    public const val DETAILS_RADIUS: Int = 14
    public const val GUTTER: Int = 16
    public const val HANDLE_HEIGHT: Int = 22
    public const val HANDLE_THICKNESS: Int = 5
    public const val HANDLE_WIDTH: Int = 36
    public const val ICON_TILE_RADIUS: Int = 9
    public const val ICON_TILE_SIZE: Int = 28
    public const val LABEL_GAP: Int = 8
    public const val MARK_ICON_SIZE: Int = 22
    public const val MARK_RADIUS: Int = 12
    public const val MARK_SIZE: Int = 44
    public const val MARK_TINT_ALPHA: Float = 0.16f
    public const val MAX_ICON_SCALE: Float = 1.5f
    public const val MIN_TARGET: Int = 48
    public const val NAV_HEIGHT: Int = 60
    public const val NAV_RADIUS: Int = 22
    public const val PANEL_CORNER_RADIUS: Int = 18
    public const val PANEL_ELEVATION: Int = 0
    public const val PANEL_INSET: Int = 24
    public const val PANEL_RADIUS: Int = 24
    public const val RAIL: Int = 20
    public const val ROW_HEIGHT: Int = 56
    public const val ROW_HEIGHT_TWO_LINE: Int = 64
    public const val SECTION_GAP: Int = 24
    public const val SHEET_ELEVATION: Int = 0
    public const val SHEET_RADIUS: Int = 30
    public const val SIDE_SHEET_ELEVATION: Int = 0
    public const val SMALL_ICON_SIZE: Int = 20
    public const val SPACE1: Int = 4
    public const val SPACE2: Int = 8
    public const val SPACE3: Int = 12
    public const val SPACE4: Int = 16
    public const val SPACE5: Int = 20
    public const val SPACE6: Int = 24

    // The class's static constants.
    public const val AVATAR_BADGE_RING: Int = 2
    public const val AVATAR_BADGE_SIZE: Int = 16
    public const val BADGE_HEIGHT: Int = 18
    public const val BADGE_MIN_WIDTH: Int = 18
    public const val BADGE_OFFSET: Int = 6
    public const val BADGE_TEXT_SCALE_MAX: Float = 1.3f
    public const val BUBBLE_RADIUS: Int = 20
    public const val BUBBLE_TAIL_RADIUS: Int = 6
    public const val CHIP_HEIGHT: Int = 32
    public const val CHOICE_MARK_RADIUS: Int = 4
    public const val CHOICE_MARK_STROKE: Int = 2
    public const val CHOICE_ROW_MIN_HEIGHT: Int = 56
    public const val COMPOSER_ACTION_SIZE: Int = 40
    public const val COMPOSER_STOP_SQUARE: Int = 14
    public const val CRUMB_MAX_WIDTH: Int = 160
    public const val DETAILS_LABEL_COLUMN: Int = 160
    public const val DISABLED_ALPHA: Float = 0.38f
    public const val DUOTONE_WASH: Float = 0.2f
    public const val FIELD_RADIUS: Int = 14
    public const val GRAPH_COLUMN_GAP: Int = 24
    public const val GRAPH_DASH: Int = 4
    public const val GRAPH_MAX_LANES: Int = 6
    public const val GRAPH_NODE_WIDTH: Int = 156
    public const val GRAPH_ROW_GAP: Int = 48
    public const val ILLUSTRATION_INLINE: Int = 88
    public const val ILLUSTRATION_PAGE: Int = 160
    public const val LIVE_DOT: Int = 8
    public const val LIVE_REGION_SIZE: Int = 1
    public const val LOADING_BAR_HEIGHT: Int = 2
    public const val LOG_FOLDED_LINES: Int = 12
    public const val MARK_DOT_SIZE: Int = 12
    public const val MARK_RING_SIZE: Int = 10
    public const val MARK_SLOT_SIZE: Int = 32
    public const val METER_BAR_MAX: Int = 20
    public const val METER_BAR_MIN: Int = 12
    public const val METER_BAR_WIDTH: Int = 6
    public const val METER_BARS: Int = 9
    public const val MONOGRAM_MAX_TEXT_SCALE: Float = 1.3f
    public const val NAV_LABEL_MAX_SCALE: Int = 2
    public const val NEEDS_YOU_DOT_SIZE: Int = 8
    public const val NEEDS_YOU_EDGE_WIDTH: Int = 4
    public const val NEEDS_YOU_LINE_ALPHA: Float = 0.5f
    public const val NEEDS_YOU_RING_ALPHA: Float = 0.06f
    public const val NEEDS_YOU_RING_WIDTH: Int = 4
    public const val PANEL_PADDING: Int = 16
    public const val POPOVER_RADIUS: Int = 14
    public const val PRIORITY_BAR_RADIUS: Int = 1
    public const val PRIORITY_PLATE_RADIUS: Int = 4
    public const val PROGRESS_BAR_HEIGHT: Int = 4
    public const val PROGRESS_BAR_RADIUS: Int = 2
    public const val QR_MAX_SIZE: Int = 240
    public const val QR_QUIET_MODULES: Int = 4
    public const val REQUEST_MAX_HEIGHT_SHARE: Float = 0.45f
    public const val REQUEST_MAX_HEIGHT_SHARE_LARGE: Float = 0.6f
    public const val REQUEST_TILE_RADIUS: Int = 9
    public const val REQUEST_TILE_SIZE: Int = 36
    public const val ROW_LINE_GAP: Int = 2
    public const val SCANNER_BRACKET: Int = 28
    public const val SCANNER_WINDOW: Int = 240
    public const val SCENE_WASH_ALPHA: Float = 0.12f
    public const val SKELETON_ROW_HEIGHT: Int = 64
    public const val SPINNER_STROKE: Int = 2
    public const val STALE_ALPHA: Float = 0.6f
    public const val STATE_VERTICAL_PADDING: Int = 32
    public const val STATUS_LINE_MIN_HEIGHT: Int = 52
    public const val SWATCH_DOT: Int = 12
    public const val SWATCH_MIN_WIDTH: Int = 112
    public const val SWATCH_PREVIEW_HEIGHT: Int = 56
    public const val TERM_BUBBLE_MAX_HEIGHT: Float = 0.4f
    public const val TERMINAL_KEY_MAX_TEXT_SCALE: Float = 1.3f
    public const val TERMINAL_MAX_TEXT_SCALE: Int = 2

    // Constructor defaults and derived getters (fieldCorner = fieldRadius, leadColumn = iconTileSize + space3).
    public const val BUBBLE_CORNER: Int = 20
    public const val BUBBLE_TAIL_CORNER: Int = 6
    public const val FIELD_CORNER: Int = 14
    public const val PANEL_INNER: Int = 16
    public const val PILL_HEIGHT: Int = 32
    public const val PILL_RADIUS: Float = Float.POSITIVE_INFINITY
    public const val POPOVER_CORNER: Int = 14
    public const val LEAD_COLUMN: Int = 40
    public const val LEAD_COLUMN_COMPACT: Int = 32
    public const val TEXT_RAIL: Int = 56
    /** `KitTokens.hairlineWidth`: 1 physical px, in logical px: 1 / devicePixelRatio. */
    public const val HAIRLINE_WIDTH_PHYSICAL_PX: Int = 1
    /** `KitTokens.focusRingWidth`: 2 physical px, in logical px: 2 / devicePixelRatio. */
    public const val FOCUS_RING_WIDTH_PHYSICAL_PX: Int = 2
    /** `surfaceShadows` shadow 1: colour `roles.elevationShadow`. */
    public const val SURFACE_SHADOWS_BLUR: Int = 16
    public const val SURFACE_SHADOWS_SPREAD: Int = -6
    public const val SURFACE_SHADOWS_DX: Int = 0
    public const val SURFACE_SHADOWS_DY: Int = 6
    public const val SURFACE_SHADOWS_ALPHA: Int = 1
    /** `floatingShadows` shadow 1: colour `roles.elevationShadow.withValues(alpha: .10)`. */
    public const val FLOATING_SHADOWS_BLUR: Int = 12
    public const val FLOATING_SHADOWS_SPREAD: Int = -4
    public const val FLOATING_SHADOWS_DX: Int = 0
    public const val FLOATING_SHADOWS_DY: Int = 4
    public const val FLOATING_SHADOWS_ALPHA: Float = 0.1f
}

/** The tokens that are a role of the theme (`KitTokens.fromRoles` and its role getters): colour = role(roles). */
public object FlutterKitTokenRoles {
    public fun accent(r: Roles): Argb = r.accent
    public fun detailsSurface(r: Roles): Argb = if (r.dark) r.surface1 else r.ground
    public fun handleColor(r: Roles): Argb = r.text3
    public fun insetSurface(r: Roles): Argb = if (r.dark) r.surface1 else r.ground
    public fun muted(r: Roles): Argb = r.text2
    public fun panelSurface(r: Roles): Argb = r.surface2
    public fun scrim(r: Roles): Argb = r.scrim
    public fun sheetSurface(r: Roles): Argb = r.surface2
    public fun sideSheetSurface(r: Roles): Argb = r.surface2
    public fun segmentFills(r: Roles): List<Argb> = listOf(r.accent, r.text2, r.text3, r.surface3)
    /** `KitTokens.qrInk`: always graphiteLight.text1, whatever the theme. */
    public val qrInk: Argb get() = FlutterKitRoles.graphiteLight.text1
    /** `KitTokens.qrPaper`: always graphiteLight.surface2, whatever the theme. */
    public val qrPaper: Argb get() = FlutterKitRoles.graphiteLight.surface2
}

/** A text token: a type role drawn in a colour role (`KitTokens.fromRoles` `role(KitTextRole.x, r.y)`). */
public class FlutterTextToken(public val role: TypeRole, public val colour: (Roles) -> Argb)

public object FlutterKitTokenText {
    public val sheetTitle: FlutterTextToken = FlutterTextToken(TypeRole.Title) { it.text1 }
    public val sheetSubtitle: FlutterTextToken = FlutterTextToken(TypeRole.Secondary) { it.text2 }
    public val confirmTitle: FlutterTextToken = FlutterTextToken(TypeRole.Title) { it.text1 }
    public val confirmBody: FlutterTextToken = FlutterTextToken(TypeRole.Body) { it.text2 }
    public val note: FlutterTextToken = FlutterTextToken(TypeRole.Secondary) { it.text2 }
    public val technicalValue: FlutterTextToken = FlutterTextToken(TypeRole.Mono) { it.text1 }
    public val typedName: FlutterTextToken = FlutterTextToken(TypeRole.Mono) { it.text1 }
    public val rowTitle: FlutterTextToken = FlutterTextToken(TypeRole.RowTitle) { it.text1 }
    public val rowSupporting: FlutterTextToken = FlutterTextToken(TypeRole.Secondary) { it.text2 }
    public val rowValue: FlutterTextToken = FlutterTextToken(TypeRole.Secondary) { it.text3 }
    public val sectionLabel: FlutterTextToken = FlutterTextToken(TypeRole.Label) { it.text2 }
    public val cardCaption: FlutterTextToken = FlutterTextToken(TypeRole.Caption) { it.attention }
    public val cardTitle: FlutterTextToken = FlutterTextToken(TypeRole.Headline) { it.text1 }
}

/** `KitText.styleFor` (lib/ui/kit/kit_text.dart): size and line height in sp, weight, tracking in sp. */
public object FlutterKitType {
    public val LargeTitle: TypeSpec = TypeSpec(28, 34, 500, -0.28f)
    public val Title: TypeSpec = TypeSpec(22, 28, 500, 0f)
    public val Headline: TypeSpec = TypeSpec(16, 22, 500, -0.17f)
    public val Body: TypeSpec = TypeSpec(16, 24, 400, 0f)
    public val RowTitle: TypeSpec = TypeSpec(16, 22, 500, 0f)
    public val Secondary: TypeSpec = TypeSpec(13, 18, 400, 0f)
    public val Label: TypeSpec = TypeSpec(13, 18, 500, 0f)
    public val Caption: TypeSpec = TypeSpec(13, 18, 500, 0f)
    public val Button: TypeSpec = TypeSpec(16, 20, 500, 0f)
    public val Mono: TypeSpec = TypeSpec(13, 19, 400, 0f, TypeFamily.Mono)
}

/** `KitMotion` (lib/ui/kit/kit_motion.dart): durations in ms, springs (stiffness, damping per unit mass), laps. */
public object FlutterKitMotion {
    public const val BREATH_MS: Int = 4000
    public const val CELEBRATION_MS: Int = 1400
    public const val CONTEXT_COLOR_MS: Int = 320
    public const val CONTEXT_DRAIN_MS: Int = 900
    public const val CONTEXT_HALO_MS: Int = 700
    public const val CONTEXT_SPIN_MS: Int = 1200
    public const val CONTEXT_VALUE_MS: Int = 600
    public const val COPIED_HOLD_MS: Int = 2000
    public const val EDGE_LIGHT_HUE_FADE_MS: Int = 450
    public const val ENTRANCE_MS: Int = 900
    public const val ESCALATE_AFTER_MS: Int = 8000
    public const val LOG_POLL_MS: Int = 2000
    public const val PRESS_HOLD_MS: Int = 100
    public const val QUICK_MS: Int = 150
    public const val ROW_RETURN_MS: Int = 300
    public const val STANDARD_MS: Int = 250
    public const val STEP_BREATHE_MS: Int = 1600
    public const val STEP_FADE_MS: Int = 200
    public const val STEP_FLASH_MS: Int = 300
    public const val STEP_LAP_MS: Int = 2000
    public const val STEP_LAP_CALM_MS: Int = 4000
    public const val STEP_SPRING_MS: Int = 260
    public const val STEP_SWEEP_MS: Int = 2200
    public const val STEP_TICK_MS: Int = 600
    public const val TERMINAL_COPIED_NOTE_MS: Int = 2000
    public const val TYPING_SETTLE_MS: Int = 300
    public const val UNDO_WINDOW_MS: Int = 8000
    public const val LENS_LEAD_STIFFNESS: Float = 560f
    public const val LENS_LEAD_DAMPING: Float = 32f
    public const val LENS_LEAD_MASS: Float = 1f
    public const val LENS_TRAIL_STIFFNESS: Float = 210f
    public const val LENS_TRAIL_DAMPING: Float = 23f
    public const val LENS_TRAIL_MASS: Float = 1f
    public const val LENS_DRAG_LEAD_STIFFNESS: Float = 700f
    public const val LENS_DRAG_LEAD_DAMPING: Float = 36f
    public const val LENS_DRAG_LEAD_MASS: Float = 1f
    public const val LENS_DRAG_TRAIL_STIFFNESS: Float = 260f
    public const val LENS_DRAG_TRAIL_DAMPING: Float = 26f
    public const val LENS_DRAG_TRAIL_MASS: Float = 1f
    public const val LENS_LIFT_STIFFNESS: Float = 260f
    public const val LENS_LIFT_DAMPING: Float = 20f
    public const val LENS_LIFT_MASS: Float = 1f
    public const val REPLY_GROW_STIFFNESS: Float = 700f
    public const val REPLY_GROW_DAMPING: Float = 53f
    public const val REPLY_GROW_MASS: Float = 1f
    public const val EDGE_LIGHT_MAX_LAPS_PER_SECOND: Float = 0.16666666666666666f
    public const val ACTIVITY_GLOW_LAPS_PER_SECOND: Float = 0.125f
    public const val CLASSIC_GLOW_LAPS_PER_SECOND: Float = 0.2777777777777778f
    public const val GLOW_MAX_LAPS_PER_SECOND: Float = 0.5555555555555556f
    public const val STOP_RING_LAPS_PER_SECOND: Float = 0.5f
    public const val MARK_FROM: Float = 0.9f
}

/** A Flutter curve, as its SDK defines it: a cubic (x1, y1, x2, y2), a three-point cubic, or linear. */
public sealed class FlutterCurve {
    public data class Cubic(val x1: Float, val y1: Float, val x2: Float, val y2: Float) : FlutterCurve()
    /** `ThreePointCubic(a1, b1, midpoint, a2, b2)`: two cubics joined at [midX], [midY] (each point as x, y). */
    public data class ThreePointCubic(
        val a1x: Float, val a1y: Float, val b1x: Float, val b1y: Float, val midX: Float, val midY: Float,
        val a2x: Float, val a2y: Float, val b2x: Float, val b2y: Float,
    ) : FlutterCurve()
    /** `FlippedCurve(curve)`: `1 - curve(1 - t)`. */
    public data class Flipped(val curve: FlutterCurve) : FlutterCurve()
    public data object Linear : FlutterCurve()
}

// Curves read from the Flutter SDK's curves.dart (flutter/91f8bd75076e9c740aa13cf67eb9ec1a093f68f5/packages/flutter/lib/src/animation/curves.dart).
/** `KitMotion`'s curves (lib/ui/kit/kit_motion.dart). `emphasized` pairs with STANDARD_MS (kit_motion_parts.dart). */
public object FlutterKitCurves {
    public val stepEase: FlutterCurve = FlutterCurve.Cubic(0.455f, 0.03f, 0.515f, 0.955f)
    public val stepOut: FlutterCurve = FlutterCurve.Cubic(0.25f, 0.46f, 0.45f, 0.94f)
    public val enter: FlutterCurve = FlutterCurve.Cubic(0.215f, 0.61f, 0.355f, 1f)
    public val exit: FlutterCurve = FlutterCurve.Cubic(0.55f, 0.055f, 0.675f, 0.19f)
    public val emphasized: FlutterCurve = FlutterCurve.ThreePointCubic(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f, 0.208333f, 0.82f, 0.25f, 1f)
    public val rowReturnPath: FlutterCurve = FlutterCurve.Flipped(FlutterCurve.ThreePointCubic(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f, 0.208333f, 0.82f, 0.25f, 1f))
    public val land: FlutterCurve = FlutterCurve.Cubic(0.175f, 0.885f, 0.32f, 1.275f)
    public val pulse: FlutterCurve = FlutterCurve.Cubic(0.42f, 0f, 0.58f, 1f)
    public val steady: FlutterCurve = FlutterCurve.Linear
}

/** Every `const x = ThemeRoles(...)` in lib/ui/theme_roles.dart, role for role. */
public object FlutterKitRoles {
    public val graphiteDark: Roles =
        Roles(
            dark = true,
            ground = argb(0xFF1F1E1C),
            surface1 = argb(0xFF252420),
            surface2 = argb(0xFF2C2B28),
            surface3 = argb(0xFF3B3A38),
            hairline = argb(0x1AF3F1EC),
            text1 = argb(0xFFF3F1EC),
            text2 = argb(0xFFB9BEC6),
            text3 = argb(0xFFB9BEC6),
            accent = argb(0xFF7E9AFF),
            onAccent = argb(0xFF1F1E1C),
            partner = argb(0xFF6BA8D9),
            onPartner = argb(0xFF1F1E1C),
            attention = argb(0xFFE0A23A),
            attentionFill = argb(0xFFE0A23A),
            onAttentionFill = argb(0xFF1F1E1C),
            attentionSurface = argb(0x17E0A23A),
            attentionLine = argb(0x4DE0A23A),
            success = argb(0xFF90AA8D),
            scrim = argb(0x94000000),
            codeKeyword = argb(0xFF7E9AFF),
            codeString = argb(0xFFEC7E65),
            codeType = argb(0xFF6BA8D9),
            elevationShadow = argb(0x4D000000),
        )
    public val graphiteLight: Roles =
        Roles(
            dark = false,
            ground = argb(0xFFF3F1EC),
            surface1 = argb(0xFFF8F7F4),
            surface2 = argb(0xFFFFFFFF),
            surface3 = argb(0xFFDAD6CD),
            hairline = argb(0x1A1F1E1C),
            text1 = argb(0xFF1F1E1C),
            text2 = argb(0xFF4F5359),
            text3 = argb(0xFF54524E),
            accent = argb(0xFF3A4FD1),
            onAccent = argb(0xFFFFFFFF),
            partner = argb(0xFF3071A1),
            onPartner = argb(0xFFFFFFFF),
            attention = argb(0xFF906102),
            attentionFill = argb(0xFFE0A23A),
            onAttentionFill = argb(0xFF1F1E1C),
            attentionSurface = argb(0x24E0A23A),
            attentionLine = argb(0x4D906102),
            success = argb(0xFF5B7457),
            scrim = argb(0x94000000),
            codeKeyword = argb(0xFF3A4FD1),
            codeString = argb(0xFFB1432C),
            codeType = argb(0xFF3071A1),
            elevationShadow = argb(0x4D000000),
        )
}

/** The style schools (lib/ui/kit/style/kit_style_*.dart): their declared constants and Corners=Sharp radius. */
public object FlutterKitStyles {
    public const val BRUTAL_EDGE: Int = 2
    public const val BRUTAL_FOCUS_RING: Int = 3
    public const val BRUTAL_MINT_WORDS: Int = 7
    public const val BRUTAL_PAPER_SHARE: Float = 0.35f
    public const val BRUTAL_SHARP_RADIUS: Int = 2
    public const val PAPER_CHOSEN_RULE: Int = 2
    public const val PAPER_HOVER_ALPHA: Float = 0.03f
    public const val PAPER_RULE_ALPHA: Float = 0.2f
    public const val PAPER_SECTION_ALPHA: Float = 0.9f
    public const val PAPER_SHARP_RADIUS: Int = 0
    public const val SIGNAL_OUTLINE: Float = 1.5f
    public const val SIGNAL_SHARP_RADIUS: Int = 4
    public const val SOFT_LIFT: Float = 0.05f
    public const val SOFT_SHARP_RADIUS: Int = 2
    public const val SOFT_WELL: Float = 0.18f
    public const val SOLID_SHARP_RADIUS: Int = 2
}

// Coverage: 149 KitTokens members read by lib/ui; not emitted (methods, the roles object, or Flutter-only):
