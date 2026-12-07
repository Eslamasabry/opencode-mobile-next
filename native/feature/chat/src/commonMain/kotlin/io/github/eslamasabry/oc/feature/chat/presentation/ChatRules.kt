package io.github.eslamasabry.oc.feature.chat.presentation

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.engine.transcript.state.BlockRow
import io.github.eslamasabry.oc.engine.transcript.state.FooterRow
import io.github.eslamasabry.oc.engine.transcript.state.NewestFirst
import io.github.eslamasabry.oc.engine.transcript.state.PromptRow
import io.github.eslamasabry.oc.engine.transcript.state.RowKind
import io.github.eslamasabry.oc.feature.chat.world.ChatServerWait
import io.github.eslamasabry.oc.engine.transcript.state.RunFacts
import io.github.eslamasabry.oc.engine.transcript.state.RunOutcome
import io.github.eslamasabry.oc.engine.transcript.state.SearchText
import io.github.eslamasabry.oc.engine.transcript.state.ThoughtRow
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptState
import io.github.eslamasabry.oc.feature.chat.world.ChatLink
import io.github.eslamasabry.oc.feature.chat.world.ChatLoad
import io.github.eslamasabry.oc.feature.chat.world.PendingSend
import io.github.eslamasabry.oc.feature.chat.world.PendingState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentList

/*
 * The chat screen's pure rules. Each is O(the side table) or O(one turn) except where it says otherwise; none parses
 * Markdown, sorts rows or builds text for display. Every rule is table-tested in commonTest.
 */

/**
 * The message a row belongs to. The P3 rows carry it only in their key (`prompt:<m>`,
 * `b:<m>/<p>:<s>`, `thought:<m>/<p>`); notices, work lines and footers carry none. S2-TX request: a
 * `messageId` field on every row.
 */
public object RowIds {
    public fun messageIdOf(row: TranscriptRow): String? =
        when (row) {
            is PromptRow ->
                row.key.removePrefix("prompt:").takeIf { it.isNotEmpty() && it != row.key }
            is BlockRow -> row.key.between("b:", "/")
            is ThoughtRow -> row.key.between("thought:", "/")
            else -> null
        }

    private fun String.between(prefix: String, end: String): String? {
        if (!startsWith(prefix)) return null
        val stop = indexOf(end, prefix.length)
        return if (stop > prefix.length) substring(prefix.length, stop) else null
    }
}

/**
 * The one status line (plan 09 §6.5 order; 07 §10.1 puts the connection first). Most urgent wins;
 * ties keep first.
 */
public object StatusPick {
    public fun pick(
        link: ChatLink,
        pending: List<PendingSend>,
        run: RunFacts,
        rows: List<TranscriptRow>,
        actionFailure: Failure?,
        linkRefused: Boolean = false,
        retry: LinkRetryFacts = LinkRetryFacts.None,
    ): ChatStatusUi? {
        connectionLine(link, retry)?.let { return it }
        // The newest bubble speaks for the sends; an older failure stays on its own bubble. One whose agent needs
        // setting up says so on its bubble only: Try again here would only fail again.
        pending
            .lastOrNull { it.state == PendingState.Failed && it.setUp == null && it.signIn == null }
            ?.let {
                return ChatStatusUi(
                    "send-${it.localId}",
                    ChatStatusKind.SendFailed,
                    it.failure,
                    it.localId,
                )
            }
        // An uncertain send owns its notice and Check again button on the pending bubble.
        // Repeating it here makes one send look like two failures.
        if (!run.busy && run.lastOutcome is RunOutcome.Failed && !newestTurnSaysFailed(rows)) {
            return ChatStatusUi(RUN, ChatStatusKind.RunFailed)
        }
        if (actionFailure != null)
            return ChatStatusUi(ACTION, ChatStatusKind.ActionFailed, actionFailure)
        if (linkRefused) return ChatStatusUi(LINK, ChatStatusKind.LinkRefused)
        return null
    }

    private fun connectionLine(link: ChatLink, retry: LinkRetryFacts): ChatStatusUi? {
        if (retry.suppressesConnection) return null
        return when (link) {
            ChatLink.Offline -> retry.line(CONNECTION, ChatStatusKind.Offline)
            ChatLink.Connecting -> retry.line(CONNECTION, ChatStatusKind.Connecting)
            ChatLink.Live -> null
        }
    }

