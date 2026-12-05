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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.eslamasabry.oc.core.data.kv.FlutterPrefsCodec
import io.github.eslamasabry.oc.core.data.kv.InMemoryPrefsBackend
import io.github.eslamasabry.oc.core.data.kv.JavaListDecoder
import io.github.eslamasabry.oc.core.data.kv.PrefsKeyValueStore
import io.github.eslamasabry.oc.core.data.lane.DefaultWriterLanes
import io.github.eslamasabry.oc.core.data.migration.StateMigrationGate
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.composer.phrases.StarterKind
import io.github.eslamasabry.oc.engine.settings.teaching.TeachingIds
import io.github.eslamasabry.oc.engine.settings.teaching.TeachingSource
import io.github.eslamasabry.oc.engine.settings.teaching.TipController
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import io.github.eslamasabry.oc.feature.chat.composer.BasicComposer
import io.github.eslamasabry.oc.feature.chat.composer.ComposerChrome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerHost
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerActions
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerUi
import io.github.eslamasabry.oc.feature.chat.presentation.ChatActions
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPhase
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.presentation.ChatUi
import io.github.eslamasabry.oc.feature.chat.start.presentation.ChatStartActions
import io.github.eslamasabry.oc.feature.chat.start.presentation.ChatStartUi
import io.github.eslamasabry.oc.feature.chat.ui.ChatScreen
import io.github.eslamasabry.oc.feature.chat.ui.MessageTeachingScope
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * B-L10N-020: the two chat tips teach the gestures the page really has. A tap on a settled message opens its menu and
 * a hold on its words selects them where they stand (KitMessageActions), so neither tip may still promise a hold for
 * the message's actions. Each case captures the real screen at 360 dp first, then compares the tip's visible words and
 * proves nothing is cut at text 1.0 and at 1.3.
 */
@OptIn(ExperimentalTestApi::class)
class ChatTipWordingTest {
    private val composerActions =
        object : BasicComposerActions {
            override fun draftChanged(text: String) = Unit

            override suspend fun send(text: String) = true

            override suspend fun selectModel(choice: ComposerModel?, variant: String) = true
        }

    private val composer =
        object : ComposerHost {
            @Composable
            override fun Composer(target: ComposerTarget, chrome: ComposerChrome, modifier: Modifier) {
                BasicComposer(
                    BasicComposerUi(
                        available = true,
                        sending = false,
                        steers = true,
                        targetKey = "tips",
                        models = ComposerModels(usesDefault = true),
                        filesAvailable = true,
                    ),
                    composerActions,
                    chrome,
                    modifier,
                )
            }
        }

    private val startActions =
        object : ChatStartActions {
            override fun chooseStarter(kind: StarterKind, label: String) = Unit

            override fun insertDone(id: Long) = Unit
        }

