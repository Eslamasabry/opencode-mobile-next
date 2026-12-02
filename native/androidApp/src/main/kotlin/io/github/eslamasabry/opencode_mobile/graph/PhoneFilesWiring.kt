package io.github.eslamasabry.opencode_mobile.graph

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import android.webkit.MimeTypeMap
import androidx.activity.result.contract.ActivityResultContract
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.eslamasabry.oc.android.platform.AndroidLocalFileOpener
import io.github.eslamasabry.oc.android.platform.AndroidSharedStorageAccess
import io.github.eslamasabry.oc.core.common.AppDispatchers
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.MediaProblem
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.data.kv.PrefValue
import io.github.eslamasabry.oc.core.security.AddressRules
import io.github.eslamasabry.oc.engine.connection.ConnectionGraph
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.engine.runtime.paths.SharedStoragePath
import io.github.eslamasabry.oc.engine.runtime.projects.ProjectFolders
import io.github.eslamasabry.oc.feature.files.presentation.PhoneFileTransfer
import io.github.eslamasabry.oc.feature.files.presentation.PhoneFiles
import io.github.eslamasabry.oc.feature.files.presentation.ProjectStorageAccess
import io.github.eslamasabry.opencode_mobile.OsFileDescriptors
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Revalidates the exact saved built-in owner around every asynchronous read and before Android
 * dispatch.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class, binding = binding<PhoneFiles>())
class AndroidPhoneFiles(
    private val app: Application,
    private val stores: PreviewStores,
    private val registry: ConnectionRegistry,
    private val activities: ResumedActivities,
    dispatchers: AppDispatchers,
) : PhoneFiles, ProjectStorageAccess {
    private val opener = AndroidLocalFileOpener(app, dispatchers)
    private val access = AndroidSharedStorageAccess(dispatchers)

    internal fun owned(ref: ConversationRef, graph: ConnectionGraph): Boolean =
        try {
            registry.graphFor(ref) === graph &&
                graph.profile.managedOnPhone &&
                graph.profile.origin.scheme == "http" &&
                AddressRules.isLoopback(graph.profile.origin.host) &&
                stores.profiles.profile(ref.profileId) != null &&
                (stores.prefs.get("oc.builtinServerOwner") as? PrefValue.Str)?.value ==
                    ref.profileId.raw
        } catch (_: Exception) {
            false
        }

    private suspend fun resolvePath(
        ref: ConversationRef,
        raw: String?,
    ): Pair<ConnectionGraph, String>? {
        val graph = registry.graphFor(ref) ?: return null
        if (!owned(ref, graph)) return null
        val session =
            when (val read = graph.session.server.session(ref.sessionId)) {
                is Outcome.Ok -> read.value
                is Outcome.Failed -> return null
            }
        val directory = session.directory ?: return null
        val target =
            when {
                raw == null -> directory
                raw.startsWith('/') -> raw
                else -> "$directory/$raw"
            }
        if (!SharedStoragePath.isShared(target) || !owned(ref, graph)) return null
        val canonical = SharedStoragePath.projectRoot(target) ?: return null
        return graph to canonical
    }

    /** The conversation's own project folder (its server path) on the saved built-in owner, read again each call. */
    internal suspend fun ownedProject(ref: ConversationRef): Pair<ConnectionGraph, String>? {
        val graph = registry.graphFor(ref)?.takeIf { owned(ref, it) } ?: return null
        val directory =
            when (val read = graph.session.server.session(ref.sessionId)) {
                is Outcome.Ok -> read.value.directory
                is Outcome.Failed -> null
            }
        return directory?.let { graph to it }?.takeIf { owned(ref, graph) }
    }

    private fun ownedProfile(profile: ProfileId, graph: ConnectionGraph): Boolean =
        try {
            registry.live.value[profile] === graph &&
                graph.profile.managedOnPhone &&
                graph.profile.origin.scheme == "http" &&
                AddressRules.isLoopback(graph.profile.origin.host) &&
                stores.profiles.profile(profile) != null &&
                (stores.prefs.get("oc.builtinServerOwner") as? PrefValue.Str)?.value == profile.raw
        } catch (_: Exception) {
            false
        }

    suspend fun blockedProject(profile: ProfileId, directory: String): Boolean {
        val graph = registry.live.value[profile] ?: return false
        return SharedStoragePath.isShared(directory) &&
            ownedProfile(profile, graph) &&
            !access.granted(app)
    }

    suspend fun requestProject(profile: ProfileId, directory: String): Outcome<Unit> {
        val graph = registry.live.value[profile] ?: return Outcome.Failed(Failure.StorageRefused())
        if (!SharedStoragePath.isShared(directory) || !ownedProfile(profile, graph))
            return Outcome.Failed(Failure.StorageRefused())
        return access.request(activities.current ?: return Outcome.Failed(Failure.StorageRefused()))
    }

    override suspend fun blocked(ref: ConversationRef): Boolean =
        try {
            resolvePath(ref, null) != null && !access.granted(app)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }

    override suspend fun request(ref: ConversationRef): Outcome<Unit> {
        val (graph, _) = resolvePath(ref, null) ?: return Outcome.Failed(Failure.StorageRefused())
        val activity = activities.current ?: return Outcome.Failed(Failure.StorageRefused())
        if (!owned(ref, graph)) return Outcome.Failed(Failure.StorageRefused())
        return access.request(activity)
    }

    override suspend fun available(ref: ConversationRef, path: String): Boolean {
        val (graph, local) = resolvePath(ref, path) ?: return false
        return opener.supported(local) && owned(ref, graph)
    }

    override suspend fun open(ref: ConversationRef, path: String, install: Boolean): Outcome<Unit> {
        val (graph, local) =
            resolvePath(ref, path) ?: return Outcome.Failed(Failure.Media(MediaProblem.NoAppToOpen))
        if (!owned(ref, graph)) return Outcome.Failed(Failure.Media(MediaProblem.NoAppToOpen))
        return opener.open(local, install) { owned(ref, graph) }
    }
}

