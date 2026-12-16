package io.github.eslamasabry.oc.engine.transcript.internal

import io.github.eslamasabry.oc.core.model.transcript.MessageErrorKind
import io.github.eslamasabry.oc.engine.transcript.TranscriptCounters
import io.github.eslamasabry.oc.engine.transcript.state.BlockRow
import io.github.eslamasabry.oc.engine.transcript.state.DeltaField
import io.github.eslamasabry.oc.engine.transcript.state.FooterRow
import io.github.eslamasabry.oc.engine.transcript.state.GatewayEvent
import io.github.eslamasabry.oc.engine.transcript.state.MessageInfo
import io.github.eslamasabry.oc.engine.transcript.state.MessageWithParts
import io.github.eslamasabry.oc.engine.transcript.state.NewestFirst
import io.github.eslamasabry.oc.engine.transcript.state.NoticeKind
import io.github.eslamasabry.oc.engine.transcript.state.NoticeRow
import io.github.eslamasabry.oc.engine.transcript.state.Origin
import io.github.eslamasabry.oc.engine.transcript.state.Part
import io.github.eslamasabry.oc.engine.transcript.state.PartType
import io.github.eslamasabry.oc.engine.transcript.state.PromptFile
import io.github.eslamasabry.oc.engine.transcript.state.PromptRow
import io.github.eslamasabry.oc.engine.transcript.state.Role
import io.github.eslamasabry.oc.engine.transcript.state.RunFacts
import io.github.eslamasabry.oc.engine.transcript.state.RunOutcome
import io.github.eslamasabry.oc.engine.transcript.state.SearchText
import io.github.eslamasabry.oc.engine.transcript.state.ThoughtRow
import io.github.eslamasabry.oc.engine.transcript.state.ToolStatus
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptState
import io.github.eslamasabry.oc.engine.transcript.state.WorkLineRow
import io.github.eslamasabry.oc.engine.transcript.state.WorkState
import io.github.eslamasabry.oc.engine.transcript.state.sessionIdOrNull
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf

internal class PartEntry(var part: Part, var version: Long) {
    /**
     * Text parts only: the growing text and its blocks. The text lives here, never copied per
     * delta.
     */
    var blocks: StreamingBlocks? = null

    /** Reasoning and tool-input text, appended in place. */
    var raw: StringBuilder? = null

    /** True once a delta arrived for it in this session: its rows may animate (Origin.Streamed). */
    var streamed: Boolean = false

    /** Cached settled-block rows, parallel to blocks.settledBlocks (instances kept forever). */
    val settledRows: ArrayList<BlockRow> = ArrayList()
    var tailRow: BlockRow? = null
    var rowsGeneration: Int = 0

    /**
     * The prompt row of a user text part, kept while the part's version holds (no text copy per
     * publish).
     */
    var promptRow: PromptRow? = null
    var promptVersion: Long = -1

    /**
     * The reasoning part's whole thought text, kept while the part's version holds (no copy per
     * publish).
     */
    var thoughtText: String? = null
    var thoughtVersion: Long = -1

    /**
     * Find's join of a non-reasoning part's own text, kept while the part's version holds (no
     * copy per publish).
     */
    var searchJoin: String? = null
    var searchVersion: Long = -1

    /**
     * `<messageId>/<partId>`. Plan 09 §3.7 says `b:<partId>:<offset>`, but OC2 part ids are
     * per-message ordinals (`text-0`, `reasoning-0`; 04 §7.6), so the part id alone repeats in
     * every step and turn.
     */
    val blockKeyBase: String = "${part.messageId}/${part.id}"
}

internal class MsgEntry(var info: MessageInfo, var version: Long) {
    val parts: LinkedHashMap<String, PartEntry> = LinkedHashMap()
    var turnIndex: Int = -1
    var slotInTurn: Int = -1
    var wasPrompt: Boolean = false
}

/**
 * A derived turn and its rows; reused while every member message keeps its version (plan 09 §3.6
 * TurnCache).
 */
internal class TurnEntry(
    val turnId: String,
    val members: List<MsgEntry>,
    val versions: LongArray,
    val rows: List<TranscriptRow>,
    /** Find's text of this turn's thoughts, steps, notices and files, made with its rows (issue 147). */
    val search: List<SearchText>,
) {
    fun matches(other: List<MsgEntry>): Boolean {
        if (other.size != members.size) return false
        for (i in other.indices) if (other[i] !== members[i] || other[i].version != versions[i])
            return false
        return true
    }
}

/**
 * The working model of one open transcript (plan 09 §3.2). Single-threaded: every call runs on the
 * handle's lane. [apply] mutates and stamps versions synchronously; [derive] builds the immutable
 * newest-first rows, rebuilding only the turns whose messages changed and never copying the settled
 * prefix.
 */
