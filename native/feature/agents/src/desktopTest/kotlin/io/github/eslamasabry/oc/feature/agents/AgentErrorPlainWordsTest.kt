package io.github.eslamasabry.oc.feature.agents

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Redacted
import io.github.eslamasabry.oc.core.common.RedactorApi
import io.github.eslamasabry.oc.core.common.SignInWhy
import io.github.eslamasabry.oc.feature.agents.hub.AgentsActions
import io.github.eslamasabry.oc.feature.agents.hub.AgentsIssue
import io.github.eslamasabry.oc.feature.agents.hub.AgentsProblem
import io.github.eslamasabry.oc.feature.agents.hub.AgentsUi
import io.github.eslamasabry.oc.feature.agents.presentation.SignInStep
import io.github.eslamasabry.oc.feature.agents.presentation.SignInTerminalActions
import io.github.eslamasabry.oc.feature.agents.presentation.SignInTerminalUi
import io.github.eslamasabry.oc.feature.agents.signin.SignInStartStep
import io.github.eslamasabry.oc.feature.agents.ui.AgentsScreen
import io.github.eslamasabry.oc.feature.agents.ui.SignInTerminalScreen
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.input.KitSecretSink
import io.github.eslamasabry.oc.ui.kit.input.LocalKitSecretSink
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.agentsCheckHelperChanged
import io.github.eslamasabry.oc.ui.words.res.agentsCheckUpdateHelper
import io.github.eslamasabry.oc.ui.words.res.agentsFailHello
import io.github.eslamasabry.oc.ui.words.res.agentsFailHelperVersion
import io.github.eslamasabry.oc.ui.words.res.agentsHubAgentsFailed
import io.github.eslamasabry.oc.ui.words.res.agentsHubNotAnswering
import io.github.eslamasabry.oc.ui.words.res.agentsHubPasswordNeeded
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.getString

/** B-638: what an agent's failure says is plain; the helper's own name and words stay out of it. */
@OptIn(ExperimentalTestApi::class)
class AgentErrorPlainWordsTest {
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

    private class SignIn : SignInTerminalActions {
        var restarted = 0

        override fun openSignInPage() = Unit

        override fun confirmSignInPage() = Unit

        override fun dismissSignInPage() = Unit

        override fun copyCode() = Unit

        override fun paste(text: String) = Unit

        override fun send(line: String) = Unit

        override fun setAccessibleMode(on: Boolean) = Unit

        override fun finish() = Unit

        override fun startAgain() {
            restarted++
        }

        override fun leave() = Unit
    }

    private class Page : AgentsActions by AgentsBentoTest.Recorder() {
        var rereads = 0

        override fun checkPhoneAgents() {
            rereads++
        }

