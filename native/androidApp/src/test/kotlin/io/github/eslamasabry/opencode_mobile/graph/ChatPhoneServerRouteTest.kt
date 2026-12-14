package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.FeatureId
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.feature.chat.world.ChatPhoneServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * ROUTE-06: a phone server without the Android route binding (the desktop app, tests, any later binding that does not
 * opt in) hands out no route host and refuses the route restart, even for a profile it says runs here.
 */
class ChatPhoneServerRouteTest {
    /** Says every profile runs here and counts the ordinary restarts; implements nothing of the route. */
    private class PlainPhoneServer : ChatPhoneServer {
        val restarts = mutableListOf<ProfileId>()

        override fun runsHere(profile: ProfileId): Boolean = true

        override suspend fun restart(profile: ProfileId): Outcome<Unit> {
            restarts += profile
            return Outcome.Ok(Unit)
        }
    }

    @Test
    fun `B-ROUTE-06-05 a phone server without the Android binding offers no route host and no route restart`() =
        runTest {
            val server = PlainPhoneServer()
            val phone = ProfileId("phone")
            assertNull(server.openRouterRouteHost(phone))
            assertEquals(
                Outcome.Failed(Failure.Unavailable(FeatureId("restartForRoute"))),
                server.restartForRoute(phone),
            )
            // The route restart never falls back to the ordinary one.
            assertTrue(server.restarts.isEmpty())
        }
}
