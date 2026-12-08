package io.github.eslamasabry.oc.engine.linuxsetup

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Ports of setup_engine_test.dart (trace, start errors) and setup_inventory_test.dart. */
class SetupEngineTest {
    private val host = FakeSetupHost()
    private val tools = SetupToolsChanged()
    private val trace = RecordingTrace()

    private val inventoryComponents =
        listOf(
            SetupComponent(id = "python", checkScript = "python3 --version"),
            SetupComponent(id = "aiteam", checkScript = "test -f /opt/ai-team/installed"),
            SetupComponent(id = "opencode", checkScript = "opencode --version", required = true),
        )

    private fun TestScope.inventoryEngine() =
        SetupEngine(host, FixedClock(), backgroundScope, tools, components = { inventoryComponents })

    private fun TestScope.engine(
        components: (Map<String, Map<String, String>>) -> List<SetupComponent> = { setupComponentRegistry(params = it) },
        log: (() -> String) -> Unit = {},
        clock: FixedClock = FixedClock(),
    ) = SetupEngine(host, clock, backgroundScope, tools, components = components, trace = trace, log = log)

    /** setup.json with one python row, in the shape the runner writes. */
    private fun record(jobId: String, state: String): String =
        """{"jobId":"$jobId","state":"$state","current":"python","order":["python"],""" +
            """"components":{"python":{"state":"$state"}}}"""

    // ---- B-LINUX-218: a second start joins the setup already running ----------------------------------------------

    @Test
    fun `B-LINUX-218 a second start joins the first, restore waits, and both see one job to its end`() = runTest {
        val clock = FixedClock()
        val engine = engine(clock = clock)
        host.holdFirstProbe = CompletableDeferred()
        val first = async { engine.run(setOf("python")) }
        runCurrent()
        val firstId = engine.progress.value.jobId
        clock.now += 5.seconds
        val second = async { engine.run(setOf("python")) }
        runCurrent()
        engine.restore()
        assertEquals(SetupState.Running, engine.progress.value.state)
        assertEquals(firstId, engine.progress.value.jobId)
        host.holdFirstProbe!!.complete(Unit)
        assertNull(first.await())
        assertNull(second.await())
        assertEquals(1, host.started.size, "exactly one job is handed to the phone")
        val handed = host.started.single().first
        assertEquals(handed, engine.progress.value.jobId)
        host.job = record(handed, "done")
        engine.restore()
        assertEquals(SetupState.Done, engine.progress.value.state)
        assertEquals(handed, engine.progress.value.jobId)
    }

    @Test
    fun `B-LINUX-218 a refused hand-over while a job runs shows that job running, not failed`() = runTest {
        val engine = engine()
        host.startAnswer = {
            job = record("other", "running")
            HostReply.Refused("IllegalStateException")
        }
        assertNull(engine.run(setOf("python")))
        val progress = engine.progress.value
        assertEquals(SetupState.Running, progress.state)
        assertEquals("other", progress.jobId)
        assertNull(progress.error)
    }

    @Test
    fun `B-LINUX-218 a refused start with nothing running says what to do, never the host's word`() = runTest {
        val engine = engine()
        host.startAnswer = { HostReply.Refused("IllegalStateException") }
        engine.run(setOf("python"))
        val progress = engine.progress.value
        assertEquals(SetupState.Failed, progress.state)
        val error = assertIs<SetupProblem.StartFailed>(progress.error)
        assertEquals("The phone setup could not start. Try again.", error.details)
        assertFalse(SetupJourney.details(progress)?.text.orEmpty().contains("IllegalStateException"))
    }

