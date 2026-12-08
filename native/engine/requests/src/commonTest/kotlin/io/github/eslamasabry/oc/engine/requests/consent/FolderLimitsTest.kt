package io.github.eslamasabry.oc.engine.requests.consent

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.RequestId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.model.PermissionRequest
import io.github.eslamasabry.oc.core.testing.TestClock
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Auto-approve stays inside the chat's folder: what may be answered by itself and what asks the person. */
class FolderLimitsTest {
    private val folder = "/work/app"
    private val askMe = FolderLimits()
    private val approveToo = FolderLimits(approveOutside = true)

    private fun request(
        permission: String,
        vararg patterns: String,
        metadata: Map<String, JsonElement> = emptyMap(),
    ) = PermissionRequest(
        id = RequestId("r-$permission-${patterns.joinToString()}"),
        sessionId = SessionId("s1"),
        permission = permission,
        patterns = patterns.toList().toImmutableList(),
        metadata = JsonObject(metadata),
        always = persistentListOf(),
        tool = null,
        canAlwaysAllow = true,
        message = null,
    )

    private fun edit(vararg paths: String) = request("edit", *paths)

    private fun shell(command: String) =
        request("bash", command, metadata = mapOf("command" to JsonPrimitive(command)))

    private fun judge(request: PermissionRequest, limits: FolderLimits = askMe, where: String? = folder) =
        FolderLimits.judge(request, where, limits)

    /** Every request this order names that leaves the folder or cannot be read. */
    private val outsideOrUnreadable =
        listOf(
            edit("/etc/passwd"),
            edit("/work/app2/main.kt"),
            edit("/work"),
            edit("src/../../secret.txt"),
            edit(),
            edit("*"),
            shell("ls -la"),
        )

    @Test
    fun `B-AGENT-326 with Ask me an edit inside the chat's folder may be answered, by relative or absolute path`() {
        assertNull(judge(edit("src/main.kt")))
        assertNull(judge(edit("/work/app/src/main.kt")))
        assertNull(judge(edit("./src/../README.md")))
        assertNull(judge(request("read", metadata = mapOf("filePath" to JsonPrimitive("/work/app/notes.txt")))))
        assertNull(judge(request("external_directory", "/work/app/build/*")), "a trailing * is judged by its folder")
    }

    @Test
    fun `B-AGENT-326 with Ask me a path elsewhere, a same-prefix sibling, the parent or a dot-dot escape asks`() {
        assertEquals(HoldReason.Outside("/etc/passwd"), judge(edit("/etc/passwd")))
        val sibling = "/work/app2/main.kt"
        assertEquals(HoldReason.Outside(sibling), judge(edit(sibling)), "app does not contain app2")
        assertEquals(HoldReason.Outside("/work"), judge(edit("/work")))
        assertEquals(HoldReason.Outside("src/../../secret.txt"), judge(edit("src/../../secret.txt")))
        assertEquals(HoldReason.Outside("~/.ssh/config"), judge(edit("~/.ssh/config")), "a leading tilde is outside")
        assertEquals(HoldReason.Outside("/other/*"), judge(request("external_directory", "/other/*")))
    }

    @Test
    fun `B-AGENT-326 with Ask me one outside path among inside ones asks, from patterns or metadata`() {
        assertEquals(HoldReason.Outside("/tmp/x"), judge(edit("src/a.kt", "/tmp/x")))
        val metadataOut = request("edit", "src/a.kt", metadata = mapOf("filePath" to JsonPrimitive("/srv/a.kt")))
        assertEquals(HoldReason.Outside("/srv/a.kt"), judge(metadataOut))
        val file = JsonObject(mapOf("movePath" to JsonPrimitive("/srv/b.kt")))
        val moved = request("patch", "src/a.kt", metadata = mapOf("files" to JsonArray(listOf(file))))
        assertEquals(HoldReason.Outside("/srv/b.kt"), judge(moved))
        assertEquals(HoldReason.Outside("/etc/hosts"), judge(edit("Update File: /etc/hosts")), "the text after ': '")
    }

    @Test
    fun `B-AGENT-326 with Ask me empty patterns, a lone star, a shell command and a missing folder ask`() {
        assertEquals(HoldReason.Unreadable, judge(edit()))
        assertEquals(HoldReason.Unreadable, judge(edit("*")))
        assertEquals(HoldReason.Unreadable, judge(shell("ls -la")))
        assertEquals(HoldReason.Unreadable, judge(request("webfetch", "https://example.org")))
        assertEquals(HoldReason.Unreadable, judge(edit("src/main.kt"), where = null))
        assertEquals(HoldReason.Unreadable, judge(edit("src/main.kt"), where = ""))
        assertEquals(HoldReason.Unreadable, judge(request("grep", "TODO")), "a search word is not a path")
        assertNull(judge(request("grep", "TODO", metadata = mapOf("path" to JsonPrimitive("src")))))
    }

