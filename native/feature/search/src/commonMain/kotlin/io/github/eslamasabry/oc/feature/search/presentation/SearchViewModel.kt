package io.github.eslamasabry.oc.feature.search.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import io.github.eslamasabry.oc.core.common.Outcome
import io.github.eslamasabry.oc.core.common.ids.ConversationRef
import io.github.eslamasabry.oc.core.common.ids.ProfileId
import io.github.eslamasabry.oc.ui.routes.AppNavigator
import io.github.eslamasabry.oc.ui.routes.ChatsRoute
import io.github.eslamasabry.oc.ui.routes.ProjectsRoute
import io.github.eslamasabry.oc.ui.routes.RemoteTerminalRoute
import io.github.eslamasabry.oc.ui.routes.SearchRoute
import io.github.eslamasabry.oc.ui.routes.ServersRoute
import io.github.eslamasabry.oc.ui.routes.SettingsRoute
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * Search across one server's conversations: the server's own title search (every project when it
 * can), and, only when the person turns it on, the text of the [SearchMatch.CONTENT_CONVERSATIONS]
 * most recent conversations. A newer query cancels the older one, so a slow answer never replaces a
 * newer result. Nothing here sends or changes anything.
 */
@AssistedInject
public class SearchViewModel(
    @Assisted private val route: SearchRoute.Conversations,
    private val source: ConversationSearchSource,
    private val recents: RecentSearchStore,
    private val nav: AppNavigator,
    private val clock: Clock,
) : ViewModel(), SearchActions {
    private val local = MutableStateFlow(SearchUi(server = route.profile))
    public val state: StateFlow<SearchUi> = local.asStateFlow()

    private var cancelSearch: () -> Unit = {}
    private var cancelMore: () -> Unit = {}
    private var cancelGoTo: () -> Unit = {}
    private var cancelActivity: () -> Unit = {}
    private var activityServer: ProfileId? = null
    private var cursor: String? = null
    private var titlesDone = false
    private var generation = 0

    init {
        viewModelScope.launch {
            source.servers.collect { servers ->
                val before = local.value.server
                val wasConnected = local.value.serverConnected
                val chosen =
                    before?.takeIf { id -> servers.any { it.id == id } }
                        ?: source.active.value?.takeIf { id -> servers.any { it.id == id } }
                        ?: servers.firstOrNull()?.id
                local.update { it.copy(servers = servers, server = chosen) }
                val connected = local.value.serverConnected
                val noServerShown = local.value.phase == SearchPhase.NoServer
                val flipped = chosen != null && chosen == before && connected != wasConnected
                if (chosen != before || (chosen == null) != noServerShown) {
                    restart()
                } else if (flipped && local.value.query.isNotEmpty()) {
                    restart(keepShown = true)
                }
                val refreshGoTo = chosen != before || local.value.goTo.isEmpty()
                if (refreshGoTo || (flipped && connected)) loadGoTo(chosen)
            }
        }
        viewModelScope.launch {
            recents.recent.collect { recent -> local.update { it.copy(recent = recent) } }
        }
    }

    override fun back(): Unit = nav.back()

    override fun search(query: String) {
        val q = SearchMatch.normalize(query)
        if (q == local.value.query && local.value.phase != SearchPhase.Failed) return
        local.update { it.copy(query = q) }
        restart()
    }

    override fun submit(query: String) {
        search(query)
        remember(SearchMatch.normalize(query))
    }

    override fun chooseServer(id: ProfileId) {
        if (local.value.server == id || local.value.servers.none { it.id == id }) return
        local.update { it.copy(server = id) }
        restart()
        loadGoTo(id)
    }

    override fun searchInside(on: Boolean) {
        val now = local.value.content != ContentPhase.Off
        if (now == on) return
        local.update { it.copy(content = if (on) ContentPhase.Searching else ContentPhase.Off) }
        restart()
    }

    override fun retry(): Unit = restart()

    override fun loadMore() {
        val s = local.value
        val server = s.server ?: return
        val next = cursor ?: return
        if (!s.canLoadMore || s.loadingMore) return
        val mine = generation
        local.update { it.copy(loadingMore = true, loadMoreFailed = false) }
        viewModelScope
            .launch {
                val page = source.conversations(server, s.query, next)
                if (mine != generation) return@launch
                when (page) {
                    is Outcome.Failed ->
                        local.update { it.copy(loadingMore = false, loadMoreFailed = true) }
                    is Outcome.Ok -> {
                        cursor = page.value.next
                        val more = hits(server, page.value, s.query)
                        // A page can be empty (all archived) yet keep a cursor: the phase follows
                        // what has arrived.
                        local.update {
                            settle(
                                it.copy(
                                    titleHits =
                                        (it.titleHits + more)
                                            .distinctBy { hit -> hit.key }
                                            .toImmutableList(),
                                    loadingMore = false,
                                    canLoadMore = page.value.next != null,
                                )
                            )
                        }
                    }
                }
            }
            .also { job -> cancelMore = { job.cancel() } }
    }

    override fun open(hit: SearchHitUi) {
        remember(local.value.query)
        // ChatRoute has no message anchor yet; the row shows the matching words (integrator item in
        // the unit report).
        nav.openChat(hit.ref)
    }

    override fun openServers(): Unit = nav.open(ServersRoute.Home)

    override fun goTo(row: GoToRow) {
        val server = local.value.server
        val ref = row.ref
        when (row.place) {
            null -> if (ref != null) nav.openChat(ref)
            // Dart opens the Chats home with its Needs-you filter; the native home carries that
            // filter and count.
            GoToPlace.NeedsYou -> nav.land()
            GoToPlace.Projects -> nav.open(ProjectsRoute.Picker(server))
            GoToPlace.Settings -> nav.open(SettingsRoute.Home)
            GoToPlace.Servers,
            GoToPlace.AddServer -> nav.open(ServersRoute.Home)
            GoToPlace.NewConversation -> nav.open(ChatsRoute.New(server))
            GoToPlace.Terminal -> if (server != null) nav.open(RemoteTerminalRoute(server))
            GoToPlace.Files,
            GoToPlace.Help -> Unit
        }
    }

    override fun openProject(project: SearchProject) {
        val server = local.value.server ?: return
        if (local.value.activity.projects.none { it.directory == project.directory }) return
        remember(local.value.query)
        nav.open(ProjectsRoute.Project(server, project.directory))
    }

    override fun openRecent(conversation: SearchRecentConversation) {
        nav.openChat(conversation.ref)
    }

    override fun openDestination(entry: SearchIndexEntry) {
        // Capabilities can change while a search result is visible. Recheck membership before
        // opening.
        if (entry !in local.value.destinations) return
        remember(local.value.query)
        nav.open(entry.destination)
    }

    private fun loadActivity(server: ProfileId?) {
        if (server != null && server == activityServer) return
        cancelActivity()
        activityServer = server
        local.update { it.copy(activity = SearchActivity(), nowMs = now()) }
        if (server == null) return
        viewModelScope
            .launch {
                source.activity(server).collect { activity ->
                    if (local.value.server != server) return@collect
                    local.update { it.copy(activity = activity, nowMs = now()) }
                }
            }
            .also { job -> cancelActivity = { job.cancel() } }
    }

    private fun now(): Long = clock.now().toEpochMilliseconds()

    private fun loadGoTo(server: ProfileId?) {
        cancelGoTo()
        loadActivity(server)
        local.update {
            it.copy(
                goTo = persistentListOf(),
                destinations =
                    SearchIndex.appEntries(source.platformCapabilities, source.hasShell)
                        .toImmutableList(),
            )
        }
        if (server == null) return
        viewModelScope
            .launch {
                source.navigationFacts(server).collect { facts ->
                    if (local.value.server != server) return@collect
                    local.update { s ->
                        s.copy(
                            destinations =
                                facts?.let { SearchIndex.entries(server, it).toImmutableList() }
                                    ?: SearchIndex.appEntries(
                                            source.platformCapabilities,
                                            source.hasShell,
                                        )
                                        .toImmutableList(),
                            goTo =
                                facts?.let {
                                    GoToMenu.rows(
                                            GoToInput(
                                                fileBrowsing = false,
                                                terminal = false,
                                                projectManagement = it.projectManagement,
                                                hasSavedServer = s.servers.isNotEmpty(),
                                                waiting = 0,
                                                project = null,
                                                recent = it.recent,
                                            )
                                        )
                                        .filter { row -> row.place?.openable != false }
                                        .toImmutableList()
                                } ?: persistentListOf(),
                        )
                    }
                }
            }
            .also { job -> cancelGoTo = { job.cancel() } }
    }

    override fun forgetRecent(query: String) {
        viewModelScope.launch { recentResult(recents.forget(query)) }
    }

    override fun clearRecent() {
        viewModelScope.launch { recentResult(recents.clear()) }
    }

    private fun remember(query: String) {
        if (query.isEmpty()) return
        viewModelScope.launch { recentResult(recents.remember(query)) }
    }

    private fun recentResult(result: Outcome<Unit>) {
        local.update { it.copy(recentFailed = result is Outcome.Failed) }
    }

    private fun restart(keepShown: Boolean = false) {
        cancelSearch()
        cancelMore()
        generation++
        cursor = null
        titlesDone = false
        val s = local.value
        val inside = s.content != ContentPhase.Off
        val runInside = inside && s.serverConnected
        val keep = keepShown && s.hasHits()
        val cleared = clearedSearch(s, now(), keep, initialContentPhase(inside, runInside))
        val server = s.server
        when {
            server == null -> local.value = cleared.copy(phase = SearchPhase.NoServer)
            s.query.isEmpty() ->
                local.value =
                    cleared.copy(
                        phase = SearchPhase.Idle,
                        content = if (inside) ContentPhase.Done else ContentPhase.Off,
                    )
            else -> {
                local.value = cleared.copy(phase = if (keep) SearchPhase.Results else SearchPhase.Searching)
                val mine = generation
                val query = s.query
                viewModelScope
                    .launch {
                        titles(server, query, mine, keepOnFailure = keep, clearContent = keep && !runInside)
                        if (runInside && mine == generation) inside(server, query, mine)
                    }
                    .also { job -> cancelSearch = { job.cancel() } }
            }
        }
    }

    private suspend fun titles(
        server: ProfileId,
        query: String,
        mine: Int,
        keepOnFailure: Boolean = false,
        clearContent: Boolean = false,
    ) {
        var scanned = 0
        var page: Outcome<SearchConversationPage>? = source.conversations(server, query, null)
        val found = mutableListOf<SearchHitUi>()
        while (mine == generation && page != null) {
            val current = page
            page =
                when (current) {
                    is Outcome.Failed -> {
                        titlesDone = true
                        if (!keepOnFailure) {
                            val failure = current.failure
                            local.update { it.copy(phase = SearchPhase.Failed, failure = failure) }
                        }
                        null
                    }
                    is Outcome.Ok -> {
                        val ok = current.value
                        found += hits(server, ok, query)
                        scanned += ok.items.size
                        cursor = ok.next
                        // A server that cannot search titles itself: read further pages here, bounded, then
                        // stop.
                        val next = ok.next
                        if (ok.titlesMatched || next == null || scanned >= CLIENT_SCAN_LIMIT) {
                            titlesDone = true
                            val hits = found.distinctBy { hit -> hit.key }.toImmutableList()
                            local.update { settle(applyTitles(it, hits, ok, clearContent)) }
                            null
                        } else {
                            source.conversations(server, query, next)
                        }
                    }
                }
        }
    }

    private suspend fun inside(server: ProfileId, query: String, mine: Int) {
        val recent =
            when (val page = source.conversations(server, "", null)) {
                is Outcome.Failed -> {
                    if (mine == generation)
                        local.update { settle(it.copy(content = ContentPhase.Failed)) }
                    return
                }
                is Outcome.Ok -> page.value.items.take(SearchMatch.CONTENT_CONVERSATIONS)
            }
        var read = 0
        var failed = 0
        val found = mutableListOf<SearchHitUi>()
        for (conversation in recent) {
            if (mine != generation) return
            when (
                val messages =
                    source.recentMessages(conversation.owner ?: server, conversation.id, SearchMatch.CONTENT_MESSAGES)
            ) {
                is Outcome.Failed -> failed++
                is Outcome.Ok -> {
                    read++
                    val match = SearchMatch.newestMatch(messages.value, query)
                    if (mine != generation) return
                    match?.let { (message, excerpt) ->
                        found +=
                            SearchHitUi(
                                ConversationRef(conversation.owner ?: server, conversation.id),
                                conversation.title,
                                SearchMatch.projectName(conversation.directory),
                                snippet = excerpt,
                                snippetFromYou = message.fromYou,
                                messageId = message.id,
                                updatedMs = conversation.updatedMs,
                            )
                    }
                    local.update { s ->
                        settle(
                            s.copy(
                                contentRead = read,
                                contentHits = found.toImmutableList(),
                            )
                        )
                    }
                }
            }
        }
        if (mine != generation) return
        val outcome = if (read == 0 && failed > 0) ContentPhase.Failed else ContentPhase.Done
        local.update { settle(it.copy(content = outcome, contentHits = found.toImmutableList())) }
    }

    private fun hits(
        server: ProfileId,
        page: SearchConversationPage,
        query: String,
    ): List<SearchHitUi> =
        page.items
            .filter { page.titlesMatched || SearchMatch.titleMatches(it.title, query) }
            .map {
                SearchHitUi(
                    ConversationRef(it.owner ?: server, it.id),
                    it.title,
                    SearchMatch.projectName(it.directory),
                    updatedMs = it.updatedMs,
                )
            }

    /** The phase that follows from what has arrived so far. */
    private fun settle(s: SearchUi): SearchUi {
        if (
            s.phase == SearchPhase.Failed ||
                s.phase == SearchPhase.Idle ||
                s.phase == SearchPhase.NoServer
        )
            return s
        val any = s.titleHits.isNotEmpty() || s.contentHits.isNotEmpty()
        val phase =
            when {
                any -> SearchPhase.Results
                !titlesDone || s.content == ContentPhase.Searching -> SearchPhase.Searching
                else -> SearchPhase.NoMatch
            }
        return s.copy(phase = phase)
    }

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    public fun interface Factory : ManualViewModelAssistedFactory {
        public fun create(@Assisted route: SearchRoute.Conversations): SearchViewModel
    }

    public companion object {
        /**
         * Conversations read when the server cannot search titles itself (plan 07 A12: up to 400).
         */
        public const val CLIENT_SCAN_LIMIT: Int = 400
    }
}

