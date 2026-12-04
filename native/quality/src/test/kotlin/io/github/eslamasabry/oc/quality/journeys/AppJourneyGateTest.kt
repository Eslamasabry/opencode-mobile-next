package io.github.eslamasabry.oc.quality.journeys

import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.zacsweers.metro.createGraphFactory
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.model.SessionStatus
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.desktop.desktopBuildInfo
import io.github.eslamasabry.oc.engine.agents.install.AgentUpdateNetwork
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.shell.App
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Level 1 user-journey gate: whole multi-screen walks through the real `App()`, Nav3, the Metro graph's real
 * ViewModels and the real engines ([JourneyTestGraph]), clicked like a person clicks, headless, with a virtual
 * clock and no network. Isolated unit tests let a split "Update all" (a second ask on Conversations) and a duplicate-key list
 * crash through; these walks hold the screens together.
 */
@OptIn(ExperimentalTestApi::class)
class AppJourneyGateTest {
    @Test
    fun `B-JRN-001 J1 Update all on mobile data drains OpenCode, the helper and two agents in one batch`() =
        journey(updatedWorld(AgentUpdateNetwork.Metered)) { world ->
            phoneFindsUpdates(world)
            listOf("Agent helper", "Claude Code", "Codex").forEach { awaitWords(it) }
            // The sheet says mobile data; the person lets this one answer use it.
            tap("Wi-Fi only")
            tap("Update all")
            assertOneBatch(world)
        }

    @Test
    fun `B-JRN-002 J1 Update all on Wi-Fi drains OpenCode, the helper and two agents in one batch`() =
        journey(updatedWorld(AgentUpdateNetwork.Unmetered)) { world ->
            phoneFindsUpdates(world)
            tap("Update all")
            assertOneBatch(world)
        }

    @Test
    fun `B-JRN-003 J2 Conversations and All conversations keep 31 rows with repeated ids through every move`() =
        journey(conversationsWorld()) { world ->
            awaitWords(chat(1))
            awaitWords("Needs you")
            // Running filters Home to what runs now, and back.
            tap("Running")
            awaitWords(chat(2))
            tap("Running")
            tap("All conversations")
            awaitWords(chat(1))
            onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(words(chat(LAST)))
            awaitWords(chat(LAST))
            onAllNodes(hasSetTextAction())[0].performTextInput("chat 07")
            awaitScreen("search keeps only the match", WAIT) { shown(chat(7)) && !shown(chat(8)) }
            tap("Back")
            awaitWords(chat(1))
            assertTrue(world.laptop.value.sessions.size > LAST, "the listing kept its repeated row")
        }

    @Test
    fun `B-JRN-004 J4 a new conversation streams its reply and reopens from Home with the reply kept`() =
        journey(JourneyWorld(laptopSessions = listOf(journeySession("j-old", "Earlier work", START - HOUR)))) { world ->
            awaitWords("Earlier work")
            tap("New conversation")
            tap("Where it runs")
            tapLast(JourneyNewConversation.PROJECT_NAME)
            val field = hasTestTag("chats-new-field")
            onAllNodes(hasSetTextAction() and (field or hasAnyAncestor(field)))[0].performTextInput(PROMPT)
            tap("Start")
            awaitScreen("Start sent the words", WAIT) { world.newConversation.sent == listOf(PROMPT) }
            awaitWords(JourneyNewConversation.NEW_TITLE)
            waitForIdle()
            world.server.streamTurn(JourneyNewConversation.NEW_SESSION, PROMPT, REPLY_HEAD, REPLY_TAIL, world.now)
            awaitWords(REPLY_TAIL)
            tap("Back")
            awaitWords(JourneyNewConversation.NEW_TITLE)
            tap(JourneyNewConversation.NEW_TITLE)
            awaitWords(REPLY_TAIL)
            awaitWords(PROMPT)
        }

    @Test
    fun `B-JRN-005 J5 a permission asked on Home and in the chat clears after Allow once and the run ends`() =
        journey(permissionWorld()) { world ->
            awaitWords(ASK_TITLE)
            awaitWords("Needs you")
            tap(ASK_TITLE)
            waitForIdle()
            world.server.askPermission(ASK, ASK_REQUEST)
            tap("Allow once")
            // The answer is held a moment (it can be taken back) before it reaches the server.
            awaitScreen("the answer reached the server", PERMISSION_WAIT) { world.server.permissionReplies() == 1 }
            world.server.settle(ASK, ASK_REQUEST)
            world.laptopStatus(ASK, SessionStatus.Idle, needsYou = false)
            awaitGone("Allow once")
            tap("Back")
            awaitWords(ASK_TITLE)
            awaitGone("Needs you")
        }