    /**
     * B-CHAT-071: no second error when the reply already says why (its footer is a failed one).
     * O(newest turn).
     */
    internal fun newestTurnSaysFailed(rows: List<TranscriptRow>): Boolean {
        val turn = rows.firstOrNull()?.turnId ?: return false
        for (row in rows) {
            if (row.turnId != turn) return false
            if (row is FooterRow) return row.failed
        }
        return false
    }

    public const val CONNECTION: String = "connection"
    public const val RUN: String = "run"
    public const val ACTION: String = "action"
    public const val LINK: String = "link"
}

/**
 * One find hit: [start] until [end] in the row's own text. Hits are in reading order (oldest
 * first).
 */
public data class FindHit(
    val rowKey: String,
    val start: Int,
    val end: Int,
    val sourceId: String = rowKey,
)

/**
 * The hits of one find [query] (null: Find is closed). The query changes at once and its search finishes later on
 * another lane, so hits carry the query they were made for and are used only while it is still the query asked.
 */
public data class FoundHits(val query: String?, val hits: ImmutableList<FindHit>)

/**
 * Find over the loaded rows (plan 09 §6.6; port of Flutter `TranscriptSearchIndex.search`):
 * literal, case-insensitive, non-overlapping, in reading order, over the person's prompts, reply
 * blocks and thought lines (never app words). O(rows); the ViewModel runs it off the main thread.
 * S2-TX request: `handle.search` (B-CHAT-115) replaces it.
 */
public object TranscriptFind {
    public fun search(
        state: TranscriptState,
        query: String,
    ): ImmutableList<FindHit> {
        val q = query.trim()
        if (q.isEmpty()) return persistentListOf()
        val extra = state.searchText.groupBy { it.rowKey }
        val hits = ArrayList<FindHit>()
        for (row in state.rows.asReversed()) appendRowHits(row, extra[row.key], q, hits)
        return hits.toImmutableList()
    }

    public fun search(rows: List<TranscriptRow>, query: String): ImmutableList<FindHit> {
        val q = query.trim()
        if (q.isEmpty()) return persistentListOf()
        val hits = ArrayList<FindHit>()
        for (i in rows.indices.reversed()) appendRowHits(rows[i], null, q, hits)
        return hits.toImmutableList()
    }

    internal fun appendRowHits(
        row: TranscriptRow,
        sources: List<SearchText>?,
        q: String,
        out: MutableList<FindHit>,
    ) {
        if (sources == null) {
            val text = searchable(row) ?: return
            var at = text.indexOf(q, 0, ignoreCase = true)
            while (at >= 0) {
                out += FindHit(row.key, at, at + q.length)
                at = text.indexOf(q, at + q.length, ignoreCase = true)
            }
            return
        }
        for (source in sources) {
            var at = source.text.indexOf(q, ignoreCase = true)
            while (at >= 0) {
                out += FindHit(row.key, at, at + q.length, source.sourceId)
                at = source.text.indexOf(q, at + q.length, ignoreCase = true)
            }
        }
    }

    internal fun searchable(row: TranscriptRow): String? =
        when (row) {
            is PromptRow -> row.text
            is BlockRow -> row.text
            is ThoughtRow -> row.firstLine
            else -> null
        }

    /**
     * Flutter `_syncFind`: the current hit is kept by identity across updates (streaming, older
     * pages, deletion); when it is gone the cursor stays at its number, clamped. Returns the new
     * cursor (-1 with no hits).
     */
    public fun keep(hits: List<FindHit>, key: FindHit?, cursor: Int): Int {
        if (hits.isEmpty()) return -1
        val kept =
            when {
                key == null -> -1
                hits is IndexedFindHits -> hits.indexOfHit(key)
                else -> hits.indexOf(key)
            }
        return if (kept >= 0) kept else cursor.coerceIn(0, hits.size - 1)
    }

