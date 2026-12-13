package io.github.eslamasabry.oc.ui.gate

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.eslamasabry.oc.ui.gate.FlutterGoldenGate.Frame
import io.github.eslamasabry.oc.ui.gate.LayoutGuard.Window
import io.github.eslamasabry.oc.ui.kit.KitButton
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTextKind
import io.github.eslamasabry.oc.ui.kit.foundation.KitEdge
import io.github.eslamasabry.oc.ui.kit.foundation.kitContentEdge
import io.github.eslamasabry.oc.ui.kit.foundation.kitEdge
import io.github.eslamasabry.oc.ui.kit.foundation.kitFloating
import io.github.eslamasabry.oc.ui.kit.foundation.kitList
import io.github.eslamasabry.oc.ui.kit.foundation.kitMayTruncate
import io.github.eslamasabry.oc.ui.kit.foundation.kitScrollCue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * E02-S13: each layout rule fires on a scene that breaks it and stays quiet on the same scene done right
 * (native/docs/kit/LAYOUT-RULES.md). Plain foundation parts, so the rule, not a kit part, is under test.
 */
class LayoutGuardSelfTest {
    private val long = "Words that are much too long to fit on one short line of this box"

    private fun findings(window: Window = Window.Phone, frame: Frame = Frame.Screen, content: @Composable () -> Unit) =
        LayoutGuard.audit(LayoutGuard.Scene(frame, content = content), listOf(window))

    private fun rules(window: Window = Window.Phone, frame: Frame = Frame.Screen, content: @Composable () -> Unit) =
        findings(window, frame, content).map { it.rule }

    private fun tap(modifier: Modifier = Modifier, role: Role? = null) =
        modifier.clickable(role = role, onClick = {})

    @Test
    fun `E02-S13 words on the window edge break the gutter and words inside it do not`() {
        assertTrue("edge-text" in rules { BasicText("Flush") })
        assertTrue("edge-text" !in rules { BasicText("Inside", Modifier.padding(horizontal = 16.dp)) })
    }

    @Test
    fun `E02-S13 an action flush at x 0 breaks the edge rule unless its kit part bleeds`() {
        assertTrue("edge-tap" in rules { Box(tap(Modifier.size(48.dp))) })
        assertTrue("edge-tap" !in rules { Box(tap(Modifier.padding(start = 16.dp).size(48.dp))) })
        val bleed = rules {
            Box(tap(Modifier.fillMaxWidth().height(56.dp).kitEdge(KitEdge.Bleed))) {
                BasicText("Row title", Modifier.padding(horizontal = 16.dp))
            }
        }
        assertTrue("edge-tap" !in bleed && "edge-text" !in bleed, bleed.toString())
    }

    @Test
    fun `E02-S13 chrome owns its insets so nothing inside it is held to the gutter`() {
        val found = rules {
            Box(Modifier.kitEdge(KitEdge.Chrome)) { Box(tap(Modifier.size(56.dp))) { BasicText("Rail") } }
        }
        assertTrue("edge-tap" !in found && "edge-text" !in found, found.toString())
    }

    @Test
    fun `B-KIT-066 a tap target under 48 dp is reported`() {
        assertTrue("small-target" in rules { Box(tap(Modifier.padding(16.dp).size(32.dp))) })
        assertTrue("small-target" !in rules { Box(tap(Modifier.padding(16.dp).size(48.dp))) })
    }

