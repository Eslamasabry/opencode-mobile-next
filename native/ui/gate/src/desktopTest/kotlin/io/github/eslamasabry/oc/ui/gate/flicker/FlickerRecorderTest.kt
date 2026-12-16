@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package io.github.eslamasabry.oc.ui.gate.flicker

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The planted cases: a tiny composable per rule that does the fault on purpose (a line that blinks, a message drawn
 * twice, words that leave and come back, a row that jumps, a first frame laid out without the box's room, a step that
 * recomposes on every frame) is caught by name, and its well-behaved twin is not.
 */
class FlickerRecorderTest {
    private val strict = KitUiOptions(mode = FlickerMode.Fail)

    /** What the recorder failed the run with (nothing when it passed). */
    private fun found(
        options: KitUiOptions = strict,
        allow: Set<Allow> = emptySet(),
        size: Pair<Int, Int> = W to H,
        content: @Composable () -> Unit,
    ): List<Finding> =
        try {
            kitUiTest(size.first, size.second, allow, options) {
                setContent(content)
                waitForIdle()
            }
            emptyList()
        } catch (failure: FlickerFailure) {
            failure.findings
        }

    private fun List<Finding>.of(rule: FlickerRule, label: String): List<Finding> =
        filter { it.rule == rule && label in it.label }

    @Test
    fun `B-FLICKER-001 a line shown for two frames is a blink, a line shown for twelve is not`() {
        val blink = found { Planted(shown = 5 until 7) { BasicText("Flash") } }
        assertTrue(blink.of(FlickerRule.BLINK, "Flash").isNotEmpty(), "the two-frame line was not caught: $blink")
        val steady = found { Planted(shown = 5 until 17) { BasicText("Flash") } }
        assertTrue(steady.isEmpty(), "a line shown for twelve frames was reported: $steady")
    }

    @Test
    fun `B-FLICKER-002 the same message drawn twice for a moment is a double, a second message that stays is not`() {
        val double = found { Column { BasicText("hello d8"); Planted(shown = 5 until 7) { BasicText("hello d8") } } }
        assertTrue(double.of(FlickerRule.DOUBLE, "hello d8").isNotEmpty(), "the double bubble was not caught: $double")
        val stays = found { Column { BasicText("hello d8"); Planted(shown = 5..LAST) { BasicText("hello d8") } } }
        assertTrue(stays.none { it.rule == FlickerRule.DOUBLE }, "two lasting copies were reported as a double: $stays")
    }

    @Test
    fun `B-FLICKER-003 words that leave and come back are an A-B-A, words that change once are not`() {
        val retry = found { Words { f -> if (f in 5 until 10) "Thinking · 7 s" else "Retrying 2 in 0:01" } }
        assertTrue(retry.of(FlickerRule.ABA, "Retrying").isNotEmpty(), "the retry line's return was missed: $retry")
        val once = found { Words { f -> if (f >= 5) "Thinking · 7 s" else "Retrying 2 in 0:01" } }
        assertTrue(once.isEmpty(), "words that changed once were reported: $once")
    }

    @Test
    fun `B-FLICKER-004 a row that moves away and comes back is an A-B-A of its place`() {
        val bounce = found { Planted(shown = 0..LAST) { f -> PlacedRow(if (f in 5 until 10) 40 else 0) } }
        assertTrue(bounce.of(FlickerRule.ABA, "Row").isNotEmpty(), "the row's trip and return was missed: $bounce")
    }

    @Test
    fun `B-FLICKER-005 a row that jumps 100 dp in one frame is a jump, a row that glides 30 dp a frame is not`() {
        val jump = found { Planted(shown = 0..LAST) { f -> PlacedRow(if (f >= 5) 100 else 0) } }
        assertTrue(jump.of(FlickerRule.JUMP, "Row").isNotEmpty(), "the jump was missed: $jump")
        val glide = found { Planted(shown = 0..LAST) { f -> PlacedRow(minOf(f, 10) * 30) } }
        assertTrue(glide.none { it.rule == FlickerRule.JUMP }, "a steady glide was reported as a jump: $glide")
    }

    @Test
    fun `B-FLICKER-006 a first frame laid out without the box's room differs from the settled page`() {
        val late = found { Room(known = false) }
        assertTrue(late.of(FlickerRule.FIRST, "Newest line").isNotEmpty(), "the missing room was missed: $late")
        val known = found { Room(known = true) }
        assertTrue(known.isEmpty(), "a page that knew its room on the first frame was reported: $known")
    }

    @Test
    fun `B-FLICKER-007 a step that recomposes on every frame is over its ceiling, a step that only redraws is not`() {
        val options = KitUiOptions(mode = FlickerMode.Fail, recompositionsPerStep = 3)
        val n = mutableIntStateOf(0)
        val recomposing = steps(options, n) { setContent { BasicText("count ${n.intValue}") } }
        assertTrue(recomposing.any { it.rule == FlickerRule.RECOMPOSE }, "20 recompositions were missed: $recomposing")
        val drawing =
            steps(options, n) {
                setContent { Box(Modifier.size(40.dp).drawBehind { check(n.intValue >= 0) }) { BasicText("still") } }
            }
        assertTrue(drawing.isEmpty(), "a step that only redraws was reported: $drawing")
    }

