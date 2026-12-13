package io.github.eslamasabry.oc.ui.kitchat.markdown

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.and
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.ui.design.generated.FlutterKitTokens
import io.github.eslamasabry.oc.ui.gate.FlutterGoldenGate
import io.github.eslamasabry.oc.ui.gate.LayoutGuard
import io.github.eslamasabry.oc.ui.kitchat.ChatTestTheme
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import java.awt.BasicStroke
import java.awt.Color
import java.io.File
import javax.imageio.ImageIO
import kotlinx.collections.immutable.persistentSetOf
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * NIGHT-01 (B-628, B-CHAT-163-02): a link in a reply is Compose's own inline link. A screen reader finds it as a
 * link of its own, a tap on it opens it once, and the tap never reaches the message's tap around it (the menu).
 */
@OptIn(ExperimentalTestApi::class)
class KitMarkdownLinkTest {
    private val url = "https://example.com/docs"
    private val shown = "See the docs before you merge."
    private val inlineLink = SemanticsMatcher.keyIsDefined(SemanticsProperties.LinkTestMarker)
    private val laidOut = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)

    @Test
    fun `B-CHAT-163-12 a reply's link is an accessible link, its tap opens it once and opens no menu`() =
        runComposeUiTest {
            val opened = mutableListOf<String>()
            var menus = 0
            setContent {
                ChatTestTheme {
                    Box(Modifier.clickable(onClickLabel = "Message actions") { menus++ }) {
                        KitMarkdown(
                            TestStreamingMarkdown.parse("See [the docs]($url) before you merge."),
                            KitMarkdownActions(onLink = { opened += it }),
                        )
                    }
                }
            }
            val words = onNodeWithText(shown, useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            words.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val drawn = layouts.first().layoutInput.text
            val links = drawn.getLinkAnnotations(0, drawn.length).map { it.item }
            assertEquals(listOf(url), links.filterIsInstance<LinkAnnotation.Clickable>().map { it.tag }, "drawn links")
            onNode(inlineLink, useUnmergedTree = true).assertHasClickAction().performClick()
            waitForIdle()
            assertEquals(listOf(url), opened, "a tap on the link opens it once")
            assertEquals(0, menus, "a tap on the link opens no menu")
            // A tap on words that are not the link still belongs to the message.
            val see = layouts.first().getBoundingBox(shown.indexOf("See") + 1).center
            words.performTouchInput { click(see) }
            waitForIdle()
            assertEquals(1, menus, "a tap on other words still opens the menu")
            assertEquals(listOf(url), opened, "a tap on other words opens no link")
        }

    // ------------------------------------------------------------------ NIGHT-04: two path links on one shared line

    private val shotPath = "/tmp/opencode/shots/home.png"
    private val testPath = "test/kit/kit_markdown_test.dart"

    /** KitMarkdownGateTest's `pathLink` words (test/goldens/kit/kit_markdown_golden_test.dart:82), unchanged. */
    private val pathLink = "The screenshot is saved at `$shotPath` and the test lives in `$testPath:42`."

    private val redacted: @Composable (@Composable () -> Unit) -> Unit = {
        CompositionLocalProvider(LocalKitRedactor provides Redactor()) { it() }
    }

    /** KitMarkdownGateTest's `path_link` scene as it stands (`_onGround`, both paths confirmed); [onPath] listens. */
    private fun pathScene(onPath: (String, Int?) -> Unit): @Composable () -> Unit = {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(FlutterKitTokens.GUTTER.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            KitMarkdown(
                KitMdSource.blocks("md", pathLink, streaming = false),
                KitMarkdownActions(onLink = {}, onPath = onPath, confirmedPaths = persistentSetOf(shotPath, testPath)),
                Modifier.widthIn(max = 700.dp),
            )
        }
    }

    /** What the taps of the gate's renders found: the paths opened, the menus opened, the evidence, what went wrong. */
    private class TapLog {
        val opened = mutableListOf<String>()
        var menus = 0
        var pictured = false
        val evidence = mutableListOf<String>()
        val wrong = mutableListOf<String>()
    }

    /** One link of the words: its path and, per laid-out line, the box of its words there (the text's px). */
    private class LinkRuns(val path: String, val lines: Map<Int, Rect>)

    @Test
    fun `B-CHAT-163-13 two path links wrapped onto one shared line each open their own file once and no menu`() {
        val log = TapLog()
        val menu: @Composable (@Composable () -> Unit) -> Unit = { content ->
            redacted { Box(Modifier.clickable(onClickLabel = "Message actions") { log.menus++ }) { content() } }
        }
        val scene = LayoutGuard.Scene(
            frame = FlutterGoldenGate.Frame.Screen,
            wrap = menu,
            act = { tapBothLinks(log) },
            content = pathScene { path, _ -> log.opened += path },
        )
        val spacing = LayoutGuard.audit(scene, listOf(LayoutGuard.Window.Phone))
            .filter { it.rule == "overlap" || it.rule == "tight" }
            .map { "${it.rule} \"${it.subject}\": ${it.detail}" }
        val story = log.evidence.joinToString("\n")
        assertEquals(emptyList(), log.wrong, "taps on the path links\n$story")
        assertEquals(emptyList(), spacing, "two links apart on their shared line are not a stacked pair\n$story")
    }

    @Test
    fun `B-CHAT-163-14 the markdown gate's path link scene breaks no layout rule at any window`() {
        val scene = LayoutGuard.Scene(FlutterGoldenGate.Frame.Screen, wrap = redacted, content = pathScene { _, _ -> })
        val found = LayoutGuard.audit(scene).map { "${it.window} ${it.rule} \"${it.subject}\": ${it.detail}" }
        assertEquals(emptyList(), found, "kit_markdown_path_link at every layout guard window")
    }

    /**
     * In the gate's own render (phone window, density 1, so a px is a dp): labels both link nodes and their words per
     * line, taps every line of each link, then the words between the two links on each line they share.
     */
    private fun ComposeUiTest.tapBothLinks(log: TapLog) {
        val words = onNode(hasText("The screenshot", substring = true) and laidOut, useUnmergedTree = true)
        val text = words.fetchSemanticsNode()
        val layout = layoutOf(text)
        val drawn = layout.layoutInput.text
        val links = drawn.getLinkAnnotations(0, drawn.length).map {
            LinkRuns((it.item as LinkAnnotation.Clickable).tag, layout.lineRuns(it.start, it.end))
        }
        val nodes = onAllNodes(inlineLink, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInWindow }
        val origin = text.boundsInWindow.topLeft
        log.evidence += "words at ${origin}; link nodes (window dp): ${nodes.joinToString()}"
        links.forEach { log.evidence += "${it.path} words by line (text px): ${it.lines}" }
        if (links.size != 2 || nodes.size != 2) {
            log.wrong += "expected two links and two link nodes, found ${links.size} and ${nodes.size}"
            return
        }
        picture(log, origin, nodes, links)
        for (link in links) {
            for ((line, box) in link.lines) tap(log, words, box.center, link.path, "${link.path} line $line")
        }
        sharedLines(log, words, nodes, links[0], links[1])
    }

    /** The two boxes overlap by exactly the lines both links are on; on each, a tap between them opens the menu. */
    private fun ComposeUiTest.sharedLines(
        log: TapLog,
        words: SemanticsNodeInteraction,
        nodes: List<Rect>,
        a: LinkRuns,
        b: LinkRuns,
    ) {
        val shared = a.lines.keys intersect b.lines.keys
        val overlap = minOf(nodes[0].bottom, nodes[1].bottom) - maxOf(nodes[0].top, nodes[1].top)
        val height = shared.sumOf { a.lines.getValue(it).height.toDouble() }.toFloat()
        log.evidence += "the link boxes overlap by $overlap dp; lines $shared are shared, $height dp tall"
        if (shared.isEmpty()) log.wrong += "the two links share no line"
        if (abs(overlap - height) > LINK_PX) log.wrong += "the boxes overlap by $overlap, the shared lines are $height"
        for (line in shared) {
            val (left, right) = listOf(a.lines.getValue(line), b.lines.getValue(line)).sortedBy { it.left }
            if (left.right > right.left) {
                log.wrong += "the links' words meet on line $line: $left and $right"
                continue
            }
            val between = Offset((left.right + right.left) / 2, left.center.y)
            val (onA, onB) = a.lines.getValue(line) to b.lines.getValue(line)
            log.evidence += "line $line: ${a.path} at x ${onA.left}..${onA.right}, " +
                "${b.path} at x ${onB.left}..${onB.right}"
            tap(log, words, between, null, "the words between the links on line $line")
        }
    }

    /** One tap at [at] (the words' px): [expect] opens once and no menu, or (null) the menu once and no link. */
    private fun ComposeUiTest.tap(
        log: TapLog,
        words: SemanticsNodeInteraction,
        at: Offset,
        expect: String?,
        what: String,
    ) {
        log.opened.clear()
        val menus = log.menus
        words.performTouchInput { click(at) }
        waitForIdle()
        val right = if (expect == null) log.opened.isEmpty() && log.menus == menus + 1
        else log.opened == listOf(expect) && log.menus == menus
        log.evidence += "tap $what at $at: opened ${log.opened}, menus +${log.menus - menus}"
        if (!right) log.wrong += "tap $what at $at opened ${log.opened} and ${log.menus - menus} menu(s)"
    }

    /**
     * The render pull's picture of the first render: the link nodes' boxes (red) over the words each link draws per
     * line (green), under `build/renders/`.
     */
    private fun ComposeUiTest.picture(log: TapLog, origin: Offset, nodes: List<Rect>, links: List<LinkRuns>) {
        if (log.pictured) return
        log.pictured = true
        val image = onRoot().captureToImage().toAwtImage()
        val g = image.createGraphics()
        g.stroke = BasicStroke(2f)
        g.color = Color(0, 160, 60)
        links.flatMap { it.lines.values }.forEach { r -> g.drawRect(r.left + origin.x, r.top + origin.y, r) }
        g.color = Color(220, 30, 30)
        nodes.forEach { r -> g.drawRect(r.left, r.top, r) }
        g.dispose()
        val out = File(System.getProperty("user.dir"), "build/renders").apply { mkdirs() }
        ImageIO.write(image, "png", File(out, "night04_path_links_boxes_and_words.png"))
    }

    private fun java.awt.Graphics2D.drawRect(x: Float, y: Float, r: Rect) =
        drawRect(x.roundToInt(), y.roundToInt(), r.width.roundToInt(), r.height.roundToInt())

    private fun layoutOf(node: SemanticsNode): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        return layouts.first()
    }

    /** Per laid-out line, the box (the text's px) of the words [start, end) drawn there: where a tap can reach. */
    private fun TextLayoutResult.lineRuns(start: Int, end: Int): Map<Int, Rect> =
        (getLineForOffset(start)..getLineForOffset(end - 1)).mapNotNull { line ->
            val from = maxOf(start, getLineStart(line))
            val to = minOf(end, getLineEnd(line))
            if (to <= from) null else line to getPathForRange(from, to).getBounds()
        }.filterNot { it.second.isEmpty }.toMap()

    private companion object {
        const val LINK_PX = 1.5f // NV: Compose rounds an inline link's box to whole pixels (InlineLinkProof)
    }
}
