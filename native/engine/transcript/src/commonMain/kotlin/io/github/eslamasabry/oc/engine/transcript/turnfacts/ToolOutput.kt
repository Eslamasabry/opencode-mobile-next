package io.github.eslamasabry.oc.engine.transcript.turnfacts

import io.github.eslamasabry.oc.core.model.transcript.ToolState
import io.github.eslamasabry.oc.core.model.transcript.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Port of Flutter lib/domain/models/models_messages.dart `ToolState.fromJson` text rules
// (`_pretty`, output /
// inputJson) and `_toolOutputFiles`, over the core ToolState the protocol adapters already built.

/** A file a tool call produced (Dart `ToolOutputFile`). */
public data class ToolArtifact(
    val path: String?,
    val url: String?,
    val mime: String?,
    val filename: String?,
) {
    /**
     * Dart `ToolOutputFile.displayName`: the explicit file name, else the last segment of the path
     * (or URL, without its query). Null where Dart says "Generated file" (copy belongs to the
     * feature).
     */
    public val displayName: String?
        get() {
            filename
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let {
                    return it
                }
            val location = if (path?.trim()?.isNotEmpty() == true) path else url ?: ""
            val withoutQuery = location.split('?').first()
            return withoutQuery.replace('\\', '/').split('/').lastOrNull { it.isNotEmpty() }
        }
}

/**
 * What a tool step's body shows, as text (B-CHAT-112/113/114).
 *
 * - [text]: Dart `ToolState.output` exactly: a finished or failed call's output with its leading
 *   and trailing whitespace kept, a JSON object or list pretty-printed with two-space indent; empty
 *   while pending or running. Worked out of [source] only when read, at most once per view.
 * - [errorText]: the same text when the call failed (Error), else null.
 * - [rawInput]: Dart `inputJson`: a pending call's streamed raw input unchanged, otherwise the
 *   structured input pretty-printed. Worked out of [source] only when read, at most once per view.
 * - [input] / [metadata]: the server's structured input and metadata, kept for renderers.
 * - [artifacts]: only explicit files (attachments, `filePath` outputs, a shell `outputPath`), never
 *   URLs or path-like prose; a `read` call's attachments take the requested file's name.
 * - [source]: the call the view was built from; [text] and [rawInput] are made of it only when read,
 *   so an unchanged step never builds its strings again (B-CHAT-096). A changed output is a changed
 *   view: [source] is part of equality.
 */
public data class ToolOutputView(
    val errorText: String?,
    val input: JsonObject,
    val metadata: JsonObject?,
    val artifacts: List<ToolArtifact>,
    val pruned: Boolean = false,
    /** Why a failed call failed, read from its error text; null when the call did not fail (B-253). */
    val failure: ToolFailure? = null,
    /**
     * The last lines a running command has put out so far (at most [LIVE_TAIL_LINES] lines and [LIVE_TAIL_CHARS]
     * characters), kept so a step that is still working can show its output growing in place; empty once the call
     * finished (then [text] is the whole answer) and for a call that has put nothing out yet.
     */
    val liveTail: String = "",
    /** The call this view was built from; [text] and [rawInput] are worked out of it, only when read. */
    val source: ToolState,
) {
    /** See the class KDoc; made only when read, at most once per view. */
    public val text: String by lazy {
        errorText ?: if (source.status == ToolStatus.Completed) outputText(source) else ""
    }

    /** See the class KDoc; made only when read, at most once per view. */
    public val rawInput: String by lazy {
        if (source.status == ToolStatus.Pending) source.inputRaw ?: "" else prettyJson(source.input)
    }
}

/** A running command keeps at most this many of its last lines for the live view. */
public const val LIVE_TAIL_LINES: Int = 40

/** ... and at most this many characters of them. */
public const val LIVE_TAIL_CHARS: Int = 4 * 1024

/**
 * The end of [text]: its last [maxLines] lines, then its last [maxChars] characters (cut at a line start when one is
 * near), so a long-running command costs the transcript a bounded amount however much it prints.
 */
