package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.model.PromptAttachment
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.delivery.TypedKind
import io.github.eslamasabry.oc.engine.transcript.state.RunFacts
import io.github.eslamasabry.oc.feature.chat.composer.BasicComposer
import io.github.eslamasabry.oc.feature.chat.composer.ComposerChrome
import io.github.eslamasabry.oc.feature.chat.composer.ComposerHost
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerViewModel
import io.github.eslamasabry.oc.feature.chat.composer.presentation.ComposerSendOutcome
import io.github.eslamasabry.oc.feature.chat.presentation.ChatConfirm
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.ui.ChatScreen
import io.github.eslamasabry.oc.feature.chat.world.ChatLink
import io.github.eslamasabry.oc.feature.chat.world.ChatLoad
import io.github.eslamasabry.oc.feature.chat.world.ChatWorld
import io.github.eslamasabry.oc.feature.chat.world.ChatWorlds
import io.github.eslamasabry.oc.feature.chat.world.ComposerCommand
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.feature.chat.world.DraftFacts
import io.github.eslamasabry.oc.feature.chat.world.ReadOnlyChat
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.gate.flicker.Allow
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import java.io.File
import javax.imageio.ImageIO
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/**
 * B-CHAT-179 / SHORTEN-01: pressing Send on plain `/compact` through [ChatScreen], [BasicComposer]
 * and [BasicComposerViewModel] opens the existing "Shorten conversation" confirmation instead of
 * sending a generic slash command. Captures 360 dp renders (text 1.0 and 1.3) to `build/renders/`.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class TypedCompactSendTest {
    private val slashStripJump =
        setOf(
            Allow.jump(
                "#kit-screen-bottom",
                "typing /compact opens or closes the slash-suggestions strip in one frame under MotionLevel.Off",
            ),
            Allow.jump(
                "#chat-turn-footer",
                "KitScreen updates transcript bottom padding one frame after kit-screen-bottom resizes",
            ),
        )

    private val attachmentRowJump =
        setOf(
            Allow.jump(
                "#chat-attachments",
                "adding or clearing a draft attachment row resizes the composer stack in one frame",
            ),
        )

    /** SHORTEN-04: shared with [ChatBusyTransitionTest] (the same world, presenter and composer). */
    internal class HarnessWorld(compactSupported: Boolean = true) : FakeChatWorld() {
        override val readOnly = MutableStateFlow<ReadOnlyChat?>(null)
        override val models = MutableStateFlow(ComposerModels(usesDefault = true))
        override val commands =
            MutableStateFlow(listOf(ComposerCommand("init", "Create AGENTS.md")))
        val sent = mutableListOf<String>()
        val slashDispatches = mutableListOf<TypedKind.Command>()
        val promptDispatches = mutableListOf<Pair<String, List<PromptAttachment>>>()
        var compacts = 0
        /** SHORTEN-03: while set, a shortening stays on its way until the test completes it. */
        var compactGate: CompletableDeferred<Unit>? = null

        init {
            transcript.value = stateOf(*turn(1, ask = ASK, answer = ANSWER).toTypedArray())
            capabilities.value =
                ServerCapabilities(
                    sessionCompact = compactSupported,
                    slashCommands = true,
                    promptSteering = true,
                )
            link.value = ChatLink.Live
            load.value = ChatLoad.Live
            draft.value = DraftFacts(text = "", ready = true)
        }

        override suspend fun send(text: String): Outcome<Unit> {
            sent += text
            val files = draft.value.attachments
            val kind = if (files.isNotEmpty()) TypedKind.Prompt else TypedKind.of(text.trim())
            if (kind is TypedKind.Command) slashDispatches += kind else promptDispatches += text to files
            return super.send(text)
        }

        override suspend fun compact(): Outcome<Unit> {
            compacts++
            compactGate?.await()
            return Outcome.Ok(Unit)
        }
    }

    internal class Harness(compactSupported: Boolean = true) {
        val world = HarnessWorld(compactSupported)
        val presenter = ChatPresenter(world, RecordingNavigator(), Immediate)
        private val worlds =
            object : ChatWorlds {
                override fun open(ref: ConversationRef): ChatWorld = world

                override fun release(world: ChatWorld) = Unit
            }
        val vm = BasicComposerViewModel(ComposerTarget(Ref.profileId.raw, Ref.sessionId.raw), worlds)
        val composer =
            object : ComposerHost {
                @Composable
                override fun Composer(
                    target: ComposerTarget,
                    chrome: ComposerChrome,
                    modifier: Modifier,
                ) {
                    val state by vm.state.collectAsState()
                    BasicComposer(state, vm, chrome, modifier)
                }
            }
    }

    @BeforeTest fun setUpMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun tearDownMain() = Dispatchers.resetMain()

    @Composable
    private fun Scene(scale: Float, content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
            KitTheme(
                appearance =
                    KitAppearance(
                        mode = AppearanceMode.Dark,
                        style = Style.Solid,
                        motion = MotionLevel.Off,
                    ),
                platform = DesktopKitPlatform(),
                localeTag = "en",
                stillFrame = true,
            ) {
                CompositionLocalProvider(LocalKitRedactor provides Redactor()) {
                    Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) { content() }
                }
            }
        }
    }

    private fun KitUiTest.mount(
        harness: Harness,
        scale: Float = 1.0f,
        otherVm: BasicComposerViewModel? = null,
    ) {
        setContent {
            otherVm?.state?.collectAsState()
            val scope = rememberCoroutineScope()
            val state by
                remember(harness.presenter, scope) {
                    harness.presenter.states(scope, EmptyCoroutineContext, SharingStarted.Eagerly)
                }
                    .collectAsState()
            Scene(scale) {
                KitSheetHost {
                    ChatScreen(
                        state = state,
                        actions = harness.presenter,
                        composerHost = harness.composer,
                        serverCommands = harness.world.commands.value,
                    )
                }
            }
        }
        waitForIdle()
    }

    private fun KitUiTest.field() =
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("chat-composer-field")), useUnmergedTree = true)

    private fun KitUiTest.settleStep() {
        mainClock.advanceTimeBy(STEP_MS)
        waitForIdle()
    }

    private fun KitUiTest.typeInField(text: String) {
        field().performTextInput(text)
        settleStep()
    }

    private fun KitUiTest.replaceField(text: String) {
        field().performTextReplacement(text)
        settleStep()
    }

    private fun KitUiTest.tapSend() {
        onNodeWithTag("chat-send-button").performClick()
        settleStep()
    }

    private fun KitUiTest.tapConfirmButton(label: String) {
        onNode(hasAnyAncestor(hasTestTag("kit-confirm-content")) and hasText(label))
            .performClick()
        settleStep()
    }

    private fun KitUiTest.shoot(name: String) {
        val out = File("build/renders").also(File::mkdirs)
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    private fun KitUiTest.assertConfirmVisible() {
        onNodeWithText(CONFIRM_TITLE, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(CONFIRM_BODY, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun KitUiTest.assertConfirmHidden() {
        assertTrue(
            onAllNodesWithText(CONFIRM_TITLE, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
            "confirm dialog must not be displayed",
        )
    }

    @Test
    fun `B-CHAT-179 plain compact on supported idle chat opens confirmation without sending slashCommand`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump) {
            val h = Harness(compactSupported = true)
            mount(h, scale = 1.0f)

            typeInField("  /compact  ")
            shoot("typed-compact-before-360dp-1.0")
            tapSend()
            shoot("typed-compact-after-360dp-1.0")

            assertConfirmVisible()
            assertEquals(ChatConfirm.Compact, h.presenter.current().confirm)
            assertTrue(h.world.sent.isEmpty(), "plain /compact must not call world.send: ${h.world.sent}")
            assertTrue(h.world.slashDispatches.isEmpty(), "plain /compact must not send slashCommand")
            assertTrue(h.world.pending.value.isEmpty(), "no optimistic prompt bubble may be added")
            assertEquals(0, h.world.compacts, "must not auto-confirm compact")
        }

    @Test
    fun `B-CHAT-179 typed compact confirmation renders cleanly at 360dp text 1_3`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump) {
            val h = Harness(compactSupported = true)
            mount(h, scale = 1.3f)

            typeInField("/compact")
            shoot("typed-compact-before-360dp-1.3")
            tapSend()
            shoot("typed-compact-after-360dp-1.3")

            assertConfirmVisible()
            assertTrue(h.world.slashDispatches.isEmpty())
            assertEquals(0, h.world.compacts)
        }

    @Test
    fun `B-CHAT-179 cancel cannot dispatch, lose files or overwrite newer drafts and confirm compacts once`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump + attachmentRowJump) {
            val h = Harness(compactSupported = true)
            mount(h)

            // Cancel after Send dispatches nothing and lets the user retry.
            typeInField("/compact")
            tapSend()
            assertConfirmVisible()
            tapConfirmButton(CANCEL_ACTION)
            assertConfirmHidden()
            assertNull(h.presenter.current().confirm)
            assertEquals(0, h.world.compacts)
            assertTrue(h.world.sent.isEmpty())

            // Retry after cancel opens confirmation again; a newer draft + attachment survive cancellation.
            tapSend()
            assertConfirmVisible()
            val attached = PromptAttachment("text/plain", "plan.txt", "data:text/plain;base64,eA==")
            h.world.draft.update {
                it.copy(
                    text = "newer draft",
                    attachments = listOf(attached),
                    restoreRevision = it.restoreRevision + 1,
                )
            }
            settleStep()
            tapConfirmButton(CANCEL_ACTION)
            assertConfirmHidden()
            assertEquals(0, h.world.compacts)
            assertTrue(h.world.sent.isEmpty())
            assertEquals("newer draft", h.world.draft.value.text)
            assertEquals(listOf(attached), h.world.draft.value.attachments)
            field().assert(hasText("newer draft"))

            // Clean plain /compact confirms once and clears the typed command.
            h.world.draft.update {
                it.copy(text = "", attachments = emptyList(), restoreRevision = it.restoreRevision + 1)
            }
            settleStep()
            typeInField("/compact")
            tapSend()
            assertConfirmVisible()
            tapConfirmButton(CONFIRM_ACTION)
            assertConfirmHidden()
            assertEquals(1, h.world.compacts, "Confirm button must compact once")
            h.presenter.confirmCompact()
            assertEquals(1, h.world.compacts, "a duplicate confirm must not compact twice")
            assertTrue(h.world.sent.isEmpty())
            field().assert(hasText(""))
        }

    @Test
    fun `B-CHAT-179 menu and slash suggestions retain existing confirmation behavior`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump) {
            val h = Harness(compactSupported = true)
            mount(h)

            // Menu entry opens the existing confirmation and compacts once.
            h.presenter.compactRequested()
            settleStep()
            assertConfirmVisible()
            tapConfirmButton(CONFIRM_ACTION)
            assertConfirmHidden()
            assertEquals(1, h.world.compacts)

            // Slash suggestion row clears the typed prefix and opens the same confirmation.
            typeInField("/comp")
            onNodeWithTag("chat-slash-compact").assertIsDisplayed().performClick()
            settleStep()
            assertConfirmVisible()
            assertTrue(h.world.sent.isEmpty())
            tapConfirmButton(CANCEL_ACTION)
            assertConfirmHidden()
            assertEquals(1, h.world.compacts)
        }

    @Test
    fun `B-CHAT-179 arguments, other commands and unsupported servers keep generic dispatch`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump) {
            val h = Harness(compactSupported = true)
            mount(h)

            replaceField("/compact keep error logs")
            tapSend()
            assertConfirmHidden()

            replaceField("/init")
            tapSend()
            assertConfirmHidden()
            assertEquals(
                listOf(
                    TypedKind.Command("compact", "keep error logs"),
                    TypedKind.Command("init", ""),
                ),
                h.world.slashDispatches,
            )

            h.world.capabilities.value =
                ServerCapabilities(sessionCompact = false, slashCommands = true, promptSteering = true)
            settleStep()
            replaceField("/compact")
            tapSend()
            assertConfirmHidden()
            assertEquals(TypedKind.Command("compact", ""), h.world.slashDispatches.last())
            assertEquals(0, h.world.compacts)
        }

    @Test
    fun `B-CHAT-179 repeat send while confirmation is open keeps one confirmation`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump) {
            val h = Harness(compactSupported = true)
            mount(h)

            typeInField("/compact")
            tapSend()
            assertConfirmVisible()
            assertEquals(ComposerSendOutcome.ConfirmCompact, h.vm.submit("/compact"))
            assertFalse(h.vm.send("/compact"))
            h.presenter.compactRequested()
            settleStep()

            assertConfirmVisible()
            assertEquals(ChatConfirm.Compact, h.presenter.current().confirm)
            assertTrue(h.world.sent.isEmpty())
            assertEquals(0, h.world.compacts)
        }

    @Test
    fun `B-CHAT-179 busy chat refuses typed compact without confirm or generic dispatch`() =
        kitUiTest(WIDTH, HEIGHT) {
            val h = Harness(compactSupported = true)
            h.world.transcript.value =
                stateOf(*turn(1, ask = ASK, answer = ANSWER).toTypedArray(), run = RunFacts(busy = true))
            mount(h)

            typeInField("/compact")
            tapSend()

            assertConfirmHidden()
            assertTrue(h.world.sent.isEmpty())
            assertEquals(0, h.world.compacts)
        }

    @Test
    fun `B-CHAT-179 offline chat refuses typed compact without confirm or generic dispatch`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump) {
            val h = Harness(compactSupported = true)
            h.world.link.value = ChatLink.Offline
            mount(h)

            typeInField("/compact")
            tapSend()

            assertConfirmHidden()
            assertTrue(h.world.sent.isEmpty())
            assertEquals(0, h.world.compacts)
        }

    @Test
    fun `B-CHAT-179 attached file sends typed compact as prompt without losing files`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump + attachmentRowJump) {
            val h = Harness(compactSupported = true)
            val attached = PromptAttachment("text/plain", "spec.md", "data:text/plain;base64,eA==")
            h.world.draft.update { it.copy(attachments = listOf(attached)) }
            mount(h)

            typeInField("/compact")
            tapSend()

            assertConfirmHidden()
            assertEquals(listOf("/compact" to listOf(attached)), h.world.promptDispatches)
            assertTrue(h.world.slashDispatches.isEmpty())
            assertEquals(0, h.world.compacts)
        }

    private fun KitUiTest.assertDraftKept(h: Harness, why: String) {
        field().assert(hasText(TYPED))
        assertEquals(TYPED, h.world.draft.value.text, "the stored draft must keep $TYPED: $why")
        assertTrue(h.world.sent.isEmpty(), "nothing may be sent: $why")
    }

    /** The box goes away (read-only) and comes back, so the composer mounts afresh from the stored draft. */
    private fun KitUiTest.remountComposer(h: Harness) {
        h.world.readOnly.value = ReadOnlyChat()
        settleStep()
        h.world.readOnly.value = null
        settleStep()
    }

    @Test
    fun `B-SHORTEN-03-01 read-only before confirm then writable keeps the editor and stored draft`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump) {
            val h = Harness(compactSupported = true)
            mount(h)

            typeInField(TYPED)
            tapSend()
            assertConfirmVisible()
            h.world.readOnly.value = ReadOnlyChat()
            settleStep()
            tapConfirmButton(CONFIRM_ACTION)
            assertConfirmHidden()
            assertEquals(0, h.world.compacts, "a read-only chat must not shorten")
            assertTrue(h.world.sent.isEmpty())

            h.world.readOnly.value = null
            settleStep()
            shoot("shorten-03-draft-after-read-only-360dp-1.0")
            assertDraftKept(h, "Confirm was refused while the chat was read-only")
            assertEquals(0, h.world.compacts)
        }

    @Test
    fun `B-SHORTEN-03-01 in-flight and unavailable refusals never clear the typed draft`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump) {
            val h = Harness(compactSupported = true)
            mount(h)

            // In flight: a shortening is already on its way when Confirm is tapped.
            typeInField(TYPED)
            tapSend()
            assertConfirmVisible()
            val gate = CompletableDeferred<Unit>()
            h.world.compactGate = gate
            h.presenter.compactAgain()
            settleStep()
            tapConfirmButton(CONFIRM_ACTION)
            assertEquals(1, h.world.compacts, "a confirm while one runs must not shorten again")
            assertDraftKept(h, "Confirm was refused while a shortening was in flight")
            gate.complete(Unit)
            h.world.compactGate = null
            settleStep()
            remountComposer(h)
            assertDraftKept(h, "no clear may wait for the composer to come back")

            // Unavailable: the server lost the ability while the question was open.
            tapSend()
            assertConfirmVisible()
            h.world.capabilities.value =
                ServerCapabilities(sessionCompact = false, slashCommands = true, promptSteering = true)
            settleStep()
            tapConfirmButton(CONFIRM_ACTION)
            assertDraftKept(h, "Confirm was refused on a server without the ability")
            remountComposer(h)
            assertDraftKept(h, "no clear may wait for the composer to come back")
            assertEquals(1, h.world.compacts)
        }

    @Test
    fun `B-SHORTEN-03-02 accepted typed compact clears once and later words survive a remount`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump) {
            val h = Harness(compactSupported = true)
            mount(h)

            typeInField(TYPED)
            tapSend()
            assertConfirmVisible()
            tapConfirmButton(CONFIRM_ACTION)
            assertEquals(1, h.world.compacts, "Confirm must shorten exactly once")
            field().assert(hasText(""))
            assertEquals("", h.world.draft.value.text)
            h.presenter.confirmCompact()
            assertEquals(1, h.world.compacts, "a repeated confirm must not shorten again")

            // Words typed after the accepted shortening are the person's own: nothing clears them later.
            typeInField(TYPED)
            remountComposer(h)
            assertDraftKept(h, "the accepted shortening was already cleared once")
            assertEquals(1, h.world.compacts)
        }

    @Test
    fun `B-SHORTEN-06-01 typed compact Send dismisses menu once and busy-idle or refusal never reopens it`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump) {
            val h = Harness(compactSupported = true)
            mount(h)
            typeInField(TYPED)
            assertCompactMenuAboveEditor()
            shoot("shorten-06-before-send-360dp-1.0")
            tapSend()
            assertConfirmVisible()
            assertCompactMenuHidden("after Send")
            assertDraftKept(h, "Send opens confirmation without clearing")
            shoot("shorten-06-after-send-360dp-1.0")

            // RunStarted and RunEnded alone cannot fold or reopen the dismissed menu.
            setRunBusy(h, true)
            assertCompactMenuHidden("RunStarted while confirmation open")
            setRunBusy(h, false)
            assertCompactMenuHidden("RunEnded alone must not reopen menu")
            assertConfirmVisible()

            // Refused confirmation while busy followed by RunEnded keeps menu dismissed and draft intact.
            setRunBusy(h, true)
            tapConfirmButton(CONFIRM_ACTION)
            assertConfirmHidden()
            setRunBusy(h, false)
            assertCompactMenuHidden("after busy refusal and RunEnded")
            assertDraftKept(h, "busy refusal keeps draft")
            assertEquals(0, h.world.compacts)
            shoot("shorten-06-after-busy-idle-360dp-1.0")
        }

    @Test
    fun `B-SHORTEN-06-02 cancel, refusal and remount keep menu dismissed until edit, with retry and isolation`() =
        kitUiTest(WIDTH, HEIGHT, allow = slashStripJump + attachmentRowJump) {
            val h = Harness(compactSupported = true)
            val otherVm = otherSessionComposerVm()
            mount(h, otherVm = otherVm)
            otherVm.draftChanged(TYPED)

            typeInField(TYPED)
            assertCompactMenuAboveEditor()
            tapSend()
            assertConfirmVisible()
            assertCompactMenuHidden("on Send")
            assertEquals(listOf("compact"), otherVm.state.value.commandMatches.map { it.name })

            // Cancel, remount, immediate retry and read-only refusal keep draft and dismissed state.
            tapConfirmButton(CANCEL_ACTION)
            assertCompactMenuHidden("after Cancel")
            assertDraftKept(h, "after Cancel")
            remountComposer(h)
            assertCompactMenuHidden("after remount")
            tapSend()
            assertConfirmVisible()
            assertCompactMenuHidden("on direct retry")
            h.world.readOnly.value = ReadOnlyChat()
            settleStep()
            tapConfirmButton(CONFIRM_ACTION)
            h.world.readOnly.value = null
            settleStep()
            assertCompactMenuHidden("after read-only refusal")
            assertDraftKept(h, "after read-only refusal")

            // Editing re-enables suggestions normally; attachments stay intact when sending.
            replaceField("/comp")
            assertCompactMenuAboveEditor()
            shoot("shorten-06-after-edit-360dp-1.0")
            replaceField(TYPED)
            assertCompactMenuAboveEditor()
            val attached = PromptAttachment("text/plain", "plan.txt", "data:text/plain;base64,eA==")
            h.world.draft.update { it.copy(attachments = listOf(attached)) }
            settleStep()
            tapSend()
            assertConfirmHidden()
            assertEquals(listOf(TYPED to listOf(attached)), h.world.promptDispatches)
            assertEquals(0, h.world.compacts)
        }

    private companion object {
        const val TYPED = "/compact"
        const val WIDTH = 360
        const val HEIGHT = 800
        // 75 frames at 16 ms/frame (> FlickerLimits.RETURN_FRAMES = 60) between deliberate user steps.
        const val STEP_MS = 1_200L
        const val ASK = "Fix the failing build"
        const val ANSWER = "The build passes again."
        const val CONFIRM_TITLE = "Shorten this conversation?"
        const val CONFIRM_BODY =
            "Shortens this conversation's history into a summary so the agent can keep going; " +
                "your messages stay visible."
        const val CONFIRM_ACTION = "Shorten conversation"
        const val CANCEL_ACTION = "Cancel"
    }
}