    /**
     * Which match of its own text the hit at [cursor] is: how many hits of the same row and text come before it
     * (0 for the first). The transcript marks that match, counted the same way in what it draws.
     */
    public fun ordinalOf(hits: List<FindHit>, cursor: Int): Int =
        if (hits is IndexedFindHits) hits.ordinalAt(cursor)
        else {
            val hit = hits.getOrNull(cursor)
            if (hit == null) 0
            else hits.subList(0, cursor).count { it.rowKey == hit.rowKey && it.sourceId == hit.sourceId }
        }

    /** Next (+1) or previous (-1), wrapping (Flutter `_navigateFind`). */
    public fun step(size: Int, cursor: Int, by: Int): Int =
        if (size == 0) -1 else ((cursor + by) % size + size) % size
}

/** Shared helper for reading the newest turn's tail of [TranscriptState.searchText] in O(live). */
internal object SearchTailIndex {
    @Suppress("UNCHECKED_CAST")
    fun settledRowsOf(rows: ImmutableList<TranscriptRow>): PersistentList<TranscriptRow>? =
        (rows as? NewestFirst<*>)?.settled as? PersistentList<TranscriptRow>

    /**
     * Splits [state.searchText] into settled prefix `[0, boundary)` and live tail `[boundary, size)`.
     * Returns `-1` when a settled entry appears after a non-settled entry.
     */
    fun settledBoundary(state: TranscriptState, settledSize: Int): Int {
        val search = state.searchText
        var boundary = 0
        var sawLive = false
        for (i in 0 until search.size) {
            val pos = state.positions[search[i].rowKey]
            val inSettled = pos != null && pos < settledSize
            if (inSettled) {
                if (sawLive) return -1
                boundary = i + 1
            } else {
                sawLive = true
            }
        }
        return boundary
    }

    /** Reads only the live tail `[boundary, size)`, or returns null if the settled prefix invariant failed. */
    fun readLiveTail(
        state: TranscriptState,
        settledSize: Int,
        boundary: Int,
        lastSettledEntry: SearchText?,
    ): List<SearchText>? {
        val search = state.searchText
        val validHeader =
            boundary >= 0 &&
                search.size >= boundary &&
                (boundary == 0 || search[boundary - 1] == lastSettledEntry)
        if (!validHeader) return null
        val tailSize = search.size - boundary
        val out = ArrayList<SearchText>(tailSize)
        var ok = true
        for (i in boundary until search.size) {
            val entry = search[i]
            val pos = state.positions[entry.rowKey]
            if (pos != null && pos < settledSize) {
                ok = false
                break
            }
            out += entry
        }
        return if (ok) out else null
    }
}

/** Immutable Find hit list with O(1) settled hit lookup and ordinal calculation. */
internal class IndexedFindHits(
    private val all: PersistentList<FindHit>,
    private val settled: SettledFindIndex,
) : AbstractList<FindHit>(), ImmutableList<FindHit> {
    override val size: Int
        get() = all.size

    override fun get(index: Int): FindHit = all[index]

    override fun subList(fromIndex: Int, toIndex: Int): ImmutableList<FindHit> =
        all.subList(fromIndex, toIndex)

    fun indexOfHit(key: FindHit): Int = settled.index[key] ?: liveIndexOf(key)

    private fun liveIndexOf(key: FindHit): Int {
        var found = -1
        for (i in settled.hits.size until all.size) {
            if (all[i] == key) {
                found = i
                break
            }
        }
        return found
    }

    fun ordinalAt(cursor: Int): Int =
        when {
            cursor !in 0 until all.size -> 0
            cursor < settled.hits.size -> settled.ordinals[cursor]
            else -> {
                val hit = all[cursor]
                var count = settled.keySourceCounts[hit.rowKey to hit.sourceId] ?: 0
                for (i in settled.hits.size until cursor) {
                    val prior = all[i]
                    if (prior.rowKey == hit.rowKey && prior.sourceId == hit.sourceId) count++
                }
                count
            }
        }

    override fun equals(other: Any?): Boolean =
        (other is IndexedFindHits && all === other.all) || super.equals(other)

    override fun hashCode(): Int = super.hashCode()
}

