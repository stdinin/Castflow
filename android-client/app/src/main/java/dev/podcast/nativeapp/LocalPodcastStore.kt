package dev.podcast.nativeapp

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class ShowSettings(
    val showId: String,
    val tags: List<String> = emptyList(),
    val customSpeed: Float? = null,
    val skipIntroSeconds: Int = 0,
    val skipEndingSeconds: Int = 0,
    val useCustomEffects: Boolean = false,
    val skipSilence: Boolean = false,
    val loudnessBoost: Boolean = false,
    val monoAudio: Boolean = false,
    val autoDownload: Boolean = false,
    val episodeSort: EpisodeSortOrder = EpisodeSortOrder.NEWEST,
    val episodeFilter: EpisodeFilterMode = EpisodeFilterMode.ALL
)

data class RssSubscription(
    val feedUrl: String,
    val show: PodcastItem,
    val episodes: List<PodcastItem>,
    val chaptersByEpisodeId: Map<String, List<EpisodeChapter>> = emptyMap(),
    val subscribedAtMs: Long = System.currentTimeMillis(),
    val lastRefreshedMs: Long = System.currentTimeMillis(),
    val lastError: String = ""
)

data class PlaybackHistoryEntry(
    val episode: PodcastItem,
    val playedAtMs: Long
)

data class LocalLibrarySnapshot(
    val rssSubscriptions: List<RssSubscription> = emptyList(),
    val localFollowedShows: List<PodcastItem> = emptyList(),
    val localSavedEpisodes: List<PodcastItem> = emptyList(),
    val playbackHistory: List<PlaybackHistoryEntry> = emptyList(),
    val showSettings: Map<String, ShowSettings> = emptyMap(),
    val searchHistory: List<String> = emptyList(),
    val showSortOrder: ShowSortOrder = ShowSortOrder.RECENT_ADDED,
    val showFilterMode: ShowFilterMode = ShowFilterMode.ALL
)

internal data class ShowArchive(
    val episodes: List<PodcastItem> = emptyList(),
    val chaptersByEpisodeId: Map<String, List<EpisodeChapter>> = emptyMap()
)

internal interface LocalLibraryPersistence {
    fun load(): LocalLibrarySnapshot
    fun save(data: LocalLibrarySnapshot, requireVerified: Boolean)
    fun save(
        data: LocalLibrarySnapshot,
        requireVerified: Boolean,
        changedShowIds: Set<String>,
        removedShowIds: Set<String>
    ) {
        save(data, requireVerified)
    }
}

private class RssLibraryIndex(val subscriptions: List<RssSubscription>) {
    val subByShowId: Map<String, RssSubscription>
    val subByCanonicalKey: Map<String, RssSubscription>
    val episodeById: Map<String, PodcastItem>
    val chaptersByEpisodeId: Map<String, List<EpisodeChapter>>
    val latestEpisodeMsByShowId: Map<String, Long>

    val sortedRssEpisodes: List<PodcastItem> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        subscriptions
            .flatMap { it.episodes }
            .sortedByDescending { it.pubDateMs }
    }

    init {
        val byShow = HashMap<String, RssSubscription>(subscriptions.size * 2 + 4)
        val byKey = HashMap<String, RssSubscription>(subscriptions.size * 2 + 4)
        var totalEpisodes = 0
        var totalChapterEntries = 0
        for (sub in subscriptions) {
            totalEpisodes += sub.episodes.size
            totalChapterEntries += sub.chaptersByEpisodeId.size
        }
        val episodes = HashMap<String, PodcastItem>((totalEpisodes * 4 / 3) + 16)
        val chapters = HashMap<String, List<EpisodeChapter>>((totalChapterEntries * 4 / 3) + 16)
        val latestMs = HashMap<String, Long>(subscriptions.size * 2 + 4)

        for (sub in subscriptions) {
            byShow.putIfAbsent(sub.show.id, sub)
            byKey.putIfAbsent(rssSubscriptionKey(sub.feedUrl), sub)
            var maxPubDate = Long.MIN_VALUE
            for (ep in sub.episodes) {
                episodes.putIfAbsent(ep.id, ep)
                if (ep.pubDateMs > maxPubDate) {
                    maxPubDate = ep.pubDateMs
                }
            }
            latestMs[sub.show.id] = if (sub.episodes.isEmpty()) sub.show.pubDateMs else maxPubDate
            for ((epId, list) in sub.chaptersByEpisodeId) {
                if (list.isNotEmpty()) {
                    chapters.putIfAbsent(epId, list)
                }
            }
        }
        subByShowId = byShow
        subByCanonicalKey = byKey
        episodeById = episodes
        chaptersByEpisodeId = chapters
        latestEpisodeMsByShowId = latestMs
    }
}

