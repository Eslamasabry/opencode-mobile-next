package io.github.eslamasabry.oc.engine.transcript

import io.github.eslamasabry.oc.engine.transcript.Ev.S
import io.github.eslamasabry.oc.engine.transcript.internal.TranscriptModel
import io.github.eslamasabry.oc.engine.transcript.state.BlockRow
import io.github.eslamasabry.oc.engine.transcript.state.FooterRow
import io.github.eslamasabry.oc.engine.transcript.state.GatewayEvent
import io.github.eslamasabry.oc.engine.transcript.state.MessageInfo
import io.github.eslamasabry.oc.engine.transcript.state.MessageWithParts
import io.github.eslamasabry.oc.engine.transcript.state.Part
import io.github.eslamasabry.oc.engine.transcript.state.PartType
import io.github.eslamasabry.oc.engine.transcript.state.Role
import io.github.eslamasabry.oc.engine.transcript.state.RunOutcome
import io.github.eslamasabry.oc.engine.transcript.state.ToolStatus
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptState
import io.github.eslamasabry.oc.engine.transcript.state.WorkLineRow
import io.github.eslamasabry.oc.engine.transcript.state.WorkState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * SHORTEN-05: a run that starts before any new message arrives (the server says "busy" before the
 * new prompt lands) must not reopen the answer the chat already shows as finished. Real new
 * activity (a new turn, a continuation of the same turn, words streamed into the answer) still
 * streams and finishes as before. The real transcript reducer, no UI.
 */
class CompletedTurnRunStartTest {
    private val counters = TranscriptCounters()
    private val model = TranscriptModel(S, counters)
    private var revision = 0L

    private fun derive(): TranscriptState = model.derive(++revision)

    private fun apply(vararg events: GatewayEvent) = events.forEach { model.apply(it) }

    private fun userTurn(id: String, words: String, at: Long) =
        MessageWithParts(
            MessageInfo(id, S, Role.User, createdMs = at),
            listOf(Part("$id-t", id, S, PartType.Text, text = words, ended = true)),
        )

    /** How an answer ended: finish reason, completed or not, error, and whether its parts carry the end mark. */
    private data class Ending(
        val finish: String? = "stop",
        val completed: Boolean = true,
        val error: String? = null,
        val partsEnded: Boolean = false,
    )

    /** A final answer as history gives it: completed, finish "stop", its text a plain draft (no end mark). */
    private fun answer(id: String, words: String, at: Long, ending: Ending = Ending(), tool: Boolean = false) =
        MessageWithParts(
            MessageInfo(
                id,
                S,
                Role.Assistant,
                createdMs = at,
                completedMs = if (ending.completed) at + 5 else null,
                finish = ending.finish,
                errorText = ending.error,
            ),
            buildList {
                if (tool) {
                    val done = ToolStatus.Completed
                    add(Part("$id-c", id, S, PartType.Tool, toolName = "bash", toolStatus = done, ended = true))
                }
                add(Part("$id-t", id, S, PartType.Text, text = words, ended = ending.partsEnded))
            },
        )

    private fun hydrate(vararg page: MessageWithParts): TranscriptState {
        model.loadHistory(page.toList())
        return derive()
    }

    private fun completedChat(tool: Boolean = false): TranscriptState =
        hydrate(userTurn("u1", "Fix the build", 1), answer("a1", "Done. The build passes.", 2, tool = tool))

    private fun footer(s: TranscriptState, turn: String): FooterRow? =
        s.rows.firstOrNull { it.key == "footer:$turn" } as? FooterRow

    private fun liveKeys(s: TranscriptState): List<String> =
        s.rows.filterIsInstance<BlockRow>().filter { it.live }.map { it.key }

    private fun liveIn(s: TranscriptState, message: String): Boolean =
        s.rows.filterIsInstance<BlockRow>().any { it.live && it.key.startsWith("b:$message/") }

    private fun work(s: TranscriptState, turn: String): WorkLineRow =
        assertNotNull(s.rows.firstOrNull { it.key == "work:$turn" } as? WorkLineRow, "work line of $turn")

    private fun assertSameRows(before: TranscriptState, after: TranscriptState, stage: String) {
        assertEquals(before.rows.map { it.key }, after.rows.map { it.key }, "$stage: same rows in the same order")
        before.rows.forEachIndexed { i, row -> assertSame(row, after.rows[i], "$stage: row ${row.key} kept") }
    }

