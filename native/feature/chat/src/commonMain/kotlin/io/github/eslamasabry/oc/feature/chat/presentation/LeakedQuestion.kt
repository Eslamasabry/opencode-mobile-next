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
    private val INVOKE = Regex("<[^<>\\n]{0,40}\\binvoke\\b[^<>\\n]{0,80}>")
    private val QUESTIONS = Regex("<[^<>\\n]{0,40}\\bparameter name=\"questions\"[^<>\\n]{0,80}>")
    private val CLOSE_INVOKE = Regex("</[^<>\\n]{0,40}\\binvoke\\b[^<>\\n]{0,80}>")
    private val TAG_LINE = Regex("^<[^<>\\n]*>$")
    private val WRAPPERS = listOf("tool_calls", "function_calls")
    private const val FENCE = "```"
    private val OPTION_COUNT = 2..4

    public fun parse(text: String): LeakedQuestion? {
        val invoke = INVOKE.findAll(text).firstOrNull { !it.value.startsWith("</") } ?: return null
        if (insideFence(text.substring(0, invoke.range.first))) return null
        val tag = QUESTIONS.find(text, invoke.range.last + 1) ?: return null
        val open = firstNonSpace(text, tag.range.last + 1)
        if (open < 0 || text[open] != '[') return null
        val end = arrayEnd(text, open)
        if (end < 0) return null
        val asks = asks(decoded(text.substring(open, end)) ?: return null) ?: return null
        val close = CLOSE_INVOKE.find(text, end)
        val after = text.substring(close?.range?.last?.plus(1) ?: end)
        return LeakedQuestion(before(text.substring(0, invoke.range.first)), asks, after(after))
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
        if (part.any { it.live }) return null
        val holder = part.firstOrNull { row -> INVOKE.findAll(row.text).any { !it.value.startsWith("</") } }
        if (holder == null || holder.kind == RowKind.Code) return null
        val sb = StringBuilder()
        var previous: BlockRow? = null
        for (row in part) {
            if (previous != null) {
                sb.append(if (previous.continues && row.continued) previous.joinTo(row) else "\n\n")
            }
            sb.append(row.text)
            previous = row
        }
        return parse(sb.toString())
    }

    private fun sourceOf(row: BlockRow): String = row.key.removePrefix("b:").substringBeforeLast(':')

    private fun insideFence(text: String): Boolean =
        text.lineSequence().count { it.trimStart().startsWith(FENCE) } % 2 == 1

    private fun firstNonSpace(text: String, from: Int): Int {
        for (i in from until text.length) if (!text[i].isWhitespace()) return i
        return -1
    }

    /** The index just past the JSON array that opens at [open], skipping strings and escapes; -1 when it is cut. */
    private fun arrayEnd(text: String, open: Int): Int {
        var depth = 0
        var i = open
        while (i < text.length) {
            when (text[i]) {
                '"' -> i = stringEnd(text, i)
                '[', '{' -> depth++
                ']', '}' -> if (--depth == 0) return i + 1
            }
            if (i < 0) return -1
            i++
        }
        return -1
    }

    /** The index of the quote that closes the JSON string opening at [quote]; -1 when it is cut. */
    private fun stringEnd(text: String, quote: Int): Int {
        var i = quote + 1
        while (i < text.length) {
            when (text[i]) {
                '\\' -> i++
                '"' -> return i
            }
            i++
        }
        return -1
    }

    private fun decoded(json: String): JsonElement? =
        try {
            Json.parseToJsonElement(json)
        } catch (_: IllegalArgumentException) {
            // kotlinx.serialization's SerializationException is an IllegalArgumentException.
            null
        }

    private fun asks(element: JsonElement): List<LeakedAsk>? {
        val array = element as? JsonArray ?: return null
        if (array.isEmpty()) return null
        return array.map { ask(it) ?: return null }
    }

    private fun ask(element: JsonElement): LeakedAsk? {
        val item = element as? JsonObject ?: return null
        val header = item.words("header") ?: return null
        val question = item.words("question") ?: return null
        val options = (item["options"] as? JsonArray)?.takeIf { it.size in OPTION_COUNT } ?: return null
        return LeakedAsk(header, question, options.map { option(it) ?: return null })
    }

    private fun option(element: JsonElement): LeakedOption? {
        val item = element as? JsonObject ?: return null
        val label = item.words("label") ?: return null
        val description = (item["description"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        return LeakedOption(label, description)
    }

    /** A non-blank JSON string field. */
    private fun JsonObject.words(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    /** The prose ahead of the call, without the wrapper tag lines (`<function_calls>`) right above it. */
    private fun before(text: String): String =
        text.lines().dropLastWhile { it.isBlank() || isWrapper(it) }.joinToString("\n").trim()

    /** The prose after the call, without the closing and wrapper tag lines right below it. */
    private fun after(text: String): String =
        text.lines().dropWhile { it.isBlank() || isClosingOrWrapper(it) }.joinToString("\n").trim()

    private fun isWrapper(line: String): Boolean {
        val tag = line.trim()
        return TAG_LINE.matches(tag) && WRAPPERS.any { it in tag }
    }

    private fun isClosingOrWrapper(line: String): Boolean {
        val tag = line.trim()
        return TAG_LINE.matches(tag) && ('/' in tag || WRAPPERS.any { it in tag })
    }
}
