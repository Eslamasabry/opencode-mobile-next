package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import dev.zacsweers.metro.createGraphFactory
import io.github.eslamasabry.oc.android.background.ForegroundFailure
import io.github.eslamasabry.oc.android.background.ForegroundLease
import io.github.eslamasabry.oc.android.background.ForegroundLoss
import io.github.eslamasabry.oc.android.background.LeaseAdmission
import io.github.eslamasabry.oc.core.common.AppBuildInfo
import io.github.eslamasabry.oc.core.common.Channel
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.LaunchMode
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.analytics.NoReporting
import io.github.eslamasabry.oc.engine.runtime.host.RuntimeStatus
import io.github.eslamasabry.oc.feature.agents.signin.SignInAdmission
import io.github.eslamasabry.oc.feature.agents.signin.SignInForeground
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Owner report 2026-11-08 (merge41): after one Antigravity sign-in, every retry said "The shell
 * didn't start". The sign-in started the phone server even while it ran, and the manual start's
 * recovery confirmation refuses a server that was already running.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = PhoneSignInRulesTest.TestApplication::class)
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneSignInRulesTest {
    class TestApplication : Application(), GraphOwner {
        override lateinit var appGraph: AndroidAppGraph
    }

    @Test
    fun `a running phone server is used as it is, never started again for a sign-in`() {
        assertFalse(PhoneSignInRules.startsServer(Outcome.Ok(RuntimeStatus(serverRunning = true))))
    }

    @Test
    fun `a stopped or unreadable phone server is started first`() {
        assertTrue(PhoneSignInRules.startsServer(Outcome.Ok(RuntimeStatus(serverRunning = false))))
        assertTrue(
            PhoneSignInRules.startsServer(Outcome.Failed(Failure.Runtime(RuntimeProblem.Generic)))
        )
    }

    @Test
    fun `AUTH-07-002 PhoneSignInWiring admitted maps permission loss to NotificationsBlocked`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            val app = RuntimeEnvironment.getApplication() as TestApplication
            val graph =
                createGraphFactory<AndroidAppGraph.Factory>()
                    .create(
                        app,
                        AppBuildInfo("3.0.5", 10180, Channel.Preview, debuggable = true),
                        Redactor(),
                        LaunchMode.Normal,
                        NoReporting,
                    )
            app.appGraph = graph
            try {
                val closers =
                    PreviewRuntime::class.java
                        .getDeclaredField("profileClosers")
                        .apply { isAccessible = true }
                        .get(graph.previewRuntime) as Set<*>
                val phoneSignIn = closers.filterIsInstance<NativePhoneSignIn>().single()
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
                        .newInstance(phoneSignIn, CoroutineScope(dispatcher)) as SignInForeground

                suspend fun admit(answer: LeaseAdmission): SignInAdmission {
                    val lease = foreground.reserve()
                    val opening =
                        lease.javaClass
                            .getDeclaredField("opening")
                            .apply { isAccessible = true }
                            .get(lease) as Job
                    opening.cancel()
                    @Suppress("UNCHECKED_CAST")
                    val ready =
                        lease.javaClass
                            .getDeclaredField("ready")
                            .apply { isAccessible = true }
                            .get(lease) as CompletableDeferred<ForegroundLease?>
                    ready.complete(
                        object : ForegroundLease {
                            override val active: Boolean = answer == LeaseAdmission.Ready
                            override val lost: Flow<ForegroundLoss> = emptyFlow()

                            override suspend fun ready(): LeaseAdmission = answer

                            override suspend fun release(): Outcome<Unit> = Unit.ok()
                        }
                    )
                    return lease.admitted()
                }

                for (code in listOf("service-notification-denied", "service-notification_denied", null)) {
                    assertEquals(
                        SignInAdmission.NotificationsBlocked,
                        admit(LeaseAdmission.Refused(ForegroundLoss(ForegroundFailure.Permission, code))),
                        "permission loss with code=$code must map to NotificationsBlocked",
                    )
                }
                assertEquals(
                    SignInAdmission.Refused("service-foreground-service-failed"),
                    admit(
                        LeaseAdmission.Refused(
                            ForegroundLoss(
                                ForegroundFailure.Unavailable,
                                "service-foreground-service-failed",
                            )
                        )
                    ),
                )
                assertEquals(
                    SignInAdmission.Refused("service-refused"),
                    admit(LeaseAdmission.Refused(ForegroundLoss(ForegroundFailure.Unavailable, null))),
                )
                assertEquals(SignInAdmission.Ready, admit(LeaseAdmission.Ready))
            } finally {
                graph.appScope.coroutineContext[Job]?.cancel()
                Dispatchers.resetMain()
            }
        }
}
