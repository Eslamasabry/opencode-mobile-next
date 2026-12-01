package io.github.eslamasabry.oc.feature.chats

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.agents.feed.ChatFeedSnapshot
import io.github.eslamasabry.oc.engine.agents.feed.ReturnBrief
import io.github.eslamasabry.oc.feature.chats.monitor.MonitorInboxActions
import io.github.eslamasabry.oc.feature.chats.monitor.MonitorInboxFacts
import io.github.eslamasabry.oc.feature.chats.monitor.MonitorInboxScreen
import io.github.eslamasabry.oc.feature.chats.monitor.MonitorInboxUi
import io.github.eslamasabry.oc.feature.chats.monitor.MonitoredUnreachable
import io.github.eslamasabry.oc.feature.chats.presentation.AllConversationsUi
import io.github.eslamasabry.oc.feature.chats.presentation.AllPhase
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsAllActions
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsFilters
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsHomeExtraState
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsListSourceUi
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsOpeningPhase
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsOpeningUi
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsState
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsUi
import io.github.eslamasabry.oc.feature.chats.ui.ChatsAllScreen
import io.github.eslamasabry.oc.feature.chats.ui.ChatsScreen
import io.github.eslamasabry.oc.feature.chats.ui.NewConversationBlocked
import io.github.eslamasabry.oc.feature.chats.ui.OpeningStatus
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import java.lang.reflect.Proxy
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf

/** B-638: what Home says when conversations did not load: the step, a way forward, Details, never the helper's name. */
@OptIn(ExperimentalTestApi::class)
class HomeFailureWordsTest {
    private val saved: Locale = Locale.getDefault()

    @BeforeTest fun english() = Locale.setDefault(Locale.ENGLISH)

    @AfterTest fun restore() = Locale.setDefault(saved)

    private val agents =
        ChatsListSourceUi(
            ProfileId("agents"),
            "Agents on this phone",
            shown = true,
            main = false,
            onThisPhone = true,
            unreachable = true,
            agents = true,
        )

    private val unnamed =
        ChatsListSourceUi(
            ProfileId("desk"),
            "Paseo",
            shown = true,
            main = false,
            onThisPhone = false,
            unreachable = true,
        )

    private fun home(vararg sources: ChatsListSourceUi): ChatsUi =
        ChatsState.build(
            ChatFeedSnapshot(persistentListOf(item("a", at = NOW - 60_000L, title = "Tidy the docs"))),
            ReturnBrief.None,
            ChatsFilters(),
            startOfTodayMs = NOW - 12 * 3_600_000L,
            settingsAvailable = true,
            nowMs = NOW,
        ).copy(home = ChatsHomeExtraState(sources = persistentListOf(*sources)))

    /** Motion as on the phone: Details unfolds over frames and the list under it glides, so no row jumps. */
    @Composable
    private fun Moving(content: @Composable () -> Unit) {
        ChatEnvironment {
            KitTheme(
                appearance = KitAppearance(motion = MotionLevel.Full),
                platform = DesktopKitPlatform(),
                localeTag = "en",
                content = content,
            )
        }
    }

    /** Every text on the page (a name is wrapped in direction marks, so texts are matched by part). */
    private fun ComposeUiTest.texts(): List<String> =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { node -> node.config[SemanticsProperties.Text].joinToString(" ", transform = AnnotatedString::text) }

    private fun ComposeUiTest.assertNamesYourComputer() {
        assertTrue(texts().any { "Your computer" in it }, "texts: ${texts()}")
        assertEquals(emptyList(), texts().filter { "paseo" in it.lowercase() || "daemon" in it.lowercase() })
    }

    @Test
    fun `B-638 Home says the phone agents' conversations did not load, with Try again`() = kitUiTest(360, 800) {
        setContent { Themed { ChatsScreen(home(agents), RecordingChatsActions()) } }
        onNodeWithText("Couldn't load the phone agents' conversations").assertExists()
        onNode(hasText("Try again") and hasClickAction()).assertExists()
    }

