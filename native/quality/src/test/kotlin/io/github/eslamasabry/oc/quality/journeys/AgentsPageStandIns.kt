package io.github.eslamasabry.oc.quality.journeys

import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.Provides
import io.github.eslamasabry.oc.core.domain.RemoteTerminalRenderer
import io.github.eslamasabry.oc.feature.agents.hub.AgentComputer
import io.github.eslamasabry.oc.feature.agents.hub.AgentComputers
import io.github.eslamasabry.oc.feature.agents.hub.AgentsHubConnection
import io.github.eslamasabry.oc.feature.agents.signin.SignInAgents
import io.github.eslamasabry.oc.feature.agents.signin.SignInClipboard
import io.github.eslamasabry.oc.feature.agents.signin.SignInForeground
import io.github.eslamasabry.oc.feature.agents.signin.SignInLinks
import io.github.eslamasabry.oc.feature.agents.signin.TerminalHost
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The Agents page's platform ports, which only the phone's graph binds: a test graph built over every contribution
 * (the journeys' and the graph smoke test's) extends this so the page's entries resolve. No computers, no built-in
 * server to switch to, and no sign-in terminal: a journey that reaches one of those has left its path.
 */
interface AgentsPageStandIns {
    /** The remote terminal's renderers: the phone contributes its own; none here (declared by :feature:agenttools). */
    @Multibinds(allowEmpty = true) val remoteTerminalRenderers: Set<RemoteTerminalRenderer>

    @Provides fun agentsHub(): AgentsHubConnection = JourneyHub

    @Provides
    fun agentComputers(): AgentComputers =
        journeyStub("getComputers" to MutableStateFlow(persistentListOf<AgentComputer>()))

    @Provides fun signInTerminal(): TerminalHost = journeyStub()

    @Provides fun signInAgents(): SignInAgents = journeyStub()

    @Provides fun signInForeground(): SignInForeground = journeyStub()

    @Provides fun signInLinks(): SignInLinks = journeyStub()

    @Provides fun signInClipboard(): SignInClipboard = journeyStub()
}
