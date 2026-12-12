package dev.podcast.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeOrganizationTest {
    private fun ep(
        id: String,
        title: String,
        durationMs: Long,
        pubDateMs: Long,
        description: String = ""
    ) = PodcastItem(
        id = id,
        type = "podcast-episodes",
        title = title,
        author = "Host",
        artwork = "",
        audio = "https://cdn.example.com/$id.mp3",
        description = description,
        duration = durationMs,
        url = ""
    ).copy(pubDateMs = pubDateMs)

    @Test fun filtersAndSortsEpisodesAcrossAllModes() {
        val e1 = ep("1", "Alpha Kotlin", 600_000L, 1_000L, "Compose deep dive")
        val e2 = ep("2", "Beta Audio", 1_800_000L, 3_000L, "Media3 notes")
        val e3 = ep("3", "Gamma Design", 1_200_000L, 2_000L, "Glass aesthetics")
        val list = listOf(e1, e2, e3)
        val progress = mapOf(
            "1" to EpisodeProgressSnapshot(600_000L, completed = true, recordedAtMs = 1L),
            "2" to EpisodeProgressSnapshot(400_000L, completed = false, recordedAtMs = 2L)
        )

        assertEquals(listOf("2", "3", "1"), filterAndSortEpisodes(list, EpisodeFilterMode.ALL, EpisodeSortOrder.NEWEST).map { it.id })
        assertEquals(listOf("1", "3", "2"), filterAndSortEpisodes(list, EpisodeFilterMode.ALL, EpisodeSortOrder.OLDEST).map { it.id })
        assertEquals(listOf("1", "3", "2"), filterAndSortEpisodes(list, EpisodeFilterMode.ALL, EpisodeSortOrder.SHORTEST).map { it.id })
        assertEquals(listOf("2", "3", "1"), filterAndSortEpisodes(list, EpisodeFilterMode.ALL, EpisodeSortOrder.LONGEST).map { it.id })

        assertEquals(
            listOf("2", "3"),
            filterAndSortEpisodes(list, EpisodeFilterMode.UNPLAYED, EpisodeSortOrder.NEWEST, progressById = progress).map { it.id }
        )
        assertEquals(
            listOf("2"),
            filterAndSortEpisodes(list, EpisodeFilterMode.IN_PROGRESS, EpisodeSortOrder.NEWEST, progressById = progress).map { it.id }
        )
        assertEquals(
            listOf("3"),
            filterAndSortEpisodes(list, EpisodeFilterMode.DOWNLOADED, EpisodeSortOrder.NEWEST, downloadedIds = setOf("3")).map { it.id }
        )
        assertEquals(
            listOf("1"),
            filterAndSortEpisodes(list, EpisodeFilterMode.SAVED, EpisodeSortOrder.NEWEST, savedIds = setOf("1")).map { it.id }
        )
        assertEquals(
            listOf("3"),
            filterAndSortEpisodes(list, EpisodeFilterMode.ALL, EpisodeSortOrder.NEWEST, searchQuery = "glass").map { it.id }
        )
    }

    @Test fun filtersAndSortsShowsByTagSourceAndUnplayedCount() {
        val rssShow = PodcastItem("rss_1", "podcasts", "Zeta RSS", "", "", "", "", 0L, "")
        val appleShow = PodcastItem("998877", "podcasts", "Alpha Apple", "", "", "", "", 0L, "")
        val shows = listOf(rssShow, appleShow)
        val tags = mapOf("rss_1" to listOf("Tech"), "998877" to listOf("News"))
        val unplayed = mapOf("rss_1" to 4, "998877" to 0)
        val latest = mapOf("rss_1" to 5_000L, "998877" to 9_000L)

        assertEquals(listOf("rss_1"), filterAndSortShows(shows, ShowFilterMode.RSS_ONLY, ShowSortOrder.RECENT_ADDED).map { it.id })
        assertEquals(listOf("998877"), filterAndSortShows(shows, ShowFilterMode.APPLE_ONLY, ShowSortOrder.RECENT_ADDED).map { it.id })
        assertEquals(listOf("rss_1"), filterAndSortShows(shows, ShowFilterMode.UNPLAYED, ShowSortOrder.RECENT_ADDED, unplayedCountByShowId = unplayed).map { it.id })
        assertEquals(listOf("998877"), filterAndSortShows(shows, ShowFilterMode.ALL, ShowSortOrder.RECENT_ADDED, selectedTag = "News", tagsByShowId = tags).map { it.id })
        assertEquals(listOf("998877", "rss_1"), filterAndSortShows(shows, ShowFilterMode.ALL, ShowSortOrder.TITLE_AZ).map { it.id })
        assertEquals(listOf("998877", "rss_1"), filterAndSortShows(shows, ShowFilterMode.ALL, ShowSortOrder.LATEST_EPISODE, latestEpisodeMsByShowId = latest).map { it.id })
        assertEquals(listOf("rss_1", "998877"), filterAndSortShows(shows, ShowFilterMode.ALL, ShowSortOrder.UNPLAYED_DESC, unplayedCountByShowId = unplayed, latestEpisodeMsByShowId = latest).map { it.id })
    }

    @Test fun formatsDurationsFractionsAndDetectsFeedUrls() {
        assertEquals("45m", formatDurationShort(45 * 60_000L))
        assertEquals("1h 15m", formatDurationShort(75 * 60_000L))
        assertEquals("2h", formatDurationShort(120 * 60_000L))
        assertEquals(0.5f, episodePlaybackFraction(1000L, EpisodeProgressSnapshot(500L, false, 1L)), 0.001f)
        assertEquals(1f, episodePlaybackFraction(1000L, EpisodeProgressSnapshot(0L, true, 1L)), 0.001f)

        assertTrue(looksLikeFeedUrl("https://example.com/feed.xml"))
        assertTrue(looksLikeFeedUrl("feed://example.com/podcast"))
        assertTrue(looksLikeFeedUrl("example.com/rss"))
        assertFalse(looksLikeFeedUrl("design podcast"))
        assertFalse(looksLikeFeedUrl("https://example.com/with space"))
    }
}
