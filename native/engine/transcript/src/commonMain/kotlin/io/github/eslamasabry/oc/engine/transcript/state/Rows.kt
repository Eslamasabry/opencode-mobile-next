package io.github.eslamasabry.oc.engine.transcript.state

import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentList

/**
 * The ready-to-draw rows (plan 09 §3.7), trimmed for P3. Every row is immutable; an unchanged row
 * keeps its instance across publishes so the list skips it by identity. This package is listed in
 * config/compose-stability.conf (`engine.**.state.**`), so Compose treats these as stable without a
 * Compose import here.
 */
public enum class RowKind {
    Prompt,
    Prose,
    Heading,
    Quote,
    ListItem,
    Code,
    Thought,
    WorkLine,
    Notice,
    Footer,
}

/**
 * Where a block came from: streamed rows may animate their reveal, loaded rows never do (plan 09
 * §8.2).
 */
public enum class Origin {
    Streamed,
    Loaded,
}

public sealed interface TranscriptRow {
    /** Stable String key: never an index or a hashCode (§7.2). */
    public val key: String

    /** LazyColumn contentType. */
    public val kind: RowKind
    public val turnId: String
}

public data class PromptRow(
    override val key: String,
    override val turnId: String,
    val text: String,
    val createdMs: Long? = null,
    /** Pictures and files the prompt carried, in order (a prompt may have no words at all). */
    val files: List<PromptFile> = emptyList(),
    /** B-605: server automation that sent this prompt, if any. */
    val automationName: String? = null,
    val automationRun: Int? = null,
) : TranscriptRow {
    override val kind: RowKind
        get() = RowKind.Prompt
}

/** One file a sent prompt carried. [url] is a `data:` address for a picture, otherwise the server's own address. */
public data class PromptFile(val name: String, val mime: String?, val url: String?) {
    public val isImage: Boolean
        get() = mime?.startsWith("image/") == true
}

/**
 * One Markdown block of an assistant text part. Key `b:<messageId>/<partId>:<startOffset>` (OC2
 * part ids repeat per message).
 */
public data class BlockRow(
    override val key: String,
    override val turnId: String,
    override val kind: RowKind,
    val partId: String,
    val start: Int,
    val text: String,
    /** True only for the tail block of a part that is receiving deltas. */
    val live: Boolean,
    /** A code fence that has not closed yet. */
    val open: Boolean,
    val origin: Origin,
    /**
     * STREAM-FIX: a long block (a fence or paragraph over 16 lines) is published as chunks of 16
     * lines, each its own row, so a tail update re-lays out one chunk, never the whole block.
     * [continued]: a chunk after the first; [continues]: more chunks of the same block follow. The
     * renderer joins them without a seam. Issue #175: a paragraph over 1,200 characters is also cut, before a word;
     * [joinTo] gives what goes between two chunks when their texts are joined back.
     */
    val continued: Boolean = false,
    val continues: Boolean = false,
    /** N-49: list nesting of this block (a nested item, or a quote/table/fence inside an item); 0 at the margin. */
    val depth: Int = 0,
) : TranscriptRow {
    /**
     * What joins this chunk's text to [next], the following chunk of the same block: a cut at a line end dropped
     * that one newline; a cut before a word (Issue #175) dropped nothing, so [next] starts where this text ends.
     */
    public fun joinTo(next: BlockRow): String = if (next.start == start + text.length) "" else "\n"
}

public data class ThoughtRow(
    override val key: String,
    override val turnId: String,
    val firstLine: String,
    /** Complete reasoning, including streamed deltas; the collapsed title never replaces this body. */
    val text: String = firstLine,
    val live: Boolean = false,
) : TranscriptRow {
    override val kind: RowKind
        get() = RowKind.Thought
}

public enum class WorkState {
    Running,
    Done,
    EndedFailed,
    Stopped,
}

public data class WorkLineRow(
    override val key: String,
    override val turnId: String,
    val calls: Int,
    val failed: Int,
    val state: WorkState,
) : TranscriptRow {
    override val kind: RowKind
        get() = RowKind.WorkLine
}

