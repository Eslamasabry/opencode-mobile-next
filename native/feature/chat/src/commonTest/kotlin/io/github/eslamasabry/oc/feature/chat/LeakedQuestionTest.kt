package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.engine.transcript.state.BlockRow
import io.github.eslamasabry.oc.engine.transcript.state.Origin
import io.github.eslamasabry.oc.engine.transcript.state.RowKind
import io.github.eslamasabry.oc.feature.chat.presentation.LeakedAsk
import io.github.eslamasabry.oc.feature.chat.presentation.LeakedOption
import io.github.eslamasabry.oc.feature.chat.presentation.LeakedQuestions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** B-CHAT-981/983/984: what counts as a leaked question call, and what the reply keeps around it. */
class LeakedQuestionTest {
    @Test
    fun `B-CHAT-981 the issue's payload gives its prose and one question with two options`() {
        val found = assertNotNull(LeakedQuestions.parse("Antes.\n\n" + call(SQML_OPEN, SQML_PARAM, ISSUE, SQML_CLOSE)))
        assertEquals("Antes.", found.before)
        assertEquals("", found.after)
        val options = listOf(LeakedOption("Sim", "Gravar agora"), LeakedOption("Nao", "Ainda nao"))
        assertEquals(listOf(LeakedAsk("Gravar GDD", "Posso gravar o GDD?", options)), found.questions)
    }

    @Test
    fun `B-CHAT-981 other spellings of the call are read too, wrapper tags hidden`() {
        val invoke = call("<invoke name=\"question\">", "<parameter name=\"questions\">", ISSUE, "</invoke>")
        val plain = "<function_calls>\n$invoke\n</function_calls>\nDepois."
        val one = assertNotNull(LeakedQuestions.parse("Antes.\n$plain"))
        assertEquals("Antes.", one.before)
        assertEquals("Depois.", one.after)
        val dsml =
            call("<｜DSML｜invoke name=\"question\">", "<｜DSML｜parameter name=\"questions\">", ISSUE, "</｜DSML｜invoke>")
        assertEquals(1, assertNotNull(LeakedQuestions.parse(dsml)).questions.size)
    }

    @Test
    fun `B-CHAT-981 a bracket and a quote inside a string do not end the array`() {
        val json = """[{"header": "H ]", "question": "Say \"x]\"?", "options": [""" +
            """{"label": "A [1]", "description": "a"}, {"label": "B", "description": ""}]}]"""
        val found = assertNotNull(LeakedQuestions.parse(call(SQML_OPEN, SQML_PARAM, json, SQML_CLOSE)))
        assertEquals("Say \"x]\"?", found.questions.single().question)
        assertEquals(listOf("A [1]", "B"), found.questions.single().options.map { it.label })
    }

    @Test
    fun `B-CHAT-983 a cut payload, one option, five options or a missing description stay text`() {
        val cut = ISSUE.substringBefore("\"options\": [") + "\"options\": ["
        val one = """[{"header": "H", "question": "Q?", "options": [{"label": "A", "description": "a"}]}]"""
        val five = """[{"header": "H", "question": "Q?", "options": [""" +
            (1..5).joinToString(", ") { """{"label": "L$it", "description": "d"}""" } + "]}]"
        val bare = """[{"header": "H", "question": "Q?", "options": """ +
            """[{"label": "A"}, {"label": "B", "description": "b"}]}]"""
        for (json in listOf(cut, one, five, bare, "[]")) {
            assertNull(LeakedQuestions.parse(call(SQML_OPEN, SQML_PARAM, json, SQML_CLOSE)), json)
        }
    }

    @Test
    fun `B-CHAT-984 an ordinary message with angle brackets or JSON is not a call`() {
        assertNull(LeakedQuestions.parse("""Use <div> and [{"label": "x"}] here"""))
        assertNull(LeakedQuestions.parse("Call <invoke> with no questions [1, 2]"))
    }

    @Test
    fun `B-CHAT-983 a call inside a code fence is left alone`() {
        val fenced = "```xml\n" + call(SQML_OPEN, SQML_PARAM, ISSUE, SQML_CLOSE) + "\n```"
        assertNull(LeakedQuestions.parse(fenced))
        val code = row("x2", 0, fenced, kind = RowKind.Code)
        assertTrue(LeakedQuestions.of(listOf(code)).isEmpty())
    }

    @Test
    fun `B-CHAT-983 a part that still streams is left alone`() {
        val streaming = row("x2", 8, call(SQML_OPEN, SQML_PARAM, ISSUE, SQML_CLOSE), live = true)
        val rows = listOf(streaming, row("x2", 0, "Antes."))
        assertTrue(LeakedQuestions.of(rows).isEmpty())
    }

    @Test
    fun `B-CHAT-981 a part split over rows gives one result on its oldest row and empties the others`() {
        val newer = row("x2", 8, call(SQML_OPEN, SQML_PARAM, ISSUE, SQML_CLOSE))
        val older = row("x2", 0, "Antes.")
        val other = row("x9", 0, "Hi <b>")
        val found = LeakedQuestions.of(listOf(newer, older, other))
        assertEquals(setOf(older.key, newer.key), found.keys)
        assertEquals("Antes.", assertNotNull(found[older.key]).before)
        assertNull(found[newer.key])
    }

    private fun call(open: String, param: String, json: String, close: String): String =
        "$open\n$param$json\n</|SQML| parameter>\n$close"

    private fun row(part: String, start: Int, text: String, live: Boolean = false, kind: RowKind = RowKind.Prose) =
        BlockRow("b:m2/$part:$start", "m1", kind, part, start, text, live, false, Origin.Loaded)

    private companion object {
        const val SQML_OPEN = "<|SQML| invoke>"
        const val SQML_PARAM = "<|SQML| parameter name=\"questions\">"
        const val SQML_CLOSE = "</|SQML| invoke>"
        const val ISSUE =
            "[{\"header\": \"Gravar GDD\", \"question\": \"Posso gravar o GDD?\", \"options\": " +
                "[{\"label\": \"Sim\", \"description\": \"Gravar agora\"}, " +
                "{\"label\": \"Nao\", \"description\": \"Ainda nao\"}]}]"
    }
}
