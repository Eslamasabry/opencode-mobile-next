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
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readByte
import io.ktor.utils.io.writeFully
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

/** OpenCode 2 file browsing (lib/api2/client.dart fsList/fsReadBytes/fsFind, protocol notes §11). */
class Oc2FilesTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun rawGateway(answer: MockRequestHandleScope.() -> HttpResponseData): Oc2Gateway =
        Oc2Gateway(
            NetClient(
                HttpClient(
                    MockEngine { request ->
                        requests += request
                        answer()
                    }
                ) {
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
            written - taken <= MIB,
            "the old fixture assumes its writer stays within 1 MiB of the reader: $written written, $taken read",
        )
    }

    @Test
    fun `B-MEDIA-045 a 20 MB file without a length header is never read whole`() = runTest {
        val channel = ByteChannel(autoFlush = true)
        val piece = ByteArray(64 * 1024)
        var written = 0L
        backgroundScope.launch {
            try {
                repeat(320) {
                    channel.writeFully(piece)
                    written += piece.size
                    yield()
                }
                channel.flushAndClose()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
        }
        val g = rawGateway { respond(channel, HttpStatusCode.OK) }
        try {
            val failed = assertIs<Outcome.Failed>(g.fileContent("big.bin"))
            assertEquals(Failure.Media(MediaProblem.FileTooBig), failed.failure)
            assertTrue(
                written <= Oc2Gateway.MAX_FILE_BYTES + 1024L * 1024,
                "the reader took $written bytes of a 20 MiB body",
            )
        } finally {
            g.close()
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
