package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.auth.AuthProjectionJson
import io.github.eslamasabry.oc.engine.agents.catalog.AgentArchitecture
import io.github.eslamasabry.oc.engine.agents.catalog.AgentCatalog
import io.github.eslamasabry.oc.engine.agents.host.AuthProbeError
import io.github.eslamasabry.oc.engine.agents.host.AuthProjection
import io.github.eslamasabry.oc.engine.agents.host.AuthState
import io.github.eslamasabry.oc.engine.agents.providers.OwnProviderScript
import io.github.eslamasabry.oc.engine.agents.readiness.AgentSignInPhase
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * AUTH-02: after Claude Code's own provider is removed or replaced, the app can die before any sign-in check
 * answers again. The registry ([PhoneAgentFacts], kept across app starts) must not then bring back the "signed in" it
 * held from before the change. Synthetic: no phone's Linux, no agent, no account. A run of the app is a fresh
 * [ProviderAuthRefresh] and [PhoneAgentRecord] over the same saved registry text ([Disk]); a settings write is its
 * exit code, as [AppPhoneOwnProviders] reports it; a recall and a check with no answer read the registry the way
 * [AppPhoneAgents] does.
 */
class ProviderAuthRestartTest {
    private val phone = ProfileId("phone")
    private val tablet = ProfileId("tablet")
    private val codexId = AgentId("codex")
    private val claude = AgentCatalog.builtIn.byId(AgentId.CLAUDE)!!
    private val arm = AgentArchitecture.Arm64
    private val version = "2.1.316"

    /** What survives the app's death: each owner's registry text, as the preferences keep it. */
    private class Disk {
        val texts = HashMap<ProfileId, String>()

        /** The preferences refuse the next writes (a full disk, a write cut short). */
        var refuses = false

        /** Whose registry each write went to, in order. */
        val writes = ArrayList<ProfileId>()

        fun facts(owner: ProfileId): Map<String, PhoneAgentFacts.Fact> = PhoneAgentFacts.decode(texts[owner])
    }

    /** One run of the app: its memory starts empty; the registry is what [disk] kept. */
    private class Run(val disk: Disk) {
        val auth = ProviderAuthRefresh()
        val record =
            PhoneAgentRecord(auth, disk::facts) { owner, next ->
                if (disk.refuses) Outcome.Failed(Failure.Unexpected())
                else {
                    disk.writes += owner
                    disk.texts[owner] = PhoneAgentFacts.encode(next)
                    Outcome.Ok(Unit)
                }
            }

        /** The sign-in a cold recall shows before any check of this run answered: the registry's, if it may. */
        fun recalled(owner: ProfileId, agent: AgentId): AgentSignInPhase? =
            record.signIn(owner, agent, disk.facts(owner)[agent.raw])?.let(PhoneAgentRules::phaseOf)

        /** What stands in when this run's first check of [agent] gives no answer (it timed out). */
        fun noAnswer(owner: ProfileId, agent: AgentId): AuthProjection? =
            PhoneAgentRules.standIn(
                AuthProjectionJson.failed(AuthProbeError.TimedOut),
                null,
                record.signIn(owner, agent, disk.facts(owner)[agent.raw]),
            )
    }

    private fun fact(signedIn: Boolean? = true, at: Long = 1_000L) =
        PhoneAgentFacts.Fact(
            installed = true,
            found = version,
            signedIn = signedIn,
            signedInAt = at.takeIf { signedIn != null },
            proven = version,
            provenHelper = "1.0.0",
            provenBuild = 10_130L,
            setUp = true,
            signInDoneAt = 500L,
            limitAt = 700L,
            limitResetAt = 9_000L,
        )

    /** Claude Code and Codex of this phone, and Claude Code of another owner, all signed in at the last check. */
    private fun seeded(): Disk =
        Disk().apply {
            texts[phone] = PhoneAgentFacts.encode(mapOf("claude" to fact(), "codex" to fact()))
            texts[tablet] = PhoneAgentFacts.encode(mapOf("claude" to fact()))
        }

