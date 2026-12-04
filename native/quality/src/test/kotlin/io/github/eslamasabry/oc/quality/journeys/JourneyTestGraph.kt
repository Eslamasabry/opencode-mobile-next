package io.github.eslamasabry.oc.quality.journeys

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metrox.viewmodel.ViewModelGraph
import io.github.eslamasabry.oc.core.common.AppBuildInfo
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.common.CommonBindings
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.pace.DefaultPacer
import io.github.eslamasabry.oc.core.common.pace.Pacer
import io.github.eslamasabry.oc.core.common.pace.Visibility
import io.github.eslamasabry.oc.core.domain.GatewayFactory
import io.github.eslamasabry.oc.core.domain.capabilities.PlatformCapabilities
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoices
import io.github.eslamasabry.oc.engine.agents.notes.SessionNotes
import io.github.eslamasabry.oc.engine.composer.drafts.ConversationDrafts
import io.github.eslamasabry.oc.engine.composer.drafts.Drafts
import io.github.eslamasabry.oc.engine.composer.store.ComposerProfiles
import io.github.eslamasabry.oc.engine.composer.store.MemoryComposerPrefs
import io.github.eslamasabry.oc.engine.composer.vault.AttachmentVault
import io.github.eslamasabry.oc.engine.composer.vault.MemoryPayloadStore
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.engine.connection.ServerConnections
import io.github.eslamasabry.oc.engine.schedules.ScheduleEngine
import io.github.eslamasabry.oc.engine.settings.context.ContextUsageHistory
import io.github.eslamasabry.oc.engine.settings.teaching.TeachingSource
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgents
import io.github.eslamasabry.oc.feature.chats.monitor.MonitorInboxFacts
import io.github.eslamasabry.oc.feature.chats.monitor.MonitorInboxSource
import io.github.eslamasabry.oc.feature.chats.monitor.MonitoredOpen
import io.github.eslamasabry.oc.feature.chats.presentation.ConversationServers
import io.github.eslamasabry.oc.feature.chats.presentation.ConversationsFeed
import io.github.eslamasabry.oc.feature.chats.presentation.NoConversationServers
import io.github.eslamasabry.oc.feature.chats.presentation.HomeDownloads
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationHost
import io.github.eslamasabry.oc.feature.chats.presentation.NoHomeDownloads
import io.github.eslamasabry.oc.feature.chats.presentation.NoNewConversationHost
import io.github.eslamasabry.oc.feature.chats.presentation.QuietConversationsFeed
import io.github.eslamasabry.oc.ui.kitchat.KitChatEnvironment
import io.github.eslamasabry.oc.ui.shell.ShellDependencies
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Clock

/**
 * The real app graph for the journeys: every contribution the release graph has (App, Nav3 entries, the real
 * ViewModels, ConnectionRegistry and its per-connection engines, the Agents page), with the platform's edges taken
 * from a [JourneyWorld]: a virtual clock, one fake OpenCode 2 backend, Home's feed over the servers' listings, the
 * new-conversation host, the REAL update engines and the phone's agents. Unlike `DesktopAppGraph`, the update side is
 * bound (the desktop leaves `NoAgentUpdateChoices` / `NoHomeDownloads` in place), so the update journeys run.
 */
@DependencyGraph(
    AppScope::class,
    excludes = [
        CommonBindings::class,
        QuietConversationsFeed::class,
        NoNewConversationHost::class,
        NoHomeDownloads::class,
        NoConversationServers::class,
    ],
)
internal interface JourneyTestGraph : ViewModelGraph, AgentsPageStandIns {
    val registry: ConnectionRegistry
    val shell: ShellDependencies
    val kitChatEnvironment: KitChatEnvironment

    @Provides @SingleIn(AppScope::class)
    fun dispatchers(): AppDispatchers = JourneyDispatchers

    @Provides fun clock(world: JourneyWorld): Clock = world.clock

    @Provides fun appScope(world: JourneyWorld): AppCoroutineScope = world.appScope

    @Provides fun platformCapabilities(): PlatformCapabilities = PlatformCapabilities.desktop()

    @Provides @SingleIn(AppScope::class)
    fun pacer(): Pacer = DefaultPacer(MutableStateFlow(Visibility.Foreground))

    @Provides @IntoSet fun backend(world: JourneyWorld): GatewayFactory = world.gateways

    @Provides fun feed(world: JourneyWorld): ConversationsFeed = world.feed

    @Provides fun conversationServers(world: JourneyWorld): ConversationServers = world.servers

    @Provides fun newConversation(world: JourneyWorld): NewConversationHost = world.newConversation

    @Provides fun downloads(world: JourneyWorld): HomeDownloads = world.updates.downloads

    @Provides fun updateChoices(world: JourneyWorld): AgentUpdateChoices = world.updates.engine

    @Provides @SingleIn(AppScope::class) @IntoSet
    fun drafts(world: JourneyWorld, dispatchers: AppDispatchers): ConversationDrafts =
        ConversationDrafts(
            Drafts(MemoryComposerPrefs(), AttachmentVault(MemoryPayloadStore()), AnyProfile, world.clock),
            world.appScope,
            dispatchers,
        )

    // This phone's agents, as the Agents page reads them (its other ports: AgentsPageStandIns).
    @Provides fun phoneAgents(world: JourneyWorld): PhoneAgents = world.phoneAgents

    // What only the app graphs bind elsewhere (the same set as GraphSmokeTest's graph).
    @Provides fun contextUsage(): ContextUsageHistory = NoContextUsage

    @Provides fun monitorInbox(): MonitorInboxSource = NoMonitorInbox

    @Provides fun teaching(): TeachingSource = TeachingSource { null }

    @Provides fun servers(): ServerConnections = journeyStub()

    @Provides fun notes(registry: ConnectionRegistry): SessionNotes = SessionNotes(registry)

    @Provides
    fun schedules(): ScheduleEngine =
        ScheduleEngine(journeyStub(), journeyStub(), journeyStub(), journeyStub(), nowMs = { 0L })

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(
            @Provides buildInfo: AppBuildInfo,
            @Provides redactor: Redactor,
            @Provides world: JourneyWorld,
        ): JourneyTestGraph
    }
}

private object AnyProfile : ComposerProfiles {
    override fun exists(profileId: String) = profileId == LAPTOP.raw

    override fun count() = 1
}

private object NoContextUsage : ContextUsageHistory {
    override fun fraction(profile: ProfileId, session: String): Double? = null

    override suspend fun remember(profile: ProfileId, session: String, fraction: Double?): Outcome<Unit> =
        Outcome.Ok(Unit)
}

private object NoMonitorInbox : MonitorInboxSource {
    private val unavailable = Failure.Unavailable(FeatureId("monitor-inbox"))
    override val facts: StateFlow<MonitorInboxFacts> =
        MutableStateFlow(MonitorInboxFacts(loaded = true, failure = unavailable))

    override suspend fun refresh(): Outcome<Unit> = Outcome.Failed(unavailable)

    override suspend fun open(key: String, allowSwitch: Boolean): Outcome<MonitoredOpen> = Outcome.Failed(unavailable)

    override suspend fun token(profileId: String, sessionId: String, token: String): Outcome<String> =
        Outcome.Failed(unavailable)
}
