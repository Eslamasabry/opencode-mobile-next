package io.github.eslamasabry.oc.feature.chats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.common.pace.DefaultPacer
import io.github.eslamasabry.oc.core.common.pace.Pacer
import io.github.eslamasabry.oc.core.common.pace.Visibility
import io.github.eslamasabry.oc.core.common.text.PhoneSizes
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.install.AgentAutoUpdater
import io.github.eslamasabry.oc.engine.agents.install.AgentChoiceHost
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoice
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoiceEngine
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateChoices
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateHost
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateInventory
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateJobs
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateNetwork
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateStep
import io.github.eslamasabry.oc.engine.agents.removal.RemovalResult
import io.github.eslamasabry.oc.engine.agents.store.AgentPrefs
import io.github.eslamasabry.oc.engine.agents.store.AgentPrefsEdit
import io.github.eslamasabry.oc.feature.chats.presentation.AgentUpdateSheetModel
import io.github.eslamasabry.oc.feature.chats.presentation.AgentUpdateSubmit
import io.github.eslamasabry.oc.feature.chats.presentation.AgentUpdatesViewModel
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsPhase
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsUi
import io.github.eslamasabry.oc.feature.chats.presentation.HomeWithAgentUpdates
import io.github.eslamasabry.oc.feature.chats.ui.ChatsScreen
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.routes.AppNavigator
import io.github.eslamasabry.oc.ui.routes.AppRoute
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