public fun boundedTail(text: String, maxLines: Int = LIVE_TAIL_LINES, maxChars: Int = LIVE_TAIL_CHARS): String {
    val kept = text.trimEnd('\n', '\r')
    if (kept.isEmpty()) return ""
    var start = 0
    var newlines = 0
    var at = kept.length
    while (at > 0) {
        at = kept.lastIndexOf('\n', at - 1)
        if (at < 0) break
        newlines++
        if (newlines == maxLines) {
            start = at + 1
            break
        }
    }
    var tail = kept.substring(start)
    if (tail.length > maxChars) {
        val from = tail.length - maxChars
        val lineStart = tail.indexOf('\n', from)
        tail = if (lineStart in 0 until tail.length - 1 && lineStart - from < maxChars / 4) tail.substring(lineStart + 1) else tail.substring(from)
    }
    return tail
}

/**
 * Why a tool call failed, as far as its error text says (B-253), so a step can say it in plain words and keep the
 * server's text under Details.
 */
public enum class ToolFailure {
    /** The person refused it at its permission card ([isDeclinedToolError]): a choice, not a failure. */
    Declined,

    /**
     * The agent called the tool with arguments the server would not take (a question form with a question missing, a
     * required field left out). Nothing ran and nothing was shown; the server told the agent, which usually calls the
     * tool again. OpenCode 2: `Invalid arguments for tool "question": … Update the arguments and call the tool
     * again.`;
     * OpenCode 1: `The arguments provided to the tool are invalid: …`; the AI SDK: `Invalid input for tool …`.
     */
    MalformedCall,

    /** Any other failure: the error text is the only explanation. */
    Failed,
}

private val MALFORMED_CALL =
    Regex(
        "^\\s*(?:error:\\s*)?" +
            "(?:invalid (?:arguments|input) for tool\\b|the arguments provided to the tool are invalid\\b)",
        RegexOption.IGNORE_CASE,
    )

/** [ToolFailure] of a failed call's error [text]; null when there is no error text. */
public fun toolFailureOf(text: String?): ToolFailure? =
    when {
        text == null -> null
        isDeclinedToolError(text) -> ToolFailure.Declined
        MALFORMED_CALL.containsMatchIn(text) -> ToolFailure.MalformedCall
        else -> ToolFailure.Failed
    }

/**
 * Whether a tool's error is the person's own refusal at its permission card (Dart `ToolState.declined`: OpenCode 2
 * "The user declined this tool call", OpenCode 1 "The user rejected permission to use this specific tool call"). The
 * server records it as an error, but it is a choice, not a failure.
 */
public fun isDeclinedToolError(text: String?): Boolean {
    val lower = text?.lowercase() ?: return false
    return "user declined" in lower || "user rejected permission" in lower
}

public fun toolOutputView(state: ToolState, toolName: String?): ToolOutputView {
    val errorText = if (state.status == ToolStatus.Error) outputText(state) else null
    return ToolOutputView(
        errorText = errorText,
        input = state.input,
        metadata = state.metadata,
        artifacts = toolArtifacts(state, toolName),
        pruned = state.pruned,
        failure = toolFailureOf(errorText),
        liveTail = if (state.status == ToolStatus.Running) liveTailOf(state) else "",
        source = state,
    )
}

/**
 * What a running call has put out so far: OpenCode keeps a running command's output so far in its metadata (`output`),
 * the phone agents' helper in the step's own output text. Bounded by [boundedTail]; nothing for a structured value.
 */
private fun liveTailOf(state: ToolState): String {
    val fromMetadata = (state.metadata?.get("output") as? JsonPrimitive)?.takeIf { it.isString }?.content
    val raw = fromMetadata?.takeIf { it.isNotEmpty() } ?: state.output ?: ""
    return boundedTail(raw)
}

/**
 * Dart `_pretty(structuredOutput)`: the structured value when the adapter kept one, else the output
 * text.
 */
private fun outputText(state: ToolState): String =
    when (val value = state.outputValue) {
        null -> state.output ?: ""
        is JsonObject,
        is JsonArray -> prettyJson(value)
        JsonNull -> ""
        is JsonPrimitive -> if (value.isString) value.content else value.content.trim()
    }

