package io.github.eslamasabry.oc.ui.kitchat.stream

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.motion.CurveId
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Flutter's `easeOutCubic` (`KitMotion.enter`, the curve `_KitMdFresh` fades words in on), from its own control
 * points: Compose's `EaseOutCubic` (0.33, 1, 0.68, 1) is a different curve (plan 06 §4.8).
 */
private val EaseOutCubic = CurveId.Enter.let { CubicBezierEasing(it.x1, it.y1, it.x2, it.y2) }

/**
 * Fresh words fade in the draw phase (plan 09 §8.3, plan 08 §5.1 step 5). The text draws fully; for each fresh run,
 * the glyph path of its range is drawn with `DstOut` at alpha `1 − EaseOutCubic(age / 250 ms)`, which lowers the
 * text's own alpha on any background. Spans never change, so a fade frame never re-lays out the paragraph. The
 * offscreen layer exists only while runs are fading; the strategy is read in the layer lambda (no recomposition).
 *
 * Issue #175: a block over [FADE_MAX_LINES] lines and [FADE_MAX_CHARS] characters draws its words as they are. The
 * layer is as large as the block, and its cost on every fading frame is what made long replies stutter; chunked
 * replies stay under both, so the fade is kept wherever it is cheap.
 */
public fun Modifier.kitFreshFade(layout: () -> TextLayoutResult?, state: RevealState): Modifier =
    graphicsLayer {
        val fading = state.runs.isNotEmpty() && layout()?.let { tooTallToFade(it) } != true
        compositingStrategy = if (fading) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithCache {
        val path = Path()
        onDrawWithContent {
            drawContent()
            val tl = layout() ?: return@onDrawWithContent
            // Without the layer, DstOut would cut through what is behind the text too.
            if (tooTallToFade(tl)) return@onDrawWithContent
            val now = state.frameNanos // read here = draw-only invalidation
            for (r in state.runs) {
                val age = ((now - r.bornNanos).toFloat() / RevealPace.FADE_NS).coerceIn(0f, 1f)
                val hide = 1f - EaseOutCubic.transform(age)
                if (hide <= 0f) continue
                val end = r.end.coerceAtMost(tl.layoutInput.text.length)
                if (r.start >= end) continue
                path.reset()
                path.addPath(tl.getPathForRange(r.start, end))
                drawPath(path, Color.Black, alpha = hide, blendMode = BlendMode.DstOut)
            }
        }
    }

/** Issue #175: about the 16-line chunk of a reply at phone width. */
internal const val FADE_MAX_LINES: Int = 16
internal const val FADE_MAX_CHARS: Int = 1_600

private fun tooTallToFade(tl: TextLayoutResult): Boolean =
    tl.lineCount > FADE_MAX_LINES && tl.layoutInput.text.length > FADE_MAX_CHARS

/**
 * How far the newest fresh word has faded in, 0..1 (1 when no word is fading). The stream caret follows this so it
 * never stands out at full strength ahead of the words still fading in (B-089). Read in the draw phase only.
 */
internal fun RevealState.newestWordVisibility(): Float {
    val now = frameNanos
    val newest = runs.maxByOrNull { it.end } ?: return 1f
    val age = ((now - newest.bornNanos).toFloat() / RevealPace.FADE_NS).coerceIn(0f, 1f)
    return EaseOutCubic.transform(age)
}

/**
 * Smooth growth of the live block (plan 08 §5.1 step 6; plan 09 §8.4 names `animateContentSize`, whose fallback this
 * is — 08 is more precise: growth only, a shrink is taken at once, velocity carries when the next line lands).
 * The height is clamped to the content height plus a 4 dp descender allowance; pair with clipToBounds.
 */
public fun Modifier.growOnly(enabled: Boolean): Modifier = this then GrowOnlyElement(enabled)

private data class GrowOnlyElement(val enabled: Boolean) : ModifierNodeElement<GrowOnlyNode>() {
    override fun create(): GrowOnlyNode = GrowOnlyNode(enabled)

    override fun update(node: GrowOnlyNode) {
        node.enabled = enabled
    }
}

private class GrowOnlyNode(var enabled: Boolean) : Modifier.Node(), LayoutModifierNode {
    private var height: Animatable<Float, AnimationVector1D>? = null

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        val target = placeable.height.toFloat()
        val anim = height ?: Animatable(target).also { height = it }
        // Issue #175: a growth of many lines at once (a long block loaded or landing in one piece) is taken at once.
        // Gliding over hundreds of dp changes the row's height on every frame, and the transcript list measures its
        // rows again on each of them.
        val snap = !enabled || target < anim.targetValue || target - anim.value > MAX_GLIDE.toPx()
        when {
            snap ->
                if (anim.targetValue != target || anim.value != target) {
                    coroutineScope.launch { anim.snapTo(target) }
                }
            target > anim.targetValue ->
                // replyGrow: ζ = 1, stiffness 700 (≈ 210 ms a line; 06 §4.8 token, Flutter KitMotion.replyGrow).
                coroutineScope.launch { anim.animateTo(target, spring(dampingRatio = 1f, stiffness = 700f)) }
        }
        val shown =
            if (snap) placeable.height
            else (anim.value + DESCENDER.toPx()).roundToInt().coerceAtMost(placeable.height)
        return layout(placeable.width, shown) { placeable.place(0, 0) }
    }

    private companion object {
        val DESCENDER = 4.dp

        /** About five lines of reply text: a growth over it is not glided (owner decision #25 covers a line or two). */
        val MAX_GLIDE = 120.dp
    }
}