    @Test
    fun `B-FLICKER-008 expectRecompositions fails a step over its ceiling`() {
        val n = mutableIntStateOf(0)
        kitUiTest(W, H, options = KitUiOptions(mode = FlickerMode.Off)) {
            setContent { BasicText("count ${n.intValue}") }
            waitForIdle()
            assertFailsWith<AssertionError> { expectRecompositions(atMost = 3) { advance(n) } }
            expectRecompositions(atMost = 3) { mainClock.advanceTimeBy(FRAME * 20) }
        }
    }

    @Test
    fun `B-FLICKER-009 intended motion allowed by name with its reason is not a failure`() {
        val allowed =
            found(allow = setOf(Allow.blink("Flash", "the planted flash is the point of this test"))) {
                Planted(shown = 5 until 7) { BasicText("Flash") }
            }
        assertTrue(allowed.isEmpty(), "an allowed blink still failed the test: $allowed")
        assertFailsWith<IllegalArgumentException> { Allow.jump("Row", " ") }
    }

    @Test
    fun `B-FLICKER-018 a button's words swapped in place are no A-B-A, the same swap on a bare line still is`() {
        val words = { f: Int -> if (f in 5 until 10) "Keep every agent as it is" else "Update 1 agent" }
        val button = found { OnButton(words) }
        assertTrue(button.isEmpty(), "a button's label swap was reported: $button")
        val bare = found { Words(words) }
        assertTrue(bare.of(FlickerRule.ABA, "Update").isNotEmpty(), "the bare line's return was missed: $bare")
    }

    @Test
    fun `B-STORAGE-04-01 a row clipped off a Full or Half sheet that keeps sliding out is no jump`() {
        // Row 4 [20,710,418,766]dp steps to [20,845,418,901]dp at 16 ms with its panel (+135 dp), then the panel's
        // +245.6 dp at 32 ms puts it past the window's foot: clipped, as a closing sheet's lower row is.
        val half = found(size = PHONE) { SheetScene(top = HALF_TOP, slide = exit(HALF_TOP)) }
        assertTrue(half.isEmpty(), "a Half sheet's row clipped while its panel slides out was reported: $half")
        val full = found(size = PHONE) { SheetScene(top = FULL_TOP, slide = exit(FULL_TOP)) }
        assertTrue(full.isEmpty(), "a Full sheet's row clipped while its panel slides out was reported: $full")
    }

    @Test
    fun `B-STORAGE-04-02 a step then gone without its own panel moving on with it is still a jump`() {
        val isolated =
            found(size = PHONE) { SheetScene(top = HALF_TOP, slide = { 0f }, row = once(STEP)) }
        assertTrue(isolated.of(FlickerRule.JUMP, "Row 4").isNotEmpty(), "a jump then gone was missed: $isolated")
        val bare = found(size = PHONE) { SheetScene(top = HALF_TOP, slide = exit(HALF_TOP), tag = null) }
        assertTrue(bare.of(FlickerRule.JUMP, "Row 4").isNotEmpty(), "a row with no panel seen was excused: $bare")
        val beside = found(size = PHONE) { BesideSheet(slide = exit(HALF_TOP)) }
        assertTrue(beside.of(FlickerRule.JUMP, "Row 4").isNotEmpty(), "a peer's slide excused the row: $beside")
        val inside =
            found(size = PHONE) { SheetScene(top = HALF_TOP, slide = exit(HALF_TOP), row = once(-RELATIVE)) }
        assertTrue(inside.of(FlickerRule.JUMP, "Row 4").isNotEmpty(), "a jump inside the moving panel: $inside")
    }

    private fun steps(
        options: KitUiOptions,
        n: androidx.compose.runtime.MutableIntState,
        script: KitUiTest.() -> Unit,
    ): List<Finding> =
        try {
            kitUiTest(W, H, options = options) {
                script()
                waitForIdle()
                advance(n)
                waitForIdle()
            }
            emptyList()
        } catch (failure: FlickerFailure) {
            failure.findings
        }

    /** Twenty frames, a state write on each. */
    private fun KitUiTest.advance(n: androidx.compose.runtime.MutableIntState) {
        repeat(20) {
            n.intValue++
            mainClock.advanceTimeByFrame()
        }
    }

