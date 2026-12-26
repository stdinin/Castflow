package dev.podcast.nativeapp

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class CastflowUiState(
    val tab: String = "主页",
    val section: String = "概览",
    val query: String = "",
    val submittedQuery: String = "",
    val searchCategory: String = "节目",
    val detail: PodcastItem? = null,
    val browseCategory: BrowseCategory? = null,
    val rows: List<PodcastItem> = emptyList(),
    val shelves: List<EditorialSection> = emptyList(),
    val categories: List<BrowseCategory> = emptyList(),
    val homeWarning: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val hasMore: Boolean = false,
    val cursors: List<String> = emptyList(),
    val signedIn: Boolean = false,
    val pageKey: String = "",
    val refreshVersion: Int = 0
)

sealed interface RssPreviewState {
    data object Idle : RssPreviewState
    data object Loading : RssPreviewState
    data class Ready(val feed: ParsedRssFeed, val alreadySubscribed: Boolean) : RssPreviewState
    data class Failed(val message: String) : RssPreviewState
}

data class OpmlImportUiState(
    val entries: List<OpmlEntry> = emptyList(),
    val results: Map<String, OpmlImportResult> = emptyMap(),
    val importing: Boolean = false,
    val totalCount: Int = 0,
    val finished: Boolean = false,
    val error: String? = null
) {
    val completedCount: Int get() = results.size
    val successCount: Int get() = results.values.count { it.error == null }
    val failedCount: Int get() = completedCount - successCount
}

data class OpmlImportResult(val episodeCount: Int = 0, val error: String? = null)

class CastflowViewModel(application: Application) : AndroidViewModel(application) {
    private val graph = CastflowGraph.get(application)
    val api get() = graph.api
    val downloads get() = graph.downloads
    val progress get() = graph.progress
    val libraryPreferences get() = graph.libraryPreferences
    val playbackPreferences get() = graph.playbackPreferences
    val localStore get() = graph.localStore
    val chapters get() = graph.chapters
    val subtitles get() = graph.subtitles

    private val _state = MutableStateFlow(
        CastflowUiState(signedIn = graph.mediaUserToken() != null)
    )
    val state: StateFlow<CastflowUiState> = _state.asStateFlow()

    private val _downloadEntries = MutableStateFlow<Map<String, Downloads.Entry>>(emptyMap())
    val downloadEntries: StateFlow<Map<String, Downloads.Entry>> = _downloadEntries.asStateFlow()

    private val _downloadStorageBytes = MutableStateFlow(0L)
    val downloadStorageBytes: StateFlow<Long> = _downloadStorageBytes.asStateFlow()

    private val _appleFollowedShowIds = MutableStateFlow<Set<String>>(emptySet())
    val appleFollowedShowIds: StateFlow<Set<String>> = _appleFollowedShowIds.asStateFlow()

    private val _appleSavedEpisodeIds = MutableStateFlow<Set<String>>(emptySet())
    val appleSavedEpisodeIds: StateFlow<Set<String>> = _appleSavedEpisodeIds.asStateFlow()

    private val _rssPreview = MutableStateFlow<RssPreviewState>(RssPreviewState.Idle)
    val rssPreview: StateFlow<RssPreviewState> = _rssPreview.asStateFlow()

    private val _opmlImport = MutableStateFlow(OpmlImportUiState())
    val opmlImport: StateFlow<OpmlImportUiState> = _opmlImport.asStateFlow()

    private val _refreshingRss = MutableStateFlow(false)
    val refreshingRss: StateFlow<Boolean> = _refreshingRss.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()
    private val _playbackRequest = MutableStateFlow(0)
    val playbackRequest: StateFlow<Int> = _playbackRequest.asStateFlow()
    private val _libraryRevision = MutableStateFlow(0)
    val libraryRevision: StateFlow<Int> = _libraryRevision.asStateFlow()

