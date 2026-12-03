package io.github.eslamasabry.oc.core.common

import kotlin.test.Test
import kotlin.test.assertEquals

class ListKeysTest {
    @Test
    fun `B-NAV-026 distinct file row keys stay the same`() {
        val keys = listOf("a", "b", "a#2")
        assertEquals(keys, disambiguateKeys(keys))
    }

    @Test
    fun `B-NAV-026 repeated row keys get suffixes in order and leave original keys available`() {
        val keys = listOf("a", "b", "a", "a#2", "b", "a", "a#2")
        assertEquals(listOf("a", "b", "a#3", "a#2", "b#2", "a#4", "a#2#2"), disambiguateKeys(keys))
    }

    @Test
    fun `B-AGENT-159 prefixed terminal row keys cannot reuse the New terminal key`() {
        val ids = listOf("new-terminal", "new-terminal")
        val keys = listOf("new-terminal") + disambiguateKeys(ids.map { "terminal-$it" })
        assertEquals(listOf("new-terminal", "terminal-new-terminal", "terminal-new-terminal#2"), keys)
    }
}
