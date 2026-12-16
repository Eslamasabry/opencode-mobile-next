package io.github.eslamasabry.oc.android.background

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * B-633: Android's time limit on the live connection. The service shell lives in `:androidApp` and only runs on a
 * device, so its callback is read as source; the body it forwards to is run.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundTimeoutTest {
    private class MemoryFile : PauseReceiptFile {
        var saved = PauseReceipt(PauseReceipt.PHASE_RUNNING, at = AT)

        override fun phase(): String = saved.phase

        override fun reason(): String = saved.reason

        override fun at(): Long = saved.at

        override fun commit(receipt: PauseReceipt): Boolean {
            saved = receipt
            return true
        }

        override fun recordTaskRemoval(at: Long) = Unit
    }

    private object Facts : PauseSystemFacts {
        override fun now(): Long = AT

        override fun bootTime(): Long = 0L

        override fun backgroundRestricted(): Boolean = false

        override fun latestExit(): PauseExit? = null
    }

    /** A settings write that waits, as a slow phone's does. */
    private class SlowOptIn : LiveOptInStore {
        val written = CompletableDeferred<Unit>()

        override fun read(): Boolean = true

        override suspend fun write(value: Boolean): Boolean {
            written.await()
            return true
        }
    }

    private val native =
        generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile && File(it, "androidApp").isDirectory }
    private val shell =
        File(
                native,
                "androidApp/src/main/kotlin/io/github/eslamasabry/opencode_mobile/BackgroundConnectionService.kt",
            )
            .readText()

    private fun method(header: String): String {
        assertTrue(header in shell, "missing: $header")
        return shell.substringAfter(header).substringBefore("\n    }\n")
    }

    private val timeout = method("override fun onTimeout(startId: Int, fgsType: Int) {")

    @Test
    fun `B-633 a time limit counts as stopped while the pause is still being saved`() = runTest {
        val file = MemoryFile()
        val optIn = SlowOptIn()
        val signals = LiveServiceSignals().apply { active = true }
        val told = mutableListOf<PauseState?>()
        val body = LiveServiceBody(signals, PauseReceiptStore(file, Facts, optIn)) { _, pause -> told += pause }
        val saving = launch { body.onTimeout() }
        runCurrent()
        assertFalse(signals.active, "the stopped service is not reported as running during a slow save")
        assertEquals(PauseReason.TimeLimit.wire, file.saved.reason)
        assertTrue(told.isEmpty(), "the app is told once the pause is saved")
        optIn.written.complete(Unit)
        saving.join()
        assertEquals(PauseReason.TimeLimit, told.single()?.reason)
    }

    @Test
    fun `B-633 the live service stops before anything that may wait, fail or return`() {
        val stop = timeout.indexOf("stopSelf()")
        val release = timeout.indexOf("ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)")
        assertTrue(release in 0 until stop, "the foreground promise is given back, then the service stops")
        val after =
            listOf("BackgroundServiceEnd.", "backgroundHub", "replyWatch.", "launchOnMain", "serviceBody.onTimeout()")
        for (later in after) {
            val at = timeout.indexOf(later)
            assertTrue(at < 0 || at > stop, "$later comes after the stop")
        }
        // The only way out before the stop is the widget's own short limit.
        val early = timeout.substring(0, stop)
        assertEquals(1, Regex("""\breturn\b""").findAll(early).count())
        assertTrue("expireWidget()" in early)
    }

    @Test
    fun `B-633 a widget limit yields only to this service's own promise`() {
        val expire = method("private fun expireWidget() {")
        assertTrue("if (!holdsDataSync())" in expire, "a live signal alone never called startForeground here")
        assertFalse("hasLiveOwner()" in expire)
        assertTrue("ServiceCompat.STOP_FOREGROUND_REMOVE" in expire)
        assertTrue("stopSelf()" in expire, "FGS-02: a start-id stop is ignored after a later start")
    }

    @Test
    fun `B-633 both timeout callbacks exist because the manifest declares both limits`() {
        val manifest = File(native, "androidApp/src/main/AndroidManifest.xml").readText()
        val services =
            manifest.split("<service").drop(1).map { it.substringBefore(">") }
                .filter { "foregroundServiceType" in it }
        assertEquals(1, services.size)
        assertTrue("android:name=\".BackgroundConnectionService\"" in services.single())
        assertTrue("dataSync|shortService" in services.single())
        assertTrue("override fun onTimeout(startId: Int) {" in shell)
    }

    @Test
    fun `B-633 the words for a time limit carry no Android jargon`() {
        val res = File(native, "android/background/src/main/res").listFiles().orEmpty()
        val words =
            res.map { File(it, "strings_background.xml") }.filter { it.isFile }
                .flatMap { it.readLines() }.filter { "background_pause_time_limit" in it }
        assertTrue(words.isNotEmpty())
        for (jargon in listOf("dataSync", "onTimeout", "FGS", "shortService")) {
            assertTrue(words.none { it.contains(jargon, ignoreCase = true) }, jargon)
        }
    }
}
