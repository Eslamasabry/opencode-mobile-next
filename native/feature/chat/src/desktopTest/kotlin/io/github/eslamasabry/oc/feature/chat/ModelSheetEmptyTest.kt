package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.feature.chat.composer.ModelSheet
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerActions
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** B-CHAT-105: an empty model list is no dead end: "Try again" reads it again, and a list that arrives is shown. */
@OptIn(ExperimentalTestApi::class)
class ModelSheetEmptyTest {
    private class Actions : BasicComposerActions {
        var loads = 0

        override fun draftChanged(text: String) = Unit

        override suspend fun send(text: String): Boolean = true

        override fun loadModels() {
            loads++
        }

        override suspend fun selectModel(choice: ComposerModel?, variant: String): Boolean = true
    }

    @Composable
    private fun Sheet(models: ComposerModels, actions: Actions, density: Float, scale: Float, mode: AppearanceMode) {
        CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance = KitAppearance(mode = mode, motion = MotionLevel.Off),
                stillFrame = true,
                localeTag = "en",
            ) {
                Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                    KitSheetHost {
                        ModelSheet(true, "p/s", models, actions, onDismiss = {})
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.assertWhole(text: String, scale: Float) {
        val b = onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        assertTrue(b.left >= 0f && b.right <= 360f, "'$text' is whole inside 360 dp at text $scale: $b")
    }

    private fun retries(scale: Float) =
        kitUiTest(360, 800) {
            val actions = Actions()
            setContent { Sheet(ComposerModels(), actions, 1f, scale, AppearanceMode.Dark) }
            waitForIdle()
            onNodeWithText(EMPTY).assertIsDisplayed()
            val before = actions.loads
            onNodeWithText(RETRY).assertIsDisplayed()
            assertWhole(RETRY, scale)
            onNodeWithText(RETRY).performClick()
            waitForIdle()
            assertEquals(before + 1, actions.loads, "Try again reads the list once more")
        }

    @Test
    fun `B-CHAT-105 an empty model list offers Try again, whole at 360 dp, text 1_0`() = retries(1f)

    @Test
    fun `B-CHAT-105 an empty model list offers Try again, whole at 360 dp, text 1_3`() = retries(1.3f)

    @Test
    fun `B-CHAT-105 an open empty sheet waits while the list is read and shows it when it arrives`() =
        kitUiTest(360, 800) {
            val actions = Actions()
            var models by mutableStateOf(ComposerModels())
            setContent { Sheet(models, actions, 1f, 1f, AppearanceMode.Dark) }
            waitForIdle()
            onNodeWithText(RETRY).assertIsDisplayed()
            mainClock.advanceTimeBy(WAIT_MS)
            waitForIdle()
            models = ComposerModels(loading = true)
            waitForIdle()
            onAllNodesWithText(EMPTY).assertCountEquals(0)
            onAllNodesWithText(RETRY).assertCountEquals(0)
            // Let the loading row stay on screen past the flicker blink window before the models arrive.
            mainClock.advanceTimeBy(WAIT_MS)
            waitForIdle()
            models = ComposerModels(choices = listOf(ComposerModel("prov", "m1", "Model One", true)))
            waitForIdle()
            onNodeWithText("Model One").assertIsDisplayed()
            onAllNodesWithText(RETRY).assertCountEquals(0)
        }

    /** The empty sheet at 360 dp, density 3, both modes, text 1.0 and 1.3, for review. */
    @Test
    fun `B-CHAT-105 render the empty model sheet at 360 dp`() {
        val out =
            (
                System.getenv("MODEL_SHEET_EMPTY_OUT")?.let(::File)
                    ?: File(System.getProperty("user.home"), "render-out")
                        .takeIf { it.isDirectory }
                        ?.resolve("model-sheet-empty")
                    ?: File("build/model-sheet-empty-render")
            ).also(File::mkdirs)
        for (mode in listOf(AppearanceMode.Dark, AppearanceMode.Light)) {
            for (scale in listOf(1.0f, 1.3f)) {
                kitUiTest(1080, 2200) {
                    setContent { Sheet(ComposerModels(), Actions(), 3f, scale, mode) }
                    waitForIdle()
                    val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
                    ImageIO.write(image, "png", File(out, "sheet-empty-${mode.name.lowercase()}-$scale.png"))
                    assertEquals(1080, image.width)
                }
            }
        }
    }

    private companion object {
        const val EMPTY = "No models are available right now."
        const val RETRY = "Try again"
        const val WAIT_MS = 200L
    }
}
