package dev.podcast.nativeapp

import ai.moonshine.voice.JNI
import android.content.Context
import androidx.core.content.edit
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal object SubtitleLanguages {
    const val English = "en"
    const val German = "de"
    const val Spanish = "es"
    const val Japanese = "ja"
    const val Mandarin = "zh"
    const val Arabic = "ar"
    const val Tagalog = "tl"
    const val Vietnamese = "vi"
    val supported = linkedSetOf(
        English,
        German,
        Spanish,
        Japanese,
        Mandarin,
        Arabic,
        Tagalog,
        Vietnamese
    )

    fun default(): String = if (Locale.getDefault().language == "zh") Mandarin else English

    fun normalize(value: String?): String {
        val parts = value?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT)?.split('-')
            ?: return default()
        val base = parts.firstOrNull().orEmpty()
        if (base == "zh" && parts.getOrNull(1) in setOf("yue", "hak", "nan", "wuu", "gan")) {
            return default()
        }
        val code = when (base) {
            "cmn", "zho", "chi" -> Mandarin
            "fil", "tgl" -> Tagalog
            "ara", "arb" -> Arabic
            "vie" -> Vietnamese
            else -> base
        }
        return code.takeIf { it in supported } ?: default()
    }

    fun displayName(value: String): String = when (normalize(value)) {
        German -> "德语"
        Spanish -> "西班牙语"
        Japanese -> "日语"
        Mandarin -> "普通话"
        Arabic -> "阿拉伯语"
        Tagalog -> "他加禄语"
        Vietnamese -> "越南语"
        else -> "英语"
    }
}

enum class SubtitleModelVariant(val nativeArchitecture: Int, val displayName: String) {
    TinyStreaming(JNI.MOONSHINE_MODEL_ARCH_TINY_STREAMING, "Tiny"),
    SmallStreaming(JNI.MOONSHINE_MODEL_ARCH_SMALL_STREAMING, "Small");

    companion object {
        fun fromStored(value: String?): SubtitleModelVariant? =
            entries.firstOrNull { it.name == value }

        fun supportedFor(language: String): List<SubtitleModelVariant> =
            when (SubtitleLanguages.normalize(language)) {
                SubtitleLanguages.English,
                SubtitleLanguages.German,
                SubtitleLanguages.Spanish,
                SubtitleLanguages.Japanese -> listOf(TinyStreaming, SmallStreaming)
                else -> listOf(TinyStreaming)
            }

        fun defaultFor(language: String): SubtitleModelVariant =
            supportedFor(language).first()
    }
}

class SubtitlePreferences(context: Context) {
    private val prefs = context.getSharedPreferences("subtitle-settings", Context.MODE_PRIVATE)

    var onDeviceEnabled: Boolean
        get() = prefs.getBoolean("onDeviceEnabled", false)
        set(value) = prefs.edit { putBoolean("onDeviceEnabled", value) }

    fun language(): String = SubtitleLanguages.normalize(prefs.getString("modelLanguage", null))
    fun language(value: String) = prefs.edit { putString("modelLanguage", SubtitleLanguages.normalize(value)) }

    fun variant(language: String): SubtitleModelVariant {
        val normalized = SubtitleLanguages.normalize(language)
        val stored = SubtitleModelVariant.fromStored(prefs.getString("modelVariant_$normalized", null))
        return stored?.takeIf { it in SubtitleModelVariant.supportedFor(normalized) }
            ?: SubtitleModelVariant.defaultFor(normalized)
    }

    fun variant(language: String, variant: SubtitleModelVariant) {
        val normalized = SubtitleLanguages.normalize(language)
        require(variant in SubtitleModelVariant.supportedFor(normalized))
        prefs.edit { putString("modelVariant_$normalized", variant.name) }
    }
}

internal class NativeTranscriptUnavailable : Exception("此单集未提供原生字幕")

