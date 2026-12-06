package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.domain.events.DeltaField
import io.github.eslamasabry.oc.core.domain.events.GatewayEvent
import io.github.eslamasabry.oc.core.domain.events.InterruptReason
import io.github.eslamasabry.oc.core.domain.events.RunOutcome
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.ids.MessageId
import io.github.eslamasabry.oc.core.common.ids.PartId
import io.github.eslamasabry.oc.core.model.transcript.MessageInfo
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.model.transcript.MsgTime
import io.github.eslamasabry.oc.core.model.transcript.Part
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.core.model.transcript.Tokens
import io.github.eslamasabry.oc.core.model.transcript.ToolState
import io.github.eslamasabry.oc.core.model.transcript.ToolStatus
import io.github.eslamasabry.oc.engine.transcript.ledger.LedgerSnapshot
import io.github.eslamasabry.oc.engine.transcript.state.BlockRow
import io.github.eslamasabry.oc.engine.transcript.state.FooterRow
import io.github.eslamasabry.oc.engine.transcript.state.NewestFirst
import io.github.eslamasabry.oc.engine.transcript.state.Origin
import io.github.eslamasabry.oc.engine.transcript.state.PromptRow
import io.github.eslamasabry.oc.engine.transcript.state.RowKind
import io.github.eslamasabry.oc.engine.transcript.state.RunFacts
import io.github.eslamasabry.oc.engine.transcript.state.SearchText
import io.github.eslamasabry.oc.engine.transcript.state.ThoughtRow
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptState
import io.github.eslamasabry.oc.engine.transcript.state.WorkLineRow
import io.github.eslamasabry.oc.engine.transcript.state.WorkState
import io.github.eslamasabry.oc.feature.chat.presentation.ChatOutside
import io.github.eslamasabry.oc.feature.chat.presentation.ChatPresenter
import io.github.eslamasabry.oc.feature.chat.presentation.ChatUi
import io.github.eslamasabry.oc.feature.chat.presentation.LinkCheck
import io.github.eslamasabry.oc.feature.chat.presentation.ReplyModelNames
import io.github.eslamasabry.oc.feature.chat.presentation.TurnFactsPresenter
import io.github.eslamasabry.oc.feature.chat.world.ChatLoad
import io.github.eslamasabry.oc.feature.chat.world.TurnFeed
import io.github.eslamasabry.oc.feature.chat.world.TurnFeedKeeper
import io.github.eslamasabry.oc.feature.chat.world.TurnFeedSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * B-CHAT-096: after warm-up, identical newest-turn updates must cost the same presentation work
 * with 20 or 1,000 settled turns across TurnFactsPresenter, ChatPresenter (filtered rows,
 * phone-agent footers, Find) and Timeline (open without and with a query), including live row
 * growth and shrinkage with surviving later rows.
 */
class LongReplyWorkTest {
    private val sid = Ref.sessionId.raw