internal class TranscriptModel(
    private val sessionId: String,
    private val counters: TranscriptCounters,
) {
    private val messages = LinkedHashMap<String, MsgEntry>()
    private val deferredParts = LinkedHashMap<String, MutableList<Part>>()
    private val deferredDeltas = LinkedHashMap<String, StringBuilder>()
    private var deferredChars = 0
    private var eventVersion = 0L
    val version: Long
        get() = eventVersion

    val messageIds: Set<String>
        get() = messages.keys.toSet()

    private var run = RunFacts()
    private var crossedDrop = false

    /**
     * SHORTEN-05: the newest message when an idle transcript's run started, kept only if it proved its turn ended (a
     * completed answer that stopped, no open tool). While it stays the newest turn's last message and nothing streams
     * into it, that turn keeps its footer and draws no caret; any new message, new part or streamed word ends the hold.
     */
    private var heldAnswer: MsgEntry? = null

    /**
     * Recent-history reads asked for (stale, reconnect, deferred overflow). The gateway read is
     * slice 2.
     */
    var refreshRequests: Int = 0
        private set

    // Derive caches
    private var turnCache = HashMap<String, TurnEntry>()
    private val prefixEntries = ArrayList<TurnEntry>()

    // Issue 147 / 178: the last grouping into turns, and the earliest turn that needs regrouping or content
    // refresh. Messages only ever join at the end (a history page reorders and regroups everything), and a delta
    // that leaves every message's prompt status unchanged keeps the grouping intact.
    private val turns = ArrayList<Pair<String, ArrayList<MsgEntry>>>()
    private val joined = ArrayList<MsgEntry>()
    private val newestDirtySlots = HashSet<Int>()
    private var regroupFrom = REGROUP_ALL
    private var dirtyTurnFrom = NOTHING_CHANGED
    private var prefixList: PersistentList<TranscriptRow> = persistentListOf()
    private var prefixPositions: PersistentMap<String, Int> = persistentMapOf()
    private var prefixSearch: PersistentList<SearchText> = persistentListOf()
    private val rowCache = HashMap<String, TranscriptRow>()

    // Issue 178: per-message cache for the newest turn, patching only changed rows and Find entries.
    private var newestTurn: NewestTurnCache? = null

    /** Applies one event; false when it cannot change what this transcript draws (no publish). */
    fun apply(event: GatewayEvent): Boolean {
        val sid = event.sessionIdOrNull
        if (sid != null && sid != sessionId) return false
        return when (event) {
            GatewayEvent.Connected -> {
                run = run.copy(connects = run.connects + 1)
                crossedDrop = run.busy
                if (run.connects > 1) refreshRequests++ // reconcile by refetch, never replay (R20)
                false
            }
            is GatewayEvent.RunStarted -> runStarted()
            is GatewayEvent.RunEnded -> {
                if (crossedDrop) refreshRequests++
                crossedDrop = false
                endLiveParts()
                setRun(run.copy(busy = false, lastOutcome = event.outcome))
            }
            is GatewayEvent.MessageUpserted -> upsertMessage(event.message)
            is GatewayEvent.PartUpserted -> upsertPart(event.part)
            is GatewayEvent.PartDelta -> delta(event)
            is GatewayEvent.TranscriptStale -> {
                refreshRequests++
                false
            }
            is GatewayEvent.Notice -> {
                if (event.messageId !in messages) {
                    refreshRequests++
                    false
                } else {
                    upsertPart(
                        Part(
                            event.noticeId,
                            event.messageId,
                            event.sessionId,
                            PartType.Notice,
                            text = event.kind.name,
                        )
                    )
                }
            }
        }
    }

    /**
     * Cache-first: the newest [limit] messages as they read now (streamed text and reasoning folded in), oldest
     * first, so a conversation's last page can be kept and drawn at once next time it opens.
     */
    fun kept(limit: Int): List<MessageWithParts> =
        messages.values.toList().takeLast(limit).map { m ->
            MessageWithParts(
                m.info,
                m.parts.values.map { pe ->
                    when (pe.part.type) {
                        PartType.Text -> pe.blocks?.text?.toString()?.let { pe.part.copy(text = it) } ?: pe.part
                        PartType.Reasoning -> pe.raw?.toString()?.let { pe.part.copy(text = it) } ?: pe.part
                        else -> pe.part
                    }
                },
            )
        }

    /** A history page (oldest first). Loaded parts never animate. */
    fun loadHistory(page: List<MessageWithParts>, beforeVersion: Long = Long.MAX_VALUE) {
        for (m in page) {
            val existing = messages[m.info.id]
            if (existing == null || existing.version <= beforeVersion) upsertMessage(m.info)
            for (p in m.parts) {
                val live = messages[m.info.id]?.parts?.get(p.id)
                if (live == null || live.version <= beforeVersion) upsertPart(p)
            }
        }
        // Pages request older rows. Preserve the page order before the already loaded suffix;
        // streaming additions
        // keep their relative order. A first load still uses the server's oldest-first ordering.
        val pageIds = page.map { it.info.id }
        val priorIds =
            messages.keys.toList().filter {
                it !in pageIds || (messages[it]?.version ?: 0) > beforeVersion
            }
        val overlap = messages.keys.firstOrNull { it in pageIds }
        val prefix =
            if (overlap == null) emptyList()
            else messages.keys.takeWhile { it != overlap }.filter { it !in pageIds }
        val ordered = LinkedHashMap<String, MsgEntry>()
        (prefix + pageIds + priorIds).forEach { id ->
            messages[id]?.let { ordered.putIfAbsent(id, it) }
        }
        messages.forEach { (id, m) -> ordered.putIfAbsent(id, m) }
        messages.clear()
        messages.putAll(ordered)
        // A page puts messages before the ones already loaded: group every turn again.
        regroupFrom = REGROUP_ALL
    }

    /**
     * [m] changed: only regroup when its prompt status flipped; otherwise mark its turn (and its slot in the newest
     * turn) dirty so grouping and untouched messages stay reused.
     */
    private fun touched(m: MsgEntry, promptMayChange: Boolean) {
        val at = m.turnIndex
        if (at < 0) return
        if (promptMayChange && isPrompt(m) != m.wasPrompt) {
            if (at < regroupFrom) regroupFrom = at
            return
        }
        if (at < dirtyTurnFrom) dirtyTurnFrom = at
        if (at == turns.lastIndex && m.slotInTurn >= 0) newestDirtySlots.add(m.slotInTurn)
    }

    /** A new message: it joins after every message already grouped, so only the last turn can take it. */
    private fun joinedAtEnd(m: MsgEntry) {
        m.turnIndex = -1
        m.slotInTurn = -1
        joined += m
    }

    private fun isPrompt(m: MsgEntry): Boolean =
        m.info.role == Role.User &&
            m.parts.values.any {
                it.part.type == PartType.Text ||
                    (it.part.type == PartType.File && !it.part.synthetic)
            }

    /** The last message in order, without walking the history while the grouping is current. */
    private fun newestMessage(): MsgEntry? =
        if (regroupFrom == REGROUP_ALL || turns.isEmpty()) messages.values.lastOrNull()
        else joined.lastOrNull() ?: turns.last().second.lastOrNull()

    /** SHORTEN-05: an answer that proves its turn ended; a step that called tools or is still open does not. */
    private fun endsItsTurn(m: MsgEntry): Boolean =
        isFinalAnswer(m.info) && m.parts.values.none { isOpenTool(it.part) }

    private fun isFinalAnswer(info: MessageInfo): Boolean =
        info.role == Role.Assistant &&
            (info.completedMs ?: 0L) > 0L &&
            info.errorText == null &&
            info.finish?.trim()?.lowercase()?.let { it in FINAL_FINISHES } == true

    private fun isOpenTool(p: Part): Boolean =
        p.type == PartType.Tool &&
            (p.toolStatus == null || p.toolStatus == ToolStatus.Pending || p.toolStatus == ToolStatus.Running)

    /** The newest turn is still the held answer's: it stays finished while the run waits for a different turn. */
    private fun holdsFinished(members: List<MsgEntry>): Boolean {
        val held = heldAnswer != null && members.lastOrNull() === heldAnswer
        if (!held) heldAnswer = null
        return held
    }

    private fun runStarted(): Boolean {
        if (!run.busy) heldAnswer = newestMessage()?.takeIf(::endsItsTurn)
        return setRun(run.copy(busy = true))
    }

    private fun setRun(next: RunFacts): Boolean {
        val changed = next != run
        run = next
        return changed
    }

    private fun stamp(): Long = ++eventVersion

    private fun upsertMessage(info: MessageInfo): Boolean {
        val v = stamp()
        val entry = messages[info.id]
        if (entry == null) {
            messages[info.id] = MsgEntry(info, v).also(::joinedAtEnd)
        } else {
            entry.info = info
            entry.version = v
            touched(entry, promptMayChange = true)
            if (entry === heldAnswer && !isFinalAnswer(info)) heldAnswer = null
        }
        if (info.completedMs != null) messages[info.id]?.let(::endParts)
        deferredParts.remove(info.id)?.forEach { upsertPart(it) }
        return true
    }

    private fun upsertPart(part: Part, create: MessageInfo? = null): Boolean {
        val v = stamp()
        val msg =
            messages[part.messageId]
                ?: if (create != null) MsgEntry(create, v).also { messages[create.id] = it; joinedAtEnd(it) }
                else null
        if (msg == null) {
            deferredParts.getOrPut(part.messageId) { mutableListOf() } += part
            boundDeferred()
            return false
        }
        msg.version = v
        val existing = msg.parts[part.id]
        if (msg === heldAnswer && (existing == null || isOpenTool(part))) heldAnswer = null
        val entry = existing ?: PartEntry(part, v).also { msg.parts[part.id] = it }
        entry.part = part
        entry.version = v
        touched(msg, promptMayChange = true)
        when (part.type) {
            PartType.Text -> {
                val blocks = entry.blocks ?: StreamingBlocks().also { entry.blocks = it }
                // Whole part wins: equal text keeps the blocks, `old + more` appends, anything else
                // re-parses (§3.8).
                if (part.text.isNotEmpty() || existing == null) replaceCounted(blocks, part.text)
            }
            PartType.Reasoning ->
                if (part.text.isNotEmpty() || entry.raw == null)
                    entry.raw = StringBuilder(part.text)
            else -> Unit
        }
        deferredDeltas.remove(deltaKey(part.messageId, part.id))?.let { pending ->
            deferredChars -= pending.length
            appendDelta(entry, DeltaField.Text, pending)
        }
        return true
    }

    private fun replaceCounted(blocks: StreamingBlocks, full: String) {
        val before = blocks.fullParses
        blocks.replace(full)
        counters.markdownParses += blocks.fullParses - before
    }

    private fun delta(e: GatewayEvent.PartDelta): Boolean {
        val v = stamp()
        val msg = messages[e.messageId]
        val entry = msg?.parts?.get(e.partId)
        if (msg == null || entry == null) {
            if (e.field == DeltaField.ToolInputRaw) return false
            deferredDeltas
                .getOrPut(deltaKey(e.messageId, e.partId)) { StringBuilder() }
                .append(e.delta)
            deferredChars += e.delta.length
            boundDeferred()
            return false
        }
        msg.version = v
        entry.version = v
        if (msg === heldAnswer) heldAnswer = null
        appendDelta(entry, e.field, e.delta)
        touched(msg, promptMayChange = false)
        // Streamed raw tool input is never parsed and draws nothing in P3 (§3.3).
        return e.field != DeltaField.ToolInputRaw
    }

    private fun appendDelta(entry: PartEntry, field: DeltaField, delta: CharSequence) {
        entry.streamed = true
        when {
            field == DeltaField.Text && entry.part.type == PartType.Text ->
                (entry.blocks ?: StreamingBlocks().also { entry.blocks = it }).append(delta)
            else -> (entry.raw ?: StringBuilder().also { entry.raw = it }).append(delta)
        }
    }

    /**
     * Plan 09 §3.2 bounds [new]: 256 deferred keys and 1 MiB of deferred text; overflow drops the
     * oldest + refresh.
     */
    private fun boundDeferred() {
        while (
            deferredParts.size + deferredDeltas.size > MAX_DEFERRED_KEYS ||
                deferredChars > MAX_DEFERRED_CHARS
        ) {
            val oldDelta = deferredDeltas.keys.firstOrNull()
            if (oldDelta != null) {
                deferredChars -= deferredDeltas.remove(oldDelta)!!.length
            } else {
                deferredParts.remove(deferredParts.keys.first())
            }
            refreshRequests++
        }
    }

    private fun endParts(msg: MsgEntry) {
        for (p in msg.parts.values) if (!p.part.ended) p.part = p.part.copy(ended = true)
    }

    private fun endLiveParts() {
        for (m in messages.values) {
            if (m.parts.values.any { !it.part.ended }) {
                endParts(m)
                m.version = stamp()
                touched(m, promptMayChange = false)
            }
        }
    }

    // ---------------------------------------------------------------- derive

    fun derive(revision: Long): TranscriptState {
        counters.derives++
        val from = regroup()
        val newestIndex = turns.lastIndex
        val settledCount = newestIndex.coerceAtLeast(0)
        // Settled prefix: every turn but the newest. The turns before [from] did not change and keep their entries (the
        // same objects); from there, reuse the cached rows of unchanged turns, and the previous persistent prefix when
        // it is a prefix of this one (the common case while a reply streams).
        val start = minOf(from, settledCount, prefixEntries.size)
        val fresh = ArrayList<TurnEntry>(settledCount - start)
        for (i in start until settledCount) {
            val (turnId, members) = turns[i]
            counters.historyVisits += 1 + members.size
            val cached = turnCache[turnId]
            fresh +=
                if (cached != null && cached.matches(members)) {
                    cached
                } else {
                    buildTurn(turnId, members, finished = true).also { turnCache[turnId] = it }
                }
        }
        var common = start
        while (
            common < prefixEntries.size &&
                common < settledCount &&
                prefixEntries[common] === fresh[common - start]
        ) {
            common++
            counters.historyVisits++
        }
        val oldSize = prefixEntries.size
        prefixEntries.subList(start, prefixEntries.size).clear()
        prefixEntries.addAll(fresh)
        val entries: List<TurnEntry> = prefixEntries
        var list: PersistentList<TranscriptRow>
        var positions: PersistentMap<String, Int>
        var search: PersistentList<SearchText>
        if (common == oldSize) {
            list = prefixList
            positions = prefixPositions
            search = prefixSearch
        } else {
            list = persistentListOf()
            positions = persistentMapOf()
            search = persistentListOf()
            common = 0
        }
        for (i in common until entries.size) {
            val (l, p) = appendRows(list, positions, entries[i].rows)
            list = l
            positions = p
            if (entries[i].search.isNotEmpty()) search = search.addAll(entries[i].search)
        }
        prefixList = list
        prefixPositions = positions
        prefixSearch = search
        if (newestIndex >= 0) {
            val (turnId, members) = turns[newestIndex]
            val finished = !run.busy || holdsFinished(members)
            val interrupted = run.lastOutcome is RunOutcome.Interrupted
            val existing = newestTurn
            val active =
                if (
                    existing != null &&
                        existing.turnId == turnId &&
                        existing.prefix.matches(list, positions, search)
                ) {
                    existing.update(members, newestDirtySlots, finished, interrupted)
                    existing
                } else {
                    NewestTurnCache(turnId, PrefixSnapshot(list, positions, search)).also {
                        it.initFrom(members, finished, interrupted)
                        newestTurn = it
                    }
                }
            newestDirtySlots.clear()
            list = active.fullList
            positions = active.fullPositions
            search = active.fullSearch
        } else {
            newestTurn = null
            newestDirtySlots.clear()
        }
        return TranscriptState(
            revision,
            // The settled turns' rows go with them as one list, the same instance while none changed (issue 147).
            NewestFirst(list, prefixList),
            positions,
            run,
            search,
        )
    }

    private fun appendRows(
        list: PersistentList<TranscriptRow>,
        positions: PersistentMap<String, Int>,
        rows: List<TranscriptRow>,
    ): Pair<PersistentList<TranscriptRow>, PersistentMap<String, Int>> {
        if (rows.isEmpty()) return list to positions
        val base = list.size
        val pos = positions.builder()
        rows.forEachIndexed { i, r -> pos[r.key] = base + i }
        return list.addingAll(rows) to pos.build()
    }

    /**
     * Turns by prompt (never by `role != assistant`, §3.6): a user message that is not a notice
     * starts a turn. Issue 147 / 178: only regroups when a history page arrives or a message's
     * prompt status flips; newly appended messages join at the end in O(joined), and deltas that
     * keep turn membership intact skip regrouping altogether.
     */
    private fun regroup(): Int =
        when {
            regroupFrom == REGROUP_ALL || turns.isEmpty() -> {
                val all = messages.values.toList()
                turns.clear()
                joined.clear()
                newestDirtySlots.clear()
                newestTurn = null
                regroupFrom = NOTHING_CHANGED
                dirtyTurnFrom = NOTHING_CHANGED
                groupMessages(all)
                0
            }
            regroupFrom != NOTHING_CHANGED -> {
                val from = (regroupFrom - 1).coerceAtLeast(0)
                val dirty = dirtyTurnFrom
                val tail = ArrayList<MsgEntry>()
                for (i in from until turns.size) tail.addAll(turns[i].second)
                tail.addAll(joined)
                turns.subList(from, turns.size).clear()
                joined.clear()
                newestDirtySlots.clear()
                newestTurn = null
                regroupFrom = NOTHING_CHANGED
                dirtyTurnFrom = NOTHING_CHANGED
                groupMessages(tail)
                minOf(from, dirty).coerceAtLeast(0)
            }
            else -> {
                val oldTurnCount = turns.size
                if (joined.isNotEmpty()) appendJoined()
                val dirty = dirtyTurnFrom
                dirtyTurnFrom = NOTHING_CHANGED
                if (turns.size > oldTurnCount) {
                    newestTurn = null
                    newestDirtySlots.clear()
                    minOf(dirty, oldTurnCount - 1).coerceAtLeast(0)
                } else {
                    dirty.coerceAtMost(turns.size)
                }
            }
        }

    private fun groupMessages(list: List<MsgEntry>) {
        var current: ArrayList<MsgEntry>? = null
        var currentId = "head"
        for (m in list) {
            counters.historyVisits++
            val prompt = isPrompt(m)
            m.wasPrompt = prompt
            if (prompt || current == null) {
                current?.let { turns += currentId to it }
                current = ArrayList()
                currentId = if (prompt) m.info.id else "head"
            }
            m.turnIndex = turns.size
            m.slotInTurn = current.size
            current.add(m)
        }
        current?.let { turns += currentId to it }
    }

    private fun appendJoined() {
        for (m in joined) {
            counters.historyVisits++
            val prompt = isPrompt(m)
            m.wasPrompt = prompt
            if (prompt) {
                val list = ArrayList<MsgEntry>(1)
                m.turnIndex = turns.size
                m.slotInTurn = 0
                list.add(m)
                turns += m.info.id to list
            } else {
                val lastIdx = turns.lastIndex
                val list = turns[lastIdx].second
                m.turnIndex = lastIdx
                m.slotInTurn = list.size
                list.add(m)
            }
        }
        joined.clear()
    }

    private fun buildTurn(turnId: String, members: List<MsgEntry>, finished: Boolean): TurnEntry {
        val rows = ArrayList<TranscriptRow>()
        val rawSearch = ArrayList<RawSearch>()
        var workAt = -1
        var calls = 0
        var failedCalls = 0
        var runningCalls = 0
        var lastAssistant: MessageInfo? = null
        for (m in members) {
            if (m.info.role == Role.Assistant) lastAssistant = m.info
            val built = buildMessage(m, turnId, finished)
            if (workAt < 0 && built.tools.firstRowOffset >= 0) {
                workAt = rows.size + built.tools.firstRowOffset
            }
            calls += built.tools.calls
            failedCalls += built.tools.failed
            runningCalls += built.tools.running
            rows.addAll(built.rows)
            rawSearch.addAll(built.rawSearch)
        }
        if (workAt >= 0) {
            val tools = ToolCounts(calls, failedCalls, runningCalls, workAt)
            rows.add(workAt, buildWorkLineRow(turnId, tools, finished, run.lastOutcome is RunOutcome.Interrupted))
        }
        val hasFooter = finished && lastAssistant != null
        if (hasFooter) rows += buildFooterRow(turnId, lastAssistant!!)
        val fileAnchor = TurnPatchOps.fileAnchorOf(turnId, hasFooter, rows)
        return TurnEntry(
            turnId,
            members,
            LongArray(members.size) { members[it].version },
            rows,
            TurnPatchOps.resolveSearch(rawSearch, fileAnchor),
        )
    }

    private fun buildMessage(m: MsgEntry, turnId: String, finished: Boolean): MsgBuild {
        counters.displayPassMessages++
        val acc = MsgBuildAcc(sentFilesOf(m))
        for (pe in m.parts.values) {
            counters.historyVisits++
            appendPart(acc, m.info, pe, turnId, finished)
        }
        if (!acc.filesShown) {
            acc.rows +=
                reuse(
                    PromptRow(
                        "prompt:${m.info.id}",
                        turnId,
                        "",
                        m.info.createdMs,
                        files = acc.sentFiles,
                        automationName = m.info.automationName,
                        automationRun = m.info.automationRun,
                    )
                )
        }
        return acc.finish()
    }

    private fun appendPart(
        acc: MsgBuildAcc,
        info: MessageInfo,
        pe: PartEntry,
        turnId: String,
        finished: Boolean,
    ) {
        val p = pe.part
        when (p.type) {
            PartType.Text -> appendTextPart(acc, info, pe, turnId, finished)
            PartType.Reasoning -> appendReasoningPart(acc, pe, turnId, finished)
            PartType.Tool -> appendToolPart(acc, pe, turnId)
            PartType.Notice,
            PartType.Switch,
            PartType.Compaction -> appendNoticePart(acc, pe, turnId)
            PartType.File -> appendFilePart(acc, pe)
            else -> Unit
        }
    }

    private fun appendTextPart(
        acc: MsgBuildAcc,
        info: MessageInfo,
        pe: PartEntry,
        turnId: String,
        finished: Boolean,
    ) {
        if (info.role == Role.User) {
            val row = promptRowOf(pe, info, turnId)
            acc.rows +=
                if (acc.filesShown) row
                else {
                    acc.filesShown = true
                    reuse(row.copy(files = acc.sentFiles))
                }
        } else {
            if (!pe.part.ended) acc.hasLivePart = true
            addBlocks(acc.rows, turnId, pe, live = !pe.part.ended && !finished)
        }
    }

    private fun appendReasoningPart(
        acc: MsgBuildAcc,
        pe: PartEntry,
        turnId: String,
        finished: Boolean,
    ) {
        val p = pe.part
        if (!p.ended) acc.hasLivePart = true
        val thought = buildThoughtRow(pe, turnId, finished) ?: return
        acc.rows += thought
        if (thought.text.isNotBlank()) {
            acc.addSearch(thought.key, "${p.messageId}/${p.id}", thought.text)
        }
    }

    private fun appendToolPart(acc: MsgBuildAcc, pe: PartEntry, turnId: String) {
        val p = pe.part
        if (acc.firstToolOffset < 0) acc.firstToolOffset = acc.rows.size
        acc.calls++
        when (p.toolStatus) {
            ToolStatus.Error -> acc.failed++
            ToolStatus.Pending,
            ToolStatus.Running,
            null -> acc.running++
            else -> Unit
        }
        val text = searchJoinOf(pe)
        if (text.isNotBlank()) acc.addSearch("work:$turnId", "${p.messageId}/${p.id}", text)
    }

    private fun appendNoticePart(acc: MsgBuildAcc, pe: PartEntry, turnId: String) {
        // B0: part ids are only unique inside one message (OC2 gives every notice the same one),
        // so the key names the message too, as ThoughtRow does.
        val p = pe.part
        val key = "notice:${p.messageId}/${p.id}"
        acc.rows += reuse(NoticeRow(key, turnId, noticeKindOf(p)))
        val text = searchJoinOf(pe)
        if (text.isNotBlank()) acc.addSearch(key, "${p.messageId}/${p.id}", text)
    }

    private fun appendFilePart(acc: MsgBuildAcc, pe: PartEntry) {
        val text = searchJoinOf(pe)
        if (text.isNotBlank()) {
            acc.hasFileSearch = true
            acc.addSearch(null, "${pe.part.messageId}/${pe.part.id}", text)
        }
    }

    private fun sentFilesOf(m: MsgEntry): List<PromptFile> =
        if (m.info.role != Role.User) emptyList()
        else
            m.parts.values
                .filter { it.part.type == PartType.File && !it.part.synthetic }
                .map { PromptFile(it.part.filename.orEmpty(), it.part.mime, it.part.url) }

    private fun buildThoughtRow(pe: PartEntry, turnId: String, finished: Boolean): ThoughtRow? {
        val first = pe.raw?.lineSequence()?.firstOrNull { it.isNotBlank() }
        val p = pe.part
        return first?.let {
            reuse(
                ThoughtRow(
                    "thought:${p.messageId}/${p.id}",
                    turnId,
                    it.trim(),
                    text = thoughtTextOf(pe),
                    live = !p.ended && !finished,
                )
            )
        }
    }

    private fun buildWorkLineRow(
        turnId: String,
        tools: ToolCounts,
        finished: Boolean,
        interrupted: Boolean,
    ): WorkLineRow {
        val state =
            when {
                tools.running > 0 && !finished -> WorkState.Running
                interrupted && finished -> WorkState.Stopped
                tools.failed > 0 -> WorkState.EndedFailed
                else -> WorkState.Done
            }
        return reuse(WorkLineRow("work:$turnId", turnId, tools.calls, tools.failed, state))
    }

    private fun buildFooterRow(turnId: String, lastAssistant: MessageInfo): FooterRow {
        // B-CHAT-101: the turn's outcome is its newest assistant step's (Flutter).
        val error = lastAssistant.errorText
        val errorKind = lastAssistant.errorKind
        val stopped = errorKind == MessageErrorKind.Aborted || (error != null && isStopError(error))
        val failed = (error != null || errorKind != null) && !stopped
        val reason = if (failed) error?.trim()?.takeIf { it.isNotEmpty() } else null
        return reuse(
            FooterRow(
                "footer:$turnId",
                turnId,
                failed,
                reason,
                stopped = stopped && !failed,
                errorKind = errorKind,
                createdMs = lastAssistant.createdMs,
                providerId = lastAssistant.providerId?.takeIf { it.isNotBlank() },
                modelId = lastAssistant.modelId?.takeIf { it.isNotBlank() },
            )
        )
    }

    private fun promptRowOf(pe: PartEntry, info: MessageInfo, turnId: String): PromptRow {
        val cached = pe.promptRow
        if (cached != null && matchesCachedPrompt(cached, pe, info, turnId)) return cached
        val row =
            reuse(
                PromptRow(
                    "prompt:${info.id}",
                    turnId,
                    pe.blocks?.text?.toString() ?: pe.part.text,
                    info.createdMs,
                    automationName = info.automationName,
                    automationRun = info.automationRun,
                )
            )
        pe.promptRow = row
        pe.promptVersion = pe.version
        return row
    }

    private fun matchesCachedPrompt(
        cached: PromptRow,
        pe: PartEntry,
        info: MessageInfo,
        turnId: String,
    ): Boolean {
        val sameBase =
            pe.promptVersion == pe.version &&
                cached.turnId == turnId &&
                cached.createdMs == info.createdMs
        val sameOrigin =
            cached.automationName == info.automationName && cached.automationRun == info.automationRun
        return sameBase && sameOrigin
    }

    /**
     * Issue 178: per-message cache for the newest turn. Rebuilds only messages whose version changed
     * (or whose live flag / Find anchor changed) and patches only the affected positions in the
     * published row, position and Find lists.
     */
    private inner class NewestTurnCache(
        val turnId: String,
        val prefix: PrefixSnapshot,
    ) {
        var fullList: PersistentList<TranscriptRow> = prefix.list
            private set
        var fullPositions: PersistentMap<String, Int> = prefix.positions
            private set
        var fullSearch: PersistentList<SearchText> = prefix.search
            private set

        private val slots = ArrayList<MsgSlot>()
        private val publishedRowCounts = PrefixCounts()
        private val searchCounts = PrefixCounts()
        private val liveMsgIndices = HashSet<Int>()
        private val fileMsgIndices = HashSet<Int>()
        private var totalCalls = 0
        private var totalFailed = 0
        private var totalRunning = 0
        private var firstToolMsgIdx = -1
        private var lastAssistantIdx = -1
        private var workRow: WorkLineRow? = null
        private var footerRow: FooterRow? = null
        private var fileAnchor: String? = null
        private var cachedFinished = false
        private var cachedInterrupted = false

        fun initFrom(members: List<MsgEntry>, finished: Boolean, interrupted: Boolean) {
            cachedFinished = finished
            cachedInterrupted = interrupted
            for (i in members.indices) {
                val m = members[i]
                val built = buildMessage(m, turnId, finished)
                applySlotStats(i, m, null, built)
                slots.add(MsgSlot(built, built.rows, emptyList()))
            }
            val work = currentWorkRow(finished, interrupted)
            val footer =
                if (finished && lastAssistantIdx >= 0) buildFooterRow(turnId, members[lastAssistantIdx].info)
                else null
            workRow = work
            footerRow = footer
            if (work != null && firstToolMsgIdx >= 0) {
                val slot = slots[firstToolMsgIdx]
                slot.publishedRows =
                    TurnPatchOps.composeWithWork(slot.built.rows, slot.built.tools.firstRowOffset, work)
            }
            val listB = prefix.list.builder()
            val posB = prefix.positions.builder()
            var written = 0
            for (i in slots.indices) {
                val pub = slots[i].publishedRows
                publishedRowCounts.append(pub.size)
                for (r in pub) {
                    posB[r.key] = listB.size
                    listB.add(r)
                    written++
                }
            }
            if (footer != null) {
                posB[footer.key] = listB.size
                listB.add(footer)
                written++
            }
            if (written > 0) {
                counters.rowWrites += written
                fullList = listB.build()
                fullPositions = posB.build()
            }
            fileAnchor = computeFileAnchor()
            val searchB = prefix.search.builder()
            var anySearch = false
            for (i in slots.indices) {
                val resolved = TurnPatchOps.resolveSearch(slots[i].built.rawSearch, fileAnchor)
                slots[i].search = resolved
                searchCounts.append(resolved.size)
                if (resolved.isNotEmpty()) {
                    searchB.addAll(resolved)
                    anySearch = true
                }
            }
            if (anySearch) fullSearch = searchB.build()
        }

        fun update(
            members: List<MsgEntry>,
            dirty: Set<Int>,
            finished: Boolean,
            interrupted: Boolean,
        ) {
            val oldCount = slots.size
            val finishedChanged = finished != cachedFinished
            val runChanged = finishedChanged || interrupted != cachedInterrupted
            val msgsChanged = dirty.isNotEmpty() || members.size != oldCount
            if (!runChanged && !msgsChanged) return
            cachedFinished = finished
            cachedInterrupted = interrupted
            val dirtySet = TurnPatchOps.collectExistingDirty(dirty, oldCount, finishedChanged, liveMsgIndices)
            val existingDirty = TurnPatchOps.sortedIndices(dirtySet)
            val oldFirstTool = firstToolMsgIdx
            val oldWork = workRow
            var rescanFirstTool = false
            for (i in existingDirty) {
                val slot = slots[i]
                val built = buildMessage(members[i], turnId, finished)
                if (applySlotStats(i, members[i], slot.built, built)) rescanFirstTool = true
                slot.built = built
            }
            for (i in oldCount until members.size) {
                val m = members[i]
                val built = buildMessage(m, turnId, finished)
                applySlotStats(i, m, null, built)
                slots.add(MsgSlot(built, emptyList(), emptyList()))
                publishedRowCounts.append(0)
                searchCounts.append(0)
            }
            if (rescanFirstTool) {
                firstToolMsgIdx = slots.indexOfFirst { it.built.tools.firstRowOffset >= 0 }
            }
            val newWork = currentWorkRow(finished, interrupted)
            val newFooter =
                if (finished && lastAssistantIdx >= 0) buildFooterRow(turnId, members[lastAssistantIdx].info)
                else null
            val edges = RowPatchEdges(oldCount, oldFirstTool, oldWork, newWork, newFooter)
            patchRows(existingDirty, dirtySet, edges)
            patchSearch(existingDirty, oldCount)
        }

        private fun applySlotStats(i: Int, m: MsgEntry, old: MsgBuild?, next: MsgBuild): Boolean {
            totalCalls += next.tools.calls - (old?.tools?.calls ?: 0)
            totalFailed += next.tools.failed - (old?.tools?.failed ?: 0)
            totalRunning += next.tools.running - (old?.tools?.running ?: 0)
            if (next.hasLivePart) liveMsgIndices.add(i) else liveMsgIndices.remove(i)
            if (next.hasFileSearch) fileMsgIndices.add(i) else fileMsgIndices.remove(i)
            updateLastAssistant(i, m)
            if (next.tools.firstRowOffset >= 0) {
                if (firstToolMsgIdx < 0 || i < firstToolMsgIdx) firstToolMsgIdx = i
                return false
            }
            return i == firstToolMsgIdx
        }

        private fun updateLastAssistant(i: Int, m: MsgEntry) {
            if (m.info.role == Role.Assistant) {
                if (i > lastAssistantIdx) lastAssistantIdx = i
            } else if (i == lastAssistantIdx) {
                lastAssistantIdx = -1
                val members = turns.last().second
                for (k in i - 1 downTo 0) {
                    if (members[k].info.role == Role.Assistant) {
                        lastAssistantIdx = k
                        break
                    }
                }
            }
        }

        private fun currentWorkRow(finished: Boolean, interrupted: Boolean): WorkLineRow? {
            if (firstToolMsgIdx < 0) return null
            val tools = ToolCounts(totalCalls, totalFailed, totalRunning, 0)
            return buildWorkLineRow(turnId, tools, finished, interrupted)
        }

        private fun patchRows(
            existingDirty: List<Int>,
            dirtySet: Set<Int>,
            edges: RowPatchEdges,
        ) {
            val buf = RowEditBuffer(fullList, fullPositions, counters)
            if (footerRow != null && edges.newFooter == null) {
                buf.removeFooter(footerRow!!)
                footerRow = null
            }
            val workOwnerMoved = edges.oldFirstTool != firstToolMsgIdx
            val workChanged = edges.oldWork !== edges.newWork
            val workOwnerDirty = TurnPatchOps.isWorkOwnerDirty(firstToolMsgIdx, edges.oldCount, dirtySet)
            val workInPlace = TurnPatchOps.canReplaceWorkInPlace(workOwnerMoved, workChanged, workOwnerDirty, edges)
            val skipOldOwner =
                if (workOwnerMoved && edges.oldFirstTool >= 0) {
                    // Remove old WorkLineRow before inserting the new one so pos["work:$turnId"] never collides.
                    spliceSlot(buf, edges.oldFirstTool, slots[edges.oldFirstTool].built.rows)
                    edges.oldFirstTool
                } else {
                    -1
                }
            val workNeedsSlot = workOwnerMoved || (workChanged && !workInPlace)
            val extraWork = if (workNeedsSlot && firstToolMsgIdx >= 0) firstToolMsgIdx else -1
            val toPatch = TurnPatchOps.collectRowPatchIndices(existingDirty, edges.oldCount, slots.size, extraWork)
            for (i in toPatch) {
                if (i == skipOldOwner) continue
                spliceSlot(buf, i, publishedRowsFor(i, edges.newWork))
            }
            if (workInPlace) {
                val slot = slots[firstToolMsgIdx]
                val split = slot.built.tools.firstRowOffset
                val at = prefix.list.size + publishedRowCounts.sumBefore(firstToolMsgIdx) + split
                buf.replaceWorkAt(at, slot, split, edges.newWork!!)
            }
            workRow = edges.newWork
            footerRow = buf.finishFooter(footerRow, edges.newFooter)
            fullList = buf.commitList()
            fullPositions = buf.commitPos()
        }

        private fun publishedRowsFor(i: Int, newWork: WorkLineRow?): List<TranscriptRow> {
            val slot = slots[i]
            return if (i == firstToolMsgIdx && newWork != null) {
                TurnPatchOps.composeWithWork(slot.built.rows, slot.built.tools.firstRowOffset, newWork)
            } else {
                slot.built.rows
            }
        }

        private fun spliceSlot(buf: RowEditBuffer, i: Int, newPub: List<TranscriptRow>) {
            val slot = slots[i]
            val at = prefix.list.size + publishedRowCounts.sumBefore(i)
            buf.spliceRows(at, slot.publishedRows, newPub)
            slot.publishedRows = newPub
            publishedRowCounts.set(i, newPub.size)
        }

        private fun patchSearch(existingDirty: List<Int>, oldCount: Int) {
            val newAnchor = computeFileAnchor()
            val anchorChanged = newAnchor != fileAnchor
            fileAnchor = newAnchor
            val extra = if (anchorChanged) fileMsgIndices else emptySet()
            val indices = TurnPatchOps.collectSearchPatchIndices(existingDirty, oldCount, slots.size, extra)
            if (indices.isEmpty()) return
            var searchB: PersistentList.Builder<SearchText>? = null
            for (i in indices) {
                val slot = slots[i]
                val resolved = TurnPatchOps.resolveSearch(slot.built.rawSearch, fileAnchor)
                if (slot.search != resolved) {
                    val builder = searchB ?: fullSearch.builder().also { searchB = it }
                    val at = prefix.search.size + searchCounts.sumBefore(i)
                    TurnPatchOps.spliceSearch(builder, at, slot.search, resolved)
                    slot.search = resolved
                    searchCounts.set(i, resolved.size)
                }
            }
            if (searchB != null) fullSearch = searchB.build()
        }

        private fun computeFileAnchor(): String? {
            val base = prefix.list.size
            val promptKey = "prompt:$turnId"
            return when {
                footerRow != null -> "footer:$turnId"
                (fullPositions[promptKey] ?: -1) >= base -> promptKey
                fullList.size > base -> fullList[base].key
                else -> null
            }
        }
    }

    /** The reasoning part's whole thought text, copied once per part version and counted once. */
    private fun thoughtTextOf(pe: PartEntry): String {
        val cached = pe.thoughtText
        if (cached != null && pe.thoughtVersion == pe.version) return cached
        val made = pe.raw?.toString().orEmpty()
        pe.thoughtText = made
        pe.thoughtVersion = pe.version
        counters.thoughtChars += made.length
        return made
    }

    /**
     * Find's join of a non-reasoning part's own text, made once per part version and counted once. A part with one
     * non-blank piece gets that String itself, not a joined copy (B-CHAT-096: a long chat keeps one copy of it).
     */
    private fun searchJoinOf(pe: PartEntry): String {
        val cached = pe.searchJoin
        if (cached != null && pe.searchVersion == pe.version) return cached
        val pieces = listOf(pe.part.searchText, pe.raw?.toString().orEmpty()).filter { it.isNotBlank() }
        val made = pieces.singleOrNull() ?: pieces.joinToString("\n")
        pe.searchJoin = made
        pe.searchVersion = pe.version
        counters.searchChars += made.length
        return made
    }

    private fun noticeKindOf(p: Part): NoticeKind =
        NoticeKind.entries.firstOrNull { it.name == p.text } ?: NoticeKind.Other

    private fun addBlocks(
        rows: MutableList<TranscriptRow>,
        turnId: String,
        pe: PartEntry,
        live: Boolean,
    ) {
        val blocks = pe.blocks ?: return
        val origin = if (pe.streamed) Origin.Streamed else Origin.Loaded
        if (pe.rowsGeneration != blocks.generation) {
            pe.settledRows.clear()
            pe.tailRow = null
            pe.rowsGeneration = blocks.generation
        }
        val settled = blocks.settledBlocks
        for (i in pe.settledRows.size until settled.size) {
            val b = settled[i]
            pe.settledRows +=
                BlockRow(
                    "b:${pe.blockKeyBase}:${b.start}",
                    turnId,
                    b.kind,
                    pe.part.id,
                    b.start,
                    b.text,
                    false,
                    false,
                    origin,
                    b.continued,
                    b.continues,
                    b.depth,
                )
        }
        rows.addAll(pe.settledRows)
        val before = blocks.tailReparses
        val charsBefore = blocks.tailChars
        val tail = blocks.tail()
        counters.tailReparses += blocks.tailReparses - before
        counters.tailChars += blocks.tailChars - charsBefore
        if (tail == null) return
        val prev = pe.tailRow
        val row =
            if (
                prev != null &&
                    prev.start == tail.start &&
                    prev.text == tail.text &&
                    prev.live == live &&
                    prev.kind == tail.kind &&
                    prev.open == tail.open &&
                    prev.continued == tail.continued &&
                    prev.depth == tail.depth
            ) {
                prev
            } else {
                BlockRow(
                    "b:${pe.blockKeyBase}:${tail.start}",
                    turnId,
                    tail.kind,
                    pe.part.id,
                    tail.start,
                    tail.text,
                    live,
                    tail.open,
                    origin,
                    tail.continued,
                    depth = tail.depth,
                )
            }
        pe.tailRow = row
        rows += row
    }

    /** Equal row → the previous instance, so the list skips it by identity. */
    private fun <T : TranscriptRow> reuse(row: T): T {
        val old = rowCache[row.key]
        @Suppress("UNCHECKED_CAST") if (old != null && old == row) return old as T
        rowCache[row.key] = row
        return row
    }

    private fun deltaKey(messageId: String, partId: String) = "$messageId\u0000$partId"

    private companion object {
        const val REGROUP_ALL = -1
        const val NOTHING_CHANGED = Int.MAX_VALUE
        const val MAX_DEFERRED_KEYS = 256
        const val MAX_DEFERRED_CHARS = 1 shl 20

        /** The finish reasons that end a turn (RunResult's Completed); "tool-calls" and none do not. */
        val FINAL_FINISHES = setOf("stop", "end_turn", "end-turn")
    }
}

