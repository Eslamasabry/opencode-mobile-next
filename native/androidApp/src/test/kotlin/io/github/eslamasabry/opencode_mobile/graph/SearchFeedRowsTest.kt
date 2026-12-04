package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.core.common.ids.SessionId
import io.github.eslamasabry.oc.engine.agents.feed.ChatFeedItem
import io.github.eslamasabry.oc.engine.agents.feed.ChatStatus
import io.github.eslamasabry.oc.feature.search.presentation.SearchConversation
import io.github.eslamasabry.oc.feature.search.presentation.SearchConversationPage
import io.github.eslamasabry.oc.feature.search.presentation.SearchServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** B-NAV-SEARCH-147: a search finds every conversation the home lists for the connection. */
class SearchFeedRowsTest {
    private val phone = ProfileId("phone")

    private fun item(id: String, title: String?, profile: ProfileId = phone, parent: String? = null) =
        ChatFeedItem(
            sourceId = "s",
            profileId = profile,
            sessionId = SessionId(id),
            title = title,
            directory = "/work/oc-test",
            projectName = "oc-test",
            status = ChatStatus.Idle,
            lastActivityMs = 10,
            parentId = parent?.let(::SessionId),
        )

    private fun page(vararg own: SearchConversation, matched: Boolean = false) =
        SearchConversationPage(own.toList().toImmutableList(), null, titlesMatched = matched, allProjects = false)

    @Test
    fun `B-NAV-SEARCH-147 a conversation the home lists but the gateway page lacks is searchable`() {
        val out =
            withFeedRows(page(), listOf(item("a", "Reply with OK"), item("b", "Run uname -a")), phone, "uname")
        assertEquals(listOf("a", "b"), out.items.map { it.id.raw }.sorted())
    }

    @Test
    fun `B-NAV-SEARCH-147 rows are not repeated, other connections and sub-agents stay out`() {
        val have = SearchConversation(SessionId("a"), "Reply with OK", "/work/oc-test", 5)
        val out =
            withFeedRows(
                page(have),
                listOf(item("a", "Reply with OK"), item("x", "other", ProfileId("far")), item("k", "kid", parent = "a")),
                phone,
                "",
            )
        assertEquals(listOf("a"), out.items.map { it.id.raw })
    }

    @Test
    fun `B-NAV-SEARCH-147 when the page is already title-filtered only matching feed rows join`() {
        val out =
            withFeedRows(page(matched = true), listOf(item("a", "Reply with OK"), item("b", "Run uname -a")), phone, "uname")
        assertEquals(listOf("b"), out.items.map { it.id.raw })
        assertEquals(persistentListOf<SearchConversation>().size, 0)
    }

    @Test
    fun `B-NAV-SEARCH-147 This phone covers its agents' helper connection, each row keeps the connection it lives on`() {
        val helper = ProfileId("phone-agents")
        val own = SearchConversation(SessionId("oc1"), "Build a Python CLI Todo tool", "/work/todo", 5)
        val rows =
            listOf(
                item("oc1", "Build a Python CLI Todo tool"),
                item("ag1", "Run the shell command sleep 20 and then run uname -a", helper),
                item("ag2", "hello", helper),
                item("ag3", "Run the shell command sleep 20 and then run uname -a", helper),
                item("far", "uname on another server", ProfileId("pc")),
            )
        val out = withFeedRows(page(own), rows, phone, "uname", helper = helper)
        assertEquals(listOf("ag1", "ag2", "ag3", "oc1"), out.items.map { it.id.raw }.sorted())
        assertEquals(setOf<ProfileId?>(null), out.items.filter { it.id.raw == "oc1" }.map { it.owner }.toSet())
        assertEquals(setOf<ProfileId?>(helper), out.items.filter { it.id.raw.startsWith("ag") }.map { it.owner }.toSet())
    }

    @Test
    fun `B-NAV-SEARCH-147 searchServers lists saved profiles with live flag then live-only servers`() {
        val remote = ProfileId("pc")
        val offline = searchServers(saved = listOf(phone to "This phone"), live = emptyList())
        assertEquals(listOf(SearchServer(phone, "This phone", connected = false)), offline)
        val online =
            searchServers(
                saved = listOf(phone to "This phone"),
                live = listOf(phone to "This phone"),
            )
        assertEquals(listOf(SearchServer(phone, "This phone", connected = true)), online)
        val withExtra =
            searchServers(
                saved = listOf(phone to "This phone"),
                live = listOf(phone to "This phone", remote to "PC"),
            )
        assertEquals(
            listOf(
                SearchServer(phone, "This phone", connected = true),
                SearchServer(remote, "PC", connected = true),
            ),
            withExtra,
        )
        assertEquals(emptyList(), searchServers(saved = emptyList(), live = emptyList()))
    }

    @Test
    fun `B-NAV-SEARCH-147 savedSearchPage filters phone and helper cached rows by title or keeps all`() {
        val helper = ProfileId("phone-agents")
        val saved =
            listOf(
                item("a", "Reply with OK"),
                item("b", "Run uname -a"),
                item("h", "Helper uname check", helper),
                item("x", "Remote uname", ProfileId("pc")),
                item("k", "Sub-agent uname", parent = "b"),
            )
        val filtered =
            savedSearchPage(
                feed = emptyList(),
                saved = saved,
                profile = phone,
                query = "uname",
                helper = helper,
            )
        assertEquals(listOf("b", "h"), filtered.items.map { it.id.raw }.sorted())
        assertEquals(null, filtered.next)
        assertEquals(true, filtered.allProjects)
        val blank =
            savedSearchPage(
                feed = emptyList(),
                saved = saved,
                profile = phone,
                query = "",
                helper = helper,
            )
        assertEquals(listOf("a", "b", "h"), blank.items.map { it.id.raw }.sorted())
        assertEquals(null, blank.next)
        assertEquals(true, blank.allProjects)
    }

    @Test
    fun `B-NAV-SEARCH-147 savedActivityRows keeps feed copy first and preserves helper rows`() {
        val helper = ProfileId("phone-agents")
        val feed = listOf(item("a", "Live title"))
        val saved =
            listOf(
                item("a", "Saved title"),
                item("b", "Older chat"),
                item("h", "Helper chat", helper),
            )
        val merged = savedActivityRows(feed, saved)
        assertEquals(listOf("a", "b", "h"), merged.map { it.sessionId.raw })
        assertEquals("Live title", merged.first().title)
    }
}
