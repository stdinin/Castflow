package dev.podcast.nativeapp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.w3c.dom.Element

data class EpisodeChapter(
    val startMs: Long,
    val title: String,
    val url: String = "",
    val imageUrl: String = ""
)

object ChapterParser {
    private val htmlTagRegex = Regex("<[^>]*>")
    private val lineTimestampRegex = Regex(
        """^\s*[\[\(]?((?:\d{1,2}:)?\d{1,2}:\d{2})[\]\)]?\s*(?:[-–—|·:]\s*|\s+)(.+?)\s*$"""
    )
    private val inlineTimestampRegex = Regex(
        """(?<![:\d])((?:\d{1,2}:)?\d{1,2}:\d{2})(?![:\d])"""
    )

    fun extractPodloveChapters(itemElement: Element): List<EpisodeChapter> {
        val nodes = itemElement.getElementsByTagNameNS("*", "chapter")
        if (nodes.length == 0) return emptyList()
        return (0 until nodes.length).mapNotNull { index ->
            val el = nodes.item(index) as? Element ?: return@mapNotNull null
            val startMs = parseChapterTimeMs(el.getAttribute("start")) ?: return@mapNotNull null
            val title = el.getAttribute("title").trim()
            if (title.isBlank()) return@mapNotNull null
            EpisodeChapter(
                startMs = startMs,
                title = title,
                url = el.getAttribute("href").trim(),
                imageUrl = el.getAttribute("image").trim()
            )
        }.sortedBy { it.startMs }.distinctBy { it.startMs to it.title }
    }

    fun parsePodcastIndexJson(json: String): List<EpisodeChapter> = runCatching {
        val chapters = JSONObject(json).optJSONArray("chapters") ?: return emptyList()
        (0 until chapters.length()).mapNotNull { index ->
            val entry = chapters.optJSONObject(index) ?: return@mapNotNull null
            if (entry.optBoolean("toc", true).not()) return@mapNotNull null
            val startSeconds = entry.optDouble("startTime", Double.NaN)
            if (!startSeconds.isFinite() || startSeconds < 0.0) return@mapNotNull null
            val title = entry.optString("title").trim()
            if (title.isBlank()) return@mapNotNull null
            EpisodeChapter(
                startMs = (startSeconds * 1_000.0).toLong().coerceAtLeast(0L),
                title = title,
                url = entry.optString("url").trim(),
                imageUrl = entry.optString("img").trim()
            )
        }.sortedBy { it.startMs }.distinctBy { it.startMs to it.title }
    }.getOrDefault(emptyList())

    fun parseShownotesChapters(description: String, episodeDurationMs: Long = 0L): List<EpisodeChapter> {
        if (description.isBlank()) return emptyList()
        val plain = description
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</(?:p|div|li|h[1-6])>"), "\n")
            .replace(htmlTagRegex, "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
        val found = mutableListOf<EpisodeChapter>()
        plain.lineSequence().forEach { line ->
            val match = lineTimestampRegex.matchEntire(line) ?: return@forEach
            val startMs = parseChapterTimeMs(match.groupValues[1]) ?: return@forEach
            if (episodeDurationMs > 0L && startMs >= episodeDurationMs) return@forEach
            val title = match.groupValues[2].trim().take(160)
            if (title.isNotBlank()) {
                found += EpisodeChapter(startMs = startMs, title = title)
            }
        }
        val distinct = found.sortedBy { it.startMs }.distinctBy { it.startMs }
        return if (distinct.size >= 2) distinct else emptyList()
    }

    fun extractAllTimestamps(description: String, episodeDurationMs: Long = 0L): List<Pair<String, Long>> {
        if (description.isBlank()) return emptyList()
        val plain = description.replace(htmlTagRegex, " ")
        return inlineTimestampRegex.findAll(plain).mapNotNull { match ->
            val label = match.groupValues[1]
            val ms = parseChapterTimeMs(label) ?: return@mapNotNull null
            if (episodeDurationMs > 0L && ms >= episodeDurationMs) return@mapNotNull null
            label to ms
        }.distinctBy { it.second }.toList()
    }

    fun parseChapterTimeMs(raw: String): Long? {
        val cleaned = raw.trim()
        if (cleaned.isBlank()) return null
        val parts = cleaned.split(':')
        if (parts.size !in 2..3) return null
        val values = parts.map { it.trim().toDoubleOrNull() ?: return null }
        val seconds = if (values.size == 2) {
            if (values[1] >= 60.0) return null
            values[0] * 60.0 + values[1]
        } else {
            if (values[1] >= 60.0 || values[2] >= 60.0) return null
            values[0] * 3600.0 + values[1] * 60.0 + values[2]
        }
        return (seconds * 1_000.0).toLong().coerceAtLeast(0L)
    }

    fun currentChapterIndex(chapters: List<EpisodeChapter>, positionMs: Long): Int {
        if (chapters.isEmpty() || positionMs < 0L) return -1
        var low = 0
        var high = chapters.lastIndex
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (chapters[mid].startMs <= positionMs) {
                found = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return found
    }

    fun chapterDurationMs(chapters: List<EpisodeChapter>, index: Int, episodeDurationMs: Long): Long {
        if (index !in chapters.indices) return 0L
        val start = chapters[index].startMs
        val end = chapters.getOrNull(index + 1)?.startMs ?: episodeDurationMs
        return (end - start).coerceAtLeast(0L)
    }
}

class ChapterRepository(private val localStore: LocalPodcastStore) {
    private val cache = object : LinkedHashMap<String, List<EpisodeChapter>>(24, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<EpisodeChapter>>?) = size > 24
    }

    suspend fun loadChapters(item: PodcastItem): List<EpisodeChapter> = withContext(Dispatchers.IO) {
        synchronized(cache) { cache[item.id] }?.let { return@withContext it }

        val localChapters = localStore.chaptersForEpisode(item.id)
        if (localChapters.isNotEmpty()) {
            synchronized(cache) { cache[item.id] = localChapters }
            return@withContext localChapters
        }

        if (item.chaptersUrl.startsWith("https://", ignoreCase = true)) {
            val fetched = runCatching {
                val safeUrl = PublicSubtitleHttp.requirePublicHttps(item.chaptersUrl)
                val body = PublicSubtitleHttp.readText(
                    url = safeUrl,
                    maxBytes = 2 * 1024 * 1024,
                    accept = "application/json+chapters, application/json"
                )
                ChapterParser.parsePodcastIndexJson(body)
            }.getOrDefault(emptyList())
            if (fetched.isNotEmpty()) {
                synchronized(cache) { cache[item.id] = fetched }
                return@withContext fetched
            }
        }

        val shownotes = ChapterParser.parseShownotesChapters(item.description, item.duration)
        if (shownotes.isNotEmpty()) {
            synchronized(cache) { cache[item.id] = shownotes }
        }
        shownotes
    }
}
