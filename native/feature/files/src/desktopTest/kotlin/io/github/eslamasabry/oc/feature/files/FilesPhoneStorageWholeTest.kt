package io.github.eslamasabry.oc.feature.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.model.FileNode
import io.github.eslamasabry.oc.core.model.VersionControlFile
import io.github.eslamasabry.oc.feature.files.presentation.FilesStorageBlock
import io.github.eslamasabry.oc.feature.files.presentation.FolderActions
import io.github.eslamasabry.oc.feature.files.presentation.FolderPhase
import io.github.eslamasabry.oc.feature.files.presentation.FolderUi
import io.github.eslamasabry.oc.feature.files.ui.FolderScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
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
import kotlinx.collections.immutable.persistentMapOf

private const val DENSITY = 2f
private const val WIDTH_DP = 360
private const val HEIGHT_DP = 780

/** B-636 (#166, #167): Files' Phone storage row says whole what it gives and what a tap opens, at 360 dp. */
@OptIn(ExperimentalTestApi::class)
class FilesPhoneStorageWholeTest {
    private var previousLocale: Locale = Locale.getDefault()

    private data class Case(val locale: String, val scale: Float, val mode: AppearanceMode) {
        val label = "$locale-$scale-${mode.name.lowercase()}"
    }

    private class Calls : FolderActions {
        var allowed = 0

        override fun back() = Unit

        override fun retry() = Unit

        override fun open(node: FileNode) = Unit

        override fun toggleSourceFirst() = Unit

        override fun toggleHidden() = Unit

        override fun search(query: String) = Unit

        override fun allowPhoneStorage() {
            allowed++
        }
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

    private fun folder(block: FilesStorageBlock) =
        FolderUi(
            path = "",
            phase = FolderPhase.Ready,
            projectName = "my-app",
            phoneStorage = block,
            entries =
                persistentListOf(FileNode("lib", "lib", true), FileNode("README.md", "README.md", false)),
            changes =
                persistentMapOf(
                    "lib/main.dart" to VersionControlFile("lib/main.dart", "modified", 3, 1),
                    "README.md" to VersionControlFile("README.md", "modified", 1, 0),
                ),
        )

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
        block: FilesStorageBlock,
        actions: FolderActions = Calls(),
        check: ComposeUiTest.() -> Unit,
    ) {
        Locale.setDefault(Locale.forLanguageTag(case.locale))
        runDesktopComposeUiTest((WIDTH_DP * DENSITY).toInt(), (HEIGHT_DP * DENSITY).toInt()) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(DENSITY, case.scale)) {
                    KitTheme(
                        platform = DesktopKitPlatform(),
                        localeTag = case.locale,
                        appearance = KitAppearance(mode = case.mode, motion = MotionLevel.Off),
                        stillFrame = true,
                    ) {
                        Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                            FolderScreen(folder(block), actions)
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

    private fun assertWhole(node: SemanticsNode, label: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        val words = layout.layoutInput.text.text
        assertFalse(layout.hasVisualOverflow, "[$label] cut: $words")
        assertFalse((0 until layout.lineCount).any(layout::isLineEllipsized), "[$label] ellipsized: $words")
    }

    @Test
    fun `B-636 the Phone storage description without access is whole at 360 dp`() {
        for (case in cases) scene(case, FilesStorageBlock.AppPermission) {
            val node = onNodeWithText(offWords.getValue(case.locale), useUnmergedTree = true)
            assertWhole(node.fetchSemanticsNode(), case.label)
        }
    }

    @Test
    fun `B-636 the Phone storage description with access on is whole at 360 dp`() {
        for (case in cases) scene(case, FilesStorageBlock.None) {
            val node = onNodeWithText(onWords.getValue(case.locale), useUnmergedTree = true)
            assertWhole(node.fetchSemanticsNode(), case.label)
        }
    }

    @Test
    fun `B-636 no row description on the Files page is cut at 360 dp`() {
        for (case in cases) scene(case, FilesStorageBlock.AppPermission) {
            val rows = onAllNodesWithTag("kit-row-supporting", useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals(3, rows.size, "[${case.label}] Phone storage, the folder and the file describe themselves")
            rows.forEach { assertWhole(it, case.label) }
        }
    }

    @Test
    fun `B-636 a tap on Phone storage asks for access once, on a 44 dp target that overlaps no other row`() {
        for (case in cases) {
            val calls = Calls()
            scene(case, FilesStorageBlock.AppPermission, calls) {
                val row = onNodeWithTag("files-phone-storage")
                val bounds = row.getUnclippedBoundsInRoot()
                val next = onNodeWithTag("files-entry-lib").getUnclippedBoundsInRoot()
                assertTrue(bounds.bottom - bounds.top >= 44.dp, "[${case.label}] target ${bounds.bottom - bounds.top}")
                assertTrue(bounds.bottom <= next.top, "[${case.label}] ${bounds.bottom} runs into ${next.top}")
                row.performClick()
                waitForIdle()
                assertEquals(1, calls.allowed, "[${case.label}] the tap asks for access")
            }
        }
    }

    @Test
    fun `B-636 pictures of the Files page at 360 dp`() {
        val out = File("build/files-phone-storage-360").also { it.mkdirs() }
        for (case in cases) scene(case, FilesStorageBlock.AppPermission) {
            val file = File(out, "files-${case.label}.png")
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
            assertTrue(file.length() > 0L, "no picture ${file.name}")
        }
    }
}
