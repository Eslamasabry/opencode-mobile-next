package io.github.eslamasabry.oc.feature.chat.presentation

import io.github.eslamasabry.oc.core.common.text.PlainMarkdown
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.engine.transcript.ledger.LedgerTurn
import io.github.eslamasabry.oc.engine.transcript.state.NewestFirst
import io.github.eslamasabry.oc.engine.transcript.state.SearchText
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptState
import io.github.eslamasabry.oc.engine.transcript.turnfacts.toolFacts
import io.github.eslamasabry.oc.feature.chat.world.SettledLedger
import io.github.eslamasabry.oc.feature.chat.world.TurnFeed
import io.github.eslamasabry.oc.feature.chat.world.validSettledLedger
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentList

/**
 * The row that shows [messageId], as the timeline lands on a message picked without a query: its own last row, else
 * the work line its folded step lives in, else its turn's first row; null when the transcript holds none of it.
 */
internal fun messageRowKey(feed: TurnFeed, transcript: TranscriptState, messageId: String): String? {
    val own =
        transcript.rows.filter { RowIds.messageIdOf(it) == messageId } +
            transcript.rows.filter { it.key.startsWith("notice:$messageId/") }
    own.lastOrNull()?.let { return it.key }
    transcript.searchText
        .firstOrNull { it.sourceId == messageId || it.sourceId.startsWith("$messageId/") }
        ?.let { return it.rowKey }
    val turn = feed.ledger.turns.firstOrNull { turn -> turn.messages.any { it.info.id == messageId } } ?: return null
    return transcript.rows.firstOrNull { it.turnId == turn.turnId }?.key
}

/**
 * Flutter timeline: one row per real message, newest first, including files, tools and thoughts.
 */
internal fun timelineEntries(
    feed: TurnFeed,
    transcript: TranscriptState,
    query: String,
    canFork: Boolean,
): ImmutableList<TimelineEntryUi> {
    val q = query.trim()
    val lookup = TimelineLookup.fromFull(feed, transcript, q)
    return feed.ledger.messages
        .asReversed()
        .mapNotNull { message -> TimelineEntryBuilder.buildEntry(message, lookup, q, canFork) }
        .toImmutableList()
}

/**
 * Incremental timeline cache owned by [ChatPresenter]: builds settled lookups and entries once while
 * [SettledLedger.token], [NewestFirst.settled], trimmed query and [canFork] stay unchanged, then combines
 * with the newest turn's entries without copying the settled list. Used for both display and selection.
 */
internal class TimelineCache {
    private var settled: SettledTimeline? = null

    fun entries(
        feed: TurnFeed,
        transcript: TranscriptState,
        query: String,
        canFork: Boolean,
    ): ImmutableList<TimelineEntryUi> {
        val built = compute(feed, transcript, query, canFork)
        return built?.let {
            val base = it.settled.entries.oldest
            val all = if (it.liveOldest.isEmpty()) base else base.addAll(it.liveOldest)
            NewestFirst(all, base)
        } ?: fallback(feed, transcript, query, canFork)
    }

    fun select(
        feed: TurnFeed,
        transcript: TranscriptState,
        query: String,
        canFork: Boolean,
        messageId: String,
    ): TimelineEntryUi? {
        val built = compute(feed, transcript, query, canFork)
        return if (built != null) {
            built.liveOldest.asReversed().firstOrNull { it.messageId == messageId }
                ?: built.settled.entries.byMessageId[messageId]
        } else {
            fallback(feed, transcript, query, canFork).firstOrNull { it.messageId == messageId }
        }
    }

    private fun fallback(
        feed: TurnFeed,
        transcript: TranscriptState,
        query: String,
        canFork: Boolean,
    ): ImmutableList<TimelineEntryUi> {
        settled = null
        return timelineEntries(feed, transcript, query, canFork)
    }

