package io.github.eslamasabry.oc.ui.kit.modal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.kit.FakeKitPlatform
import io.github.eslamasabry.oc.ui.kit.InWindow
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.frame.ScrollFadeRules
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.math.roundToInt

/** "Choose a model" as pages: which tabs there are, where it opens, what a search shows, and that a pick still works. */
@OptIn(ExperimentalTestApi::class)
class KitModelSheetPagesTest {
    private fun model(provider: String, name: String, id: String, label: String) = KitModelOption(provider, id, label, providerName = name)

    // A made-up provider: the real "zai" id is shown under its regional name (kitProviderName), which is not the point here.
    private val zai = listOf(model("zen", "Zen", "glm-5.3", "GLM-5.3"), model("zen", "Zen", "glm-5.3-flash", "GLM-5.3-Flash"))
    private val openai =
        listOf(
            model("openai", "OpenAI", "gpt-5.5", "GPT-5.5"),
            model("openai", "OpenAI", "gpt-5.5-2026-10-01", "GPT-5.5"),
            model("openai", "OpenAI", "gpt-5.6-sol", "GPT-5.6 Sol"),
        )
    private val opencode =
        (1..14).map { model("opencode", "OpenCode", "claude-$it", "Claude $it") } + model("opencode", "OpenCode", "gpt-5.5", "GPT-5.5")
    private val all = zai + openai + opencode

    // --- the layout as numbers ---------------------------------------------------------------------------------------

    @Test
    fun `the picks lead, then one page per provider with the chosen model's provider first`() {
        val pages = KitModelPages.pages(all, favorites = listOf(openai[2]), recent = listOf(zai[0]), current = openai[0].key, canFavorite = true)
        assertEquals(listOf(KitModelPages.PICKS, "provider:openai", "provider:opencode", "provider:zen"), pages.map { it.key })
        assertEquals(listOf(KitModelSectionKind.Favorites, KitModelSectionKind.Recent), pages[0].sections.map { it.kind })
        assertTrue(openai[2] in pages[1].sections.single().rows, "a favourite stays on its provider's page too")
        assertEquals(3, pages[1].sections.single().rows.size)
        assertEquals(0, KitModelPages.opening(pages, openai[0].key), "it opens on the picks when there are any")
    }

    @Test
    fun `with no picks it opens on the chosen model's provider, and the empty picks tab is there only where it can be filled`() {
        val fillable = KitModelPages.pages(all, current = opencode[3].key, canFavorite = true)
        assertEquals(KitModelPages.PICKS, fillable.first().key)
        assertTrue(fillable.first().sections.isEmpty())
        assertEquals(1, KitModelPages.opening(fillable, opencode[3].key))
        assertEquals("provider:opencode", fillable[1].key)
        assertEquals(1, KitModelPages.opening(fillable, null), "Server default: the first provider")
        val fixed = KitModelPages.pages(all, current = opencode[3].key, canFavorite = false)
        assertEquals(listOf("provider:opencode", "provider:openai", "provider:zen"), fixed.map { it.key })
        assertEquals(0, KitModelPages.opening(fixed, opencode[3].key))
    }

    @Test
    fun `one provider with no picks is one page, with a favourite it is two`() {
        assertEquals(1, KitModelPages.pages(zai, canFavorite = true).size)
        assertEquals(listOf(KitModelPages.PICKS, "provider:zen"), KitModelPages.pages(zai, favorites = listOf(zai[1]), canFavorite = true).map { it.key })
    }

    @Test
    fun `only models that share a name within one provider are twins and show their id`() {
        val twins = KitModelPages.twins(all)
        assertEquals(setOf(openai[0].key, openai[1].key), twins, "the OpenCode GPT-5.5 is another provider's, not a twin")
        assertEquals("gpt-5.5", KitModelPages.secondLine(openai[0], provider = null, twin = true))
        assertEquals("OpenAI · gpt-5.5-2026-10-01", KitModelPages.secondLine(openai[1], provider = "OpenAI", twin = true))
        assertNull(KitModelPages.secondLine(openai[2], provider = null, twin = false))
        assertEquals("OpenAI", KitModelPages.secondLine(openai[2], provider = "OpenAI", twin = false))
        assertEquals("Free · x", KitModelPages.secondLine(KitModelOption("p", "x", "X", supporting = "Free"), provider = "P", twin = true))
    }

