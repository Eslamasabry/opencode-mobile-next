package io.github.eslamasabry.oc.protocol.oc2.live

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.MediaProblem
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.domain.ConnectionCredentials
import io.github.eslamasabry.oc.core.model.ServerLocation
import io.github.eslamasabry.oc.core.model.ServerOrigin
import io.github.eslamasabry.oc.core.net.NetClient
import io.github.eslamasabry.oc.core.net.TransportError
import io.github.eslamasabry.oc.core.security.Redactor
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readByte
import io.ktor.utils.io.writeFully
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.io.Buffer
import kotlinx.io.Source

/** OpenCode 2 file browsing (lib/api2/client.dart fsList/fsReadBytes/fsFind, protocol notes §11). */
class Oc2FilesTest {
    private val requests = mutableListOf<HttpRequestData>()

    /** [dispatcher] null keeps Ktor's own IO threads; a test scheduler's dispatcher puts the body copier on it. */
    private fun engine(
        dispatcher: CoroutineDispatcher?,
        answer: MockRequestHandleScope.() -> HttpResponseData,
    ): MockEngine =
        MockEngine(
            MockEngineConfig().apply {
                this.dispatcher = dispatcher
                addHandler { request ->
                    requests += request
                    answer()
                }
            }
        )

    private fun rawGateway(
        dispatcher: CoroutineDispatcher? = null,
        answer: MockRequestHandleScope.() -> HttpResponseData,
    ): Oc2Gateway =
        Oc2Gateway(
            NetClient(
                HttpClient(engine(dispatcher, answer)) {
                    expectSuccess = false
                    followRedirects = false
                },
                { TransportError.Other },
            ),
            ServerOrigin("https", "example.test", 443),
            ConnectionCredentials.None,
            object : Clock {
                override fun now(): Instant = Instant.fromEpochMilliseconds(1_000)
            },
            Redactor(),
            initialLocation = ServerLocation(directory = "/work/app"),
            initialDialect = Oc2Dialect.Beta,
        )

    private fun gateway(status: HttpStatusCode = HttpStatusCode.OK, body: () -> Any): Oc2Gateway =
        rawGateway {
            when (val b = body()) {
                is ByteArray -> respond(b, status)
                else -> respond(b.toString(), status)
            }
        }

    @Test
    fun `B-NAV-026 a folder lists through fs list with the pinned location, folders keep their kind`() = runTest {
        val g = gateway {
            """{"location":{},"data":[{"path":"lib/api/","type":"directory"},{"path":"lib/main.dart","type":"file"}]}"""
        }
        try {
            val nodes = assertIs<Outcome.Ok<*>>(g.listFiles("lib")).value as List<*>
            assertEquals(2, nodes.size)
            val first = nodes[0] as io.github.eslamasabry.oc.core.model.FileNode
            assertEquals("lib/api", first.path)
            assertEquals("api", first.name)
            assertTrue(first.isDir)
            val url = requests.single().url
            assertEquals("/api/fs/list", url.encodedPath)
            assertEquals("lib", url.parameters["path"])
            assertEquals("/work/app", url.parameters["location[directory]"])
            assertTrue(g.capabilities.value.fileBrowsing)
        } finally {
            g.close()
        }
    }

    @Test
    fun `B-NAV-026 the project root lists as dot`() = runTest {
        val g = gateway { """{"data":[]}""" }
        try {
            g.listFiles("")
            assertEquals(".", requests.single().url.parameters["path"])
        } finally {
            g.close()
        }
    }

    @Test
    fun `B-MEDIA-001 a text file reads as text and every path segment is encoded`() = runTest {
        val g = gateway { "héllo".encodeToByteArray() }
        try {
            val content = assertIs<Outcome.Ok<*>>(g.fileContent("docs/my notes.md")).value
                as io.github.eslamasabry.oc.core.model.FileContent
            assertEquals("héllo", content.content)
            assertEquals("text", content.type)
            assertEquals("/api/fs/read/docs/my%20notes.md", requests.single().url.encodedPath)
        } finally {
            g.close()
        }
    }

