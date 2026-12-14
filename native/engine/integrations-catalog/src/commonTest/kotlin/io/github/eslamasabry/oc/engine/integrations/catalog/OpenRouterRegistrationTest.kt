package io.github.eslamasabry.oc.engine.integrations.catalog

import io.github.eslamasabry.oc.core.common.Failure
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.RuntimeProblem
import io.github.eslamasabry.oc.core.model.CatalogModel
import io.github.eslamasabry.oc.core.model.CatalogProvider
import io.github.eslamasabry.oc.core.model.CatalogSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * ROUTE-02: the phone-only operation that registers one OpenRouter route (`:floor` or `:nitro`) for a model the
 * server's catalog already lists. Kotlin half: who may ask, what is sent to the phone's settings writer, and what the
 * caller is told. The writer itself is proven against real files in `OpenRouterRegistrationScriptTest`.
 */
class OpenRouterRegistrationTest {
    private val phone =
        OpenRouterRouteTarget(
            origin = "http://127.0.0.1:4096",
            managedOnPhone = true,
            runsHere = true,
            settingsOwned = true,
        )

    private fun model(id: String, enabled: Boolean = true, provider: String = "openrouter") =
        CatalogModel(
            id = id,
            providerId = provider,
            name = id,
            family = null,
            enabled = enabled,
            status = "active",
            contextLimit = 0,
            outputLimit = 0,
            reasoning = false,
            attachments = false,
            tools = true,
            variants = persistentListOf(),
            cost = null,
            releasedAtMs = null,
        )

    private val openRouter = CatalogProvider("openrouter", "OpenRouter", enabled = true, integrationId = null)

    private fun catalog(
        providers: List<CatalogProvider> = listOf(openRouter, CatalogProvider("anthropic", "Anthropic", true, null)),
        models: List<CatalogModel> =
            listOf(
                model("anthropic/claude-sonnet-4.5"),
                model("vendor/sub/model"),
                model("qwen/qwen3-coder", enabled = false),
                model("only/elsewhere", provider = "anthropic"),
            ),
    ) = CatalogSnapshot(providers.toImmutableList(), models.toImmutableList(), persistentListOf())

    private fun request(
        consented: Boolean = true,
        target: OpenRouterRouteTarget = phone,
        providerId: String = "openrouter",
        base: String = "anthropic/claude-sonnet-4.5",
        upstream: String = "anthropic/claude-sonnet-4.5",
        route: OpenRouterRoute = OpenRouterRoute.Floor,
    ) = OpenRouterRouteRequest(target, consented, providerId, base, upstream, route)

    private class FakeRouteHost(var answer: Outcome<Int> = Outcome.Ok(0)) : OpenRouterRouteHost {
        val inputs = mutableListOf<String>()

        override suspend fun register(input: String): Outcome<Int> {
            inputs += input
            return answer
        }
    }

    @Test
    fun `B-ROUTE-02-01 a consented managed phone gets one additive route with the exact upstream modelID`() = runTest {
        val host = FakeRouteHost()
        val asked = request(base = "anthropic/claude-sonnet-4.5", upstream = "anthropic/claude-4.5-sonnet")
        val expected = OpenRouterRouteMapping("anthropic/claude-sonnet-4.5:floor", "anthropic/claude-4.5-sonnet:floor")
        assertEquals(OpenRouterRouteOutcome.Registered(expected, added = true), register(asked, host = host))
        val sent = Json.parseToJsonElement(host.inputs.single()).jsonObject
        assertEquals(setOf("op", "alias", "modelID", "requireExisting"), sent.keys, "one entry, nothing else")
        assertEquals("register", sent.getValue("op").jsonPrimitive.content)
        assertEquals(expected.catalogId, sent.getValue("alias").jsonPrimitive.content)
        assertEquals(expected.modelId, sent.getValue("modelID").jsonPrimitive.content)
        assertFalse(sent.getValue("requireExisting").jsonPrimitive.boolean)
        // Deterministic: the same request sends the same bytes.
        register(asked, host = host)
        assertEquals(host.inputs[0], host.inputs[1])
        assertEquals(expected, openRouterRouteMapping(asked.baseCatalogId, asked.upstream, OpenRouterRoute.Floor))
        // The nitro sibling is a distinct catalog id; neither replaces the base id.
        val nitro = register(request(route = OpenRouterRoute.Nitro), host = host)
        val nitroMapping = (nitro as OpenRouterRouteOutcome.Registered).mapping
        val nitroId = "anthropic/claude-sonnet-4.5:nitro"
        assertEquals(OpenRouterRouteMapping(nitroId, nitroId), nitroMapping)
        assertNotEquals(expected.catalogId, nitroMapping.catalogId)
        assertTrue(listOf(expected.catalogId, nitroMapping.catalogId).none { it == asked.baseCatalogId })
        // A nested catalog id stays one id; the modelID is still exactly the upstream vendor/model.
        val nested = register(request(base = "vendor/sub/model", upstream = "vendor/model"), host = host)
        val nestedMapping = OpenRouterRouteMapping("vendor/sub/model:floor", "vendor/model:floor")
        assertEquals(OpenRouterRouteOutcome.Registered(nestedMapping, added = true), nested)
        assertFalse(Regex("(?i)apikey|token|password|secret").containsMatchIn(host.inputs.joinToString()))
    }