/**
 * QA wave 4 N3: the error a stopped step carries (OC2 `Step interrupted`, OC1
 * `MessageAbortedError`).
 */
internal fun isStopError(text: String): Boolean = STOP_TEXT.containsMatchIn(text)

private val STOP_TEXT =
    Regex(
        "^\\s*(the )?(step|run|tool execution|operation|request)?\\s*(was )?(interrupted|aborted)\\b|MessageAbortedError",
        RegexOption.IGNORE_CASE,
    )

private class RawSearch(
    val rowKey: String?,
    val sourceId: String,
    val text: String,
)

private class ToolCounts(
    val calls: Int,
    val failed: Int,
    val running: Int,
    val firstRowOffset: Int,
)

private class MsgBuild(
    val rows: List<TranscriptRow>,
    val rawSearch: List<RawSearch>,
    val tools: ToolCounts,
    val hasLivePart: Boolean,
    val hasFileSearch: Boolean,
)

private class MsgBuildAcc(val sentFiles: List<PromptFile>) {
    val rows: ArrayList<TranscriptRow> = ArrayList()
    var rawSearch: ArrayList<RawSearch>? = null
    var calls: Int = 0
    var failed: Int = 0
    var running: Int = 0
    var firstToolOffset: Int = -1
    var hasLivePart: Boolean = false
    var hasFileSearch: Boolean = false
    var filesShown: Boolean = sentFiles.isEmpty()

