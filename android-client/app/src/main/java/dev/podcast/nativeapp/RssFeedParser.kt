package dev.podcast.nativeapp

import java.io.StringReader
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

data class ParsedRssFeed(
    val feedUrl: String,
    val show: PodcastItem,
    val episodes: List<PodcastItem>,
    val chaptersByEpisodeId: Map<String, List<EpisodeChapter>> = emptyMap(),
    val language: String = "",
    val redirectUrl: String? = null
)

object RssFeedParser {
    private val whitespaceRegex = Regex("\\s+")
    private val timeFractionRegex = Regex("""(\d+(?:\.\d+)?)""")

    fun showIdForUrl(feedUrl: String): String =
        "rss_" + sha256Hex(canonicalFeedUrl(feedUrl)).take(16)

    fun episodeIdFor(showId: String, guid: String, audioUrl: String, title: String): String {
        val anchor = guid.trim().ifBlank { audioUrl.trim() }.ifBlank { title.trim() }
        return "rssep_" + sha256Hex("$showId\u0000$anchor").take(16)
    }

    fun canonicalFeedUrl(url: String): String = runCatching {
        val uri = URI(url.trim())
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        val port = if (uri.port > 0 && !((scheme == "https" && uri.port == 443) || (scheme == "http" && uri.port == 80))) {
            ":${uri.port}"
        } else {
            ""
        }
        val path = uri.rawPath.orEmpty().trimEnd('/')
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        if (scheme.isNotBlank() && host.isNotBlank()) "$scheme://$host$port$path$query" else url.trim()
    }.getOrDefault(url.trim())

    fun parse(xml: String, feedUrl: String): ParsedRssFeed {
        val trimmed = xml.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        require(trimmed.isNotBlank()) { "订阅源内容为空" }
        val document = parseXml(trimmed)
        val root = document.documentElement ?: error("无法解析订阅源格式")
        val rootName = localName(root)
        return when {
            rootName.equals("feed", ignoreCase = true) -> parseAtom(root, feedUrl)
            rootName.equals("rss", ignoreCase = true) || rootName.equals("rdf", ignoreCase = true) ->
                parseRss(root, feedUrl)
            else -> {
                val channel = firstDescendant(root, "channel")
                if (channel != null) parseRssChannel(channel, feedUrl) else error("不支持的订阅源格式")
            }
        }
    }

    private fun parseRss(root: Element, feedUrl: String): ParsedRssFeed {
        val channel = firstDirectChild(root, "channel")
            ?: firstDescendant(root, "channel")
            ?: error("订阅源缺少频道信息")
        return parseRssChannel(channel, feedUrl)
    }