/** A file or folder on this phone: a trusted [base] folder and the names under it, each checked on the way down. */
internal data class HostPlace(val base: File, val segments: List<String>)

/**
 * Issue 166's rules, pure JVM: which server paths of a project on this phone map to which phone files, the safe name a
 * picked file gets, and the streaming copy. Nothing here follows a link or leaves the project's own folder.
 */
internal object PhoneTransferRules {
    const val FALLBACK_NAME = "file"

    /** Add from phone copies at most this much, so one wrong pick cannot fill the phone. */
    const val MAX_ADD_BYTES: Long = 4L * 1024 * 1024 * 1024

    /** Room under the 255-byte name limit for " (999)". */
    private const val MAX_NAME_BYTES = 240
    private const val MAX_EXTENSION = 16
    private const val MAX_COPIES = 999
    private const val CHUNK = 64 * 1024
    private const val PART_PREFIX = ".oc-add-"
    private const val PART_SUFFIX = ".part"
    private val invisible = Regex("[\\u0000-\\u001f\\u007f-\\u009f\\u2028\\u2029\\u202a-\\u202e\\u2066-\\u2069]")
    private val reserved = Regex("[:*?\"<>|]")

    /** Over [MAX_ADD_BYTES] (or the caller's limit). */
    class TooLarge : IOException("over the size guard")

    /** [raw] (relative to [project], or absolute) as a plain path inside [project]; [project] itself if [allowRoot]. */
    fun inside(project: String, raw: String, allowRoot: Boolean): String? {
        val root = ProjectFolders.normalize(project)?.takeIf { it != "/" && '\u0000' !in raw }
        val guest = root?.let { ProjectFolders.normalize(if (raw.startsWith('/')) raw else "$it/$raw") }
        return when {
            root == null || guest == null -> null
            guest == root -> guest.takeIf { allowRoot }
            guest.startsWith("$root/") -> guest
            else -> null
        }
    }

    /**
     * Where [guest] (already [inside] [project]) lives on this phone: a project under `/root/projects` in the kept
     * project storage (`<files>/projects`) or Ubuntu's own folder, or a project in the primary shared storage. Never
     * `/root` itself, never another folder of the server, never `Android/`.
     */
    fun host(project: String, guest: String, filesDir: File, sharedRoot: File): HostPlace? {
        val root = ProjectFolders.normalize(project)
        if (root == null || (guest != root && !guest.startsWith("$root/"))) return null
        val tail = pathNames(guest.removePrefix(root))
        return if (root.startsWith("$BUILTIN_PROJECTS/")) builtinPlace(root, tail, filesDir)
        else sharedPlace(root, tail, sharedRoot)
    }

    /** The phone file at [place] when every folder on the way is a real folder and the end is a [file] or a folder. */
    fun walk(place: HostPlace, file: Boolean): File? {
        var at = place.base
        val real =
            place.segments.withIndex().all { (i, name) ->
                at = File(at, name)
                realStep(name, at, file && i == place.segments.lastIndex)
            }
        return at.takeIf { real && !(file && place.segments.isEmpty()) }
    }

