package dev.podcast.nativeapp

import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val justPodLeftRight = "https://justpodmedia.com/rss/left-right.xml"
private const val xyzLeftRight = "https://feed.xyzfm.space/cv4bkgpuglwp"

internal fun rssSubscriptionKey(url: String): String {
    val normalized = runCatching { RssFeedHttp.normalizePublicHttpsUrl(url) }.getOrDefault(url)
    val canonical = RssFeedParser.canonicalFeedUrl(normalized)
    return if (canonical == justPodLeftRight) xyzLeftRight else canonical
}

internal fun catalogShowId(show: PodcastItem): String? {
    if (show.type != "podcasts") return null
    if (isAppleCatalogId(show.id)) return show.id
    val uri = runCatching { URI(show.url) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.host != "podcasts.apple.com") return null
    val segment = uri.path.trimEnd('/').substringAfterLast('/')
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
        val searchTitle = title.trim().takeUnless { it == url.trim() || it == feedUrl }.orEmpty()
        val catalogIdForAlias = if (key == xyzLeftRight) "1493503146" else null
        // Catalog lookups are limited to known public feeds. Other RSS URLs are read directly.
        if (URI(key).host != "feed.xyzfm.space" || (searchTitle.isBlank() && catalogIdForAlias == null)) {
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
    return response.optJSONArray("results")?.items()?.firstOrNull { entry ->
        entry.optString("kind") == "podcast" &&
            isAppleCatalogId(entry.optString("collectionId")) &&
            rssSubscriptionKey(entry.optString("feedUrl")) == key
    }
}

internal fun rssFeedFromCatalog(
    feedUrl: String,
    listing: JSONObject,
    catalogEpisodes: List<PodcastItem>
): ParsedRssFeed {
    val showId = RssFeedParser.showIdForUrl(feedUrl)
    val title = listing.optString("collectionName")
    val author = listing.optString("artistName")
    val artwork = listing.optString("artworkUrl600")
    val episodes = catalogEpisodes.asSequence()
        .filter { it.type == "podcast-episodes" && it.id.isNotBlank() }
        .map { episode ->
            val guid = episode.guid.ifBlank { "apple:${episode.id}" }
            episode.copy(
                id = RssFeedParser.episodeIdFor(showId, guid, episode.audio, episode.title),
                guid = guid,
                showId = showId,
                feedUrl = feedUrl,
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
        url = listing.optString("collectionViewUrl").ifBlank { feedUrl },
        showId = showId,
        feedUrl = feedUrl,
        pubDateMs = episodes.firstOrNull()?.pubDateMs ?: 0L
    )
    return ParsedRssFeed(feedUrl, show, episodes)
}
