package io.github.eslamasabry.oc.engine.agents.certification

import io.github.eslamasabry.oc.engine.agents.scripts.freezeTipSource
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Plan 17 §1.9: the bundled certification snapshot is a verbatim copy of the reviewed matrix. */
class AgentCertificationFileTest {
    private val repo: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "native/settings.gradle.kts").isFile }

    @Test
    fun `B-AGENT-009 the bundled snapshot equals the pins file and the reviewed matrix byte for byte`() {
        val reviewed = File(repo, "docs/verification/agent-certification-matrix.json").readText()
        assertEquals(reviewed, File(repo, "native/engine/agents/pins/agent-certification-matrix.json").readText())
        assertEquals(reviewed, AGENT_CERTIFICATION_JSON)
    }

    @Test
    fun `B-AGENT-009 the tested Paseo versions equal the Dart set`() {
        // The freeze tip's set (lib/ now holds the released 2.1.5 app, without 0.12.0-0.14.0), plus 0.15.4, 0.16.1,
        // 0.17.3 and 0.18.2: phone pins that moved after the freeze (the same additions AgentPinsParityTest records).
        val dart = freezeTipSource("lib/paseo/tested_versions.dart")
        val set = Regex("paseoTestedVersions = \\{([^}]*)\\}").find(dart)!!.groupValues[1]
        assertEquals(
            Regex("'([^']+)'").findAll(set).map { it.groupValues[1] }.toList() +
                listOf("0.15.3", "0.15.4", "0.16.1", "0.17.3", "0.18.2"),
            AgentCertification.TestedVersions.PASEO.toList(),
        )
    }
}
