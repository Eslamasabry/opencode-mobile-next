package io.github.eslamasabry.oc.protocol.oc2.live

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.ConnectionCredentials
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.model.ServerPage
import io.github.eslamasabry.oc.core.model.transcript.MessageWithParts
import io.github.eslamasabry.oc.core.model.transcript.Part
import io.github.eslamasabry.oc.core.model.transcript.PartType
import io.github.eslamasabry.oc.core.model.transcript.Role
import io.github.eslamasabry.oc.core.model.transcript.ToolSegment
import io.github.eslamasabry.oc.core.model.transcript.ToolStatus
import io.github.eslamasabry.oc.core.net.NetClient
import io.github.eslamasabry.oc.core.net.TransportError
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.protocol.oc2.wire.Oc2Wire
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import java.io.File
import java.lang.management.ManagementFactory
import java.lang.reflect.Modifier
import java.security.MessageDigest
import java.util.IdentityHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * MEM-01: one large conversation page (100 messages, about 16 MiB of JSON, mostly tool output) read through
 * [Oc2Gateway.messagePage]. 3.0.8 phones ran out of Java heap inside this decode; the budgets below keep the bytes
 * one decode allocates and the bytes its models keep near one copy of the page each.
 */
class Oc2PageMemoryTest {
    private val clock =
        object : Clock {
            override fun now(): Instant = Instant.fromEpochMilliseconds(1_000)
        }

    @Test
    fun `MEM-01-001 one large page decode stays inside its allocation and retained budgets`() =
        runTest(timeout = 3.minutes) {
            val page = GeneratedPage.build()
            val server = PageServer(page.json)
            val gateway = gateway(server.engine)
            try {
                decode(gateway, server)
                server.arm()
                val (decoded, allocated) = allocatedBy { decode(gateway, server) }
                val retained = retainedBytes(decoded.items)
                val parts = pieces(page.json)
                val numbers =
                    "page ${page.json.size} B, one decode allocated $allocated B, its models retain $retained B " +
                        "(of the decode: text ${parts.text} B, tree ${parts.tree} B, history ${parts.history} B)"
                File("build/renders").mkdirs()
                File("build/renders/mem-01-page-decode.txt").writeText(numbers + "\n")
                assertAllocationBudget(allocated, page.json.size, numbers)
                assertRetainedBudget(retained, page.json.size, numbers)
            } finally {
                gateway.close()
            }
        }

    /** The budgets are not vacuous: a second copy of the page or of every tool output breaks them. */
    @Test
    fun `MEM-01-001 the budgets fail a decode that keeps a second page copy or a second tool output`() =
        runTest(timeout = 3.minutes) {
            val page = GeneratedPage.build()
            val server = PageServer(page.json)
            val gateway = gateway(server.engine)
            try {
                decode(gateway, server)
                server.arm()
                val (pair, allocated) = allocatedBy { decode(gateway, server) to page.json.copyOf() }
                val decoded = pair.first
                val outputs = decoded.items.flatMap { m -> m.parts.mapNotNull { it.tool?.output } }
                val twice = listOf(decoded.items, outputs.map { String(it.toCharArray()) })
                val retained = retainedBytes(twice)
                assertFailsWith<AssertionError> {
                    assertAllocationBudget(allocated, page.json.size, "extra page copy")
                }
                assertFailsWith<AssertionError> {
                    assertRetainedBudget(retained, page.json.size, "second tool output")
                }
            } finally {
                gateway.close()
            }
        }

    @Test
    fun `MEM-01-002 a large page decodes to the same messages, parts, tool states and output, in order`() =
        runTest(timeout = 3.minutes) {
            val page = GeneratedPage.build()
            val server = PageServer(page.json)
            val gateway = gateway(server.engine)
            try {
                val decoded = decode(gateway, server)
                assertEquals("older", decoded.nextCursor)
                assertEquals(page.expected, decoded.items.map(::row))
            } finally {
                gateway.close()
            }
        }

    private fun gateway(engine: MockEngine): Oc2Gateway =
        Oc2Gateway(
            NetClient(
                HttpClient(engine) {
                    expectSuccess = false
                    followRedirects = false
                },
                { TransportError.Other },
            ),
            ServerOrigin("https", "example.test", 443),
            ConnectionCredentials("opencode", "test-secret"),
            clock,
            Redactor(),
            initialDialect = Oc2Dialect.Stable,
        )

