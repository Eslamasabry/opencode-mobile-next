package io.github.eslamasabry.oc.engine.runtime.server

import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class OpenCodeAutoUpdateTest {
    @Test
    fun `B-LINUX-079 mobile consent starts the pinned update and is spent only when it starts`() = runTest {
        var consent = true
        var spent = 0
        var admit = false
        var starts = 0
        val hostType = OpenCodeHostFacts::class.java
        // The proxy lets the regression run against the original host contract in the test-only commit.
        val host = hostType.cast(Proxy.newProxyInstance(hostType.classLoader, arrayOf(hostType)) { _, method, _ ->
            when (method.name) {
                "getUpdateAllowed", "getMetered" -> true
                "getMeteredYes" -> consent
                "spendMeteredYes" -> Unit.also {
                    consent = false
                    spent++
                }
                "refresh" -> Unit
                "getInstalledVersion" -> "2.1.1"
                "getPinnedVersion" -> "2.2.0"
                "getRuntime" -> "openCode2"
                "getSwitchPending", "getInstallProblem" -> false
                else -> error("Unexpected host call: ${method.name}")
            }
        })
        val jobs = object : OpenCodeUpdateJobs {
            override val running = false
            override val failed = false
            override suspend fun updateOpenCode(runtime: String): Boolean {
                starts++
                return admit
            }
        }

        val updater = OpenCodeAutoUpdater(host, jobs) { false }
        updater.changed()
        assertEquals(1, starts)
        assertTrue(consent)
        assertEquals(0, spent)

        admit = true
        updater.changed()
        assertEquals(2, starts)
        assertEquals(1, spent)
        assertFalse(consent)
        assertFalse(updater.waitingForUnmetered.value)
    }
}