    /** The row a recalled sign-in gives an installed, proven Claude Code, with the helper running or not. */
    private fun row(signIn: AgentSignInPhase?, helperRunning: Boolean): PhoneAgentStatus =
        PhoneAgentRules.status(claude, arm, true, true, true, signIn, helperRunning = helperRunning)

    @Test
    fun `B-AUTH-02-01 a cold recall after the own provider changed shows no signed in from before it`() = runTest {
        assertEquals(AgentSignInPhase.SignedIn, Run(seeded()).recalled(phone, AgentId.CLAUDE), "the control fails")

        // The removal ended; the app died before Claude Code's next check. Then: it died while the write ran.
        val ended = seeded()
        Run(ended).apply {
            assertIs<Outcome.Ok<*>>(record.settingsChanging(phone, AgentId.CLAUDE))
            auth.written(phone, AgentId.CLAUDE, OwnProviderScript.OK)
        }
        val cut = seeded()
        assertIs<Outcome.Ok<*>>(Run(cut).record.settingsChanging(phone, AgentId.CLAUDE))

        for (disk in listOf(ended, cut)) {
            val cold = Run(disk)
            val recalled = cold.recalled(phone, AgentId.CLAUDE)
            assertNull(recalled, "a cold start recalls the signed in from before the own provider changed")
            assertNotEquals(PhoneAgentStatus.Ready, row(recalled, helperRunning = true), "reads ready, helper running")
            assertEquals(PhoneAgentStatus.Checking, row(recalled, helperRunning = true))
            assertNotEquals(PhoneAgentStatus.Ready, row(recalled, helperRunning = false), "reads ready, helper stopped")
            // The first check gives no answer: nothing from before the change stands in; the sign-in is not confirmed.
            assertNull(cold.noAnswer(phone, AgentId.CLAUDE), "a check with no answer brings back the older signed in")
            val unconfirmed = PhoneAgentRules.phaseOf(AuthProjectionJson.failed(AuthProbeError.TimedOut))
            assertEquals(PhoneAgentStatus.SignInNeeded, row(unconfirmed, helperRunning = true))
            assertTrue(PhoneAgentRules.signInCheckFailed(claude, unconfirmed), "an unconfirmed check reads signed out")
        }
    }

    @Test
    fun `B-AUTH-02-02 a change cut short and answers that land late never bring back the older sign-in`() = runTest {
        val disk = seeded()
        val run = Run(disk)
        val key = phone to AgentId.CLAUDE
        // This run's own answer from before the change, and what a read, a check and the sign-in page asked then.
        run.auth.stored(key, run.auth.ask(key))
        val readAsked = run.auth.currentAt(key)!!
        val probeAsked = run.auth.ask(key)
        val signInAsked = run.auth.ask(key)
        val lateRead = mapOf("claude" to fact(at = 2_000L))

        assertIs<Outcome.Ok<*>>(run.record.settingsChanging(phone, AgentId.CLAUDE))
        assertNull(disk.facts(phone)["claude"]?.signedIn, "the registry keeps the sign-in while the settings change")
        assertFalse(run.auth.holds(key, probeAsked), "a check that answers while the settings change is kept")
        assertFalse(run.auth.current(key), "this run's answer from before reads while the settings change")
        // The read and the sign-in page asked before the change land while it runs, then after it was cut short.
        run.record.keepAnswers(phone, lateRead, mapOf(AgentId.CLAUDE to readAsked))
        run.record.signedInAgain(phone, AgentId.CLAUDE, 3_000L, signInAsked)
        assertNull(disk.facts(phone)["claude"]?.signedIn, "a late answer wrote the older sign-in back")
        run.auth.written(phone, AgentId.CLAUDE, null)
        run.record.keepAnswers(phone, lateRead, mapOf(AgentId.CLAUDE to readAsked))
        run.record.signedInAgain(phone, AgentId.CLAUDE, 3_000L, signInAsked)
        assertFalse(run.auth.holds(key, probeAsked))
        assertNull(disk.facts(phone)["claude"]?.signedIn, "an answer landing after the cut write restored the sign-in")
        assertNull(Run(disk).recalled(phone, AgentId.CLAUDE), "the next app start recalls the older signed in")

        // The registry cannot be written down: the change must not go ahead, and this run trusts no older answer.
        val full = seeded().apply { refuses = true }
        val refused = Run(full)
        assertIs<Outcome.Failed>(refused.record.settingsChanging(phone, AgentId.CLAUDE))
        refused.auth.written(phone, AgentId.CLAUDE, null)
        assertNull(refused.recalled(phone, AgentId.CLAUDE), "an unsaved change lets the older answer stand in")

        // A real answer asked after the change counts at once and after the next app start.
        val fresh = run.auth.ask(key)
        assertTrue(run.auth.holds(key, fresh), "a check asked after the change is not kept")
        run.auth.stored(key, fresh)
        run.record.keepAnswers(phone, mapOf("claude" to fact(at = 4_000L)), mapOf(AgentId.CLAUDE to fresh))
        assertTrue(run.auth.registryCurrent(key), "the fresh answer in the registry does not speak for the settings")
        assertEquals(4_000L, disk.facts(phone)["claude"]?.signedInAt)
        val next = Run(disk)
        assertEquals(AgentSignInPhase.SignedIn, next.recalled(phone, AgentId.CLAUDE), "a fresh sign-in is lost")
        assertEquals(AuthState.SignedIn, next.noAnswer(phone, AgentId.CLAUDE)?.state, "no stand-in")
    }

