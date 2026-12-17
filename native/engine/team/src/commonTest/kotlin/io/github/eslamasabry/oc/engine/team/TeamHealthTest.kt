package io.github.eslamasabry.oc.engine.team

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TeamHealthTest {
    /** The engine's `/v1/health` with its boundary proven and its OpenCode 2 check failed. */
    private fun unverified(vararg pairs: Pair<String, Any?>): Map<String, Any?> =
        linkedMapOf<String, Any?>(
            "schemaVersion" to 1,
            "profileId" to "p",
            "engineVersion" to "0.1.0",
            "boundaryTier" to "proot",
            "capabilities" to
                mapOf("execution" to true, "boundary" to true, "oc2" to true, "oc2Verified" to false),
            "commandActions" to listOf("createProject"),
        ).apply { putAll(pairs) }

    private fun protocolError(code: Any?): Pair<String, Any?> =
        "protocol" to mapOf("capabilities" to mapOf("execution" to true, "oc2" to true), "error" to code)

    private fun parse(vararg pairs: Pair<String, Any?>): TeamHealth = TeamHealth.parse(unverified(*pairs), "p")!!

    @Test
    fun `TEAM-07-004 health keeps the engine's readiness code and the unverified log names it`() {
        val version =
            parse(protocolError("unsupported_server_version"), "readinessReason" to "unsupported_server_version")
        assertTrue(version.boundary)
        assertFalse(version.protocolVerified)
        assertEquals("unsupported_server_version", version.readinessCode)
        assertEquals("protocolUnverified code=unsupported_server_version", version.protocolUnverifiedLog)

        // The protocol's own error names the cause even when the summary is the generic word.
        assertEquals("openapi_unconfirmed", parse(protocolError("openapi_unconfirmed")).readinessCode)
        // Without a protocol error, the engine's readiness reason is kept.
        assertEquals("protocolUnverified", parse("readinessReason" to "protocolUnverified").readinessCode)

        // Only a fixed safe word is kept: free text, addresses, numbers or other shapes never are.
        val leaky =
            parse(
                protocolError("connect 127.0.0.1:4098 failed: connection refused"),
                "readinessReason" to "see http://127.0.0.1:4098/api/info",
            )
        assertEquals("", leaky.readinessCode)
        assertEquals("protocolUnverified code=unknown", leaky.protocolUnverifiedLog)
        assertEquals("", parse(protocolError(42), "readinessReason" to listOf("x")).readinessCode)
        assertEquals("", parse(protocolError("x".repeat(65))).readinessCode)
        assertEquals("", parse().readinessCode)
        assertEquals("protocolUnverified code=unknown", parse().protocolUnverifiedLog)
    }
}
