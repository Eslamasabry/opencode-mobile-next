package io.github.eslamasabry.oc.feature.servers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.Redacted
import io.github.eslamasabry.oc.core.common.RedactorApi
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.engine.connection.SavedServer
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckFacts
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckReason
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckResult
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckState
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckStep
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckStream
import io.github.eslamasabry.oc.feature.servers.presentation.ConnectionCheckUi
import io.github.eslamasabry.oc.feature.servers.presentation.ServerLastCheck
import io.github.eslamasabry.oc.feature.servers.presentation.ServersActions
import io.github.eslamasabry.oc.feature.servers.presentation.ServersUi
import io.github.eslamasabry.oc.feature.servers.ui.ServersScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.input.KitSecretSink
import io.github.eslamasabry.oc.ui.kit.input.LocalKitSecretSink
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TestTimeSource
import kotlinx.collections.immutable.persistentListOf

/** Real ServersScreen diagnostics tests at 360 dp in English. */
@OptIn(ExperimentalTestApi::class)
class ServerDetailsDiagnosticsTest {
    private val serverId = ProfileId("laptop")
    private val server =
        SavedServer(serverId, "Home laptop", "https://name.ts.net:4096", connected = false)
    private var previousLocale: Locale = Locale.getDefault()