    @Test
    fun `B-MEDIA-001 invalid UTF-8 and NUL bytes stay exact as base64`() = runTest {
        val invalid = byteArrayOf(0x68, 0xC3.toByte(), 0x28, 0x00)
        val g = gateway { invalid }
        try {
            val content = assertIs<Outcome.Ok<*>>(g.fileContent("a.bin")).value
                as io.github.eslamasabry.oc.core.model.FileContent
            assertEquals("base64", content.encoding)
            assertContentEquals(invalid, Base64.decode(content.content))
        } finally {
            g.close()
        }
    }

    @Test
    fun `B-NAV-026 a missing file is a failure, never empty text`() = runTest {
        val g = gateway(HttpStatusCode.NotFound) { """{"name":"NotFoundError"}""" }
        try {
            assertIs<Outcome.Failed>(g.fileContent("gone.txt"))
        } finally {
            g.close()
        }
    }

    @Test
    fun `B-NAV-026 name search asks fs find for files`() = runTest {
        val g = gateway { """{"data":[{"path":"lib/main.dart","type":"file"}]}""" }
        try {
            val found = assertIs<Outcome.Ok<*>>(g.findFile("main")).value as List<*>
            assertEquals(listOf("lib/main.dart"), found)
            val url = requests.single().url
            assertEquals("/api/fs/find", url.encodedPath)
            assertEquals("main", url.parameters["query"])
            assertEquals("file", url.parameters["type"])
        } finally {
            g.close()
        }
    }

    /**
     * The old B-MEDIA-045 fixture counted what its writer had put into the channel and took that as what the reader
     * had read. The channel buffers on its own, so one byte read can let the writer run far ahead.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `B-MEDIA-045 a paced writer count is not what the reader took`() = runTest {
        val channel = ByteChannel(autoFlush = true)
        val piece = ByteArray(64 * 1024)
        var written = 0L
        val writer = backgroundScope.launch {
            repeat((BODY_BYTES / piece.size).toInt()) {
                channel.writeFully(piece)
                written += piece.size
                yield()
            }
            channel.flushAndClose()
        }
        runCurrent()
        val filled = written
        assertTrue(filled > 0, "the writer never ran")
        assertEquals(0.toByte(), channel.readByte())
        val taken = 1L
        runCurrent()
        assertTrue(written > filled, "one byte read did not let the writer go on: $filled then $written bytes")
        assertTrue(writer.isActive && written < BODY_BYTES, "the channel no longer holds the writer back: $written")
        assertTrue(
            written - taken > MIB,
            "one byte read should let the writer run over 1 MiB ahead: $written written, $taken read",
        )
    }

    /**
     * Ktor's body copier and the reader run on the test scheduler; the body hands out 8 KiB only when asked, so
     * what it handed out is what the read really pulled, give or take one piece.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `B-MEDIA-045 a 20 MB file without a length header is never read whole`() = runTest {
        val body = DemandBody(BODY_BYTES)
        val g = rawGateway(StandardTestDispatcher(testScheduler)) { respond(body, HttpStatusCode.OK) }
        try {
            val failed = assertIs<Outcome.Failed>(g.fileContent("big.bin"))
            assertEquals(Failure.Media(MediaProblem.FileTooBig), failed.failure)
            runCurrent()
            assertStoppedAtCap(body)
        } finally {
            g.close()
        }
    }

    /** The cap check above is not vacuous: a reader that drains the same body through Ktor fails it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `B-MEDIA-045 the cap check fails a reader that drains the whole body`() = runTest {
        val body = DemandBody(BODY_BYTES)
        val client = HttpClient(engine(StandardTestDispatcher(testScheduler)) { respond(body, HttpStatusCode.OK) })
        try {
            val drained =
                client.prepareGet("https://example.test/api/fs/read/big.bin").execute { reply ->
                    val channel = reply.bodyAsChannel()
                    val buffer = ByteArray(8192)
                    var total = 0L
                    var count = channel.readAvailable(buffer, 0, buffer.size)
                    while (count >= 0) {
                        total += count
                        count = channel.readAvailable(buffer, 0, buffer.size)
                    }
                    total
                }
            runCurrent()
            assertEquals(BODY_BYTES, drained)
            assertEquals(BODY_BYTES, body.produced)
            val refused = assertFailsWith<AssertionError> { assertStoppedAtCap(body) }
            assertTrue(refused.message.orEmpty().contains("handed out"), "refused for: ${refused.message}")
        } finally {
            client.close()
        }
    }

    private fun assertStoppedAtCap(body: DemandBody) {
        val unread = body.largestUnread
        assertTrue(unread in 1L..DemandBody.PIECE.toLong(), "the body held $unread bytes unread, over one piece")
        assertTrue(body.taken > Oc2Gateway.MAX_FILE_BYTES, "the read took ${body.taken} bytes, never past the cap")
        assertTrue(
            body.produced <= Oc2Gateway.MAX_FILE_BYTES + MIB,
            "the body handed out ${body.produced} bytes of ${body.total}, over the cap plus 1 MiB",
        )
        val cancelledAt = assertNotNull(body.cancelledAt, "the body was never cancelled")
        assertTrue(cancelledAt < body.total, "the body was cancelled only at its end, $cancelledAt bytes")
    }

    /**
     * A no-length body of [total] zero bytes that hands out one [PIECE] only when its reader asks for more, after
     * one suspension, as a socket read does. [produced] counts what it handed out, [taken] what was read from it.
     */
    @OptIn(InternalAPI::class)
    private class DemandBody(val total: Long) : ByteReadChannel {
        private val buffer = Buffer()
        private val piece = ByteArray(PIECE)
        private var cause: Throwable? = null
        var produced = 0L
            private set
        var largestUnread = 0L
            private set
        var cancelledAt: Long? = null
            private set
        val taken: Long
            get() = produced - buffer.size

