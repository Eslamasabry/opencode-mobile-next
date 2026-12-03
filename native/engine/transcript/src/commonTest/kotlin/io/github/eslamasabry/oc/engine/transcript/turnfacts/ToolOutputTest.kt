package io.github.eslamasabry.oc.engine.transcript.turnfacts

import io.github.eslamasabry.oc.core.model.transcript.ToolOutputFile
import io.github.eslamasabry.oc.core.model.transcript.ToolState
import io.github.eslamasabry.oc.core.model.transcript.ToolStatus
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun obj(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

// Flutter test/tool_state_test.dart, one test per Flutter case.
class ToolOutputTest {
    @Test
    fun `B-CHAT-112 completed string output preserves leading and trailing whitespace`() {
        val output = "  first line\nsecond line  \n"
        val view = toolOutputView(ToolState(ToolStatus.Completed, output = output), null)
        assertEquals(output, view.text)
        assertNull(view.errorText)
    }

    @Test
    fun `B-CHAT-112 completed JSON object output remains pretty printed`() {
        val value = obj("""{"message":"ok","details":{"count":2}}""")
        val view = toolOutputView(ToolState(ToolStatus.Completed, outputValue = value), null)
        assertEquals("{\n  \"message\": \"ok\",\n  \"details\": {\n    \"count\": 2\n  }\n}", view.text)
    }

    @Test
    fun `B-CHAT-112 pending state exposes raw input unchanged`() {
        val raw = " {\"command\":\"git status\""
        val view =
            toolOutputView(ToolState(ToolStatus.Pending, input = obj("""{"command":"ignored"}"""), inputRaw = raw), null)
        assertEquals(raw, view.rawInput)
        assertTrue(view.text.isEmpty())
    }

    @Test
    fun `B-CHAT-112 error text preserves leading and trailing whitespace`() {
        val error = "\n  permission denied  \n"
        val view = toolOutputView(ToolState(ToolStatus.Error, output = error), null)
        assertEquals(error, view.text)
        assertEquals(error, view.errorText)
    }

    @Test
    fun `B-253 a call the agent formed wrongly is a malformed call, not a plain failure`() {
        val refused =
            "Invalid arguments for tool \"question\": questions[1].question: Missing key\n" +
                "  at [\"questions\"][1][\"question\"]\nUpdate the arguments and call the tool again."
        val view = toolOutputView(ToolState(ToolStatus.Error, output = refused), "question")
        assertEquals(ToolFailure.MalformedCall, view.failure)
        assertEquals(refused, view.errorText) // the server's text stays for Details
        assertEquals(
            ToolFailure.MalformedCall,
            toolFailureOf("Error: The arguments provided to the tool are invalid: expected string"),
        )
        assertEquals(ToolFailure.MalformedCall, toolFailureOf("Invalid input for tool bash: Type validation failed"))
    }

    @Test
    fun `B-253 other failures stay failures, a refusal stays declined, a finished call has none`() {
        assertEquals(ToolFailure.Failed, toolFailureOf("ENOENT: no such file"))
        assertEquals(ToolFailure.Failed, toolFailureOf("grep found: Invalid arguments for tool in log.txt"))
        assertEquals(ToolFailure.Declined, toolFailureOf("The user declined this tool call"))
        assertNull(toolFailureOf(null))
        assertNull(toolOutputView(ToolState(ToolStatus.Completed, output = "ok"), null).failure)
    }

    @Test
    fun `B-CHAT-112 a finished call shows its input pretty printed and a string value as it is`() {
        val view =
            toolOutputView(
                ToolState(ToolStatus.Completed, input = obj("""{"a":[1,"x"],"b":{}}"""), outputValue = JsonPrimitive(" ok ")),
                null,
            )
        assertEquals("{\n  \"a\": [\n    1,\n    \"x\"\n  ],\n  \"b\": {}\n}", view.rawInput)
        assertEquals(" ok ", view.text)
        assertEquals("{}", toolOutputView(ToolState(ToolStatus.Completed), null).rawInput)
    }

    @Test
    fun `B-CHAT-113 structured OpenCode input and metadata remain available to renderers`() {
        val view =
            toolOutputView(
                ToolState(
                    ToolStatus.Completed,
                    input = obj("""{"filePath":"/workspace/lib/main.dart","offset":12,"limit":30}"""),
                    output = "done",
                    metadata = obj("""{"display":{"type":"file","lineStart":12,"lineEnd":41}}"""),
                ),
                "read",
            )
        assertEquals("/workspace/lib/main.dart", (view.input["filePath"] as JsonPrimitive).content)
        assertEquals("12", (view.input["offset"] as JsonPrimitive).content)
        assertIs<JsonObject>(view.metadata?.get("display"))
    }

    @Test
    fun `B-CHAT-114 ordinary URLs and path-like prose are not invented as files`() {
        val view =
            toolOutputView(
                ToolState(
                    ToolStatus.Completed,
                    outputValue =
                        obj(
                            """{"url":"https://opencode.ai/docs/tools",""" +
                                """"message":"See /tmp/opencode/not-an-artifact.png for background."}"""
                        ),
                ),
                "websearch",
            )
        assertTrue(view.artifacts.isEmpty())
    }

    @Test
    fun `B-CHAT-114 explicit filePath output remains a downloadable artifact`() {
        val view =
            toolOutputView(
                ToolState(ToolStatus.Completed, outputValue = obj("""{"filePath":"/tmp/opencode/shots/captcha-r1.png"}""")),
                "browser screenshot",
            )
        assertEquals(1, view.artifacts.size)
        assertEquals("/tmp/opencode/shots/captcha-r1.png", view.artifacts.single().path)
        // The same output as JSON text is decoded and read the same way.
        val fromText =
            toolOutputView(ToolState(ToolStatus.Completed, output = """ {"filePath":"/tmp/a.png"} """), "browser screenshot")
        assertEquals("a.png", fromText.artifacts.single().displayName)
    }

    @Test
    fun `B-CHAT-114 read attachments inherit the requested file name`() {
        val view =
            toolOutputView(
                ToolState(
                    ToolStatus.Completed,
                    input = obj("""{"filePath":"/workspace/assets/diagram.png"}"""),
                    output = "Image read successfully",
                    outputFiles =
                        persistentListOf(
                            ToolOutputFile(path = null, filename = null, mime = "image/png", url = "data:image/png;base64,aGVsbG8=")
                        ),
                ),
                "read",
            )
        assertEquals(1, view.artifacts.size)
        assertEquals("diagram.png", view.artifacts.single().displayName)
    }

    @Test
    fun `B-CHAT-114 a shell output path is an artifact`() {
        val view =
            toolOutputView(
                ToolState(ToolStatus.Completed, output = "done", metadata = obj("""{"outputPath":"/tmp/out/log.txt"}""")),
                "bash",
            )
        assertEquals(listOf(ToolArtifact("/tmp/out/log.txt", null, null, "log.txt")), view.artifacts)
    }

    @Test
    fun `B-CHAT-114 oversized JSON string skips artifact decoding while keeping text and explicit files`() {
        val padding = "a".repeat(64 * 1024)
        val oversized = """  {"filePath":"shots/huge.png","padding":"$padding"}  """
        val attached =
            ToolOutputFile(
                path = "attachments/kept.png",
                filename = "kept.png",
                mime = "image/png",
                url = null,
            )
        val view =
            toolOutputView(
                ToolState(
                    ToolStatus.Completed,
                    output = oversized,
                    outputFiles = persistentListOf(attached),
                ),
                "browser screenshot",
            )
        assertEquals(oversized, view.text)
        assertEquals(
            listOf(ToolArtifact("attachments/kept.png", null, "image/png", "kept.png")),
            view.artifacts,
        )
    }

    @Test
    fun `B-CHAT-114 JSON string at the decode cap still yields artifacts while one char over skips`() {
        val prefix = "{\"filePath\":\"shots/edge.png\",\"padding\":\""
        val suffix = "\"}"
        val exactPadding = "a".repeat(MAX_DECODED_OUTPUT_CHARS - prefix.length - suffix.length)
        val atCap = "  $prefix$exactPadding$suffix  "
        val atCapView = toolOutputView(ToolState(ToolStatus.Completed, output = atCap), "browser screenshot")
        assertEquals(listOf(ToolArtifact("shots/edge.png", null, null, null)), atCapView.artifacts)
        assertEquals(atCap, atCapView.text)

        val overCap = "  $prefix${exactPadding}a$suffix  "
        val overCapView =
            toolOutputView(ToolState(ToolStatus.Completed, outputValue = JsonPrimitive(overCap)), "browser screenshot")
        assertTrue(overCapView.artifacts.isEmpty())
        assertEquals(overCap, overCapView.text)
    }

    @Test
    fun `B-CHAT-115 a running command's output so far is kept as a bounded live tail`() {
        val metadata = obj("""{"output":"a\nb\nc\n"}""")
        val view = toolOutputView(ToolState(ToolStatus.Running, metadata = metadata), "bash")
        assertEquals("a\nb\nc", view.liveTail)
        assertTrue(view.text.isEmpty())
        val fromText = toolOutputView(ToolState(ToolStatus.Running, output = "x\ny"), "bash")
        assertEquals("x\ny", fromText.liveTail)
        // A finished call has its whole answer in text and no live tail.
        assertEquals("", toolOutputView(ToolState(ToolStatus.Completed, output = "x\ny"), "bash").liveTail)
    }

    @Test
    fun `B-CHAT-115 the live tail is the last 40 lines and at most 4 KB`() {
        val many = (1..500).joinToString("\n") { "row $it" }
        val tail = boundedTail(many)
        assertEquals(40, tail.lines().size)
        assertEquals("row 500", tail.lines().last())
        assertEquals("row 461", tail.lines().first())
        val wide = (1..10).joinToString("\n") { "x".repeat(1_000) }
        assertTrue(boundedTail(wide).length <= LIVE_TAIL_CHARS)
        assertEquals("", boundedTail(""))
        assertEquals("only", boundedTail("only\n"))
    }
}
