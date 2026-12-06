package io.github.eslamasabry.oc.feature.chat.presentation

import io.github.eslamasabry.oc.core.domain.events.RunOutcome
import io.github.eslamasabry.oc.core.model.transcript.MessageInfo
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.core.model.transcript.Tokens
import io.github.eslamasabry.oc.core.model.transcript.ToolStatus
import io.github.eslamasabry.oc.engine.transcript.ledger.LedgerSnapshot
import io.github.eslamasabry.oc.engine.transcript.ledger.LedgerTurn
import io.github.eslamasabry.oc.engine.transcript.ledger.StepState
import io.github.eslamasabry.oc.engine.transcript.ledger.TurnStep
import io.github.eslamasabry.oc.engine.transcript.ledger.TurnWork
import io.github.eslamasabry.oc.engine.transcript.ledger.TurnWorkCache
import io.github.eslamasabry.oc.engine.transcript.ledger.WorkLineState
import io.github.eslamasabry.oc.engine.transcript.ledger.factTicks
import io.github.eslamasabry.oc.engine.transcript.ledger.turnWork
import io.github.eslamasabry.oc.engine.transcript.turnfacts.BackgroundTask
import io.github.eslamasabry.oc.engine.transcript.turnfacts.ChangedFile
import io.github.eslamasabry.oc.engine.transcript.turnfacts.CommandFact
import io.github.eslamasabry.oc.engine.transcript.turnfacts.ContextBreakdownKind
import io.github.eslamasabry.oc.engine.transcript.turnfacts.ContextBreakdownSegment
import io.github.eslamasabry.oc.engine.transcript.turnfacts.ContextLevel
import io.github.eslamasabry.oc.engine.transcript.turnfacts.ContextSheetFacts
import io.github.eslamasabry.oc.engine.transcript.turnfacts.ReplyTiming
import io.github.eslamasabry.oc.engine.transcript.turnfacts.RetryBannerFacts
import io.github.eslamasabry.oc.engine.transcript.turnfacts.RunNote
import io.github.eslamasabry.oc.engine.transcript.turnfacts.RunOutcomeKind
import io.github.eslamasabry.oc.engine.transcript.turnfacts.TurnStallEvidence
import io.github.eslamasabry.oc.engine.transcript.turnfacts.TurnStallNotice
import io.github.eslamasabry.oc.engine.transcript.turnfacts.TurnStallTracker
import io.github.eslamasabry.oc.engine.transcript.turnfacts.backgroundTaskBelieved
import io.github.eslamasabry.oc.engine.transcript.turnfacts.backgroundTaskEnded
import io.github.eslamasabry.oc.engine.transcript.turnfacts.backgroundTaskStarted
import io.github.eslamasabry.oc.engine.transcript.turnfacts.contextFraction
import io.github.eslamasabry.oc.engine.transcript.turnfacts.contextLevel
import io.github.eslamasabry.oc.engine.transcript.turnfacts.contextPercent
import io.github.eslamasabry.oc.engine.transcript.turnfacts.contextReading
import io.github.eslamasabry.oc.engine.transcript.turnfacts.contextSheetFacts
import io.github.eslamasabry.oc.engine.transcript.turnfacts.editedFileStats
import io.github.eslamasabry.oc.engine.transcript.turnfacts.isCompactionLineLive
import io.github.eslamasabry.oc.engine.transcript.turnfacts.retryBannerFacts
import io.github.eslamasabry.oc.engine.transcript.turnfacts.runResult
import io.github.eslamasabry.oc.engine.transcript.turnfacts.runningBackgroundTasks
import io.github.eslamasabry.oc.feature.chat.tasks.presentation.ChatTaskList
import io.github.eslamasabry.oc.feature.chat.tasks.presentation.latestChatTasks
import io.github.eslamasabry.oc.feature.chat.world.ChatLink
import io.github.eslamasabry.oc.feature.chat.world.SettledLedger
import io.github.eslamasabry.oc.feature.chat.world.TurnFeed
import io.github.eslamasabry.oc.feature.chat.world.validSettledLedger
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.time.Clock
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.mutate
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What a finished turn did (B-CHAT-068/100/101): changed files with counts, commands with exit
 * codes, and timing.
 */
public data class TurnResultUi(
    val outcome: RunOutcomeKind,
    val files: List<ChangedFile>,
    val commands: List<CommandFact>,
    val notes: Set<RunNote>,
    /** B-CHAT-092: how long the reply took in the app; null when it was not timed here. */
    val timing: ReplyTiming?,
)

/** The context ring and its sheet (B-CHAT-019/057/102). */
public data class ContextUi(
    val percent: Int,
    val level: ContextLevel,
    val sheet: ContextSheetFacts,
    val compacting: Boolean,
)

/**
 * What the live line says instead of "Working…" (no new bar: it folds into the line that is already
 * there).
 */
public sealed interface LiveNoticeUi {
    /** B-CHAT-016: the server retries; rate limit only when it is one, the attempt, a countdown. */
    public data class Retry(val facts: RetryBannerFacts) : LiveNoticeUi

    /** B-CHAT-118: the turn went silent and the app checked why. */
    public data class Stall(val notice: TurnStallNotice) : LiveNoticeUi

    /** B-CHAT-116: the conversation is being shortened right now. */
    public data object Compacting : LiveNoticeUi

    /**
     * S28 story 14: a foreground command has run past [StuckCommandRules.STUCK_AFTER_MS]; [command] is its short
     * name (null when the call names none), [runningMs] how long it has run.
     */
    public data class StuckCommand(val command: String?, val runningMs: Long) : LiveNoticeUi

    /**
     * Phase 0 (first reply): a read, search, fetch or pending call has waited [waitedMs] (3 minutes or more) with no
     * word from it. [toolName] is the server's name for it; the line says "Still waiting for <tool>" with Stop.
     */
    public data class ToolWait(val toolName: String, val waitedMs: Long) : LiveNoticeUi
}