    private fun compute(
        feed: TurnFeed,
        transcript: TranscriptState,
        query: String,
        canFork: Boolean,
    ): TimelineSplit? {
        val sl = feed.validSettledLedger()
        val sr = SearchTailIndex.settledRowsOf(transcript.rows)
        val newestTurn = if (sl != null && sr != null) feed.ledger.turns[feed.ledger.turns.lastIndex] else null
        val liveRows =
            if (sr != null && newestTurn != null) {
                collectAlignedLiveRows(transcript.rows, sr.size, newestTurn.turnId)
            } else {
                null
            }
        val key = TimelineKey(query.trim(), canFork)
        val cached =
            if (sl != null && sr != null && liveRows != null) {
                settled?.takeIf { it.matches(sl.token, sr, key) }
                    ?: buildSettled(feed, transcript, sl, sr, key)?.also { settled = it }
            } else {
                null
            }
        return if (cached != null && newestTurn != null) {
            combineIfAligned(cached, transcript, sr, newestTurn, liveRows)
        } else {
            null
        }
    }

    private fun combineIfAligned(
        cached: SettledTimeline,
        transcript: TranscriptState,
        sr: PersistentList<TranscriptRow>?,
        newestTurn: LedgerTurn,
        liveRows: List<TranscriptRow>?,
    ): TimelineSplit? =
        if (sr != null && liveRows != null) combineLive(cached, transcript, sr.size, newestTurn, liveRows)
        else null

    private fun combineLive(
        cached: SettledTimeline,
        transcript: TranscriptState,
        settledRowCount: Int,
        newestTurn: LedgerTurn,
        liveRows: List<TranscriptRow>,
    ): TimelineSplit? {
        val liveSearch =
            SearchTailIndex.readLiveTail(
                transcript,
                settledRowCount,
                cached.search.boundary,
                cached.search.lastEntry,
            )
        val newestIds = newestTurn.messages.mapTo(HashSet()) { it.info.id }
        val validSearch = liveSearch != null && liveSearch.all { it.sourceId.substringBefore('/') in newestIds }
        if (!validSearch) return null
        val liveLookup = TimelineLookup.fromLive(newestTurn, liveRows, liveSearch.orEmpty(), cached.key.query)
        val liveOldest = ArrayList<TimelineEntryUi>(newestTurn.messages.size)
        for (m in newestTurn.messages) {
            TimelineEntryBuilder.buildEntry(m, liveLookup, cached.key.query, cached.key.canFork)?.let {
                liveOldest += it
            }
        }
        return TimelineSplit(cached, liveOldest)
    }

    private fun collectAlignedLiveRows(
        rows: ImmutableList<TranscriptRow>,
        settledSize: Int,
        newestTurnId: String,
    ): List<TranscriptRow>? {
        val liveCount = rows.size - settledSize
        val out = ArrayList<TranscriptRow>(liveCount)
        var aligned = true
        for (i in 0 until liveCount) {
            val row = rows[i]
            if (row.turnId != newestTurnId) {
                aligned = false
                break
            }
            out += row
        }
        return if (aligned) out else null
    }

    private fun buildSettled(
        feed: TurnFeed,
        transcript: TranscriptState,
        sl: SettledLedger,
        sr: PersistentList<TranscriptRow>,
        key: TimelineKey,
    ): SettledTimeline? {
        val boundary = SearchTailIndex.settledBoundary(transcript, sr.size)
        val lookup =
            if (boundary >= 0) TimelineLookup.fromSettled(feed, transcript, sl, sr, boundary to key.query)
            else null
        if (lookup == null) return null
        val lastSearch = if (boundary > 0) transcript.searchText[boundary - 1] else null
        val oldest = ArrayList<TimelineEntryUi>(sl.settledMessageCount)
        val byId = HashMap<String, TimelineEntryUi>(sl.settledMessageCount)
        for (i in 0 until sl.settledMessageCount) {
            val m = feed.ledger.messages[i]
            val entry = TimelineEntryBuilder.buildEntry(m, lookup, key.query, key.canFork) ?: continue
            oldest += entry
            byId[entry.messageId] = entry
        }
        return SettledTimeline(
            ledgerToken = sl.token,
            settledRows = sr,
            key = key,
            search = SearchAnchor(boundary, lastSearch),
            entries = SettledEntries(oldest.toPersistentList(), byId),
        )
    }
}