    @Test
    fun `B-638 Home's agents failure has Details with Copy all, also with no cause known`() = kitUiTest(360, 800) {
        setContent { Moving { ChatsScreen(home(agents), RecordingChatsActions()) } }
        onNodeWithTag("kit-details-toggle").performClick()
        waitForIdle()
        onNodeWithText("agents-list", substring = true).assertExists()
        onNodeWithText("Copy all").assertExists()
    }

    @Test
    fun `B-638 the cause of Home's agents failure is under Details, and never in the notice`() =
        kitUiTest(360, 800) {
            val cause = Failure.ComputerDidNotAnswer(Redactor().details("The Paseo daemon is gone."))
            setContent { Moving { ChatsScreen(home(agents.copy(failure = cause)), RecordingChatsActions()) } }
            assertEquals(emptyList(), texts().filter { "paseo" in it.lowercase() || "daemon" in it.lowercase() })
            onNodeWithTag("kit-details-toggle").performClick()
            waitForIdle()
            onNodeWithText("ComputerDidNotAnswer", substring = true).assertExists()
            onNodeWithText("The Paseo daemon is gone.", substring = true).assertExists()
        }

    @Test
    fun `B-638 a computer saved without a name is your computer when it does not answer`() = kitUiTest(360, 800) {
        setContent { Themed { ChatsScreen(home(unnamed), RecordingChatsActions()) } }
        assertNamesYourComputer()
    }

    @Test
    fun `B-638 a computer saved without a name is your computer when its list is cut short`() = kitUiTest(360, 800) {
        val phone = agents.copy(profile = ProfileId("phone"), name = "This phone", main = true, agents = false)
        val state =
            home(phone.copy(unreachable = false), unnamed.copy(unreachable = false))
                .copy(incomplete = persistentListOf("Paseo"))
        setContent { Themed { ChatsScreen(state, RecordingChatsActions()) } }
        assertNamesYourComputer()
    }

    @Test
    fun `B-638 a computer saved without a name is your computer on the cards of a failed opening`() {
        val opening = ChatsOpeningUi(ChatsOpeningPhase.Failed, "Paseo", failure = Failure.TimedOut())
        val cards: List<@Composable () -> Unit> =
            listOf(
                { OpeningStatus(opening, RecordingChatsActions(), blocked = true) },
                { NewConversationBlocked(opening, RecordingChatsActions()) },
            )
        for (card in cards) kitUiTest(360, 800) {
            setContent { Themed { KitSheetHost { card() } } }
            assertNamesYourComputer()
        }
    }

    @Test
    fun `B-638 a computer saved without a name is your computer on the watched servers page`() = kitUiTest(360, 800) {
        val facts =
            MonitorInboxFacts(loaded = true, unreachable = persistentListOf(MonitoredUnreachable("desk", "Paseo")))
        val actions =
            object : MonitorInboxActions {
                override fun back() = Unit

                override fun refresh() = Unit

                override fun open(key: String) = Unit

                override fun confirmSwitch() = Unit

                override fun cancelSwitch() = Unit

                override fun notificationSettings() = Unit
            }
        setContent { Themed { KitSheetHost { MonitorInboxScreen(MonitorInboxUi(facts = facts), actions) } } }
        assertNamesYourComputer()
    }

    @Test
    fun `B-638 a computer saved without a name is your computer in All conversations`() = kitUiTest(360, 800) {
        val actions =
            Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ChatsAllActions::class.java)) { self, call, args ->
                when (call.name) {
                    "equals" -> self === args[0]
                    "hashCode" -> 1
                    else -> null
                }
            } as ChatsAllActions
        val state = AllConversationsUi(phase = AllPhase.Empty, incomplete = persistentListOf("Paseo"))
        setContent { Themed { ChatsAllScreen(state, actions) } }
        assertNamesYourComputer()
    }

    @Test
    fun `B-638 a computer the person named keeps its name in an error`() = kitUiTest(360, 800) {
        setContent { Themed { ChatsScreen(home(unnamed.copy(name = "Desk")), RecordingChatsActions()) } }
        assertTrue(texts().any { "Desk" in it }, "texts: ${texts()}")
        assertTrue(texts().none { "Your computer" in it }, "texts: ${texts()}")
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
