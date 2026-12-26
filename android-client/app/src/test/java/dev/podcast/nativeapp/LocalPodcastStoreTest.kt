package dev.podcast.nativeapp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPodcastStoreTest {
    @Test fun codecRoundTripsFullLocalLibrarySnapshot() {
        val show = PodcastItem(
            id = "rss_0123456789abcdef",
            type = "podcasts",
            title = "Indie Dev Pod",
            author = "Mina",
            artwork = "https://cdn.example.com/art.jpg",
            audio = "",
            description = "Notes",
            duration = 0L,
            url = "https://example.com",
            showId = "rss_0123456789abcdef",
            feedUrl = "https://example.com/feed.xml",
            pubDateMs = 1_735_000_000_000L
        )
        val episode = PodcastItem(
            id = "rssep_abcdef0123456789",
            type = "podcast-episodes",
            title = "Episode 1",
            author = "Mina",
            artwork = "https://cdn.example.com/art.jpg",
            audio = "https://cdn.example.com/ep1.mp3",
            description = "00:00 Intro",
            duration = 1_800_000L,
            url = "https://example.com/ep1",
            showId = show.id,
            feedUrl = show.feedUrl,
            guid = "ep-1",
            pubDateMs = 1_735_000_000_000L,
            chaptersUrl = "https://cdn.example.com/ep1.json",
            fileSizeBytes = 12_345_678L
        )
        val appleShow = PodcastItem(
            id = "123456789",
            type = "podcasts",
            title = "Apple Show",
            author = "Host",
            artwork = "https://cdn.example.com/apple.jpg",
            audio = "",
            description = "",
            duration = 0L,
            url = "https://podcasts.apple.com/podcast/id123456789",
            showId = "123456789",
            feedUrl = "https://example.com/apple-feed.xml"
        )
        val snapshot = LocalLibrarySnapshot(
            rssSubscriptions = listOf(
                RssSubscription(
                    feedUrl = show.feedUrl,
                    show = show,
                    episodes = listOf(episode),
                    chaptersByEpisodeId = mapOf(
                        episode.id to listOf(
                            EpisodeChapter(0L, "Intro"),
                            EpisodeChapter(90_000L, "Topic", "https://example.com/t", "https://cdn.example.com/c.png")
                        )
                    ),
                    subscribedAtMs = 1_735_000_000_100L,
                    lastRefreshedMs = 1_735_000_000_200L,
                    lastError = ""
                )
            ),
            localFollowedShows = listOf(appleShow),
            localSavedEpisodes = listOf(episode),
            playbackHistory = listOf(PlaybackHistoryEntry(episode, 1_735_000_000_300L)),
            showSettings = mapOf(
                show.id to ShowSettings(
                    showId = show.id,
                    tags = listOf("Tech", "Daily"),
                    customSpeed = 1.5f,
                    skipIntroSeconds = 30,
                    skipEndingSeconds = 45,
                    useCustomEffects = true,
                    skipSilence = true,
                    loudnessBoost = true,
                    monoAudio = false,
                    autoDownload = true,
                    episodeSort = EpisodeSortOrder.OLDEST,
                    episodeFilter = EpisodeFilterMode.UNPLAYED
                )
            ),
            searchHistory = listOf("kotlin", "design"),
            showSortOrder = ShowSortOrder.UNPLAYED_DESC,
            showFilterMode = ShowFilterMode.RSS_ONLY
        )

        val encoded = LocalLibraryCodec.encode(snapshot)
        val decoded = LocalLibraryCodec.decode(JSONObject(encoded.toString()))

        assertEquals(1, decoded.rssSubscriptions.size)
        val decodedSub = decoded.rssSubscriptions.first()
        assertEquals(show.id, decodedSub.show.id)
        assertEquals(1, decodedSub.episodes.size)
        assertEquals(episode.chaptersUrl, decodedSub.episodes.first().chaptersUrl)
        assertEquals(episode.fileSizeBytes, decodedSub.episodes.first().fileSizeBytes)
        assertEquals(2, decodedSub.chaptersByEpisodeId[episode.id]?.size)
        assertEquals("Topic", decodedSub.chaptersByEpisodeId[episode.id]?.get(1)?.title)

        assertEquals(listOf(appleShow.id), decoded.localFollowedShows.map { it.id })
        assertEquals(listOf(episode.id), decoded.localSavedEpisodes.map { it.id })
        assertEquals(1_735_000_000_300L, decoded.playbackHistory.first().playedAtMs)

        val settings = decoded.showSettings[show.id]!!
        assertEquals(listOf("Tech", "Daily"), settings.tags)
        assertEquals(1.5f, settings.customSpeed)
        assertEquals(30, settings.skipIntroSeconds)
        assertEquals(45, settings.skipEndingSeconds)
        assertTrue(settings.useCustomEffects)
        assertTrue(settings.skipSilence)
        assertTrue(settings.loudnessBoost)
        assertTrue(settings.autoDownload)
        assertEquals(EpisodeSortOrder.OLDEST, settings.episodeSort)
        assertEquals(EpisodeFilterMode.UNPLAYED, settings.episodeFilter)

        assertEquals(listOf("kotlin", "design"), decoded.searchHistory)
        assertEquals(ShowSortOrder.UNPLAYED_DESC, decoded.showSortOrder)
        assertEquals(ShowFilterMode.RSS_ONLY, decoded.showFilterMode)
    }

    @Test fun codecGracefullyDecodesEmptyLegacyObject() {
        val decoded = LocalLibraryCodec.decode(JSONObject())
        assertTrue(decoded.rssSubscriptions.isEmpty())
        assertTrue(decoded.localFollowedShows.isEmpty())
        assertTrue(decoded.searchHistory.isEmpty())
        assertEquals(ShowSortOrder.RECENT_ADDED, decoded.showSortOrder)
        assertEquals(ShowFilterMode.ALL, decoded.showFilterMode)
    }

    @Test fun refreshFromShortFeedKeepsArchiveAndChapterDataAfterReload() {
        val feedUrl = "https://example.com/feed.xml"
        val showId = RssFeedParser.showIdForUrl(feedUrl)
        val show = PodcastItem(showId, "podcasts", "Show", "", "", "", "", 0L,
            showId = showId, feedUrl = feedUrl)
        fun episode(index: Int): PodcastItem {
            val guid = "ep-$index"
            val audio = "https://example.com/$index.mp3"
            val title = "Episode $index"
            return PodcastItem(RssFeedParser.episodeIdFor(showId, guid, audio, title),
                "podcast-episodes", title, "", "", audio, "", 1000L,
                showId = showId, feedUrl = feedUrl, guid = guid, pubDateMs = index.toLong())
        }
        val archive = (1..200).map(::episode).reversed()
        val retainedId = episode(1).id
        val unchangedId = episode(190).id
        val refreshedId = episode(200).id
        val initial = ParsedRssFeed(feedUrl, show, archive, mapOf(
            retainedId to listOf(EpisodeChapter(0L, "Archived chapter")),
            unchangedId to listOf(EpisodeChapter(0L, "Previous cached chapter")),
            refreshedId to listOf(EpisodeChapter(0L, "Old chapter"))
        ))
        val existing = buildRssSubscription(initial, null, 1L)
        val latestWindow = (182..201).map(::episode).reversed()
            .map { if (it.id == refreshedId) it.copy(title = "Revised episode") else it }
        val refreshed = buildRssSubscription(
            ParsedRssFeed(feedUrl, show, latestWindow, mapOf(
                refreshedId to listOf(EpisodeChapter(0L, "Updated chapter"))
            )), existing, 2L
        )
        val repeated = buildRssSubscription(
            ParsedRssFeed(feedUrl, show, latestWindow), refreshed, 3L
        )
        val restored = LocalLibraryCodec.decode(
            JSONObject(LocalLibraryCodec.encode(LocalLibrarySnapshot(
                rssSubscriptions = listOf(repeated),
                localSavedEpisodes = listOf(episode(1)),
                playbackHistory = listOf(PlaybackHistoryEntry(episode(1), 1L))
            )).toString())
        )
        val subscription = restored.rssSubscriptions.single()

        assertEquals(201, subscription.episodes.size)
        assertEquals(201, subscription.episodes.map { it.id }.distinct().size)
        assertEquals(episode(201).id, subscription.episodes.first().id)
        assertEquals(retainedId, subscription.episodes.last().id)
        assertEquals("Revised episode", subscription.episodes.single { it.id == refreshedId }.title)
        assertEquals("Archived chapter", subscription.chaptersByEpisodeId[retainedId]?.single()?.title)
        assertEquals("Previous cached chapter", subscription.chaptersByEpisodeId[unchangedId]?.single()?.title)
        assertEquals("Updated chapter", subscription.chaptersByEpisodeId[refreshedId]?.single()?.title)
        assertEquals(1L, subscription.subscribedAtMs)
        assertEquals(3L, subscription.lastRefreshedMs)
        assertEquals(retainedId, restored.localSavedEpisodes.single().id)
        assertEquals(retainedId, restored.playbackHistory.single().episode.id)
    }

    @Test fun aliasRefreshMergesAfterStableIdRemapping() {
        val oldUrl = "https://justpodmedia.com/rss/left-right.xml"
        val aliasUrl = "https://feed.xyzfm.space/cv4bkgpuglwp"
        val original = RssFeedParser.parse(
            """
            <rss><channel><title>Show</title>
              <item><title>Old</title><guid>old</guid><enclosure url="https://example.com/old.mp3" /></item>
              <item><title>Current</title><guid>current</guid><enclosure url="https://example.com/current.mp3" /></item>
            </channel></rss>
            """.trimIndent(), oldUrl
        )
        val existing = buildRssSubscription(original, null, 1L)
        val alias = RssFeedParser.parse(
            """
            <rss><channel><title>Show</title>
              <item><title>Current revised</title><guid>current</guid><enclosure url="https://example.com/revised.mp3" /></item>
            </channel></rss>
            """.trimIndent(), aliasUrl
        )
        val refreshed = buildRssSubscription(alias.copy(chaptersByEpisodeId = mapOf(
            alias.episodes.single().id to listOf(EpisodeChapter(0L, "Remapped"))
        )), existing, 2L)
        val originalId = original.episodes.single { it.guid == "current" }.id

        assertEquals(oldUrl, refreshed.feedUrl)
        assertEquals(existing.show.id, refreshed.show.id)
        assertEquals(2, refreshed.episodes.size)
        assertEquals(originalId, refreshed.episodes.single { it.guid == "current" }.id)
        assertEquals("Current revised", refreshed.episodes.single { it.guid == "current" }.title)
        assertEquals("Remapped", refreshed.chaptersByEpisodeId[originalId]?.single()?.title)
        assertTrue(refreshed.episodes.all { it.feedUrl == oldUrl && it.showId == existing.show.id })
    }

    @Test fun emptyFeedRefreshRetainsKnownEpisodes() {
        val feed = RssFeedParser.parse(
            """
            <rss><channel><title>Show</title>
              <item><title>Episode</title><guid>ep</guid><enclosure url="https://example.com/ep.mp3" /></item>
            </channel></rss>
            """.trimIndent(), "https://example.com/feed.xml"
        )
        val existing = buildRssSubscription(feed, null, 1L)
        val refreshed = buildRssSubscription(feed.copy(episodes = emptyList()), existing, 2L)
        assertEquals(existing.episodes, refreshed.episodes)
        assertEquals(2L, refreshed.lastRefreshedMs)
    }

    @Test fun failedFavoriteSaveDoesNotPublishOrPersistTheChange() = runBlocking {
        val persistence = FaultInjectingLibraryPersistence()
        val store = LocalPodcastStore(persistence)
        val episode = favoriteTestEpisode("new")
        persistence.failWrite = true

        assertFalse(persistEpisodeFavoriteChange(store, episode, true))
        assertFalse(store.isLocallySaved(episode.id))
        assertEquals(0, store.revision.value)
        assertFalse(LocalPodcastStore(persistence).isLocallySaved(episode.id))
        assertEquals(listOf(true), persistence.verifiedRequests)
    }

    @Test fun failedFavoriteRemovalKeepsPreviouslySavedEpisodeAndRevision() = runBlocking {
        val episode = favoriteTestEpisode("saved")
        val persistence = FaultInjectingLibraryPersistence(LocalLibrarySnapshot(localSavedEpisodes = listOf(episode)))
        val store = LocalPodcastStore(persistence)
        persistence.failWrite = true

        assertFalse(persistEpisodeFavoriteChange(store, episode, false))
        assertTrue(store.isLocallySaved(episode.id))
        assertEquals(0, store.revision.value)
        assertTrue(LocalPodcastStore(persistence).isLocallySaved(episode.id))
        assertEquals(listOf(true), persistence.verifiedRequests)
    }

    @Test fun successfulFavoriteSaveAndRemovalSurviveReload() = runBlocking {
        val persistence = FaultInjectingLibraryPersistence()
        val first = LocalPodcastStore(persistence)
        val episode = favoriteTestEpisode("episode")

        assertTrue(persistEpisodeFavoriteChange(first, episode, true))
        assertTrue(first.isLocallySaved(episode.id))
        assertEquals(1, first.revision.value)
        val reloaded = LocalPodcastStore(persistence)
        assertTrue(reloaded.isLocallySaved(episode.id))

        assertTrue(persistEpisodeFavoriteChange(reloaded, episode, false))
        assertFalse(reloaded.isLocallySaved(episode.id))
        assertEquals(1, reloaded.revision.value)
        assertFalse(LocalPodcastStore(persistence).isLocallySaved(episode.id))
        assertEquals(listOf(true, true), persistence.verifiedRequests)
    }

    @Test fun failedFavoriteWriteCanBeRetriedWithoutDuplicateOrFalseRevision() = runBlocking {
        val episode = favoriteTestEpisode("retry")
        val persistence = FaultInjectingLibraryPersistence()
        val store = LocalPodcastStore(persistence)
        persistence.failWrite = true
        assertFalse(persistEpisodeFavoriteChange(store, episode, true))
        persistence.failWrite = false
        assertTrue(persistEpisodeFavoriteChange(store, episode, true))
        assertEquals(listOf(episode.id), LocalPodcastStore(persistence).current().localSavedEpisodes.map { it.id })
        assertEquals(1, store.revision.value)
    }

    @Test fun directFavoriteMutationSurfacesStorageFailure() {
        val persistence = FaultInjectingLibraryPersistence().apply { failWrite = true }
        val store = LocalPodcastStore(persistence)
        assertThrows(IOException::class.java) { store.saveEpisodeLocally(favoriteTestEpisode("failure")) }
        assertEquals(0, store.revision.value)
    }

    private fun favoriteTestEpisode(id: String) = PodcastItem(
        id, "podcast-episodes", "Sample episode", "", "", "https://example.com/$id.mp3", "", 1000L
    )

    private class FaultInjectingLibraryPersistence(
        initial: LocalLibrarySnapshot = LocalLibrarySnapshot()
    ) : LocalLibraryPersistence {
        private var persistedJson = LocalLibraryCodec.encode(initial).toString()
        var failWrite = false
        val verifiedRequests = mutableListOf<Boolean>()

        override fun load(): LocalLibrarySnapshot =
            LocalLibraryCodec.decode(JSONObject(persistedJson))

        override fun save(data: LocalLibrarySnapshot, requireVerified: Boolean) {
            verifiedRequests += requireVerified
            if (failWrite) throw IOException("Injected disk write failure")
            persistedJson = LocalLibraryCodec.encode(data).toString()
        }
    }
}
