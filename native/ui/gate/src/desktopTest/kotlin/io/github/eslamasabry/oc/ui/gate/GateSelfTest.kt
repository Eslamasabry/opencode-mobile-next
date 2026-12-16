package io.github.eslamasabry.oc.ui.gate

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.gate.FlutterGoldenGate.Frame
import io.github.eslamasabry.oc.ui.gate.LayoutGuard.Window
import java.awt.image.BufferedImage
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Standard §8.2: the blob measure sees a missing 8 px square and does not see a 1 px shifted text line. */
@OptIn(ExperimentalTestApi::class)
class GateSelfTest {
    private fun frame(draw: (BufferedImage) -> Unit): BufferedImage {
        val img = BufferedImage(412, 915, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 915) for (x in 0 until 412) img.setRGB(x, y, 0xF4F4F4)
        draw(img)
        return img
    }

    private fun textLine(img: BufferedImage, dx: Int) {
        for (x in 40..300) for (y in 100..103) img.setRGB(x + dx, y, 0x202020)
    }

    @Test
    fun `a red 8 by 8 square is a blob of at least 36 px`() {
        val a = frame { textLine(it, 0) }
        val b = frame { textLine(it, 0); for (x in 200..207) for (y in 300..307) it.setRGB(x, y, 0xE01010) }
        val (m, _) = FlutterGoldenGate.measure(a, b)
        assertTrue(m.blob >= 36, "blob ${m.blob}")
        assertEquals("same-size", m.size)
    }

    @Test
    fun `a 1 px shift of a text line is a blob of at most 16 px`() {
        val a = frame { textLine(it, 0) }
        val b = frame { textLine(it, 1) }
        val (m, _) = FlutterGoldenGate.measure(a, b)
        assertTrue(m.blob <= 16, "blob ${m.blob}")
    }

    @Test
    fun `identical frames measure zero`() {
        val a = frame { textLine(it, 0) }
        val (m, _) = FlutterGoldenGate.measure(a, a)
        assertEquals(0, m.blob)
        assertEquals(0.0, m.boxPct)
    }

    @Test
    fun `the name grammar sets the axes`() {
        val a = FlutterGoldenGate.axesOf("kit_icon_sizes_ar_text2_1280x800")
        assertTrue(a.rtl); assertEquals(2f, a.scale); assertEquals(1280, a.w); assertEquals(800, a.h)
        val b = FlutterGoldenGate.axesOf("kit_text_type")
        assertTrue(!b.rtl); assertEquals(1f, b.scale); assertEquals(412, b.w); assertEquals(915, b.h)
    }

    /** The words a person sees, with one Compose inline link in the middle (a reply's or What's new's link). */
    @Composable
    private fun linkedWords() {
        val words = buildAnnotatedString {
            append("Read ")
            withLink(LinkAnnotation.Clickable("https://example.com/docs") {}) { append("the docs") }
            append(" before you merge.")
        }
        BasicText(words)
    }

    private fun smallTargets(content: @Composable () -> Unit): List<String> =
        LayoutGuard.audit(LayoutGuard.Scene(Frame.Screen, content = content), listOf(Window.Phone))
            .filter { it.rule == "small-target" }
            .map { it.subject }

    /** The align gate's `target` findings (ALIGN-RULES.md) of the same render, by subject. */
    private fun alignTargets(content: @Composable () -> Unit): List<String> {
        var result: AlignGuard.Result? = null
        LayoutGuard.audit(LayoutGuard.Scene(Frame.Screen, content = content), listOf(Window.Phone)) { roots, window ->
            if (result == null) result = AlignGuard.inspect(roots, window.w, window.h, true)
        }
        return result!!.findings.filter { it.rule == "target" }.map { it.subject }
    }

    @Composable
    private fun linkAndSmallButton() =
        Column(Modifier.padding(16.dp)) {
            linkedWords()
            Box(Modifier.semantics { contentDescription = "Small" }.clickable {}.size(32.dp))
        }

    @Composable
    private fun linkAndFakeLink() =
        Column(Modifier.padding(16.dp)) {
            linkedWords()
            Box(
                Modifier.semantics {
                    contentDescription = "Fake link"
                    this[SemanticsProperties.LinkTestMarker] = Unit
                }.clickable {}.size(80.dp, 20.dp),
            )
        }

    @Test
    fun `E02-S13 a Compose inline link in words is no small target and a small button beside it still is`() {
        assertEquals(listOf("Small"), smallTargets { linkAndSmallButton() }, "only the 32 dp button is a small target")
    }

