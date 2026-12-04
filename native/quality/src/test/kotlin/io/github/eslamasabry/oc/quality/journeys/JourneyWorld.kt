package io.github.eslamasabry.oc.quality.journeys

import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.domain.ImportableConversation
import io.github.eslamasabry.oc.core.domain.ImportableConversations
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionStatus
import io.github.eslamasabry.oc.core.testing.FakeServerGateway
import io.github.eslamasabry.oc.core.testing.TestClock
import io.github.eslamasabry.oc.engine.agents.feed.ChatFeed
import io.github.eslamasabry.oc.engine.agents.feed.ChatFeedSnapshot
import io.github.eslamasabry.oc.engine.agents.feed.OpenCodeChatFeedSource
import io.github.eslamasabry.oc.engine.agents.feed.OpenCodeListing
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateNetwork
import io.github.eslamasabry.oc.feature.agents.hub.AgentsHubConnection
import io.github.eslamasabry.oc.feature.agents.hub.AgentsHubConnectionUi
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentRemoval
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentRow
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentStatus
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgents
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentsState
import io.github.eslamasabry.oc.feature.chats.presentation.ConversationServer
import io.github.eslamasabry.oc.feature.chats.presentation.ConversationServers
import io.github.eslamasabry.oc.feature.chats.presentation.ConversationsFeed
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationAttempt
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationHost
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationProject
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationServer
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationSetup
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.Collections

/**
 * Everything one journey controls, handed to [JourneyTestGraph]: a virtual clock, the fake server, the two servers'
 * listings, the new-conversation host, the update side and the phone's agents. Each journey makes its own world.
 */
internal class JourneyWorld(
    laptopSessions: List<Session> = emptyList(),
    deskSessions: List<Session> = emptyList(),
    network: AgentUpdateNetwork = AgentUpdateNetwork.Unmetered,
    /** The app was just updated and OpenCode, the helper and two agents are behind its pins (J1, J6). */
    agentUpdates: Boolean = false,
) {
    val clock: TestClock = TestClock()
    val now: Long get() = clock.now.toEpochMilliseconds()
    val appScope: AppCoroutineScope = AppCoroutineScope(SupervisorJob() + JourneyDispatchers.default)
    val server: JourneyServer = JourneyServer(FakeServerGateway(laptopSessions))
    val gateways: JourneyGateways = JourneyGateways(server)
    val laptop: MutableStateFlow<OpenCodeListing> = MutableStateFlow(OpenCodeListing(sessions = laptopSessions))
    val desk: MutableStateFlow<OpenCodeListing> = MutableStateFlow(OpenCodeListing(sessions = deskSessions))
    val feed: ConversationsFeed = JourneyFeed(this)
    val newConversation: JourneyNewConversation = JourneyNewConversation(this)
    val updates: JourneyUpdates = JourneyUpdates(network, appScope, agentUpdates)

    /** The Desk's own server: its conversations reuse the Laptop's ids. */
    val deskServer: JourneyServer = JourneyServer(FakeServerGateway(deskSessions))

    /** The live servers All conversations reads page by page, each through its own gateway. */
    val servers: ConversationServers =
        object : ConversationServers {
            override val servers: StateFlow<ImmutableList<ConversationServer>> =
                MutableStateFlow(
                    persistentListOf(
                        ConversationServer(LAPTOP, "Laptop", server, null),
                        ConversationServer(DESK, "Desk", deskServer, null),
                    ),
                )
        }
    val phoneAgents: JourneyPhoneAgents = JourneyPhoneAgents()

    init {
        server.base.capabilities.value = ServerCapabilities()
    }

    /** A conversation of the Laptop's changes state as the server's listing reports it. */
    fun laptopStatus(session: SessionId, status: SessionStatus?, needsYou: Boolean = false) {
        laptop.update { listing ->
            listing.copy(
                statuses = if (status == null) listing.statuses - session else listing.statuses + (session to status),
                needsYou = if (needsYou) listing.needsYou + session else listing.needsYou - session,
            )
        }
    }

    /** A new conversation the server created: on the server and in the Laptop's listing. */
    fun addLaptopSession(session: Session) {
        server.base.sessionList = (server.base.sessionList + session).toImmutableList()
        laptop.update { it.copy(sessions = it.sessions + session) }
    }

    fun close() {
        appScope.cancel()
    }
}

/** The app's dispatchers on the desktop JVM (the app's own set is internal to :core:common). */
internal object JourneyDispatchers : AppDispatchers {
    override val main: CoroutineDispatcher get() = Dispatchers.Main.immediate
    override val default: CoroutineDispatcher = Dispatchers.Default
    override val io: CoroutineDispatcher = Dispatchers.IO

    override fun serial(name: String): CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1, name)
}

