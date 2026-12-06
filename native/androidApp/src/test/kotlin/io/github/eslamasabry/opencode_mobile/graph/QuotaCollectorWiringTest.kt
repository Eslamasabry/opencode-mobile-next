package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import android.app.NotificationManager
import dev.zacsweers.metro.createGraphFactory
import io.github.eslamasabry.oc.android.notifications.AlertKind
import io.github.eslamasabry.oc.android.notifications.AlertShown
import io.github.eslamasabry.oc.android.notifications.CodingAlert
import io.github.eslamasabry.oc.core.common.AppBuildInfo
import io.github.eslamasabry.oc.core.common.Channel
import io.github.eslamasabry.oc.core.common.LaunchMode
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.analytics.NoReporting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The Switch app's quota alert publisher, built from the phone graph's own preferences: a quota alert that carries no
 * opaque monitor token is refused and never reaches the notification shade.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class QuotaCollectorWiringTest {
    @Test
    fun `B-ANDR-067 quota alerts reject a route without opaque scope`() {
        val app = RuntimeEnvironment.getApplication()
        val preferences = (quotaGraph(app) as SettingsAppGraph).appPreferences
        val publisher = QuotaAlertPublisher(app, preferences)

        val shown =
            publisher.show(
                CodingAlert(
                    AlertKind.Quota,
                    "quota",
                    "quota:fixture:codex",
                    profileId = "fixture",
                    monitorToken = "",
                )
            )

        assertEquals(AlertShown.Invalid, shown)
        val shade = app.getSystemService(NotificationManager::class.java).activeNotifications
        assertTrue(shade.isEmpty(), "the shade shows ${shade.size} notification(s)")
    }
}

private fun quotaGraph(app: Application): AndroidAppGraph =
    createGraphFactory<AndroidAppGraph.Factory>().create(
        app, AppBuildInfo("3.0.5", 10180, Channel.Preview, debuggable = true), Redactor(), LaunchMode.Normal,
        NoReporting,
    )
