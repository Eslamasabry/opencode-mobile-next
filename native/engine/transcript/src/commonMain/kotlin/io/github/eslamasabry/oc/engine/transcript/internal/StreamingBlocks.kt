package io.github.eslamasabry.oc.engine.transcript.internal

import io.github.eslamasabry.oc.engine.transcript.state.RowKind

/**
 * One Markdown block of a text part, or one chunk of a long block:
 * [start, end) in the part text. Settled blocks keep their instance forever. [continued]: a chunk
 * after the first of its block; [continues]: more chunks of the same block follow.
 */
internal class Block(
    val start: Int,
    val end: Int,
    val kind: RowKind,
    val text: String,
    val open: Boolean,
    val continued: Boolean = false,
    val continues: Boolean = false,
    /**
     * N-49: how deep inside a list this block sits. Every list item line starts its own block, so a nested item
     * ("   1. First nested step") or an item's quote, table or fence is parsed alone; the row carries the nesting
     * the whole text gave it and the transcript indents it to match.
     */
    val depth: Int = 0,
)

/** STREAM-FIX: how many lines one row of a long block holds. */
internal object StreamingChunk {
    /**
     * 16 lines: the live chunk's re-layout per word and the fade's offscreen layer stay under half
     * a phone screen (16 × 20 sp), whatever the length of the fence or paragraph it belongs to.
     */
    const val LINES: Int = 16

    /**
     * Issue #175: 1,200 characters, about 16 lines of a phone's prose. A paragraph without line breaks never reaches
     * [LINES], so its chunk is also bounded by characters, cut before a word.
     */
    const val CHARS: Int = 1_200
}

/**
 * Issue #175: where a forward walk over prose stands: inside an inline code span, a link's [text] or its (destination),
 * or outside all three. [step] reads the characters before [limit] only.
 */
private class InlineSpans(private val text: CharSequence, private val limit: Int) {
    /** The length of the backtick run that opened the code span the walk is in; 0 outside one. */
    private var tickRun = 0
    private var brackets = 0

    /** The parenthesis depth inside a link's destination. */
    private var dest = 0

    val outside: Boolean
        get() = tickRun == 0 && brackets == 0 && dest == 0

    /** Takes in the character at [i] (a whole backtick run, or `](`) and returns how many characters it took. */
    fun step(i: Int): Int =
        when {
            text[i] == '`' -> backticks(i)
            tickRun > 0 -> 1
            else -> link(i)
        }

    /** A backtick run opens a code span, or closes the one opened by a run of the same length. */
    private fun backticks(i: Int): Int {
        var taken = 1
        while (i + taken < limit && text[i + taken] == '`') taken++
        tickRun = if (tickRun == 0) taken else if (tickRun == taken) 0 else tickRun
        return taken
    }

    /** Outside a code span: a link's [text] and its (destination), parentheses nested in it counted. */
    private fun link(i: Int): Int {
        val c = text[i]
        when {
            dest > 0 && c == '(' -> dest++
            dest > 0 && c == ')' -> dest--
            c == '[' -> brackets++
            c == ']' && brackets > 0 -> {
                brackets--
                if (i + 1 < limit && text[i + 1] == '(') {
                    dest = 1
                    return 2
                }
            }
        }
        return 1
    }
}

/**
 * P3 stand-in for `:core:markdown` `StreamingMarkdown` (plan 09 §3.8; S2-MD's parser replaces it
 * with S2-TX). It splits a growing text into top-level blocks line by line, in one pass over each
 * new line:
 * - stable blocks (closed by a blank line, a heading line, a new list item or a closing fence) are
 *   cached Blocks whose instances never change again;
 * - the unstable tail is the only block rebuilt per append ([tailReparses]);
 * - an open fence never re-scans its body: lines are only checked for the closing fence;
 * - **STREAM-FIX:** a block longer than [StreamingChunk.LINES] lines is cut at line ends into
 *   settled chunks plus a short live tail chunk. The emulator showed the 6,000-word reply's frames
 *   growing with the 400-line open fence: one live block meant each word re-laid out, and each
 *   publish copied, the whole fence. Now both are bounded by a chunk. A text that is not `old +
 *   more` resets the splitter (a full parse, [fullParses]).
 * - **Issue #175:** a prose chunk longer than [StreamingChunk.CHARS] characters is cut at the last word start
 *   (after a space, before a letter) within its first [StreamingChunk.CHARS] characters, never inside an inline code
 *   span or a link and only on plain prose lines. The cut reads only those characters, so a text streamed in any
 *   pieces and the same text loaded at once are cut alike, and the chunks join back into the text exactly.
 */
