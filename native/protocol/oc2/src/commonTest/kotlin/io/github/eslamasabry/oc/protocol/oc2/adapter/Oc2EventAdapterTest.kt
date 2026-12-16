package io.github.eslamasabry.oc.protocol.oc2.adapter

import io.github.eslamasabry.oc.protocol.oc2.events.Oc2Envelope
import io.github.eslamasabry.oc.protocol.oc2.wire.Oc2Wire
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ports test/api2_gateway_events_test.dart onto the neutral Oc2Adapted vocabulary (plan 04 §7.6, §11.2). */
class Oc2EventAdapterTest {
    private fun adapter() = Oc2EventAdapter(nowMs = { 1_000L })

    private fun Oc2EventAdapter.feed(json: String): List<Oc2Adapted> =
        adapt(Oc2Envelope.decode(Oc2Wire.json.parseToJsonElement(json)))

    private fun Oc2EventAdapter.v2(type: String, data: String): List<Oc2Adapted> {
        val body = Oc2Wire.json.parseToJsonElement(data).jsonObject
        val merged = JsonObject(mapOf("sessionID" to JsonPrimitive("ses_x")) + body)
        return feed("""{"type":"$type","data":$merged}""")
    }

    private fun Oc2EventAdapter.twoSearches() {
        v2("session.step.started", """{"assistantMessageID":"msg_a1","agent":"build"}""")
        for ((id, pattern) in listOf("call_1" to "Released|released", "call_2" to "focusFill|focusRing")) {
            v2("session.tool.input.started", """{"assistantMessageID":"msg_a1","id":"$id","name":"grep"}""")
            v2("session.tool.called", """{"assistantMessageID":"msg_a1","id":"$id","input":{"pattern":"$pattern"},"executed":false}""")
        }
    }

    private fun settled(out: List<Oc2Adapted>): Map<String, Oc2ToolStatus> =
        out.filterIsInstance<Oc2Adapted.PartUpserted>().mapNotNull { e -> e.part.tool?.let { e.part.partId to it.status } }
            .toMap()

    @Test
    fun `B-CHAT-005 a tool whose result was lost is settled when its step ends and the chat rereads`() {
        val adapter = adapter().apply { twoSearches() }
        val out = adapter.v2("session.step.ended", """{"assistantMessageID":"msg_a1","finish":"tool-calls"}""")
        assertEquals(mapOf("call_1" to Oc2ToolStatus.Completed, "call_2" to Oc2ToolStatus.Completed), settled(out))
        val first = assertIs<Oc2Adapted.PartUpserted>(out.first()).part.tool!!
        assertEquals("grep", first.name)
        assertEquals(buildJsonObject { put("pattern", "Released|released") }, first.input)
        assertTrue(out.any { it is Oc2Adapted.TranscriptStale })
        // The step end itself never ends the run (B-PROTO-040).
        assertTrue(out.none { it is Oc2Adapted.RunEnded })
    }

    @Test
    fun `B-CHAT-005 a result for a call never seen makes the chat reread and one that was seen does not`() {
        val fresh = adapter().v2(
            "session.tool.success",
            """{"assistantMessageID":"msg_a1","id":"call_9","content":[{"type":"text","text":"hello.txt"}],"executed":true}""",
        )
        assertTrue(fresh.any { it is Oc2Adapted.TranscriptStale })
        val seen = adapter().apply { twoSearches() }.v2(
            "session.tool.success",
            """{"assistantMessageID":"msg_a1","id":"call_1","content":[{"type":"text","text":"found"}],"executed":true}""",
        )
        assertTrue(seen.none { it is Oc2Adapted.TranscriptStale })
        val tool = assertIs<Oc2Adapted.PartUpserted>(seen.single()).part.tool!!
        assertEquals(Oc2ToolStatus.Completed, tool.status)
        assertEquals("found", tool.output)
        assertEquals(true, tool.executed)
    }

    @Test
    fun `B-CHAT-005 open calls settle when the next step starts and fail when the run is interrupted`() {
        val next = adapter().apply { twoSearches() }.v2("session.step.started", """{"assistantMessageID":"msg_a2","agent":"build"}""")
        assertEquals(mapOf("call_1" to Oc2ToolStatus.Completed, "call_2" to Oc2ToolStatus.Completed), settled(next))
        assertTrue(next.any { it is Oc2Adapted.TranscriptStale })

        val interrupted = adapter().apply { twoSearches() }.v2("session.execution.interrupted", """{"reason":"user"}""")
        assertEquals(mapOf("call_1" to Oc2ToolStatus.Error, "call_2" to Oc2ToolStatus.Error), settled(interrupted))
        val ended = assertIs<Oc2Adapted.RunEnded>(interrupted.last())
        assertEquals(Oc2RunOutcome.Interrupted("user"), ended.outcome)
    }