    fun addSearch(rowKey: String?, sourceId: String, text: String) {
        val list = rawSearch ?: ArrayList<RawSearch>().also { rawSearch = it }
        list += RawSearch(rowKey, sourceId, text)
    }

    fun finish(): MsgBuild =
        MsgBuild(
            rows = rows,
            rawSearch = rawSearch ?: emptyList(),
            tools = ToolCounts(calls, failed, running, firstToolOffset),
            hasLivePart = hasLivePart,
            hasFileSearch = hasFileSearch,
        )
}

private class MsgSlot(
    var built: MsgBuild,
    var publishedRows: List<TranscriptRow>,
    var search: List<SearchText>,
)

private class PrefixSnapshot(
    val list: PersistentList<TranscriptRow>,
    val positions: PersistentMap<String, Int>,
    val search: PersistentList<SearchText>,
) {
    fun matches(
        otherList: PersistentList<TranscriptRow>,
        otherPos: PersistentMap<String, Int>,
        otherSearch: PersistentList<SearchText>,
    ): Boolean = list === otherList && positions === otherPos && search === otherSearch
}

private class RowPatchEdges(
    val oldCount: Int,
    val oldFirstTool: Int,
    val oldWork: WorkLineRow?,
    val newWork: WorkLineRow?,
    val newFooter: FooterRow?,
)

