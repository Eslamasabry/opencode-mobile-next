package io.github.eslamasabry.oc.feature.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.domain.ImportableConversation
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.engine.agents.feed.ProjectSummary
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsHomeSheet
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsUi
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationActions
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationProject
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationSetup
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationSheet
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationUi
import io.github.eslamasabry.oc.feature.chats.presentation.PhoneStorageAccess
import io.github.eslamasabry.oc.feature.chats.ui.ChatsHomeSheets
import io.github.eslamasabry.oc.feature.chats.ui.NewConversationScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf

private const val DENSITY = 2f
private const val WIDTH_DP = 360
private const val HEIGHT_DP = 780
private const val DESKTOP_WIDTH_DP = 1280
private const val DESKTOP_HEIGHT_DP = 800

/** B-636, B-373: the Phone storage row of both project sheets is read whole at 360 dp, and still asks for access. */
@OptIn(ExperimentalTestApi::class)
class PhoneStorageRowWholeTest {
    private var previousLocale: Locale = Locale.getDefault()

    private data class Case(val locale: String, val scale: Float, val mode: AppearanceMode) {
        val label = "$locale-$scale-${mode.name.lowercase()}"
    }

    private val cases =
        listOf("en", "ar").flatMap { locale ->
            listOf(1f, 1.3f).flatMap { scale ->
                listOf(AppearanceMode.Dark, AppearanceMode.Light).map { mode -> Case(locale, scale, mode) }
            }
        }

    private val offWords =
        mapOf(
            "en" to
                "Lets agents on this phone read and change files in the phone's storage, such as Downloads and " +
                "Documents. Opens Android's page for it.",
            "ar" to
                "يتيح للوكلاء على هذا الهاتف قراءة الملفات في تخزين الهاتف وتغييرها، مثل التنزيلات والمستندات. " +
                "يفتح صفحة Android الخاصة بذلك.",
        )

    private val onWords =
        mapOf(
            "en" to
                "Agents on this phone can read and change files in Downloads, Documents and the rest of the " +
                "phone's storage.",
            "ar" to
                "يستطيع الوكلاء على هذا الهاتف قراءة الملفات وتغييرها في التنزيلات والمستندات وباقي تخزين الهاتف.",
        )

    private class HomeCalls : RecordingChatsActions() {
        var asked = 0

        override fun requestPhoneStorage() {
            asked++
        }

        var browsed = 0

        override fun browsePhoneStorage() {
            browsed++
        }
    }

    private class NewCalls : NewConversationActions {
        var asked = 0

        override fun back() = Unit

        override fun addServer() = Unit

        override fun chooseServer(profile: ProfileId) = Unit

        override fun draftChanged(text: String) = Unit

        override fun chooseDirectory(directory: String) = Unit

        override fun chooseModel(model: ModelRef?) = Unit

        override fun chooseAgent(agent: String?) = Unit

        override fun separateCopy(on: Boolean) = Unit

        override fun sheet(sheet: NewConversationSheet?) = Unit

        override fun start() = Unit

        override fun import(conversation: ImportableConversation) = Unit

        override fun retryLoad() = Unit

        override fun requestPhoneStorage() {
            asked++
        }
    }

    private val home = HomeCalls()
    private val fresh = NewCalls()

    private val homeSheet: @Composable (PhoneStorageAccess) -> Unit = { access ->
        KitSheetHost {
            ChatsHomeSheets(
                ChatsUi(
                    sheet = ChatsHomeSheet.Projects,
                    projectChoices = persistentListOf(ProjectSummary("/work/alpha", "alpha", 2, 1, 0)),
                    phoneStorage = access,
                ),
                home,
            )
        }
    }

    /** The home's project sheet as a person with a few projects on This phone sees it (demo data). */
    private val populatedSheet: @Composable (PhoneStorageAccess) -> Unit = { access ->
        KitSheetHost {
            ChatsHomeSheets(
                ChatsUi(
                    sheet = ChatsHomeSheet.Projects,
                    projectChoices =
                        persistentListOf(
                            ProjectSummary("/root/projects/shop", "shop", 6, 1, 0),
                            ProjectSummary("/root/projects/notes", "notes", 3, 0, 0),
                            ProjectSummary("/storage/emulated/0/Documents/site", "site", 2, 0, 0),
                        ),
                    allCount = 11,
                    phoneStorage = access,
                ),
                home,
            )
        }
    }