    @Test
    fun `B-SHORTEN-05-01 a completed answer keeps its footer and no caret through a run that brings no message`() {
        val idle = completedChat()
        val shown = assertNotNull(footer(idle, "u1"), "the hydrated answer shows its footer")
        assertEquals(emptyList(), liveKeys(idle), "the hydrated answer shows no caret")

        apply(GatewayEvent.RunStarted(S))
        val busy = derive()
        assertTrue(busy.run.busy, "the run status says busy while the run is open")
        assertSame(shown, footer(busy, "u1"), "the finished answer keeps its footer while the run waits")
        assertEquals(emptyList(), liveKeys(busy), "the finished answer never streams while the run waits")
        assertSameRows(idle, busy, "run started")

        apply(GatewayEvent.RunEnded(S, RunOutcome.Succeeded))
        val ended = derive()
        assertFalse(ended.run.busy, "the run status says idle once the run ended")
        assertEquals(RunOutcome.Succeeded, ended.run.lastOutcome, "the run status keeps the run's outcome")
        assertSame(shown, footer(ended, "u1"), "the finished answer keeps its footer after the run")
        assertEquals(emptyList(), liveKeys(ended), "the finished answer shows no caret after the run")
        assertSameRows(idle, ended, "run ended")
    }

    @Test
    fun `B-SHORTEN-05-01 an empty run that is stopped keeps the finished answer's footer and says interrupted`() {
        val idle = completedChat(tool = true)
        val shown = assertNotNull(footer(idle, "u1"))
        assertEquals(WorkState.Done, work(idle, "u1").state)
        apply(GatewayEvent.RunStarted(S))
        val busy = derive()
        assertSame(shown, footer(busy, "u1"), "the finished answer keeps its footer while the run waits")
        assertEquals(WorkState.Done, work(busy, "u1").state, "the finished turn's work stays done while the run waits")
        apply(GatewayEvent.RunEnded(S, RunOutcome.Interrupted("user")))
        val stopped = derive()
        assertFalse(stopped.run.busy)
        assertEquals(RunOutcome.Interrupted("user"), stopped.run.lastOutcome, "the run status says interrupted")
        assertSame(shown, footer(stopped, "u1"), "the finished answer keeps its footer")
        assertEquals(emptyList(), liveKeys(stopped), "the finished answer shows no caret")
    }

    @Test
    fun `B-SHORTEN-05-02 a new turn after the run starts streams, and the finished turn stays finished`() {
        val idle = completedChat()
        val shown = footer(idle, "u1")
        apply(GatewayEvent.RunStarted(S))
        derive()
        Ev.prompt("u2", "Now the tests").forEach(model::apply)
        apply(Ev.assistant("a2"), Ev.text("a2", "a2-t"), Ev.delta("a2", "a2-t", "Running them"))
        val streaming = derive()
        assertTrue(liveIn(streaming, "a2"), "the new reply streams")
        assertFalse(liveIn(streaming, "a1"), "the finished answer does not stream")
        assertSame(shown, footer(streaming, "u1"), "the finished turn keeps its footer")
        assertNull(footer(streaming, "u2"), "the running turn has no footer yet")

        apply(GatewayEvent.RunEnded(S, RunOutcome.Succeeded))
        val ended = derive()
        assertEquals(emptyList(), liveKeys(ended), "nothing streams once the run ended")
        assertNotNull(footer(ended, "u2"), "the new turn shows its footer once the run ended")
        assertSame(shown, footer(ended, "u1"))
    }

    @Test
    fun `B-SHORTEN-05-02 a continuation of the same turn reopens it and finishes it again`() {
        completedChat()
        apply(GatewayEvent.RunStarted(S))
        derive()
        apply(
            GatewayEvent.MessageUpserted(MessageInfo("a2", S, Role.Assistant, createdMs = 9)),
            Ev.text("a2", "a2-t"),
            Ev.delta("a2", "a2-t", "One more thing"),
        )
        val streaming = derive()
        assertNull(footer(streaming, "u1"), "the continued turn is running again: no footer")
        assertTrue(liveIn(streaming, "a2"), "the continuation streams")

        apply(GatewayEvent.RunEnded(S, RunOutcome.Succeeded))
        val ended = derive()
        assertEquals(emptyList(), liveKeys(ended))
        assertEquals(9L, assertNotNull(footer(ended, "u1")).createdMs, "the footer names the newest reply")
    }

