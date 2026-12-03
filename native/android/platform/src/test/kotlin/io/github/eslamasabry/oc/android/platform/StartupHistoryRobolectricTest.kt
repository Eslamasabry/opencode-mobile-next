package io.github.eslamasabry.oc.android.platform

import android.app.Application
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S2-FIELD Android bindings over Robolectric: the start history and the trace switch. Kept from the old
 * FieldFrameStatsRobolectricTest when the unwired FieldFrameStats was removed; these never touched it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StartupHistoryRobolectricTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    private val clock = object : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(1_800_000_000_000L)
    }

    @Test
    fun `WP-13_4 FIELD Android 15 reads the system start history without throwing`() = runTest {
        val source = AndroidStartInfoSource(app)
        assertTrue(source.supported)
        val history = StartupHistory(source, clock, StandardTestDispatcher(testScheduler))
        history.start()
        assertTrue(history.refresh().supported)
        history.close()
    }

    @Test
    @Config(sdk = [26])
    fun `WP-13_4 FIELD below Android 15 there is no start history`() = runTest {
        val source = AndroidStartInfoSource(app)
        assertFalse(source.supported)
        assertTrue(source.history(8).isEmpty())
        val history = StartupHistory(source, clock, StandardTestDispatcher(testScheduler))
        assertEquals(StartupSummary.Unsupported, history.refresh())
    }

    @Test
    fun `WP-13_4 FIELD below Android 16 there is no trace switch`() = runTest {
        val system = AndroidTraceSystem(app)
        assertFalse(system.supported)
        assertNull(system.traceDir)
        assertFalse(system.setTriggers(true))
        assertEquals(TraceState.Off, TraceRecorder(system, StandardTestDispatcher(testScheduler)).state.value)
    }
}
