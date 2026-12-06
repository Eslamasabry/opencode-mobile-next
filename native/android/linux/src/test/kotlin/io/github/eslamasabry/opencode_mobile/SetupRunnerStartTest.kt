package io.github.eslamasabry.opencode_mobile

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SetupRunnerStartTest {
    private fun spec(id: String) =
        SetupRunner.Spec(
            id = id,
            script = null,
            native = false,
            step = false,
            weight = 10.0,
            skipped = false,
            version = null,
            stage = null,
            labels = emptyMap(),
            data = emptyMap(),
        )

    private val texts =
        SetupRunner.Texts(
            channel = "Phone setup",
            title = "Setting up OpenCode",
            progress = "{percent}%",
            done = "Done",
            stopped = "Stopped",
        )

    @Test
    fun `B-SETUP-JOIN-005 start with another job id while running does not throw and starts no second worker`() {
        val dir = Files.createTempDirectory("setup-runner-join-test").toFile()
        val release = CountDownLatch(1)
        val started = CountDownLatch(1)
        val launches = AtomicInteger(0)
        val workers = mutableListOf<Thread>()
        var now = 1_000L
        val runner =
            SetupRunner.forTest(home = dir, clock = { now }) { _, _ ->
                launches.incrementAndGet()
                Thread(
                    {
                        started.countDown()
                        release.await(10, TimeUnit.SECONDS)
                    },
                    "test-setup-worker-${launches.get()}",
                ).apply {
                    start()
                    workers += this
                }
            }
        try {
            runner.start("job-1", listOf(spec("opencode")), JSONObject().put("run", "first"), texts)
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertTrue(runner.running)
            assertEquals(1, launches.get())

            // Same job id while running remains a no-op.
            runner.start("job-1", listOf(spec("opencode")), JSONObject().put("run", "dup"), texts)
            assertEquals(1, launches.get())

            // Different job id while running joins the live job: no throw, no second worker, job unchanged.
            now = 2_000L
            runner.start("job-2", listOf(spec("node")), JSONObject().put("run", "second"), texts)
            assertEquals(1, launches.get())
            assertTrue(runner.running)
            val rawStatus = runner.status()
            assertNotNull(rawStatus)
            val snapshot = JSONObject(rawStatus!!)
            assertEquals("job-1", snapshot.getString("jobId"))
            assertEquals("running", snapshot.getString("state"))
            assertEquals("first", snapshot.getJSONObject("params").getString("run"))
            assertTrue(snapshot.getJSONObject("components").has("opencode"))
            assertFalse(snapshot.getJSONObject("components").has("node"))
        } finally {
            release.countDown()
            workers.forEach { it.join(5_000) }
            dir.deleteRecursively()
        }
    }

    @Test
    fun `B-SETUP-JOIN-005 a start after a worker finishes starts a new job as before`() {
        val dir = Files.createTempDirectory("setup-runner-new-test").toFile()
        val launches = AtomicInteger(0)
        var now = 1_000L
        val runner =
            SetupRunner.forTest(home = dir, clock = { now }) { _, _ ->
                launches.incrementAndGet()
                Thread({}, "test-setup-finished-${launches.get()}").apply {
                    start()
                    join(5_000)
                }
            }
        try {
            runner.start("job-1", listOf(spec("opencode")), JSONObject().put("run", "first"), texts)
            assertFalse(runner.running)
            now = 2_000L
            runner.start("job-2", listOf(spec("node")), JSONObject().put("run", "second"), texts)
            assertEquals(2, launches.get())
            val rawStatus = runner.status()
            assertNotNull(rawStatus)
            val snapshot = JSONObject(rawStatus!!)
            assertEquals("job-2", snapshot.getString("jobId"))
            assertEquals("second", snapshot.getJSONObject("params").getString("run"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
