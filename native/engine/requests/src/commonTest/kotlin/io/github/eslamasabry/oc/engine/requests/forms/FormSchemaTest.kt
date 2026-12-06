package io.github.eslamasabry.oc.engine.requests.forms

import io.github.eslamasabry.oc.core.common.ids.SessionId
import kotlinx.collections.immutable.persistentListOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The adapter and the schema revision (plan 09 §5.5; Dart `form_request.dart`, `Api2FormField.fromJson`). */
class FormSchemaTest {
    @Test
    fun `B-CHAT-028 equal schemas in a different key order have the same revision`() {
        val a = wireForm(metadata = """{"kind":"form","nested":{"a":1,"b":[1,2]}}""",
            fields = arrayOf("""{"key":"name","type":"string","required":true,"minLength":2}"""))
        val b = wireForm(metadata = """{"nested":{"b":[1,2],"a":1},"kind":"form"}""",
            fields = arrayOf("""{"minLength":2,"required":true,"type":"string","key":"name"}"""))
        assertEquals(FormRevision.of(a), FormRevision.of(b))
    }

    @Test
    fun `B-CHAT-028 any constraint, nested metadata or value type change gives a different revision`() {
        val base = FormRevision.of(wireForm(metadata = """{"n":{"a":1}}""",
            fields = arrayOf("""{"key":"n","type":"integer","maximum":10}""")))
        val changedLimit = FormRevision.of(wireForm(metadata = """{"n":{"a":1}}""",
            fields = arrayOf("""{"key":"n","type":"integer","maximum":11}""")))
        val changedNested = FormRevision.of(wireForm(metadata = """{"n":{"a":2}}""",
            fields = arrayOf("""{"key":"n","type":"integer","maximum":10}""")))
        val changedType = FormRevision.of(wireForm(metadata = """{"n":{"a":"1"}}""",
            fields = arrayOf("""{"key":"n","type":"integer","maximum":10}""")))
        val changedCondition = FormRevision.of(wireForm(metadata = """{"n":{"a":1}}""",
            fields = arrayOf("""{"key":"n","type":"integer","maximum":10,"when":[{"key":"x","op":"eq","value":true}]}""")))
        assertEquals(5, setOf(base, changedLimit, changedNested, changedType, changedCondition).size)
    }

    @Test
    fun `B-CHAT-028 field order is identity`() {
        val ab = wireForm(fields = arrayOf("""{"key":"a","type":"string"}""", """{"key":"b","type":"string"}"""))
        val ba = wireForm(fields = arrayOf("""{"key":"b","type":"string"}""", """{"key":"a","type":"string"}"""))
        assertNotEquals(FormRevision.of(ab), FormRevision.of(ba))
    }

    @Test
    fun `B-CHAT-028 the identity key separates every scope part without delimiter collisions`() {
        val one = FormRevision.identityKey("p|1", "/w", null, "s", "f", "r")
        val two = FormRevision.identityKey("p", "1|/w", null, "s", "f", "r")
        val noWorkspace = FormRevision.identityKey("p", "/w", null, "s", "f", "r")
        val emptyWorkspace = FormRevision.identityKey("p", "/w", "", "s", "f", "r")
        val otherRevision = FormRevision.identityKey("p", "/w", null, "s", "f", "r2")
        assertEquals(5, setOf(one, two, noWorkspace, emptyWorkspace, otherRevision).size)
    }

    @Test
    fun `B-PROTO-022 hidden OpenCode 2 fields become preset answers and visible ones become prompts`() {
        // OpenCode 2.1.1's real Console sign-in form (Dart api2_integration_form_test.dart).
        val spec = Oc2FormAdapter.adapt(
            wireForm(fields = arrayOf(
                """{"key":"server","hidden":true,"type":"string","format":"uri","default":"https://opencode.ai/console"}""",
                """{"key":"location","title":"Location","required":true,"type":"string","default":"global",
                   "options":[{"value":"global","label":"Global"},{"value":"us-east5"}]}""",
            )),
        )
        assertEquals(listOf("location"), FormRules.visible(spec).map { it.key }, "the hidden field is never shown")
        val payload = FormRules.payload(spec, FormRules.initialDraft(spec))
        assertEquals("\"https://opencode.ai/console\"", payload["server"].toString(), "the hidden default is sent")
        assertEquals("\"global\"", payload["location"].toString())
        assertTrue(FormRules.evaluate(spec, FormRules.initialDraft(spec)).canSend, "no 'Select an option' refusal")
    }

    @Test
    fun `B-PROTO-044 the adapter reads every field kind and drops what cannot be answered`() {
        val spec = Oc2FormAdapter.adapt(
            wireForm(fields = arrayOf(
                """{"key":"short","type":"string","maxLength":40}""",
                """{"key":"long","type":"string"}""",
                """{"key":"pick","type":"string","options":[{"value":"a"}],"custom":true}""",
                """{"key":"day","type":"string","format":"date"}""",
                """{"key":"at","type":"string","format":"date-time"}""",
                """{"key":"n","type":"number","minimum":0,"maximum":"9"}""",
                """{"key":"i","type":"integer"}""",
                """{"key":"ok","type":"boolean","default":true}""",
                """{"key":"many","type":"multiselect","options":[{"value":"x"},{"value":"y"}],"minItems":1,"maxItems":"2"}""",
                """{"key":"link","type":"external","url":"https://example.com/auth"}""",
                """{"key":"mystery","type":"blob"}""",
                """{"type":"string"}""",
            )),
        )
        assertEquals(
            listOf(FieldKind.Text, FieldKind.Multiline, FieldKind.Select, FieldKind.Date, FieldKind.DateTime,
                FieldKind.Number, FieldKind.Integer, FieldKind.Toggle, FieldKind.MultiSelect, FieldKind.ExternalLink),
            spec.fields.map { it.kind },
        )
        val n = spec.fields.first { it.key == "n" }
        assertEquals(0.0, n.min)
        assertNull(n.max, "a wrong-typed limit reads as absent")
        val many = spec.fields.first { it.key == "many" }
        assertEquals(1, many.minItems)
        assertNull(many.maxItems)
        assertTrue(spec.fields.first { it.key == "pick" }.custom)
        assertEquals("a", spec.fields.first { it.key == "pick" }.options.single().label, "a label defaults to its value")
        assertEquals("long", spec.fields.first { it.key == "long" }.label, "a label defaults to the key")
        assertEquals("https://example.com/auth", spec.fields.first { it.key == "link" }.url)
    }