private class LibraryIndex(
    private val rssIndex: RssLibraryIndex,
    private val savedEpisodeById: Map<String, PodcastItem>,
    private val historyEpisodeById: Map<String, PodcastItem>,
    val followedShowIds: Set<String>,
    val savedEpisodeIds: Set<String>,
    val allLocalShows: List<PodcastItem>,
    val allTags: List<String>,
    val tagsByShowId: Map<String, List<String>>
) {
    val subByShowId: Map<String, RssSubscription> get() = rssIndex.subByShowId
    val subByCanonicalKey: Map<String, RssSubscription> get() = rssIndex.subByCanonicalKey
    val chaptersByEpisodeId: Map<String, List<EpisodeChapter>> get() = rssIndex.chaptersByEpisodeId
    val latestEpisodeMsByShowId: Map<String, Long> get() = rssIndex.latestEpisodeMsByShowId
    val sortedRssEpisodes: List<PodcastItem> get() = rssIndex.sortedRssEpisodes

    fun findEpisode(episodeId: String): PodcastItem? =
        rssIndex.episodeById[episodeId]
            ?: savedEpisodeById[episodeId]
            ?: historyEpisodeById[episodeId]

    companion object {
        fun build(
            snapshot: LocalLibrarySnapshot,
            previousSnapshot: LocalLibrarySnapshot? = null,
            previousIndex: LibraryIndex? = null
        ): LibraryIndex {
            val prevSnap = previousSnapshot
            val prevIdx = previousIndex
            val rssUnchanged = prevSnap != null &&
                prevIdx != null &&
                snapshot.rssSubscriptions === prevSnap.rssSubscriptions
            val rssIndex = if (rssUnchanged) {
                prevIdx!!.rssIndex
            } else {
                RssLibraryIndex(snapshot.rssSubscriptions)
            }

            val savedUnchanged = prevSnap != null &&
                prevIdx != null &&
                snapshot.localSavedEpisodes === prevSnap.localSavedEpisodes
            val savedEpisodeById = if (savedUnchanged) {
                prevIdx!!.savedEpisodeById
            } else {
                HashMap<String, PodcastItem>((snapshot.localSavedEpisodes.size * 4 / 3) + 4).apply {
                    for (ep in snapshot.localSavedEpisodes) {
                        putIfAbsent(ep.id, ep)
                    }
                }
            }
            val savedEpisodeIds = if (savedUnchanged) {
                prevIdx!!.savedEpisodeIds
            } else {
                savedEpisodeById.keys
            }

            val historyEpisodeById = if (prevSnap != null && prevIdx != null && snapshot.playbackHistory === prevSnap.playbackHistory) {
                prevIdx.historyEpisodeById
            } else {
                HashMap<String, PodcastItem>((snapshot.playbackHistory.size * 4 / 3) + 4).apply {
                    for (entry in snapshot.playbackHistory) {
                        putIfAbsent(entry.episode.id, entry.episode)
                    }
                }
            }

            val showsUnchanged = rssUnchanged &&
                snapshot.localFollowedShows === prevSnap!!.localFollowedShows
            val followedShowIds = if (showsUnchanged) {
                prevIdx!!.followedShowIds
            } else {
                HashSet<String>(
                    ((snapshot.rssSubscriptions.size + snapshot.localFollowedShows.size) * 4 / 3) + 4
                ).apply {
                    for (sub in snapshot.rssSubscriptions) add(sub.show.id)
                    for (show in snapshot.localFollowedShows) add(show.id)
                }
            }
            val allLocalShows = if (showsUnchanged) {
                prevIdx!!.allLocalShows
            } else {
                val merged = LinkedHashMap<String, PodcastItem>(
                    ((snapshot.rssSubscriptions.size + snapshot.localFollowedShows.size) * 4 / 3) + 4
                )
                snapshot.rssSubscriptions.sortedByDescending { it.subscribedAtMs }.forEach {
                    merged[it.show.id] = it.show
                }
                snapshot.localFollowedShows.forEach {
                    merged.putIfAbsent(it.id, it)
                }
                merged.values.toList()
            }

            val settingsUnchanged = prevSnap != null &&
                prevIdx != null &&
                snapshot.showSettings === prevSnap.showSettings
            val tagsByShowId = if (settingsUnchanged) {
                prevIdx!!.tagsByShowId
            } else {
                snapshot.showSettings.mapValues { it.value.tags }
            }
            val allTags = if (settingsUnchanged) {
                prevIdx!!.allTags
            } else {
                snapshot.showSettings.values
                    .flatMap { it.tags }
                    .map(String::trim)
                    .filter(String::isNotBlank)
                    .distinct()
                    .sorted()
            }

            return LibraryIndex(
                rssIndex = rssIndex,
                savedEpisodeById = savedEpisodeById,
                historyEpisodeById = historyEpisodeById,
                followedShowIds = followedShowIds,
                savedEpisodeIds = savedEpisodeIds,
                allLocalShows = allLocalShows,
                allTags = allTags,
                tagsByShowId = tagsByShowId
            )
        }
    }
}

private class StoreState(
    val snapshot: LocalLibrarySnapshot,
    val index: LibraryIndex
)

class LocalPodcastStore internal constructor(private val persistence: LocalLibraryPersistence) {
    constructor(context: Context) : this(
        SplitFileLibraryPersistence(File(context.filesDir, "local-library").apply { mkdirs() })
    )

