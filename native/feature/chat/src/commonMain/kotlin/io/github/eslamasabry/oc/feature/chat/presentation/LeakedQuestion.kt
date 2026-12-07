package io.github.eslamasabry.oc.feature.chat.presentation

import io.github.eslamasabry.oc.engine.transcript.state.BlockRow
import io.github.eslamasabry.oc.engine.transcript.state.RowKind
import io.github.eslamasabry.oc.engine.transcript.state.TranscriptRow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One answer of a leaked question: what a tap sends ([label]) and what it means. */
public data class LeakedOption(val label: String, val description: String)

/** One question of a leaked question call. */
public data class LeakedAsk(val header: String, val question: String, val options: List<LeakedOption>)

/** A reply text holding a leaked question call: the prose around the call and the call's questions. */
public data class LeakedQuestion(val before: String, val questions: List<LeakedAsk>, val after: String)

/**
 * B-CHAT-981..984: some models type their question tool call into the reply as text (an `invoke` tag, a `questions`
 * parameter tag, then a JSON array) instead of calling the tool. [parse] reads such a text; anything broken, cut or
 * outside the shape (1 or 5 options, a missing field) gives null, so the text stays as it was. Never by model name.
 */
public object LeakedQuestions {
    public fun parse(text: String): LeakedQuestion? {
        val call = LeakedText.call(text) ?: return null
        return LeakedJson.asks(text.substring(call.json))?.let { asks ->
            LeakedQuestion(LeakedText.before(text.substring(0, call.start)), asks, LeakedText.after(text, call.end))
        }
    }

    /**
     * The leaked questions of [rows] (newest first), by the text part they sit in: the part's oldest row key gives
     * the whole part's result (drawn there), its other row keys give null (drawn empty). A part that streams, holds
     * the call in a code block or does not parse is absent (drawn as today). O(rows).
     */
    public fun of(rows: List<TranscriptRow>): Map<String, LeakedQuestion?> {
        val candidates = HashSet<String>()
        for (row in rows) if (row is BlockRow && row.text.contains("invoke")) candidates += sourceOf(row)
        if (candidates.isEmpty()) return emptyMap()
        val parts = LinkedHashMap<String, MutableList<BlockRow>>()
        for (i in rows.indices.reversed()) {
            val row = rows[i] as? BlockRow ?: continue
            val source = sourceOf(row)
            if (source in candidates) parts.getOrPut(source) { ArrayList() } += row
        }
        val out = HashMap<String, LeakedQuestion?>()
        for (part in parts.values) {
            val found = partQuestion(part) ?: continue
            out[part.first().key] = found
            for (k in 1 until part.size) out[part[k].key] = null
        }
        return out
    }

    /** The part's rows (oldest first) joined back into the part's text and parsed; null when it does not apply. */
    private fun partQuestion(part: List<BlockRow>): LeakedQuestion? {
        val holder = part.firstOrNull { LeakedText.opensCall(it.text) }
        if (part.any { it.live } || holder == null || holder.kind == RowKind.Code) return null
        return parse(joined(part))
    }

    /** Chunks of one long block join as the engine cut them; separate blocks keep their blank line. */
    private fun joined(part: List<BlockRow>): String {
        val sb = StringBuilder()
        var previous: BlockRow? = null
        for (row in part) {
            if (previous != null) {
                sb.append(if (previous.continues && row.continued) previous.joinTo(row) else "\n\n")
            }
            sb.append(row.text)
            previous = row
        }
        return sb.toString()
    }

    private fun sourceOf(row: BlockRow): String = row.key.removePrefix("b:").substringBeforeLast(':')
}

/** Where the call sits in a reply's text, and the prose around it. */
private object LeakedText {
    private val INVOKE = Regex("<[^<>\\n]{0,40}\\binvoke\\b[^<>\\n]{0,80}>")
    private val QUESTIONS = Regex("<[^<>\\n]{0,40}\\bparameter name=\"questions\"[^<>\\n]{0,80}>")
    private val CLOSE_INVOKE = Regex("</[^<>\\n]{0,40}\\binvoke\\b[^<>\\n]{0,80}>")
    private val TAG_LINE = Regex("^<[^<>\\n]*>$")
    private val WRAPPERS = listOf("tool_calls", "function_calls")
    private const val FENCE = "```"

    /** The call: where its opening tag starts, and its JSON array (the brackets included). */
    class Call(val start: Int, val json: IntRange) {
        val end: Int
            get() = json.last + 1
    }