    private fun parseRssChannel(channel: Element, feedUrl: String): ParsedRssFeed {
        val normalizedFeedUrl = feedUrl.trim()
        val showId = showIdForUrl(normalizedFeedUrl)
        val title = firstDirectChildText(channel, "title")
            ?.let(::cleanPlainText)
            ?.ifBlank { null }
            ?: hostFallbackTitle(normalizedFeedUrl)
        val author = firstDirectChildText(channel, "author", namespaceHint = "itunes")
            ?: firstDirectChildText(channel, "creator")
            ?: firstDirectChildText(channel, "managingEditor")
            ?: ""
        val description = firstDirectChildText(channel, "summary", namespaceHint = "itunes")
            ?: firstDirectChildText(channel, "description")
            ?: firstDirectChildText(channel, "subtitle", namespaceHint = "itunes")
            ?: ""
        val artwork = extractRssImage(channel)
        val link = firstDirectChildText(channel, "link").orEmpty()
        val language = firstDirectChildText(channel, "language").orEmpty()
        val redirectUrl = firstDirectChildText(channel, "new-feed-url", namespaceHint = "itunes")
            ?.trim()
            ?.takeIf { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }

        val chaptersMap = linkedMapOf<String, List<EpisodeChapter>>()
        val itemNodes = directChildren(channel, "item")
        val episodes = itemNodes.mapIndexedNotNull { index, item ->
            val epTitle = firstDirectChildText(item, "title")?.let(::cleanPlainText).orEmpty()
            val enclosure = firstDirectChild(item, "enclosure")
            val mediaContent = directChildren(item, "content").firstOrNull {
                val medium = it.getAttribute("medium")
                val type = it.getAttribute("type")
                medium.equals("audio", true) || type.startsWith("audio/", true) || it.getAttribute("url").isNotBlank()
            }
            val audioUrl = enclosure?.getAttribute("url")?.trim()?.takeIf(String::isNotEmpty)
                ?: mediaContent?.getAttribute("url")?.trim()?.takeIf(String::isNotEmpty)
                ?: ""
            if (epTitle.isBlank() && audioUrl.isBlank()) return@mapIndexedNotNull null
            val guid = firstDirectChildText(item, "guid").orEmpty()
            val epLink = firstDirectChildText(item, "link").orEmpty()
            val epAuthor = firstDirectChildText(item, "author", namespaceHint = "itunes")
                ?: firstDirectChildText(item, "creator")
                ?: author
            val epDesc = longestOf(
                firstDirectChildText(item, "encoded"),
                firstDirectChildText(item, "description"),
                firstDirectChildText(item, "summary", namespaceHint = "itunes"),
                firstDirectChildText(item, "subtitle", namespaceHint = "itunes")
            )
            val epArtwork = extractRssImage(item).ifBlank { artwork }
            val durationMs = parseDurationMs(
                firstDirectChildText(item, "duration", namespaceHint = "itunes")
                    ?: mediaContent?.getAttribute("duration")
                    ?: ""
            )
            val pubDateMs = parseRssDateMs(
                firstDirectChildText(item, "pubDate")
                    ?: firstDirectChildText(item, "date")
                    ?: ""
            )
            val fileSize = enclosure?.getAttribute("length")?.trim()?.toLongOrNull()?.coerceAtLeast(0L)
                ?: mediaContent?.getAttribute("fileSize")?.trim()?.toLongOrNull()?.coerceAtLeast(0L)
                ?: 0L
            val chaptersUrl = directChildren(item, "chapters")
                .firstOrNull { it.getAttribute("url").isNotBlank() }
                ?.getAttribute("url")
                ?.trim()
                .orEmpty()
            val episodeId = episodeIdFor(showId, guid, audioUrl, epTitle.ifBlank { "ep-$index" })
            val inlineChapters = ChapterParser.extractPodloveChapters(item)
            if (inlineChapters.isNotEmpty()) {
                chaptersMap[episodeId] = inlineChapters
            }
            PodcastItem(
                id = episodeId,
                type = "podcast-episodes",
                title = epTitle.ifBlank { title },
                author = cleanPlainText(epAuthor).ifBlank { cleanPlainText(title) },
                artwork = epArtwork,
                audio = audioUrl,
                description = epDesc,
                duration = durationMs,
                url = epLink.ifBlank { link },
                showId = showId,
                feedUrl = normalizedFeedUrl,
                guid = guid,
                pubDateMs = pubDateMs,
                chaptersUrl = chaptersUrl,
                fileSizeBytes = fileSize
            )
        }.sortedByDescending { it.pubDateMs }

        val show = PodcastItem(
            id = showId,
            type = "podcasts",
            title = title,
            author = cleanPlainText(author),
            artwork = artwork,
            audio = "",
            description = description,
            duration = 0L,
            url = link.ifBlank { normalizedFeedUrl },
            showId = showId,
            feedUrl = normalizedFeedUrl,
            guid = "",
            pubDateMs = episodes.maxOfOrNull { it.pubDateMs } ?: 0L
        )
        return ParsedRssFeed(
            feedUrl = normalizedFeedUrl,
            show = show,
            episodes = episodes,
            chaptersByEpisodeId = chaptersMap,
            language = language,
            redirectUrl = redirectUrl
        )
    }

