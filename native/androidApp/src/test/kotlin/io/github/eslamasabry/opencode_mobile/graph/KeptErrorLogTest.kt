package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.diagnostics.Diagnostics
import io.github.eslamasabry.oc.engine.diagnostics.report.ReportFile
import io.github.eslamasabry.oc.engine.diagnostics.report.ReportFiles
import io.github.eslamasabry.oc.engine.diagnostics.report.ReportProblem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Issue #176: Report a problem said "79 recent errors", yet Copy error log gave `"entryCount": 0`. The counter counts
 * the saved report's errors; the copied log read only the in-memory list, which is empty after a restart.
 */
class KeptErrorLogTest {
    private class MemoryFiles : ReportFiles {
        private val files = HashMap<ReportFile, ByteArray>()

        override fun size(file: ReportFile): Long? = files[file]?.size?.toLong()

        override fun read(file: ReportFile): ByteArray = files.getValue(file)

        override fun writePending(bytes: ByteArray) {
            files[ReportFile.Pending] = bytes
        }

        override fun commitPending() {
            files.remove(ReportFile.Pending)?.let { files[ReportFile.Snapshot] = it }
        }

        override fun delete(file: ReportFile) {
            files.remove(file)
        }
    }

    private val redactor = Redactor()

    private fun savedReport(): ReportProblem {
        val opened = ReportProblem.open(MemoryFiles(), redactor, Clock.System)
        val report = (opened as Outcome.Ok).value
        report.recordError("disk full while saving", source = "files")
        report.recordError("sign-in refused password=hunter2-fake", source = "connection")
        // Not an error: the counter leaves it out, so the copied log does too.
        report.recordThermal("severe")
        return report
    }

    private fun parse(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `B-SET-650 a saved error is in the copied error log with the counter's count`() {
        // After a restart: the in-memory list is empty, the saved report still holds the errors.
        val text = keptErrorLogText(savedReport(), Diagnostics(redactor, Clock.System))
        val log = parse(text)
        assertEquals(2, log.getValue("entryCount").jsonPrimitive.int)
        assertEquals(2, log.getValue("entries").jsonArray.size)
        assertTrue("disk full while saving" in text)
        assertFalse("hunter2-fake" in text)
        assertFalse("severe" in text)
    }

    @Test
    fun `B-SET-650 newer in-memory errors stay in the copied error log`() {
        val diagnostics = Diagnostics(redactor, Clock.System)
        diagnostics.record("app", "list refresh failed")
        val text = keptErrorLogText(savedReport(), diagnostics)
        assertEquals(2, parse(text).getValue("entryCount").jsonPrimitive.int)
        assertTrue("disk full while saving" in text)
        assertTrue("list refresh failed" in text)
    }

    @Test
    fun `B-SET-650 with no saved report the copied error log is the in-memory list`() {
        val diagnostics = Diagnostics(redactor, Clock.System)
        diagnostics.record("app", "list refresh failed")
        val text = keptErrorLogText(null, diagnostics)
        assertEquals(1, parse(text).getValue("entryCount").jsonPrimitive.int)
        assertTrue("list refresh failed" in text)
    }
}