/**
 * Everything the transcript shows beside the engine's rows, keyed by turn id (CHAT-TRANSCRIPT).
 * Side tables only: a change here never copies the transcript rows.
 */
public data class TurnFactsUi(
    val work: Map<String, TurnWork> = emptyMap(),
    val results: Map<String, TurnResultUi> = emptyMap(),
    val context: ContextUi? = null,
    val live: LiveNoticeUi? = null,
    /** B-CHAT-007/008: background commands still running, oldest first. */
    val background: List<BackgroundTask> = emptyList(),
    /** The presenter's live clock, read only where a time label is drawn. */
    val clock: FactsClock = FactsClock.Still,
    val reading: TranscriptReadingUi = TranscriptReadingUi(),
    val tasks: ChatTaskList? = null,
    val runStartedAtMs: Long? = null,
) {
    public companion object {
        public val Empty: TurnFactsUi = TurnFactsUi()
    }
}

/**
 * Turns the [TurnFeed] into [TurnFactsUi] (CHAT-TRANSCRIPT). Pure except for [Clock] and the stall
 * tracker it keeps: [present] is called with the time; [states] ticks once a second only while
 * something counts (a run, a retry countdown, background work), so an idle conversation costs
 * nothing.
 */
public class TurnFactsPresenter(private val clock: Clock) {
    private val factsClock = FactsClock()
    private val stall = TurnStallTracker()
    private val workCache = TurnWorkCache()
    private val incremental = IncrementalFactsSupport(workCache)
    private var lastProgress: Long? = null
    private var readingSnapshot: LedgerSnapshot? = null
    private var readingBusy = false
    private var readingOutcome: RunOutcome? = null
    private var readingIdleSaid = false
    private var readingStoppedByPerson = false
    private var reading = TranscriptReadingUi()
    private var sessionKey = "turn"
    private var lastLink: ChatLink? = null

    /**
     * Every tool call this page has shown a request card for (B-CHAT-117): a step the run ended on before the person
     * answered says so, even after its card left. After the page is rebuilt nothing is known, and the step reads only
     * what the app can tell.
     */
    private val askedCalls = HashSet<String>()

    /**
     * Raw ids of sub-agents still working or waiting on the person (B-CHAT-117): their delegated steps stay live after
     * this conversation's turn ends. [states] keeps it current; [present] reads it.
     */
    public var liveChildren: Set<String> = emptySet()

    /**
     * [work] is where the facts are worked out (the connection's own context, never the main thread). A streamed text
     * delta moves only [TurnFeed.lastProgressAtMs]; the facts do not read it except to time the stall, which they do
     * at each tick and at each real change, so a delta alone recomputes nothing.
     */
    public fun states(
        feed: Flow<TurnFeed>,
        waiting: Flow<Boolean>,
        scope: CoroutineScope,
        started: SharingStarted,
        work: CoroutineContext = EmptyCoroutineContext,
        declined: Flow<Set<String>> = flowOf(emptySet()),
        waitingCalls: Flow<Set<String>> = flowOf(emptySet()),
        liveChildren: Flow<Set<String>> = flowOf(emptySet()),
    ): StateFlow<TurnFactsUi> {
        val progress = MutableStateFlow<Long?>(null)
        val core =
            feed
                .onEach { progress.value = it.lastProgressAtMs }
                .distinctUntilChanged(::sameApartFromProgress)
        val ticks = factTicks(clock, core.map { ticking(it) }, TICK_MS)
        val calls = combine(declined, waitingCalls, liveChildren) { d, w, c -> StepCalls(d, w, c) }
        return combine(core, waiting, ticks, calls) { f, w, now, c ->
                val newest = progress.value
                this.liveChildren = c.liveChildren
                val fed = if (f.lastProgressAtMs == newest) f else f.copy(lastProgressAtMs = newest)
                present(fed, now, w, c.declined, c.waiting)
            }
            .flowOn(work)
            .stateIn(scope, started, TurnFactsUi.Empty)
    }

    /**
     * Whether the clock must tick: a run, a retry countdown, or background work still believed
     * running after its turn ended (B-CHAT-007: its elapsed time keeps counting and the six-hour
     * cutoff applies in a quiet chat). B-CHAT-312: a command a turn left running counts too.
     */
    internal fun ticking(f: TurnFeed): Boolean {
        if (f.busy || f.retry != null) return true
        val nowMs = clock.now().toEpochMilliseconds()
        val outcome = StoppedSteps.outcomeBesidesRefusal(f.lastOutcome, f.ledger.turns.lastOrNull(), false)
        val work = LeftRunningCommands.work(f.ledger, outcome is RunOutcome.Interrupted, nowMs)
        return runningBackgroundTasks(f.ledger.messages, nowMs).isNotEmpty() ||
            LeftRunningCommands.tasks(f.ledger.messages, work, nowMs).isNotEmpty()
    }

    /**
     * The facts at [nowMs]. [waitingForYou]: a request card waits for the person (no stall, no
     * spinner). [declinedCalls]: tool call ids the person has just denied; their steps read declined at once (the
     * server's own result replaces this when it arrives).
     */
    public fun present(
        feed: TurnFeed,
        nowMs: Long,
        waitingForYou: Boolean = false,
        declinedCalls: Set<String> = emptySet(),
        waitingCalls: Set<String> = emptySet(),
    ): TurnFactsUi {
        factsClock.set(nowMs)
        askedCalls += waitingCalls
        val settled = feed.validSettledLedger()
        if (settled != null) {
            val req = PresentRequest(feed, nowMs, waitingForYou, declinedCalls, waitingCalls)
            return presentIncremental(settled, req)
        }
        incremental.clear()
        return presentFull(feed, nowMs, waitingForYou, declinedCalls, waitingCalls)
    }

