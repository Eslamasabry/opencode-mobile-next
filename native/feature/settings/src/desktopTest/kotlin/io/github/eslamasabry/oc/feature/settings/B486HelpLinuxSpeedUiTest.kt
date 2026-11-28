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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.feature.settings.presentation.LinuxSpeedFacts
import io.github.eslamasabry.oc.feature.settings.presentation.LinuxSpeedMode
import io.github.eslamasabry.oc.feature.settings.presentation.LinuxSpeedSetting
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsGroupId
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsPage
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsPresenter
import io.github.eslamasabry.oc.feature.settings.ui.SettingsScreen
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.helpLinuxSpeedFastWaiting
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
 * B-486: proves Settings > Help displays phone Linux speed mode in plain words, hides the row
 * when built-in Linux is not installed, offers one tap to try fast mode again when in compatible
 * mode, and captures after renders at 360 dp (light/dark, 1.0/1.3).
 */
@OptIn(ExperimentalTestApi::class)
class B486HelpLinuxSpeedUiTest {
    private val out = File("build/renders/agents-fast-cold-start").also { it.mkdirs() }
    private val savedLocale: Locale = Locale.getDefault()

    @AfterTest
    fun restoreLocale() = Locale.setDefault(savedLocale)

    private class FakeLinuxSpeed(
        initial: LinuxSpeedFacts,
        private val onRetry: () -> Outcome<LinuxSpeedMode> = { Outcome.Ok(LinuxSpeedMode.Fast) },
    ) : LinuxSpeedSetting {
        val flow = MutableStateFlow(initial)
        override val facts: StateFlow<LinuxSpeedFacts> = flow
        var refreshCalls = 0
        var retryCalls = 0

        override fun refresh() {
            refreshCalls++
        }

        override suspend fun tryFastMode(): Outcome<LinuxSpeedMode> {
            retryCalls++
            val result = onRetry()
            if (result is Outcome.Ok) {
                flow.value = flow.value.copy(installed = true, mode = result.value)
            }
            return result
        }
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
    fun `B-SET-486 Help says fast mode works and starts later when a restart had to wait`() {
        Locale.setDefault(Locale.ENGLISH)
        val variants =
            listOf(
                Triple("light-10", false, 1.0f),
                Triple("dark-10", true, 1.0f),
                Triple("light-13", false, 1.3f),
                Triple("dark-13", true, 1.3f),
            )
        for ((name, dark, scale) in variants) {
            val waiting = LinuxSpeedFacts(installed = true, mode = LinuxSpeedMode.Compatible, fastWaiting = true)
            val port = FakeLinuxSpeed(waiting)
            runDesktopComposeUiTest(360, 800) {
                setContent { HelpPage(port, dark, scale) }
                waitForIdle()
                // Still Compatible: something runs that way until its next start. The words say what is true.
                onNodeWithText("Compatible (slower)").performScrollTo().assertIsDisplayed()
                onNodeWithText(WAITING_WORDS).performScrollTo().assertIsDisplayed()
                assertTrue(drawnWhole(WAITING_WORDS), "the words are cut at 360 dp, text $scale")
                onNodeWithText("Could not test fast mode right now. Compatible mode is kept.").assertDoesNotExist()
                onNodeWithText("Try fast mode again").performScrollTo().assertIsDisplayed()
                ImageIO.write(
                    onRoot().captureToImage().toAwtImage(),
                    "png",
                    File(out, "after-help-waiting-$name.png"),
                )
            }
        }
    }

    @Test
    fun `B-SET-486 the waiting words are drawn whole in every language at 360 dp and large text`() {
        val waiting = LinuxSpeedFacts(installed = true, mode = LinuxSpeedMode.Compatible, fastWaiting = true)
        val cut = mutableListOf<String>()
        for (tag in LANGUAGES) {
            Locale.setDefault(Locale.forLanguageTag(tag))
            runDesktopComposeUiTest(360, 800) {
                var words = ""
                setContent {
                    words = stringResource(Res.string.helpLinuxSpeedFastWaiting)
                    HelpPage(FakeLinuxSpeed(waiting), dark = false, scale = 1.3f, locale = tag)
                }
                waitForIdle()
                if (tag != "en") assertTrue(words != WAITING_WORDS, "$tag still reads the English words")
                if (!drawnWhole(words)) cut += tag
                // One long language beside the English pictures, for a person to look at.
                if (tag == "ru") {
                    ImageIO.write(
                        onRoot().captureToImage().toAwtImage(),
                        "png",
                        File(out, "after-help-waiting-ru-light-13.png"),
                    )
                }
            }
        }
        assertEquals(emptyList(), cut, "the waiting words are cut at 360 dp, text 1.3")
    }

    @Test
    fun `B-SET-486 a passed test whose restart waits is not answered as could not test or still needed`() {
        Locale.setDefault(Locale.ENGLISH)
        lateinit var port: FakeLinuxSpeed
        port =
            FakeLinuxSpeed(LinuxSpeedFacts(installed = true, mode = LinuxSpeedMode.Compatible)) {
                // The adapter's answer for this case: the row stays Compatible and says fast mode waits.
                port.flow.value = port.flow.value.copy(fastWaiting = true)
                Outcome.Ok(LinuxSpeedMode.Compatible)
            }
        runDesktopComposeUiTest(360, 800) {
            setContent { HelpPage(port, dark = false, scale = 1.0f) }
            waitForIdle()
            onNodeWithText("Try fast mode again").performScrollTo().performClick()
            waitForIdle()
            assertEquals(1, port.retryCalls)
            onNodeWithText(WAITING_WORDS).performScrollTo().assertIsDisplayed()
            onNodeWithText("This phone still needs compatible mode.").assertDoesNotExist()
            onNodeWithText("Could not test fast mode right now. Compatible mode is kept.").assertDoesNotExist()
            onNodeWithText("Try fast mode again").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun `B-SET-486 Help shows Fast mode in plain words without retry row and captures renders`() {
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
                setContent {
                    SettingsThemed(dark = dark, locale = "en", fontScale = scale, width = 360f) {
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
                waitForIdle()
                onNodeWithText("Phone Linux speed").performScrollTo().assertIsDisplayed()
                onNodeWithText("Fast").assertIsDisplayed()
                onNodeWithText("Running in fast mode.").assertIsDisplayed()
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
    fun `B-SET-486 Help shows Compatible mode and one tap switches back to Fast`() {
        Locale.setDefault(Locale.ENGLISH)
        val variants =
            listOf(
                Triple("light-10", false, 1.0f),
                Triple("dark-10", true, 1.0f),
                Triple("light-13", false, 1.3f),
                Triple("dark-13", true, 1.3f),
            )
        for ((name, dark, scale) in variants) {
            val port =
                FakeLinuxSpeed(LinuxSpeedFacts(installed = true, mode = LinuxSpeedMode.Compatible)) {
                    Outcome.Ok(LinuxSpeedMode.Fast)
                }
            runDesktopComposeUiTest(360, 800) {
                setContent {
                    SettingsThemed(dark = dark, locale = "en", fontScale = scale, width = 360f) {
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
                waitForIdle()
                onNodeWithText("Phone Linux speed").performScrollTo().assertIsDisplayed()
                onNodeWithText("Compatible (slower)").assertIsDisplayed()
                onNodeWithText("Try fast mode again").performScrollTo().assertIsDisplayed()
                ImageIO.write(
                    onRoot().captureToImage().toAwtImage(),
                    "png",
                    File(out, "after-help-compat-$name.png"),
                )
                onNodeWithText("Try fast mode again").performClick()
                waitForIdle()
                assertEquals(1, port.retryCalls)
                onNodeWithText("Fast").assertIsDisplayed()
                onNodeWithText("Fast mode is on again.").assertIsDisplayed()
                onNodeWithTag("settings-help-try-fast-mode").assertDoesNotExist()
            }
        }
    }

    @Test
    fun `B-SET-486 Help stays in Compatible mode with plain words when fast probe still fails`() {
        Locale.setDefault(Locale.ENGLISH)
        val port =
            FakeLinuxSpeed(LinuxSpeedFacts(installed = true, mode = LinuxSpeedMode.Compatible)) {
                Outcome.Ok(LinuxSpeedMode.Compatible)
            }
        runDesktopComposeUiTest(360, 800) {
            setContent {
                SettingsThemed(dark = false, locale = "en", fontScale = 1.0f, width = 360f) {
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
            waitForIdle()
            onNodeWithText("Try fast mode again").performScrollTo().performClick()
            waitForIdle()
            onNodeWithText("Compatible (slower)").assertIsDisplayed()
            onNodeWithText("This phone still needs compatible mode.").assertIsDisplayed()
            onNodeWithText("Try fast mode again").assertIsDisplayed()
        }
    }

    @Test
    fun `B-SET-486 Help reports retry failure plainly and hides row when Linux not installed`() {
        Locale.setDefault(Locale.ENGLISH)
        val failing =
            FakeLinuxSpeed(LinuxSpeedFacts(installed = true, mode = LinuxSpeedMode.Compatible)) {
                Outcome.Failed(Failure.Runtime(RuntimeProblem.Generic))
            }
        runDesktopComposeUiTest(360, 800) {
            setContent {
                SettingsThemed(dark = false, locale = "en", fontScale = 1.0f, width = 360f) {
                    val scope = rememberCoroutineScope()
                    val presenter =
                        remember {
                            SettingsPresenter(
                                scope,
                                MutableStateFlow(phoneFacts()),
                                FakeChoices(),
                                RecordingOpeners(),
                            ).also {
                                it.bindLinuxSpeed(failing)
                                it.onOpen(SettingsPage.Group(SettingsGroupId.Help))
                            }
                        }
                    val state by presenter.state.collectAsState()
                    SettingsScreen(state, presenter)
                }
            }
            waitForIdle()
            onNodeWithText("Try fast mode again").performScrollTo().performClick()
            waitForIdle()
            onNodeWithText("Could not test fast mode right now. Compatible mode is kept.").assertIsDisplayed()
        }

        val notInstalled = FakeLinuxSpeed(LinuxSpeedFacts(installed = false))
        runDesktopComposeUiTest(360, 800) {
            setContent {
                SettingsThemed(dark = false, locale = "en", fontScale = 1.0f, width = 360f) {
                    val scope = rememberCoroutineScope()
                    val presenter =
                        remember {
                            SettingsPresenter(
                                scope,
                                MutableStateFlow(phoneFacts()),
                                FakeChoices(),
                                RecordingOpeners(),
                            ).also {
                                it.bindLinuxSpeed(notInstalled)
                                it.onOpen(SettingsPage.Group(SettingsGroupId.Help))
                            }
                        }
                    val state by presenter.state.collectAsState()
                    SettingsScreen(state, presenter)
                }
            }
            waitForIdle()
            onNodeWithTag("settings-help-linux-speed").assertDoesNotExist()
        }
    }

    private companion object {
        const val WAITING_WORDS =
            "Fast mode works. It starts the next time the phone's Linux restarts, " +
                "or test again when no agent is working."

        /** English and every language the words are translated into. */
        val LANGUAGES = listOf("en", "ar", "es", "fr", "id", "it", "ja", "pt", "ru", "vi", "zh")
    }
}
