package io.github.eslamasabry.oc.feature.chats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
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
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationActions
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationAttempt
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationHost
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationModel
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationServer
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationSetup
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationSheet
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationUi
import io.github.eslamasabry.oc.feature.chats.presentation.NewConversationViewModel
import io.github.eslamasabry.oc.feature.chats.ui.NewConversationScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.routes.AppNavigator
import io.github.eslamasabry.oc.ui.routes.AppRoute
import io.github.eslamasabry.oc.ui.routes.ChatsRoute
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.chatReceiptCheckAgain
import io.github.eslamasabry.oc.ui.words.res.nativePendingDiscard
import io.github.eslamasabry.oc.ui.words.res.p12NewOpenCreated
import org.jetbrains.compose.resources.stringResource
import java.io.File
import java.util.Collections
import javax.imageio.ImageIO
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
 * letter draft must not hold typing, its saving, or a model or agent change back. And a long first message whose
 * delivery was not confirmed must leave the ways out (Refresh or Open, and Discard) whole on the page, not squashed
 * under the box.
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
            listOf("build", "plan", "claude"),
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
                millis("the claude agent is chosen and remembered", {
                    vm.state.value.agent == "claude" && host.choices.lastOrNull()?.second == "claude"
                }) { runOnUiThread { vm.chooseAgent("claude") } }
            val measured = "key $key ms, saved $saved ms, model $model ms, agent $agent ms"
            println("B-170-2 measured with a $LONG letter draft: $measured")
            assertTrue(key <= KEY_BOUND_MS, "a key lands within $KEY_BOUND_MS ms ($measured)")
            assertTrue(saved <= SAVED_BOUND_MS, "the last key is saved within $SAVED_BOUND_MS ms ($measured)")
            assertTrue(model <= SWITCH_BOUND_MS, "a model change lands within $SWITCH_BOUND_MS ms ($measured)")
            assertTrue(agent <= SWITCH_BOUND_MS, "an agent change lands within $SWITCH_BOUND_MS ms ($measured)")
            assertEquals(LONG + 1 + 3 * BURST, fieldText()?.length, "every key is in the box")
        }

    /** The page's ways out of an unconfirmed send, for a phone that does not answer whether the first words arrived. */
    private object Unconfirmed : NewConversationActions {
        var discarded = 0

        override fun discardUnconfirmed() {
            discarded++
        }

        override fun back() = Unit

        override fun addServer() = Unit

        override fun chooseServer(profile: ProfileId) = Unit

        override fun draftChanged(text: String) = Unit

        override fun chooseDirectory(directory: String) = Unit

        override fun chooseModel(model: ModelRef?) = Unit

        override fun chooseAgent(agent: String?) = Unit

        override fun separateCopy(on: Boolean) = Unit

        override fun sheet(sheet: NewConversationSheet?) = Unit

        override fun start() = Unit

        override fun import(conversation: ImportableConversation) = Unit

        override fun retryLoad() = Unit
    }

    /** The node's bounds as a person sees them (cut by the scroller around it), in dp (the test's density is 1). */
    private fun ComposeUiTest.seen(text: String) =
        onAllNodesWithText(text).fetchSemanticsNodes().singleOrNull()?.boundsInRoot
            ?: error("one \"$text\" on the page")

    /** The page in [mode], as the app draws it at rest (no motion), in English. */
    @Composable
    private fun Scene(mode: AppearanceMode, content: @Composable () -> Unit) {
        ChatEnvironment {
            KitTheme(
                appearance = KitAppearance(mode = mode, motion = MotionLevel.Off),
                platform = TestKitPlatform(),
                localeTag = "en",
                stillFrame = true,
                content = content,
            )
        }
    }

    /** A picture of the settled page for the issue's pages: `build/issue-170-notice-cap/<name>.png`. */
    private fun ComposeUiTest.shoot(name: String) {
        val out = File("build/issue-170-notice-cap").also { it.mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    private fun longUnconfirmed(open: Boolean, mode: AppearanceMode, shot: String) =
        kitUiTest(PHONE_W, PHONE_H) {
            Unconfirmed.discarded = 0
            val words = (1..PROMPT_LINES).joinToString("\n") { "Line $it of the long first message." }
            val ui =
                NewConversationUi(
                    servers = listOf(NewConversationServer(phone, "This phone", connected = true)),
                    profile = phone,
                    setup = ready,
                    directory = dir,
                    text = words,
                    attempted = true,
                    deliveryUnconfirmed = true,
                    reviewConversation = ConversationRef(phone, SessionId("s170")).takeIf { open },
                )
            var discard = ""
            var way = ""
            setContent {
                Scene(mode) {
                    discard = stringResource(Res.string.nativePendingDiscard)
                    way = stringResource(if (open) Res.string.p12NewOpenCreated else Res.string.chatReceiptCheckAgain)
                    NewConversationScreen(ui, Unconfirmed)
                }
            }
            waitForIdle()
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            // The picture first: it shows what the page drew, whatever the checks below find.
            shoot(shot)
            assertTrue(
                onAllNodesWithText("Line $PROMPT_LINES of", substring = true).fetchSemanticsNodes().isNotEmpty(),
                "the long first message is in the box",
            )
            val start = onNodeWithTag("kit-button-hero").fetchSemanticsNode().boundsInRoot
            for (label in listOf(way, discard)) {
                val b = seen(label)
                assertTrue(b.height >= MIN_TAP_DP, "\"$label\" is squashed to ${b.height} dp under the long box")
                assertTrue(b.top >= 0f && b.bottom <= start.top, "\"$label\" sits on the page above Start: $b")
            }
            onNodeWithText(discard).performClick()
            waitForIdle()
            assertEquals(1, Unconfirmed.discarded, "Discard answers its tap")
        }

    @Test
    fun `B-170-3 a long unconfirmed first message leaves Refresh and Discard whole and Discard answers at 360 x 640`() =
        longUnconfirmed(open = false, AppearanceMode.Dark, "i170-before-dark")

    @Test
    fun `B-170-4 a long unconfirmed first message leaves Open and Discard whole and Discard answers at 360 x 640`() =
        longUnconfirmed(open = true, AppearanceMode.Light, "i170-before-light")

    private companion object {
        const val PHONE_W = 360
        const val PHONE_H = 640
        const val PROMPT_LINES = 60
        const val SETTLE_MS = 1_500L
        /** Less than this is no button a finger can take (the kit's smallest tap target is 48 dp). */
        const val MIN_TAP_DP = 24f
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