    @Test
    fun `B-ROUTE-02-02 no consent, an unmanaged or loopback-only target and unsafe input are refused unwritten`() =
        runTest {
            val host = FakeRouteHost()
            val remote = OpenRouterRouteTarget("https://laptop.example:4096", false, false, false)
            val cases =
                listOf(
                    request(consented = false) to OpenRouterRouteRefusal.NoConsent,
                    // A loopback address alone never makes a server this phone's own.
                    request(target = phone.copy(managedOnPhone = false)) to OpenRouterRouteRefusal.NotThisPhone,
                    request(target = phone.copy(runsHere = false)) to OpenRouterRouteRefusal.NotThisPhone,
                    request(target = phone.copy(settingsOwned = false)) to OpenRouterRouteRefusal.NotThisPhone,
                    request(target = remote) to OpenRouterRouteRefusal.NotThisPhone,
                    request(providerId = "OpenRouter") to OpenRouterRouteRefusal.NotOpenRouter,
                    request(providerId = " openrouter") to OpenRouterRouteRefusal.NotOpenRouter,
                    request(providerId = "openrouter-2") to OpenRouterRouteRefusal.NotOpenRouter,
                    request(providerId = "anthropic") to OpenRouterRouteRefusal.NotOpenRouter,
                    request(base = "anthropic/claude-sonnet-4.5:free") to OpenRouterRouteRefusal.BaseInvalid,
                    request(base = "../etc/passwd") to OpenRouterRouteRefusal.BaseInvalid,
                    request(base = "a b/c") to OpenRouterRouteRefusal.BaseInvalid,
                    request(base = "a#b/c") to OpenRouterRouteRefusal.BaseInvalid,
                    request(base = "") to OpenRouterRouteRefusal.BaseInvalid,
                    request(base = "qwen/qwen3-coder") to OpenRouterRouteRefusal.BaseNotEnabled,
                    request(base = "missing/model") to OpenRouterRouteRefusal.BaseNotEnabled,
                    request(base = "only/elsewhere") to OpenRouterRouteRefusal.BaseNotEnabled,
                    request(upstream = "anthropic/claude:nitro") to OpenRouterRouteRefusal.UpstreamInvalid,
                    request(upstream = "anthropic") to OpenRouterRouteRefusal.UpstreamInvalid,
                    request(upstream = "a/b/c") to OpenRouterRouteRefusal.UpstreamInvalid,
                    request(upstream = "anthropic/claude\$(id)") to OpenRouterRouteRefusal.UpstreamInvalid,
                    request(upstream = "anthropic/claude#high") to OpenRouterRouteRefusal.UpstreamInvalid,
                    request(upstream = "~anthropic/claude-latest") to OpenRouterRouteRefusal.UpstreamInvalid,
                    request(upstream = "anthropic/claude\n") to OpenRouterRouteRefusal.UpstreamInvalid,
                )
            for ((asked, reason) in cases) {
                assertEquals(refused(reason), register(asked, host = host), "$asked")
            }
            val noRouter = catalog(providers = listOf(CatalogProvider("anthropic", "Anthropic", true, null)))
            val offRouter = catalog(providers = listOf(openRouter.copy(enabled = false)))
            val twoRouters = catalog(providers = listOf(openRouter, openRouter.copy(name = "Other")))
            val twoBases = catalog(models = List(2) { model("anthropic/claude-sonnet-4.5") })
            assertEquals(refused(OpenRouterRouteRefusal.ProviderMissing), register(request(), noRouter, host))
            assertEquals(refused(OpenRouterRouteRefusal.ProviderMissing), register(request(), offRouter, host))
            assertEquals(refused(OpenRouterRouteRefusal.Ambiguous), register(request(), twoRouters, host))
            assertEquals(refused(OpenRouterRouteRefusal.Ambiguous), register(request(), twoBases, host))
            // A cold OpenCode 2 answers 200 with an empty catalog before its rows arrive: that proves nothing, so
            // nothing is registered on it.
            val cold = catalog(providers = emptyList(), models = emptyList())
            val noRows = catalog(models = listOf(model("only/elsewhere", provider = "anthropic")))
            assertEquals(refused(OpenRouterRouteRefusal.CatalogUnverified), register(request(), cold, host))
            assertEquals(refused(OpenRouterRouteRefusal.CatalogUnverified), register(request(), noRows, host))
            assertTrue(host.inputs.isEmpty(), "nothing reached the settings writer")
            assertNull(openRouterRouteMapping("anthropic/claude", "anthropic/claude:floor", OpenRouterRoute.Nitro))
        }

