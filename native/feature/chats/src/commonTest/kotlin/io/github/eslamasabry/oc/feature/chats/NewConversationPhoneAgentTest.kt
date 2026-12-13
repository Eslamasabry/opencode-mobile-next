package io.github.eslamasabry.oc.feature.chats

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.ImportableConversation
import io.github.eslamasabry.oc.core.domain.ImportableConversations
import io.github.eslamasabry.oc.core.model.ModelRef
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationAttempt
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationHost
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationModel
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationProject
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationSheet
import io.github.eslamasabry.oc.feature.chats.presentation.PhoneStorageAccess
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationPhone
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationPhoneAgent
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationPhoneModels
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationServer
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationSetup
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationViewModel
import io.github.eslamasabry.oc.feature.chats.presentation.newConversationModelName
import io.github.eslamasabry.oc.feature.chats.presentation.phoneModelsNeedRecheck
import io.github.eslamasabry.oc.ui.routes.AgentsRoute
import io.github.eslamasabry.oc.ui.routes.AppNavigator
import io.github.eslamasabry.oc.ui.routes.AppRoute
import io.github.eslamasabry.oc.ui.routes.ChatsRoute
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * New conversation on a phone with agents (Flutter new_chat_screen.dart): the agents this phone can run are choices,
 * the choice is remembered per server, and Start begins the conversation on the helper with that agent's model.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NewConversationPhoneAgentTest {
    private val server = ProfileId("phone")
    private val helper = ProfileId("phone-agents")
    private val serverModel = ModelRef("anthropic", "server-model")
    private val claudeModel = ModelRef("claude", "sonnet")

    private class Nav : AppNavigator {
        val opened = mutableListOf<AppRoute>()
        override val top: StateFlow<AppRoute?> = MutableStateFlow(null)

        override fun open(route: AppRoute) {
            opened += route
        }

        override fun openChat(ref: ConversationRef, focusComposer: Boolean) {}

        override fun land() {}

        override fun replaceRoot(root: AppRoute) {}

        override fun back() {}
    }

    private class Started(val profile: ProfileId, val model: ModelRef?, val agent: String?, val copy: Boolean)

    private val claude = NewConversationPhoneAgent("claude", "Claude Code", "claude")
    private val codex = NewConversationPhoneAgent("codex", "Codex", "codex")

    private inner class Host(
        private val directory: String = "/root/projects/app",
        private val saved: String? = null,
        /** A ready agent not yet certified for chat: offered only once it is the chosen one (Flutter agentChoosable). */
        private val listedOnceChosen: NewConversationPhoneAgent? = null,
    ) : NewConversationHost {
        val starts = mutableListOf<Started>()
        override fun canCreateProject(profile: ProfileId): Boolean = true
        var storage: PhoneStorageAccess? = null
        var storageRequests = 0
        override suspend fun phoneStorage(profile: ProfileId): PhoneStorageAccess? = storage
        override suspend fun requestPhoneStorage(profile: ProfileId): Outcome<Unit> {
            storageRequests++
            return Outcome.Ok(Unit)
        }
        val storageTree = mutableMapOf("/storage/emulated/0" to listOf("Documents", "Download"), "/storage/emulated/0/Documents" to emptyList<String>())
        val madeFolders = mutableListOf<Pair<String, String>>()
        override suspend fun storageFolders(path: String): Outcome<List<io.github.eslamasabry.oc.feature.chats.presentation.StorageFolder>> =
            Outcome.Ok(storageTree[path].orEmpty().map { io.github.eslamasabry.oc.feature.chats.presentation.StorageFolder(it, "$path/$it") })
        override suspend fun createStorageFolder(parent: String, name: String): Outcome<String> {
            madeFolders += parent to name
            return Outcome.Ok("$parent/$name")
        }
        var projectList = emptyList<NewConversationProject>()
        val chosen = mutableListOf<Pair<ProfileId, String?>>()
        val savedModels = mutableListOf<Triple<ProfileId, String, ModelRef?>>()
        var modelReads = 0
        /** What the helper lists for the agent on the next read. */
        var agentModels = listOf(NewConversationModel(claudeModel, "Sonnet"))
        override val servers = MutableStateFlow(listOf(NewConversationServer(server, "This phone", connected = true)))

        /** Holds the agent's model list back until completed (null answers at once). */
        var modelsGate: CompletableDeferred<Unit>? = null

        /** Holds the page's setup back until completed (null answers at once). */
        var setupGate: CompletableDeferred<Unit>? = null

        /** The setup a previous visit left (null: none). */
        var remembered: NewConversationSetup? = null

        /** The server's own models on the next setup read, and the one it names as chosen. */
        var serverModels = listOf(NewConversationModel(serverModel, "Server model"))
        var serverChosen: ModelRef? = serverModel

        /** Whether the next setup read still offers Claude Code as a phone agent (false: removed or signed out). */
        var claudeOffered = true

        /** How many times the page read its setup from the server. */
        var setupReads = 0

        override fun cachedSetup(profile: ProfileId): NewConversationSetup? = remembered

        override suspend fun setup(profile: ProfileId): Outcome<NewConversationSetup> {
            setupReads++
            setupGate?.await()
            val picked = if (listedOnceChosen == null) saved else chosen.lastOrNull()?.second ?: saved
            return Outcome.Ok(
                NewConversationSetup(
                    directory = directory,
                    projects = projectList,
                    models = serverModels,
                    agents = emptyList(),
                    model = serverChosen,
                    phone =
                        NewConversationPhone(
                            helper,
                            listOfNotNull(claude.takeIf { claudeOffered }) +
                                listOfNotNull(listedOnceChosen?.takeIf { it.id == picked }),
                            listOf(codex),
                            selected = picked,
                        ),
                )
            )
        }

        override suspend fun choosePhoneAgent(profile: ProfileId, agentId: String?): Outcome<Unit> {
            chosen += profile to agentId
            return Outcome.Ok(Unit)
        }

        /** The next reads fail with this (null: they answer [agentModels]). */
        var modelsFailure: io.github.eslamasabry.oc.core.common.Failure? = null

        override suspend fun phoneAgentModels(profile: ProfileId, agentId: String): Outcome<NewConversationPhoneModels> {
            modelReads++
            modelsGate?.await()
            modelsFailure?.let { return Outcome.Failed(it) }
            return Outcome.Ok(NewConversationPhoneModels(agentModels, agentModels.firstOrNull()?.model))
        }

        override suspend fun savePhoneAgentModel(profile: ProfileId, agentId: String, model: ModelRef?): Outcome<Unit> {
            savedModels += Triple(profile, agentId, model)
            return Outcome.Ok(Unit)
        }

        override suspend fun draft(profile: ProfileId, directory: String?): Outcome<String> = Outcome.Ok("")

        override suspend fun saveDraft(profile: ProfileId, directory: String?, text: String): Outcome<Unit> = Outcome.Ok(Unit)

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
            starts += Started(profile, model, agent, separateCopy)
            return NewConversationAttempt(
                directory,
                ref = ConversationRef(profile, SessionId("s1")),
                dispatched = true,
            )
        }

        /** The thinking effort each start carried. */
        val efforts = mutableListOf<String?>()

        /** What [cachedPhoneAgentModels] answers: the list last read for an agent in this app run. */
        var cached: NewConversationPhoneModels? = null

        override fun cachedPhoneAgentModels(profile: ProfileId, agentId: String): NewConversationPhoneModels? = cached

        override suspend fun startWithEffort(
            profile: ProfileId,
            directory: String,
            text: String,
            model: ModelRef?,
            variant: String?,
            agent: String?,
            separateCopy: Boolean,
            previous: NewConversationAttempt?,
            onStarted: (ConversationRef) -> Unit,
        ): NewConversationAttempt {
            efforts += variant
            return start(profile, directory, text, model, agent, separateCopy, previous, onStarted)
        }

        override suspend fun imports(profile: ProfileId, directory: String): Outcome<ImportableConversations> =
            Outcome.Failed(Failure.Unavailable(FeatureId("test")))

        override suspend fun import(
            profile: ProfileId,
            directory: String,
            conversation: ImportableConversation,
        ): Outcome<ConversationRef> = Outcome.Failed(Failure.Unavailable(FeatureId("test")))
    }

    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun reset() = Dispatchers.resetMain()

    private fun vm(host: Host, nav: Nav = Nav()) =
        NewConversationViewModel(ChatsRoute.New(server), host, nav, Clock.System, ListenedReports())

    @Test
    fun `PHONE-AGENT the offer lists what the phone can run and the choice is remembered per server`() {
        val host = Host()
        val vm = vm(host)
        val phone = vm.state.value.setup?.phone
        assertEquals(listOf("claude"), phone?.choices?.map { it.id }, "ready agents are choices")
        assertEquals(listOf("codex"), phone?.needsSetup?.map { it.id }, "agents that need setup are listed apart")
        assertNull(vm.state.value.phoneAgent, "OpenCode until another is chosen")
        vm.choosePhoneAgent("claude")
        assertEquals("claude", vm.state.value.phoneAgent)
        assertEquals(listOf<Pair<ProfileId, String?>>(server to "claude"), host.chosen, "saved under the shown server, not the helper")
    }

    @Test
    fun `PHONE-AGENT a remembered agent is chosen again and its models are read`() {
        val host = Host(saved = "claude")
        val vm = vm(host)
        assertEquals("claude", vm.state.value.phoneAgent)
        assertEquals(1, host.modelReads)
        assertEquals(claudeModel, vm.state.value.phoneModel)
        assertEquals("Claude Code", vm.state.value.phoneAgentChoice?.name)
    }

    @Test
    fun `PHONE-AGENT an agent chosen on the Agents page is the one chosen here and is remembered`() {
        val host = Host()
        val vm = NewConversationViewModel(ChatsRoute.New(server, phoneAgent = "claude"), host, Nav(), Clock.System, ListenedReports())
        assertEquals("claude", vm.state.value.phoneAgent)
        assertEquals(listOf<Pair<ProfileId, String?>>(server to "claude"), host.chosen)
        assertEquals(1, host.modelReads)
    }

    @Test
    fun `PHONE-AGENT a requested agent that is not offered is ignored`() {
        val host = Host()
        val vm = NewConversationViewModel(ChatsRoute.New(server, phoneAgent = "codex"), host, Nav(), Clock.System, ListenedReports())
        assertNull(vm.state.value.phoneAgent)
        assertTrue(host.chosen.isEmpty())
    }

    @Test
    fun `PHONE-AGENT an agent that still needs setup cannot be chosen, its row opens setup`() {
        val host = Host()
        val nav = Nav()
        val vm = vm(host, nav)
        vm.choosePhoneAgent("codex")
        assertNull(vm.state.value.phoneAgent)
        assertTrue(host.chosen.isEmpty(), "nothing is saved for an agent that cannot start")
        vm.setUpPhoneAgent("codex")
        assertEquals(listOf<AppRoute>(AgentsRoute.Agent("codex", forNewChat = true)), nav.opened)
    }

    @Test
    fun `PHONE-AGENT a phone agent hides the separate copy and Build or Plan, OpenCode brings them back`() {
        val host = Host()
        val vm = vm(host)
        vm.choosePhoneAgent("claude")
        assertFalse(vm.state.value.canCopy)
        assertNull(vm.state.value.agent)
        vm.chooseAgent(null)
        assertNull(vm.state.value.phoneAgent, "the server's own agent is the choice again")
        assertEquals(listOf<Pair<ProfileId, String?>>(server to "claude", server to null), host.chosen)
    }

    private val antigravity = NewConversationPhoneAgent("antigravity", "Antigravity", "antigravity")
    private val antigravityModel = ModelRef("antigravity", "gemini-3-pro")

    @Test
    fun `START-LIVE the agent's model list being read never holds Start back, it starts with the last known model`() {
        val host = Host(saved = "claude")
        host.modelsGate = CompletableDeferred()
        host.cached = NewConversationPhoneModels(listOf(NewConversationModel(claudeModel, "Sonnet")), claudeModel)
        val vm = vm(host)
        vm.draftChanged("Find the bug")
        assertTrue(vm.state.value.phoneModelsBusy, "the list is still being read")
        vm.start()
        assertEquals(1, host.starts.size, "Start acted on the first tap")
        assertEquals(claudeModel, host.starts.single().model)
    }

    @Test
    fun `START-LIVE a Start pressed while the page is getting ready is kept and starts when it is ready`() {
        val host = Host()
        val gate = CompletableDeferred<Unit>()
        host.setupGate = gate
        val vm = vm(host)
        vm.draftChanged("Find the bug")
        vm.start()
        assertTrue(vm.state.value.startQueued, "the tap is kept")
        assertTrue(host.starts.isEmpty(), "nothing starts before the page knows its folder")
        gate.complete(Unit)
        assertEquals(1, host.starts.size, "it started the moment the page was ready")
        assertFalse(vm.state.value.startQueued)
    }

    private val remembered =
        NewConversationSetup(
            directory = "/root/projects/old",
            projects = listOf(NewConversationProject("/root/projects/old", "old", false)),
            models = listOf(NewConversationModel(serverModel, "Server model")),
            agents = emptyList(),
            model = serverModel,
        )

    @Test
    fun `SETUP-CACHE a second visit is usable on the first frame, the remembered setup shows and Start acts while the read goes on behind`() {
        val host = Host()
        host.remembered = remembered
        val gate = CompletableDeferred<Unit>()
        host.setupGate = gate
        val vm = vm(host)
        assertEquals(1, host.setupReads, "the fresh read is started, behind the page")
        assertNotNull(vm.state.value.setup, "the page shows the remembered setup at once")
        assertFalse(vm.state.value.busy, "nothing blocks the page")
        assertEquals("/root/projects/old", vm.state.value.directory)
        vm.draftChanged("Find the bug")
        vm.start()
        assertEquals(1, host.starts.size, "Start acted on the first tap, before the server answered")
    }

    @Test
    fun `SETUP-CACHE the fresh read replaces the lists in place and never clears what was typed or chosen`() {
        val host = Host()
        host.remembered = remembered
        val gate = CompletableDeferred<Unit>()
        host.setupGate = gate
        host.projectList = listOf(NewConversationProject("/root/projects/old", "old", false), NewConversationProject("/root/projects/new", "new", false))
        val vm = vm(host)
        vm.draftChanged("half a sentence")
        gate.complete(Unit)
        assertEquals(listOf("old", "new"), vm.state.value.setup?.projects?.map { it.name }, "the fresh list arrived")
        assertEquals("half a sentence", vm.state.value.text, "the words stay")
        assertEquals("/root/projects/old", vm.state.value.directory, "the folder stays")
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun `SETUP-CACHE the first visit still waits for the read, and a read that fails shows a failure`() {
        val host = Host()
        host.setupGate = CompletableDeferred()
        val vm = vm(host)
        assertNull(vm.state.value.setup)
        assertTrue(vm.state.value.busy)
    }

    @Test
    fun `START-LIVE a Start with nothing typed while the page is getting ready is not kept`() {
        val host = Host()
        host.setupGate = CompletableDeferred()
        val vm = vm(host)
        vm.start()
        assertFalse(vm.state.value.startQueued)
    }

    @Test
    fun `AGENT-CARD New conversation from an agent's card opens with that agent chosen, not the remembered one`() {
        val host = Host(saved = "claude", listedOnceChosen = antigravity)
        host.agentModels = listOf(NewConversationModel(antigravityModel, "Gemini 3 Pro"))
        val vm = NewConversationViewModel(ChatsRoute.New(server, phoneAgent = "antigravity"), host, Nav(), Clock.System, ListenedReports())
        assertEquals("antigravity", vm.state.value.phoneAgent)
        assertEquals("Antigravity", vm.state.value.phoneAgentChoice?.name, "the sheet lists the agent it opened with")
        assertEquals(listOf<Pair<ProfileId, String?>>(server to "antigravity"), host.chosen, "remembered like a tap")
        assertEquals(1, host.modelReads, "only the chosen agent's models are read")
        assertEquals(antigravityModel, vm.state.value.phoneModel)
    }

    @Test
    fun `AGENT-CARD the card's agent stays chosen while its models are still being read`() {
        val host = Host(saved = "claude", listedOnceChosen = antigravity)
        host.agentModels = listOf(NewConversationModel(antigravityModel, "Gemini 3 Pro"))
        val gate = CompletableDeferred<Unit>()
        host.modelsGate = gate
        val vm = NewConversationViewModel(ChatsRoute.New(server, phoneAgent = "antigravity"), host, Nav(), Clock.System, ListenedReports())
        assertEquals("antigravity", vm.state.value.phoneAgent)
        assertTrue(vm.state.value.phoneModelsBusy)
        assertTrue(vm.state.value.phoneModels.isEmpty())
        gate.complete(Unit)
        assertEquals("antigravity", vm.state.value.phoneAgent, "the models arriving do not change the agent")
        assertEquals(listOf("Gemini 3 Pro"), vm.state.value.phoneModels.map { it.name })
    }

    @Test
    fun `MODELS-STALE coming back from the Agents page reads the agent's models again`() {
        val host = Host(saved = "claude")
        // Read while the agent was not signed in yet: the helper listed nothing for it.
        host.agentModels = emptyList()
        val vm = vm(host)
        assertEquals(1, host.modelReads)
        assertTrue(vm.state.value.phoneModels.isEmpty())
        vm.agents()
        host.agentModels = listOf(NewConversationModel(claudeModel, "Sonnet"))
        vm.shown()
        assertEquals(2, host.modelReads, "the list is read again when the page is shown again")
        assertEquals(listOf("Sonnet"), vm.state.value.phoneModels.map { it.name })
        assertEquals(claudeModel, vm.state.value.phoneModel)
    }

    @Test
    fun `MODELS-STALE a page shown again without a visit to setup reads nothing`() {
        val host = Host(saved = "claude")
        val vm = vm(host)
        vm.shown()
        assertEquals(1, host.modelReads, "no polling: only a return from setup reads again")
    }

    @Test
    fun `MODELS-STALE the helper is asked to look again only when a ready agent has no real model`() {
        val default = NewConversationModel(ModelRef("claude", "default"), "Default model")
        assertTrue(phoneModelsNeedRecheck(agentReady = true, models = emptyList()))
        assertTrue(phoneModelsNeedRecheck(agentReady = true, models = listOf(default)))
        assertFalse(phoneModelsNeedRecheck(agentReady = true, models = listOf(NewConversationModel(claudeModel, "Sonnet"))))
        assertFalse(phoneModelsNeedRecheck(agentReady = false, models = emptyList()), "nothing will change for an agent that is not ready")
    }

    @Test
    fun `MODELS-RAW model rows never show the wire id`() {
        assertEquals("Opus 5.5", newConversationModelName("claude-opus-5-5", null, "claude-opus-5-5"))
        assertEquals("Fable 5.1", newConversationModelName("claude-fable-5-1", null, null))
        assertEquals("Haiku 4.5", newConversationModelName("claude-haiku-4-5", "", null))
        assertEquals("Opus 4.6 · 1M context", newConversationModelName("claude-opus-4-6[1m]", null, "claude-opus-4-6[1m]"))
        assertEquals("Opus", newConversationModelName("opus", null, "Opus"), "the agent's own name wins")
        assertEquals("Claude Opus 5.5", newConversationModelName("claude-opus-5-5", "Claude Opus 5.5", "x"), "the catalog's name wins")
    }

    private fun named(n: Int) = List(n) { NewConversationModel(ModelRef("p", "m$it"), "Model $it") }

    private fun uiWith(server: List<NewConversationModel>, phone: List<NewConversationModel>? = null, busy: Boolean = false) =
        io.github.eslamasabry.oc.feature.chats.presentation.NewConversationUi(
            setup = NewConversationSetup(
                directory = "/root/projects/app",
                projects = emptyList(),
                models = server,
                agents = emptyList(),
                model = null,
                phone = NewConversationPhone(helper, listOf(claude), emptyList(), selected = null),
            ),
            phoneAgent = phone?.let { "claude" },
            phoneModels = phone.orEmpty(),
            phoneModelsBusy = busy,
        )

    @Test
    fun `MODEL-ROW is a control only when there is a model to choose between`() {
        assertTrue(uiWith(named(12)).modelChoosable, "the phone's OpenCode with many models")
        assertTrue(uiWith(named(2)).modelChoosable)
        assertFalse(uiWith(named(1), phone = named(1)).modelChoosable, "a phone agent with one model")
        assertFalse(uiWith(named(5), phone = emptyList()).modelChoosable, "an agent that reports none")
        assertFalse(uiWith(emptyList()).modelChoosable, "a server with none")
        assertFalse(
            uiWith(listOf(NewConversationModel(ModelRef("p", "default"), "Default"))).modelChoosable,
            "the server's default alias is not a choice",
        )
        assertTrue(uiWith(named(5), phone = emptyList(), busy = true).modelChoosable, "still reading the agent's list")
    }

    @Test
    fun `MODEL-ROW the model sheet never opens with nothing to choose`() {
        val vm = vm(Host())
        vm.choosePhoneAgent("claude")
        assertFalse(vm.state.value.modelChoosable)
        vm.sheet(io.github.eslamasabry.oc.feature.chats.presentation.NewConversationSheet.Models)
        assertNull(vm.state.value.sheet)
        vm.choosePhoneAgent(null)
        vm.sheet(io.github.eslamasabry.oc.feature.chats.presentation.NewConversationSheet.Models)
        assertNull(vm.state.value.sheet, "the server's single model is not a choice either")
    }

    @Test
    fun `PHONE-AGENT the Model row shows the agent's models, not the server's`() {
        val host = Host()
        val vm = vm(host)
        assertEquals(listOf(serverModel), vm.state.value.shownModels.map { it.model })
        vm.choosePhoneAgent("claude")
        assertEquals(listOf(claudeModel), vm.state.value.shownModels.map { it.model })
        assertEquals(claudeModel, vm.state.value.shownModel)
        vm.chooseModel(claudeModel)
        assertEquals(listOf<Triple<ProfileId, String, ModelRef?>>(Triple(server, "claude", claudeModel)), host.savedModels)
        assertEquals(serverModel, vm.state.value.model, "the server's own model is left alone")
    }

    @Test
    fun `PHONE-AGENT Start begins the conversation on the helper with the agent's model`() {
        val host = Host()
        val vm = vm(host)
        vm.choosePhoneAgent("claude")
        vm.draftChanged("hello")
        vm.start()
        val started = host.starts.single()
        assertEquals(helper, started.profile)
        assertEquals(claudeModel, started.model)
        assertNull(started.agent)
        assertFalse(started.copy)
    }

    @Test
    fun `PHONE-AGENT without a phone agent Start runs on the shown server as before`() {
        val host = Host()
        val vm = vm(host)
        vm.draftChanged("hello")
        vm.start()
        val started = host.starts.single()
        assertEquals(server, started.profile)
        assertEquals(serverModel, started.model)
    }

    @Test
    fun `PHONE-AGENT a phone agent works only in the projects on this phone`() {
        val host = Host(directory = "/srv/elsewhere")
        val vm = vm(host)
        vm.choosePhoneAgent("claude")
        vm.draftChanged("hello")
        assertTrue(vm.state.value.phoneNeedsProjectsFolder)
        vm.start()
        assertTrue(host.starts.isEmpty(), "Start waits for a folder under /root/projects/")
        vm.chooseAgent(null)
        assertFalse(vm.state.value.phoneNeedsProjectsFolder, "OpenCode has no such rule")
    }

    @Test
    fun `I147-FIRST-RUN the sentence about projects makes a project when there is none and opens the chooser otherwise`() {
        val bare = Host(directory = "/root")
        val vm = vm(bare)
        vm.choosePhoneAgent("claude")
        vm.draftChanged("hello")
        assertTrue(vm.state.value.phoneNeedsProjectsFolder)
        assertTrue(vm.state.value.phoneHasNoProject)
        vm.chooseProjectForAgent()
        assertTrue(vm.state.value.askingProjectName, "no project exists: the sentence asks for a name right there")
        assertEquals("hello", vm.state.value.text, "the typed words stay")

        val some = Host(directory = "/root")
        some.projectList = listOf(NewConversationProject("/root/projects/app", "app", false))
        val second = vm(some)
        second.choosePhoneAgent("claude")
        assertFalse(second.state.value.phoneHasNoProject)
        second.chooseProjectForAgent()
        assertFalse(second.state.value.askingProjectName)
        assertEquals(NewConversationSheet.Projects, second.state.value.sheet)
    }

    @Test
    fun `I147-FIRST-RUN the project sheet offers Phone storage, opens Android's page, and reads the answer on return`() {
        val host = Host()
        host.storage = PhoneStorageAccess.Off
        val vm = vm(host)
        vm.sheet(NewConversationSheet.Projects)
        assertEquals(PhoneStorageAccess.Off, vm.state.value.phoneStorage)
        vm.requestPhoneStorage()
        assertEquals(1, host.storageRequests, "one tap opens Android's page")
        // The person turned it on and came back: the page's next start reads it again.
        host.storage = PhoneStorageAccess.On
        vm.shown()
        assertEquals(PhoneStorageAccess.On, vm.state.value.phoneStorage)
        vm.requestPhoneStorage()
        assertEquals(1, host.storageRequests, "with access on there is nothing to ask")
        vm.chooseDirectory("/sdcard")
        assertEquals("/sdcard", vm.state.value.directory)
        // A server that is not this phone's own offers no such row.
        val remote = vm(Host())
        remote.sheet(NewConversationSheet.Projects)
        assertEquals(null, remote.state.value.phoneStorage)
    }

    @Test
    fun `I147-PHONE-STORAGE Phone storage leads to a folder list and ends with a usable project folder for a phone agent`() {
        val host = Host()
        host.storage = PhoneStorageAccess.On
        val vm = vm(host)
        vm.choosePhoneAgent("claude")
        vm.sheet(NewConversationSheet.Projects)
        vm.browsePhoneStorage()
        assertEquals("/storage/emulated/0", vm.state.value.storagePath)
        assertEquals(listOf("Documents", "Download"), vm.state.value.storageFolders.map { it.name })
        vm.useStorageFolder()
        assertEquals("/storage/emulated/0", vm.state.value.storagePath, "the storage root itself is never the project")
        vm.enterStorageFolder("/storage/emulated/0/Documents")
        vm.askNewStorageFolder()
        assertTrue(vm.state.value.askingProjectName)
        vm.createProject("site")
        assertEquals(listOf("/storage/emulated/0/Documents" to "site"), host.madeFolders)
        assertEquals("/storage/emulated/0/Documents/site", vm.state.value.directory)
        assertNull(vm.state.value.storagePath)
        assertFalse(vm.state.value.phoneNeedsProjectsFolder, "a folder made in phone storage is a project for the agent")
        // An existing folder can be chosen as it is.
        vm.sheet(NewConversationSheet.Projects)
        vm.browsePhoneStorage()
        vm.enterStorageFolder("/storage/emulated/0/Documents")
        vm.useStorageFolder()
        assertEquals("/storage/emulated/0/Documents", vm.state.value.directory)
    }

    // ---- Owner 11-12 on the phone (Paseo helper): thinking effort, a list being read, the last known list

    private val codexSol = ModelRef("codex", "gpt-6.1-sol")

    @Test
    fun `EFFORT a Codex model's thinking efforts are offered and the chosen one goes out with the first message`() {
        val host = Host()
        // As the helper lists Codex (thinkingOptions kept as variants by the Paseo gateway).
        host.agentModels = listOf(NewConversationModel(codexSol, "GPT-6.1-Sol", variants = listOf("low", "medium", "high", "xhigh")))
        val vm = vm(host)
        vm.choosePhoneAgent("claude")
        assertEquals(listOf("low", "medium", "high", "xhigh"), vm.state.value.shownVariants)
        assertNull(vm.state.value.variant, "the model's own default until a level is chosen")
        vm.chooseVariant("xhigh")
        assertEquals("xhigh", vm.state.value.variant)
        vm.chooseVariant("turbo")
        assertEquals("xhigh", vm.state.value.variant, "a level the model does not offer is ignored")
        vm.draftChanged("hello")
        vm.start()
        assertEquals(listOf<String?>("xhigh"), host.efforts)
        assertEquals(codexSol, host.starts.single().model)
    }

    @Test
    fun `EFFORT another model starts again from its own default effort`() {
        val host = Host()
        val other = ModelRef("codex", "gpt-6-luna")
        host.agentModels =
            listOf(
                NewConversationModel(codexSol, "GPT-6.1-Sol", variants = listOf("low", "high")),
                NewConversationModel(other, "GPT-6-Luna", variants = listOf("low", "high")),
            )
        val vm = vm(host)
        vm.choosePhoneAgent("claude")
        vm.chooseVariant("high")
        vm.chooseModel(other)
        assertNull(vm.state.value.variant)
        vm.draftChanged("hello")
        vm.start()
        assertEquals(listOf<String?>(null), host.efforts)
    }

    @Test
    fun `MODELS-LOADING while the agent's list is being read the sheet says so, never "no models"`() {
        val host = Host()
        host.modelsGate = CompletableDeferred()
        val vm = vm(host)
        vm.choosePhoneAgent("claude")
        assertTrue(vm.state.value.modelsLoading)
        assertTrue(vm.state.value.shownModels.isEmpty())
        host.modelsGate!!.complete(Unit)
        assertFalse(vm.state.value.modelsLoading)
        assertEquals(listOf(claudeModel), vm.state.value.shownModels.map { it.model })
    }

    /** The sheet's `loading` is `modelsLoading`; its "no models" line shows when the list is empty and it is false. */
    @Test
    fun `MODELS-LOADING the flag ends after a failed read and "no models" waits for a read that ended with none`() {
        val host = Host()
        host.modelsGate = CompletableDeferred()
        host.modelsFailure = io.github.eslamasabry.oc.core.common.Failure.Network(
            io.github.eslamasabry.oc.core.common.NetworkWhy.Offline
        )
        val vm = vm(host)
        vm.choosePhoneAgent("claude")
        assertTrue(vm.state.value.modelsLoading, "a read is on its way: the loading row, never \"no models\"")
        host.modelsGate!!.complete(Unit)
        assertFalse(vm.state.value.modelsLoading, "a failed read ended")
        // A read that ends with no model: the flag is off, so the empty list is told as "no models".
        host.modelsFailure = null
        host.agentModels = emptyList()
        host.modelsGate = CompletableDeferred()
        vm.choosePhoneAgent(null) // the server's own models, then the agent again: a fresh read
        vm.choosePhoneAgent("claude")
        assertTrue(vm.state.value.modelsLoading)
        host.modelsGate!!.complete(Unit)
        assertFalse(vm.state.value.modelsLoading)
        assertTrue(vm.state.value.shownModels.isEmpty())
    }

    @Test
    fun `MODELS-LOADING an older read never ends the flag while a newer one runs`() {
        val host = Host()
        val first = CompletableDeferred<Unit>()
        host.modelsGate = first
        val vm = vm(host)
        vm.choosePhoneAgent("claude")
        val second = CompletableDeferred<Unit>()
        host.modelsGate = second
        vm.choosePhoneAgent(null)
        vm.choosePhoneAgent("claude")
        first.complete(Unit)
        assertTrue(vm.state.value.modelsLoading, "the newer read is still on its way")
        second.complete(Unit)
        assertFalse(vm.state.value.modelsLoading)
    }

    @Test
    fun `MODELS-CACHED the agent's last known list shows at once and the fresh read replaces it`() {
        val host = Host()
        val stale = ModelRef("claude", "old-model")
        host.cached = NewConversationPhoneModels(listOf(NewConversationModel(stale, "Old model")), stale)
        host.modelsGate = CompletableDeferred()
        val vm = vm(host)
        vm.choosePhoneAgent("claude")
        assertEquals(listOf(stale), vm.state.value.shownModels.map { it.model }, "shown before the read ends")
        assertTrue(vm.state.value.modelsLoading, "the list shown is the last known one while the fresh read runs")
        host.modelsGate!!.complete(Unit)
        assertEquals(listOf(claudeModel), vm.state.value.shownModels.map { it.model }, "the fresh read replaces the stale list")
        assertEquals(claudeModel, vm.state.value.phoneModel)
        assertFalse(vm.state.value.modelsLoading)
    }

    // ---- ASTRA-02: one model with thinking levels, and a level kept when its own model is tapped again

    private val astra = ModelRef("codex", "gpt-6.3-astra")
    private val astraLevels = listOf("low", "medium", "high", "xhigh", "max", "ultra", "persistent")

    private fun astraModel(levels: List<String> = astraLevels) =
        NewConversationModel(astra, "GPT-6.3-Astra", variants = levels)

    /** A page on [host], on the phone helper's agent when [phone], else on the server's own setup. */
    private fun ready(host: Host, phone: Boolean): NewConversationViewModel {
        val vm = vm(host)
        if (phone) vm.choosePhoneAgent("claude")
        return vm
    }

    /** A host whose phone helper and server both list [models], the server naming the first as chosen. */
    private fun hostWith(models: List<NewConversationModel>): Host =
        Host().apply {
            agentModels = models
            serverModels = models
            serverChosen = models.firstOrNull()?.model
        }

    @Test
    fun `B-NAV-034 one model with thinking levels opens Models, a model with no real choice stays inert`() {
        for (phone in listOf(true, false)) {
            val where = if (phone) "the phone helper" else "the server"
            val vm = ready(hostWith(listOf(astraModel())), phone)
            assertTrue(vm.state.value.modelChoosable, "$where offers one model with levels to choose: the row opens")
            vm.sheet(NewConversationSheet.Models)
            assertEquals(NewConversationSheet.Models, vm.state.value.sheet, "$where: the existing row opens Models")
            assertEquals(astraLevels, vm.state.value.shownVariants, "$where: its levels stand in the sheet")
        }
        val unnamed = uiWith(listOf(astraModel()))
        assertTrue(unnamed.modelChoosable, "the server's one model with levels, its default unknown")
        assertNull(unnamed.shownModel, "an unknown server default is never turned into a choice")
        assertTrue(unnamed.shownVariants.isEmpty(), "no level is offered for a model nobody named")
        val placeholder = NewConversationModel(ModelRef("p", "default"), "Default", variants = astraLevels)
        assertTrue(uiWith(listOf(placeholder, astraModel())).modelChoosable, "a placeholder beside the one real model")
        assertFalse(uiWith(named(1)).modelChoosable, "one model with no levels")
        val bare = listOf(astraModel(emptyList()))
        assertFalse(uiWith(named(1), phone = bare).modelChoosable, "a helper model with no levels")
        assertFalse(uiWith(emptyList(), phone = emptyList()).modelChoosable, "no models")
        assertFalse(uiWith(listOf(placeholder)).modelChoosable, "a placeholder only, whatever levels it lists")
        val flash = ModelRef("g", "gemini-3.8-flash-high")
        val fixed = NewConversationModel(flash, "Gemini 3.8 Flash (High)", variants = listOf("low", "high"))
        assertFalse(uiWith(listOf(fixed)).modelChoosable, "a name that carries its effort: nothing more to choose")
        assertFalse(uiWith(named(1), phone = listOf(fixed)).modelChoosable, "the same on the phone helper")
        assertTrue(uiWith(named(2)).modelChoosable, "several models as before")
        assertTrue(uiWith(named(5), phone = emptyList(), busy = true).modelChoosable, "a list being read as before")
    }

    @Test
    fun `B-AGENT-172 a level kept on reselecting its model goes out once, a true change or a lost level does not`() {
        val elsewhere = ModelRef("openai", "gpt-6.3-astra")
        val models =
            listOf(
                astraModel(),
                NewConversationModel(codexSol, "GPT-6.1-Sol", variants = listOf("low", "persistent")),
                NewConversationModel(elsewhere, "GPT-6.3-Astra", providerName = "OpenAI", variants = astraLevels),
            )
        for (phone in listOf(true, false)) {
            val where = if (phone) "the phone helper" else "the server"
            val host = hostWith(models)
            val vm = ready(host, phone)
            vm.sheet(NewConversationSheet.Models)
            vm.chooseVariant("persistent")
            vm.chooseVariant("turbo")
            assertEquals("persistent", vm.state.value.variant, "$where: a level the model does not offer is ignored")
            vm.chooseModel(astra)
            assertNull(vm.state.value.sheet, "$where: tapping the model closes the sheet")
            assertEquals("persistent", vm.state.value.variant, "$where: the same model keeps its level")
            vm.draftChanged("hello")
            vm.start()
            assertEquals(listOf<String?>("persistent"), host.efforts, "$where: the first message carries it once")
            assertEquals(astra, host.starts.single().model, "$where")
        }
        fun firstEffort(phone: Boolean, change: (NewConversationViewModel, Host) -> Unit): List<String?> {
            val host = hostWith(models)
            val vm = ready(host, phone)
            vm.chooseVariant("persistent")
            change(vm, host)
            vm.draftChanged("hello")
            vm.start()
            return host.efforts
        }
        val none = listOf<String?>(null)
        for (phone in listOf(true, false)) {
            val where = if (phone) "the phone helper" else "the server"
            assertEquals(none, firstEffort(phone) { vm, _ -> vm.chooseModel(codexSol) }, "$where: Sol gets no leak")
            assertEquals(none, firstEffort(phone) { vm, _ -> vm.chooseModel(elsewhere) }, "$where: another provider")
            assertEquals(none, firstEffort(phone) { vm, _ -> vm.chooseVariant(null) }, "$where: cleared to default")
            assertEquals(none, firstEffort(phone) { vm, _ -> vm.chooseModel(null) }, "$where: the server default")
        }
        assertEquals(
            none,
            firstEffort(true) { vm, _ ->
                vm.choosePhoneAgent(null)
                vm.choosePhoneAgent("claude")
            },
            "another phone agent and back starts from the default",
        )
        assertEquals(
            none,
            firstEffort(true) { vm, host ->
                host.agentModels = listOf(astraModel(astraLevels - "persistent"))
                vm.agents()
                vm.shown()
            },
            "the helper stopped offering the level",
        )
        assertEquals(
            none,
            firstEffort(true) { vm, host ->
                host.agentModels = models.drop(1)
                vm.agents()
                vm.shown()
            },
            "a reread that names Sol as the helper's model does not hand it Astra's level",
        )
    }

    @Test
    fun `B-AGENT-172 a helper offering only Astra keeps persistent through the sheet and sends it once`() {
        for (phone in listOf(true, false)) {
            val where = if (phone) "the phone helper" else "the server"
            val host = hostWith(listOf(astraModel()))
            val vm = ready(host, phone)
            vm.sheet(NewConversationSheet.Models)
            assertEquals(NewConversationSheet.Models, vm.state.value.sheet, "$where: Models opens for its one model")
            vm.chooseVariant("persistent")
            vm.chooseModel(astra)
            assertNull(vm.state.value.sheet, "$where")
            assertEquals("persistent", vm.state.value.variant, "$where: tapping the same model keeps the level")
            vm.draftChanged("hello")
            vm.start()
            assertEquals(listOf<String?>("persistent"), host.efforts, "$where: sent once, with the first message")
            assertEquals(astra, host.starts.single().model, "$where")
        }
    }

    @Test
    fun `B-AGENT-172 a level never outlives its agent or its offer when the lists are read again`() {
        val dropped = astraLevels - "persistent"
        // The phone agent is gone on return from Agents: the server's model never inherits its level.
        val gone = hostWith(listOf(astraModel()))
        val vm = ready(gone, phone = true)
        vm.chooseVariant("persistent")
        gone.claudeOffered = false
        vm.agents()
        vm.shown()
        assertNull(vm.state.value.phoneAgent, "the removed agent falls back to the server's own")
        assertNull(vm.state.value.variant, "the server's model, which also offers persistent, does not inherit it")
        vm.draftChanged("hello")
        vm.start()
        assertEquals(listOf<String?>(null), gone.efforts)
        assertEquals(server, gone.starts.single().profile)
        // The server's own setup read again without the level: it is cleared at once.
        val onServer = hostWith(listOf(astraModel()))
        val serverVm = ready(onServer, phone = false)
        serverVm.chooseVariant("persistent")
        onServer.serverModels = listOf(astraModel(dropped))
        serverVm.agents()
        serverVm.shown()
        assertNull(serverVm.state.value.variant, "the server stopped offering persistent")
        // The helper's same model read again without the level, then with it again: it stays cleared.
        val helper = hostWith(listOf(astraModel()))
        val phone = ready(helper, phone = true)
        phone.chooseVariant("persistent")
        helper.agentModels = listOf(astraModel(dropped))
        phone.agents()
        phone.shown()
        assertNull(phone.state.value.variant, "the helper stopped offering persistent for the same model")
        helper.agentModels = listOf(astraModel())
        phone.agents()
        phone.shown()
        assertNull(phone.state.value.variant, "a level offered again is not chosen again by itself")
        phone.draftChanged("hello")
        phone.start()
        assertEquals(listOf<String?>(null), helper.efforts)
        // The remembered setup shown first, then the fresh read without the level: cleared in place.
        val cached = hostWith(listOf(astraModel()))
        cached.remembered = remembered.copy(models = listOf(astraModel()), model = astra)
        val gate = CompletableDeferred<Unit>()
        cached.setupGate = gate
        val behind = vm(cached)
        behind.chooseVariant("persistent")
        assertEquals("persistent", behind.state.value.variant, "chosen on the remembered setup")
        cached.serverModels = listOf(astraModel(dropped))
        gate.complete(Unit)
        assertNull(behind.state.value.variant, "the fresh read no longer offers persistent")
    }
}
