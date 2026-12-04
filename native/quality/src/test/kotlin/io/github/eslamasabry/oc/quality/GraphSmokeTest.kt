package io.github.eslamasabry.oc.quality

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.CreationExtras
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import io.github.eslamasabry.oc.core.common.AppBuildInfo
import io.github.eslamasabry.oc.core.common.Channel
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.pace.DefaultPacer
import io.github.eslamasabry.oc.core.common.pace.Pacer
import io.github.eslamasabry.oc.core.common.pace.Visibility
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.GatewayFactory
import io.github.eslamasabry.oc.core.domain.capabilities.PlatformCapabilities
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.model.ProfileTrust
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.ServerProfile
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.core.testing.FakeGatewayFactory
import io.github.eslamasabry.oc.core.testing.FakeServerGateway
import io.github.eslamasabry.oc.desktop.DesktopAppGraph
import io.github.eslamasabry.oc.desktop.desktopBuildInfo
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.engine.transcript.TranscriptAccessors
import io.github.eslamasabry.oc.engine.transcript.transcript
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsAllViewModel
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsViewModel
import io.github.eslamasabry.oc.feature.chats.ChatsEntries
import io.github.eslamasabry.oc.quality.journeys.AgentsPageStandIns
import io.github.eslamasabry.oc.ui.routes.ChatsRoute
import io.github.eslamasabry.oc.ui.shell.ShellDependencies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Graph smoke (plan 03 §13.8), desktop half. The Android graph is checked by Metro at compile time in
 * :androidApp:assembleDebug; its Robolectric runtime half is an open item (P1 report).
 */
private val fake = FakeGatewayFactory(BackendKind.OpenCode2, FakeServerGateway(listOf(Session(SessionId("s1"), "One"))))

@OptIn(ExperimentalCoroutinesApi::class)
class GraphSmokeTest {
    @BeforeTest fun mainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun reset() = Dispatchers.resetMain()

    /** The release graph's contributions plus one fake backend, so a ConnectionGraph can be opened. */
    @DependencyGraph(AppScope::class)
    interface SmokeGraph : ViewModelGraph, AgentsPageStandIns {
        val registry: ConnectionRegistry
        val shell: ShellDependencies

        // The journeys put the Agents page on this classpath; only the phone has agents of its own.
        @Provides
        fun phoneAgents(): io.github.eslamasabry.oc.feature.agents.hub.PhoneAgents =
            io.github.eslamasabry.oc.feature.agents.hub.NoPhoneAgents(
                MutableStateFlow(io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentsState()),
            )

        @Provides fun platformCapabilities(): PlatformCapabilities = PlatformCapabilities.desktop()

        @Provides @SingleIn(AppScope::class)
        fun pacer(): Pacer = DefaultPacer(MutableStateFlow(Visibility.Foreground))

        @Provides @IntoSet fun fakeBackend(): GatewayFactory = fake

        // The app graphs bind these in their own modules (androidApp ProjectsWiring / MonitorInboxWiring); the smoke
        // graph only needs them resolvable.
        @Provides
        fun contextUsage(): io.github.eslamasabry.oc.engine.settings.context.ContextUsageHistory = NoContextUsage

        @Provides
        fun monitorInbox(): io.github.eslamasabry.oc.feature.chats.monitor.MonitorInboxSource = NoMonitorInbox

        @Provides fun teaching(): io.github.eslamasabry.oc.engine.settings.teaching.TeachingSource = io.github.eslamasabry.oc.engine.settings.teaching.TeachingSource { null }

        @Provides fun servers(): io.github.eslamasabry.oc.engine.connection.ServerConnections = inert()

        @Provides
        fun notes(registry: ConnectionRegistry): io.github.eslamasabry.oc.engine.agents.notes.SessionNotes =
            io.github.eslamasabry.oc.engine.agents.notes.SessionNotes(registry)

        @Provides
        fun schedules(): io.github.eslamasabry.oc.engine.schedules.ScheduleEngine =
            io.github.eslamasabry.oc.engine.schedules.ScheduleEngine(inert(), inert(), inert(), inert(), nowMs = { 0L })

