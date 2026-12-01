package io.github.eslamasabry.oc.feature.chats.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsListSourceUi
import io.github.eslamasabry.oc.feature.chats.presentation.listSourceFailureDetails
import io.github.eslamasabry.oc.ui.kit.state.KitDetailsFold
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.kitCopyAll
import io.github.eslamasabry.oc.ui.words.res.kitDetails
import org.jetbrains.compose.resources.stringResource

/** Why the phone agents' conversations did not load, raw under Details with Copy all (B-638). */
@Composable
internal fun AgentsFailureFold(source: ChatsListSourceUi) {
    val reason = remember(source.failure) { listSourceFailureDetails(source.failure) }
    KitDetailsFold(
        label = stringResource(Res.string.kitDetails),
        copyLabel = stringResource(Res.string.kitCopyAll),
        text = reason,
    )
}
