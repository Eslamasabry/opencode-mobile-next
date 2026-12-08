package io.github.eslamasabry.oc.engine.requests.consent

import io.github.eslamasabry.oc.core.model.PermissionRequest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Why Auto-approve leaves a request for the person. Memory only: a path or a tool name, never logged. */
public sealed interface HoldReason {
    /** The person asked to be asked about [name] (a permission or a program in a shell command). */
    public data class ListedTool(val name: String) : HoldReason

    /** [path], as the request wrote it, is outside the chat's folder. */
    public data class Outside(val path: String) : HoldReason

    /** The request names no path the app can read, or the chat's folder is not known. */
    public data object Unreadable : HoldReason
}

/**
 * One saved server's limits on Auto-approve and "Approve everything": requests that reach outside the chat's folder ask
 * the person unless [approveOutside] ("Approve too"), and requests of a listed tool always ask.
 */
public data class FolderLimits(val approveOutside: Boolean = false, val tools: List<String> = emptyList()) {
    /** The limits with [name] listed; null when it is not one word of at most 64 characters or the list is full. */
    public fun withTool(name: String): FolderLimits? {
        val clean = cleanTool(name) ?: return null
        val known = tools.any { it.equals(clean, ignoreCase = true) }
        return when {
            known -> this
            tools.size >= MAX_TOOLS -> null
            else -> copy(tools = tools + clean)
        }
    }

    public fun withoutTool(name: String): FolderLimits =
        copy(tools = tools.filterNot { it.equals(name.trim(), ignoreCase = true) })

    public companion object {
        public const val MAX_TOOLS: Int = 20
        public const val MAX_TOOL_LENGTH: Int = 64

        /** A tool name as kept: trimmed, one word, at most [MAX_TOOL_LENGTH] characters; else null. */
        public fun cleanTool(name: String): String? =
            name.trim().takeIf { it.isNotEmpty() && it.length <= MAX_TOOL_LENGTH && it.none(Char::isWhitespace) }

        /**
         * Null when Auto-approve may answer [request] by itself, else why it asks. A listed tool asks first (also under
         * "Approve too"), then "Approve too" answers, then every path the request names must be inside [folder] (the
         * chat's top conversation's folder). Pure: no file system is touched and no link is followed.
         */
        public fun judge(request: PermissionRequest, folder: String?, limits: FolderLimits): HoldReason? {
            val listed = ToolMatch.listed(request, limits.tools)
            return when {
                listed != null -> listed
                limits.approveOutside -> null
                else -> FolderPaths.judge(request, folder)
            }
        }
    }
}

/** A listed tool: the permission's own name, or a whole word of a shell command (a program path ending in it too). */
internal object ToolMatch {
    private val SHELLS = setOf("bash", "shell")
    private val WORD_BREAK = Regex("[^A-Za-z0-9_.\\-]+")

    fun listed(request: PermissionRequest, tools: List<String>): HoldReason? {
        if (tools.isEmpty()) return null
        val byName = tools.firstOrNull { it.equals(request.permission, ignoreCase = true) }
        val shell = request.permission.lowercase() in SHELLS
        return when {
            byName != null -> HoldReason.ListedTool(byName)
            !shell -> null
            else -> inCommand(commandOf(request), tools)
        }
    }

    private fun inCommand(command: String, tools: List<String>): HoldReason? {
        // A shell ask that shows no command could run any listed tool.
        if (command.isBlank()) return HoldReason.Unreadable
        val words = command.split(WORD_BREAK).filter { it.isNotEmpty() }
        val tool =
            tools.firstOrNull { tool ->
                words.any { it.equals(tool, ignoreCase = true) || it.equals("$tool.exe", ignoreCase = true) }
            }
        return tool?.let(HoldReason::ListedTool)
    }

    private fun commandOf(request: PermissionRequest): String =
        request.metadata["command"].text()?.takeIf { it.isNotBlank() } ?: request.patterns.joinToString("\n")
}

/**
 * The paths a file request names, judged as text against the folder: made absolute against it, '.' and '..' resolved,
 * whole segments compared. A backslash separates, a drive letter is absolute, a leading tilde is outside.
 */
