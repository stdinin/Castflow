package dev.podcast.nativeapp

import org.json.JSONObject
import org.junit.Assert.assertEquals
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
}
