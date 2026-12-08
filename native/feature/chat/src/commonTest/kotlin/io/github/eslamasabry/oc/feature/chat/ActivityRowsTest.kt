package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.core.model.transcript.ToolStatus
import io.github.eslamasabry.oc.feature.chat.ActivityFixtures.agent
import io.github.eslamasabry.oc.feature.chat.ActivityFixtures.json
import io.github.eslamasabry.oc.feature.chat.ActivityFixtures.tool
import io.github.eslamasabry.oc.feature.chat.ActivityFixtures.turns
import io.github.eslamasabry.oc.feature.chat.ActivityFixtures.user
import io.github.eslamasabry.oc.feature.chat.activity.ActivityChip
import io.github.eslamasabry.oc.feature.chat.activity.ActivityRow
import io.github.eslamasabry.oc.feature.chat.activity.ActivityVerb
import io.github.eslamasabry.oc.feature.chat.activity.activityRows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Activity timeline's rows, worked out from the chat's own transcript state (B-CHAT-ACT-001..006). */
class ActivityRowsTest {
    private fun one(vararg steps: io.github.eslamasabry.oc.core.model.transcript.Part): List<ActivityRow> =
        activityRows(turns(user("u1", "Do it", 1_000), agent("a1", 2_000, steps.toList())))

    private fun List<ActivityRow>.events() = filterIsInstance<ActivityRow.Event>()

    private fun List<ActivityRow>.single(verb: ActivityVerb) = events().single { it.verb == verb }

    @Test
    fun `B-CHAT-ACT-001 each tool step is one row with its verb, time and chip`() {
        val rows =
            one(
                tool("r", "read", input = json("filePath" to "/repo/src/Main.kt"), startedAtMs = 5_000),
                tool("l", "list", input = json("path" to "src")),
                tool("g", "glob", input = json("pattern" to "**/*.kt")),
                tool("q", "grep", input = json("pattern" to "TODO")),
                tool(
                    "e",
                    "edit",
                    input = json("filePath" to "src/Main.kt"),
                    metadata = json("filediff" to json("additions" to 3, "deletions" to 1)),
                ),
                tool("p", "patch", metadata = json("files" to kotlinx.serialization.json.JsonArray(emptyList()))),
                tool("w", "write", input = json("filePath" to "notes.md")),
                tool("s", "bash", input = json("command" to "npm test\nnpm run lint"), metadata = json("exit" to 0)),
                tool("f", "webfetch", input = json("url" to "https://example.org")),
                tool("ws", "websearch", input = json("query" to "kotlin")),
                tool("o", "render_mermaid_diagram"),
            )
        val events = rows.events()
        assertEquals(
            listOf(
                ActivityVerb.Read,
                ActivityVerb.Listed,
                ActivityVerb.Searched,
                ActivityVerb.Searched,
                ActivityVerb.Edited,
                ActivityVerb.Edited,
                ActivityVerb.Wrote,
                ActivityVerb.Ran,
                ActivityVerb.Fetched,
                ActivityVerb.SearchedWeb,
                ActivityVerb.Used,
            ),
            events.map { it.verb },
            "one row per step, oldest first",
        )
        val read = events[0]
        assertEquals(ActivityChip.File("Main.kt", null, null), read.chip)
        assertEquals(5_000L, read.timeMs, "the step's own start")
        assertEquals(2_000L, events[1].timeMs, "else the message's creation")
        assertEquals(ActivityChip.File("Main.kt", 3, 1), events[4].chip)
        assertEquals(ActivityChip.File("notes.md", null, null), events[6].chip)
        assertEquals(ActivityChip.Command("npm test"), events[7].chip, "a command chip holds its first line")
        assertEquals("render mermaid diagram", events[10].subject, "any other tool: its id as words")
        assertTrue(events.all { it.lane == 0 && it.helper == null && !it.failed })
        assertEquals(events.size, events.map { it.key }.toSet().size, "keys are unique")
        assertEquals("a1/r", read.key, "message id plus part id")
    }