    private fun presentFull(
        feed: TurnFeed,
        nowMs: Long,
        waitingForYou: Boolean,
        declinedCalls: Set<String>,
        waitingCalls: Set<String>,
    ): TurnFactsUi {
        val snapshot = feed.ledger
        // W4: a run the person's refusal ended is not a stop, nor a server restart (OC2 reports it as "shutdown").
        val outcome = StoppedSteps.outcomeBesidesRefusal(feed.lastOutcome, snapshot.turns.lastOrNull(), feed.busy)
        // B8: a reply waiting on the person (a request card) is never cut off, whatever the status said.
        val idleSaid = feed.idleSaid && !waitingForYou
        updateReading(ReadingInput(snapshot, feed, outcome, idleSaid, null, null))
        val stopped = outcome is RunOutcome.Interrupted
        // P-102: a step the stop ended reads Stopped, not Failed, live and after a relaunch.
        val work =
            turnWork(
                    snapshot,
                    feed.busy,
                    stopped = stopped,
                    waitingForYou = waitingForYou,
                    declinedCalls = declinedCalls,
                    waitingCalls = waitingCalls,
                    askedCalls = askedCalls.toSet(),
                    liveChildren = liveChildren,
                    cache = workCache,
                )
                .let { LeftRunningCommands.settle(it, snapshot.messages, nowMs) }
                .mapValues { withOwnClock(it.value, nowMs, feed.waits) }
        if (seenRunning.isNotEmpty()) {
            seenRunning.keys.retainAll(work.values.flatMap { w -> w.steps.map { it.partId } }.toSet())
        }
        val results = HashMap<String, TurnResultUi>()
        for ((index, turn) in snapshot.turns.withIndex()) {
            val newest = index == snapshot.turns.lastIndex
            if (newest && feed.busy) continue
            result(turn, feed.timings[turn.turnId], work[turn.turnId])?.let { results[turn.turnId] = it }
        }
        val compacting =
            feed.busy && snapshot.messages.lastOrNull()?.parts?.any(::isCompactionLineLive) == true
        val liveInput = LiveNoticeInput(feed, nowMs, waitingForYou, work, compacting, work.values.lastOrNull())
        return TurnFactsUi(
            work = work,
            results = results,
            context = context(feed, compacting),
            live = live(liveInput),
            background =
                runningBackgroundTasks(snapshot.messages, nowMs) +
                    LeftRunningCommands.tasks(snapshot.messages, work, nowMs, busy = feed.busy),
            clock = factsClock,
            reading = reading,
            tasks = latestChatTasks(snapshot.messages),
            runStartedAtMs = feed.runStartedAtMs,
        )
    }

    private fun presentIncremental(settled: SettledLedger, req: PresentRequest): TurnFactsUi {
        val feed = req.feed
        val snapshot = feed.ledger
        val cache = incremental.cacheFor(settled, snapshot)
        val newestTurn = snapshot.turns[snapshot.turns.lastIndex]
        val slice = SettledSlice(settled, snapshot, newestTurn)
        val outcome = StoppedSteps.outcomeBesidesRefusal(feed.lastOutcome, newestTurn, feed.busy)
        val idleSaid = feed.idleSaid && !req.waitingForYou
        updateReading(ReadingInput(snapshot, feed, outcome, idleSaid, cache.reading, newestTurn))
        val stopped = outcome is RunOutcome.Interrupted
        val asked = askedCalls.toSet()
        val newestWork =
            incremental.work(cache, slice, req, WorkInputs(stopped, asked, liveChildren), ::withOwnClock)
        val work =
            if (newestWork != null) cache.finalWork.put(newestTurn.turnId, newestWork)
            else cache.finalWork.remove(newestTurn.turnId)
        incremental.retainSeenRunning(seenRunning, cache, newestWork)
        val results = incremental.results(cache, slice, newestWork, feed, ::result)
        val compacting =
            feed.busy && newestTurn.messages.lastOrNull()?.parts?.any(::isCompactionLineLive) == true
        val lastWork = newestWork ?: cache.lastSettledWorkTurnId?.let { cache.finalWork[it] }
        val liveInput = LiveNoticeInput(feed, req.nowMs, req.waitingForYou, work, compacting, lastWork)
        return TurnFactsUi(
            work = work,
            results = results,
            context = incremental.context(cache, slice, feed, compacting),
            live = live(liveInput),
            background = incremental.background(cache, newestTurn, newestWork, req.nowMs, feed.busy),
            clock = factsClock,
            reading = reading,
            tasks =
                if (SettledFactsHelpers.hasTodoTool(newestTurn.messages)) latestChatTasks(newestTurn.messages)
                else cache.latestTasks,
            runStartedAtMs = feed.runStartedAtMs,
        )
    }

    private fun updateReading(input: ReadingInput) {
        val snapshot = input.snapshot
        val feed = input.feed
        val coreChanged =
            readingSnapshot !== snapshot || readingBusy != feed.busy || readingOutcome != input.outcome
        val stopChanged =
            readingIdleSaid != input.idleSaid || readingStoppedByPerson != feed.stoppedByPerson
        if (!coreChanged && !stopChanged) return
        val base =
            if (input.settledReading != null && input.newestTurn != null) {
                TranscriptReadingBuilder.combine(
                    input.settledReading,
                    input.newestTurn,
                    feed.busy,
                    input.outcome,
                    input.idleSaid,
                )
            } else {
                transcriptReading(snapshot, feed.busy, input.outcome, input.idleSaid)
            }
        reading = withPersonStop(base, snapshot, feed.busy, feed.stoppedByPerson)
        readingSnapshot = snapshot
        readingBusy = feed.busy
        readingOutcome = input.outcome
        readingIdleSaid = input.idleSaid
        readingStoppedByPerson = feed.stoppedByPerson
    }