    @Test
    fun `B-LINUX-218 an unreadable setup state says what to do, never its code word`() = runTest {
        val faults = listOf<FakeSetupHost.() -> Unit>(
            { job = "{unreadable" },
            { statusRefusal = HostReply.Refused("IllegalStateException") },
        )
        for (fault in faults) {
            val engine = SetupEngine(FakeSetupHost().apply(fault), FixedClock(), backgroundScope, tools)
            engine.run(setOf("python"))
            val error = assertIs<SetupProblem.StartFailed>(engine.progress.value.error)
            assertEquals("The phone could not read the setup's state. Try again.", error.details)
            assertFalse(SetupJourney.details(engine.progress.value)?.text.orEmpty().contains("setup_status_invalid"))
        }
    }

    // ---- B-LINUX-206 / B-LINUX-207: the shared inventory -----------------------------------------------------------

    @Test
    fun `B-LINUX-206 concurrent inventory consumers share one Linux check`() = runTest {
        val engine = inventoryEngine()
        host.holdFirstProbe = CompletableDeferred()
        val reads = List(3) { async { engine.installedOptional() } }
        runCurrent()
        assertEquals(1, host.scripts.size)
        host.holdFirstProbe!!.complete(Unit)
        for (inventory in reads.awaitAll()) assertEquals(SetupInventory.Known(setOf("python", "aiteam")), inventory)
    }

    @Test
    fun `B-LINUX-206 a later inventory read checks the phone again`() = runTest {
        val engine = inventoryEngine()
        assertEquals(SetupInventory.Known(setOf("python", "aiteam")), engine.installedOptional())
        host.tools = setOf("python")
        assertEquals(SetupInventory.Known(setOf("python")), engine.installedOptional())
        assertEquals(2, host.scripts.size)
    }

    @Test
    fun `B-LINUX-206 removal notification refreshes every inventory consumer`() = runTest {
        val engine = inventoryEngine()
        assertEquals(SetupInventory.Known(setOf("python", "aiteam")), engine.installedOptional())
        host.tools = setOf("python")
        tools.bump()
        val reads = List(3) { async { engine.installedOptional() } }.awaitAll()
        for (inventory in reads) assertEquals(SetupInventory.Known(setOf("python")), inventory)
        assertEquals(2, host.scripts.size)
    }

    @Test
    fun `B-LINUX-206 a tools change discards an earlier in-flight inventory`() = runTest {
        val engine = inventoryEngine()
        host.tools = setOf("python")
        host.holdFirstProbe = CompletableDeferred()
        val beforeInstall = async { engine.installedOptional() }
        runCurrent()
        assertEquals(1, host.scripts.size)
        host.tools = setOf("python", "aiteam")
        tools.bump()
        val afterInstall = async { engine.installedOptional() }
        runCurrent()
        host.holdFirstProbe!!.complete(Unit)
        assertEquals(SetupInventory.Known(setOf("python", "aiteam")), beforeInstall.await())
        assertEquals(SetupInventory.Known(setOf("python", "aiteam")), afterInstall.await())
        assertEquals(2, host.scripts.size)
    }

    @Test
    fun `B-LINUX-207 a busy Linux probe is unknown, not an empty inventory`() = runTest {
        val engine = inventoryEngine()
        host.runRefusal = HostReply.Refused("Another phone task is running. Wait a moment and try again.")
        assertEquals(SetupInventory.Unknown, engine.installedOptional())
        host.runRefusal = null
        assertEquals(SetupInventory.Known(setOf("python", "aiteam")), engine.installedOptional())
        assertEquals(2, host.scripts.size)
    }

    @Test
    fun `B-LINUX-207 a failed refresh cannot report prior tools as removed`() = runTest {
        val engine = inventoryEngine()
        assertEquals(SetupInventory.Known(setOf("python", "aiteam")), engine.installedOptional())
        tools.bump()
        host.runRefusal = HostReply.Refused("The check could not finish.")
        assertEquals(SetupInventory.Unknown, engine.installedOptional())
        host.runRefusal = null
        assertEquals(SetupInventory.Known(setOf("python", "aiteam")), engine.installedOptional())
    }