        @DependencyGraph.Factory
        fun interface Factory {
            fun create(@Provides buildInfo: AppBuildInfo, @Provides redactor: Redactor): SmokeGraph
        }
    }

    @Test
    fun `desktop graph resolves accessors, entry installers and every ViewModel`() {
        val graph = createGraphFactory<DesktopAppGraph.Factory>().create(desktopBuildInfo, Redactor())
        assertTrue(graph.shell.installers.any { it is ChatsEntries }, "ChatsEntries was not contributed")
        assertIs<ChatsViewModel>(graph.metroViewModelFactory.create(ChatsViewModel::class, CreationExtras.Empty))
        val allFactory = graph.metroViewModelFactory.createManuallyAssistedFactory(ChatsAllViewModel.Factory::class)
        assertTrue(allFactory().create(ChatsRoute.All("running")).state.value.running)
        assertTrue(graph.viewModelProviders.keys.all { ViewModel::class.java.isAssignableFrom(it.java) })
    }

    @Test
    fun `a ConnectionGraph extension opens and carries contributed accessors from other engines`() = runTest {
        val graph = createGraphFactory<SmokeGraph.Factory>().create(AppBuildInfo("t", 1, Channel.Desktop, true), Redactor())
        val profile =
            ServerProfile(
                ProfileId("p1"), "Laptop", BackendKind.OpenCode2, ServerOrigin("http", "10.0.0.2", 4096),
                ProfileTrust(null, null), managedOnPhone = false, username = null,
            )
        val conn = assertIs<Outcome.Ok<*>>(graph.registry.open(profile)).value
        val connection = graph.registry.live.value.getValue(profile.id)
        assertTrue(conn === connection)
        // S4: :engine:transcript's accessor interface was merged into the generated extension.
        assertIs<TranscriptAccessors>(connection)
        assertEquals("One", (connection.transcript.session(SessionId("s1")) as Outcome.Ok).value.title)
        // Connection-scoped singletons are per extension instance.
        assertTrue(connection.transcript === connection.transcript)
        graph.registry.close(profile.id)
        assertTrue(graph.registry.live.value.isEmpty())
    }
}

private object NoContextUsage : io.github.eslamasabry.oc.engine.settings.context.ContextUsageHistory {
    override fun fraction(profile: ProfileId, session: String): Double? = null

    override suspend fun remember(profile: ProfileId, session: String, fraction: Double?): Outcome<Unit> = Outcome.Ok(Unit)
}

private object NoMonitorInbox : io.github.eslamasabry.oc.feature.chats.monitor.MonitorInboxSource {
    private val unavailable = io.github.eslamasabry.oc.core.common.Failure.Unavailable(io.github.eslamasabry.oc.core.common.FeatureId("monitor-inbox"))
    override val facts: kotlinx.coroutines.flow.StateFlow<io.github.eslamasabry.oc.feature.chats.monitor.MonitorInboxFacts> =
        kotlinx.coroutines.flow.MutableStateFlow(io.github.eslamasabry.oc.feature.chats.monitor.MonitorInboxFacts(loaded = true, failure = unavailable))

    override suspend fun refresh(): Outcome<Unit> = Outcome.Failed(unavailable)

    override suspend fun open(key: String, allowSwitch: Boolean): Outcome<io.github.eslamasabry.oc.feature.chats.monitor.MonitoredOpen> =
        Outcome.Failed(unavailable)

    override suspend fun token(profileId: String, sessionId: String, token: String): Outcome<String> = Outcome.Failed(unavailable)
}

/** A stand-in for a port only the Android app binds: the smoke graph builds it, and any call fails loudly. */
private inline fun <reified T : Any> inert(): T =
    java.lang.reflect.Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        if (method.name == "toString") "inert ${T::class.simpleName}"
        else throw UnsupportedOperationException("${T::class.simpleName}.${method.name} is not bound in the smoke graph")
    } as T
