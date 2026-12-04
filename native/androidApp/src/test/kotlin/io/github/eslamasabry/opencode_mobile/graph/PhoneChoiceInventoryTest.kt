package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import kotlin.test.Test
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneChoiceInventoryTest {
    @Test
    fun `B-DL-431 preempted agent versions cannot publish an incomplete inventory`() = runTest {
        val app = RuntimeEnvironment.getApplication()
        val phones = groupedUpdateAuto(app).updateField<AppPhoneAgents>("phones")
        val lane = phones.updateField<PhoneReadLane>("lane")
        val release = CompletableDeferred<Unit>()
        val first = async { lane.step { release.await() } }
        runCurrent()
        val reading = async { PhoneChoiceInventory(app, phones).read() }
        runCurrent()
        val next = async { lane.step { Unit } }
        runCurrent()
        release.complete(Unit)
        first.await()
        next.await()

        assertNull(reading.await())
    }
}
