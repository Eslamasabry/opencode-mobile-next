package io.github.eslamasabry.oc.ui.kitchat.markdown

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import io.github.eslamasabry.oc.ui.kitchat.ChatTestTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * NIGHT-01 (B-628, B-CHAT-163-02): a link in a reply is Compose's own inline link. A screen reader finds it as a
 * link of its own, a tap on it opens it once, and the tap never reaches the message's tap around it (the menu).
 */
@OptIn(ExperimentalTestApi::class)
class KitMarkdownLinkTest {
    private val url = "https://example.com/docs"
    private val shown = "See the docs before you merge."
    private val inlineLink = SemanticsMatcher.keyIsDefined(SemanticsProperties.LinkTestMarker)

    @Test
    fun `B-CHAT-163-12 a reply's link is an accessible link, its tap opens it once and opens no menu`() =
        runComposeUiTest {
            val opened = mutableListOf<String>()
            var menus = 0
            setContent {
                ChatTestTheme {
                    Box(Modifier.clickable(onClickLabel = "Message actions") { menus++ }) {
                        KitMarkdown(
                            TestStreamingMarkdown.parse("See [the docs]($url) before you merge."),
                            KitMarkdownActions(onLink = { opened += it }),
                        )
                    }
                }
            }
            val words = onNodeWithText(shown, useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            words.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val drawn = layouts.first().layoutInput.text
            val links = drawn.getLinkAnnotations(0, drawn.length).map { it.item }
            assertEquals(listOf(url), links.filterIsInstance<LinkAnnotation.Clickable>().map { it.tag }, "drawn links")
            onNode(inlineLink, useUnmergedTree = true).assertHasClickAction().performClick()
            waitForIdle()
            assertEquals(listOf(url), opened, "a tap on the link opens it once")
            assertEquals(0, menus, "a tap on the link opens no menu")
            // A tap on words that are not the link still belongs to the message.
            val see = layouts.first().getBoundingBox(shown.indexOf("See") + 1).center
            words.performTouchInput { click(see) }
            waitForIdle()
            assertEquals(1, menus, "a tap on other words still opens the menu")
            assertEquals(listOf(url), opened, "a tap on other words opens no link")
        }
}
