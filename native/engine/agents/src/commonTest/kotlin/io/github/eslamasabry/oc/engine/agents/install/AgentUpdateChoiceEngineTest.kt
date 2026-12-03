package io.github.eslamasabry.oc.engine.agents.install

import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.removal.RemovalResult
import io.github.eslamasabry.oc.engine.agents.testing.FakeAgentPrefs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class AgentUpdateChoiceEngineTest {
    private val chosen = listOf(AgentId.OPENCODE, AgentId.CLAUDE, AgentId("codex"))
    private val helper = row(AgentId("agent-paseo"))
        .copy(group = AgentUpdateGroup.Needed, neededWhen = AgentNeedRule.WithAnyUpdate)

    @Test
    fun `B-DL-434 one mobile answer admits shared parts and all chosen updates`() = runTest {
        val host = Host(listOf(helper) + chosen.map(::row))
        val engine = AgentUpdateChoiceEngine("1", FakeAgentPrefs(), host)
        engine.refresh()
        val updates = chosen.associateWith { AgentUpdateChoice.Update }
        assertEquals(chosen, assertIs<Outcome.Ok<AgentUpdateStarted>>(engine.decide(updates, waitForWifi = false))
            .value.updating)
        assertTrue(chosen.all(engine.mobile::covers))
        val started = mutableListOf<AgentId>()
        assertFalse(engine.startIfChosen(AgentId.OPENCODE) { error("Shared parts must start first") })
        assertTrue(engine.startShared(meteredAllowed = false) { started.add(helper.id) })
        assertFalse(engine.startShared(meteredAllowed = false) { error("Shared parts already started") })
        assertTrue(chosen.all(engine.mobile::covers), "Shared parts keep the approvals for the chosen updates")
        host.rows = chosen.map(::row)
        engine.refresh()
        for (id in chosen) assertTrue(engine.startIfChosen(id) { started.add(id) })
        assertEquals(listOf(helper.id) + chosen, started)
        assertFalse(engine.offer.value?.sheetDue ?: true)
    }

    private class Host(var rows: List<AgentUpdateItem>) : AgentChoiceHost {
        override suspend fun inventory() = AgentUpdateInventory(rows, AgentUpdateNetwork.Metered, null)
        override suspend fun hasRoom(id: AgentId) = true
        override suspend fun busy() = false
        override suspend fun remove(id: AgentId): Outcome<RemovalResult> = error("Unexpected removal")
    }

    private fun row(id: AgentId) = AgentUpdateItem(
        id = id, name = id.raw, fromVersion = "1.0.0", toVersion = "2.0.0",
        downloadBytes = 1_000_000, installedBytes = null, group = AgentUpdateGroup.Optional,
        keepAllowed = true, removeAllowed = true, notKeptReason = null, choice = null, neededWhen = null,
    )
}
