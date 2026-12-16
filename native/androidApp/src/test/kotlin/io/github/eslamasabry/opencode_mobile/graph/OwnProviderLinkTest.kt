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
import io.github.eslamasabry.oc.engine.agents.providers.OwnProviderKeys
import io.github.eslamasabry.oc.engine.connection.ConnectionGraph
import io.github.eslamasabry.oc.engine.connection.ConnectionRegistry
import io.github.eslamasabry.oc.engine.connection.TransientOwners
import io.github.eslamasabry.oc.engine.profiles.SecretEdit
import io.github.eslamasabry.oc.engine.profiles.StoredProfile
import io.github.eslamasabry.oc.feature.agents.hub.OwnProviderSave
import io.github.eslamasabry.oc.feature.agents.hub.OwnProviderView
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
 * AUTH-04: a profile B linked to another agent home A (`oc.phoneAgentOwner.B = A`) runs A's Claude Code, which reads
 * A's settings. An own provider saved under B would never reach it, so B's page refuses own-provider edits before any
 * write, keeps what B saved, and never reports B's saved provider as the one in use. Synthetic stores, the real
 * [AppPhoneAgents.recall] and the real [AppPhoneOwnProviders]; fake values only, nothing is installed or run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OwnProviderLinkTest {
    private val phoneB = ProfileId("phone-b")
    private val homeA = ProfileId("home-a")
    private val fakeKey = "fake-key-not-real-0000"
    private lateinit var marker: File

    private class Fixture(
        val stores: PreviewStores,
        val auth: ProviderAuthRefresh,
        val build: () -> Pair<AppPhoneAgents, AppPhoneOwnProviders>,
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
        // The providers' own state runs on the test's scheduler, so advanceUntilIdle settles it.
        val scope = AppCoroutineScope(backgroundScope.coroutineContext)
        return Fixture(stores, auth) {
            val phones = AppPhoneAgents(app, dispatchers, stores, setupJobs, registry, redactor, payloads, auth)
            phones to AppPhoneOwnProviders(app, dispatchers, stores, phones, redactor, auth, scope)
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

    /** A provider record as an earlier build saved it under [owner] (endpoint and model; no key is needed here). */
    private suspend fun Fixture.savedRecord(owner: ProfileId): String {
        val json = """{"claude":{"endpoint":"https://b.example.test","model":"b-model"}}"""
        val wrote =
            stores.prefs.commit(stores.lanes.forProfile(owner)) { putString(OwnProviderKeys.providers(owner), json) }
        assertIs<Outcome.Ok<*>>(wrote)
        assertEquals(PrefValue.Str(json), stores.prefs.get(OwnProviderKeys.providers(owner)), "the seed did not land")
        return json
    }

    /** The real providers over the real phone agents, after the cold-start recall that publishes the owner. */
    private suspend fun TestScope.providers(f: Fixture): AppPhoneOwnProviders {
        val (phones, providers) = f.build()
        phones.recall()
        advanceUntilIdle()
        assertEquals(phoneB, phones.state.value.owner, "the recalled rows carry no owner")
        return providers
    }

    private fun prefsOf(f: Fixture) = f.stores.prefs.keys().associateWith { f.stores.prefs.get(it) }

    private suspend fun secretsOf(f: Fixture) = assertIs<Outcome.Ok<Set<String>>>(f.stores.secrets.names("")).value

    private fun refusedFor(answer: Outcome<*>): String? =
        ((answer as? Outcome.Ok<*>)?.value as? OwnProviderSave.Refused)?.problem?.name

    private suspend fun TestScope.linked(): Fixture {
        val f = fixture()
        assertIs<Outcome.Ok<*>>(f.stores.warm())
        f.profile(phoneB)
        f.profile(homeA)
        f.phoneOwner(phoneB, link = homeA.raw)
        return f
    }

    private fun assertNoScriptRun(f: Fixture) {
        for (owner in listOf(phoneB, homeA))
            assertEquals(0L, f.auth.ask(owner to AgentId.CLAUDE), "a settings script ran for ${owner.raw}")
    }

    @Test
    fun `B-AUTH-04-001 a linked profile's save is refused before any provider, key or settings write`() = runTest {
        val f = linked()
        val providers = providers(f)
        val prefsBefore = prefsOf(f)
        val secretsBefore = secretsOf(f)

        val answer = providers.save("claude", "https://llm.example.test", fakeKey, "glm-test")

        assertEquals("Linked", refusedFor(answer), "a save under a linked profile was not refused as linked")
        assertNull(f.stores.prefs.get(OwnProviderKeys.providers(phoneB)), "B's provider record was written")
        assertNull(f.stores.prefs.get(OwnProviderKeys.providers(homeA)), "A's provider record was written")
        assertEquals(prefsBefore, prefsOf(f), "a preference changed")
        assertEquals(secretsBefore, secretsOf(f), "a secure-store entry changed")
        assertTrue(secretsOf(f).none { it.startsWith(OwnProviderKeys.SECRETS_PREFIX) }, "a provider key was stored")
        assertNoScriptRun(f)
    }

    @Test
    fun `B-AUTH-04-002 a linked profile's remove is refused and B's saved provider stays byte for byte`() = runTest {
        val f = linked()
        val record = f.savedRecord(phoneB)
        val providers = providers(f)
        val prefsBefore = prefsOf(f)
        val secretsBefore = secretsOf(f)

        val answer: Outcome<*> = providers.remove("claude")

        assertEquals("Linked", refusedFor(answer), "a remove under a linked profile was not refused as linked")
        assertEquals(PrefValue.Str(record), f.stores.prefs.get(OwnProviderKeys.providers(phoneB)), "B's record changed")
        assertEquals(prefsBefore, prefsOf(f), "a preference changed")
        assertEquals(secretsBefore, secretsOf(f), "a secure-store entry changed")
        assertNoScriptRun(f)
    }

    @Test
    fun `B-AUTH-04-003 a linked profile's page does not report B's saved provider as the one in use`() = runTest {
        val f = linked()
        f.savedRecord(phoneB)
        val providers = providers(f)

        // The same wait that reads the unlinked profile's provider (B-AUTH-04-004) must find nothing here.
        val shown = withTimeoutOrNull(10_000) { providers.state.first { it.isNotEmpty() } }
        assertNull(shown, "B's saved provider reads as in use while Claude runs A's")
        assertEquals(emptyMap(), providers.state.value)
    }

    @Test
    fun `B-AUTH-04-004 a profile that is not linked reads its own saved provider as before`() = runTest {
        val f = fixture()
        assertIs<Outcome.Ok<*>>(f.stores.warm())
        f.profile(phoneB)
        f.profile(homeA)
        f.savedRecord(phoneB)
        // No link, a link naming the profile itself, and a value that is not a profile id: none is a link.
        for (link in listOf(null, phoneB.raw, "../home-a")) {
            f.phoneOwner(phoneB, link)
            val providers = providers(f)
            val read = withTimeoutOrNull(10_000) { providers.state.first { it.isNotEmpty() } } ?: providers.state.value

            assertEquals(
                mapOf("claude" to OwnProviderView("https://b.example.test", "b-model")),
                read,
                "the unlinked profile's provider no longer reads (link=$link)",
            )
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
