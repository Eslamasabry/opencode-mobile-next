@file:OptIn(ExperimentalTestApi::class)

package io.github.eslamasabry.oc.ui.kit.modal

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.generated.FlutterKitTokens
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.gate.flicker.DpBox
import io.github.eslamasabry.oc.ui.gate.flicker.FlickerMode
import io.github.eslamasabry.oc.ui.gate.flicker.FrameNode
import io.github.eslamasabry.oc.ui.gate.flicker.FrameRecorder
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiOptions
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.InWindow
import io.github.eslamasabry.oc.ui.kit.KitAction
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTheme
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * STORAGE-03: two Half sheets on one [KitSheetHost] swap on real taps (Next on the first, the header's Back on the
 * second). Before the fix the incoming title was drawn with the outgoing header's geometry for one frame: "Second" at
 * the plain 20 dp start, then at 56 dp beside its Back; "First" at 56 dp, then at 20 dp. Every frame after each tap is
 * read from the semantics tree (title box, Back, Close, the sheet and its pane title) and held against the sheet's own
 * resting header, while the continuous frame recorder runs in its strict mode (no allowances).
 */
class KitSheetHeaderSwapTest {
    @Test
    fun `B-KIT-MODAL-211 two half sheets swap on real taps with no one-frame title shift either way`() {
        val problems =
            listOf(PHONE, PHONE.copy(name = "phone-full", motion = MotionLevel.Full))
                .flatMap { case -> titleShifts(case, swap(case)) }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun `B-KIT-MODAL-212 Back and Close match the shown sheet from its first frame at the resting geometry`() {
        val problems = listOf(PHONE, WIDE).flatMap { case -> controlProblems(case, swap(case)) }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun `B-KIT-MODAL-213 the swap keeps RTL, motion, pane titles and the sheet's place and size`() {
        val cases =
            listOf(
                PHONE.copy(name = "phone-rtl", locale = "ar"),
                PHONE.copy(name = "phone-rtl-full", locale = "ar", motion = MotionLevel.Full),
                WIDE.copy(name = "wide-rtl", locale = "ar"),
                WIDE.copy(name = "wide-full", motion = MotionLevel.Full),
            )
        val problems =
            cases.flatMap { case ->
                val run = swap(case)
                titleShifts(case, run) + controlProblems(case, run) + placeProblems(case, run)
            }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun `B-KIT-MODAL-214 any two kit sheets composed only while shown swap cleanly, with frames for review`() {
        val cases =
            listOf(
                PHONE.copy(name = "phone-composed-when-shown", composedWhenShown = true),
                WIDE.copy(name = "wide-composed-when-shown", composedWhenShown = true),
            )
        val problems =
            cases.flatMap { case ->
                val run = swap(case, pictures = true)
                titleShifts(case, run) + controlProblems(case, run)
            }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    // --- the scene -------------------------------------------------------------------------------------------------

    private data class Case(
        val name: String,
        val w: Int,
        val h: Int,
        val motion: MotionLevel = MotionLevel.Off,
        val locale: String = "en",
        val composedWhenShown: Boolean = false,
    ) {
        val rtl: Boolean get() = locale == "ar"
    }

    @Composable
    private fun SwapWindow(case: Case, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalDensity provides Density(DENSITY.toFloat())) {
            KitTheme(
                KitAppearance(mode = AppearanceMode.Dark, motion = case.motion),
                FakeKitPlatform(),
                case.locale,
                stillFrame = true,
            ) {
                InWindow(case.w, case.h) { content() }
            }
        }
    }

    /** One host, two Half sheets that are never shown together: First (Close, Next) and Second (Back, Open). */
    @Composable
    private fun SwapScene(step: Int, composedWhenShown: Boolean, onStep: (Int) -> Unit) {
        KitSheetHost(Modifier.fillMaxSize()) {
            KitText("The page under the sheets")
            if (!composedWhenShown || step == 1) FirstSheet(step == 1) { onStep(2) }
            if (!composedWhenShown || step == 2) SecondSheet(step == 2) { onStep(1) }
        }
    }

    @Composable
    private fun FirstSheet(visible: Boolean, onNext: () -> Unit) {
        KitSheet(
            visible = visible,
            onDismissRequest = {},
            title = FIRST,
            closeLabel = CLOSE,
            height = KitSheetHeight.Half,
            primary = KitAction(NEXT, onNext),
        ) {
            FIRST_BODY.forEach { KitText(it) }
        }
    }

    @Composable
    private fun SecondSheet(visible: Boolean, onBack: () -> Unit) {
        KitSheet(
            visible = visible,
            onDismissRequest = {},
            title = SECOND,
            closeLabel = CLOSE,
            height = KitSheetHeight.Half,
            leading = KitAction(BACK, onBack),
            // A pinned action like the first sheet's, so a centred panel keeps one height for both.
            primary = KitAction(OPEN, {}),
        ) {
            SECOND_BODY.forEach { KitText(it) }
        }
    }

    // --- one run: First at rest, tap Next, Second at rest, tap Back, First at rest ----------------------------------

    /** What one frame shows: the title (if one is placed), the sheets, Back, Close and the sheets' pane titles. */
    private class Sample(
        val frame: Int,
        val titles: List<FrameNode>,
        val sheets: List<DpBox>,
        val back: FrameNode?,
        val close: FrameNode?,
        val panes: List<String>,
    ) {
        val title: FrameNode? get() = titles.singleOrNull()
        val sheet: DpBox? get() = sheets.singleOrNull()
    }

    private class Run(
        val restFirst: Sample,
        val restSecond: Sample,
        val forward: List<Sample>,
        val backward: List<Sample>,
        val restBack: Sample,
    ) {
        val watched: List<Sample> get() = forward + backward
    }

    private fun swap(case: Case, pictures: Boolean = false): Run {
        lateinit var run: Run
        kitUiTest(case.w * DENSITY, case.h * DENSITY, options = KitUiOptions(mode = FlickerMode.Fail)) {
            var step by mutableIntStateOf(1)
            setContent { SwapWindow(case) { SwapScene(step, case.composedWhenShown) { step = it } } }
            waitForIdle()
            val shoot: (String) -> Unit = { name -> if (pictures) saveRender(case, name) }
            shoot("1-first-rest")
            val restFirst = sample(REST)
            val forward = tap(NEXT) { k -> shoot("2-next-frame$k") }
            shoot("3-second-rest")
            val restSecond = sample(REST)
            // Far apart, so the recorder reads the way back as a new step, not as the first sheet returning.
            mainClock.advanceTimeBy(APART_MS)
            waitForIdle()
            val backward = tap(BACK) { k -> shoot("4-back-frame$k") }
            shoot("5-first-again-rest")
            run = Run(restFirst, restSecond, forward, backward, sample(REST))
            writeLog(case, run)
        }
        return run
    }

    /** Taps [label] with the clock held, then reads each of the next frames one at a time. */
    private fun KitUiTest.tap(label: String, onFrame: (Int) -> Unit): List<Sample> {
        mainClock.autoAdvance = false
        val target = if (label == BACK) onNodeWithContentDescription(label) else onNodeWithText(label)
        target.performClick()
        val seen =
            (1..WATCH_FRAMES).map { k ->
                mainClock.advanceTimeByFrame()
                sample(k).also { if (k <= PICTURE_FRAMES) onFrame(k) }
            }
        mainClock.autoAdvance = true
        waitForIdle()
        return seen
    }

    private fun KitUiTest.sample(frame: Int): Sample {
        val roots = onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        val nodes = FrameRecorder.read(roots).nodes
        val panes =
            onAllNodesWithTag(SHEET_TAG, useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false)
                .filter { it.layoutInfo.isPlaced }
                .mapNotNull { it.config.getOrNull(SemanticsProperties.PaneTitle) }
        return Sample(
            frame = frame,
            titles = nodes.filter { it.isText && (it.label == FIRST || it.label == SECOND) },
            sheets = nodes.filter { it.tag == SHEET_TAG }.map { it.box },
            // The buttons by their spoken names (a press's tooltip repeats the words as text: not the button).
            back = nodes.firstOrNull { it.label == BACK && !it.isText },
            close = nodes.firstOrNull { it.label == CLOSE && !it.isText },
            panes = panes,
        )
    }

    // --- the checks --------------------------------------------------------------------------------------------------

    /** Distance from the sheet's start edge to [box]'s start edge (the right edges in RTL). */
    private fun startOf(box: DpBox, sheet: DpBox, rtl: Boolean): Float =
        if (rtl) sheet.right - box.right else box.left - sheet.left

    /** [box] in the sheet's own frame, start-relative, so LTR and RTL read alike. */
    private fun inSheet(box: DpBox, sheet: DpBox, rtl: Boolean): DpBox {
        val start = startOf(box, sheet, rtl)
        return DpBox(start, box.top - sheet.top, start + (box.right - box.left), box.bottom - sheet.top)
    }

    /** Check 1: on every frame after a tap the shown title sits exactly where its own sheet rests it. */
    private fun titleShifts(case: Case, run: Run): List<String> {
        val rest = mapOf(FIRST to restBox(case, run.restFirst), SECOND to restBox(case, run.restSecond))
        val problems = ArrayList<String>()
        if (rest.values.any { it == null }) problems += "${case.name}: a resting sheet showed no single title"
        problems += run.watched.mapNotNull { s -> titleShift(case, s, rest[s.title?.label]) }
        return problems
    }

    /** The shown title's distance from [want], its resting box, when it is more than the tolerance. */
    private fun titleShift(case: Case, s: Sample, want: DpBox?): String? {
        val now = boxInSheet(case, s.title, s.sheet)
        return if (now == null || want == null || now.edgeMove(want) <= TOLERANCE_DP) null
        else "${case.name} frame ${s.frame}: \"${s.title?.label}\" at ${fmt(now)} in the sheet, rests at ${fmt(want)}"
    }

    /** [node]'s box in [sheet]'s own frame; null when either is missing. */
    private fun boxInSheet(case: Case, node: FrameNode?, sheet: DpBox?): DpBox? =
        if (node == null || sheet == null) null else inSheet(node.box, sheet, case.rtl)

    private fun restBox(case: Case, rest: Sample): DpBox? = boxInSheet(case, rest.title, rest.sheet)

    /**
     * Check 2: one sheet at a time; a frame naming a sheet shows that sheet's own controls (First: Close at the end,
     * no Back; Second: Back at the start, no Close), its pane title, and its resting header geometry.
     */
    private fun controlProblems(case: Case, run: Run): List<String> {
        val problems = ArrayList<String>()
        problems += restGeometry(case, run)
        for (s in run.watched + listOf(run.restFirst, run.restSecond, run.restBack)) {
            val where = "${case.name} frame ${s.frame}"
            if (s.sheets.size != 1) problems += "$where: ${s.sheets.size} sheets shown, one expected"
            if (s.titles.size > 1) problems += "$where: ${s.titles.size} titles shown (${s.titles.map { it.label }})"
            if (s.title == null || s.sheet == null) {
                if (s.back != null || s.close != null) problems += "$where: Back or Close shown with no title"
                continue
            }
            problems += frameControls(case, s, run)
        }
        return problems
    }

    private fun frameControls(case: Case, s: Sample, run: Run): List<String> {
        val where = "${case.name} frame ${s.frame}"
        val title = s.title?.label.orEmpty()
        val problems = ArrayList<String>()
        if (s.panes != listOf(title)) problems += "$where: pane title ${s.panes} while \"$title\" is shown"
        problems += ownControls(where, title, s)
        val rest = if (title == FIRST) run.restFirst else run.restSecond
        val now = boxInSheet(case, s.back ?: s.close, s.sheet)
        val want = boxInSheet(case, rest.back ?: rest.close, rest.sheet)
        if (now != null && want != null && now.edgeMove(want) > TOLERANCE_DP) {
            problems += "$where: \"${(s.back ?: s.close)?.label}\" at ${fmt(now)} in the sheet, rests at ${fmt(want)}"
        }
        return problems
    }

    /** First shows Close and no Back; Second shows Back and no Close. */
    private fun ownControls(where: String, title: String, s: Sample): List<String> {
        val problems = ArrayList<String>()
        if (title == FIRST) {
            if (s.back != null) problems += "$where: Back shown on \"$FIRST\" (at ${s.back.box})"
            if (s.close == null) problems += "$where: no Close on \"$FIRST\""
        } else {
            if (s.close != null) problems += "$where: Close shown on \"$SECOND\" (at ${s.close.box})"
            if (s.back == null) problems += "$where: no Back on \"$SECOND\""
        }
        return problems
    }

    /** The resting header as it always was: 20 dp start without a leading action; Back at 4 dp, 48 dp, title after. */
    private fun restGeometry(case: Case, run: Run): List<String> {
        val problems = ArrayList<String>()
        val boxes =
            listOf(
                restBox(case, run.restFirst),
                restBox(case, run.restBack),
                restBox(case, run.restSecond),
                boxInSheet(case, run.restSecond.back, run.restSecond.sheet),
            )
        if (boxes.any { it == null }) return listOf("${case.name}: the resting sheets lack a title or Back")
        val sure = boxes.requireNoNulls()
        val first = sure[0]
        val again = sure[1]
        val second = sure[2]
        val b = sure[3]
        if (abs(first.left - FlutterKitTokens.RAIL) > TOLERANCE_DP) {
            problems += "${case.name}: \"$FIRST\" rests at ${first.left} dp, the rail is ${FlutterKitTokens.RAIL} dp"
        }
        if (again.edgeMove(first) > TOLERANCE_DP) {
            problems += "${case.name}: \"$FIRST\" rests at ${fmt(again)} after Back, at ${fmt(first)} before"
        }
        if (abs(b.left - Space.S1) > TOLERANCE_DP || b.right - b.left < MIN_TARGET_DP - TOLERANCE_DP) {
            problems += "${case.name}: Back rests at ${fmt(b)}, expected at ${Space.S1} dp and $MIN_TARGET_DP dp wide"
        }
        if (abs(second.left - (b.right + Space.S1)) > TOLERANCE_DP) {
            problems += "${case.name}: \"$SECOND\" rests at ${second.left} dp, ${Space.S1} dp after Back (${b.right})"
        }
        return problems
    }

    /** Check 3: the sheet keeps its place and size through the swap (no re-rise, no jump, at least half the window). */
    private fun placeProblems(case: Case, run: Run): List<String> {
        val rest = run.restFirst.sheet ?: return listOf("${case.name}: no resting sheet")
        val problems = ArrayList<String>()
        for (s in run.watched + listOf(run.restSecond, run.restBack)) {
            val sheet = s.sheet ?: continue
            if (sheet.edgeMove(rest) > TOLERANCE_DP) {
                problems += "${case.name} frame ${s.frame}: the sheet at ${fmt(sheet)}, rests at ${fmt(rest)}"
            }
        }
        val bottom = case.w < SheetLayout.EXPANDED_FROM_DP
        if (bottom && rest.bottom - rest.top < case.h / 2f - TOLERANCE_DP) {
            problems += "${case.name}: a Half sheet ${rest.bottom - rest.top} dp tall in a ${case.h} dp window"
        }
        return problems
    }

    // --- evidence ----------------------------------------------------------------------------------------------------

    private fun fmt(b: DpBox): String =
        String.format(Locale.ROOT, "[%.1f,%.1f,%.1f,%.1f]", b.left, b.top, b.right, b.bottom)

    private fun describe(case: Case, s: Sample): String {
        val sheet = s.sheet
        val title = s.title
        val at = if (title != null && sheet != null) fmt(inSheet(title.box, sheet, case.rtl)) else "-"
        val back = if (s.back != null && sheet != null) fmt(inSheet(s.back.box, sheet, case.rtl)) else "-"
        val close = if (s.close != null && sheet != null) fmt(inSheet(s.close.box, sheet, case.rtl)) else "-"
        val frame = if (s.frame == REST) "rest" else "f${s.frame}"
        return "$frame title=${s.titles.map { it.label }} at=$at back=$back close=$close sheets=${s.sheets.size} " +
            "panes=${s.panes}"
    }

    private fun writeLog(case: Case, run: Run) {
        val lines =
            listOf("# ${case.name} ${case.w}x${case.h} dp, density $DENSITY, ${case.motion}, ${case.locale}") +
                listOf("first at rest: " + describe(case, run.restFirst)) +
                run.forward.map { "after Next " + describe(case, it) } +
                listOf("second at rest: " + describe(case, run.restSecond)) +
                run.backward.map { "after Back " + describe(case, it) } +
                listOf("first again at rest: " + describe(case, run.restBack))
        File(RENDERS.apply { mkdirs() }, "${case.name}.txt").writeText(lines.joinToString("\n", postfix = "\n"))
    }

    private fun KitUiTest.saveRender(case: Case, name: String) {
        val file = File(RENDERS.apply { mkdirs() }, "${case.name}-$name.png")
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
    }

    private companion object {
        const val DENSITY = 2
        const val FIRST = "First"
        const val SECOND = "Second"
        const val NEXT = "Next"
        const val BACK = "Back"
        const val CLOSE = "Close"
        const val OPEN = "Open"
        const val SHEET_TAG = "kit-sheet"
        const val REST = -1
        const val WATCH_FRAMES = 6
        const val PICTURE_FRAMES = 2
        const val APART_MS = 2_000L
        const val TOLERANCE_DP = 1f
        const val MIN_TARGET_DP = 48f
        val PHONE = Case("phone", 438, 920)
        val WIDE = Case("wide", 1000, 800)
        val RENDERS = File("build/renders/storage-03-sheet-header")
        val FIRST_BODY =
            listOf("Pick where the work starts.", "This phone", "A server you added", "A folder you used before")
        val SECOND_BODY = listOf("Choose a folder on this phone.", "Downloads", "Documents", "Projects")
    }
}
