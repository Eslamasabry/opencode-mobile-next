package io.github.eslamasabry.opencode_mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B-633: when Android's time limit calls `onTimeout`, a service has a few seconds to leave the foreground or Android
 * ends the whole app. The services of this module only run on a device, so this reads their source: the release and
 * the stop come first on the main thread, and everything that may wait (locks, disk, process trees) runs on a worker.
 */
class ForegroundTimeoutStopTest {
    private val native =
        generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile && File(it, "android/linux").isDirectory }
    private val main = File(native, "android/linux/src/main")

    private fun service(name: String) = File(main, "kotlin/io/github/eslamasabry/opencode_mobile/$name.kt").readText()

    private fun body(source: String, header: String): String {
        assertTrue("missing: $header", header in source)
        return source.substringAfter(header).substringBefore("\n    }\n")
    }

    private fun timeout(name: String) = body(service(name), "override fun onTimeout(startId: Int, fgsType: Int) {")

    private fun assertOrder(text: String, vararg parts: String) {
        val found = parts.map { text.indexOf(it) }
        assertTrue("every one of ${parts.toList()} is in the callback: $found", found.all { it >= 0 })
        assertEquals("the order is ${parts.toList()}", found.sorted(), found)
    }

    /** What runs on the main thread: the callback up to the worker it starts. */
    private fun onMain(text: String): String {
        assertTrue("the slow part runs on a worker", "Thread({" in text)
        return text.substringBefore("Thread({")
    }

    @Test
    fun `B-633 every foreground service in the manifest has a timeout stop under test`() {
        val manifest = File(main, "AndroidManifest.xml").readText()
        val services =
            manifest.split("<service").drop(1).map { it.substringBefore(">") }
                .filter { "foregroundServiceType" in it }
                .map { it.substringAfter("android:name=\"").substringBefore("\"").substringAfterLast('.') }
        assertEquals(listOf("BuiltinServerService", "SetupService"), services)
        services.forEach { timeout(it) }
    }

    @Test
    fun `B-633 the phone server leaves the foreground and stops before any teardown`() {
        val callback = timeout("BuiltinServerService")
        assertOrder(callback, "releaseStatus()", "stopSelf()", "Thread({", "stopRuntime(")
        val main = onMain(callback)
        for (slow in listOf("BuiltinLinux.get", "stopRuntime(", "cancelPendingRestore(", "requestServerStop(")) {
            assertFalse("$slow never runs on the main thread in the callback", slow in main)
        }
    }

    @Test
    fun `B-633 the phone server leaves the foreground even when its row cannot be redrawn`() {
        val release = body(service("BuiltinServerService"), "private fun releaseStatus() {")
        assertOrder(release, "StatusNotification.end(", "catch (_: Throwable)", "stopForeground(")
    }

    @Test
    fun `B-633 setup leaves the foreground and stops before any teardown`() {
        val callback = timeout("SetupService")
        assertOrder(callback, "stopForeground(STOP_FOREGROUND_REMOVE)", "stopSelf()", "Thread({")
        val main = onMain(callback)
        for (slow in listOf("BuiltinLinux.get", "revokeSetupWork(", "SetupRunner.get")) {
            assertFalse("$slow never runs on the main thread in the callback", slow in main)
        }
        assertOrder(callback.substringAfter("Thread({"), "revokeSetupWork()", ".cancel()")
    }

    /**
     * FGS-02: Android ignores stopSelf(startId) once a later start arrived, so a timed-out service kept running and
     * Android ended the app (ForegroundServiceDidNotStopInTime, 3.0.8 on Android 16). The timeout stop is plain.
     */
    private fun assertStopsUnconditionally(name: String) {
        val callback = timeout(name)
        assertTrue("$name stops with stopSelf() on the main thread", "stopSelf()" in onMain(callback))
        assertFalse("$name never ties its timeout stop to a start id", "stopSelf(startId)" in callback)
        assertFalse("$name never ties its timeout stop to a start id", "stopSelfResult(" in callback)
    }

    @Test
    fun `FGS-02-001 the phone server's timeout stops even after a later start`() =
        assertStopsUnconditionally("BuiltinServerService")

    @Test
    fun `FGS-02-002 setup's timeout stops even after a later start`() = assertStopsUnconditionally("SetupService")

    @Test
    fun `B-633 a timeout is never the person's Stop and the next open starts the phone server`() {
        val callback = timeout("BuiltinServerService")
        assertTrue("PhoneServerStopRecord.Cause.SystemTimeout" in callback)
        assertFalse("PhoneServerStopRecord.Cause.Person" in callback)
        val stopped = PhoneServerStopRecord.afterStop(before = false, PhoneServerStopRecord.Cause.SystemTimeout)
        assertFalse(stopped)
        assertTrue(
            PhoneServerStopRecord.openStartAdmitted(resumed = true, stoppedByPerson = stopped, generationCurrent = true)
        )
    }

    @Test
    fun `B-633 the words after a time limit carry no Android jargon`() {
        val files = File(main, "res").listFiles { dir -> dir.name.startsWith("values") }.orEmpty()
        val words =
            files.map { File(it, "strings.xml") }.filter { it.isFile }
                .flatMap { it.readLines() }.filter { "native_status_paused_android" in it }
        assertTrue("the paused words exist", words.isNotEmpty())
        for (jargon in listOf("dataSync", "onTimeout", "FGS", "foreground service", "shortService")) {
            assertTrue(jargon, words.none { it.contains(jargon, ignoreCase = true) })
        }
    }
}
