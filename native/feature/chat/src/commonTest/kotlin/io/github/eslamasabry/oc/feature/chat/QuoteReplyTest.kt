package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.feature.chat.presentation.QuoteRules
import io.github.eslamasabry.oc.feature.chat.presentation.formatQuotedReply
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Issue 165 (lead decision OQ-12): a quote rides as a chip above the message box; Send puts it, as a clean Markdown
 * quote, above the person's words. The words typed are never changed by it.
 */
class QuoteReplyTest {
    @Test
    fun `B-165-001 the quote goes above the message after a blank line`() {
        assertEquals("> Use the cache\n\nwhy here?", formatQuotedReply("Use the cache", "why here?"))
        assertEquals(
            "> line one\n> line two\n\nmy words\nsecond line",
            formatQuotedReply("line one\nline two", "my words\nsecond line"),
            "the person's words go as they were typed",
        )
    }

    @Test
    fun `B-165-001 every line is quoted, a blank inner line keeps the quote, outer blank lines go`() {
        assertEquals(
            "> first line\n>\n> second line\n\nok",
            formatQuotedReply("\n\n  \nfirst line\n\nsecond line\n \n\n", "ok"),
        )
    }

    @Test
    fun `B-165-002 a blank passage sends the words alone, a blank message sends the quote alone`() {
        assertEquals("my words  \n", formatQuotedReply(" \n\n ", "my words  \n"))
        assertEquals("> the docs", formatQuotedReply("the docs", "  \n"))
    }

    @Test
    fun `B-165-006 the chip shows the passage's first words on one line`() {
        assertEquals("Use the cache when it is warm", QuoteRules.preview("\n  Use the   cache\twhen it is warm \nmore"))
    }

    @Test
    fun `B-165-010 a command is sent alone and the quote waits for the next message`() {
        assertFalse(QuoteRules.carries("/new", emptyList()), "an app command")
        assertFalse(QuoteRules.carries("/compact", listOf("compact")), "a command the server offers")
        assertFalse(QuoteRules.carries("  /review src/main.kt", listOf("review")), "a command with its arguments")
        assertTrue(QuoteRules.carries("/home/me is the folder", listOf("review")), "a path is words")
        assertTrue(QuoteRules.carries("why here?", listOf("review")))
    }
}
