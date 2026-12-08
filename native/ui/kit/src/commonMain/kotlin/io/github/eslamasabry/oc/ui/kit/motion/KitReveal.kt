package io.github.eslamasabry.oc.ui.kit.motion

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize

/**
 * A part that comes and goes (Dart `KitReveal`; plan 08 §5.15): it unfolds and fades in over STANDARD and folds out
 * over QUICK (leaving is quicker). The **only** layout animation the kit allows (MOT-5); never inside a scrolling list's
 * item (rule R5). The leaving child ignores touches and is hidden from TalkBack. A part composed visible shows at once.
 *
 * [from] is the edge the content is pinned to while the height grows: [Alignment.Bottom] (the default) uncovers the
 * content's end first; [Alignment.Top] keeps its start in place and uncovers its end last, so a part at the end moves
 * with the reveal frame by frame instead of snapping whole in the spring's first steps (B-KIT-566, KitDetailsFold).
 *
 * States: shown, hidden, unfolding, folding
 * Text: none (content decides)
 * Cap: none
 * Motion: height on the Spatial spring in, SpatialFast out; fade STANDARD in, QUICK out; Calm = same; Off = instant
 * (class Fold)
 * Replaces: KitReveal (lib/ui/kit/motion/kit_reveal.dart)
 */
@Composable
public fun KitReveal(
    visible: Boolean,
    modifier: Modifier = Modifier,
    from: Alignment.Vertical = Alignment.Bottom,
    content: @Composable () -> Unit,
) {
    if (KitMotion.state.reduced) {
        if (visible) Box(modifier) { content() }
        return
    }
    val specs = KitMotion.specs
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        // Height on the spatial springs (interruptible: a part closed mid-unfold turns around with its speed), fades
        // on the timed paces.
        enter =
            expandVertically(specs.spatial<IntSize>(), expandFrom = from) + fadeIn(specs.pace(KitPace.Standard)),
        exit =
            shrinkVertically(specs.spatialFast<IntSize>(), shrinkTowards = from) + fadeOut(specs.pace(KitPace.Quick)),
        label = "kit.reveal",
    ) {
        Box(Modifier.kitLeaving(transition.targetState == EnterExitState.PostExit)) { content() }
    }
}
