package io.github.eslamasabry.oc.engine.transcript

import io.github.eslamasabry.oc.engine.transcript.Ev.S
import io.github.eslamasabry.oc.engine.transcript.internal.TranscriptModel
import io.github.eslamasabry.oc.engine.transcript.state.BlockRow
import io.github.eslamasabry.oc.engine.transcript.state.GatewayEvent
import io.github.eslamasabry.oc.engine.transcript.state.RowKind
import io.github.eslamasabry.oc.engine.transcript.state.RunOutcome
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Issue #175: a long paragraph with no line break was one row, however long: every streamed word re-laid out the
 * whole paragraph, and the fade's layer covered all of it. It is now cut into rows of at most [MAX_CHUNK] characters
 * at a space before a word, so the rows join back into the paragraph exactly.
 */
class LongParagraphChunkingTest {
    private val model = TranscriptModel(S, TranscriptCounters())
    private var revision = 0L

    private fun derive(): TranscriptState = model.derive(++revision)

    private fun blocks(s: TranscriptState) = s.rows.filterIsInstance<BlockRow>().reversed()

    private fun apply(vararg events: GatewayEvent) = events.forEach { model.apply(it) }

    /** About 3,500 characters of plain prose, no line break, ending on a full stop. */
    private fun paragraph(): String {
        val sb = StringBuilder()
        var i = 0
        while (sb.length < 3_500) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append("Sentence ${i++} explains why the long answer keeps flowing without a single line break.")
        }
        return sb.toString()
    }

    /** Each chunk at most [MAX_CHUNK] characters, cut after a space and before a letter: no word is broken. */
    private fun assertWordChunks(text: String, rows: List<BlockRow>) {
        assertTrue(rows.size >= 3, "a ${text.length}-character paragraph is one row: ${rows.map { it.text.length }}")
        assertEquals(text, rows.joinToString("") { it.text }, "the chunks join back into the paragraph exactly")
        assertTrue(rows.all { it.kind == RowKind.Prose }, "kinds ${rows.map { it.kind }}")
        assertTrue(rows.all { it.text.length <= MAX_CHUNK }, "chunk lengths ${rows.map { it.text.length }}")
        rows.zipWithNext().forEach { (a, b) ->
            assertTrue(
                a.text.endsWith(' ') && b.text.first().isLetter(),
                "cut inside a word: …${a.text.takeLast(12)}|${b.text.take(12)}…",
            )
        }
        assertEquals(listOf(false) + List(rows.size - 1) { true }, rows.map { it.continued })
        assertEquals(List(rows.size - 1) { true } + false, rows.map { it.continues })
        var at = 0
        rows.forEach {
            assertEquals(at, it.start, "chunks follow each other")
            at += it.text.length
        }
    }

    @Test
    fun `B-CHAT-096 a 3,500-character paragraph without a line break streams as word chunks of at most 1,200`() {
        val text = paragraph()
        apply(GatewayEvent.RunStarted(S), Ev.assistant("a"), Ev.text("a", "t"))
        derive()
        // Word-sized deltas, as a reply streams; the live row never holds more than one chunk.
        var at = 0
        while (at < text.length) {
            val next = minOf(text.length, at + 7)
            apply(Ev.delta("a", "t", text.substring(at, next)))
            at = next
            val live = blocks(derive()).last()
            assertTrue(live.live, "the newest row is live")
            assertTrue(live.text.length <= MAX_CHUNK, "the live row holds ${live.text.length} characters at $at")
        }
        model.apply(GatewayEvent.RunEnded(S, RunOutcome.Succeeded))
        val end = blocks(derive())
        assertTrue(end.none { it.live })
        assertWordChunks(text, end)
    }

    @Test
    fun `B-CHAT-096 a long paragraph loaded at once is cut exactly as it was while it streamed`() {
        val text = paragraph()
        apply(GatewayEvent.RunStarted(S), Ev.assistant("a"), Ev.text("a", "t"))
        text.chunked(5).forEach { apply(Ev.delta("a", "t", it)) }
        apply(GatewayEvent.RunEnded(S, RunOutcome.Succeeded))
        val streamed = blocks(derive())

        val loaded = LongParagraphChunkingTest()
        val whole = text + "\n\nAfter."
        loaded.apply(GatewayEvent.RunStarted(S), Ev.assistant("a"), Ev.text("a", "t", whole, ended = true))
        loaded.apply(GatewayEvent.RunEnded(S, RunOutcome.Succeeded))
        val rows = blocks(loaded.derive())
        assertEquals("After.", rows.last().text)
        assertWordChunks(text, rows.dropLast(1))
        assertEquals(streamed.map { it.key to it.text }, rows.dropLast(1).map { it.key to it.text })
    }

    @Test
    fun `B-CHAT-096 a cut never falls inside an inline code span or a link`() {
        val sb = StringBuilder()
        var i = 0
        while (sb.length < 3_500) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append("Run `gradle check with many words $i` then read ")
            sb.append("[the long report number $i](https://example.org/r).")
            i++
        }
        val text = sb.toString()
        apply(GatewayEvent.RunStarted(S), Ev.assistant("a"), Ev.text("a", "t", text, ended = true))
        apply(GatewayEvent.RunEnded(S, RunOutcome.Succeeded))
        val rows = blocks(derive())
        assertWordChunks(text, rows)
        rows.forEach { row ->
            assertEquals(0, row.text.count { it == '`' } % 2, "a code span cut: ${row.text.takeLast(40)}")
            val opened = row.text.count { it == '[' }
            assertEquals(opened, row.text.count { it == ']' }, "a link cut: ${row.text.takeLast(40)}")
        }
    }

    @Test
    fun `B-CHAT-096 a long line inside a code fence is never cut`() {
        val line = (0 until 400).joinToString(" ") { "token$it" }
        val fence = "```\n$line\n```"
        apply(GatewayEvent.RunStarted(S), Ev.assistant("a"), Ev.text("a", "t", fence, ended = true))
        apply(GatewayEvent.RunEnded(S, RunOutcome.Succeeded))
        val rows = blocks(derive())
        assertEquals(listOf(RowKind.Code), rows.map { it.kind })
        assertEquals(fence, rows.single().text)
    }

    private companion object {
        /** The paragraph chunk ceiling (StreamingChunk.CHARS). */
        const val MAX_CHUNK = 1_200
    }
}
