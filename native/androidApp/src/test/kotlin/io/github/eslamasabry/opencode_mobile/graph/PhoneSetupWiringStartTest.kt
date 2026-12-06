package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.testing.TestDispatchers
import io.github.eslamasabry.oc.engine.agents.AgentId
import io.github.eslamasabry.oc.engine.linuxsetup.HostReply
import io.github.eslamasabry.oc.engine.linuxsetup.SetupNotificationTexts
import io.github.eslamasabry.oc.engine.linuxsetup.SetupRunResult
import io.github.eslamasabry.oc.engine.linuxsetup.SetupRunnerSpec
import io.github.eslamasabry.opencode_mobile.SetupRunner
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PhoneSetupWiringStartTest {
    private val startRefused = "Phone setup could not start safely. Continue setup to try again."
    private val statusRefused = "The saved setup could not be read. Try Continue setup."

    private fun words() =
        RunnerHostWords(
            labels = emptyMap(),
            starting = "Starting OpenCode",
            texts = SetupRunner.Texts("Phone setup", "Setting up", "{percent}%", "Done", "Stopped"),
            startRefused = startRefused,
            statusRefused = statusRefused,
        )

    private fun spec() =
        SetupRunnerSpec(
            id = "opencode",
            script = "true",
            native = false,
            step = false,
            weight = 10.0,
            skipped = false,
            version = null,
            stage = null,
            labels = emptyMap(),
            data = emptyMap(),
        )

    @Test
    fun `B-SETUP-JOIN-006 a refused start carries no exception text and logs only the class`() =
        runTest {
            val logged = mutableListOf<String>()
            val dispatchers = TestDispatchers(StandardTestDispatcher(testScheduler))
            val host =
                RunnerSetupHost(
                    dispatchers = dispatchers,
                    ops =
                        RunnerHostOps(
                            linuxInstalled = { true },
                            runScript = { Outcome.Ok(SetupRunResult(0, "")) },
                            readStatus = { throw IllegalStateException("private status secret") },
                            startRunner = { _, _, _, _ ->
                                throw IllegalStateException("private start secret")
                            },
                            beginMutation = { Outcome.Ok({}) },
                            loadWords = ::words,
                        ),
                    log = { logged += it() },
                )

            val startReply = host.startSetup("job-2", listOf(spec()), emptyMap(), SetupNotificationTexts())
            val startRefusal = assertIs<HostReply.Refused>(startReply)
            assertEquals(startRefused, startRefusal.message)
            assertFalse(startRefusal.message.contains("Exception"), startRefusal.message)
            assertFalse(startRefusal.message.contains("private"), startRefusal.message)

            val statusReply = host.setupStatus()
            val statusRefusal = assertIs<HostReply.Refused>(statusReply)
            assertEquals(statusRefused, statusRefusal.message)
            assertFalse(statusRefusal.message.contains("Exception"), statusRefusal.message)
            assertFalse(statusRefusal.message.contains("private"), statusRefusal.message)

            assertEquals(2, logged.size)
            assertTrue(logged[0].contains("IllegalStateException"), logged[0])
            assertFalse(logged[0].contains("private"), logged[0])
            assertTrue(logged[1].contains("IllegalStateException"), logged[1])
            assertFalse(logged[1].contains("private"), logged[1])
        }

    @Test
    fun `B-SETUP-JOIN-008 NativeAgentSetupJobs start does not start a second runner job while phone setup runs`() {
        val owner = ProfileId("phone-owner")
        val agent = AgentId("codex")
        var startedJobs = 0

        // Phone setup runs (no agentOwner/agentId): must not call runner.start and must return SlotBusy.
        val busy =
            NativeAgentSetupJobs.handOffAgentStart(
                owner = owner,
                agent = agent,
                isRunning = { true },
                runningJob = {
                    NativeAgentSetupJobs.RunningAgentJob(state = "running", agentOwner = null, agentId = null)
                },
                startRunner = { startedJobs++ },
            )
        assertEquals(0, startedJobs)
        val failed = assertIs<Outcome.Failed>(busy)
        val runtime = assertIs<Failure.Runtime>(failed.failure)
        assertEquals(RuntimeProblem.SlotBusy, runtime.problem)

        // Same agent job already running: joins without starting a second runner job.
        val joined =
            NativeAgentSetupJobs.handOffAgentStart(
                owner = owner,
                agent = agent,
                isRunning = { true },
                runningJob = {
                    NativeAgentSetupJobs.RunningAgentJob(
                        state = "running",
                        agentOwner = owner.raw,
                        agentId = agent.raw,
                    )
                },
                startRunner = { startedJobs++ },
            )
        assertEquals(0, startedJobs)
        assertIs<Outcome.Ok<Unit>>(joined)

        // Idle runner: starts normally.
        val fresh =
            NativeAgentSetupJobs.handOffAgentStart(
                owner = owner,
                agent = agent,
                isRunning = { false },
                runningJob = { null },
                startRunner = { startedJobs++ },
            )
        assertEquals(1, startedJobs)
        assertIs<Outcome.Ok<Unit>>(fresh)
    }
}