    @Test
    fun `B-JRN-006 J6 Agents page and Home's update sheet lead to each other and a removal is confirmed`() =
        journey(updatedWorld(AgentUpdateNetwork.Unmetered)) { world ->
            phoneFindsUpdates(world)
            tap("Remove it in Agents")
            awaitWords("Review updates")
            tap("Review updates")
            awaitSheet(world)
            tap("Remove it in Agents")
            tap("Codex")
            awaitWords("Remove", "Codex")
            tap("Remove", "Codex")
            awaitWords("from this phone")
            tapLast("Remove", "Codex")
            awaitScreen("the removal reached the phone", WAIT) { world.phoneAgents.removed == listOf("codex") }
            awaitWords("Program removed")
        }

    /**
     * As on the phone after an app update: Home is up first, then the phone's first look at the agents' versions
     * (about 45 s after start there) finds them behind the pins, and Home raises the sheet by itself.
     */
    private fun ComposeUiTest.phoneFindsUpdates(world: JourneyWorld) {
        awaitWords("Earlier work")
        runBlocking { world.updates.engine.refresh() }
        awaitSheet(world)
    }

    /** Home raises the update sheet by itself; a wait that runs out also says what the engine offered. */
    private fun ComposeUiTest.awaitSheet(world: JourneyWorld) {
        try {
            awaitScreen("\"$SHEET_TITLE\" shows", SHEET_WAIT) { shown(SHEET_TITLE) }
        } catch (missing: AssertionError) {
            val offer = world.updates.engine.offer.value
            val said = offer?.let { "due=${it.sheetDue} answered=${it.answered} rows=${it.items.size}" } ?: "no offer"
            val line = shown("Agent updates ready")
            throw AssertionError("no sheet; engine offer: $said; Home line: $line; ${missing.message}", missing)
        }
    }

    /** J1's one-batch proof: after the one answer, every row starts from it and nothing asks again. */
    private fun ComposeUiTest.assertOneBatch(world: JourneyWorld) {
        awaitGone(SHEET_TITLE)
        runBlocking { world.updates.drain() }
        awaitScreen("every update left the offer", WAIT) { world.updates.behind().isEmpty() }
        val started = world.updates.started.toList()
        assertEquals(setOf("agent-paseo", "opencode", "claude", "codex"), started.toSet(), "what the answer started")
        assertEquals(started.distinct(), started, "a row started twice")
        waitForIdle()
        listOf(SHEET_TITLE, "Agent updates ready", "Download on mobile data", "waiting for Wi-Fi").forEach {
            assertTrue(!shown(it), "Conversations asks again: \"$it\"")
        }
        assertEquals(emptyList(), world.updates.secondAsks.toList(), "a second ask or a split wave")
        assertNull(world.updates.engine.offer.value, "nothing is offered again")
    }

    private fun journey(world: JourneyWorld, walk: ComposeUiTest.(JourneyWorld) -> Unit) =
        runDesktopComposeUiTest(WIDTH, HEIGHT) {
            try {
                val graph = createGraphFactory<JourneyTestGraph.Factory>().create(desktopBuildInfo, Redactor(), world)
                runBlocking {
                    world.server.base.events.connect()
                    graph.registry.open(journeyProfile(LAPTOP, "Laptop"))
                }
                setContent {
                    graph.kitChatEnvironment.Provide {
                        App(graph.shell, DesktopKitPlatform(), graph.metroViewModelFactory)
                    }
                }
                walk(world)
            } finally {
                world.close()
            }
        }

    private fun conversationsWorld(): JourneyWorld {
        val laptop = (1..LAST).map { journeySession(id(it), chat(it), START - it * MINUTE) }
        // The same session twice in one listing, and the Desk reusing the Laptop's ids: duplicate-key candidates.
        val repeated = laptop[2]
        val desk = (1..DESK_ROWS).map { journeySession(id(it), "Desk chat ${pad(it)}", START - it * HOUR) }
        return JourneyWorld(laptopSessions = laptop + repeated, deskSessions = desk).apply {
            laptopStatus(SessionId(id(1)), SessionStatus.Busy)
            laptopStatus(SessionId(id(2)), SessionStatus.Busy)
            laptopStatus(SessionId(id(4)), SessionStatus.Busy, needsYou = true)
        }
    }

