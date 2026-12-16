package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRegistrationScript
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteMapping
import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRouteWrite
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/**
 * ROUTE-06: the OpenRouter route writer and its restart reach only this phone's own app-managed OpenCode 2, checked
 * again at the moment of the write and of the restart. Every run and restart is a fake; nothing touches Linux.
 */
class PhoneRouteHostTest {
    private val phone = ProfileId("phone")
    private val laptop = ProfileId("laptop")
    private val input =
        OpenRouterRegistrationScript.input(
            OpenRouterRouteMapping("anthropic/claude-sonnet-4.5:floor", "anthropic/claude-sonnet-4.5:floor"),
            requireExisting = false,
        )

    /** One script run as the adapter asked for it. */
    private data class Run(val script: String, val seconds: Long, val logOutput: Boolean, val stdin: String)

    /** The phone as the adapter reads it: [facts] per profile, the install, and what ran or restarted. */
    private class FakePhone : PhoneRoutePort {
        val facts = mutableMapOf<ProfileId, PhoneRouteFacts>()
        var installed = true
        var exit = OpenRouterRouteWrite.Added.code
        var runFails: Throwable? = null
        var restartAnswer: Outcome<Unit> = Outcome.Ok(Unit)
        var restartFails: Throwable? = null
        val runs = mutableListOf<Run>()
        val restarts = mutableListOf<ProfileId>()

        override fun facts(profile: ProfileId): PhoneRouteFacts = facts[profile] ?: PhoneRouteFacts.Unknown

        override fun installed(): Boolean = installed

        override fun run(script: String, timeoutSeconds: Long, logOutput: Boolean, stdin: String): Int {
            runs += Run(script, timeoutSeconds, logOutput, stdin)
            runFails?.let { throw it }
            return exit
        }

        override suspend fun restartOwned(profile: ProfileId): Outcome<Unit> {
            restarts += profile
            restartFails?.let { throw it }
            return restartAnswer
        }
    }

    /** This phone's own OpenCode 2, as the app owns it. */
    private fun owned(profile: ProfileId) =
        PhoneRouteFacts(
            owner = profile,
            saved = true,
            managedOnPhone = true,
            openCode2 = true,
            helper = false,
        )

    private fun eligiblePhone() = FakePhone().apply { facts[phone] = owned(phone) }

    private fun refusedNotHere(outcome: Outcome<*>) {
        val failed = assertIs<Outcome.Failed>(outcome)
        assertEquals(Failure.Refused(RefusalReason.NotOnThisPhone), failed.failure)
    }

    @Test
    fun `B-ROUTE-06-01 default and unverified targets get no route host and never write or restart`() = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val cases =
            mapOf(
                // A computer: the phone's server belongs to another row, and this one is not managed here.
                "remote" to owned(phone).copy(owner = laptop, managedOnPhone = false),
                // A loopback tunnel to a computer: a 127.0.0.1 address, yet not the app's managed server row.
                "loopback tunnel" to owned(phone).copy(managedOnPhone = false),
                "agents helper" to owned(phone).copy(helper = true),
                "deleted" to owned(phone).copy(saved = false),
                "another owner" to owned(phone).copy(owner = laptop),
                "no owner" to owned(phone).copy(owner = null),
                "not OpenCode 2" to owned(phone).copy(openCode2 = false),
                "unknown" to PhoneRouteFacts.Unknown,
            )
        for ((name, facts) in cases) {
            val fake = FakePhone().apply { this.facts[phone] = facts }
            val routes = PhoneRouteHost(fake, io)
            assertNull(routes.host(phone), name)
            refusedNotHere(routes.restart(phone))
            assertTrue(fake.runs.isEmpty() && fake.restarts.isEmpty(), name)
        }
        // A phone without its Linux installed: the host writes nothing and nothing restarts.
        val bare = eligiblePhone().apply { installed = false }
        val routes = PhoneRouteHost(bare, io)
        val host = assertNotNull(routes.host(phone))
        assertEquals(Outcome.Ok(OpenRouterRouteWrite.NotSetUp.code), host.register(input))
        val notInstalled = assertIs<Outcome.Failed>(routes.restart(phone))
        assertEquals(Failure.Runtime(RuntimeProblem.NotInstalled), notInstalled.failure)
        assertTrue(bare.runs.isEmpty() && bare.restarts.isEmpty())
    }

    @Test
    fun `B-ROUTE-06-02 an owner change after the host was handed out writes nothing and restarts nothing`() = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val changes =
            mapOf(
                "switched owner" to owned(phone).copy(owner = laptop),
                "deleted" to owned(phone).copy(saved = false),
                "became the helper" to owned(phone).copy(helper = true),
                "no longer managed here" to owned(phone).copy(managedOnPhone = false),
                "moved off OpenCode 2" to owned(phone).copy(openCode2 = false),
            )
        for ((name, changed) in changes) {
            val fake = eligiblePhone()
            val routes = PhoneRouteHost(fake, io)
            val host = assertNotNull(routes.host(phone), name)
            fake.facts[phone] = changed
            refusedNotHere(host.register(input))
            refusedNotHere(routes.restart(phone))
            assertTrue(fake.runs.isEmpty() && fake.restarts.isEmpty(), name)
        }
    }

    @Test
    fun `B-ROUTE-06-03 the owned phone runs only the fixed route script on stdin, output off, and its owner restart`() =
        runTest {
            val fake = eligiblePhone().apply { exit = OpenRouterRouteWrite.AlreadyRegistered.code }
            val routes = PhoneRouteHost(fake, UnconfinedTestDispatcher(testScheduler))
            val host = assertNotNull(routes.host(phone))
            // Handing out the host does nothing by itself.
            assertTrue(fake.runs.isEmpty() && fake.restarts.isEmpty())

            assertEquals(Outcome.Ok(OpenRouterRouteWrite.AlreadyRegistered.code), host.register(input))
            assertEquals(listOf(Run(OpenRouterRegistrationScript.script(), 60L, false, input)), fake.runs)
            // A write never restarts on its own: the caller restarts when the person asked for it.
            assertTrue(fake.restarts.isEmpty())

            assertEquals(Outcome.Ok(Unit), routes.restart(phone))
            assertEquals(listOf(phone), fake.restarts)
            assertEquals(1, fake.runs.size)
        }

    @Test
    fun `B-ROUTE-06-04 a failed run is plain and once, a failed restart is passed on, a cancel is never swallowed`() =
        runTest {
            val fake = eligiblePhone().apply { runFails = IOException("technical text from the run") }
            val routes = PhoneRouteHost(fake, UnconfinedTestDispatcher(testScheduler))
            val host = assertNotNull(routes.host(phone))
            val failed = assertIs<Outcome.Failed>(host.register(input))
            assertEquals(Failure.Runtime(RuntimeProblem.Generic), failed.failure)
            assertNull(failed.failure.details)
            assertEquals(1, fake.runs.size)
            assertTrue(fake.restarts.isEmpty())

            fake.restartAnswer = Outcome.Failed(Failure.Runtime(RuntimeProblem.InvalidProfile))
            assertEquals(fake.restartAnswer, routes.restart(phone))
            assertEquals(listOf(phone), fake.restarts)

            fake.runFails = CancellationException("left the page")
            assertFailsWith<CancellationException> { host.register(input) }
            fake.restartFails = CancellationException("left the page")
            assertFailsWith<CancellationException> { routes.restart(phone) }
            assertEquals(2, fake.runs.size)
            assertEquals(listOf(phone, phone), fake.restarts)
        }
}
