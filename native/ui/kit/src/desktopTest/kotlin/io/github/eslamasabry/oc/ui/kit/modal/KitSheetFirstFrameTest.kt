@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package io.github.eslamasabry.oc.ui.kit.modal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.InWindow
import io.github.eslamasabry.oc.ui.kit.KitText
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.frame.KitScreen
import io.github.eslamasabry.oc.ui.kit.frame.KitTopBar
import io.github.eslamasabry.oc.ui.kit.frame.KitTopBarExit
import io.github.eslamasabry.oc.ui.kit.frame.LocalKitScreenInsets
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * B-KIT-MODAL-206: where a sheet is drawn in the first frame of the screen that holds it. A rotation rebuilds the page
 * around the sheet it had open (the open state is saved with the screen): the sheet must register inside the
 * composition that rebuilds the page, the page under it must be cleared from that same frame, and the sheet must not
 * rise again. One frame later and the page shows through where the sheet sits (a conversation's message box hint
 * under it). A sheet that opens on a settled page still rises into place from below.
 */
class KitSheetFirstFrameTest {
    /** The top of the sheet's box in the window; not a number while no sheet is drawn. */
    private fun ComposeUiTest.sheetTop(): Float =
        onAllNodesWithTag("kit-sheet").fetchSemanticsNodes().firstOrNull()?.let { it.boundsInRoot.top } ?: Float.NaN

    @Composable
    private fun ThemedWindow(content: @Composable () -> Unit) {
        KitTheme(KitAppearance(motion = MotionLevel.Full), FakeKitPlatform(), "en", stillFrame = true) {
            InWindow(412, 915) { content() }
        }
    }

    /** A page with one sheet over it. */
    @Composable
    private fun SheetPage(sheetOpen: Boolean) {
        KitSheetHost(Modifier.fillMaxSize()) {
            KitText("the page under the sheet")
            KitSheet(
                visible = sheetOpen,
                onDismissRequest = {},
                title = "Commands",
            ) {
                KitText("the sheet's body")
            }
        }
    }

    @Test
    fun `B-KIT-MODAL-206 a sheet that comes back with a rebuilt screen is drawn in that screen's first frame`() =
        runDesktopComposeUiTest(412, 915) {
            var placed by mutableStateOf(true)
            var sheetOpen by mutableStateOf(false)
            setContent {
                ThemedWindow {
                    if (placed) SheetPage(sheetOpen)
                }
            }
            waitForIdle()
            // The sheet is open, as it was when the screen was turned.
            runOnUiThread { sheetOpen = true }
            waitForIdle()
            // A rebuild drops the whole screen and composes it again with the sheet still open.
            runOnIdle { placed = false }
            waitForIdle()
            // The clock stops, the screen comes back with its sheet open, and exactly one frame is drawn.
            mainClock.autoAdvance = false
            runOnUiThread { placed = true }
            mainClock.advanceTimeByFrame()
            onNodeWithTag("kit-sheet")
                .assertExists("the sheet that came back with the rebuilt screen is drawn in its first frame")
            val firstTop = sheetTop()
            mainClock.autoAdvance = true
            waitForIdle()
            onNodeWithTag("kit-sheet").assertExists("the sheet that came back is still shown once settled")
            assertTrue(
                abs(sheetTop() - firstTop) <= 1f,
                "the sheet that came back does not rise again: its top is at $firstTop in the first frame and at " +
                    "${sheetTop()} once settled",
            )
            assertTrue(
                onAllNodesWithText("the page under the sheet").fetchSemanticsNodes().isEmpty(),
                "the page under the sheet stays cleared while the sheet that came back is up",
            )
            assertTrue(KitModalOpen.isOpen, "the sheet that came back with the rebuilt screen counts as an open modal")
        }

    @Test
    fun `B-KIT-MODAL-206 a sheet that opens on a settled page still rises into place`() =
        runDesktopComposeUiTest(412, 915) {
            var sheetOpen by mutableStateOf(false)
            setContent {
                ThemedWindow { SheetPage(sheetOpen) }
            }
            waitForIdle()
            // The clock stops and the sheet is asked to open: frame by frame until it has come into the window.
            mainClock.autoAdvance = false
            runOnUiThread { sheetOpen = true }
            var risingTop = Float.NaN
            var frames = 0
            while (risingTop.isNaN() && frames < 60) {
                mainClock.advanceTimeByFrame()
                risingTop = sheetTop()
                frames++
            }
            assertTrue(!risingTop.isNaN(), "the sheet that opens on a settled page is drawn")
            mainClock.autoAdvance = true
            waitForIdle()
            val restingTop = sheetTop()
            assertTrue(!restingTop.isNaN(), "the sheet that opened is still shown once settled")
            assertTrue(
                risingTop > restingTop + 24f,
                "a sheet that opens on a settled page rises into place: its top is at $risingTop as it comes in " +
                    "and rests at $restingTop",
            )
        }