    @Test
    fun `E02-S13 a small control that only carries the link marker is still a small target`() {
        val found = smallTargets { linkAndFakeLink() }
        assertEquals(listOf("Fake link"), found, "a marker without its link in the words proves nothing")
    }

    @Test
    fun `E02-S13 the align gate holds a small button to 48 dp and not a Compose inline link`() {
        assertEquals(listOf("\"Small\""), alignTargets { linkAndSmallButton() }, "only the 32 dp button is a target")
    }

    @Test
    fun `E02-S13 the align gate still holds a control that only carries the link marker to 48 dp`() {
        val found = alignTargets { linkAndFakeLink() }
        assertEquals(listOf("\"Fake link\""), found, "a marker without its link in the words proves nothing")
    }

    /** The `target` and `label` verdicts [FlutterGoldenGate.matrix] writes for [part] (rb_gate.py reads them). */
    private fun matrixVerdicts(part: String, content: @Composable () -> Unit): Map<String, String> {
        FlutterGoldenGate.matrix(part) { content() }
        val file = File(System.getProperty("user.dir"), "../../../looks-out/gate/matrix/$part.tsv")
        return file.readLines().map { it.split('\t') }.filter { it[0] == "target" || it[0] == "label" }
            .associate { it[0] to it.last() }
    }

    /** Every (rule, control) [A11yAudit] reports for [content] in a 400 x 400 window. */
    private fun a11y(content: @Composable () -> Unit): Set<Pair<String, String>> {
        var found = emptyList<A11yAudit.Offender>()
        runDesktopComposeUiTest(400, 400) {
            setContent { content() }
            found = A11yAudit.run("links", this, 400f)
        }
        return found.map { it.rule to it.control }.toSet()
    }

    @Composable
    private fun linkAndBareControl() =
        Column(Modifier.padding(16.dp)) {
            linkedWords()
            Box(Modifier.testTag("bare").clickable {}.size(32.dp))
            Box(
                Modifier.semantics {
                    contentDescription = "Fake link"
                    this[SemanticsProperties.LinkTestMarker] = Unit
                }.clickable {}.size(80.dp, 20.dp),
            )
        }

    @Test
    fun `E02-S13 the part matrix passes target and label for a Compose inline link beside a whole button`() {
        val found = matrixVerdicts("gate-self-link-ok") {
            Column(Modifier.padding(16.dp)) {
                linkedWords()
                Box(Modifier.semantics { contentDescription = "Whole" }.clickable {}.size(48.dp))
            }
        }
        assertEquals(mapOf("target" to "PASS", "label" to "PASS"), found)
    }

    @Test
    fun `E02-S13 the part matrix still fails a small unlabelled control and a marker-only control`() {
        val found = matrixVerdicts("gate-self-link-bad") { linkAndBareControl() }
        assertEquals(mapOf("target" to "FAIL", "label" to "FAIL"), found)
    }

    // Compose stretches a clickable's touch box to 48 dp, so on the desktop host the audit's `small` rule does not
    // fire for these boxes (c1797034504): what a Compose link broke here is `unnamed`, it has no words of its own.
    @Test
    fun `E02-S13 the accessibility audit names a Compose inline link by its words`() {
        val found = a11y {
            Column(Modifier.padding(16.dp)) {
                linkedWords()
                Box(Modifier.semantics { contentDescription = "Small" }.clickable {}.size(32.dp))
            }
        }
        val none = emptySet<Pair<String, String>>()
        assertEquals(none, found, "the link is named by its words, the button by its description")
    }

    @Test
    fun `E02-S13 the accessibility audit still flags an unnamed control beside a Compose inline link`() {
        val found = a11y { linkAndBareControl() }
        assertEquals(setOf("unnamed" to "(unnamed, bare)"), found, "only the bare control is unnamed")
    }

    @Test
    fun `E02-S13 a Compose inline link inside a scaled layer is still proven by both target rules`() {
        val scaled: @Composable () -> Unit = {
            Box(
                Modifier.padding(16.dp).graphicsLayer {
                    scaleX = 1f / 3f
                    scaleY = 1f / 3f
                    transformOrigin = TransformOrigin(0f, 0f)
                },
            ) { linkedWords() }
        }
        assertEquals(emptyList<String>(), smallTargets(scaled), "layout gate")
        assertEquals(emptyList<String>(), alignTargets(scaled), "align gate")
    }
}