private class RowEditBuffer(
    private val baseList: PersistentList<TranscriptRow>,
    private val basePos: PersistentMap<String, Int>,
    private val counters: TranscriptCounters,
) {
    private var listB: PersistentList.Builder<TranscriptRow>? = null
    private var posB: PersistentMap.Builder<String, Int>? = null

    fun list(): PersistentList.Builder<TranscriptRow> =
        listB ?: baseList.builder().also { listB = it }

    fun pos(): PersistentMap.Builder<String, Int> =
        posB ?: basePos.builder().also { posB = it }

    fun commitList(): PersistentList<TranscriptRow> = listB?.build() ?: baseList

    fun commitPos(): PersistentMap<String, Int> = posB?.build() ?: basePos

    fun removeFooter(oldFooter: FooterRow) {
        val list = list()
        list.removeAt(list.lastIndex)
        pos().remove(oldFooter.key)
        counters.rowWrites += 1
    }

    fun replaceWorkAt(at: Int, slot: MsgSlot, split: Int, newWork: WorkLineRow) {
        list()[at] = newWork
        val pub = slot.publishedRows
        if (pub is ArrayList<TranscriptRow>) pub[split] = newWork
        counters.rowWrites += 2
    }

    fun finishFooter(current: FooterRow?, newFooter: FooterRow?): FooterRow? {
        val changed = current != null && newFooter != null && current !== newFooter
        if (current == null && newFooter != null) {
            val list = list()
            pos()[newFooter.key] = list.size
            list.add(newFooter)
            counters.rowWrites += 1
        } else if (changed) {
            val list = list()
            list[list.lastIndex] = newFooter!!
            counters.rowWrites += 2
        }
        return newFooter
    }

    fun spliceRows(at: Int, oldRows: List<TranscriptRow>, newRows: List<TranscriptRow>) {
        var lead = 0
        while (lead < oldRows.size && lead < newRows.size && oldRows[lead] === newRows[lead]) {
            lead++
        }
        if (lead == oldRows.size && lead == newRows.size) return
        val oldRem = oldRows.size - lead
        val newRem = newRows.size - lead
        val start = at + lead
        if (oldRem == newRem) {
            replaceSameCount(start, oldRows, newRows, lead)
            return
        }
        val list = list()
        val pos = pos()
        val tailStart = start + oldRem
        val tail =
            if (tailStart < list.size) ArrayList(list.subList(tailStart, list.size)) else emptyList()
        for (i in list.lastIndex downTo start) {
            val removed = list.removeAt(i)
            pos.remove(removed.key)
        }
        for (i in lead until newRows.size) {
            val row = newRows[i]
            pos[row.key] = list.size
            list.add(row)
        }
        for (row in tail) {
            pos[row.key] = list.size
            list.add(row)
        }
        counters.rowWrites += (oldRem + tail.size) + (newRem + tail.size)
    }

    private fun replaceSameCount(
        start: Int,
        oldRows: List<TranscriptRow>,
        newRows: List<TranscriptRow>,
        lead: Int,
    ) {
        val list = list()
        val pos = pos()
        val count = oldRows.size - lead
        for (k in 0 until count) {
            val o = oldRows[lead + k]
            val n = newRows[lead + k]
            if (o !== n && o.key != n.key) pos.remove(o.key)
        }
        for (k in 0 until count) {
            val o = oldRows[lead + k]
            val n = newRows[lead + k]
            if (o !== n) {
                list[start + k] = n
                if (o.key != n.key) pos[n.key] = start + k
                counters.rowWrites += 2
            }
        }
    }
}

