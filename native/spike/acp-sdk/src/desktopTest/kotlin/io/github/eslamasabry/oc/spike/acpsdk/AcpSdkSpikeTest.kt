package io.github.eslamasabry.oc.spike.acpsdk

import kotlin.test.Test
import kotlin.test.assertContains

class AcpSdkSpikeTest {
    @Test
    fun `ACP SDK 0_35_0 model and client resolve on the desktop JVM`() {
        val components = System.getProperty("acp.spike.components").orEmpty().split(',')
        assertContains(components, "acp-model:0.35.0", "ACP model missing from the desktop runtime")
        assertContains(components, "acp-ktor-client:0.35.0", "ACP client missing from the desktop runtime")
    }
}
