package io.github.eslamasabry.oc.ui.kitchat.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.core.security.Redactor
import io.github.eslamasabry.oc.ui.design.effects.AppearanceMode
import io.github.eslamasabry.oc.ui.design.effects.KitAppearance
import io.github.eslamasabry.oc.ui.design.motion.MotionLevel
import io.github.eslamasabry.oc.ui.gate.flicker.KitUiTest
import io.github.eslamasabry.oc.ui.gate.flicker.kitUiTest
import io.github.eslamasabry.oc.ui.kit.KitTheme
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitColors
import io.github.eslamasabry.oc.ui.kitchat.ChatFakePlatform
import io.github.eslamasabry.oc.ui.kitchat.LocalKitRedactor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The kit's Activity timeline (B-CHAT-ACT-007/008): its words, its fit at 360 dp, its note's fold. */
@OptIn(ExperimentalTestApi::class)
class KitActivityTimelineTest {
    private val note =
        "Set up the Pro and Team plans in the catalog with monthly and annual prices. The annual price saves two " +
            "months. The checkout test still fails on the currency rounding for yen; that needs a decision first."

    private val items =
        listOf(
            KitActivityHeading("g1", "Ship the pricing page for the…"),
            KitActivityEvent(
                "e1",
                0,
                "Agent",
                "read",
                null,
                KitActivityChip.File("PricingPage.kt", null, null),
                "9:12 AM",
            ),
            KitActivityEvent("e2", 0, "Agent", "handed work to a helper", "Set up plans", null, "9:13", opensLane = 1),
            KitActivityEvent(
                "e3",
                1,
                "checkout",
                "edited",
                null,
                KitActivityChip.File("PricingPageHeroBannerCopyForTheAnnualAndMonthlyPlans.md", 184, 8),
                "9:14 AM",
            ),
            KitActivityNote("n1", 1, note),
            KitActivityEvent("e4", 1, "checkout", "finished", null, null, "9:15 AM", closesLanes = setOf(1)),
            KitActivityEvent(
                "e5",
                0,
                "Agent",
                "ran",
                "npm test -- pricing",
                KitActivityChip.Failure("Failed, exit 1"),
                "9:16 AM",
                failed = true,
            ),
            KitActivityEvent(
                "e6",
                1,
                "checkout",
                "ran",
                null,
                KitActivityChip.Command("./gradlew :feature:checkout:test"),
                "9:17 AM",
                failed = true,
                failure = "Failed",
            ),
            KitActivityEvent("e7", 2, "copy", "edited", null, KitActivityChip.File("PricingCopy.kt", 62, 8), "9:18 AM"),
            KitActivityEvent(
                "e8",
                1,
                "checkout",
                "edited",
                null,
                KitActivityChip.File("PlanCatalog.kt", 184, null),
                "9:19 AM",
            ),
        )

    /** Chip words that each fit a whole line: none may end a line inside a word. */
    private val fitting = listOf("PricingPage.kt", "PlanCatalog.kt", "PricingCopy.kt")

    private fun KitUiTest.scene(width: Int, scale: Float, locale: String = "en") {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
                KitTheme(
                    appearance = KitAppearance(mode = AppearanceMode.Light, motion = MotionLevel.Off),
                    platform = ChatFakePlatform(),
                    localeTag = locale,
                    stillFrame = true,
                ) {
                    CompositionLocalProvider(LocalKitRedactor provides Redactor()) {
                        Box(Modifier.width(width.dp).background(LocalKitColors.current.ground).padding(16.dp)) {
                            KitActivityTimeline("Activity", "Ship the pricing page", "5 events", items)
                        }
                    }
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun `B-CHAT-ACT-007 the timeline shows its header, heading, words and chips`() =
        kitUiTest(412, 900) {
            scene(412, 1f)
            for (words in listOf("Activity", "Ship the pricing page", "5 events", "Ship the pricing page for the…")) {
                onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode()
            }
            // One sentence per row: the actor, the verb and its subject read together.
            val sentence = onNodeWithText("npm test -- pricing", substring = true, useUnmergedTree = true)
            val words = sentence.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
            assertTrue("Agent" in words && " ran " in words, "actor and verb in the same sentence: $words")
            onNodeWithText("Failed, exit 1", useUnmergedTree = true).fetchSemanticsNode()
            onNodeWithText("+184 −8", useUnmergedTree = true).fetchSemanticsNode()
        }

    @Test
    fun `B-CHAT-ACT-007 at 360 dp and text 1_3 every time and chip stays inside the width`() =
        kitUiTest(360, 1400) {
            scene(360, 1.3f)
            for (tag in listOf("kit-activity-time", "kit-activity-chip")) {
                val nodes = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
                assertTrue(nodes.isNotEmpty(), "$tag drawn")
                for (n in nodes) {
                    val b = n.boundsInRoot
                    assertTrue(b.left >= 0f && b.right <= 360f && b.width > 0f, "$tag inside 360 dp: $b")
                }
            }
        }

    @Test
    fun `B-CHAT-ACT-008 a helper's note folds to two lines`() =
        kitUiTest(360, 1400) {
            scene(360, 1f)
            val node = onNodeWithTag("kit-activity-note", useUnmergedTree = true).fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            assertEquals(2, layouts.single().lineCount, "two lines")
            assertTrue(layouts.single().hasVisualOverflow, "the rest is folded behind an ellipsis")
        }

    @Test
    fun `B-CHAT-ACT-007 at 360 dp no chip ends a line inside a word, text 1_0 and 1_3, English and Arabic`() {
        for (locale in listOf("en", "ar")) for (scale in listOf(1f, 1.3f)) kitUiTest(360, 1800) {
            scene(360, scale, locale)
            // A file name that fits a line keeps to one line: the chip gets the row's whole width before it wraps.
            for (name in fitting) {
                val lines = layoutOf(name).lineCount
                assertEquals(1, lines, "$locale ${scale}x: '$name' is squeezed onto $lines lines")
            }
            // A command breaks only at a space or after a slash, or inside one word longer than a whole line.
            val split = splitWords(layoutOf("feature:checkout:test"))
            assertTrue(split.isEmpty(), "$locale ${scale}x: the command breaks inside a word: $split")
        }
    }

    private fun KitUiTest.layoutOf(words: String): TextLayoutResult {
        val node = onNodeWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single()
    }

    private companion object {
        val ZERO_WIDTH_SPACE = Char(0x200B)

        /**
         * Each line end inside a word, as "before|after": not at a space (or the chip's invisible break after one),
         * not after a slash, and not inside a line that is one word on its own (a word longer than a whole line).
         */
        fun splitWords(layout: TextLayoutResult): List<String> {
            val text = layout.layoutInput.text.text
            fun breakable(c: Char) = c.isWhitespace() || c == ZERO_WIDTH_SPACE
            return (0 until layout.lineCount - 1).mapNotNull { i ->
                val end = layout.getLineEnd(i)
                val pair = "${text.getOrNull(end - 1) ?: ' '}${text.getOrNull(end) ?: ' '}"
                val soft = pair.any(::breakable) || pair[0] == '/'
                val oneWord = text.substring(layout.getLineStart(i), end).none { breakable(it) || it == '/' }
                if (soft || oneWord) null else text.substring(0, end) + "|" + text.substring(end)
            }
        }
    }
}