    private companion object {
        const val W = 360
        const val H = 640
        const val LAST = 20
        const val FRAME = 16L
        val PHONE = SHEET_W to SHEET_H
        const val STEP = 135f
        const val RELATIVE = 60f

        /** A sheet's exit: still until frame 5, then +135, +245.6, +340, +410 dp, then its whole height (gone). */
        fun exit(top: Float): (Int) -> Float = { f ->
            listOf(0f, STEP, 245.6f, 340f, 410f, SHEET_H - top)[(f - 4).coerceIn(0, 5)]
        }

        /** Row 4 [by] dp off its place on frame 5 only, gone from frame 6 on. */
        fun once(by: Float): (Int) -> Float? = { f ->
            when {
                f < 5 -> 0f
                f == 5 -> by
                else -> null
            }
        }
    }
}

/** Counts the frames from the first one drawn, up to [FlickerRecorderTest]'s last planted frame. */
@Composable
private fun frameCount(): Int {
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (frame < PLANTED_FRAMES) {
            withFrameNanos { }
            frame++
        }
    }
    return frame
}

private const val PLANTED_FRAMES = 20

/** Shows [content] on the frames in [shown] only, beside a steady line. */
@Composable
private fun Planted(shown: IntRange, content: @Composable (Int) -> Unit) {
    val frame = frameCount()
    Column(Modifier.fillMaxSize()) {
        BasicText("Steady")
        if (frame in shown) content(frame)
    }
}

/** One line whose words follow the frame. */
@Composable
private fun Words(words: (Int) -> String) {
    val frame = frameCount()
    Column(Modifier.fillMaxSize()) {
        BasicText("Steady")
        BasicText(words(frame))
    }
}

/** [Words] inside a control that answers a click: a button's label. */
@Composable
private fun OnButton(words: (Int) -> String) {
    val frame = frameCount()
    Column(Modifier.fillMaxSize()) {
        BasicText("Steady")
        Box(Modifier.clickable(onClick = {})) { BasicText(words(frame)) }
    }
}

/** A row placed [y] dp down. */
@Composable
private fun PlacedRow(y: Int) {
    BasicText("Row", Modifier.offset(y = y.dp))
}

/**
 * F1b in small: the newest line sits above a box whose height the page learns only after its first layout ([known]
 * false), or knows from the start.
 */
@Composable
private fun Room(known: Boolean) {
    var room by remember { mutableIntStateOf(if (known) ROOM else 0) }
    Box(Modifier.fillMaxSize()) {
        BasicText("Newest line", Modifier.padding(top = room.dp))
        val box = Modifier.align(Alignment.BottomCenter).size(200.dp, 48.dp)
        BasicText("Message box", box.onSizeChanged { room = ROOM })
    }
}

private const val ROOM = 200

/** STORAGE-04: the phone window the sheet case was seen in, and where a Half and a Full sheet's panel starts. */
private const val SHEET_W = 438
private const val SHEET_H = 920
private const val HALF_TOP = 460f
private const val FULL_TOP = 48f
private const val PANEL = "kit-sheet"
private const val ROW_FIRST = 524f
private const val ROW_STEP = 62f
private const val ROW_LEFT = 20
private const val ROW_W = 398
private const val ROW_H = 56

/**
 * STORAGE-04 in small: a sheet's panel from [top] dp to the window's foot ([tag]ged, else bare), [slide] dp below its
 * place on each frame, holding Rows 1 to 4 (Row 4 at [20,710,418,766] dp); Row 4 sits [row] dp off its place in the
 * panel, and is gone where [row] is null.
 */
@Composable
private fun SheetScene(top: Float, slide: (Int) -> Float, row: (Int) -> Float? = { 0f }, tag: String? = PANEL) {
    val frame = frameCount()
    val placed = Modifier.offset(y = (top + slide(frame)).dp)
    val panel = if (tag != null) placed.testTag(tag) else placed
    Box(Modifier.fillMaxSize()) {
        Box(panel.size(SHEET_W.dp, (SHEET_H - top).dp)) {
            (1..3).forEach { SheetRow(it, ROW_FIRST + (it - 1) * ROW_STEP - top) }
            row(frame)?.let { SheetRow(4, ROW_FIRST + 3 * ROW_STEP - top + it) }
        }
    }
}

/** A Half sheet's panel slides out by [slide] while Row 4, beside it and not in it, moves the same way by itself. */
@Composable
private fun BesideSheet(slide: (Int) -> Float) {
    val frame = frameCount()
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.offset(y = (HALF_TOP + slide(frame)).dp).testTag(PANEL).size(SHEET_W.dp, HALF_TOP.dp)) {
            (1..3).forEach { SheetRow(it, ROW_FIRST + (it - 1) * ROW_STEP - HALF_TOP) }
        }
        SheetRow(4, ROW_FIRST + 3 * ROW_STEP + slide(frame))
    }
}

/** Row [n], [y] dp down in its parent. */
@Composable
private fun SheetRow(n: Int, y: Float) {
    BasicText("Row $n", Modifier.offset(x = ROW_LEFT.dp, y = y.dp).size(ROW_W.dp, ROW_H.dp))
}
