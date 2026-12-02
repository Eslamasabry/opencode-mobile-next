package io.github.eslamasabry.oc.protocol.overseer

import io.github.eslamasabry.oc.core.model.ServerOrigin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OverseerPairLinkTest {
    private val token = "ocm_example_fake_token"

    private fun link(url: String, extra: String = "") = "overseer://pair?v=1&url=${encode(url)}&token=$token$extra"

    private fun encode(url: String) = url.replace(":", "%3A").replace("/", "%2F")

    private fun paired(link: String): OverseerPairing = assertIs<OverseerLinkResult.Paired>(OverseerPairLink.parse(link), link).pairing

    private fun problem(link: String): OverseerLinkProblem =
        assertIs<OverseerLinkResult.Refused>(OverseerPairLink.parse(link), link).problem

    @Test
    fun `B-OVS-001 a v1 pair link gives the base URL and the bearer token as sent`() {
        val pairing = paired(link("http://name.ts.net:8641/"))
        assertEquals(OverseerEndpoint(ServerOrigin("http", "name.ts.net", 8641), ""), pairing.endpoint)
        assertEquals("http://name.ts.net:8641", pairing.endpoint.baseUrl)
        assertEquals(token, pairing.token.secret)
    }

    @Test
    fun `B-OVS-002 plain http is accepted for this device, a LAN and Tailscale, https for any host`() {
        for (url in listOf("http://127.0.0.1:8641/", "http://localhost:8641", "http://[::1]:8641", "http://studio.local:8641", "http://name.ts.net:8641", "https://overseer.example.com/")) {
            paired(link(url))
        }
        assertEquals(OverseerEndpoint(ServerOrigin("https", "overseer.example.com", 443), "/factory"), paired(link("https://overseer.example.com/factory/")).endpoint)
    }

    @Test
    fun `B-OVS-003 plain http to the public internet needs https`() {
        assertEquals(OverseerLinkProblem.NeedsHttps, problem(link("http://overseer.example.com:8641/")))
    }

    @Test
    fun `B-OVS-004 a link whose url is not http or https is refused`() {
        for (url in listOf("file:///etc/passwd", "javascript:alert(1)", "ftp://overseer.example.com/", "ws://127.0.0.1:8641", "content://x/y", "not a url", "http://", "https://overseer.example.com/?q=1", "https://overseer.example.com/#x", "https://overseer.example.com/a/../b", "https://overseer.example.com/a b")) {
            assertEquals(OverseerLinkProblem.BadAddress, problem("overseer://pair?v=1&url=${encode(url).replace("?", "%3F").replace("#", "%23").replace(" ", "%20")}&token=$token"), url)
        }
        assertEquals(OverseerLinkProblem.CredentialsInAddress, problem(link("https://me:pw@overseer.example.com/")))
    }

    @Test
    fun `B-OVS-005 v must be 1, and url and token must be present once`() {
        assertEquals(OverseerLinkProblem.UnsupportedVersion, problem("overseer://pair?url=${encode("http://127.0.0.1:8641")}&token=$token"))
        assertEquals(OverseerLinkProblem.UnsupportedVersion, problem("overseer://pair?v=2&url=${encode("http://127.0.0.1:8641")}&token=$token"))
        assertEquals(OverseerLinkProblem.MissingAddress, problem("overseer://pair?v=1&token=$token"))
        assertEquals(OverseerLinkProblem.MissingToken, problem("overseer://pair?v=1&url=${encode("http://127.0.0.1:8641")}"))
        assertEquals(OverseerLinkProblem.MissingToken, problem("overseer://pair?v=1&url=${encode("http://127.0.0.1:8641")}&token="))
        assertEquals(OverseerLinkProblem.RepeatedField, problem(link("http://127.0.0.1:8641", "&token=other")))
        assertEquals(OverseerLinkProblem.BadToken, problem("overseer://pair?v=1&url=${encode("http://127.0.0.1:8641")}&token=a%0D%0AX-Evil%3A%201"))
        assertEquals(OverseerLinkProblem.BadToken, problem("overseer://pair?v=1&url=${encode("http://127.0.0.1:8641")}&token=two+words"))
        // An unknown field from a later server is ignored.
        paired(link("http://127.0.0.1:8641", "&name=studio"))
    }

    @Test
    fun `B-OVS-006 anything but overseer pair is not a pair link`() {
        for (bad in listOf("", "https://overseer.example.com/pair?v=1", "overseer://other?v=1", "overseer://pair", "overseer://pairing?v=1", "overseer://pair?v=1&url=%ZZ&token=$token")) {
            assertEquals(OverseerLinkProblem.NotAPairLink, problem(bad), bad)
        }
        paired("  OVERSEER://pair/?v=1&url=${encode("http://127.0.0.1:8641")}&token=$token  ")
    }

    @Test
    fun `B-OVS-007 the token never appears in a pairing's text`() {
        val result = OverseerPairLink.parse(link("http://127.0.0.1:8641"))
        assertFalse(token in result.toString(), result.toString())
        assertTrue("redacted" in result.toString())
    }
}