    private val lock = Any()

    @Volatile
    private var state: StoreState = persistence.load().let { loaded ->
        StoreState(snapshot = loaded, index = LibraryIndex.build(loaded))
    }

    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun current(): LocalLibrarySnapshot = state.snapshot

    fun rssSubscriptions(): List<RssSubscription> = state.snapshot.rssSubscriptions

    fun findRssSubscription(showId: String): RssSubscription? =
        state.index.subByShowId[showId]

    fun findRssByUrl(feedUrl: String): RssSubscription? =
        state.index.subByCanonicalKey[rssSubscriptionKey(feedUrl)]

    fun isRssSubscribed(feedUrl: String): Boolean = findRssByUrl(feedUrl) != null

    fun isLocallyFollowed(showId: String): Boolean =
        showId in state.index.followedShowIds

    fun isLocallySaved(episodeId: String): Boolean =
        episodeId in state.index.savedEpisodeIds

    fun allLocalShows(): List<PodcastItem> = state.index.allLocalShows

    fun allRssLatestEpisodes(limit: Int = 120): List<PodcastItem> =
        state.index.sortedRssEpisodes.take(limit)

    fun episodesForRssShow(showId: String): List<PodcastItem> =
        findRssSubscription(showId)?.episodes.orEmpty()

    fun findEpisode(episodeId: String): PodcastItem? =
        state.index.findEpisode(episodeId)

    fun chaptersForEpisode(episodeId: String): List<EpisodeChapter> =
        state.index.chaptersByEpisodeId[episodeId].orEmpty()

    fun showSettings(showId: String): ShowSettings =
        state.snapshot.showSettings[showId] ?: ShowSettings(showId)

    fun allTags(): List<String> = state.index.allTags

    fun tagsByShowId(): Map<String, List<String>> = state.index.tagsByShowId

    fun latestEpisodeMsByShowId(): Map<String, Long> = state.index.latestEpisodeMsByShowId

    fun upsertRssSubscription(parsed: ParsedRssFeed, groupTag: String = "", nowMs: Long = System.currentTimeMillis()): RssSubscription {
        val key = rssSubscriptionKey(parsed.feedUrl)
        fun matches(subscription: RssSubscription): Boolean =
            rssSubscriptionKey(subscription.feedUrl) == key || subscription.show.id == parsed.show.id
        synchronized(lock) {
            val current = state
            val matched = current.snapshot.rssSubscriptions.filter(::matches)
            val saved = buildRssSubscription(parsed, matched.firstOrNull(), nowMs)
            val updatedList = listOf(saved) + current.snapshot.rssSubscriptions.filterNot(::matches)
            val nextSettings = if (groupTag.isNotBlank()) {
                val old = current.snapshot.showSettings[saved.show.id] ?: ShowSettings(saved.show.id)
                val nextTags = (old.tags + groupTag.trim()).distinct()
                current.snapshot.showSettings + (saved.show.id to old.copy(tags = nextTags))
            } else {
                current.snapshot.showSettings
            }
            val next = current.snapshot.copy(rssSubscriptions = updatedList, showSettings = nextSettings)
            val removedIds = matched.map { it.show.id }.filter { it != saved.show.id }.toSet()
            commitLocked(
                previous = current,
                next = next,
                requireSaved = true,
                changedShowIds = setOf(saved.show.id),
                removedShowIds = removedIds
            )
            return saved
        }
    }

    fun recordRssRefreshError(showId: String, error: String) {
        mutate { current ->
            current.copy(
                rssSubscriptions = current.rssSubscriptions.map { sub ->
                    if (sub.show.id == showId) sub.copy(lastError = error) else sub
                }
            )
        }
    }

    fun removeRssSubscription(showId: String) {
        synchronized(lock) {
            val current = state
            val hadSubscription = current.index.subByShowId.containsKey(showId)
            val nextRss = if (hadSubscription) {
                current.snapshot.rssSubscriptions.filterNot { it.show.id == showId }
            } else {
                current.snapshot.rssSubscriptions
            }
            commitLocked(
                previous = current,
                next = current.snapshot.copy(rssSubscriptions = nextRss),
                requireSaved = false,
                removedShowIds = if (hadSubscription) setOf(showId) else emptySet()
            )
        }
    }

    fun followLocalShow(show: PodcastItem) {
        mutate { current ->
            val next = listOf(show) + current.localFollowedShows.filterNot { it.id == show.id }
            current.copy(localFollowedShows = next)
        }
    }

    fun unfollowLocalShow(showId: String) {
        synchronized(lock) {
            val current = state
            val hadSubscription = current.index.subByShowId.containsKey(showId)
            val nextRss = if (hadSubscription) {
                current.snapshot.rssSubscriptions.filterNot { it.show.id == showId }
            } else {
                current.snapshot.rssSubscriptions
            }
            val next = current.snapshot.copy(
                rssSubscriptions = nextRss,
                localFollowedShows = current.snapshot.localFollowedShows.filterNot { it.id == showId }
            )
            commitLocked(
                previous = current,
                next = next,
                requireSaved = false,
                removedShowIds = if (hadSubscription) setOf(showId) else emptySet()
            )
        }
    }