    private fun parseAtom(root: Element, feedUrl: String): ParsedRssFeed {
        val normalizedFeedUrl = feedUrl.trim()
        val showId = showIdForUrl(normalizedFeedUrl)
        val title = firstDirectChildText(root, "title")
            ?.let(::cleanPlainText)
            ?.ifBlank { null }
            ?: hostFallbackTitle(normalizedFeedUrl)
        val author = directChildren(root, "author")
            .mapNotNull { firstDirectChildText(it, "name")?.let(::cleanPlainText) }
            .filter(String::isNotBlank)
            .joinToString(", ")
        val description = firstDirectChildText(root, "subtitle").orEmpty()
        val artwork = firstDirectChildText(root, "logo")
            ?: firstDirectChildText(root, "icon")
            ?: extractRssImage(root)
        val link = directChildren(root, "link")
            .firstOrNull { it.getAttribute("rel").let { r -> r.isBlank() || r.equals("alternate", true) } }
            ?.getAttribute("href")
            ?.trim()
            .orEmpty()
        val language = root.getAttribute("xml:lang").orEmpty()

        val chaptersMap = linkedMapOf<String, List<EpisodeChapter>>()
        val episodes = directChildren(root, "entry").mapIndexedNotNull { index, entry ->
            val epTitle = firstDirectChildText(entry, "title")?.let(::cleanPlainText).orEmpty()
            val enclosureLink = directChildren(entry, "link").firstOrNull {
                it.getAttribute("rel").equals("enclosure", ignoreCase = true) && it.getAttribute("href").isNotBlank()
            }
            val mediaContent = directChildren(entry, "content").firstOrNull {
                it.getAttribute("url").isNotBlank()
            }
            val audioUrl = enclosureLink?.getAttribute("href")?.trim()?.takeIf(String::isNotEmpty)
                ?: mediaContent?.getAttribute("url")?.trim()?.takeIf(String::isNotEmpty)
                ?: ""
            if (epTitle.isBlank() && audioUrl.isBlank()) return@mapIndexedNotNull null
            val guid = firstDirectChildText(entry, "id").orEmpty()
            val epLink = directChildren(entry, "link")
                .firstOrNull { it.getAttribute("rel").let { r -> r.isBlank() || r.equals("alternate", true) } }
                ?.getAttribute("href")
                ?.trim()
                .orEmpty()
            val epAuthor = directChildren(entry, "author")
                .mapNotNull { firstDirectChildText(it, "name")?.let(::cleanPlainText) }
                .filter(String::isNotBlank)
                .joinToString(", ")
                .ifBlank { author }
            val epDesc = longestOf(
                firstDirectChildText(entry, "content"),
                firstDirectChildText(entry, "summary")
            )
            val epArtwork = extractRssImage(entry).ifBlank { artwork }
            val durationMs = parseDurationMs(
                firstDirectChildText(entry, "duration", namespaceHint = "itunes")
                    ?: mediaContent?.getAttribute("duration")
                    ?: ""
            )
            val pubDateMs = parseRssDateMs(
                firstDirectChildText(entry, "published")
                    ?: firstDirectChildText(entry, "updated")
                    ?: ""
            )
            val fileSize = enclosureLink?.getAttribute("length")?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val chaptersUrl = directChildren(entry, "chapters")
                .firstOrNull { it.getAttribute("url").isNotBlank() }
                ?.getAttribute("url")
                ?.trim()
                .orEmpty()
            val episodeId = episodeIdFor(showId, guid, audioUrl, epTitle.ifBlank { "entry-$index" })
            val inlineChapters = ChapterParser.extractPodloveChapters(entry)
            if (inlineChapters.isNotEmpty()) {
                chaptersMap[episodeId] = inlineChapters
            }
            PodcastItem(
                id = episodeId,
                type = "podcast-episodes",
                title = epTitle.ifBlank { title },
                author = epAuthor.ifBlank { title },
                artwork = epArtwork,
                audio = audioUrl,
                description = epDesc,
                duration = durationMs,
                url = epLink.ifBlank { link },
                showId = showId,
                feedUrl = normalizedFeedUrl,
                guid = guid,
                pubDateMs = pubDateMs,
                chaptersUrl = chaptersUrl,
                fileSizeBytes = fileSize
            )
        }.sortedByDescending { it.pubDateMs }

        val show = PodcastItem(
            id = showId,
            type = "podcasts",
            title = title,
            author = author,
            artwork = artwork,
            audio = "",
            description = description,
            duration = 0L,
            url = link.ifBlank { normalizedFeedUrl },
            showId = showId,
            feedUrl = normalizedFeedUrl,
            guid = "",
            pubDateMs = episodes.maxOfOrNull { it.pubDateMs } ?: 0L
        )
        return ParsedRssFeed(
            feedUrl = normalizedFeedUrl,
            show = show,
            episodes = episodes,
            chaptersByEpisodeId = chaptersMap,
            language = language
        )
    }

