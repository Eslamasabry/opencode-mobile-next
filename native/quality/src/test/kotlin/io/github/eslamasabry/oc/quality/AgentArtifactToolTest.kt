package io.github.eslamasabry.oc.quality

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * AGENTS-07: runs the offline Python tests of `native/tools/agent-pins/agent_artifact.py` (the tool that measures an
 * agent download for its pin) so the quality scan and CI prove them. The tests build small synthetic archives and read
 * them through file:// URLs: no network, nothing extracted or executed.
 */
class AgentArtifactToolTest {
    private val nativeRoot = File(System.getProperty("oc.root"))
    private val testsDir = File(nativeRoot, "tools/agent-pins")

    @Test
    fun `B-SEC-002 agent artifact tool measures every installed file and refuses archives like the installer`() {
        assertTrue(File(testsDir, "test_agent_artifact.py").isFile, "missing tools/agent-pins/test_agent_artifact.py")
        val log = Files.createTempFile("agent-artifact-tests", ".log").toFile()
        try {
            val process = ProcessBuilder(
                "python3", "-I", "-m", "unittest", "discover", "-s", testsDir.absolutePath,
                "-p", "test_agent_artifact.py", "-v",
            ).directory(nativeRoot).redirectErrorStream(true).redirectOutput(log).start()
            val finished = process.waitFor(300, TimeUnit.SECONDS)
            if (!finished) process.destroyForcibly()
            val output = log.readText()
            assertTrue(finished, "the Python tests did not finish in 300 s:\n$output")
            assertEquals(0, process.exitValue(), "the agent_artifact.py tests failed:\n$output")
            val ran = Regex("""Ran (\d+) tests?""").find(output)?.groupValues?.get(1)?.toInt() ?: 0
            assertTrue(ran >= 20, "expected the agent_artifact.py tests to run, ran $ran:\n$output")
        } finally {
            log.delete()
        }
    }
}
