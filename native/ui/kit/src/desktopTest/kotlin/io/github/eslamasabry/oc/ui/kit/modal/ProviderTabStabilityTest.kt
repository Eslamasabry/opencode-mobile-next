@file:OptIn(ExperimentalTestApi::class)

package io.github.eslamasabry.oc.ui.kit.modal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.DpBox
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.InWindow
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.logo.KitLogoLoader
import io.github.eslamasabry.oc.ui.kit.logo.LocalKitLogoLoader
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred

/**
 * PICK-02: the model sheet's provider tabs stand still while their marks load. Before the fix every provider tab held
 * an empty 16 dp mark box (and its 4 dp gap) on its first frames and gave it back once the loader said "no mark", so
 * two unknown providers moved their words by 20 dp and 40 dp a frame after the sheet showed (one by 20 dp, under the
 * flicker gate's 24 dp). Each scene is the real sheet with favourites on (a picks tab first), one model per provider,
 * read from the semantics tree on its first frames, after a late answer and settled; every box must stay where it
 * settles and a tab without a mark must hold no room for one.
 */
class ProviderTabStabilityTest {
    @Test
    fun `B-PICK-02-01 two unknown provider tabs keep their words still from the first frame with no empty mark slot`() {
        val problems =
            ROOMS.flatMap { room ->
                // The harness's device-like loader (answers at once) and a loader that answers late (disk, network).
                listOf(Answers.AtOnce, Answers.Late).flatMap { answers ->
                    val late = if (answers == Answers.Late) LateMarks(emptySet()) else null
                    val run = watch(room, "01-${answers.name.lowercase()}", TWO_UNKNOWN, late?.loader, late)
                    steady(run) + markless(run, ALPHA) + markless(run, BETA)
                }
            }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun `B-PICK-02-02 a single unknown provider beside a known one moves neither tab, not even under the gate`() {
        val gate = CompletableDeferred<Unit>()
        // OpenAI's mark is known at once (bundled); Alpha's answer comes late and says there is none.
        val loader =
            KitLogoLoader { id, _ ->
                if (id == OPENAI_ID) MARK
                else {
                    gate.await()
                    null
                }
            }
        val options = listOf(option(ALPHA_ID, ALPHA), option(OPENAI_ID, OPENAI))
        val late = watchThen(PHONE, "02-late", options, loader) { gate.complete(Unit) }
        val atOnce = watch(PHONE, "02-at-once", options, null)
        val problems =
            listOf(late, atOnce).flatMap { run -> steady(run) + markless(run, ALPHA) + marked(run, OPENAI) }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun `B-PICK-02-03 known provider marks keep their room from the first frame and the words never move`() {
        val options = listOf(option(OPENAI_ID, OPENAI), option(ANTHROPIC_ID, ANTHROPIC))
        val problems =
            listOf(PHONE, WIDE, PHONE_RTL).flatMap { room ->
                val run = watch(room, "03-known", options, null)
                steady(run) + marked(run, OPENAI) + marked(run, ANTHROPIC)
            }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun `B-PICK-02-04 late answers, one without a mark and one with, never move the tabs`() {
        val late = LateMarks(setOf(BETA_ID))
        val first = watch(PHONE, "04-first-showing", TWO_UNKNOWN, late.loader, late)
        val problems = ArrayList<String>()
        problems += steady(first) + markless(first, ALPHA) + markless(first, BETA)
        // Beta's late mark is not let in to push its words aside. The next showing: the loader now remembers both
        // answers, so Beta's mark is there from its first frame.
        val next = watch(PHONE, "04-next-showing", TWO_UNKNOWN, late.loader)
        problems += steady(next) + markless(next, ALPHA) + marked(next, BETA)
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    // --- the scene -----------------------------------------------------------------------------------------------

    private enum class Answers { AtOnce, Late }

    /** One window: its size in dp, the text scale and the language (Arabic lays out right to left). */
    private data class Room(val name: String, val w: Int, val h: Int, val text: Float = 1f, val locale: String = "en") {
        val rtl: Boolean get() = locale == "ar"
    }

    /** A loader that answers only once the test lets it (a phone reading its disk or the network), then at once. */
    private class LateMarks(private val marked: Set<String>) {
        val gate = CompletableDeferred<Unit>()
        val loader =
            KitLogoLoader { id, _ ->
                if (!gate.isCompleted) gate.await()
                if (id in marked) MARK else null
            }

        fun answer() {
            gate.complete(Unit)
        }
    }

    @Composable
    private fun Scene(room: Room, options: List<KitModelOption>, loader: KitLogoLoader?) {
        CompositionLocalProvider(LocalDensity provides Density(1f, room.text)) {
            KitTheme(KitAppearance(motion = MotionLevel.Off), FakeKitPlatform(), room.locale, stillFrame = true) {
                InWindow(room.w, room.h) {
                    // Without a loader of its own the scene keeps the harness's device-like one.
                    if (loader == null) Sheet(options)
                    else CompositionLocalProvider(LocalKitLogoLoader provides loader) { Sheet(options) }
                }
            }
        }
    }

    @Composable
    private fun Sheet(options: List<KitModelOption>) {
        KitSheetHost {
            KitModelSheet(
                visible = true,
                onDismissRequest = {},
                options = options,
                current = null,
                onChoose = {},
                onToggleFavorite = {},
            )
        }
    }

    // --- one run: the first frames, a late answer, settled --------------------------------------------------------

    /** A provider tab as one frame shows it: the tab's box and its words' box. */
    private class TabFace(val tab: DpBox, val words: DpBox)

    private class Frame(val name: String, val tabs: Map<String, TabFace>)

    private class Run(val room: Room, val scene: String, val frames: List<Frame>) {
        val settled: Frame get() = frames.last()
        val where: String get() = "${room.name} $scene"
    }

    private fun watch(
        room: Room,
        scene: String,
        options: List<KitModelOption>,
        loader: KitLogoLoader?,
        late: LateMarks? = null,
    ): Run = watchThen(room, scene, options, loader, late?.let { l -> { l.answer() } })

    /** The first frames, then [answer] (the loader's late answers, if any) and the frames after it, then settled. */
    private fun watchThen(
        room: Room,
        scene: String,
        options: List<KitModelOption>,
        loader: KitLogoLoader?,
        answer: (() -> Unit)?,
    ): Run {
        val frames = ArrayList<Frame>()
        val labels = options.map { it.providerName }
        kitUiTest(room.w, room.h) {
            mainClock.autoAdvance = false
            setContent { Scene(room, options, loader) }
            frames += Frame("frame 0", read(labels))
            shoot(room, scene, "frame0")
            repeat(FIRST_FRAMES) { k ->
                mainClock.advanceTimeByFrame()
                frames += Frame("frame ${k + 1}", read(labels))
            }
            if (answer != null) {
                answer()
                repeat(FIRST_FRAMES) { k ->
                    mainClock.advanceTimeByFrame()
                    frames += Frame("answer+${k + 1}", read(labels))
                }
            }
            mainClock.autoAdvance = true
            waitForIdle()
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            frames += Frame("settled", read(labels))
            shoot(room, scene, "settled")
        }
        return Run(room, scene, frames).also(::log)
    }

    /** Every provider tab named in [labels] that this frame shows (the tab and the words inside it). */
    private fun KitUiTest.read(labels: List<String>): Map<String, TabFace> {
        val tabs =
            onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab), useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false)
        return labels.mapNotNull { label ->
            val tab = tabs.firstOrNull { node -> label in spoken(node) }
            val words = tab?.let { textUnder(it, label) }
            if (tab == null || words == null) null else label to TabFace(box(tab), box(words))
        }.toMap()
    }

    private fun spoken(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    private fun textUnder(node: SemanticsNode, label: String): SemanticsNode? {
        if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return node
        return node.children.firstNotNullOfOrNull { textUnder(it, label) }
    }

    /** The node's box in dp (the scene is drawn at density 1). */
    private fun box(node: SemanticsNode): DpBox {
        val b = node.boundsInRoot
        return DpBox(b.left, b.top, b.right, b.bottom)
    }

    // --- the checks ------------------------------------------------------------------------------------------------

    /** No provider tab or its words is anywhere but where it settles, on any frame read. */
    private fun steady(run: Run): List<String> {
        val problems = ArrayList<String>()
        if (run.settled.tabs.isEmpty()) problems += "${run.where}: no provider tab once settled"
        for (frame in run.frames) {
            for ((label, rest) in run.settled.tabs) {
                val now = frame.tabs[label]
                when {
                    now == null -> problems += "${run.where} ${frame.name}: no \"$label\" tab"
                    now.words.edgeMove(rest.words) > STILL_DP ->
                        problems += "${run.where} ${frame.name}: \"$label\" words at ${fmt(now.words)}, " +
                            "settle at ${fmt(rest.words)}"
                    now.tab.edgeMove(rest.tab) > STILL_DP ->
                        problems += "${run.where} ${frame.name}: \"$label\" tab at ${fmt(now.tab)}, " +
                            "settles at ${fmt(rest.tab)}"
                }
            }
        }
        return problems
    }

    /** Room before the words beyond the room after them (the start side; the end side in RTL is the right). */
    private fun lead(run: Run, face: TabFace): Float {
        val start = if (run.room.rtl) face.tab.right - face.words.right else face.words.left - face.tab.left
        val end = if (run.room.rtl) face.words.left - face.tab.left else face.tab.right - face.words.right
        return start - end
    }

    /** [label]'s tab holds no room for a mark (its words sit in the middle of the tab) on every frame read. */
    private fun markless(run: Run, label: String): List<String> =
        run.frames.mapNotNull { frame ->
            val face = frame.tabs[label] ?: return@mapNotNull null
            val extra = lead(run, face)
            if (abs(extra) <= SLOT_TOLERANCE_DP) null
            else "${run.where} ${frame.name}: \"$label\" keeps ${fmt(extra)} dp before its words for a mark it lacks"
        }

    /** [label]'s tab keeps its mark's room (the mark and its gap) on every frame read. */
    private fun marked(run: Run, label: String): List<String> =
        run.frames.mapNotNull { frame ->
            val face = frame.tabs[label] ?: return@mapNotNull null
            val extra = lead(run, face)
            if (abs(extra - MARK_ROOM_DP) <= SLOT_TOLERANCE_DP) null
            else "${run.where} ${frame.name}: \"$label\" keeps ${fmt(extra)} dp before its words, its mark needs " +
                "$MARK_ROOM_DP dp"
        }

    // --- evidence --------------------------------------------------------------------------------------------------

    private fun KitUiTest.shoot(room: Room, scene: String, frame: String) {
        if (!pictured(room, scene)) return
        val dir = File(OUT).also(File::mkdirs)
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "${room.name}-$scene-$frame.png"))
    }

    /**
     * The scenes kept as pictures: every room once (the late answers), the others at 360 dp, 22 in all, under the
     * render pull's 24 so none is dropped. The numbers of every run are in its .txt log.
     */
    private fun pictured(room: Room, scene: String): Boolean =
        when (scene) {
            "01-atonce" -> room == PHONE
            "02-at-once", "04-first-showing" -> false
            else -> true
        }

    private fun log(run: Run) {
        val dir = File(OUT).also(File::mkdirs)
        val lines =
            run.frames.map { frame ->
                frame.name + " " +
                    frame.tabs.entries.joinToString(" ") { (label, f) ->
                        "$label tab=${fmt(f.tab)} words=${fmt(f.words)}"
                    }
            }
        File(dir, "${run.room.name}-${run.scene}.txt").writeText(
            "# ${run.where} ${run.room.w}x${run.room.h} dp text ${run.room.text} ${run.room.locale}\n" +
                lines.joinToString("\n", postfix = "\n"),
        )
    }

    private fun fmt(b: DpBox): String =
        String.format(Locale.ROOT, "[%.1f,%.1f,%.1f,%.1f]", b.left, b.top, b.right, b.bottom)

    private fun fmt(v: Float): String = String.format(Locale.ROOT, "%.1f", v)

    private companion object {
        const val ALPHA = "Alpha"
        const val BETA = "Beta"
        const val OPENAI = "OpenAI"
        const val ANTHROPIC = "Anthropic"
        const val ALPHA_ID = "alpha"
        const val BETA_ID = "beta"
        const val OPENAI_ID = "openai"
        const val ANTHROPIC_ID = "anthropic"

        fun option(provider: String, name: String) =
            KitModelOption(provider, "$provider-one", "$name One", providerName = name)

        val TWO_UNKNOWN = listOf(option(ALPHA_ID, ALPHA), option(BETA_ID, BETA))

        val PHONE = Room("phone-360", 360, 800)
        val PHONE_RTL = Room("phone-360-rtl", 360, 800, locale = "ar")
        val WIDE = Room("desktop-1280", 1280, 800)
        val ROOMS =
            listOf(
                PHONE,
                Room("phone-438-t085", 438, 900, text = .85f),
                WIDE,
                PHONE_RTL,
                Room("phone-360-t13", 360, 800, text = 1.3f),
            )

        /** The tab's mark (16 dp) and the gap after it (4 dp). */
        const val MARK_ROOM_DP = 20f

        /** A box that moved more than this has moved (the flicker rules' own "still" distance). */
        const val STILL_DP = 1f

        /** Rounding of the centred words inside their tab. */
        const val SLOT_TOLERANCE_DP = 1f

        const val FIRST_FRAMES = 3
        const val SETTLE_MS = 1_000L
        const val OUT = "build/renders/pick-02-steady-tabs"

        const val MARK =
            "<svg width=\"24\" height=\"24\" viewBox=\"0 0 24 24\">" +
                "<g fill=\"currentColor\"><path d=\"M16 6H8v12h8V6zm4 16H4V2h16v20z\"></path></g></svg>"
    }
}
