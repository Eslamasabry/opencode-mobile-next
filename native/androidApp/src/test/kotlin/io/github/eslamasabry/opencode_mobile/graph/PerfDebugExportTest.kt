package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.FrameStages
import io.github.eslamasabry.oc.engine.diagnostics.perf.debug.PerfDebugRecorder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Copy error log and the timing report (AppKeptDiagnosticsHost) carry the developer recorder's slow frames, hiccups and
 * recomposition bursts once it has any, redacted, and are unchanged while it has none.
 */
class PerfDebugExportTest {
    private val redactor = Redactor().apply { registerSecret("hunter2-fake-secret") }

    private fun recorded(): PerfDebugRecorder {
        val recorder = PerfDebugRecorder(nowMs = { 5_000L })
        recorder.switch.set(true)
        recorder.tags.route = "chat hunter2-fake-secret"
        recorder.frame(FrameStages(totalNs = 50_000_000, deadlineNs = 16_600_000, drawNs = 40_000_000))
        recorder.hiccup(stallMs = 140, frames = listOf("io.example.Slow.work:9"))
        repeat(35) { recorder.recomposed("chat.transcript") }
        return recorder
    }

    @Test
    fun `B-PERFDBG-013 the copied error log gains the recorder's report under perfDebug, redacted`() {
        val base = """{"app":"opencode-mobile","entryCount":0,"entries":[]}"""
        val text = withPerfDebugJson(base, recorded().reportJson(redactor))
        assertFalse("hunter2-fake-secret" in text, text)
        val json = Json.parseToJsonElement(text).jsonObject
        assertEquals("opencode-mobile", json["app"]!!.jsonPrimitive.content, "the error log itself stays")
        val perf = json["perfDebug"]!!.jsonObject
        val frame = perf["slowFrames"]!!.jsonArray.single().jsonObject
        assertEquals("CPU_LAYOUT_DRAW", frame["stage"]!!.jsonPrimitive.content)
        assertEquals(1, perf["hiccups"]!!.jsonArray.size)
        assertEquals(1, perf["recompBursts"]!!.jsonArray.size)
    }

    @Test
    fun `B-PERFDBG-014 the timing report gains the recorder's report, and both stay as they were when it is empty`() {
        val report = withPerfDebugText("OpenCode Mobile performance trace", recorded().reportJson(redactor))
        assertTrue(report.startsWith("OpenCode Mobile performance trace"))
        assertTrue("\"slowFrames\"" in report && "\"hiccups\"" in report && "\"recompBursts\"" in report, report)
        assertFalse("hunter2-fake-secret" in report, report)
        val empty = PerfDebugRecorder(nowMs = { 0L })
        assertEquals("trace", withPerfDebugText("trace", empty.reportJson(redactor)))
        assertEquals("{}", withPerfDebugJson("{}", empty.reportJson(redactor)))
    }
}
