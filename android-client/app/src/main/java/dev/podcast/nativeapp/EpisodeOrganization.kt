package dev.podcast.nativeapp

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class EpisodeSortOrder(val labelKey: String) {
    NEWEST("最新发布"),
    OLDEST("最早发布"),
    SHORTEST("时长最短"),
    LONGEST("时长最长");

    companion object {
        fun fromStored(raw: String?): EpisodeSortOrder =
            entries.firstOrNull { it.name == raw } ?: NEWEST
    }
}

enum class EpisodeFilterMode(val labelKey: String) {
    ALL("全部"),
    UNPLAYED("未播放"),
    IN_PROGRESS("播放中"),
    DOWNLOADED("已下载"),
    SAVED("已保存");

    companion object {
        fun fromStored(raw: String?): EpisodeFilterMode =
            entries.firstOrNull { it.name == raw } ?: ALL
    }
}

enum class ShowSortOrder(val labelKey: String) {
    RECENT_ADDED("最近添加"),
    LATEST_EPISODE("最近更新"),
    UNPLAYED_DESC("未播最多"),
    TITLE_AZ("名称排序");

    companion object {
        fun fromStored(raw: String?): ShowSortOrder =
            entries.firstOrNull { it.name == raw } ?: RECENT_ADDED
    }
}

enum class ShowFilterMode(val labelKey: String) {
    ALL("全部"),
    UNPLAYED("有未播"),
    RSS_ONLY("RSS 订阅"),
    APPLE_ONLY("Apple 关注");

    companion object {
        fun fromStored(raw: String?): ShowFilterMode =
            entries.firstOrNull { it.name == raw } ?: ALL
    }
}

enum class DownloadFilterMode(val labelKey: String) {
    ALL("全部"),
    ACTIVE("下载中"),
    COMPLETED("已完成"),
    FAILED("失败")
}

internal fun filterAndSortEpisodes(
    episodes: List<PodcastItem>,
    filter: EpisodeFilterMode,
    sort: EpisodeSortOrder,
    searchQuery: String = "",
    progressById: Map<String, EpisodeProgressSnapshot> = emptyMap(),
    downloadedIds: Set<String> = emptySet(),
    savedIds: Set<String> = emptySet()
): List<PodcastItem> {
    val query = searchQuery.trim().lowercase(Locale.ROOT)
    val filtered = episodes.filter { ep ->
        if (query.isNotEmpty()) {
            val match = ep.title.lowercase(Locale.ROOT).contains(query) ||
                ep.author.lowercase(Locale.ROOT).contains(query) ||
                ep.description.lowercase(Locale.ROOT).contains(query)
            if (!match) return@filter false
        }
        val prog = progressById[ep.id]
        when (filter) {
            EpisodeFilterMode.ALL -> true
            EpisodeFilterMode.UNPLAYED -> prog?.completed != true
            EpisodeFilterMode.IN_PROGRESS -> prog != null && !prog.completed && prog.positionMs > 0L
            EpisodeFilterMode.DOWNLOADED -> ep.id in downloadedIds
            EpisodeFilterMode.SAVED -> ep.id in savedIds
        }
    }
    return when (sort) {
        EpisodeSortOrder.NEWEST -> filtered.sortedWith(
            compareByDescending<PodcastItem> { it.pubDateMs }
        )
        EpisodeSortOrder.OLDEST -> filtered.sortedWith(
            compareBy<PodcastItem> { if (it.pubDateMs > 0L) it.pubDateMs else Long.MAX_VALUE }
        )
        EpisodeSortOrder.SHORTEST -> filtered.sortedWith(
            compareBy<PodcastItem> { if (it.duration > 0L) it.duration else Long.MAX_VALUE }
        )
        EpisodeSortOrder.LONGEST -> filtered.sortedWith(
            compareByDescending<PodcastItem> { it.duration }
        )
    }
}

internal fun filterAndSortShows(
    shows: List<PodcastItem>,
    filter: ShowFilterMode,
    sort: ShowSortOrder,
    selectedTag: String = "",
    tagsByShowId: Map<String, List<String>> = emptyMap(),
    unplayedCountByShowId: Map<String, Int> = emptyMap(),
    latestEpisodeMsByShowId: Map<String, Long> = emptyMap()
): List<PodcastItem> {
    val normalizedTag = selectedTag.trim()
    val filtered = shows.filter { show ->
        if (normalizedTag.isNotEmpty()) {
            val tags = tagsByShowId[show.id].orEmpty()
            if (normalizedTag !in tags) return@filter false
        }
        when (filter) {
            ShowFilterMode.ALL -> true
            ShowFilterMode.UNPLAYED -> (unplayedCountByShowId[show.id] ?: 0) > 0
            ShowFilterMode.RSS_ONLY -> show.id.startsWith("rss_")
            ShowFilterMode.APPLE_ONLY -> isAppleCatalogId(show.id)
        }
    }
    return when (sort) {
        ShowSortOrder.RECENT_ADDED -> filtered
        ShowSortOrder.LATEST_EPISODE -> filtered.sortedByDescending {
            latestEpisodeMsByShowId[it.id] ?: it.pubDateMs
        }
        ShowSortOrder.UNPLAYED_DESC -> filtered.sortedWith(
            compareByDescending<PodcastItem> { unplayedCountByShowId[it.id] ?: 0 }
                .thenByDescending { latestEpisodeMsByShowId[it.id] ?: it.pubDateMs }
        )
        ShowSortOrder.TITLE_AZ -> filtered.sortedBy { it.title.lowercase(Locale.ROOT) }
    }
}

internal fun formatEpisodeDate(pubDateMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (pubDateMs <= 0L) return ""
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(pubDateMs).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return if (date.year == today.year) {
        date.format(DateTimeFormatter.ofPattern("MM-dd", Locale.US))
    } else {
        date.format(DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US))
    }
}

internal fun formatDurationShort(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalMinutes = ((durationMs + 30_000L) / 60_000L).coerceAtLeast(1L)
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
        hours > 0L -> "${hours}h"
        else -> "${minutes}m"
    }
}

internal fun episodePlaybackFraction(durationMs: Long, progress: EpisodeProgressSnapshot?): Float {
    if (progress == null) return 0f
    if (progress.completed) return 1f
    if (durationMs <= 0L || progress.positionMs <= 0L) return 0f
    return (progress.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}

internal fun remainingQueueDurationMs(
    durationsMs: List<Long>,
    currentIndex: Int,
    currentPositionMs: Long,
    speed: Float
): Long {
    if (durationsMs.isEmpty()) return 0L
    val safeSpeed = speed.coerceIn(PlaybackPreferences.MIN_SPEED, PlaybackPreferences.MAX_SPEED)
    val start = currentIndex.coerceIn(0, durationsMs.lastIndex)
    var rawTotal = 0L
    for (i in start until durationsMs.size) {
        val d = durationsMs[i].coerceAtLeast(0L)
        rawTotal += if (i == start) (d - currentPositionMs.coerceAtLeast(0L)).coerceAtLeast(0L) else d
    }
    return (rawTotal / safeSpeed).toLong().coerceAtLeast(0L)
}