    fun parseDurationMs(raw: String): Long {
        val cleaned = raw.trim()
        if (cleaned.isBlank()) return 0L
        if (':' in cleaned) {
            val parts = cleaned.split(':').map { it.trim() }
            val numbers = parts.map { it.toDoubleOrNull() ?: return 0L }
            val seconds = when (numbers.size) {
                2 -> numbers[0] * 60.0 + numbers[1]
                3 -> numbers[0] * 3600.0 + numbers[1] * 60.0 + numbers[2]
                else -> return 0L
            }
            return (seconds * 1_000.0).toLong().coerceAtLeast(0L)
        }
        val seconds = timeFractionRegex.find(cleaned)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return 0L
        return (seconds * 1_000.0).toLong().coerceAtLeast(0L)
    }

    fun parseRssDateMs(raw: String): Long {
        val cleaned = raw.trim()
        if (cleaned.isBlank()) return 0L
        runCatching { return Instant.parse(cleaned).toEpochMilli() }
        runCatching { return OffsetDateTime.parse(cleaned).toInstant().toEpochMilli() }
        runCatching { return ZonedDateTime.parse(cleaned, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
        val normalized = cleaned
            .replace(Regex("\\s+"), " ")
            .replace("Sept ", "Sep ")
            .replace(Regex("\\bUT\\b"), "GMT")
        for (formatter in fallbackDateFormatters) {
            runCatching { return ZonedDateTime.parse(normalized, formatter).toInstant().toEpochMilli() }
            runCatching { return OffsetDateTime.parse(normalized, formatter).toInstant().toEpochMilli() }
        }
        val withoutWeekday = normalized.substringAfter(", ", normalized)
        if (withoutWeekday != normalized) {
            for (formatter in fallbackDateFormatters) {
                runCatching { return ZonedDateTime.parse(withoutWeekday, formatter).toInstant().toEpochMilli() }
                runCatching { return OffsetDateTime.parse(withoutWeekday, formatter).toInstant().toEpochMilli() }
            }
        }
        return 0L
    }

    private val fallbackDateFormatters: List<DateTimeFormatter> = listOf(
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .optionalStart().appendPattern("EEE, ").optionalEnd()
            .appendPattern("d MMM yyyy HH:mm")
            .optionalStart().appendPattern(":ss").optionalEnd()
            .optionalStart().appendFraction(ChronoField.MILLI_OF_SECOND, 1, 3, true).optionalEnd()
            .appendLiteral(' ')
            .optionalStart().appendOffset("+HHMM", "GMT").optionalEnd()
            .optionalStart().appendZoneText(java.time.format.TextStyle.SHORT).optionalEnd()
            .toFormatter(Locale.US),
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .optionalStart().appendPattern("EEE, ").optionalEnd()
            .appendPattern("d MMM yyyy HH:mm:ss zzz")
            .toFormatter(Locale.US),
        DateTimeFormatter.ISO_DATE_TIME
    )

    private fun extractRssImage(parent: Element): String {
        val itunesImage = directChildren(parent, "image")
            .firstOrNull { it.getAttribute("href").isNotBlank() }
            ?.getAttribute("href")
            ?.trim()
        if (!itunesImage.isNullOrBlank()) return itunesImage
        val mediaThumb = directChildren(parent, "thumbnail")
            .firstOrNull { it.getAttribute("url").isNotBlank() }
            ?.getAttribute("url")
            ?.trim()
        if (!mediaThumb.isNullOrBlank()) return mediaThumb
        val rssImage = directChildren(parent, "image")
            .firstNotNullOfOrNull { firstDirectChildText(it, "url") }
        return rssImage.orEmpty()
    }

    private fun parseXml(value: String): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        }
        return factory.newDocumentBuilder().parse(org.xml.sax.InputSource(StringReader(value)))
    }