        override fun pullRefresh() {
            rereads++
        }
    }

    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalKitSecretSink provides KitSecretSink {}) {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance = KitAppearance(motion = MotionLevel.Off),
                localeTag = "en",
                stillFrame = true,
            ) {
                content()
            }
        }
    }

    private fun ComposeUiTest.assertNoHelperName() {
        for (word in HELPER_WORDS) onAllNodesWithText(word, substring = true, ignoreCase = true).assertCountEquals(0)
    }

    private val failed =
        SignInTerminalUi(
            agentName = "Codex",
            step = SignInStep.Failed,
            failureCode = "sign-in-start",
            startStep = SignInStartStep.Connect,
            failureDetails = "sign-in-start · connect\nNetwork (Refused)",
        )

    @Test
    fun `B-638 a failed sign-in names the agent and the step, and its button signs in to that agent`() =
        runComposeUiTest {
            val actions = SignIn()
            setContent { Frame { SignInTerminalScreen(failed, actions) } }
            onNodeWithText("Couldn't sign in to Codex").assertExists()
            onNodeWithText("The shell didn't start").assertDoesNotExist()
            assertNoHelperName()
            onNode(hasText("Sign in to Codex") and hasClickAction()).performScrollTo().performClick()
            assertEquals(1, actions.restarted)
        }

    @Test
    fun `B-638 a failed sign-in keeps the technical reason under Details, with Copy all`() = runComposeUiTest {
        setContent { Frame { SignInTerminalScreen(failed, SignIn()) } }
        onNodeWithText("Network (Refused)", substring = true).assertDoesNotExist()
        onNodeWithText("Details").performScrollTo().performClick()
        onNodeWithText("Network (Refused)", substring = true).assertExists()
        onNodeWithText("Copy all").assertExists()
    }

    @Test
    fun `B-638 a sign-in that could not be checked has Copy all under Details`() = runComposeUiTest {
        val state = SignInTerminalUi(agentName = "Codex", step = SignInStep.CouldNotCheck, checkCode = "timedOut")
        setContent { Frame { SignInTerminalScreen(state, SignIn()) } }
        onNodeWithText("Couldn't check whether Codex is signed in").assertExists()
        onNodeWithText("Details").performClick()
        onNodeWithText("timedOut", substring = true).assertExists()
        onNodeWithText("Copy all").assertExists()
    }

    @Test
    fun `B-638 every computer failure is in plain words, and the raw reason has Copy all under Details`() {
        val raw = "The Paseo daemon could not complete this action."
        val failures =
            listOf(
                AgentsIssue.CheckFailed to Failure.SignIn(SignInWhy.PasswordMissing, details(raw)),
                AgentsIssue.CheckFailed to Failure.SignIn(SignInWhy.PasswordRejected, details(raw)),
                AgentsIssue.CheckFailed to Failure.ComputerDidNotAnswer(details(raw)),
                AgentsIssue.AgentsFailed to Failure.UnreadableReply(details(raw)),
                AgentsIssue.StartFailed to Failure.UnreadableReply(details(raw)),
                AgentsIssue.AddFailed to Failure.UnreadableReply(details(raw)),
            )
        for ((kind, failure) in failures) runComposeUiTest {
            val state = AgentsUi(issue = AgentsProblem(kind, failure))
            setContent { Frame { AgentsScreen(state, AgentsBentoTest.Recorder()) } }
            onNodeWithTag("kit-notice-error").assertExists()
            assertNoHelperName()
            onNodeWithTag("kit-details-toggle").performScrollTo().performClick()
            onNodeWithText(raw).assertExists()
            onNodeWithText("Copy all").assertExists()
        }
    }

    @Test
    fun `B-638 agents that could not be read offer Try again, which reads them again`() = runComposeUiTest {
        val actions = Page()
        val state = AgentsUi(issue = AgentsProblem(AgentsIssue.AgentsFailed, Failure.ComputerDidNotAnswer()))
        setContent { Frame { AgentsScreen(state, actions) } }
        onNode(hasText("Try again") and hasClickAction()).performScrollTo().performClick()
        assertEquals(1, actions.rereads)
    }

    @Test
    fun `B-638 AgentsFailed with no-answer failures speaks about this phone, never That computer`() {
        val failures =
            listOf(
                Failure.ComputerDidNotAnswer(),
                Failure.Network(NetworkWhy.Refused),
                Failure.TimedOut(),
            )
        for (failure in failures) runComposeUiTest {
            val state = AgentsUi(issue = AgentsProblem(AgentsIssue.AgentsFailed, failure))
            setContent { Frame { AgentsScreen(state, AgentsBentoTest.Recorder()) } }
            onAllNodesWithText("That computer", substring = true, ignoreCase = true).assertCountEquals(0)
            onNodeWithText("Phone agents are not connected: the agent helper did not answer.").assertExists()
            assertNoHelperName()
        }
    }

    @Test
    fun `B-638 Agents notice with null failure details still shows Details with kind, label and Copy all`() {
        val cases =
            listOf(
                AgentsProblem(AgentsIssue.AgentsFailed, Failure.ComputerDidNotAnswer()) to "ComputerDidNotAnswer",
                AgentsProblem(AgentsIssue.CheckFailed, Failure.SignIn(SignInWhy.PasswordMissing)) to
                    "SignIn · PasswordMissing",
            )
        for ((problem, label) in cases) runComposeUiTest {
            val state = AgentsUi(issue = problem)
            setContent { Frame { AgentsScreen(state, AgentsBentoTest.Recorder()) } }
            onNodeWithTag("kit-details-toggle").performScrollTo().performClick()
            onNodeWithText(problem.kind.name, substring = true).assertExists()
            onNodeWithText(label, substring = true).assertExists()
            onNodeWithText("Copy all").assertExists()
        }
    }

    @Test
    fun `B-638 no agent error names the helper's product in any language`() = runTest {
        val errors =
            listOf(
                Res.string.agentsFailHello,
                Res.string.agentsFailHelperVersion,
                Res.string.agentsCheckUpdateHelper,
                Res.string.agentsCheckHelperChanged,
                Res.string.agentsHubAgentsFailed,
                Res.string.agentsHubNotAnswering,
                Res.string.agentsHubPasswordNeeded,
            )
        val named = mutableListOf<String>()
        for (tag in LOCALES) {
            Locale.setDefault(Locale.forLanguageTag(tag))
            for (error in errors) {
                val words = getString(error)
                if (HELPER_WORDS.any { it in words.lowercase(Locale.ROOT) }) named += "$tag: $words"
            }
        }
        assertEquals(emptyList(), named)
    }

    private companion object {
        val LOCALES = listOf("en", "ar", "es", "fr", "id", "it", "ja", "pt", "ru", "vi", "zh")

        /** The helper's product name, and "daemon" as each language writes it. */
        val HELPER_WORDS = listOf("paseo", "daemon", "démon", "демон", "デーモン", "守护进程")
    }
}

@OptIn(RedactorApi::class) private fun details(text: String): Redacted = Redacted(text)