    /** The last part of a picked document's name, without control or direction marks, a leading dot or a path. */
    fun safeName(raw: String?): String {
        val last = raw.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        val clean =
            last.replace(invisible, "").replace(reserved, "_").trim().trimStart('.').trim()
                .trimEnd { it == '.' || it.isWhitespace() }
        return fit(clean.ifEmpty { FALLBACK_NAME })
    }

    private fun fit(name: String): String {
        if (name.toByteArray().size <= MAX_NAME_BYTES) return name
        val dot = name.lastIndexOf('.')
        val extension = if (dot > 0 && name.length - dot <= MAX_EXTENSION) name.substring(dot) else ""
        var stem = name.substring(0, name.length - extension.length)
        while (stem.isNotEmpty() && (stem + extension).toByteArray().size > MAX_NAME_BYTES)
            stem = stem.substring(0, stem.offsetByCodePoints(stem.length, -1))
        return (stem + extension).ifEmpty { FALLBACK_NAME }
    }

    /** [name] when free, else `name (2).ext`, `name (3).ext` …; null when even the 999th is taken. */
    fun freeName(name: String, taken: (String) -> Boolean): String? {
        if (!taken(name)) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        return (2..MAX_COPIES).asSequence().map { "$stem ($it)$extension" }.firstOrNull { !taken(it) }
    }

    /** Streams [input] into [output] a chunk at a time; [check] runs before each chunk and may throw to stop. */
    fun copy(input: InputStream, output: OutputStream, limit: Long, check: () -> Unit): Long {
        val buffer = ByteArray(CHUNK)
        var total = 0L
        while (true) {
            check()
            val read = input.read(buffer)
            if (read < 0) return total
            total += read
            if (total > limit) throw TooLarge()
            output.write(buffer, 0, read)
        }
    }

    /**
     * Copies [input] into [folder] as [name], or the next free name: first into a hidden part file, then onto a name
     * reserved by an exclusive create, so no file there is ever overwritten. Anything that stops the copy (a failure,
     * the size guard, a cancel from [check]) leaves nothing behind.
     */
    fun receive(folder: File, name: String, input: InputStream, limit: Long, check: () -> Unit): File {
        val part = Files.createTempFile(folder.toPath(), PART_PREFIX, PART_SUFFIX)
        var reserved: Path? = null
        var landed = false
        try {
            Files.newOutputStream(part, LinkOption.NOFOLLOW_LINKS, StandardOpenOption.WRITE).use {
                copy(input, it, limit, check)
            }
            check()
            val target = reserve(folder.toPath(), name).also { reserved = it }
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING)
            landed = true
            return target.toFile()
        } finally {
            if (!landed) {
                Files.deleteIfExists(part)
                reserved?.let { Files.deleteIfExists(it) }
            }
        }
    }

    private fun reserve(folder: Path, name: String): Path {
        val refused = mutableSetOf<String>()
        while (true) {
            val free =
                freeName(name) { it in refused || Files.exists(folder.resolve(it), LinkOption.NOFOLLOW_LINKS) }
                    ?: throw IOException("no free name")
            try {
                return Files.createFile(folder.resolve(free))
            } catch (_: FileAlreadyExistsException) {
                refused += free
            }
        }
    }
}

private const val BUILTIN_PROJECTS = "/root/projects"
private val dotNames = setOf(".", "..")

private fun pathNames(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }

