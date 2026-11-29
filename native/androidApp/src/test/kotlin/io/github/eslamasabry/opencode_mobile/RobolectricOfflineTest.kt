package io.github.eslamasabry.opencode_mobile

import android.app.Application
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * B-CI-343: Robolectric fetched its jar from Maven Central as a test class started, and a failed fetch failed an
 * unrelated class on CI. Each SDK the app's unit tests use must start offline, from the folder Gradle fills.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32, 35], application = Application::class)
class RobolectricOfflineTest {
    @Test
    fun `B-CI-343 app unit tests start Robolectric offline from the fixed jar folder`() {
        val jar = javaClass.classLoader?.getResource("android/os/Build.class")?.path.orEmpty()
            .substringBefore("!").substringAfterLast('/')
        assertEquals("robolectric.offline (on $jar)", "true", System.getProperty("robolectric.offline"))
        val dir = checkNotNull(System.getProperty("robolectric.dependency.dir")) { "no robolectric.dependency.dir" }
        assertTrue("no jar folder $dir", File(dir).isDirectory)
    }
}
