package dev.podcast.nativeapp

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

internal interface LocalLibraryPersistence {
    fun load(): LocalLibrarySnapshot
    fun save(data: LocalLibrarySnapshot, requireVerified: Boolean)
}

class LocalPodcastStore internal constructor(private val persistence: LocalLibraryPersistence) {
    constructor(context: Context) : this(
        AtomicLibraryPersistence(File(File(context.filesDir, "local-library").apply { mkdirs() }, "library-v1.json"))
    )

    private val lock = Any()

    @Volatile
    private var snapshot: LocalLibrarySnapshot = persistence.load()

    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun current(): LocalLibrarySnapshot = snapshot

    fun rssSubscriptions(): List<RssSubscription> = snapshot.rssSubscriptions

    fun findRssSubscription(showId: String): RssSubscription? =
        snapshot.rssSubscriptions.firstOrNull { it.show.id == showId }

    fun findRssByUrl(feedUrl: String): RssSubscription? {
        val key = rssSubscriptionKey(feedUrl)
        return snapshot.rssSubscriptions.firstOrNull { rssSubscriptionKey(it.feedUrl) == key }
    }

    fun isRssSubscribed(feedUrl: String): Boolean = findRssByUrl(feedUrl) != null

    fun isLocallyFollowed(showId: String): Boolean =
        snapshot.rssSubscriptions.any { it.show.id == showId } ||
            snapshot.localFollowedShows.any { it.id == showId }

    fun isLocallySaved(episodeId: String): Boolean =
        snapshot.localSavedEpisodes.any { it.id == episodeId }

    fun allLocalShows(): List<PodcastItem> {
        val merged = linkedMapOf<String, PodcastItem>()
        snapshot.rssSubscriptions.sortedByDescending { it.subscribedAtMs }.forEach {
            merged[it.show.id] = it.show
        }
        snapshot.localFollowedShows.forEach {
            merged.putIfAbsent(it.id, it)
        }
        return merged.values.toList()
    }

    fun allRssLatestEpisodes(limit: Int = 120): List<PodcastItem> =
        snapshot.rssSubscriptions
            .flatMap { it.episodes }
            .sortedByDescending { it.pubDateMs }
            .take(limit)

    fun episodesForRssShow(showId: String): List<PodcastItem> =
        findRssSubscription(showId)?.episodes.orEmpty()

    fun findEpisode(episodeId: String): PodcastItem? {
        snapshot.rssSubscriptions.forEach { sub ->
            sub.episodes.firstOrNull { it.id == episodeId }?.let { return it }
        }
        snapshot.localSavedEpisodes.firstOrNull { it.id == episodeId }?.let { return it }
        snapshot.playbackHistory.firstOrNull { it.episode.id == episodeId }?.let { return it.episode }
        return null
    }

    fun chaptersForEpisode(episodeId: String): List<EpisodeChapter> {
        snapshot.rssSubscriptions.forEach { sub ->
            sub.chaptersByEpisodeId[episodeId]?.let { if (it.isNotEmpty()) return it }
        }
        return emptyList()
    }

    fun showSettings(showId: String): ShowSettings =
        snapshot.showSettings[showId] ?: ShowSettings(showId)

    fun allTags(): List<String> =
        snapshot.showSettings.values
            .flatMap { it.tags }
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinct()
            .sorted()

    fun tagsByShowId(): Map<String, List<String>> =
        snapshot.showSettings.mapValues { it.value.tags }

    fun latestEpisodeMsByShowId(): Map<String, Long> =
        snapshot.rssSubscriptions.associate { sub ->
            sub.show.id to (sub.episodes.maxOfOrNull { it.pubDateMs } ?: sub.show.pubDateMs)
        }

