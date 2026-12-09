package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.engine.transcript.state.BlockRow
import io.github.eslamasabry.oc.engine.transcript.state.FooterRow
import io.github.eslamasabry.oc.engine.transcript.state.NewestFirst
import io.github.eslamasabry.oc.engine.transcript.state.Origin
import io.github.eslamasabry.oc.engine.transcript.state.PromptRow
import io.github.eslamasabry.oc.engine.transcript.state.RowKind
import io.github.eslamasabry.oc.engine.transcript.state.ThoughtRow
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import io.github.eslamasabry.oc.engine.transcript.state.WorkLineRow
import io.github.eslamasabry.oc.engine.transcript.state.WorkState
import io.github.eslamasabry.oc.feature.chat.presentation.LongTable
import io.github.eslamasabry.oc.feature.chat.presentation.lastBlockKeys
import io.github.eslamasabry.oc.feature.chat.ui.ScrollPlaceRules
import io.github.eslamasabry.oc.feature.chat.ui.TranscriptRowFacts
import io.github.eslamasabry.oc.feature.chat.ui.distinctKeys
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.toPersistentList

/**
 * Issue 147: what the transcript list takes from all of its rows (unique keys, long tables, the turns to copy, the
 * newest completed footer, the item keys and the kept scroll place) runs on every publish while a reply streams. It
 * must cost the live turn's rows, whatever number of settled turns lies behind it, and give what the full walk gives.
 */
class TranscriptRowFactsCostTest {
    private fun block(turn: String, part: String, start: Int, text: String, continued: Boolean = false, continues: Boolean = false, live: Boolean = false) =
        BlockRow("b:$turn-a/$part:$start", turn, RowKind.Prose, part, start, text, live, false, Origin.Loaded, continued, continues)

    /** One settled turn, oldest row first: prompt, thought, work line, words (a two-chunk table every tenth turn), footer. */
    private fun settledTurn(i: Int): List<TranscriptRow> {
        val t = "u$i"
        val words =
            if (i % 10 == 3)
                listOf(
                    block(t, "text-0", 0, "| a | b |\n|---|---|\n| 1 | 2 |", continues = true),
                    block(t, "text-0", 30, "| 3 | 4 |", continued = true),
                )
            else listOf(block(t, "text-0", 0, "Answer $i."))
        return listOf(PromptRow("prompt:$t", t, "Question $i"), ThoughtRow("thought:$t-a/r", t, "Thinking $i")) +
            WorkLineRow("work:$t", t, 2, 0, WorkState.Done) +
            words +
            FooterRow("footer:$t", t, failed = false)
    }

    /** The live turn after [n] publishes: its prompt, the settled blocks so far and a growing tail block. */
    private fun liveTurn(n: Int): List<TranscriptRow> =
        listOf<TranscriptRow>(PromptRow("prompt:live", "live", "Write the long reply.")) +
            (0 until n / 4).map { block("live", "text-0", it * 100, "Paragraph $it.") } +
            block("live", "text-0", (n / 4) * 100, "Tail ".repeat(n % 4 + 1), live = true)

    private fun rowsOf(settled: PersistentList<TranscriptRow>, live: List<TranscriptRow>): ImmutableList<TranscriptRow> =
        NewestFirst(settled.addAll(live), settled)

    /** A list that counts the elements read from it (the scroll place's capture reads through it). */
    private class Counted(private val inner: List<String>) : AbstractList<String>(), RandomAccess {
        var reads = 0L
        override val size: Int
            get() = inner.size

        override fun get(index: Int): String {
            reads++
            return inner[index]
        }
    }

    /**
     * Rows looked at per publish while 120 publishes of one reply stream after [turns] settled turns. The conversation
     * is open already (publish 0, not counted): what its settled turns hold was found once, as the list first drew them.
     */
    private fun perPublish(turns: Int): List<Long> {
        val settled = (0 until turns).flatMap(::settledTurn).toPersistentList()
        val metadata = mapOf("u${turns - 1}" to Unit)
        val facts = TranscriptRowFacts()
        facts.of(rowsOf(settled, liveTurn(0))).also { facts.newestCompleted(it.unique, metadata) }
        return (1..120).map { n ->
            val before = facts.visits
            val rows = rowsOf(settled, liveTurn(n))
            val list = facts.of(rows)
            facts.newestCompleted(list.unique, metadata)
            val keys = Counted(facts.itemKeys(listOf("live-line"), list.unique, listOf("earlier")))
            ScrollPlaceRules.capture(keys, 0, 0)
            facts.visits - before + keys.reads
        }
    }

    @Test
    fun `B-CHAT-096 PB-21 the list's per-publish passes do not grow with the settled turns loaded`() {
        val runs = listOf(20, 200, 1_000).associateWith(::perPublish)
        val summary = runs.entries.joinToString("; ") { (n, v) -> "$n turns: rows looked at max ${v.max()} mean ${v.sum() / v.size}" }
        println("LIST_COST $summary")
        assertTrue(runs.getValue(1_000).max() <= runs.getValue(20).max(), "rows looked at per publish grow with history: $summary")
    }