    fun saveEpisodeLocally(episode: PodcastItem) {
        mutate(requireSaved = true) { current ->
            val next = listOf(episode) + current.localSavedEpisodes.filterNot { it.id == episode.id }
            current.copy(localSavedEpisodes = next)
        }
    }

    fun unsaveEpisodeLocally(episodeId: String) {
        mutate(requireSaved = true) { current ->
            current.copy(localSavedEpisodes = current.localSavedEpisodes.filterNot { it.id == episodeId })
        }
    }

    fun recordPlaybackHistory(episode: PodcastItem, playedAtMs: Long = System.currentTimeMillis()) {
        if (episode.id.isBlank() || episode.title.isBlank()) return
        synchronized(lock) {
            val current = state
            val head = current.snapshot.playbackHistory.firstOrNull()
            if (head != null &&
                head.episode.id == episode.id &&
                (playedAtMs - head.playedAtMs) in 0L until HISTORY_WRITE_COALESCE_MS &&
                head.episode.title == episode.title &&
                head.episode.audio == episode.audio &&
                head.episode.duration == episode.duration &&
                head.episode.artwork == episode.artwork
            ) {
                return
            }
            val entry = PlaybackHistoryEntry(episode, playedAtMs)
            val next = (listOf(entry) + current.snapshot.playbackHistory.filterNot { it.episode.id == episode.id })
                .take(MAX_HISTORY_ITEMS)
            commitLocked(
                previous = current,
                next = current.snapshot.copy(playbackHistory = next),
                requireSaved = false
            )
        }
    }

    fun clearPlaybackHistory() {
        mutate { current -> current.copy(playbackHistory = emptyList()) }
    }

    fun updateShowSettings(showId: String, transform: (ShowSettings) -> ShowSettings) {
        mutate { current ->
            val old = current.showSettings[showId] ?: ShowSettings(showId)
            val transformed = transform(old)
            val updated = transformed.copy(
                showId = showId,
                tags = transformed.tags.map(String::trim).filter(String::isNotBlank).distinct(),
                skipIntroSeconds = transformed.skipIntroSeconds.coerceIn(0, 600),
                skipEndingSeconds = transformed.skipEndingSeconds.coerceIn(0, 600)
            )
            current.copy(showSettings = current.showSettings + (showId to updated))
        }
    }

    fun updateShowListPreferences(sortOrder: ShowSortOrder, filterMode: ShowFilterMode) {
        mutate { current ->
            current.copy(showSortOrder = sortOrder, showFilterMode = filterMode)
        }
    }

    fun addSearchHistory(query: String) {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return
        mutate { current ->
            val next = (listOf(cleaned) + current.searchHistory.filterNot { it.equals(cleaned, ignoreCase = true) })
                .take(MAX_SEARCH_HISTORY)
            current.copy(searchHistory = next)
        }
    }

    fun removeSearchHistory(query: String) {
        mutate { current ->
            current.copy(searchHistory = current.searchHistory.filterNot { it == query })
        }
    }

    fun clearSearchHistory() {
        mutate { current -> current.copy(searchHistory = emptyList()) }
    }

    fun opmlExportEntries(extraAppleShows: List<PodcastItem> = emptyList()): List<OpmlEntry> {
        val snap = state.snapshot
        val entries = mutableListOf<OpmlEntry>()
        snap.rssSubscriptions.forEach { sub ->
            val group = snap.showSettings[sub.show.id]?.tags?.firstOrNull().orEmpty()
            entries += OpmlEntry(
                title = sub.show.title,
                xmlUrl = sub.feedUrl,
                htmlUrl = sub.show.url,
                group = group
            )
        }
        (snap.localFollowedShows + extraAppleShows).forEach { show ->
            if (show.feedUrl.isNotBlank()) {
                val group = snap.showSettings[show.id]?.tags?.firstOrNull().orEmpty()
                entries += OpmlEntry(
                    title = show.title,
                    xmlUrl = show.feedUrl,
                    htmlUrl = show.url,
                    group = group
                )
            }
        }
        return entries.distinctBy { rssSubscriptionKey(it.xmlUrl) }
    }

    private fun mutate(
        requireSaved: Boolean = false,
        changedShowIds: Set<String> = emptySet(),
        removedShowIds: Set<String> = emptySet(),
        transform: (LocalLibrarySnapshot) -> LocalLibrarySnapshot
    ) {
        synchronized(lock) {
            val current = state
            val next = transform(current.snapshot)
            commitLocked(
                previous = current,
                next = next,
                requireSaved = requireSaved,
                changedShowIds = changedShowIds,
                removedShowIds = removedShowIds
            )
        }
    }

