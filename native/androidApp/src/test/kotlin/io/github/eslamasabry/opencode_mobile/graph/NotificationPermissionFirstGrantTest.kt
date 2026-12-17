package io.github.eslamasabry.opencode_mobile.graph

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import dev.zacsweers.metro.createGraphFactory
import io.github.eslamasabry.oc.android.background.ComponentLiveServiceStarter
import io.github.eslamasabry.oc.android.background.LeaseAdmission
import io.github.eslamasabry.oc.core.common.AppBuildInfo
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.common.Channel
import io.github.eslamasabry.oc.core.common.LaunchMode
import io.github.eslamasabry.oc.core.data.migration.StateMigrationGate
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.core.testing.TestClock
import io.github.eslamasabry.oc.engine.analytics.NoReporting
import io.github.eslamasabry.oc.feature.agents.signin.SignInAdmission
import io.github.eslamasabry.oc.feature.agents.signin.SignInForeground
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = NotificationPermissionFirstGrantTest.TestApplication::class)
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationPermissionFirstGrantTest {
    class TestApplication : Application(), GraphOwner {
        override lateinit var appGraph: AndroidAppGraph
    }

    @Test
    fun `AUTH-07-001 grant path starts the service only after permission result and activity resume`() =
        runTest {
            val env = environment()
            try {
                shadowOf(env.app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
                val activityController =
                    Robolectric.buildActivity(ComponentActivity::class.java)
                        .create()
                        .start()
                        .resume()
                val activity = activityController.get()
                assertEquals(activity, env.activities.current)

                val controller = env.hub.controller()
                val lease = controller.reserve()
                val admission = async { lease.ready() }
                runCurrent()

                val request = assertNotNull(shadowOf(activity).lastRequestedPermission)
                assertTrue(
                    Manifest.permission.POST_NOTIFICATIONS in request.requestedPermissions,
                    "must request POST_NOTIFICATIONS",
                )
                assertNull(shadowOf(env.app).peekNextStartedService())

                // Android 15 pauses our activity while the system permission prompt is in front.
                activityController.pause()
                assertNull(env.activities.current)

                // Grant becomes visible to checkSelfPermission before the result arrives or resume runs.
                shadowOf(env.app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
                advanceTimeBy(600.milliseconds)
                runCurrent()
                assertNull(
                    shadowOf(env.app).peekNextStartedService(),
                    "must not start foreground service by polling checkSelfPermission while paused",
                )

                // Android delivers onRequestPermissionsResult before onResume.
                deliverResult(activity, request.requestCode, PackageManager.PERMISSION_GRANTED)
                advanceTimeBy(200.milliseconds)
                runCurrent()
                assertNull(
                    shadowOf(env.app).peekNextStartedService(),
                    "must wait for activity resume after permission result before starting service",
                )

                // Activity resumes: now Android 15 permits starting the foreground service.
                activityController.resume()
                assertEquals(activity, env.activities.current)
                runCurrent()

                val started =
                    assertNotNull(
                        shadowOf(env.app).nextStartedService,
                        "grant and resume must start service",
                    )
                assertEquals(
                    ComponentLiveServiceStarter.SERVICE_FQCN,
                    started.component?.className,
                )
                assertTrue(env.hub.serviceBody.onForegroundResult(promised = true))
                advanceTimeBy(100.milliseconds)
                runCurrent()

                assertEquals(LeaseAdmission.Ready, admission.await())
                assertTrue(lease.active)
                lease.release()
                runCurrent()
            } finally {
                env.close()
            }
        }

    @Test
    fun `AUTH-07-001 denied permission shows NotificationsBlocked within 1 s and releases start guard`() =
        runTest {
            val env = environment()
            try {
                shadowOf(env.app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
                val activityController =
                    Robolectric.buildActivity(ComponentActivity::class.java)
                        .create()
                        .start()
                        .resume()
                val activity = activityController.get()

                val first = env.foreground.reserve()
                val firstAdmission = async { first.admitted() }
                runCurrent()

                val firstReq =
                    assertNotNull(
                        shadowOf(activity).lastRequestedPermission,
                        "first tap must request POST_NOTIFICATIONS",
                    )
                activityController.pause()
                deliverResult(activity, firstReq.requestCode, PackageManager.PERMISSION_DENIED)
                activityController.resume()

                advanceTimeBy(1.seconds)
                runCurrent()
                assertTrue(
                    firstAdmission.isCompleted,
                    "explicit denial must return within 1 s instead of spinning 30 s PROMPT_WAIT",
                )
                assertEquals(SignInAdmission.NotificationsBlocked, firstAdmission.await())
                assertNull(shadowOf(env.app).peekNextStartedService())
                first.release()
                runCurrent()

                // Second-tap startAgain right after denial must not hit permission_in_progress.
                assertNotNull(env.activities.current, "activity must be resumed before second tap")
                val second = env.foreground.reserve()
                val secondAdmission = async { second.admitted() }
                runCurrent()

                val secondReq =
                    assertNotNull(
                        shadowOf(activity).lastRequestedPermission,
                        "second tap must request POST_NOTIFICATIONS",
                    )
                assertTrue(
                    secondReq !== firstReq,
                    "second tap must launch a fresh permission prompt after guard release",
                )
                val beforeDeliver =
                    if (secondAdmission.isCompleted) secondAdmission.getCompleted() else "pending"
                assertTrue(
                    !secondAdmission.isCompleted,
                    "second tap must wait for prompt result before deliverResult " +
                        "(admission=$beforeDeliver, rc1=${firstReq.requestCode}, " +
                        "rc2=${secondReq.requestCode}, " +
                        "perms=${secondReq.requestedPermissions.toList()})",
                )
                activityController.pause()
                shadowOf(env.app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
                deliverResult(activity, secondReq.requestCode, PackageManager.PERMISSION_GRANTED)
                activityController.resume()
                runCurrent()

                val secondOutcome =
                    if (secondAdmission.isCompleted) secondAdmission.getCompleted() else "pending"
                val started =
                    assertNotNull(
                        shadowOf(env.app).nextStartedService,
                        "second tap must start service after grant and resume " +
                            "(admission=$secondOutcome, peek=${shadowOf(env.app).peekNextStartedService()}, " +
                            "resumed=${env.activities.current != null}, " +
                            "appPerm=${env.app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)}, " +
                            "rc1=${firstReq.requestCode}, rc2=${secondReq.requestCode})",
                    )
                assertEquals(
                    ComponentLiveServiceStarter.SERVICE_FQCN,
                    started.component?.className,
                )
                assertTrue(env.hub.serviceBody.onForegroundResult(promised = true))
                advanceTimeBy(100.milliseconds)
                runCurrent()

                assertEquals(SignInAdmission.Ready, secondAdmission.await())
                second.release()
                runCurrent()
            } finally {
                env.close()
            }
        }

    private class Env(
        val app: TestApplication,
        val activities: ResumedActivities,
        val hub: BackgroundHub,
        val foreground: SignInForeground,
        private val graph: AndroidAppGraph,
    ) {
        fun close() {
            graph.appScope.coroutineContext[Job]?.cancel()
            Dispatchers.resetMain()
        }
    }

    private fun TestScope.environment(): Env {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val app = RuntimeEnvironment.getApplication() as TestApplication
        val dispatchers =
            object : AppDispatchers {
                override val main = dispatcher
                override val default = dispatcher
                override val io = dispatcher

                override fun serial(name: String) = dispatcher
            }
        val redactor = Redactor()
        val clock = TestClock()
        val scope = AppCoroutineScope(backgroundScope.coroutineContext)
        val build = AppBuildInfo("3.0.5", 10180, Channel.Preview, debuggable = true)
        val migration = MigrationWiring(app, build, redactor, scope, dispatchers, clock)
        val stores =
            PreviewStores(
                app,
                dispatchers,
                redactor,
                StateMigrationGate.alwaysOpen(),
                migration,
                build,
            )
        val activities = ResumedActivities(app)
        val hub = BackgroundHub(app, scope, dispatchers, clock, stores, activities)
        val graph =
            createGraphFactory<AndroidAppGraph.Factory>()
                .create(app, build, redactor, LaunchMode.Normal, NoReporting)
        app.appGraph = graph
        val closers =
            PreviewRuntime::class.java
                .getDeclaredField("profileClosers")
                .apply { isAccessible = true }
                .get(graph.previewRuntime) as Set<*>
        val phoneSignIn = closers.filterIsInstance<NativePhoneSignIn>().single()
        NativePhoneSignIn::class.java
            .getDeclaredField("background")
            .apply { isAccessible = true }
            .set(phoneSignIn, hub)
        val fgClass =
            Class.forName(
                "io.github.eslamasabry.opencode_mobile.graph.NativePhoneSignIn\$PhoneForeground"
            )
        val foreground =
            fgClass
                .getDeclaredConstructor(
                    NativePhoneSignIn::class.java,
                    CoroutineScope::class.java,
                )
                .apply { isAccessible = true }
                .newInstance(phoneSignIn, backgroundScope) as SignInForeground
        return Env(app, activities, hub, foreground, graph)
    }

    @Suppress("DEPRECATION")
    private fun deliverResult(activity: ComponentActivity, requestCode: Int, result: Int) {
        // Real Android delivers results via Activity.dispatchRequestPermissionsResult, which clears
        // mHasCurrentPermissionsRequest before calling onRequestPermissionsResult.
        Activity::class.java
            .getDeclaredField("mHasCurrentPermissionsRequest")
            .apply { isAccessible = true }
            .setBoolean(activity, false)
        activity.onRequestPermissionsResult(
            requestCode,
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            intArrayOf(result),
        )
    }
}
