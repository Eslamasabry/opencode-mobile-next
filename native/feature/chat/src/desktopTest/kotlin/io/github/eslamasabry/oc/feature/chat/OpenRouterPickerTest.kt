package io.github.eslamasabry.oc.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import io.github.eslamasabry.oc.feature.chat.composer.ModelSheet
import io.github.eslamasabry.oc.feature.chat.composer.presentation.BasicComposerActions
import io.github.eslamasabry.oc.feature.chat.world.ComposerAgent
import io.github.eslamasabry.oc.feature.chat.world.ComposerModel
import io.github.eslamasabry.oc.feature.chat.world.ComposerModels
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.Allow
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.modal.KitSheetHost
import io.github.eslamasabry.oc.ui.kit.platform.DesktopKitPlatform
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * ROUTE-01: in "Choose a model", a model the person chose from OpenRouter offers Routing: Default, Lowest price and
 * Fastest. Each choice is the exact model this server lists (`<id>`, `<id>:floor`, `<id>:nitro` under the provider id
 * `openrouter`), handed to the existing model choice with the current thinking level; anything the server does not
 * list cleanly is refused on screen and the model stays as it is. Synthetic catalogs only, no network, no account.
 */
@OptIn(ExperimentalTestApi::class)
class OpenRouterPickerTest {
    private class Actions : BasicComposerActions {
        val selections = mutableListOf<Pair<ComposerModel?, String>>()

        override fun draftChanged(text: String) = Unit

        override suspend fun send(text: String): Boolean = true

        override suspend fun selectModel(choice: ComposerModel?, variant: String): Boolean {
            selections += choice to variant
            return true
        }
    }

    private val levels = listOf("low", "high")

    private fun router(id: String, label: String, variants: List<String> = levels, enabled: Boolean = true) =
        ComposerModel(
            providerId = "openrouter",
            modelId = id,
            label = label,
            supportsAttachments = true,
            variants = variants,
            providerName = "OpenRouter",
            enabled = enabled,
        )

    private val base = router("anthropic/claude-sonnet-4.5", "Claude Sonnet 4.5")
    private val floor = router("anthropic/claude-sonnet-4.5:floor", "Claude Sonnet 4.5 (floor)")
    private val nitro = router("anthropic/claude-sonnet-4.5:nitro", "Claude Sonnet 4.5 (nitro)")

    /** Its name reads like the fast route, its id is another model: never chosen by its name. */
    private val lookalike = router("anthropic/claude-sonnet-4.5-fast", "Claude Sonnet 4.5:nitro")

    /** The same id under another provider: only the provider id `openrouter` counts. */
    private val mirror =
        ComposerModel(
            "openrouter-mirror",
            "anthropic/claude-sonnet-4.5:nitro",
            "Mirror nitro",
            supportsAttachments = true,
            variants = levels,
            providerName = "Mirror",
        )

    private val direct =
        ComposerModel(
            "anthropic",
            "claude-sonnet-4-5",
            "Claude Sonnet 4.5",
            supportsAttachments = true,
            variants = levels,
            providerName = "Anthropic",
        )

    /** Enough rows for the sheet's search field (it shows from eight models). */
    private val fillers =
        (1..3).map {
            ComposerModel("anthropic", "claude-extra-$it", "Claude Extra $it", true, providerName = "Anthropic")
        }

    private val listed = listOf(mirror, lookalike, base, floor, nitro, direct) + fillers

    private val routerOnly = listOf(lookalike, base, floor, nitro)

    /** The same id as the fast route under another provider: only the provider id `openrouter` counts. */
    private val elsewhere =
        ComposerModel(
            "anthropic",
            "anthropic/claude-sonnet-4.5:nitro",
            "Elsewhere nitro",
            supportsAttachments = true,
            variants = levels,
            providerName = "Anthropic",
        )

    /** B-ROUTE-01-01's own catalog: OpenRouter beside the `openrouter-mirror` spoof, both without a known logo. */
    private val withMirror = listOf(mirror, lookalike, base, floor, nitro)