    private suspend fun decode(gateway: Oc2Gateway, server: PageServer): ServerPage<MessageWithParts> {
        server.armIfIdle()
        return assertIs<Outcome.Ok<ServerPage<MessageWithParts>>>(
            gateway.messagePage(SessionId(SESSION), null, GeneratedPage.MESSAGES)
        ).value
    }

    /** Serves the page with its length, as the server does; the body is made before a measured read starts. */
    private class PageServer(private val json: ByteArray) {
        private var body: ByteReadChannel? = null

        /** Makes the next body now, so a measured read does not count the test's own copy of the page. */
        fun arm() {
            body = ByteReadChannel(json)
        }

        fun armIfIdle() {
            if (body == null) arm()
        }

        val engine: MockEngine = MockEngine {
            val next = body ?: error("the page body was not armed")
            body = null
            respond(
                next,
                HttpStatusCode.OK,
                headersOf(
                    HttpHeaders.ContentLength to listOf(json.size.toString()),
                    HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                ),
            )
        }
    }

    // ------------------------------------------------------------------------------------------------ measuring

    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    /** Bytes [block] allocates on this thread; it must end on the thread it started on, or the count is wrong. */
    private suspend fun <T> allocatedBy(block: suspend () -> T): Pair<T, Long> {
        assertTrue(threads.isThreadAllocatedMemorySupported && threads.isThreadAllocatedMemoryEnabled, "no counter")
        val thread = Thread.currentThread()
        val before = threads.currentThreadAllocatedBytes
        val value = block()
        val after = threads.currentThreadAllocatedBytes
        assertSame(thread, Thread.currentThread(), "the decode moved threads; its allocations were not all counted")
        return value to after - before
    }

    private class Pieces(val text: Long, val tree: Long, val history: Long)

    /** What the string, the JSON tree and the history mapping allocate on their own, for the report. */
    private suspend fun pieces(json: ByteArray): Pieces {
        val (text, textBytes) = allocatedBy { json.decodeToString() }
        val (root, treeBytes) = allocatedBy { Oc2Wire.parse(text) }
        val rows = ((root as JsonObject)["data"] as JsonArray).reversed()
        val (_, historyBytes) = allocatedBy { Oc2History(Redactor()).let { h -> rows.map { h.message(SESSION, it) } } }
        return Pieces(textBytes, treeBytes, historyBytes)
    }

    private fun assertAllocationBudget(allocated: Long, pageBytes: Int, numbers: String) {
        val budget = (pageBytes * ALLOCATED_PER_PAGE_BYTE).toLong()
        assertTrue(allocated <= budget, "one decode allocated $allocated B, over its budget of $budget B: $numbers")
    }

    private fun assertRetainedBudget(retained: Long, pageBytes: Int, numbers: String) {
        val budget = (pageBytes * RETAINED_PER_PAGE_BYTE).toLong()
        assertTrue(retained <= budget, "the decoded page retains $retained B, over its budget of $budget B: $numbers")
    }