    /** Just after an app update: one earlier conversation, and OpenCode, the helper and two agents behind the pins. */
    private fun updatedWorld(network: AgentUpdateNetwork): JourneyWorld =
        JourneyWorld(
            laptopSessions = listOf(journeySession("j-old", "Earlier work", START - HOUR)),
            network = network,
            agentUpdates = true,
        )

    private fun permissionWorld(): JourneyWorld =
        JourneyWorld(laptopSessions = listOf(journeySession(ASK.raw, ASK_TITLE, START - MINUTE))).apply {
            laptopStatus(ASK, SessionStatus.Busy, needsYou = true)
        }

    private companion object {
        const val WIDTH = 412
        const val HEIGHT = 915
        const val WAIT = 10_000L
        const val PERMISSION_WAIT = 15_000L
        const val SHEET_WAIT = 30_000L
        const val START = 1_767_225_600_000L
        const val MINUTE = 60_000L
        const val HOUR = 3_600_000L
        const val LAST = 25
        const val DESK_ROWS = 5
        const val SHEET_TITLE = "Updates for your agents"
        const val PROMPT = "Write the journey gate plan"
        const val REPLY_HEAD = "Here is the plan: "
        const val REPLY_TAIL = "walk every screen."
        const val ASK_TITLE = "Clean the build folder"
        val ASK = SessionId("j-ask")
        val ASK_REQUEST = RequestId("j-ask-permission")

        fun pad(n: Int) = n.toString().padStart(2, '0')

        fun id(n: Int) = "j${pad(n)}"

        fun chat(n: Int) = "Journey chat ${pad(n)}"
    }
}

/** What a person reads on a node: its text and its spoken label, without the bidi marks and no-break spaces. */
private fun words(vararg parts: String): SemanticsMatcher =
    SemanticsMatcher("says ${parts.joinToString(" + ")}") { node ->
        val text = node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }
        val spoken = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        val said = "$text $spoken".filterNot { it in BIDI_MARKS }.replace(' ', ' ')
        parts.all { it in said }
    }

private const val BIDI_MARKS = "⁦⁧⁨⁩‎‏"
private const val STEP_WAIT = 10_000L

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.shown(vararg parts: String): Boolean =
    onAllNodes(words(*parts)).fetchSemanticsNodes().isNotEmpty()

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.awaitWords(vararg parts: String) =
    awaitScreen("\"${parts.joinToString(" ")}\" shows") { shown(*parts) }

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.awaitGone(vararg parts: String) =
    awaitScreen("\"${parts.joinToString(" ")}\" is gone") { !shown(*parts) }

/** Waits for [condition]; a timeout names what the screen said instead, so a failed walk reads like a bug report. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.awaitScreen(what: String, timeout: Long = STEP_WAIT, condition: () -> Boolean) {
    try {
        waitUntil(what, timeout, condition)
    } catch (timeout: ComposeTimeoutException) {
        throw AssertionError("$what: not within the wait; the screen says: ${screenWords()}", timeout)
    }
}

/** Every text and spoken label on screen, in tree order, on one line. */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.screenWords(): String =
    onAllNodes(SemanticsMatcher("any node") { true }).fetchSemanticsNodes()
        .flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        }
        .map { it.filterNot { c -> c in BIDI_MARKS }.replace('\n', ' ') }
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(" | ")
        .take(SCREEN_DUMP_CHARS)

private const val SCREEN_DUMP_CHARS = 3_000

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.tap(vararg parts: String) {
    awaitWords(*parts)
    onAllNodes(words(*parts))[0].performClick()
    waitForIdle()
}

/** The last node that says [parts]: a sheet or dialog drawn over the page says it after the page does. */
@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.tapLast(vararg parts: String) {
    awaitWords(*parts)
    val found = onAllNodes(words(*parts) and hasClickAction())
    found[found.fetchSemanticsNodes().size - 1].performClick()
    waitForIdle()
}
