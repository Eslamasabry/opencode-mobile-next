package io.github.eslamasabry.opencode_mobile.graph

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.host.AuthProjection
import io.github.eslamasabry.oc.engine.agents.providers.OwnProviderScript

/**
 * AUTH-01: Claude Code's sign-in check reads its own `settings.json`, where an own provider lives
 * ([AppPhoneOwnProviders]). The settings writes report here ([written]) and the sign-in reads of [AppPhoneAgents] ask
 * here whether a kept answer still speaks for those settings ([current], [mayReuse]) and whether a check's answer may
 * be kept ([holds], [stored]). After a change to one owner's agent, every answer asked before it is old news for that
 * owner's agent only: a recent "signed in" is not reused, stands in for nothing, and a check asked before the change
 * never overwrites one asked after. Nothing here answers for the agent: its next check does, and an official sign-in
 * it still has reads signed in again. In memory only: a change count per owner and agent, and the count each kept
 * answer was asked at.
 */
@SingleIn(AppScope::class)
@Inject
class ProviderAuthRefresh {
    private val lock = Any()

    /** How many settings changes each owner's agent has had in this run. */
    private val changes = HashMap<Pair<ProfileId, AgentId>, Long>()

    /** The change count each owner's agent's kept answer was asked at. */
    private val answered = HashMap<Pair<ProfileId, AgentId>, Long>()

    /**
     * The settings write for [owner]'s [agent] ended with [exit] (null: it did not run to an exit code, so it may have
     * replaced the file). Only an exit the script gives before it touches the file leaves the answers standing.
     */
    internal fun written(owner: ProfileId, agent: AgentId, exit: Int?) {
        if (exit in UNTOUCHED) return
        val key = owner to agent
        synchronized(lock) { changes[key] = (changes[key] ?: 0L) + 1 }
    }

    /** What a sign-in check of [key] asked now is asked at: pass it to [holds] and [stored] with its answer. */
    internal fun ask(key: Pair<ProfileId, AgentId>): Long = synchronized(lock) { changes[key] ?: 0L }

    /** Whether the answer of a check of [key] asked at [asked] may be kept: no settings change came since. */
    internal fun holds(key: Pair<ProfileId, AgentId>, asked: Long): Boolean = ask(key) == asked

    /** The answer of a check of [key] asked at [asked] is now its kept one. */
    internal fun stored(key: Pair<ProfileId, AgentId>, asked: Long) {
        synchronized(lock) { answered[key] = asked }
    }

    /** Whether [key]'s kept answer (this run's, or the registry's) was asked after its settings last changed. */
    internal fun current(key: Pair<ProfileId, AgentId>): Boolean =
        synchronized(lock) { (answered[key] ?: 0L) == (changes[key] ?: 0L) }

    /** The registry ([PhoneAgentFacts]) now keeps a real answer of [key] asked at [asked]. */
    @Suppress("UnusedParameter") // the registry's own currency comes with the AUTH-01 review fix
    internal fun persisted(key: Pair<ProfileId, AgentId>, asked: Long) = Unit

    /** Whether the registry's kept sign-in of [key] still speaks for its settings, so it may stand in or show. */
    internal fun registryCurrent(key: Pair<ProfileId, AgentId>): Boolean = current(key)

    /** [PhoneAgentRules.reuseSignIn], for a kept answer that is [current] only. */
    internal fun mayReuse(key: Pair<ProfileId, AgentId>, answer: AuthProjection?, ageMillis: Long?): Boolean =
        current(key) && PhoneAgentRules.reuseSignIn(answer, ageMillis)

    private companion object {
        /** The script answers these before it writes anything: the settings are as they were. */
        val UNTOUCHED = setOf(OwnProviderScript.BAD_INPUT, OwnProviderScript.UNREADABLE_SETTINGS)
    }
}
