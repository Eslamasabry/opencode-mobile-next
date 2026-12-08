package io.github.eslamasabry.oc.protocol.codex.gateway

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.protocol.codex.FakeAppServer
import io.github.eslamasabry.oc.protocol.codex.FakeSockets
import io.github.eslamasabry.oc.protocol.codex.gateway
import io.github.eslamasabry.oc.protocol.codex.jsonOf
import io.github.eslamasabry.oc.protocol.codex.serveThread
import io.github.eslamasabry.oc.protocol.codex.thread
import io.github.eslamasabry.oc.protocol.codex.turn
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A Codex file change that moves a file names both places in its approval, so the folder limit sees both. */
class CodexMovePathTest {
    private val sid = SessionId("thread-1")

    private fun change(path: String, movePath: String?) =
        mapOf(
            "path" to path,
            "kind" to mapOf("type" to "update", "move_path" to movePath),
            "diff" to "@@ -1 +1 @@\n-a\n+b",
        )

    private suspend fun TestScope.approvalOf(vararg changes: Map<String, Any?>): PermissionRequest {
        val server = FakeAppServer().serveThread({ thread(turns = listOf(turn())) })
        val g = gateway(FakeSockets(server))
        assertIs<Outcome.Ok<*>>(g.messages(sid))
        server.event("turn/started", jsonOf("threadId" to "thread-1", "turn" to turn(status = "inProgress")))
        val item =
            mapOf("id" to "change-1", "type" to "fileChange", "status" to "inProgress", "changes" to changes.toList())
        server.event("item/started", jsonOf("threadId" to "thread-1", "turnId" to "turn-1", "item" to item))
        server.event(
            "item/fileChange/requestApproval",
            jsonOf("threadId" to "thread-1", "turnId" to "turn-1", "itemId" to "change-1"),
            id = 5,
        )
        runCurrent()
        val request = assertIs<Outcome.Ok<List<PermissionRequest>>>(g.pendingPermissions()).value.single()
        g.close()
        return request
    }

    @Test
    fun `B-AGENT-329 a file change that moves a file carries the old and the new path in its patterns`() = runTest {
        val request = approvalOf(change("src/old.kt", "/elsewhere/new.kt"))
        assertEquals("patch", request.permission)
        assertEquals(listOf("src/old.kt", "/elsewhere/new.kt"), request.patterns)
    }

    @Test
    fun `B-AGENT-329 a change with no move or a blank move keeps its one path`() = runTest {
        assertEquals(listOf("src/a.kt"), approvalOf(change("src/a.kt", null)).patterns)
        assertEquals(listOf("src/b.kt"), approvalOf(change("src/b.kt", " ")).patterns)
    }
}
