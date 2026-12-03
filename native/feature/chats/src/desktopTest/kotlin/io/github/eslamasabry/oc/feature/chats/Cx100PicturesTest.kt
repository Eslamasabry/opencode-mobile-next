package io.github.eslamasabry.oc.feature.chats

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.feature.chats.presentation.AllConversationsUi
import io.github.eslamasabry.oc.feature.chats.presentation.AllPhase
import io.github.eslamasabry.oc.feature.chats.presentation.AllRowUi
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsAllActions
import io.github.eslamasabry.oc.feature.chats.presentation.RowTitle
import io.github.eslamasabry.oc.feature.chats.ui.ChatsAllScreen
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import kotlinx.collections.immutable.persistentListOf
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/** CX-100 picture at 360 dp to compare: select mode's bottom acts, Archive and Delete apart. */
@OptIn(ExperimentalTestApi::class)
class Cx100PicturesTest {
    private class Quiet : ChatsAllActions {
        override fun back() = Unit

        override fun search(query: String) = Unit

        override fun toggleRunning() = Unit

        override fun toggleArchived() = Unit

        override fun chooseProject(directory: String) = Unit

        override fun clearFilters() = Unit

        override fun tapRow(key: String) = Unit

        override fun startSelecting(key: String?) = Unit

        override fun stopSelecting() = Unit

        override fun rename(key: String) = Unit

        override fun renameSelected() = Unit

        override fun finishRename(title: String?) = Unit

        override fun delete(key: String) = Unit

        override fun deleteSelected() = Unit

        override fun undoDelete() = Unit

        override fun commitDelete() = Unit

        override fun archive(key: String) = Unit

        override fun archiveSelected() = Unit

        override fun loadMore() = Unit

        override fun retry() = Unit

        override fun dismissProblem() = Unit

        override fun openServers() = Unit
    }

    private fun row(id: String, title: String, selected: Boolean = false) =
        AllRowUi(
            key = "p1/$id",
            ref = ConversationRef(ProfileId("p1"), SessionId(id)),
            title = RowTitle.Text(title),
            project = "api",
            server = null,
            running = false,
            archived = false,
            selected = selected,
        )

    @Test
    fun `B-CX100-050 picture select mode's bottom acts`() = kitUiTest(360, 800) {
        val selecting =
            AllConversationsUi(
                phase = AllPhase.List,
                rows =
                    persistentListOf(
                        row("a", "Fix the reconnect loop", selected = true),
                        row("b", "Theme packs", selected = true),
                    ),
                selecting = true,
                selectedCount = 2,
                archiveAvailable = true,
            )
        setContent { Themed { ChatsAllScreen(selecting, Quiet()) } }
        waitForIdle()
        savePicture("chats-select-bottom")
    }

    /** The screen as the test left it, for a person to compare (build/renders, pulled after the check run). */
    private fun ComposeUiTest.savePicture(name: String) {
        val file = File("build/renders/cx100-$name-$STAGE.png").apply { parentFile.mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    private companion object {
        /** Which side of the CX-100 change these pictures show ("before" only for the run on the old screens). */
        const val STAGE = "after"
    }
}