internal class SettledFindIndex(
    val settledRows: PersistentList<TranscriptRow>,
    val query: String,
    val searchBoundary: Int,
    val lastSettledSearch: SearchText?,
    val hits: PersistentList<FindHit>,
) {
    val index: Map<FindHit, Int>
    val ordinals: IntArray
    val keySourceCounts: Map<Pair<String, String>, Int>

    init {
        val byHit = HashMap<FindHit, Int>(hits.size)
        val ord = IntArray(hits.size)
        val counts = HashMap<Pair<String, String>, Int>()
        for (i in 0 until hits.size) {
            val h = hits[i]
            if (h !in byHit) byHit[h] = i
            val pair = h.rowKey to h.sourceId
            val c = counts[pair] ?: 0
            ord[i] = c
            counts[pair] = c + 1
        }
        index = byHit
        ordinals = ord
        keySourceCounts = counts
    }
}

/** Per-lane Find cache that reuses settled hits while [NewestFirst.settled] and query stay the same. */
internal class IncrementalFindCache {
    private var cached: SettledFindIndex? = null

    fun search(state: TranscriptState, query: String): ImmutableList<FindHit> {
        val q = query.trim()
        val settledRows = if (q.isEmpty()) null else SearchTailIndex.settledRowsOf(state.rows)
        val result =
            when {
                q.isEmpty() -> persistentListOf()
                settledRows == null -> fallback(state, query)
                else -> searchIncremental(state, settledRows, query, q)
            }
        return result
    }

    private fun searchIncremental(
        state: TranscriptState,
        settledRows: PersistentList<TranscriptRow>,
        query: String,
        q: String,
    ): ImmutableList<FindHit> {
        val current =
            cached?.takeIf { it.settledRows === settledRows && it.query == q }
                ?: buildSettled(state, settledRows, q)?.also { cached = it }
        val liveTail =
            current?.let {
                SearchTailIndex.readLiveTail(state, settledRows.size, it.searchBoundary, it.lastSettledSearch)
            }
        if (current == null || liveTail == null) return fallback(state, query)
        val liveExtra = if (liveTail.isEmpty()) emptyMap() else liveTail.groupBy { it.rowKey }
        val liveCount = state.rows.size - settledRows.size
        val liveHits = ArrayList<FindHit>()
        for (i in liveCount - 1 downTo 0) {
            val row = state.rows[i]
            TranscriptFind.appendRowHits(row, liveExtra[row.key], q, liveHits)
        }
        val all = if (liveHits.isEmpty()) current.hits else current.hits.addAll(liveHits)
        return IndexedFindHits(all, current)
    }

    private fun fallback(state: TranscriptState, query: String): ImmutableList<FindHit> {
        cached = null
        return TranscriptFind.search(state, query)
    }

    private fun buildSettled(
        state: TranscriptState,
        settledRows: PersistentList<TranscriptRow>,
        q: String,
    ): SettledFindIndex? {
        val boundary = SearchTailIndex.settledBoundary(state, settledRows.size)
        if (boundary < 0) return null
        val extra = HashMap<String, MutableList<SearchText>>()
        var lastSearch: SearchText? = null
        for (i in 0 until boundary) {
            val entry = state.searchText[i]
            extra.getOrPut(entry.rowKey) { ArrayList() }.add(entry)
            lastSearch = entry
        }
        val hits = ArrayList<FindHit>()
        for (i in 0 until settledRows.size) {
            val row = settledRows[i]
            TranscriptFind.appendRowHits(row, extra[row.key], q, hits)
        }
        return SettledFindIndex(settledRows, q, boundary, lastSearch, hits.toPersistentList())
    }
}

/** One action list per message for every way in (plan 09 §6.6), in menu order, destructive last. */
public object MessageActions {
    public fun of(
        kind: TargetKind,
        caps: ChatCapabilitiesUi,
        busy: Boolean,
        messageId: String?,
        hasText: Boolean,
    ): ImmutableList<MessageAction> = of(kind, caps, busy, messageId, hasText, feel = false)

