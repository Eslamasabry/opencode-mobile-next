package io.github.eslamasabry.opencode_mobile.graph

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.host.AuthProjection

/**
 * AUTH-01: Claude Code's sign-in check reads its own `settings.json`, where an own provider lives
 * ([AppPhoneOwnProviders]). The settings writes report here ([written]) and the sign-in reads of [AppPhoneAgents] ask
 * here whether a kept answer still speaks for those settings ([current], [mayReuse]) and whether a check's answer may
 * be kept ([holds], [stored]). Nothing here answers for the agent.
 */
@SingleIn(AppScope::class)
@Inject
class ProviderAuthRefresh {
    /** The settings write for [owner]'s [agent] ended with [exit] (null: it did not run to an exit code). */
    @Suppress("UnusedParameter") // the change comes with AUTH-01's fix
    internal fun written(owner: ProfileId, agent: AgentId, exit: Int?) = Unit

    /** What a sign-in check of [key] asked now is asked at: pass it to [holds] and [stored] with its answer. */
    @Suppress("UnusedParameter")
    internal fun ask(key: Pair<ProfileId, AgentId>): Long = 0L

    /** Whether the answer of a check of [key] asked at [asked] may be kept. */
    @Suppress("UnusedParameter")
    internal fun holds(key: Pair<ProfileId, AgentId>, asked: Long): Boolean = true

    /** The answer of a check of [key] asked at [asked] is now its kept one. */
    @Suppress("UnusedParameter")
    internal fun stored(key: Pair<ProfileId, AgentId>, asked: Long) = Unit

    /** Whether [key]'s kept answer (this run's, or the registry's) still speaks for its settings. */
    @Suppress("UnusedParameter")
    internal fun current(key: Pair<ProfileId, AgentId>): Boolean = true

    /** [PhoneAgentRules.reuseSignIn], for a kept answer that is [current] only. */
    internal fun mayReuse(key: Pair<ProfileId, AgentId>, answer: AuthProjection?, ageMillis: Long?): Boolean =
        current(key) && PhoneAgentRules.reuseSignIn(answer, ageMillis)
}
