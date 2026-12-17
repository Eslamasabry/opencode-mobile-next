package io.github.eslamasabry.oc.feature.team.presentation

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.team.TeamCommand
import io.github.eslamasabry.oc.engine.team.TeamCommandResult
import io.github.eslamasabry.oc.engine.team.TeamConfig
import io.github.eslamasabry.oc.engine.team.TeamEngine
import io.github.eslamasabry.oc.engine.team.TeamHost
import io.github.eslamasabry.oc.engine.team.TeamHostMode
import io.github.eslamasabry.oc.engine.team.TeamPhase
import io.github.eslamasabry.oc.engine.team.TeamProvider
import io.github.eslamasabry.oc.engine.team.TeamRead
import io.github.eslamasabry.oc.engine.team.fleet.FleetEngine
import io.github.eslamasabry.oc.engine.team.fleet.FleetFrame
import io.github.eslamasabry.oc.engine.team.fleet.FleetReply
import io.github.eslamasabry.oc.engine.team.fleet.FleetStreamEnd
import io.github.eslamasabry.oc.engine.team.fleet.FleetTransport
import io.github.eslamasabry.oc.engine.team.fleet.FleetTransports
import io.github.eslamasabry.oc.feature.team.FIXED_CLOCK
import io.github.eslamasabry.oc.feature.team.FakeNav
import io.github.eslamasabry.oc.feature.team.READY_HEALTH
import io.github.eslamasabry.oc.feature.team.team
import io.github.eslamasabry.oc.ui.routes.TeamRoute
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class FleetAgentsLoadingTest {
    private val dispatcher = StandardTestDispatcher()
    private val pid = ProfileId("p1")
    private val computerConfig =
        TeamConfig(TeamProvider.GasCity, "http://name.ts.net:8372", "main", TeamHostMode.Computer)
    private val phoneConfig =
        TeamConfig(TeamProvider.PhoneEngine, "http://127.0.0.1:4098", hostMode = TeamHostMode.Phone)

    private class StubHost(
        private val teamConfig: TeamConfig?,
        private val workspaceResult: Outcome<TeamRead> = Outcome.Failed(Failure.Unexpected()),
    ) : TeamHost {
        override suspend fun config(profileId: String): TeamConfig? = teamConfig

        override suspend fun workspace(profileId: String, config: TeamConfig): Outcome<TeamRead> = workspaceResult

        override suspend fun command(
            profileId: String,
            config: TeamConfig,
            command: TeamCommand,
            body: Map<String, Any?>,
        ): Outcome<TeamCommandResult> = error("no command")
    }

    private class StubTransports(private val routes: Map<String, String>?) : FleetTransports {
        override fun open(baseUrl: String): FleetTransport =
            object : FleetTransport {
                override suspend fun get(
                    path: String,
                    query: List<Pair<String, String>>,
                    timeoutMs: Long,
                ): FleetReply =
                    when {
                        routes == null -> FleetReply.Unreachable()
                        path in routes -> FleetReply.Answered(200, routes.getValue(path))
                        else -> FleetReply.Answered(404, """{"status":404}""")
                    }

                override suspend fun send(
                    method: String,
                    path: String,
                    body: Map<String, Any?>?,
                    requestId: String,
                    idempotencyKey: String?,
                ): FleetReply = FleetReply.Unreachable()

                override suspend fun stream(
                    path: String,
                    lastEventId: String?,
                    stallMs: Long,
                    onFrame: suspend (FleetFrame) -> Unit,
                ): FleetStreamEnd {
                    awaitCancellation()
                }

                override fun close() = Unit
            }
    }

    private fun cityRoutes(): Map<String, String> {
        val city = "/v0/city/main"
        return mapOf(
            "/health" to """{"status":"ok","version":"1.4.1","city":"main"}""",
            "/v0/cities" to """{"items":[{"name":"main","running":true}]}""",
            "$city/health" to """{"status":"ok","version":"1.4.1","city":"main"}""",
            "$city/status" to """{"name":"main","rig_details":[{"name":"app","path":"/src/app"}]}""",
            "$city/runs" to """{"runs":[]}""",
            "$city/convoys" to """{"items":[{"id":"c-1","title":"Fix login","status":"open"}]}""",
            "$city/beads" to """{"items":[]}""",
            "$city/pending" to """{"items":[]}""",
            "$city/agents" to """{"items":[{"name":"app/polecat-1","state":"active","running":true}]}""",
            "$city/sessions" to """{"items":[]}""",
            "$city/usage" to """{"available":false}""",
        )
    }

    private fun runVm(engine: TeamEngine, runId: String): FleetRunViewModel =
        FleetRunViewModel(TeamRoute.FleetRun(pid, runId), engine, FakeNav(), FIXED_CLOCK, Redactor())

    private fun agentVm(engine: TeamEngine, agentId: String): FleetAgentViewModel =
        FleetAgentViewModel(TeamRoute.FleetAgent(pid, agentId), engine, FakeNav(), FIXED_CLOCK, Redactor())

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `TEAM-05-001 loading team shows starting for run, failed after failed load, missing without run`() =
        runTest(dispatcher) {
            val failingEngine =
                TeamEngine(StubHost(computerConfig), fleet = FleetEngine(StubTransports(null), FIXED_CLOCK))
            val failingVm = runVm(failingEngine, "r-42")
            backgroundScope.launch { failingVm.state.collect {} }
            runCurrent()
            assertEquals(TeamPhase.Loading, failingEngine.state(pid.raw).value.phase)
            assertNotEquals(FleetRunKind.Missing, failingVm.state.value.ui.kind, "loading team never shows Missing")
            assertEquals(FleetRunKind.Starting, failingVm.state.value.ui.kind)
            assertEquals("r-42", failingVm.state.value.ui.id)

            failingEngine.refresh(pid.raw)
            runCurrent()
            assertEquals(FleetRunKind.Failed, failingVm.state.value.ui.kind)

            val readyEngine =
                TeamEngine(StubHost(computerConfig), fleet = FleetEngine(StubTransports(cityRoutes()), FIXED_CLOCK))
            val missingVm = runVm(readyEngine, "no-such-run")
            val presentVm = runVm(readyEngine, "c-1")
            backgroundScope.launch { missingVm.state.collect {} }
            backgroundScope.launch { presentVm.state.collect {} }
            runCurrent()
            assertEquals(FleetRunKind.Starting, missingVm.state.value.ui.kind)
            assertEquals(FleetRunKind.Starting, presentVm.state.value.ui.kind)

            readyEngine.refresh(pid.raw)
            runCurrent()
            assertEquals(FleetRunKind.Missing, missingVm.state.value.ui.kind)
            assertEquals(FleetRunKind.Ready, presentVm.state.value.ui.kind)
        }

    @Test
    fun `TEAM-05-002 non-computer phases show missing for run and loading agent shows starting`() =
        runTest(dispatcher) {
            val offEngine = TeamEngine(StubHost(null))
            val offVm = runVm(offEngine, "r-1")
            backgroundScope.launch { offVm.state.collect {} }
            offEngine.refresh(pid.raw)
            runCurrent()
            assertEquals(TeamPhase.Off, offEngine.state(pid.raw).value.phase)
            assertEquals(FleetRunKind.Missing, offVm.state.value.ui.kind)

            val phoneOffEngine = TeamEngine(StubHost(phoneConfig, Outcome.Failed(Failure.Unexpected())))
            val phoneOffVm = runVm(phoneOffEngine, "r-1")
            backgroundScope.launch { phoneOffVm.state.collect {} }
            phoneOffEngine.refresh(pid.raw)
            runCurrent()
            assertEquals(TeamPhase.PhoneOff, phoneOffEngine.state(pid.raw).value.phase)
            assertEquals(FleetRunKind.Missing, phoneOffVm.state.value.ui.kind)

            val phoneReadyEngine = TeamEngine(StubHost(phoneConfig, Outcome.Ok(TeamRead(READY_HEALTH, team()))))
            val phoneReadyVm = runVm(phoneReadyEngine, "r-1")
            backgroundScope.launch { phoneReadyVm.state.collect {} }
            phoneReadyEngine.refresh(pid.raw)
            runCurrent()
            assertEquals(TeamPhase.Ready, phoneReadyEngine.state(pid.raw).value.phase)
            assertEquals(FleetRunKind.Missing, phoneReadyVm.state.value.ui.kind)

            val agentEngine =
                TeamEngine(StubHost(computerConfig), fleet = FleetEngine(StubTransports(cityRoutes()), FIXED_CLOCK))
            val missingAgentVm = agentVm(agentEngine, "no-such-agent")
            backgroundScope.launch { missingAgentVm.state.collect {} }
            runCurrent()
            assertEquals(TeamPhase.Loading, agentEngine.state(pid.raw).value.phase)
            assertNotEquals(FleetAgentKind.Missing, missingAgentVm.state.value.ui.kind, "loading never shows Missing")
            assertEquals(FleetAgentKind.Starting, missingAgentVm.state.value.ui.kind)
            assertEquals("no-such-agent", missingAgentVm.state.value.ui.id)

            agentEngine.refresh(pid.raw)
            runCurrent()
            assertEquals(FleetAgentKind.Missing, missingAgentVm.state.value.ui.kind)
        }
}