    @Test
    fun `E02-S13 an ellipsis needs a kit part that allows it and a silent cut is always reported`() {
        val box = Modifier.padding(16.dp).width(120.dp)
        val title = box.kitMayTruncate("title")
        assertTrue("ellipsis" in rules { BasicText(long, box, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        assertTrue("ellipsis" !in rules { BasicText(long, title, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        assertTrue("clipped" in rules { BasicText(long, box, maxLines = 1, overflow = TextOverflow.Clip) })
        assertTrue("ellipsis" !in rules { BasicText(long, box) }) // wraps: nothing lost
    }

    @Test
    fun `E02-S13 a headline tight against a field is reported and a spacing step clears it`() {
        @Composable
        fun scene(gap: Int) = Column(Modifier.padding(16.dp)) {
            BasicText("Headline")
            Spacer(Modifier.height(gap.dp))
            Box(tap(Modifier.fillMaxWidth().height(48.dp)))
        }
        assertTrue("tight" in rules { scene(0) })
        assertTrue("tight" !in rules { scene(12) })
    }

    @Test
    fun `B-KIT-066 two stacked controls off the 4 dp scale are reported`() {
        @Composable
        fun scene(gap: Int) = Column(Modifier.padding(16.dp)) {
            Box(tap(Modifier.size(200.dp, 48.dp)))
            Spacer(Modifier.height(gap.dp))
            Box(tap(Modifier.size(200.dp, 48.dp)))
        }
        assertTrue("off-scale" in rules { scene(10) })
        assertTrue("off-scale" !in rules { scene(8) })
    }

    @Test
    fun `E02-S13 short words that fit are never reported cut off`() {
        val found = rules {
            Column(Modifier.padding(16.dp)) {
                KitText("Done", kind = KitTextKind.Frame)
                KitButton("Done", onClick = {})
            }
        }
        assertTrue("clipped" !in found, found.toString())
    }

    @Test
    fun `E02-S13 a part drawn inside a control is not an overlap but a stacked one is`() {
        val nested = rules {
            Box(tap(Modifier.padding(16.dp).size(300.dp, 56.dp))) {
                Box(tap(Modifier.align(Alignment.CenterEnd).size(48.dp)))
            }
        }
        assertTrue("overlap" !in nested, nested.toString())
        val beside = rules {
            Box(Modifier.padding(16.dp).size(300.dp, 80.dp)) {
                BasicText("Filter", Modifier.fillMaxWidth().align(Alignment.CenterStart))
                Box(tap(Modifier.align(Alignment.CenterEnd).size(48.dp)))
            }
        }
        assertTrue("overlap" !in beside, beside.toString())
        val stacked = rules {
            Column(Modifier.padding(16.dp)) {
                Box(tap(Modifier.size(200.dp, 48.dp)))
                Box(tap(Modifier.offset(y = (-8).dp).size(200.dp, 48.dp)))
            }
        }
        assertTrue("overlap" in stacked, stacked.toString())
    }

    /**
     * Words with two Compose inline links, as one paragraph: a `\n` in a link breaks its line where a long path wraps.
     * Whole-dp lines (24 dp), so each link's box (all its lines) is exact.
     */
    @Composable
    private fun twoLinks(first: String, between: String, second: String) {
        val words = buildAnnotatedString {
            withLink(LinkAnnotation.Clickable("first") {}) { append(first) }
            append(between)
            withLink(LinkAnnotation.Clickable("second") {}) { append(second) }
            append(" now.")
        }
        BasicText(words, style = TextStyle(fontSize = 16.sp, lineHeight = 24.sp))
    }

    /** NIGHT-04's geometry: the first link runs over lines 0-2, the second starts beside its end on line 2. */
    @Composable
    private fun linksSharingALine() = twoLinks("Open the first\nits middle\nits end", " or ", "the next\nfile")

    @Composable
    private fun fakeLink(name: String, modifier: Modifier = Modifier) = Box(
        modifier.semantics {
            contentDescription = name
            this[SemanticsProperties.LinkTestMarker] = Unit
        }.clickable {}.size(200.dp, 48.dp),
    )

    @Test
    fun `E02-S13 two links of one paragraph apart on their shared line are no overlap and real overlaps still are`() {
        val shared = rules { Column(Modifier.padding(16.dp)) { linksSharingALine() } }
        assertTrue("overlap" !in shared && "tight" !in shared, "links beside each other on a shared line: $shared")
        val button = findings {
            Column(Modifier.padding(16.dp)) {
                linksSharingALine()
                Box(tap(Modifier.offset(y = (-12).dp).semantics { contentDescription = "Button" }.size(200.dp, 48.dp)))
            }
        }
        assertTrue(button.any { it.rule == "overlap" && it.subject == "Button" }, "a button over the words: $button")
        val fakes = findings {
            Column(Modifier.padding(16.dp)) { fakeLink("Fake one"); fakeLink("Fake two", Modifier.offset(y = (-8).dp)) }
        }
        assertTrue(fakes.any { it.rule == "overlap" && it.subject == "Fake two" }, "marker-only lookalikes: $fakes")
        val noSharedLine = rules { Column(Modifier.padding(16.dp)) { twoLinks("alpha beta", "\n", "gamma delta") } }
        assertTrue("tight" in noSharedLine || "overlap" in noSharedLine, "links on lines of their own: $noSharedLine")
    }

    @Test
    fun `E02-S13 two links' words that cross or touch on a shared line, or share none, are never apart`() {
        // NIGHT-04's measured runs (text px): line 1 is shared, the words stand at 0..62.4 and 213.3..283.5.
        val shot = mapOf(0 to 197.2f..353.2f, 1 to 0f..62.4f)
        val test = mapOf(1 to 213.3f..283.5f, 2 to 0f..195f)
        assertTrue(runsApart(shot, test) && runsApart(test, shot), "apart on the one shared line")
        assertTrue(!runsApart(shot, mapOf(1 to 60f..120f)), "words that cross on the shared line collide")
        assertTrue(!runsApart(shot, mapOf(1 to 62.4f..120f)), "words that touch on the shared line collide")
        assertTrue(!runsApart(shot, mapOf(1 to 100f..120f, 0 to 300f..400f)), "apart on one line, crossed on another")
        assertTrue(!runsApart(shot, mapOf(2 to 0f..50f)), "no shared line: nothing proven, the boxes decide")
    }

    @Test
    fun `B-KIT-066 a gap wider than two spacing steps is page layout not a spacing step`() {
        val found = rules {
            Column(Modifier.padding(16.dp)) {
                Box(tap(Modifier.size(200.dp, 48.dp)))
                Spacer(Modifier.height(62.dp))
                Box(tap(Modifier.size(200.dp, 48.dp)))
            }
        }
        assertTrue("off-scale" !in found, found.toString())
    }

    @Test
    fun `E02-S13 rows of one list whose titles start on different edges are reported`() {
        @Composable
        fun row(start: Int, title: String) =
            Box(tap(Modifier.fillMaxWidth().height(56.dp).kitEdge(KitEdge.Bleed))) {
                BasicText(title, Modifier.padding(start = start.dp, end = 16.dp))
            }
        val found = findings { Column(Modifier.kitList("test")) { row(16, "One"); row(16, "Two"); row(56, "Three") } }
        val edges = found.filter { it.rule == "title-edge" }
        assertEquals(listOf("Three"), edges.map { it.subject })
        val aligned = rules { Column(Modifier.kitList("test")) { row(16, "One"); row(16, "Two"); row(16, "Three") } }
        assertTrue("title-edge" !in aligned)
    }

    @Test
    fun `E02-S13 a leading Phosphor icon glyph is skipped when comparing row title edges`() {
        @Composable
        fun row(title: String, iconGlyph: Boolean) =
            Box(tap(Modifier.fillMaxWidth().height(56.dp).kitEdge(KitEdge.Bleed))) {
                if (iconGlyph) BasicText("\uE2A0", Modifier.padding(start = 18.dp))
                BasicText(title, Modifier.padding(start = 56.dp, end = 16.dp))
            }
        val found = rules {
            Column(Modifier.kitList("test")) {
                row("Server", iconGlyph = true)
                row("Updates", iconGlyph = true)
                row("Installed", iconGlyph = false)
            }
        }
        assertTrue("title-edge" !in found, found.toString())
    }

    @Test
    fun `E20-S08 a floating panel running past the window's bottom is reported`() {
        val past = rules(frame = Frame.Part) { Box(Modifier.offset(y = 880.dp).size(200.dp, 100.dp).kitFloating("menu")) }
        assertTrue("off-window" in past, past.toString())
        val inside = rules(frame = Frame.Part) { Box(Modifier.offset(y = 700.dp).size(200.dp, 100.dp).kitFloating("menu")) }
        assertTrue("off-window" !in inside, inside.toString())
    }

    @Test
    fun `E20-S08 one list showing the same row twice is reported`() {
        @Composable
        fun row(title: String, supporting: String) =
            Box(tap(Modifier.fillMaxWidth().height(64.dp).kitEdge(KitEdge.Bleed))) {
                Column(Modifier.padding(horizontal = 16.dp)) { BasicText(title); BasicText(supporting) }
            }
        val twice = findings {
            Column(Modifier.kitList("test")) { row("shopfront", "~/shopfront"); row("shopfront", "~/shopfront") }
        }
        assertEquals(listOf("twin-row"), twice.filter { it.rule == "twin-row" }.map { it.rule })
        val apart = rules {
            Column(Modifier.kitList("test")) { row("shopfront", "~/shopfront"); row("shopfront", "~/old/shopfront") }
        }
        assertTrue("twin-row" !in apart, apart.toString())
    }

    @Test
    fun `E20-S08 a bar title off the page's content edge is reported on a phone`() {
        val off = rules { BasicText("Title", Modifier.padding(start = 64.dp).kitContentEdge("bar-title")) }
        assertTrue("content-edge" in off, off.toString())
        val on = rules { BasicText("Title", Modifier.padding(start = 16.dp).kitContentEdge("bar-title")) }
        assertTrue("content-edge" !in on, on.toString())
        val unmarked = rules { BasicText("Words", Modifier.padding(start = 64.dp)) }
        assertTrue("content-edge" !in unmarked, unmarked.toString())
    }

    @Test
    fun `E02-S13 a button wider than the control cap is reported on a tablet`() {
        val scene: @Composable () -> Unit = {
            Box(tap(Modifier.padding(16.dp).fillMaxWidth().height(48.dp), Role.Button))
        }
        assertTrue("wide-control" in rules(Window.Tablet, content = scene))
        assertTrue("wide-control" !in rules(Window.Phone, content = scene))
    }

    @Test
    fun `E02-S13 a lone part is not held to the page gutter`() {
        assertTrue("edge-text" !in rules(frame = Frame.Part) { BasicText("Part") })
    }

    @Test
    fun `COMPACT-001 words wider than a 360 dp window are reported cut off and the same words wrapped are not`() {
        val cut = rules(Window.Compact) {
            Box(Modifier.horizontalScroll(rememberScrollState())) { BasicText("A label that runs on and on, well past the right edge of even a wide phone window, without any break", maxLines = 1, softWrap = false) }
        }
        assertTrue("cut-off" in cut, cut.toString())
        val wrapped = rules(Window.Compact) { KitText("A label that runs on past the edge of a small phone", Modifier.padding(16.dp), kind = KitTextKind.Frame) }
        assertTrue("cut-off" !in wrapped && "clipped" !in wrapped && "ellipsis" !in wrapped, wrapped.toString())
    }

    @Test
    fun `COMPACT-002 an ellipsis on an unmarked label is reported at 360 dp and at 1_3 text`() {
        val scene: @Composable () -> Unit = {
            BasicText("New conversation now", Modifier.padding(16.dp).width(110.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        assertTrue("ellipsis" in rules(Window.Compact, content = scene))
        assertTrue("ellipsis" in rules(Window.CompactLarge, content = scene))
        assertTrue("ellipsis" in rules(Window.Narrow, content = scene))
    }

    @Test
    fun `COMPACT-003 a sideways row with no cue is reported and a cued row keeps its partial word`() {
        val row: @Composable (Modifier) -> Unit = { mark ->
            Row(Modifier.then(mark).horizontalScroll(rememberScrollState())) {
                Box(Modifier.width(300.dp))
                for (word in listOf("Archived ones", "Older ones")) {
                    BasicText(word, Modifier.padding(16.dp), maxLines = 1, softWrap = false)
                }
            }
        }
        val bare = rules(Window.Compact) { row(Modifier) }
        assertTrue("scroll-cue" in bare && "cut-off" in bare, bare.toString())
        val cued = rules(Window.Compact) { row(Modifier.kitScrollCue("fade")) }
        assertTrue("scroll-cue" !in cued && "cut-off" !in cued, cued.toString())
    }

    @Test
    fun `COMPACT-004 the compact windows judge only whether words fit, not the page rules`() {
        val found = rules(Window.Compact) { KitText("Flush", kind = KitTextKind.Frame) }
        assertTrue(found.isEmpty(), found.toString())
    }

    @Test
    fun `E02-S13 findings are keyed without coordinates so the baseline survives a move`() {
        val f = LayoutGuard.Finding(Window.Phone, "edge-text", "Flush", "x 0.0..40.0")
        assertEquals("phone\tedge-text\tFlush", f.key)
    }
}