    @Test
    fun `B-CHAT-005 a result that arrived leaves nothing to settle and other conversations are left alone`() {
        val adapter = adapter().apply { twoSearches() }
        for (id in listOf("call_1", "call_2")) {
            adapter.v2("session.tool.success", """{"assistantMessageID":"msg_a1","id":"$id","content":[],"executed":false}""")
        }
        val out = adapter.v2("session.step.ended", """{"assistantMessageID":"msg_a1","finish":"tool-calls"}""")
        assertEquals(1, out.size)
        assertIs<Oc2Adapted.MessageUpserted>(out.single())

        val other = adapter().apply { twoSearches() }.feed(
            """{"type":"session.step.started","data":{"sessionID":"ses_other","assistantMessageID":"msg_b1","agent":"build"}}""",
        )
        assertTrue(settled(other).isEmpty())
    }

    @Test
    fun `B-CHAT-005 the tracker keeps at most 256 calls and evicts the oldest`() {
        val adapter = adapter()
        for (i in 0 until 300) adapter.v2("session.tool.input.started", """{"assistantMessageID":"msg_a1","id":"c$i","name":"t"}""")
        val out = adapter.v2("session.step.ended", """{"assistantMessageID":"msg_a1"}""")
        val ids = settled(out).keys
        assertEquals(256, ids.size)
        assertTrue("c0" !in ids && "c299" in ids)
    }

    @Test
    fun `a live tool failure of type permission rejected is the person's refusal with their note`() {
        val out = adapter().apply { twoSearches() }.v2(
            "session.tool.failed",
            """{"assistantMessageID":"msg_a1","id":"call_1","content":[],""" +
                """"error":{"type":"permission.rejected","message":"search src only"},"executed":false}""",
        )
        val tool = assertIs<Oc2Adapted.PartUpserted>(out.single()).part.tool!!
        assertEquals(Oc2ToolStatus.Error, tool.status)
        assertEquals("The user declined this tool call\nsearch src only", tool.error)
        val other = adapter().apply { twoSearches() }.v2(
            "session.tool.failed",
            """{"assistantMessageID":"msg_a1","id":"call_1","content":[],""" +
                """"error":{"type":"tool.execution","message":"boom"}}""",
        )
        assertEquals("boom", assertIs<Oc2Adapted.PartUpserted>(other.single()).part.tool!!.error)
    }

    @Test
    fun `B-PROTO-015 execution failure ends the run with the type and never also emits idle`() {
        val out = adapter().v2("session.execution.failed", """{"error":{"type":"provider.auth","message":"   "}}""")
        val ended = assertIs<Oc2Adapted.RunEnded>(out.single())
        val failed = assertIs<Oc2RunOutcome.Failed>(ended.outcome)
        assertEquals("provider.auth", failed.type)
        assertNull(failed.message, "a blank message is missing; the UI words it from the type")
        val succeeded = adapter().v2("session.execution.succeeded", "{}")
        assertEquals(Oc2RunOutcome.Succeeded, assertIs<Oc2Adapted.RunEnded>(succeeded.single()).outcome)
        val noReason = adapter().v2("session.execution.interrupted", """{"reason":" "}""")
        assertEquals(Oc2RunOutcome.Interrupted("unknown"), assertIs<Oc2Adapted.RunEnded>(noReason.single()).outcome)
    }

    @Test
    fun `B-PROTO-015 a failed step keeps the step model and carries the error type and status for Details`() {
        val adapter = adapter()
        adapter.v2("session.step.started", """{"assistantMessageID":"msg_1","agent":"build","model":{"id":"gpt","providerID":"openai"}}""")
        val out = adapter.v2("session.step.failed", """{"assistantMessageID":"msg_1","error":{"type":"api","message":"","status":529}}""")
        val info = assertIs<Oc2Adapted.MessageUpserted>(out.single()).message
        assertEquals("build", info.agent)
        assertEquals("openai", info.providerId)
        assertEquals("gpt", info.modelId)
        assertEquals(1_000L, info.completedMs)
        assertEquals(Oc2StepError(message = null, type = "api", status = 529), info.error)
    }

