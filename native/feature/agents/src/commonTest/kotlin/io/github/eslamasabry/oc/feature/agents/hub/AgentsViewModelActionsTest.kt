@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.eslamasabry.oc.feature.agents.hub

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.ui.routes.AppNavigator
import io.github.eslamasabry.oc.ui.routes.AppRoute
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * The Agents page's "Update the agent helper" and a failed install's "Dismiss" are wired to the real view model:
 * before, AgentsViewModel did not forward them, so the empty defaults of [AgentsActions] ran and both buttons did
 * nothing.
 */
class AgentsViewModelActionsTest {
    private object NoComputers : AgentComputers {
        override val computers = MutableStateFlow<ImmutableList<AgentComputer>>(persistentListOf())

        override suspend fun check(address: String, password: String, folder: String) =
            Outcome.Failed(Failure.TimedOut())

        override suspend fun add(name: String, address: String, password: String, folder: String) =
            Outcome.Failed(Failure.TimedOut())

        override suspend fun agents(id: ProfileId): Outcome<ImmutableList<String>> =
            Outcome.Failed(Failure.TimedOut())

        override suspend fun newConversation(id: ProfileId): Outcome<ConversationRef> =
            Outcome.Failed(Failure.TimedOut())
    }

    private object NoHub : AgentsHubConnection {
        override val state = MutableStateFlow(AgentsHubConnectionUi())

        override suspend fun switchToBuiltIn(): Outcome<Unit> = Unit.ok()
    }

    private object NoNav : AppNavigator {
        override val top = MutableStateFlow<AppRoute?>(null)

        override fun open(route: AppRoute) = Unit

        override fun openChat(ref: ConversationRef, focusComposer: Boolean) = Unit

        override fun land() = Unit

        override fun replaceRoot(root: AppRoute) = Unit

        override fun back() = Unit
    }

    private object FixedClock : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(0)
    }

    private class Phone(initial: PhoneAgentsState) : PhoneAgents {
        override val state = MutableStateFlow(initial)
        val installs = mutableListOf<String>()
        var dismissed = 0

        override suspend fun refresh(): Outcome<Unit> = Unit.ok()

        override suspend fun install(id: String): Outcome<PhoneAgentInstallResult> {
            installs += id
            return PhoneAgentInstallResult.Started.ok()
        }

        override suspend fun dismissInstallResult(): Outcome<Unit> {
            dismissed += 1
            state.value = state.value.copy(installation = null)
            return Unit.ok()
        }
    }

    private fun viewModel(phone: PhoneAgents) =
        AgentsViewModel(
            NoComputers,
            phone,
            NoNav,
            NoHub,
            phoneHosts = emptySet(),
            phoneCheckers = emptySet(),
            accounts = NoAgentAccounts(),
            drafts = NoAgentHandoffDrafts(),
            clock = FixedClock,
            ownProviders = emptySet(),
            ownAgents = emptySet(),
        )

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `B-AGENT-182 the Agents page's Update the agent helper reaches the presenter`() {
        val phone =
            Phone(
                PhoneAgentsState(
                    available = true,
                    owner = ProfileId("owner"),
                    agents = persistentListOf(PhoneAgentRow("claude", "Claude Code", PhoneAgentStatus.Ready)),
                )
            )
        val actions: AgentsActions = viewModel(phone)
        actions.updatePhoneHelper()
        assertEquals(listOf("claude"), phone.installs)
    }

    @Test
    fun `B-AGENT-182 Dismiss on a failed install reaches the presenter`() {
        val phone =
            Phone(
                PhoneAgentsState(
                    available = true,
                    agents =
                        persistentListOf(
                            PhoneAgentRow("gemini", "Gemini CLI", PhoneAgentStatus.NotInstalled, installable = true)
                        ),
                    installation = PhoneAgentInstallation("gemini", PhoneAgentInstallPhase.Failed, null),
                )
            )
        val actions: AgentsActions = viewModel(phone)
        actions.dismissInstallResult()
        assertEquals(1, phone.dismissed)
        assertNull(phone.state.value.installation)
    }
}