// Metro resolves the same non-null port key that the phone contributes to Home.
@DependencyGraph(AgentUpdateTestGraph::class)
internal interface AgentUpdateTestGraph {
    val updates: AgentUpdatesViewModel

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Provides choices: AgentUpdateChoices, @Provides pacer: Pacer, @Provides nav: AppNavigator): AgentUpdateTestGraph
    }
}

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class AgentUpdateChainTest {
    private val models = mutableListOf<AgentUpdatesViewModel>()

    private fun home(port: FakeAgentUpdateChoices): AgentUpdatesViewModel =
        createGraphFactory<AgentUpdateTestGraph.Factory>()
            .create(port, DefaultPacer(MutableStateFlow(Visibility.Foreground)), UnusedNavigation)
            .updates.also(models::add)

    @AfterTest
    fun closeModels() = models.forEach { it.viewModelScope.cancel() }

    @Composable
    private fun Home(vm: AgentUpdatesViewModel) {
        val updates by vm.state.collectAsState()
        val actions = remember(vm) { HomeWithAgentUpdates(RecordingChatsActions(), vm) }
        Themed { ChatsScreen(ChatsUi(phase = ChatsPhase.Empty, agentUpdates = updates), actions) }
    }

    @Test
    fun `B-UPD-001 a due offer reaches the Home sheet through the bound port`() = kitUiTest {
        val port = FakeAgentUpdateChoices(null)
        val vm = home(port)
        setContent { Home(vm) }
        onNodeWithText(TITLE).assertDoesNotExist()
        runOnIdle { port.offer.value = FakeAgentUpdateChoices.dueOffer() }
        onNodeWithText(TITLE).assertExists()
        val needed = checkNotNull(port.current.items.single().downloadBytes)
        onNodeWithText("Update all · ${PhoneSizes.text(needed)}").assertIsEnabled()
    }

    @Test
    fun `B-UPD-002 Not now leaves a Review action on Home across a restart`() = kitUiTest {
        val port = FakeAgentUpdateChoices()
        var vm by mutableStateOf(home(port))
        setContent { key(vm) { Home(vm) } }
        onNodeWithText("Not now").performClick()
        onNodeWithText(TITLE).assertDoesNotExist()
        onNodeWithText("Agent updates ready").assertExists()
        onNodeWithText("Review updates").assertExists()
        runOnIdle {
            assertTrue(port.current.answered)
            vm.viewModelScope.cancel()
            vm = home(port)
        }
        onNodeWithText(TITLE).assertDoesNotExist()
        onNodeWithText("Agent updates ready").assertExists()
        onNodeWithText("Review updates").performClick()
        onNodeWithText(TITLE).assertExists()
        assertEquals(1, port.reviews.count { it })
    }

    @Test
    fun `B-UPD-003 a refresh finishing after the decision leaves the sheet closed`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val port = FakeAgentUpdateChoices()
            val reading = CompletableDeferred<Unit>()
            port.finishReading = reading
            val vm = home(port)
            backgroundScope.launch { vm.state.collect {} }
            runCurrent()
            assertTrue(vm.state.value.sheet.visible)
            advanceTimeBy(30_000)
            runCurrent()
            assertEquals(listOf(false), port.reviews)
            vm.proceedAgentUpdates()
            runCurrent()
            assertEquals(AgentUpdateChoice.Update, port.current.items.single().choice)
            assertFalse(vm.state.value.sheet.visible)
            reading.complete(Unit)
            runCurrent()
            advanceTimeBy(30_000)
            runCurrent()
            assertFalse(port.current.sheetDue)
            assertFalse(vm.state.value.sheet.visible)
            assertEquals(listOf(false), port.reviews)
        } finally {
            closeModels()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `B-UPD-004 changes to room and network leave the answer closed until the question changes`() = runTest {
        // Review of a deferred offer is both answered and due. Re-deliver that question with new readings.
        val port = FakeAgentUpdateChoices()
        val sheet = AgentUpdateSheetModel(port, backgroundScope)
        sheet.notNow()
        runCurrent()
        sheet.review()
        runCurrent()
        val reviewed = port.current
        assertTrue(reviewed.answered && sheet.current().sheet.visible)
        sheet.applyChoices()
        runCurrent()
        assertFalse(sheet.current().sheet.visible)
        port.offer.value = reviewed.copy(freeBytes = 0)
        assertFalse(sheet.current().sheet.visible)
        port.offer.value = reviewed.copy(network = AgentUpdateNetwork.Metered)
        assertFalse(sheet.current().sheet.visible)
        val row = reviewed.items.single()
        port.offer.value = reviewed.copy(items = listOf(row.copy(toVersion = "3")))
        assertTrue(sheet.current().sheet.visible)
        port.offer.value = reviewed.copy(items = listOf(row.copy(id = AgentId.CLAUDE, name = "Claude Code")))
        assertTrue(sheet.current().sheet.visible)
    }

    @Test
    fun `B-UPD-005 the update button explains low space and enables when the reading fits`() = kitUiTest {
        val free = 40 * FakeAgentUpdateChoices.MIB
        val port = FakeAgentUpdateChoices(FakeAgentUpdateChoices.dueOffer().copy(freeBytes = free))
        val vm = home(port)
        setContent { Home(vm) }
        val needed = checkNotNull(port.current.items.single().downloadBytes)
        val button = onNodeWithText("Update all · ${PhoneSizes.text(needed)}")
        val reason = button.assertIsNotEnabled().fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals(
            "These updates need about ${PhoneSizes.text(needed)} and this phone has ${PhoneSizes.text(free)} free. " +
                "Keep or remove an agent, or free up space.",
            reason,
        )
        runOnIdle { port.offer.value = port.current.copy(freeBytes = needed) }
        button.assertIsEnabled()
    }

    @Test
    fun `B-UPD-029 Wi-Fi submit refreshed to mobile before decide withholds mobile consent`() = runTest {
        val codex = AgentId("codex")
        var net = AgentUpdateNetwork.Unmetered
        val engine = AgentUpdateChoiceEngine("1", ChainPrefs(), chainHost { net })
        engine.refresh()
        val sheet = AgentUpdateSheetModel(engine, backgroundScope)
        // Submit while the sheet shows Wi-Fi (no Wi-Fi only switch); refresh to mobile data before decide() runs.
        sheet.applyChoices()
        net = AgentUpdateNetwork.Metered
        engine.refresh()
        runCurrent()
        assertTrue(engine.allowed(codex), "update choice should still be saved")
        assertFalse(engine.mobile.covers(codex), "Wi-Fi submit must never grant mobile-data consent")
        val mobileJobs = ChainJobs()
        val mobileUpdater = AgentAutoUpdater(chainAutoHost(engine, codex) { true }, mobileJobs) { false }
        mobileUpdater.changed()
        assertEquals(emptyList(), mobileJobs.started)
        assertEquals(AgentUpdateStep.WaitingMetered, mobileUpdater.decision.value.step)
        // An update submitted on Wi-Fi still starts immediately while Wi-Fi is available.
        val wifiJobs = ChainJobs()
        AgentAutoUpdater(chainAutoHost(engine, codex) { false }, wifiJobs) { false }.changed()
        assertEquals(listOf(codex), wifiJobs.started)
        // Explicit opt-in: person sees Wi-Fi only on mobile data and turns it off -> mobile consent granted.
        val explicitEngine = AgentUpdateChoiceEngine("1", ChainPrefs(), chainHost { AgentUpdateNetwork.Metered })
        explicitEngine.refresh()
        val explicitSheet = AgentUpdateSheetModel(explicitEngine, backgroundScope)
        explicitSheet.chooseWifiOnly(false)
        explicitSheet.applyChoices()
        runCurrent()
        assertTrue(explicitEngine.mobile.covers(codex), "explicit mobile-data opt-in must grant consent")
    }

    @Test
    fun `B-UPD-029 Update all honors mobile choice when visible and waits when hidden`() = runTest {
        val base = FakeAgentUpdateChoices.dueOffer().copy(network = AgentUpdateNetwork.Metered)
        val codex = base.items.single()
        val claude = codex.copy(id = AgentId.CLAUDE, name = "Claude Code")
        val visiblePort = FakeAgentUpdateChoices(base.copy(items = listOf(codex, claude)))
        val visibleSheet = AgentUpdateSheetModel(visiblePort, backgroundScope)
        visibleSheet.chooseWifiOnly(false)
        visibleSheet.choose(codex.id, AgentUpdateChoice.Keep)
        visibleSheet.applyChoices(AgentUpdateSubmit.UpdateAll)
        runCurrent()

        assertTrue(visiblePort.current.items.all { it.choice == AgentUpdateChoice.Update })
        assertEquals(listOf(false), visiblePort.waitForWifiCalls)

        val hiddenPort = FakeAgentUpdateChoices(base)
        val hiddenSheet = AgentUpdateSheetModel(hiddenPort, backgroundScope)
        hiddenSheet.chooseWifiOnly(false)
        hiddenSheet.choose(codex.id, AgentUpdateChoice.Keep)
        hiddenSheet.applyChoices(AgentUpdateSubmit.UpdateAll)
        runCurrent()

        assertEquals(AgentUpdateChoice.Update, hiddenPort.current.items.single().choice)
        assertEquals(listOf(true), hiddenPort.waitForWifiCalls)
    }

    private fun chainHost(network: () -> AgentUpdateNetwork): AgentChoiceHost =
        object : AgentChoiceHost {
            override suspend fun inventory() =
                AgentUpdateInventory(
                    FakeAgentUpdateChoices.dueOffer().items,
                    network(),
                    100 * FakeAgentUpdateChoices.MIB,
                )

            override suspend fun hasRoom(id: AgentId) = true

            override suspend fun busy() = false

            override suspend fun remove(id: AgentId): Outcome<RemovalResult> = error("not used")
        }

    private fun chainAutoHost(
        engine: AgentUpdateChoiceEngine,
        agent: AgentId,
        meteredNow: () -> Boolean,
    ): AgentUpdateHost =
        object : AgentUpdateHost {
            override suspend fun refresh() = Unit
            override val readDue = false
            override suspend fun read() = Unit
            override val installed = listOf(agent)
            override val behind = setOf(agent)
            override val helperBehind = false
            override val pinKey = "pins"
            override val switchPending = false
            override val installProblem = false
            override val metered get() = meteredNow()
            override fun updateAllowed(agent: AgentId) = engine.allowed(agent)
            override fun meteredYes(agent: AgentId) = engine.mobile.covers(agent)
            override fun spendMeteredYes(agent: AgentId) = engine.mobile.spend(agent)
        }

    private class ChainJobs : AgentUpdateJobs {
        val started = mutableListOf<AgentId>()
        override var running = false
        override var failed = false
        override suspend fun update(agent: AgentId): Boolean = true.also { started += agent }
    }

    private class ChainPrefs : AgentPrefs {
        private val strings = mutableMapOf<String, String>()
        override val changes: StateFlow<Set<String>> = MutableStateFlow(emptySet())
        override fun string(key: String): String? = strings[key]
        override fun bool(key: String): Boolean? = null
        override fun stringList(key: String): List<String>? = null
        override fun keys(prefix: String): Set<String> = strings.keys.filter { it.startsWith(prefix) }.toSet()
        override suspend fun commit(edit: AgentPrefsEdit.() -> Unit): Outcome<Unit> {
            edit(
                object : AgentPrefsEdit {
                    override fun putString(key: String, value: String) {
                        strings[key] = value
                    }
                    override fun putBool(key: String, value: Boolean) = Unit
                    override fun putStringList(key: String, value: List<String>) = Unit
                    override fun remove(key: String) {
                        strings.remove(key)
                    }
                }
            )
            return Unit.ok()
        }
    }

    // All five journeys stay on Home. Any attempt to leave it fails the test.
    private object UnusedNavigation : AppNavigator {
        override val top: StateFlow<AppRoute?> get() = error("Unexpected navigation read")
        override fun open(route: AppRoute): Unit = error("Unexpected navigation")
        override fun openChat(ref: ConversationRef, focusComposer: Boolean): Unit = error("Unexpected navigation")
        override fun land(): Unit = error("Unexpected navigation")
        override fun replaceRoot(root: AppRoute): Unit = error("Unexpected navigation")
        override fun back(): Unit = error("Unexpected navigation")
    }

    private companion object {
        const val TITLE = "Updates for your agents"
    }
}