/** Home's list: the real merged feed over one OpenCode source per server (the app binds the same per live graph). */
private class JourneyFeed(world: JourneyWorld) : ConversationsFeed {
    private val feed =
        ChatFeed(
            listOf(
                OpenCodeChatFeedSource(LAPTOP, "Laptop", world.laptop),
                OpenCodeChatFeedSource(DESK, "Desk", world.desk),
            ),
            world.appScope,
        )
    override val snapshot: StateFlow<ChatFeedSnapshot> = feed.snapshot

    override suspend fun refresh(): Outcome<Unit> = feed.refresh()
}

/**
 * New conversation on the Laptop: one project, the server's defaults. Start creates the conversation on the fake
 * server and opens it; the journey then streams the reply.
 */
internal class JourneyNewConversation(private val world: JourneyWorld) : NewConversationHost {
    /** The words each Start sent, in order. */
    val sent: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override val servers: StateFlow<List<NewConversationServer>> =
        MutableStateFlow(listOf(NewConversationServer(LAPTOP, "Laptop", connected = true)))

    override suspend fun setup(profile: ProfileId): Outcome<NewConversationSetup> =
        NewConversationSetup(
            directory = null,
            projects = listOf(NewConversationProject(JOURNEY_DIR, PROJECT_NAME, separateCopy = false)),
            models = emptyList(),
            agents = emptyList(),
        ).ok()

    override suspend fun draft(profile: ProfileId, directory: String?): Outcome<String> = "".ok()

    override suspend fun saveDraft(profile: ProfileId, directory: String?, text: String): Outcome<Unit> = Unit.ok()

    @Suppress("LongParameterList") // the port's own signature
    override suspend fun start(
        profile: ProfileId,
        directory: String,
        text: String,
        model: ModelRef?,
        agent: String?,
        separateCopy: Boolean,
        previous: NewConversationAttempt?,
        onStarted: (ConversationRef) -> Unit,
    ): NewConversationAttempt {
        sent += text
        val session = journeySession(NEW_SESSION.raw, NEW_TITLE, world.now)
        world.addLaptopSession(session)
        val ref = ConversationRef(profile, session.id)
        onStarted(ref)
        return NewConversationAttempt(directory, ref = ref, dispatched = true, creationAttempted = true)
    }

    override suspend fun imports(profile: ProfileId, directory: String): Outcome<ImportableConversations> =
        Outcome.Failed(Failure.Unavailable(FeatureId("journeyImports")))

    override suspend fun import(
        profile: ProfileId,
        directory: String,
        conversation: ImportableConversation,
    ): Outcome<ConversationRef> = Outcome.Failed(Failure.Unavailable(FeatureId("journeyImports")))

    companion object {
        const val PROJECT_NAME = "harbor-app"
        const val NEW_TITLE = "Plan the journey gate"
        val NEW_SESSION = SessionId("journey-new")
    }
}

/** This phone's agents as the Agents page reads them: two installed agents that can be removed. */
internal class JourneyPhoneAgents : PhoneAgents {
    val removed: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override val state: MutableStateFlow<PhoneAgentsState> =
        MutableStateFlow(
            PhoneAgentsState(
                available = true,
                agents = persistentListOf(agent("claude", "Claude Code"), agent("codex", "Codex")),
            ),
        )

    override suspend fun refresh(): Outcome<Unit> = Unit.ok()

    override suspend fun remove(id: String): Outcome<PhoneAgentRemoval> {
        removed += id
        state.update { it.copy(agents = it.agents.filterNot { row -> row.id == id }.toImmutableList()) }
        return PhoneAgentRemoval.Removed(FREED_BYTES).ok()
    }

    private fun agent(id: String, name: String) =
        PhoneAgentRow(id, name, PhoneAgentStatus.Ready, removable = true, installedVersion = "1.0.0")

    private companion object {
        const val FREED_BYTES = 200_000_000L
    }
}

/** The Agents page's connection switch: this phone has no built-in server to switch to. */
internal object JourneyHub : AgentsHubConnection {
    override val state: StateFlow<AgentsHubConnectionUi> = MutableStateFlow(AgentsHubConnectionUi())

    override suspend fun switchToBuiltIn(): Outcome<Unit> = Outcome.Failed(Failure.Unavailable(FeatureId("builtIn")))
}

/**
 * A stand-in for a port no journey walks into: the graph builds it, [answers] gives its few reads, and any other call
 * fails loudly (a journey that reaches it has left its path).
 */
internal inline fun <reified T : Any> journeyStub(vararg answers: Pair<String, Any?>): T {
    val known = answers.toMap()
    val loader = T::class.java.classLoader
    return java.lang.reflect.Proxy.newProxyInstance(loader, arrayOf(T::class.java)) { self, m, args ->
        when (m.name) {
            in known -> known[m.name]
            "toString" -> "journey stub ${T::class.simpleName}"
            "hashCode" -> System.identityHashCode(self)
            "equals" -> self === args?.firstOrNull()
            else -> throw UnsupportedOperationException("${T::class.simpleName}.${m.name} is off every journey")
        }
    } as T
}