    private fun commitLocked(
        previous: StoreState,
        next: LocalLibrarySnapshot,
        requireSaved: Boolean,
        changedShowIds: Set<String> = emptySet(),
        removedShowIds: Set<String> = emptySet()
    ) {
        runCatching {
            persistence.save(next, requireSaved, changedShowIds, removedShowIds)
        }.onFailure {
            if (requireSaved) throw it
        }
        state = StoreState(
            snapshot = next,
            index = LibraryIndex.build(next, previous.snapshot, previous.index)
        )
        _revision.value += 1
    }

    companion object {
        private const val MAX_HISTORY_ITEMS = 200
        private const val MAX_SEARCH_HISTORY = 12
        internal const val HISTORY_WRITE_COALESCE_MS = 60_000L
    }
}

internal class SplitFileLibraryPersistence(private val rootDir: File) : LocalLibraryPersistence {
    internal val metaFile: File = File(rootDir, META_FILE_NAME)
    internal val legacyFile: File = File(rootDir, LEGACY_FILE_NAME)
    internal val showsDir: File = File(rootDir, SHOWS_DIR_NAME)

    internal fun showArchiveFile(showId: String): File =
        File(showsDir, showArchiveFileName(showId))

    override fun load(): LocalLibrarySnapshot {
        if (metaFile.exists()) {
            return runCatching {
                val metaRoot = JSONObject(metaFile.readText(Charsets.UTF_8))
                LocalLibraryCodec.decodeMeta(metaRoot) { showId ->
                    loadShowArchive(showId)
                }
            }.getOrDefault(LocalLibrarySnapshot())
        }
        return runCatching {
            val legacyJson = readLegacyAtomicFile(legacyFile) ?: return LocalLibrarySnapshot()
            LocalLibraryCodec.decode(JSONObject(legacyJson))
        }.getOrDefault(LocalLibrarySnapshot())
    }

    override fun save(data: LocalLibrarySnapshot, requireVerified: Boolean) {
        val activeShowIds = data.rssSubscriptions.mapTo(linkedSetOf()) { it.show.id }
        save(
            data = data,
            requireVerified = requireVerified,
            changedShowIds = activeShowIds,
            removedShowIds = emptySet()
        )
        val activeFileNames = activeShowIds.mapTo(mutableSetOf()) { showArchiveFileName(it) }
        showsDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".json") && file.name !in activeFileNames) {
                file.delete()
            }
        }
    }

    override fun save(
        data: LocalLibrarySnapshot,
        requireVerified: Boolean,
        changedShowIds: Set<String>,
        removedShowIds: Set<String>
    ) {
        val needsInitialV2Flush = !metaFile.exists()
        val subsByShowId = data.rssSubscriptions.associateBy { it.show.id }
        val showIdsToWrite = if (needsInitialV2Flush) {
            subsByShowId.keys
        } else {
            changedShowIds.filterTo(linkedSetOf()) { it in subsByShowId }
        }

        if (showIdsToWrite.isNotEmpty()) {
            if (!showsDir.exists() && !showsDir.mkdirs() && !showsDir.exists()) {
                throw IOException("Unable to create show archive directory: ${showsDir.absolutePath}")
            }
            for (showId in showIdsToWrite) {
                val sub = subsByShowId[showId] ?: continue
                val archiveBytes = LocalLibraryCodec.encodeShowArchive(sub).toString().toByteArray(Charsets.UTF_8)
                val verifyShow = requireVerified && showId in changedShowIds
                writeAtomically(showArchiveFile(showId), archiveBytes, requireVerified = verifyShow)
            }
        }

        val metaBytes = LocalLibraryCodec.encodeMeta(data).toString().toByteArray(Charsets.UTF_8)
        writeAtomically(metaFile, metaBytes, requireVerified = requireVerified)

        for (removedId in removedShowIds) {
            if (removedId !in subsByShowId) {
                val archiveFile = showArchiveFile(removedId)
                archiveFile.delete()
                File(archiveFile.parentFile, "${archiveFile.name}.tmp").delete()
            }
        }
    }

    private fun loadShowArchive(showId: String): ShowArchive {
        val file = showArchiveFile(showId)
        if (!file.exists()) return ShowArchive()
        return runCatching {
            LocalLibraryCodec.decodeShowArchive(JSONObject(file.readText(Charsets.UTF_8)))
        }.getOrDefault(ShowArchive())
    }

    private fun readLegacyAtomicFile(file: File): String? {
        val legacyBackup = File("${file.path}.bak")
        if (legacyBackup.exists()) {
            if (file.exists()) file.delete()
            legacyBackup.renameTo(file)
        }
        if (!file.exists()) return null
        return file.readText(Charsets.UTF_8)
    }

    private fun writeAtomically(target: File, bytes: ByteArray, requireVerified: Boolean) {
        val parent = target.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
            throw IOException("Unable to create directory: ${parent.absolutePath}")
        }
        val tmp = File(parent, "${target.name}.tmp")
        var committed = false
        try {
            FileOutputStream(tmp).use { stream ->
                stream.write(bytes)
                stream.flush()
                // Surface a sync exception before committing operations that promise durability.
                if (requireVerified) stream.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
            committed = true
        } finally {
            if (!committed) tmp.delete()
        }
        // Read after commit to verify the target file actually holds the written bytes.
        if (requireVerified && !target.readBytes().contentEquals(bytes)) {
            throw IOException("Unable to verify saved local library")
        }
    }

    companion object {
        internal const val META_FILE_NAME = "library-meta-v2.json"
        internal const val LEGACY_FILE_NAME = "library-v1.json"
        internal const val SHOWS_DIR_NAME = "shows"

        internal fun showArchiveFileName(showId: String): String =
            "${RssFeedParser.sha256Hex(showId).take(24)}.json"
    }
}

