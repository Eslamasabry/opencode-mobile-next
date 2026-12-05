package io.github.eslamasabry.oc.feature.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.feature.preview.presentation.DevPreviewActions
import io.github.eslamasabry.oc.feature.preview.presentation.DevPreviewTarget
import io.github.eslamasabry.oc.feature.preview.presentation.DevPreviewUi
import io.github.eslamasabry.oc.feature.preview.presentation.PagePhase
import io.github.eslamasabry.oc.feature.preview.presentation.PortRow
import io.github.eslamasabry.oc.feature.preview.presentation.PortsActions
import io.github.eslamasabry.oc.feature.preview.presentation.PortsUi
import io.github.eslamasabry.oc.feature.preview.presentation.PreviewBlock
import io.github.eslamasabry.oc.feature.preview.presentation.PreviewEgress
import io.github.eslamasabry.oc.feature.preview.presentation.PreviewPicture
import io.github.eslamasabry.oc.feature.preview.presentation.WebOrigin
import io.github.eslamasabry.oc.feature.preview.ui.DevPreviewScreen
import io.github.eslamasabry.oc.feature.preview.ui.NoWebPreviewSlot
import io.github.eslamasabry.oc.feature.preview.ui.PortsScreen
import io.github.eslamasabry.oc.feature.preview.ui.WebPreviewEvents
import io.github.eslamasabry.oc.feature.preview.ui.WebPreviewHandle
import io.github.eslamasabry.oc.feature.preview.ui.WebPreviewSlot
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.content.image.KitPngEncoder
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.KitWindowInfo
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitWindow
import io.github.eslamasabry.oc.ui.routes.PreviewPort
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf

/** The real preview screens by visible words (unit PREVIEW-QR). */
@OptIn(ExperimentalTestApi::class)
class PreviewScreensTest {
    private var previous: Locale = Locale.getDefault()

    @BeforeTest fun before() {
        previous = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
    }

    @AfterTest fun after() = Locale.setDefault(previous)

    private class Actions : DevPreviewActions, PortsActions {
        val calls = mutableListOf<String>()

        override fun back() { calls += "back" }

        override fun openInBrowser() { calls += "browser" }

        override fun showDetails(open: Boolean) { calls += "details:$open" }

        override fun pagePhase(phase: PagePhase) = Unit

        override fun pageAddress(url: String) = Unit

        override fun pageCanGoBack(can: Boolean) = Unit

        override fun pageLeave(url: String) { calls += "leave" }

        override fun confirmLeave() { calls += "confirmLeave" }

        override fun cancelLeave() { calls += "cancelLeave" }

        override fun noticeShown() = Unit

        override fun open(port: PreviewPort) { calls += "open:${port.port}" }

        override fun openTyped(text: String) { calls += "typed:$text" }

        override fun pictureTaken(png: ByteArray?) {
            calls += if (png == null) "taken:null" else "taken:${png.size}"
        }

        override fun pictureDrawn(png: ByteArray?) {
            calls += if (png == null) "drawn:null" else "drawn:${png.size}"
        }

        override fun removePicture() {
            calls += "removePicture"
        }
    }

    /** Stands in for the Android web view: draws a marked box. */
    private object FakeWebView : WebPreviewSlot {
        val capturedBytes = byteArrayOf(1, 2, 3, 4)

        override val supported: Boolean = true

        override val encodePng: KitPngEncoder = { capturedBytes }

        @Composable
        override fun Page(
            origin: String,
            egress: PreviewEgress,
            handle: WebPreviewHandle,
            events: WebPreviewEvents,
            modifier: Modifier,
        ) {
            handle.capture = { capturedBytes }
            Box(modifier.testTag("fake-web-view"))
        }
    }

    private fun testPng(size: Int = 1): ByteArray {
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        return ByteArrayOutputStream().use { out ->
            ImageIO.write(image, "png", out)
            out.toByteArray()
        }
    }

