package io.github.eslamasabry.oc.feature.agents

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.common.text.PhoneSizes
import io.github.eslamasabry.oc.feature.agents.hub.AgentComputer
import io.github.eslamasabry.oc.feature.agents.hub.AgentComputers
import io.github.eslamasabry.oc.feature.agents.hub.AgentsPresenter
import io.github.eslamasabry.oc.feature.agents.hub.AgentsUi
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentRemoval
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentRemovalIssue
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentRow
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentStatus
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgents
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
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher

/**
 * Issue #177, on the real Agents screen driven by the real presenter: from the confirm until the phone answers the
 * page says "Removing Codex…", and the answer names the agent. Refusals, the dialog and who is removable stay as they
 * were; Claude Code is never offered for removal.
 */
@OptIn(ExperimentalTestApi::class)
class AgentRemovalFlowTest {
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

    private class Computers : AgentComputers {
        override val computers = MutableStateFlow<ImmutableList<AgentComputer>>(persistentListOf())

        override suspend fun check(address: String, password: String, folder: String) =
            Outcome.Failed(Failure.TimedOut())

        override suspend fun add(name: String, address: String, password: String, folder: String) =
            Outcome.Failed(Failure.TimedOut())

        override suspend fun agents(id: ProfileId): Outcome<ImmutableList<String>> =
            Outcome.Failed(Failure.TimedOut())

        override suspend fun newConversation(id: ProfileId): Outcome<ConversationRef> =
            Outcome.Failed(Failure.TimedOut())
    }

    /**
     * A phone whose removal waits for the answer the test gives it through [answer]. A removal that happened leaves the
     * agent's row as the real phone's re-read does (AppPhoneAgents rereadLocked): listed, no longer installed.
     */
    private class Phone(vararg rows: PhoneAgentRow) : PhoneAgents {
        override val state =
            MutableStateFlow(
                PhoneAgentsState(available = true, agents = persistentListOf(*rows), owner = ProfileId("owner"))
            )
        val answer = CompletableDeferred<Outcome<PhoneAgentRemoval>>()
        val removals = mutableListOf<String>()

        override suspend fun refresh(): Outcome<Unit> = Unit.ok()

        override suspend fun remove(id: String): Outcome<PhoneAgentRemoval> {
            removals += id
            val result = answer.await()
            if ((result as? Outcome.Ok)?.value is PhoneAgentRemoval.Removed)
                state.value =
                    state.value.copy(
                        agents =
                            state.value.agents
                                .map {
                                    if (it.id == id)
                                        it.copy(
                                            status = PhoneAgentStatus.NotInstalled,
                                            removable = false,
                                            installable = true,
                                            supportedInstallation = true,
                                        )
                                    else it
                                }
                                .toPersistentList()
                    )
            return result
        }
    }

    private val codex = PhoneAgentRow("codex", "Codex", PhoneAgentStatus.Ready, removable = true)
    private val claude = PhoneAgentRow("claude", "Claude Code", PhoneAgentStatus.Ready, removable = false)

    private fun presenter(phone: Phone): AgentsPresenter =
        AgentsPresenter(
            CoroutineScope(UnconfinedTestDispatcher()),
            Computers(),
            phone,
            onBack = {},
            openChat = {},
            openSignIn = { _, _ -> },
        )