internal fun mergeEpisodeMetadata(item: PodcastItem, details: PodcastItem): PodcastItem = item.copy(
    type = details.type.ifBlank { item.type },
    title = details.title.ifBlank { item.title },
    author = details.author.ifBlank { item.author },
    artwork = details.artwork.ifBlank { item.artwork },
    audio = details.audio.ifBlank { item.audio },
    description = details.description.ifBlank { item.description },
    duration = details.duration.takeIf { it > 0L } ?: item.duration,
    url = details.url.ifBlank { item.url },
    showId = details.showId.ifBlank { item.showId },
    feedUrl = details.feedUrl.ifBlank { item.feedUrl },
    guid = details.guid.ifBlank { item.guid }
)

class PodcastSubtitleRepository(
    private val context: Context,
    private val api: Api,
    private val preferences: SubtitlePreferences
) {
    private val cache = SubtitleCache(context, "native")
    private val memory = object : LinkedHashMap<String, EpisodeSubtitle>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, EpisodeSubtitle>?) = size > 8
    }
    private val feedMemory = object : LinkedHashMap<String, PodcastFeedTranscripts>(4, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PodcastFeedTranscripts>?) = size > 4
    }

    suspend fun loadNative(item: PodcastItem): EpisodeSubtitle? = withContext(Dispatchers.IO) {
        val enriched = if (item.feedUrl.isBlank() && isAppleCatalogId(item.id)) runCatching { api.episode(item.id) }.getOrNull()?.let {
            mergeEpisodeMetadata(item, it)
        } ?: item else item
        if (enriched.feedUrl.isBlank()) throw NativeTranscriptUnavailable()
        val feedUrl = PublicSubtitleHttp.requirePublicHttps(enriched.feedUrl)
        val feed = synchronized(feedMemory) { feedMemory[feedUrl] } ?: run {
            val body = PublicSubtitleHttp.readText(
                feedUrl,
                maxBytes = 12 * 1024 * 1024,
                accept = "application/rss+xml, application/atom+xml, application/xml, text/xml"
            )
            PodcastTranscriptParser.extractFeedTranscripts(body).also { parsed ->
                synchronized(feedMemory) { feedMemory[feedUrl] = parsed }
            }
        }
        val episode = PodcastTranscriptParser.findEpisode(
            feed,
            EpisodeTranscriptKeys(enriched.audio, enriched.guid, enriched.title)
        ) ?: throw NativeTranscriptUnavailable()
        val ref = PodcastTranscriptParser.bestSyncedRef(episode.transcripts, preferences.language())
            ?: throw NativeTranscriptUnavailable()
        val language = ref.language
            ?: episode.transcripts.firstNotNullOfOrNull { it.language }
            ?: feed.channelLanguage
            ?: preferences.language()
        val cacheKey = "${feedUrl}\u0000${enriched.audio}\u0000${ref.url}"
        synchronized(memory) { memory[cacheKey] }?.let { return@withContext it }
        cache.read(cacheKey)?.let {
            synchronized(memory) { memory[cacheKey] = it }
            return@withContext it
        }
        val transcriptUrl = PublicSubtitleHttp.requirePublicHttps(ref.url)
        val content = PublicSubtitleHttp.readText(
            transcriptUrl,
            maxBytes = 3 * 1024 * 1024,
            accept = "text/vtt, application/x-subrip, application/json, application/ttml+xml, application/xml, text/xml"
        )
        val cues = PodcastTranscriptParser.parseTranscript(content, ref.type)
            ?: throw NativeTranscriptUnavailable()
        val subtitle = EpisodeSubtitle(SubtitleSource.Native, language, cues.distinct().sortedBy { it.startMs })
        if (subtitle.cues.isNotEmpty()) {
            synchronized(memory) { memory[cacheKey] = subtitle }
            cache.write(cacheKey, subtitle)
        }
        subtitle.takeIf { it.cues.isNotEmpty() }
    }
}

internal class SubtitleCache(context: Context, source: String) {
    private val directory = File(context.filesDir, "subtitles/$source").apply { mkdirs() }

