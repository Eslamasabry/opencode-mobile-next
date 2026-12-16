package io.github.eslamasabry.opencode_mobile.graph

import android.app.Application
import io.github.eslamasabry.oc.core.common.AppBuildInfo
import io.github.eslamasabry.oc.core.common.AppCoroutineScope
import io.github.eslamasabry.oc.core.common.Channel
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.data.cache.CacheShelf
import io.github.eslamasabry.oc.core.data.cache.LastKnown
import io.github.eslamasabry.oc.core.data.cache.ServerMark
import io.github.eslamasabry.oc.core.data.kv.PrefValue
import io.github.eslamasabry.oc.core.data.migration.StateMigrationGate
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.core.testing.TestClock
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.agents.providers.OwnAgentKeys
import io.github.eslamasabry.oc.engine.agents.providers.OwnAgentRules
import io.github.eslamasabry.oc.engine.agents.selection.PhoneChatAgents
import io.github.eslamasabry.oc.engine.connection.ConnectionGraph
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.engine.connection.TransientOwners
import io.github.eslamasabry.oc.engine.profiles.SecretEdit
import io.github.eslamasabry.oc.engine.profiles.StoredProfile
import io.github.eslamasabry.oc.feature.agents.hub.PhoneAgentsState
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * AUTH-03: an upgraded profile B linked to another agent home A (`oc.phoneAgentOwner.B = A`) runs A's helper, whose
 * config holds A's own agents only ([phoneHelperConfig]). A custom agent saved under B alone is not in that helper, so
 * New conversation must not offer it (its start would fail on a provider the helper does not have), and A's own
 * agents are never shown under B. Synthetic stores and the real [AppPhoneAgents.recall]; nothing is installed or run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OwnAgentAliasSelectionTest {
    private val phoneB = ProfileId("phone-b")
    private val homeA = ProfileId("home-a")
    private val selfC = ProfileId("phone-c")
    private val bOnly = AgentId("own-b-only")
    private val shared = AgentId("own-shared")
    private lateinit var marker: File

    private class Fixture(val stores: PreviewStores, val phones: () -> AppPhoneAgents)

    @BeforeTest
    fun linuxInstalled() {
        // The phone's Linux reads as installed (its ready marker only): rows are published and own agents may join.
        marker = File(BuiltinLinux.get(RuntimeEnvironment.getApplication()).home, "ubuntu.ready")
        marker.parentFile?.mkdirs()
        marker.writeText("ready")
    }

    @AfterTest
    fun linuxRemoved() {
        marker.delete()
    }

    private fun TestScope.fixture(): Fixture {
        val app = RuntimeEnvironment.getApplication()
        val dispatchers = TestDispatchers(StandardTestDispatcher(testScheduler))
        val redactor = Redactor()
        // Nothing here runs on the app scope: it gets a dispatcher of its own that this test never advances.
        val idle = TestDispatchers(StandardTestDispatcher())
        val scope = AppCoroutineScope(SupervisorJob() + idle.default)
        val build = AppBuildInfo("3.0.2", 10130, Channel.Preview, debuggable = true)
        val migration = MigrationWiring(app, build, redactor, scope, dispatchers, TestClock())
        val stores = PreviewStores(app, dispatchers, redactor, StateMigrationGate.alwaysOpen(), migration, build)
        val payloads = PhonePayloadGuard(app, stores, dispatchers, TransientOwners(), redactor, NoLastKnown())
        val setupJobs = NativeAgentSetupJobs(app, stores, dispatchers, payloads)
        val registry =
            ConnectionRegistry(
                emptySet(),
                ConnectionGraph.Factory { _, _, _ -> error("no connection is opened in this test") },
                scope,
                idle,
            )
        return Fixture(stores) { AppPhoneAgents(app, dispatchers, stores, setupJobs, registry, redactor, payloads) }
    }

    private suspend fun Fixture.profile(id: ProfileId) {
        val saved =
            stores.profiles.upsert(
                StoredProfile(id, "This phone", "http://127.0.0.1:4098", backend = BackendKind.OpenCode2),
                SecretEdit.Keep,
            )
        assertIs<Outcome.Ok<*>>(saved, "the synthetic profile ${id.raw} was not saved")
    }

    /** An own agent as the Agents page saves it (`oc.ownAgents.<owner>`), without values: none is needed here. */
    private suspend fun Fixture.ownAgent(owner: ProfileId, id: AgentId, name: String) {
        val list = (stores.prefs.get(OwnAgentKeys.agents(owner)) as? PrefValue.Str)?.value?.removeSuffix("]")
        val row = """{"id":"${id.raw}","name":"$name","start":["${id.raw}","--acp"],"env":[]}"""
        val json = if (list == null || list == "[") "[$row]" else "$list,$row]"
        val wrote = stores.prefs.commit(stores.lanes.forProfile(owner)) { putString(OwnAgentKeys.agents(owner), json) }
        assertIs<Outcome.Ok<*>>(wrote)
    }

    private suspend fun Fixture.phoneOwner(owner: ProfileId, linkedTo: ProfileId?) {
        val wrote =
            stores.prefs.commit(stores.lanes.app) {
                putString("oc.builtinServerOwner", owner.raw)
                if (linkedTo != null) putString("oc.phoneAgentOwner.${owner.raw}", linkedTo.raw)
            }
        assertIs<Outcome.Ok<*>>(wrote)
    }

    /** The real recall: the first rows every reader (New conversation first) sees after a cold start. */
    private suspend fun Fixture.recalled(): PhoneAgentsState {
        val phones = phones()
        phones.recall()
        return phones.state.value.also { assertTrue(it.available, "the recalled rows were not published") }
    }

    private fun offered(state: PhoneAgentsState): List<String> {
        val facts = NewConversationPhoneRules.facts(state)
        return PhoneChatAgents.offer(facts, AgentId.OPENCODE).choices.map { it.id.raw }
    }

    private fun selectable(state: PhoneAgentsState): List<String> =
        NewConversationPhoneRules.facts(state).filter { it.ready }.map { it.id.raw }

    private fun customRows(state: PhoneAgentsState): List<String> =
        state.agents.map { it.id }.filter(OwnAgentRules::isOwn)

    @Test
    fun `B-AUTH-03-01 a linked B cannot pick its local-only agent while A's helper runs, also with A deleted`() =
        runTest {
            val f = fixture()
            assertIs<Outcome.Ok<*>>(f.stores.warm())
            // The original home A is gone (deleted, or never restored by the upgrade): only B and its link remain.
            f.profile(phoneB)
            f.phoneOwner(phoneB, linkedTo = homeA)
            f.ownAgent(phoneB, bOnly, "B Only")

            val helperConfig = phoneHelperConfig(f.stores, homeA.raw) {}
            assertFalse(helperConfig.contains(bOnly.raw), "A's helper unexpectedly has B's agent")

            val state = f.recalled()
            assertFalse(bOnly.raw in offered(state), "New conversation offers an agent A's helper does not have")
            assertFalse(bOnly.raw in selectable(state), "the agent A's helper does not have can be selected")
            assertEquals(emptyList<String>(), customRows(state), "a custom row the running helper cannot start")
        }

    @Test
    fun `B-AUTH-03-02 own agents stay offered when the profile owns its helper and never cross owners`() = runTest {
        val f = fixture()
        assertIs<Outcome.Ok<*>>(f.stores.warm())
        f.profile(selfC)
        f.profile(phoneB)
        f.profile(homeA)
        f.ownAgent(selfC, AgentId("own-c-agent"), "C Agent")
        // A and B both keep an agent under the same id; A also has one of its own.
        f.ownAgent(homeA, shared, "A Shared")
        f.ownAgent(homeA, AgentId("own-a-only"), "A Only")
        f.ownAgent(phoneB, shared, "B Shared")
        f.ownAgent(phoneB, bOnly, "B Only")

        // Control: C owns its helper, so its own agent is a choice after the catalog's.
        f.phoneOwner(selfC, linkedTo = null)
        val self = f.recalled()
        assertTrue("own-c-agent" in offered(self), "a self-owned custom agent is no longer offered")
        assertTrue("own-c-agent" in selectable(self), "a self-owned custom agent can no longer be selected")
        val managed = self.agents.filterNot { OwnAgentRules.isOwn(it.id) }

        // B linked to A: the catalog's rows are as before; no custom row of either owner is shown under B.
        f.phoneOwner(phoneB, linkedTo = homeA)
        val linked = f.recalled()
        assertEquals(managed, linked.agents.filterNot { OwnAgentRules.isOwn(it.id) }, "the managed rows changed")
        assertEquals(emptyList<String>(), customRows(linked), "a custom agent crossed between owners")
        assertFalse(linked.agents.any { it.name == "A Shared" || it.name == "A Only" }, "A's agents shown under B")
        assertFalse(offered(linked).any(OwnAgentRules::isOwn), "a cross-owner custom agent is offered")
    }

    @Test
    fun `B-AUTH-03-03 hiding the agent changes no saved profile, agent data, credential or ownership`() = runTest {
        val f = fixture()
        assertIs<Outcome.Ok<*>>(f.stores.warm())
        f.profile(phoneB)
        f.profile(homeA)
        f.phoneOwner(phoneB, linkedTo = homeA)
        f.ownAgent(phoneB, bOnly, "B Only")
        f.ownAgent(homeA, shared, "A Shared")
        val prefsBefore = f.stores.prefs.keys().associateWith { f.stores.prefs.get(it) }
        val secretsBefore = assertIs<Outcome.Ok<Set<String>>>(f.stores.secrets.names("")).value
        val profilesBefore = f.stores.profiles.profiles.value.map { it.profile }

        val state = f.recalled()
        phoneHelperConfig(f.stores, homeA.raw) {}

        assertFalse(bOnly.raw in offered(state), "New conversation offers an agent A's helper does not have")
        val prefsAfter = f.stores.prefs.keys().associateWith { f.stores.prefs.get(it) }
        assertEquals(prefsBefore, prefsAfter, "a preference changed")
        assertEquals(secretsBefore, assertIs<Outcome.Ok<Set<String>>>(f.stores.secrets.names("")).value)
        assertEquals(profilesBefore, f.stores.profiles.profiles.value.map { it.profile }, "a saved profile changed")
        assertEquals(PrefValue.Str(homeA.raw), f.stores.prefs.get("oc.phoneAgentOwner.${phoneB.raw}"))
        val kept = ownAgentStore(f.stores, phoneB) {}.read(phoneB)
        assertEquals(listOf(bOnly), kept.map { it.id }, "B's own agent was removed instead of hidden")
    }

    /** No last-known data is read here; only the seam is needed. */
    private class NoLastKnown : LastKnown {
        override fun <T> peek(profile: ProfileId, mark: ServerMark, shelf: CacheShelf<T>, item: String): T? = null

        override suspend fun <T> read(profile: ProfileId, mark: ServerMark, shelf: CacheShelf<T>, item: String): T? =
            null

        override suspend fun <T> write(
            profile: ProfileId,
            mark: ServerMark,
            shelf: CacheShelf<T>,
            item: String,
            value: T,
        ): Outcome<Unit> = Outcome.Ok(Unit)

        override suspend fun warm(profile: ProfileId, mark: ServerMark, shelf: CacheShelf<*>) {
            // Nothing to warm: this stub keeps no last-known data at all.
        }

        override suspend fun clear(profile: ProfileId): Outcome<Int> = Outcome.Ok(0)
    }
}
