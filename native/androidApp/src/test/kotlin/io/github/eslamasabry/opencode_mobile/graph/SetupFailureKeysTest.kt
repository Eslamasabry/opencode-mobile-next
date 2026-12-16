package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.engine.analytics.health.TelemetryService
import io.github.eslamasabry.oc.engine.runtime.setup.SetupError
import io.github.eslamasabry.oc.engine.runtime.setup.StartStepKind
import io.github.eslamasabry.oc.feature.phonesetup.presentation.SystemKill
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * SETUP-01: the keys of `setup_step_failed` name the real setup failure in fixed words: a failed start keeps
 * `cannot_start` and adds its start kind, every other error has its own word that no code shrinker can rename.
 */
class SetupFailureKeysTest {
    private val word = Regex("^[a-z][a-z0-9_]*$")

    /** One of every setup error, with any text or number it carries. */
    private val everyError: List<SetupError> =
        listOf(
            SetupError.OwnershipUnknown, SetupError.StatusUnreadable, SetupError.HostMismatch,
            SetupError.ToolsUncheckable, SetupError.PersistenceFailure, SetupError.PackageRepair,
            SetupError.CannotStart, SetupError.StartStepFailed(StartStepKind.Exited), SetupError.PortBusy(48_123),
            SetupError.OpenCodeNoProgram, SetupError.OpenCodeWontRun, SetupError.OpenCodeNoStart,
            SetupError.NodeCannotRun, SetupError.LinuxNotRoot, SetupError.Interrupted,
            SetupError.StepTimedOut("Node title 77"), SetupError.NoInternet, SetupError.NoSpace("Voice title 77"),
            SetupError.Offline("Git title 77"), SetupError.Checksum("Python title 77"),
            SetupError.Install("OpenCode title 77"), SetupError.HostRefused, SetupError.Unexpected,
        )

    @Test
    fun `SETUP-01-001 a failed start keeps cannot_start and names each start kind in its own word`() {
        val exited = setupFailureKeys("start", SetupError.StartStepFailed(StartStepKind.Exited), null)
        assertEquals("cannot_start", exited["error"])
        assertNotNull(exited["start_kind"], "a start that exited must say so, not only cannot_start")

        val words =
            StartStepKind.entries.map { kind ->
                val keys = setupFailureKeys("start", SetupError.StartStepFailed(kind), null)
                assertEquals("start", keys["step"], "$kind")
                assertEquals("cannot_start", keys["error"], "$kind")
                val startKind = assertNotNull(keys["start_kind"], "$kind has no start_kind")
                assertTrue(word.matches(startKind), "$kind: $startKind")
                // The crash reporter's own gate must keep every word whole.
                assertEquals(keys, TelemetryService.cleanKeys(keys), "$kind")
                startKind
            }
        assertEquals(StartStepKind.entries.size, words.toSet().size, "every start kind has its own word: $words")
    }

    @Test
    fun `SETUP-01-002 every setup error sends a fixed lowercase word that is no class name, and no port`() {
        val words =
            everyError.associateWith { error ->
                val keys = setupFailureKeys("opencode", error, null)
                val sent = assertNotNull(keys["error"], "$error")
                assertTrue(word.matches(sent), "$error: $sent")
                assertFalse(keys.values.any { it.contains("77") || it.contains("title") }, "$error leaks: $keys")
                if (error !is SetupError.StartStepFailed) assertNull(keys["start_kind"], "$error")
                assertEquals(keys, TelemetryService.cleanKeys(keys), "$error")
                sent
            }
        assertEquals("port_busy", words.getValue(SetupError.PortBusy(48_123)))
        val busy = setupFailureKeys("opencode", SetupError.PortBusy(48_123), null)
        assertFalse(busy.values.any { it.any(Char::isDigit) }, "a busy port must not send its number: $busy")
        assertEquals("cannot_start", words.getValue(SetupError.CannotStart))
        // Two words name the same thing only where dashboards already count them together.
        assertEquals(everyError.size - 1, words.values.toSet().size, "$words")

        // No class name and no text of the error on the reporting path: R8 renames classes (`eri`, `fri`).
        for (path in listOf(keysSource(), reportStepFailedSource())) {
            assertFalse("simpleName" in path, "the reporting path reads a class name")
            assertFalse("qualifiedName" in path, "the reporting path reads a class name")
            assertFalse("toString()" in path, "the reporting path sends an error's text")
        }
    }

    @Test
    fun `SETUP-01-004 step and kill read as before and one failure sends one setup_step_failed`() {
        val steps = mapOf("start" to "start", "OpenCode" to "opencode", "node-js 22" to "node_js_22", null to "unknown")
        for ((id, step) in steps) {
            assertEquals(step, setupFailureKeys(id, SetupError.NoInternet, null)["step"], "$id")
        }
        assertNull(setupFailureKeys("start", SetupError.CannotStart, null)["kill"])
        for (kill in SystemKill.entries) {
            val keys = setupFailureKeys("start", SetupError.StartStepFailed(StartStepKind.TimedOut), kill)
            assertEquals(kill.kind, keys["kill"], "$kill")
            assertEquals("start", keys["step"], "$kill")
        }
        assertEquals("unknown", setupFailureKeys("start", null, null)["error"])

        val setup = setupSource()
        assertEquals(1, Regex("\"setup_step_failed\"").findAll(setup).count(), "one report name")
        assertEquals(1, Regex("reportStepFailed\\(it\\)").findAll(setup).count(), "one report per failed job")
        assertTrue("it.jobId != reportedJob" in setup, "a job's failure is reported once")
        assertTrue("setupFailureKeys(" in reportStepFailedSource(), "the report sends these keys")
    }

    private fun keysSource(): String = File("$GRAPH/SetupFailureKeys.kt").readText()

    private fun setupSource(): String = File("$GRAPH/NativePhoneSetup.kt").readText()

    private fun reportStepFailedSource(): String =
        setupSource().substringAfter("private suspend fun reportStepFailed(").substringBefore("\n    }\n")

    private companion object {
        const val GRAPH = "src/main/kotlin/io/github/eslamasabry/opencode_mobile/graph"
    }
}
