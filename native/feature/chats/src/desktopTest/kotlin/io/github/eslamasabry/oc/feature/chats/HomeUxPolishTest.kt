package io.github.eslamasabry.oc.feature.chats

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.feed.ChatFeedItem
import io.github.eslamasabry.oc.engine.agents.feed.ChatFeedSnapshot
import io.github.eslamasabry.oc.engine.agents.feed.ChatStatus
import io.github.eslamasabry.oc.engine.agents.feed.ReturnBrief
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoice
import io.github.eslamasabry.oc.feature.chats.presentation.AgentUpdateActions
import io.github.eslamasabry.oc.feature.chats.presentation.AgentUpdateRowUi
import io.github.eslamasabry.oc.feature.chats.presentation.AgentUpdateSheetUi
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsFilters
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsHomeExtraState
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsListSourceUi
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsOpeningPhase
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsOpeningUi
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsState
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsUi
import io.github.eslamasabry.oc.feature.chats.ui.AgentUpdateSheet
import io.github.eslamasabry.oc.feature.chats.ui.ChatsScreen
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.FlickerFailure
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Three chats home faults: the waiting notice scrolling away, a lone agent's switch, and the "+N" filter pill. */
@OptIn(ExperimentalTestApi::class)
class HomeUxPolishTest {
    private val saved: Locale = Locale.getDefault()

    @BeforeTest fun english() = Locale.setDefault(Locale.ENGLISH)

    @AfterTest fun restore() = Locale.setDefault(saved)

    private val phone =
        ChatsListSourceUi(
            ProfileId("this-phone"),
            "This phone",
            shown = true,
            main = true,
            onThisPhone = true,
            unreachable = false,
        )

    private val vps =
        ChatsListSourceUi(
            ProfileId("vps"),
            "Build VPS",
            shown = true,
            main = false,
            onThisPhone = false,
            unreachable = false,
        )

    private fun home(items: List<ChatFeedItem>, vararg sources: ChatsListSourceUi): ChatsUi =
        ChatsState.build(
            ChatFeedSnapshot(items.toImmutableList()),
            ReturnBrief.None,
            ChatsFilters(),
            startOfTodayMs = NOW - 12 * 3_600_000L,
            settingsAvailable = true,
            nowMs = NOW,
        ).copy(home = ChatsHomeExtraState(sources = persistentListOf(*sources)))

    /** Every text on the page (a name is wrapped in direction marks, so texts are matched by part). */
    private fun ComposeUiTest.texts(): List<String> =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { node -> node.config[SemanticsProperties.Text].joinToString(" ", transform = AnnotatedString::text) }