    private fun result(turn: LedgerTurn, timing: ReplyTiming?, work: TurnWork?): TurnResultUi? {
        val run = runResult(turn.messages, historyComplete = turn.turnId != "head") ?: return null
        return TurnResultUi(
            outcome = run.outcome.kind,
            files = editedFileStats(turn.messages),
            commands = StoppedSteps.ranCommands(run.commands, work),
            notes = run.notes,
            timing = timing,
        )
    }

    private fun context(feed: TurnFeed, compacting: Boolean): ContextUi? {
        if (feed.windows.isEmpty()) return null
        val reading =
            contextReading(feed.ledger.messages) { provider, model ->
                feed.windows[TurnFeed.windowKey(provider, model)]
            } ?: return null
        val fraction = reading.fraction
        return ContextUi(
            percent = contextPercent(fraction),
            level = contextLevel(fraction),
            sheet = contextSheetFacts(feed.ledger.messages, reading.limit),
            compacting = compacting,
        )
    }

    private fun live(input: LiveNoticeInput): LiveNoticeUi? {
        val feed = input.feed
        val nowMs = input.nowMs
        if (!feed.busy) {
            stall.finish(sessionKey)
            lastProgress = null
            lastLink = null
            return null
        }
        feed.retry?.let { r ->
            return LiveNoticeUi.Retry(retryBannerFacts(r.attempt, r.nextAtMs, r.tag, nowMs))
        }
        if (input.compacting) return LiveNoticeUi.Compacting
        StuckCommandRules.of(input.work, nowMs)?.let { return it }
        io.github.eslamasabry.oc.engine.transcript.turnfacts.ToolWaitStallRules.of(input.work, nowMs)?.let {
            return LiveNoticeUi.ToolWait(it.toolName, it.waitedMs)
        }
        // B-CHAT-118: silence per turn, reset by progress, suppressed while a request waits or a
        // step runs.
        stall.begin(sessionKey, feed.runStartedAtMs ?: nowMs)
        // A changed connection makes the last diagnosis stale (Flutter invalidates evidence on
        // transport changes):
        // check again without counting it as progress.
        if (lastLink != null && lastLink != feed.link) stall.invalidateEvidence(sessionKey)
        lastLink = feed.link
        val progress = feed.lastProgressAtMs
        if (progress != null && progress != lastProgress) {
            lastProgress = progress
            stall.noteProgress(sessionKey, progress)
        }
        stall.setWaiting(sessionKey, input.waiting, nowMs)
        val toolRunning = input.lastWork?.steps?.any { it.state == StepState.Running } == true
        stall.setToolRunning(sessionKey, toolRunning, nowMs)
        stall.takeProbe(sessionKey, nowMs)?.let { probe ->
            // The probe: the conversation's own event stream. Live = the server answers (model
            // slow); anything else
            // is a lost or unconfirmed connection. Helper facts belong to the built-in runtime and
            // stay unknown here.
            val connected = feed.link == ChatLink.Live
            stall.completeProbe(
                probe,
                TurnStallEvidence(transportConnected = connected, endpointReachable = connected),
                nowMs,
            )
        }
        return stall.diagnosisFor(sessionKey)?.let { LiveNoticeUi.Stall(it.notice) }
    }

    /**
     * Issue 147: a running step's own clock. A server that reports no start time for a call (the phone agents' helper)
     * still gets a time on its row: from the first moment the step was seen running, not counting a wait for the
     * person's decision (the clock starts when that wait ends).
     */
    private val seenRunning = HashMap<String, Long>()

    private fun withOwnClock(w: TurnWork, nowMs: Long, waits: List<Pair<Long, Long>>): TurnWork {
        if (w.state == WorkLineState.WaitingForYou) return w
        fun stamp(step: TurnStep): TurnStep {
            if (step.state != StepState.Running) return step
            val start = step.startedAtMs ?: seenRunning.getOrPut(step.partId) { nowMs }
            return step.copy(startedAtMs = stepClockStart(start, waits))
        }
        val steps = w.steps.map(::stamp)
        val now = w.now?.let { n -> steps.firstOrNull { it.partId == n.partId } ?: n }
        return if (steps == w.steps) w else w.copy(steps = steps, now = now)
    }

    private companion object {
        const val TICK_MS = 1_000L
    }
}

/** Two feeds that differ only in when progress last arrived: the facts are the same until the next tick. */
internal fun sameApartFromProgress(a: TurnFeed, b: TurnFeed): Boolean =
    a.ledger === b.ledger &&
        a.busy == b.busy &&
        a.runStartedAtMs == b.runStartedAtMs &&
        a.retry == b.retry &&
        a.waits == b.waits &&
        a.lastOutcome == b.lastOutcome &&
        a.link == b.link &&
        a.windows == b.windows &&
        a.timings == b.timings &&
        a.idleSaid == b.idleSaid

/** Whether the work line of [work] opens by itself (Dart `KitWorkLine.opensByDefault`). */
internal fun TurnWork.opensByDefault(): Boolean = state == WorkLineState.EndedFailed

/**
 * Where a running step's own clock starts: its start, moved on by the time the person was being asked inside it. A
 * command is shown as started when the server marked it running (before the permission card), but it runs only after
 * the decision; the wait is not its time (issue 147, F-033).
 */
internal fun stepClockStart(startMs: Long, waits: List<Pair<Long, Long>>): Long {
    var waited = 0L
    for ((asked, answered) in waits) {
        val from = maxOf(asked, startMs)
        if (answered > from) waited += answered - from
    }
    return startMs + waited
}

/** What the request cards and the sub-agents tell the steps, read together. */
private data class StepCalls(val declined: Set<String>, val waiting: Set<String>, val liveChildren: Set<String>)