private fun SearchUi.hasHits(): Boolean = titleHits.isNotEmpty() || contentHits.isNotEmpty()

private fun initialContentPhase(inside: Boolean, runInside: Boolean): ContentPhase =
    when {
        !inside -> ContentPhase.Off
        runInside -> ContentPhase.Searching
        else -> ContentPhase.Done
    }

private fun applyTitles(
    state: SearchUi,
    hits: kotlinx.collections.immutable.ImmutableList<SearchHitUi>,
    page: SearchConversationPage,
    clearContent: Boolean,
): SearchUi =
    state.copy(
        titleHits = hits,
        contentHits = if (clearContent) persistentListOf() else state.contentHits,
        allProjects = page.allProjects,
        canLoadMore = page.titlesMatched && page.next != null,
    )

private fun clearedSearch(
    s: SearchUi,
    nowMs: Long,
    keep: Boolean,
    contentPhase: ContentPhase,
): SearchUi =
    s.copy(
        nowMs = nowMs,
        titleHits = if (keep) s.titleHits else persistentListOf(),
        contentHits = if (keep) s.contentHits else persistentListOf(),
        contentRead = 0,
        content = contentPhase,
        canLoadMore = if (keep) s.canLoadMore else false,
        loadingMore = false,
        loadMoreFailed = false,
        failure = null,
    )