    @Composable
    private fun Screen(presenter: AgentsPresenter) {
        CompositionLocalProvider(LocalKitSecretSink provides KitSecretSink {}) {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance = KitAppearance(motion = MotionLevel.Off),
                localeTag = "en",
                stillFrame = true,
            ) {
                Box(Modifier.width(412.dp)) { AgentsScreen(presenter.state.collectAsState().value, presenter) }
            }
        }
    }

    /** Opens the review for Codex on the real screen and presses its Remove Codex. */
    private fun ComposeUiTest.confirmCodexRemoval(presenter: AgentsPresenter) {
        runOnIdle { presenter.requestRemoval("codex") }
        onNodeWithText("Remove Codex from this phone?").assertExists()
        onNode(hasText("Remove Codex") and hasClickAction()).performClick()
        waitForIdle()
    }

    @Test
    fun `B-LINUX-139 confirming a removal shows Removing Codex until the phone answers`() = runComposeUiTest {
        val phone = Phone(codex)
        val presenter = presenter(phone)
        setContent { Screen(presenter) }
        confirmCodexRemoval(presenter)
        assertEquals(listOf("codex"), phone.removals)
        onNodeWithText("Removing Codex…").assertExists()
        phone.answer.complete(PhoneAgentRemoval.Removed(101_982_208L).ok())
        waitForIdle()
        onNodeWithText("Removing Codex…").assertDoesNotExist()
    }

    @Test
    fun `B-LINUX-188 a finished removal names the agent and the freed size`() = runComposeUiTest {
        val phone = Phone(codex)
        val presenter = presenter(phone)
        setContent { Screen(presenter) }
        confirmCodexRemoval(presenter)
        phone.answer.complete(PhoneAgentRemoval.Removed(101_982_208L).ok())
        waitForIdle()
        onNodeWithText("Codex removed. Freed ${PhoneSizes.text(101_982_208L)}.").assertExists()
    }

    @Test
    fun `B-LINUX-188 an already absent agent says it is already removed`() = runComposeUiTest {
        val phone = Phone(codex)
        val presenter = presenter(phone)
        setContent { Screen(presenter) }
        confirmCodexRemoval(presenter)
        phone.answer.complete(PhoneAgentRemoval.Removed(0L).ok())
        waitForIdle()
        onNodeWithText("Codex is already removed.").assertExists()
        onNodeWithText("Freed", substring = true).assertDoesNotExist()
    }

    @Test
    fun `B-LINUX-139 Cancel in the dialog removes nothing`() = runComposeUiTest {
        val phone = Phone(codex)
        val presenter = presenter(phone)
        setContent { Screen(presenter) }
        runOnIdle { presenter.requestRemoval("codex") }
        onNodeWithText("Remove Codex from this phone?").assertExists()
        onNode(hasText("Cancel") and hasClickAction()).performClick()
        waitForIdle()
        assertEquals(emptyList<String>(), phone.removals)
    }

    @Test
    fun `B-LINUX-139 a busy phone keeps its refusal words and no Removing line`() = runComposeUiTest {
        val phone = Phone(codex)
        val presenter = presenter(phone)
        setContent { Screen(presenter) }
        confirmCodexRemoval(presenter)
        phone.answer.complete(PhoneAgentRemoval.Refused(PhoneAgentRemovalIssue.Busy).ok())
        waitForIdle()
        onNodeWithText("The agent or another phone setup is running. Stop it, then try again.").assertExists()
        onNodeWithText("Removing Codex…").assertDoesNotExist()
    }

    @Test
    fun `B-LINUX-139 a removal the phone could not run keeps its failure words`() = runComposeUiTest {
        val phone = Phone(codex)
        val presenter = presenter(phone)
        setContent { Screen(presenter) }
        confirmCodexRemoval(presenter)
        phone.answer.complete(Outcome.Failed(Failure.TimedOut()))
        waitForIdle()
        onNodeWithText("Phone agent files could not be read or removed. Refresh and try again.").assertExists()
    }

    /**
     * Pictures for review (360 dp, text 1.0 and 1.3), written to build/renders/. BEFORE: what the page showed until
     * now (nothing while removing, then the unnamed words). AFTER: the real presenter's Removing and Removed states.
     */
    @Test
    fun `B-LINUX-188 pictures of the removal words at 360 dp`() {
        val out = File("build/renders").apply { mkdirs() }
        for ((scale, tag) in listOf(1f to "t10", 1.3f to "t13")) {
            picture(File(out, "177-before-removing-$tag.png"), scale) {
                val shown = AgentsUi(phone = phoneState(), busy = true)
                setContent { Frame(scale) { AgentsScreen(shown, AgentsBentoTest.Recorder()) } }
            }
            picture(File(out, "177-before-removed-$tag.png"), scale) {
                val shown = AgentsUi(phone = phoneState(), removal = PhoneAgentRemoval.Removed(101_982_208L))
                setContent { Frame(scale) { AgentsScreen(shown, AgentsBentoTest.Recorder()) } }
            }
            val phone = Phone(codex)
            val presenter = presenter(phone)
            picture(File(out, "177-after-removing-$tag.png"), scale) {
                setContent { Frame(scale) { AgentsScreen(presenter.state.collectAsState().value, presenter) } }
                confirmCodexRemoval(presenter)
            }
            phone.answer.complete(PhoneAgentRemoval.Removed(101_982_208L).ok())
            picture(File(out, "177-after-removed-$tag.png"), scale) {
                setContent { Frame(scale) { AgentsScreen(presenter.state.collectAsState().value, presenter) } }
            }
        }
    }

    private fun phoneState() =
        PhoneAgentsState(available = true, agents = persistentListOf(codex), owner = ProfileId("owner"))

    @Composable
    private fun Frame(scale: Float, content: @Composable () -> Unit) {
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
                Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) { content() }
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
        const val WIDTH_DP = 360
        const val HEIGHT_DP = 760
        const val PICTURE_DENSITY = 2f
    }

    @Test
    fun `B-LINUX-139 Claude Code's sheet offers no removal`() = runComposeUiTest {
        val presenter = presenter(Phone(codex, claude))
        setContent { Screen(presenter) }
        runOnIdle { presenter.openAgent("claude") }
        waitForIdle()
        onNodeWithText("Remove Claude Code").assertDoesNotExist()
    }
}