/**
 * Fenwick tree (Binary Indexed Tree) of per-message row or Find counts inside the newest turn, so
 * offsets for any message update or append stay O(log messages) and O(1) at the tail.
 */
private class PrefixCounts {
    private var size = 0
    private var values = IntArray(INITIAL_CAPACITY)
    private var tree = IntArray(INITIAL_CAPACITY + 1)
    private var total = 0

    fun append(count: Int) {
        if (size == values.size) grow()
        val idx = size++
        values[idx] = count
        total += count
        addTree(idx + 1, count)
    }

    fun set(idx: Int, count: Int) {
        val delta = count - values[idx]
        if (delta == 0) return
        values[idx] = count
        total += delta
        addTree(idx + 1, delta)
    }

    fun sumBefore(idx: Int): Int {
        if (idx == size - 1 && idx >= 0) return total - values[idx]
        var i = idx
        var sum = 0
        while (i > 0) {
            sum += tree[i]
            i -= i and -i
        }
        return sum
    }

    private fun addTree(start: Int, delta: Int) {
        var i = start
        val limit = tree.size
        while (i < limit) {
            tree[i] += delta
            i += i and -i
        }
    }

    private fun grow() {
        val newCap = values.size * 2
        values = values.copyOf(newCap)
        val next = IntArray(newCap + 1)
        for (i in 1..newCap) {
            if (i <= size) next[i] += values[i - 1]
            val parent = i + (i and -i)
            if (parent <= newCap) next[parent] += next[i]
        }
        tree = next
    }