    @Test
    fun `B-AGENT-326 backslashes separate, a drive letter is absolute and segments compare whole`() {
        val windows = "C:\\work\\app"
        assertNull(judge(edit("C:\\work\\app\\src\\a.kt"), where = windows))
        assertNull(judge(edit("src\\a.kt"), where = windows))
        assertEquals(HoldReason.Outside("D:\\data\\a.kt"), judge(edit("D:\\data\\a.kt"), where = windows))
        assertEquals(HoldReason.Outside("C:\\work\\app2"), judge(edit("C:\\work\\app2"), where = windows))
    }

    @Test
    fun `B-AGENT-326 a URI is not a path and asks, while a one-letter drive is still judged as a path`() {
        assertEquals(HoldReason.Unreadable, judge(edit("file:///etc/passwd")))
        assertEquals(HoldReason.Unreadable, judge(edit("file://host/x")))
        assertEquals(HoldReason.Unreadable, judge(edit("content://x")))
        assertEquals(HoldReason.Unreadable, judge(edit("mailto:someone")))
        assertEquals(HoldReason.Unreadable, judge(edit("src/http://x")), "'://' anywhere")
        val uriInMetadata = mapOf("filePath" to JsonPrimitive("file:///work/app/a.kt"))
        assertEquals(HoldReason.Unreadable, judge(request("read", metadata = uriInMetadata)))
        assertNull(judge(edit("C:\\work\\a.kt"), where = "C:\\work"))
        assertEquals(HoldReason.Outside("D:\\a.kt"), judge(edit("D:\\a.kt"), where = "C:\\work"))
        assertNull(judge(edit("Update File: src/a.kt")), "a label before ': ' is not a scheme")
        assertNull(judge(edit("file:///etc/passwd"), approveToo), "Approve too still approves")
    }

    @Test
    fun `B-AGENT-326 Approve too approves every outside or unreadable request`() {
        for (r in outsideOrUnreadable) assertNull(judge(r, approveToo), r.patterns.toString())
        assertNull(judge(edit("src/main.kt"), approveToo, where = null))
    }

    @Test
    fun `B-AGENT-326 a listed tool asks even with Approve too, as a whole word of the command`() {
        val gh = FolderLimits(approveOutside = true, tools = listOf("gh"))
        assertEquals(HoldReason.ListedTool("gh"), judge(shell("git push && gh pr create"), gh))
        assertEquals(HoldReason.ListedTool("gh"), judge(shell("/usr/local/bin/gh pr list"), gh))
        assertNull(judge(shell("ghost run"), gh), "ghost is not gh")
        val webfetch = FolderLimits(approveOutside = true, tools = listOf("WebFetch"))
        assertEquals(HoldReason.ListedTool("WebFetch"), judge(request("webfetch", "https://example.org"), webfetch))
        assertTrue(judge(request("bash"), gh) != null, "a shell ask with no command text is held")
    }

    @Test
    fun `B-AGENT-326 tool names are trimmed, single words, at most 64 characters and at most 20`() {
        assertEquals(listOf("gh"), FolderLimits().withTool("  gh ")?.tools)
        assertNull(FolderLimits().withTool("git push"))
        assertNull(FolderLimits().withTool(""))
        assertNull(FolderLimits().withTool("x".repeat(65)))
        var full = FolderLimits()
        repeat(20) { full = full.withTool("tool$it") ?: full }
        assertEquals(20, full.tools.size)
        assertNull(full.withTool("one-more"))
        assertEquals(listOf("tool1"), FolderLimits(tools = listOf("tool0", "tool1")).withoutTool("TOOL0").tools)
    }

    @Test
    fun `B-AGENT-326 a held ask is neither answered nor failed, and a later sweep with the hold lifted answers it`() =
        runTest {
            var held = true
            val replies = mutableListOf<String>()
            val sweep =
                AutoApprovalSweep(
                    automatic = { true },
                    reply = { replies += it.id.raw; Outcome.Ok(Unit) },
                    clock = TestClock(),
                    holds = { held },
                )
            val outside = edit("/etc/passwd")
            assertTrue(sweep.sweep(listOf(outside)).isEmpty())
            assertTrue(replies.isEmpty())
            assertTrue(sweep.failures.value.isEmpty())
            assertTrue(sweep.history.value.isEmpty())
            held = false
            assertEquals(listOf(outside.id), sweep.sweep(listOf(outside)))
            assertEquals(listOf(outside.id.raw), replies)
        }
}