    /**
     * OpenRouter and Anthropic (a known logo): the same route proof as B-ROUTE-01-01 on a catalog whose tab strip does
     * not settle, so the route proof stands on its own while B-ROUTE-01-01 keeps the original scene for diagnosis.
     */
    private val twoProviders = listOf(elsewhere, lookalike, base, floor, nitro, direct)
    private val refusedList = listOf(base, floor, direct)
    private val routeList = refusedList + nitro

    /** How a scene is drawn: density, text scale, light or dark, and language. */
    private data class Look(
        val density: Float = 1f,
        val scale: Float = 1f,
        val mode: AppearanceMode = AppearanceMode.Dark,
        val localeTag: String = "en",
    )

    @Composable
    private fun Sheet(models: ComposerModels, actions: Actions, look: Look = Look(), onDismiss: () -> Unit = {}) {
        CompositionLocalProvider(LocalDensity provides Density(look.density, look.scale)) {
            KitTheme(
                platform = DesktopKitPlatform(),
                appearance = KitAppearance(mode = look.mode, motion = MotionLevel.Off),
                stillFrame = true,
                localeTag = look.localeTag,
            ) {
                Box(Modifier.fillMaxSize().background(LocalKitColors.current.ground)) {
                    KitSheetHost { ModelSheet(true, "p/s", models, actions, onDismiss = onDismiss) }
                }
            }
        }
    }

    private fun ComposeUiTest.tap(route: String) = tapSpoken("$ROUTING: $route")

