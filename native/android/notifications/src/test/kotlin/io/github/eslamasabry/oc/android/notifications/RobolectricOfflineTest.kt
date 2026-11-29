package io.github.eslamasabry.oc.android.notifications

import android.app.Application
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B-CI-343: CI run 46219463001 failed NumberDigitsTest > classMethod while Robolectric downloaded its jar. Each SDK
 * this module's tests use must start offline, from the one folder Gradle fills before the tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35, 36], application = Application::class)
class RobolectricOfflineTest {
    @Test
    fun `B-CI-343 notifications tests start Robolectric offline from the fixed jar folder`() {
        val jar = javaClass.classLoader?.getResource("android/os/Build.class")?.path.orEmpty()
            .substringBefore("!").substringAfterLast('/')
        assertEquals("robolectric.offline (on $jar)", "true", System.getProperty("robolectric.offline"))
        val dir = checkNotNull(System.getProperty("robolectric.dependency.dir")) { "no robolectric.dependency.dir" }
        assertTrue("no jar folder $dir", File(dir).isDirectory)
    }
}