    @Test
    fun `B-PROTO-015 the prompt round-trip maps steps text and the inbox user message`() {
        val adapter = adapter()
        val enqueued = adapter.feed(
            """
            {"type":"session.inbox.enqueued","created":5,"data":{"sessionID":"s","inboxID":"msg_in",
             "item":{"type":"user","payload":{"text":"hi"},"delivery":"steer"}}}
            """,
        )
        assertEquals(3, enqueued.size)
        assertIs<Oc2Adapted.InboxChanged>(enqueued[0])
        val user = assertIs<Oc2Adapted.MessageUpserted>(enqueued[1]).message
        assertEquals("msg_in", user.id)
        assertEquals(Oc2MessageRole.User, user.role)
        assertEquals(5L, user.createdMs)
        val text0 = assertIs<Oc2Adapted.PartUpserted>(enqueued[2]).part
        assertEquals("text-0", text0.partId)
        assertEquals("hi", text0.text)

        val started = adapter.v2("session.step.started", """{"assistantMessageID":"msg_a"}""")
        assertIs<Oc2Adapted.RunStarted>(started.first())
        assertIs<Oc2Adapted.MessageUpserted>(started.last())
        val delta = assertIs<Oc2Adapted.PartDelta>(
            adapter.v2("session.text.delta", """{"assistantMessageID":"msg_a","ordinal":1,"delta":"po"}""").single(),
        )
        assertEquals("text-1", delta.partId)
        assertEquals(Oc2DeltaField.Text, delta.field)
        val ended = assertIs<Oc2Adapted.PartUpserted>(
            adapter.v2("session.reasoning.ended", """{"assistantMessageID":"msg_a","ordinal":0,"text":"think"}""").single(),
        )
        assertEquals("reasoning-0", ended.part.partId)
        assertEquals(1_000L, ended.part.endedAtMs)
        val raw = assertIs<Oc2Adapted.PartDelta>(
            adapter.v2("session.tool.input.delta", """{"assistantMessageID":"msg_a","id":"call_1","delta":"{\"a"}""").single(),
        )
        assertEquals(Oc2DeltaField.ToolInputRaw, raw.field)
        assertEquals("call_1", raw.partId)
    }

    @Test
    fun `B-PROTO-015 permission asked copies the source id to the call id and renames and hints map`() {
        val asked = assertIs<Oc2Adapted.PermissionAsked>(
            adapter().v2("permission.asked", """{"id":"per_1","action":"bash","source":{"type":"tool","messageID":"m","id":"call_1"}}""").single(),
        )
        assertEquals("call_1", asked.callId)
        assertEquals("per_1", asked.request.id)
        val renamed = assertIs<Oc2Adapted.SessionChanged>(adapter().v2("session.renamed", """{"title":"New"}""").single())
        assertEquals("New", renamed.title)
        assertEquals(false, renamed.replacesLocation)
        val moved = assertIs<Oc2Adapted.SessionChanged>(adapter().v2("session.moved", """{"location":{"directory":"/a"}}""").single())
        assertTrue(moved.replacesLocation)
        assertNull(moved.workspaceId, "a move back to a directory clears the workspace")
        assertEquals(
            listOf(Oc2Adapted.RefreshHint(Oc2HintKind.Catalog)),
            adapter().feed("""{"type":"models-dev.refreshed","data":{}}"""),
        )
        assertTrue(adapter().v2("session.model.selected", "{}").isEmpty(), "empty selections are ignored")
        assertTrue(adapter().v2("session.agent.selected", """{"agent":""}""").isEmpty())
    }

    @Test
    fun `B-PROTO-015 credential switches pass only when well formed and never carry a credential payload`() {
        val ok = adapter().feed("""{"type":"credential.switched","data":{"integrationID":"gh","credentialID":null,"secret":"x"}}""")
        assertEquals(Oc2Adapted.CredentialSwitched("gh", null), ok.first())
        assertEquals(Oc2Adapted.RefreshHint(Oc2HintKind.Integrations), ok.last())
        val missing = adapter().feed("""{"type":"credential.switched","data":{"integrationID":"gh"}}""")
        assertEquals(listOf<Oc2Adapted>(Oc2Adapted.RefreshHint(Oc2HintKind.Integrations)), missing)
    }

