package io.github.eslamasabry.oc.feature.preview.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import io.github.eslamasabry.oc.feature.preview.presentation.DevPreviewActions
import io.github.eslamasabry.oc.feature.preview.presentation.DevPreviewUi
import io.github.eslamasabry.oc.feature.preview.presentation.PagePhase
import io.github.eslamasabry.oc.ui.kit.content.image.KitImageMarkup
import io.github.eslamasabry.oc.ui.kit.foundation.KitLineAction
import io.github.eslamasabry.oc.ui.kit.frame.LocalKitHeaderCapsule
import io.github.eslamasabry.oc.ui.kit.modal.KitBackGuard
import io.github.eslamasabry.oc.ui.kit.modal.KitMenuItem
import io.github.eslamasabry.oc.ui.kit.state.KitNotice
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.devPreviewDraw
import io.github.eslamasabry.oc.ui.words.res.devPreviewDrawAttached
import io.github.eslamasabry.oc.ui.words.res.devPreviewDrawRemove
import io.github.eslamasabry.oc.ui.words.res.devPreviewPortTitle
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** True when the preview menu should offer "Draw on this page". */
internal fun canOfferPreviewDraw(
    showing: Boolean,
    state: DevPreviewUi,
    slot: WebPreviewSlot,
): Boolean =
    showing &&
        state.phase == PagePhase.Ready &&
        state.canDraw &&
        slot.encodePng != null &&
        !state.asking

/** Menu action that captures the visible preview page and opens markup. */
@Composable
internal fun previewDrawMenuItem(
    showing: Boolean,
    state: DevPreviewUi,
    slot: WebPreviewSlot,
    handle: WebPreviewHandle,
    actions: DevPreviewActions,
): KitMenuItem? {
    val scope = rememberCoroutineScope()
    val label = stringResource(Res.string.devPreviewDraw)
    if (!canOfferPreviewDraw(showing, state, slot)) return null
    return KitMenuItem(
        label = label,
        onSelect = {
            actions.menu(false)
            scope.launch { actions.pictureTaken(handle.capture()) }
        },
    )
}

/** Shows the attached marked-up picture notice above the ask field. */
@Composable
internal fun PreviewAttachedNotice(state: DevPreviewUi, actions: DevPreviewActions) {
    if (state.attached == null) return
    val remove =
        if (state.asking) null
        else KitLineAction(stringResource(Res.string.devPreviewDrawRemove), actions::removePicture)
    KitNotice(message = stringResource(Res.string.devPreviewDrawAttached), dismiss = remove)
}

/** Draws the full-screen markup editor over the preview without tearing down the web page. */
@Composable
internal fun PreviewMarkupOverlay(
    state: DevPreviewUi,
    actions: DevPreviewActions,
    slot: WebPreviewSlot,
) {
    val picture = state.markup
    val encoder = slot.encodePng
    val active = picture != null && encoder != null
    KitBackGuard(enabled = active) { actions.pictureDrawn(null) }
    if (active) {
        CompositionLocalProvider(LocalKitHeaderCapsule provides true) {
            KitImageMarkup(
                bytes = picture.bytes,
                name = stringResource(Res.string.devPreviewPortTitle, state.port.toString()),
                onResult = { actions.pictureDrawn(it?.bytes) },
                encodePng = encoder,
                modifier = Modifier.fillMaxSize(),
                canSend = false,
            )
        }
    }
}
