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
 * answer was asked at. AUTH-02: a write is marked from before it starts ([changing]) until it ends ([written]), and
 * the registry forgets the agent's sign-in before the file can change ([PhoneAgentRecord.settingsChanging]), so an app
 * start, however soon, finds no answer from before the change.
 */
@SingleIn(AppScope::class)
@Inject
class ProviderAuthRefresh {
    private val lock = Any()

    /** How many settings changes each owner's agent has had in this run. */
    private val changes = HashMap<Pair<ProfileId, AgentId>, Long>()

    /** The change count each owner's agent's kept answer was asked at (a "no answer" counts too). */
    private val answered = HashMap<Pair<ProfileId, AgentId>, Long>()

    /** The change count the registry's newest real answer of each owner's agent was asked at. */
    private val persistedAt = HashMap<Pair<ProfileId, AgentId>, Long>()

    /** Settings writes of each owner's agent that began ([changing]) and have not ended ([written]). */
    private val writing = HashMap<Pair<ProfileId, AgentId>, Int>()

    /**
     * AUTH-02: a settings write of [owner]'s [agent] begins. Until it ends ([written]) no answer counts: none asked
     * before or while it runs is kept ([holds]), and the kept ones do not speak ([current], [registryCurrent]). An end
     * that left the file as it was gives them back.
     */
    internal fun changing(owner: ProfileId, agent: AgentId) {
        val key = owner to agent
        synchronized(lock) { writing[key] = (writing[key] ?: 0) + 1 }
    }

    /**
     * The settings write for [owner]'s [agent] ended with [exit] (null: it did not run to an exit code, so it may have
     * replaced the file). Only an exit the script gives before it touches the file leaves the answers standing.
     */
    internal fun written(owner: ProfileId, agent: AgentId, exit: Int?) {
        val key = owner to agent
        synchronized(lock) {
            when (val running = writing[key]) {
                null -> Unit
                1 -> writing.remove(key)
                else -> writing[key] = running - 1
            }
            if (exit !in UNTOUCHED) changes[key] = (changes[key] ?: 0L) + 1
        }
    }

    /** What a sign-in check of [key] asked now is asked at: pass it to [holds] and [stored] with its answer. */
    internal fun ask(key: Pair<ProfileId, AgentId>): Long = synchronized(lock) { changes[key] ?: 0L }

    /** Whether the answer of a check of [key] asked at [asked] may be kept: no settings change came since or runs. */
    internal fun holds(key: Pair<ProfileId, AgentId>, asked: Long): Boolean =
        synchronized(lock) { key !in writing && (changes[key] ?: 0L) == asked }

    /**
     * The answer of a check of [key] asked at [asked] is now its kept one, while it [holds]: one asked before a
     * settings change that came since, or one landing while a write runs, never replaces a newer answer.
     */
    internal fun stored(key: Pair<ProfileId, AgentId>, asked: Long) {
        synchronized(lock) { if (key !in writing && (changes[key] ?: 0L) == asked) answered[key] = asked }
    }

    /** Whether [key]'s answer kept in this run was asked after its settings last changed. */
    internal fun current(key: Pair<ProfileId, AgentId>): Boolean = currentAt(key) != null

    /** The change count [key]'s kept answer was asked at, when it is [current]; read in one step with it. */
    internal fun currentAt(key: Pair<ProfileId, AgentId>): Long? =
        synchronized(lock) { (changes[key] ?: 0L).takeIf { key !in writing && it == (answered[key] ?: 0L) } }

    /** The registry ([PhoneAgentFacts]) now keeps a real answer (signed in or out) of [key] asked at [asked]. */
    internal fun persisted(key: Pair<ProfileId, AgentId>, asked: Long) {
        synchronized(lock) { persistedAt[key] = maxOf(persistedAt[key] ?: 0L, asked) }
    }

    /**
     * Whether the registry's kept sign-in of [key] still speaks for its settings, so it may stand in or show: no change
     * in this run, or a real answer asked after the last one reached the registry. Apart from [current]: a "no answer"
     * kept in this run says nothing about the registry's older answer.
     */
    internal fun registryCurrent(key: Pair<ProfileId, AgentId>): Boolean =
        synchronized(lock) { key !in writing && (persistedAt[key] ?: 0L) == (changes[key] ?: 0L) }

    /** [PhoneAgentRules.reuseSignIn], for a kept answer that is [current] only. */
    internal fun mayReuse(key: Pair<ProfileId, AgentId>, answer: AuthProjection?, ageMillis: Long?): Boolean =
        current(key) && PhoneAgentRules.reuseSignIn(answer, ageMillis)

    private companion object {
        /** The script answers these before it writes anything: the settings are as they were. */
        val UNTOUCHED = setOf(OwnProviderScript.BAD_INPUT, OwnProviderScript.UNREADABLE_SETTINGS)
    }
}