private class PresentRequest(
    val feed: TurnFeed,
    val nowMs: Long,
    val waitingForYou: Boolean,
    val declinedCalls: Set<String>,
    val waitingCalls: Set<String>,
)

private class SettledSlice(
    val settled: SettledLedger,
    val snapshot: LedgerSnapshot,
    val newestTurn: LedgerTurn,
)

private class ReadingInput(
    val snapshot: LedgerSnapshot,
    val feed: TurnFeed,
    val outcome: RunOutcome?,
    val idleSaid: Boolean,
    val settledReading: SettledTranscriptReading?,
    val newestTurn: LedgerTurn?,
)

private class SettledBgTasks(
    val open: List<BackgroundTask>,
    val endedCalls: Set<String>,
    val endedTasks: Set<String>,
)

private class LiveNoticeInput(
    val feed: TurnFeed,
    val nowMs: Long,
    val waiting: Boolean,
    val work: Map<String, TurnWork>,
    val compacting: Boolean,
    val lastWork: TurnWork?,
)

private data class SettledWorkKey(
    val busy: Boolean,
    val waitingForYou: Boolean,
    val declinedCalls: Set<String>,
    val waitingCalls: Set<String>,
    val askedCalls: Set<String>,
    val liveChildren: Set<String>,
)

/** Per-settled-prefix cache for [TurnFactsPresenter], keyed on [SettledLedger.token]. */
private class SettledFactsCache(
    val token: Any,
    val reading: SettledTranscriptReading,
    val bg: SettledBgTasks,
    val latestTasks: ChatTaskList?,
    val stepStarts: Map<String, Long>,
) {
    var workKey: SettledWorkKey? = null
    var baseWork: PersistentMap<String, TurnWork> = persistentMapOf()
    var finalWork: PersistentMap<String, TurnWork> = persistentMapOf()
    var leftRunningTurnIds: Set<String> = emptySet()
    var dynamicTurnIds: Set<String> = emptySet()
    var settledLeftRunningMessages: List<MessageWithParts> = emptyList()
    var lastSettledWorkTurnId: String? = null
    var settledWorkNowMs: Long = Long.MIN_VALUE
    var settledWorkWaits: List<Pair<Long, Long>> = emptyList()
    var resultsWork: PersistentMap<String, TurnWork>? = null
    var resultsTimings: Map<String, ReplyTiming>? = null
    var results: PersistentMap<String, TurnResultUi> = persistentMapOf()
    var contextWindows: Map<String, Long>? = null
    var contextBase: SettledContextBase? = null

    fun updateSettledWork(
        full: Map<String, TurnWork>,
        snapshot: LedgerSnapshot,
        settled: SettledLedger,
        key: SettledWorkKey,
    ) {
        val base = LinkedHashMap<String, TurnWork>()
        val leftIds = HashSet<String>()
        val dynamicIds = HashSet<String>()
        var lastId: String? = null
        val newestId = settled.newestTurnId
        for ((turnId, w) in full) {
            if (turnId == newestId) continue
            val settledW = StoppedSteps.settle(w)
            base[turnId] = settledW
            lastId = turnId
            val hasLeft =
                settledW.state != WorkLineState.Stopped &&
                    settledW.steps.any { it.state == StepState.Stopped && SettledFactsHelpers.isBackgroundStep(it) }
            if (hasLeft) {
                leftIds += turnId
                dynamicIds += turnId
            } else if (settledW.steps.any { it.state == StepState.Running }) {
                dynamicIds += turnId
            }
        }
        val leftMsgs =
            if (leftIds.isEmpty()) emptyList()
            else {
                val out = ArrayList<MessageWithParts>()
                for (i in 0 until settled.settledTurnCount) {
                    val turn = snapshot.turns[i]
                    if (turn.turnId in leftIds) out += turn.messages
                }
                out
            }
        workKey = key
        baseWork = base.toPersistentMap()
        finalWork = baseWork
        leftRunningTurnIds = leftIds
        dynamicTurnIds = dynamicIds
        settledLeftRunningMessages = leftMsgs
        lastSettledWorkTurnId = lastId
    }

    companion object {
        fun build(settled: SettledLedger, snapshot: LedgerSnapshot): SettledFactsCache {
            val reading =
                TranscriptReadingBuilder.buildSettled(settled.token, snapshot.turns, settled.settledTurnCount)
            val acc = SettledScanAcc()
            for (i in 0 until settled.settledMessageCount) observeSettledMessage(snapshot.messages[i], acc)
            val openBg =
                acc.started.values.filter { task ->
                    task.callId !in acc.endedCalls && !(task.taskId != null && task.taskId in acc.endedTasks)
                }
            return SettledFactsCache(
                token = settled.token,
                reading = reading,
                bg = SettledBgTasks(openBg, acc.endedCalls, acc.endedTasks),
                latestTasks = acc.latestTodoMsg?.let { latestChatTasks(listOf(it)) },
                stepStarts = acc.stepStarts,
            )
        }

        private fun observeSettledMessage(msg: MessageWithParts, acc: SettledScanAcc) {
            val created = msg.info.time?.createdMs
            for (part in msg.parts) {
                val bgStart = backgroundTaskStarted(msg, part)
                if (bgStart != null) {
                    acc.started[bgStart.callId] = bgStart
                } else {
                    backgroundTaskEnded(part)?.let { end ->
                        end.callId?.let(acc.endedCalls::add)
                        end.taskId?.let(acc.endedTasks::add)
                    }
                }
                if (created != null && SettledFactsHelpers.isBackgroundPart(part)) acc.stepStarts[part.id] = created
                if (msg.info.role == Role.Assistant && SettledFactsHelpers.isTodoPart(part)) acc.latestTodoMsg = msg
            }
        }
    }
}

