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
     * Splits [file] at `@@` headers and [DiffGap] boundaries. Gaps and change-less groups stay with the following hunk
     * (trailing ones with the last); `@@` header lines are omitted from each hunk's [DiffFile].
     */
    public fun split(file: DiffFile): List<ReviewHunk> =
        if (file.binary) {
            emptyList()
        } else {
            collectHunks(file).mapIndexed { index, segments -> buildHunk(index, file.path, segments) }
        }

    /** The index of the hunk holding [anchor]'s start line, preferring [CommentAnchor.hunk] when it matches. */
    public fun holding(hunks: List<ReviewHunk>, anchor: CommentAnchor): Int? {
        val hinted = anchor.hunk?.let { hunks.getOrNull(it) }
        return if (hinted != null && hasStartLine(hinted, anchor)) {
            hinted.index
        } else {
            hunks.firstOrNull { hasStartLine(it, anchor) }?.index
        }
    }

    private fun collectHunks(file: DiffFile): List<List<DiffSegment>> {
        val found = ArrayList<ArrayList<DiffSegment>>()
        val pending = ArrayList<DiffSegment>()
        val openLines = ArrayList<DiffLine>()
        var openHasChange = false

        fun close() {
            if (openHasChange) {
                val combined = ArrayList<DiffSegment>(pending.size + openLines.size)
                combined.addAll(pending)
                combined.addAll(openLines)
                found += combined
                pending.clear()
            } else if (openLines.isNotEmpty()) {
                pending.addAll(openLines)
            }
            openLines.clear()
            openHasChange = false
        }

        for (segment in file.segments) {
            when (segment) {
                is DiffGap -> {
                    close()
                    pending += segment
                }
                is DiffLine -> {
                    if (segment.kind == DiffLineKind.Hunk) {
                        close()
                    } else {
                        openLines += segment
                        if (segment.kind == DiffLineKind.Added || segment.kind == DiffLineKind.Removed) {
                            openHasChange = true
                        }
                    }
                }
            }
        }
        close()

        if (found.isNotEmpty() && pending.isNotEmpty()) {
            found.last().addAll(pending)
        }
        return found
    }

    private fun buildHunk(index: Int, path: String, segments: List<DiffSegment>): ReviewHunk {
        val stats = HunkStats()
        for (segment in segments) {
            if (segment is DiffLine) stats.add(segment)
        }
        return stats.toReviewHunk(index, path, segments)
    }

    private fun hasStartLine(hunk: ReviewHunk, anchor: CommentAnchor): Boolean =
        CommentLines.side(hunk.file, anchor.side).any { it?.first == anchor.start }
}

private class HunkStats {
    private var oldStart: Int? = null
    private var oldEnd: Int? = null
    private var newStart: Int? = null
    private var newEnd: Int? = null
    private var added: Int = 0
    private var removed: Int = 0

    fun add(line: DiffLine) {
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
            DiffLineKind.Added -> added++
            DiffLineKind.Removed -> removed++
            DiffLineKind.Context, DiffLineKind.Hunk -> Unit
        }
    }

    fun toReviewHunk(index: Int, path: String, segments: List<DiffSegment>): ReviewHunk =
        ReviewHunk(
            index = index,
            file = DiffFile(path, segments.toImmutableList(), added, removed),
            oldStart = oldStart,
            oldEnd = oldEnd,
            newStart = newStart,
            newEnd = newEnd,
            added = added,
            removed = removed,
        )
}