    @Test
    fun `B-CHAT-096 PB-22 the kept settled part gives what a walk over every row gives`() {
        val settled = (0 until 40).flatMap(::settledTurn).toPersistentList()
        val facts = TranscriptRowFacts()
        val metadata = mapOf("u12" to Unit, "u30" to Unit)
        for (n in listOf(1, 2, 7, 8, 30)) {
            val live = liveTurn(n) + FooterRow("footer:live", "live", failed = false)
            val rows = rowsOf(settled, live)
            val got = facts.of(rows)
            val plain: ImmutableList<TranscriptRow> = settled.addAll(live).asReversed().toPersistentList()
            val unique = plain.distinctKeys()
            assertEquals(unique, got.unique)
            assertEquals(LongTable.of(unique), got.tables)
            val copyable = unique.filterIsInstance<BlockRow>().filter { it.text.isNotBlank() }.map { it.turnId }.toSet()
            for (turn in unique.map { it.turnId }.toSet() + "nobody") assertEquals(turn in copyable, got.copyable(turn), turn)
            assertEquals(
                unique.filterIsInstance<FooterRow>().firstOrNull { metadata[it.turnId] != null }?.key,
                facts.newestCompleted(got.unique, metadata),
            )
            assertEquals(
                listOf("live-line") + unique.map { it.key } + "earlier",
                facts.itemKeys(listOf("live-line"), got.unique, listOf("earlier")).toList(),
            )
        }
        // A live row that repeats a settled key: the newest wins, as before.
        val clash = rowsOf(settled, listOf(PromptRow("prompt:u3", "live", "again")))
        val expected = settled.addAll(listOf(PromptRow("prompt:u3", "live", "again"))).asReversed().toPersistentList().distinctKeys()
        assertEquals(expected, facts.of(clash).unique)
    }

    @Test
    fun `B-CHAT-181 the kept last blocks give what a walk over every row gives`() {
        val facts = TranscriptRowFacts()
        val settled = (0 until 40).flatMap(::settledTurn).toPersistentList()
        val lives =
            listOf(0, 1, 2, 7, 8, 30).map(::liveTurn) +
                // A source in both parts: the live block starts later, then earlier, than the settled one.
                listOf(listOf(block("u5", "text-0", 999, "x", live = true))) +
                listOf(listOf(block("u3", "text-0", 10, "y", live = true)))
        val lists = lives.map { facts.of(rowsOf(settled, it)).unique } + listOf(settled.asReversed())
        for (u in lists) {
            val walked = lastBlockKeys(u)
            val kept = facts.lastBlocks(u)
            for (r in u.filterIsInstance<BlockRow>()) {
                val s = r.key.removePrefix("b:").substringBeforeLast(':')
                assertEquals(walked[s], kept[s], "source $s")
            }
        }
    }

    @Test
    fun `B-CHAT-181 the kept prompt time gives what a walk over every row gives`() {
        val facts = TranscriptRowFacts()
        val none = (0 until 40).flatMap(::settledTurn).toPersistentList()
        // Every seventh settled prompt carries its send time.
        val timed =
            none.map {
                val turn = it.turnId.drop(1).toInt()
                if (it is PromptRow && turn % 7 == 0) it.copy(createdMs = 1_000L + turn) else it
            }.toPersistentList()
        val lives =
            listOf(
                liveTurn(3),
                listOf(PromptRow("prompt:live", "live", "Sent.", createdMs = 42L)) + liveTurn(5).drop(1),
                emptyList(),
            )
        val lists =
            listOf(none, timed).flatMap { s -> lives.map { facts.of(rowsOf(s, it)).unique } } +
                listOf(none.asReversed(), timed.asReversed())
        for ((i, u) in lists.withIndex()) {
            val walked = u.firstNotNullOfOrNull { (it as? PromptRow)?.createdMs }
            assertEquals(walked, facts.promptSentMs(u), "list $i")
            assertEquals(walked, facts.promptSentMs(u), "list $i, asked again")
        }
    }

    @Test
    fun `B-CHAT-181 the item keys compare as their full key lists compare`() {
        val facts = TranscriptRowFacts()
        val settled = (0 until 40).flatMap(::settledTurn).toPersistentList()
        val again = (0 until 40).flatMap(::settledTurn).toPersistentList()
        val other = settled.removeAt(0).add(0, PromptRow("prompt:other", "u0", "Question 0"))
        fun keys(
            s: PersistentList<TranscriptRow>,
            live: List<TranscriptRow>,
            head: List<String> = listOf("live-line"),
        ) = facts.itemKeys(head, facts.of(rowsOf(s, live)).unique, listOf("earlier"))
        val at0 = listOf(block("live", "text-0", 0, "a", live = true))
        val at5 = listOf(block("live", "text-0", 5, "a", live = true))
        val pairs =
            listOf(
                // The same settled list, the live words grew under the same keys.
                keys(settled, liveTurn(1)) to keys(settled, liveTurn(2)),
                // The same settled list, a live key changed (same size, then another size).
                keys(settled, at0) to keys(settled, at5),
                keys(settled, liveTurn(3)) to keys(settled, liveTurn(4)),
                // Another head.
                keys(settled, liveTurn(1)) to keys(settled, liveTurn(1), head = emptyList()),
                // A new settled instance: the same rows, then a changed settled key.
                keys(settled, liveTurn(1)) to keys(again, liveTurn(1)),
                keys(settled, liveTurn(1)) to keys(other, liveTurn(1)),
            )
        val expected = listOf(true, false, false, false, true, false)
        for ((i, pair) in pairs.withIndex()) {
            val (a, b) = pair
            assertEquals(expected[i], a.toList() == b.toList(), "case $i: the full lists")
            assertEquals(a.toList() == b.toList(), a == b, "case $i")
            assertEquals(a.toList() == b.toList(), b == a, "case $i, the other way")
        }
    }
}