private class SettledScanAcc {
    val started = LinkedHashMap<String, BackgroundTask>()
    val endedCalls = HashSet<String>()
    val endedTasks = HashSet<String>()
    val stepStarts = HashMap<String, Long>()
    var latestTodoMsg: MessageWithParts? = null
}

private class WorkInputs(
    val stopped: Boolean,
    val askedCalls: Set<String>,
    val liveChildren: Set<String>,
)

private class IncrementalFactsSupport(private val workCache: TurnWorkCache) {
    private val newestWorkCache = TurnWorkCache()
    private var settledCache: SettledFactsCache? = null

    fun clear() {
        settledCache = null
    }

    fun cacheFor(settled: SettledLedger, snapshot: LedgerSnapshot): SettledFactsCache =
        settledCache?.takeIf { it.token === settled.token }
            ?: SettledFactsCache.build(settled, snapshot).also { settledCache = it }

    fun work(
        cache: SettledFactsCache,
        slice: SettledSlice,
        req: PresentRequest,
        inputs: WorkInputs,
        clockWork: (TurnWork, Long, List<Pair<Long, Long>>) -> TurnWork,
    ): TurnWork? {
        val feed = req.feed
        val snapshot = slice.snapshot
        val newestTurn = slice.newestTurn
        val key =
            SettledWorkKey(
                feed.busy,
                req.waitingForYou,
                req.declinedCalls,
                req.waitingCalls,
                inputs.askedCalls,
                inputs.liveChildren,
            )
        val canSlice =
            slice.settled.settledTurnCount == 0 ||
                SettledFactsHelpers.isSettlePrompt(newestTurn.messages.firstOrNull())
        val newestRaw =
            if (cache.workKey != key || !canSlice) {
                val full = computeTurnWork(snapshot, req, inputs, workCache)
                cache.updateSettledWork(full, snapshot, slice.settled, key)
                refreshDynamic(cache, req.nowMs, feed.waits, force = true, clockWork = clockWork)
                full[newestTurn.turnId]
            } else {
                refreshDynamic(cache, req.nowMs, feed.waits, force = false, clockWork = clockWork)
                val tiny = LedgerSnapshot(snapshot.version, newestTurn.messages, listOf(newestTurn))
                computeTurnWork(tiny, req, inputs, newestWorkCache)[newestTurn.turnId]
            }
        return newestRaw?.let { raw ->
            val settledNewest =
                LeftRunningCommands.settle(raw, req.nowMs, LeftRunningCommands.startsOf(newestTurn.messages))
            clockWork(settledNewest, req.nowMs, feed.waits)
        }
    }

    private fun computeTurnWork(
        snapshot: LedgerSnapshot,
        req: PresentRequest,
        inputs: WorkInputs,
        cache: TurnWorkCache,
    ): Map<String, TurnWork> =
        turnWork(
            snapshot,
            req.feed.busy,
            stopped = inputs.stopped,
            waitingForYou = req.waitingForYou,
            declinedCalls = req.declinedCalls,
            waitingCalls = req.waitingCalls,
            askedCalls = inputs.askedCalls,
            liveChildren = inputs.liveChildren,
            cache = cache,
        )

    private fun refreshDynamic(
        cache: SettledFactsCache,
        nowMs: Long,
        waits: List<Pair<Long, Long>>,
        force: Boolean,
        clockWork: (TurnWork, Long, List<Pair<Long, Long>>) -> TurnWork,
    ) {
        val skip =
            !force &&
                (cache.dynamicTurnIds.isEmpty() ||
                    (cache.settledWorkNowMs == nowMs && cache.settledWorkWaits == waits))
        if (skip) return
        cache.settledWorkNowMs = nowMs
        cache.settledWorkWaits = waits
        cache.finalWork =
            if (cache.dynamicTurnIds.isEmpty()) cache.baseWork
            else {
                cache.baseWork.mutate { out ->
                    for (turnId in cache.dynamicTurnIds) {
                        val base = out[turnId] ?: continue
                        val kept = LeftRunningCommands.keepRunning(base, nowMs, cache.stepStarts)
                        out[turnId] = clockWork(kept, nowMs, waits)
                    }
                }
            }
    }

    fun retainSeenRunning(
        seenRunning: MutableMap<String, Long>,
        cache: SettledFactsCache,
        newestWork: TurnWork?,
    ) {
        if (seenRunning.isEmpty()) return
        val active = HashSet<String>()
        for (turnId in cache.dynamicTurnIds) {
            cache.finalWork[turnId]?.steps?.forEach { active += it.partId }
        }
        newestWork?.steps?.forEach { active += it.partId }
        seenRunning.keys.retainAll(active)
    }

    fun results(
        cache: SettledFactsCache,
        slice: SettledSlice,
        newestWork: TurnWork?,
        feed: TurnFeed,
        buildResult: (LedgerTurn, ReplyTiming?, TurnWork?) -> TurnResultUi?,
    ): Map<String, TurnResultUi> {
        if (cache.resultsWork !== cache.finalWork || cache.resultsTimings != feed.timings) {
            val built = HashMap<String, TurnResultUi>()
            for (i in 0 until slice.settled.settledTurnCount) {
                val turn = slice.snapshot.turns[i]
                buildResult(turn, feed.timings[turn.turnId], cache.finalWork[turn.turnId])?.let {
                    built[turn.turnId] = it
                }
            }
            cache.results = built.toPersistentMap()
            cache.resultsWork = cache.finalWork
            cache.resultsTimings = feed.timings
        }
        if (feed.busy) return cache.results
        val newestTurn = slice.newestTurn
        val live = buildResult(newestTurn, feed.timings[newestTurn.turnId], newestWork)
        return if (live != null) cache.results.put(newestTurn.turnId, live)
        else cache.results.remove(newestTurn.turnId)
    }