public data class NoticeRow(
    override val key: String,
    override val turnId: String,
    val notice: NoticeKind,
) : TranscriptRow {
    override val kind: RowKind
        get() = RowKind.Notice
}

public data class FooterRow(
    override val key: String,
    override val turnId: String,
    val failed: Boolean,
    /** The server's (already redacted) error text of a failed reply; shown only under Details (QA wave 1 B5). */
    val reason: String? = null,
    /** QA wave 4 N3: the user (or another client) stopped this reply; shown as "Stopped", never as an error. */
    val stopped: Boolean = false,
    val errorKind: io.github.eslamasabry.oc.core.model.transcript.MessageErrorKind? = null,
    /** Creation time of the actual newest assistant message represented by this turn footer. */
    val createdMs: Long? = null,
    /** The provider (agent) that wrote the newest reply of this turn; names whom to sign in again. */
    val providerId: String? = null,
    /** The model that wrote the newest reply of this turn; names what failed when a model is gone. */
    val modelId: String? = null,
) : TranscriptRow {
    override val kind: RowKind
        get() = RowKind.Footer
}

/**
 * O(1) newest-first view over an oldest-first persistent list (plan 09 §3.7
 * `ReversedImmutableList`). The engine keeps the changing tail at the cheap end of the persistent
 * vector and never copies 5,000 rows per publish.
 */
public class NewestFirst<T>(
    private val oldestFirst: PersistentList<T>,
    /**
     * Issue 147: the oldest rows, those of the settled turns (every turn but the newest), as one list that the engine
     * hands over again as the same instance while none of those turns changed. The rows of this list are its first
     * `settled.size` rows (oldest first); the rest are the newest turn's. A reader that walks every row keeps what it
     * found in [settled] by its identity and walks only the newest turn's rows again. Null: not known.
     */
    public val settled: PersistentList<T>? = null,
) : AbstractList<T>(), ImmutableList<T> {
    override val size: Int
        get() = oldestFirst.size

    override fun get(index: Int): T = oldestFirst[oldestFirst.size - 1 - index]

    override fun subList(fromIndex: Int, toIndex: Int): ImmutableList<T> =
        NewestFirst(oldestFirst.subList(size - toIndex, size - fromIndex).toPersistentList())

    /** Identity of the backing list: two views over the same list are the same rows. */
    public val source: PersistentList<T>
        get() = oldestFirst

    override fun equals(other: Any?): Boolean =
        (other is NewestFirst<*> && other.oldestFirst === oldestFirst) || super.equals(other)

    override fun hashCode(): Int = super.hashCode()
}

public data class RunFacts(
    val busy: Boolean = false,
    val lastOutcome: RunOutcome? = null,
    val connects: Int = 0,
)

public data class SearchText(val rowKey: String, val sourceId: String, val text: String)

public data class TranscriptState(
    /**
     * +1 per publish; tests count publishes with it. First field, so StateFlow's equality check
     * stops here.
     */
    val revision: Long,
    /** NEWEST FIRST: index 0 is the bottom of the reverse list (§7.1). */
    val rows: ImmutableList<TranscriptRow>,
    /**
     * Row key → OLDEST-first position; use [indexOf] for the newest-first index. Built
     * incrementally on the lane.
     */
    val positions: PersistentMap<String, Int>,
    val run: RunFacts,
    val searchText: ImmutableList<SearchText> = persistentListOf(),
) {
    /** Newest-first index of [key], or -1. */
    public fun indexOf(key: String): Int = positions[key]?.let { rows.size - 1 - it } ?: -1

    /** Key of the newest row: the list host follows when it changes (§7.3). */
    public val newestKey: String?
        get() = if (rows.isEmpty()) null else rows[0].key

    public companion object {
        public val Empty: TranscriptState =
            TranscriptState(0, NewestFirst(persistentListOf()), persistentMapOf(), RunFacts())
    }
}
