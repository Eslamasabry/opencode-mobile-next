package io.github.eslamasabry.oc.protocol.overseer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverseerPairingTest {
    private val token = "ocm_example_fake_token"
    private val good =
        "overseer://pair?v=1&url=http%3A%2F%2F127.0.0.1%3A8641%2F&token=$token"
    private val second =
        "overseer://pair?v=1&url=https%3A%2F%2Foverseer.example.invalid%2F&token=ocm_second_fake_token"

    @Test
    fun `B-OVS-020 the phone starts unpaired`() {
        val state = OverseerPairState()
        assertFalse(state.isOverseerPaired)
        assertNull(state.pairing.value)
    }

    @Test
    fun `B-OVS-021 a valid link pairs, a refused one keeps the pairing, unpair forgets it`() {
        val state = OverseerPairState()
        val paired = assertIs<OverseerLinkResult.Paired>(state.pair(good))
        assertTrue(state.isOverseerPaired)
        assertEquals(paired.pairing, state.pairing.value)

        assertIs<OverseerLinkResult.Refused>(state.pair("overseer://pair?v=2"))
        assertEquals(paired.pairing, state.pairing.value)

        state.unpair()
        assertFalse(state.isOverseerPaired)
        assertNull(state.pairing.value)
    }

    @Test
    fun `B-OVS-022 a refused link on an unpaired phone leaves it unpaired`() {
        val state = OverseerPairState()
        val bad = "overseer://pair?v=1&url=file%3A%2F%2F%2Fetc&token=t"
        assertIs<OverseerLinkResult.Refused>(state.pair(bad))
        assertFalse(state.isOverseerPaired)
    }

    @Test
    fun `B-OVS-023 a second valid link replaces the pairing and toString hides the token`() {
        val state = OverseerPairState()
        assertIs<OverseerLinkResult.Paired>(state.pair(good))
        assertFalse(token in state.toString(), state.toString())

        val replaced = assertIs<OverseerLinkResult.Paired>(state.pair(second))
        assertEquals(replaced.pairing, state.pairing.value)
        assertEquals("https://overseer.example.invalid:443", state.pairing.value?.endpoint?.baseUrl)
        assertFalse("ocm_second_fake_token" in state.toString(), state.toString())
    }
}