internal class StreamingBlocks {
    val text: StringBuilder = StringBuilder()
    private val settled = ArrayList<Block>()
    private var blockStart = 0
    private var lineStart = 0
    private var inFence = false
    private var tail: Block? = null
    private var tailDirty = true

    /** Lines of the current block (or chunk) seen so far. */
    private var lines = 0

    /** The current chunk continues a block cut earlier; [blockKind] is that block's kind. */
    private var continued = false
    private var blockKind = RowKind.Prose

    /** N-49: the open list items around the current line, outermost first: (marker column, content column). */
    private val openItems = ArrayList<IntArray>()

    /** N-49: the list nesting of the current block, found at its first line. */
    private var blockDepth = 0

    /** Issue #175: the chunk start whose first [StreamingChunk.CHARS] characters hold no cut; not scanned again. */
    private var noCutAt = -1

    var tailReparses: Int = 0
        private set

    var fullParses: Int = 0
        private set

    /**
     * Characters copied into tail blocks (STREAM-FIX: bounded by one chunk, whatever the reply's
     * length).
     */
    var tailChars: Long = 0
        private set

    /** +1 on every full re-parse: cached rows built from older blocks are void. */
    var generation: Int = 0
        private set

    val settledBlocks: List<Block>
        get() = settled

    fun append(more: CharSequence) {
        if (more.isEmpty()) return
        text.append(more)
        scanLines()
        tailDirty = true
    }

    /** A whole-text replacement: append when it extends the current text, else start over. */
    fun replace(full: String) {
        if (full.length >= text.length && full.regionMatches(0, text, 0, text.length)) {
            append(full.substring(text.length))
            return
        }
        settled.clear()
        text.setLength(0)
        blockStart = 0
        lineStart = 0
        inFence = false
        lines = 0
        continued = false
        openItems.clear()
        blockDepth = 0
        noCutAt = -1
        tail = null
        fullParses++
        generation++
        append(full)
    }

    /**
     * The unstable tail block, or null when the text ends exactly on a block border. Rebuilt only
     * after an append.
     */
    fun tail(): Block? {
        if (!tailDirty) return tail
        tailDirty = false
        tail =
            if (blockStart >= text.length || (!inFence && isBlank(blockStart, text.length))) {
                null
            } else {
                tailReparses++
                tailChars += text.length - blockStart
                val kind =
                    if (inFence) RowKind.Code
                    else if (continued) blockKind else kindOfLine(blockStart)
                Block(
                    blockStart,
                    text.length,
                    kind,
                    text.substring(blockStart, text.length).trimEnd('\n'),
                    inFence,
                    continued,
                    depth = blockDepth,
                )
            }
        return tail
    }

    private fun scanLines() {
        while (true) {
            val nl = text.indexOf('\n', lineStart)
            if (nl < 0) {
                cutLongProse(text.length)
                return
            }
            cutLongProse(nl)
            onLine(lineStart, nl)
            lineStart = nl + 1
        }
    }