private data class TimelineKey(val query: String, val canFork: Boolean)

private class SearchAnchor(val boundary: Int, val lastEntry: SearchText?)

private class SettledEntries(
    val oldest: PersistentList<TimelineEntryUi>,
    val byMessageId: Map<String, TimelineEntryUi>,
)

private class TimelineSplit(val settled: SettledTimeline, val liveOldest: List<TimelineEntryUi>)

private class SettledTimeline(
    val ledgerToken: Any,
    val settledRows: PersistentList<TranscriptRow>,
    val key: TimelineKey,
    val search: SearchAnchor,
    val entries: SettledEntries,
) {
    fun matches(token: Any, rows: PersistentList<TranscriptRow>, nextKey: TimelineKey): Boolean =
        ledgerToken === token && settledRows === rows && key == nextKey
}

private class RowMaps(
    val byMessage: Map<String, List<TranscriptRow>>,
    val noticesByMessage: Map<String, List<TranscriptRow>>,
    val newestByTurn: Map<String, String>,
)

private class SearchMaps(
    val byPrefix: Map<String, List<SearchText>>,
    val byRowKey: Map<String, List<SearchText>>,
)

/** Indexed lookups for building [TimelineEntryUi] entries in O(1) per message. */
private class TimelineLookup(
    val turnsByMessage: Map<String, String>,
    val rows: RowMaps,
    val searchByPrefix: Map<String, List<SearchText>>,
    val hitRowKeys: Set<String>,
) {
    fun sourceRowsOf(messageId: String): List<SearchText> {
        val bucket = searchByPrefix[messageId.substringBefore('/')] ?: return emptyList()
        return if ('/' !in messageId) bucket
        else bucket.filter { it.sourceId == messageId || it.sourceId.startsWith("$messageId/") }
    }

    companion object {
        private const val NOTICE_PREFIX = "notice:"

        fun fromFull(feed: TurnFeed, transcript: TranscriptState, q: String): TimelineLookup {
            val turnsByMsg = HashMap<String, String>()
            for (turn in feed.ledger.turns) {
                for (m in turn.messages) turnsByMsg[m.info.id] = turn.turnId
            }
            val rowMaps = indexNewestFirstRows(transcript.rows)
            val searchMaps = indexSearch(transcript.searchText, transcript.searchText.size)
            val hits =
                if (q.isBlank()) emptySet()
                else hitKeysForNewestFirst(transcript.rows, searchMaps.byRowKey, q)
            return TimelineLookup(turnsByMsg, rowMaps, searchMaps.byPrefix, hits)
        }

        fun fromSettled(
            feed: TurnFeed,
            transcript: TranscriptState,
            sl: SettledLedger,
            settledRows: PersistentList<TranscriptRow>,
            boundaryAndQuery: Pair<Int, String>,
        ): TimelineLookup? {
            val (boundary, q) = boundaryAndQuery
            val rowMaps = indexOldestFirstSettled(settledRows, sl.newestTurnId) ?: return null
            val turnsByMsg = HashMap<String, String>(sl.settledMessageCount)
            for (i in 0 until sl.settledTurnCount) {
                val turn = feed.ledger.turns[i]
                for (m in turn.messages) turnsByMsg[m.info.id] = turn.turnId
            }
            val searchMaps = indexSearch(transcript.searchText, boundary)
            val hits =
                if (q.isBlank()) emptySet()
                else hitKeysForOldestFirst(settledRows, searchMaps.byRowKey, q)
            return TimelineLookup(turnsByMsg, rowMaps, searchMaps.byPrefix, hits)
        }

        fun fromLive(
            newestTurn: LedgerTurn,
            liveRows: List<TranscriptRow>,
            liveSearch: List<SearchText>,
            q: String,
        ): TimelineLookup {
            val turnsByMsg = HashMap<String, String>(newestTurn.messages.size)
            for (m in newestTurn.messages) turnsByMsg[m.info.id] = newestTurn.turnId
            val rowMaps = indexNewestFirstRows(liveRows)
            val searchMaps = indexSearch(liveSearch, liveSearch.size)
            val hits =
                if (q.isBlank()) emptySet()
                else hitKeysForNewestFirst(liveRows, searchMaps.byRowKey, q)
            return TimelineLookup(turnsByMsg, rowMaps, searchMaps.byPrefix, hits)
        }

        private fun indexNewestFirstRows(rows: List<TranscriptRow>): RowMaps {
            val byMsg = HashMap<String, MutableList<TranscriptRow>>()
            val notices = HashMap<String, MutableList<TranscriptRow>>()
            val newestByTurn = HashMap<String, String>()
            for (row in rows) {
                if (row.turnId !in newestByTurn) newestByTurn[row.turnId] = row.key
                RowIds.messageIdOf(row)?.let { byMsg.getOrPut(it) { ArrayList() }.add(row) }
                noticeMessageIdOf(row)?.let { notices.getOrPut(it) { ArrayList() }.add(row) }
            }
            return RowMaps(byMsg, notices, newestByTurn)
        }

        private fun indexOldestFirstSettled(
            settledRows: PersistentList<TranscriptRow>,
            forbiddenTurnId: String?,
        ): RowMaps? {
            val byMsg = HashMap<String, MutableList<TranscriptRow>>()
            val notices = HashMap<String, MutableList<TranscriptRow>>()
            val newestByTurn = HashMap<String, String>()
            var clean = true
            for (i in settledRows.size - 1 downTo 0) {
                val row = settledRows[i]
                if (forbiddenTurnId != null && row.turnId == forbiddenTurnId) {
                    clean = false
                    break
                }
                if (row.turnId !in newestByTurn) newestByTurn[row.turnId] = row.key
                RowIds.messageIdOf(row)?.let { byMsg.getOrPut(it) { ArrayList() }.add(row) }
                noticeMessageIdOf(row)?.let { notices.getOrPut(it) { ArrayList() }.add(row) }
            }
            return if (clean) RowMaps(byMsg, notices, newestByTurn) else null
        }

        private fun indexSearch(searchText: List<SearchText>, limit: Int): SearchMaps {
            val byPrefix = HashMap<String, MutableList<SearchText>>()
            val byRowKey = HashMap<String, MutableList<SearchText>>()
            for (i in 0 until limit) {
                val entry = searchText[i]
                byPrefix.getOrPut(entry.sourceId.substringBefore('/')) { ArrayList() }.add(entry)
                byRowKey.getOrPut(entry.rowKey) { ArrayList() }.add(entry)
            }
            return SearchMaps(byPrefix, byRowKey)
        }

        private fun hitKeysForNewestFirst(
            rows: List<TranscriptRow>,
            byRowKey: Map<String, List<SearchText>>,
            q: String,
        ): Set<String> {
            val hits = HashSet<String>()
            for (row in rows) {
                if (rowMatchesQuery(row, byRowKey[row.key], q)) hits += row.key
            }
            return hits
        }

        private fun hitKeysForOldestFirst(
            rows: PersistentList<TranscriptRow>,
            byRowKey: Map<String, List<SearchText>>,
            q: String,
        ): Set<String> {
            val hits = HashSet<String>()
            for (i in 0 until rows.size) {
                val row = rows[i]
                if (rowMatchesQuery(row, byRowKey[row.key], q)) hits += row.key
            }
            return hits
        }

        private fun rowMatchesQuery(row: TranscriptRow, sources: List<SearchText>?, q: String): Boolean =
            if (sources == null) {
                TranscriptFind.searchable(row)?.contains(q, ignoreCase = true) == true
            } else {
                sources.any { it.text.contains(q, ignoreCase = true) }
            }

        private fun noticeMessageIdOf(row: TranscriptRow): String? {
            if (!row.key.startsWith(NOTICE_PREFIX)) return null
            val slash = row.key.indexOf('/', NOTICE_PREFIX.length)
            return if (slash > NOTICE_PREFIX.length) row.key.substring(NOTICE_PREFIX.length, slash) else null
        }
    }
}