    private var loadJob: Job? = null
    private var paginationJob: Job? = null
    private var loadOpmlJob: Job? = null
    private var loadGeneration = 0
    private var handledRefresh = -1
    private var foreground = true
    private val playbackRequestCounter = AtomicInteger(0)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            refreshDownloadsOnce()
        }
    }

    fun setForeground(value: Boolean) {
        foreground = value
        if (!value) {
            loadJob?.cancelIfDownloads()
        } else {
            viewModelScope.launch(Dispatchers.IO) { refreshDownloadsOnce() }
            requestLoad()
        }
    }

    private fun Job.cancelIfDownloads() {
        if (_state.value.tab == "资料库" && _state.value.section == "下载") cancel()
    }

    internal fun applyShortcut(destination: ShortcutDestination) {
        _state.update {
            it.copy(
                tab = destination.tab,
                section = destination.section,
                detail = null,
                browseCategory = null,
                query = "",
                submittedQuery = "",
                error = null
            )
        }
        requestLoad()
    }

    fun selectTab(tab: String) {
        _state.update {
            it.copy(
                tab = tab,
                section = "概览",
                detail = null,
                browseCategory = null,
                rows = emptyList(),
                shelves = emptyList()
            )
        }
        requestLoad()
    }

    fun selectSection(section: String) {
        _state.update { it.copy(section = section, detail = null, browseCategory = null) }
        requestLoad()
    }

    fun updateQuery(query: String) {
        val showLanding = query.isBlank() && _state.value.submittedQuery.isNotBlank()
        _state.update { searchInputChanged(it, query) }
        if (showLanding) requestLoad()
    }

    fun submitSearch(overrideQuery: String? = null) {
        val submitted = (overrideQuery ?: _state.value.query).trim()
        val current = _state.value
        if (submitted == current.submittedQuery) {
            _state.update { it.copy(query = submitted) }
            if (current.error != null) refresh()
            return
        }
        if (submitted.isNotBlank() && !looksLikeFeedUrl(submitted)) {
            viewModelScope.launch(Dispatchers.IO) { localStore.addSearchHistory(submitted) }
        }
        _state.update { searchSubmitted(it, submitted) }
        requestLoad()
    }

    fun selectSearchCategory(category: String) {
        if (category !in setOf("节目", "单集")) return
        if (_state.value.searchCategory == category) return
        _state.update {
            it.copy(
                searchCategory = category,
                rows = emptyList(),
                shelves = emptyList(),
                cursors = emptyList(),
                hasMore = false,
                error = null
            )
        }
        requestLoad()
    }

    fun openDetail(item: PodcastItem) {
        _state.update { it.copy(detail = item) }
        requestLoad()
    }

    fun closeDetail() {
        _state.update { it.copy(detail = null) }
        requestLoad()
    }

    fun openCategory(category: BrowseCategory) {
        _state.update { it.copy(browseCategory = category, detail = null) }
        requestLoad()
    }

    fun closeCategory() {
        _state.update { it.copy(browseCategory = null) }
        requestLoad()
    }

    fun openChart(section: String) {
        _state.update { it.copy(tab = "排行榜", section = section, detail = null, browseCategory = null) }
        requestLoad()
    }

    fun back() {
        val current = _state.value
        when {
            current.detail != null -> _state.update { it.copy(detail = null) }
            current.browseCategory != null -> _state.update { it.copy(browseCategory = null) }
            current.tab == "排行榜" -> _state.update { it.copy(tab = "新发现", section = "概览") }
            current.tab == "资料库" && current.section != "概览" -> {
                _state.update { it.copy(section = "概览") }
            }
            else -> return
        }
        requestLoad()
    }

    fun setSignedIn(value: Boolean) {
        _state.update { it.copy(signedIn = value) }
        requestLoad()
    }

    fun refresh() {
        _state.update { it.copy(refreshVersion = it.refreshVersion + 1) }
        requestLoad()
    }

    fun signOut(clearCookies: (() -> Unit)? = null) {
        clearCookies?.invoke()
        graph.clearAccountState()
        api.storefront = "cn"
        _appleFollowedShowIds.value = emptySet()
        _appleSavedEpisodeIds.value = emptySet()
        _state.value = CastflowUiState()
        requestLoad()
    }

    fun newPlaybackRequest(): Int = playbackRequestCounter.incrementAndGet().also { _playbackRequest.value = it }
    fun mediaUserToken(): String? = graph.mediaUserToken()

    fun isShowFollowed(showId: String): Boolean =
        localStore.isLocallyFollowed(showId) || showId in _appleFollowedShowIds.value

    fun isEpisodeSaved(episodeId: String): Boolean =
        localStore.isLocallySaved(episodeId) || episodeId in _appleSavedEpisodeIds.value

    fun toggleFollowShow(show: PodcastItem) {
        viewModelScope.launch {
            val currentlyFollowed = isShowFollowed(show.id)
            if (show.id.startsWith("rss_")) {
                withContext(Dispatchers.IO) { localStore.removeRssSubscription(show.id) }
                _messages.emit("已取消订阅")
                refresh()
                return@launch
            }
            if (_state.value.signedIn && isAppleCatalogId(show.id)) {
                runCatching {
                    api.update(show, !currentlyFollowed)
                    if (!currentlyFollowed) {
                        _appleFollowedShowIds.update { it + show.id }
                    } else {
                        _appleFollowedShowIds.update { it - show.id }
                        withContext(Dispatchers.IO) { localStore.unfollowLocalShow(show.id) }
                    }
                    _messages.emit(if (!currentlyFollowed) "已关注节目" else "已移除")
                    refresh()
                }.onFailure {
                    _messages.emit(it.message ?: "操作失败")
                }
            } else {
                withContext(Dispatchers.IO) {
                    if (currentlyFollowed) localStore.unfollowLocalShow(show.id)
                    else localStore.followLocalShow(show)
                }
                _messages.emit(if (!currentlyFollowed) "已加入本机资料库" else "已移除")
                refresh()
            }
        }
    }

    fun toggleSaveEpisode(episode: PodcastItem, forceValue: Boolean? = null) {
        viewModelScope.launch {
            val shouldSave = forceValue ?: !isEpisodeSaved(episode.id)
            if (!persistEpisodeFavoriteChange(localStore, episode, shouldSave)) {
                _messages.emit(
                    if (shouldSave) "无法确认已保存单集，请检查设备存储后重试"
                    else "无法确认已取消保存，请检查设备存储后重试"
                )
                return@launch
            }
            if (_state.value.signedIn && isAppleCatalogId(episode.id)) {
                runCatching {
                    api.update(episode, shouldSave)
                    _appleSavedEpisodeIds.update { if (shouldSave) it + episode.id else it - episode.id }
                }
            }
            _messages.emit(if (shouldSave) "已保存单集" else "已取消保存")
            if (_state.value.tab == "资料库" && _state.value.section == "已保存") {
                refresh()
            }
        }
    }

    fun markEpisodePlayed(episode: PodcastItem, completed: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                progress.markCompleted(episode.id, episode.duration, completed)
            }
            if (_state.value.signedIn && isAppleCatalogId(episode.id)) {
                runCatching {
                    api.savePosition(
                        episode.id,
                        if (completed) episode.duration.coerceAtLeast(0L) else 0L,
                        completed,
                        Instant.now().toString()
                    )
                }
            }
            _messages.emit("播放状态已更新")
        }
    }

    fun markAllEpisodesPlayed(episodes: List<PodcastItem>, completed: Boolean) {
        if (episodes.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                episodes.forEach { ep ->
                    progress.markCompleted(ep.id, ep.duration, completed)
                }
            }
            _messages.emit(if (completed) "已全部标为已播放" else "已全部标为未播放")
        }
    }

    fun previewRssUrl(rawUrl: String) {
        viewModelScope.launch {
            _rssPreview.value = RssPreviewState.Loading
            runCatching {
                val knownTitle = localStore.findRssByUrl(rawUrl)?.show?.title.orEmpty()
                graph.rssSource.fetch(rawUrl, knownTitle)
            }.onSuccess { parsed ->
                _rssPreview.value = RssPreviewState.Ready(
                    feed = parsed,
                    alreadySubscribed = localStore.isRssSubscribed(parsed.feedUrl)
                )
            }.onFailure { error ->
                if (error is CancellationException) throw error
                _rssPreview.value = RssPreviewState.Failed(error.message ?: "无法解析此 RSS 订阅源")
            }
        }
    }

    fun clearRssPreview() {
        _rssPreview.value = RssPreviewState.Idle
    }

    fun subscribeRssPreview(groupTag: String = "") {
        val ready = _rssPreview.value as? RssPreviewState.Ready ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    localStore.upsertRssSubscription(ready.feed, groupTag = groupTag)
                }
                _rssPreview.value = RssPreviewState.Idle
                _messages.emit("已订阅播客")
                refresh()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _messages.emit("无法保存订阅")
            }
        }
    }

    fun refreshRssShow(showId: String) {
        val sub = localStore.findRssSubscription(showId) ?: return
        viewModelScope.launch {
            _refreshingRss.value = true
            runCatching {
                val parsed = graph.rssSource.fetch(sub.feedUrl, sub.show.title)
                withContext(Dispatchers.IO) { localStore.upsertRssSubscription(parsed) }
                _messages.emit("订阅源已更新")
                refresh()
            }.onFailure { error ->
                if (error is CancellationException) throw error
                withContext(Dispatchers.IO) {
                    localStore.recordRssRefreshError(showId, error.message ?: "刷新失败")
                }
                _messages.emit(error.message ?: "刷新失败")
            }
            _refreshingRss.value = false
        }
    }

    fun refreshAllRssSubscriptions() {
        val subs = localStore.rssSubscriptions()
        if (subs.isEmpty()) {
            viewModelScope.launch { _messages.emit("暂无 RSS 订阅源") }
            return
        }
        viewModelScope.launch {
            _refreshingRss.value = true
            var updated = 0
            var failed = 0
            withContext(Dispatchers.IO) {
                subs.forEach { sub ->
                    runCatching {
                        val parsed = graph.rssSource.fetch(sub.feedUrl, sub.show.title)
                        localStore.upsertRssSubscription(parsed)
                        updated++
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                        failed++
                        localStore.recordRssRefreshError(sub.show.id, err.message ?: "刷新失败")
                    }
                }
            }
            _refreshingRss.value = false
            _messages.emit(if (failed == 0) "已刷新全部订阅源" else "部分订阅源刷新失败")
            if (updated > 0) refresh()
        }
    }

    fun loadOpmlText(xml: String) {
        if (_opmlImport.value.importing) return
        loadOpmlJob?.cancel()
        _opmlImport.value = OpmlImportUiState()
        loadOpmlJob = viewModelScope.launch {
            runCatching { withContext(Dispatchers.Default) { OpmlCodec.parse(xml) } }
                .onSuccess { entries ->
                    if (entries.isEmpty()) {
                        _opmlImport.value = OpmlImportUiState(error = "未在 OPML 中找到有效订阅源")
                    } else {
                        _opmlImport.value = OpmlImportUiState(entries = entries)
                    }
                }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    _opmlImport.value = OpmlImportUiState(error = "OPML 解析失败")
                }
        }
    }

    fun retryOpmlFailures() {
        val state = _opmlImport.value
        importOpmlEntries(state.entries.filter { state.results[it.xmlUrl]?.error != null })
    }

    fun importOpmlEntries(selected: List<OpmlEntry>) {
        val current = _opmlImport.value
        val entries = selected.distinctBy { rssSubscriptionKey(it.xmlUrl) }
        if (entries.isEmpty() || current.importing) return
        val previous = current.results - entries.map { it.xmlUrl }.toSet()
        _opmlImport.value = current.copy(
            results = previous,
            importing = true,
            totalCount = previous.size + entries.size,
            finished = false,
            error = null
        )
        viewModelScope.launch {
            val permits = Semaphore(3)
            coroutineScope {
                entries.forEach { entry ->
                    launch {
                        permits.withPermit {
                            val result = importOpmlEntry(entry)
                            _opmlImport.update { it.copy(results = it.results + (entry.xmlUrl to result)) }
                        }
                    }
                }
            }
            val finished = _opmlImport.value.copy(importing = false, finished = true)
            _opmlImport.value = finished
            if (finished.successCount > 0) refresh()
        }
    }

    private suspend fun importOpmlEntry(entry: OpmlEntry): OpmlImportResult {
        val parsed = try {
            graph.rssSource.fetch(entry.xmlUrl, entry.title)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return OpmlImportResult(error = error.message ?: "无法读取 RSS 订阅源")
        }
        return try {
            val subscription = withContext(Dispatchers.IO) {
                localStore.upsertRssSubscription(parsed, groupTag = entry.group)
            }
            OpmlImportResult(episodeCount = subscription.episodes.size)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            OpmlImportResult(error = "无法保存订阅")
        }
    }

    fun buildOpmlExportXml(): String {
        val entries = localStore.opmlExportEntries()
        return OpmlCodec.export(entries)
    }

    fun loadMore() {
        val current = _state.value
        if (current.loading || !current.hasMore || current.cursors.isEmpty() || paginationJob?.isActive == true) return
        val generation = loadGeneration
        paginationJob = viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            runCatching { api.more(current.cursors) }
                .onSuccess { page ->
                    if (generation != loadGeneration) return@onSuccess
                    _state.update {
                        it.copy(
                            rows = (it.rows + page.items).distinctBy { item -> item.type + item.id },
                            cursors = page.cursors,
                            hasMore = page.cursors.isNotEmpty(),
                            loading = false
                        )
                    }
                    writeCache(_state.value)
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    if (generation != loadGeneration) return@onFailure
                    _state.update { it.copy(loading = false) }
                    _messages.emit(error.message ?: "加载下一页失败")
                }
        }
    }

    fun togglePin(item: PodcastItem) {
        viewModelScope.launch(Dispatchers.IO) {
            graph.libraryPreferences.togglePin(item)
            _libraryRevision.value += 1
        }
    }

    fun download(item: PodcastItem) {
        viewModelScope.launch {
            runCatching {
                val alreadyInDownloads = _downloadEntries.value.containsKey(item.id)
                if ((_state.value.tab == "资料库" && _state.value.section == "下载") || alreadyInDownloads) {
                    withContext(Dispatchers.IO) { graph.downloads.remove(item.id) }
                    refreshDownloadsOnce()
                    if (_state.value.tab == "资料库" && _state.value.section == "下载") {
                        _state.update { it.copy(rows = it.rows.filterNot { row -> row.id == item.id }) }
                    }
                    _messages.emit("已删除下载")
                } else {
                    val episode = withContext(Dispatchers.IO) {
                        if (item.audio.isBlank() && isAppleCatalogId(item.id)) api.episode(item.id) else item
                    }
                    val queued = withContext(Dispatchers.IO) { graph.downloads.enqueue(episode) }
                    refreshDownloadsOnce()
                    _messages.emit(if (queued) "已开始下载" else "已有下载记录")
                }
            }.onFailure { _messages.emit(it.message ?: "下载失败") }
        }
    }

    fun cancelDownload(episodeId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { graph.downloads.cancel(episodeId) }
            refreshDownloadsOnce()
            if (_state.value.tab == "资料库" && _state.value.section == "下载") {
                _state.update { it.copy(rows = it.rows.filterNot { row -> row.id == episodeId }) }
            }
            _messages.emit("已取消下载")
        }
    }

    fun retryDownload(item: PodcastItem) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { graph.downloads.retry(item) } }
                .onSuccess {
                    refreshDownloadsOnce()
                    refresh()
                }
                .onFailure { _messages.emit("无法重试，请删除后重新下载") }
        }
    }

    fun clearPlayedDownloads() {
        viewModelScope.launch {
            val playedIds = withContext(Dispatchers.IO) {
                progress.allProgress().filterValues { it.completed }.keys
            }
            val removed = withContext(Dispatchers.IO) { graph.downloads.clearCompleted(playedIds) }
            refreshDownloadsOnce()
            if (_state.value.tab == "资料库" && _state.value.section == "下载") refresh()
            _messages.emit(if (removed > 0) "已清理已播放下载" else "没有可清理的已播放下载")
        }
    }

    fun clearAllDownloads() {
        viewModelScope.launch {
            val removed = withContext(Dispatchers.IO) { graph.downloads.clearAll() }
            refreshDownloadsOnce()
            if (_state.value.tab == "资料库" && _state.value.section == "下载") {
                _state.update { it.copy(rows = emptyList()) }
            }
            if (removed > 0) _messages.emit("已清空全部下载")
        }
    }

    suspend fun resolveLocalOrRemoteAudio(item: PodcastItem): PodcastItem {
        val localUri = withContext(Dispatchers.IO) { graph.downloads.localAudioUri(item.id) }
        if (!localUri.isNullOrBlank()) return item.copy(audio = localUri)
        if (item.audio.isNotBlank()) return item
        if (isAppleCatalogId(item.id)) {
            return withContext(Dispatchers.IO) { api.episode(item.id) }
        }
        return withContext(Dispatchers.IO) { localStore.findEpisode(item.id) ?: item }
    }

    private fun requestLoad() {
        loadJob?.cancel()
        paginationJob?.cancel()
        val generation = ++loadGeneration
        loadJob = viewModelScope.launch {
            if (generation == loadGeneration) loadPage(generation)
        }
    }

    private suspend fun loadPage(generation: Int) {
        val snapshot = _state.value
        val pageRoot = pageRootKey(
            language = contentLanguage(),
            tab = snapshot.tab,
            section = snapshot.section,
            detailId = snapshot.detail?.id,
            browseCategoryId = snapshot.browseCategory?.id,
            searchCategory = snapshot.searchCategory,
            submittedQuery = snapshot.submittedQuery
        )
        val pageKey = pageKey(pageRoot, snapshot)
        val force = handledRefresh != snapshot.refreshVersion
        val account = graph.mediaUserToken()
        if (PageMemory.validate(account)) {
            _state.update {
                it.copy(rows = emptyList(), shelves = emptyList(), categories = emptyList(), homeWarning = "")
            }
        }

        if (snapshot.detail != null && snapshot.detail.id.startsWith("rss_")) {
            handledRefresh = snapshot.refreshVersion
            val episodes = withContext(Dispatchers.IO) { localStore.episodesForRssShow(snapshot.detail.id) }
            if (generation != loadGeneration) return
            _state.update {
                it.copy(
                    pageKey = pageKey,
                    rows = episodes,
                    shelves = emptyList(),
                    loading = false,
                    error = null,
                    hasMore = false,
                    cursors = emptyList()
                )
            }
            return
        }

        if (snapshot.tab == "资料库" && snapshot.section == "下载" && snapshot.detail == null && snapshot.browseCategory == null) {
            handledRefresh = snapshot.refreshVersion
            _state.update {
                it.copy(
                    pageKey = pageKey,
                    rows = if (it.pageKey == pageKey) it.rows else emptyList(),
                    shelves = emptyList(),
                    loading = true,
                    error = null,
                    hasMore = false,
                    cursors = emptyList()
                )
            }
            val entries = withContext(Dispatchers.IO) {
                _downloadStorageBytes.value = graph.downloads.totalDownloadedBytes()
                graph.downloads.entries()
            }
            if (generation != loadGeneration) return
            _downloadEntries.value = entries.associateBy { it.item.id }
            _state.update { it.copy(rows = entries.map { entry -> entry.item }, loading = false, pageKey = pageKey) }
            while (foreground && generation == loadGeneration && _state.value.tab == "资料库" && _state.value.section == "下载") {
                if (_downloadEntries.value.values.none { it.active }) break
                delay(3000)
                val latest = withContext(Dispatchers.IO) {
                    _downloadStorageBytes.value = graph.downloads.totalDownloadedBytes()
                    graph.downloads.entries()
                }
                if (generation != loadGeneration) break
                _downloadEntries.value = latest.associateBy { it.item.id }
            }
            return
        }

        val isLocalOnlyLibrary = snapshot.tab == "资料库" && !snapshot.signedIn && snapshot.detail == null && snapshot.browseCategory == null
        if (isLocalOnlyLibrary) {
            handledRefresh = snapshot.refreshVersion
            val localRows = withContext(Dispatchers.IO) { localLibraryRows(snapshot.section) }
            if (generation != loadGeneration) return
            _state.update {
                it.copy(
                    pageKey = pageKey,
                    rows = localRows,
                    shelves = emptyList(),
                    loading = false,
                    error = null,
                    hasMore = false,
                    cursors = emptyList()
                )
            }
            return
        }

        val cached = PageMemory.pages[pageKey]
            ?: withContext(Dispatchers.IO) { graph.pageCache.read(account, pageKey) }?.also { PageMemory.pages[pageKey] = it }
        if (generation != loadGeneration) return
        _state.update {
            it.copy(
                pageKey = pageKey,
                rows = cached?.rows.orEmpty(),
                shelves = cached?.shelves.orEmpty(),
                categories = cached?.categories.orEmpty(),
                homeWarning = cached?.warning.orEmpty(),
                loading = cached == null,
                error = null,
                hasMore = cached?.cursors?.isNotEmpty() == true,
                cursors = cached?.cursors.orEmpty()
            )
        }
        if (cached != null && !force && android.os.SystemClock.elapsedRealtime() - cached.time < 60_000L) {
            handledRefresh = snapshot.refreshVersion
            return
        }

        handledRefresh = snapshot.refreshVersion
        try {
            if (snapshot.signedIn) api.accountRegion()
            var shelves = cached?.shelves.orEmpty()
            var categories = cached?.categories.orEmpty()
            var rows = emptyList<PodcastItem>()
            var cursors = emptyList<String>()
            var warning = ""
            when {
                snapshot.detail != null -> api.episodes(snapshot.detail.id).also {
                    rows = it.items
                    cursors = it.cursors
                }
                snapshot.browseCategory != null -> api.category(snapshot.browseCategory).also {
                    rows = it.items
                    cursors = it.cursors
                }
                snapshot.tab == "主页" -> {
                    val editorial = api.home(snapshot.signedIn)
                    val localShelves = withContext(Dispatchers.IO) { localHomeShelves() }
                    shelves = uniqueEditorialSections(localShelves + editorial)
                    warning = api.homeFailures.joinToString("、")
                }
                snapshot.tab == "搜索" && snapshot.submittedQuery.isBlank() -> categories = api.categories()
                snapshot.tab == "搜索" -> api.search(snapshot.submittedQuery, snapshot.searchCategory).also {
                    rows = it.items
                    cursors = it.cursors
                }
                snapshot.tab == "资料库" && snapshot.signedIn -> {
                    val path = when (snapshot.section) {
                        "已保存" -> "library/podcast-episodes"
                        "最新单集" -> "library/latest-episodes"
                        "最近播放" -> "recent/played/podcast-episodes"
                        else -> "library/podcasts"
                    }
                    val remote = api.library(path)
                    when (snapshot.section) {
                        "已保存" -> _appleSavedEpisodeIds.value = remote.items.map { it.id }.toSet()
                        "概览", "节目" -> _appleFollowedShowIds.value = remote.items.map { it.id }.toSet()
                    }
                    val localRows = withContext(Dispatchers.IO) { localLibraryRows(snapshot.section) }
                    rows = mergeLocalAndRemoteLibrary(snapshot.section, localRows, remote.items)
                    cursors = remote.cursors
                }
                snapshot.tab == "排行榜" -> api.charts(
                    episodes = snapshot.section == "单集",
                    subscribers = snapshot.section == "订阅节目"
                ).also {
                    rows = it.items
                    cursors = it.cursors
                }
                snapshot.tab == "新发现" -> shelves = api.discovery()
                else -> api.charts().also {
                    rows = it.items
                    cursors = it.cursors
                }
            }
            if (snapshot.detail != null || snapshot.browseCategory != null || (snapshot.tab != "新发现" && snapshot.tab != "主页")) {
                shelves = emptyList()
            }
            if (cached != null) {
                if (snapshot.tab != "排行榜" && snapshot.tab != "资料库") {
                    rows = updatedFirst(rows, cached.rows) { item -> item.type + ":" + item.id to item }
                }
                if (snapshot.tab != "新发现") shelves = updatedFirst(shelves, cached.shelves) { section -> section.title to section.items }
                categories = updatedFirst(categories, cached.categories) { category -> category.id to category }
            }
            if (generation != loadGeneration) return
            val updated = _state.value.copy(
                rows = rows,
                shelves = shelves,
                categories = categories,
                homeWarning = warning,
                cursors = cursors,
                hasMore = cursors.isNotEmpty(),
                loading = false,
                error = null
            )
            _state.value = updated
            writeCache(updated)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            if (generation != loadGeneration) return
            if (snapshot.tab == "资料库") {
                val fallbackLocal = withContext(Dispatchers.IO) { localLibraryRows(snapshot.section) }
                if (fallbackLocal.isNotEmpty()) {
                    _state.update { it.copy(rows = fallbackLocal, loading = false, error = null) }
                    return
                }
            }
            _state.update { it.copy(loading = false, error = error.message ?: "加载失败，请重试") }
        }
    }

    private fun localLibraryRows(section: String): List<PodcastItem> = when (section) {
        "已保存" -> localStore.current().localSavedEpisodes
        "最新单集" -> localStore.allRssLatestEpisodes()
        "最近播放" -> localStore.current().playbackHistory.map { it.episode }
        else -> localStore.allLocalShows()
    }

    private fun localHomeShelves(): List<EditorialSection> = buildList {
        val rssLatest = localStore.allRssLatestEpisodes(12)
        if (rssLatest.isNotEmpty()) {
            add(EditorialSection("local-rss-new", "新单集", rssLatest))
        }
        val history = localStore.current().playbackHistory
            .map { it.episode }
            .filter { ep ->
                val p = progress.getLocal(ep.id)
                p != null && !p.completed && p.positionMs > 0L
            }
            .take(12)
        if (history.isNotEmpty()) {
            add(EditorialSection("local-continue", "继续播放", history))
        }
    }

    private fun mergeLocalAndRemoteLibrary(
        section: String,
        local: List<PodcastItem>,
        remote: List<PodcastItem>
    ): List<PodcastItem> {
        val merged = (local + remote).distinctBy { it.type + ":" + it.id }
        return if (section == "最新单集") merged.sortedByDescending { it.pubDateMs } else merged
    }

    private suspend fun refreshDownloadsOnce() {
        val entries = withContext(Dispatchers.IO) {
            _downloadStorageBytes.value = graph.downloads.totalDownloadedBytes()
            graph.downloads.entries()
        }
        _downloadEntries.value = entries.associateBy { it.item.id }
    }

    private suspend fun writeCache(state: CastflowUiState) {
        val snapshot = CachedPage(
            state.rows,
            state.shelves,
            state.categories,
            state.homeWarning,
            state.cursors
        )
        PageMemory.pages[state.pageKey] = snapshot
        withContext(Dispatchers.IO) {
            graph.pageCache.write(graph.mediaUserToken(), state.pageKey, snapshot)
        }
    }
}

