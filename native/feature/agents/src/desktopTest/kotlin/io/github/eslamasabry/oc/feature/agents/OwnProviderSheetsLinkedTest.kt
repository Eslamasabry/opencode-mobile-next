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
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.feature.agents.hub.AgentsActions
import io.github.eslamasabry.oc.feature.agents.hub.AgentsHubControlsUi
import io.github.eslamasabry.oc.feature.agents.hub.AgentsUi
import io.github.eslamasabry.oc.feature.agents.hub.OwnProviderActions
import io.github.eslamasabry.oc.feature.agents.hub.OwnProviderUi
import io.github.eslamasabry.oc.feature.agents.hub.OwnProviderView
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
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf

/**
 * AUTH-04 on the real Agents page: a profile linked to another agent home cannot change Claude Code's provider here,
 * so its sheet says why in one sentence instead of offering Save and Stop, and shows no saved endpoint. Found by
 * visible text; fake values only.
 */
@OptIn(ExperimentalTestApi::class)
class OwnProviderSheetsLinkedTest {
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

    private class Recorder : AgentsActions, OwnProviderActions {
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

        override fun openOwnProvider(agent: String) { calls += "own:$agent" }
        override fun closeOwnProvider() { calls += "own-close" }
        override fun editedOwnProvider() = Unit
        override fun saveOwnProvider(agent: String, endpoint: String, key: String, model: String) {
            calls += "save:$agent"
        }
        override fun removeOwnProvider(agent: String) { calls += "remove:$agent" }
        override fun openAgentsHelp() { calls += "help" }
        override fun closeAgentsHelp() { calls += "help-close" }
    }

    private val claude = PhoneAgentRow("claude", "Claude Code", PhoneAgentStatus.SignInNeeded, signInAvailable = true)

    private fun page() = AgentsUi(phone = PhoneAgentsState(available = true, agents = persistentListOf(claude)))

    /** The sheet open for Claude Code. Before AUTH-04 a linked profile read as unlinked, with B's saved provider. */
    private fun own(linked: Boolean) =
        OwnProviderUi(
            available = true,
            supported = persistentSetOf("claude"),
            saved =
                if (linked) persistentMapOf()
                else persistentMapOf("claude" to OwnProviderView("https://b.example.test", "b-model")),
            editing = "claude",
            linked = linked,
        )

    @Test
    fun `B-AUTH-04-003 a linked profile's sheet says why in one sentence and offers no save or stop`() =
        runComposeUiTest {
            val actions = Recorder()
            setContent {
                Frame(1f, 412) {
                    AgentsScreen(page(), actions, AgentsHubControlsUi(own = own(true)), null, ownActions = actions)
                }
            }
            onNodeWithText(SHARED).assertExists()
            onNodeWithText("Save provider for Claude Code").assertDoesNotExist()
            onNodeWithText("Stop using your own provider for Claude Code").assertDoesNotExist()
            onNodeWithText("Endpoint").assertDoesNotExist()
            onNodeWithText("https://b.example.test").assertDoesNotExist()
            assertTrue(actions.calls.none { it.startsWith("save:") || it.startsWith("remove:") })
        }

    /**
     * Pictures for review (360 dp, text 1.0 and 1.3), written to build/renders/. BEFORE: the sheet a linked profile
     * showed until now (B's saved endpoint with Save and Stop). AFTER: the shared-profile sentence.
     */
    @Test
    fun `B-AUTH-04-005 pictures of the linked profile's provider sheet at 360 dp`() {
        val out = File("build/renders").apply { mkdirs() }
        for ((scale, tag) in listOf(1f to "t10", 1.3f to "t13")) {
            for ((linked, stage) in listOf(false to "before", true to "after")) {
                picture(File(out, "auth04-$stage-linked-sheet-$tag.png"), scale) {
                    val actions = Recorder()
                    val controls = AgentsHubControlsUi(own = own(linked))
                    setContent {
                        Frame(scale, WIDTH_DP) { AgentsScreen(page(), actions, controls, null, ownActions = actions) }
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
            "This profile shares its phone agents with another profile, so its own provider is set there."
        const val WIDTH_DP = 360
        const val HEIGHT_DP = 760
        const val PICTURE_DENSITY = 2f
    }
}
