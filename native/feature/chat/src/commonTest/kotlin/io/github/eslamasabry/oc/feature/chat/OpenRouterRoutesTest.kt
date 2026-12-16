package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.engine.integrations.catalog.OpenRouterRoute as PhoneRoute
import io.github.eslamasabry.oc.feature.chat.composer.presentation.OpenRouterRoute
import io.github.eslamasabry.oc.feature.chat.composer.presentation.OpenRouterRouteRefusal
import io.github.eslamasabry.oc.feature.chat.composer.presentation.OpenRouterRouteResult
import io.github.eslamasabry.oc.feature.chat.composer.presentation.OpenRouterRoutes
import io.github.eslamasabry.oc.feature.chat.composer.presentation.UpstreamModelIds
import io.github.eslamasabry.oc.feature.chat.composer.presentation.addable
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * ROUTE-01: the routing match, pure. Production reads the listed model id; a server that lists aliases ("kimi-low" for
 * `moonshotai/kimi-k2:floor`) is matched through an injected upstream id lookup. Synthetic catalogs only.
 */
class OpenRouterRoutesTest {
    private fun router(id: String, variants: List<String> = listOf("low", "high"), enabled: Boolean = true) =
        ComposerModel("openrouter", id, id, supportsAttachments = true, variants = variants, enabled = enabled)

    private val kimi = router("moonshotai/kimi-k2")
    private val kimiFloor = router("moonshotai/kimi-k2:floor")
    private val kimiNitro = router("moonshotai/kimi-k2:nitro")

    // Aliases: the server's ids differ from OpenRouter's; only the injected lookup knows the upstream id.
    private val aliasBase = router("kimi")
    private val aliasLow = router("kimi-low")
    private val aliasFast = router("kimi-fast")
    private val upstream =
        mapOf(
            "kimi" to "moonshotai/kimi-k2",
            "kimi-low" to "moonshotai/kimi-k2:floor",
            "kimi-fast" to "moonshotai/kimi-k2:nitro",
        )
    private val aliasIds = UpstreamModelIds { upstream[it.modelId] }

    private fun ready(result: OpenRouterRouteResult): OpenRouterRouteResult.Ready =
        assertIs<OpenRouterRouteResult.Ready>(result)

    private fun refusal(result: OpenRouterRouteResult): OpenRouterRouteRefusal =
        assertIs<OpenRouterRouteResult.Refused>(result).why

    @Test
    fun `B-ROUTE-01-01 listed ids resolve each route to the exact catalog object`() {
        val models = ComposerModels(choices = listOf(kimi, kimiFloor, kimiNitro), selected = kimi, variant = "low")
        assertSame(kimiFloor, ready(OpenRouterRoutes.resolve(models, OpenRouterRoute.LowestPrice)).model)
        assertSame(kimiNitro, ready(OpenRouterRoutes.resolve(models, OpenRouterRoute.Fastest)).model)
        assertEquals("low", ready(OpenRouterRoutes.resolve(models, OpenRouterRoute.Fastest)).variant)
        val fromFloor = models.copy(selected = kimiFloor)
        assertEquals(OpenRouterRoute.LowestPrice, OpenRouterRoutes.current(fromFloor))
        assertSame(kimi, ready(OpenRouterRoutes.resolve(fromFloor, OpenRouterRoute.Default)).model)
        assertSame(
            OpenRouterRouteResult.AlreadyChosen,
            OpenRouterRoutes.resolve(fromFloor, OpenRouterRoute.LowestPrice),
        )
    }

    @Test
    fun `B-ROUTE-01-01 an injected upstream lookup matches aliases and returns the alias catalog object`() {
        val models = ComposerModels(choices = listOf(aliasFast, aliasBase, aliasLow), selected = aliasBase)
        assertEquals(OpenRouterRoute.Default, OpenRouterRoutes.current(models, aliasIds))
        assertSame(aliasLow, ready(OpenRouterRoutes.resolve(models, OpenRouterRoute.LowestPrice, aliasIds)).model)
        assertSame(aliasFast, ready(OpenRouterRoutes.resolve(models, OpenRouterRoute.Fastest, aliasIds)).model)
        val fromLow = models.copy(selected = aliasLow)
        assertEquals(OpenRouterRoute.LowestPrice, OpenRouterRoutes.current(fromLow, aliasIds))
        assertSame(aliasBase, ready(OpenRouterRoutes.resolve(fromLow, OpenRouterRoute.Default, aliasIds)).model)
        // Without the lookup the alias ids carry no route: nothing is guessed from them.
        assertEquals(
            OpenRouterRouteRefusal.NotListed,
            refusal(OpenRouterRoutes.resolve(models, OpenRouterRoute.LowestPrice)),
        )
    }