    @Test
    fun `B-PROTO-044 a global form belongs to the connection, a session form to its conversation, and the question tool is a question`() {
        val global = Oc2FormAdapter.adapt(wireForm(session = "global"))
        val session = Oc2FormAdapter.adapt(wireForm(session = "ses_9"))
        val question = Oc2FormAdapter.adapt(wireForm(metadata = """{"kind":"question","description":"Pick one"}"""))
        assertEquals(FormOwner.Connection, global.owner)
        assertEquals(FormOwner.Session(SessionId("ses_9")), session.owner)
        assertTrue(question.isQuestion)
        assertEquals("Pick one", question.description)
        assertFalse(session.isQuestion)
    }

    @Test
    fun `B-PROTO-044 conditions read eq and neq, and default to eq`() {
        val f = Oc2FormAdapter.field(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"key":"k","type":"string","when":[{"key":"a","value":"x"},{"key":"b","op":"neq","value":true},{"op":"eq"}]}""",
            ) as kotlinx.serialization.json.JsonObject,
        )!!
        assertEquals(
            persistentListOf(
                FieldCondition("a", ConditionOp.Eq, FormValue.Text("x")),
                FieldCondition("b", ConditionOp.Neq, FormValue.Toggle(true)),
            ),
            f.whenAll,
        )
    }

    @Test
    fun `B-PROTO-044 question forms put recommended first, offer own words, and leave choices unselected`() {
        val spec =
            Oc2FormAdapter.adapt(
                wireForm(
                    id = "frm_phone_q1",
                    session = "ses_phone_1",
                    title = "Clarify the issue",
                    metadata = """{"kind":"question"}""",
                    fields =
                        arrayOf(
                            """
                            {"key":"playback_issues","title":"What playback issues are you seeing?","required":true,
                             "type":"string","default":"video_wont_start",
                             "options":[
                               {"value":"video_wont_start","label":"Video will not start"},
                               {"value":"playback_stutters","label":"Playback stutters (Recommended)"},
                               {"value":"audio_drops","label":"Audio drops"}
                             ]}
                            """,
                            """
                            {"key":"ui_glitches","title":"What UI glitches or bugs are you hitting?","required":true,
                             "type":"string",
                             "options":[
                               {"value":"layout_jumps","label":"Layout jumps"},
                               {"value":"buttons_disappear","label":"Buttons disappear (Recommended)"}
                             ]}
                            """,
                            """
                            {"key":"prefix_rec","title":"Screenshot order","required":true,"type":"string",
                             "options":[
                               {"value":"buffering","label":"Frequent buffering pauses or stream freezes"},
                               {"value":"choppy","label":"(Recommended) Choppy or stuttering motion (dropped frames)"}
                             ]}
                            """,
                            """
                            {"key":"no_rec","title":"No recommendation","required":true,"type":"string",
                             "options":[
                               {"value":"first_opt","label":"First option"},
                               {"value":"second_opt","label":"Second option"}
                             ]}
                            """,
                        ),
                ),
            )
        assertTrue(spec.isQuestion)
        val playback = spec.fields[0]
        assertEquals(
            listOf("playback_stutters", "video_wont_start", "audio_drops"),
            playback.options.map { it.value },
            "recommended option moves first and remaining choices keep their relative order",
        )
        assertTrue(playback.custom, "question select fields offer own words by default")
        assertNull(playback.default, "question choices start unselected")

        val glitches = spec.fields[1]
        assertEquals(
            listOf("buttons_disappear", "layout_jumps"),
            glitches.options.map { it.value },
            "second prompt keeps distinct wire values with recommended first",
        )
        assertTrue(glitches.custom)

        val prefixed = spec.fields[2]
        assertEquals(
            listOf("choppy", "buffering"),
            prefixed.options.map { it.value },
            "prefix (Recommended) marker moves the choice first too",
        )

        val noRec = spec.fields[3]
        assertEquals(
            listOf("first_opt", "second_opt"),
            noRec.options.map { it.value },
            "without a recommendation the supplied order is preserved",
        )
        assertTrue(FormRules.initialDraft(spec).isEmpty(), "question form leaves all choices unselected")

        // Ordinary non-question form keeps supplied order, default, and custom=false.
        val ordinary =
            Oc2FormAdapter.adapt(
                wireForm(
                    fields =
                        arrayOf(
                            """
                            {"key":"env","title":"Environment","type":"string","default":"stage",
                             "options":[
                               {"value":"stage","label":"Staging"},
                               {"value":"prod","label":"Production (Recommended)"}
                             ]}
                            """,
                        ),
                ),
            )
        assertFalse(ordinary.isQuestion)
        assertEquals(listOf("stage", "prod"), ordinary.fields.single().options.map { it.value })
        assertFalse(ordinary.fields.single().custom)
        assertEquals(FormValue.Text("stage"), ordinary.fields.single().default)
    }
}