    private fun ComposeUiTest.refusedWith(message: String) {
        onNodeWithText(message, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `B-ROUTE-01-01 Default, Lowest price and Fastest pick the exact OpenRouter models this server lists`() =
        picksRoutes(withMirror)

    @Test
    fun `B-ROUTE-01-07 the same route proof beside a provider with a known logo`() = picksRoutes(twoProviders)

    /**
     * ROUTE-03: the server lists aliases ("low", "fast") whose live upstream ids are the routes; the picker hands the
     * alias's own catalog object to the model choice, never an id built from the base.
     */
    @Test
    fun `B-ROUTE-01-14 live aliases low and fast are chosen by their upstream ids`() {
        val aliasBase = base.copy(modelId = "kimi", upstreamModelId = "moonshotai/kimi-k2")
        val aliasLow = floor.copy(modelId = "low", label = "Kimi low", upstreamModelId = "moonshotai/kimi-k2:floor")
        val aliasFast = nitro.copy(modelId = "fast", label = "Kimi fast", upstreamModelId = "moonshotai/kimi-k2:nitro")
        val actions = Actions()
        kitUiTest(360, 800) {
            val models =
                ComposerModels(listOf(elsewhere, direct, aliasBase, aliasLow, aliasFast), aliasBase, variant = "high")
            setContent { Sheet(models, actions) }
            waitForIdle()
            onNodeWithContentDescription("$ROUTING: $DEFAULT").assertIsSelected()
            tap(LOWEST)
            tap(FASTEST)
        }
        assertEquals(2, actions.selections.size, "one model choice per route: ${actions.selections}")
        assertSame(aliasLow, actions.selections[0].first, "Lowest price is the alias served as :floor")
        assertSame(aliasFast, actions.selections[1].first, "Fastest is the alias served as :nitro")
        assertEquals(listOf("high", "high"), actions.selections.map { it.second })
    }

    private fun picksRoutes(catalog: List<ComposerModel>) {
        val actions = Actions()
        var closed = 0
        kitUiTest(360, 800) {
            val models = ComposerModels(choices = catalog, selected = base, variant = "high")
            setContent { Sheet(models, actions, onDismiss = { closed++ }) }
            waitForIdle()
            onNodeWithText(ROUTING, useUnmergedTree = true).assertIsDisplayed()
            onNodeWithContentDescription("$ROUTING: $DEFAULT").assertIsSelected()
            onNodeWithContentDescription("$ROUTING: $LOWEST").assertIsNotSelected()
            tap(LOWEST)
            tap(FASTEST)
        }
        kitUiTest(360, 800) {
            val models = ComposerModels(choices = catalog, selected = nitro, variant = "high")
            setContent { Sheet(models, actions, onDismiss = { closed++ }) }
            waitForIdle()
            onNodeWithContentDescription("$ROUTING: $FASTEST").assertIsSelected()
            tap(DEFAULT)
        }
        assertEquals(3, closed, "a chosen route closes the sheet, as a chosen model row does")
        assertEquals(3, actions.selections.size, "one model choice per route: ${actions.selections}")
        assertSame(floor, actions.selections[0].first, "Lowest price is the listed :floor model itself")
        assertSame(nitro, actions.selections[1].first, "Fastest is the listed :nitro model itself")
        assertSame(base, actions.selections[2].first, "Default is the listed model without a suffix")
        assertEquals(listOf("high", "high", "high"), actions.selections.map { it.second }, "thinking is kept")
    }

    @Test
    fun `B-ROUTE-01-02 a route this server does not list, or lists turned off, is refused on screen`() =
        kitUiTest(360, 800, allow = NOTICE_MOVES) {
            val actions = Actions()
            val models =
                ComposerModels(choices = listOf(base, floor.copy(enabled = false), direct), selected = base)
            setContent { Sheet(models, actions) }
            waitForIdle()
            tap(FASTEST)
            refusedWith("This server doesn't offer $FASTEST for this model. $STAYS")
            tap(LOWEST)
            refusedWith("$LOWEST is turned off for this model on this server. $STAYS")
            assertEquals(emptyList(), actions.selections, "a refused route changes nothing")
            onNodeWithContentDescription("$ROUTING: $DEFAULT").assertIsSelected()
        }

    @Test
    fun `B-ROUTE-01-03 an ambiguous, stale or thinking-mismatched route is refused on screen`() {
        // The server lists the :floor model twice: which one is meant cannot be told.
        refuses(
            ComposerModels(choices = listOf(base, floor, floor.copy(label = "Twin")), selected = base),
            LOWEST,
            "This server lists $LOWEST for this model more than once. $STAYS",
        )
        // The fast model does not offer the thinking level in use: thinking is never dropped silently.
        refuses(
            ComposerModels(
                choices = listOf(base, nitro.copy(variants = emptyList())),
                selected = base,
                variant = "high",
            ),
            FASTEST,
            "$FASTEST doesn't offer the thinking level you chose. Set Thinking to Default first; $STAYS_LOWER",
        )
        // A refresh dropped the chosen model itself: its routes are not offered from a stale choice.
        refuses(
            ComposerModels(choices = listOf(floor, nitro, direct), selected = base),
            LOWEST,
            "Routing isn't available for this model right now. $STAYS",
        )
    }

    private fun refuses(models: ComposerModels, route: String, message: String) =
        kitUiTest(360, 800, allow = NOTICE_MOVES) {
            val actions = Actions()
            setContent { Sheet(models, actions) }
            waitForIdle()
            tap(route)
            refusedWith(message)
            assertEquals(emptyList(), actions.selections, "a refused route changes nothing ($route)")
        }

    @Test
    fun `B-ROUTE-01-04 Routing shows only for a chosen OpenRouter model and every other choice stays`() {
        val agents = listOf(ComposerAgent("build"), ComposerAgent("plan"))
        // Another provider's model: no Routing, its thinking levels, search and Server default as before.
        kitUiTest(360, 800) {
            setContent { Sheet(ComposerModels(choices = listed, selected = direct, agents = agents), Actions()) }
            waitForIdle()
            onAllNodesWithText(ROUTING, useUnmergedTree = true).assertCountEquals(0)
            onNodeWithText(THINKING, useUnmergedTree = true).assertIsDisplayed()
            onNodeWithTag("chat-model-search").assertIsDisplayed()
            onAllNodesWithTag("chat-model-default", useUnmergedTree = true).onFirst().assertExists()
        }
        // Server default that resolves to an OpenRouter model: the person chose no model, so no Routing.
        kitUiTest(360, 800) {
            setContent {
                Sheet(
                    ComposerModels(choices = listed, selected = base, usesDefault = true, serverDefault = base),
                    Actions(),
                )
            }
            waitForIdle()
            onAllNodesWithText(ROUTING, useUnmergedTree = true).assertCountEquals(0)
        }
        // A chosen OpenRouter model: Routing under Thinking, above the search, and the rest of the sheet kept.
        kitUiTest(360, 800) {
            setContent {
                Sheet(ComposerModels(choices = listed, selected = base, variant = "low", agents = agents), Actions())
            }
            waitForIdle()
            val thinking = onNodeWithText(THINKING, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val routing = onNodeWithText(ROUTING, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val search = onNodeWithTag("chat-model-search").fetchSemanticsNode().boundsInRoot
            assertTrue(thinking.bottom <= routing.top, "Thinking ($thinking) stays above Routing ($routing)")
            assertTrue(routing.bottom <= search.top, "Routing ($routing) is above the search field ($search)")
            onNodeWithContentDescription("Low").assertIsSelected()
            onAllNodesWithTag("chat-model-default", useUnmergedTree = true).onFirst().assertExists()
            onNodeWithTag("chat-model-list").assertIsDisplayed()
        }
    }

    @Test
    fun `B-ROUTE-01-05 routing chips read their names and stay whole at 360 dp with large text, also in Arabic`() {
        kitUiTest(360, 800) {
            setContent { Sheet(ComposerModels(choices = listed, selected = base), Actions(), Look(scale = 1.3f)) }
            waitForIdle()
            for (route in listOf(DEFAULT, LOWEST, FASTEST)) assertWhole("$ROUTING: $route")
            onNodeWithTag("chat-model-search").assertIsDisplayed()
            onNodeWithTag("chat-model-list").assertIsDisplayed()
        }
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ar"))
        try {
            kitUiTest(360, 800) {
                setContent {
                    val arabic = Look(scale = 1.3f, localeTag = "ar")
                    Sheet(ComposerModels(choices = listed, selected = base), Actions(), arabic)
                }
                waitForIdle()
                onNodeWithText(AR_ROUTING, useUnmergedTree = true).assertIsDisplayed()
                for (route in AR_ROUTES) assertWhole("$AR_ROUTING: $route")
                onNodeWithTag("chat-model-list").assertIsDisplayed()
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    /**
     * A cold server first answers with an empty catalog, then with its rows. Empty, still loading and a restart preview
     * are not yet the server's word: no Routing, no refusal, the existing Try again or loading row instead. Only the
     * live list makes a route choosable.
     */
    @Test
    fun `B-ROUTE-01-06 an empty, loading or preview catalog offers no routing until the live rows arrive`() {
        val notYet =
            listOf(
                ComposerModels(selected = base, loading = true),
                ComposerModels(choices = listed, selected = base, loading = true),
                ComposerModels(choices = listed, selected = base, displayOnly = true),
            )
        for (unconfirmed in notYet) {
            kitUiTest(360, 800) {
                val actions = Actions()
                setContent { Sheet(unconfirmed, actions) }
                waitForIdle()
                assertUnconfirmed()
                assertEquals(emptyList(), actions.selections)
            }
        }
        // The cold start: the server first answers with an empty list, then with its rows.
        kitUiTest(360, 800) {
            val actions = Actions()
            var models by mutableStateOf(ComposerModels(selected = base))
            setContent { Sheet(models, actions) }
            waitForIdle()
            assertUnconfirmed()
            onNodeWithText(RETRY, useUnmergedTree = true).assertIsDisplayed()
            mainClock.advanceTimeBy(WAIT_MS)
            models = ComposerModels(choices = listed, selected = base)
            waitForIdle()
            onNodeWithText(ROUTING, useUnmergedTree = true).assertIsDisplayed()
            tap(FASTEST)
            assertEquals(1, actions.selections.size, "only the live list chose a route: ${actions.selections}")
            assertSame(nitro, actions.selections.single().first)
        }
    }

    private fun ComposeUiTest.assertUnconfirmed() {
        onAllNodesWithText(ROUTING, useUnmergedTree = true).assertCountEquals(0)
        onAllNodesWithContentDescription("$ROUTING: $FASTEST").assertCountEquals(0)
        onAllNodesWithText(STAYS, substring = true, useUnmergedTree = true).assertCountEquals(0)
        onAllNodesWithText(STAYS_LOWER, substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    private fun ComposeUiTest.assertWhole(spoken: String) {
        val b = onNodeWithContentDescription(spoken).fetchSemanticsNode().boundsInRoot
        assertTrue(b.left >= 0f && b.right <= 360f, "'$spoken' is whole inside 360 dp: $b")
    }

    /**
     * The real sheet, before and after ROUTE-01, for review: phone 438 dp at text 0.85, compact phone 360 dp at text
     * 1.0 and 1.3, desktop 1280 dp, Arabic (right to left), light and dark; a chosen route, a refused route and another
     * provider's model, unchanged. A picture is named `before` when the sheet has no Routing yet.
     */
    /**
     * Diagnosis: B-ROUTE-01-01's exact scene (360 dp, OpenRouter beside `openrouter-mirror`, Thinking on) with Routing
     * absent, because the chosen model is the mirror's. If it fails like B-ROUTE-01-01, Routing is not the cause.
     */
    @Test
    fun `B-ROUTE-01-08 the original OpenRouter and mirror scene with Routing absent`() =
        kitUiTest(360, 800) {
            val mirrorChosen = ComposerModels(choices = withMirror, selected = mirror, variant = "high")
            setContent { Sheet(mirrorChosen, Actions()) }
            waitForIdle()
            onAllNodesWithText(ROUTING, useUnmergedTree = true).assertCountEquals(0)
            onNodeWithTag("chat-model-tabs").assertIsDisplayed()
        }

    /**
     * Diagnosis, the smallest shared scene: two providers without a known logo, one model each, no Thinking, no
     * Routing, opened at 360 dp. Nothing of ROUTE-01 is drawn.
     */
    @Test
    fun `B-ROUTE-01-09 two providers without a known logo, nothing of ROUTE-01 drawn`() =
        kitUiTest(360, 800) {
            val one = ComposerModel("openrouter", "vendor/one", "One", true, providerName = "OpenRouter")
            val two = ComposerModel("openrouter-mirror", "vendor/two", "Two", true, providerName = "Mirror")
            setContent { Sheet(ComposerModels(choices = listOf(one, two), selected = two), Actions()) }
            waitForIdle()
            onAllNodesWithText(ROUTING, useUnmergedTree = true).assertCountEquals(0)
            onNodeWithTag("chat-model-tabs").assertIsDisplayed()
        }

    /**
     * Diagnosis: the compact 360 dp pictures with their original catalogs (every provider, the mirror included).
     * Each scene runs on its own and the failures are listed together, so one does not hide the next.
     */
    @Test
    fun `B-ROUTE-01-10 the original compact 360 dp scenes`() {
        val failures =
            SHOTS.filter { it.widthDp <= COMPACT_DP }.mapNotNull { shot ->
                try {
                    render(shot, original = true)
                    null
                } catch (failure: Throwable) {
                    "${shot.name}: ${failure.message?.lineSequence()?.take(3)?.joinToString(" ")}"
                }
            }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun originalScene(scene: String): ComposerModels =
        when (scene) {
            "route" -> ComposerModels(listed, selected = floor, variant = "high")
            "refused" -> ComposerModels(refusedList, selected = base)
            else -> ComposerModels(listed, selected = direct)
        }

    @Test
    fun `B-ROUTE-01-05 render the picker for review`() {
        for (shot in SHOTS) render(shot)
    }

    private fun render(shot: Shot, original: Boolean = false) {
        val before = Locale.getDefault()
        if (shot.locale == "ar") Locale.setDefault(Locale.forLanguageTag("ar"))
        try {
            val size = (shot.widthDp * shot.density).toInt() to (shot.heightDp * shot.density).toInt()
            kitUiTest(size.first, size.second, allow = NOTICE_MOVES) {
                // The review pictures: wide ones show one provider per sheet, compact ones at most two (the kit's
                // tab strip settles otherwise; the original scenes stay in B-ROUTE-01-10 for diagnosis).
                val wide = shot.widthDp > COMPACT_DP
                val models =
                    if (original) originalScene(shot.scene)
                    else when (shot.scene) {
                        "route" -> ComposerModels(if (wide) routerOnly else routeList, floor, variant = "high")
                        "refused" -> ComposerModels(if (wide) listOf(base, floor) else refusedList, selected = base)
                        else -> ComposerModels(listOf(direct) + fillers, selected = direct)
                    }
                setContent { Sheet(models, Actions(), Look(shot.density, shot.scale, shot.mode, shot.locale)) }
                waitForIdle()
                val routing = if (shot.locale == "ar") AR_ROUTING else ROUTING
                val fastest = if (shot.locale == "ar") AR_ROUTES[2] else FASTEST
                val has = onAllNodesWithContentDescription("$routing: $fastest").fetchSemanticsNodes().isNotEmpty()
                if (shot.scene == "refused" && has) tapSpoken("$routing: $fastest")
                val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
                val phase = if (has) "after" else "before"
                val file = File("build/renders/route-01-${if (original) "orig-" else ""}$phase-${shot.name}.png")
                file.parentFile.mkdirs()
                ImageIO.write(image, "png", file)
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    private fun ComposeUiTest.tapSpoken(spoken: String) {
        onNodeWithContentDescription(spoken).performClick()
        waitForIdle()
    }

    private data class Shot(
        val name: String,
        val scene: String,
        val widthDp: Int,
        val heightDp: Int,
        val density: Float,
        val scale: Float,
        val mode: AppearanceMode,
        val locale: String = "en",
    )

    private companion object {
        const val ROUTING = "Routing"
        const val DEFAULT = "Default"
        const val LOWEST = "Lowest price"
        const val FASTEST = "Fastest"
        const val THINKING = "Thinking"
        const val STAYS = "Your model stays the same."
        const val STAYS_LOWER = "your model stays the same."
        const val RETRY = "Try again"
        const val WAIT_MS = 200L
        const val COMPACT_DP = 360
        const val NOTICE_WHY = "the refusal notice appears under Routing on the person's tap and moves the list down"

        /** The one intended motion: a refused route's notice, shown on the person's tap, moves what is under it. */
        val NOTICE_MOVES =
            setOf(
                Allow.jump("#chat-model-tabs", NOTICE_WHY),
                Allow.jump("#chat-model-list", NOTICE_WHY),
                Allow.jump("#chat-model-search", NOTICE_WHY),
                Allow.jump("#chat-model-default", NOTICE_WHY),
            )
        const val AR_ROUTING = "التوجيه"
        val AR_ROUTES = listOf("الافتراضي", "أقل سعر", "الأسرع")

        val SHOTS =
            listOf(
                Shot("phone438-text085-light-route", "route", 438, 900, 2.5f, 0.85f, AppearanceMode.Light),
                Shot("phone438-text085-dark-route", "route", 438, 900, 2.5f, 0.85f, AppearanceMode.Dark),
                Shot("phone438-text085-dark-refused", "refused", 438, 900, 2.5f, 0.85f, AppearanceMode.Dark),
                Shot("phone360-text13-light-refused", "refused", 360, 800, 3f, 1.3f, AppearanceMode.Light),
                Shot("phone360-text10-dark-other", "other", 360, 800, 3f, 1f, AppearanceMode.Dark),
                Shot("phone360-text10-light-ar-route", "route", 360, 800, 3f, 1f, AppearanceMode.Light, "ar"),
                Shot("phone360-text13-dark-ar-refused", "refused", 360, 800, 3f, 1.3f, AppearanceMode.Dark, "ar"),
                Shot("desktop1280-light-route", "route", 1280, 800, 1f, 1f, AppearanceMode.Light),
                Shot("desktop1280-dark-refused", "refused", 1280, 800, 1f, 1f, AppearanceMode.Dark),
                Shot("desktop1280-light-other", "other", 1280, 800, 1f, 1f, AppearanceMode.Light),
            )
    }
}