    private object FixedClock : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(1_762_600_000_000L)
    }

    private class WorkCounter {
        var ops: Long = 0L

        fun reset() {
            ops = 0L
        }
    }

    private open class CountingList<T>(
        private val inner: List<T>,
        private val counter: WorkCounter,
    ) : AbstractList<T>(), RandomAccess {
        override val size: Int
            get() = inner.size

        override fun get(index: Int): T {
            counter.ops++
            return inner[index]
        }

        override fun iterator(): Iterator<T> = CountingIterator(inner.iterator(), counter)

        override fun listIterator(): ListIterator<T> = CountingListIterator(inner.listIterator(), counter)

        override fun listIterator(index: Int): ListIterator<T> =
            CountingListIterator(inner.listIterator(index), counter)

        override fun equals(other: Any?): Boolean = this === other || super.equals(other)

        override fun hashCode(): Int = super.hashCode()
    }

    private class CountingImmutableList<T>(
        private val inner: ImmutableList<T>,
        private val counter: WorkCounter,
    ) : CountingList<T>(inner, counter), ImmutableList<T> {
        override fun subList(fromIndex: Int, toIndex: Int): ImmutableList<T> {
            counter.ops += (toIndex - fromIndex).coerceAtLeast(0)
            return inner.subList(fromIndex, toIndex)
        }
    }

    private class CountingPersistentList<T>(
        private val inner: PersistentList<T>,
        private val counter: WorkCounter,
    ) : CountingList<T>(inner, counter), PersistentList<T> {
        override fun add(element: T): PersistentList<T> = inner.add(element)

        override fun add(index: Int, element: T): PersistentList<T> = inner.add(index, element)

        override fun addAll(elements: Collection<T>): PersistentList<T> = inner.addAll(elements)

        override fun addAll(index: Int, c: Collection<T>): PersistentList<T> = inner.addAll(index, c)

        override fun set(index: Int, element: T): PersistentList<T> = inner.set(index, element)

        override fun remove(element: T): PersistentList<T> = inner.remove(element)

        override fun removeAll(elements: Collection<T>): PersistentList<T> = inner.removeAll(elements)

        override fun removeAll(predicate: (T) -> Boolean): PersistentList<T> = inner.removeAll(predicate)

        override fun retainAll(elements: Collection<T>): PersistentList<T> = inner.retainAll(elements)

        override fun removeAt(index: Int): PersistentList<T> = inner.removeAt(index)

        override fun clear(): PersistentList<T> = inner.clear()

        override fun builder(): PersistentList.Builder<T> = inner.builder()

        override fun subList(fromIndex: Int, toIndex: Int): ImmutableList<T> {
            counter.ops += (toIndex - fromIndex).coerceAtLeast(0)
            return inner.subList(fromIndex, toIndex)
        }
    }

    private class CountingIterator<T>(
        private val inner: Iterator<T>,
        private val counter: WorkCounter,
    ) : Iterator<T> {
        override fun hasNext(): Boolean = inner.hasNext()

        override fun next(): T {
            if (!inner.hasNext()) throw NoSuchElementException()
            counter.ops++
            return inner.next()
        }
    }

    private class CountingListIterator<T>(
        private val inner: ListIterator<T>,
        private val counter: WorkCounter,
    ) : ListIterator<T> {
        override fun hasNext(): Boolean = inner.hasNext()

        override fun hasPrevious(): Boolean = inner.hasPrevious()

        override fun next(): T {
            if (!inner.hasNext()) throw NoSuchElementException()
            counter.ops++
            return inner.next()
        }

        override fun nextIndex(): Int = inner.nextIndex()

        override fun previous(): T {
            counter.ops++
            return inner.previous()
        }

        override fun previousIndex(): Int = inner.previousIndex()
    }

    private class FeedChatWorld(
        override val turnFeed: MutableStateFlow<TurnFeed>,
        private val withdrawn: Set<String> = emptySet(),
        private val runtime: String? = null,
    ) : FakeChatWorld(), TurnFeedSource {
        override fun withdrawnPrompts(): Set<String> = withdrawn

        override fun runtimeId(): String? = runtime
    }

    private class PhoneAgentOutside : ChatOutside {
        override fun mask(text: String): String = text

        override fun copy(text: String): Boolean = true

        override fun share(text: String): Boolean = true

        override fun checkLink(url: String): LinkCheck = LinkCheck.Refused

        override fun openLink(url: String): Boolean = false

        override fun phoneAgentOwner(ref: ConversationRef): ProfileId = ProfileId("phone-owner")

        override fun agentsSetUp(owner: ProfileId): Set<String> = emptySet()
    }

    private class SettledFixture(
        val messages: List<MessageWithParts>,
        val rows: PersistentList<TranscriptRow>,
        val positions: PersistentMap<String, Int>,
        val search: PersistentList<SearchText>,
    )

    private fun settledFixture(turns: Int): SettledFixture {
        val messages = ArrayList<MessageWithParts>(turns * 2)
        val rows = ArrayList<TranscriptRow>(turns * 5)
        val search = ArrayList<SearchText>(turns)
        for (i in 0 until turns) appendSettledTurn(i, messages, rows, search)
        val persistentRows = rows.toPersistentList()
        val positions = persistentRows.mapIndexed { idx, row -> row.key to idx }.toMap().toPersistentMap()
        return SettledFixture(messages, persistentRows, positions, search.toPersistentList())
    }

    private fun appendSettledTurn(
        i: Int,
        messages: MutableList<MessageWithParts>,
        rows: MutableList<TranscriptRow>,
        search: MutableList<SearchText>,
    ) {
        val u = "u$i"
        val a = "a$i"
        val t = 1_000L + i * 10L
        val hit = i % 10 == 0
        val model = if (i % 25 == 0) "opus-4" else "sonnet-4"
        val reason =
            when {
                i % 20 == 0 -> LIMIT_ERROR
                i % 20 == 10 -> SIGN_IN_ERROR
                else -> null
            }
        val qText = if (hit) "Question $i about $QUERY" else "Question $i about the build"
        val aText = if (hit) "Answer $i mentions $QUERY." else "Answer $i: build passes."
        val toolSearch = if (hit) "read src/File$i.kt $QUERY" else "read src/File$i.kt"
        messages +=
            MessageWithParts(
                MessageInfo(u, sid, Role.User, time = MsgTime(t, null)),
                listOf(Part("q$i", u, sid, PartType.Text, "text", text = qText, ended = true)).toImmutableList(),
            )
        messages +=
            MessageWithParts(
                MessageInfo(
                    a,
                    sid,
                    Role.Assistant,
                    providerId = "anthropic",
                    modelId = model,
                    time = MsgTime(t + 1, t + 5),
                    finish = "stop",
                    errorText = reason,
                ),
                listOf(
                    Part("r$i", a, sid, PartType.Reasoning, "reasoning", text = "Thinking $i.", ended = true),
                    settledReadPart(i, a, t),
                    Part("t$i", a, sid, PartType.Text, "text", text = aText, ended = true),
                ).toImmutableList(),
            )
        rows += PromptRow("prompt:$u", u, qText, createdMs = t)
        rows += ThoughtRow("thought:$a/r$i", u, "Thinking $i.")
        rows += WorkLineRow("work:$u", u, calls = 1, failed = 0, state = WorkState.Done)
        rows += BlockRow("b:$a/t$i:0", u, RowKind.Prose, "t$i", 0, aText, false, false, Origin.Loaded)
        rows +=
            FooterRow(
                "footer:$u",
                u,
                failed = reason != null,
                reason = reason,
                createdMs = t + 5,
                providerId = "anthropic",
                modelId = model,
            )
        search += SearchText("work:$u", "$a/tool$i", toolSearch)
    }

    private fun settledReadPart(i: Int, messageId: String, t: Long): Part =
        Part(
            "tool$i",
            messageId,
            sid,
            PartType.Tool,
            "tool",
            callId = "call-$i",
            toolName = "read",
            tool =
                ToolState(
                    ToolStatus.Completed,
                    input = JsonObject(mapOf("filePath" to JsonPrimitive("src/File$i.kt"))),
                    startedAtMs = t + 2,
                    completedAtMs = t + 3,
                ),
            ended = true,
        )

    private fun startLiveKeeper(settled: SettledFixture): TurnFeedKeeper {
        val keeper = TurnFeedKeeper(sid)
        keeper.history(settled.messages, newest = true)
        keeper.event(
            GatewayEvent.MessageUpserted(
                MessageInfo("live", sid, Role.User, time = MsgTime(LIVE_AT, null))
            ),
            LIVE_AT,
        )
        keeper.event(
            GatewayEvent.PartUpserted(
                Part("live-q", "live", sid, PartType.Text, "text", text = "Live prompt about $QUERY", ended = true)
            ),
            LIVE_AT,
        )
        keeper.event(GatewayEvent.RunStarted(SessionId(sid)), LIVE_AT)
        val liveA1 =
            MessageInfo(
                "live-a1",
                sid,
                Role.Assistant,
                providerId = "anthropic",
                modelId = "sonnet-4",
                time = MsgTime(LIVE_AT + 1, null),
            )
        keeper.event(GatewayEvent.MessageUpserted(liveA1), LIVE_AT + 1)
        keeper.event(
            GatewayEvent.PartUpserted(liveToolPart(0)),
            LIVE_AT + 2,
        )
        keeper.event(
            GatewayEvent.PartUpserted(
                Part("live-t1", "live-a1", sid, PartType.Text, "text", text = liveText(0), ended = false)
            ),
            LIVE_AT + 3,
        )
        val liveA2 =
            MessageInfo(
                "live-a2",
                sid,
                Role.Assistant,
                providerId = "anthropic",
                modelId = "sonnet-4",
                time = MsgTime(LIVE_AT + 4, null),
            )
        keeper.event(GatewayEvent.MessageUpserted(liveA2), LIVE_AT + 4)
        keeper.event(
            GatewayEvent.PartUpserted(
                Part("live-t2", "live-a2", sid, PartType.Text, "text", text = SURVIVING_TEXT, ended = false)
            ),
            LIVE_AT + 5,
        )
        return keeper
    }

    private fun liveToolPart(step: Int): Part =
        Part(
            "live-tool",
            "live-a1",
            sid,
            PartType.Tool,
            "tool",
            callId = "call-live",
            toolName = "read",
            tool =
                ToolState(
                    ToolStatus.Running,
                    input = JsonObject(mapOf("filePath" to JsonPrimitive("src/Live$step.kt"))),
                    startedAtMs = LIVE_AT + 2,
                ),
            ended = false,
        )

    private fun applyLiveStep(keeper: TurnFeedKeeper, step: Int) {
        val at = LIVE_AT + 100L + step
        keeper.event(GatewayEvent.PartUpserted(liveToolPart(step)), at)
        keeper.event(
            GatewayEvent.PartUpserted(
                Part("live-t1", "live-a1", sid, PartType.Text, "text", text = liveText(step), ended = false)
            ),
            at,
        )
    }

    private fun extraChunksFor(step: Int): Int =
        when (step % 6) {
            2, 4 -> 1
            3 -> 2
            else -> 0
        }

    private fun liveText(step: Int): String = "Live reply step $step"

    private fun buildTranscript(
        fixture: SettledFixture,
        countedSettled: PersistentList<TranscriptRow>,
        step: Int,
        rowCounter: WorkCounter,
        searchCounter: WorkCounter,
    ): TranscriptState {
        val extra = extraChunksFor(step)
        val liveRows = ArrayList<TranscriptRow>(4 + extra)
        liveRows += PromptRow("prompt:live", "live", "Live prompt about $QUERY", createdMs = LIVE_AT)
        liveRows += WorkLineRow("work:live", "live", calls = 1, failed = 0, state = WorkState.Running)
        liveRows +=
            BlockRow(
                "b:live-a1/live-t1:0",
                "live",
                RowKind.Prose,
                "live-t1",
                0,
                liveText(step),
                live = extra == 0,
                open = false,
                origin = Origin.Streamed,
                continues = extra > 0,
            )
        for (c in 1..extra) {
            liveRows +=
                BlockRow(
                    "b:live-a1/live-t1:${c * 100}",
                    "live",
                    RowKind.Prose,
                    "live-t1",
                    c * 100,
                    "Chunk $c at step $step",
                    live = c == extra,
                    open = false,
                    origin = Origin.Streamed,
                    continued = true,
                    continues = c < extra,
                )
        }
        liveRows +=
            BlockRow(
                SURVIVING_KEY,
                "live",
                RowKind.Prose,
                "live-t2",
                0,
                SURVIVING_TEXT,
                live = false,
                open = false,
                origin = Origin.Streamed,
            )
        val allRows = fixture.rows.addAll(liveRows)
        var pos = fixture.positions
        val base = fixture.rows.size
        liveRows.forEachIndexed { idx, row -> pos = pos.put(row.key, base + idx) }
        val allSearch = fixture.search.add(SearchText("work:live", "live-a1/live-tool", "read src/Live$step.kt $QUERY"))
        return TranscriptState(
            revision = step.toLong() + 1L,
            rows = NewestFirst(CountingPersistentList(allRows, rowCounter), countedSettled),
            positions = pos,
            run = RunFacts(busy = true),
            searchText = CountingImmutableList(allSearch, searchCounter),
        )
    }

    private fun countedFeed(feed: TurnFeed, turnCounter: WorkCounter, msgCounter: WorkCounter): TurnFeed {
        val snap = feed.ledger
        val wrapped =
            LedgerSnapshot(
                snap.version,
                CountingList(snap.messages, msgCounter),
                CountingList(snap.turns, turnCounter),
            )
        return feed.copy(ledger = wrapped)
    }

    @Test
    fun `B-CHAT-096 TurnFactsPresenter reading work does not grow with settled history`() {
        val shortCosts = runTurnFacts(SHORT_TURNS, null)
        runTurnFacts(LONG_TURNS, shortCosts)
    }

    private fun runTurnFacts(turns: Int, baseline: LongArray?): LongArray {
        val fixture = settledFixture(turns)
        val keeper = startLiveKeeper(fixture)
        val presenter = TurnFactsPresenter(FixedClock)
        val turnCounter = WorkCounter()
        val msgCounter = WorkCounter()
        // Warm up once.
        presenter.present(countedFeed(keeper.feed.value, turnCounter, msgCounter), LIVE_AT + 10)
        val costs = LongArray(UPDATES)
        for (step in 1..UPDATES) {
            applyLiveStep(keeper, step)
            val feed = countedFeed(keeper.feed.value, turnCounter, msgCounter)
            turnCounter.reset()
            msgCounter.reset()
            val facts = presenter.present(feed, LIVE_AT + 100L + step)
            val workOps = turnCounter.ops + msgCounter.ops
            val liveWork = assertNotNull(facts.work["live"], "live work missing at step $step")
            assertEquals("Live$step.kt", liveWork.steps.single().facts.subject)
            assertNotNull(facts.reading.metadata["u0"], "settled metadata missing at step $step")
            assertEquals(ReplyModelNames.fromId("anthropic/opus-4"), facts.reading.metadata["u0"]?.otherModel)
            costs[step - 1] = workOps
            if (baseline != null) {
                assertTrue(
                    workOps <= baseline[step - 1],
                    "TurnFactsPresenter step $step: $turns turns $workOps > ${baseline[step - 1]} ($SHORT_TURNS)",
                )
            }
        }
        return costs
    }

    @Test
    fun `B-CHAT-096 ChatPresenter filtered rows and footer facts work does not grow with settled history`() {
        val shortCosts = runChatFilteredAndFooters(SHORT_TURNS, null)
        runChatFilteredAndFooters(LONG_TURNS, shortCosts)
    }

    private fun runChatFilteredAndFooters(turns: Int, baseline: LongArray?): LongArray {
        val fixture = settledFixture(turns)
        val keeper = startLiveKeeper(fixture)
        val rowCounter = WorkCounter()
        val searchCounter = WorkCounter()
        val turnCounter = WorkCounter()
        val msgCounter = WorkCounter()
        val countedSettled = CountingPersistentList(fixture.rows, rowCounter)
        val feedFlow = MutableStateFlow(countedFeed(keeper.feed.value, turnCounter, msgCounter))
        val world =
            FeedChatWorld(feedFlow, withdrawn = setOf("prompt:u1"), runtime = "anthropic").apply {
                capabilities.value = ServerCapabilities(promptModelChoice = true, sessionFork = true)
                transcript.value = buildTranscript(fixture, countedSettled, 0, rowCounter, searchCounter)
            }
        val presenter =
            ChatPresenter(
                world,
                RecordingNavigator(),
                Immediate,
                outside = PhoneAgentOutside(),
                clock = FixedClock,
            )
        val snapshots = ArrayList<Pair<Int, ChatUi>>()
        // Warm up once (Timeline closed).
        snapshots += 0 to presenter.current()
        val costs = LongArray(UPDATES)
        for (step in 1..UPDATES) {
            applyLiveStep(keeper, step)
            feedFlow.value = countedFeed(keeper.feed.value, turnCounter, msgCounter)
            world.transcript.value = buildTranscript(fixture, countedSettled, step, rowCounter, searchCounter)
            rowCounter.reset()
            searchCounter.reset()
            turnCounter.reset()
            msgCounter.reset()
            val ui = presenter.current()
            val workOps = rowCounter.ops + searchCounter.ops + turnCounter.ops + msgCounter.ops
            assertFilteredStep(ui, fixture.rows.size, step)
            if (step <= 6) snapshots += step to ui
            costs[step - 1] = workOps
            if (baseline != null) {
                assertTrue(
                    workOps <= baseline[step - 1],
                    "ChatPresenter filtered+footers step $step: $turns turns $workOps > ${baseline[step - 1]}",
                )
            }
        }
        // Prior published snapshots stayed immutable after later growth/shrinkage.
        for ((savedStep, savedUi) in snapshots) {
            val savedExtra = extraChunksFor(savedStep)
            assertEquals(fixture.rows.size - 1 + 4 + savedExtra, savedUi.rows.size)
            assertEquals(liveText(savedStep), (savedUi.rows[1 + savedExtra] as BlockRow).text)
        }
        return costs
    }

    private fun assertFilteredStep(ui: ChatUi, settledSize: Int, step: Int) {
        val extra = extraChunksFor(step)
        val expectedCount = settledSize - 1 + 4 + extra
        assertEquals(expectedCount, ui.rows.size, "filtered row count at step $step")
        assertEquals(SURVIVING_KEY, ui.rows[0].key, "surviving row stays newest at step $step")
        val primary = ui.rows[1 + extra] as BlockRow
        assertEquals(liveText(step), primary.text, "updated live text at step $step")
        if (extra >= 1) assertEquals("b:live-a1/live-t1:100", ui.rows[extra].key)
        if (extra == 2) assertEquals("b:live-a1/live-t1:200", ui.rows[1].key)
        val liveHeadKeys = ui.rows.take(4 + extra).map { it.key }
        if (extra < 1) assertFalse("b:live-a1/live-t1:100" in liveHeadKeys)
        if (extra < 2) assertFalse("b:live-a1/live-t1:200" in liveHeadKeys)
        assertEquals("prompt:u0", ui.rows[expectedCount - 1].key, "settled prompt index shifted cleanly")
        assertEquals("thought:a1/r1", ui.rows[expectedCount - 6].key, "withdrawn prompt omitted")
        assertTrue(ui.limitSwitch.containsKey("u0"), "settled limit offer kept")
        assertTrue(ui.signInTurns.containsKey("u10"), "settled sign-in turn kept")
    }

    @Test
    fun `B-CHAT-096 ChatPresenter Find work does not grow with settled history`() {
        val shortCosts = runChatFind(SHORT_TURNS, null)
        runChatFind(LONG_TURNS, shortCosts)
    }

    private fun runChatFind(turns: Int, baseline: LongArray?): LongArray {
        val fixture = settledFixture(turns)
        val keeper = startLiveKeeper(fixture)
        val rowCounter = WorkCounter()
        val searchCounter = WorkCounter()
        val turnCounter = WorkCounter()
        val msgCounter = WorkCounter()
        val countedSettled = CountingPersistentList(fixture.rows, rowCounter)
        val feedFlow = MutableStateFlow(countedFeed(keeper.feed.value, turnCounter, msgCounter))
        val world =
            FeedChatWorld(feedFlow).apply {
                transcript.value = buildTranscript(fixture, countedSettled, 0, rowCounter, searchCounter)
            }
        val presenter = ChatPresenter(world, RecordingNavigator(), Immediate, clock = FixedClock)
        presenter.find(QUERY)
        // Warm up once with Find open and cursor on the first settled hit (oldest prompt u0).
        val warm = presenter.current()
        assertNotNull(warm.find)
        val expectedHits = (turns / 10) * 3 + 3
        assertEquals(expectedHits, warm.find!!.count)
        val costs = LongArray(UPDATES)
        for (step in 1..UPDATES) {
            applyLiveStep(keeper, step)
            feedFlow.value = countedFeed(keeper.feed.value, turnCounter, msgCounter)
            world.transcript.value = buildTranscript(fixture, countedSettled, step, rowCounter, searchCounter)
            rowCounter.reset()
            searchCounter.reset()
            turnCounter.reset()
            msgCounter.reset()
            val ui = presenter.current()
            val workOps = rowCounter.ops + searchCounter.ops + turnCounter.ops + msgCounter.ops
            val extra = extraChunksFor(step)
            val find = assertNotNull(ui.find)
            assertEquals(expectedHits, find.count, "hit count at step $step")
            assertEquals("prompt:u0", find.currentKey)
            // Displayed index of prompt:u0 shifts with live row growth/shrinkage.
            assertEquals(fixture.rows.size + 4 + extra - 1, find.currentIndex)
            assertEquals(liveText(step), (ui.rows[1 + extra] as BlockRow).text)
            costs[step - 1] = workOps
            if (baseline != null) {
                assertTrue(
                    workOps <= baseline[step - 1],
                    "ChatPresenter Find step $step: $turns turns $workOps > ${baseline[step - 1]} ($SHORT_TURNS)",
                )
            }
        }
        return costs
    }

    @Test
    fun `B-CHAT-096 ChatPresenter Timeline open without query does not grow with settled history`() {
        val shortCosts = runTimeline(SHORT_TURNS, query = "", baseline = null)
        runTimeline(LONG_TURNS, query = "", baseline = shortCosts)
    }

    @Test
    fun `B-CHAT-096 ChatPresenter Timeline open with query does not grow with settled history`() {
        val shortCosts = runTimeline(SHORT_TURNS, query = QUERY, baseline = null)
        runTimeline(LONG_TURNS, query = QUERY, baseline = shortCosts)
    }

    private fun runTimeline(turns: Int, query: String, baseline: LongArray?): LongArray {
        val fixture = settledFixture(turns)
        val keeper = startLiveKeeper(fixture)
        val rowCounter = WorkCounter()
        val searchCounter = WorkCounter()
        val turnCounter = WorkCounter()
        val msgCounter = WorkCounter()
        val countedSettled = CountingPersistentList(fixture.rows, rowCounter)
        val feedFlow = MutableStateFlow(countedFeed(keeper.feed.value, turnCounter, msgCounter))
        val world =
            FeedChatWorld(feedFlow).apply {
                capabilities.value = ServerCapabilities(sessionFork = true)
                transcript.value = buildTranscript(fixture, countedSettled, 0, rowCounter, searchCounter)
            }
        val presenter = ChatPresenter(world, RecordingNavigator(), Immediate, clock = FixedClock)
        presenter.openTimeline()
        if (query.isNotEmpty()) presenter.timelineQuery(query)
        val snapshots = ArrayList<Pair<Int, ChatUi>>()
        // Warm up once.
        snapshots += 0 to presenter.current()
        val costs = LongArray(UPDATES)
        for (step in 1..UPDATES) {
            applyLiveStep(keeper, step)
            feedFlow.value = countedFeed(keeper.feed.value, turnCounter, msgCounter)
            world.transcript.value = buildTranscript(fixture, countedSettled, step, rowCounter, searchCounter)
            rowCounter.reset()
            searchCounter.reset()
            turnCounter.reset()
            msgCounter.reset()
            val ui = presenter.current()
            val workOps = rowCounter.ops + searchCounter.ops + turnCounter.ops + msgCounter.ops
            val timeline = assertNotNull(ui.timeline)
            assertEquals("live-a2", timeline.entries[0].messageId)
            assertEquals("live-a1", timeline.entries[1].messageId)
            val expectedPreview =
                if (query.isEmpty()) liveText(step) else "read src/Live$step.kt $QUERY"
            assertEquals(expectedPreview, timeline.entries[1].preview, "timeline preview at step $step")
            assertEquals("live", timeline.entries[2].messageId)
            assertTrue(timeline.entries[2].forkable)
            if (step <= 6) snapshots += step to ui
            costs[step - 1] = workOps
            if (baseline != null) {
                assertTrue(
                    workOps <= baseline[step - 1],
                    "Timeline(q='$query') step $step: $turns turns $workOps > ${baseline[step - 1]} ($SHORT_TURNS)",
                )
            }
        }
        // Prior published timeline snapshots remain immutable.
        for ((savedStep, savedUi) in snapshots) {
            val savedTimeline = assertNotNull(savedUi.timeline)
            val expectedPreview =
                if (query.isEmpty()) liveText(savedStep) else "read src/Live$savedStep.kt $QUERY"
            assertEquals(expectedPreview, savedTimeline.entries[1].preview)
        }
        return costs
    }

    @Test
    fun `B-CHAT-096 TurnFeedKeeper invalidates settled token on old edits, buffered deltas, reset and reused IDs`() {
        val fixture = settledFixture(5)
        val keeper = startLiveKeeper(fixture)
        val presenter = TurnFactsPresenter(FixedClock)
        val firstToken = assertNotNull(keeper.feed.value.settledLedger?.token)
        assertFactsParity(presenter, keeper.feed.value, LIVE_AT + 10)

        // Newest-turn update keeps the exact settled token.
        applyLiveStep(keeper, 1)
        assertSame(firstToken, keeper.feed.value.settledLedger?.token)
        assertFactsParity(presenter, keeper.feed.value, LIVE_AT + 11)

        // Same-size edit on a settled message invalidates the settled token.
        keeper.event(
            GatewayEvent.PartUpserted(
                Part("t0", "a0", sid, PartType.Text, "text", text = "Answer 0 EDITED $QUERY.", ended = true)
            ),
            LIVE_AT + 12,
        )
        val afterEdit = assertNotNull(keeper.feed.value.settledLedger?.token)
        assertNotSame(firstToken, afterEdit)
        assertFactsParity(presenter, keeper.feed.value, LIVE_AT + 12)

        // Buffered PartDelta on a settled message invalidates when folded into a later live snapshot.
        keeper.event(
            GatewayEvent.PartDelta(SessionId(sid), MessageId("a0"), PartId("t0"), DeltaField.Text, " EXTRA"),
            LIVE_AT + 13,
        )
        applyLiveStep(keeper, 2)
        val afterBuffered = assertNotNull(keeper.feed.value.settledLedger?.token)
        assertNotSame(afterEdit, afterBuffered)
        assertFactsParity(presenter, keeper.feed.value, LIVE_AT + 14)

        // Reset and reload with reused IDs invalidates and keeps full parity.
        keeper.reset(keepShown = false)
        assertNull(keeper.feed.value.settledLedger)
        keeper.history(fixture.messages, newest = true)
        val afterReload = assertNotNull(keeper.feed.value.settledLedger?.token)
        assertNotSame(afterBuffered, afterReload)
        assertFactsParity(presenter, keeper.feed.value, LIVE_AT + 15)
    }

    @Test
    fun `B-CHAT-096 incremental TurnFactsPresenter matches fresh presenter across transitions and cold path`() {
        val fixture = settledFixture(6)
        val keeper = startLiveKeeper(fixture)
        val presenter = TurnFactsPresenter(FixedClock)
        val initialFacts = assertFactsParity(presenter, keeper.feed.value, LIVE_AT + 10)

        // Model switch in live turn + compaction retry transition + busy to idle to stop.
        keeper.event(
            GatewayEvent.PartUpserted(
                Part(
                    "cmp-1",
                    "live-a2",
                    sid,
                    PartType.Compaction,
                    "v2:compaction",
                    toolName = "failed",
                    noticeMetadata = persistentMapOf("kind" to "failed"),
                    ended = true,
                )
            ),
            LIVE_AT + 20,
        )
        assertFactsParity(presenter, keeper.feed.value, LIVE_AT + 20)
        keeper.event(
            GatewayEvent.MessageUpserted(
                MessageInfo(
                    "live-a2",
                    sid,
                    Role.Assistant,
                    providerId = "anthropic",
                    modelId = "opus-4",
                    tokens = Tokens(input = 10_000, output = 1_000),
                    time = MsgTime(LIVE_AT + 4, LIVE_AT + 25),
                    finish = "stop",
                )
            ),
            LIVE_AT + 25,
        )
        keeper.event(GatewayEvent.RunEnded(SessionId(sid), RunOutcome.Interrupted(InterruptReason.User)), LIVE_AT + 26)
        keeper.stoppedByPerson(true)
        assertFactsParity(presenter, keeper.feed.value, LIVE_AT + 26)

        // New prompt settles prior turn; older-page prepend changes history; cold path without settledLedger.
        keeper.event(
            GatewayEvent.MessageUpserted(MessageInfo("u-next", sid, Role.User, time = MsgTime(LIVE_AT + 30, null))),
            LIVE_AT + 30,
        )
        keeper.event(
            GatewayEvent.PartUpserted(
                Part("q-next", "u-next", sid, PartType.Text, "text", text = "Follow-up", ended = true)
            ),
            LIVE_AT + 30,
        )
        assertFactsParity(presenter, keeper.feed.value, LIVE_AT + 30)
        keeper.history(
            listOf(
                MessageWithParts(
                    MessageInfo("u-old", sid, Role.User, time = MsgTime(100L, null)),
                    listOf(Part("q-old", "u-old", sid, PartType.Text, "text", text = "Earlier", ended = true))
                        .toImmutableList(),
                )
            ),
            newest = false,
        )
        assertFactsParity(presenter, keeper.feed.value, LIVE_AT + 35)
        // Cold path (unproven feed with settledLedger = null) matches fresh presenter.
        assertFactsParity(presenter, keeper.feed.value.copy(settledLedger = null), LIVE_AT + 36)
        // Earlier snapshot stayed immutable.
        assertEquals("Live0.kt", initialFacts.work["live"]?.steps?.single()?.facts?.subject)
    }

    @Test
    fun `B-CHAT-096 incremental ChatPresenter and Timeline match fresh presenter across edge cases and cold path`() {
        val fixture = settledFixture(8)
        val keeper = startLiveKeeper(fixture)
        val feedFlow = MutableStateFlow(keeper.feed.value)
        val world =
            FeedChatWorld(feedFlow, withdrawn = setOf("prompt:u1"), runtime = "anthropic").apply {
                capabilities.value = ServerCapabilities(promptModelChoice = true, sessionFork = true)
                transcript.value = buildTranscript(fixture, fixture.rows, 0, WorkCounter(), WorkCounter())
            }
        val presenter =
            ChatPresenter(
                world,
                RecordingNavigator(),
                Immediate,
                outside = PhoneAgentOutside(),
                clock = FixedClock,
            )
        presenter.openTimeline()
        presenter.find(QUERY)
        val beforeUi = assertChatParity(presenter, world, feedFlow.value, QUERY, "")

        // Query change on Timeline, duplicate folded hits, vanished target, and fork capability flip.
        presenter.timelineQuery(QUERY)
        assertChatParity(presenter, world, feedFlow.value, QUERY, QUERY)
        presenter.timelineSelect("live-a1", fork = false)
        assertEquals(world.transcript.value.indexOf("work:live"), presenter.current().arrival?.landOnIndex)
        presenter.openTimeline()
        presenter.timelineQuery(QUERY)
        world.capabilities.value = ServerCapabilities(promptModelChoice = true, sessionFork = false)
        assertChatParity(presenter, world, feedFlow.value, QUERY, QUERY)

        // Add vanished ledger message (no rows, no searchText) + offline fallback + plain row list cold path.
        keeper.event(
            GatewayEvent.MessageUpserted(
                MessageInfo("vanished", sid, Role.Assistant, time = MsgTime(LIVE_AT + 50, LIVE_AT + 51))
            ),
            LIVE_AT + 50,
        )
        feedFlow.value = keeper.feed.value
        assertChatParity(presenter, world, feedFlow.value, QUERY, QUERY)
        world.load.value = ChatLoad.Failed(Failure.Unknown())
        assertChatParity(presenter, world, feedFlow.value, QUERY, QUERY)
        world.load.value = ChatLoad.Live
        val plain = world.transcript.value.let { t -> t.copy(rows = t.rows.toPersistentList()) }
        world.transcript.value = plain
        feedFlow.value = keeper.feed.value.copy(settledLedger = null)
        assertChatParity(presenter, world, feedFlow.value, QUERY, QUERY)
        // Earlier published snapshot stayed immutable.
        assertEquals("", beforeUi.timeline?.query)
        assertNotEquals(beforeUi.timeline?.entries?.size, presenter.current().timeline?.entries?.size)
    }

    private fun assertFactsParity(
        incremental: TurnFactsPresenter,
        feed: TurnFeed,
        nowMs: Long,
    ): io.github.eslamasabry.oc.feature.chat.presentation.TurnFactsUi {
        val actual = incremental.present(feed, nowMs)
        val expected = TurnFactsPresenter(FixedClock).present(feed.copy(settledLedger = null), nowMs)
        assertEquals(expected.reading, actual.reading, "reading parity")
        assertEquals(expected.work, actual.work, "work parity")
        assertEquals(expected.results, actual.results, "results parity")
        assertEquals(expected.background, actual.background, "background parity")
        assertEquals(expected.tasks, actual.tasks, "tasks parity")
        assertEquals(expected.context, actual.context, "context parity")
        return actual
    }

    private fun assertChatParity(
        incremental: ChatPresenter,
        world: FeedChatWorld,
        feed: TurnFeed,
        findQuery: String?,
        timelineQuery: String?,
    ): ChatUi {
        val actual = incremental.current()
        val freshWorld =
            FeedChatWorld(
                    MutableStateFlow(feed.copy(settledLedger = null)),
                    withdrawn = world.withdrawnPrompts(),
                    runtime = world.runtimeId(),
                )
                .apply {
                    capabilities.value = world.capabilities.value
                    load.value = world.load.value
                    transcript.value = world.transcript.value
                }
        val fresh =
            ChatPresenter(
                freshWorld,
                RecordingNavigator(),
                Immediate,
                outside = PhoneAgentOutside(),
                clock = FixedClock,
            )
        if (findQuery != null) fresh.find(findQuery)
        if (timelineQuery != null) {
            fresh.openTimeline()
            if (timelineQuery.isNotEmpty()) fresh.timelineQuery(timelineQuery)
        }
        val expected = fresh.current()
        assertEquals(expected.rows, actual.rows, "rows parity")
        assertEquals(expected.limitSwitch, actual.limitSwitch, "limitSwitch parity")
        assertEquals(expected.setUpReplies, actual.setUpReplies, "setUpReplies parity")
        assertEquals(expected.signInTurns, actual.signInTurns, "signInTurns parity")
        assertEquals(expected.find, actual.find, "find parity")
        assertEquals(expected.timeline, actual.timeline, "timeline parity")
        return actual
    }

    private companion object {
        const val SHORT_TURNS = 20
        const val LONG_TURNS = 1_000
        const val UPDATES = 120
        const val LIVE_AT = 1_000_000L
        const val QUERY = "needle"
        const val SURVIVING_KEY = "b:live-a2/live-t2:0"
        const val SURVIVING_TEXT = "Surviving tail with needle"
        const val LIMIT_ERROR =
            "AI_APICallError: Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model " +
                "requests per day. (429)"
        const val SIGN_IN_ERROR = "OAuth session expired and could not be refreshed"
    }
}