/** Gate all favorite success notifications and account sync on the local commit. */
internal suspend fun persistEpisodeFavoriteChange(
    store: LocalPodcastStore,
    episode: PodcastItem,
    shouldSave: Boolean
): Boolean = try {
    withContext(Dispatchers.IO) {
        if (shouldSave) store.saveEpisodeLocally(episode)
        else store.unsaveEpisodeLocally(episode.id)
    }
    true
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    false
}

internal fun buildRssSubscription(parsed: ParsedRssFeed, existing: RssSubscription?, nowMs: Long): RssSubscription {
    val showId = existing?.show?.id ?: parsed.show.id
    val feedUrl = existing?.feedUrl ?: parsed.feedUrl
    // A feed or catalog response may contain only the latest N episodes. Absence
    // from this response is not a deletion signal: keep the local archive, including
    // its stable IDs (progress, favorites and downloads reference those IDs).
    val chapters = existing?.chaptersByEpisodeId.orEmpty().toMutableMap()
    val currentEpisodes = parsed.episodes.distinctBy { it.id }.map { episode ->
        val id = if (showId == parsed.show.id) episode.id else {
            RssFeedParser.episodeIdFor(showId, episode.guid, episode.audio, episode.title)
        }
        parsed.chaptersByEpisodeId[episode.id]?.takeIf { it.isNotEmpty() }?.let {
            chapters[id] = it
        }
        episode.copy(id = id, showId = showId, feedUrl = feedUrl)
    }
    // Incoming data wins for the same stable episode ID, after alias remapping.
    val episodes = (currentEpisodes + existing?.episodes.orEmpty())
        .distinctBy { it.id }
        .sortedByDescending { it.pubDateMs }
    val knownEpisodeIds = episodes.mapTo(mutableSetOf()) { it.id }
    return RssSubscription(
        feedUrl = feedUrl,
        show = parsed.show.copy(id = showId, showId = showId, feedUrl = feedUrl),
        episodes = episodes,
        chaptersByEpisodeId = chapters.filterKeys { it in knownEpisodeIds },
        subscribedAtMs = existing?.subscribedAtMs ?: nowMs,
        lastRefreshedMs = nowMs
    )
}

internal object LocalLibraryCodec {
    fun encode(snapshot: LocalLibrarySnapshot): JSONObject = JSONObject()
        .put("rssSubscriptions", JSONArray().apply {
            snapshot.rssSubscriptions.forEach { put(encodeSubscription(it)) }
        })
        .put("localFollowedShows", JSONArray().apply {
            snapshot.localFollowedShows.forEach { put(encodePodcastItem(it)) }
        })
        .put("localSavedEpisodes", JSONArray().apply {
            snapshot.localSavedEpisodes.forEach { put(encodePodcastItem(it)) }
        })
        .put("playbackHistory", JSONArray().apply {
            snapshot.playbackHistory.forEach { entry ->
                put(JSONObject().put("episode", encodePodcastItem(entry.episode)).put("playedAtMs", entry.playedAtMs))
            }
        })
        .put("showSettings", JSONArray().apply {
            snapshot.showSettings.values.forEach { put(encodeShowSettings(it)) }
        })
        .put("searchHistory", JSONArray().apply {
            snapshot.searchHistory.forEach { put(it) }
        })
        .put("showSortOrder", snapshot.showSortOrder.name)
        .put("showFilterMode", snapshot.showFilterMode.name)

    fun decode(root: JSONObject): LocalLibrarySnapshot {
        val rss = root.optJSONArray("rssSubscriptions")?.items()?.mapNotNull { decodeSubscription(it) }.orEmpty()
        return decodeCommonFields(root, rss)
    }

    fun encodeMeta(snapshot: LocalLibrarySnapshot): JSONObject = JSONObject()
        .put("version", 2)
        .put("rssSubscriptions", JSONArray().apply {
            snapshot.rssSubscriptions.forEach { put(encodeSubscriptionMeta(it)) }
        })
        .put("localFollowedShows", JSONArray().apply {
            snapshot.localFollowedShows.forEach { put(encodePodcastItem(it)) }
        })
        .put("localSavedEpisodes", JSONArray().apply {
            snapshot.localSavedEpisodes.forEach { put(encodePodcastItem(it)) }
        })
        .put("playbackHistory", JSONArray().apply {
            snapshot.playbackHistory.forEach { entry ->
                put(JSONObject().put("episode", encodePodcastItem(entry.episode)).put("playedAtMs", entry.playedAtMs))
            }
        })
        .put("showSettings", JSONArray().apply {
            snapshot.showSettings.values.forEach { put(encodeShowSettings(it)) }
        })
        .put("searchHistory", JSONArray().apply {
            snapshot.searchHistory.forEach { put(it) }
        })
        .put("showSortOrder", snapshot.showSortOrder.name)
        .put("showFilterMode", snapshot.showFilterMode.name)

