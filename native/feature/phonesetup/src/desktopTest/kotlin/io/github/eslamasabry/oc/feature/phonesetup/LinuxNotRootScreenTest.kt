@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package io.github.eslamasabry.oc.feature.phonesetup

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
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
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The stop when the setup shell in built-in Linux is not root in either proot mode (#164): one plain message, no
 * probe text on the page. Pictures for a person to look at are written to build/linux-not-root/ (light, dark, Arabic).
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

    @Test
    fun `B-SETUP-049 pictures in light, dark and Arabic`() {
        val out = File("build/linux-not-root").apply { mkdirs() }
        val looks =
            listOf(Triple("en_light", "en", false), Triple("en_dark", "en", true), Triple("ar_light", "ar", false))
        for ((name, locale, dark) in looks) {
            runComposeUiTest {
                setContent {
                    KitTheme(
                        platform = DesktopKitPlatform(),
                        appearance =
                            KitAppearance(
                                mode = if (dark) AppearanceMode.Dark else AppearanceMode.Light,
                                motion = MotionLevel.Off,
                            ),
                        localeTag = locale,
                        stillFrame = true,
                    ) {
                        Box(Modifier.size(360.dp, 800.dp)) { SetupJourneyScreen(state, Actions()) }
                    }
                }
                waitForIdle()
                val picture = onAllNodes(isRoot())[0].captureToImage().toAwtImage()
                ImageIO.write(picture, "png", File(out, "linux_not_root_$name.png"))
            }
        }
    }
}