    // The landing review: a sign-in page's completion asked before the change, landing during or after it, kept its
    // older count as this run's answer and wiped the answer of the check asked after the change.
    @Test
    fun `B-AUTH-02-02 a late sign-in completion never replaces a check asked after the change`() = runTest {
        val disk = seeded()
        val run = Run(disk)
        val key = phone to AgentId.CLAUDE
        run.auth.stored(key, run.auth.ask(key))
        val signInAsked = run.auth.ask(key)
        assertIs<Outcome.Ok<*>>(run.record.settingsChanging(phone, AgentId.CLAUDE))
        run.auth.written(phone, AgentId.CLAUDE, OwnProviderScript.OK)
        // The check asked after the change answers "signed out", and that reaches the registry.
        val fresh = run.auth.ask(key)
        run.auth.stored(key, fresh)
        val signedOut = mapOf("claude" to fact(signedIn = false, at = 4_000L))
        run.record.keepAnswers(phone, signedOut, mapOf(AgentId.CLAUDE to fresh))

        // The sign-in page asked before the change completes now, as noteSignedIn keeps it: registry, then memory.
        run.record.signedInAgain(phone, AgentId.CLAUDE, 5_000L, signInAsked)
        run.auth.stored(key, signInAsked)
        assertEquals(fresh, run.auth.currentAt(key), "a late sign-in completion replaced the newer check's answer")
        assertEquals(false, disk.facts(phone)["claude"]?.signedIn, "a late sign-in completion reached the registry")

        // The same completion lands while the next write runs, and that write leaves the file as it was.
        assertIs<Outcome.Ok<*>>(run.record.settingsChanging(phone, AgentId.CLAUDE))
        run.auth.stored(key, signInAsked)
        run.auth.written(phone, AgentId.CLAUDE, OwnProviderScript.BAD_INPUT)
        assertEquals(fresh, run.auth.currentAt(key), "a completion landing during a write replaced the newer answer")
    }

