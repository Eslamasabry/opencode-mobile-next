package io.github.eslamasabry.oc.engine.files

import dev.zacsweers.metro.Inject
import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.common.CommonBindings
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.MediaProblem
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.domain.FileGateway
import io.github.eslamasabry.oc.core.model.FileContent
import io.github.eslamasabry.oc.core.model.FileNode
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** One opened file: its exact bytes and what the viewer draws. */
public class OpenedFile(public val data: FileData, public val body: FileBody)

/** Opens a project file for a screen: its preview is built on the app's background dispatcher, never the screen's. */
@Inject
public class ProjectFileOpener(private val dispatchers: AppDispatchers) {
    public suspend fun open(gateway: FileGateway, path: String, line: Int? = null): Outcome<OpenedFile> =
        ProjectFiles.open(gateway, path, line, dispatchers.default)
}

/**
 * Reads one project's tree through the conversation's own gateway (the server's pinned location). Stateless: the
 * folder and file screens own their state; each call is one request and never retries.
 */
public object ProjectFiles {
    /** The entries of [folder] ("" = the project root), in the server's order (folders first on OpenCode 2). */
    public suspend fun list(gateway: FileGateway, folder: String): Outcome<ImmutableList<FileNode>> =
        when (val listed = gateway.listFiles(FilePaths.normalize(folder))) {
            is Outcome.Failed -> listed
            is Outcome.Ok ->
                Outcome.Ok(
                    listed.value
                        .map { it.copy(path = FilePaths.normalize(it.path)) }
                        .filter { it.path.isNotEmpty() && it.name.isNotEmpty() }
                        .toImmutableList()
                )
        }

    /**
     * Reads [path] and builds its preview on [decodeDispatcher]: decoding up to 16 MiB never runs on the caller's
     * (on the phone, the main) thread.
     */
    public suspend fun open(
        gateway: FileGateway,
        path: String,
        line: Int? = null,
        decodeDispatcher: CoroutineDispatcher = CommonBindings.dispatchers().default,
    ): Outcome<OpenedFile> = open(gateway, path, line, decodeDispatcher, ::previewOf)

    /** [open] with the decoding step given: a test hands in one that fails the way a phone can. */
    internal suspend fun open(
        gateway: FileGateway,
        path: String,
        line: Int?,
        decodeDispatcher: CoroutineDispatcher = CommonBindings.dispatchers().default,
        preview: (String, FileContent, Int?) -> OpenedFile?,
    ): Outcome<OpenedFile> =
        // A path below the project reaches here already relative. One still starting with a slash lies
        // outside it, and the server only reads inside the project: dropping the slash would glue it onto
        // the project folder and read a file that was never meant, so it is refused as not readable.
        if (path.startsWith("/")) Outcome.Failed(Failure.Media(MediaProblem.FileDenied))
        else openInside(gateway, FilePaths.normalize(path), line, decodeDispatcher, preview)

    private suspend fun openInside(
        gateway: FileGateway,
        normal: String,
        line: Int?,
        decodeDispatcher: CoroutineDispatcher,
        preview: (String, FileContent, Int?) -> OpenedFile?,
    ): Outcome<OpenedFile> =
        when (val read = gateway.fileContent(normal)) {
            is Outcome.Failed -> read
            is Outcome.Ok ->
                if (FilePreview.tooBig(read.value)) Outcome.Failed(Failure.Media(MediaProblem.FileTooBig))
                else withContext(decodeDispatcher) { built(normal, read.value, line, preview) }
        }

    /**
     * A phone short of memory (its Linux running, say) can fail to hold a file under the cap: for that phone the
     * file is too big, never a crash. Any other fault is not hidden.
     */
    private fun built(
        normal: String,
        content: FileContent,
        line: Int?,
        preview: (String, FileContent, Int?) -> OpenedFile?,
    ): Outcome<OpenedFile> =
        try {
            preview(normal, content, line)?.let { Outcome.Ok(it) }
                ?: Outcome.Failed(Failure.Media(MediaProblem.FileNotShowable))
        } catch (expected: Error) {
            // Common Kotlin has no OutOfMemoryError type: it is known by its name, as NativeCrashRecord does.
            if (expected::class.simpleName != OUT_OF_MEMORY) throw expected
            Outcome.Failed(Failure.Media(MediaProblem.FileTooBig))
        }

    private const val OUT_OF_MEMORY = "OutOfMemoryError"

    /** The exact bytes and what the viewer draws; null when base64 content does not decode. */
    private fun previewOf(path: String, content: FileContent, line: Int?): OpenedFile? =
        FilePreview.data(path, content)?.let { data -> OpenedFile(data, FilePreview.body(data, line)) }

    /** Fuzzy file-name search across the project (`/fs/find`). */
    public suspend fun find(gateway: FileGateway, query: String): Outcome<ImmutableList<FileNode>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return Outcome.Ok(emptyList<FileNode>().toImmutableList())
        return when (val found = gateway.findFile(trimmed)) {
            is Outcome.Failed -> found
            is Outcome.Ok ->
                Outcome.Ok(
                    found.value
                        .map(FilePaths::normalize)
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .map { FileNode(FilePaths.name(it), it, isDir = false) }
                        .toImmutableList()
                )
        }
    }
}