    private companion object {
        const val INITIAL_CAPACITY = 16
    }
}

private object TurnPatchOps {
    fun fileAnchorOf(turnId: String, hasFooter: Boolean, rows: List<TranscriptRow>): String? {
        val promptKey = "prompt:$turnId"
        return when {
            hasFooter -> "footer:$turnId"
            rows.any { it.key == promptKey } -> promptKey
            else -> rows.firstOrNull()?.key
        }
    }

    fun sortedIndices(set: Set<Int>): List<Int> =
        if (set.size <= 1) set.toList() else set.sorted()

    fun collectExistingDirty(
        dirty: Set<Int>,
        oldCount: Int,
        finishedChanged: Boolean,
        liveMsgIndices: Set<Int>,
    ): Set<Int> {
        if (!finishedChanged && dirty.all { it < oldCount }) return dirty
        val out = HashSet<Int>(dirty.size + liveMsgIndices.size)
        for (idx in dirty) if (idx < oldCount) out.add(idx)
        if (finishedChanged) out.addAll(liveMsgIndices)
        return out
    }

    fun isWorkOwnerDirty(firstToolMsgIdx: Int, oldCount: Int, dirtySet: Set<Int>): Boolean {
        val touched = firstToolMsgIdx >= oldCount || firstToolMsgIdx in dirtySet
        return firstToolMsgIdx >= 0 && touched
    }