    private fun refused(reason: OpenRouterRouteRefusal) = OpenRouterRouteOutcome.Refused(reason)

    private suspend fun register(
        asked: OpenRouterRouteRequest,
        snapshot: CatalogSnapshot = catalog(),
        host: OpenRouterRouteHost,
    ): OpenRouterRouteOutcome = registerOpenRouterRoute(asked, snapshot, host)

    @Test
    fun `B-ROUTE-02-03 a write is never a selection - each status is typed and only a fresh catalog proves it`() =
        runTest {
            val routeId = "anthropic/claude-sonnet-4.5:floor"
            val expected = OpenRouterRouteMapping(routeId, routeId)
            val statuses =
                listOf(
                    0 to OpenRouterRouteOutcome.Registered(expected, added = true),
                    29 to OpenRouterRouteOutcome.Registered(expected, added = false),
                    20 to refused(OpenRouterRouteRefusal.NotSetUp),
                    21 to refused(OpenRouterRouteRefusal.Unreadable),
                    22 to refused(OpenRouterRouteRefusal.Unsafe),
                    23 to refused(OpenRouterRouteRefusal.Busy),
                    24 to refused(OpenRouterRouteRefusal.Conflict),
                    25 to refused(OpenRouterRouteRefusal.HandManaged),
                    26 to refused(OpenRouterRouteRefusal.Failed),
                    28 to refused(OpenRouterRouteRefusal.Changed),
                    137 to refused(OpenRouterRouteRefusal.Failed),
                )
            for ((code, outcome) in statuses) {
                assertEquals(outcome, register(request(), host = FakeRouteHost(Outcome.Ok(code))), "$code")
            }
            val broken = FakeRouteHost(Outcome.Failed(Failure.Runtime(RuntimeProblem.Generic)))
            assertEquals(refused(OpenRouterRouteRefusal.Failed), register(request(), host = broken))
            // Written is not loaded and not selected: only a fresh catalog listing the id under OpenRouter proves it.
            val base = model("anthropic/claude-sonnet-4.5")
            assertEquals(OpenRouterRouteSeen.Missing, expected.seenIn(catalog()), "the catalog before the write")
            val fresh = catalog(models = listOf(base, model(expected.catalogId)))
            assertEquals(OpenRouterRouteSeen.Listed, expected.seenIn(fresh))
            val off = catalog(models = listOf(base, model(expected.catalogId, enabled = false)))
            assertEquals(OpenRouterRouteSeen.Missing, expected.seenIn(off))
            val elsewhere = catalog(models = listOf(base, model(expected.catalogId, provider = "anthropic")))
            assertEquals(OpenRouterRouteSeen.Missing, expected.seenIn(elsewhere))
            // An empty, cold or doubled answer is not proof that the route is missing.
            val twice = catalog(models = listOf(base) + List(2) { model(expected.catalogId) })
            assertEquals(OpenRouterRouteSeen.Unverified, expected.seenIn(twice))
            assertEquals(OpenRouterRouteSeen.Unverified, expected.seenIn(catalog(emptyList(), emptyList())))
            assertEquals(OpenRouterRouteSeen.Unverified, expected.seenIn(catalog(models = emptyList())))
            // An id the server already lists may only be this app's own exact entry: the writer is told to require it.
            val host = FakeRouteHost(Outcome.Ok(29))
            assertEquals(OpenRouterRouteOutcome.Registered(expected, added = false), register(request(), fresh, host))
            val sent = Json.parseToJsonElement(host.inputs.single()).jsonObject
            assertTrue(sent.getValue("requireExisting").jsonPrimitive.boolean)
        }
}