    fun background(
        cache: SettledFactsCache,
        newestTurn: LedgerTurn,
        newestWork: TurnWork?,
        nowMs: Long,
        busy: Boolean,
    ): List<BackgroundTask> {
        val bg = SettledFactsHelpers.combineBackgroundTasks(cache.bg, newestTurn.messages, nowMs)
        val newestHasBg =
            !busy &&
                newestWork != null &&
                newestWork.state != WorkLineState.Stopped &&
                newestWork.steps.any { it.state == StepState.Running && SettledFactsHelpers.isBackgroundStep(it) }
        val needLeft = !busy && (cache.leftRunningTurnIds.isNotEmpty() || newestHasBg)
        if (!needLeft) return bg
        val subsetMessages =
            if (cache.settledLeftRunningMessages.isEmpty()) newestTurn.messages
            else cache.settledLeftRunningMessages + newestTurn.messages
        val subsetWork = LinkedHashMap<String, TurnWork>()
        for (turnId in cache.leftRunningTurnIds) cache.finalWork[turnId]?.let { subsetWork[turnId] = it }
        if (newestHasBg && newestWork != null) subsetWork[newestTurn.turnId] = newestWork
        val left = LeftRunningCommands.tasks(subsetMessages, subsetWork, nowMs, busy = false)
        return if (left.isEmpty()) bg else bg + left
    }

    fun context(
        cache: SettledFactsCache,
        slice: SettledSlice,
        feed: TurnFeed,
        compacting: Boolean,
    ): ContextUi? {
        if (feed.windows.isEmpty()) return null
        val cached = cache.contextBase?.takeIf { cache.contextWindows == feed.windows }
        val base =
            cached
                ?: SettledContextBase.build(
                        slice.snapshot.messages,
                        slice.settled.settledMessageCount,
                        feed.windows,
                    )
                    .also {
                        cache.contextBase = it
                        cache.contextWindows = feed.windows
                    }
        return base.finish(slice.newestTurn.messages, feed.windows, compacting)
    }
}

private class LiveBgEvents {
    var started: LinkedHashMap<String, BackgroundTask>? = null
    var endedCalls: HashSet<String>? = null
    var endedTasks: HashSet<String>? = null
}

private object SettledFactsHelpers {
    private val TODO_TOOLS: Set<String> = setOf("todowrite", "todo")

    fun combineBackgroundTasks(
        settled: SettledBgTasks,
        liveMessages: List<MessageWithParts>,
        nowMs: Long,
    ): List<BackgroundTask> {
        val live = collectLiveBg(liveMessages)
        if (settled.open.isEmpty() && live.started == null) return emptyList()
        val merged = LinkedHashMap<String, BackgroundTask>()
        for (t in settled.open) merged[t.callId] = t
        live.started?.let { merged.putAll(it) }
        return merged.values.filter { isTaskOpen(it, settled, live, nowMs) }
    }

    private fun collectLiveBg(liveMessages: List<MessageWithParts>): LiveBgEvents {
        val events = LiveBgEvents()
        for (msg in liveMessages) {
            for (part in msg.parts) recordLiveBgPart(msg, part, events)
        }
        return events
    }

    private fun recordLiveBgPart(
        msg: MessageWithParts,
        part: io.github.eslamasabry.oc.core.model.transcript.Part,
        events: LiveBgEvents,
    ) {
        val s = backgroundTaskStarted(msg, part)
        if (s != null) {
            val map = events.started ?: LinkedHashMap<String, BackgroundTask>().also { events.started = it }
            map[s.callId] = s
            return
        }
        val end = backgroundTaskEnded(part) ?: return
        end.callId?.let { id ->
            (events.endedCalls ?: HashSet<String>().also { events.endedCalls = it }).add(id)
        }
        end.taskId?.let { id ->
            (events.endedTasks ?: HashSet<String>().also { events.endedTasks = it }).add(id)
        }
    }

    private fun isTaskOpen(
        task: BackgroundTask,
        settled: SettledBgTasks,
        live: LiveBgEvents,
        nowMs: Long,
    ): Boolean {
        val callEnded = task.callId in settled.endedCalls || live.endedCalls?.contains(task.callId) == true
        val tid = task.taskId
        val taskEnded =
            tid != null && (tid in settled.endedTasks || live.endedTasks?.contains(tid) == true)
        return !callEnded && !taskEnded && backgroundTaskBelieved(task, nowMs)
    }

    fun isBackgroundStep(step: TurnStep): Boolean =
        (step.output.metadata?.get("background") as? JsonPrimitive)?.let { !it.isString && it.content == "true" } ==
            true

    fun isBackgroundPart(part: io.github.eslamasabry.oc.core.model.transcript.Part): Boolean =
        part.type == PartType.Tool &&
            (part.tool?.metadata?.get("background") as? JsonPrimitive)?.let { !it.isString && it.content == "true" } ==
                true

    fun isTodoPart(part: io.github.eslamasabry.oc.core.model.transcript.Part): Boolean =
        part.type == PartType.Tool && part.toolName in TODO_TOOLS

    fun hasTodoTool(messages: List<MessageWithParts>): Boolean =
        messages.any { m -> m.info.role == Role.Assistant && m.parts.any(::isTodoPart) }

    fun isSettlePrompt(message: MessageWithParts?): Boolean =
        message != null &&
            message.info.role == Role.User &&
            message.parts.none {
                it.rawType.startsWith("v2:") ||
                    it.type == PartType.Compaction ||
                    it.type == PartType.Notice ||
                    it.type == PartType.Switch
            }

    fun isCompactionNotice(message: MessageWithParts): Boolean =
        message.parts.any {
            it.type == PartType.Compaction || it.rawType == "v2:compaction" || it.rawType == "compaction"
        }
}

