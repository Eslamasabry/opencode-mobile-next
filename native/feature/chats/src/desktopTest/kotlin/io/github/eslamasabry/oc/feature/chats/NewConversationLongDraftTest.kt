package io.github.eslamasabry.oc.feature.chats

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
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
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationServer
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationSetup
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationViewModel
import io.github.eslamasabry.oc.feature.chats.ui.NewConversationScreen
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.routes.AppNavigator
import io.github.eslamasabry.oc.ui.routes.AppRoute
import io.github.eslamasabry.oc.ui.routes.ChatsRoute
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext

/**
 * GitHub #170 (Android phone, server over adb reverse): a very long prompt typed on New conversation and started came
 * back in the box of the next New conversation, and that screen stopped answering (no typing, no model or agent
 * change) until the person left it. A started conversation must leave the next New conversation empty, and a 100 000
 * letter draft must not hold typing, its saving, or a model or agent change back.
 */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class NewConversationLongDraftTest {
    private val phone = ProfileId("phone")
    private val dir = "/root/projects/long"
    private val long = buildString { while (length < LONG) append("Plan the next step. ") }.take(LONG)
    private val first = ModelRef("prov", "first")
    private val other = ModelRef("prov", "other")
    private val ready =
        NewConversationSetup(
            dir,
            emptyList(),
            listOf(NewConversationModel(first, "First"), NewConversationModel(other, "Other")),
            listOf("build", "plan", "reviewer"),
            model = first,
            agent = "build",
            modes = listOf("build", "plan"),
        )

    private class Nav : AppNavigator {
        override val top: StateFlow<AppRoute?> = MutableStateFlow(null)

        override fun open(route: AppRoute) = Unit

        override fun openChat(ref: ConversationRef, focusComposer: Boolean) = Unit

        override fun land() = Unit

        override fun replaceRoot(root: AppRoute) = Unit

        override fun back() = Unit
    }

    /**
     * A store that writes a draft whole, as the phone's preferences do: each save of the long draft takes [saveMs], one
     * at a time on the store's one lane, which the remembered model and agent share. A start is delivered at once, and
     * like a host whose best-effort clean-up did not run, it leaves the stored words where they are.
     */
    private inner class Host(private val saveMs: Long = 0) : NewConversationHost {
        val drafts: MutableMap<String?, String> = Collections.synchronizedMap(mutableMapOf())
        val choices: MutableList<Pair<ModelRef?, String?>> = Collections.synchronizedList(mutableListOf())
        val reading = CompletableDeferred<Outcome<NewConversationSetup>>()
        private val lane = Mutex()
        override val servers: StateFlow<List<NewConversationServer>> =
            MutableStateFlow(listOf(NewConversationServer(phone, "This computer", connected = true)))

        override suspend fun setup(profile: ProfileId): Outcome<NewConversationSetup> = reading.await()

        override suspend fun folderExists(profile: ProfileId, directory: String): Boolean? = true

        override suspend fun draft(profile: ProfileId, directory: String?): Outcome<String> =
            Outcome.Ok(drafts[directory].orEmpty())

        override suspend fun saveDraft(profile: ProfileId, directory: String?, text: String): Outcome<Unit> =
            lane.withLock {
                if (saveMs > 0) withContext(Dispatchers.Default) { delay(saveMs) }
                if (text.isEmpty()) drafts.remove(directory) else drafts[directory] = text
                Outcome.Ok(Unit)
            }

        override suspend fun saveChoices(
            profile: ProfileId,
            directory: String?,
            model: ModelRef?,
            agent: String?,
        ): Outcome<Unit> =
            lane.withLock {
                choices += model to agent
                Outcome.Ok(Unit)
            }

        override suspend fun start(
            profile: ProfileId,
            directory: String,
            text: String,
            model: ModelRef?,
            agent: String?,
            separateCopy: Boolean,
            previous: NewConversationAttempt?,
            onStarted: (ConversationRef) -> Unit,
        ): NewConversationAttempt =
            NewConversationAttempt(directory, ref = ConversationRef(phone, SessionId("s170")), dispatched = true)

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

    private fun open(host: Host) =
        NewConversationViewModel(ChatsRoute.New(phone), host, Nav(), Clock.System, ListenedReports())

    @Test
    fun `B-170-1 a conversation started from New conversation leaves the next New conversation empty`() {
        val host = Host().apply { reading.complete(Outcome.Ok(ready)) }
        val sent = open(host)
        sent.draftChanged(long)
        sent.start()
        assertEquals("", sent.state.value.text, "the started page lets go of its words")
        val next = open(host)
        assertEquals(dir, next.state.value.directory, "the next New conversation is on the same project")
        assertEquals(0, next.state.value.text.length, "the words already sent never come back in the next box")
        assertNull(host.drafts[dir], "and the project keeps no draft of them")
    }

    /** Waits in real time (the store answers on real threads), letting the page settle between looks. */
    private fun ComposeUiTest.awaitReal(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + WAIT_LIMIT_MS
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "timed out waiting until $what" }
            Thread.sleep(POLL_MS)
            waitForIdle()
        }
    }

    private fun ComposeUiTest.fieldText(): String? =
        onAllNodes(hasSetTextAction()).fetchSemanticsNodes().singleOrNull()
            ?.config?.getOrNull(SemanticsProperties.EditableText)?.text

    /** One key, as the keyboard sends it: the page takes it in its own frame. */
    private fun ComposeUiTest.type(letter: String) {
        val node = onNode(hasSetTextAction()).fetchSemanticsNode()
        val insert = node.config[SemanticsActions.InsertTextAtCursor].action!!
        runOnUiThread { insert(AnnotatedString(letter)) }
        waitForIdle()
    }

    private fun ComposeUiTest.millis(what: String, done: () -> Boolean, act: () -> Unit): Long {
        val start = System.nanoTime()
        act()
        awaitReal(what, done)
        return (System.nanoTime() - start) / 1_000_000
    }

    @Test
    fun `B-170-2 with a 100 000 letter draft a key, its saving, a model and an agent each land in bound`() =
        kitUiTest {
            val host =
                Host(saveMs = SAVE_MS).apply {
                    drafts[dir] = long
                    reading.complete(Outcome.Ok(ready))
                }
            val vm = open(host)
            setContent {
                val state by vm.state.collectAsState()
                Themed { NewConversationScreen(state, vm) }
            }
            awaitReal("the long draft fills the box") { fieldText()?.length == LONG }
            onNode(hasSetTextAction()).performTouchInput { click() }
            waitForIdle()
            val key =
                millis("the key is in the box and the page", { vm.state.value.text.length == LONG + 1 }) { type("a") }
            repeat(BURST) { type("b") }
            val saved =
                millis("the box's words are the project's draft", {
                    vm.state.value.text.length == LONG + 1 + BURST && host.drafts[dir] == vm.state.value.text
                }) { Unit }
            repeat(BURST) { type("c") }
            val model =
                millis("the other model is chosen and remembered", {
                    vm.state.value.model == other && host.choices.lastOrNull()?.first == other
                }) { runOnUiThread { vm.chooseModel(other) } }
            repeat(BURST) { type("d") }
            val agent =
                millis("the reviewer agent is chosen and remembered", {
                    vm.state.value.agent == "reviewer" && host.choices.lastOrNull()?.second == "reviewer"
                }) { runOnUiThread { vm.chooseAgent("reviewer") } }
            val measured = "key $key ms, saved $saved ms, model $model ms, agent $agent ms"
            println("B-170-2 measured with a $LONG letter draft: $measured")
            assertTrue(key <= KEY_BOUND_MS, "a key lands within $KEY_BOUND_MS ms ($measured)")
            assertTrue(saved <= SAVED_BOUND_MS, "the last key is saved within $SAVED_BOUND_MS ms ($measured)")
            assertTrue(model <= SWITCH_BOUND_MS, "a model change lands within $SWITCH_BOUND_MS ms ($measured)")
            assertTrue(agent <= SWITCH_BOUND_MS, "an agent change lands within $SWITCH_BOUND_MS ms ($measured)")
            assertEquals(LONG + 1 + 3 * BURST, fieldText()?.length, "every key is in the box")
        }

    private companion object {
        const val LONG = 100_000
        const val BURST = 8
        /** One whole write of the long draft on a slow phone. */
        const val SAVE_MS = 400L
        const val KEY_BOUND_MS = 1_500L
        /** The save running when the last key came, then one save of the newest words, and the look after them. */
        const val SAVED_BOUND_MS = 3 * SAVE_MS
        const val SWITCH_BOUND_MS = 1_500L
        const val WAIT_LIMIT_MS = 30_000L
        const val POLL_MS = 20L
    }
}