    @Test
    fun `a search is one flat list across providers, each model once`() {
        val found = KitModelPages.results(all, favorites = listOf(openai[0]), recent = emptyList(), current = null, query = "gpt-5.5")
        assertEquals(setOf(openai[0].key, openai[1].key, opencode.last().key), found.map { it.key }.toSet())
        assertEquals(found.size, found.map { it.key }.toSet().size)
        assertEquals(openai[0].key, found.first().key, "a favourite leads")
    }

    // --- the sheet ---------------------------------------------------------------------------------------------------

    private class Scene(favorites: List<KitModelOption> = emptyList()) {
        var favorites by mutableStateOf(favorites)
        val chosen = mutableListOf<KitModelOption?>()
        val starred = mutableListOf<KitModelOption>()
        var dismissed = 0
        val platform = FakeKitPlatform()
    }

    @Composable
    private fun Sheet(
        scene: Scene,
        options: List<KitModelOption> = all,
        current: String? = zai[0].key,
        recent: List<KitModelOption> = emptyList(),
        level: MotionLevel = MotionLevel.Off,
    ) {
        CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
            KitTheme(KitAppearance(motion = level), scene.platform, "en", stillFrame = true) {
                InWindow(412, 915) {
                    KitSheetHost {
                        KitModelSheet(
                            visible = true,
                            onDismissRequest = { scene.dismissed++ },
                            options = options,
                            current = current,
                            onChoose = { scene.chosen += it },
                            favorites = scene.favorites,
                            recent = recent,
                            onToggleFavorite = { o ->
                                scene.starred += o
                                scene.favorites = if (o in scene.favorites) scene.favorites - o else scene.favorites + o
                            },
                        )
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    private fun ComposeUiTest.selected(tab: String, yes: Boolean = true) =
        onNode(hasContentDescription(tab)).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, yes))

    @Test
    fun `with favourites it opens on Favorites, each row with its provider as the second line`() = runComposeUiTest {
        val scene = Scene(favorites = listOf(openai[2], opencode[0]))
        setContent { Sheet(scene, recent = listOf(zai[1])) }
        settle()
        selected("Favorites")
        onNode(hasTestTag("chat-model-choice") and hasText("GPT-5.6 Sol") and hasText("OpenAI")).assertExists()
        onNode(hasTestTag("chat-model-choice") and hasText("Claude 1") and hasText("OpenCode")).assertExists()
        onNodeWithText("Recent").assertExists()
        onNode(hasTestTag("chat-model-choice") and hasText("GLM-5.3-Flash") and hasText("Zen")).assertExists()
        onNodeWithText("Server default").assertDoesNotExist() // the picks page holds only picks
        onNodeWithText("Claude 5").assertDoesNotExist()
    }

    @Test
    fun `with no favourites or recent picks it opens on the chosen model's provider and the picks tab says how to fill it`() = runComposeUiTest {
        val scene = Scene()
        setContent { Sheet(scene, current = openai[2].key) }
        settle()
        selected("OpenAI")
        selected("Favorites", yes = false)
        onNodeWithText("GPT-5.6 Sol").assertExists()
        onNode(hasContentDescription("Favorites")).performClick()
        settle()
        onNodeWithText("Star a model to keep it here.").assertExists()
        onNodeWithText("Server default").assertDoesNotExist()
    }

    @Test
    fun `one provider and no favourites shows no tab row`() = runComposeUiTest {
        val scene = Scene()
        setContent { Sheet(scene, options = opencode, current = null) }
        settle()
        assertTrue(onAllNodesWithTag("chat-model-tabs").fetchSemanticsNodes().isEmpty(), "a single tab is noise")
        onNodeWithText("Claude 1").assertExists()
        onNodeWithText("Server default").assertExists()
    }

    @Test
    fun `two models of one provider with the same name show their ids, the others do not`() = runComposeUiTest {
        val scene = Scene()
        setContent { Sheet(scene, current = openai[2].key) }
        settle()
        onNodeWithText("gpt-5.5").assertExists()
        onNodeWithText("gpt-5.5-2026-10-01").assertExists()
        onNodeWithText("gpt-5.6-sol").assertDoesNotExist()
    }

    @Test
    fun `typing in search gives way to one flat list and clearing it returns to the tab that was open`() = runComposeUiTest {
        val scene = Scene(favorites = listOf(zai[0]))
        setContent { Sheet(scene) }
        settle()
        onNode(hasContentDescription("OpenCode")).performClick()
        settle()
        selected("OpenCode")
        onNodeWithTag("kit-search-field").performTextInput("gpt-5.5")
        settle()
        assertTrue(onAllNodesWithTag("chat-model-tabs").fetchSemanticsNodes().isEmpty(), "the tabs give way")
        assertEquals(3, onAllNodesWithText("GPT-5.5").fetchSemanticsNodes().size, "found across providers")
        onNodeWithText("OpenAI · gpt-5.5").assertExists()
        onNode(hasTestTag("chat-model-choice") and hasText("OpenCode")).assertExists()
        onNodeWithText("Server default").assertDoesNotExist()
        onNodeWithTag("kit-search-field").performTextInput("zzz")
        settle()
        assertTrue(onAllNodesWithTag("chat-model-choice").fetchSemanticsNodes().isEmpty(), "nothing is called gpt-5.5zzz")
        onNodeWithText("Clear search").performClick()
        settle()
        selected("OpenCode")
        onNodeWithText("Claude 1").assertExists()
    }

    @Test
    fun `choosing a row, Server default and a star call what they always called`() = runComposeUiTest {
        val scene = Scene(favorites = listOf(zai[1]))
        setContent { Sheet(scene) }
        settle()
        onNodeWithText("GLM-5.3-Flash").performClick()
        onNode(hasContentDescription("Zen")).performClick()
        settle()
        onNodeWithText("Server default").performClick()
        assertEquals(listOf(zai[1], null), scene.chosen)
        onAllNodesWithContentDescription("Remove favorite")[0].performClick()
        settle()
        assertTrue(scene.favorites.isEmpty())
        assertTrue(scene.platform.haptics.isNotEmpty(), "the star ticks")
    }

    @Test
    fun `the title, the search field, the first tab and the rows share one start edge and the stars one column`() = runComposeUiTest {
        val scene = Scene()
        setContent { Sheet(scene, current = openai[2].key) }
        settle()
        val title = onNodeWithText("Choose a model", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val row = onNodeWithText("GPT-5.6 Sol", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(title.left, row.left, 1f, "one start edge")
        val search = onNodeWithTag("chat-model-search").fetchSemanticsNode().boundsInRoot
        val tab = onNode(hasContentDescription("Favorites")).fetchSemanticsNode().boundsInRoot
        assertEquals(search.left, tab.left, 1f, "the first tab starts on the same edge")
        val close = onNode(hasContentDescription("Close")).fetchSemanticsNode().boundsInRoot
        val star = onAllNodesWithContentDescription("Add favorite").fetchSemanticsNodes().first().boundsInRoot
        assertEquals(close.center.x, star.center.x, 1f, "the stars stand in one column under Close")
        onNodeWithTag("kit-choice-tick", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a swipe inside the sheet turns the page and a drag down a list scrolls it`() = runComposeUiTest {
        val scene = Scene(favorites = listOf(zai[0]))
        setContent { Sheet(scene, current = opencode[0].key, level = MotionLevel.Full) }
        settle()
        selected("Favorites")
        onNodeWithTag("kit-tab-pages").performTouchInput { swipeLeft() }
        settle()
        selected("OpenCode")
        onNodeWithText("Claude 1").assertExists()
        onNodeWithTag("chat-model-list").performTouchInput { swipeUp() }
        settle()
        selected("OpenCode")
        onNodeWithText("Claude 1").assertDoesNotExist()
        assertEquals(0, scene.dismissed)
    }

    @Test
    fun `the sheet still closes by dragging its handle down`() = runComposeUiTest {
        val scene = Scene(favorites = listOf(zai[0]))
        setContent { Sheet(scene, level = MotionLevel.Full) }
        settle()
        onNodeWithTag("kit-sheet").performTouchInput { swipe(Offset(centerX, 10f), Offset(centerX, height * 0.7f), durationMillis = 200) }
        settle()
        assertEquals(1, scene.dismissed)
    }

    // --- input a kit part must survive (device crash 2026-11-11) -------------------------------------------------------

    // A real catalog: two entries of one provider reach the sheet with the same provider and model id, so the same key.
    private val fable = model("anthropic", "Anthropic", "claude-fable-5-2", "Claude Fable 5.2")
    private val fableFast = model("anthropic", "Anthropic", "claude-fable-5-2", "Claude Fable 5.2 Fast")
    private val withRepeats = zai + opencode + listOf(fable, fableFast, model("anthropic", "Anthropic", "claude-opus-5-5", "Claude Opus 5.5"))

    @Test
    fun `list keys stay unique whatever the server sends`() {
        assertEquals(listOf("a/x", "a/y"), KitModelPages.listKeys(listOf("a/x", "a/y")), "keys that differ are left alone")
        val keys = KitModelPages.listKeys(listOf("a/x", "a/x", "default", "a/x", "above"), reserved = setOf("above", "below"))
        assertEquals(5, keys.toSet().size, "each row has its own key: $keys")
        assertEquals("a/x", keys[0], "the first keeps its key, so its row keeps its state when a repeat appears")
        assertTrue("above" !in keys && "below" !in keys, "and none takes a slot the list keeps for itself")
    }

    @Test
    fun `two models that share a key are both listed and paging to their page does not throw`() = runComposeUiTest {
        assertEquals(fable.key, fableFast.key)
        val scene = Scene(favorites = listOf(zai[0]))
        setContent { Sheet(scene, options = withRepeats, level = MotionLevel.Full) }
        settle()
        selected("Favorites")
        // Favorites, then the chosen model's provider, then Anthropic: two swipes.
        onNodeWithTag("kit-tab-pages").performTouchInput { swipeLeft() }
        settle()
        onNodeWithTag("kit-tab-pages").performTouchInput { swipeLeft() }
        settle()
        selected("Anthropic")
        onNodeWithText("Claude Fable 5.2").assertExists()
        onNodeWithText("Claude Fable 5.2 Fast").assertExists()
        onNodeWithText("Claude Opus 5.5").assertExists()
    }

    @Test
    fun `choosing or starring one of two models that share a key acts on the row that was touched`() = runComposeUiTest {
        val scene = Scene()
        setContent { Sheet(scene, options = withRepeats, current = fable.key) }
        settle()
        selected("Anthropic")
        assertEquals(1, onAllNodesWithTag("kit-choice-tick", useUnmergedTree = true).fetchSemanticsNodes().size, "one model is the chosen one, so one tick")
        onNodeWithText("Claude Fable 5.2 Fast").performClick()
        assertEquals(listOf<KitModelOption?>(fableFast), scene.chosen)
        onNode(hasContentDescription("Add favorite") and hasAnyAncestor(hasTestTag("chat-model-choice") and hasText("Claude Fable 5.2 Fast"))).performClick()
        settle()
        assertEquals(listOf(fableFast), scene.starred)
    }

    @Test
    fun `a search that finds two models with one key lists both`() = runComposeUiTest {
        val scene = Scene()
        setContent { Sheet(scene, options = withRepeats) }
        settle()
        onNodeWithTag("kit-search-field").performTextInput("fable")
        settle()
        onNodeWithText("Claude Fable 5.2").assertExists()
        onNodeWithText("Claude Fable 5.2 Fast").assertExists()
    }

    @Test
    fun `two providers with the same name are two tabs with their own pages`() = runComposeUiTest {
        val first = listOf(model("acme-eu", "Acme", "one", "Acme One"))
        val second = listOf(model("acme-us", "Acme", "two", "Acme Two"))
        val pages = KitModelPages.pages(first + second + zai, current = zai[0].key, canFavorite = false)
        assertEquals(pages.size, pages.map { it.key }.toSet().size, "every page has its own key")
        val scene = Scene()
        setContent { Sheet(scene, options = first + second + zai, level = MotionLevel.Full) }
        settle()
        assertEquals(2, onAllNodesWithContentDescription("Acme").fetchSemanticsNodes().size)
        onAllNodesWithContentDescription("Acme")[0].performClick()
        settle()
        onNodeWithText("Acme One").assertExists()
        onNodeWithTag("kit-tab-pages").performTouchInput { swipeLeft() }
        settle()
        onNodeWithText("Acme Two").assertExists()
        onNodeWithText("Acme One").assertDoesNotExist()
    }

    @Test
    fun `while a finger drags, the two pages move as one strip and the next page is only at the right`() = runComposeUiTest {
        val scene = Scene()
        // Favorites (empty), then Zen (the chosen model's provider, where it opens), then OpenAI.
        setContent { Sheet(scene, options = zai + openai, current = zai[0].key, level = MotionLevel.Full) }
        settle()
        selected("Zen")
        fun x(text: String) = onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x
        val pageA = onNodeWithTag("chat-model-list").fetchSemanticsNode()
        val width = pageA.size.width.toFloat()
        val left = pageA.positionInRoot.x
        val marker = x("GLM-5.3-Flash")
        // A real pointer: down, several moves, no up.
        mainClock.autoAdvance = false
        onNodeWithTag("kit-tab-pages").performTouchInput {
            down(Offset(this.width * 0.8f, this.height * 0.5f))
            moveBy(Offset(-30f, 0f))
            moveBy(Offset(-40f, 0f))
            moveBy(Offset(-50f, 0f))
        }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        val lists = onAllNodesWithTag("chat-model-list").fetchSemanticsNodes().sortedBy { it.positionInRoot.x }
        assertEquals(2, lists.size, "the page being left and the page arriving, nothing else")
        val a = lists[0].positionInRoot.x
        val b = lists[1].positionInRoot.x
        val moved = left - a
        assertTrue(moved > 60f && moved <= 120f, "the page under the finger moved left with it: $moved of 120 px dragged")
        assertEquals(marker - moved, x("GLM-5.3-Flash"), 0.5f, "its rows moved by exactly as much")
        assertEquals(a + width, b, 0.5f, "the next page starts where this one ends")
        // Nothing of the next page lies inside the page being left: every one of its rows is past that page's end.
        for (row in listOf("GPT-5.6 Sol", "gpt-5.5", "gpt-5.5-2026-10-01")) {
            assertTrue(x(row) >= a + width, "$row of the next page is at ${x(row)}, right of ${a + width}")
        }
        onNodeWithTag("kit-tab-pages").performTouchInput { up() }
        mainClock.autoAdvance = true
        settle()
    }

    // --- a provider swiped into view stays in reach (#190) ----------------------------------------------------------

    /** The window the sheet is laid out in: its size in dp (1 px each), the text scale and the reading direction. */
    private data class Room(
        val name: String,
        val width: Int,
        val height: Int,
        val fontScale: Float = 1f,
        val rtl: Boolean = false,
    )

    // Ten providers, so at 360 dp most tabs lie past the strip's end; Atlas holds the chosen model and the favourite.
    private val providers =
        listOf("Atlas", "Borealis", "Cobalt", "Delta", "Ember", "Fjord", "Granite", "Harbor", "Iris", "Juniper")
    private val many =
        providers.flatMap { p ->
            val id = p.lowercase()
            listOf(model(id, p, "$id-one", "$p One"), model(id, p, "$id-two", "$p Two"))
        }

    @Composable
    private fun ManySheet(scene: Scene, room: Room) {
        CompositionLocalProvider(LocalDensity provides Density(1f, room.fontScale)) {
            KitTheme(KitAppearance(motion = MotionLevel.Full), scene.platform, "en", stillFrame = true) {
                val direction = if (room.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    InWindow(room.width, room.height) {
                        KitSheetHost {
                            KitModelSheet(
                                visible = true,
                                onDismissRequest = { scene.dismissed++ },
                                options = many,
                                current = many[0].key,
                                onChoose = { scene.chosen += it },
                                favorites = scene.favorites,
                                onToggleFavorite = {},
                            )
                        }
                    }
                }
            }
        }
    }

    private val strip = hasTestTag("chat-model-tabs") or hasTestTag("kit-tab-strip")

    /** How far the provider tabs are scrolled from their start, and how far they can be. */
    private fun ComposeUiTest.stripScroll(): Pair<Float, Float> {
        val range = SemanticsProperties.HorizontalScrollAxisRange
        val node = onNode(SemanticsMatcher.keyIsDefined(range) and hasAnyAncestor(strip)).fetchSemanticsNode()
        val axis = node.config[range]
        return axis.value() to axis.maxValue()
    }

    /**
     * A finger swipes the provider tabs three times toward their far end (the left end in Arabic), then lets go. The
     * swipes must move the strip, or the test would prove nothing; what the strip did is kept for the messages.
     */
    private fun ComposeUiTest.browseToFarEnd(rtl: Boolean) {
        val start = stripScroll()
        mainClock.autoAdvance = false
        onNode(strip).performTouchInput { repeat(3) { if (rtl) swipeRight() else swipeLeft() } }
        mainClock.advanceTimeByFrame()
        val released = stripScroll()
        mainClock.autoAdvance = true
        settle()
        trail = "strip scroll ${start.first} before the swipes, ${released.first} at release, " +
            "${stripScroll().first} at rest, of ${start.second}"
        assertTrue(released.first > start.first + SWIPED, "the swipes moved the strip: $trail")
    }

    private var trail = ""

    /** The tab's own box (its bounds in the tree are clipped by the strip, so a hidden tab would read as empty). */
    private fun ComposeUiTest.wholeInStrip(tab: String) {
        val box = onNode(strip).fetchSemanticsNode().boundsInRoot
        val node = onNode(hasContentDescription(tab)).fetchSemanticsNode()
        val left = node.positionInRoot.x
        val right = left + node.size.width
        val whole = node.size.width > 0 && left >= box.left - 0.5f && right <= box.right + 0.5f
        assertTrue(whole, "the $tab tab at $left..$right lies whole inside the strip $box; $trail")
    }

    /** The window as it stands once everything has settled (a chosen end tab packs the strip in a few steps). */
    /**
     * The chosen [tab] lies whole in the strip and clear of every edge fade that is showing (a fade shows only where
     * more of the strip lies past that edge): its words and pill are never half melted away.
     */
    private fun ComposeUiTest.clearOfFade(tab: String, rtl: Boolean) {
        wholeInStrip(tab)
        val box = onNode(strip).fetchSemanticsNode().boundsInRoot
        val node = onNode(hasContentDescription(tab)).fetchSemanticsNode()
        val left = node.positionInRoot.x
        val right = left + node.size.width
        val (value, max) = stripScroll()
        val edges = ScrollFadeRules.edges(value.roundToInt(), max.roundToInt())
        val (fadeLeft, fadeRight) = ScrollFadeRules.leftRight(edges, rtl)
        val fade = ScrollFadeRules.DEFAULT_WIDTH_DP.toFloat()
        val clear = (!fadeLeft || left >= box.left + fade - 0.5f) && (!fadeRight || right <= box.right - fade + 0.5f)
        assertTrue(clear, "the $tab tab at $left..$right sits under a fade (left $fadeLeft, right $fadeRight) of $box")
    }

    private fun ComposeUiTest.picture(name: String) {
        settle()
        val out = File("build/renders/kit-model-provider-scroll").also(File::mkdirs)
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    /** Runs [body] in each room and reports every room that fails, so one room's failure hides no other's picture. */
    private fun eachRoom(rooms: List<Room>, body: ComposeUiTest.(Room) -> Unit) {
        val failed = ArrayList<String>()
        for (room in rooms) {
            try {
                runDesktopComposeUiTest(room.width, room.height) { body(room) }
            } catch (e: AssertionError) {
                failed += "${room.name}: ${e.message}"
            }
        }
        assertTrue(failed.isEmpty(), failed.joinToString("\n"))
    }

    @Test
    fun `B-KIT-2052 a provider swiped into view stays whole and tappable, browsing changes neither model nor page`() {
        eachRoom(listOf(PHONE, WIDE)) { room ->
            val scene = Scene(favorites = listOf(many[0]))
            setContent { ManySheet(scene, room) }
            settle()
            selected("Favorites")
            browseToFarEnd(room.rtl)
            picture("${room.name}-1-released")
            wholeInStrip(LAST)
            onNode(hasContentDescription(LAST)).assertHasClickAction()
            selected("Favorites")
            selected(LAST, yes = false)
            onNode(hasTestTag("chat-model-choice") and hasText("Atlas One") and hasText("Atlas")).assertExists()
            assertTrue(scene.chosen.isEmpty(), "browsing chose ${scene.chosen}")
            assertEquals(0, scene.dismissed)
        }
    }

    @Test
    fun `B-KIT-2053 a tap on a swiped-to provider opens it once and page changes keep the chosen tab in view`() {
        eachRoom(listOf(PHONE, PHONE_RTL_LARGE, WIDE)) { room ->
            val scene = Scene(favorites = listOf(many[0]))
            setContent { ManySheet(scene, room) }
            settle()
            // An ordinary tap on the tab beside Favorites, to know what one tap does.
            var before = scene.platform.haptics.size
            onNode(hasContentDescription(FIRST)).performClick()
            settle()
            val oneTap = scene.platform.haptics.size - before
            selected(FIRST)
            browseToFarEnd(room.rtl)
            picture("${room.name}-2-browsed")
            wholeInStrip(LAST)
            before = scene.platform.haptics.size
            onNode(hasContentDescription(LAST)).performClick()
            settle()
            picture("${room.name}-2-tapped")
            assertEquals(oneTap, scene.platform.haptics.size - before, "the far tab opened once, as a near one does")
            selected(LAST)
            selected(FIRST, yes = false)
            onNodeWithText("Juniper One").assertExists()
            wholeInStrip(LAST)
            // The pages turned back by a finger: the tab they land on is chosen and in view.
            onNodeWithTag("kit-tab-pages").performTouchInput { if (room.rtl) swipeLeft() else swipeRight() }
            settle()
            selected(PREVIOUS)
            wholeInStrip(PREVIOUS)
            assertTrue(scene.chosen.isEmpty(), "tabs and pages chose ${scene.chosen}")
        }
    }

    @Test
    fun `B-KIT-2057 a chosen provider tab rests clear of the edge fade, first and last, in either direction`() {
        eachRoom(listOf(PHONE, PHONE_RTL_LARGE, WIDE)) { room ->
            val scene = Scene(favorites = listOf(many[0]))
            setContent { ManySheet(scene, room) }
            settle()
            picture("${room.name}-0-opened")
            clearOfFade("Favorites", room.rtl)
            browseToFarEnd(room.rtl)
            onNode(hasContentDescription(LAST)).performClick()
            settle()
            clearOfFade(LAST, room.rtl)
            // The pages turned back by a finger: the tab they land on rests clear of the fade too.
            onNodeWithTag("kit-tab-pages").performTouchInput { if (room.rtl) swipeLeft() else swipeRight() }
            settle()
            selected(PREVIOUS)
            clearOfFade(PREVIOUS, room.rtl)
        }
    }

    private companion object {
        const val FIRST = "Atlas"
        const val LAST = "Juniper"
        const val PREVIOUS = "Iris"
        const val SWIPED = 100f
        val PHONE = Room("phone-360x800-t10", 360, 800)
        val PHONE_RTL_LARGE = Room("phone-rtl-360x800-t13", 360, 800, fontScale = 1.3f, rtl = true)
        val WIDE = Room("wide-1280x800-t10", 1280, 800)
    }
}