    @Test
    fun `B-ROUTE-01-02 unlisted, turned off and alias-ambiguous routes are refused`() {
        val off = ComposerModels(choices = listOf(kimi, kimiFloor.copy(enabled = false)), selected = kimi)
        assertEquals(
            OpenRouterRouteRefusal.TurnedOff,
            refusal(OpenRouterRoutes.resolve(off, OpenRouterRoute.LowestPrice)),
        )
        assertEquals(OpenRouterRouteRefusal.NotListed, refusal(OpenRouterRoutes.resolve(off, OpenRouterRoute.Fastest)))
        // Two catalog entries map to the same upstream :floor id: which one is meant cannot be told.
        val twins = ComposerModels(choices = listOf(aliasBase, aliasLow, kimiFloor), selected = aliasBase)
        val twinIds = UpstreamModelIds { upstream[it.modelId] ?: it.modelId }
        assertEquals(
            OpenRouterRouteRefusal.ListedTwice,
            refusal(OpenRouterRoutes.resolve(twins, OpenRouterRoute.LowestPrice, twinIds)),
        )
        // A turned-off twin leaves one usable entry: that one is chosen.
        val oneUsable = twins.copy(choices = listOf(aliasBase, aliasLow, kimiFloor.copy(enabled = false)))
        assertSame(aliasLow, ready(OpenRouterRoutes.resolve(oneUsable, OpenRouterRoute.LowestPrice, twinIds)).model)
    }

    @Test
    fun `B-ROUTE-01-03 stale, stacked and thinking-mismatched routes are refused`() {
        val stale = ComposerModels(choices = listOf(kimiFloor, kimiNitro), selected = kimi)
        assertEquals(
            OpenRouterRouteRefusal.Unavailable,
            refusal(OpenRouterRoutes.resolve(stale, OpenRouterRoute.Fastest)),
        )
        val free = router("moonshotai/kimi-k2:free")
        val stacked = ComposerModels(choices = listOf(free, router("moonshotai/kimi-k2:free:nitro")), selected = free)
        assertEquals(
            OpenRouterRouteRefusal.Unavailable,
            refusal(OpenRouterRoutes.resolve(stacked, OpenRouterRoute.Fastest)),
            "a route never stacks on another suffix, even when such an id is listed",
        )
        val mismatch =
            ComposerModels(
                choices = listOf(kimi, kimiNitro.copy(variants = emptyList())),
                selected = kimi,
                variant = "high",
            )
        assertEquals(
            OpenRouterRouteRefusal.ThinkingLevel,
            refusal(OpenRouterRoutes.resolve(mismatch, OpenRouterRoute.Fastest)),
        )
        val unknown = ComposerModels(choices = listOf(aliasBase, aliasLow), selected = aliasBase)
        assertEquals(
            OpenRouterRouteRefusal.Unavailable,
            refusal(OpenRouterRoutes.resolve(unknown, OpenRouterRoute.LowestPrice) { null }),
            "a model with no known upstream id offers no route",
        )
    }

    @Test
    fun `B-ROUTE-01-06 an empty, loading or preview list is unconfirmed, never a refusal`() {
        val notYet =
            listOf(
                ComposerModels(selected = kimi),
                ComposerModels(selected = kimi, loading = true),
                ComposerModels(choices = listOf(kimi, kimiNitro), selected = kimi, loading = true),
                ComposerModels(choices = listOf(kimi, kimiNitro), selected = kimi, displayOnly = true),
            )
        for (models in notYet) {
            assertFalse(OpenRouterRoutes.offered(models), "$models")
            assertNull(OpenRouterRoutes.current(models), "$models")
            assertSame(OpenRouterRouteResult.Unconfirmed, OpenRouterRoutes.resolve(models, OpenRouterRoute.Fastest))
        }
        val live = ComposerModels(choices = listOf(kimi, kimiNitro), selected = kimi)
        assertSame(kimiNitro, ready(OpenRouterRoutes.resolve(live, OpenRouterRoute.Fastest)).model)
    }

    @Test
    fun `B-ROUTE-01-04 a provider id that only starts with openrouter never serves a route`() {
        val spoof =
            ComposerModel("openrouter-mirror", "moonshotai/kimi-k2:nitro", "Mirror", supportsAttachments = true)
        val without = ComposerModels(choices = listOf(kimi, spoof), selected = kimi)
        assertEquals(
            OpenRouterRouteRefusal.NotListed,
            refusal(OpenRouterRoutes.resolve(without, OpenRouterRoute.Fastest)),
        )
        val listedToo = without.copy(choices = listOf(spoof, kimi, kimiNitro))
        assertSame(kimiNitro, ready(OpenRouterRoutes.resolve(listedToo, OpenRouterRoute.Fastest)).model)
    }

