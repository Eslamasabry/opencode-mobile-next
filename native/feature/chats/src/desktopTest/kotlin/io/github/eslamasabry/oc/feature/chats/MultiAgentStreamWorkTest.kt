package io.github.eslamasabry.oc.feature.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.MessageId
import io.github.eslamasabry.oc.core.common.ids.PartId
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.common.ok
import io.github.eslamasabry.oc.core.domain.events.DeltaField
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.domain.events.RunOutcome
import io.github.eslamasabry.oc.core.model.Session
import io.github.eslamasabry.oc.core.model.SessionStatus
import io.github.eslamasabry.oc.core.model.SessionTime
import io.github.eslamasabry.oc.core.model.transcript.MessageInfo
import io.github.eslamasabry.oc.core.model.transcript.Part
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.core.model.transcript.ToolState
import io.github.eslamasabry.oc.core.model.transcript.ToolStatus
import io.github.eslamasabry.oc.engine.agents.feed.ChatFeedSnapshot
import io.github.eslamasabry.oc.engine.agents.feed.FeedRunning
import io.github.eslamasabry.oc.engine.agents.feed.OpenCodeChatFeedSource
import io.github.eslamasabry.oc.engine.agents.feed.OpenCodeListing
import io.github.eslamasabry.oc.engine.agents.feed.ReturnBrief
import io.github.eslamasabry.oc.engine.attention.activity.AttentionKeyStore
import io.github.eslamasabry.oc.engine.attention.dock.DockController
import io.github.eslamasabry.oc.engine.attention.dock.DockFacts
import io.github.eslamasabry.oc.engine.attention.dock.DockFeed
import io.github.eslamasabry.oc.engine.attention.dock.DockNicknames
import io.github.eslamasabry.oc.engine.attention.dock.DockPeeks
import io.github.eslamasabry.oc.feature.chats.presentation.ChatsViewModel
import io.github.eslamasabry.oc.feature.chats.presentation.ConversationsFeed
import io.github.eslamasabry.oc.feature.chats.presentation.ReturnBriefFeed
import io.github.eslamasabry.oc.feature.chats.presentation.SettingsDoor
import io.github.eslamasabry.oc.feature.chats.ui.ChatsScreen
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.design.style.Style
import io.github.eslamasabry.oc.ui.gate.FrameMeter
import io.github.eslamasabry.oc.ui.gate.flicker.FlickerMode
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiOptions
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.routes.AppNavigator
import io.github.eslamasabry.oc.ui.routes.AppRoute
import io.github.eslamasabry.oc.ui.routes.ChatsRoute
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import java.io.File
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * B-CHAT-180 (issue 178): four agents stream at once, 50 events a second each for 30 s (6,000 events), with the real
 * Conversations home on screen. The feed changes only as the app's feed does (PreviewRuntime: run start and end, tool
 * parts), never on a streamed word; the edge light is fed each event as EdgeDockWiring feeds it. One harness, run once,
 * counts the home's list builds, its state changes, the scopes each frame recomposes and the edge light's changes.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MultiAgentStreamWorkTest {
    private val savedLocale: Locale = Locale.getDefault()

    @BeforeTest
    fun main() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        Locale.setDefault(Locale.forLanguageTag("en"))
    }

    @AfterTest
    fun reset() {
        Dispatchers.resetMain()
        Locale.setDefault(savedLocale)
    }

    @Test
    fun `B-CHAT-180 the home builds its list once per feed change while four agents stream`() {
        val w = work
        assertTrue(
            w.builds <= w.feedChanges + 3,
            "list built more than once per feed change (${w.first}): ${w.line}",
        )
    }

    @Test
    fun `B-CHAT-180 a streamed word changes no home state and redraws nothing`() {
        val w = work
        assertEquals(0, w.deltaStates, "home states changed by a streamed word (${w.first}): ${w.line}")
        assertEquals(
            0,
            w.deltaFrameScopes,
            "scopes recomposed after rounds of streamed words only (${w.first}): ${w.line}",
        )
    }

    @Test
    fun `B-CHAT-180 a streamed word does not change the edge light`() {
        val w = work
        assertEquals(0, w.ringsChanges, "edge light changes on a streamed word (${w.first}): ${w.line}")
    }

    private class Work(
        val events: Int,
        val feedChanges: Int,
        val builds: Int,
        val homeStates: Int,
        val scopes: Int,
        val deltaFrameScopes: Int,
        val ringsChanges: Int,
        val deltaStates: Int,
        val listMs: Long,
        val dockMs: Long,
    ) {
        /** What a failure names first: the door shows only the start of a failure's text. */
        val first: String
            get() = "listMs=$listMs dockMs=$dockMs builds=$builds feedChanges=$feedChanges"

        val line: String
            get() =
                "MULTI_AGENT_WORK events=$events feedChanges=$feedChanges builds=$builds homeStates=$homeStates " +
                    "scopes=$scopes deltaFrameScopes=$deltaFrameScopes ringsChanges=$ringsChanges " +
                    "listMs=$listMs dockMs=$dockMs"
    }

    private class Nav : AppNavigator {
        override val top = MutableStateFlow<AppRoute?>(ChatsRoute.Home)

        override fun open(route: AppRoute) {
            top.value = route
        }

        override fun openChat(ref: ConversationRef, focusComposer: Boolean) = Unit

        override fun land() = Unit

        override fun replaceRoot(root: AppRoute) = Unit

        override fun back() = Unit
    }

    private class Briefs : ReturnBriefFeed {
        override val brief: StateFlow<ReturnBrief> = MutableStateFlow(ReturnBrief.None)

        override suspend fun dismiss(shown: ReturnBrief): Outcome<Unit> = Unit.ok()
    }

    private object Door : SettingsDoor {
        override val available: Boolean = true

        override fun open() = Unit
    }

    private class MemoryKeys : AttentionKeyStore {
        private val data = HashMap<String, String>()

        override suspend fun read(key: String): String? = data[key]

        override suspend fun write(key: String, value: String): Boolean = data.put(key, value).let { true }

        override suspend fun remove(key: String): Boolean = data.remove(key).let { true }
    }

    /** The app's OpenCode feed for one server, moved by exactly the listing rules of PreviewRuntime.kt:879-928. */
    private class StreamFeed : ConversationsFeed {
        private val listing =
            MutableStateFlow(
                OpenCodeListing(
                    sessions = SESSIONS.mapIndexed { i, s -> Session(s, "Agent ${i + 1}", directory = "/work/app") }
                        .map { it.copy(time = SessionTime(createdMs = 1_000, updatedMs = 2_000)) },
                    statuses = SESSIONS.associateWith { SessionStatus.Idle },
                )
            )
        private val source = OpenCodeChatFeedSource(P, null, listing)
        override val snapshot = MutableStateFlow(ChatFeedSnapshot(items = source.current().items))
        var changes = 0
            private set

        override suspend fun refresh(): Outcome<Unit> = Unit.ok()

        fun apply(event: GatewayEvent) {
            val old = listing.value
            val next = next(old, event)
            if (next == old) return
            listing.value = next
            snapshot.value = ChatFeedSnapshot(items = source.current().items.toImmutableList())
            changes++
        }

        private fun next(old: OpenCodeListing, event: GatewayEvent): OpenCodeListing =
            when (event) {
                is GatewayEvent.RunStarted ->
                    old.copy(
                        running = old.running + (event.sessionId to FeedRunning(NOW_MS)),
                        statuses = old.statuses + (event.sessionId to SessionStatus.Busy),
                    )
                is GatewayEvent.RunEnded ->
                    old.copy(
                        running = old.running - event.sessionId,
                        statuses = old.statuses + (event.sessionId to SessionStatus.Idle),
                    )
                is GatewayEvent.PartUpserted -> tool(old, event.part)
                else -> old
            }

        private fun tool(old: OpenCodeListing, part: Part): OpenCodeListing {
            val tool = part.tool ?: return old
            val sid = SessionId(part.sessionId)
            val previous = old.running[sid]
            val active = tool.status == ToolStatus.Running
            if (!active && previous == null) return old
            val command =
                if (active && part.toolName in setOf("bash", "shell"))
                    (tool.input["command"] as? JsonPrimitive)?.content?.lineSequence()?.firstOrNull()?.trim()
                        ?.takeIf { it.isNotEmpty() }
                else null
            val since = tool.startedAtMs ?: previous?.sinceMs ?: NOW_MS
            return old.copy(running = old.running + (sid to FeedRunning(since, command)))
        }
    }

    /** The edge light, fed per event exactly as EdgeDockWiring.kt:373-376 feeds it. */
    private class EdgeLight {
        private val peeks = DockPeeks()
        private val facts = DockFacts { 0 }
        val controller = DockController(TestScope(UnconfinedTestDispatcher()), DockNicknames(MemoryKeys()), {})

        fun feed(event: GatewayEvent) {
            peeks.feed(P, event)
            facts.feed(P, event)
            for (d in DockFeed.events(P, event)) controller.feed(d)
        }
    }

    /** What one run counts, while it runs. */
    private class Counts {
        var builds = 0
        var homeStates = 0
        var scopes = 0
        var deltaFrameScopes = 0
        var ringsChanges = 0
        var deltaStates = 0
        var events = 0
        var listNs = 0L
        var dockNs = 0L
    }

    private class Harness(private val counts: Counts) {
        val feed = StreamFeed()
        val edge = EdgeLight()
        val vm =
            ChatsViewModel(
                feed,
                Briefs(),
                Door,
                {
                    counts.builds++
                    Instant.fromEpochMilliseconds(0)
                },
                object : Clock {
                    override fun now(): Instant = Instant.fromEpochMilliseconds(NOW_MS)
                },
                Nav(),
            )

        fun handle(event: GatewayEvent) {
            val state = vm.state.value
            val rings = edge.controller.ui.value
            val t0 = System.nanoTime()
            feed.apply(event)
            val t1 = System.nanoTime()
            edge.feed(event)
            val t2 = System.nanoTime()
            counts.listNs += t1 - t0
            counts.dockNs += t2 - t1
            val changed = vm.state.value !== state
            if (changed) counts.homeStates++
            if (event is GatewayEvent.PartDelta) {
                if (changed) counts.deltaStates++
                if (edge.controller.ui.value !== rings) counts.ringsChanges++
            }
        }
    }

    private companion object {
        val P = ProfileId("p")
        val SESSIONS = List(AGENTS) { SessionId("s${it + 1}") }
        const val AGENTS = 4
        const val SECONDS = 30
        const val PER_SECOND = 50
        const val DELTAS = 44
        const val FIRST_DELTA = 5
        const val ROUND_MS = 20L
        const val NOW_MS = 10_000L

        /** Motion off, as HomeColdStartTapTest: what is counted is the view model's work, not a moving part. */
        val LOOK = KitAppearance(mode = AppearanceMode.Light, motion = MotionLevel.Off, style = Style.Solid)

        val work: Work by lazy { measure() }

        /** Agent [agent]'s event number [index] (0 until [PER_SECOND]) of second [second]. */
        fun script(agent: Int, second: Int, index: Int): GatewayEvent {
            val sid = SESSIONS[agent]
            val message = "m-$agent-$second"
            val part = PartId("t-$agent-$second")
            return when (index) {
                0 -> GatewayEvent.MessageUpserted(MessageInfo(message, sid.raw, Role.Assistant))
                1 -> GatewayEvent.PartUpserted(bash(agent, second, ToolStatus.Pending))
                2 -> GatewayEvent.PartUpserted(bash(agent, second, ToolStatus.Running))
                3 -> GatewayEvent.PartUpserted(bash(agent, second, ToolStatus.Completed))
                4 -> GatewayEvent.PartUpserted(text(agent, second, "", ended = false))
                PER_SECOND - 1 -> GatewayEvent.PartUpserted(text(agent, second, WORD.repeat(DELTAS), ended = true))
                else -> GatewayEvent.PartDelta(sid, MessageId(message), part, DeltaField.Text, WORD)
            }
        }

        const val WORD = " word"
        val NPM = JsonObject(mapOf("command" to JsonPrimitive("npm test")))

        /** The agent's bash call of [second]: pending, then running `npm test` since the second began, then done. */
        fun bash(agent: Int, second: Int, status: ToolStatus): Part =
            Part(
                "tool-$agent-$second",
                "m-$agent-$second",
                SESSIONS[agent].raw,
                PartType.Tool,
                "tool",
                callId = "call-$agent-$second",
                toolName = "bash",
                tool =
                    if (status == ToolStatus.Pending) ToolState(status)
                    else ToolState(status, input = NPM, startedAtMs = second * 1_000L),
            )

        fun text(agent: Int, second: Int, words: String, ended: Boolean): Part {
            val sid = SESSIONS[agent].raw
            return Part("t-$agent-$second", "m-$agent-$second", sid, PartType.Text, "text", words, ended = ended)
        }

        fun measure(): Work {
            val counts = Counts()
            lateinit var harness: Harness
            // Counts work, not motion: the script's bash call shows `npm test` for one 20 ms frame a second (recorded).
            kitUiTest(360, 780, options = KitUiOptions(mode = FlickerMode.Report, timeout = 10.minutes)) {
                harness = Harness(counts)
                mainClock.autoAdvance = false
                val meter = FrameMeter.attach(this)
                show(harness.vm)
                meter.settle()
                SESSIONS.forEach { harness.handle(GatewayEvent.RunStarted(it)) }
                stream(harness, counts, meter)
                SESSIONS.forEach { harness.handle(GatewayEvent.RunEnded(it, RunOutcome.Succeeded)) }
                meter.close()
            }
            val result = result(counts, harness.feed.changes)
            println(result.line)
            // The render pull brings build/renders back after a check run: the line can be read on a pass too.
            File("build/renders/multi-agent-work.txt").apply { parentFile.mkdirs() }.writeText(result.line + "\n")
            return result
        }

        fun KitUiTest.show(vm: ChatsViewModel) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f)) {
                    ChatEnvironment {
                        KitTheme(
                            appearance = LOOK,
                            platform = DesktopKitPlatform(),
                            localeTag = "en",
                            stillFrame = true,
                        ) {
                            Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                                ChatsScreen(vm.state.collectAsState().value, vm)
                            }
                        }
                    }
                }
            }
        }

        /** Every agent's 50 events a second, round-robin one event each; a 20 ms frame after each round of four. */
        fun KitUiTest.stream(harness: Harness, counts: Counts, meter: FrameMeter) {
            for (second in 0 until SECONDS) {
                for (index in 0 until PER_SECOND) {
                    for (agent in 0 until AGENTS) {
                        harness.handle(script(agent, second, index))
                        counts.events++
                    }
                    val before = meter.scopesSoFar
                    mainClock.advanceTimeBy(ROUND_MS)
                    val ran = meter.scopesSoFar - before
                    counts.scopes += ran
                    if (index in FIRST_DELTA until FIRST_DELTA + DELTAS) counts.deltaFrameScopes += ran
                }
            }
        }

        fun result(counts: Counts, feedChanges: Int): Work =
            Work(
                events = counts.events,
                feedChanges = feedChanges,
                builds = counts.builds,
                homeStates = counts.homeStates,
                scopes = counts.scopes,
                deltaFrameScopes = counts.deltaFrameScopes,
                ringsChanges = counts.ringsChanges,
                deltaStates = counts.deltaStates,
                listMs = counts.listNs / 1_000_000,
                dockMs = counts.dockNs / 1_000_000,
            )
    }
}