    /**
     * Issue #175: while the chunk holds more than [StreamingChunk.CHARS] of the characters before [limit], cut it at
     * the last cut within its first [StreamingChunk.CHARS]. [limit] is the end of the line not yet handed to [onLine]
     * (or of the text), so a text streamed in pieces and the same text at once meet the same chunks here.
     */
    private fun cutLongProse(limit: Int) {
        while (limit - blockStart > StreamingChunk.CHARS && !inFence && blockStart != noCutAt) {
            val kind = if (continued) blockKind else kindOfLine(blockStart)
            val cut = if (kind == RowKind.Prose) lastCut(limit) else -1
            if (cut < 0) {
                noCutAt = blockStart
                return
            }
            if (lines == 0 && !continued) blockDepth = contentDepth(lineStart, limit)
            val atLineStart = text[cut - 1] == '\n'
            settled +=
                Block(
                    blockStart,
                    cut,
                    kind,
                    text.substring(blockStart, if (atLineStart) cut - 1 else cut),
                    open = false,
                    continued = continued,
                    continues = true,
                    depth = blockDepth,
                )
            var newLines = 0
            for (i in cut until lineStart) if (text[i] == '\n') newLines++
            lines = newLines
            blockStart = cut
            blockKind = kind
            continued = true
        }
    }

    /**
     * The last cut in (blockStart, blockStart + CHARS]: a line start, or a word start (a letter after a space) on a
     * plain prose line outside an inline code span and a link; -1 when there is none.
     */
    private fun lastCut(limit: Int): Int {
        val end = blockStart + StreamingChunk.CHARS
        val spans = InlineSpans(text, limit)
        var best = -1
        var plain = plainLine(if (blockStart > lineStart) lineStart else lastLineStart(blockStart), limit)
        var i = blockStart
        while (i <= end) {
            val prev = if (i > blockStart) text[i - 1] else ' '
            if (prev == '\n') plain = plainLine(i, limit)
            val lineCut = prev == '\n' && i > blockStart && i < lineStart
            val wordCut = prev == ' ' && i > blockStart && plain && text[i].isLetter()
            // A line start of the line still open is no cut: it may yet turn out a heading, list item or fence.
            if ((lineCut || wordCut) && spans.outside) best = i
            i += spans.step(i)
        }
        return best
    }

    /** The start of the line holding [at]. */
    private fun lastLineStart(at: Int): Int {
        var i = at
        while (i > 0 && text[i - 1] != '\n') i--
        return i
    }

    /**
     * A line [onLine] keeps inside a prose block whatever follows: not a heading, fence, list item, quote or table row.
     * Only its first characters are read, so the answer is the same before and after the line ends.
     */
    private fun plainLine(ls: Int, limit: Int): Boolean {
        val nl = text.indexOf('\n', ls).let { if (it < 0 || it > limit) limit else it }
        if (isBlank(ls, nl)) return false
        val c = text[firstNonSpace(ls, nl)]
        return c != '#' && c != '>' && c != '|' && !startsWithFence(ls, nl) && !isListItem(ls, nl)
    }

    private fun onLine(ls: Int, nl: Int) {
        if (inFence) {
            cutIfFull(ls, RowKind.Code)
            lines++
            if (startsWithFence(ls, nl)) {
                emit(blockStart, nl + 1, RowKind.Code)
                blockStart = nl + 1
                inFence = false
                lines = 0
            }
            return
        }
        when {
            startsWithFence(ls, nl) -> {
                emitPending(ls)
                blockDepth = contentDepth(ls, nl)
                blockStart = ls
                inFence = true
                lines = 1
            }
            isBlank(ls, nl) -> {
                emitPending(ls)
                blockStart = nl + 1
                lines = 0
            }
            text[firstNonSpace(ls, nl)] == '#' -> {
                emitPending(ls)
                blockDepth = contentDepth(ls, nl)
                emit(ls, nl + 1, RowKind.Heading)
                blockStart = nl + 1
                lines = 0
            }
            isListItem(ls, nl) -> {
                emitPending(ls)
                blockDepth = itemDepth(ls, nl)
                blockStart = ls
                lines = 1
            }
            else -> {
                // A chunk cut mid-line ([cutLongProse]) continues its block: its first line keeps the block's depth.
                if (lines > 0 || continued) cutIfFull(ls, if (continued) blockKind else kindOfLine(blockStart))
                else blockDepth = contentDepth(ls, nl)
                lines++
            }
        }
    }