    /**
     * P12-CHAT-FEEL, Flutter `_messageContextActions` order: Copy, Share, Select text, Edit and
     * resend (prompt), Send again (prompt, not while a reply runs: steer, never queue), Fork
     * (prompt), Undo from here (a saved prompt, the server undoes, not while a reply runs), Delete
     * last. [feel] = false keeps the slice-2 list.
     */
    public fun of(
        kind: TargetKind,
        caps: ChatCapabilitiesUi,
        busy: Boolean,
        messageId: String?,
        hasText: Boolean,
        feel: Boolean,
    ): ImmutableList<MessageAction> {
        val out = ArrayList<MessageAction>(8)
        val prompt = kind == TargetKind.Prompt
        if (hasText) out += MessageAction.Copy
        if (feel && hasText) out += MessageAction.Share
        if (feel && hasText) out += MessageAction.SelectText
        if (feel && hasText) out += MessageAction.Quote
        if (kind == TargetKind.Reply && hasText) out += MessageAction.ReadAloud
        if (feel && prompt && hasText) out += MessageAction.EditAndResend
        if (prompt && hasText && !busy) out += MessageAction.SendAgain
        if (prompt && caps.fork && messageId != null) out += MessageAction.Fork
        if (kind == TargetKind.Reply && caps.changes && messageId != null)
            out += MessageAction.Changes
        if (prompt && caps.undo && messageId != null && !busy) out += MessageAction.UndoFromHere
        if (caps.deleteMessage && messageId != null) out += MessageAction.Delete
        return out.toImmutableList()
    }
}

/**
 * Copy reply (plan 09 §6.6): the turn's assistant prose in order, notices, thoughts and work lines
 * skipped, the person's words verbatim. P3 blocks drop the blank lines between them, so blocks are
 * joined with one blank line. S2-TX request: the part's own text, so the copy is byte-exact.
 * O(rows).
 */
public object ReplyText {
    public fun of(rows: List<TranscriptRow>, turnId: String): String? {
        val parts = ArrayList<String>()
        var part: String? = null
        var previous: BlockRow? = null
        val sb = StringBuilder()
        for (i in rows.indices.reversed()) {
            val row = rows[i] as? BlockRow ?: continue
            if (row.turnId != turnId) continue
            if (part != row.partId && sb.isNotEmpty()) {
                parts += sb.toString()
                sb.clear()
                previous = null
            }
            part = row.partId
            // Chunks of one long block were cut at a line end: they join with that one newline, so
            // a fence or a
            // line continuation pastes back exactly as written; chunks cut before a word (Issue #175) join
            // with nothing. Separate blocks keep their blank line.
            val joint = previous?.takeIf { it.continues && row.continued }?.joinTo(row)
            if (sb.isNotEmpty()) sb.append(joint ?: "\n\n")
            sb.append(row.text)
            previous = row
        }
        if (sb.isNotEmpty()) parts += sb.toString()
        return parts.joinToString("\n\n").takeIf { it.isNotBlank() }
    }
}

/**
 * Read acknowledgement (plan 09 §6.7): only while loaded, without a load error, at the live edge.
 */
public object ReadAck {
    public fun allowed(load: ChatLoad, atLiveEdge: Boolean): Boolean =
        load is ChatLoad.Live && atLiveEdge
}

/**
 * `LandOnFailure` (plan 09 §6.7): the newest failed turn's footer. O(rows) worst case, once per
 * arrival.
 */
public object Landing {
    public fun newestFailedKey(rows: List<TranscriptRow>): String? =
        rows.firstOrNull { it is FooterRow && it.failed }?.key
}

/**
 * Who owns Back, top wins (07 §3.3): menu, dialog, the find bar, then the page's own guard (§3.4),
 * then Nav3.
 */
public enum class BackStep {
    CloseMenu,
    CloseConfirm,
    CloseFind,
    SaveDraftThenLeave,
    Leave,
}

/** P12-CHAT-FEEL: a code block split into chunk rows (STREAM-FIX) copies as one block. */
public object CodeCopy {
    /**
     * The whole fence [rowKey] belongs to, without its fence lines: walks the adjacent chunk rows
     * of the same part (`continued`/`continues`). O(chunks of one block).
     */
    public fun of(rows: List<TranscriptRow>, index: Int): String? {
        val row = rows.getOrNull(index) as? BlockRow ?: return null
        if (row.kind != RowKind.Code) return null
        var newest = index
        while ((rows[newest] as BlockRow).continues) {
            val next = rows.getOrNull(newest - 1) as? BlockRow ?: break
            if (next.partId != row.partId || !next.continued) break
            newest--
        }
        var oldest = index
        while ((rows[oldest] as BlockRow).continued) {
            val prev = rows.getOrNull(oldest + 1) as? BlockRow ?: break
            if (prev.partId != row.partId || !prev.continues) break
            oldest++
        }
        val joined = (oldest downTo newest).joinToString("\n") { (rows[it] as BlockRow).text }
        return FenceText.body(joined)
    }
}