internal object FolderPaths {
    private val FILE_ACTIONS =
        setOf("edit", "write", "multiedit", "patch", "apply_patch", "read", "list", "ls", "external_directory")
    private val SEARCHES = setOf("grep", "glob")
    private val METADATA_KEYS = listOf("filePath", "filepath", "file_path", "path", "file")
    private val FILE_KEYS = listOf("file", "relativePath", "filePath", "movePath", "move_path")
    private const val HOME = "~"
    private const val ESCAPED = "<above the root>"
    private val URI_SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]+:(?! )")

    fun judge(request: PermissionRequest, folder: String?): HoldReason? {
        val root = folder?.let(::folderOf)
        val texts = textsOf(request)
        // Each path as written, with what it names (null: only a wildcard, so it cannot be read).
        val targets = root?.let { r -> texts.map { it to targetOf(it, r) } }.orEmpty()
        val outside = root?.let { r -> targets.firstOrNull { (_, target) -> target != null && !within(target, r) } }
        return when {
            root == null || texts.isEmpty() -> HoldReason.Unreadable
            outside != null -> HoldReason.Outside(outside.first)
            targets.any { it.second == null } -> HoldReason.Unreadable
            else -> null
        }
    }

    private fun textsOf(request: PermissionRequest): List<String> {
        val action = request.permission.lowercase()
        val texts =
            when (action) {
                in SEARCHES -> listOfNotNull(request.metadata["path"].text())
                in FILE_ACTIONS -> fileTexts(request)
                else -> emptyList()
            }
        return texts.map(String::trim).filter(String::isNotEmpty)
    }

    private fun fileTexts(request: PermissionRequest): List<String> = buildList {
        METADATA_KEYS.forEach { key -> request.metadata[key].text()?.let(::add) }
        (request.metadata["files"] as? JsonArray)?.forEach { file ->
            if (file is JsonObject) {
                FILE_KEYS.forEach { key -> file[key].text()?.let(::add) }
            } else {
                file.text()?.let(::add)
            }
        }
        for (pattern in request.patterns) {
            add(pattern)
            val colon = pattern.indexOf(": ")
            if (colon >= 0) add(pattern.substring(colon + 2))
        }
    }

    /** The folder as an anchor and its segments; null when it is not an absolute path. */
    private fun folderOf(folder: String): List<String>? {
        val (anchor, segments) = split(folder.trim())
        if (anchor == null || anchor == HOME) return null
        return resolve(listOf(anchor), segments).takeIf { ESCAPED !in it }
    }

    /** The absolute segments [text] names; null for a URI or a pattern that is only a wildcard ("*"). */
    private fun targetOf(text: String, root: List<String>): List<String>? {
        // A URI (file:///x, content://x, mailto:x) is not a plain path: it cannot be read, so it asks. A one-letter
        // drive (C:) stays a path, and a label before ': ' is judged by the text after it (fileTexts).
        val uri = "://" in text || URI_SCHEME.containsMatchIn(text)
        val (anchor, raw) = split(text)
        // A trailing '*' segment is judged by its folder.
        val segments = raw.dropLastWhile { '*' in it }
        val wildcardOnly = anchor == null && raw.isNotEmpty() && segments.isEmpty()
        return if (uri || wildcardOnly) null else resolve(if (anchor == null) root else listOf(anchor), segments)
    }

    private fun split(text: String): Pair<String?, List<String>> {
        val path = text.replace('\\', '/')
        val drive = path.length >= 2 && path[1] == ':' && path[0].isLetter()
        return when {
            path.startsWith(HOME) -> HOME to segmentsOf(path.substring(1))
            drive -> path.substring(0, 2).lowercase() to segmentsOf(path.substring(2))
            path.startsWith("/") -> "/" to segmentsOf(path)
            else -> null to segmentsOf(path)
        }
    }

    private fun segmentsOf(path: String): List<String> = path.split('/').filter { it.isNotEmpty() && it != "." }

    /** [base] (anchor first) followed by [segments], '..' resolved as text; a climb above the anchor stays outside. */
    private fun resolve(base: List<String>, segments: List<String>): List<String> {
        val out = base.toMutableList()
        for (segment in segments) {
            when {
                segment != ".." -> out += segment
                out.size > 1 -> out.removeAt(out.lastIndex)
                else -> return listOf(ESCAPED)
            }
        }
        return out
    }

    private fun within(target: List<String>, root: List<String>): Boolean =
        target.size >= root.size && target.subList(0, root.size) == root
}

private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