    @Test
    fun `B-AUTH-02-03 other agents, owners and facts stay, and a sign-in confirmed after it is kept`() = runTest {
        val disk = seeded()
        val tabletText = disk.texts.getValue(tablet)
        val codexBefore = disk.facts(phone).getValue("codex")
        val run = Run(disk)
        val codexKey = phone to codexId
        run.auth.stored(codexKey, run.auth.ask(codexKey))

        assertIs<Outcome.Ok<*>>(run.record.settingsChanging(phone, AgentId.CLAUDE))
        run.auth.written(phone, AgentId.CLAUDE, OwnProviderScript.OK)
        // Only the changed agent's sign-in goes: its version, proof, set-up, lapse and limit stay.
        assertEquals(fact(signedIn = null), disk.facts(phone)["claude"], "the change dropped more than the sign-in")
        assertEquals(codexBefore, disk.facts(phone)["codex"], "another agent of the owner lost its facts")
        assertEquals(tabletText, disk.texts[tablet], "another owner's registry changed")
        assertEquals(setOf(phone, tablet), disk.texts.keys, "an owner's registry was discarded")
        // The reuse rule is unchanged for the rest.
        val signedIn = AuthProjection(AuthState.SignedIn)
        assertTrue(run.auth.mayReuse(codexKey, signedIn, 5_000L), "another agent's recent answer is checked again")
        assertFalse(run.auth.mayReuse(phone to AgentId.CLAUDE, signedIn, 5_000L))
        val cold = Run(disk)
        assertEquals(AgentSignInPhase.SignedIn, cold.recalled(phone, codexId), "another agent's sign-in was lost")
        assertEquals(AgentSignInPhase.SignedIn, cold.recalled(tablet, AgentId.CLAUDE), "another owner's sign-in lost")

        // A write that left the settings as they were gives this run's answer back (AUTH-01).
        val untouched = Run(seeded())
        val key = phone to AgentId.CLAUDE
        untouched.auth.stored(key, untouched.auth.ask(key))
        assertIs<Outcome.Ok<*>>(untouched.record.settingsChanging(phone, AgentId.CLAUDE))
        untouched.auth.written(phone, AgentId.CLAUDE, OwnProviderScript.BAD_INPUT)
        assertTrue(untouched.auth.current(key), "a write that changed nothing dropped this run's answer")

        // The official sign-in, confirmed on the sign-in page after the change, is kept across the next app start.
        run.record.signedInAgain(phone, AgentId.CLAUDE, 5_000L, run.auth.ask(key))
        assertEquals(5_000L, disk.facts(phone)["claude"]?.signedInAt)
        assertEquals(AgentSignInPhase.SignedIn, Run(disk).recalled(phone, AgentId.CLAUDE), "the official sign-in lost")

        // Upgrade evidence #4235: a Flutter mapping oc.phoneAgentOwner.B = A survives the upgrade. The settings script
        // writes B's agent home (AppPhoneOwnProviders keys by the state owner, B); the probe, the helper and the
        // registry the rows read are A's (agentOwner(B) = A). The change forgets only B's evidence: no remap, nothing
        // of A's is cleared.
        val stateOwner = ProfileId("b")
        val helperOwner = ProfileId("a")
        val mapped =
            Disk().apply {
                texts[stateOwner] = PhoneAgentFacts.encode(mapOf("claude" to fact(), "codex" to fact()))
                texts[helperOwner] = PhoneAgentFacts.encode(mapOf("claude" to fact()))
            }
        val helperText = mapped.texts.getValue(helperOwner)
        val mappedRun = Run(mapped)
        val helperKey = helperOwner to AgentId.CLAUDE
        mappedRun.auth.stored(helperKey, mappedRun.auth.ask(helperKey))
        assertIs<Outcome.Ok<*>>(mappedRun.record.settingsChanging(stateOwner, AgentId.CLAUDE))
        mappedRun.auth.written(stateOwner, AgentId.CLAUDE, OwnProviderScript.OK)
        assertEquals(listOf(stateOwner), mapped.writes, "the change wrote another owner's registry")
        assertEquals(fact(signedIn = null), mapped.facts(stateOwner)["claude"], "the changed home kept its sign-in")
        assertEquals(fact(), mapped.facts(stateOwner)["codex"], "the changed home's other agent lost its facts")
        assertEquals(helperText, mapped.texts[helperOwner], "the mapped owner's registry was cleared")
        assertTrue(mappedRun.auth.current(helperKey), "the mapped owner's answer was dropped")
        val coldMapped = Run(mapped)
        assertNull(coldMapped.recalled(stateOwner, AgentId.CLAUDE), "the changed home recalls its older signed in")
        assertNull(coldMapped.noAnswer(stateOwner, AgentId.CLAUDE), "the changed home's older signed in stands in")
        assertEquals(AgentSignInPhase.SignedIn, coldMapped.recalled(helperOwner, AgentId.CLAUDE))
    }
}
