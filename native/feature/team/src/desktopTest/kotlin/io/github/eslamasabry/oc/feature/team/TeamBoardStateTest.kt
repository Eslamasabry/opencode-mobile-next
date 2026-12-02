package io.github.eslamasabry.oc.feature.team

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * CX-100: the board says what is happening (loading, off, with Try again) and a filter that empties a lane can be
 * cleared in one tap.
 */
@OptIn(ExperimentalTestApi::class)
class TeamBoardStateTest {
    private class Recorder : TeamBoardActions {
        val calls = mutableListOf<String>()

        override fun back() {
            calls += "back"
        }

        override fun showGraph(graph: Boolean) {
            calls += "graph $graph"
        }

        override fun filterMilestone(id: String?) {
            calls += "milestone $id"
        }

        override fun filterRepo(id: String?) {
            calls += "repo $id"
        }

        override fun filterServer(id: String?) {
            calls += "server $id"
        }

        override fun selectColumn(column: BoardColumn) {
            calls += "column $column"
        }

        override fun retry() {
            calls += "retry"
        }
    }

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalKitSecretSink provides KitSecretSink {}) {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance = KitAppearance(motion = MotionLevel.Off),
                localeTag = "en",
                stillFrame = true,
            ) {
                Box(Modifier.width(360.dp).height(800.dp).testTag("board-frame")) { content() }
            }
        }
    }

    @Test
    fun `B-CX100-010 while the board loads it shows placeholder rows, not a blank page`() = runComposeUiTest {
        setContent { Themed { TeamBoardScreen(TeamBoardUi(phase = TeamPhase.Loading), Recorder()) } }
        onNodeWithTag("kit-skeleton-rows").assertExists()
    }

    @Test
    fun `B-CX100-011 a team that is not answering says it is off, not Select a project`() = runComposeUiTest {
        setContent { Themed { TeamBoardScreen(TeamBoardUi(phase = TeamPhase.PhoneOff), Recorder()) } }
        onNodeWithText("AI Team is off").assertExists()
        onNodeWithText("Select a project").assertDoesNotExist()
    }

    @Test
    fun `B-CX100-013 a team that is not answering offers Try again on the board`() = runComposeUiTest {
        val actions = Recorder()
        setContent { Themed { TeamBoardScreen(TeamBoardUi(phase = TeamPhase.PhoneOff), actions) } }
        onNodeWithText("Try again").performClick()
        assertEquals(listOf("retry"), actions.calls)
    }

    @Test
    fun `B-CX100-012 a filter that empties the lane is cleared in one tap`() = runComposeUiTest {
        val actions = Recorder()
        val state =
            TeamBoardUi(
                phase = TeamPhase.Ready,
                projectName = "Shop",
                milestones = persistentListOf(FilterChoice("m1", "Pay")),
                repos = persistentListOf(FilterChoice("r1", "web")),
                milestone = "m1",
                repo = "r1",
                column = BoardColumn.Working,
            )
        setContent { Themed { TeamBoardScreen(state, actions) } }
        onAllNodesWithText("No tasks in this view.").onFirst().assertExists()
        // The paged board also composes the lanes beside the shown one: tap the button of the lane in the middle.
        val clears = onAllNodesWithText("Clear filters")
        val middle = onNodeWithTag("board-frame").fetchSemanticsNode().boundsInRoot.center.x
        val shown =
            clears.fetchSemanticsNodes().indices.minBy { i ->
                abs(clears[i].fetchSemanticsNode().boundsInRoot.center.x - middle)
            }
        clears[shown].performClick()
        assertEquals(listOf("milestone null", "repo null"), actions.calls)
    }
}
