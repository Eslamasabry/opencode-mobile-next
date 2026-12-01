package io.github.eslamasabry.opencode_mobile

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TestedClaudeVersionsTest {
    private val pins =
        generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
            .map { File(it, "native/engine/agents/pins/agent-pins.json") }
            .first { it.isFile }
            .let { JSONObject(it.readText()) }

    @Test
    fun `B-AGENT-050 the sign-in check accepts every tested Claude build, the pinned one too`() {
        val list = pins.getJSONArray("claudeCodeTestedVersions")
        val tested = (0 until list.length()).map { "${list.getString(it)} (Claude Code)" }.toSet()
        assertEquals(tested, PhoneAgentSignIn.TESTED_CLAUDE_VERSIONS)
        val agents = pins.getJSONArray("agents")
        val claude = (0 until agents.length()).map(agents::getJSONObject).single { it.getString("id") == "claude" }
        val pinned = claude.getJSONObject("recipe").getString("version")
        assertTrue(pinned, "$pinned (Claude Code)" in PhoneAgentSignIn.TESTED_CLAUDE_VERSIONS)
    }
}
