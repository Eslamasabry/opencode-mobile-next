package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.model.transcript.MessageInfo
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.model.transcript.MsgTime
import io.github.eslamasabry.oc.core.model.transcript.Part
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.core.model.transcript.Tokens
import io.github.eslamasabry.oc.core.model.transcript.ToolState
import io.github.eslamasabry.oc.core.model.transcript.ToolStatus
import io.github.eslamasabry.oc.core.testing.TestClock
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.engine.transcript.detachedTranscript
import io.github.eslamasabry.oc.engine.transcript.ledger.TurnWorkCache
import io.github.eslamasabry.oc.engine.transcript.ledger.turnWork
import io.github.eslamasabry.oc.engine.transcript.turnfacts.contextReading
import io.github.eslamasabry.oc.engine.transcript.turnfacts.contextSheetFacts
import io.github.eslamasabry.oc.engine.transcript.turnfacts.runResult
import io.github.eslamasabry.oc.feature.chat.world.P3Bridge
import io.github.eslamasabry.oc.feature.chat.world.TurnFeedKeeper
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * B-CHAT-096: a long session keeps one copy of each part's search text. A turn whose tool wrote 32 KiB must not cost
 * the open chat three times that: the retained heap per turn stays flat from 100 to 1000 turns and under two and a
 * half copies of what the turn wrote. JVM only (it reads the heap through [Runtime]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RetainedHeapPerTurnTest {
    private fun outputOf(i: Int): String = "turn$i" + "x".repeat(OUTPUT_CHARS - "turn$i".length)

    private fun turns(n: Int): List<MessageWithParts> {
        val sid = Ref.sessionId.raw
        val page = ArrayList<MessageWithParts>(2 * n)
        for (i in 0 until n) {
            val t = 1_000L + i * 10
            page += MessageWithParts(
                MessageInfo("u$i", sid, Role.User, time = MsgTime(t, null)),
                listOf(Part("q$i", "u$i", sid, PartType.Text, "text", text = "go $i", ended = true)).toImmutableList(),
            )
            val tool = ToolState(
                ToolStatus.Completed,
                input = JsonObject(mapOf("command" to JsonPrimitive("echo $i"))),
                output = outputOf(i),
                startedAtMs = t + 2,
                completedAtMs = t + 3,
            )
            val parts = listOf(
                Part("t$i", "a$i", sid, PartType.Tool, "tool", callId = "t$i", toolName = "bash", tool = tool),
                Part("d$i", "a$i", sid, PartType.Text, "text", text = "done", ended = true),
            )
            val info = MessageInfo(
                "a$i",
                sid,
                Role.Assistant,
                time = MsgTime(t + 1, t + 2),
                finish = "stop",
                providerId = "p",
                modelId = "m",
                tokens = Tokens(input = 1_000, output = 100),
            )
            page += MessageWithParts(info, parts.toImmutableList())
        }
        return page
    }

    /** This test measures what a session keeps, so it asks for a collection on purpose before each reading. */
    @Suppress("ExplicitGarbageCollectionCall")
    private fun retained(): Long {
        System.gc()
        System.gc()
        return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    }

    /** Builds an [n]-turn session the app's way and returns the heap it keeps per turn. */
    private suspend fun TestScope.perTurn(n: Int): Long {
        val sid = Ref.sessionId.raw
        val baseline = retained()
        val page = turns(n)
        val keeper = TurnFeedKeeper(sid)
        keeper.history(page, newest = true)
        val dispatchers = TestDispatchers(StandardTestDispatcher(testScheduler))
        val handle = detachedTranscript(sid, dispatchers, TestClock(), backgroundScope)
        val watcher = launch { handle.state.collect {} }
        handle.loadHistory(page.map { P3Bridge(sid).message(it) })
        advanceUntilIdle()
        val snap = keeper.feed.value.ledger
        val results = snap.turns.map { runResult(it.messages, historyComplete = it.turnId != "head") }
        val reading = contextReading(snap.messages) { _, _ -> CONTEXT_WINDOW }
        val sheet = contextSheetFacts(snap.messages, CONTEXT_WINDOW)
        val work = turnWork(snap, busy = false, cache = TurnWorkCache())
        // Read after the measurement, so nothing the presenter keeps is collected before it.
        val facts = listOf(results, reading, sheet, work)
        val after = retained()
        check(facts.size == 4 && results.size == n) { "the turn facts were worked out for every turn" }
        assertTrue(handle.counters.derives > 0, "the reducer derived")
        val entry = handle.state.value.searchText.first { it.sourceId == "a0/t0" }.text
        assertTrue("bash" in entry, "turn 0's search text names its tool")
        assertTrue(outputOf(0) in entry, "turn 0's search text holds its whole output")
        assertTrue(keeper.feed.value.ledger.turns.size == n, "the ledger holds all $n turns")
        watcher.cancel()
        handle.close()
        advanceUntilIdle()
        return (after - baseline) / n
    }

    @Test
    fun `B-CHAT-096 a long session keeps one copy of each part's search text`() = runTest {
        val perTurn100 = perTurn(100)
        val perTurn1000 = perTurn(1000)
        val measured = "retained bytes per turn: 100 turns = $perTurn100, 1000 turns = $perTurn1000"
        assertTrue(perTurn1000 <= 1.25 * perTurn100, "the retained heap per turn grows with the session; $measured")
        assertTrue(
            perTurn1000 <= 2.5 * OUTPUT_CHARS,
            "a turn keeps more than two and a half copies of its $OUTPUT_CHARS-byte output; $measured",
        )
    }

    private companion object {
        const val OUTPUT_CHARS = 32_768
        const val CONTEXT_WINDOW = 200_000L
    }
}
