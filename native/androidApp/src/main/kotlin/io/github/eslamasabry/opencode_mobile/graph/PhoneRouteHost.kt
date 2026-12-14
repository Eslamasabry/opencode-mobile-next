package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.attempt
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.data.kv.PrefValue
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRegistrationScript
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteHost
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteWrite
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/*
 * ROUTE-06: the OpenRouter route writer (ROUTE-02) and the restart that loads it, for this phone's own app-managed
 * OpenCode 2 only. Nothing here runs by itself: a separate caller asks the person first, then calls the host and the
 * restart. Every write and every restart reads the facts again on IO, so an owner switched, a profile deleted or a
 * helper row after the host was handed out writes nothing and restarts nothing. The address is never read.
 */

/** What the app knows right now of one saved server, from its own records (never from the address). */
internal data class PhoneRouteFacts(
    /** `oc.builtinServerOwner`: the profile the built-in server belongs to. */
    val owner: ProfileId?,
    /** Still saved and not being deleted or closed. */
    val saved: Boolean,
    /** The row's own flag: the server the app runs on this phone ([LoadedProfile.managedOnPhone]). */
    val managedOnPhone: Boolean,
    /** An OpenCode 2 row with no OpenCode 2 move pending: its settings file is the one the app owns. */
    val openCode2: Boolean,
    /** The saved "Phone agents" helper row (`<owner>-agents`), which has no OpenCode settings of its own. */
    val helper: Boolean,
) {
    companion object {
        /** Nothing known: never eligible. */
        val Unknown: PhoneRouteFacts =
            PhoneRouteFacts(owner = null, saved = false, managedOnPhone = false, openCode2 = false, helper = false)
    }
}

/** The phone as the route host reads and runs it; Android binds [AndroidPhoneRoutePort], tests a fake. */
internal interface PhoneRoutePort {
    /** Reads preferences and the profile store: call it on IO. */
    fun facts(profile: ProfileId): PhoneRouteFacts

    /** The built-in Linux is installed (a file check: call it on IO). */
    fun installed(): Boolean

    /** Runs [script] in the built-in Linux with [stdin] and answers its exit status (blocking). */
    fun run(script: String, timeoutSeconds: Long, logOutput: Boolean, stdin: String): Int

    /** [BuiltinRuntime.restartOwned]: stop and start the server only while [profile] still owns it. */
    suspend fun restartOwned(profile: ProfileId): Outcome<Unit>
}

/** Hands out the route writer and its restart for this phone's own OpenCode 2; refuses every other server. */
internal class PhoneRouteHost(private val port: PhoneRoutePort, private val io: CoroutineDispatcher) {
    /** The writer for [profile], or null when it is not this phone's own app-managed OpenCode 2 right now. */
    fun host(profile: ProfileId): OpenRouterRouteHost? = if (eligible(profile)) Writer(profile) else null

    /** Restarts the server so it loads a written route; only for [profile] while it still owns it, never another. */
    suspend fun restart(profile: ProfileId): Outcome<Unit> =
        when (val ready = withContext(io) { attempt({ plain() }) { readiness(profile) } }) {
            is Outcome.Failed -> ready
            is Outcome.Ok -> ready.value?.let { Outcome.Failed(it) } ?: port.restartOwned(profile)
        }

    private fun eligible(profile: ProfileId): Boolean =
        port.facts(profile).let {
            it.owner == profile && it.saved && it.managedOnPhone && it.openCode2 && !it.helper
        }

    /** Null when [profile] may restart now; otherwise why not. */
    private fun readiness(profile: ProfileId): Failure? =
        when {
            !eligible(profile) -> NOT_HERE
            !port.installed() -> Failure.Runtime(RuntimeProblem.NotInstalled)
            else -> null
        }

    /** The fixed route script, the route on stdin, its output never kept; the facts read again at the write. */
    private inner class Writer(private val profile: ProfileId) : OpenRouterRouteHost {
        override suspend fun register(input: String): Outcome<Int> =
            when (val ran = withContext(io) { attempt({ plain() }) { write(input) } }) {
                is Outcome.Failed -> ran
                is Outcome.Ok -> ran.value?.let { Outcome.Ok(it) } ?: Outcome.Failed(NOT_HERE)
            }

        private fun write(input: String): Int? =
            when {
                !eligible(profile) -> null
                !port.installed() -> OpenRouterRouteWrite.NotSetUp.code
                else -> port.run(
                        OpenRouterRegistrationScript.script(),
                        ROUTE_WRITE_SECONDS,
                        logOutput = false,
                        stdin = input,
                    )
            }
    }

    private companion object {
        /** The write reads and replaces one small file; a minute covers a slow phone. */
        const val ROUTE_WRITE_SECONDS = 60L

        val NOT_HERE: Failure = Failure.Refused(RefusalReason.NotOnThisPhone)

        /** A failed run is told without its text: it may name paths of this phone's own settings. */
        fun plain(): Failure = Failure.Runtime(RuntimeProblem.Generic)
    }
}

/** The real phone: the app's own records, the built-in Linux and the owner-fenced restart of [BuiltinRuntime]. */
internal class AndroidPhoneRoutePort(
    private val app: Application,
    private val stores: PreviewStores,
    private val runtime: Lazy<BuiltinRuntime>,
) : PhoneRoutePort {
    override fun facts(profile: ProfileId): PhoneRouteFacts {
        val loaded = stores.profiles.profile(profile) ?: return PhoneRouteFacts.Unknown
        val row = loaded.profile
        return PhoneRouteFacts(
            owner = text("oc.builtinServerOwner")?.takeIf { it.isNotEmpty() }?.let(::ProfileId),
            saved = runtime.value.readable(profile),
            managedOnPhone = loaded.managedOnPhone,
            openCode2 = row.backend == BackendKind.OpenCode2 && !row.requiresOpenCode2Migration,
            helper = PhoneAgentRules.isHelperProfile(profile.raw, text("oc.phoneAgentOwner.${profile.raw}")),
        )
    }

    override fun installed(): Boolean = BuiltinLinux.get(app).installed

    override fun run(script: String, timeoutSeconds: Long, logOutput: Boolean, stdin: String): Int =
        BuiltinLinux.get(app).run(script, timeoutSeconds, logOutput = logOutput, stdin = stdin).exitCode

    override suspend fun restartOwned(profile: ProfileId): Outcome<Unit> = runtime.value.restartOwned(profile)

    private fun text(key: String): String? = (stores.prefs.get(key) as? PrefValue.Str)?.value
}