    @Test
    fun `B-PROTO-141 only Flutter's refresh set becomes a hint, every other family is counted and dropped`() {
        val forwarded = mapOf(
            "agent.updated" to Oc2HintKind.Agents,
            "config.updated" to Oc2HintKind.Config,
            "catalog.updated" to Oc2HintKind.Catalog,
            "models-dev.refreshed" to Oc2HintKind.Catalog,
            // OpenCode 2.4: the lists the plugins filled after startup.
            "model.updated" to Oc2HintKind.Catalog,
            "provider.updated" to Oc2HintKind.Catalog,
            "integration.updated" to Oc2HintKind.Integrations,
            "credential.updated" to Oc2HintKind.Integrations,
            "plugin.added" to Oc2HintKind.Plugins,
            "plugin.updated" to Oc2HintKind.Plugins,
            "websearch.updated" to Oc2HintKind.WebSearch,
        )
        for ((type, kind) in forwarded) {
            assertEquals(listOf<Oc2Adapted>(Oc2Adapted.RefreshHint(kind)), adapter().feed("""{"type":"$type","data":{}}"""), type)
        }
        // Review w1-data-oc2 MAJOR 6 / N4-D22: `filesystem.changed` fires on every tool write; none of these may start
        // a reload.
        val excluded = listOf(
            """{"type":"command.updated","data":{}}""",
            """{"type":"skill.updated","data":{}}""",
            """{"type":"reference.updated","data":{}}""",
            """{"type":"project.updated","data":{}}""",
            """{"type":"worktree.updated","data":{}}""",
            """{"type":"lsp.updated","data":{}}""",
            """{"type":"mcp.status.changed","data":{"server":"github"}}""",
            """{"type":"mcp.tools.changed","data":{"server":"github"}}""",
            """{"type":"vcs.branch.updated","data":{"branch":"main"}}""",
            """{"type":"filesystem.changed","data":{"file":"a.txt","change":"modified"}}""",
            """{"type":"filesystem.changed","data":{"file":"b.txt","change":"modified"}}""",
        )
        val a = adapter()
        for (json in excluded) assertEquals(emptyList(), a.feed(json), json)
        assertEquals(2, a.dropped["filesystem.changed"])
        assertEquals(1, a.dropped["lsp.updated"])
        assertEquals(excluded.size, a.dropped.values.sum())
    }

    @Test
    fun `B-PROTO-047 installation events keep the exact available and installed versions`() {
        assertEquals(
            listOf(Oc2Adapted.Installation(Oc2InstallationKind.Available, "2.2.5-rc.1+build.7")),
            adapter().feed("""{"type":"installation.update-available","data":{"version":"2.2.5-rc.1+build.7"}}"""),
        )
        assertEquals(
            listOf(Oc2Adapted.Installation(Oc2InstallationKind.Installed, "2.1.1")),
            adapter().feed("""{"type":"installation.updated","data":{"version":"2.1.1"}}"""),
        )
        assertTrue(adapter().feed("""{"type":"installation.updated","data":{}}""").isEmpty())
    }

    @Test
    fun `B-PROTO-090 retry scheduled and retry status map to run retrying with attempt and next time`() {
        val scheduled = assertIs<Oc2Adapted.RunRetrying>(
            adapter().v2("session.retry.scheduled", """{"attempt":2,"at":99,"error":{"type":"api","message":"Overloaded"}}""").single(),
        )
        assertEquals(2, scheduled.attempt)
        assertEquals(99L, scheduled.nextAtMs)
        assertEquals("Overloaded", scheduled.message)
        val status = assertIs<Oc2Adapted.RunRetrying>(
            adapter().v2("session.status", """{"status":{"type":"retry","attempt":3,"next":7}}""").single(),
        )
        assertEquals(3, status.attempt)
        assertIs<Oc2Adapted.RunIdle>(adapter().v2("session.idle", "{}").single())
        assertIs<Oc2Adapted.RunStarted>(adapter().v2("session.status", """{"status":{"type":"busy"}}""").single())
    }

    @Test
    fun `B-PROTO-179 compaction started, ended and failed each make the chat re-read and a delta does not`() {
        val stale = listOf(Oc2Adapted.TranscriptStale("ses_x"))
        assertEquals(stale, adapter().v2("session.compaction.started", """{"reason":"manual","recent":[]}"""))
        val ended = """{"reason":"manual","text":"Summary of the work","recent":[]}"""
        assertEquals(stale, adapter().v2("session.compaction.ended", ended))
        val failed = """{"reason":"manual","error":{"type":"api","message":"Overloaded"}}"""
        assertEquals(stale, adapter().v2("session.compaction.failed", failed))
        assertTrue(adapter().v2("session.compaction.delta", """{"text":"Summ"}""").isEmpty())
    }

    @Test
    fun `MEM-01-002 a read tool's output is its one text item, and several text items still join in order`() {
        val one = """{"type":"text","text":"line 1\nline 2"}"""
        val several =
            """{"type":"text","text":"head"},{"type":"file","uri":"file:///a.png"},{"type":"text","text":"tail"}"""
        fun tool(id: String, items: String) =
            """{"type":"tool","id":"$id","name":"read","state":{"status":"completed","input":{},"content":[$items]}}"""
        val out = adapter().v2(
            "session.message.content.updated",
            """{"messageID":"msg_a1","content":[${tool("call_1", one)},${tool("call_2", several)}]}""",
        )
        val tools = out.filterIsInstance<Oc2Adapted.PartUpserted>().map { it.part.tool!! }
        assertEquals(listOf("call_1", "call_2"), tools.map { it.callId })
        assertEquals(listOf("line 1\nline 2", "head\ntail"), tools.map { it.output })
        assertEquals(listOf(1, 3), tools.map { it.content.size })
        assertEquals(listOf("file:///a.png"), tools[1].attachments.map { it.url })
    }
}