private object TimelineEntryBuilder {
    fun buildEntry(
        message: MessageWithParts,
        lookup: TimelineLookup,
        q: String,
        canFork: Boolean,
    ): TimelineEntryUi? {
        val info = message.info
        val sourceRows = lookup.sourceRowsOf(info.id)
        val row = pickRowKey(info.id, sourceRows, lookup, q) ?: return null
        val parts = message.parts.filterNot { it.synthetic }
        val text =
            parts
                .filter { it.type == PartType.Text }
                .joinToString(" ") { plainPreview(it.text) }
                .trim()
        val files =
            parts
                .filter { it.type == PartType.File }
                .mapNotNull { it.filename?.takeIf(String::isNotBlank) }
                .joinToString(", ")
        val tools =
            parts
                .filter { it.type == PartType.Tool && it.tool != null }
                .map { toolFacts(it) }
                .distinctBy { it.phrase to it.titleArgs to it.subject }
                .toImmutableList()
        val matched =
            if (q.isBlank()) null
            else sourceRows.firstOrNull { it.rowKey == row && it.text.contains(q, ignoreCase = true) }?.text
        val spoken = sequenceOf(matched.orEmpty(), text, files).firstOrNull { it.isNotBlank() }.orEmpty()
        val preview =
            if (spoken.isNotBlank() || tools.isNotEmpty()) spoken
            else fallbackPreview(parts)
        return TimelineEntryUi(
            info.id,
            row,
            info.role == Role.User,
            preview,
            info.time?.createdMs,
            isForkable(canFork, info, parts),
            if (spoken.isBlank()) tools else persistentListOf(),
        )
    }