/** Dart `_toolOutputFiles`. */
private fun toolArtifacts(state: ToolState, toolName: String?): List<ToolArtifact> {
    val files = mutableListOf<ToolArtifact>()
    val locations = mutableSetOf<String>()

    fun add(path: String?, url: String?, mime: String?, filename: String?) {
        val normalizedPath = path?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedUrl = url?.trim()?.takeIf { it.isNotEmpty() }
        val location = normalizedPath ?: normalizedUrl ?: return
        if (!locations.add(location)) return
        files += ToolArtifact(normalizedPath, normalizedUrl, mime?.trim(), filename?.trim())
    }

    fun addCandidate(
        hasExplicitFilePath: Boolean,
        path: String?,
        url: String?,
        mime: String?,
        filename: String?,
        allowBareUrl: Boolean,
    ) {
        val hasFileSignal =
            hasExplicitFilePath ||
                mime?.isNotBlank() == true ||
                filename?.isNotBlank() == true ||
                (allowBareUrl && url?.isNotBlank() == true)
        if (
            (path?.isNotBlank() == true && hasExplicitFilePath) ||
                (url?.isNotBlank() == true && hasFileSignal) ||
                mime?.isNotBlank() == true
        ) {
            if (url?.startsWith("file://") == true && path == null) {
                add(filePathOf(url), null, mime, filename)
            } else {
                add(path, url, mime, filename)
            }
        }
    }

    fun scan(value: JsonElement?, allowBareUrl: Boolean, depth: Int) {
        if (value == null || value == JsonNull || depth > 6 || files.size >= 8) return
        when (value) {
            is JsonArray -> value.forEach { scan(it, allowBareUrl, depth + 1) }
            is JsonObject -> {
                val hasExplicitFilePath =
                    "filePath" in value || "filepath" in value || "file_path" in value
                val rawPath =
                    if (hasExplicitFilePath) {
                        nonNull(value["filePath"])
                            ?: nonNull(value["filepath"])
                            ?: nonNull(value["file_path"])
                    } else {
                        nonNull(value["path"])
                    }
                addCandidate(
                    hasExplicitFilePath,
                    path = rawPath?.let(::dartToString),
                    url = nonNull(value["url"])?.let(::dartToString),
                    mime =
                        (nonNull(value["mime"]) ?: nonNull(value["mimeType"]))?.let(::dartToString),
                    filename =
                        (nonNull(value["filename"]) ?: nonNull(value["name"]))?.let(::dartToString),
                    allowBareUrl = allowBareUrl,
                )
                value.values.forEach { scan(it, allowBareUrl, depth + 1) }
            }
            else -> Unit
        }
    }

    // Attachments (the adapter's outputFiles): a bare URL counts as a file here.
    for (file in state.outputFiles) {
        if (files.size >= 8) break
        addCandidate(false, file.path, file.url, file.mime, file.filename, true)
    }
    // A failed call's output is its error text, which Dart never scanned for files.
    if (state.status != ToolStatus.Error)
        scan(decodedOutput(state), allowBareUrl = false, depth = 0)

    val normalizedTool = toolName?.lowercase()
    if (normalizedTool == "read" && files.isNotEmpty()) {
        val sourcePath = nonNull(state.input["filePath"])?.let(::dartToString)
        if (sourcePath != null && sourcePath.isNotBlank()) {
            val sourceName = sourcePath.replace('\\', '/').split('/').last()
            for (index in files.indices) {
                val file = files[index]
                files[index] = file.copy(filename = file.filename ?: sourceName)
            }
        }
    }
    val outputPath = nonNull(state.metadata?.get("outputPath"))?.let(::dartToString)
    if (
        (normalizedTool == "bash" || normalizedTool == "shell") &&
            outputPath != null &&
            outputPath.isNotBlank()
    ) {
        add(outputPath, null, null, outputPath.split('/').last())
    }
    return files.toList()
}

/**
 * Maximum trimmed length of a string tool output decoded as JSON for artifact scanning; larger payloads skip JSON
 * parsing so deriving [ToolOutputView] does not allocate a full JSON tree.
 */
internal const val MAX_DECODED_OUTPUT_CHARS: Int = 64 * 1024

