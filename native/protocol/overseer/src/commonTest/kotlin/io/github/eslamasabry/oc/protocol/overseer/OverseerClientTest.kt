package io.github.eslamasabry.oc.protocol.overseer

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.IncompatibleKind
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RefusalReason
import io.github.eslamasabry.oc.core.common.SignInWhy
import io.github.eslamasabry.oc.core.net.NetClient
import io.github.eslamasabry.oc.core.net.TransportError
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.encodeURLParameter
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class OverseerClientTest {
    private val token = "ocm_example_fake_token"
    private val pairLink =
        "overseer://pair?v=1&url=" +
            "http://name.ts.net:8641/app/".encodeURLParameter() +
            "&token=$token"

    private class Seen(val request: HttpRequestData, val body: String)

    private val seen = mutableListOf<Seen>()

    private fun pairedState(): OverseerPairState =
        OverseerPairState().also { assertIs<OverseerLinkResult.Paired>(it.pair(pairLink)) }

    private fun client(
        pairState: OverseerPairState = pairedState(),
        classify: (Throwable) -> TransportError = { TransportError.Other },
        answer: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ) =
        OverseerClient(
            NetClient(
                HttpClient(
                    MockEngine { request ->
                        val body =
                            when (val content = request.body) {
                                is TextContent -> content.text
                                is OutgoingContent.ByteArrayContent -> content.bytes().decodeToString()
                                else -> ""
                            }
                        seen += Seen(request, body)
                        answer(request)
                    }
                ) {
                    expectSuccess = false
                    followRedirects = false
                },
                classify,
            ),
            pairState,
        )

    private fun MockRequestHandleScope.json(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = respond(body, status, headersOf("Content-Type", "application/json"))

    private fun Seen.header(name: String): String? = request.headers[name]

    @Test
    fun `B-OVS-010 every read sends the bearer token in the header, never in the query`() = runTest {
        val overseer = client { request ->
            when (request.url.encodedPath) {
                "/app/api/v1/goals" -> json("""{"configured":false}""")
                "/app/api/v1/work-board" ->
                    json("""{"active_seats":[],"queue":[],"waiting_on_people":[],"open_alarms":[]}""")
                else ->
                    json(
                        """{"api":1,"revision":1,"daemon":true,"health":"ok",""" +
                            """"summary":"s","projects":[],"jobs":[],"events":[]}"""
                    )
            }
        }
        assertIs<Outcome.Ok<*>>(overseer.goals())
        assertIs<Outcome.Ok<*>>(overseer.workBoard())
        assertIs<Outcome.Ok<*>>(overseer.state())
        assertEquals(
            listOf("/app/api/v1/goals", "/app/api/v1/work-board", "/app/api/v1/state"),
            seen.map { it.request.url.encodedPath },
        )
        for (one in seen) {
            assertEquals("GET", one.request.method.value)
            assertEquals("name.ts.net", one.request.url.host)
            assertEquals(8641, one.request.url.port)
            assertEquals("Bearer $token", one.header("Authorization"))
            assertNull(one.header("X-Factory"))
            assertFalse(token in one.request.url.toString())
        }
    }

    @Test
    fun `B-OVS-011 goals read a configured project, the project query, and an unconfigured Overseer`() =
        runTest {
            val overseer = client { request ->
                if (request.url.parameters["project"] == "factory") {
                    json(
                        """{"configured":true,"project":"factory","north_star":"Ship it",""" +
                            """"pct":80,"pillars":[{"name":"p"}],"goals":[],"next":null,""" +
                            """"next_auto":{"id":"g2"},"later":1}"""
                    )
                } else {
                    json("""{"configured":false}""")
                }
            }
            val ok = assertIs<Outcome.Ok<OverseerGoals>>(overseer.goals("factory")).value
            val goals = assertIs<OverseerGoals.Configured>(ok)
            assertEquals("factory", goals.project)
            assertEquals("Ship it", goals.northStar)
            assertEquals(80.0, goals.pct)
            assertEquals(1, goals.pillars.size)
            assertNull(goals.next)
            assertEquals(JsonPrimitive("g2"), goals.nextAuto?.jsonObject?.get("id"))
            assertEquals("factory", seen.single().request.url.parameters["project"])
            assertEquals(
                OverseerGoals.NotConfigured,
                assertIs<Outcome.Ok<OverseerGoals>>(overseer.goals()).value,
            )
            assertNull(seen.last().request.url.parameters["project"])
        }

    @Test
    fun `B-OVS-012 the work board and the state read every field`() = runTest {
        val overseer = client { request ->
            if (request.url.encodedPath.endsWith("work-board")) {
                json(
                    """{"active_seats":[{"seat":1}],"queue":[{},{}],""" +
                        """"waiting_on_people":[],"open_alarms":[{"a":1}]}"""
                )
            } else {
                json(
                    """{"api":1,"revision":7,"daemon":false,"health":"degraded",""" +
                        """"summary":"two jobs","projects":[{}],"jobs":[{},{}],"events":[]}"""
                )
            }
        }
        val board = assertIs<Outcome.Ok<OverseerWorkBoard>>(overseer.workBoard()).value
        assertEquals(
            listOf(1, 2, 0, 1),
            listOf(
                board.activeSeats.size,
                board.queue.size,
                board.waitingOnPeople.size,
                board.openAlarms.size,
            ),
        )
        val state = assertIs<Outcome.Ok<OverseerState>>(overseer.state()).value
        val expected =
            OverseerState(1, 7, false, "degraded", "two jobs", state.projects, state.jobs, state.events)
        assertEquals(expected, state)
        assertEquals(
            listOf(1, 2, 0),
            listOf(state.projects.size, state.jobs.size, state.events.size),
        )
    }

    @Test
    fun `B-OVS-013 a decision posts its verdict and note with the bearer token, X-Factory and JSON`() =
        runTest {
            val overseer = client { json("""{"ok":true}""") }
            val result = overseer.decide("factory", "job 7/a", OverseerVerdict.Back, "needs tests")
            assertEquals(Outcome.Ok(Unit), result)
            val one = seen.single()
            assertEquals("POST", one.request.method.value)
            assertEquals(
                "/app/api/v1/projects/factory/jobs/job%207%2Fa/decision",
                one.request.url.encodedPath,
            )
            assertEquals("Bearer $token", one.header("Authorization"))
            assertEquals("1", one.header("X-Factory"))
            assertEquals(
                ContentType.Application.Json,
                one.request.body.contentType?.withoutParameters(),
            )
            val expectedBody =
                JsonObject(
                    mapOf(
                        "verdict" to JsonPrimitive("back"),
                        "note" to JsonPrimitive("needs tests"),
                    )
                )
            assertEquals(expectedBody, Json.parseToJsonElement(one.body))
            assertEquals(
                listOf("pass", "back", "owner", "parked", "approved"),
                OverseerVerdict.entries.map { it.wire },
            )
        }

    @Test
    fun `B-OVS-014 an answer posts its option and text the same way`() = runTest {
        val overseer = client { json("""{"ok":true}""") }
        assertEquals(Outcome.Ok(Unit), overseer.answer("factory", "j1", "B", "because"))
        val one = seen.single()
        assertEquals("/app/api/v1/projects/factory/jobs/j1/answer", one.request.url.encodedPath)
        assertEquals("1", one.header("X-Factory"))
        assertEquals("Bearer $token", one.header("Authorization"))
        val expectedBody =
            JsonObject(
                mapOf(
                    "option" to JsonPrimitive("B"),
                    "text" to JsonPrimitive("because"),
                )
            )
        assertEquals(expectedBody, Json.parseToJsonElement(one.body))
    }

    @Test
    fun `B-OVS-015 a refused token, another API version and an unreadable reply are plain failures`() =
        runTest {
            var reply: Pair<String, HttpStatusCode> = "" to HttpStatusCode.Unauthorized
            val overseer = client { json(reply.first, reply.second) }
            assertEquals(
                SignInWhy.TokenRejected,
                assertIs<Failure.SignIn>(failure(overseer.state())).why,
            )
            val decide401 = failure(overseer.decide("p", "j", OverseerVerdict.Pass))
            assertEquals(SignInWhy.TokenRejected, assertIs<Failure.SignIn>(decide401).why)

            reply =
                """{"api":2,"revision":1,"daemon":true,"health":"ok","summary":"",""" +
                    """"projects":[],"jobs":[],"events":[]}""" to HttpStatusCode.OK
            val mismatch = assertIs<Failure.Incompatible>(failure(overseer.state()))
            assertEquals(IncompatibleKind.ProtocolMismatch, mismatch.kind)

            reply = "<html>proxy</html>" to HttpStatusCode.OK
            assertIs<Failure.UnreadableReply>(failure(overseer.workBoard()))

            reply = """{"configured":true}""" to HttpStatusCode.OK
            assertIs<Failure.UnreadableReply>(failure(overseer.goals()))

            reply = """{"ok":false}""" to HttpStatusCode.OK
            assertIs<Failure.Rejected>(failure(overseer.answer("p", "j", "A")))

            reply = """{"error":"x"}""" to HttpStatusCode.Forbidden
            val forbidden = failure(overseer.decide("p", "j", OverseerVerdict.Pass))
            assertEquals(SignInWhy.Forbidden, assertIs<Failure.SignIn>(forbidden).why)
        }

    @Test
    fun `B-OVS-016 a write whose reply was lost is uncertain, never resent, and a bad name is never sent`() =
        runTest {
            val overseer = client(classify = { TransportError.Timeout }) { throw IOException("cut") }
            val uncertain = failure(overseer.decide("p", "j", OverseerVerdict.Owner))
            assertEquals(
                RefusalReason.DispatchUncertain,
                assertIs<Failure.Refused>(uncertain).reason,
            )
            assertEquals(1, seen.size)
            assertIs<Failure.TimedOut>(failure(overseer.state()))
            seen.clear()
            assertIs<Failure.Unexpected>(failure(overseer.decide("..", "j", OverseerVerdict.Pass)))
            assertIs<Failure.Unexpected>(failure(overseer.answer("p", "", "A")))
            assertTrue(seen.isEmpty())
        }

    @Test
    fun `B-OVS-017 while unpaired and after unpair every call fails and sends zero requests`() =
        runTest {
            val pairState = OverseerPairState()
            val overseer = client(pairState = pairState) { json("""{"ok":true}""") }

            assertIs<Failure.Unavailable>(failure(overseer.goals()))
            assertIs<Failure.Unavailable>(failure(overseer.workBoard()))
            assertIs<Failure.Unavailable>(failure(overseer.state()))
            assertIs<Failure.Unavailable>(failure(overseer.decide("p", "j", OverseerVerdict.Pass)))
            assertIs<Failure.Unavailable>(failure(overseer.answer("p", "j", "A")))
            assertTrue(seen.isEmpty())

            assertIs<OverseerLinkResult.Paired>(pairState.pair(pairLink))
            pairState.unpair()

            assertIs<Failure.Unavailable>(failure(overseer.goals()))
            assertIs<Failure.Unavailable>(failure(overseer.workBoard()))
            assertIs<Failure.Unavailable>(failure(overseer.state()))
            assertIs<Failure.Unavailable>(failure(overseer.decide("p", "j", OverseerVerdict.Pass)))
            assertIs<Failure.Unavailable>(failure(overseer.answer("p", "j", "A")))
            assertTrue(seen.isEmpty())
        }

    @Test
    fun `B-OVS-018 server errors and redirects fail cleanly without leaking the token`() = runTest {
        var status = HttpStatusCode.InternalServerError
        var headers = headersOf("Content-Type", "application/json")
        val overseer = client { respond("""{"error":"boom"}""", status, headers) }

        val serverFail = failure(overseer.state())
        assertIs<Failure.Server>(serverFail)
        assertFalse(token in serverFail.toString(), serverFail.toString())

        status = HttpStatusCode.Found
        headers = headersOf("Location", "https://other.example.invalid/")
        val redirectFail = failure(overseer.goals())
        assertIs<Failure.Rejected>(redirectFail)
        assertEquals(2, seen.size)
        assertFalse(token in redirectFail.toString(), redirectFail.toString())

        val spec = OverseerClient.transportSpec(pairedState().pairing.value!!.endpoint)
        assertTrue(spec.cleartextPermitted)
    }

    private fun failure(outcome: Outcome<*>): Failure = assertIs<Outcome.Failed>(outcome).failure
}