    fun read(key: String): EpisodeSubtitle? = runCatching {
        val file = file(key)
        if (!file.isFile || file.length() > 4 * 1024 * 1024) return null
        val root = JSONObject(file.readText())
        val language = root.optString("language", SubtitleLanguages.English)
        val source = if (root.optString("source") == SubtitleSource.OnDevice.name) {
            SubtitleSource.OnDevice
        } else {
            SubtitleSource.Native
        }
        val cues = root.optJSONArray("cues")?.items()?.mapNotNull { cue ->
            val text = cue.optString("text").trim()
            val start = cue.optLong("start", -1)
            val end = cue.optLong("end", -1)
            if (text.isBlank() || start < 0 || end < start) null else SubtitleCue(start, end, text)
        }.orEmpty()
        EpisodeSubtitle(
            source,
            language,
            cues,
            root.optBoolean("complete", true),
            root.optLong("coverageStart", 0L).coerceAtLeast(0L)
        )
    }.getOrNull()?.takeIf { it.cues.isNotEmpty() }

    fun write(key: String, subtitle: EpisodeSubtitle) {
        if (subtitle.cues.isEmpty()) return
        runCatching {
            val root = JSONObject()
                .put("source", subtitle.source.name)
                .put("language", subtitle.language)
                .put("complete", subtitle.complete)
                .put("coverageStart", subtitle.coverageStartMs.coerceAtLeast(0L))
                .put("cues", JSONArray().apply {
                    subtitle.cues.forEach { cue ->
                        put(JSONObject().put("start", cue.startMs).put("end", cue.endMs).put("text", cue.text))
                    }
                })
            val bytes = root.toString().toByteArray()
            if (bytes.size > 4 * 1024 * 1024) return
            val target = file(key)
            val part = File(target.parentFile, target.name + ".part")
            part.writeBytes(bytes)
            if (!part.renameTo(target)) {
                target.delete()
                check(part.renameTo(target))
            }
            directory.listFiles()?.filter { it.isFile && it.extension == "json" }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(30)
                ?.forEach { it.delete() }
        }
    }

    private fun file(key: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(directory, "$digest.json")
    }
}

internal object PublicSubtitleHttp {
    private const val userAgent = "Castflow/${BuildConfig.VERSION_NAME} (Android podcast client)"
    private const val maxRedirects = 5
    private val ipv4Pattern = Regex("""\d{1,3}(?:\.\d{1,3}){3}""")

    fun readText(url: String, maxBytes: Int, accept: String): String {
        val connection = open(url, accept)
        try {
            val code = connection.responseCode
            check(code in 200..299) { "原生字幕请求失败（$code）" }
            val input = connection.inputStream
            val charset = connection.contentType
                ?.substringAfter("charset=", "utf-8")
                ?.substringBefore(';')
                ?.trim()
                ?.ifBlank { "utf-8" }
                ?: "utf-8"
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            input.use {
                while (true) {
                    val count = it.read(buffer)
                    if (count < 0) break
                    total += count
                    check(total <= maxBytes) { "原生字幕文件过大" }
                    output.write(buffer, 0, count)
                }
            }
            return output.toByteArray().toString(
                charset = runCatching { java.nio.charset.Charset.forName(charset) }.getOrDefault(Charsets.UTF_8)
            )
        } finally {
            connection.disconnect()
        }
    }

    internal fun open(url: String, accept: String? = null): HttpURLConnection {
        var current = requirePublicHttps(url)
        repeat(maxRedirects + 1) { redirect ->
            val connection = URI(current).toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", userAgent)
            accept?.let { connection.setRequestProperty("Accept", it) }
            val code = connection.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                check(!location.isNullOrBlank() && redirect < maxRedirects) { "原生字幕重定向过多" }
                current = requirePublicHttps(URI(current).resolve(location).toString())
                return@repeat
            }
            return connection
        }
        error("原生字幕重定向过多")
    }

    fun requirePublicHttps(value: String): String {
        val uri = runCatching { URI(value.trim()) }.getOrNull()
            ?: throw IllegalArgumentException("原生字幕地址无效")
        require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()) { "原生字幕地址不安全" }
        val host = uri.host.lowercase(Locale.ROOT)
        require(host != "localhost" && !host.endsWith(".local")) { "原生字幕地址不安全" }
        require(!host.matches(ipv4Pattern)) { "原生字幕地址不安全" }
        require(':' !in host) { "原生字幕地址不安全" }
        return uri.toASCIIString()
    }
}