/** Dart: a String output that looks like a JSON object or list is decoded before the file scan. */
private fun decodedOutput(state: ToolState): JsonElement? {
    val value = state.outputValue
    if (value != null && (value !is JsonPrimitive || !value.isString)) return value
    val output = (value as? JsonPrimitive)?.content ?: state.output
    val candidate = output?.let(::trimmedJsonCandidate)
    return candidate?.let {
        try {
            Json.parseToJsonElement(it)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

private fun trimmedJsonCandidate(output: String): String? {
    var start = 0
    var end = output.length - 1
    while (start <= end && output[start].isWhitespace()) start++
    while (end >= start && output[end].isWhitespace()) end--
    val trimmedLength = end - start + 1
    if (trimmedLength <= 0 || trimmedLength > MAX_DECODED_OUTPUT_CHARS) return null
    val first = output[start]
    val last = output[end]
    val isContainer = (first == '{' && last == '}') || (first == '[' && last == ']')
    return when {
        !isContainer -> null
        start == 0 && end == output.length - 1 -> output
        else -> output.substring(start, end + 1)
    }
}

private fun nonNull(value: JsonElement?): JsonElement? = value?.takeIf { it != JsonNull }

/** Dart `value.toString()` for a JSON value (a string's content; other values as JSON text). */
private fun dartToString(value: JsonElement): String =
    (value as? JsonPrimitive)?.content ?: value.toString()

/**
 * Dart `Uri.tryParse(url)?.toFilePath()` for a local `file:///…` URL; null for a host or anything
 * unreadable.
 */
private fun filePathOf(url: String): String? {
    val rest = url.removePrefix("file://")
    if (!rest.startsWith("/")) return null
    val path = rest.substringBefore('#').substringBefore('?')
    return percentDecode(path)
}

private fun percentDecode(text: String): String? {
    if ('%' !in text) return text
    val bytes = ByteArray(text.length * 4)
    var size = 0
    var i = 0
    while (i < text.length) {
        if (text[i] == '%') {
            if (i + 2 >= text.length) return null
            val byte = text.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
            bytes[size++] = byte.toByte()
            i += 3
        } else {
            var end = i
            while (end < text.length && text[end] != '%') end++
            for (b in text.substring(i, end).encodeToByteArray()) bytes[size++] = b
            i = end
        }
    }
    return bytes.decodeToString(0, size)
}

/**
 * Dart `JsonEncoder.withIndent(' ').convert(value)`: two-space indent, `"key": value`, empty
 * containers as `{}` and `[]`, strings escaped the way Dart's encoder escapes them.
 */
private fun prettyJson(value: JsonElement): String =
    StringBuilder().also { writePretty(it, value, 0) }.toString()

private fun writePretty(out: StringBuilder, value: JsonElement, depth: Int) {
    when (value) {
        is JsonObject -> {
            if (value.isEmpty()) {
                out.append("{}")
                return
            }
            out.append("{\n")
            var first = true
            for ((key, item) in value) {
                if (!first) out.append(",\n")
                first = false
                indent(out, depth + 1)
                writeString(out, key)
                out.append(": ")
                writePretty(out, item, depth + 1)
            }
            out.append('\n')
            indent(out, depth)
            out.append('}')
        }
        is JsonArray -> {
            if (value.isEmpty()) {
                out.append("[]")
                return
            }
            out.append("[\n")
            value.forEachIndexed { index, item ->
                if (index > 0) out.append(",\n")
                indent(out, depth + 1)
                writePretty(out, item, depth + 1)
            }
            out.append('\n')
            indent(out, depth)
            out.append(']')
        }
        is JsonNull -> out.append("null")
        is JsonPrimitive ->
            if (value.isString) writeString(out, value.content) else out.append(value.content)
    }
}

private fun indent(out: StringBuilder, depth: Int) {
    repeat(depth) { out.append("  ") }
}

private fun writeString(out: StringBuilder, text: String) {
    out.append('"')
    for (c in text) {
        when (c) {
            '"' -> out.append("\\\"")
            '\\' -> out.append("\\\\")
            '\b' -> out.append("\\b")
            '\t' -> out.append("\\t")
            '\n' -> out.append("\\n")
            '\u000C' -> out.append("\\f")
            '\r' -> out.append("\\r")
            else ->
                if (c.code < 0x20) {
                    out.append("\\u00")
                    out.append(HEX[c.code shr 4])
                    out.append(HEX[c.code and 0xF])
                } else {
                    out.append(c)
                }
        }
    }
    out.append('"')
}

private const val HEX = "0123456789abcdef"