private fun otherSessionComposerVm(): BasicComposerViewModel {
    val otherWorld =
        TypedCompactSendTest.HarnessWorld(compactSupported = true).apply {
            commands.value = listOf(ComposerCommand("compact", "Shorten"))
        }
    return BasicComposerViewModel(
        ComposerTarget(Ref.profileId.raw, "other-session"),
        object : ChatWorlds {
            override fun open(ref: ConversationRef): ChatWorld = otherWorld

            override fun release(world: ChatWorld) = Unit
        },
    )
}

private fun KitUiTest.composerEditor() =
    onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("chat-composer-field")), useUnmergedTree = true)

private fun KitUiTest.assertCompactMenuAboveEditor() {
    val menu =
        onNodeWithTag("chat-slash-menu", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
    onNodeWithTag("chat-slash-compact", useUnmergedTree = true).assertIsDisplayed()
    val box = composerEditor().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    assertTrue(menu.bottom > menu.top, "slash menu must have visible height: $menu")
    assertTrue(box.bottom > box.top, "editor must have visible height: $box")
    assertTrue(menu.bottom <= box.top, "slash menu ($menu) must sit above editor ($box)")
}

private fun KitUiTest.assertCompactMenuHidden(why: String) {
    assertTrue(
        onAllNodesWithTag("chat-slash-menu", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        "slash menu must be dismissed ($why)",
    )
    assertTrue(
        onAllNodesWithTag("chat-slash-compact", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        "/compact suggestion row must be dismissed ($why)",
    )
    assertTrue(
        onAllNodesWithTag("chat-command-suggestions", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        "command suggestion chips must be dismissed ($why)",
    )
    val box = composerEditor().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    assertTrue(box.bottom > box.top, "editor must remain visible ($why): $box")
}

private fun KitUiTest.setRunBusy(h: TypedCompactSendTest.Harness, busy: Boolean) {
    val ask = "Fix the failing build"
    val answer = "The build passes again."
    h.world.transcript.value =
        stateOf(
            *turn(1, ask = ask, answer = answer).toTypedArray(),
            run = RunFacts(busy = busy),
            revision = h.world.transcript.value.revision + 1,
        )
    mainClock.advanceTimeBy(1_200L)
    waitForIdle()
}