    fun opensCall(text: String): Boolean = INVOKE.findAll(text).any { !it.value.startsWith("</") }

    /** The first opening `invoke` tag outside a code fence, its `questions` tag and a whole JSON array after it. */
    fun call(text: String): Call? {
        val invoke =
            INVOKE.findAll(text)
                .firstOrNull { !it.value.startsWith("</") }
                ?.takeUnless { insideFence(text.substring(0, it.range.first)) } ?: return null
        val open =
            QUESTIONS.find(text, invoke.range.last + 1)
                ?.let { firstNonSpace(text, it.range.last + 1) }
                ?.takeIf { text[it] == '[' }
        val end = open?.let { arrayEnd(text, it) }
        return if (open != null && end != null) Call(invoke.range.first, open until end) else null
    }

    /** The prose ahead of the call, without the wrapper tag lines (`<function_calls>`) right above it. */
    fun before(text: String): String =
        text.lines().dropLastWhile { it.isBlank() || isWrapper(it) }.joinToString("\n").trim()

    /** The prose after the call (after its closing `invoke` tag when it has one), without the tag lines below it. */
    fun after(text: String, from: Int): String {
        val rest = text.substring(CLOSE_INVOKE.find(text, from)?.range?.last?.plus(1) ?: from)
        return rest.lines().dropWhile { it.isBlank() || isClosingOrWrapper(it) }.joinToString("\n").trim()
    }

    private fun insideFence(text: String): Boolean =
        text.lineSequence().count { it.trimStart().startsWith(FENCE) } % 2 == 1

    private fun firstNonSpace(text: String, from: Int): Int? =
        (from until text.length).firstOrNull { !text[it].isWhitespace() }

    /** The index just past the JSON array that opens at [open], skipping strings and escapes; null when it is cut. */
    private fun arrayEnd(text: String, open: Int): Int? {
        var depth = 0
        var i = open
        var end: Int? = null
        while (end == null && i < text.length) {
            when (text[i]) {
                '"' -> i = stringEnd(text, i) ?: text.length
                '[', '{' -> depth++
                ']', '}' -> if (--depth == 0) end = i + 1
            }
            i++
        }
        return end
    }

    /** The index of the quote that closes the JSON string opening at [quote]; null when it is cut. */
    private fun stringEnd(text: String, quote: Int): Int? {
        var i = quote + 1
        while (i < text.length && text[i] != '"') i += if (text[i] == '\\') 2 else 1
        return i.takeIf { it < text.length }
    }

    private fun isWrapper(line: String): Boolean {
        val tag = line.trim()
        return TAG_LINE.matches(tag) && WRAPPERS.any { it in tag }
    }

    private fun isClosingOrWrapper(line: String): Boolean {
        val tag = line.trim()
        return TAG_LINE.matches(tag) && ('/' in tag || WRAPPERS.any { it in tag })
    }
}

/** The call's JSON: every question with a header, a question and 2 to 4 options, or nothing at all. */
private object LeakedJson {
    private const val MIN_OPTIONS = 2
    private const val MAX_OPTIONS = 4

    fun asks(json: String): List<LeakedAsk>? {
        val array = decoded(json) as? JsonArray
        if (array.isNullOrEmpty()) return null
        return array.mapNotNull(::ask).takeIf { it.size == array.size }
    }

    private fun decoded(json: String): JsonElement? =
        try {
            Json.parseToJsonElement(json)
        } catch (_: IllegalArgumentException) {
            // kotlinx.serialization's SerializationException is an IllegalArgumentException.
            null
        }

    private fun ask(element: JsonElement): LeakedAsk? {
        val item = element as? JsonObject
        val options = (item?.get("options") as? JsonArray)?.takeIf { it.size in MIN_OPTIONS..MAX_OPTIONS }
        val read = options?.mapNotNull(::option)?.takeIf { it.size == options.size }
        val header = item?.words("header")
        val question = item?.words("question")
        return if (read != null && header != null && question != null) LeakedAsk(header, question, read) else null
    }

    private fun option(element: JsonElement): LeakedOption? {
        val item = element as? JsonObject
        val label = item?.words("label")
        val description = (item?.get("description") as? JsonPrimitive)?.takeIf { it.isString }?.content
        return if (label != null && description != null) LeakedOption(label, description) else null
    }

    /** A non-blank JSON string field. */
    private fun JsonObject.words(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}