    /** The English Solid theme with motion off, on a 360 dp phone whose text is [scale]. */
    @Composable
    private fun Scene(scale: Float, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
            KitTheme(
                appearance =
                    KitAppearance(mode = AppearanceMode.Dark, style = Style.Solid, motion = MotionLevel.Off),
                platform = DesktopKitPlatform(),
                localeTag = "en",
                stillFrame = true,
            ) {
                CompositionLocalProvider(LocalKitRedactor provides Redactor()) {
                    Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) { content() }
                }
            }
        }
    }

    /** An empty live chat: its start area and the tip under the name. */
    private fun KitUiTest.showStart(scale: Float) {
        val actions: ChatActions = ChatPresenter(FakeChatWorld(), RecordingNavigator(), Immediate)
        val state = ChatUi.loading(Ref).copy(title = "Tip wording", phase = ChatPhase.Live)
        setContent {
            Scene(scale) {
                ChatScreen(
                    state,
                    actions,
                    composer,
                    start = ChatStartUi(emptyEligible = true),
                    startActions = startActions,
                )
            }
        }
        waitForIdle()
    }

    /** One finished turn, whose reply footer teaches where Details is. */
    private fun KitUiTest.showDetails(scale: Float) {
        val rows: Array<TranscriptRow> = arrayOf(prompt("u1", PROMPT), block("u1", "a1", "p", 0, REPLY), footer("u1"))
        val world = FakeChatWorld().also { it.transcript.value = stateOf(*rows) }
        val actions: ChatActions = ChatPresenter(world, RecordingNavigator(), Immediate)
        val state =
            ChatUi.loading(Ref).copy(
                title = "Tip wording",
                phase = ChatPhase.Live,
                rows = rows.toList().asReversed().toPersistentList(),
            )
        val controller = teachingController()
        val source = TeachingSource { controller }
        val lifecycle = ResumedLifecycleOwner()
        var eligible by mutableStateOf(false)
        setContent {
            Scene(scale) {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                    MessageTeachingScope(source = source, eligible = eligible, blocked = false) {
                        KitSheetHost {
                            ChatScreen(state, actions, composer, facts = completedReplyFacts)
                        }
                    }
                }
            }
        }
        waitForIdle()
        onNodeWithTag("chat-turn-footer", useUnmergedTree = true).assertIsDisplayed()
        // Let the scope load its controller before the completed reply becomes eligible for teaching.
        mainClock.autoAdvance = false
        runOnUiThread { eligible = true }
        mainClock.advanceTimeUntil(1_000) { controller.isActive(TeachingIds.MessageDetails) }
        // Draw the in-window bubble within its four-second display window.
        mainClock.advanceTimeBy(250)
    }

    /** Captures the page, then proves the tip's visible words and that nothing of them is cut. */
    private fun KitUiTest.prove(tag: String, expected: String, picture: String) {
        val matching = onAllNodes(hasTestTag(tag), useUnmergedTree = true)
        waitUntil("the $picture tip is present", 2_000) { matching.fetchSemanticsNodes().size == 1 }
        val tip = onNodeWithTag(tag, useUnmergedTree = true)
        tip.assertIsDisplayed()
        val node = tip.fetchSemanticsNode()
        val shown = node.words()
        shoot(picture)
        assertEquals(expected, shown, "Visible tip: $shown")
        whole(tip, node, picture)
    }

    /** The page as a person sees it now, for the render pull (`build/renders`, copied back after the run). */
    private fun KitUiTest.shoot(name: String) {
        val out = File("build/renders").also(File::mkdirs)
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    /** Every line of the tip is laid out for real, whole, and inside the 360 dp screen. */
    private fun whole(tip: SemanticsNodeInteraction, node: SemanticsNode, what: String) {
        val lines = node.wordNodes()
        assertTrue(lines.isNotEmpty(), "$what: the tip lays its words out")
        for (line in lines) {
            val layouts = mutableListOf<TextLayoutResult>()
            line.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            assertTrue(layouts.isNotEmpty(), "$what: real text layout is inspectable")
            for (layout in layouts) {
                assertFalse(layout.hasVisualOverflow, "$what: no visual overflow")
                assertTrue((0 until layout.lineCount).none(layout::isLineEllipsized), "$what: no ellipsized line")
                val room = line.boundsInRoot.width + 1
                assertTrue(layout.size.width <= room, "$what: text cannot extend beyond its visible bounds")
            }
        }
        val bounds = tip.getUnclippedBoundsInRoot()
        assertTrue(bounds.left.value >= 0 && bounds.right.value <= WIDTH, "$what: inside the 360 dp screen")
        assertTrue(bounds.top.value >= 0 && bounds.bottom.value <= HEIGHT, "$what: inside the 800 dp screen")
    }

    /** Every node under this one that lays its own words out. */
    private fun SemanticsNode.wordNodes(): List<SemanticsNode> {
        val own = if (config.getOrNull(SemanticsActions.GetTextLayoutResult) != null) listOf(this) else emptyList()
        return own + children.flatMap { it.wordNodes() }
    }

    /** The words this node shows, as one line. */
    private fun SemanticsNode.words(): String =
        wordNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.joinToString("") { it.text }

    /** A fresh teaching controller over preferences held in memory. */
    private fun teachingController(): TipController {
        val store =
            PrefsKeyValueStore(
                InMemoryPrefsBackend(),
                FlutterPrefsCodec(JavaListDecoder.Unsupported),
                StateMigrationGate.alwaysOpen(),
                Dispatchers.Unconfined,
            )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        return TipController(store, DefaultWriterLanes(), FixedClock, scope)
    }

    private class ResumedLifecycleOwner : LifecycleOwner {
        override val lifecycle: Lifecycle =
            LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private object FixedClock : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(1_795_000_000_000)
    }

    @Test
    fun `B-L10N-020 the chat start tip teaches the tap and the hold at text 1_0`() =
        kitUiTest(WIDTH, HEIGHT) {
            showStart(1.0f)
            prove("chat-start-tip", START_TIP, "chat-tip-start-360dp-1.0")
        }

    @Test
    fun `B-L10N-020 the chat start tip teaches the tap and the hold at text 1_3`() =
        kitUiTest(WIDTH, HEIGHT) {
            showStart(1.3f)
            prove("chat-start-tip", START_TIP, "chat-tip-start-360dp-1.3")
        }

    @Test
    fun `B-L10N-020 the message details tip teaches the tap and the hold at text 1_0`() =
        kitUiTest(WIDTH, HEIGHT) {
            showDetails(1.0f)
            prove("kit-tip", DETAILS_TIP, "chat-tip-details-360dp-1.0")
        }

    @Test
    fun `B-L10N-020 the message details tip teaches the tap and the hold at text 1_3`() =
        kitUiTest(WIDTH, HEIGHT) {
            showDetails(1.3f)
            prove("kit-tip", DETAILS_TIP, "chat-tip-details-360dp-1.3")
        }

    private companion object {
        const val WIDTH = 360 // dp, at density 1
        const val HEIGHT = 800
        const val PROMPT = "Show me the docs"
        const val REPLY = "The guide lives in the docs folder."
        const val START_TIP = "Type / for commands. Tap a message for its menu. Hold text to select it."
        const val DETAILS_TIP = "Tap a message, then Details, to see its model and timing. Hold text to select it."
    }
}
