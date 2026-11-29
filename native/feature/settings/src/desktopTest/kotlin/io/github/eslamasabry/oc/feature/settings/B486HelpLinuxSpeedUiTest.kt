package io.github.eslamasabry.oc.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.feature.settings.presentation.LinuxSpeedFacts
import io.github.eslamasabry.oc.feature.settings.presentation.LinuxSpeedMode
import io.github.eslamasabry.oc.feature.settings.presentation.LinuxSpeedSetting
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsGroupId
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsPage
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsPresenter
import io.github.eslamasabry.oc.feature.settings.ui.SettingsScreen
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.helpLinuxSpeedCompatible
import io.github.eslamasabry.oc.ui.words.res.helpLinuxSpeedCompatibleSummary
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.stringResource

/**
 * B-486: proves Settings > Help shows ONE read-only 'Phone Linux speed' row (no manual retry row),
 * whose value and supporting text agree in both Fast and Compatible modes, hides the row when
 * built-in Linux is not installed, and captures after renders at 360 dp (light/dark, 1.0/1.3).
 */
@OptIn(ExperimentalTestApi::class)
class B486HelpLinuxSpeedUiTest {
    private val out = File("build/renders/agents-fast-cold-start").also { it.mkdirs() }
    private val savedLocale: Locale = Locale.getDefault()

    @AfterTest
    fun restoreLocale() = Locale.setDefault(savedLocale)

    private class FakeLinuxSpeed(initial: LinuxSpeedFacts) : LinuxSpeedSetting {
        val flow = MutableStateFlow(initial)
        override val facts: StateFlow<LinuxSpeedFacts> = flow
        var refreshCalls = 0

        override fun refresh() {
            refreshCalls++
        }

        override suspend fun tryFastMode(): Outcome<LinuxSpeedMode> = Outcome.Ok(flow.value.mode)
    }

    /** The Help page over [port], built the way the app builds it. */
    @Composable
    private fun HelpPage(port: LinuxSpeedSetting, dark: Boolean, scale: Float, locale: String = "en") {
        SettingsThemed(dark = dark, locale = locale, fontScale = scale, width = 360f) {
            val scope = rememberCoroutineScope()
            val presenter =
                remember {
                    SettingsPresenter(
                        scope,
                        MutableStateFlow(phoneFacts()),
                        FakeChoices(),
                        RecordingOpeners(),
                    ).also {
                        it.bindLinuxSpeed(port)
                        it.onOpen(SettingsPage.Group(SettingsGroupId.Help))
                    }
                }
            val state by presenter.state.collectAsState()
            SettingsScreen(state, presenter)
        }
    }

    /** Whether [text] is drawn whole: no line cut and no "…". */
    private fun ComposeUiTest.drawnWhole(text: String): Boolean {
        val node = onNodeWithText(text, useUnmergedTree = true).performScrollTo().fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(results)
        val layout = results.single()
        return !layout.hasVisualOverflow && (0 until layout.lineCount).none(layout::isLineEllipsized)
    }

    @Test
    fun `B-SET-486 Help shows one read-only Fast row without retry row and captures renders`() {
        Locale.setDefault(Locale.ENGLISH)
        val variants =
            listOf(
                Triple("light-10", false, 1.0f),
                Triple("dark-10", true, 1.0f),
                Triple("light-13", false, 1.3f),
                Triple("dark-13", true, 1.3f),
            )
        for ((name, dark, scale) in variants) {
            val port = FakeLinuxSpeed(LinuxSpeedFacts(installed = true, mode = LinuxSpeedMode.Fast))
            runDesktopComposeUiTest(360, 800) {
                setContent { HelpPage(port, dark, scale) }
                waitForIdle()
                onNodeWithText("Phone Linux speed").performScrollTo().assertIsDisplayed()
                onNodeWithTag("settings-help-linux-speed").assert(!hasClickAction())
                onNodeWithText("Fast").assertIsDisplayed()
                onNodeWithText(FAST_SUMMARY).assertIsDisplayed()
                assertTrue(drawnWhole(FAST_SUMMARY), "Fast summary is cut at 360 dp, text $scale")
                onNodeWithText("Try fast mode again").assertDoesNotExist()
                onNodeWithTag("settings-help-try-fast-mode").assertDoesNotExist()
                assertTrue(port.refreshCalls >= 1, "opening Help must refresh the phone Linux speed mode")
                ImageIO.write(
                    onRoot().captureToImage().toAwtImage(),
                    "png",
                    File(out, "after-help-fast-$name.png"),
                )
            }
        }
    }

