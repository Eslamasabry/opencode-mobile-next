package io.github.eslamasabry.oc.feature.chats

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.domain.ImportableConversation
import io.github.eslamasabry.oc.core.domain.ImportableConversations
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.feature.chats.presentation.ImportsLastKnown
import io.github.eslamasabry.oc.feature.chats.presentation.KeptImports
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationAttempt
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationHost
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationServer
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationSetup
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationSheet
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationViewModel
import io.github.eslamasabry.oc.feature.chats.ui.ClaudeImportBody
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.routes.AppNavigator
import io.github.eslamasabry.oc.ui.routes.AppRoute
import io.github.eslamasabry.oc.ui.routes.ChatsRoute
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** B-638: Claude Code's conversations did not load: the page names the agent and the step, with a way forward. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class ClaudeImportFailureWordsTest {
    private val phone = ProfileId("phone")
    private val dir = "/root/projects/shop"
    private val raw = "The Paseo daemon could not complete this action."
    private val sample =
        ImportableConversation("claude", "h1", dir, Instant.fromEpochMilliseconds(1_000), title = "Fix checkout")

    private class Nav : AppNavigator {
        override val top: StateFlow<AppRoute?> = MutableStateFlow(null)
        override fun open(route: AppRoute) = Unit
        override fun openChat(ref: ConversationRef, focusComposer: Boolean) = Unit
        override fun land() = Unit
        override fun replaceRoot(root: AppRoute) = Unit
        override fun back() = Unit
    }

    private class Shelf(var kept: KeptImports? = null) : ImportsLastKnown {
        override fun peek(profile: ProfileId, directory: String): KeptImports? = kept
        override suspend fun read(profile: ProfileId, directory: String): KeptImports? = kept
        override suspend fun keep(profile: ProfileId, directory: String, kept: KeptImports) {
            this.kept = kept
        }
    }

    private inner class Host(
        val listOutcome: Outcome<ImportableConversations>,
        val importOutcome: Outcome<ConversationRef> = Outcome.Failed(Failure.Unavailable(FeatureId("test"))),
    ) : NewConversationHost {
        var reads = 0
        override val servers: StateFlow<List<NewConversationServer>> =
            MutableStateFlow(listOf(NewConversationServer(phone, "This phone", connected = true)))

        override suspend fun setup(profile: ProfileId): Outcome<NewConversationSetup> =
            Outcome.Ok(NewConversationSetup(dir, emptyList(), emptyList(), emptyList()))

        override suspend fun folderExists(profile: ProfileId, directory: String): Boolean? = true

        override suspend fun draft(profile: ProfileId, directory: String?): Outcome<String> = Outcome.Ok("")

        override suspend fun saveDraft(profile: ProfileId, directory: String?, text: String): Outcome<Unit> =
            Outcome.Ok(Unit)

        override suspend fun start(
            profile: ProfileId,
            directory: String,
            text: String,
            model: ModelRef?,
            agent: String?,
            separateCopy: Boolean,
            previous: NewConversationAttempt?,
            onStarted: (ConversationRef) -> Unit,
        ): NewConversationAttempt =
            NewConversationAttempt(directory, failure = Failure.Unavailable(FeatureId("test")))

        override suspend fun imports(profile: ProfileId, directory: String): Outcome<ImportableConversations> {
            reads++
            return listOutcome
        }

        override suspend fun import(
            profile: ProfileId,
            directory: String,
            conversation: ImportableConversation,
        ): Outcome<ConversationRef> = importOutcome
    }

    private fun opened(host: Host, shelf: ImportsLastKnown? = null) =
        NewConversationViewModel(
            ChatsRoute.New(phone),
            host,
            Nav(),
            Clock.System,
            ListenedReports(),
            setOfNotNull(shelf),
        ).also { it.sheet(NewConversationSheet.Import) }

    /** The body in a scrolling column, as the app's import page holds it, with motion as on the phone. */
    @Composable
    private fun Page(model: NewConversationViewModel) {
        ChatEnvironment {
            KitTheme(
                appearance = KitAppearance(motion = MotionLevel.Full),
                platform = DesktopKitPlatform(),
                localeTag = "en",
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ClaudeImportBody(model.state.value, model)
                }
            }
        }
    }

    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun reset() = Dispatchers.resetMain()

    @Test
    fun `B-638 conversations that did not load name the agent and the step, with Try again`() = kitUiTest(360, 800) {
        val host = Host(Outcome.Failed(Failure.ComputerDidNotAnswer(Redactor().details(raw))))
        val model = opened(host)
        setContent { Page(model) }
        onNodeWithText("Couldn't load Claude Code conversations").assertExists()
        for (word in listOf("Paseo", "daemon"))
            onAllNodesWithText(word, substring = true, ignoreCase = true).assertCountEquals(0)
        val before = host.reads
        onNode(hasText("Try again") and hasClickAction()).performClick()
        assertEquals(before + 1, host.reads)
    }

    @Test
    fun `B-638 the raw reason is under Details with Copy all`() = kitUiTest(360, 800) {
        val model = opened(Host(Outcome.Failed(Failure.ComputerDidNotAnswer(Redactor().details(raw)))))
        setContent { Page(model) }
        onNodeWithTag("kit-details-toggle").performClick()
        waitForIdle()
        onNodeWithText(raw, substring = true).assertExists()
        onNodeWithText("Copy all").assertExists()
    }

    @Test
    fun `B-638 a failure with no words of its own still leaves something to copy under Details`() =
        kitUiTest(360, 800) {
            val model = opened(Host(Outcome.Failed(Failure.ComputerDidNotAnswer())))
            setContent { Page(model) }
            onNodeWithTag("kit-details-toggle").performClick()
            waitForIdle()
            onNodeWithText("ComputerDidNotAnswer", substring = true).assertExists()
            onNodeWithText("Copy all").assertExists()
        }

    @Test
    fun `B-638 a failed live read over a kept list names the step, keeps rows, and offers Try again and Details`() =
        kitUiTest(360, 800) {
            val kept = KeptImports.of(ImportableConversations(persistentListOf(sample)), 5_000)
            val host = Host(Outcome.Failed(Failure.Network(NetworkWhy.Refused)))
            val model = opened(host, Shelf(kept))
            setContent { Page(model) }
            onNodeWithText("Couldn't load Claude Code conversations").assertExists()
            onNodeWithText("That conversation could not be imported", substring = true).assertDoesNotExist()
            onNodeWithText("Fix checkout").assertExists()
            val before = host.reads
            onNode(hasText("Try again") and hasClickAction()).performClick()
            assertEquals(before + 1, host.reads)
            onNodeWithTag("kit-details-toggle").performClick()
            waitForIdle()
            onNodeWithText("import-list", substring = true).assertExists()
            onNodeWithText("Network · Refused", substring = true).assertExists()
            onNodeWithText("Copy all").assertExists()
        }

    @Test
    fun `B-638 a failed import of one conversation keeps import wording and names import and cause under Details`() =
        kitUiTest(360, 800) {
            val host =
                Host(
                    listOutcome = Outcome.Ok(ImportableConversations(persistentListOf(sample))),
                    importOutcome = Outcome.Failed(Failure.TimedOut()),
                )
            val model = opened(host)
            model.import(sample)
            setContent { Page(model) }
            onNodeWithText("That conversation could not be imported. Try again.").assertExists()
            onNodeWithText("Couldn't load Claude Code conversations").assertDoesNotExist()
            onNodeWithText("Fix checkout").assertExists()
            onNodeWithTag("kit-details-toggle").performClick()
            waitForIdle()
            onNodeWithText("import-conversation", substring = true).assertExists()
            onNodeWithText("TimedOut", substring = true).assertExists()
            onNodeWithText("Copy all").assertExists()
        }
}
