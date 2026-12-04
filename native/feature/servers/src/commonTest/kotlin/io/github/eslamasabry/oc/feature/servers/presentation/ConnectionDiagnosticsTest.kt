package io.github.eslamasabry.oc.feature.servers.presentation

import io.github.eslamasabry.oc.core.common.CertificateWhy
import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.NetworkWhy
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.SignInWhy
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.core.domain.ProbeResult
import io.github.eslamasabry.oc.core.domain.capabilities.ServerCapabilities
import io.github.eslamasabry.oc.core.model.BackendKind
import io.github.eslamasabry.oc.engine.connection.SavedServer
import io.github.eslamasabry.oc.engine.connection.ServerConnections
import io.github.eslamasabry.oc.feature.servers.NoServerRows
import io.github.eslamasabry.oc.ui.routes.AppNavigator
import io.github.eslamasabry.oc.ui.routes.AppRoute
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlin.time.TimeMark
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionDiagnosticsTest {
    private val id = ProfileId("srv-1")
    private val ref = ConversationRef(id, SessionId("s-1"))

    private inner class FakeConnections : ServerConnections {
        override val servers = MutableStateFlow<ImmutableList<SavedServer>>(persistentListOf())
        override val busy = MutableStateFlow(false)

        override suspend fun save(
            name: String,
            address: String,
            username: String,
            password: String,
            allowCleartext: Boolean,
        ): Outcome<ProfileId> = Outcome.Ok(id)

        override suspend fun connect(id: ProfileId): Outcome<Unit> = Outcome.Ok(Unit)

        override suspend fun createConversation(profile: ProfileId?): Outcome<ConversationRef> =
            Outcome.Ok(ref)

        override suspend fun remove(id: ProfileId): Outcome<Unit> = Outcome.Ok(Unit)
    }

    private class FakeNavigator : AppNavigator {
        override val top = MutableStateFlow<AppRoute?>(null)

        override fun open(route: AppRoute) {
            top.value = route
        }

        override fun openChat(ref: ConversationRef, focusComposer: Boolean) = Unit

        override fun land() = Unit

        override fun replaceRoot(root: AppRoute) {
            top.value = root
        }

        override fun back() = Unit
    }

    private class FakeChecker(
        private val time: TestTimeSource,
        private val run: suspend (ProfileId) -> Outcome<ConnectionCheckFacts>,
    ) : ServerConnectionCheck {
        override suspend fun inspect(id: ProfileId): Outcome<ConnectionCheckFacts> = run(id)

        override fun now(): TimeMark = time.markNow()
    }

    @BeforeTest fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun clearMain() = Dispatchers.resetMain()

    private fun finishFailure(failure: Failure, tailnet: Boolean = false): ConnectionCheckUi =
        ConnectionCheckUi(id, "Desk", tailnet = tailnet)
            .finish(
                ConnectionCheckFacts(
                    probe = Outcome.Failed(failure),
                    stream = ConnectionCheckStream.NotConnected,
                    elapsedMs = 0,
                )
            )

    private fun assertAddressFailed(ui: ConnectionCheckUi, reason: ConnectionCheckReason) {
        assertEquals(
            ConnectionCheckResult(ConnectionCheckState.Fail, reason),
            ui.results.getValue(ConnectionCheckStep.Address),
        )
        for (later in listOf(
            ConnectionCheckStep.SignIn,
            ConnectionCheckStep.Version,
            ConnectionCheckStep.LiveUpdates,
            ConnectionCheckStep.Speed,
        )) {
            assertEquals(
                ConnectionCheckResult(
                    ConnectionCheckState.Skipped,
                    ConnectionCheckReason.EarlierFailed,
                ),
                ui.results.getValue(later),
            )
        }
    }

    @Test
    fun `B-SRV-330 each NetworkWhy and TimedOut gives its own reason on a normal address`() {
        val cases = listOf(
            Failure.Network(NetworkWhy.Offline) to ConnectionCheckReason.Offline,
            Failure.Network(NetworkWhy.Dns) to ConnectionCheckReason.NameNotFound,
            Failure.Network(NetworkWhy.Refused) to ConnectionCheckReason.Refused,
            Failure.Network(NetworkWhy.NoRoute) to ConnectionCheckReason.NoRoute,
            Failure.Network(NetworkWhy.Reset) to ConnectionCheckReason.Reset,
            Failure.Network(NetworkWhy.Unknown) to ConnectionCheckReason.Unreachable,
            Failure.ComputerDidNotAnswer() to ConnectionCheckReason.Unreachable,
            Failure.TimedOut() to ConnectionCheckReason.TimedOut,
        )
        for ((failure, expected) in cases) {
            assertAddressFailed(finishFailure(failure, tailnet = false), expected)
        }
    }

    @Test
    fun `B-SRV-331 Tailscale variants map DNS and unreachable causes to Tailscale reasons`() {
        val cases = listOf(
            Failure.Network(NetworkWhy.Dns) to ConnectionCheckReason.TailnetName,
            Failure.Network(NetworkWhy.NoRoute) to ConnectionCheckReason.TailnetUnreachable,
            Failure.Network(NetworkWhy.Unknown) to ConnectionCheckReason.TailnetUnreachable,
            Failure.ComputerDidNotAnswer() to ConnectionCheckReason.TailnetUnreachable,
            Failure.TimedOut() to ConnectionCheckReason.TailnetUnreachable,
            Failure.Network(NetworkWhy.Offline) to ConnectionCheckReason.Offline,
            Failure.Network(NetworkWhy.Refused) to ConnectionCheckReason.Refused,
            Failure.Network(NetworkWhy.Reset) to ConnectionCheckReason.Reset,
        )
        for ((failure, expected) in cases) {
            assertAddressFailed(finishFailure(failure, tailnet = true), expected)
        }
    }

    @Test
    fun `B-SRV-332 three certificate reasons map to distinct Address failures`() {
        val cases = listOf(
            Failure.Certificate(CertificateWhy.Changed) to ConnectionCheckReason.CertificateChanged,
            Failure.Certificate(CertificateWhy.Expired) to ConnectionCheckReason.CertificateExpired,
            Failure.Certificate(CertificateWhy.Untrusted) to
                ConnectionCheckReason.CertificateUntrusted,
        )
        for ((failure, expected) in cases) {
            assertAddressFailed(finishFailure(failure), expected)
        }
    }

    @Test
    fun `B-SRV-333 HostNotAllowed and Forbidden fail SignIn with Address passed`() {
        val cases = listOf(
            Failure.SignIn(SignInWhy.HostNotAllowed) to ConnectionCheckReason.HostNotAllowed,
            Failure.SignIn(SignInWhy.Forbidden) to ConnectionCheckReason.Forbidden,
            Failure.SignIn(SignInWhy.PasswordMissing) to ConnectionCheckReason.NeedsPassword,
            Failure.SignIn(SignInWhy.TokenMissing) to ConnectionCheckReason.NeedsPassword,
            Failure.SignIn(SignInWhy.PasswordRejected) to ConnectionCheckReason.PasswordRejected,
            Failure.SignIn(SignInWhy.TokenRejected) to ConnectionCheckReason.PasswordRejected,
        )
        for ((failure, expected) in cases) {
            val ui = finishFailure(failure)
            assertEquals(
                ConnectionCheckResult(ConnectionCheckState.Pass, ConnectionCheckReason.Ok),
                ui.results.getValue(ConnectionCheckStep.Address),
            )
            assertEquals(
                ConnectionCheckResult(ConnectionCheckState.Fail, expected),
                ui.results.getValue(ConnectionCheckStep.SignIn),
            )
            for (later in listOf(
                ConnectionCheckStep.Version,
                ConnectionCheckStep.LiveUpdates,
                ConnectionCheckStep.Speed,
            )) {
                assertEquals(
                    ConnectionCheckResult(
                        ConnectionCheckState.Skipped,
                        ConnectionCheckReason.EarlierFailed,
                    ),
                    ui.results.getValue(later),
                )
            }
        }
    }

    @Test
    fun `B-SRV-334 ts-net and 100-x servers give Tailscale reasons and 192-0-2-10 does not`() =
        runTest {
            val time = TestTimeSource()
            val tsNet = SavedServer(ProfileId("ts"), "Magic", "https://name.ts.net", false)
            val cgNat = SavedServer(ProfileId("ip"), "TailIP", "http://100.64.0.1:4096", false)
            val normal = SavedServer(ProfileId("lan"), "Normal", "http://192.0.2.10:4096", false)
            val connections = FakeConnections()
            connections.servers.value = persistentListOf(tsNet, cgNat, normal)
            val checker =
                FakeChecker(time) { Outcome.Failed(Failure.Network(NetworkWhy.Dns)) }
            val vm =
                ServersViewModel(
                    route = null,
                    connections = connections,
                    nav = FakeNavigator(),
                    rows = NoServerRows,
                    connectionChecks = setOf(checker),
                )
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }

            vm.checkConnection(tsNet.id)
            assertEquals(
                ConnectionCheckReason.TailnetName,
                vm.state.value.lastCheckFor(tsNet)?.result?.reason,
            )

            vm.checkConnection(cgNat.id)
            assertEquals(
                ConnectionCheckReason.TailnetName,
                vm.state.value.lastCheckFor(cgNat)?.result?.reason,
            )

            vm.checkConnection(normal.id)
            assertEquals(
                ConnectionCheckReason.NameNotFound,
                vm.state.value.lastCheckFor(normal)?.result?.reason,
            )
        }

    @Test
    fun `B-SRV-335 success records latencyMs and checkedAt without leaking address in toString`() =
        runTest {
            val time = TestTimeSource()
            val server = SavedServer(id, "Studio", "https://studio.example.test:4096", true)
            val connections = FakeConnections()
            connections.servers.value = persistentListOf(server)
            val probe = ProbeResult(BackendKind.OpenCode2, "2.1.0", ServerCapabilities())
            val checker =
                FakeChecker(time) {
                    Outcome.Ok(ConnectionCheckFacts(Outcome.Ok(probe), ConnectionCheckStream.Live, 120L))
                }
            val vm =
                ServersViewModel(
                    route = null,
                    connections = connections,
                    nav = FakeNavigator(),
                    rows = NoServerRows,
                    connectionChecks = setOf(checker),
                )
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }

            vm.checkConnection(id)
            val recorded = assertNotNull(vm.state.value.lastCheckFor(server))
            assertEquals(ConnectionCheckStep.Address, recorded.step)
            assertEquals(ConnectionCheckState.Pass, recorded.result.state)
            assertEquals(ConnectionCheckReason.Ok, recorded.result.reason)
            assertEquals(120L, recorded.latencyMs)
            assertEquals(0L, recorded.checkedAt.elapsedNow().inWholeMinutes)
            time += 5.minutes
            assertEquals(5L, recorded.checkedAt.elapsedNow().inWholeMinutes)
            assertFalse(recorded.toString().contains("studio.example.test"))
        }

    @Test
    fun `B-SRV-336 failure records the cause with latencyMs null`() = runTest {
        val time = TestTimeSource()
        val server = SavedServer(id, "Desk", "http://192.0.2.10:4096", false)
        val connections = FakeConnections()
        connections.servers.value = persistentListOf(server)
        val checker =
            FakeChecker(time) {
                Outcome.Ok(
                    ConnectionCheckFacts(
                        probe = Outcome.Failed(Failure.Network(NetworkWhy.Refused)),
                        stream = ConnectionCheckStream.NotConnected,
                        elapsedMs = 45L,
                    )
                )
            }
        val vm =
            ServersViewModel(
                route = null,
                connections = connections,
                nav = FakeNavigator(),
                rows = NoServerRows,
                connectionChecks = setOf(checker),
            )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }

        vm.checkConnection(id)
        val recorded = assertNotNull(vm.state.value.lastCheckFor(server))
        assertEquals(ConnectionCheckStep.Address, recorded.step)
        assertEquals(ConnectionCheckState.Fail, recorded.result.state)
        assertEquals(ConnectionCheckReason.Refused, recorded.result.reason)
        assertNull(recorded.latencyMs)
    }

    @Test
    fun `B-SRV-337 changed address hides old result and closing before answer records nothing`() =
        runTest {
            val time = TestTimeSource()
            val original = SavedServer(id, "Desk", "https://old.example.test", false)
            val moved = SavedServer(id, "Desk", "https://new.example.test", false)
            val connections = FakeConnections()
            connections.servers.value = persistentListOf(original)
            val gate = CompletableDeferred<Outcome<ConnectionCheckFacts>>()
            var answer: Outcome<ConnectionCheckFacts>? = null
            val checker = FakeChecker(time) { answer ?: gate.await() }
            val vm =
                ServersViewModel(
                    route = null,
                    connections = connections,
                    nav = FakeNavigator(),
                    rows = NoServerRows,
                    connectionChecks = setOf(checker),
                )
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }

            // Closing before the probe answers stores nothing.
            vm.checkConnection(id)
            vm.closeConnectionCheck()
            gate.complete(Outcome.Failed(Failure.TimedOut()))
            assertNull(vm.state.value.lastCheckFor(original))
            assertNull(vm.state.value.lastChecks[id])

            // Changed refusal also stores nothing.
            answer = Outcome.Failed(Failure.Refused(RefusalReason.OriginChanged))
            vm.checkConnection(id)
            assertNull(vm.state.value.lastChecks[id])

            // A stored result is hidden once the server address changes.
            answer = Outcome.Failed(Failure.TimedOut())
            vm.checkConnection(id)
            assertNotNull(vm.state.value.lastCheckFor(original))
            connections.servers.value = persistentListOf(moved)
            assertNull(vm.state.value.lastCheckFor(moved))
        }
}