/**
 * A Markdown table longer than one STREAM-FIX chunk (plan 09 §9.1; Flutter parses the whole table):
 * only the first chunk has the header and delimiter lines, so each chunk parsed alone turned the
 * later rows into pipe-filled prose. [of] maps the rows of each such block: its first chunk's key
 * to the whole block's text (drawn there, as one table), and every later chunk's key to null (drawn
 * empty). Other rows are absent. O(rows), once per rows instance.
 */
public object LongTable {
    private val DELIMITER = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*$")

    public fun of(rows: List<TranscriptRow>): Map<String, String?> {
        var out: HashMap<String, String?>? = null
        var i = rows.lastIndex
        // Rows are newest first: a block's first chunk is its oldest (highest index).
        while (i >= 0) {
            val head = rows[i] as? BlockRow
            if (head == null) {
                i--
                continue
            }
            if (
                head.kind == RowKind.Code ||
                    head.continued ||
                    !head.continues ||
                    !opensTable(head.text)
            ) {
                i--
                continue
            }
            val sb = StringBuilder(head.text)
            val tails = ArrayList<String>()
            var j = i - 1
            var previous: BlockRow = head
            while (j >= 0 && previous.continues) {
                val next = rows[j] as? BlockRow ?: break
                if (next.partId != head.partId || !next.continued) break
                sb.append(previous.joinTo(next)).append(next.text)
                tails += next.key
                previous = next
                j--
            }
            val map = out ?: HashMap<String, String?>().also { out = it }
            map[head.key] = sb.toString()
            for (key in tails) map[key] = null
            i = j
        }
        return out ?: emptyMap()
    }

    private fun opensTable(text: String): Boolean {
        val lines = text.lineSequence().dropWhile { it.isBlank() }.take(2).toList()
        return lines.size == 2 && '|' in lines[0] && '|' in lines[1] && DELIMITER.matches(lines[1])
    }
}

/** The body of a fenced block's source: the opening ``` line and a closing fence line dropped. */
public object FenceText {
    public fun body(source: String): String {
        var lines = source.split('\n')
        // N-49: a fence inside a list item is indented with it; CommonMark takes that indent off every body line.
        val fenced = lines.firstOrNull()?.trimStart()?.startsWith("```") == true
        val indent = if (fenced) lines.first().let { it.length - it.trimStart(' ').length } else 0
        if (fenced) lines = lines.drop(1)
        if (indent > 0)
            lines = lines.map { line ->
                val lead = line.length - line.trimStart(' ').length
                line.substring(minOf(lead, indent))
            }
        if (
            lines.isNotEmpty() &&
                lines.last().trim().startsWith("```") &&
                lines.last().trim().trim('`').isEmpty()
        ) {
            lines = lines.dropLast(1)
        }
        return lines.joinToString("\n")
    }

    /** The language word after the opening fence, or null. */
    public fun info(source: String): String? {
        val first = source.substringBefore('\n').trimStart()
        if (!first.startsWith("```")) return null
        return first.trimStart('`').trim().substringBefore(' ').ifEmpty { null }
    }
}

public object BackOrder {
    public fun next(
        menuOpen: Boolean,
        confirmOpen: Boolean,
        findOpen: Boolean,
        draftUnsaved: Boolean,
    ): BackStep =
        when {
            menuOpen -> BackStep.CloseMenu
            confirmOpen -> BackStep.CloseConfirm
            findOpen -> BackStep.CloseFind
            draftUnsaved -> BackStep.SaveDraftThenLeave
            else -> BackStep.Leave
        }

    /**
     * A handler that is enabled turns off the predictive preview, so it is on only while it has
     * something to do.
     */
    public fun handles(
        menuOpen: Boolean,
        confirmOpen: Boolean,
        findOpen: Boolean,
        draftUnsaved: Boolean,
    ): Boolean = next(menuOpen, confirmOpen, findOpen, draftUnsaved) != BackStep.Leave
}

