package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.common.SignInWhy
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Small-faults 301: opening a phone-agent conversation starts the agents' helper whether its source is shown in the
 * home's list or hidden ("not shown in the list"); the app coming to the front starts shown sources only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HelperWantingTest {
    private val helper = ProfileId("phone-agents")

    private class World(var shown: Boolean, var listed: Boolean = false, var failure: Failure? = null) {
        val started = mutableListOf<ProfileId>()
    }

    private fun TestScope.wanting(world: World): Pair<HelperWanting, HelperJoins> {
        val joins = HelperJoins(backgroundScope, now = { testScheduler.currentTime })
        val wanting =
            HelperWanting(
                joins = joins,
                isHelper = { it == helper },
                isActive = { false },
                listed = { world.listed },
                shown = { world.shown },
                failure = { world.failure },
                startLoop = { id ->
                    world.started += id
                    joins.ensure(id, HelperStartRules::keepTrying, {}) { null }
                },
            )
        return wanting to joins
    }

    @Test
    fun `SMALL-301 opening a conversation of a hidden source asks for the helper start`() = runTest {
        val world = World(shown = false)
        val (wanting, _) = wanting(world)
        wanting.want(helper, evenHidden = true)
        runCurrent()
        assertEquals(listOf(helper), world.started)
    }

    @Test
    fun `SMALL-301 a shown source starts the same way, with or without the hidden flag`() = runTest {
        val world = World(shown = true)
        val (wanting, _) = wanting(world)
        wanting.want(helper, evenHidden = true)
        runCurrent()
        assertEquals(listOf(helper), world.started)
    }

    @Test
    fun `SMALL-301 the app coming to the front and the home start nothing for a hidden source`() = runTest {
        val world = World(shown = false)
        val (wanting, _) = wanting(world)
        wanting.want(helper)
        wanting.keepListed(helper)
        runCurrent()
        assertEquals(emptyList(), world.started)
    }

    @Test
    fun `SMALL-301 a source already listed, or a failure waiting cannot fix, starts nothing`() = runTest {
        val listed = World(shown = false, listed = true)
        wanting(listed).first.want(helper, evenHidden = true)
        val missing = World(shown = false, failure = Failure.Runtime(RuntimeProblem.NotInstalled))
        wanting(missing).first.want(helper, evenHidden = true)
        runCurrent()
        assertEquals(emptyList(), listed.started)
        assertEquals(emptyList(), missing.started)
    }

    @Test
    fun `AGENTS-09 sign-in refusal stops follow-front and wanting until explicit reconnect`() = runTest {
        val world = World(shown = true)
        val joins = HelperJoins(backgroundScope, now = { testScheduler.currentTime })
        val front = MutableStateFlow(false)
        val refused = Failure.SignIn(SignInWhy.PasswordRejected)
        var attempts = 0
        var credentialsValid = false
        val attempt: suspend () -> Failure? = {
            attempts++
            if (credentialsValid) {
                world.listed = true
                world.failure = null
                null
            } else {
                world.failure = refused
                refused
            }
        }
        val startLoop: (ProfileId) -> Unit = { id ->
            world.started += id
            joins.ensure(id, HelperStartRules::keepTrying, { world.failure = it }, attempt)
        }
        val wanting =
            HelperWanting(
                joins = joins,
                isHelper = { it == helper },
                isActive = { false },
                listed = { world.listed },
                shown = { world.shown },
                failure = { world.failure },
                startLoop = startLoop,
            )
        backgroundScope.launch { joins.followFront(front, { listOf(helper) }, wanting::want) }

        wanting.keepListed(helper)
        runCurrent()
        assertEquals(1, attempts)
        assertEquals(refused, world.failure)
        assertFalse(joins.running(helper))

        advanceTimeBy(HelperJoins.LIMIT_MS + HelperJoins.pauseAfter(1) + 1)
        front.value = true
        runCurrent()
        wanting.keepListed(helper)
        wanting.want(helper, evenHidden = true)
        runCurrent()
        assertEquals(1, attempts, "no automatic restart from backoff, foreground wake or wanting")

        credentialsValid = true
        startLoop(helper)
        runCurrent()
        assertEquals(2, attempts, "explicit reconnect succeeds after credentials are fixed")
        assertTrue(world.listed)
        assertNull(world.failure)
        assertFalse(joins.running(helper))
    }

    @Test
    fun `AGENTS-09 sign-in refusal on one profile does not block wanting an unrelated profile`() = runTest {
        val other = ProfileId("other-phone-agents")
        val failures =
            mutableMapOf<ProfileId, Failure>(
                helper to Failure.SignIn(SignInWhy.TokenRejected),
                other to Failure.Runtime(RuntimeProblem.ServerStartUnavailable),
            )
        val started = mutableListOf<ProfileId>()
        val joins = HelperJoins(backgroundScope, now = { testScheduler.currentTime })
        val wanting =
            HelperWanting(
                joins = joins,
                isHelper = { it == helper || it == other },
                isActive = { false },
                listed = { false },
                shown = { true },
                failure = { failures[it] },
                startLoop = { id ->
                    started += id
                    joins.ensure(id, HelperStartRules::keepTrying, {}) { null }
                },
            )

        wanting.want(helper)
        wanting.want(other)
        runCurrent()
        assertEquals(listOf(other), started)
    }
}
