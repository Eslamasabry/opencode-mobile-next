@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package io.github.eslamasabry.oc.feature.phonesetup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.engine.runtime.setup.ComponentProgress
import io.github.eslamasabry.oc.engine.runtime.setup.ComponentState
import io.github.eslamasabry.oc.engine.runtime.setup.SetupComponent
import io.github.eslamasabry.oc.engine.runtime.setup.SetupDeviceInfo
import io.github.eslamasabry.oc.engine.runtime.setup.SetupError
import io.github.eslamasabry.oc.engine.runtime.setup.SetupProgress
import io.github.eslamasabry.oc.engine.runtime.setup.SetupState
import io.github.eslamasabry.oc.feature.phonesetup.presentation.SetupJourneyActions
import io.github.eslamasabry.oc.feature.phonesetup.presentation.SetupJourneyUi
import io.github.eslamasabry.oc.feature.phonesetup.presentation.SetupOptions
import io.github.eslamasabry.oc.feature.phonesetup.ui.SetupJourneyScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The stop when the setup shell in built-in Linux is not root in either proot mode (#164): one plain message, no
 * probe text on the page. Pictures for a person to look at are written to build/linux-not-root/: English light and
 * dark and Arabic light, at 360 and 438 dp, text scale 1.0 and 0.85.
 */
class LinuxNotRootScreenTest {
    private class Actions : SetupJourneyActions {
        override fun back() = Unit

        override fun retry() = Unit

        override fun toggle(id: String, checked: Boolean) = Unit

        override fun accept() = Unit

        override fun start() = Unit

        override fun customize() = Unit

        override fun continueSetup() = Unit

        override fun askStop() = Unit

        override fun cancelConfirm() = Unit

        override fun confirmStop() = Unit

        override fun askRemoveVoice() = Unit

        override fun confirmRemoveVoice() = Unit

        override fun openStorage() = Unit

        override fun done() = Unit
    }

    private val registry =
        listOf(
            SetupComponent("linux", "Linux base", "Linux base", "true", "", required = true),
            SetupComponent("node", "Node.js", "Node.js", "true", "true", dependsOn = listOf("linux"), required = true),
            SetupComponent(
                "opencode", "OpenCode", "OpenCode", "true", "true", dependsOn = listOf("node"), required = true,
            ),
        )

    private val failed =
        SetupProgress(
            SetupState.Failed,
            listOf(
                ComponentProgress("linux", ComponentState.Failed, error = SetupError.LinuxNotRoot),
                ComponentProgress("node", ComponentState.Pending),
                ComponentProgress("opencode", ComponentState.Pending),
            ),
            0.1,
            current = "linux",
            error = SetupError.LinuxNotRoot,
            logTail = "[oc] Linux probe failed (normal=uid 10123, compat=uid 10123)",
            jobId = "setup-1",
        )

    private val state =
        SetupJourneyUi(
            checking = false,
            progress = failed,
            options = SetupOptions(registry, emptySet(), SetupDeviceInfo(listOf("arm64-v8a"), 8192, 10_000_000_000)),
        )

    private val message =
        "Built-in Linux on this phone did not give setup administrator rights, also in compatibility mode, " +
            "so setup stopped before installing anything. Continue setup to try again. Details show what it found."

    @Test
    fun `B-SETUP-049 the not-root stop shows one plain message and no technical text`() =
        runComposeUiTest {
            setContent {
                KitTheme(
                    platform = DesktopKitPlatform(),
                    appearance = KitAppearance(motion = MotionLevel.Off),
                    localeTag = "en",
                    stillFrame = true,
                ) {
                    SetupJourneyScreen(state, Actions())
                }
            }
            val shown = onAllNodesWithText(message).fetchSemanticsNodes()
            assertTrue(shown.isNotEmpty(), "the plain message is missing")
            onAllNodesWithText("[oc] Linux probe", substring = true).assertCountEquals(0)
            onAllNodesWithText("uid 10123", substring = true).assertCountEquals(0)
        }

    private class Look(val name: String, val locale: String, val dark: Boolean)

    private val looks =
        listOf(Look("en_light", "en", false), Look("en_dark", "en", true), Look("ar_light", "ar", false))

    /** Phone windows in dp: a small phone (Galaxy S22 class) and a large one. */
    private val phones = listOf(360 to 800, 438 to 973)

    private val textScales = listOf(1f, 0.85f)

    /**
     * The stop page in [look] on a phone of [width] x [height] dp at text scale [scale], rendered as the setup goldens
     * are (FlutterGoldenGate.render): the test window is the phone, so the kit sees a compact window (it reads the
     * window, not a box inside it); density 1 with the text scale; and the default locale set, so `ar` resolves the
     * Arabic words, not only the mirrored layout.
     */
    private fun show(look: Look, width: Int, height: Int, scale: Float, block: ComposeUiTest.() -> Unit) {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(look.locale))
        try {
            runDesktopComposeUiTest(width, height) {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = scale)) {
                        KitTheme(
                            platform = DesktopKitPlatform(),
                            appearance =
                                KitAppearance(
                                    mode = if (look.dark) AppearanceMode.Dark else AppearanceMode.Light,
                                    motion = MotionLevel.Off,
                                ),
                            localeTag = look.locale,
                            stillFrame = true,
                        ) {
                            Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                                SetupJourneyScreen(state, Actions())
                            }
                        }
                    }
                }
                waitForIdle()
                block()
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    /** Every drawn line that ends inside a word, or is cut with an ellipsis. */
    private fun ComposeUiTest.cutWords(): List<String> =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .flatMap { node ->
                val layouts = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                layouts.flatMap(::cutsIn)
            }

    private fun cutsIn(layout: TextLayoutResult): List<String> {
        val text = layout.layoutInput.text.text
        return (0 until layout.lineCount).mapNotNull { line ->
            val end = layout.getLineEnd(line)
            when {
                layout.isLineEllipsized(line) -> "cut with an ellipsis: '$text'"
                end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit() ->
                    "broken mid-word at $end: '$text'"
                else -> null
            }
        }
    }

    @Test
    fun `B-SETUP-049 at phone width the stop is one column of whole words, Arabic in Arabic`() {
        val problems = mutableListOf<String>()
        for (look in looks) for ((width, height) in phones) for (scale in textScales) {
            show(look, width, height, scale) {
                val where = "${look.name} at $width dp, text $scale"
                cutWords().forEach { problems += "$where: $it" }
                if (detailsBeside()) problems += "$where: Setup details drawn beside the message"
                problems += wrongLanguage(look.locale).map { "$where: $it" }
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    private fun ComposeUiTest.detailsBeside(): Boolean {
        val details = onAllNodesWithText("Setup details")
        return (0 until details.fetchSemanticsNodes().size).any {
            try {
                details[it].assertIsNotDisplayed()
                false
            } catch (_: AssertionError) {
                true
            }
        }
    }

    private fun ComposeUiTest.wrongLanguage(locale: String): List<String> {
        val english = onAllNodesWithText(message).fetchSemanticsNodes().size
        val arabic = onAllNodesWithText("صلاحيات المسؤول", substring = true).fetchSemanticsNodes().size
        return when {
            locale == "ar" && english > 0 -> listOf("the Arabic page shows the English message")
            locale == "ar" && arabic == 0 -> listOf("the Arabic message is missing")
            locale != "ar" && english == 0 -> listOf("the message is missing")
            else -> emptyList()
        }
    }

    @Test
    fun `B-SETUP-049 pictures in light, dark and Arabic`() {
        val out = File("build/linux-not-root").apply { mkdirs() }
        for (look in looks) for ((width, height) in phones) for (scale in textScales) {
            show(look, width, height, scale) {
                mainClock.advanceTimeBy(SETTLE_MS)
                waitForIdle()
                val picture = onAllNodes(isRoot())[0].captureToImage().toAwtImage()
                ImageIO.write(picture, "png", File(out, pictureName(look, width, scale)))
            }
        }
    }

    /** 360 dp at text 1.0 keeps the first pictures' names; the other phones and scales say what they are. */
    private fun pictureName(look: Look, width: Int, scale: Float): String {
        val phone = if (width == 360) "" else "_$width"
        val text = if (scale == 1f) "" else "_text085"
        val size = if (phone.isEmpty() && text.isNotEmpty()) "_360" else phone
        return "linux_not_root_${look.name}$size$text.png"
    }

    private companion object {
        const val SETTLE_MS = 1_200L
    }
}
