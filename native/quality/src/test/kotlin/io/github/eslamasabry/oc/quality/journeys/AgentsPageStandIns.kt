package io.github.eslamasabry.oc.quality.journeys

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Multibinds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.data.kv.FlutterPrefsCodec
import io.github.eslamasabry.oc.core.data.kv.InMemoryPrefsBackend
import io.github.eslamasabry.oc.core.data.kv.JavaListDecoder
import io.github.eslamasabry.oc.core.data.kv.PrefsKeyValueStore
import io.github.eslamasabry.oc.core.data.lane.DefaultWriterLanes
import io.github.eslamasabry.oc.core.data.migration.StateMigrationGate
import io.github.eslamasabry.oc.core.domain.RemoteTerminalRenderer
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.ui.kitchat.KitChatEnvironment
import io.github.eslamasabry.oc.engine.settings.teaching.ShowMeTargets
import io.github.eslamasabry.oc.engine.settings.teaching.TipController
import io.github.eslamasabry.oc.feature.agents.hub.AgentComputer
import io.github.eslamasabry.oc.feature.agents.hub.AgentComputers
import io.github.eslamasabry.oc.feature.agents.hub.AgentsHubConnection
import io.github.eslamasabry.oc.feature.agents.signin.SignInAgents
import io.github.eslamasabry.oc.feature.agents.signin.SignInClipboard
import io.github.eslamasabry.oc.feature.agents.signin.SignInForeground
import io.github.eslamasabry.oc.feature.agents.signin.SignInLinks
import io.github.eslamasabry.oc.feature.agents.signin.TerminalHost
import io.github.eslamasabry.oc.feature.agents.tools.presentation.ToolsSource
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Clock

/**
 * The Agents page's platform ports, which only the phone's graph binds: a test graph built over every contribution
 * (the journeys' and the graph smoke test's) extends this so the page's entries resolve. No computers, no built-in
 * server to switch to, and no sign-in terminal: a journey that reaches one of those has left its path.
 */
interface AgentsPageStandIns {
    /** The remote terminal's renderers: the phone contributes its own; none here (declared by :feature:agenttools). */
    @Multibinds(allowEmpty = true) val remoteTerminalRenderers: Set<RemoteTerminalRenderer>

    /** "Show me" arrivals on the Agents page, over tips kept in memory (the phone keeps them in its preferences). */
    @Provides @SingleIn(AppScope::class)
    fun showMeTargets(scope: AppCoroutineScope, clock: Clock, dispatchers: AppDispatchers): ShowMeTargets {
        val prefs =
            PrefsKeyValueStore(
                InMemoryPrefsBackend(), FlutterPrefsCodec(JavaListDecoder.Unsupported),
                StateMigrationGate.alwaysOpen(), dispatchers.io,
            )
        return ShowMeTargets(TipController(prefs, DefaultWriterLanes(), clock, scope), scope)
    }

    /** The chat kit's environment (the app graphs build it from the redactor; the Agents page draws Markdown). */
    @Provides
    fun chatEnvironment(redactor: Redactor, dispatchers: AppDispatchers): KitChatEnvironment =
        KitChatEnvironment(redactor, dispatchers)

    @Provides fun agentsHub(): AgentsHubConnection = JourneyHub

    @Provides
    fun agentComputers(): AgentComputers =
        journeyStub("getComputers" to MutableStateFlow(persistentListOf<AgentComputer>()))

    /** The agent tools list reads the phone's own wiring; no journey opens it. */
    @Provides fun agentTools(): ToolsSource = journeyStub()

    @Provides fun signInTerminal(): TerminalHost = journeyStub()

    @Provides fun signInAgents(): SignInAgents = journeyStub()

    @Provides fun signInForeground(): SignInForeground = journeyStub()

    @Provides fun signInLinks(): SignInLinks = journeyStub()

    @Provides fun signInClipboard(): SignInClipboard = journeyStub()
}