/** Incremental context-ring and context-sheet fold over settled messages, matching ContextUsage.kt. */
private class SettledContextBase(
    val hasReplies: Boolean,
    val compacted: Boolean,
    val tokens: Long?,
    val limit: Long?,
    val current: MessageInfo?,
    val counts: ContextCounters,
) {
    fun finish(
        liveMessages: List<MessageWithParts>,
        windows: Map<String, Long>,
        compacting: Boolean,
    ): ContextUi? {
        val acc = ContextAcc(hasReplies, compacted, tokens, limit, current, counts.copy())
        for (m in liveMessages) acc.observe(m, windows)
        val t = acc.tokens
        val l = acc.limit
        if (t == null || l == null || !acc.hasReplies) return null
        val fraction = t.toDouble() / l.toDouble()
        val cur = acc.current
        val sheet =
            ContextSheetFacts(
                currentMessageId = cur?.id,
                providerId = cur?.providerId,
                modelId = cur?.modelId,
                tokens = cur?.tokens ?: Tokens(),
                contextLimit = l.takeIf { it > 0 && cur?.providerId != null && cur.modelId != null },
                userMessages = acc.counts.userMessages,
                assistantMessages = acc.counts.assistantMessages,
                sessionCost = acc.counts.sessionCost,
                breakdown = acc.counts.breakdown(cur?.tokens?.input ?: 0),
            )
        return ContextUi(
            percent = contextPercent(fraction),
            level = contextLevel(fraction),
            sheet = sheet,
            compacting = compacting,
        )
    }

    companion object {
        fun build(
            messages: List<MessageWithParts>,
            settledCount: Int,
            windows: Map<String, Long>,
        ): SettledContextBase {
            val acc = ContextAcc(false, false, null, null, null, ContextCounters())
            for (i in 0 until settledCount) acc.observe(messages[i], windows)
            return SettledContextBase(
                acc.hasReplies,
                acc.compacted,
                acc.tokens,
                acc.limit,
                acc.current,
                acc.counts,
            )
        }
    }
}

private data class ContextCounters(
    var userMessages: Int = 0,
    var assistantMessages: Int = 0,
    var sessionCost: Double = 0.0,
    var userChars: Long = 0L,
    var assistantChars: Long = 0L,
    var toolChars: Long = 0L,
) {
    fun breakdown(inputTokens: Long): List<ContextBreakdownSegment> {
        if (inputTokens <= 0) return emptyList()
        var user = ceil(userChars / CHARS_PER_TOKEN).toLong()
        var assistant = ceil(assistantChars / CHARS_PER_TOKEN).toLong()
        var tool = ceil(toolChars / CHARS_PER_TOKEN).toLong()
        val estimated = user + assistant + tool
        if (estimated > inputTokens && estimated > 0) {
            val scale = inputTokens.toDouble() / estimated.toDouble()
            user = floor(user * scale).toLong()
            assistant = floor(assistant * scale).toLong()
            tool = floor(tool * scale).toLong()
        }
        val other = max(0L, inputTokens - user - assistant - tool)
        return listOf(
                ContextBreakdownKind.User to user,
                ContextBreakdownKind.Assistant to assistant,
                ContextBreakdownKind.Tool to tool,
                ContextBreakdownKind.Other to other,
            )
            .filter { it.second > 0 }
            .map { (kind, tokens) ->
                ContextBreakdownSegment(kind, tokens, tokens.toDouble() / inputTokens * PERCENT_SCALE)
            }
    }
}

private class ContextAcc(
    var hasReplies: Boolean,
    var compacted: Boolean,
    var tokens: Long?,
    var limit: Long?,
    var current: MessageInfo?,
    val counts: ContextCounters,
) {
    fun observe(message: MessageWithParts, windows: Map<String, Long>) {
        observeCounts(message)
        val info = message.info
        if (info.role == Role.Assistant && info.tokens.total > 0) current = info
        when {
            SettledFactsHelpers.isCompactionNotice(message) -> compacted = true
            info.role == Role.Assistant && info.tokens.total > 0 -> observeAssistantTokens(info, windows)
        }
    }

    private fun observeAssistantTokens(info: MessageInfo, windows: Map<String, Long>) {
        val window =
            info.providerId?.let { p ->
                info.modelId?.let { m -> windows[TurnFeed.windowKey(p, m)] }
            }
        val fraction = window?.let { contextFraction(info.tokens.total, it) }
        if (window == null || fraction == null) {
            tokens = null
            limit = null
        } else {
            hasReplies = true
            compacted = false
            tokens = info.tokens.total
            limit = window
        }
    }

    private fun observeCounts(message: MessageWithParts) {
        when (message.info.role) {
            Role.User -> {
                counts.userMessages++
                observeUserParts(message.parts)
            }
            Role.Assistant -> {
                counts.assistantMessages++
                counts.sessionCost += message.info.cost
                observeAssistantParts(message.parts)
            }
        }
    }

    private fun observeUserParts(parts: List<io.github.eslamasabry.oc.core.model.transcript.Part>) {
        for (part in parts) {
            if (part.type == PartType.Text) counts.userChars += part.text.length
            if (part.type == PartType.File) counts.userChars += (part.filename ?: part.url ?: "").length
        }
    }

    private fun observeAssistantParts(parts: List<io.github.eslamasabry.oc.core.model.transcript.Part>) {
        for (part in parts) {
            if (part.type == PartType.Text || part.type == PartType.Reasoning) {
                counts.assistantChars += part.text.length
            } else if (part.type == PartType.Tool) {
                val state = part.tool ?: continue
                val inputText =
                    if (state.status == ToolStatus.Pending) state.inputRaw ?: ""
                    else CTX_PRETTY.encodeToString(JsonObject.serializer(), state.input)
                counts.toolChars += inputText.length + (state.output?.length ?: 0)
            }
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
private val CTX_PRETTY: Json = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

private const val CHARS_PER_TOKEN: Double = 4.0
private const val PERCENT_SCALE: Double = 100.0
