package io.github.eslamasabry.oc.engine.files

import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.MediaProblem
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.domain.FileGateway
import io.github.eslamasabry.oc.core.model.FileContent
import io.github.eslamasabry.oc.core.model.FileNode
import io.github.eslamasabry.oc.core.model.FindMatch
import kotlin.coroutines.CoroutineContext
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

/** Answers at once on the caller's own dispatcher, as a read already in memory does. */
private class OneFile(private val content: FileContent) : FileGateway {
    private val unused = Outcome.Failed(Failure.Unavailable(FeatureId("fileBrowsing")))

    override suspend fun listFiles(path: String): Outcome<ImmutableList<FileNode>> = unused

    override suspend fun fileContent(path: String): Outcome<FileContent> = Outcome.Ok(content)

    override suspend fun findFile(query: String): Outcome<ImmutableList<String>> = unused

    override suspend fun findText(pattern: String): Outcome<ImmutableList<FindMatch>> = unused
}

/** Hands every block to [inner], counting them, and knows whether one of its blocks is running now. */
private class WatchedDispatcher(private val inner: CoroutineDispatcher) : CoroutineDispatcher() {
    var dispatched = 0
        private set

    var running = false
        private set

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        dispatched++
        inner.dispatch(
            context,
            Runnable {
                running = true
                block.run()
                running = false
            },
        )
    }
}

class ProjectFilesDecodeTest {
    private val bytes = byteArrayOf(1, 2, 3, 4)
    private val picture = FileContent(Base64.encode(bytes), "binary", "base64", null)

    /** The preview runs on [decode], never on [caller], and returns on [caller]. */
    private suspend fun leavesTheCaller(
        caller: WatchedDispatcher,
        decode: WatchedDispatcher,
        path: String,
        content: FileContent,
    ): OpenedFile =
        withContext(caller) {
            val before = caller.dispatched
            val opened = ProjectFiles.open(OneFile(content), path, decodeDispatcher = decode) as Outcome.Ok
            assertTrue(caller.running, "open returns on the caller's dispatcher")
            assertEquals(1, decode.dispatched, "the preview did not dispatch to the decode dispatcher")
            assertEquals(before + 1, caller.dispatched, "the preview was built on the caller's dispatcher")
            opened.value
        }

    @Test
    fun `B-MEDIA-045 a base64 file is decoded off the caller's dispatcher and its bytes stay exact`() = runTest {
        val caller = WatchedDispatcher(StandardTestDispatcher(testScheduler))
        val decode = WatchedDispatcher(StandardTestDispatcher(testScheduler))
        assertContentEquals(bytes, leavesTheCaller(caller, decode, "logo.png", picture).data.bytes)
        val defaultOpened = ProjectFiles.open(OneFile(picture), "logo.png") as Outcome.Ok
        assertContentEquals(bytes, defaultOpened.value.data.bytes)
    }

    @Test
    fun `B-MEDIA-045 a text file's preview is built off the caller's dispatcher`() = runTest {
        val caller = WatchedDispatcher(StandardTestDispatcher(testScheduler))
        val decode = WatchedDispatcher(StandardTestDispatcher(testScheduler))
        val opened = leavesTheCaller(caller, decode, "README.md", FileContent("# Hello", "text", null, null))
        assertEquals(FileBody.Markdown("# Hello", truncated = false), opened.body)
    }

    @Test
    fun `B-MEDIA-045 a phone that runs out of memory decoding a file says it is too big, never crashes`() = runTest {
        // A real OutOfMemoryError on the JVM, at once and without taking the memory: past the VM's array limit.
        val opened =
            ProjectFiles.open(OneFile(picture), "logo.png", null) { path, _, _ ->
                OpenedFile(FileData(path, null, ByteArray(Int.MAX_VALUE)), FileBody.Binary(null, 0))
            }
        assertEquals(Failure.Media(MediaProblem.FileTooBig), (opened as Outcome.Failed).failure)
        val bad = ProjectFiles.open(OneFile(FileContent("@@not base64@@", "binary", "base64", null)), "a.bin")
        assertEquals(Failure.Media(MediaProblem.FileNotShowable), (bad as Outcome.Failed).failure)
    }

    @Test
    fun `B-MEDIA-045 a fault other than running out of memory is never hidden as too big`() = runTest {
        assertFailsWith<NotImplementedError> {
            ProjectFiles.open(OneFile(picture), "logo.png", null) { _, _, _ -> TODO("a broken preview step") }
        }
    }
}