    fun upsertRssSubscription(parsed: ParsedRssFeed, groupTag: String = "", nowMs: Long = System.currentTimeMillis()): RssSubscription {
        val key = rssSubscriptionKey(parsed.feedUrl)
        fun matches(subscription: RssSubscription): Boolean =
            rssSubscriptionKey(subscription.feedUrl) == key || subscription.show.id == parsed.show.id
        lateinit var saved: RssSubscription
        mutate(requireSaved = true) { current ->
            saved = buildRssSubscription(parsed, current.rssSubscriptions.firstOrNull(::matches), nowMs)
            val updatedList = listOf(saved) + current.rssSubscriptions.filterNot(::matches)
            val nextSettings = if (groupTag.isNotBlank()) {
                val old = current.showSettings[saved.show.id] ?: ShowSettings(saved.show.id)
                val nextTags = (old.tags + groupTag.trim()).distinct()
                current.showSettings + (saved.show.id to old.copy(tags = nextTags))
            } else {
                current.showSettings
            }
            current.copy(rssSubscriptions = updatedList, showSettings = nextSettings)
        }
        return saved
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
        mutate { current ->
            current.copy(
                rssSubscriptions = current.rssSubscriptions.filterNot { it.show.id == showId }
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
        mutate { current ->
            current.copy(
                rssSubscriptions = current.rssSubscriptions.filterNot { it.show.id == showId },
                localFollowedShows = current.localFollowedShows.filterNot { it.id == showId }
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
        mutate { current ->
            val entry = PlaybackHistoryEntry(episode, playedAtMs)
            val next = (listOf(entry) + current.playbackHistory.filterNot { it.episode.id == episode.id })
                .take(MAX_HISTORY_ITEMS)
            current.copy(playbackHistory = next)
        }
    }

    fun clearPlaybackHistory() {
        mutate { current -> current.copy(playbackHistory = emptyList()) }
    }

    fun updateShowSettings(showId: String, transform: (ShowSettings) -> ShowSettings) {
        mutate { current ->
            val old = current.showSettings[showId] ?: ShowSettings(showId)
            val updated = transform(old).copy(
                showId = showId,
                tags = transform(old).tags.map(String::trim).filter(String::isNotBlank).distinct(),
                skipIntroSeconds = transform(old).skipIntroSeconds.coerceIn(0, 600),
                skipEndingSeconds = transform(old).skipEndingSeconds.coerceIn(0, 600)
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
        val entries = mutableListOf<OpmlEntry>()
        snapshot.rssSubscriptions.forEach { sub ->
            val group = snapshot.showSettings[sub.show.id]?.tags?.firstOrNull().orEmpty()
            entries += OpmlEntry(
                title = sub.show.title,
                xmlUrl = sub.feedUrl,
                htmlUrl = sub.show.url,
                group = group
            )
        }
        (snapshot.localFollowedShows + extraAppleShows).forEach { show ->
            if (show.feedUrl.isNotBlank()) {
                val group = snapshot.showSettings[show.id]?.tags?.firstOrNull().orEmpty()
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

    private fun mutate(requireSaved: Boolean = false, transform: (LocalLibrarySnapshot) -> LocalLibrarySnapshot) {
        synchronized(lock) {
            val next = transform(snapshot)
            runCatching { persistence.save(next, requireSaved) }.onFailure { if (requireSaved) throw it }
            snapshot = next
            _revision.value += 1
        }
    }

    companion object {
        private const val MAX_HISTORY_ITEMS = 200
        private const val MAX_SEARCH_HISTORY = 12
    }
}

private class AtomicLibraryPersistence(private val storeFile: File) : LocalLibraryPersistence {
    override fun load(): LocalLibrarySnapshot = runCatching {
        val json = AtomicFile(storeFile).openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
        LocalLibraryCodec.decode(JSONObject(json))
    }.getOrDefault(LocalLibrarySnapshot())

    override fun save(data: LocalLibrarySnapshot, requireVerified: Boolean) {
        val bytes = LocalLibraryCodec.encode(data).toString().toByteArray(Charsets.UTF_8)
        val atomic = AtomicFile(storeFile)
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            // AtomicFile.finishWrite may only log sync/rename failures. For operations
            // that promise a durable change, surface a sync exception before committing.
            if (requireVerified) stream.fd.sync()
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
        // Read after finishWrite, never during a write. A successful return alone
        // does not prove that AtomicFile actually replaced its previous base file.
        if (requireVerified && !atomic.openRead().use { it.readBytes() }.contentEquals(bytes)) {
            throw IOException("Unable to verify saved local library")
        }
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

    private fun encodeSubscription(sub: RssSubscription): JSONObject = JSONObject()
        .put("feedUrl", sub.feedUrl)
        .put("show", encodePodcastItem(sub.show))
        .put("episodes", JSONArray().apply { sub.episodes.forEach { put(encodePodcastItem(it)) } })
        .put("chapters", JSONObject().apply {
            sub.chaptersByEpisodeId.forEach { (epId, list) ->
                put(epId, JSONArray().apply {
                    list.forEach { ch ->
                        put(JSONObject().put("startMs", ch.startMs).put("title", ch.title).put("url", ch.url).put("imageUrl", ch.imageUrl))
                    }
                })
            }
        })
        .put("subscribedAtMs", sub.subscribedAtMs)
        .put("lastRefreshedMs", sub.lastRefreshedMs)
        .put("lastError", sub.lastError)

    private fun decodeSubscription(obj: JSONObject): RssSubscription? = runCatching {
        val show = decodePodcastItem(obj.getJSONObject("show")) ?: return null
        val episodes = obj.optJSONArray("episodes")?.items()?.mapNotNull { decodePodcastItem(it) }.orEmpty()
        val chaptersObj = obj.optJSONObject("chapters")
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
