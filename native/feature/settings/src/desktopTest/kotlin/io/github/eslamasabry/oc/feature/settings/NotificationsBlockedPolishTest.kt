package io.github.eslamasabry.oc.feature.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import io.github.eslamasabry.oc.feature.settings.presentation.NotificationFacts
import io.github.eslamasabry.oc.feature.settings.presentation.QuietHours
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsPage
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsUi
import io.github.eslamasabry.oc.feature.settings.ui.SettingsScreen
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf

/** B-644: the blocked Notifications page says why once, and "Wi-Fi" stays one word at 360 dp. */
@OptIn(ExperimentalTestApi::class)
class NotificationsBlockedPolishTest {
    private val wifi = Regex("Wi[-\u2011]Fi")
    private val why = "Android is not letting OpenCode notify you"

    private fun page(blocked: Boolean, quiet: QuietHours? = QuietHours(22 * 60, 8 * 60)) =
        SettingsUi(
            stack = persistentListOf(SettingsPage.Notifications),
            notifications = NotificationFacts(blocked = blocked, quietHours = quiet),
        )

    private fun inLocale(tag: String, block: () -> Unit) {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(tag))
        try {
            block()
        } finally {
            Locale.setDefault(before)
        }
    }

    private fun ComposeUiTest.show(
        ui: SettingsUi,
        actions: RecordingActions = RecordingActions(),
        locale: String = "en",
        scale: Float = 1f,
    ) {
        setContent {
            SettingsThemed(locale = locale, fontScale = scale, width = 360f) { SettingsScreen(ui, actions) }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.wifiLayouts(): List<TextLayoutResult> {
        val drawsWifi =
            SemanticsMatcher("draws Wi-Fi") { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { wifi.containsMatchIn(it.text) }
            }
        return onAllNodes(drawsWifi, useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
            mutableListOf<TextLayoutResult>().also {
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it)
            }
        }
    }

    @Test
    fun `B-SET-644 the blocked reason is on the page once`() = inLocale("en") {
        runDesktopComposeUiTest(360, 2600) {
            show(page(blocked = true))
            onAllNodesWithText(why, substring = true, useUnmergedTree = true).assertCountEquals(1)
        }
    }

    @Test
    fun `B-SET-644 blocked quiet hours rows are disabled and show only their time`() = inLocale("en") {
        for (quiet in listOf(QuietHours(22 * 60, 8 * 60), QuietHours(8 * 60, 8 * 60))) {
            runDesktopComposeUiTest(360, 2600) {
                val actions = RecordingActions()
                show(page(blocked = true, quiet = quiet), actions)
                val start = if (quiet.allDay) "08:00" else "22:00"
                for ((row, time) in listOf("Quiet hours start" to start, "Quiet hours end" to "08:00")) {
                    val node = onNodeWithText(row).performScrollTo()
                    node.assertIsNotEnabled().assertTextContains(time)
                    val words = node.fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
                    assertEquals(listOf(row, time), words, "the row says its name and its time, nothing else")
                    node.performClick()
                }
                assertEquals(emptyList(), actions.calls, "a blocked time row opens nothing")
            }
        }
    }

    @Test
    fun `B-SET-644 allowed quiet hours rows still open their time lists`() = inLocale("en") {
        runDesktopComposeUiTest(360, 2600) {
            val actions = RecordingActions()
            show(page(blocked = false), actions)
            onAllNodesWithText(why, substring = true, useUnmergedTree = true).assertCountEquals(0)
            for (row in listOf("Quiet hours start", "Quiet hours end")) {
                onNodeWithText(row).performScrollTo().assertIsEnabled().performClick()
            }
            val opened = listOf(true, false).map { "open:${SettingsPage.QuietTime(start = it)}" }
            assertEquals(opened, actions.calls)
        }
    }

    @Test
    fun `B-SET-644 Wi-Fi is never split across lines at 360 dp`() {
        for (locale in listOf("en", "es", "fr", "id", "it", "pt", "ru", "vi")) {
            for (scale in listOf(1f, 1.3f)) {
                inLocale(locale) {
                    runDesktopComposeUiTest(360, 2600) {
                        show(page(blocked = true), locale = locale, scale = scale)
                        val layouts = wifiLayouts()
                        assertTrue(layouts.size >= 2, "the switch and its detail name Wi-Fi ($locale)")
                        for (layout in layouts) assertWhole(layout, "$locale at $scale")
                    }
                }
            }
        }
    }

    private fun assertWhole(layout: TextLayoutResult, where: String) {
        val text = layout.layoutInput.text.text
        for (word in wifi.findAll(text)) {
            val first = layout.getLineForOffset(word.range.first)
            val last = layout.getLineForOffset(word.range.last)
            assertEquals(first, last, "Wi-Fi is split in \"$text\" ($where)")
        }
    }
}
