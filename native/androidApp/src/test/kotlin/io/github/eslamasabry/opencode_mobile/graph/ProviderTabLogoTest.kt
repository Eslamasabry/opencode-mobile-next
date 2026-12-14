package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.engine.integrations.catalog.ProviderLogoFile
import io.github.eslamasabry.oc.engine.integrations.catalog.ProviderLogoHost
import io.github.eslamasabry.oc.engine.integrations.catalog.ProviderLogoResponse
import io.github.eslamasabry.oc.engine.integrations.catalog.ProviderLogos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/**
 * PICK-02: the model sheet's provider tabs lay themselves out from what the app's logo loader knows at once. That
 * answer comes from memory only (the bundled marks' names and what the store has already answered in this run): it
 * never opens an asset, reads a cached file or reaches the network, so asking it on the main thread costs nothing.
 */
class ProviderTabLogoTest {
    /** Records every way out to storage or the network; the tab's question must take none of them. */
    private class Host(private val fetched: Map<String, String>) : ProviderLogoHost {
        val calls = ArrayList<String>()

        override suspend fun fetch(url: String): ProviderLogoResponse? {
            calls += "fetch"
            val body = fetched.entries.firstOrNull { url.endsWith("/${it.key}.svg") }?.value ?: return null
            return ProviderLogoResponse(200, "image/svg+xml", body.encodeToByteArray())
        }

        override suspend fun bundled(slug: String): String? {
            calls += "bundled"
            return MARK
        }

        override suspend fun read(name: String): ProviderLogoFile? {
            calls += "read"
            return null
        }

        override suspend fun write(name: String, text: String) {
            calls += "write"
        }

        override suspend fun delete(name: String) {
            calls += "delete"
        }
    }

    private val clock = object : Clock { override fun now(): Instant = Instant.fromEpochMilliseconds(NOW_MS) }

    @Test
    fun `B-PICK-02-05 the app answers a tab's mark from memory alone, never from storage or the network`() = runTest {
        val host = Host(fetched = mapOf(FETCHED to MARK))
        val loader = AppKitLogoLoader(ProviderLogos(host, clock))

        assertEquals(true, loader.known("anthropic", agent = false), "a bundled mark is known at once")
        assertNull(loader.known(UNKNOWN, agent = false), "a provider not asked yet is not known")
        assertNull(loader.known(FETCHED, agent = false), "a downloaded mark is not known before it is asked")
        assertEquals(false, loader.known("../nobody", agent = false), "an id that can never have a mark has none")
        assertEquals(emptyList(), host.calls, "the tab's question touched storage or the network")

        // Once the loader has answered (on the load's own path), the same question is answered from memory.
        assertNull(loader.svg(UNKNOWN, agent = false))
        assertEquals(MARK, loader.svg(FETCHED, agent = false))
        val afterLoads = host.calls.size
        assertEquals(false, loader.known(UNKNOWN, agent = false), "a provider found to have no mark")
        assertEquals(true, loader.known(FETCHED, agent = false), "a downloaded mark, kept in memory")
        assertEquals(true, loader.known("anthropic", agent = false))
        assertEquals(afterLoads, host.calls.size, "the question after the loads touched storage or the network")
    }

    private companion object {
        const val NOW_MS = 1_800_000_000_000L
        const val UNKNOWN = "alpha"
        const val FETCHED = "zz-fetched"
        const val MARK = "<svg width=\"24\" height=\"24\" viewBox=\"0 0 24 24\"><path d=\"M4 4h16v16H4z\"/></svg>"
    }
}
