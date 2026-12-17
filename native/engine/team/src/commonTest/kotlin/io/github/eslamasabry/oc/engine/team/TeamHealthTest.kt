package io.github.eslamasabry.oc.engine.team

import io.github.eslamasabry.oc.core.common.dart.DartJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TeamHealthTest {
    private fun health(vararg pairs: Pair<String, Any?>): Map<String, Any?> =
        linkedMapOf<String, Any?>(
            "schemaVersion" to 1,
            "profileId" to "p",
            "engineVersion" to "1.2.0",
            "capabilities" to mapOf("execution" to false, "boundary" to true, "oc2" to true, "oc2Verified" to false),
            "commandActions" to listOf("createProject", "createQuickTask", "deleteProject"),
        ).apply { putAll(pairs) }

    @Test
    fun `B-TEAM-020 health keeps safe lower-case readinessReason and protocol error codes`() {
        val both =
            TeamHealth.parse(
                health(
                    "readinessReason" to "unsupported_server_version",
                    "protocol" to
                        mapOf(
                            "error" to "openapi_unconfirmed",
                            "capabilities" to mapOf("executionDriver" to false),
                        ),
                ),
                "p",
            )
        assertNotNull(both)
        assertFalse(both.protocolVerified)
        assertEquals("unsupported_server_version", both.readinessReason)
        assertEquals("openapi_unconfirmed", both.protocolError)

        val decoded =
            TeamHealth.parse(
                DartJson.decodeOrNull(
                    """
                    {"schemaVersion":1,"profileId":"p","engineVersion":"1.2.0","boundaryTier":"proot",
                     "capabilities":{"execution":false,"boundary":true,"boundaryTier":"proot",
                       "oc2":true,"oc2Verified":false},
                     "commandActions":["createProject"],
                     "readinessReason":"unsupported_server_version",
                     "protocol":{"error":"unsupported_server_version",
                       "capabilities":{"executionDriver":false,"oc2":true}}}
                    """
                        .trimIndent()
                ),
                "p",
            )
        assertNotNull(decoded)
        assertEquals("unsupported_server_version", decoded.readinessReason)
        assertEquals("unsupported_server_version", decoded.protocolError)

        val readinessOnly = TeamHealth.parse(health("readinessReason" to "transport_unavailable"), "p")
        assertNotNull(readinessOnly)
        assertEquals("transport_unavailable", readinessOnly.readinessReason)
        assertNull(readinessOnly.protocolError)

        val protocolOnly =
            TeamHealth.parse(health("protocol" to mapOf("error" to "authentication_failed")), "p")
        assertNotNull(protocolOnly)
        assertNull(protocolOnly.readinessReason)
        assertEquals("authentication_failed", protocolOnly.protocolError)
    }

    @Test
    fun `B-TEAM-020 health drops free text, paths, hosts, upper-case and overly long codes`() {
        val unsafe: List<Any?> =
            listOf(
                "",
                " ",
                "unsupported server version",
                "Server returned 500 Internal Error",
                "/data/user/0/app/files/oc",
                "../etc/passwd",
                "127.0.0.1:4098",
                "http://127.0.0.1:4098/api/info",
                "my-host.local",
                "protocolUnverified",
                "UNSUPPORTED_SERVER_VERSION",
                "_leading_underscore",
                "9starts_with_digit",
                "bad\ncode",
                " unsupported_server_version ",
                "a".repeat(65),
                123,
                true,
                listOf("unsupported_server_version"),
            )
        unsafe.forEach { bad ->
            val parsed =
                TeamHealth.parse(
                    health("readinessReason" to bad, "protocol" to mapOf("error" to bad)),
                    "p",
                )
            assertNotNull(parsed, "health should still parse when unsafe value is $bad")
            assertNull(parsed.readinessReason, "readinessReason should drop $bad")
            assertNull(parsed.protocolError, "protocolError should drop $bad")
        }

        val nonMapProtocol = TeamHealth.parse(health("protocol" to "unsupported_server_version"), "p")
        assertNotNull(nonMapProtocol)
        assertNull(nonMapProtocol.readinessReason)
        assertNull(nonMapProtocol.protocolError)

        val absent = TeamHealth.parse(health(), "p")
        assertNotNull(absent)
        assertNull(absent.readinessReason)
        assertNull(absent.protocolError)
    }
}
