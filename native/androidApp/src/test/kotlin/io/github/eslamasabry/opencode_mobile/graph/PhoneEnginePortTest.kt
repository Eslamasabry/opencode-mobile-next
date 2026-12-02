package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import android.content.Context
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import java.io.File
import java.lang.reflect.InvocationTargetException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * B-TEAM-171: the AI Team on this phone never started on the installed app. Its phone server owns 4098, the set-up
 * asks for 4098 too, and the engine refused the match although it always takes a port Android picks.
 *
 * The real engine start runs here. A host has no packaged engine, so a start that got past its port check stops at
 * `engine_not_packaged`, before any key, proof or process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PhoneEnginePortTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    /** The process-wide Linux; another test's one in this process would answer with its own port. */
    private val shared = BuiltinLinux::class.java.getDeclaredField("instance").apply { isAccessible = true }
    private var before: Any? = null

    @BeforeTest
    fun ownLinux() {
        before = shared.get(null)
        shared.set(null, null)
        app.applicationInfo.nativeLibraryDir = File(app.filesDir, "no-engine").apply { mkdirs() }.path
    }

    @AfterTest
    fun giveBack() {
        BuiltinLinux.configureDefaultPort(NO_PORT)
        shared.set(null, before)
    }

    @Test
    fun `B-TEAM-171 the engine starts on the installed app whose phone server owns 4098`() {
        serverOn(INSTALLED)
        assertEquals("engine_not_packaged", startFailure(INSTALLED))
    }

    @Test
    fun `B-TEAM-171 the engine's port may match any port the phone server moved to`() {
        for (port in listOf(INSTALLED, 4100, 4101, 4102, 4199)) {
            serverOn(port)
            assertEquals("engine_not_packaged", startFailure(INSTALLED), "asked 4098, server on $port")
            assertEquals("engine_not_packaged", startFailure(port), "asked $port, server on $port")
        }
    }

    @Test
    fun `B-TEAM-171 a port outside 1024 to 65535 is still refused`() {
        serverOn(INSTALLED)
        for (port in listOf(0, 80, 1023, 65536, -1)) {
            assertEquals("invalid_port", startFailure(port), "port $port")
        }
        for (port in listOf(1024, 65535)) {
            assertEquals("engine_not_packaged", startFailure(port), "port $port")
        }
    }

    @Test
    fun `B-TEAM-171 the profile is still checked before the port`() {
        serverOn(INSTALLED)
        assertEquals("invalid_profile", startFailure(INSTALLED, profile = "../other"))
    }

    private fun serverOn(port: Int) {
        BuiltinLinux.configureDefaultPort(port)
        assertEquals(port, BuiltinLinux.get(app).selectedServerPort)
    }

    /** The code a real start fails with. The engine class is internal to `:android:linux`, so it is reached by name. */
    private fun startFailure(port: Int, profile: String = "phone"): String? {
        val type = Class.forName("io.github.eslamasabry.opencode_mobile.PhoneEngineNative")
        val engine = type.getDeclaredConstructor(Context::class.java).newInstance(app)
        val start = type.declaredMethods.single { it.name == "start" }
        val noProof: (File) -> Any? = { null }
        val thrown =
            assertFailsWith<InvocationTargetException> {
                start.invoke(engine, profile, port, false, "boundary_unverified", noProof)
            }
        return BuiltinLinux.get(app).phoneEngineFailureCode(thrown.targetException)
    }

    private companion object {
        /** The installed app's phone server port, and the port the set-up asks the engine for. */
        const val INSTALLED = 4098

        /** Not a phone server port: the build's own setting reads as unset again. */
        const val NO_PORT = 0
    }
}