    @Test
    fun `B-SET-486 Help shows one read-only Compatible row with auto-retry copy and captures renders`() {
        Locale.setDefault(Locale.ENGLISH)
        val variants =
            listOf(
                Triple("light-10", false, 1.0f),
                Triple("dark-10", true, 1.0f),
                Triple("light-13", false, 1.3f),
                Triple("dark-13", true, 1.3f),
            )
        for ((name, dark, scale) in variants) {
            val port = FakeLinuxSpeed(LinuxSpeedFacts(installed = true, mode = LinuxSpeedMode.Compatible))
            runDesktopComposeUiTest(360, 800) {
                setContent { HelpPage(port, dark, scale) }
                waitForIdle()
                onNodeWithText("Phone Linux speed").performScrollTo().assertIsDisplayed()
                onNodeWithTag("settings-help-linux-speed").assert(!hasClickAction())
                onNodeWithText(COMPAT_VALUE).assertIsDisplayed()
                onNodeWithText(COMPAT_SUMMARY).assertIsDisplayed()
                assertTrue(drawnWhole(COMPAT_SUMMARY), "Compatible summary is cut at 360 dp, text $scale")
                onNodeWithText("Try fast mode again").assertDoesNotExist()
                onNodeWithTag("settings-help-try-fast-mode").assertDoesNotExist()
                onNodeWithText("Could not test fast mode right now. Compatible mode is kept.").assertDoesNotExist()
                ImageIO.write(
                    onRoot().captureToImage().toAwtImage(),
                    "png",
                    File(out, "after-help-compat-$name.png"),
                )
            }
        }
    }

    @Test
    fun `B-SET-486 Compatible row words are translated and drawn whole in every language at 360 dp`() {
        val compat = LinuxSpeedFacts(installed = true, mode = LinuxSpeedMode.Compatible)
        val cut = mutableListOf<String>()
        for (tag in LANGUAGES) {
            Locale.setDefault(Locale.forLanguageTag(tag))
            runDesktopComposeUiTest(360, 800) {
                var valueWords = ""
                var summaryWords = ""
                setContent {
                    valueWords = stringResource(Res.string.helpLinuxSpeedCompatible)
                    summaryWords = stringResource(Res.string.helpLinuxSpeedCompatibleSummary)
                    HelpPage(FakeLinuxSpeed(compat), dark = false, scale = 1.3f, locale = tag)
                }
                waitForIdle()
                if (tag != "en") {
                    assertTrue(summaryWords != COMPAT_SUMMARY, "$tag still reads the English summary")
                }
                if (!drawnWhole(valueWords) || !drawnWhole(summaryWords)) cut += tag
                if (tag == "ru") {
                    ImageIO.write(
                        onRoot().captureToImage().toAwtImage(),
                        "png",
                        File(out, "after-help-compat-ru-light-13.png"),
                    )
                }
            }
        }
        assertEquals(emptyList(), cut, "the Compatible row words are cut at 360 dp, text 1.3")
    }

    @Test
    fun `B-SET-486 Help updates row automatically when mode flips to Fast and hides when not installed`() {
        Locale.setDefault(Locale.ENGLISH)
        val port = FakeLinuxSpeed(LinuxSpeedFacts(installed = true, mode = LinuxSpeedMode.Compatible))
        runDesktopComposeUiTest(360, 800) {
            setContent { HelpPage(port, dark = false, scale = 1.0f) }
            waitForIdle()
            onNodeWithText(COMPAT_VALUE).performScrollTo().assertIsDisplayed()
            onNodeWithText(COMPAT_SUMMARY).assertIsDisplayed()
            onNodeWithTag("settings-help-try-fast-mode").assertDoesNotExist()

            // Automatic background retry flips the mode to Fast without any user tap.
            port.flow.value = LinuxSpeedFacts(installed = true, mode = LinuxSpeedMode.Fast)
            waitForIdle()
            onNodeWithText("Fast").performScrollTo().assertIsDisplayed()
            onNodeWithText(FAST_SUMMARY).assertIsDisplayed()
            onNodeWithTag("settings-help-try-fast-mode").assertDoesNotExist()
        }

        val notInstalled = FakeLinuxSpeed(LinuxSpeedFacts(installed = false))
        runDesktopComposeUiTest(360, 800) {
            setContent { HelpPage(notInstalled, dark = false, scale = 1.0f) }
            waitForIdle()
            onNodeWithTag("settings-help-linux-speed").assertDoesNotExist()
        }
    }

    private companion object {
        const val FAST_SUMMARY = "Running in fast mode."
        const val COMPAT_VALUE = "Compatible"
        const val COMPAT_SUMMARY = "Compatible, tries fast again by itself."

        /** English and every language the words are translated into. */
        val LANGUAGES = listOf("en", "ar", "es", "fr", "id", "it", "ja", "pt", "ru", "vi", "zh")
    }
}
