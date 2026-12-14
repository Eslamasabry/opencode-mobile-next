package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.model.PromptAttachment
import io.github.eslamasabry.oc.engine.delivery.TypedKind
import io.github.eslamasabry.oc.engine.transcript.state.RunFacts
import io.github.eslamasabry.oc.feature.chat.composer.ComposerTarget
import io.github.eslamasabry.oc.feature.chat.composer.presentation.AppCommand
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerViewModel
import io.github.eslamasabry.oc.feature.chat.composer.presentation.ComposerAppCommands
import io.github.eslamasabry.oc.feature.chat.composer.presentation.ComposerSendOutcome
import io.github.eslamasabry.oc.feature.chat.world.ChatLink
import io.github.eslamasabry.oc.feature.chat.world.ChatLoad
import io.github.eslamasabry.oc.feature.chat.world.ChatWorld
import io.github.eslamasabry.oc.feature.chat.world.ChatWorlds
import io.github.eslamasabry.oc.feature.chat.world.DraftFacts
import io.github.eslamasabry.oc.feature.chat.world.ReadOnlyChat
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * B-CHAT-179 / SHORTEN-01: typed plain `/compact` through [BasicComposerViewModel] must never
 * reach generic slash-command delivery when the server supports session compaction, while preserving
 * busy, offline, read-only, send-gate, attachment, argument, other-command and unsupported paths.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TypedCompactTest {
    private class DeliveryWorld : FakeChatWorld() {
        override val readOnly = MutableStateFlow<ReadOnlyChat?>(null)
        val sent = mutableListOf<String>()
        val slashDispatches = mutableListOf<TypedKind.Command>()
        val promptDispatches = mutableListOf<Pair<String, List<PromptAttachment>>>()

        init {
            transcript.value = stateOf(*turn(1).toTypedArray())
            capabilities.value = ServerCapabilities(sessionCompact = true, slashCommands = true)
            link.value = ChatLink.Live
            load.value = ChatLoad.Live
        }

        override suspend fun send(text: String): Outcome<Unit> {
            sent += text
            val files = draft.value.attachments
            val kind = if (files.isNotEmpty()) TypedKind.Prompt else TypedKind.of(text.trim())
            if (kind is TypedKind.Command) slashDispatches += kind else promptDispatches += text to files
            return super.send(text)
        }
    }

    private fun worldsFor(world: ChatWorld) =
        object : ChatWorlds {
            override fun open(ref: ConversationRef): ChatWorld = world

            override fun release(world: ChatWorld) = Unit
        }

    private fun file(name: String) =
        PromptAttachment("text/plain", name, "data:text/plain;base64,eA==")

    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun reset() = Dispatchers.resetMain()

    @Test
    fun `B-CHAT-179 supported idle chat blocks plain compact with outer whitespace from generic slashCommand`() =
        runTest {
            val world = DeliveryWorld()
            val vm = BasicComposerViewModel(ComposerTarget("p1", "s1"), worldsFor(world))
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }

            assertEquals(ComposerSendOutcome.ConfirmCompact, vm.submit("/compact"))
            assertEquals(ComposerSendOutcome.ConfirmCompact, vm.submit("  /compact \n\t "))
            assertFalse(vm.send("/compact"), "plain /compact must not dispatch directly")
            assertFalse(vm.send("  /compact \n\t "), "outer whitespace /compact must not dispatch directly")
            assertTrue(world.sent.isEmpty(), "world.send must not run for supported plain /compact: ${world.sent}")
            assertTrue(world.slashDispatches.isEmpty(), "no generic slashCommand may be sent")
            assertTrue(world.pending.value.isEmpty(), "no optimistic prompt may be created")
        }

    @Test
    fun `B-CHAT-179 busy, offline, read-only and blocked send gates never dispatch generic compact`() =
        runTest {
            val world = DeliveryWorld()
            val vm = BasicComposerViewModel(ComposerTarget("p1", "s1"), worldsFor(world))
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }

            world.transcript.value = stateOf(*turn(1).toTypedArray(), run = RunFacts(busy = true))
            assertEquals(ComposerSendOutcome.Refused, vm.submit("/compact"), "busy chat refuses typed /compact")

            world.transcript.value = stateOf(*turn(1).toTypedArray())
            world.link.value = ChatLink.Offline
            assertEquals(ComposerSendOutcome.Refused, vm.submit("/compact"), "offline chat refuses typed /compact")

            world.link.value = ChatLink.Connecting
            assertEquals(ComposerSendOutcome.Refused, vm.submit("/compact"), "connecting chat refuses typed /compact")

            world.link.value = ChatLink.Live
            world.load.value = ChatLoad.Loading
            assertEquals(ComposerSendOutcome.Refused, vm.submit("/compact"), "loading chat refuses typed /compact")

            world.load.value = ChatLoad.Live
            world.readOnly.value = ReadOnlyChat()
            assertEquals(ComposerSendOutcome.Refused, vm.submit("/compact"), "read-only chat refuses typed /compact")

            world.readOnly.value = null
            world.draft.value = DraftFacts(text = "/compact", sendBlocked = true)
            assertEquals(ComposerSendOutcome.Refused, vm.submit("/compact"), "sendBlocked draft refuses typed /compact")

            world.draft.value = DraftFacts(text = "/compact", failure = Failure.StorageRefused())
            assertEquals(ComposerSendOutcome.Refused, vm.submit("/compact"), "failed draft refuses typed /compact")

            assertTrue(world.sent.isEmpty(), "no gate failure may dispatch: ${world.sent}")
            assertTrue(world.slashDispatches.isEmpty())
        }

    @Test
    fun `B-CHAT-179 attachments, arguments, other commands, normal drafts and unsupported servers keep behavior`() =
        runTest {
            val world = DeliveryWorld()
            val appRan = mutableListOf<AppCommand>()
            val runner =
                object : ComposerAppCommands {
                    override fun run(command: AppCommand, profile: ProfileId) {
                        appRan += command
                    }
                }
            val vm =
                BasicComposerViewModel(
                    ComposerTarget("p1", "s1"),
                    worldsFor(world),
                    appCommands = setOf(runner),
                )
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }

            // Attachments: /compact with attached files goes out as a prompt carrying its files.
            val attached = file("notes.txt")
            world.draft.value = DraftFacts(text = "/compact", attachments = listOf(attached))
            assertTrue(vm.send("/compact"))
            assertEquals(listOf("/compact" to listOf(attached)), world.promptDispatches)
            assertTrue(world.slashDispatches.isEmpty(), "with files, delivery treats it as a prompt")

            // Arguments, other commands, normal drafts and app commands retain their behavior.
            world.draft.value = DraftFacts()
            assertTrue(vm.send("/compact focus on failing tests"))
            assertTrue(vm.send("/init"))
            assertTrue(vm.send("/summarize"))
            assertTrue(vm.send("please /compact later"))
            assertTrue(vm.send("/new"))
            assertEquals(listOf(AppCommand.NewConversation), appRan)
            assertEquals(
                listOf(
                    TypedKind.Command("compact", "focus on failing tests"),
                    TypedKind.Command("init", ""),
                    TypedKind.Command("summarize", ""),
                ),
                world.slashDispatches,
            )

            // Unsupported server: plain /compact keeps existing generic slash command behavior.
            world.slashDispatches.clear()
            world.capabilities.value = ServerCapabilities(sessionCompact = false, slashCommands = true)
            assertTrue(vm.send("/compact"))
            assertEquals(listOf(TypedKind.Command("compact", "")), world.slashDispatches)
        }
}
