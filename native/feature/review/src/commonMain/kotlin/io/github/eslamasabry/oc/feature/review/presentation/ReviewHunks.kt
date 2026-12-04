package io.github.eslamasabry.oc.feature.review.presentation

import io.github.eslamasabry.oc.ui.kitchat.diff.DiffFile
import io.github.eslamasabry.oc.ui.kitchat.diff.DiffGap
import io.github.eslamasabry.oc.ui.kitchat.diff.DiffLine
import io.github.eslamasabry.oc.ui.kitchat.diff.DiffLineKind
import io.github.eslamasabry.oc.ui.kitchat.diff.DiffSegment
import kotlinx.collections.immutable.toImmutableList

/** One changed hunk of a [DiffFile] for foldable per-hunk review and hunk-scoped commenting (B-156). */
public data class ReviewHunk(
    val index: Int,
    val file: DiffFile,
    val oldStart: Int?,
    val oldEnd: Int?,
    val newStart: Int?,
    val newEnd: Int?,
    val added: Int,
    val removed: Int,
)

/** Splits a [DiffFile] into reviewable hunks and maps comments to the hunk holding their line (B-156). */
public object ReviewHunks {
    /**
     * Splits [file] at `@@` headers and [DiffGap] boundaries. Gaps stay with the following hunk (trailing gaps with the
     * last); `@@` header lines are omitted from each hunk's [DiffFile]; groups without a change are dropped.
     */
    public fun split(file: DiffFile): List<ReviewHunk> =
        if (file.binary) emptyList() else collectHunks(file).mapIndexed { index, built -> built.toReviewHunk(index) }

    /** The index of the hunk holding [anchor]'s start line, preferring [CommentAnchor.hunk] when it matches. */
    public fun holding(hunks: List<ReviewHunk>, anchor: CommentAnchor): Int? {
        val hinted = anchor.hunk?.let { hunks.getOrNull(it) }
        return if (hinted != null && hasStartLine(hinted, anchor)) {
            hinted.index
        } else {
            hunks.firstOrNull { hasStartLine(it, anchor) }?.index
        }
    }

    private fun collectHunks(file: DiffFile): List<BuiltHunk> {
        val found = ArrayList<BuiltHunk>()
        val pendingGaps = ArrayList<DiffGap>()
        var open: HunkAccumulator? = null

        fun close() {
            val current = open
            open = null
            if (current != null && current.hasChange) {
                found += current.build(file.path, pendingGaps)
                pendingGaps.clear()
            }
        }

        for (segment in file.segments) {
            when (segment) {
                is DiffGap -> {
                    close()
                    pendingGaps += segment
                }
                is DiffLine -> {
                    if (segment.kind == DiffLineKind.Hunk) {
                        close()
                        open = HunkAccumulator()
                    } else {
                        (open ?: HunkAccumulator().also { open = it }).add(segment)
                    }
                }
            }
        }
        close()

        if (found.isNotEmpty() && pendingGaps.isNotEmpty()) {
            val last = found.removeAt(found.lastIndex)
            found += last.withTrailing(pendingGaps)
        }
        return found
    }

    private fun hasStartLine(hunk: ReviewHunk, anchor: CommentAnchor): Boolean =
        CommentLines.side(hunk.file, anchor.side).any { it?.first == anchor.start }
}

private data class HunkBounds(
    val oldStart: Int?,
    val oldEnd: Int?,
    val newStart: Int?,
    val newEnd: Int?,
)

private class HunkAccumulator {
    private val lines = ArrayList<DiffLine>()
    private var oldStart: Int? = null
    private var oldEnd: Int? = null
    private var newStart: Int? = null
    private var newEnd: Int? = null
    private var added: Int = 0
    private var removed: Int = 0
    var hasChange: Boolean = false
        private set

    fun add(line: DiffLine) {
        lines += line
        val old = if (line.kind == DiffLineKind.Added) null else line.oldNo
        val current = if (line.kind == DiffLineKind.Removed) null else line.newNo
        if (old != null) {
            oldStart = minOf(oldStart ?: old, old)
            oldEnd = maxOf(oldEnd ?: old, old)
        }
        if (current != null) {
            newStart = minOf(newStart ?: current, current)
            newEnd = maxOf(newEnd ?: current, current)
        }
        when (line.kind) {
            DiffLineKind.Added -> {
                added++
                hasChange = true
            }
            DiffLineKind.Removed -> {
                removed++
                hasChange = true
            }
            DiffLineKind.Context, DiffLineKind.Hunk -> Unit
        }
    }

    fun build(path: String, leadingGaps: List<DiffGap>): BuiltHunk =
        BuiltHunk(
            path = path,
            segments = leadingGaps + lines,
            bounds = HunkBounds(oldStart, oldEnd, newStart, newEnd),
            added = added,
            removed = removed,
        )
}

private class BuiltHunk(
    private val path: String,
    private val segments: List<DiffSegment>,
    private val bounds: HunkBounds,
    private val added: Int,
    private val removed: Int,
) {
    fun withTrailing(trailing: List<DiffGap>): BuiltHunk =
        BuiltHunk(path, segments + trailing, bounds, added, removed)

    fun toReviewHunk(index: Int): ReviewHunk =
        ReviewHunk(
            index = index,
            file = DiffFile(path, segments.toImmutableList(), added, removed),
            oldStart = bounds.oldStart,
            oldEnd = bounds.oldEnd,
            newStart = bounds.newStart,
            newEnd = bounds.newEnd,
            added = added,
            removed = removed,
        )
}