    @Test
    fun `B-ROUTE-01-04 routing is offered only for a chosen model of the provider openrouter`() {
        val other = ComposerModel("openrouter-mirror", "moonshotai/kimi-k2", "Kimi", supportsAttachments = true)
        assertFalse(OpenRouterRoutes.offered(ComposerModels(choices = listOf(other, kimi), selected = other)))
        assertNull(OpenRouterRoutes.current(ComposerModels(choices = listOf(other, kimi), selected = other)))
        val serverDefault = ComposerModels(choices = listOf(kimi, kimiNitro), selected = kimi, usesDefault = true)
        assertFalse(OpenRouterRoutes.offered(serverDefault))
        assertEquals(
            OpenRouterRouteRefusal.Unavailable,
            refusal(OpenRouterRoutes.resolve(serverDefault, OpenRouterRoute.Fastest)),
        )
        assertFalse(OpenRouterRoutes.offered(ComposerModels(selected = kimi)))
    }

    // ---- ROUTE-03: the live upstream id the server reports (ComposerModel.upstreamModelId), with no lookup given ----

    private fun live(id: String, upstream: String?, variants: List<String> = listOf("low", "high")) =
        router(id, variants).copy(upstreamModelId = upstream)

    private val liveBase = live("kimi", "moonshotai/kimi-k2")
    private val liveLow = live("low", "moonshotai/kimi-k2:floor")
    private val liveFast = live("fast", "moonshotai/kimi-k2:nitro")

    @Test
    fun `B-ROUTE-01-11 aliases low and fast resolve by their live upstream ids to the exact catalog objects`() {
        val models =
            ComposerModels(choices = listOf(liveFast, liveBase, liveLow), selected = liveBase, variant = "high")
        assertEquals(OpenRouterRoute.Default, OpenRouterRoutes.current(models))
        assertSame(liveLow, ready(OpenRouterRoutes.resolve(models, OpenRouterRoute.LowestPrice)).model)
        val fast = ready(OpenRouterRoutes.resolve(models, OpenRouterRoute.Fastest))
        assertSame(liveFast, fast.model)
        assertEquals("high", fast.variant, "a level the route's model offers is kept")
        val fromLow = models.copy(selected = liveLow)
        assertEquals(OpenRouterRoute.LowestPrice, OpenRouterRoutes.current(fromLow))
        assertSame(liveBase, ready(OpenRouterRoutes.resolve(fromLow, OpenRouterRoute.Default)).model)
    }

    @Test
    fun `B-ROUTE-01-12 a catalog id whose upstream says otherwise never claims a route`() {
        // Listed as ":nitro", served upstream as the plain model: its suffix is not a route.
        val claimsNitro = live("moonshotai/kimi-k2:nitro", "moonshotai/kimi-k2")
        val models = ComposerModels(choices = listOf(liveBase, claimsNitro), selected = liveBase)
        assertEquals(
            OpenRouterRouteRefusal.NotListed,
            refusal(OpenRouterRoutes.resolve(models, OpenRouterRoute.Fastest)),
            "no model is served upstream as :nitro",
        )
        val chosen = models.copy(selected = claimsNitro)
        assertEquals(OpenRouterRoute.Default, OpenRouterRoutes.current(chosen), "its route is what upstream serves")
        val fromLow = ComposerModels(choices = listOf(liveBase, claimsNitro, liveLow), selected = liveLow)
        assertEquals(
            OpenRouterRouteRefusal.ListedTwice,
            refusal(OpenRouterRoutes.resolve(fromLow, OpenRouterRoute.Default)),
            "two catalog entries served as the same upstream model cannot be told apart",
        )
        // Listed without a suffix, served upstream as :floor: it is the Lowest price route.
        val plainLooking = live("moonshotai/kimi-k2-cheap", "moonshotai/kimi-k2:floor")
        val cheap = ComposerModels(choices = listOf(liveBase, plainLooking), selected = liveBase)
        assertSame(plainLooking, ready(OpenRouterRoutes.resolve(cheap, OpenRouterRoute.LowestPrice)).model)
    }