    @Test
    fun `B-CHAT-ACT-001 a phone agent's diff is counted inside its hunks, never its headers`() {
        val diff = "--- a/x.kt\n+++ b/x.kt\n@@ -1,3 +1,4 @@\n keep\n-old\n+new\n+more\n"
        val rows = one(tool("e", "edit", input = json("filePath" to "x.kt"), metadata = json("diff" to diff)))
        assertEquals(ActivityChip.File("x.kt", 2, 1), rows.single(ActivityVerb.Edited).chip)
        val same = json("diff" to "@@ -1 +1 @@\n same\n")
        val none = one(tool("e", "edit", input = json("filePath" to "x.kt"), metadata = same))
        assertEquals(ActivityChip.File("x.kt", null, null), none.single(ActivityVerb.Edited).chip, "zero stays unknown")
    }

    @Test
    fun `B-CHAT-ACT-001 a patch of several files names no file`() {
        val files =
            kotlinx.serialization.json.JsonArray(
                listOf(json("additions" to 4, "deletions" to 2), json("additions" to 1, "deletions" to 0)),
            )
        val patch = one(tool("p", "apply_patch", metadata = json("files" to files))).single(ActivityVerb.Edited)
        assertNull(patch.subject)
        assertNull(patch.chip)
    }

    @Test
    fun `B-CHAT-ACT-002 a helper branches out, its steps sit on its lane, then it joins back`() {
        val launch =
            tool(
                "h",
                "task",
                input = json("description" to "Fix the tests", "subagent_type" to "tester"),
                metadata = json("sessionId" to "ses_child"),
                output = "All green now.",
                startedAtMs = 3_000,
                completedAtMs = 9_000,
            )
        val after = tool("after", "read", input = json("filePath" to "a.kt"))
        val child = agent("c1", 4_000, listOf(tool("ce", "edit", input = json("filePath" to "b.kt"))), "ses_child")
        val rows =
            activityRows(
                turns(user("u1", "Do it", 1_000), agent("a1", 2_000, listOf(launch, after))),
                childMessages = mapOf("ses_child" to listOf(child)),
            )
        val shape = rows.drop(1).map { r -> (r as? ActivityRow.Event)?.verb?.name ?: "Note" }
        assertEquals(listOf("HandedOff", "Edited", "Note", "Finished", "Read"), shape)
        val handed = rows.single(ActivityVerb.HandedOff)
        assertEquals(0, handed.lane)
        assertEquals(1, handed.opensLane)
        assertEquals("tester", handed.helper)
        assertEquals("Fix the tests", handed.subject)
        val step = rows.single(ActivityVerb.Edited)
        assertEquals(1, step.lane)
        assertEquals("tester", step.helper)
        val note = rows.filterIsInstance<ActivityRow.Note>().single()
        assertEquals(1, note.lane)
        assertEquals("All green now.", note.text)
        val done = rows.single(ActivityVerb.Finished)
        assertEquals(1, done.lane)
        assertEquals(1, done.closesLane)
        assertEquals(9_000L, done.timeMs, "the helper's completion")
        assertFalse(done.failed)
        assertEquals(0, rows.single(ActivityVerb.Read).lane, "the main line goes on")
    }

    @Test
    fun `B-CHAT-ACT-002 a helper without known steps still branches and joins, its type may be missing`() {
        val launch = tool("h", "subagent", input = json("description" to "Look around"), completedAtMs = 7_000)
        val rows = one(launch)
        assertEquals(listOf(ActivityVerb.HandedOff, ActivityVerb.Finished), rows.events().map { it.verb })
        assertNull(rows.single(ActivityVerb.HandedOff).helper)
    }

    @Test
    fun `B-CHAT-ACT-002 lanes are 1 then 2 and a third helper open at once shares lane 2`() {
        fun helper(id: String) = tool(id, "task", input = json("description" to id), status = ToolStatus.Running)
        val rows = one(helper("h1"), helper("h2"), helper("h3"))
        assertEquals(listOf(1, 2, 2), rows.events().map { it.opensLane })
        assertTrue(rows.events().none { it.verb == ActivityVerb.Finished }, "a running helper never joins")
    }