    fun canReplaceWorkInPlace(
        workOwnerMoved: Boolean,
        workChanged: Boolean,
        workOwnerDirty: Boolean,
        edges: RowPatchEdges,
    ): Boolean {
        val bothPresent = edges.oldWork != null && edges.newWork != null
        val sameCleanOwner = !workOwnerMoved && !workOwnerDirty
        return sameCleanOwner && workChanged && bothPresent
    }

    fun collectRowPatchIndices(
        existingDirty: List<Int>,
        oldCount: Int,
        slotCount: Int,
        extraWorkIdx: Int,
    ): List<Int> {
        if (oldCount == slotCount && extraWorkIdx < 0) return existingDirty
        val set = HashSet<Int>(existingDirty.size + (slotCount - oldCount) + 1)
        set.addAll(existingDirty)
        for (i in oldCount until slotCount) set.add(i)
        if (extraWorkIdx >= 0) set.add(extraWorkIdx)
        return sortedIndices(set)
    }

    fun collectSearchPatchIndices(
        existingDirty: List<Int>,
        oldCount: Int,
        slotCount: Int,
        extra: Set<Int>,
    ): List<Int> {
        if (oldCount == slotCount && extra.isEmpty()) return existingDirty
        val set = HashSet<Int>(existingDirty.size + (slotCount - oldCount) + extra.size)
        set.addAll(existingDirty)
        for (i in oldCount until slotCount) set.add(i)
        set.addAll(extra)
        return sortedIndices(set)
    }

    fun resolveSearch(raw: List<RawSearch>, fileAnchor: String?): List<SearchText> {
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<SearchText>(raw.size)
        for (item in raw) {
            val key = item.rowKey ?: fileAnchor ?: continue
            out += SearchText(key, item.sourceId, item.text)
        }
        return out
    }

    fun composeWithWork(
        rows: List<TranscriptRow>,
        split: Int,
        work: WorkLineRow,
    ): ArrayList<TranscriptRow> {
        val out = ArrayList<TranscriptRow>(rows.size + 1)
        for (i in 0 until split) out += rows[i]
        out += work
        for (i in split until rows.size) out += rows[i]
        return out
    }

    fun spliceSearch(
        list: PersistentList.Builder<SearchText>,
        at: Int,
        oldSearch: List<SearchText>,
        newSearch: List<SearchText>,
    ) {
        var lead = 0
        while (lead < oldSearch.size && lead < newSearch.size && oldSearch[lead] == newSearch[lead]) {
            lead++
        }
        if (lead == oldSearch.size && lead == newSearch.size) return
        val oldRem = oldSearch.size - lead
        val newRem = newSearch.size - lead
        val start = at + lead
        if (oldRem == newRem) {
            for (k in 0 until oldRem) {
                val n = newSearch[lead + k]
                if (oldSearch[lead + k] != n) list[start + k] = n
            }
            return
        }
        val tailStart = start + oldRem
        val tail =
            if (tailStart < list.size) ArrayList(list.subList(tailStart, list.size)) else emptyList()
        for (i in list.lastIndex downTo start) list.removeAt(i)
        for (i in lead until newSearch.size) list.add(newSearch[i])
        for (item in tail) list.add(item)
    }
}