    private fun localName(element: Element): String =
        element.localName ?: element.nodeName.substringAfter(':')

    private fun directChildren(parent: Element, localName: String, namespaceHint: String? = null): List<Element> {
        val result = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element && localName(child).equals(localName, ignoreCase = true)) {
                if (namespaceHint == null ||
                    child.prefix?.equals(namespaceHint, ignoreCase = true) == true ||
                    child.namespaceURI?.contains(namespaceHint, ignoreCase = true) == true
                ) {
                    result += child
                }
            }
        }
        return result
    }

    private fun firstDirectChild(parent: Element, localName: String, namespaceHint: String? = null): Element? =
        directChildren(parent, localName, namespaceHint).firstOrNull()

    private fun firstDirectChildText(parent: Element, localName: String, namespaceHint: String? = null): String? =
        firstDirectChild(parent, localName, namespaceHint)?.textContent?.trim()?.takeIf(String::isNotEmpty)

    private fun firstDescendant(parent: Node, targetName: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                if (localName(child).equals(targetName, ignoreCase = true)) return child
                firstDescendant(child, targetName)?.let { return it }
            }
        }
        return null
    }

    private fun longestOf(vararg candidates: String?): String =
        candidates.filterNotNull().map(String::trim).filter(String::isNotEmpty).maxByOrNull { it.length }.orEmpty()

    private fun cleanPlainText(raw: String): String = raw
        .replace(Regex("<[^>]*>"), " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
        .replace(whitespaceRegex, " ")
        .trim()

    private fun hostFallbackTitle(url: String): String =
        runCatching { URI(url).host?.removePrefix("www.") }.getOrNull()?.takeIf(String::isNotBlank) ?: url

    internal fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

internal object RssFeedHttp {
    private const val maxFeedBytes = 12 * 1024 * 1024

    fun normalizePublicHttpsUrl(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.isNotBlank()) { "请输入 RSS 订阅地址" }
        val candidate = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.substring(7)
            trimmed.startsWith("feed://", ignoreCase = true) -> "https://" + trimmed.substring(7)
            trimmed.startsWith("podcast://", ignoreCase = true) -> "https://" + trimmed.substring(10)
            trimmed.startsWith("itpc://", ignoreCase = true) -> "https://" + trimmed.substring(7)
            else -> "https://$trimmed"
        }
        return PublicSubtitleHttp.requirePublicHttps(candidate)
    }

    fun fetchAndParse(url: String): ParsedRssFeed {
        val safeUrl = normalizePublicHttpsUrl(url)
        val xml = PublicSubtitleHttp.readText(
            url = safeUrl,
            maxBytes = maxFeedBytes,
            accept = "application/rss+xml, application/atom+xml, application/xml, text/xml;q=0.9, */*;q=0.8"
        )
        return RssFeedParser.parse(xml, safeUrl)
    }
}