    @Test
    fun `B-CHAT-ACT-002 a lane is free again once its helper joined`() {
        fun helper(id: String) = tool(id, "task", input = json("description" to id))
        val rows = one(helper("h1"), tool("r", "read", input = json("filePath" to "a.kt")), helper("h2"))
        assertEquals(listOf(1, 1), rows.events().mapNotNull { it.opensLane })
    }

    @Test
    fun `B-CHAT-ACT-003 a failed step shows a failure chip, never the server's words`() {
        val rows =
            one(
                tool("s", "bash", input = json("command" to "npm test"), metadata = json("exit" to 1)),
                tool("e", "edit", status = ToolStatus.Error, input = json("filePath" to "a.kt"), output = "EACCES /x"),
                tool("ok", "bash", input = json("command" to "ls"), metadata = json("exit" to 0)),
                tool("run", "bash", status = ToolStatus.Running, input = json("command" to "sleep 9")),
            )
        val events = rows.events()
        val exit = events[0]
        val error = events[1]
        val ok = events[2]
        val running = events[3]
        assertEquals(ActivityChip.Failure(1), exit.chip)
        assertTrue(exit.failed)
        assertEquals("npm test", exit.subject, "the subject keeps the command")
        assertEquals(ActivityChip.Failure(null), error.chip)
        assertEquals("a.kt", error.subject, "the subject keeps the file")
        assertTrue(error.failed)
        assertFalse(rows.toString().contains("EACCES"), "no raw error text")
        assertEquals(ActivityChip.Command("ls"), ok.chip)
        assertFalse(ok.failed)
        assertEquals(ActivityChip.Command("sleep 9"), running.chip, "a running step has no failure chip")
        assertFalse(running.failed)
    }

    @Test
    fun `B-CHAT-ACT-003 a failed helper joins with a failure`() {
        val launch = tool("h", "task", status = ToolStatus.Error, input = json("description" to "Try"), output = "boom")
        val done = one(launch).single(ActivityVerb.Finished)
        assertTrue(done.failed)
        assertEquals(ActivityChip.Failure(null), done.chip)
    }

    @Test
    fun `B-CHAT-ACT-004 one group per person's message, headed by its whole first line`() {
        val rows =
            activityRows(
                turns(
                    agent("early", 500, listOf(tool("x", "read", input = json("filePath" to "x.kt")))),
                    user("u1", "Ship the pricing page for the new plans\nand more", 1_000),
                    agent("a1", 2_000, listOf(tool("r", "read", input = json("filePath" to "a.kt")))),
                    user("u2", "Thanks", 3_000),
                    agent("a2", 4_000, listOf(ActivityFixtures.textPart("", "t", "You're welcome"))),
                    user("u3", "Run it", 5_000),
                    agent("a3", 6_000, listOf(tool("s", "bash", input = json("command" to "make")))),
                ),
            )
        val groups = rows.filterIsInstance<ActivityRow.Group>()
        assertEquals(listOf("head", "u1", "u3"), groups.map { it.key }, "a turn with no step gives nothing")
        // The first line whole: nothing is cut (lead 12-08); the panel wraps it.
        assertEquals(listOf(null, "Ship the pricing page for the new plans", "Run it"), groups.map { it.heading })
        assertTrue(rows.first() is ActivityRow.Group)
    }

    @Test
    fun `B-CHAT-ACT-005 a background helper stays open until its conversation is known finished`() {
        val launch =
            tool(
                "h",
                "subagent",
                input = json("description" to "Work alone", "agent" to "general", "background" to true),
                metadata = json("sessionID" to "ses_bg"),
                completedAtMs = 3_000,
            )
        assertTrue(one(launch).events().none { it.verb == ActivityVerb.Finished }, "the launch ending is not the end")
        val turns = turns(user("u1", "Do it", 1_000), agent("a1", 2_000, listOf(launch)))
        val joined = activityRows(turns, finishedChildren = setOf("ses_bg"))
        assertEquals(1, joined.single(ActivityVerb.Finished).closesLane)
    }

