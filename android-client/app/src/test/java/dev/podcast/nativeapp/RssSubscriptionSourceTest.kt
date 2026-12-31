package dev.podcast.nativeapp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RssSubscriptionSourceTest {
    private val xyzFeed = "https://feed.xyzfm.space/cv4bkgpuglwp"
    private val publisherFeed = "https://justpodmedia.com/rss/left-right.xml"

    @Test
    fun catalogMatchUsesTheFeedAddressForShowsWithTheSameTitle() {
        val unrelated = listing("111", "https://example.com/feed.xml")
        val expected = listing("222", xyzFeed)
        val results = JSONObject().put("results", JSONArray().put(unrelated).put(expected))

        assertEquals(222L, findRssCatalogMatch(publisherFeed, results)?.getLong("collectionId"))
        assertEquals(222L, findRssCatalogMatch(xyzFeed, results)?.getLong("collectionId"))
        assertNull(findRssCatalogMatch("https://example.com/another.xml", results))
    }

    @Test
    fun importingAnAliasKeepsTheExistingEpisodeIdentityAndCompleteArchive() {
        val legacy = RssFeedParser.parse(
            """
            <rss><channel><title>Example Show</title>
              <item><title>Episode 0</title><guid>ep-0</guid>
                <enclosure url="https://example.com/old.mp3" />
              </item>
            </channel></rss>
            """.trimIndent(),
            publisherFeed
        )
        val existing = buildRssSubscription(legacy, existing = null, nowMs = 1L)
        val catalogRows = (0..250).map { index ->
            PodcastItem(
                id = (1000 + index).toString(),
                type = "podcast-episodes",
                title = "Episode $index",
                author = "",
                artwork = "",
                audio = "https://example.com/new-$index.mp3",
                description = "",
                duration = 42_000L,
                guid = "ep-$index",
                pubDateMs = index.toLong()
            )
        }
        val feed = rssFeedFromCatalog(xyzFeed, listing("222", xyzFeed), catalogRows + catalogRows.first())
        val updated = buildRssSubscription(feed, existing, nowMs = 2L)
        val encoded = LocalLibraryCodec.encode(LocalLibrarySnapshot(rssSubscriptions = listOf(updated)))
        val restored = LocalLibraryCodec.decode(JSONObject(encoded.toString())).rssSubscriptions.single()

        assertEquals(publisherFeed, restored.feedUrl)
        assertEquals(existing.show.id, restored.show.id)
        assertEquals(1L, restored.subscribedAtMs)
        assertEquals(251, restored.episodes.size)
        assertEquals("Episode 250", restored.episodes.first().title)
        assertEquals(existing.episodes.single().id, restored.episodes.last().id)
        assertEquals("https://example.com/new-0.mp3", restored.episodes.last().audio)
    }

    @Test
    fun onlyResolvesCatalogDescriptionsFromShowLinks() {
        val show = PodcastItem("rss_1", "podcasts", "Show", "", "", "", "", 0,
            url = "https://podcasts.apple.com/cn/podcast/show/id123?uo=4")
        assertEquals("123", catalogShowId(show))
        assertEquals("456", catalogShowId(show.copy(url = "HTTPS://PODCASTS.APPLE.COM/cn/podcast/show/id456/")))
        assertNull(catalogShowId(show.copy(url = "https://example.org/id123")))
        assertNull(catalogShowId(show.copy(type = "podcast-episodes")))
        assertNull(catalogShowId(show.copy(url = "https://podcasts.apple.com/cn/podcast/idabc")))
    }

    @Test
    fun subscriptionKeyNormalizesSchemePortHostSlashQueryAndAliases() {
        val variants = listOf(
            xyzFeed,
            "http://feed.xyzfm.space/cv4bkgpuglwp",
            "HTTP://FEED.XYZFM.SPACE:80/cv4bkgpuglwp/",
            "https://feed.xyzfm.space:443/cv4bkgpuglwp?utm_source=opml",
            publisherFeed,
            "http://justpodmedia.com:80/rss/left-right.xml/",
            "https://www.justpodmedia.com/rss/left-right.xml?format=rss"
        )
        variants.forEach { variant ->
            assertEquals(xyzFeed, rssSubscriptionKey(variant))
        }
        assertEquals("", rssSubscriptionKey("   "))
        assertEquals("https://example.com/feed.xml?show=1", rssSubscriptionKey("https://EXAMPLE.com/feed.xml/?show=1"))
        assertEquals("https://example.com/feed.xml?show=2", rssSubscriptionKey("https://example.com/feed.xml?show=2"))
    }

    @Test
    fun catalogMatchHandlesHttpHttpsTrailingSlashCaseAndQueryVariationsSafely() {
        val xyzHttpEntry = listing("333", "http://FEED.XYZFM.SPACE:80/abc999/")
        val queryShowOne = listing("444", "https://feeds.example.com/rss?show=1")
        val queryShowTwo = listing("555", "https://feeds.example.com/rss?show=2")
        val plainPathShow = listing("666", "https://feeds.example.com/tech.xml")
        val missingFeedEntry = JSONObject().put("kind", "podcast").put("collectionId", 777L)
        val results = JSONObject().put(
            "results",
            JSONArray()
                .put(missingFeedEntry)
                .put(xyzHttpEntry)
                .put(queryShowOne)
                .put(queryShowTwo)
                .put(plainPathShow)
        )

        assertEquals(333L, findRssCatalogMatch("https://feed.xyzfm.space/abc999", results)?.getLong("collectionId"))
        assertEquals(333L, findRssCatalogMatch("https://feed.xyzfm.space/abc999?from=share", results)?.getLong("collectionId"))
        assertEquals(666L, findRssCatalogMatch("https://feeds.example.com/tech.xml?utm_source=opml", results)?.getLong("collectionId"))
        assertEquals(444L, findRssCatalogMatch("https://feeds.example.com/rss?show=1", results)?.getLong("collectionId"))
        assertNull(findRssCatalogMatch("https://feeds.example.com/rss?show=3", results))
        assertNull(findRssCatalogMatch("", results))
    }

    @Test
    fun catalogFeedConversionAppliesFallbacksAndDeterministicEpisodeIds() {
        val listing = JSONObject()
            .put("kind", "podcast")
            .put("collectionId", 888L)
            .put("trackName", "备选节目名")
            .put("artistName", "主播团队")
            .put("artworkUrl100", "https://cdn.example.com/100.jpg")
            .put("collectionViewUrl", "https://podcasts.apple.com/cn/podcast/id888")
            .put("feedUrl", "https://feed.xyzfm.space/demo888")
        val rawEpisodes = listOf(
            PodcastItem("10", "podcast-episodes", "旧单集", "", "", "https://cdn.example.com/10.mp3", "", 1000L, guid = "", pubDateMs = 100L),
            PodcastItem("20", "podcast-episodes", "新单集", "嘉宾", "https://cdn.example.com/ep20.jpg", "https://cdn.example.com/20.mp3", "", 2000L, guid = "guid-20", pubDateMs = 200L),
            PodcastItem("20", "podcast-episodes", "新单集重复", "", "", "https://cdn.example.com/20.mp3", "", 2000L, guid = "guid-20", pubDateMs = 200L),
            PodcastItem("99", "podcasts", "Ignored Show Row", "", "", "", "", 0L)
        )

        val parsed = rssFeedFromCatalog("https://feed.xyzfm.space/demo888", listing, rawEpisodes)
        assertEquals("备选节目名", parsed.show.title)
        assertEquals("主播团队", parsed.show.author)
        assertEquals("https://cdn.example.com/100.jpg", parsed.show.artwork)
        assertEquals(200L, parsed.show.pubDateMs)
        assertEquals(2, parsed.episodes.size)
        assertEquals("新单集", parsed.episodes[0].title)
        assertEquals("嘉宾", parsed.episodes[0].author)
        assertEquals("https://cdn.example.com/ep20.jpg", parsed.episodes[0].artwork)
        assertEquals("guid-20", parsed.episodes[0].guid)
        assertEquals("旧单集", parsed.episodes[1].title)
        assertEquals("apple:10", parsed.episodes[1].guid)
        assertEquals("主播团队", parsed.episodes[1].author)
        assertEquals("https://cdn.example.com/100.jpg", parsed.episodes[1].artwork)
    }

    private fun listing(id: String, feedUrl: String): JSONObject = JSONObject()
        .put("kind", "podcast")
        .put("collectionId", id.toLong())
        .put("collectionName", "Example Show")
        .put("feedUrl", feedUrl)
}