    /**
     * The block already holds [StreamingChunk.LINES] lines and line [ls] has just completed: the
     * lines before it settle as a chunk that [Block.continues], and the block goes on from [ls].
     * The live tail always keeps ≥ 1 line.
     */
    private fun cutIfFull(ls: Int, kind: RowKind) {
        if (lines < StreamingChunk.LINES) return
        settled +=
            Block(
                blockStart,
                ls,
                kind,
                text.substring(blockStart, ls - 1),
                open = false,
                continued = continued,
                continues = true,
                depth = blockDepth,
            )
        blockStart = ls
        blockKind = kind
        continued = true
        lines = 0
    }

    private fun emitPending(upTo: Int) {
        if (blockStart < upTo && !isBlank(blockStart, upTo)) {
            emit(blockStart, upTo, if (continued) blockKind else kindOfLine(blockStart))
        }
        continued = false
    }

    private fun emit(start: Int, end: Int, kind: RowKind) {
        settled +=
            Block(
                start,
                end,
                kind,
                text.substring(start, end).trimEnd('\n'),
                open = false,
                continued = continued,
                depth = blockDepth,
            )
        continued = false
    }

    /**
     * N-49: a list item line at column `i` closes the items whose marker sits at or right of it; what is left open
     * is its nesting. Its own content column (past the marker and one space) is remembered for the lines under it.
     */
    private fun itemDepth(ls: Int, nl: Int): Int {
        val i = firstNonSpace(ls, nl)
        val column = i - ls
        while (openItems.isNotEmpty() && openItems.last()[0] >= column) openItems.removeAt(openItems.lastIndex)
        val depth = openItems.size.coerceAtMost(MAX_DEPTH)
        var j = i
        while (j < nl && text[j].isDigit()) j++
        val content = (if (j > i) j + 2 else i + 2) - ls
        openItems += intArrayOf(column, content)
        return depth
    }

    /** N-49: any other block belongs to the innermost open item whose content column it reaches; none at column 0. */
    private fun contentDepth(ls: Int, nl: Int): Int {
        val column = firstNonSpace(ls, nl) - ls
        // Lines are indented by 2+ under an item even when its marker is wider ("10. "), so allow one short.
        while (openItems.isNotEmpty() && column < openItems.last()[1] - 1) openItems.removeAt(openItems.lastIndex)
        return openItems.size.coerceAtMost(MAX_DEPTH)
    }

    private companion object {
        /** Deeper lists draw at this level, like the parser's own limit. */
        const val MAX_DEPTH = 6
    }

    private fun kindOfLine(ls: Int): RowKind {
        val end = text.indexOf('\n', ls).let { if (it < 0) text.length else it }
        val c = text[firstNonSpace(ls, end)]
        return when {
            startsWithFence(ls, end) -> RowKind.Code
            c == '#' -> RowKind.Heading
            c == '>' -> RowKind.Quote
            isListItem(ls, end) -> RowKind.ListItem
            else -> RowKind.Prose
        }
    }

    private fun firstNonSpace(from: Int, to: Int): Int {
        var i = from
        while (i < to && (text[i] == ' ' || text[i] == '\t')) i++
        return if (i < to) i else from.coerceAtMost(text.length - 1)
    }

    private fun startsWithFence(ls: Int, nl: Int): Boolean {
        val i = firstNonSpace(ls, nl)
        return nl - i >= 3 && text[i] == '`' && text[i + 1] == '`' && text[i + 2] == '`'
    }

    private fun isListItem(ls: Int, nl: Int): Boolean {
        val i = firstNonSpace(ls, nl)
        if (
            nl - i >= 2 &&
                (text[i] == '-' || text[i] == '*' || text[i] == '+') &&
                text[i + 1] == ' '
        )
            return true
        var j = i
        while (j < nl && text[j].isDigit()) j++
        return j > i && j + 1 < nl && text[j] == '.' && text[j + 1] == ' '
    }

    private fun isBlank(from: Int, to: Int): Boolean {
        for (i in from until to) if (!text[i].isWhitespace()) return false
        return true
    }
}