private val bareFeedUrlRegex = Regex(
    """^[a-z0-9][a-z0-9.-]*\.[a-z]{2,}/.*(?:rss|feed|atom|\.xml)""",
    RegexOption.IGNORE_CASE
)

internal fun looksLikeFeedUrl(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isBlank() || trimmed.any(Char::isWhitespace)) return false
    return trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("feed://", ignoreCase = true) ||
        trimmed.startsWith("itpc://", ignoreCase = true) ||
        trimmed.startsWith("podcast://", ignoreCase = true) ||
        bareFeedUrlRegex.containsMatchIn(trimmed)
}

internal fun searchInputChanged(state: CastflowUiState, query: String): CastflowUiState =
    if (query.isBlank() && state.submittedQuery.isNotBlank()) {
        searchSubmitted(state, "").copy(query = query)
    } else {
        state.copy(query = query)
    }

internal fun searchSubmitted(state: CastflowUiState, submitted: String): CastflowUiState =
    state.copy(
        query = submitted,
        submittedQuery = submitted,
        rows = emptyList(),
        shelves = emptyList(),
        cursors = emptyList(),
        hasMore = false,
        error = null
    )

internal fun pageRootKey(
    language: String,
    tab: String,
    section: String,
    detailId: String?,
    browseCategoryId: String?,
    searchCategory: String,
    submittedQuery: String
): String {
    val base = "$language/$tab/$section/$detailId/$browseCategoryId"
    return if (tab == "搜索" &&
        submittedQuery.isNotBlank() &&
        detailId == null &&
        browseCategoryId == null
    ) {
        "$base/$searchCategory"
    } else {
        base
    }
}

internal fun pageKey(pageRoot: String, state: CastflowUiState): String {
    val searchTerm = state.submittedQuery.takeIf {
        state.tab == "搜索" && state.detail == null && state.browseCategory == null
    }.orEmpty()
    return "$pageRoot/$searchTerm"
}