    /**
     * Bytes the object graph under [root] holds, each object counted once (a shared string once): a 64-bit layout
     * with compressed references and compact strings. JDK classes other than strings, arrays, maps and collections
     * count their header only.
     */
    private fun retainedBytes(root: Any): Long {
        val seen = IdentityHashMap<Any, Unit>()
        val stack = ArrayDeque<Any>().apply { add(root) }
        var total = 0L
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (seen.put(node, Unit) == null) total += shallow(node, stack::add)
        }
        return total
    }

    private fun shallow(node: Any, push: (Any) -> Unit): Long =
        when (node) {
            is String -> HEADER + ARRAY_HEADER + node.length.toLong() * if (node.all { it.code < 256 }) 1 else 2
            is Map<*, *> -> {
                node.forEach { (key, value) -> key?.let(push); value?.let(push) }
                HEADER + ARRAY_HEADER + ENTRY * node.size
            }
            is Collection<*> -> {
                node.forEach { it?.let(push) }
                HEADER + ARRAY_HEADER + REF * node.size
            }
            is Array<*> -> {
                node.forEach { it?.let(push) }
                ARRAY_HEADER + REF * node.size
            }
            else -> fields(node, push)
        }

    private fun fields(node: Any, push: (Any) -> Unit): Long {
        val type = node.javaClass
        if (node is Enum<*> || JDK.any { type.name.startsWith(it) }) return HEADER
        var size = HEADER
        var at: Class<*>? = type
        while (at != null && at != Any::class.java) {
            for (field in at.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) continue
                size += REF
                if (!field.type.isPrimitive && field.trySetAccessible()) field.get(node)?.let(push)
            }
            at = at.superclass
        }
        return size
    }

    // ------------------------------------------------------------------------------------------------ the page

    /** The transcript as a person reads it: ids, kinds, words and each tool's state, output and segments. */
    private data class Row(val id: String, val role: Role, val parts: List<PartRow>)

    private data class PartRow(
        val id: String,
        val type: PartType,
        val text: String,
        val ended: Boolean,
        val status: ToolStatus? = null,
        val toolName: String? = null,
        val output: String? = null,
        val segments: List<String> = emptyList(),
    )

    private fun row(message: MessageWithParts): Row =
        Row(message.info.id, message.info.role, message.parts.map(::partRow))

    private fun partRow(part: Part): PartRow =
        PartRow(
            part.id,
            part.type,
            part.text,
            part.ended,
            part.tool?.status,
            part.toolName,
            part.tool?.output?.let(::digest),
            part.tool?.segments.orEmpty().map {
                when (it) {
                    is ToolSegment.Text -> "text:" + digest(it.text)
                    is ToolSegment.File -> "file:" + it.file.url
                }
            },
        )

    private class GeneratedPage(val json: ByteArray, val expected: List<Row>) {
        companion object {
            const val MESSAGES = 100
            private const val BIG_TOOLS = 3
            private const val LINES = 1350
            private const val LINE = 80
            private const val T0 = 1_700_000_000_000L

            /** 50 questions, each answered with words, a thought, three large reads, a mixed result and a failure. */
            fun build(): GeneratedPage {
                val rows = ArrayList<JsonObject>()
                val expected = ArrayList<Row>()
                for (turn in 0 until MESSAGES / 2) {
                    rows += user(turn, expected)
                    rows += assistant(turn, expected)
                }
                val root = buildJsonObject {
                    put("data", JsonArray(rows.reversed()))
                    putJsonObject("cursor") { put("next", "older") }
                }
                return GeneratedPage(root.toString().encodeToByteArray(), expected)
            }

            private fun user(turn: Int, expected: MutableList<Row>): JsonObject {
                val id = "msg_u%03d".format(turn)
                val text = "Question $turn: read the module files"
                expected += Row(id, Role.User, listOf(PartRow("text-0", PartType.Text, text, ended = true)))
                return buildJsonObject {
                    put("id", id)
                    put("type", "user")
                    put("sessionID", SESSION)
                    putJsonObject("time") { put("created", T0 + turn * 10) }
                    put("text", text)
                }
            }

            private fun assistant(turn: Int, expected: MutableList<Row>): JsonObject {
                val id = "msg_a%03d".format(turn)
                val created = T0 + turn * 10 + 1
                val parts = ArrayList<PartRow>()
                val content = buildJsonArray {
                    addJsonObject { put("type", "text"); put("text", "Answer $turn") }
                    parts += PartRow("text-0", PartType.Text, "Answer $turn", ended = true)
                    addJsonObject { put("type", "reasoning"); put("text", "Thinking $turn") }
                    parts += PartRow("reasoning-0", PartType.Reasoning, "Thinking $turn", ended = true)
                    for (tool in 0 until BIG_TOOLS) add(bigRead(turn, tool, created, parts))
                    add(mixed(turn, created, parts))
                    add(failed(turn, created, parts))
                }
                expected += Row(id, Role.Assistant, parts)
                return buildJsonObject {
                    put("id", id)
                    put("type", "assistant")
                    put("sessionID", SESSION)
                    putJsonObject("time") { put("created", created); put("completed", created + 5) }
                    put("agent", "build")
                    put("finish", "tool-calls")
                    put("content", content)
                }
            }

            private fun bigRead(turn: Int, tool: Int, created: Long, parts: MutableList<PartRow>): JsonObject {
                val call = "call_${turn}_$tool"
                val output = output(turn, tool)
                parts += toolRow(call, "read", ToolStatus.Completed, output, listOf("text:" + digest(output)))
                return toolItem(call, "read", created) {
                    put("status", "completed")
                    putJsonObject("input") { put("filePath", "src/m$turn/F$tool.kt") }
                    putJsonArray("content") { addJsonObject { put("type", "text"); put("text", output) } }
                }
            }

            private fun mixed(turn: Int, created: Long, parts: MutableList<PartRow>): JsonObject {
                val call = "call_${turn}_shot"
                val url = "file:///work/shot$turn.png"
                val segments = listOf("text:" + digest("head $turn"), "file:$url", "text:" + digest("tail $turn"))
                parts += toolRow(call, "screenshot", ToolStatus.Completed, "head $turn\ntail $turn", segments)
                return toolItem(call, "screenshot", created) {
                    put("status", "completed")
                    putJsonObject("input") { put("page", turn) }
                    putJsonArray("content") {
                        addJsonObject { put("type", "text"); put("text", "head $turn") }
                        addJsonObject { put("type", "file"); put("uri", url); put("mime", "image/png") }
                        addJsonObject { put("type", "text"); put("text", "tail $turn") }
                    }
                }
            }

            private fun failed(turn: Int, created: Long, parts: MutableList<PartRow>): JsonObject {
                val call = "call_${turn}_bash"
                parts += toolRow(call, "bash", ToolStatus.Error, "exit $turn", emptyList())
                return toolItem(call, "bash", created) {
                    put("status", "error")
                    putJsonObject("input") { put("command", "make $turn") }
                    putJsonObject("error") { put("type", "tool.failed"); put("message", "exit $turn") }
                }
            }

            private fun toolRow(
                call: String,
                name: String,
                status: ToolStatus,
                output: String,
                segments: List<String>,
            ): PartRow = PartRow(call, PartType.Tool, "", true, status, name, digest(output), segments)

            private fun toolItem(
                call: String,
                name: String,
                created: Long,
                state: JsonObjectBuilder.() -> Unit,
            ): JsonObject =
                buildJsonObject {
                    put("type", "tool")
                    put("id", call)
                    put("name", name)
                    put("executed", true)
                    putJsonObject("state", state)
                    putJsonObject("time") {
                        put("created", created)
                        put("ran", created)
                        put("completed", created + 1)
                    }
                }

            /** A read's output: [LINES] source-like lines with quotes, about 110 KiB of JSON. */
            private fun output(turn: Int, tool: Int): String =
                buildString {
                    repeat(LINES) { line ->
                        append("src/m$turn/F$tool.kt:$line: val v = read(\"key-$line\") // ".padEnd(LINE - 1, 'x'))
                        append('\n')
                    }
                }
        }
    }

    private companion object {
        const val SESSION = "ses_mem"

        /**
         * Allocation budget per byte of page JSON for one decode. Measured at 54d5e2ba57 (before MEM-01): 6.97 per
         * byte, of which the string is 1.0, the tree 1.04 and the history 2.16 (1.9 of it the joined tool outputs);
         * the rest is the body read as pieces and then joined. One copy each of body, string and tree, plus the
         * history's own objects, is about 3.3; a second page copy adds 1.0, so the budget sits between.
         */
        const val ALLOCATED_PER_PAGE_BYTE = 3.75

        /**
         * Retained budget per byte of page JSON for the decoded models. Measured at 54d5e2ba57: 1.93 per byte (each
         * tool output kept twice); one copy of the outputs is about 0.97, a second adds about 0.96.
         */
        const val RETAINED_PER_PAGE_BYTE = 1.45

        const val HEADER = 16L
        const val ARRAY_HEADER = 16L
        const val REF = 4L
        const val ENTRY = 32L
        val JDK = listOf("java.", "javax.", "jdk.", "sun.", "com.sun.")

        fun digest(text: String): String {
            val hash = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray())
            return "${text.length}:" + hash.joinToString("") { "%02x".format(it) }
        }
    }
}
