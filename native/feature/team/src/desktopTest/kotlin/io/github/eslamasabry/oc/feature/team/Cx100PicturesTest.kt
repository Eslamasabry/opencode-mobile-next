package io.github.eslamasabry.oc.feature.team

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.engine.team.TeamPhase
import io.github.eslamasabry.oc.feature.team.presentation.BoardColumn
import io.github.eslamasabry.oc.feature.team.presentation.FilterChoice
import io.github.eslamasabry.oc.feature.team.presentation.TeamBoardActions
import io.github.eslamasabry.oc.feature.team.presentation.TeamBoardUi
import io.github.eslamasabry.oc.feature.team.ui.TeamBoardScreen
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.input.KitSecretSink
import io.github.eslamasabry.oc.ui.kit.input.LocalKitSecretSink
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import kotlinx.collections.immutable.persistentListOf
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/** CX-100 pictures at 360 dp to compare: the board while it loads, while the team is off, and with an emptied lane. */
@OptIn(ExperimentalTestApi::class)
class Cx100PicturesTest {
    private class Quiet : TeamBoardActions {
        override fun back() = Unit

        override fun showGraph(graph: Boolean) = Unit

        override fun filterMilestone(id: String?) = Unit

        override fun filterRepo(id: String?) = Unit

        override fun filterServer(id: String?) = Unit

        override fun selectColumn(column: BoardColumn) = Unit
    }

    @Composable
    private fun Board(state: TeamBoardUi) {
        CompositionLocalProvider(LocalKitSecretSink provides KitSecretSink {}) {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance = KitAppearance(motion = MotionLevel.Off),
                localeTag = "en",
                stillFrame = true,
            ) {
                Box(Modifier.width(360.dp).height(800.dp)) { TeamBoardScreen(state, Quiet()) }
            }
        }
    }

    @Test
    fun `B-CX100-030 picture the board while it loads`() = runComposeUiTest {
        setContent { Board(TeamBoardUi(phase = TeamPhase.Loading)) }
        waitForIdle()
        savePicture("board-loading")
    }

    @Test
    fun `B-CX100-031 picture the board while the team is not answering`() = runComposeUiTest {
        setContent { Board(TeamBoardUi(phase = TeamPhase.PhoneOff)) }
        waitForIdle()
        savePicture("board-off")
    }

    @Test
    fun `B-CX100-032 picture a lane the filters emptied`() = runComposeUiTest {
        val filtered =
            TeamBoardUi(
                phase = TeamPhase.Ready,
                projectName = "Shop",
                milestones = persistentListOf(FilterChoice("m1", "Pay")),
                repos = persistentListOf(FilterChoice("r1", "web")),
                milestone = "m1",
                repo = "r1",
                column = BoardColumn.Working,
            )
        setContent { Board(filtered) }
        waitForIdle()
        savePicture("board-empty-lane")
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
