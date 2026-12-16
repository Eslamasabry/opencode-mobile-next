package io.github.eslamasabry.opencode_mobile

import android.app.Application
import android.app.Service
import android.content.Intent
import dev.zacsweers.metro.createGraphFactory
import io.github.eslamasabry.oc.core.common.AppBuildInfo
import io.github.eslamasabry.oc.core.common.Channel
import io.github.eslamasabry.oc.core.common.LaunchMode
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.analytics.NoReporting
import io.github.eslamasabry.opencode_mobile.graph.AndroidAppGraph
import io.github.eslamasabry.opencode_mobile.graph.EnglishCopyResources
import io.github.eslamasabry.opencode_mobile.graph.GraphOwner
import io.github.eslamasabry.opencode_mobile.graph.replyWatch
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * FGS-02: when Android's time limit calls `onTimeout`, the service has a few seconds to stop or Android ends the whole
 * app (ForegroundServiceDidNotStopInTime, 3.0.8 on Android 16). A stop bound to a start id, `stopSelf(id)` or
 * `stopSelfResult(id)`, does nothing on a device once a later start arrived; Robolectric records it as a stop all the
 * same, so [stoppedAfter] counts only what Android would honour.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [35],
    application = BackgroundTimeoutStopTest.TestApplication::class,
    // App unit tests run without Android resources; the graph's notification copy comes from the values XML.
    shadows = [EnglishCopyResources::class],
)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class BackgroundTimeoutStopTest {
    class TestApplication : Application(), GraphOwner {
        override lateinit var appGraph: AndroidAppGraph
    }

    @AfterTest
    fun resetMain() {
        Dispatchers.resetMain()
    }

    @Test
    fun `FGS-02-003 a widget short-service timeout after a later start stops the service`() {
        // The widget's work stays queued: the time limit arrives while both taps are still running.
        Dispatchers.setMain(StandardTestDispatcher())
        val app = RuntimeEnvironment.getApplication() as TestApplication
        app.appGraph = createGraphFactory<AndroidAppGraph.Factory>().create(
            app,
            AppBuildInfo("3.0.8", 10_000, Channel.Preview, debuggable = true),
            Redactor(),
            LaunchMode.Normal,
            NoReporting,
        )
        val service = Robolectric.buildService(BackgroundConnectionService::class.java).create().get()

        service.onStartCommand(widgetTap(), 0, 1)
        service.onStartCommand(widgetTap(), 0, 2)
        assertFalse(app.replyWatch.holds(service), "no data-sync promise is held: only the widget's short service")
        assertFalse(shadowOf(service).isStoppedBySelf, "the taps alone never stop the service")

        service.onTimeout(1)

        assertTrue(stoppedAfter(service, lastStart = 2), "the timed-out service must stop even after a later start")
    }

    /** A widget tap as the widget sends it: the frozen action and a payload of identifiers only. */
    private fun widgetTap(): Intent =
        Intent(io.github.eslamasabry.oc.android.widgets.BackgroundConnectionService.ACTION_WIDGET_ACTION)
            .putExtra("oc.widgetPayload", """{"id":"tap","action":"open"}""")

    /** Android honours a plain stopSelf(), and an id-bound stop only for the latest start id. */
    private fun stoppedAfter(service: Service, lastStart: Int): Boolean {
        val shadow = shadowOf(service)
        val boundIds = listOf(shadow.stopSelfId, shadow.stopSelfResultId).filter { it != 0 }
        return shadow.isStoppedBySelf && boundIds.all { it == lastStart }
    }
}