    @Test
    fun `B-KIT-MODAL-207 a sheet placed already open on a settled page still rises into place`() =
        runDesktopComposeUiTest(412, 915) {
            var placed by mutableStateOf(false)
            setContent {
                ThemedWindow {
                    KitSheetHost(Modifier.fillMaxSize()) {
                        KitText("the page under the sheet")
                        if (placed)
                            KitSheet(
                                visible = true,
                                onDismissRequest = {},
                                title = "Commands",
                            ) {
                                KitText("the sheet's body")
                            }
                    }
                }
            }
            waitForIdle()
            // The clock stops and the sheet is placed over the settled page, already open: frame by frame until it
            // has come into the window.
            mainClock.autoAdvance = false
            runOnUiThread { placed = true }
            var risingTop = Float.NaN
            var frames = 0
            while (risingTop.isNaN() && frames < 60) {
                mainClock.advanceTimeByFrame()
                risingTop = sheetTop()
                frames++
            }
            assertTrue(!risingTop.isNaN(), "the sheet placed over a settled page is drawn")
            mainClock.autoAdvance = true
            waitForIdle()
            val restingTop = sheetTop()
            assertTrue(!restingTop.isNaN(), "the sheet placed over a settled page is still shown once settled")
            assertTrue(
                risingTop > restingTop + 24f,
                "a sheet placed already open on a settled page still rises into place: its top is at $risingTop as " +
                    "it comes in and rests at $restingTop",
            )
        }

    private fun ComposeUiTest.sheetBounds(): Rect? =
        onAllNodesWithTag("kit-sheet", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot

    private fun ComposeUiTest.nodeBounds(tag: String): Rect =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.saveRender(name: String) {
        val dir = File("build/renders/astra-04-restored-picker").apply { mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "$name.png"))
    }

    private fun recordCoords(line: String) {
        val dir = File("build/renders/astra-04-restored-picker").apply { mkdirs() }
        File(dir, "coords.txt").appendText("$line\n")
    }

    private fun dpFmt(px: Float, density: Float): String = "%.2f".format(Locale.ROOT, px / density)

