package io.github.eslamasabry.oc.feature.chat

import io.github.eslamasabry.oc.feature.chat.presentation.formatQuotedReply
import kotlin.test.Test
import kotlin.test.assertEquals

/** Issue 165: a quoted passage reaches the message box as a Markdown quote, and the person's words stay. */
class QuoteReplyTest {
    @Test
    fun `B-165-001 one line becomes one quote line with the cursor room below it`() {
        assertEquals("> Use the cache\n\n", formatQuotedReply("Use the cache", ""))
        assertEquals("> Use the cache\n\n", formatQuotedReply("Use the cache", "  \n"), "a blank box counts as empty")
    }

    @Test
    fun `B-165-001 every line is quoted, a blank inner line keeps the quote, outer blank lines go`() {
        assertEquals(
            "> first line\n>\n> second line\n\n",
            formatQuotedReply("\n\n  \nfirst line\n\nsecond line\n \n\n", ""),
        )
    }

    @Test
    fun `B-165-002 the person's words stay and the quote follows them after a blank line`() {
        assertEquals("my words\n\n> the excerpt\n\n", formatQuotedReply("the excerpt", "my words"))
        assertEquals(
            "line one\nline two\n\n> a\n> b\n\n",
            formatQuotedReply("a\nb", "line one\nline two\n\n"),
            "nothing typed is lost; only its trailing blank lines make way for the quote",
        )
    }

    @Test
    fun `B-165-002 a blank passage leaves the box exactly as it was`() {
        assertEquals("my words  \n", formatQuotedReply(" \n\n ", "my words  \n"))
        assertEquals("", formatQuotedReply("", ""))
    }
}