/**
 * Row kinds the person can open a message menu from (prompt long-press or tap, the reply's footer).
 */
public fun TranscriptRow.targetKind(): TargetKind? =
    when (this) {
        is PromptRow -> TargetKind.Prompt
        is FooterRow,
        is BlockRow -> TargetKind.Reply
        else -> if (kind == RowKind.Prompt) TargetKind.Prompt else null
    }

/**
 * S24-CHAT story 1 (Flutter `connectionKitStatus`): the link's retry schedule and whether its
 * server runs on this phone, as the connection line reads them at [nowMs].
 */
public data class LinkRetryFacts(
    val retryAtMs: Long? = null,
    val nowMs: Long = 0,
    val onThisPhone: Boolean = false,
    /** Why the link stopped for good (a rejected password or token), if it did. */
    val stopped: io.github.eslamasabry.oc.core.common.Failure? = null,
    /** What the page waits for while its server is not ready (open while starting); null for nothing. */
    val serverWait: io.github.eslamasabry.oc.feature.chat.world.ChatServerWait? = null,
    /** Epoch ms of the last event delivered for this conversation; null when none has arrived. */
    val lastEventAtMs: Long? = null,
    /** Why the link last ended, for the connection details' Details fold; null = the line as before. */
    val linkEnd: io.github.eslamasabry.oc.core.domain.LinkEndReason? = null,
) {
    /** Whole seconds left, rounded up (Flutter `(left.inMilliseconds / 1000).ceil()`); never below 0. */
    public val secondsLeft: Int?
        get() = retryAtMs?.let { at -> ((at - nowMs).coerceAtLeast(0) + 999).div(1000).toInt() }

    /** True while this chat delivered an event within [EVENT_GRACE_MS] of [nowMs]. */
    public val recentEvent: Boolean
        get() = lastEventAtMs?.let { nowMs - it in 0 until EVENT_GRACE_MS } == true

    /** True when recent events of this chat suppress an Offline/Connecting banner. */
    public val suppressesConnection: Boolean
        get() = recentEvent && stopped == null && serverWait != ChatServerWait.StoppedByPerson

    public fun line(id: String, kind: ChatStatusKind): ChatStatusUi =
        ChatStatusUi(
            id,
            kind,
            stopped,
            // The person's own stop has no retry and no countdown: it is a state, not a failure.
            retryInSeconds = secondsLeft.takeUnless { serverWait == ChatServerWait.StoppedByPerson },
            canRestart = onThisPhone,
            serverWait = serverWait,
            linkEnd = linkEnd,
        )

    public companion object {
        public val None: LinkRetryFacts = LinkRetryFacts()
        public const val EVENT_GRACE_MS: Long = 5_000L
    }
}

/**
 * Issue 165 (lead decision OQ-12): the message Send makes from a held quote: [passage] as a Markdown block quote, a
 * blank line, then [message] as it was typed. Outer blank lines of [passage] go; inner ones keep `>`. A blank
 * [passage] sends [message] alone; a blank [message] sends the quote alone.
 */
public fun formatQuotedReply(passage: String, message: String): String {
    val lines = passage.lines().dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
    if (lines.isEmpty()) return message
    val quote = lines.joinToString("\n") { if (it.isBlank()) ">" else "> $it" }
    return if (message.isBlank()) quote else "$quote\n\n$message"
}

/** Issue 165: the quote chip's rules, pure. */
public object QuoteRules {
    /** The chip's words: the passage's first line that has any, its runs of spaces made one. */
    public fun preview(passage: String): String =
        passage.lines().firstOrNull { it.isNotBlank() }.orEmpty().trim().replace(SPACES, " ")

    /**
     * Whether a send of [typed] takes the held quote. A command never does (it would stop being one): a bare `/word`
     * (the app's own commands are bare words) or a `/name` the server offers ([commands]) followed by its arguments.
     * The quote then waits for the next message.
     */
    public fun carries(typed: String, commands: Collection<String>): Boolean {
        val line = typed.trim()
        val word = line.substringBefore(' ').substringBefore('\n')
        return !line.startsWith("/") || (word != line && word.removePrefix("/") !in commands)
    }

    private val SPACES = Regex("\\s+")
}
