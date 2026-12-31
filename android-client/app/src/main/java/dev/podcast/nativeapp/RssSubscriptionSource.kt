package dev.podcast.nativeapp

import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val justPodLeftRight = "https://justpodmedia.com/rss/left-right.xml"
private const val justPodLeftRightWww = "https://www.justpodmedia.com/rss/left-right.xml"
private const val xyzLeftRight = "https://feed.xyzfm.space/cv4bkgpuglwp"
private const val xyzFeedHost = "feed.xyzfm.space"

internal fun rssSubscriptionKey(url: String): String {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return ""
    val normalized = runCatching { RssFeedHttp.normalizePublicHttpsUrl(trimmed) }.getOrDefault(trimmed)
    val canonical = RssFeedParser.canonicalFeedUrl(normalized)
    val withoutQuery = stripQueryIfPathPresent(canonical)
    if (withoutQuery == justPodLeftRight || withoutQuery == justPodLeftRightWww) {
        return xyzLeftRight
    }
    if (withoutQuery != null && runCatching { URI(withoutQuery).host }.getOrNull() == xyzFeedHost) {
        return withoutQuery
    }
    return canonical
}

private fun stripQueryIfPathPresent(canonicalUrl: String): String? {
    val uri = runCatching { URI(canonicalUrl) }.getOrNull() ?: return null
    val scheme = uri.scheme ?: return null
    val host = uri.host ?: return null
    val path = uri.rawPath.orEmpty().trimEnd('/')
    if (path.isBlank()) return null
    val port = if (uri.port > 0 && !((scheme == "https" && uri.port == 443) || (scheme == "http" && uri.port == 80))) {
        ":${uri.port}"
    } else {
        ""
    }
    return "$scheme://$host$port$path"
}

internal fun catalogShowId(show: PodcastItem): String? {
    if (show.type != "podcasts") return null
    if (isAppleCatalogId(show.id)) return show.id
    val uri = runCatching { URI(show.url.trim()) }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true) ||
        !uri.host.equals("podcasts.apple.com", ignoreCase = true)
    ) return null
    val segment = uri.path.orEmpty().trimEnd('/').substringAfterLast('/')
    return segment.takeIf { it.startsWith("id") }?.drop(2)?.takeIf(::isAppleCatalogId)
}

internal class RssSubscriptionSource(private val api: Api) {
    suspend fun fetch(url: String, title: String = ""): ParsedRssFeed = withContext(Dispatchers.IO) {
        val feedUrl = try {
            RssFeedHttp.normalizePublicHttpsUrl(url)
        } catch (error: IllegalArgumentException) {
            throw IOException("无效的 RSS 订阅地址", error)
        }
        val rssError = try {
            return@withContext RssFeedHttp.fetchAndParse(feedUrl)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            error
        }

        val key = rssSubscriptionKey(feedUrl)
        val searchTitle = title.trim().takeUnless {
            it == url.trim() || it == feedUrl || rssSubscriptionKey(it) == key
        }.orEmpty()
        val catalogIdForAlias = if (key == xyzLeftRight) "1493503146" else null
        // Catalog lookups are limited to known public feeds. Other RSS URLs are read directly.
        val keyHost = runCatching { URI(key).host }.getOrNull()
        if (keyHost != xyzFeedHost || (searchTitle.isBlank() && catalogIdForAlias == null)) {
            throw IOException("无法读取 RSS 订阅源", rssError)
        }

        try {
            val storefront = api.storefront
            val request = if (catalogIdForAlias != null) {
                "lookup?country=$storefront&entity=podcast&id=$catalogIdForAlias"
            } else {
                val term = URLEncoder.encode(searchTitle, "UTF-8")
                "search?country=$storefront&media=podcast&entity=podcast&limit=25&term=$term"
            }
            val response = PublicSubtitleHttp.readText(
                url = "https://itunes.apple.com/$request",
                maxBytes = 512 * 1024,
                accept = "application/json"
            )
            val match = findRssCatalogMatch(feedUrl, JSONObject(response))
                ?: throw IOException("No catalog entry matches the RSS feed URL")
            val episodes = api.publicPodcastEpisodes(match.optString("collectionId"), storefront)
            val parsed = rssFeedFromCatalog(feedUrl, match, episodes)
            if (parsed.episodes.isEmpty()) throw IOException("No episodes in the matched podcast")
            parsed
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw IOException("RSS 与播客目录均无法加载", error)
        }
    }
}

internal fun findRssCatalogMatch(feedUrl: String, response: JSONObject): JSONObject? {
    val key = rssSubscriptionKey(feedUrl)
    if (key.isBlank()) return null
    val podcasts = response.optJSONArray("results")?.items().orEmpty().filter { entry ->
        entry.optString("kind") == "podcast" &&
            isAppleCatalogId(entry.optString("collectionId")) &&
            entry.optString("feedUrl").isNotBlank()
    }
    podcasts.firstOrNull { entry ->
        rssSubscriptionKey(entry.optString("feedUrl")) == key
    }?.let { return it }

    val targetBase = stripQueryIfPathPresent(key) ?: return null
    val targetHasQuery = '?' in key
    return podcasts.firstOrNull { entry ->
        val entryKey = rssSubscriptionKey(entry.optString("feedUrl"))
        val entryHasQuery = '?' in entryKey
        if (targetHasQuery == entryHasQuery) return@firstOrNull false
        stripQueryIfPathPresent(entryKey) == targetBase
    }
}

internal fun rssFeedFromCatalog(
    feedUrl: String,
    listing: JSONObject,
    catalogEpisodes: List<PodcastItem>
): ParsedRssFeed {
    val normalizedFeedUrl = feedUrl.trim()
    val showId = RssFeedParser.showIdForUrl(normalizedFeedUrl)
    val title = listing.optString("collectionName").trim()
        .ifBlank { listing.optString("trackName").trim() }
    val author = listing.optString("artistName").trim()
    val artwork = listing.optString("artworkUrl600").trim()
        .ifBlank { listing.optString("artworkUrl512").trim() }
        .ifBlank { listing.optString("artworkUrl100").trim() }
    val episodes = catalogEpisodes.asSequence()
        .filter { it.type == "podcast-episodes" && it.id.isNotBlank() }
        .map { episode ->
            val guid = episode.guid.trim().ifBlank { "apple:${episode.id.trim()}" }
            episode.copy(
                id = RssFeedParser.episodeIdFor(showId, guid, episode.audio, episode.title),
                guid = guid,
                showId = showId,
                feedUrl = normalizedFeedUrl,
                author = episode.author.ifBlank { author },
                artwork = episode.artwork.ifBlank { artwork }
            )
        }
        .distinctBy { it.id }
        .sortedByDescending { it.pubDateMs }
        .toList()
    val show = PodcastItem(
        id = showId,
        type = "podcasts",
        title = title,
        author = author,
        artwork = artwork,
        audio = "",
        description = "",
        duration = 0L,
        url = listing.optString("collectionViewUrl").trim().ifBlank { normalizedFeedUrl },
        showId = showId,
        feedUrl = normalizedFeedUrl,
        pubDateMs = episodes.firstOrNull()?.pubDateMs?.coerceAtLeast(0L) ?: 0L
    )
    return ParsedRssFeed(normalizedFeedUrl, show, episodes)
}