private fun builtinPlace(root: String, tail: List<String>, filesDir: File): HostPlace {
    val kept = File(filesDir, "projects").toPath()
    val retained = Files.isDirectory(kept, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(kept)
    val lead = if (retained) listOf("projects") else listOf("linux", "ubuntu", "root", "projects")
    return HostPlace(filesDir, lead + pathNames(root.removePrefix(BUILTIN_PROJECTS)) + tail)
}

private fun sharedPlace(root: String, tail: List<String>, sharedRoot: File): HostPlace? {
    val volume = sharedRoot.path.trimEnd('/') + "/"
    val lead =
        SharedStoragePath.projectRoot(root)?.takeIf { it.startsWith(volume) }?.removePrefix(volume)?.let(::pathNames)
    return lead
        ?.takeUnless { it.firstOrNull().equals("Android", ignoreCase = true) }
        ?.let { HostPlace(sharedRoot, it + tail) }
}

/** One name on the way down: a plain name, not a link, a folder (or a regular file at the [end]). */
private fun realStep(name: String, at: File, end: Boolean): Boolean {
    if (name in dotNames || name.any { it == '/' || it == '\u0000' }) return false
    val path = at.toPath()
    return !Files.isSymbolicLink(path) &&
        if (end) Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
        else Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
}

/** The opened file is still the one the checked path names (no folder was swapped for a link meanwhile). */
private fun sameFile(fd: FileDescriptor, place: HostPlace): Boolean {
    val opened = Os.fstat(fd)
    val now = PhoneTransferRules.walk(place, file = true)?.let { Os.lstat(it.path) }
    val same = now != null && opened.st_ino == now.st_ino && opened.st_dev == now.st_dev
    return same && OsConstants.S_ISREG(opened.st_mode)
}

/** Streams the checked file at [host] into [target]; false when anything refuses (a cancel from [check] is thrown). */
private fun streamOut(
    resolver: ContentResolver,
    place: HostPlace,
    host: File,
    target: Uri,
    check: () -> Unit,
): Boolean =
    try {
        val fd = Os.open(host.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW, 0)
        OsFileDescriptors.useInputStream(fd) { input ->
            val copied =
                sameFile(fd, place) &&
                    resolver.openOutputStream(target, "wt")?.use {
                        PhoneTransferRules.copy(input, it, Long.MAX_VALUE, check)
                    } != null
            copied
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

/** Copies the picked [source] into the checked folder [host]; the name it got there, or null when it failed. */
private fun receiveInto(resolver: ContentResolver, host: File, source: Uri, check: () -> Unit): String? =
    try {
        val name = PhoneTransferRules.safeName(displayName(resolver, source))
        resolver.openInputStream(source)?.use {
            PhoneTransferRules.receive(host, name, it, PhoneTransferRules.MAX_ADD_BYTES, check).name
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

/** A half-written copy is removed; a provider that cannot delete leaves it (it is the person's own place). */
private fun discard(resolver: ContentResolver, target: Uri) {
    try {
        DocumentsContract.deleteDocument(resolver, target)
    } catch (_: Exception) {
        // Not a deletable document: nothing more to do.
    }
}

/** Just made by the picker. A file the person chose to replace has bytes, and is never deleted by a failed save. */
private fun isNew(resolver: ContentResolver, target: Uri): Boolean =
    resolver.query(target, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { row ->
        row.moveToFirst() && !row.isNull(0) && row.getLong(0) == 0L
    } == true

private fun displayName(resolver: ContentResolver, source: Uri): String? =
    resolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { row ->
        if (row.moveToFirst() && !row.isNull(0)) row.getString(0) else null
    }

/**
 * Save to phone and Add from phone (issue 166) for a project the saved built-in phone owner holds: Android's own
 * create and open pickers, the bytes streamed on the IO dispatcher. The owner and every path are checked again after
 * each picker, since the person may take any time there. Nothing here is logged: names and paths stay in this class.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class, binding = binding<PhoneFileTransfer>())
class AndroidPhoneFileTransfer(
    private val app: Application,
    private val phoneFiles: AndroidPhoneFiles,
    private val activities: ResumedActivities,
    private val dispatchers: AppDispatchers,
) : PhoneFileTransfer {
    private class Located(val place: HostPlace, val host: File)

    /** Takes the file's name; its type comes from the extension. */
    private class SaveDocument : ActivityResultContract<String, Uri?>() {
        override fun createIntent(context: Context, input: String): Intent {
            val extension = input.substringAfterLast('.', "").lowercase()
            val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            return Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type ?: "application/octet-stream")
                .putExtra(Intent.EXTRA_TITLE, input)
        }

        override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
            intent?.data?.takeIf { resultCode == Activity.RESULT_OK }
    }

    private class PickDocument : ActivityResultContract<Unit, Uri?>() {
        override fun createIntent(context: Context, input: Unit): Intent =
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")

        override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
            intent?.data?.takeIf { resultCode == Activity.RESULT_OK }
    }

    private var requests = 0

    private fun failed(): Outcome.Failed = Outcome.Failed(Failure.Media(MediaProblem.SaveFailed))

    private suspend fun <T> guarded(block: suspend () -> T?): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    /** [raw] of the conversation's own project on this phone, as a real [file] or folder; null for anything else. */
    private suspend fun locate(ref: ConversationRef, raw: String, file: Boolean): Located? {
        val (graph, project) = phoneFiles.ownedProject(ref) ?: return null
        @Suppress("DEPRECATION") // The primary volume's path, as LocalFileGate reads it.
        val shared = Environment.getExternalStorageDirectory()
        val place =
            PhoneTransferRules.inside(project, raw, allowRoot = !file)?.let { guest ->
                PhoneTransferRules.host(project, guest, app.filesDir, shared)
            }
        val found =
            place?.let { checked ->
                withContext(dispatchers.io) { PhoneTransferRules.walk(checked, file) }?.let { Located(checked, it) }
            }
        return found?.takeIf { phoneFiles.owned(ref, graph) }
    }

    override suspend fun canSave(ref: ConversationRef, path: String): Boolean =
        guarded { locate(ref, path, file = true) } != null

    override suspend fun canAdd(ref: ConversationRef, folder: String): Boolean =
        guarded { locate(ref, folder, file = false) } != null

    override suspend fun saveToPhone(ref: ConversationRef, path: String): Outcome<Boolean> {
        val found = guarded { locate(ref, path, file = true) } ?: return failed()
        return when (val picked = pick(SaveDocument(), found.host.name)) {
            is Outcome.Failed -> picked
            is Outcome.Ok -> picked.value?.let { saveInto(ref, path, found, it) } ?: Outcome.Ok(false)
        }
    }

    /** The picker took its time: the owner and the path are checked again before a byte is read. */
    private suspend fun saveInto(ref: ConversationRef, path: String, found: Located, target: Uri): Outcome<Boolean> {
        val fresh = guarded { withContext(dispatchers.io) { isNew(app.contentResolver, target) } } == true
        var saved = false
        try {
            val again = guarded { locate(ref, path, file = true) }?.takeIf { it.host == found.host }
            val context = currentCoroutineContext()
            saved =
                again != null &&
                    withContext(dispatchers.io) {
                        streamOut(app.contentResolver, again.place, again.host, target) { context.ensureActive() }
                    }
        } finally {
            if (!saved && fresh) withContext(NonCancellable + dispatchers.io) { discard(app.contentResolver, target) }
        }
        return if (saved) Outcome.Ok(true) else failed()
    }

    override suspend fun addFromPhone(ref: ConversationRef, folder: String): Outcome<String?> {
        guarded { locate(ref, folder, file = false) } ?: return failed()
        return when (val picked = pick(PickDocument(), Unit)) {
            is Outcome.Failed -> picked
            is Outcome.Ok -> picked.value?.let { receive(ref, folder, it) } ?: Outcome.Ok(null)
        }
    }

    private suspend fun receive(ref: ConversationRef, folder: String, source: Uri): Outcome<String?> {
        // Only another app's document: never a file path, never this app's own files.
        val usable = source.scheme == "content" && !source.authority.orEmpty().startsWith(app.packageName)
        val found = if (usable) guarded { locate(ref, folder, file = false) } else null
        val context = currentCoroutineContext()
        val landed =
            found?.let {
                withContext(dispatchers.io) {
                    receiveInto(app.contentResolver, it.host, source) {
                        context.ensureActive()
                        check(PhoneTransferRules.walk(it.place, file = false) == it.host)
                    }
                }
            }
        return landed?.let { Outcome.Ok(it) } ?: failed()
    }

    /** One Android picker on the resumed activity; its going away counts as a cancel, so nothing waits forever. */
    private suspend fun <I> pick(contract: ActivityResultContract<I, Uri?>, input: I): Outcome<Uri?> =
        withContext(dispatchers.main) {
            val activity =
                activities.current?.takeUnless { it.isFinishing || it.isDestroyed }
                    ?: return@withContext failed()
            val answer = CompletableDeferred<Uri?>()
            val launcher =
                try {
                    activity.activityResultRegistry.register(KEY + (requests++), contract) { answer.complete(it) }
                } catch (_: IllegalStateException) {
                    return@withContext failed()
                }
            val gone =
                object : DefaultLifecycleObserver {
                    override fun onDestroy(owner: LifecycleOwner) {
                        answer.complete(null)
                    }
                }
            activity.lifecycle.addObserver(gone)
            try {
                launcher.launch(input)
                Outcome.Ok(answer.await())
            } catch (_: ActivityNotFoundException) {
                Outcome.Failed(Failure.Media(MediaProblem.NoAppToOpen))
            } finally {
                activity.lifecycle.removeObserver(gone)
                launcher.unregister()
            }
        }

    private companion object {
        const val KEY = "oc.files.phone."
    }
}
