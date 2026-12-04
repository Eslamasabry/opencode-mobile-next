package io.github.eslamasabry.opencode_mobile.graph

import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.engine.agents.feed.ChatFeedItem
import io.github.eslamasabry.oc.feature.search.presentation.SearchConversation
import io.github.eslamasabry.oc.feature.search.presentation.SearchConversationPage
import io.github.eslamasabry.oc.feature.search.presentation.SearchMatch
import io.github.eslamasabry.oc.feature.search.presentation.SearchServer
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * Search finds every conversation the home lists for a connection. The gateway read answers for one
 * folder (or one protocol's own list); the home's merged feed also holds the phone agents' conversations
 * and the rows kept from earlier runs. The first page therefore also carries the feed's top-level rows
 * of [profile] that the page does not hold, filtered by title when the page's own filter was applied.
 */
internal fun withFeedRows(
    page: SearchConversationPage,
    feed: List<ChatFeedItem>,
    profile: ProfileId,
    query: String,
    /** This phone's agents' helper connection (`<phone>-agents`), whose rows belong to the phone; null elsewhere. */
    helper: ProfileId? = null,
): SearchConversationPage {
    val have = page.items.mapTo(HashSet()) { it.id }
    val extra =
        feed
            .filter { (it.profileId == profile || it.profileId == helper) && !it.isSubagent && it.sessionId !in have }
            .filter { !page.titlesMatched || SearchMatch.titleMatches(it.title, query) }
            .distinctBy { it.sessionId }
            .map {
                SearchConversation(
                    it.sessionId, it.title, it.directory, it.lastActivityMs.takeIf { ms -> ms > 0 },
                    owner = it.profileId.takeIf { id -> id != profile },
                )
            }
    if (extra.isEmpty()) return page
    val merged = (page.items + extra).sortedByDescending { it.updatedMs ?: 0L }
    return page.copy(items = merged.toImmutableList())
}

/**
 * Servers Search offers: every saved profile in saved order with whether it is live now, followed by
 * any live-only server not in [saved].
 */
internal fun searchServers(
    saved: List<Pair<ProfileId, String>>,
    live: List<Pair<ProfileId, String>>,
): List<SearchServer> {
    val liveIds = live.mapTo(HashSet()) { it.first }
    val seen = HashSet<ProfileId>()
    val result = mutableListOf<SearchServer>()
    for ((id, name) in saved) {
        if (seen.add(id)) result += SearchServer(id, name, connected = id in liveIds)
    }
    for ((id, name) in live) {
        if (seen.add(id)) result += SearchServer(id, name, connected = true)
    }
    return result
}

/**
 * Offline title search over the live feed and saved cache for [profile] (and its [helper] on This phone).
 */
internal fun savedSearchPage(
    feed: List<ChatFeedItem>,
    saved: List<ChatFeedItem>,
    profile: ProfileId,
    query: String,
    helper: ProfileId? = null,
): SearchConversationPage =
    withFeedRows(
        page =
            SearchConversationPage(
                items = persistentListOf(),
                next = null,
                titlesMatched = query.isNotBlank(),
                allProjects = true,
            ),
        feed = savedActivityRows(feed, saved),
        profile = profile,
        query = query,
        helper = helper,
    )

/**
 * Merges live feed rows with cached rows, keeping the live feed copy first for each conversation and
 * preserving saved rows (including helper rows) not yet in [feed].
 */
internal fun savedActivityRows(
    feed: List<ChatFeedItem>,
    saved: List<ChatFeedItem>,
): List<ChatFeedItem> = (feed + saved).distinctBy { it.profileId to it.sessionId }