    @Test
    fun `B-CHAT-ACT-005 a background task joins when its end notice names it, and the notice has no row`() {
        val launch =
            tool(
                "h",
                "task",
                input = json("description" to "Long build"),
                metadata = json("backgroundTask" to json("id" to "task-7", "label" to "build")),
                callId = "toolu_1",
            )
        val read = tool("r", "read", input = json("filePath" to "a.kt"))
        val byTask = tool("n", "task_notification", input = json("taskId" to "task-7", "status" to "completed"))
        val byCall = tool("n", "task_notification", input = json("toolUseId" to "toolu_1"))
        for (notice in listOf(byTask, byCall)) {
            val rows = one(launch, read, notice)
            assertEquals(
                listOf(ActivityVerb.HandedOff, ActivityVerb.Read, ActivityVerb.Finished),
                rows.events().map { it.verb },
            )
            assertEquals(1, rows.single(ActivityVerb.Finished).closesLane)
        }
        val unrelated = tool("n", "task_notification", input = json("taskId" to "other"))
        val left = one(launch, read, unrelated).events().map { it.verb }
        assertEquals(listOf(ActivityVerb.HandedOff, ActivityVerb.Read), left)
    }

    @Test
    fun `B-CHAT-ACT-005 an open background helper keeps its lane, so the next one takes lane 2`() {
        val bg = tool("h1", "task", input = json("description" to "a", "background" to true))
        val next = tool("h2", "task", input = json("description" to "b"))
        assertEquals(listOf(1, 2), one(bg, next).events().mapNotNull { it.opensLane })
    }

    @Test
    fun `B-CHAT-ACT-006 a plan or to-do update is one updated-the-plan row`() {
        val rows = one(tool("t", "todowrite"), tool("t2", "todo"), tool("p", "plan", output = "1. Read\n2. Fix"))
        assertEquals(List(3) { ActivityVerb.UpdatedPlan }, rows.events().map { it.verb })
    }

    @Test
    fun `B-CHAT-ACT-002 the recorded OpenCode 2 conversation - a background helper, known finished, then a read`() {
        val f = ActivityFixtures.recorded
        val rows = activityRows(f.turns, f.childMessages, f.finishedChildren)
        val group = rows.first() as ActivityRow.Group
        assertEquals(ActivityFixtures.RECORDED_PROMPT, group.key)
        assertEquals("Use a background subagent to add a function multiply", group.heading)
        val events = rows.events()
        assertEquals(listOf(ActivityVerb.HandedOff, ActivityVerb.Finished, ActivityVerb.Read), events.map { it.verb })
        assertEquals("general", events[0].helper)
        assertEquals("Add multiply function to calc.py", events[0].subject)
        assertEquals(1_789_003_317_023L, events[0].timeMs)
        assertEquals(ActivityChip.File("calc.py", null, null), events[2].chip)
        assertEquals(1_789_003_350_209L, events[2].timeMs)
    }

    @Test
    fun `B-CHAT-ACT-002 the made-up sample - two helpers at once, a failed helper step, a long note`() {
        val f = ActivityFixtures.sample
        val rows = activityRows(f.turns, f.childMessages, f.finishedChildren)
        assertEquals(2, rows.filterIsInstance<ActivityRow.Group>().size)
        val handed = rows.events().filter { it.verb == ActivityVerb.HandedOff }
        assertEquals(listOf(1, 2), handed.map { it.opensLane })
        assertEquals(listOf("checkout", "copy"), handed.map { it.helper })
        val edits = rows.events().filter { it.verb == ActivityVerb.Edited }
        assertEquals(
            listOf(ActivityChip.File("PlanCatalog.kt", 184, null), ActivityChip.File("PricingCopy.kt", 62, 8)),
            edits.map { it.chip },
        )
        assertEquals(listOf(1, 2), edits.map { it.lane })
        assertTrue(rows.events().any { it.chip == ActivityChip.Failure(1) && it.lane == 0 })
        assertTrue(rows.events().any { it.chip == ActivityChip.Failure(null) && it.lane == 1 })
        assertEquals(ActivityFixtures.NOTE, rows.filterIsInstance<ActivityRow.Note>().single().text)
        assertEquals(1, rows.events().count { it.verb == ActivityVerb.UpdatedPlan })
        assertEquals(listOf(1, 2), rows.events().mapNotNull { it.closesLane })
    }
}
