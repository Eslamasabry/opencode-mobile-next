package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import io.github.eslamasabry.opencode_mobile.PhoneEngineGate
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Duration
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * Issue #192: after a phone restart the protection marker makes every child the app starts confined. Check Engine
 * must clear the app's own confined children the engine replaces, as a phone restart would, and keep a person's
 * work (a kept service, admitted agent work) blocking.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PhoneEngineStartBlockerTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Test
    fun `TEAM-02-001 a confined child the app started for setup is stopped before the engine gate`() {
        val linux = protectedLinux()
        val setupChild = FakeProcess()
        track(linux, setupChild)

        val error = attemptStart(linux)

        assertFalse(
            setupChild.isAlive,
            "the app's own confined setup child must be stopped before the gate (start ended with ${name(error)})",
        )
        assertFalse(setupChild in processes(linux), "a stopped child is no longer tracked")
    }

    @Test
    fun `TEAM-02-002 a kept service other than the engine is not stopped and still blocks the start`() {
        val linux = protectedLinux()
        val kept = FakeProcess()
        track(linux, kept)
        keepAsService(linux, "notes-web", kept)

        val error = attemptStart(linux)

        assertTrue(kept.isAlive, "a person's kept service is never stopped by Check Engine")
        assertEquals(0, kept.destroyed, "a person's kept service gets no stop signal")
        assertNotNull(error, "a live kept service still keeps the engine from starting")
    }

    @Test
    fun `TEAM-02-003 a child with admitted agent work is not stopped and still blocks the start`() {
        val linux = protectedLinux()
        val work = FakeProcess()
        track(linux, work)
        admitWork(linux, work)

        val error = attemptStart(linux)

        assertTrue(work.isAlive, "an agent at work is never stopped by Check Engine")
        assertEquals(0, work.destroyed, "an agent at work gets no stop signal")
        assertNotNull(error, "admitted agent work still keeps the engine from starting")
    }

    @Test
    fun `TEAM-02-004 a person's work keeps its blocker word and only own replaced children are chosen`() {
        val children = listOf("setup", "kept", "work", "unconfined", "ended")
        val chosen =
            PhoneEngineGate.replacedToStop(
                children,
                { it != "ended" },
                { it != "unconfined" },
                { it == "kept" },
                { it == "work" },
            )
        assertEquals(listOf("setup"), chosen)

        // What is left after the stop: a kept service's child or an agent at work still reads "process".
        val left = children.filter { it != "ended" && it !in chosen && it != "unconfined" }
        assertEquals(listOf("kept", "work"), left)
        assertEquals("process", blocker(liveChild = left.isNotEmpty(), liveService = true))
        // A live terminal session still reads "terminal"; a server still running reads "server".
        assertEquals("terminal", blocker(liveTerminal = true))
        assertEquals("server", blocker(server = true, liveChild = true, liveTerminal = true))
        assertEquals("service", blocker(liveService = true, liveTerminal = true))
        assertNull(blocker())
    }

    @Test
    fun `TEAM-02-005 a blocker word names a kind only, never a pid, path or argument`() {
        val words =
            listOf(
                    blocker(server = true),
                    blocker(liveChild = true),
                    blocker(liveService = true),
                    blocker(liveTerminal = true),
                )
                .map { assertNotNull(it) }
        assertEquals(listOf("server", "process", "service", "terminal"), words)
        assertTrue(words.all { Regex("^[a-z_]+$").matches(it) })
    }

    private fun blocker(
        server: Boolean = false,
        liveChild: Boolean = false,
        liveService: Boolean = false,
        liveTerminal: Boolean = false,
    ): String? = PhoneEngineGate.ownBlocker({ server }, { liveChild }, { liveService }, { liveTerminal })

    /** The phone after a restart: the protection marker is on disk, so every new child is recorded confined. */
    private fun protectedLinux(): BuiltinLinux {
        File(app.filesDir, "oc.teamEngine.protection-required").apply {
            parentFile?.mkdirs()
            writeText("required-proot-v1")
        }
        return BuiltinLinux(app).also { assertTrue(it.prootIsConfined) }
    }

    private fun track(linux: BuiltinLinux, child: Process) {
        processes(linux).add(child)
        field<IdentityHashMap<Process, Boolean>>(linux, "processConfinement")[child] = linux.prootIsConfined
    }

    private fun keepAsService(linux: BuiltinLinux, name: String, child: Process) {
        val type = Class.forName("io.github.eslamasabry.opencode_mobile.BuiltinLinux\$Service")
        val service =
            type
                .getDeclaredConstructor(
                    Process::class.java,
                    Integer::class.java,
                    String::class.java,
                    String::class.java,
                )
                .apply { isAccessible = true }
                .newInstance(child, null, null, null)
        field<MutableMap<String, Any>>(linux, "services")[name] = service
    }

    private fun admitWork(linux: BuiltinLinux, child: Process) {
        field<IdentityHashMap<Process, Long>>(linux, "agentWorkAdmissions")[child] = 7L
    }

    private fun processes(linux: BuiltinLinux): MutableList<Process> = field(linux, "processes")

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(linux: BuiltinLinux, name: String): T =
        BuiltinLinux::class.java.getDeclaredField(name).apply { isAccessible = true }.get(linux) as T

    /**
     * Runs Check Engine's start on a worker. The gate's bounded wait reads the Robolectric clock, which only moves
     * when told, so this moves it until the start has ended, whichever way.
     */
    private fun attemptStart(linux: BuiltinLinux): Throwable? {
        var error: Throwable? = null
        val worker =
            Thread {
                    error = runCatching { linux.startPhoneEngine("team02", 4098, null) }.exceptionOrNull()
                }
                .apply {
                    isDaemon = true
                    start()
                }
        repeat(START_ROUNDS) {
            if (!worker.isAlive) return error
            ShadowSystemClock.advanceBy(Duration.ofMillis(500))
            worker.join(100)
        }
        assertFalse(worker.isAlive, "Check Engine's start must end within its bounded wait")
        return error
    }

    private fun name(error: Throwable?): String = error?.javaClass?.simpleName ?: "no error"

    private class FakeProcess : Process() {
        @Volatile private var alive = true
        @Volatile var destroyed = 0

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int = 0

        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = !alive

        override fun exitValue(): Int = 0

        override fun destroy() {
            destroyed++
            alive = false
        }

        override fun destroyForcibly(): Process = also { destroy() }

        override fun isAlive(): Boolean = alive
    }

    private companion object {
        const val START_ROUNDS = 200
    }
}