    fun decodeMeta(root: JSONObject, archiveLoader: (String) -> ShowArchive): LocalLibrarySnapshot {
        val rss = root.optJSONArray("rssSubscriptions")?.items()?.mapNotNull { obj ->
            decodeSubscriptionMeta(obj, archiveLoader)
        }.orEmpty()
        return decodeCommonFields(root, rss)
    }

    fun encodeShowArchive(sub: RssSubscription): JSONObject = JSONObject()
        .put("showId", sub.show.id)
        .put("episodes", JSONArray().apply { sub.episodes.forEach { put(encodePodcastItem(it)) } })
        .put("chapters", encodeChapters(sub.chaptersByEpisodeId))

    fun decodeShowArchive(root: JSONObject): ShowArchive {
        val episodes = root.optJSONArray("episodes")?.items()?.mapNotNull { decodePodcastItem(it) }.orEmpty()
        val chapters = decodeChapters(root.optJSONObject("chapters"))
        return ShowArchive(episodes = episodes, chaptersByEpisodeId = chapters)
    }

    private fun decodeCommonFields(root: JSONObject, rss: List<RssSubscription>): LocalLibrarySnapshot {
        val followed = root.optJSONArray("localFollowedShows")?.items()?.mapNotNull { decodePodcastItem(it) }.orEmpty()
        val saved = root.optJSONArray("localSavedEpisodes")?.items()?.mapNotNull { decodePodcastItem(it) }.orEmpty()
        val history = root.optJSONArray("playbackHistory")?.items()?.mapNotNull { obj ->
            val ep = obj.optJSONObject("episode")?.let(::decodePodcastItem) ?: return@mapNotNull null
            PlaybackHistoryEntry(ep, obj.optLong("playedAtMs", 0L))
        }.orEmpty()
        val settings = root.optJSONArray("showSettings")?.items()?.mapNotNull { decodeShowSettings(it) }
            ?.associateBy { it.showId }.orEmpty()
        val search = root.optJSONArray("searchHistory")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
        }.orEmpty()
        return LocalLibrarySnapshot(
            rssSubscriptions = rss,
            localFollowedShows = followed,
            localSavedEpisodes = saved,
            playbackHistory = history,
            showSettings = settings,
            searchHistory = search,
            showSortOrder = ShowSortOrder.fromStored(root.optString("showSortOrder")),
            showFilterMode = ShowFilterMode.fromStored(root.optString("showFilterMode"))
        )
    }

    private fun encodeSubscriptionMeta(sub: RssSubscription): JSONObject = JSONObject()
        .put("feedUrl", sub.feedUrl)
        .put("show", encodePodcastItem(sub.show))
        .put("subscribedAtMs", sub.subscribedAtMs)
        .put("lastRefreshedMs", sub.lastRefreshedMs)
        .put("lastError", sub.lastError)

    private fun encodeSubscription(sub: RssSubscription): JSONObject = encodeSubscriptionMeta(sub)
        .put("episodes", JSONArray().apply { sub.episodes.forEach { put(encodePodcastItem(it)) } })
        .put("chapters", encodeChapters(sub.chaptersByEpisodeId))

    private fun decodeSubscription(obj: JSONObject): RssSubscription? = runCatching {
        val show = decodePodcastItem(obj.getJSONObject("show")) ?: return null
        val episodes = obj.optJSONArray("episodes")?.items()?.mapNotNull { decodePodcastItem(it) }.orEmpty()
        val chaptersMap = decodeChapters(obj.optJSONObject("chapters"))
        RssSubscription(
            feedUrl = obj.getString("feedUrl"),
            show = show,
            episodes = episodes,
            chaptersByEpisodeId = chaptersMap,
            subscribedAtMs = obj.optLong("subscribedAtMs", 0L),
            lastRefreshedMs = obj.optLong("lastRefreshedMs", 0L),
            lastError = obj.optString("lastError")
        )
    }.getOrNull()

    private fun decodeSubscriptionMeta(
        obj: JSONObject,
        archiveLoader: (String) -> ShowArchive
    ): RssSubscription? = runCatching {
        val show = decodePodcastItem(obj.getJSONObject("show")) ?: return null
        val archive = archiveLoader(show.id)
        RssSubscription(
            feedUrl = obj.getString("feedUrl"),
            show = show,
            episodes = archive.episodes,
            chaptersByEpisodeId = archive.chaptersByEpisodeId,
            subscribedAtMs = obj.optLong("subscribedAtMs", 0L),
            lastRefreshedMs = obj.optLong("lastRefreshedMs", 0L),
            lastError = obj.optString("lastError")
        )
    }.getOrNull()

    private fun encodeChapters(chaptersByEpisodeId: Map<String, List<EpisodeChapter>>): JSONObject =
        JSONObject().apply {
            chaptersByEpisodeId.forEach { (epId, list) ->
                put(epId, JSONArray().apply {
                    list.forEach { ch ->
                        put(
                            JSONObject()
                                .put("startMs", ch.startMs)
                                .put("title", ch.title)
                                .put("url", ch.url)
                                .put("imageUrl", ch.imageUrl)
                        )
                    }
                })
            }
        }

    private fun decodeChapters(chaptersObj: JSONObject?): Map<String, List<EpisodeChapter>> {
        val chaptersMap = linkedMapOf<String, List<EpisodeChapter>>()
        chaptersObj?.keys()?.forEach { epId ->
            val list = chaptersObj.optJSONArray(epId)?.items()?.mapNotNull { ch ->
                val title = ch.optString("title")
                if (title.isBlank()) null else EpisodeChapter(
                    startMs = ch.optLong("startMs", 0L).coerceAtLeast(0L),
                    title = title,
                    url = ch.optString("url"),
                    imageUrl = ch.optString("imageUrl")
                )
            }.orEmpty()
            if (list.isNotEmpty()) chaptersMap[epId] = list
        }
        return chaptersMap
    }

    private fun encodeShowSettings(s: ShowSettings): JSONObject = JSONObject()
        .put("showId", s.showId)
        .put("tags", JSONArray().apply { s.tags.forEach { put(it) } })
        .apply { if (s.customSpeed != null) put("customSpeed", s.customSpeed.toDouble()) }
        .put("skipIntroSeconds", s.skipIntroSeconds)
        .put("skipEndingSeconds", s.skipEndingSeconds)
        .put("useCustomEffects", s.useCustomEffects)
        .put("skipSilence", s.skipSilence)
        .put("loudnessBoost", s.loudnessBoost)
        .put("monoAudio", s.monoAudio)
        .put("autoDownload", s.autoDownload)
        .put("episodeSort", s.episodeSort.name)
        .put("episodeFilter", s.episodeFilter.name)

    private fun decodeShowSettings(obj: JSONObject): ShowSettings? = runCatching {
        val id = obj.getString("showId")
        val tags = obj.optJSONArray("tags")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
        }.orEmpty()
        val speed = if (obj.has("customSpeed") && !obj.isNull("customSpeed")) {
            obj.optDouble("customSpeed", Double.NaN).takeIf(Double::isFinite)?.toFloat()
        } else null
        ShowSettings(
            showId = id,
            tags = tags,
            customSpeed = speed,
            skipIntroSeconds = obj.optInt("skipIntroSeconds", 0).coerceAtLeast(0),
            skipEndingSeconds = obj.optInt("skipEndingSeconds", 0).coerceAtLeast(0),
            useCustomEffects = obj.optBoolean("useCustomEffects", false),
            skipSilence = obj.optBoolean("skipSilence", false),
            loudnessBoost = obj.optBoolean("loudnessBoost", false),
            monoAudio = obj.optBoolean("monoAudio", false),
            autoDownload = obj.optBoolean("autoDownload", false),
            episodeSort = EpisodeSortOrder.fromStored(obj.optString("episodeSort")),
            episodeFilter = EpisodeFilterMode.fromStored(obj.optString("episodeFilter"))
        )
    }.getOrNull()

    fun encodePodcastItem(item: PodcastItem): JSONObject = JSONObject()
        .put("id", item.id)
        .put("type", item.type)
        .put("title", item.title)
        .put("author", item.author)
        .put("artwork", item.artwork)
        .put("audio", item.audio)
        .put("description", item.description.take(20_000))
        .put("duration", item.duration)
        .put("url", item.url)
        .put("showId", item.showId)
        .put("feedUrl", item.feedUrl)
        .put("guid", item.guid)
        .put("pubDateMs", item.pubDateMs)
        .put("chaptersUrl", item.chaptersUrl)
        .put("fileSizeBytes", item.fileSizeBytes)

    fun decodePodcastItem(obj: JSONObject): PodcastItem? = runCatching {
        PodcastItem(
            id = obj.getString("id"),
            type = obj.optString("type", "podcast-episodes"),
            title = obj.optString("title"),
            author = obj.optString("author"),
            artwork = obj.optString("artwork"),
            audio = obj.optString("audio"),
            description = obj.optString("description"),
            duration = obj.optLong("duration", 0L),
            url = obj.optString("url"),
            showId = obj.optString("showId"),
            feedUrl = obj.optString("feedUrl"),
            guid = obj.optString("guid"),
            pubDateMs = obj.optLong("pubDateMs", 0L),
            chaptersUrl = obj.optString("chaptersUrl"),
            fileSizeBytes = obj.optLong("fileSizeBytes", 0L)
        )
    }.getOrNull()
}
