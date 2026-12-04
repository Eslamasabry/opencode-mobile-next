package io.github.eslamasabry.oc.engine.agents.install

import io.github.eslamasabry.oc.engine.agents.AgentId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * The yes on a sheet that said mobile data and showed the size: consent for EXACTLY the updates that sheet named
 * (agent and version), spent when that agent's install starts. Nothing else gains it: a later, different update asks
 * again.
 */
public class MobileConsent(private val offer: () -> AgentUpdateOffer?) {
    private data class Approval(val version: String, val spent: Boolean = false)

    private val yes = MutableStateFlow(emptyMap<AgentId, Approval>())

    /** Wakes readers even when an answer on Home leaves the offer itself unchanged. */
    public val changes: Flow<Unit> = yes.map { Unit }

    /** What the last answered sheet named, id to version; empty when it did not say mobile data. */
    internal fun record(named: Map<AgentId, String>) {
        yes.value = named.mapValues { Approval(it.value) }
    }

    /** The person's yes on Home's line for exactly these (agent, version) pairs; earlier yes stay. */
    public fun grant(named: Map<AgentId, String>) {
        yes.update { it + named.mapValues { (_, version) -> Approval(version) } }
    }

    /** True while [id]'s update, as the offer lists it now, is one the sheet named and it has not started yet. */
    public fun covers(id: AgentId): Boolean = approval(id)?.spent == false

    /** The row was approved, even if its job has started and the offer still shows the old version. */
    public fun acknowledged(id: AgentId): Boolean = approval(id) != null

    private fun approval(id: AgentId): Approval? {
        val row = offer()?.items?.firstOrNull { it.id == id && it.choice == AgentUpdateChoice.Update } ?: return null
        return yes.value[id]?.takeIf { it.version == row.toVersion }
    }

    /** [id]'s install started: its yes is spent. */
    public fun spend(id: AgentId) {
        yes.update { approvals ->
            val approval = approvals[id] ?: return@update approvals
            approvals + (id to approval.copy(spent = true))
        }
    }

    /**
     * [id]'s started install ended without finishing: its spent yes is forgotten, so Home names that update again and
     * a new yes may start it. A yes not spent yet (its install never started) stays.
     */
    public fun forgetSpent(id: AgentId) {
        yes.update { approvals -> if (approvals[id]?.spent == true) approvals - id else approvals }
    }

    /** Started rows can be forgotten once a complete reading no longer lists them. */
    internal fun retainSpentRows(rows: List<AgentUpdateItem>) {
        yes.update { approvals ->
            approvals.filter { (id, approval) ->
                !approval.spent || rows.any { it.id == id && it.toVersion == approval.version }
            }
        }
    }
}
