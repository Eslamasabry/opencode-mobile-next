package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.host.AuthProjection
import io.github.eslamasabry.oc.engine.agents.host.AuthState
import io.github.eslamasabry.oc.engine.agents.providers.OwnProviderScript
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * AUTH-01: after Claude Code's own provider is removed or replaced, a "signed in" its sign-in check gave before is not
 * reused for the next minute, and a check asked before the change never overwrites the answer of one asked after. The
 * checks here are synthetic: no phone's Linux, no agent, no account; a settings write is its exit code, as
 * [AppPhoneOwnProviders] reports it, and a sign-in check is asked and kept the way [AppPhoneAgents] does.
 */
class ProviderAuthRefreshTest {
    private val phone = ProfileId("phone")
    private val tablet = ProfileId("tablet")
    private val claude = phone to AgentId.CLAUDE
    private val signedIn = AuthProjection(AuthState.SignedIn)
    private val recent = 5_000L

    /** A sign-in check of [key] that answered and was kept. */
    private fun ProviderAuthRefresh.answered(key: Pair<ProfileId, AgentId>) {
        stored(key, ask(key))
    }

    @Test
    fun `B-AUTH-01-01 a recent signed in is checked again after the own provider changes, and a fresh check wins`() {
        val auth = ProviderAuthRefresh()
        auth.answered(claude)
        assertTrue(auth.mayReuse(claude, signedIn, recent), "before any change a recent signed in is reused")
        val inFlight = auth.ask(claude)

        // Removing the own provider wrote Claude Code's settings.
        auth.written(phone, AgentId.CLAUDE, OwnProviderScript.OK)
        assertFalse(auth.mayReuse(claude, signedIn, recent), "a signed in from before the removal is reused")
        assertFalse(auth.current(claude), "the answer from before the removal still reads as the agent's")
        assertFalse(auth.holds(claude, inFlight), "a check asked before the removal may still be kept")

        val fresh = auth.ask(claude)
        assertTrue(auth.holds(claude, fresh), "a check asked after the removal is not kept")
        auth.stored(claude, fresh)
        assertTrue(auth.current(claude))
        assertFalse(auth.holds(claude, inFlight), "the stale check overwrites the fresh answer when it lands last")

        // Replacing it (a new endpoint, key or model) writes the settings again.
        auth.written(phone, AgentId.CLAUDE, OwnProviderScript.OK)
        assertFalse(auth.mayReuse(claude, signedIn, 1L), "a signed in from before the replacement is reused")
    }

    // The landing review: a check with no answer after the change was kept in this run, and that let the registry's
    // "signed in" from before the change stand in for the next check with no answer.
    @Test
    fun `B-AUTH-01-01 a check with no answer after a change does not bring back the registry's older signed in`() {
        val auth = ProviderAuthRefresh()
        auth.answered(claude)
        auth.persisted(claude, auth.ask(claude))
        assertTrue(auth.registryCurrent(claude), "before any change the registry's answer stands in")

        auth.written(phone, AgentId.CLAUDE, OwnProviderScript.OK)
        assertFalse(auth.registryCurrent(claude), "the registry's signed in from before the change stands in")

        // Two checks after the change give no answer; each is kept in this run as "no answer".
        repeat(2) {
            auth.stored(claude, auth.ask(claude))
            assertTrue(auth.current(claude))
            assertFalse(auth.registryCurrent(claude), "a no answer after the change brought back the older signed in")
        }

        // Only a real answer, asked after the change and kept in the registry, speaks for it again.
        auth.persisted(claude, auth.ask(claude))
        assertTrue(auth.registryCurrent(claude), "a registry answer asked after the change does not count")

        // One asked before a later change, kept after it, does not.
        val before = auth.ask(claude)
        auth.written(phone, AgentId.CLAUDE, OwnProviderScript.OK)
        auth.persisted(claude, before)
        assertFalse(auth.registryCurrent(claude), "a registry answer asked before the change speaks for it")
    }

    @Test
    fun `B-AUTH-01-02 other owners and agents keep their answers, and no sign-in is made up or taken away`() {
        val auth = ProviderAuthRefresh()
        val codex = phone to AgentId("codex")
        val elsewhere = tablet to AgentId.CLAUDE
        listOf(claude, codex, elsewhere).forEach { auth.answered(it) }
        val elsewhereAsked = auth.ask(elsewhere)

        auth.written(phone, AgentId.CLAUDE, OwnProviderScript.OK)
        assertFalse(auth.mayReuse(claude, signedIn, recent), "the changed owner's Claude Code is not checked again")
        assertTrue(auth.mayReuse(codex, signedIn, recent), "another agent of the same owner lost its answer")
        assertTrue(auth.mayReuse(elsewhere, signedIn, recent), "Claude Code of another owner lost its answer")
        assertTrue(auth.current(codex) && auth.current(elsewhere))
        assertTrue(auth.holds(elsewhere, elsewhereAsked), "another owner's running check is no longer kept")

        // The reuse rule is unchanged: only "signed in", only within its minute, never an answer nobody gave.
        assertFalse(auth.mayReuse(codex, AuthProjection(AuthState.SignedOut), recent))
        assertFalse(auth.mayReuse(codex, signedIn, PhoneAgentRules.SIGN_IN_REUSE_MS))
        assertFalse(auth.mayReuse(codex, null, recent))

        // An official sign-in Claude Code still reports after the change stands like any answer.
        auth.answered(claude)
        assertTrue(auth.mayReuse(claude, signedIn, recent), "a sign-in the agent confirmed after the change is lost")
    }

    @Test
    fun `B-AUTH-01-03 a write that left the settings alone keeps the answer, one that may have changed them not`() {
        val auth = ProviderAuthRefresh()
        auth.answered(claude)
        // The settings script refuses its input, or cannot read the file, before it writes anything.
        auth.written(phone, AgentId.CLAUDE, OwnProviderScript.BAD_INPUT)
        auth.written(phone, AgentId.CLAUDE, OwnProviderScript.UNREADABLE_SETTINGS)
        assertTrue(auth.mayReuse(claude, signedIn, recent), "a write that changed nothing dropped a valid answer")
        assertTrue(auth.current(claude))

        // A write cut short (timed out, the phone's Linux gone, cancelled) may have replaced the file.
        auth.written(phone, AgentId.CLAUDE, null)
        assertFalse(auth.mayReuse(claude, signedIn, recent), "a write that did not end is taken as no change")

        // The settings changed and the app's own record of the provider then failed to save: still a change.
        val later = ProviderAuthRefresh()
        later.answered(claude)
        later.written(phone, AgentId.CLAUDE, OwnProviderScript.OK)
        assertFalse(later.mayReuse(claude, signedIn, recent), "old readiness is reused after a half-saved change")
        assertFalse(later.current(claude))
    }
}