    @BeforeTest
    fun localeBefore() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
    }

    @AfterTest
    fun localeAfter() {
        Locale.setDefault(previousLocale)
    }

    private class RecordingActions : ServersActions {
        val checked = mutableListOf<ProfileId>()

        override fun checkConnection(id: ProfileId) {
            checked += id
        }

        override fun back() = Unit

        override fun allowCleartext(allowed: Boolean, address: String) = Unit

        override fun save(name: String, address: String, username: String, password: String) = Unit

        override fun connect(id: ProfileId) = Unit

        override fun create(id: ProfileId) = Unit

        override fun remove(id: ProfileId) = Unit
    }

    @Composable
    private fun Screen(ui: ServersUi, actions: ServersActions, fontScale: Float = 1f) {
        CompositionLocalProvider(
            LocalDensity provides Density(DENSITY, fontScale),
            LocalKitSecretSink provides KitSecretSink {},
        ) {
            KitTheme(
                appearance = KitAppearance(mode = AppearanceMode.Light, motion = MotionLevel.Off),
                platform = DesktopKitPlatform(),
                localeTag = "en",
                stillFrame = true,
            ) {
                Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                    ServersScreen(ui, actions)
                }
            }
        }
    }

    private fun ComposeUiTest.openDetails() {
        onNodeWithContentDescription(server.name).performClick()
        waitForIdle()
        onNodeWithText("Details").performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.saveRender(name: String) {
        val file = File("build/renders/$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
        assertTrue(file.length() > 0L, "expected non-empty render ${file.name}")
    }

    @Test
    fun `B-SRV-338 never checked server shows Not checked yet and Check connection button`() =
        runDesktopComposeUiTest(WIDTH_PX, HEIGHT_PX) {
            val actions = RecordingActions()
            val ui =
                ServersUi(
                    servers = persistentListOf(server),
                    connectionCheckAvailable = true,
                )
            setContent { Screen(ui, actions) }
            openDetails()
            onNodeWithText("Not checked yet").assertExists()
            onNodeWithText("Check connection").assertExists()
            saveRender("server-details-never-checked-after-360-text10")
            onNodeWithText("Check connection").performClick()
            waitForIdle()
            assertEquals(listOf(serverId), actions.checked)
        }

    @Test
    fun `B-SRV-339 failed lastChecks entry shows plain cause sentence and Just now`() =
        runDesktopComposeUiTest(WIDTH_PX, HEIGHT_PX) {
            val clock = TestTimeSource()
            val failed =
                ServerLastCheck(
                    address = server.address,
                    step = ConnectionCheckStep.Address,
                    result =
                        ConnectionCheckResult(
                            ConnectionCheckState.Fail,
                            ConnectionCheckReason.TailnetUnreachable,
                        ),
                    latencyMs = null,
                    checkedAt = clock.markNow(),
                )
            val ui =
                ServersUi(
                    servers = persistentListOf(server),
                    connectionCheckAvailable = true,
                    lastChecks = mapOf(serverId to failed),
                )
            setContent { Screen(ui, RecordingActions()) }
            openDetails()
            onNodeWithText(TAILNET_UNREACHABLE_COPY).assertExists()
            onNodeWithText("Just now").assertExists()
            assertTrue(
                onAllNodesWithText(" ms", substring = true).fetchSemanticsNodes().isEmpty()
            )
            saveRender("server-details-after-360-text10")
        }

    @Test
    fun `B-SRV-340 successful lastChecks entry shows response time in milliseconds`() =
        runDesktopComposeUiTest(WIDTH_PX, HEIGHT_PX) {
            val clock = TestTimeSource()
            val ok =
                ServerLastCheck(
                    address = server.address,
                    step = ConnectionCheckStep.Address,
                    result =
                        ConnectionCheckResult(
                            ConnectionCheckState.Pass,
                            ConnectionCheckReason.Ok,
                        ),
                    latencyMs = 120L,
                    checkedAt = clock.markNow(),
                )
            val ui =
                ServersUi(
                    servers = persistentListOf(server),
                    connectionCheckAvailable = true,
                    lastChecks = mapOf(serverId to ok),
                )
            setContent { Screen(ui, RecordingActions()) }
            openDetails()
            onNodeWithText("120 ms").assertExists()
            onNodeWithText("Just now").assertExists()
            saveRender("server-details-healthy-after-360-text10")
        }

    @Test
    fun `B-SRV-341 raw Failure details never appear in the check sheet or Details`() {
        val raw = "java.net.UnknownHostException at x.y"
        val finished =
            ConnectionCheckUi(serverId, server.name, tailnet = true)
                .finish(
                    ConnectionCheckFacts(
                        probe = Outcome.Failed(Failure.Network(NetworkWhy.Dns, rawDetails(raw))),
                        stream = ConnectionCheckStream.NotConnected,
                        elapsedMs = 0L,
                    )
                )
        runDesktopComposeUiTest(WIDTH_PX, HEIGHT_PX) {
            val ui =
                ServersUi(
                    servers = persistentListOf(server),
                    connectionCheckAvailable = true,
                    connectionCheck = finished,
                )
            setContent { Screen(ui, RecordingActions()) }
            waitForIdle()
            onNodeWithText(TAILNET_NAME_COPY).assertExists()
            assertTrue(
                onAllNodesWithText("UnknownHostException", substring = true)
                    .fetchSemanticsNodes()
                    .isEmpty()
            )
            assertTrue(
                onAllNodesWithText("x.y", substring = true).fetchSemanticsNodes().isEmpty()
            )
        }
        runDesktopComposeUiTest(WIDTH_PX, HEIGHT_PX) {
            val clock = TestTimeSource()
            val failed =
                ServerLastCheck(
                    address = server.address,
                    step = ConnectionCheckStep.Address,
                    result = finished.results.getValue(ConnectionCheckStep.Address),
                    latencyMs = null,
                    checkedAt = clock.markNow(),
                )
            val ui =
                ServersUi(
                    servers = persistentListOf(server),
                    connectionCheckAvailable = true,
                    lastChecks = mapOf(serverId to failed),
                )
            setContent { Screen(ui, RecordingActions()) }
            openDetails()
            onNodeWithText(TAILNET_NAME_COPY).assertExists()
            assertTrue(
                onAllNodesWithText("UnknownHostException", substring = true)
                    .fetchSemanticsNodes()
                    .isEmpty()
            )
            assertTrue(
                onAllNodesWithText("x.y", substring = true).fetchSemanticsNodes().isEmpty()
            )
        }
    }

    private fun captureDetailsRender(ui: ServersUi, fontScale: Float, name: String) {
        runDesktopComposeUiTest(WIDTH_PX, HEIGHT_PX) {
            setContent { Screen(ui, RecordingActions(), fontScale = fontScale) }
            openDetails()
            saveRender(name)
        }
    }

    private fun captureCheckSheetRender(
        ui: ServersUi,
        fontScale: Float,
        expectedText: String,
        name: String,
    ) {
        runDesktopComposeUiTest(WIDTH_PX, HEIGHT_PX) {
            setContent { Screen(ui, RecordingActions(), fontScale = fontScale) }
            waitForIdle()
            onNodeWithText(expectedText).assertExists()
            saveRender(name)
        }
    }

    private fun captureDetailsBeforeAndAfter(base: ServersUi, clock: TestTimeSource) {
        val failed =
            ServerLastCheck(
                address = server.address,
                step = ConnectionCheckStep.Address,
                result =
                    ConnectionCheckResult(
                        ConnectionCheckState.Fail,
                        ConnectionCheckReason.TailnetUnreachable,
                    ),
                latencyMs = null,
                checkedAt = clock.markNow(),
            )
        val ok =
            ServerLastCheck(
                address = server.address,
                step = ConnectionCheckStep.Address,
                result = ConnectionCheckResult(ConnectionCheckState.Pass, ConnectionCheckReason.Ok),
                latencyMs = 120L,
                checkedAt = clock.markNow(),
            )
        val beforeDetails =
            ServersUi(servers = persistentListOf(server), connectionCheckAvailable = false)
        captureDetailsRender(beforeDetails, 1f, "server-details-before-360-text10")
        captureDetailsRender(beforeDetails, SCALE_LARGE, "server-details-before-360-text13")
        captureDetailsRender(base, SCALE_LARGE, "server-details-never-checked-after-360-text13")
        captureDetailsRender(
            base.copy(lastChecks = mapOf(serverId to failed)),
            SCALE_LARGE,
            "server-details-after-360-text13",
        )
        captureDetailsRender(
            base.copy(lastChecks = mapOf(serverId to ok)),
            SCALE_LARGE,
            "server-details-healthy-after-360-text13",
        )
    }

    private fun captureCheckSheetBeforeAndAfter(base: ServersUi) {
        val checkBefore =
            ConnectionCheckUi(serverId, server.name, tailnet = false)
                .finish(
                    ConnectionCheckFacts(
                        probe = Outcome.Failed(Failure.Network(NetworkWhy.Unknown)),
                        stream = ConnectionCheckStream.NotConnected,
                        elapsedMs = 0L,
                    )
                )
        val checkAfter =
            ConnectionCheckUi(serverId, server.name, tailnet = true)
                .finish(
                    ConnectionCheckFacts(
                        probe = Outcome.Failed(Failure.TimedOut()),
                        stream = ConnectionCheckStream.NotConnected,
                        elapsedMs = 0L,
                    )
                )
        for ((suffix, scale) in listOf("text10" to 1f, "text13" to SCALE_LARGE)) {
            captureCheckSheetRender(
                base.copy(connectionCheck = checkBefore),
                scale,
                UNREACHABLE_COPY,
                "connection-check-sheet-before-360-$suffix",
            )
            captureCheckSheetRender(
                base.copy(connectionCheck = checkAfter),
                scale,
                TAILNET_UNREACHABLE_COPY,
                "connection-check-sheet-after-360-$suffix",
            )
        }
    }

    private fun assertRefreshVisibleAndTappable(ui: ServersUi, fontScale: Float, name: String?) {
        runDesktopComposeUiTest(WIDTH_PX, HEIGHT_PX) {
            val actions = RecordingActions()
            setContent { Screen(ui, actions, fontScale = fontScale) }
            waitForIdle()
            onNodeWithText(TAILNET_UNREACHABLE_COPY).assertExists()
            val refresh = onNodeWithText("Refresh")
            refresh.assertExists()
            val bounds = refresh.fetchSemanticsNode().boundsInRoot
            val root = onRoot().fetchSemanticsNode().boundsInRoot
            val minTargetPx = MIN_TARGET_DP * DENSITY
            assertTrue(
                bounds.top >= root.top && bounds.bottom <= root.bottom,
                "Refresh clipped vertically: $bounds vs $root",
            )
            assertTrue(
                bounds.left >= root.left && bounds.right <= root.right,
                "Refresh clipped horizontally: $bounds vs $root",
            )
            assertTrue(bounds.bottom - bounds.top >= minTargetPx, "Refresh height < 44dp: $bounds")
            assertTrue(bounds.right - bounds.left >= minTargetPx, "Refresh width < 44dp: $bounds")
            if (name != null) saveRender(name)
            refresh.performClick()
            waitForIdle()
            assertEquals(listOf(serverId), actions.checked)
        }
    }

    @Test
    fun `B-SRV-341 server Details and check sheet render cleanly at 360 dp text 1-3`() {
        val clock = TestTimeSource()
        val base = ServersUi(servers = persistentListOf(server), connectionCheckAvailable = true)
        captureDetailsBeforeAndAfter(base, clock)
        captureCheckSheetBeforeAndAfter(base)
    }

    @Test
    fun `B-SRV-341 connection check Refresh stays visible and tappable at 360 dp text 1-3 and 2-0`() {
        val checkAfter =
            ConnectionCheckUi(serverId, server.name, tailnet = true)
                .finish(
                    ConnectionCheckFacts(
                        probe = Outcome.Failed(Failure.TimedOut()),
                        stream = ConnectionCheckStream.NotConnected,
                        elapsedMs = 0L,
                    )
                )
        val ui =
            ServersUi(
                servers = persistentListOf(server),
                connectionCheckAvailable = true,
                connectionCheck = checkAfter,
            )
        assertRefreshVisibleAndTappable(ui, SCALE_LARGE, null)
        assertRefreshVisibleAndTappable(ui, SCALE_XLARGE, "connection-check-sheet-after-360-text20")
    }

    private companion object {
        const val DENSITY = 2.625f
        const val WIDTH_PX = 945
        const val HEIGHT_PX = 2100
        const val SCALE_LARGE = 1.3f
        const val SCALE_XLARGE = 2.0f
        const val MIN_TARGET_DP = 44f
        const val UNREACHABLE_COPY =
            "Could not reach the server. Check the address and that the server is running."
        const val TAILNET_NAME_COPY =
            "The Tailscale name was not found. Check that Tailscale is connected on this phone, " +
                "then check again."
        const val TAILNET_UNREACHABLE_COPY =
            "Could not reach this Tailscale address. Check that Tailscale is connected on this " +
                "phone and on the server’s computer, and that the server is running."
    }
}

@OptIn(RedactorApi::class) private fun rawDetails(text: String): Redacted = Redacted(text)
