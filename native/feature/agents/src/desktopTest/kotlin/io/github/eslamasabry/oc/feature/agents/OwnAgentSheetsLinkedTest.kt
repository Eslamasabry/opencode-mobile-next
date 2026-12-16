package io.github.eslamasabry.oc.feature.agents

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.feature.agents.hub.AgentsActions
import io.github.eslamasabry.oc.feature.agents.hub.AgentsHubControlsUi
import io.github.eslamasabry.oc.feature.agents.hub.AgentsUi
import io.github.eslamasabry.oc.feature.agents.hub.OwnAgentActions
import io.github.eslamasabry.oc.feature.agents.hub.OwnAgentView
import io.github.eslamasabry.oc.feature.agents.hub.OwnAgentsUi
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentRow
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentStatus
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentsState
import io.github.eslamasabry.oc.feature.agents.ui.AgentsScreen
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.input.KitSecretSink
import io.github.eslamasabry.oc.ui.kit.input.LocalKitSecretSink
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf

/**
 * AUTH-05 on the real Agents page: a profile linked to another agent home cannot add, install, check or remove its own
 * agents here (the helper reads the other profile's), so the own-agent sheet says why in one sentence with only Close,
 * and the page lists none of the agents the profile saved before. Found by visible text; fake values only.
 */
@OptIn(ExperimentalTestApi::class)
class OwnAgentSheetsLinkedTest {
    private var previousLocale: Locale = Locale.getDefault()

    @BeforeTest
    fun localeBefore() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
    }

    @AfterTest
    fun localeAfter() {
        Locale.setDefault(previousLocale)
    }

    private class Recorder : AgentsActions, OwnAgentActions {
        val calls = mutableListOf<String>()

        override fun back() = Unit
        override fun startAdding() = Unit
        override fun cancelAdding() = Unit
        override fun edited() = Unit
        override fun check(address: String, password: String, folder: String) = Unit
        override fun add(name: String, address: String, password: String, folder: String) = Unit
        override fun readAgents(id: ProfileId) = Unit
        override fun newConversation(id: ProfileId) = Unit
        override fun refreshPhone() = Unit
        override fun requestRemoval(id: String) = Unit
        override fun cancelRemoval() = Unit
        override fun confirmRemoval() = Unit
        override fun closeAgent() { calls += "close-agent" }

        override fun addOwnAgent() { calls += "add" }
        override fun editOwnAgent(id: String) { calls += "edit:$id" }
        override fun closeOwnAgent() { calls += "close" }
        override fun editedOwnAgent() = Unit
        override fun saveOwnAgent(name: String, start: String, install: String, env: List<Pair<String, String>>) {
            calls += "save"
        }
        override fun checkOwnAgent() { calls += "check" }
        override fun installOwnAgent() { calls += "install" }
        override fun removeOwnAgent() { calls += "remove" }
    }

    private val claude = PhoneAgentRow("claude", "Claude Code", PhoneAgentStatus.Ready)

    private val bAgent =
        OwnAgentView("own-b-agent", "B agent", "b-agent --acp", "npm i -g b-agent", persistentListOf("B_KEY"))

    private fun page() = AgentsUi(phone = PhoneAgentsState(available = true, agents = persistentListOf(claude)))

    /**
     * The own-agent sheet open. Before AUTH-05 a linked profile read as unlinked: B's saved agent with Save, Check,
     * Install and Remove. After it, the sheet opened from "Add your own agent" on a linked profile.
     */
    private fun ownAgents(linked: Boolean) =
        if (linked) OwnAgentsUi(available = true, sheetOpen = true, linked = true)
        else OwnAgentsUi(available = true, agents = persistentListOf(bAgent), sheetOpen = true, editingId = bAgent.id)

    @Test
    fun `B-AUTH-05-003 a linked profile's own-agent sheet says why in one sentence and offers only Close`() =
        runComposeUiTest {
            val actions = Recorder()
            setContent {
                Frame(1f, 412) {
                    AgentsScreen(
                        page(),
                        actions,
                        AgentsHubControlsUi(ownAgents = ownAgents(true)),
                        null,
                        ownAgentActions = actions,
                    )
                }
            }
            onNodeWithText(SHARED).assertExists()
            for (gone in listOf("Save agent", "Check B agent", "Install B agent", "Remove B agent", "Name", "B agent"))
                onNodeWithText(gone).assertDoesNotExist()
            onAllNodesWithText("Close").onFirst().performClick()
            waitForIdle()
            assertEquals(listOf("close"), actions.calls.filter { it != "close-agent" })
        }

    /**
     * Pictures for review (360 dp, text 1.0 and 1.3), written to build/renders/. BEFORE: the sheet a linked profile
     * showed until now (B's saved agent with Save, Check, Install and Remove). AFTER: the shared-profile sentence.
     */
    @Test
    fun `B-AUTH-05-005 pictures of the linked profile's own-agent sheet at 360 dp`() {
        val out = File("build/renders").apply { mkdirs() }
        for ((scale, tag) in listOf(1f to "t10", 1.3f to "t13")) {
            for ((linked, stage) in listOf(false to "before", true to "after")) {
                picture(File(out, "auth05-$stage-linked-agent-sheet-$tag.png"), scale) {
                    val actions = Recorder()
                    val controls = AgentsHubControlsUi(ownAgents = ownAgents(linked))
                    setContent {
                        Frame(scale, WIDTH_DP) {
                            AgentsScreen(page(), actions, controls, null, ownAgentActions = actions)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Frame(scale: Float, width: Int, content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalDensity provides Density(PICTURE_DENSITY, scale),
            LocalKitSecretSink provides KitSecretSink {},
        ) {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance = KitAppearance(motion = MotionLevel.Off),
                localeTag = "en",
                stillFrame = true,
            ) {
                Box(Modifier.width(width.dp).fillMaxSize().background(LocalKitColors.current.ground)) { content() }
            }
        }
    }

    private fun picture(file: File, scale: Float, scene: ComposeUiTest.() -> Unit) {
        runDesktopComposeUiTest((WIDTH_DP * PICTURE_DENSITY).toInt(), (HEIGHT_DP * PICTURE_DENSITY).toInt()) {
            scene()
            waitForIdle()
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", file)
        }
        assertTrue(file.isFile, "expected picture ${file.name} at text $scale")
    }

    private companion object {
        const val SHARED =
            "This profile shares its phone agents with another profile, so its own agents are added there."
        const val WIDTH_DP = 360
        const val HEIGHT_DP = 760
        const val PICTURE_DENSITY = 2f
    }
}