    @Test
    fun `B-ROUTE-01-13 live aliases refuse ambiguous, turned off, thinking-mismatched and unknown routes`() {
        val twin = live("low-2", "moonshotai/kimi-k2:floor")
        val twins = ComposerModels(choices = listOf(liveBase, liveLow, twin), selected = liveBase)
        assertEquals(
            OpenRouterRouteRefusal.ListedTwice,
            refusal(OpenRouterRoutes.resolve(twins, OpenRouterRoute.LowestPrice)),
        )
        val off = ComposerModels(choices = listOf(liveBase, liveFast.copy(enabled = false)), selected = liveBase)
        assertEquals(OpenRouterRouteRefusal.TurnedOff, refusal(OpenRouterRoutes.resolve(off, OpenRouterRoute.Fastest)))
        val noHigh =
            ComposerModels(
                choices = listOf(liveBase, liveLow.copy(variants = listOf("low"))),
                selected = liveBase,
                variant = "high",
            )
        assertEquals(
            OpenRouterRouteRefusal.ThinkingLevel,
            refusal(OpenRouterRoutes.resolve(noHigh, OpenRouterRoute.LowestPrice)),
        )
        // A listed model without a reported upstream id keeps its listed id; it is never matched by a guess.
        val unreported = live("moonshotai/kimi-k2:floor", null)
        val mixed = ComposerModels(choices = listOf(liveBase, unreported), selected = liveBase)
        assertSame(unreported, ready(OpenRouterRoutes.resolve(mixed, OpenRouterRoute.LowestPrice)).model)
        assertEquals(
            OpenRouterRouteRefusal.NotListed,
            refusal(OpenRouterRoutes.resolve(mixed, OpenRouterRoute.Fastest)),
        )
    }

    // ROUTE-08: a route this phone may add. The base is listed once, enabled, with an explicit upstream id.
    private val phoneBase = live("moonshotai/kimi-k2", "moonshotai/kimi-k2")
    private val phoneFloor = live("moonshotai/kimi-k2:floor", "moonshotai/kimi-k2:floor")
    private val phoneOther = ComposerModel("anthropic", "claude-sonnet-4-5", "Claude Sonnet 4.5", true)

    private fun phone(
        choices: List<ComposerModel> = listOf(phoneBase, phoneFloor, phoneOther),
        selected: ComposerModel? = phoneBase,
        variant: String = "high",
    ) = ComposerModels(choices, selected, variant = variant, canRegisterOpenRouterRoute = true, selectionRevision = 4)

    /** Its upstream id is not reported: the listed id is never taken for it (no suffix guessing). */
    private val unreported = phoneBase.copy(upstreamModelId = null)

    @Test
    fun `B-ROUTE-08-01 only an eligible missing phone route can be added, never a listed, remote or guessed one`() {
        val fastest = assertNotNull(OpenRouterRoutes.addable(phone(), OpenRouterRoute.Fastest))
        assertSame(phoneBase, fastest.base)
        assertEquals("moonshotai/kimi-k2", fastest.upstream)
        assertEquals(OpenRouterRoute.Fastest, fastest.route)
        assertEquals(PhoneRoute.Nitro, fastest.phoneRoute)
        val lowest = OpenRouterRoutes.addable(phone(listOf(phoneBase, phoneOther)), OpenRouterRoute.LowestPrice)
        assertEquals(PhoneRoute.Floor, assertNotNull(lowest).phoneRoute)
        // The listed choices stay as they are: Lowest price is listed, Default is the model itself.
        assertNull(OpenRouterRoutes.addable(phone(), OpenRouterRoute.LowestPrice))
        assertNull(OpenRouterRoutes.addable(phone(), OpenRouterRoute.Default))
        assertSame(phoneFloor, ready(OpenRouterRoutes.resolve(phone(), OpenRouterRoute.LowestPrice)).model)
        val never =
            mapOf(
                "remote" to phone().copy(canRegisterOpenRouterRoute = false),
                "server default" to phone().copy(usesDefault = true),
                "loading" to phone().copy(loading = true),
                "preview" to phone().copy(displayOnly = true),
                "cold" to phone(choices = emptyList()),
                "stale" to phone(choices = listOf(phoneFloor, phoneOther)),
                "disabled base" to phone(listOf(phoneBase.copy(enabled = false), phoneOther)),
                "base twice" to phone(listOf(phoneBase, phoneBase.copy(label = "Twin"))),
                "upstream twice" to phone(listOf(phoneBase, live("vendor/kimi-copy", "moonshotai/kimi-k2"))),
                "no upstream" to phone(listOf(unreported), unreported),
                "suffixed upstream" to phone(listOf(phoneFloor), phoneFloor),
                "alias base" to phone(listOf(liveBase), liveBase),
                "other provider" to phone(listOf(phoneOther.copy(upstreamModelId = "anthropic/claude")), phoneOther),
                "id taken" to phone(listOf(phoneBase, live("moonshotai/kimi-k2:nitro", "other/model"))),
                "routed elsewhere" to phone(listOf(phoneBase, live("vendor/fast", "moonshotai/kimi-k2:nitro"))),
                "turned off" to phone(listOf(phoneBase, live("moonshotai/kimi-k2:nitro", null).copy(enabled = false))),
                "level not offered" to phone(listOf(phoneBase.copy(variants = listOf("low")))),
            )
        for ((case, models) in never) {
            assertNull(OpenRouterRoutes.addable(models, OpenRouterRoute.Fastest), "never offered: $case")
        }
    }
}