        override val closedCause: Throwable?
            get() = cause
        override val isClosedForRead: Boolean
            get() = cancelledAt != null || (produced == total && buffer.exhausted())
        override val readBuffer: Source
            get() = buffer

        override suspend fun awaitContent(min: Int): Boolean {
            while (buffer.size < min && produced < total) {
                yield()
                if (cancelledAt != null) break
                val size = minOf(PIECE.toLong(), total - produced).toInt()
                buffer.write(piece, 0, size)
                produced += size
                largestUnread = maxOf(largestUnread, buffer.size)
            }
            return buffer.size >= min
        }

        override fun cancel(cause: Throwable?) {
            if (cancelledAt == null) cancelledAt = produced
            this.cause = cause ?: CancellationException("the reader gave the body up")
        }

        companion object {
            const val PIECE: Int = 8 * 1024
        }
    }

    @Test
    fun `B-MEDIA-045 a 1 MiB binary file without a length header still reads exactly`() = runTest {
        val exact = ByteArray(1024 * 1024) { it.toByte() }
        val channel = ByteChannel()
        backgroundScope.launch {
            channel.writeFully(exact)
            channel.flushAndClose()
        }
        val g = rawGateway { respond(channel, HttpStatusCode.OK) }
        try {
            val content = assertIs<Outcome.Ok<*>>(g.fileContent("a.bin")).value
                as io.github.eslamasabry.oc.core.model.FileContent
            assertEquals("base64", content.encoding)
            assertContentEquals(exact, Base64.decode(content.content))
        } finally {
            g.close()
        }
    }

    private companion object {
        const val MIB: Long = 1024L * 1024
        const val BODY_BYTES: Long = 20 * MIB
    }
}