    /** The screen as the test left it, for a person to compare (build/renders, pulled after the check run). */
    private fun ComposeUiTest.savePicture(name: String) {
        val file = File("build/renders/home-ux-$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    @Test
    fun `B-HOME-UX-01 New conversation wait stays visible when the list scrolls`() = kitUiTest(360, 800) {
        // Thirty conversations at work: Right now lists every one, so the home list is far taller than the screen.
        val rows = (0 until ROWS).map { item("r$it", at = NOW - it * 60_000L, title = "Row $it", status = RUNNING) }
        val base = home(rows, phone).copy(newWaiting = true)
        val opening = ChatsOpeningUi(ChatsOpeningPhase.Connecting, "This phone", onThisPhone = true)
        val state = base.copy(home = base.home.copy(opening = opening))
        setContent { Themed { ChatsScreen(state, RecordingChatsActions()) } }
        waitForIdle()
        // Right now is one list item holding every row; a row's words sit under its merged spoken label.
        onNode(hasText("Row 29", substring = true), useUnmergedTree = true).performScrollTo()
        waitForIdle()
        val notice = hasText("opens as soon as", substring = true)
        val shown = onAllNodes(notice, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        savePicture("01-wait-after-scroll-" + if (shown) "after" else "before")
        onNode(notice, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `B-HOME-UX-02 One agent to update is a plain row, not a switch`() = kitUiTest(360, 800) {
        val row =
            AgentUpdateRowUi(
                id = AgentId("opencode"),
                name = "OpenCode",
                from = "1.14.20",
                to = "1.14.25",
                choice = AgentUpdateChoice.Update,
                choices = persistentListOf(AgentUpdateChoice.Update, AgentUpdateChoice.Keep),
                keepBlock = null,
                downloadBytes = 130_000_000L,
                installedBytes = 120_000_000L,
            )
        val sheet =
            AgentUpdateSheetUi(
                visible = true,
                optional = persistentListOf(row),
                downloadBytes = 130_000_000L,
                allDownloadBytes = 130_000_000L,
                updating = 1,
                removing = 0,
            )
        setContent { Themed { KitSheetHost { AgentUpdateSheet(sheet, object : AgentUpdateActions {}) } } }
        waitForIdle()
        val switches = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        savePicture("02-one-agent-" + if (switches.fetchSemanticsNodes().isEmpty()) "after" else "before")
        onNode(hasText("OpenCode", substring = true)).assertExists()
        switches.assertCountEquals(0)
    }

    @Test
    fun `B-HOME-UX-03 Filter chips at rest show no +N pill at 360 dp`() = kitUiTest(360, 800) {
        val rows =
            listOf(
                item("explain", at = NOW, title = "Explain this project", status = RUNNING),
                item("tests", at = NOW - 5 * 60_000L, title = "Run the tests"),
                item("checkout", dir = "/work/shop", at = NOW - 12 * 60_000L, title = "Fix flaky checkout test"),
            )
        setContent { Themed { ChatsScreen(home(rows, phone, vps), RecordingChatsActions()) } }
        waitForIdle()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
        val pills = texts().map { it.filterNot(Char::isBidiMark).trim() }.filter { PLUS_N.matches(it) }
        savePicture("03-filter-chips-" + if (pills.isEmpty()) "after" else "before")
        assertEquals(emptyList(), pills, "texts: ${texts()}")
        assertTrue(texts().any { "Running" in it }, "texts: ${texts()}")
    }

    /** TEMPORARY diagnostic (removed before the report): what the recorder sees when the kept tap's line arrives. */
    private fun diag(motion: MotionLevel) {
        val rows = (0 until 5).map { item("r$it", at = NOW - it * 60_000L, title = "Row $it", status = RUNNING) }
        val base = home(rows, phone)
        val opening = ChatsOpeningUi(ChatsOpeningPhase.Connecting, "This phone", onThisPhone = true)
        val idle = base.copy(home = base.home.copy(opening = opening))
        try {
            kitUiTest(360, 800) {
                var state by mutableStateOf(idle)
                setContent {
                    ChatEnvironment {
                        KitTheme(
                            appearance = KitAppearance(motion = motion),
                            platform = DesktopKitPlatform(),
                            localeTag = "en",
                            stillFrame = true,
                        ) { ChatsScreen(state, RecordingChatsActions()) }
                    }
                }
                waitForIdle()
                state = idle.copy(newWaiting = true)
                waitForIdle()
                mainClock.advanceTimeBy(SETTLE_MS)
                waitForIdle()
            }
        } catch (f: FlickerFailure) {
            val seen = f.findings.joinToString(" | ") { "${it.rule} ${it.label.take(20)} ${it.detail.take(70)}" }
            throw AssertionError("DX ${f.findings.size}: $seen")
        }
    }

    @Test fun d1() = diag(MotionLevel.Off)

    @Test fun d2() = diag(MotionLevel.Full)

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val ROWS = 30
        const val SETTLE_MS = 1_000L
        val RUNNING = ChatStatus.Running
        val PLUS_N = Regex("\\+\\d+")
    }
}

private fun Char.isBidiMark(): Boolean = this in '⁦'..'⁩' || this == '‎' || this == '‏'
