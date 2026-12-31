package dev.podcast.nativeapp

import java.io.StringReader
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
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
    val redirectUrl: String? = null,
    val transcriptsByEpisodeId: Map<String, List<TranscriptRef>> = emptyMap()
)

object RssFeedParser {
    private val whitespaceRegex = Regex("\\s+")
    private val durationSecondsRegex = Regex("""^(\d+(?:\.\d+)?)\s*(?:s|sec|secs|seconds?)?$""", RegexOption.IGNORE_CASE)
    private val septMonthRegex = Regex("(?i)\\bSept\\b")
    private val utZoneRegex = Regex("\\bUT\\b")
    private val numericEntityRegex = Regex("""&#(?:x([0-9a-fA-F]+)|(\d+));""")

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
        val query = uri.rawQuery?.takeIf(String::isNotBlank)?.let { "?$it" }.orEmpty()
        if (scheme.isNotBlank() && host.isNotBlank()) "$scheme://$host$port$path$query" else url.trim()
    }.getOrDefault(url.trim())

    fun parse(xml: String, feedUrl: String): ParsedRssFeed {
        val trimmed = stripInvalidXmlChars(xml).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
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
        val description = longestOf(
            firstDirectChildText(channel, "description"),
            firstDirectChildText(channel, "summary", namespaceHint = "itunes"),
            firstDirectChildText(channel, "subtitle", namespaceHint = "itunes")
        )
        val artwork = extractRssImage(channel)
        val link = firstDirectChildText(channel, "link").orEmpty()
        val language = firstDirectChildText(channel, "language").orEmpty()
        val redirectUrl = firstDirectChildText(channel, "new-feed-url", namespaceHint = "itunes")
            ?.trim()
            ?.takeIf { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }

        val chaptersMap = linkedMapOf<String, List<EpisodeChapter>>()
        val transcriptsMap = linkedMapOf<String, List<TranscriptRef>>()
        val itemNodes = directChildren(channel, "item")
        val episodes = itemNodes.mapIndexedNotNull { index, item ->
            val epTitle = firstDirectChildText(item, "title")?.let(::cleanPlainText).orEmpty()
            val enclosure = selectAudioEnclosure(item)
            val mediaContent = selectAudioMediaContent(item)
            val audioUrl = enclosure?.let { attrIgnoreCase(it, "url").trim() }?.takeIf(String::isNotEmpty)
                ?: mediaContent?.let { attrIgnoreCase(it, "url").trim() }?.takeIf(String::isNotEmpty)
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
                    ?: mediaContent?.let { attrIgnoreCase(it, "duration") }
                    ?: ""
            )
            val pubDateMs = parseRssDateMs(
                firstDirectChildText(item, "pubDate")
                    ?: firstDirectChildText(item, "date")
                    ?: ""
            )
            val fileSize = enclosure?.let { attrIgnoreCase(it, "length").trim().toLongOrNull()?.coerceAtLeast(0L) }
                ?: mediaContent?.let { attrIgnoreCase(it, "fileSize").trim().toLongOrNull()?.coerceAtLeast(0L) }
                ?: 0L
            val chaptersUrl = extractChaptersUrl(item)
            val episodeId = episodeIdFor(showId, guid, audioUrl, epTitle.ifBlank { "ep-$index" })
            val inlineChapters = ChapterParser.extractPodloveChapters(item)
            if (inlineChapters.isNotEmpty()) {
                chaptersMap.putIfAbsent(episodeId, inlineChapters)
            }
            val transcriptRefs = extractTranscriptRefs(item)
            if (transcriptRefs.isNotEmpty()) {
                transcriptsMap.putIfAbsent(episodeId, transcriptRefs)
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
        }.distinctBy { it.id }.sortedByDescending { it.pubDateMs }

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
            redirectUrl = redirectUrl,
            transcriptsByEpisodeId = transcriptsMap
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
        val transcriptsMap = linkedMapOf<String, List<TranscriptRef>>()
        val episodes = directChildren(root, "entry").mapIndexedNotNull { index, entry ->
            val epTitle = firstDirectChildText(entry, "title")?.let(::cleanPlainText).orEmpty()
            val enclosureLinks = directChildren(entry, "link").filter {
                attrIgnoreCase(it, "rel").equals("enclosure", ignoreCase = true) &&
                    attrIgnoreCase(it, "href").isNotBlank()
            }
            val enclosureLink = enclosureLinks.firstOrNull {
                attrIgnoreCase(it, "type").startsWith("audio/", ignoreCase = true)
            } ?: enclosureLinks.firstOrNull()
            val mediaContent = selectAudioMediaContent(entry)
            val audioUrl = enclosureLink?.let { attrIgnoreCase(it, "href").trim() }?.takeIf(String::isNotEmpty)
                ?: mediaContent?.let { attrIgnoreCase(it, "url").trim() }?.takeIf(String::isNotEmpty)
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
                    ?: mediaContent?.let { attrIgnoreCase(it, "duration") }
                    ?: ""
            )
            val pubDateMs = parseRssDateMs(
                firstDirectChildText(entry, "published")
                    ?: firstDirectChildText(entry, "updated")
                    ?: ""
            )
            val fileSize = enclosureLink?.let { attrIgnoreCase(it, "length").trim().toLongOrNull()?.coerceAtLeast(0L) } ?: 0L
            val chaptersUrl = extractChaptersUrl(entry)
            val episodeId = episodeIdFor(showId, guid, audioUrl, epTitle.ifBlank { "entry-$index" })
            val inlineChapters = ChapterParser.extractPodloveChapters(entry)
            if (inlineChapters.isNotEmpty()) {
                chaptersMap.putIfAbsent(episodeId, inlineChapters)
            }
            val transcriptRefs = extractTranscriptRefs(entry)
            if (transcriptRefs.isNotEmpty()) {
                transcriptsMap.putIfAbsent(episodeId, transcriptRefs)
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
        }.distinctBy { it.id }.sortedByDescending { it.pubDateMs }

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
            language = language,
            transcriptsByEpisodeId = transcriptsMap
        )
    }

    fun parseDurationMs(raw: String): Long {
        val cleaned = raw.trim().replace('：', ':')
        if (cleaned.isBlank()) return 0L
        if (':' in cleaned) {
            val parts = cleaned.split(':').map { it.trim() }
            val numbers = parts.map { it.toDoubleOrNull() ?: return 0L }
            if (numbers.any { !it.isFinite() || it < 0.0 }) return 0L
            val seconds = when (numbers.size) {
                2 -> numbers[0] * 60.0 + numbers[1]
                3 -> numbers[0] * 3600.0 + numbers[1] * 60.0 + numbers[2]
                else -> return 0L
            }
            return Math.round(seconds * 1_000.0).coerceAtLeast(0L)
        }
        val seconds = durationSecondsRegex.matchEntire(cleaned)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return 0L
        if (!seconds.isFinite() || seconds < 0.0) return 0L
        return Math.round(seconds * 1_000.0).coerceAtLeast(0L)
    }

    fun parseRssDateMs(raw: String): Long {
        val cleaned = raw.trim()
        if (cleaned.isBlank()) return 0L
        runCatching { return Instant.parse(cleaned).toEpochMilli() }
        runCatching { return OffsetDateTime.parse(cleaned).toInstant().toEpochMilli() }
        runCatching { return ZonedDateTime.parse(cleaned, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
        val normalized = cleaned
            .replace(whitespaceRegex, " ")
            .replace(septMonthRegex, "Sep")
            .replace(utZoneRegex, "GMT")
        for (formatter in fallbackDateFormatters) {
            runCatching { return ZonedDateTime.parse(normalized, formatter).toInstant().toEpochMilli() }
            runCatching { return OffsetDateTime.parse(normalized, formatter).toInstant().toEpochMilli() }
        }
        val withoutWeekday = normalized.substringAfter(',', normalized).trim()
        if (withoutWeekday != normalized) {
            for (formatter in fallbackDateFormatters) {
                runCatching { return ZonedDateTime.parse(withoutWeekday, formatter).toInstant().toEpochMilli() }
                runCatching { return OffsetDateTime.parse(withoutWeekday, formatter).toInstant().toEpochMilli() }
            }
        }
        for (candidate in listOf(normalized, withoutWeekday).distinct()) {
            for (formatter in fallbackDateFormatters) {
                runCatching { return LocalDateTime.parse(candidate, formatter).toInstant(ZoneOffset.UTC).toEpochMilli() }
            }
        }
        return 0L
    }

    private val fallbackDateFormatters: List<DateTimeFormatter> = listOf(
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .optionalStart().appendPattern("EEE,").optionalEnd()
            .optionalStart().appendLiteral(' ').optionalEnd()
            .appendPattern("d MMM yyyy HH:mm")
            .optionalStart().appendPattern(":ss").optionalEnd()
            .optionalStart().appendFraction(ChronoField.MILLI_OF_SECOND, 1, 3, true).optionalEnd()
            .optionalStart()
                .appendLiteral(' ')
                .optionalStart().appendOffset("+HHMM", "GMT").optionalEnd()
                .optionalStart().appendOffset("+HH:MM", "Z").optionalEnd()
                .optionalStart().appendZoneText(java.time.format.TextStyle.SHORT).optionalEnd()
            .optionalEnd()
            .toFormatter(Locale.US),
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .optionalStart().appendPattern("EEE,").optionalEnd()
            .optionalStart().appendLiteral(' ').optionalEnd()
            .appendPattern("d MMMM yyyy HH:mm")
            .optionalStart().appendPattern(":ss").optionalEnd()
            .optionalStart()
                .appendLiteral(' ')
                .optionalStart().appendOffset("+HHMM", "GMT").optionalEnd()
                .optionalStart().appendOffset("+HH:MM", "Z").optionalEnd()
                .optionalStart().appendZoneText(java.time.format.TextStyle.SHORT).optionalEnd()
            .optionalEnd()
            .toFormatter(Locale.US),
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("yyyy-MM-dd")
            .optionalStart().appendLiteral('T').optionalEnd()
            .optionalStart().appendLiteral(' ').optionalEnd()
            .appendPattern("HH:mm")
            .optionalStart().appendPattern(":ss").optionalEnd()
            .optionalStart().appendFraction(ChronoField.MILLI_OF_SECOND, 1, 3, true).optionalEnd()
            .optionalStart().appendLiteral(' ').optionalEnd()
            .optionalStart().appendOffset("+HHMM", "Z").optionalEnd()
            .optionalStart().appendOffset("+HH:MM", "Z").optionalEnd()
            .optionalStart().appendZoneText(java.time.format.TextStyle.SHORT).optionalEnd()
            .toFormatter(Locale.US),
        DateTimeFormatter.ISO_DATE_TIME
    )

    private fun selectAudioEnclosure(item: Element): Element? {
        val enclosures = directChildren(item, "enclosure").filter { attrIgnoreCase(it, "url").isNotBlank() }
        if (enclosures.isEmpty()) return null
        return enclosures.firstOrNull { attrIgnoreCase(it, "type").startsWith("audio/", ignoreCase = true) }
            ?: enclosures.firstOrNull { !attrIgnoreCase(it, "type").startsWith("image/", ignoreCase = true) }
            ?: enclosures.first()
    }

    private fun selectAudioMediaContent(parent: Element): Element? {
        val media = directChildren(parent, "content").filter { attrIgnoreCase(it, "url").isNotBlank() }
        if (media.isEmpty()) return null
        return media.firstOrNull {
            attrIgnoreCase(it, "medium").equals("audio", ignoreCase = true) ||
                attrIgnoreCase(it, "type").startsWith("audio/", ignoreCase = true)
        } ?: media.firstOrNull {
            !attrIgnoreCase(it, "medium").equals("image", ignoreCase = true) &&
                !attrIgnoreCase(it, "type").startsWith("image/", ignoreCase = true)
        }
    }

    private fun extractChaptersUrl(parent: Element): String {
        val candidates = directChildren(parent, "chapters").filter { attrIgnoreCase(it, "url").isNotBlank() }
        val preferred = candidates.firstOrNull {
            attrIgnoreCase(it, "type").contains("json", ignoreCase = true)
        } ?: candidates.firstOrNull()
        return preferred?.let { attrIgnoreCase(it, "url").trim() }.orEmpty()
    }

    private fun extractTranscriptRefs(parent: Element): List<TranscriptRef> =
        directChildren(parent, "transcript").mapNotNull { node ->
            val url = attrIgnoreCase(node, "url").trim()
                .ifBlank { attrIgnoreCase(node, "href").trim() }
            if (url.isEmpty()) null else TranscriptRef(
                url = url,
                type = attrIgnoreCase(node, "type").trim().takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT),
                language = attrIgnoreCase(node, "language").trim().takeIf(String::isNotEmpty)
            )
        }

    private fun extractRssImage(parent: Element): String {
        val itunesImage = directChildren(parent, "image")
            .firstOrNull { attrIgnoreCase(it, "href").isNotBlank() }
            ?.let { attrIgnoreCase(it, "href").trim() }
        if (!itunesImage.isNullOrBlank()) return itunesImage
        val mediaThumb = directChildren(parent, "thumbnail")
            .firstOrNull { attrIgnoreCase(it, "url").isNotBlank() }
            ?.let { attrIgnoreCase(it, "url").trim() }
        if (!mediaThumb.isNullOrBlank()) return mediaThumb
        val rssImage = directChildren(parent, "image")
            .firstNotNullOfOrNull { firstDirectChildText(it, "url") }
        if (!rssImage.isNullOrBlank()) return rssImage
        return directChildren(parent, "image")
            .firstNotNullOfOrNull { el ->
                el.textContent?.trim()?.takeIf {
                    it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
                }
            }
            .orEmpty()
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

    internal fun stripInvalidXmlChars(raw: String): String {
        var needsClean = false
        for (ch in raw) {
            if (ch < ' ' && ch != '\t' && ch != '\n' && ch != '\r') {
                needsClean = true
                break
            }
        }
        if (!needsClean) return raw
        return buildString(raw.length) {
            for (ch in raw) {
                if (ch >= ' ' || ch == '\t' || ch == '\n' || ch == '\r') {
                    append(ch)
                }
            }
        }
    }

    private fun attrIgnoreCase(element: Element, name: String): String {
        val direct = element.getAttribute(name)
        if (direct.isNotEmpty()) return direct
        val attrs = element.attributes
        for (i in 0 until attrs.length) {
            val item = attrs.item(i)
            if (item.nodeName.equals(name, ignoreCase = true)) {
                return item.nodeValue.orEmpty()
            }
        }
        return ""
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
        .replace("&ndash;", "–")
        .replace("&mdash;", "—")
        .replace(numericEntityRegex) { match ->
            val hex = match.groupValues[1]
            val dec = match.groupValues[2]
            val code = if (hex.isNotEmpty()) hex.toIntOrNull(16) else dec.toIntOrNull()
            code?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: match.value
        }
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
    private val explicitSchemePrefix = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:""")
    private val hostWithPortPrefix = Regex("""^[^/:?#]+:\d+(?:[/?#]|$)""")
    private val trailingHttpPortRegex = Regex(":80$")

    fun normalizePublicHttpsUrl(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.isNotBlank()) { "请输入 RSS 订阅地址" }
        val upgradedFromLegacyScheme: Boolean
        val candidate = when {
            trimmed.startsWith("https://", ignoreCase = true) -> {
                upgradedFromLegacyScheme = false
                "https://" + trimmed.substring(8)
            }
            trimmed.startsWith("http://", ignoreCase = true) -> {
                upgradedFromLegacyScheme = true
                "https://" + trimmed.substring(7)
            }
            trimmed.startsWith("feed:https://", ignoreCase = true) -> {
                upgradedFromLegacyScheme = false
                "https://" + trimmed.substring(13)
            }
            trimmed.startsWith("feed:http://", ignoreCase = true) -> {
                upgradedFromLegacyScheme = true
                "https://" + trimmed.substring(12)
            }
            trimmed.startsWith("feed://", ignoreCase = true) -> {
                upgradedFromLegacyScheme = true
                "https://" + trimmed.substring(7)
            }
            trimmed.startsWith("podcast://", ignoreCase = true) -> {
                upgradedFromLegacyScheme = true
                "https://" + trimmed.substring(10)
            }
            trimmed.startsWith("itpc://", ignoreCase = true) -> {
                upgradedFromLegacyScheme = true
                "https://" + trimmed.substring(7)
            }
            explicitSchemePrefix.containsMatchIn(trimmed) && !hostWithPortPrefix.containsMatchIn(trimmed) -> {
                throw IllegalArgumentException("不支持的订阅地址协议")
            }
            else -> {
                upgradedFromLegacyScheme = false
                "https://$trimmed"
            }
        }
        val normalized = if (upgradedFromLegacyScheme) stripDefaultHttpPort(candidate) else candidate
        return PublicSubtitleHttp.requirePublicHttps(normalized)
    }

    private fun stripDefaultHttpPort(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return url
        if (uri.port != 80 || uri.host.isNullOrBlank()) return url
        val authority = uri.rawAuthority?.replace(trailingHttpPortRegex, "") ?: return url
        val path = uri.rawPath.orEmpty()
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        val fragment = uri.rawFragment?.let { "#$it" }.orEmpty()
        return "${uri.scheme}://$authority$path$query$fragment"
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
