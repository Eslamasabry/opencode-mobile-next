package io.github.eslamasabry.oc.ui.kit.modal

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.generated.FlutterKitTokens
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.InWindow
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.chip.KitThinkingLevels
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The model sheet after the device pass: the keyboard on close, a drag that is not a choice, search in the same frame. */
@OptIn(ExperimentalTestApi::class)
class KitModelSheetDeviceTest {
    private val models = (1..14).map { KitModelOption("opencode", "claude-$it", "Claude $it", providerName = "OpenCode") }

    private class Keyboard : SoftwareKeyboardController {
        var hidden = 0

        override fun hide() {
            hidden++
        }

        override fun show() {}
    }

    private class Scene {
        val chosen = mutableListOf<KitModelOption?>()
        val keyboard = Keyboard()
        var visible by mutableStateOf(true)
        var dismissed = 0
        var level by mutableIntStateOf(0)
    }

    @Composable
    private fun Sheet(scene: Scene, options: List<KitModelOption> = models) {
        CompositionLocalProvider(LocalDensity provides Density(1f, 1f), LocalSoftwareKeyboardController provides scene.keyboard) {
            KitTheme(KitAppearance(motion = MotionLevel.Off), FakeKitPlatform(), "en", stillFrame = true) {
                InWindow(412, 915) {
                    KitSheetHost {
                        KitModelSheet(
                            visible = scene.visible,
                            onDismissRequest = {
                                scene.dismissed++
                                scene.visible = false
                            },
                            options = options,
                            current = null,
                            onChoose = {
                                scene.chosen += it
                                scene.visible = false
                            },
                        )
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    private fun ComposeUiTest.typing(scene: Scene) {
        setContent { Sheet(scene) }
        settle()
        onNodeWithTag("kit-search-field").performClick()
        settle()
        onNodeWithTag("kit-search-field").assertIsFocused()
    }

    @Test
    fun `closing with the close button lets the search field go and asks the keyboard to hide once`() = runComposeUiTest {
        val scene = Scene()
        typing(scene)
        onNode(hasContentDescription("Close")).performClick()
        settle()
        assertEquals(1, scene.keyboard.hidden)
        assertEquals(1, scene.dismissed)
    }

    @Test
    fun `choosing a model lets the search field go and asks the keyboard to hide once`() = runComposeUiTest {
        val scene = Scene()
        typing(scene)
        onNode(hasTestTag("chat-model-choice") and hasText("Claude 3")).performClick()
        settle()
        assertEquals(1, scene.keyboard.hidden)
        assertEquals(1, scene.chosen.size)
    }

    @Test
    fun `the caller closing the sheet from outside (Back, the scrim) also hides the keyboard once`() = runComposeUiTest {
        val scene = Scene()
        typing(scene)
        scene.visible = false
        settle()
        assertEquals(1, scene.keyboard.hidden)
    }

    @Test
    fun `a search field with focus is not focused after the sheet is reopened`() = runComposeUiTest {
        val scene = Scene()
        typing(scene)
        onNode(hasContentDescription("Close")).performClick()
        settle()
        scene.visible = true
        settle()
        onNodeWithTag("kit-search-field").assertIsNotFocused()
    }

    @Test
    fun `a sideways drag on a row never chooses it, a plain tap does`() = runComposeUiTest {
        val scene = Scene()
        setContent { Sheet(scene) }
        settle()
        val row = hasTestTag("chat-model-choice") and hasText("Claude 2")
        onNode(row).performTouchInput {
            down(center)
            moveBy(Offset(30f, 0f))
            moveBy(Offset(30f, 0f))
            up()
        }
        settle()
        assertTrue(scene.chosen.isEmpty(), "a drag of 60 dp to the right chose ${scene.chosen}")
        onNode(row).performTouchInput {
            down(center)
            moveBy(Offset(-30f, 0f))
            moveBy(Offset(-30f, 0f))
            up()
        }
        settle()
        assertTrue(scene.chosen.isEmpty(), "a drag of 60 dp to the left chose ${scene.chosen}")
        onNode(row).performClick()
        settle()
        assertEquals(listOf<KitModelOption?>(models[1]), scene.chosen)
    }

    @Test
    fun `one frame after the query only the matching rows exist`() = runComposeUiTest {
        val scene = Scene()
        setContent { Sheet(scene) }
        settle()
        mainClock.autoAdvance = false
        onNodeWithTag("kit-search-field").performTextInput("Claude 14")
        mainClock.advanceTimeByFrame()
        val rows = onAllNodesWithTag("chat-model-choice").fetchSemanticsNodes().size
        assertEquals(1, rows, "rows after one frame of typing: $rows")
        onNode(hasTestTag("chat-model-choice") and hasText("Claude 14")).assertExists()
        mainClock.autoAdvance = true
    }

    @Test
    fun `Server default leads the single list and each provider page`() = runComposeUiTest {
        val scene = Scene()
        setContent { Sheet(scene) }
        settle()
        onNodeWithText("Server default").assertExists()
    }

    /** One window the sheet is laid out in: its size in dp (1 px each) and the text scale. */
    private data class Room(val name: String, val width: Int, val height: Int, val fontScale: Float)

    /**
     * New conversation's "Choose a model" as a short phone showed it (320 x 568 dp, text 1.3): the sheet started 147 dp
     * below the top, 421 dp tall with its title. A Full sheet is 9/10 of its host, so a 468 dp host gives that height
     * whatever the page above it does. Eight thinking levels, eight models in two providers (search, provider tabs and
     * the stars' empty Favorites tab), Server default offered.
     */
    @Composable
    private fun ReachSheet(scene: Scene, room: Room) {
        val density = Density(1f, room.fontScale)
        val keyboard = scene.keyboard
        CompositionLocalProvider(LocalDensity provides density, LocalSoftwareKeyboardController provides keyboard) {
            KitTheme(KitAppearance(motion = MotionLevel.Off), FakeKitPlatform(), "en", stillFrame = true) {
                InWindow(room.width, room.height) {
                    KitSheetHost {
                        KitModelSheet(
                            visible = scene.visible,
                            onDismissRequest = { scene.visible = false },
                            options = twoProviders,
                            current = null,
                            onChoose = {
                                scene.chosen += it
                                scene.visible = false
                            },
                            onToggleFavorite = {},
                            header = {
                                val pick: (Int) -> Unit = { scene.level = it }
                                KitThinkingLevels("Thinking", LEVELS, scene.level, pick, Modifier.fillMaxWidth())
                            },
                        )
                    }
                }
            }
        }
    }

    private val twoProviders =
        (1..4).map { KitModelOption("anthropic", "claude-$it", "Claude $it", providerName = "Anthropic") } +
            (1..4).map { KitModelOption("openai", "gpt-$it", "GPT $it", providerName = "OpenAI") }

    /** The height of the model list a person can see: its box inside the sheet's (0 when it has none). */
    private fun ComposeUiTest.listViewport(): Float {
        val sheet = onNodeWithTag("kit-sheet").fetchSemanticsNode().boundsInRoot
        val list = onAllNodesWithTag("chat-model-list").fetchSemanticsNodes().firstOrNull()?.boundsInRoot ?: return 0f
        return (minOf(list.bottom, sheet.bottom) - maxOf(list.top, sheet.top)).coerceAtLeast(0f)
    }

    /** How far the thinking levels scroll on their own: 0 when they stand whole and still. */
    private fun ComposeUiTest.headerScrollRange(): Float =
        onNodeWithTag("chat-model-header").fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f

    /**
     * Chooses every level from first to last. Where the levels scroll on their own, each is first brought into view as
     * a finger would; a chip's word is its own (unmerged) node.
     */
    private fun ComposeUiTest.chooseEveryLevel(scene: Scene) {
        val scrolls = SemanticsActions.ScrollBy in onNodeWithTag("chat-model-header").fetchSemanticsNode().config
        LEVELS.forEachIndexed { i, label ->
            val chip = onNode(hasText(label), useUnmergedTree = true)
            if (scrolls) chip.performScrollTo()
            chip.performClick()
            settle()
            assertEquals(i, scene.level, "tapping \"$label\" chose level ${scene.level}")
        }
    }

    @Test
    fun `B-KIT-2051 a short sheet with large text and eight levels keeps a model row and every level in reach`() =
        runDesktopComposeUiTest(SHORT.width, SHORT.height) {
            val scene = Scene()
            setContent { ReachSheet(scene, SHORT) }
            settle()
            val sheet = onNodeWithTag("kit-sheet").fetchSemanticsNode().boundsInRoot.height
            assertEquals(SHEET_DP, sheet, 1f, "the fixture's sheet is the phone's 421 dp")
            val viewport = listViewport()
            assertTrue(viewport >= FlutterKitTokens.MIN_TARGET, "the model list shows $viewport dp of $sheet dp")
            chooseEveryLevel(scene)
            onNodeWithTag("chat-model-list").performScrollToNode(hasText("Claude 4"))
            onNode(hasTestTag("chat-model-choice") and hasText("Claude 4")).performClick()
            settle()
            assertEquals(listOf<KitModelOption?>(twoProviders[3]), scene.chosen, "the tapped model, once")
        }

    @Test
    fun `B-KIT-2051 changing levels or scrolling never chooses a model and one tap chooses once`() =
        runDesktopComposeUiTest(SHORT.width, SHORT.height) {
            val scene = Scene()
            setContent { ReachSheet(scene, SHORT) }
            settle()
            chooseEveryLevel(scene)
            onNodeWithTag("chat-model-header").performTouchInput { swipeDown() }
            settle()
            onNodeWithTag("chat-model-list").performTouchInput { swipeUp() }
            settle()
            onNodeWithTag("chat-model-list").performTouchInput { swipeDown() }
            settle()
            assertTrue(scene.chosen.isEmpty(), "levels and scrolls chose ${scene.chosen}")
            assertEquals(LEVELS.lastIndex, scene.level, "a scroll changed the level")
            onNodeWithTag("chat-model-list").performScrollToNode(hasText("Claude 2"))
            onNode(hasTestTag("chat-model-choice") and hasText("Claude 2")).performClick()
            settle()
            assertEquals(listOf<KitModelOption?>(twoProviders[1]), scene.chosen, "one tap, one choice")
        }

    @Test
    fun `B-KIT-2051 roomy and wide sheets keep the levels whole and still, every room keeps a model row`() {
        val out = File("build/renders/kit-model-reach").also(File::mkdirs)
        val lines = ArrayList<String>()
        val short = ArrayList<String>()
        for (room in listOf(SHORT, ROOMY, WIDE)) {
            runDesktopComposeUiTest(room.width, room.height) {
                val scene = Scene()
                setContent { ReachSheet(scene, room) }
                settle()
                val sheet = onNodeWithTag("kit-sheet").fetchSemanticsNode().boundsInRoot
                val header = onNodeWithTag("chat-model-header").fetchSemanticsNode().boundsInRoot
                val viewport = listViewport()
                val range = headerScrollRange()
                // The picture's name carries the list it shows, so the pulled pictures alone record the measure.
                val picture = File(out, "${room.name}-list${viewport.roundToInt()}dp.png")
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", picture)
                lines += "${room.name} window=${room.width}x${room.height}dp text=${room.fontScale} " +
                    "sheet=${sheet.width}x${sheet.height}dp header=${header.height}dp headerScroll=${range}dp " +
                    "list=${viewport}dp"
                if (viewport < FlutterKitTokens.MIN_TARGET) short += "${room.name}: list $viewport dp"
                if (room != SHORT && range > 0f) short += "${room.name}: the levels scroll by $range dp"
            }
        }
        File(out, "bounds.txt").writeText(lines.joinToString("\n", postfix = "\n"))
        assertTrue(short.isEmpty(), short.joinToString("; ") + "\n" + lines.joinToString("\n"))
    }

    private companion object {
        val LEVELS = listOf("Default", "Low", "Medium", "High", "Extra high", "Max", "ultra", "persistent")
        val SHORT = Room("phone-short-320x421-t13", 320, 468, 1.3f)
        val ROOMY = Room("phone-roomy-412x915-t13", 412, 915, 1.3f)
        val WIDE = Room("wide-1280x800-t10", 1280, 800, 1f)
        const val SHEET_DP = 421f
    }
}
