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
import io.github.eslamasabry.oc.engine.agents.providers.HelperReload
import io.github.eslamasabry.oc.engine.agents.providers.OwnAgentKeys
import io.github.eslamasabry.oc.engine.connection.ConnectionGraph
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.engine.connection.TransientOwners
import io.github.eslamasabry.oc.engine.profiles.SecretEdit
import io.github.eslamasabry.oc.engine.profiles.StoredProfile
import io.github.eslamasabry.oc.feature.agents.hub.OwnAgentPickup
import io.github.eslamasabry.oc.feature.agents.hub.OwnAgentSave
import io.github.eslamasabry.opencode_mobile.BuiltinLinux
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * AUTH-05: a profile B linked to another agent home A (`oc.phoneAgentOwner.B = A`) runs A's helper, which reads only
 * A's own agents. An own agent saved, installed, checked or removed under B would never reach it, so B refuses those
 * before any store, secret, script or helper step, keeps what B saved, and shows none of B's agents. Synthetic stores,
 * the real [AppPhoneAgents.recall] and the real [AppPhoneOwnAgents] over a counting [OwnAgentLinux]: nothing is
 * installed or run. The secure store needs the Android key store, which this test runtime lacks, so the seeded record
 * carries value names only and the secure store is compared by its entry names.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OwnAgentLinkTest {
    private val phoneB = ProfileId("phone-b")
    private val homeA = ProfileId("home-a")
    private val seeded = "own-b-agent"
    private lateinit var marker: File

    /** Counts what the own agents ask of the phone's Linux; never keeps a script's input (it carries values). */
    private class CountingLinux : OwnAgentLinux {
        val runs = mutableListOf<String>()
        var reloads = 0

        override suspend fun run(script: String, timeoutSeconds: Int, stdin: String): Outcome<Int> {
            runs += if ("NPM_CONFIG_PREFIX" in script) "install" else if ("initialize" in script) "check" else "other"
            return Outcome.Ok(0)
        }

        override fun reload(owner: ProfileId): HelperReload {
            reloads++
            // A helper that does not run takes the change at its next start.
            return HelperReload(
                running = { false },
                busy = { false },
                stopGuarded = { true },
                start = { error("a helper that does not run is not started") },
            )
        }
    }

    private class Fixture(
        val stores: PreviewStores,
        val linux: CountingLinux,
        val build: () -> Pair<AppPhoneAgents, AppPhoneOwnAgents>,
    )

    @BeforeTest
    fun linuxInstalled() {
        // The phone's Linux reads as installed (its ready marker only), so the recalled rows carry their owner.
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
        val idle = TestDispatchers(StandardTestDispatcher())
        val idleScope = AppCoroutineScope(SupervisorJob() + idle.default)
        val build = AppBuildInfo("3.0.2", 10130, Channel.Preview, debuggable = true)
        val migration = MigrationWiring(app, build, redactor, idleScope, dispatchers, TestClock())
        val stores = PreviewStores(app, dispatchers, redactor, StateMigrationGate.alwaysOpen(), migration, build)
        val payloads = PhonePayloadGuard(app, stores, dispatchers, TransientOwners(), redactor, NoLastKnown())
        val setupJobs = NativeAgentSetupJobs(app, stores, dispatchers, payloads)
        val registry =
            ConnectionRegistry(
                emptySet(),
                ConnectionGraph.Factory { _, _, _ -> error("no connection is opened in this test") },
                idleScope,
                idle,
            )
        val auth = ProviderAuthRefresh()
        val linux = CountingLinux()
        // The own agents' state runs on the test's scheduler, so advanceUntilIdle settles it.
        val scope = AppCoroutineScope(backgroundScope.coroutineContext)
        return Fixture(stores, linux) {
            val phones = AppPhoneAgents(app, dispatchers, stores, setupJobs, registry, redactor, payloads, auth)
            phones to AppPhoneOwnAgents(dispatchers, stores, phones, redactor, linux, scope)
        }
    }

    private suspend fun Fixture.profile(id: ProfileId) {
        val saved =
            stores.profiles.upsert(
                StoredProfile(id, "This phone", "http://127.0.0.1:4098", backend = BackendKind.OpenCode2),
                SecretEdit.Keep,
            )
        assertIs<Outcome.Ok<*>>(saved, "the synthetic profile ${id.raw} was not saved")
    }

    /** This phone's server is [owner]; [link] is the raw `oc.phoneAgentOwner.<owner>` value, null for none. */
    private suspend fun Fixture.phoneOwner(owner: ProfileId, link: String?) {
        val wrote =
            stores.prefs.commit(stores.lanes.app) {
                putString("oc.builtinServerOwner", owner.raw)
                if (link != null) putString("oc.phoneAgentOwner.${owner.raw}", link)
                else remove("oc.phoneAgentOwner.${owner.raw}")
            }
        assertIs<Outcome.Ok<*>>(wrote)
    }

    /** An own agent as an earlier build saved it under [owner] (value names only; see the class note). */
    private suspend fun Fixture.savedRecord(owner: ProfileId): String {
        val json =
            """[{"id":"$seeded","name":"B agent","start":["b-agent","--acp"],"install":"npm i -g b-agent",""" +
                """"env":["B_KEY"]}]"""
        val wrote = stores.prefs.commit(stores.lanes.forProfile(owner)) { putString(OwnAgentKeys.agents(owner), json) }
        assertIs<Outcome.Ok<*>>(wrote)
        assertEquals(PrefValue.Str(json), stores.prefs.get(OwnAgentKeys.agents(owner)), "the seed did not land")
        return json
    }

    /** The real own agents over the real phone agents, after the cold-start recall that publishes the owner. */
    private suspend fun TestScope.ownAgents(f: Fixture): AppPhoneOwnAgents {
        val (phones, agents) = f.build()
        phones.recall()
        advanceUntilIdle()
        assertEquals(phoneB, phones.state.value.owner, "the recalled rows carry no owner")
        return agents
    }

    private fun prefsOf(f: Fixture) = f.stores.prefs.keys().associateWith { f.stores.prefs.get(it) }

    private suspend fun secretsOf(f: Fixture) = assertIs<Outcome.Ok<Set<String>>>(f.stores.secrets.names("")).value

    private fun refusedFor(answer: Outcome<*>): String? =
        ((answer as? Outcome.Ok<*>)?.value as? OwnAgentSave.Refused)?.problem?.name

    private suspend fun TestScope.linked(): Fixture {
        val f = fixture()
        assertIs<Outcome.Ok<*>>(f.stores.warm())
        f.profile(phoneB)
        f.profile(homeA)
        f.phoneOwner(phoneB, link = homeA.raw)
        return f
    }

    private fun assertNothingAsked(f: Fixture, agents: AppPhoneOwnAgents) {
        assertEquals(emptyList(), f.linux.runs, "a script ran in the phone's Linux")
        assertEquals(0, f.linux.reloads, "the helper was asked to take a change")
        assertEquals(OwnAgentPickup.None, agents.pickup.value, "a pickup was reported")
    }

    @Test
    fun `B-AUTH-05-001 a linked profile's save is refused before any own-agent record, value or helper step`() =
        runTest {
            val f = linked()
            val agents = ownAgents(f)
            val prefsBefore = prefsOf(f)
            val secretsBefore = secretsOf(f)

            val answer = agents.save(null, "Mine", "mine --acp", "", emptyList())

            assertNull(f.stores.prefs.get(OwnAgentKeys.agents(phoneB)), "B's own-agent record was written")
            assertNull(f.stores.prefs.get(OwnAgentKeys.agents(homeA)), "A's own-agent record was written")
            assertEquals("Linked", refusedFor(answer), "a save under a linked profile was not refused as linked")
            assertEquals(prefsBefore, prefsOf(f), "a preference changed")
            assertEquals(secretsBefore, secretsOf(f), "a secure-store entry changed")
            assertTrue(secretsOf(f).none { it.startsWith(OwnAgentKeys.ENV_PREFIX) }, "own-agent values were stored")
            assertNothingAsked(f, agents)
        }

    @Test
    fun `B-AUTH-05-002 a linked profile's install, check and remove are refused and B's record stays as it was`() =
        runTest {
            val f = linked()
            val record = f.savedRecord(phoneB)
            val agents = ownAgents(f)
            val prefsBefore = prefsOf(f)
            val secretsBefore = secretsOf(f)

            val install: Outcome<*> = agents.install(seeded)
            val check: Outcome<*> = agents.check(seeded)
            val remove: Outcome<*> = agents.remove(seeded)

            assertEquals("Linked", refusedFor(install), "an install under a linked profile was not refused as linked")
            assertEquals("Linked", refusedFor(check), "a check under a linked profile was not refused as linked")
            assertEquals("Linked", refusedFor(remove), "a remove under a linked profile was not refused as linked")
            assertEquals(PrefValue.Str(record), f.stores.prefs.get(OwnAgentKeys.agents(phoneB)), "B's record changed")
            assertEquals(prefsBefore, prefsOf(f), "a preference changed")
            assertEquals(secretsBefore, secretsOf(f), "a secure-store entry changed")
            assertNothingAsked(f, agents)
        }

    @Test
    fun `B-AUTH-05-003 a linked profile's page lists none of B's saved own agents`() = runTest {
        val f = linked()
        f.savedRecord(phoneB)
        val agents = ownAgents(f)

        // The same wait that reads the unlinked profile's agents (B-AUTH-05-004) must find nothing here.
        val shown = withTimeoutOrNull(10_000) { agents.state.first { it.isNotEmpty() } }
        assertNull(shown, "B's saved own agent is listed while the helper runs A's")
        assertEquals(emptyList(), agents.state.value)
    }

    @Test
    fun `B-AUTH-05-004 a profile that is not linked saves, installs, checks, removes and picks up as before`() =
        runTest {
            val f = fixture()
            assertIs<Outcome.Ok<*>>(f.stores.warm())
            f.profile(phoneB)
            f.profile(homeA)
            // No link, a link naming the profile itself, and a value that is not a profile id: none is a link.
            for (link in listOf(null, phoneB.raw, "../home-a")) {
                f.phoneOwner(phoneB, link)
                f.savedRecord(phoneB)
                val agents = ownAgents(f)
                val runsBefore = f.linux.runs.size
                val reloadsBefore = f.linux.reloads
                val read = withTimeoutOrNull(10_000) { agents.state.first { it.isNotEmpty() } } ?: agents.state.value
                assertEquals(listOf(seeded), read.map { it.id }, "the unlinked profile's agents no longer read ($link)")

                val saved = assertIs<Outcome.Ok<*>>(agents.save(null, "Mine", "mine --acp", "", emptyList()))
                assertIs<OwnAgentSave.Saved>(saved.value, "an unlinked save was not saved ($link)")
                assertEquals(OwnAgentPickup.Ready, agents.pickup.value, "the save was not picked up ($link)")
                assertIs<Outcome.Ok<*>>(agents.install(seeded), "an unlinked install did not run ($link)")
                assertIs<Outcome.Ok<*>>(agents.check(seeded), "an unlinked check did not run ($link)")
                assertEquals(listOf("install", "check"), f.linux.runs.drop(runsBefore), "the scripts changed ($link)")
                assertIs<Outcome.Ok<*>>(agents.remove(seeded), "an unlinked remove failed ($link)")
                val left = (f.stores.prefs.get(OwnAgentKeys.agents(phoneB)) as? PrefValue.Str)?.value.orEmpty()
                assertTrue(seeded !in left && "own-mine" in left, "the remove did not act on B's record ($link)")
                assertEquals(reloadsBefore + 2, f.linux.reloads, "save and remove were not both picked up ($link)")
            }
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