    @Test
    fun `B-LINUX-207 an incomplete check is unknown, not absence`() = runTest {
        for (result in listOf(
            SetupRunResult(-1, ""),
            SetupRunResult(0, "::oc-check-begin python\n1.0\n::oc-check-end python 0\n"),
        )) {
            val engine = inventoryEngine()
            host.runResult = result
            assertEquals(SetupInventory.Unknown, engine.installedOptional())
            host.runResult = null
            assertEquals(SetupInventory.Known(setOf("python", "aiteam")), engine.installedOptional())
        }
    }

    @Test
    fun `B-LINUX-207 a missing Linux rootfs is an authoritative empty inventory`() = runTest {
        val engine = inventoryEngine()
        host.installed = false
        assertEquals(SetupInventory.Known(emptySet()), engine.installedOptional())
        assertTrue(host.scripts.isEmpty())
    }

    @Test
    fun `B-LINUX-207 a runtime switch job does not erase Python or AI Team`() = runTest {
        val engine = inventoryEngine()
        assertEquals(SetupInventory.Known(setOf("python", "aiteam")), engine.installedOptional())
        host.job = """{"jobId":"switch-to-older","state":"running","current":"opencode","order":["opencode"],
            "components":{"opencode":{"state":"running"}}}"""
        engine.restore()
        assertEquals(SetupState.Running, engine.progress.value.state)
        assertEquals(listOf("opencode"), engine.progress.value.components.map { it.id })
        assertEquals(SetupInventory.Known(setOf("python", "aiteam")), engine.installedOptional())
        host.job = """{"jobId":"switch-to-older","state":"done","current":"opencode","order":["opencode"],
            "components":{"opencode":{"state":"done"}}}"""
        engine.restore()
        assertEquals(SetupInventory.Known(setOf("python", "aiteam")), engine.installedOptional())
    }

    // ---- B-LINUX-204: trace ---------------------------------------------------------------------------------------

    @Test
    fun `B-LINUX-204 each finished component is a span timed by the runner's clock, recorded once`() = runTest {
        val engine = engine()
        host.job = RECORDED_INTERRUPTED
        engine.restore()
        engine.restore()
        val components = trace.spans.filter { it.name == "setup.component" }
        assertEquals(
            mapOf("linux" to 8451L, "essentials" to 28963L, "python" to 16683L),
            components.associate { it.attrs.getValue("id") to it.millis },
        )
        val job = trace.spans.single { it.name == "setup.job" }
        assertEquals(55783L, job.millis)
        assertEquals("interrupted", job.attrs["state"])
        assertTrue(job.failed)
    }

    @Test
    fun `B-LINUX-204 the checks are one span`() = runTest {
        val engine = engine()
        engine.run(setOf("python"))
        val check = trace.spans.single { it.name == "setup.check" }
        assertEquals("6", check.attrs["components"])
        assertEquals(1, host.started.size)
    }

    // ---- B-SEC-166: start diagnostics -----------------------------------------------------------------------------

    @Test
    fun `B-SEC-166 unexpected setup start diagnostics redact credentials`() = runTest {
        val printed = mutableListOf<String>()
        val engine =
            engine(
                components = { error("setup failed password=synthetic-private-value") },
                log = { printed.add(it()) },
            )
        assertNull(engine.run(emptySet()))
        assertTrue(printed.joinToString("\n").contains("setup: start failed"))
        assertFalse(printed.joinToString("\n").contains("synthetic-private-value"))
        assertEquals(SetupState.Failed, engine.progress.value.state)
        val error = assertIs<SetupProblem.StartFailed>(engine.progress.value.error)
        assertFalse(error.details.contains("synthetic-private-value"))
        assertTrue(host.started.isEmpty())
    }

    // ---- B-SEC-170: setup params ----------------------------------------------------------------------------------

    @Test
    fun `B-SEC-170 legacy runtime and version requests normalize to supported OC2`() {
        val params = effectiveJobParams(mapOf("opencode" to mapOf("runtime" to "opencode1", "version" to "1.19.0")), null)
        assertEquals(mapOf("runtime" to "opencode2"), params["opencode"])
    }
}