    private val newSheet: @Composable (PhoneStorageAccess) -> Unit = { access ->
        NewConversationScreen(
            NewConversationUi(
                profile = ProfileId("p1"),
                setup =
                    NewConversationSetup(
                        directory = "/root/projects/shop",
                        projects = listOf(NewConversationProject("/root/projects/shop", "shop", false)),
                        models = emptyList(),
                        agents = emptyList(),
                    ),
                directory = "/root/projects/shop",
                sheet = NewConversationSheet.Projects,
                canCreateProject = true,
                phoneStorage = access,
            ),
            fresh,
        )
    }

    @BeforeTest
    fun localeBefore() {
        previousLocale = Locale.getDefault()
    }

    @AfterTest
    fun localeAfter() {
        Locale.setDefault(previousLocale)
    }

    private fun scene(
        case: Case,
        content: @Composable () -> Unit,
        size: Pair<Int, Int> = WIDTH_DP to HEIGHT_DP,
        density: Float = DENSITY,
        check: ComposeUiTest.() -> Unit,
    ) {
        Locale.setDefault(Locale.forLanguageTag(case.locale))
        kitUiTest((size.first * density).toInt(), (size.second * density).toInt()) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(density, case.scale)) {
                    ChatEnvironment {
                        KitTheme(
                            platform = DesktopKitPlatform(),
                            localeTag = case.locale,
                            appearance = KitAppearance(mode = case.mode, motion = MotionLevel.Off),
                            stillFrame = true,
                        ) {
                            Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) { content() }
                        }
                    }
                }
            }
            waitForIdle()
            mainClock.advanceTimeBy(1_000)
            waitForIdle()
            check()
        }
    }

    private fun ComposeUiTest.assertWhole(words: String, label: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertFalse(layout.hasVisualOverflow, "[$label] cut: $words")
        assertFalse((0 until layout.lineCount).any(layout::isLineEllipsized), "[$label] ellipsized: $words")
    }

    private fun assertRowWhole(sheet: @Composable (PhoneStorageAccess) -> Unit) {
        for (case in cases) {
            scene(case, { sheet(PhoneStorageAccess.Off) }) { assertWhole(offWords.getValue(case.locale), case.label) }
            scene(case, { sheet(PhoneStorageAccess.On) }) { assertWhole(onWords.getValue(case.locale), case.label) }
        }
    }

    private fun assertTapAsks(tag: String, sheet: @Composable (PhoneStorageAccess) -> Unit, asked: () -> Int) {
        for (case in cases) scene(case, { sheet(PhoneStorageAccess.Off) }) {
            val before = asked()
            val row = onNodeWithTag(tag).performScrollTo()
            val bounds = row.getUnclippedBoundsInRoot()
            assertTrue(bounds.bottom - bounds.top >= 44.dp, "[${case.label}] target ${bounds.bottom - bounds.top}")
            row.performClick()
            waitForIdle()
            assertEquals(before + 1, asked(), "[${case.label}] the tap asks for access")
        }
    }

    private fun shoot(name: String, tag: String, sheet: @Composable (PhoneStorageAccess) -> Unit) {
        val out = File("build/files-phone-storage-360").also { it.mkdirs() }
        for (case in cases) scene(case, { sheet(PhoneStorageAccess.Off) }) {
            onNodeWithTag(tag).performScrollTo()
            waitForIdle()
            val file = File(out, "$name-${case.label}.png")
            ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", file)
            assertTrue(file.length() > 0L, "no picture ${file.name}")
        }
    }

    @Test
    fun `B-636 the home project sheet's Phone storage description is whole at 360 dp`() = assertRowWhole(homeSheet)

    @Test
    fun `B-373 the new conversation project sheet's Phone storage description is whole at 360 dp`() =
        assertRowWhole(newSheet)

    @Test
    fun `B-636 a tap on the home project sheet's Phone storage asks for access, on a 44 dp target`() =
        assertTapAsks("chats-home-phone-storage", homeSheet) { home.asked }

    @Test
    fun `B-373 a tap on the new conversation sheet's Phone storage asks for access, on a 44 dp target`() =
        assertTapAsks("chats-new-phone-storage", newSheet) { fresh.asked }

    @Test
    fun `B-373 the New project description is whole at 360 dp`() {
        val words =
            mapOf(
                "en" to "Makes a folder in your projects, with Git",
                "ar" to "ينشئ مجلدًا في مشاريعك، مع Git",
            )
        for (case in cases) scene(case, { newSheet(PhoneStorageAccess.Off) }) {
            assertWhole(words.getValue(case.locale), case.label)
        }
    }

    @Test
    fun `B-373 the Phone storage row stands clear of the New project row above it at 360 dp`() {
        for (case in cases) scene(case, { newSheet(PhoneStorageAccess.Off) }) {
            val above = onNodeWithTag("new-project-row").getUnclippedBoundsInRoot()
            val row = onNodeWithTag("chats-new-phone-storage").getUnclippedBoundsInRoot()
            assertTrue(above.bottom <= row.top, "[${case.label}] ${above.bottom} runs into ${row.top}")
        }
    }

    @Test
    fun `I187-STORAGE-01 granted Phone storage on the home project sheet takes a tap and never asks again`() {
        for (case in cases) scene(case, { homeSheet(PhoneStorageAccess.On) }) {
            val before = home.asked
            val browsed = home.browsed
            val row = onNodeWithTag("chats-home-phone-storage").performScrollTo()
            row.assertHasClickAction()
            val bounds = row.getUnclippedBoundsInRoot()
            assertTrue(bounds.bottom - bounds.top >= 44.dp, "[${case.label}] target ${bounds.bottom - bounds.top}")
            row.performClick()
            waitForIdle()
            assertEquals(before, home.asked, "[${case.label}] access already given is not asked for again")
            assertEquals(browsed + 1, home.browsed, "[${case.label}] one tap opens the phone's folders once")
        }
    }

    /**
     * Pictures for the render pull (`build/renders/`): the populated home project sheet with Phone storage granted
     * and not, on a 360 dp phone and a desktop window. A row that takes no tap when granted is the old look (before).
     */
    @Test
    fun `I187-STORAGE-01 pictures of the home project sheet's Phone storage row on phone and desktop`() {
        val out = File("build/renders").also { it.mkdirs() }
        val phone = listOf(
            Case("en", 1f, AppearanceMode.Light),
            Case("en", 1.3f, AppearanceMode.Dark),
            Case("ar", 1f, AppearanceMode.Light),
        )
        val shots =
            phone.map { Triple(it, "phone", (WIDTH_DP to HEIGHT_DP) to DENSITY) } +
                Triple(Case("en", 1f, AppearanceMode.Light), "desktop", (DESKTOP_WIDTH_DP to DESKTOP_HEIGHT_DP) to 1f)
        for ((case, device, frame) in shots) for (access in PhoneStorageAccess.entries) {
            scene(case, { populatedSheet(access) }, frame.first, frame.second) {
                val row = onNodeWithTag("chats-home-phone-storage").performScrollTo()
                waitForIdle()
                val taps = row.fetchSemanticsNode().config.contains(SemanticsActions.OnClick)
                val stage = if (access == PhoneStorageAccess.On && !taps) "before" else "after"
                val name = "storage-01-$stage-$device-${access.name.lowercase()}-${case.label}.png"
                val file = File(out, name)
                ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", file)
                assertTrue(file.length() > 0L, "no picture $name")
            }
        }
    }

    @Test
    fun `B-636 pictures of both project sheets at 360 dp`() {
        shoot("project-sheet-home", "chats-home-phone-storage", homeSheet)
        shoot("project-sheet-new", "chats-new-phone-storage", newSheet)
    }
}
