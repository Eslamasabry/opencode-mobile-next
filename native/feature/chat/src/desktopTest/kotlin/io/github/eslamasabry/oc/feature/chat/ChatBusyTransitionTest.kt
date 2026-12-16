package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.delivery.TypedKind
import io.github.eslamasabry.oc.engine.transcript.state.RunFacts
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import io.github.eslamasabry.oc.feature.chat.ui.ChatScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.gate.flicker.Allow
import io.github.eslamasabry.oc.ui.gate.flicker.FlickerMode
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiOptions
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import java.io.File
import javax.imageio.ImageIO
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * SHORTEN-04: a reply that starts (RunStarted: the run turns busy) and ends while the "Shorten this conversation?"
 * question is open, in a populated chat. Each frame is read one at a time: the previous turn and the live line take
 * their places at once and never step again; Confirm while the reply runs keeps the box and its stored draft and
 * neither sends nor shortens. The recorder is strict ([FlickerMode.Fail]: the module's baseline is not read). Frames go
 * to `build/renders/` (360 and 438 dp, text 1.0).
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class ChatBusyTransitionTest {
    /** The harness's own typing allowances (TypedCompactSendTest): typing `/compact` opens the suggestions strip. */
    private val typingStrip =
        setOf(
            Allow.jump(
                "#kit-screen-bottom",
                "typing /compact opens or closes the slash-suggestions strip in one frame under MotionLevel.Off",
            ),
            Allow.jump(
                "#chat-turn-footer",
                "KitScreen updates transcript bottom padding one frame after kit-screen-bottom resizes",
            ),
        )

    private val strict = KitUiOptions(mode = FlickerMode.Fail)

    @BeforeTest fun setUpMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun tearDownMain() = Dispatchers.resetMain()

    @Composable
    private fun Scene(motion: MotionLevel, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
            KitTheme(
                appearance = KitAppearance(mode = AppearanceMode.Dark, style = Style.Solid, motion = motion),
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

    private fun KitUiTest.mount(h: TypedCompactSendTest.Harness, motion: MotionLevel = MotionLevel.Off) {
        setContent {
            val scope = rememberCoroutineScope()
            val state by
                remember(h.presenter, scope) {
                    h.presenter.states(scope, EmptyCoroutineContext, SharingStarted.Eagerly)
                }
                    .collectAsState()
            Scene(motion) {
                KitSheetHost {
                    ChatScreen(
                        state = state,
                        actions = h.presenter,
                        composerHost = h.composer,
                        serverCommands = h.world.commands.value,
                    )
                }
            }
        }
        waitForIdle()
    }

    private fun KitUiTest.field() =
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("chat-composer-field")), useUnmergedTree = true)

    private fun KitUiTest.settleStep() {
        mainClock.advanceTimeBy(STEP_MS)
        waitForIdle()
    }

    private fun KitUiTest.tapSend() {
        onNodeWithTag("chat-send-button").performClick()
        settleStep()
    }

    private fun KitUiTest.tapConfirmButton(label: String) {
        onNode(hasAnyAncestor(hasTestTag("kit-confirm-content")) and hasText(label)).performClick()
        settleStep()
    }

    private fun KitUiTest.askShorten() {
        field().performTextInput(TYPED)
        settleStep()
        tapSend()
        onNodeWithText(CONFIRM_TITLE, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun KitUiTest.shoot(name: String) {
        val out = File("build/renders").also(File::mkdirs)
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    /** What a frame shows of the chat: each probe's top and bottom (dp), absent when not drawn. */
    private class Probe(val name: String, val matcher: SemanticsMatcher)

    private class Trace(val what: String, val probes: List<Probe>) {
        val frames = mutableListOf<Map<String, Pair<Float, Float>>>()

        fun text(): String =
            frames.withIndex().joinToString(" | ") { (i, f) ->
                "f$i " + f.entries.joinToString(" ") { (k, v) -> "$k=${v.first.toInt()}-${v.second.toInt()}" }
            }

        /** How many frames [name] stepped on (both frames drawn it, its top moved more than [STILL_DP]). */
        fun steps(name: String): Int =
            frames.zipWithNext().count { (a, b) ->
                val x = a[name]
                val y = b[name]
                x != null && y != null && abs(x.first - y.first) > STILL_DP
            }
    }

    private fun KitUiTest.read(probes: List<Probe>): Map<String, Pair<Float, Float>> =
        probes.mapNotNull { p ->
            onAllNodes(p.matcher, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.let {
                p.name to (it.top to it.bottom)
            }
        }.toMap()

    /** Sets [rows] as the transcript and reads [FRAMES] frames, one at a time, shooting the first few under [shots]. */
    private fun KitUiTest.frames(
        h: TypedCompactSendTest.Harness,
        rows: List<TranscriptRow>,
        busy: Boolean,
        trace: Trace,
        shots: String? = null,
    ) {
        mainClock.autoAdvance = false
        trace.frames += read(trace.probes)
        val revision = h.world.transcript.value.revision + 1
        h.world.transcript.value = stateOf(*rows.toTypedArray(), run = RunFacts(busy = busy), revision = revision)
        repeat(FRAMES) { i ->
            mainClock.advanceTimeByFrame()
            trace.frames += read(trace.probes)
            if (shots != null && i < SHOT_FRAMES) shoot("$shots-f$i")
        }
        mainClock.autoAdvance = true
        waitForIdle()
    }

    /** Rows take their new place at once: the live line never steps once drawn; a row of the prior turn steps once. */
    private fun Trace.assertSteady() {
        val live = steps(LIVE)
        if (live > 0) fail("$what: the live line stepped on $live frame(s) after it was drawn: ${text()}")
        for (row in PRIOR) {
            val n = steps(row)
            if (n > 1) fail("$what: the previous turn's $row stepped on $n frames (one step at most): ${text()}")
        }
    }

    private fun trace(what: String) = Trace(what, chatProbes)

    private val chatProbes =
        listOf(
            Probe("ask", hasText(ASK, substring = true)),
            Probe("answer", hasText(ANSWER, substring = true)),
            Probe(LIVE, hasTestTag("chat-live-line")),
            Probe("footer", hasTestTag("chat-turn-footer")),
            Probe("bottom", hasTestTag("kit-screen-bottom")),
            Probe("pane", hasTestTag("chat-composer-pane")),
            Probe(SLASH, hasTestTag("chat-slash-menu")),
        )

    private val oneTurn = turn(1, ask = ASK, answer = ANSWER)

    /** The journey of the order: Shorten is asked, a reply starts, Confirm is tapped while it runs, the reply ends. */
    private fun KitUiTest.busyJourney(h: TypedCompactSendTest.Harness, width: Int, confirm: Boolean): List<Trace> {
        val name = if (confirm) "shorten-04-confirm" else "shorten-04-control"
        mount(h)
        if (confirm) askShorten()
        shoot("$name-${width}dp-idle")
        val start = trace("$name ${width}dp, the reply starts")
        frames(h, oneTurn, busy = true, trace = start, shots = "$name-${width}dp-start")
        shoot("$name-${width}dp-running")
        // A reply runs longer than the recorder's return window: the box's running words are no flash.
        if (confirm) tapConfirmButton(CONFIRM_ACTION) else settleStep()
        val end = trace("$name ${width}dp, the reply ends")
        frames(h, oneTurn, busy = false, trace = end, shots = "$name-${width}dp-end")
        shoot("$name-${width}dp-ended")
        return listOf(start, end)
    }

    @Test
    fun `B-SHORTEN-04-01 a reply that starts and ends while Shorten is asked moves no row in one frame at 360`() =
        kitUiTest(WIDTH, HEIGHT, allow = typingStrip, options = strict) {
            val h = TypedCompactSendTest.Harness(compactSupported = true)
            busyJourney(h, WIDTH, confirm = true).forEach { it.assertSteady() }
        }

    @Test
    fun `B-SHORTEN-04-01 a reply that starts and ends while Shorten is asked moves no row in one frame at 438`() =
        kitUiTest(WIDE, HEIGHT, allow = typingStrip, options = strict) {
            val h = TypedCompactSendTest.Harness(compactSupported = true)
            busyJourney(h, WIDE, confirm = true).forEach { it.assertSteady() }
        }

    @Test
    fun `B-SHORTEN-04-01 control a reply that starts and ends with no question open moves no row in one frame`() =
        kitUiTest(WIDTH, HEIGHT, options = strict) {
            val h = TypedCompactSendTest.Harness(compactSupported = true)
            busyJourney(h, WIDTH, confirm = false).forEach { it.assertSteady() }
        }

    @Test
    fun `B-SHORTEN-04-02 Confirm while a reply runs keeps the box and stored draft, then Cancel and Confirm work`() =
        kitUiTest(WIDTH, HEIGHT, allow = typingStrip, options = strict) {
            val h = TypedCompactSendTest.Harness(compactSupported = true)
            mount(h)
            askShorten()
            frames(h, oneTurn, busy = true, trace = trace("busy"))
            tapConfirmButton(CONFIRM_ACTION)
            assertEquals(0, h.world.compacts, "a reply runs: Confirm must not shorten")
            assertTrue(h.world.sent.isEmpty(), "a reply runs: nothing may be sent: ${h.world.sent}")
            assertTrue(h.world.slashDispatches.isEmpty(), "a reply runs: no generic /compact")
            field().assert(hasText(TYPED))
            assertEquals(TYPED, h.world.draft.value.text, "the stored draft keeps $TYPED")

            // RunEnded (success): the question works as before, Cancel first, then Confirm.
            frames(h, oneTurn, busy = false, trace = trace("ended"))
            tapSend()
            onNodeWithText(CONFIRM_TITLE, useUnmergedTree = true).assertIsDisplayed()
            tapConfirmButton(CANCEL_ACTION)
            assertTrue(onAllNodesWithText(CONFIRM_TITLE, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            assertEquals(0, h.world.compacts, "Cancel must not shorten")
            field().assert(hasText(TYPED))
            tapSend()
            tapConfirmButton(CONFIRM_ACTION)
            assertEquals(1, h.world.compacts, "Confirm on an idle chat shortens once")
            assertTrue(h.world.sent.isEmpty())
            field().assert(hasText(""))
            assertEquals("", h.world.draft.value.text)
        }

    @Test
    fun `B-SHORTEN-04-03 motion Full a reply start and end while Shorten is asked keeps the newest row on the box`() =
        kitUiTest(WIDTH, HEIGHT, allow = typingStrip, options = strict) {
            val h = TypedCompactSendTest.Harness(compactSupported = true)
            mount(h, MotionLevel.Full)
            askShorten()
            val start = trace("full, the reply starts")
            frames(h, oneTurn, busy = true, trace = start, shots = "shorten-04-full-${WIDTH}dp-start")
            assertNewestOnBox("running, the live line", LIVE, start)
            tapConfirmButton(CONFIRM_ACTION)
            assertEquals(0, h.world.compacts)
            val end = trace("full, the reply ends")
            frames(h, oneTurn, busy = false, trace = end)
            assertNewestOnBox("ended, the footer", "footer", end)
        }

    /** Following: the newest row ends right above the bottom block (within the list's own end padding). */
    private fun assertNewestOnBox(what: String, probe: String, trace: Trace) {
        val last = trace.frames.last()
        val row = last[probe] ?: fail("$what: not drawn: ${trace.text()}")
        val bottom = last["bottom"] ?: fail("$what: no bottom block: ${trace.text()}")
        val gap = bottom.first - row.second
        assertTrue(gap in 0f..NEWEST_GAP_DP, "$what: ${gap}dp above the bottom block: ${trace.text()}")
    }

    private val longChat: List<TranscriptRow> = (1..LONG_TURNS).flatMap { turn(it, answer = "answer number $it") }

    private val longProbes = (1..LONG_TURNS).map { Probe("answer$it", hasText("answer number $it")) }

    private fun KitUiTest.scrolledUpReader(motion: MotionLevel) {
        val h = TypedCompactSendTest.Harness(compactSupported = true)
        h.world.transcript.value = stateOf(*longChat.toTypedArray())
        mount(h, motion)
        onNodeWithTag("transcript-list").performTouchInput { swipeDown() }
        settleStep()
        val read = Trace("scrolled up ($motion)", longProbes)
        frames(h, longChat, busy = true, trace = read)
        settleStep()
        frames(h, longChat, busy = false, trace = read)
        val shown = read.frames.first().keys
        assertTrue(shown.isNotEmpty() && "answer$LONG_TURNS" !in shown, "the reader is scrolled up: ${read.text()}")
        for (row in shown) {
            assertEquals(0, read.steps(row), "${read.what}: $row moved while the reader read it: ${read.text()}")
        }
    }

    @Test
    fun `B-SHORTEN-04-03 a reader scrolled up sees nothing move when a reply starts and ends, motion Off`() =
        kitUiTest(WIDTH, HEIGHT, options = strict) { scrolledUpReader(MotionLevel.Off) }

    @Test
    fun `B-SHORTEN-04-03 a reader scrolled up sees nothing move when a reply starts and ends, motion Full`() =
        kitUiTest(WIDTH, HEIGHT, options = strict) { scrolledUpReader(MotionLevel.Full) }

    private fun KitUiTest.compactSendStrictJourney(width: Int, motion: MotionLevel) {
        val h = TypedCompactSendTest.Harness(compactSupported = true)
        mount(h, motion)
        field().performTextInput(TYPED)
        settleStep()
        onNodeWithTag("chat-slash-menu", useUnmergedTree = true).assertIsDisplayed()
        if (motion == MotionLevel.Off) shoot("shorten-06-before-send-${width}dp-1.0")
        tapSend()
        onNodeWithText(CONFIRM_TITLE, useUnmergedTree = true).assertIsDisplayed()
        assertTrue(
            onAllNodesWithTag("chat-slash-menu", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
            "slash menu must be dismissed on Send at ${width}dp ($motion)",
        )
        if (motion == MotionLevel.Off) shoot("shorten-06-after-send-${width}dp-1.0")

        val start = trace("shorten-06 ${width}dp ($motion) reply starts")
        frames(h, oneTurn, busy = true, trace = start)
        start.assertSteady()
        assertTrue(start.frames.all { SLASH !in it }, "menu must stay absent during RunStarted: ${start.text()}")
        if (motion == MotionLevel.Full) assertNewestOnBox("running, the live line", LIVE, start)

        tapConfirmButton(CONFIRM_ACTION)
        assertEquals(0, h.world.compacts)
        field().assert(hasText(TYPED))

        val end = trace("shorten-06 ${width}dp ($motion) reply ends")
        frames(h, oneTurn, busy = false, trace = end)
        end.assertSteady()
        assertTrue(end.frames.all { SLASH !in it }, "menu must stay absent during RunEnded: ${end.text()}")
        if (motion == MotionLevel.Full) assertNewestOnBox("ended, the footer", "footer", end)

        // Editing to an unrelated slash command shows suggestions and dispatches normally.
        field().performTextReplacement("/init")
        settleStep()
        onNodeWithTag("chat-slash-menu", useUnmergedTree = true).assertIsDisplayed()
        tapSend()
        assertEquals(listOf(TypedKind.Command("init", "")), h.world.slashDispatches)
    }

    @Test
    fun `B-SHORTEN-06-03 strict busy transitions keep rows steady and menu dismissed at 360`() =
        kitUiTest(WIDTH, HEIGHT, allow = typingStrip, options = strict) {
            compactSendStrictJourney(WIDTH, MotionLevel.Off)
        }

    @Test
    fun `B-SHORTEN-06-03 strict busy transitions keep rows steady and menu dismissed at 438`() =
        kitUiTest(WIDE, HEIGHT, allow = typingStrip, options = strict) {
            compactSendStrictJourney(WIDE, MotionLevel.Off)
        }

    @Test
    fun `B-SHORTEN-06-03 motion Full keeps menu dismissed and newest row anchored on the box`() =
        kitUiTest(WIDTH, HEIGHT, allow = typingStrip, options = strict) {
            compactSendStrictJourney(WIDTH, MotionLevel.Full)
        }

    private companion object {
        const val TYPED = "/compact"
        const val WIDTH = 360
        const val WIDE = 438
        const val HEIGHT = 800
        const val STEP_MS = 1_200L
        const val FRAMES = 40
        const val SHOT_FRAMES = 3
        const val STILL_DP = 1f
        const val NEWEST_GAP_DP = 24f
        const val LONG_TURNS = 9
        const val LIVE = "live"
        const val SLASH = "slash"
        val PRIOR = listOf("ask", "answer", "footer")
        const val ASK = "Fix the failing build"
        const val ANSWER = "The build passes again."
        const val CONFIRM_TITLE = "Shorten this conversation?"
        const val CONFIRM_ACTION = "Shorten conversation"
        const val CANCEL_ACTION = "Cancel"
    }
}
