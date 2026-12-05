package io.github.eslamasabry.oc.engine.transcript

import io.github.eslamasabry.oc.engine.transcript.Ev.S
import io.github.eslamasabry.oc.engine.transcript.internal.TranscriptModel
import io.github.eslamasabry.oc.engine.transcript.state.BlockRow
import io.github.eslamasabry.oc.engine.transcript.state.GatewayEvent
import io.github.eslamasabry.oc.engine.transcript.state.Part
import io.github.eslamasabry.oc.engine.transcript.state.PartType
import io.github.eslamasabry.oc.engine.transcript.state.PromptRow
import io.github.eslamasabry.oc.engine.transcript.state.ToolStatus
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptState
import io.github.eslamasabry.oc.engine.transcript.state.WorkLineRow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A reply of many steps is one turn, and the newest turn was built again from its first message on every publish:
 * the work of each streamed word grew with the steps before it. One prompt, 1,500 steps, then 3,000 words into the
 * last step's text: whatever came before, a publish may only pass the message the event touched.
 */
class LongReplyWorkTest {
    @Test
    fun `B-CHAT-096 a reply of 1,500 tool steps costs flat work per event`() {
        val counters = TranscriptCounters()
        val model = TranscriptModel(S, counters)
        var revision = 0L
        val words = (0 until DELTAS).map { "word$it " }
        val events = buildEvents(words)
        val tailFrom = events.size - TAIL

        var passed = 0L
        var written = 0L
        val tail = ArrayList<TranscriptState>()
        events.forEachIndexed { i, event ->
            val pass0 = counters.displayPassMessages
            val writes0 = counters.rowWrites
            model.apply(event)
            val state = model.derive(++revision)
            if (i >= tailFrom) {
                passed += counters.displayPassMessages - pass0
                written += counters.rowWrites - writes0
                tail += state
            }
        }
        val summary =
            "last $TAIL events: displayPassMessages per event ${passed.toDouble() / TAIL}, " +
                "rowWrites per event ${written.toDouble() / TAIL}"
        println("LONG_REPLY_WORK $summary")
        // Flat: a word into the last step's text passes that message only, whatever the 1,500 steps before it.
        assertTrue(passed <= MAX_PER_EVENT * TAIL, "displayPassMessages: $summary")
        assertTrue(written <= MAX_PER_EVENT * TAIL, "rowWrites: $summary")

        // The words the person scrolls back to are all there, as chunks that join back into the text.
        val lastState = tail.last()
        val blocks = lastState.rows.filterIsInstance<BlockRow>().reversed()
        assertEquals(words.joinToString(""), joinBlocks(blocks))
        val kept = model.kept(KeptTranscript.MAX_MESSAGES)
        assertEquals(words.joinToString(""), kept.last().parts.first { it.type == PartType.Text }.text)

        // Retained state stays small: the steps fold into one work line, Find lists each step once, the kept page is
        // capped, and the rows built for the untouched messages are handed over again.
        assertEquals(2 + blocks.size, lastState.rows.size, lastState.rows.joinToString { it.key })
        val work = lastState.rows.filterIsInstance<WorkLineRow>().single()
        assertEquals(STEPS, work.calls)
        assertEquals(STEPS, lastState.searchText.size)
        assertEquals(KeptTranscript.MAX_MESSAGES, kept.size)
        tail.forEach { state ->
            assertSame(lastState.rows.last(), state.rows.last(), "the prompt row keeps its instance")
            assertSame(work, state.rows.filterIsInstance<WorkLineRow>().single(), "the work line keeps its instance")
        }
        assertTrue(lastState.rows.last() is PromptRow)
    }

    @Test
    fun `B-CHAT-096 a regroup in a later turn still refreshes an earlier dirty turn`() {
        val model = TranscriptModel(S, TranscriptCounters())
        var revision = 0L
        val setup =
            Ev.prompt("u0", "First") +
                listOf(Ev.assistant("a0"), Ev.text("a0", "t0", "Initial")) +
                Ev.prompt("u1", "Second") +
                listOf(Ev.assistant("a1"), Ev.text("a1", "t1", "Middle")) +
                Ev.prompt("u2", "Third") +
                listOf(Ev.assistant("a2"), Ev.text("a2", "t2", "Latest"), Ev.user("u3"))
        setup.forEach { model.apply(it) }
        model.derive(++revision)

        // One batch touches settled turn 0 and flips a non-prompt in turn 2 into turn 3's prompt.
        model.apply(Ev.delta("a0", "t0", " updated"))
        model.apply(Ev.text("u3", "u3-t", "Fourth", ended = true))
        val state = model.derive(++revision)

        val block = state.rows.filterIsInstance<BlockRow>().first { it.turnId == "u0" }
        assertTrue("updated" in block.text, "turn 0 row missed delta after regroup: ${block.text}")
        assertEquals("Initial updated", block.text)
    }

    private fun buildEvents(words: List<String>): List<GatewayEvent> {
        val events = ArrayList<GatewayEvent>()
        events += Ev.prompt("u", "List every file, then explain.")
        events += GatewayEvent.RunStarted(S)
        val last = "a${STEPS - 1}"
        repeat(STEPS) { i ->
            val step = "a$i"
            events += Ev.assistant(step)
            events +=
                GatewayEvent.PartUpserted(
                    Part(
                        "tool-0",
                        step,
                        S,
                        PartType.Tool,
                        toolName = "read",
                        toolStatus = ToolStatus.Completed,
                        ended = true,
                        searchText = "read src/File$i.kt",
                    )
                )
        }
        events += Ev.text(last, "t")
        events += words.map { Ev.delta(last, "t", it) }
        return events
    }

    private fun joinBlocks(blocks: List<BlockRow>): String {
        val shown = StringBuilder()
        blocks.forEachIndexed { i, b ->
            shown.append(b.text)
            if (i + 1 < blocks.size) shown.append(b.joinTo(blocks[i + 1]))
        }
        return shown.toString()
    }

    private companion object {
        const val STEPS = 1_500
        const val DELTAS = 3_000
        const val TAIL = 1_000

        /** The changed message is passed once and its changed tail row written out and in; little more may happen. */
        const val MAX_PER_EVENT = 8L
    }
}