    @Test
    fun `B-SHORTEN-05-02 words streamed into the finished answer itself reopen it`() {
        completedChat()
        apply(GatewayEvent.RunStarted(S))
        derive()
        apply(Ev.delta("a1", "a1-t", " And one more line."))
        val streaming = derive()
        assertNull(footer(streaming, "u1"), "an answer that grows again is not finished")
        assertTrue(liveIn(streaming, "a1"), "the answer streams its new words")
    }

    @Test
    fun `B-SHORTEN-05-02 a step that ended in tool calls or has not completed is still waiting`() {
        hydrate(
            userTurn("u1", "Fix the build", 1),
            answer("a1", "Let me look.", 2, Ending(finish = "tool-calls"), tool = true),
        )
        apply(GatewayEvent.RunStarted(S))
        val tools = derive()
        assertNull(footer(tools, "u1"), "a step that called tools is not the turn's end")
        assertTrue(liveIn(tools, "a1"), "its open text still streams")

        val pending = TranscriptModel(S, TranscriptCounters())
        pending.loadHistory(
            listOf(userTurn("u1", "Fix it", 1), answer("a1", "Work", 2, Ending(finish = null, completed = false))),
        )
        pending.apply(GatewayEvent.RunStarted(S))
        assertNull(footer(pending.derive(1), "u1"), "a pending answer is not finished")
    }

    @Test
    fun `B-SHORTEN-05-02 a failed answer being retried is not held finished and the retry finishes it`() {
        hydrate(
            userTurn("u1", "Fix the build", 1),
            answer("a1", "", 2, Ending(finish = "error", error = "Rate limited")),
        )
        apply(GatewayEvent.RunStarted(S))
        assertNull(footer(derive(), "u1"), "the retry is running: the failed footer is not shown")
        apply(
            GatewayEvent.MessageUpserted(MessageInfo("a2", S, Role.Assistant, createdMs = 9)),
            Ev.text("a2", "a2-t"),
            Ev.delta("a2", "a2-t", "Fixed"),
        )
        assertTrue(liveIn(derive(), "a2"), "the retry streams")
        apply(GatewayEvent.RunEnded(S, RunOutcome.Succeeded))
        val done = assertNotNull(footer(derive(), "u1"))
        assertFalse(done.failed, "the retried turn ends as the retry ended")
    }

    @Test
    fun `B-SHORTEN-05-02 a real reply that is stopped still ends as stopped`() {
        completedChat()
        apply(GatewayEvent.RunStarted(S))
        derive()
        Ev.prompt("u2", "Run it").forEach(model::apply)
        apply(Ev.assistant("a2"), Ev.tool("a2", "c1", ToolStatus.Running))
        assertEquals(WorkState.Running, work(derive(), "u2").state)
        apply(GatewayEvent.RunEnded(S, RunOutcome.Interrupted("user")))
        val stopped = derive()
        assertEquals(WorkState.Stopped, work(stopped, "u2").state, "the stopped reply's work says stopped")
        assertNotNull(footer(stopped, "u2"))
    }

    @Test
    fun `B-SHORTEN-05-03 a run that brings no message rewrites no row and rebuilds no message`() {
        val page = ArrayList<MessageWithParts>()
        // Older answers come ended, as a history read gives them; the newest one is the plain draft of the bug.
        for (i in 0 until 40) {
            page += userTurn("u$i", "Ask $i", i * 10L + 1)
            page += answer("a$i", "Answer $i.", i * 10L + 2, Ending(partsEnded = i < 39))
        }
        val idle = hydrate(*page.toTypedArray())
        val writes = counters.rowWrites
        val passes = counters.displayPassMessages
        val visits = counters.historyVisits
        apply(GatewayEvent.RunStarted(S))
        val busy = derive()
        assertEquals(0L, counters.rowWrites - writes, "no row rewritten when the run starts")
        assertEquals(0, counters.displayPassMessages - passes, "no message rebuilt when the run starts")
        assertEquals(0L, counters.historyVisits - visits, "no walk over the history when the run starts")
        assertSameRows(idle, busy, "run started")

        apply(GatewayEvent.RunEnded(S, RunOutcome.Succeeded))
        val ended = derive()
        assertEquals(0L, counters.rowWrites - writes, "no row rewritten when the empty run ends")
        assertSameRows(idle, ended, "run ended")

        // The finished turn's rows keep their instances when a new turn arrives after it.
        apply(GatewayEvent.RunStarted(S))
        derive()
        Ev.prompt("u40", "One more").forEach(model::apply)
        val next = derive()
        for (row in idle.rows) {
            assertSame(row, next.rows[next.indexOf(row.key)], "row ${row.key} kept when a new turn arrives")
        }
    }
}
