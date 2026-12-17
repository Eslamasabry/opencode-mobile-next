package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.engine.entry.EntryLinkParser
import io.github.eslamasabry.oc.engine.entry.ParsedLink
import io.github.eslamasabry.oc.engine.team.TeamCommand
import io.github.eslamasabry.oc.engine.team.TeamCommandResult
import io.github.eslamasabry.oc.engine.team.TeamConfig
import io.github.eslamasabry.oc.engine.team.TeamEngine
import io.github.eslamasabry.oc.engine.team.TeamHost
import io.github.eslamasabry.oc.engine.team.TeamPhase
import io.github.eslamasabry.oc.engine.team.TeamProvider
import io.github.eslamasabry.oc.engine.team.TeamRead
import io.github.eslamasabry.oc.engine.team.fleet.FleetCapabilities
import io.github.eslamasabry.oc.engine.team.fleet.FleetPhase
import io.github.eslamasabry.oc.engine.team.fleet.FleetSnapshot
import io.github.eslamasabry.oc.engine.team.fleet.FleetState
import io.github.eslamasabry.oc.feature.team.fleet.FleetGatePresent
import io.github.eslamasabry.oc.feature.team.fleet.FleetGateView
import io.github.eslamasabry.oc.feature.team.presentation.FleetRunKind
import io.github.eslamasabry.oc.feature.team.presentation.FleetRunPresent
import io.github.eslamasabry.oc.ui.routes.TeamRoute
import io.github.eslamasabry.opencode_mobile.release.RepoFiles
import kotlin.test.Test
import kotlinx.coroutines.test.runTest
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TEAM-04: an AI Team link (`opencode-mobile://team/gate|run/<profile>/<id>`) opens the page it names, the Gate of one
 * question or the task page of one run, not the team's home with the id dropped.
 */
class TeamDeepLinkTest {
    private val p = ProfileId("p1")

    private fun routeOf(raw: String): TeamRoute? = EntryLinkParser.parse(raw)?.let(::teamLinkRoute)

    @Test
    fun `TEAM-04-001 a gate link opens that gate and a run link opens that run`() {
        assertEquals(TeamRoute.Gate(p, "g-7"), routeOf("opencode-mobile://team/gate/p1/g-7"))
        assertEquals(TeamRoute.FleetRun(p, "r-3"), routeOf("opencode-mobile://team/run/p1/r-3"))
        // A team id may carry a colon; it reaches the page whole.
        assertEquals(TeamRoute.Gate(p, "gc-12:ask"), routeOf("opencode-mobile://team/gate/p1/gc-12:ask"))
    }

    @Test
    fun `TEAM-04-002 an unknown gate or run id opens a calm gone page, never a crash`() {
        val gate = routeOf("opencode-mobile://team/gate/p1/no-such-gate")
        val run = routeOf("opencode-mobile://team/run/p1/no-such-run")
        assertEquals(TeamRoute.Gate(p, "no-such-gate"), gate)
        assertEquals(TeamRoute.FleetRun(p, "no-such-run"), run)
        // The pages those routes draw: FleetGatePresent.present -> Gone (FleetGateSheet: "no longer waiting on you"),
        // FleetRunPresent.run -> Missing (FleetRunScreen: "no longer on the host" with Back).
        val now = 1_800_000_000_000L
        val fleet =
            FleetState(
                phase = FleetPhase.Ready,
                capabilities = FleetCapabilities.FRONT,
                snapshot = FleetSnapshot(),
                hasData = true,
                refreshedAtMs = now,
            )
        assertEquals(FleetGateView.Gone, FleetGatePresent.present(fleet, "no-such-gate").view)
        val config = TeamConfig(TeamProvider.GasCity, "http://team.example:8372", city = "main")
        val page = FleetRunPresent.run(config, fleet, "no-such-run", now, Redactor()::details)
        assertEquals(FleetRunKind.Missing, page.kind)
    }

    @Test
    fun `TEAM-04-003 session links and malformed links keep their own path`() {
        val session = EntryLinkParser.parse("opencode-mobile://session?profile=p1&session=ses_1")
        assertTrue(session is ParsedLink.Session)
        assertNull(teamLinkRoute(session), "a session link is never routed as a team page")
        assertNull(EntryLinkParser.parse("opencode-mobile://team/home/p1/x"))
        assertNull(EntryLinkParser.parse("opencode-mobile://team/gate/p1"))
        val hub =
            RepoFiles.text("androidApp/src/main/kotlin/io/github/eslamasabry/opencode_mobile/graph/PlatformWiring.kt")
        assertTrue(
            "is ParsedLink.Session -> openSessionLink(link)" in hub,
            "session links still go through openSessionLink",
        )
        assertTrue("null -> Unit" in hub, "an unparsed link still does nothing")
    }

    /** A server whose saved team is [config] (null: no team); nothing on it answers a read or a command. */
    private class Host(private val config: TeamConfig?) : TeamHost {
        override suspend fun config(profileId: String): TeamConfig? = config

        override suspend fun workspace(profileId: String, config: TeamConfig): Outcome<TeamRead> =
            Outcome.Failed(Failure.ComputerDidNotAnswer())

        override suspend fun command(
            profileId: String,
            config: TeamConfig,
            command: TeamCommand,
            body: Map<String, Any?>,
        ): Outcome<TeamCommandResult> = Outcome.Failed(Failure.ComputerDidNotAnswer())
    }

    private val address = "http://team.example:8372"

    private suspend fun target(raw: String, engine: TeamEngine): TeamRoute? =
        teamLinkTarget(checkNotNull(EntryLinkParser.parse(raw)), engine)

    @Test
    fun `TEAM-04-004 a cold link reads the team first, then opens a computer team's gate or run`() = runTest {
        // Cold start: no team page has read this server's team yet, so the Gate and task pages would never load.
        val engine = TeamEngine(Host(TeamConfig(TeamProvider.GasCity, address, city = "main")))
        assertEquals(TeamPhase.Loading, engine.state("p1").value.phase)
        assertEquals(TeamRoute.Gate(p, "g-7"), target("opencode-mobile://team/gate/p1/g-7", engine))
        assertEquals(TeamPhase.Computer, engine.state("p1").value.phase, "the link read the team before opening")
        assertEquals(TeamRoute.FleetRun(p, "r-3"), target("opencode-mobile://team/run/p1/r-3", engine))
    }

    @Test
    fun `TEAM-04-005 a link to a server without a computer team opens that server's team page`() = runTest {
        val off = TeamEngine(Host(null))
        assertEquals(TeamRoute.Home(p), target("opencode-mobile://team/gate/p1/g-7", off))
        assertEquals(TeamRoute.Home(p), target("opencode-mobile://team/run/p1/r-3", off))
        val phone = TeamEngine(Host(TeamConfig(TeamProvider.PhoneEngine, address)))
        assertEquals(TeamRoute.Home(p), target("opencode-mobile://team/gate/p1/g-7", phone))
        val demo = TeamEngine(Host(TeamConfig(TeamProvider.Fixture, address)))
        assertEquals(TeamRoute.Home(p), target("opencode-mobile://team/run/p1/r-3", demo))
    }
}
