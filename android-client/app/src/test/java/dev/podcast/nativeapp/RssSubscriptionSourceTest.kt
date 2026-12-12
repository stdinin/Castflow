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
        assertNull(catalogShowId(show.copy(url = "https://example.org/id123")))
        assertNull(catalogShowId(show.copy(type = "podcast-episodes")))
        assertNull(catalogShowId(show.copy(url = "https://podcasts.apple.com/cn/podcast/idabc")))
    }

    private fun listing(id: String, feedUrl: String): JSONObject = JSONObject()
        .put("kind", "podcast")
        .put("collectionId", id.toLong())
        .put("collectionName", "Example Show")
        .put("feedUrl", feedUrl)
}