    private fun isForkable(
        canFork: Boolean,
        info: io.github.eslamasabry.oc.core.model.transcript.MessageInfo,
        parts: List<io.github.eslamasabry.oc.core.model.transcript.Part>,
    ): Boolean {
        val userPrompt = canFork && info.role == Role.User && !info.id.startsWith("local-")
        return userPrompt && parts.any { it.type == PartType.Text }
    }

    private fun pickRowKey(
        messageId: String,
        sourceRows: List<SearchText>,
        lookup: TimelineLookup,
        q: String,
    ): String? {
        val ownRows = lookup.rows.byMessage[messageId].orEmpty()
        val noticeRows = lookup.rows.noticesByMessage[messageId].orEmpty()
        return if (q.isBlank()) {
            noticeRows.lastOrNull()?.key
                ?: ownRows.lastOrNull()?.key
                ?: sourceRows.firstOrNull()?.rowKey
                ?: lookup.turnsByMessage[messageId]?.let { lookup.rows.newestByTurn[it] }
        } else {
            ownRows.firstOrNull { it.key in lookup.hitRowKeys }?.key
                ?: noticeRows.firstOrNull { it.key in lookup.hitRowKeys }?.key
                ?: sourceRows
                    .firstOrNull { it.rowKey in lookup.hitRowKeys && it.text.contains(q, ignoreCase = true) }
                    ?.rowKey
        }
    }

    private fun fallbackPreview(parts: List<io.github.eslamasabry.oc.core.model.transcript.Part>): String {
        val thought =
            parts.firstOrNull { it.type == PartType.Reasoning && it.text.isNotBlank() }?.text.orEmpty()
        val noticePart =
            parts.firstOrNull {
                it.type in setOf(PartType.Notice, PartType.Compaction, PartType.Switch)
            }
        val notice =
            noticePart?.let { part ->
                if (part.type == PartType.Switch && (part.noticeMetadata["kind"] ?: part.toolName) == "model")
                    ReplyModelNames.fromId(part.text)
                else part.text
            }.orEmpty()
        return sequenceOf(plainPreview(thought), plainPreview(notice)).firstOrNull { it.isNotBlank() }.orEmpty()
    }
}

private fun plainPreview(text: String): String = PlainMarkdown.oneLine(text)