    @Composable
    private fun TallChromeScreen(
        sheetOpen: Boolean,
        height: KitSheetHeight = KitSheetHeight.Full,
        overlayChrome: Boolean = false,
        tallContent: Boolean = false,
        onBodyTop: (Float) -> Unit = {},
    ) {
        KitSheetHost(Modifier.fillMaxSize()) {
            KitScreen(
                page = true,
                overlayChrome = overlayChrome,
                topBar = {
                    Box(Modifier.fillMaxWidth().testTag("tall-bar")) {
                        KitTopBar(
                            title = "New conversation",
                            scope = {
                                Box(Modifier.fillMaxWidth().height(36.dp)) {
                                    KitText("This phone · oc_app")
                                }
                            },
                            exit = KitTopBarExit.Close,
                            exitLabel = "Close",
                            onExit = {},
                        )
                    }
                },
            ) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().height(1.dp).testTag("page-body-top"))
                    KitText(PAGE_BODY)
                }
            }
            KitSheet(
                visible = sheetOpen,
                onDismissRequest = {},
                title = "Choose a model",
                height = height,
                bodyFills = height == KitSheetHeight.Full,
            ) {
                val track = Modifier.onGloballyPositioned { onBodyTop(it.boundsInRoot().top) }
                if (tallContent) {
                    repeat(40) { i -> KitText("Model option $i", if (i == 0) track else Modifier) }
                } else {
                    KitText("Server default", track)
                }
            }
        }
    }

    @Composable
    private fun PhoneWindow(
        spec: WindowSpec,
        motion: MotionLevel = MotionLevel.Off,
        content: @Composable () -> Unit,
    ) {
        val insets = WindowInsets(top = 24.dp, bottom = 16.dp)
        CompositionLocalProvider(LocalDensity provides Density(spec.density)) {
            KitTheme(KitAppearance(motion = motion), FakeKitPlatform(), "en", stillFrame = true) {
                CompositionLocalProvider(LocalKitScreenInsets provides insets) {
                    InWindow(spec.w, spec.h) {
                        Box(Modifier.fillMaxSize().padding(top = spec.offsetDp.dp)) { content() }
                    }
                }
            }
        }
    }

    private class WindowSpec(val w: Int, val h: Int, val density: Float, val offsetDp: Int = 0)

    private class RestoredShot(
        val first: Rect,
        val settled: Rect,
        val barBottomDp: Float,
        val chromeBottomDp: Float,
        val firstDrawJumpDp: Float,
    )

    private fun runRestoredShot(
        spec: WindowSpec,
        renderPrefix: String? = null,
        screen: @Composable (Boolean, (Float) -> Unit) -> Unit,
    ): RestoredShot {
        lateinit var shot: RestoredShot
        runDesktopComposeUiTest((spec.w * spec.density).toInt(), (spec.h * spec.density).toInt()) {
            var placed by mutableStateOf(true)
            var sheetOpen by mutableStateOf(false)
            var watching = false
            var liveBodyTop = Float.NaN
            var firstDrawBodyTop = Float.NaN
            setContent {
                PhoneWindow(spec) {
                    Box(
                        Modifier.fillMaxSize().drawWithContent {
                            if (watching && firstDrawBodyTop.isNaN() && !liveBodyTop.isNaN()) {
                                firstDrawBodyTop = liveBodyTop
                            }
                            drawContent()
                        },
                    ) { if (placed) screen(sheetOpen) { liveBodyTop = it } }
                }
            }
            waitForIdle()
            val barBottomDp = nodeBounds("tall-bar").bottom / spec.density
            val chromeBottomDp = nodeBounds("page-body-top").top / spec.density
            runOnUiThread { sheetOpen = true }
            waitForIdle()
            runOnIdle { placed = false }
            waitForIdle()
            liveBodyTop = Float.NaN
            firstDrawBodyTop = Float.NaN
            watching = true
            mainClock.autoAdvance = false
            runOnUiThread { placed = true }
            mainClock.advanceTimeByFrame()
            onNodeWithTag("kit-sheet").assertExists("restored sheet is drawn on frame one")
            onNodeWithTag("kit-sheet-scrim").assertExists("scrim covers page on frame one")
            val first = sheetBounds()!!
            if (renderPrefix != null) saveRender("$renderPrefix-frame1")
            mainClock.autoAdvance = true
            waitForIdle()
            val settled = sheetBounds()!!
            val jumpDp = if (firstDrawBodyTop.isNaN()) Float.NaN else (liveBodyTop - firstDrawBodyTop) / spec.density
            if (renderPrefix != null) saveRender("$renderPrefix-settled")
            assertTrue(
                onAllNodesWithText(PAGE_BODY).fetchSemanticsNodes().isEmpty(),
                "page under restored sheet stays covered",
            )
            shot = RestoredShot(first, settled, barBottomDp, chromeBottomDp, jumpDp)
        }
        return shot
    }

    private fun checkInitialOpenFirstDraw(w: Int, h: Int, density: Float): String? {
        var liveBodyTop = Float.NaN
        var firstDrawBodyTop = Float.NaN
        var settledBodyTop = Float.NaN
        runDesktopComposeUiTest((w * density).toInt(), (h * density).toInt()) {
            setContent {
                PhoneWindow(WindowSpec(w, h, density)) {
                    Box(
                        Modifier.fillMaxSize().drawWithContent {
                            if (firstDrawBodyTop.isNaN() && !liveBodyTop.isNaN()) {
                                firstDrawBodyTop = liveBodyTop
                            }
                            drawContent()
                        },
                    ) { TallChromeScreen(sheetOpen = true, onBodyTop = { liveBodyTop = it }) }
                }
            }
            waitForIdle()
            settledBodyTop = liveBodyTop
        }
        val firstDp = firstDrawBodyTop / density
        val settledDp = settledBodyTop / density
        recordCoords("initial-open ${w}x$h d$density firstDrawBodyTop=$firstDp settledBodyTop=$settledDp")
        return when {
            firstDrawBodyTop.isNaN() || settledBodyTop.isNaN() ->
                "initial-open ${w}x$h did not draw sheet on first frame (first=$firstDp, settled=$settledDp)"
            abs(firstDp - settledDp) > 0.5f ->
                "initial-open ${w}x$h jumped on first draw: firstDrawBodyTop=$firstDp dp, " +
                    "settledBodyTop=$settledDp dp (delta=${settledDp - firstDp} dp)"
            else -> null
        }
    }

    private fun checkRestoredPhone(w: Int, h: Int, density: Float, renderPrefix: String): String? {
        val shot =
            runRestoredShot(WindowSpec(w, h, density), renderPrefix) { open, onTop ->
                TallChromeScreen(open, onBodyTop = onTop)
            }
        val expectedH = SheetLayout.tallHeight(h.dp, shot.chromeBottomDp.dp).value
        val firstTopDp = shot.first.top / density
        val settledTopDp = shot.settled.top / density
        val firstHDp = shot.first.height / density
        val settledHDp = shot.settled.height / density
        recordCoords(
            "phone ${w}x$h d$density barBottom=${dpFmt(shot.barBottomDp * density, density)} " +
                "chromeBottom=${dpFmt(shot.chromeBottomDp * density, density)} " +
                "firstTop=${dpFmt(shot.first.top, density)} settledTop=${dpFmt(shot.settled.top, density)} " +
                "firstH=${dpFmt(shot.first.height, density)} settledH=${dpFmt(shot.settled.height, density)} " +
                "firstDrawJump=${"%.2f".format(Locale.ROOT, shot.firstDrawJumpDp)} " +
                "expectedTop=${"%.2f".format(Locale.ROOT, h - expectedH)}",
        )
        return when {
            abs(firstTopDp - settledTopDp) > 0.5f ->
                "${w}x$h jumped: frame1 top=$firstTopDp dp (h=$firstHDp), " +
                    "settled top=$settledTopDp dp (h=$settledHDp), chromeBottom=${shot.chromeBottomDp} dp"
            !shot.firstDrawJumpDp.isNaN() && abs(shot.firstDrawJumpDp) > 0.5f ->
                "${w}x$h first-draw body jumped by ${shot.firstDrawJumpDp} dp"
            abs(firstHDp - expectedH) > 0.5f || firstTopDp < shot.barBottomDp + SheetLayout.BELOW_CHROME_DP - 0.5f ->
                "${w}x$h frame1 h=$firstHDp dp / top=$firstTopDp dp must obey tallHeight=$expectedH dp " +
                    "(barBottom=${shot.barBottomDp} dp)"
            else -> null
        }
    }

    @Test
    fun `B-KIT-MODAL-208 restored full sheet over tall KitScreen chrome starts below header on frame one`() {
        val problems =
            listOfNotNull(
                checkInitialOpenFirstDraw(360, 800, 2f),
                checkInitialOpenFirstDraw(438, 850, 2f),
                checkRestoredPhone(360, 800, 2f, "phone-360x800"),
                checkRestoredPhone(438, 850, 2f, "phone-438x850"),
            )
        assertTrue(problems.isEmpty(), problems.joinToString("; "))
    }

    @Test
    fun `B-KIT-MODAL-209 restored full sheet in an offset host keeps proper area on frame one and settled`() {
        val density = 2f
        val offsetDp = 60
        val hostHeightDp = 800 - offsetDp
        val spec = WindowSpec(360, 800, density, offsetDp)
        val shot = runRestoredShot(spec, "offset-host") { open, onTop -> TallChromeScreen(open, onBodyTop = onTop) }
        val chromeLocalDp = shot.chromeBottomDp - offsetDp
        val expectedH = SheetLayout.tallHeight(hostHeightDp.dp, chromeLocalDp.dp).value
        val firstTopDp = shot.first.top / density
        val settledTopDp = shot.settled.top / density
        val firstHDp = shot.first.height / density
        val settledHDp = shot.settled.height / density
        recordCoords(
            "offset-host 360x800 off=$offsetDp chromeLocal=${"%.2f".format(Locale.ROOT, chromeLocalDp)} " +
                "firstTop=${dpFmt(shot.first.top, density)} settledTop=${dpFmt(shot.settled.top, density)} " +
                "firstH=${dpFmt(shot.first.height, density)} settledH=${dpFmt(shot.settled.height, density)} " +
                "expectedTop=${"%.2f".format(Locale.ROOT, offsetDp + hostHeightDp - expectedH)}",
        )
        assertTrue(
            abs(firstTopDp - settledTopDp) <= 0.5f,
            "offset-host restored sheet jumped: frame1 top=$firstTopDp dp, settled top=$settledTopDp dp",
        )
        assertTrue(
            abs(firstHDp - expectedH) <= 0.5f && abs(settledHDp - expectedH) <= 0.5f,
            "offset-host area wrong: firstH=$firstHDp, settledH=$settledHDp, expectedH=$expectedH",
        )
    }

    @Test
    fun `B-KIT-MODAL-209 later-opened full sheet in an offset host still rises and keeps proper area`() =
        runDesktopComposeUiTest(720, 1600) {
            val density = 2f
            val offsetDp = 60
            val hostHeightDp = 800 - offsetDp
            var sheetOpen by mutableStateOf(false)
            setContent {
                PhoneWindow(WindowSpec(360, 800, density, offsetDp), MotionLevel.Full) {
                    TallChromeScreen(sheetOpen)
                }
            }
            waitForIdle()
            val chromeLocalDp = nodeBounds("page-body-top").top / density - offsetDp
            val expectedH = SheetLayout.tallHeight(hostHeightDp.dp, chromeLocalDp.dp).value
            mainClock.autoAdvance = false
            runOnUiThread { sheetOpen = true }
            var risingTop = Float.NaN
            var frames = 0
            while (risingTop.isNaN() && frames < 60) {
                mainClock.advanceTimeByFrame()
                risingTop = sheetTop()
                frames++
            }
            mainClock.autoAdvance = true
            waitForIdle()
            val settled = sheetBounds()!!
            val settledHDp = settled.height / density
            assertTrue(
                !risingTop.isNaN() && risingTop / density > settled.top / density + 24f,
                "later-opened sheet on offset host must rise: rising=${risingTop / density}, " +
                    "rest=${settled.top / density}",
            )
            assertTrue(
                abs(settledHDp - expectedH) <= 0.5f,
                "later-opened sheet on offset host wrong height: $settledHDp vs expected $expectedH",
            )
        }

    @Test
    fun `B-KIT-MODAL-210 restored tall content sheet over tall chrome stays put on frame one`() {
        val density = 2f
        val shot =
            runRestoredShot(WindowSpec(360, 800, density)) { open, onTop ->
                TallChromeScreen(open, KitSheetHeight.Content, tallContent = true, onBodyTop = onTop)
            }
        val expectedH = SheetLayout.tallHeight(800.dp, shot.chromeBottomDp.dp).value
        recordCoords(
            "content-tall 360x800 firstTop=${dpFmt(shot.first.top, density)} " +
                "settledTop=${dpFmt(shot.settled.top, density)} expectedH=${"%.2f".format(Locale.ROOT, expectedH)}",
        )
        assertTrue(
            abs(shot.first.top - shot.settled.top) / density <= 0.5f &&
                abs(shot.first.height / density - expectedH) <= 0.5f,
            "tall content sheet jumped: firstTop=${shot.first.top / density}, " +
                "settledTop=${shot.settled.top / density}, firstH=${shot.first.height / density}, expectedH=$expectedH",
        )
    }

    @Test
    fun `B-KIT-MODAL-210 restored full sheet over overlayChrome starts below overlaid header`() {
        val density = 2f
        val shot =
            runRestoredShot(WindowSpec(360, 800, density)) { open, onTop ->
                TallChromeScreen(open, KitSheetHeight.Full, overlayChrome = true, onBodyTop = onTop)
            }
        val expectedH = SheetLayout.tallHeight(800.dp, shot.barBottomDp.dp).value
        recordCoords(
            "overlay-chrome 360x800 barBottom=${"%.2f".format(Locale.ROOT, shot.barBottomDp)} " +
                "firstTop=${dpFmt(shot.first.top, density)} settledTop=${dpFmt(shot.settled.top, density)}",
        )
        assertTrue(
            abs(shot.first.top - shot.settled.top) / density <= 0.5f &&
                abs(shot.first.height / density - expectedH) <= 0.5f,
            "overlayChrome restored sheet jumped: firstTop=${shot.first.top / density}, " +
                "settledTop=${shot.settled.top / density}, barBottom=${shot.barBottomDp}",
        )
    }

    @Test
    fun `B-KIT-MODAL-210 wide restored full sheet renders as end sheet on frame one and settled`() {
        val shot =
            runRestoredShot(WindowSpec(1000, 800, 1f), "wide-1000x800") { open, onTop ->
                TallChromeScreen(open, onBodyTop = onTop)
            }
        recordCoords(
            "wide 1000x800 first=${shot.first.left},${shot.first.top},${shot.first.width}x${shot.first.height} " +
                "settled=${shot.settled.left},${shot.settled.top},${shot.settled.width}x${shot.settled.height}",
        )
        assertTrue(
            abs(shot.first.top - shot.settled.top) <= 0.5f &&
                abs(shot.first.left - shot.settled.left) <= 0.5f &&
                abs(shot.first.width - SheetLayout.END_WIDTH_DP) <= 0.5f &&
                abs(shot.first.height - 800f) <= 0.5f,
            "wide restored end sheet mismatch: first=${shot.first}, settled=${shot.settled}",
        )
    }

    private companion object {
        const val PAGE_BODY = "the page under the sheet"
    }
}
