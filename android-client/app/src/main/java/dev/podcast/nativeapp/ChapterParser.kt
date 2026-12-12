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
    private val breaks = Regex("""(?i)<(?:br\s*/?|/?(?:p|div|li|h[1-6]|tr)\b[^>]*)>""")
    private val tags = Regex("""</?[a-zA-Z][^>]*>""")
    private val entities = Regex("""&(?:#(x[\da-fA-F]+|\d+)|amp|lt|gt|quot|apos|nbsp|ndash|mdash);""")
    private val extraLines = Regex("""\n{3,}""")
    private val timestamp = Regex("""(?<!\d)(?<!\d[:：])(?:\d{1,2}[:：]\d{1,2}[:：]\d{2}|\d{1,2}[:：]\d{2}(?!\d|[:：]\d))""")
    private val heading = Regex("""(?:时间轴|时间线|时间戳|收听地图|收听提示|章节|你将听到|本期内容包括|本期剧透|时间节点|[Tt]ime[lL]ine)[^\p{L}\d]*$""")
    private val marker = Regex("""^[\s•·*➤\-–—|【\[(（「]*$""")
    private val rangeSeparator = Regex("""^[-–—~～至]+$""")
    private val endCredits = Regex("""(?:欢迎关注[：:]|\.{3}去小宇宙查看|在小宇宙查看该单集文稿).*$""")
    private val titlePrefix = Regex("""^[\s\])】）」\-–—|｜·:：、]+""")

    /** Preserve plain-text line breaks as well as RSS HTML paragraphs. */
    fun plainNotes(description: String): String = description
        .replace(breaks, "\n")
        .replace(tags, "")
        .replace(entities) { entity ->
            when (entity.value) {
                "&amp;" -> "&"
                "&lt;" -> "<"
                "&gt;" -> ">"
                "&quot;" -> "\""
                "&apos;" -> "'"
                "&nbsp;" -> " "
                "&ndash;" -> "–"
                "&mdash;" -> "—"
                else -> {
                    val number = entity.groupValues[1]
                    val code = if (number.startsWith('x')) number.drop(1).toIntOrNull(16) else number.toIntOrNull()
                    code?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: entity.value
                }
            }
        }
        .replace('\u00a0', ' ').replace('\u3000', ' ').replace("\u200b", "")
        .lines().joinToString("\n") { it.trim() }.replace(extraLines, "\n\n").trim()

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
        }.sortedBy { it.startMs }.distinctBy { it.startMs }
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
        }.sortedBy { it.startMs }.distinctBy { it.startMs }
    }.getOrDefault(emptyList())

    fun parseShownotesChapters(description: String, episodeDurationMs: Long = 0L): List<EpisodeChapter> {
        val found = mutableListOf<EpisodeChapter>()
        for (line in plainNotes(description).lineSequence()) {
            val marks = timestamp.findAll(line).toList()
            if (marks.isEmpty()) continue
            val prefix = line.substring(0, marks.first().range.first)
            // Some publishers put the timestamp after the title, e.g. "Interview (03:20)".
            val suffixTime = marks.size == 1 && (prefix.endsWith('(') || prefix.endsWith('（')) &&
                line.substring(marks.first().range.last + 1).trim() in setOf(")", "）", "\")", "”）")
            if (!suffixTime && !marker.matches(prefix) && !heading.containsMatchIn(prefix) && marks.size < 3) continue

            var i = 0
            while (i < marks.size) {
                val mark = marks[i++]
                var titleStart = mark.range.last + 1
                // Treat "02:10 – 04:30 Topic" as a single entry.
                if (i < marks.size && rangeSeparator.matches(line.substring(titleStart, marks[i].range.first).trim())) {
                    titleStart = marks[i++].range.last + 1
                }
                val start = parseChapterTimeMs(mark.value) ?: continue
                val titleEnd = marks.getOrNull(i)?.range?.first ?: line.length
                val raw = if (suffixTime) prefix.dropLast(1) else line.substring(titleStart, titleEnd)
                val title = raw.replace(endCredits, "")
                    .replace(titlePrefix, "").trimEnd(' ', '[', '【', '(', '（').trim()
                if (title.isNotBlank()) found += EpisodeChapter(start, title.take(240))
            }
        }
        val distinct = found.distinctBy { it.startMs }.sortedBy { it.startMs }
        return if (distinct.size >= 2) playableChapters(distinct, episodeDurationMs) else emptyList()
    }

    internal fun playableChapters(chapters: List<EpisodeChapter>, durationMs: Long): List<EpisodeChapter> =
        chapters.filter { it.startMs >= 0 && (durationMs <= 0 || it.startMs < durationMs) }

    internal fun quickSeekPoints(durationMs: Long): List<Long> {
        val minute = 60_000L
        if (durationMs < minute) return emptyList()
        val interval = when {
            durationMs <= 5 * minute -> 30_000L
            durationMs <= 15 * minute -> minute
            durationMs <= 45 * minute -> 2 * minute
            else -> 5 * minute
        }
        return (0L until durationMs step maxOf(interval, durationMs / 120)).toList()
    }

    internal fun timestampRanges(plain: String, episodeDurationMs: Long): Sequence<Pair<IntRange, Long>> =
        timestamp.findAll(plain).mapNotNull { match ->
            val ms = parseChapterTimeMs(match.value) ?: return@mapNotNull null
            if (episodeDurationMs > 0L && ms >= episodeDurationMs) return@mapNotNull null
            match.range to ms
        }

    fun extractAllTimestamps(description: String, episodeDurationMs: Long = 0L): List<Pair<String, Long>> {
        val plain = plainNotes(description)
        return timestampRanges(plain, episodeDurationMs).map { (range, ms) -> plain.substring(range) to ms }
            .distinctBy { it.second }.toList()
    }

    fun parseChapterTimeMs(raw: String): Long? {
        val cleaned = raw.trim().replace('：', ':')
        if (cleaned.isBlank()) return null
        val parts = cleaned.split(':')
        if (parts.size !in 2..3) return null
        val values = parts.map { it.trim().toDoubleOrNull() ?: return null }
        if (values.any { !it.isFinite() || it < 0 }) return null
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
        val localChapters = localStore.chaptersForEpisode(item.id)
        if (localChapters.isNotEmpty()) {
            return@withContext ChapterParser.playableChapters(localChapters, item.duration)
        }

        if (item.chaptersUrl.startsWith("https://", ignoreCase = true)) {
            synchronized(cache) { cache[item.chaptersUrl] }?.let {
                return@withContext ChapterParser.playableChapters(it, item.duration)
            }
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
                synchronized(cache) { cache[item.chaptersUrl] = fetched }
                return@withContext ChapterParser.playableChapters(fetched, item.duration)
            }
        }

        ChapterParser.parseShownotesChapters(item.description, item.duration)
    }
}