    private val phone = DevPreviewTarget.Phone("http://127.0.0.1:5173/")
    private val egress = PreviewEgress(WebOrigin.of("http://127.0.0.1:5173/")!!)

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        KitTheme(platform = DesktopKitPlatform(), appearance = KitAppearance(motion = MotionLevel.Off), localeTag = "en", stillFrame = true) {
            Box(Modifier.width(412.dp)) { content() }
        }
    }

    @Test
    fun `B-SEC-058 the running page fills the screen under Preview with its port`() = runComposeUiTest {
        val actions = Actions()
        setContent { Themed { DevPreviewScreen(DevPreviewUi(5173, phone, phase = PagePhase.Ready, shown = phone.url), actions, FakeWebView, egress) } }
        onNodeWithText("Preview").assertExists()
        onNodeWithText("Port 5173").assertExists()
        onNodeWithTag("fake-web-view").assertExists()
        // Walk F-024: at 360 dp the bar's own words (Refresh, Open in browser) broke the title; they live in its menu.
        onNodeWithText("Open in browser").assertDoesNotExist()
    }

    @Test
    fun `B-SEC-058 Open in browser is in the bar's menu`() = runComposeUiTest {
        val actions = Actions()
        setContent { Themed { DevPreviewScreen(DevPreviewUi(5173, phone, phase = PagePhase.Ready, shown = phone.url, menu = true), actions, FakeWebView, egress) } }
        onNodeWithText("Open in browser").performClick()
        assertEquals(listOf("browser"), actions.calls)
    }

    @Test
    fun `B-SEC-058 where there is no web view the screen says so and offers the browser`() = runComposeUiTest {
        setContent { Themed { DevPreviewScreen(DevPreviewUi(5173, phone, shown = phone.url), Actions(), NoWebPreviewSlot(), egress) } }
        onNodeWithText("Preview isn't available here").assertExists()
        onNodeWithTag("fake-web-view").assertDoesNotExist()
    }

    @Test
    fun `B-CHAT-027 with no server the preview is blocked in plain words`() = runComposeUiTest {
        setContent { Themed { DevPreviewScreen(DevPreviewUi(3000, blocked = PreviewBlock.NoServer), Actions(), FakeWebView, null) } }
        onNodeWithText("Connect a server first").assertExists()
        onNodeWithTag("fake-web-view").assertDoesNotExist()
    }

    @Test
    fun `B-CHAT-027 a port that does not answer says so and offers Try again`() = runComposeUiTest {
        setContent { Themed { DevPreviewScreen(DevPreviewUi(5173, phone, phase = PagePhase.Failed, shown = phone.url), Actions(), FakeWebView, egress) } }
        onNodeWithText("Nothing is answering yet").assertExists()
        onNodeWithText("Port 5173 is not responding. The app may still be starting.").assertExists()
        onNodeWithText("Try again").assertExists()
    }

    @Test
    fun `B-SEC-058 a link to elsewhere asks before the browser opens it`() = runComposeUiTest {
        val actions = Actions()
        setContent {
            Themed { DevPreviewScreen(DevPreviewUi(5173, phone, shown = phone.url, leaveHost = "docs.example.com"), actions, FakeWebView, egress) }
        }
        onNodeWithText("Open this link in your browser?").assertExists()
        onNodeWithText("Opens docs.example.com outside this app.").assertExists()
        onNodeWithText("Don't open").performClick()
        assertEquals(listOf("cancelLeave"), actions.calls)
    }

    @Test
    fun `B-CHAT-026 the ports page lists mentioned ports with where they open`() = runComposeUiTest {
        val actions = Actions()
        val rows = persistentListOf(PortRow(5173, false, null), PortRow(8080, false, "box.tail.ts.net"))
        setContent { Themed { PortsScreen(PortsUi(rows), actions) } }
        onNodeWithText("Preview a running app").assertExists()
        onNodeWithText("On this phone").assertExists()
        onNodeWithText("On box.tail.ts.net").assertExists()
        onNodeWithText("Port 8080").performClick()
        assertEquals(listOf("open:8080"), actions.calls)
    }

    @Test
    fun `B-CHAT-025 with nothing mentioned a typed port is the visible way`() = runComposeUiTest {
        setContent { Themed { PortsScreen(PortsUi(invalidPort = true), Actions()) } }
        onNodeWithText("No running apps found").assertExists()
        onNodeWithText("Port number").assertExists()
        onNodeWithText("Enter a port from 1 to 65535.").assertExists()
        onNodeWithText("Open port").assertIsDisplayed()
    }

    @Test
    fun `B-CHAT-586 Draw on this page takes a picture`() = runComposeUiTest {
        val actions = Actions()
        val ready =
            DevPreviewUi(
                port = 5173,
                target = phone,
                phase = PagePhase.Ready,
                shown = phone.url,
                menu = true,
                canAsk = true,
                canDraw = true,
            )
        setContent { Themed { DevPreviewScreen(ready, actions, FakeWebView, egress) } }
        onNodeWithText("Draw on this page").performClick()
        waitUntil(timeoutMillis = 5_000) { actions.calls.isNotEmpty() }
        assertEquals(listOf("taken:${FakeWebView.capturedBytes.size}"), actions.calls)
    }

    @Test
    fun `B-CHAT-586 Draw on this page hides when unavailable`() {
        val base =
            DevPreviewUi(
                port = 5173,
                target = phone,
                phase = PagePhase.Ready,
                shown = phone.url,
                menu = true,
                canAsk = true,
                canDraw = true,
            )
        runComposeUiTest {
            setContent {
                Themed {
                    DevPreviewScreen(base.copy(canDraw = false), Actions(), FakeWebView, egress)
                }
            }
            onNodeWithText("Draw on this page").assertDoesNotExist()
        }
        runComposeUiTest {
            setContent {
                Themed { DevPreviewScreen(base, Actions(), NoWebPreviewSlot(), egress) }
            }
            onNodeWithText("Draw on this page").assertDoesNotExist()
        }
        runComposeUiTest {
            setContent {
                Themed {
                    DevPreviewScreen(
                        base.copy(phase = PagePhase.Failed),
                        Actions(),
                        FakeWebView,
                        egress,
                    )
                }
            }
            onNodeWithText("Draw on this page").assertDoesNotExist()
        }
        runComposeUiTest {
            setContent {
                Themed {
                    DevPreviewScreen(base.copy(asking = true), Actions(), FakeWebView, egress)
                }
            }
            onNodeWithText("Draw on this page").assertDoesNotExist()
        }
    }

    @Test
    fun `B-CHAT-587 the editor and the attached picture show in plain words`() {
        val png = testPng(size = 1)
        runComposeUiTest {
            val actions = Actions()
            val editing =
                DevPreviewUi(
                    port = 5173,
                    target = phone,
                    phase = PagePhase.Ready,
                    shown = phone.url,
                    canAsk = true,
                    canDraw = true,
                    markup = PreviewPicture(png),
                )
            setContent { Themed { DevPreviewScreen(editing, actions, FakeWebView, egress) } }
            waitForIdle()
            onNodeWithText("Edit picture").assertExists()
            onNodeWithContentDescription("Close").performClick()
            assertEquals(listOf("drawn:null"), actions.calls)
        }
        runComposeUiTest {
            val actions = Actions()
            val attached =
                DevPreviewUi(
                    port = 5173,
                    target = phone,
                    phase = PagePhase.Ready,
                    shown = phone.url,
                    canAsk = true,
                    canDraw = true,
                    attached = PreviewPicture(png),
                )
            setContent { Themed { DevPreviewScreen(attached, actions, FakeWebView, egress) } }
            onNodeWithText("Your marked-up picture goes with your words").assertExists()
            onNodeWithText("Send to the conversation").assertIsNotEnabled()
            onNodeWithContentDescription("Remove the picture").performClick()
            assertEquals(listOf("removePicture"), actions.calls)
        }
    }

    @Test
    fun `B-CHAT-587 drawing undo clear and Done return the marked-up picture`() =
        runDesktopComposeUiTest(width = 720, height = 1520) {
            val actions = Actions()
            val drawing =
                DevPreviewUi(
                    port = 5173,
                    target = phone,
                    phase = PagePhase.Ready,
                    shown = phone.url,
                    canAsk = true,
                    canDraw = true,
                    markup = PreviewPicture(testPng(size = 64)),
                )
            setContent { PhoneThemed(scale = 1.0f) { DevPreviewScreen(drawing, actions, FakeWebView, egress) } }
            waitUntil(timeoutMillis = 5_000) {
                onAllNodesWithContentDescription("Undo").fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithContentDescription("Undo").assertIsNotEnabled()
            onNodeWithTag("kit-markup-canvas").performTouchInput {
                down(center)
                moveBy(Offset(20f, 10f))
                up()
            }
            waitForIdle()
            onNodeWithContentDescription("Undo").assertIsEnabled().performClick()
            waitForIdle()
            onNodeWithContentDescription("Undo").assertIsNotEnabled()
            onNodeWithTag("kit-markup-canvas").performTouchInput {
                down(center)
                moveBy(Offset(20f, 10f))
                up()
            }
            waitForIdle()
            onNodeWithContentDescription("Clear").assertIsEnabled().performClick()
            waitForIdle()
            onNodeWithContentDescription("Clear").assertIsNotEnabled()
            onNodeWithTag("kit-markup-canvas").performTouchInput {
                down(center)
                moveBy(Offset(20f, 10f))
                up()
            }
            waitForIdle()
            onNodeWithText("Done").performClick()
            waitUntil(timeoutMillis = 5_000) {
                actions.calls.contains("drawn:${FakeWebView.capturedBytes.size}")
            }
            assertTrue(actions.calls.contains("drawn:${FakeWebView.capturedBytes.size}"))
        }

    @Test
    fun `B-CHAT-587 renders 360 dp pictures for menu editor and attached states`() {
        val outDir = File("build/renders").also(File::mkdirs)
        val pagePng = samplePagePng()
        val base =
            DevPreviewUi(
                port = 5173,
                target = phone,
                phase = PagePhase.Ready,
                shown = phone.url,
                canAsk = true,
                canDraw = true,
            )
        val scales = listOf(1.0f to "t10", 1.3f to "t13")
        for ((scale, tag) in scales) {
            renderShot(
                outDir,
                "preview-draw-before-menu-360-$tag.png",
                scale,
                base.copy(menu = true, canDraw = false),
            )
            renderShot(
                outDir,
                "preview-draw-after-menu-360-$tag.png",
                scale,
                base.copy(menu = true, canDraw = true),
            )
            renderShot(
                outDir,
                "preview-draw-after-editor-360-$tag.png",
                scale,
                base.copy(markup = PreviewPicture(pagePng)),
                drawStroke = true,
            )
            renderShot(
                outDir,
                "preview-draw-after-attached-360-$tag.png",
                scale,
                base.copy(attached = PreviewPicture(pagePng)),
            )
        }
    }

    @Composable
    private fun PhoneThemed(scale: Float, content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalDensity provides Density(2f, scale),
            LocalKitWindow provides KitWindowInfo(360f, 760f),
        ) {
            KitTheme(
                appearance =
                    KitAppearance(
                        mode = AppearanceMode.Dark,
                        style = Style.Solid,
                        motion = MotionLevel.Off,
                    ),
                platform = DesktopKitPlatform(),
                localeTag = "en",
                stillFrame = true,
            ) {
                Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) { content() }
            }
        }
    }

    private fun renderShot(
        outDir: File,
        fileName: String,
        scale: Float,
        state: DevPreviewUi,
        drawStroke: Boolean = false,
    ) =
        runDesktopComposeUiTest(width = 720, height = 1520) {
            setContent {
                PhoneThemed(scale) { DevPreviewScreen(state, Actions(), FakeWebView, egress) }
            }
            waitForIdle()
            if (drawStroke) {
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithTag("kit-markup-canvas").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithTag("kit-markup-canvas").performTouchInput {
                    down(Offset(center.x - 70f, center.y - 30f))
                    moveBy(Offset(140f, 15f))
                    moveBy(Offset(-30f, 50f))
                    up()
                }
                waitForIdle()
            }
            val file = File(outDir, fileName)
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
            assertTrue(file.length() > 0L, "expected non-empty render $fileName")
        }

    private fun samplePagePng(): ByteArray {
        val image = BufferedImage(360, 600, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.color = Color(0x1E, 0x24, 0x30)
        g.fillRect(0, 0, 360, 600)
        g.color = Color(0x2E, 0x37, 0x48)
        g.fillRect(24, 32, 312, 64)
        g.color = Color(0x3B, 0x82, 0xF6)
        g.fillRect(24, 128, 160, 44)
        g.color = Color(0xD1, 0xD5, 0xDB)
        g.fillRect(24, 200, 280, 18)
        g.fillRect(24, 232, 220, 18)
        g.dispose()
        return ByteArrayOutputStream().use { out ->
            ImageIO.write(image, "png", out)
            out.toByteArray()
        }
    }
}
