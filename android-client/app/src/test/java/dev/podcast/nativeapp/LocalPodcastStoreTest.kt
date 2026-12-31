package dev.podcast.nativeapp

import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalPodcastStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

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

    @Test fun splitPersistenceMigratesLegacyV1WithoutDataLoss() {
        val rootDir = tempFolder.newFolder("legacy-migration")
        val feedA = sampleParsedFeed("alpha", episodeCount = 5, withChapters = true)
        val feedB = sampleParsedFeed("beta", episodeCount = 3, withChapters = false)
        val subA = buildRssSubscription(feedA, existing = null, nowMs = 10_000L)
        val subB = buildRssSubscription(feedB, existing = null, nowMs = 20_000L)
        val appleShow = PodcastItem(
            id = "987654321",
            type = "podcasts",
            title = "Followed Apple Show",
            author = "Host",
            artwork = "https://cdn.example.com/apple.jpg",
            audio = "",
            description = "",
            duration = 0L,
            showId = "987654321",
            feedUrl = "https://example.com/apple.xml"
        )
        val savedEp = subA.episodes.first()
        val historyEp = subB.episodes.last()
        val legacySnapshot = LocalLibrarySnapshot(
            rssSubscriptions = listOf(subA, subB),
            localFollowedShows = listOf(appleShow),
            localSavedEpisodes = listOf(savedEp),
            playbackHistory = listOf(PlaybackHistoryEntry(historyEp, 30_000L)),
            showSettings = mapOf(
                subA.show.id to ShowSettings(
                    showId = subA.show.id,
                    tags = listOf("News", "Tech"),
                    customSpeed = 1.25f,
                    skipIntroSeconds = 15,
                    skipEndingSeconds = 20,
                    useCustomEffects = true,
                    skipSilence = true,
                    episodeSort = EpisodeSortOrder.OLDEST,
                    episodeFilter = EpisodeFilterMode.UNPLAYED
                )
            ),
            searchHistory = listOf("castflow", "android"),
            showSortOrder = ShowSortOrder.LATEST_EPISODE,
            showFilterMode = ShowFilterMode.RSS_ONLY
        )
        File(rootDir, SplitFileLibraryPersistence.LEGACY_FILE_NAME)
            .writeText(LocalLibraryCodec.encode(legacySnapshot).toString(), Charsets.UTF_8)

        val persistence = SplitFileLibraryPersistence(rootDir)
        val store = LocalPodcastStore(persistence)
        assertFalse(persistence.metaFile.exists())
        assertEquals(2, store.rssSubscriptions().size)
        assertEquals(5, store.episodesForRssShow(subA.show.id).size)
        assertEquals(3, store.episodesForRssShow(subB.show.id).size)
        assertEquals("Chapter 1", store.chaptersForEpisode(savedEp.id).single().title)
        assertTrue(store.isLocallySaved(savedEp.id))
        assertTrue(store.isLocallyFollowed(appleShow.id))

        // First write is metadata-only, so migration must flush ALL existing show archives before writing v2 meta.
        val newlySaved = subB.episodes.first()
        store.saveEpisodeLocally(newlySaved)

        assertTrue(persistence.metaFile.exists())
        assertTrue(persistence.showArchiveFile(subA.show.id).exists())
        assertTrue(persistence.showArchiveFile(subB.show.id).exists())

        val metaJson = JSONObject(persistence.metaFile.readText(Charsets.UTF_8))
        val metaSubs = metaJson.getJSONArray("rssSubscriptions")
        assertEquals(2, metaSubs.length())
        for (i in 0 until metaSubs.length()) {
            val subObj = metaSubs.getJSONObject(i)
            assertFalse(subObj.has("episodes"))
            assertFalse(subObj.has("chapters"))
        }

        // Reload from v2 split storage and verify zero data loss.
        val reloaded = LocalPodcastStore(SplitFileLibraryPersistence(rootDir))
        assertEquals(2, reloaded.rssSubscriptions().size)
        assertEquals(5, reloaded.episodesForRssShow(subA.show.id).size)
        assertEquals(3, reloaded.episodesForRssShow(subB.show.id).size)
        assertEquals("Chapter 1", reloaded.chaptersForEpisode(savedEp.id).single().title)
        assertTrue(reloaded.isLocallySaved(savedEp.id))
        assertTrue(reloaded.isLocallySaved(newlySaved.id))
        assertTrue(reloaded.isLocallyFollowed(appleShow.id))
        assertEquals(historyEp.id, reloaded.current().playbackHistory.single().episode.id)
        assertEquals(30_000L, reloaded.current().playbackHistory.single().playedAtMs)
        assertEquals(listOf("News", "Tech"), reloaded.showSettings(subA.show.id).tags)
        assertEquals(1.25f, reloaded.showSettings(subA.show.id).customSpeed)
        assertEquals(listOf("castflow", "android"), reloaded.current().searchHistory)
        assertEquals(ShowSortOrder.LATEST_EPISODE, reloaded.current().showSortOrder)
        assertEquals(ShowFilterMode.RSS_ONLY, reloaded.current().showFilterMode)
    }

    @Test fun splitPersistenceFavoriteSaveAndUnsaveOnlyTouchMetaFile() = runBlocking {
        val rootDir = tempFolder.newFolder("favorite-meta-only")
        val persistence = SplitFileLibraryPersistence(rootDir)
        val store = LocalPodcastStore(persistence)
        val subA = store.upsertRssSubscription(sampleParsedFeed("show-a", episodeCount = 4), nowMs = 1_000L)
        val subB = store.upsertRssSubscription(sampleParsedFeed("show-b", episodeCount = 4), nowMs = 2_000L)
        val fileA = persistence.showArchiveFile(subA.show.id)
        val fileB = persistence.showArchiveFile(subB.show.id)
        val sentinelMtime = 1_700_000_000_000L
        assertTrue(fileA.setLastModified(sentinelMtime))
        assertTrue(fileB.setLastModified(sentinelMtime))
        assertTrue(persistence.metaFile.setLastModified(sentinelMtime))

        val targetEpisode = subA.episodes.first()
        assertTrue(persistEpisodeFavoriteChange(store, targetEpisode, true))
        assertEquals(sentinelMtime, fileA.lastModified())
        assertEquals(sentinelMtime, fileB.lastModified())
        assertTrue(persistence.metaFile.lastModified() > sentinelMtime)

        assertTrue(LocalPodcastStore(SplitFileLibraryPersistence(rootDir)).isLocallySaved(targetEpisode.id))

        assertTrue(persistence.metaFile.setLastModified(sentinelMtime))
        assertTrue(persistEpisodeFavoriteChange(store, targetEpisode, false))
        assertEquals(sentinelMtime, fileA.lastModified())
        assertEquals(sentinelMtime, fileB.lastModified())
        assertTrue(persistence.metaFile.lastModified() > sentinelMtime)

        assertFalse(LocalPodcastStore(SplitFileLibraryPersistence(rootDir)).isLocallySaved(targetEpisode.id))
    }

    @Test fun splitPersistenceUpsertOnlyRewritesChangedShowAndRemoveDeletesArchive() {
        val rootDir = tempFolder.newFolder("granular-rss-writes")
        val persistence = SplitFileLibraryPersistence(rootDir)
        val store = LocalPodcastStore(persistence)
        val feedA = sampleParsedFeed("show-a", episodeCount = 3)
        val feedB = sampleParsedFeed("show-b", episodeCount = 3)
        val subA = store.upsertRssSubscription(feedA, nowMs = 1_000L)
        val subB = store.upsertRssSubscription(feedB, nowMs = 2_000L)
        val fileA = persistence.showArchiveFile(subA.show.id)
        val fileB = persistence.showArchiveFile(subB.show.id)
        val sentinelMtime = 1_700_000_000_000L
        assertTrue(fileA.setLastModified(sentinelMtime))
        assertTrue(fileB.setLastModified(sentinelMtime))

        // Refresh only show A with a brand new episode.
        val updatedFeedA = sampleParsedFeed("show-a", episodeCount = 4)
        store.upsertRssSubscription(updatedFeedA, nowMs = 3_000L)
        assertTrue(fileA.lastModified() > sentinelMtime)
        assertEquals(sentinelMtime, fileB.lastModified())

        // Removing show A deletes its archive file without touching show B.
        store.removeRssSubscription(subA.show.id)
        assertFalse(fileA.exists())
        assertTrue(fileB.exists())
        assertEquals(sentinelMtime, fileB.lastModified())

        val reloaded = LocalPodcastStore(SplitFileLibraryPersistence(rootDir))
        assertNull(reloaded.findRssSubscription(subA.show.id))
        assertEquals(3, reloaded.episodesForRssShow(subB.show.id).size)

        // Unfollowing show B also removes its archive file.
        reloaded.unfollowLocalShow(subB.show.id)
        assertFalse(fileB.exists())
        assertTrue(LocalPodcastStore(SplitFileLibraryPersistence(rootDir)).rssSubscriptions().isEmpty())
    }

    @Test fun recordPlaybackHistoryCoalescesRapidTicksAndPersistsSwitchesAndMetadataChanges() {
        val rootDir = tempFolder.newFolder("history-coalesce")
        val backing = SplitFileLibraryPersistence(rootDir)
        val counting = CountingLibraryPersistence(backing)
        val store = LocalPodcastStore(counting)
        val ep1 = favoriteTestEpisode("ep-1").copy(duration = 1_800_000L, artwork = "https://cdn.example.com/1.jpg")
        val ep2 = favoriteTestEpisode("ep-2").copy(duration = 2_400_000L, artwork = "https://cdn.example.com/2.jpg")

        store.recordPlaybackHistory(ep1, playedAtMs = 1_000_000L)
        assertEquals(1, counting.saveCount)
        assertEquals(1, store.revision.value)

        // Simulated 15-second playback checkpoints within 60s coalesce without disk writes or revision bumps.
        store.recordPlaybackHistory(ep1, playedAtMs = 1_015_000L)
        store.recordPlaybackHistory(ep1, playedAtMs = 1_030_000L)
        store.recordPlaybackHistory(ep1, playedAtMs = 1_045_000L)
        store.recordPlaybackHistory(ep1, playedAtMs = 1_059_999L)
        assertEquals(1, counting.saveCount)
        assertEquals(1, store.revision.value)
        assertEquals(1_000_000L, store.current().playbackHistory.first().playedAtMs)

        // Once the 60s coalesce window elapses, the tick persists immediately.
        store.recordPlaybackHistory(ep1, playedAtMs = 1_060_000L)
        assertEquals(2, counting.saveCount)
        assertEquals(2, store.revision.value)
        assertEquals(1_060_000L, store.current().playbackHistory.first().playedAtMs)

        // Metadata update (e.g., duration resolved after buffering) within 60s persists immediately.
        store.recordPlaybackHistory(ep1.copy(duration = 1_810_000L), playedAtMs = 1_075_000L)
        assertEquals(3, counting.saveCount)
        assertEquals(3, store.revision.value)
        assertEquals(1_810_000L, store.current().playbackHistory.first().episode.duration)

        // Switching to a different episode persists immediately even within 60s.
        store.recordPlaybackHistory(ep2, playedAtMs = 1_080_000L)
        assertEquals(4, counting.saveCount)
        assertEquals(4, store.revision.value)
        assertEquals(listOf(ep2.id, ep1.id), store.current().playbackHistory.map { it.episode.id })

        // Switching back to ep1 also persists immediately.
        store.recordPlaybackHistory(ep1, playedAtMs = 1_085_000L)
        assertEquals(5, counting.saveCount)
        assertEquals(5, store.revision.value)
        assertEquals(listOf(ep1.id, ep2.id), store.current().playbackHistory.map { it.episode.id })
    }

    @Test fun lookupIndicesPreservePrecedenceAndUpdateAcrossMutations() {
        val store = LocalPodcastStore(FaultInjectingLibraryPersistence())
        val feed = sampleParsedFeed("precedence", episodeCount = 2, withChapters = true)
        val sub = store.upsertRssSubscription(feed, groupTag = "Tech", nowMs = 5_000L)
        val rssEpisode = sub.episodes.first()

        // Same ID in RSS, saved, and history: RSS copy must win.
        store.saveEpisodeLocally(rssEpisode.copy(title = "Saved Copy"))
        store.recordPlaybackHistory(rssEpisode.copy(title = "History Copy"), playedAtMs = 6_000L)
        assertEquals(rssEpisode.title, store.findEpisode(rssEpisode.id)?.title)

        // Episode only in saved + history: saved copy must win over history.
        val savedOnly = favoriteTestEpisode("saved-and-history").copy(title = "Saved Only")
        store.saveEpisodeLocally(savedOnly)
        store.recordPlaybackHistory(savedOnly.copy(title = "History Fallback"), playedAtMs = 7_000L)
        assertEquals("Saved Only", store.findEpisode(savedOnly.id)?.title)

        // After unsaving, history copy becomes the fallback.
        store.unsaveEpisodeLocally(savedOnly.id)
        assertEquals("History Fallback", store.findEpisode(savedOnly.id)?.title)
        assertNull(store.findEpisode("non-existent"))

        // Verify indexed show/tag/url/latest lookups stay in sync.
        assertEquals(sub.show.id, store.findRssByUrl("HTTPS://EXAMPLE.COM:443/precedence/feed.xml/")?.show?.id)
        assertTrue(store.isRssSubscribed(feed.feedUrl))
        assertTrue(store.isLocallyFollowed(sub.show.id))
        assertEquals(listOf(sub.show.id), store.allLocalShows().map { it.id })
        assertEquals(listOf("Tech"), store.allTags())
        assertEquals(listOf("Tech"), store.tagsByShowId()[sub.show.id])
        assertEquals(rssEpisode.pubDateMs, store.latestEpisodeMsByShowId()[sub.show.id])
        assertEquals("Chapter 1", store.chaptersForEpisode(rssEpisode.id).single().title)
    }

    @Test fun splitPersistenceLargeLibraryStressTestAndVerifiedFavorites() = runBlocking {
        val rootDir = tempFolder.newFolder("large-library-stress")
        val persistence = SplitFileLibraryPersistence(rootDir)
        val store = LocalPodcastStore(persistence)
        val showCount = 20
        val episodesPerShow = 200
        val longDescription = "Episode show notes. ".repeat(120)

        val subscriptions = mutableListOf<RssSubscription>()
        for (showIdx in 1..showCount) {
            val feedUrl = "https://feeds.example.com/show-$showIdx.xml"
            val showId = RssFeedParser.showIdForUrl(feedUrl)
            val show = PodcastItem(
                id = showId,
                type = "podcasts",
                title = "Show $showIdx",
                author = "Author $showIdx",
                artwork = "https://cdn.example.com/show-$showIdx.jpg",
                audio = "",
                description = "Description for show $showIdx",
                duration = 0L,
                showId = showId,
                feedUrl = feedUrl,
                pubDateMs = showIdx * 1_000_000L
            )
            val episodes = (1..episodesPerShow).map { epIdx ->
                val guid = "show-$showIdx-ep-$epIdx"
                val audio = "https://cdn.example.com/show-$showIdx/ep-$epIdx.mp3"
                val title = "Show $showIdx Episode $epIdx"
                PodcastItem(
                    id = RssFeedParser.episodeIdFor(showId, guid, audio, title),
                    type = "podcast-episodes",
                    title = title,
                    author = "Author $showIdx",
                    artwork = show.artwork,
                    audio = audio,
                    description = longDescription,
                    duration = 1_800_000L,
                    showId = showId,
                    feedUrl = feedUrl,
                    guid = guid,
                    pubDateMs = (epIdx.toLong() * 100L) + showIdx.toLong()
                )
            }
            val latestEp = episodes.last()
            val chapters = mapOf(
                latestEp.id to listOf(
                    EpisodeChapter(0L, "Show $showIdx Intro"),
                    EpisodeChapter(120_000L, "Show $showIdx Deep Dive")
                )
            )
            subscriptions += store.upsertRssSubscription(
                ParsedRssFeed(feedUrl, show, episodes, chapters),
                groupTag = "Group${showIdx % 4}",
                nowMs = 100_000L + showIdx
            )
        }

        // Meta file must remain tiny compared to the split per-show episode archives.
        val archiveFiles = persistence.showsDir.listFiles()?.filter { it.name.endsWith(".json") }.orEmpty()
        assertEquals(showCount, archiveFiles.size)
        val totalArchiveBytes = archiveFiles.sumOf { it.length() }
        val metaBytes = persistence.metaFile.length()
        assertTrue(
            "Expected meta ($metaBytes B) to be much smaller than show archives ($totalArchiveBytes B)",
            metaBytes * 10 < totalArchiveBytes
        )

        // Reload 4,000-episode library from disk and verify O(1) lookups and sorting.
        val reloaded = LocalPodcastStore(SplitFileLibraryPersistence(rootDir))
        assertEquals(showCount, reloaded.rssSubscriptions().size)
        assertEquals(showCount * episodesPerShow, reloaded.rssSubscriptions().sumOf { it.episodes.size })

        val sampleSub = subscriptions[showCount / 2]
        val sampleEp = sampleSub.episodes.first()
        val oldestEp = sampleSub.episodes.last()
        assertEquals(sampleEp.title, reloaded.findEpisode(sampleEp.id)?.title)
        assertEquals(oldestEp.title, reloaded.findEpisode(oldestEp.id)?.title)
        assertEquals(2, reloaded.chaptersForEpisode(sampleEp.id).size)
        assertEquals("Show ${showCount / 2 + 1} Deep Dive", reloaded.chaptersForEpisode(sampleEp.id)[1].title)

        val latest120 = reloaded.allRssLatestEpisodes(120)
        assertEquals(120, latest120.size)
        for (i in 1 until latest120.size) {
            assertTrue(latest120[i - 1].pubDateMs >= latest120[i].pubDateMs)
        }
        assertEquals((episodesPerShow.toLong() * 100L) + showCount.toLong(), latest120.first().pubDateMs)

        // Verified favorite save + remove must succeed without rewriting any of the 20 show archive files.
        val sentinelMtime = 1_700_000_000_000L
        archiveFiles.forEach { assertTrue(it.setLastModified(sentinelMtime)) }

        assertTrue(persistEpisodeFavoriteChange(reloaded, sampleEp, true))
        assertTrue(reloaded.isLocallySaved(sampleEp.id))
        archiveFiles.forEach { assertEquals(sentinelMtime, it.lastModified()) }
        assertNotNull(LocalPodcastStore(SplitFileLibraryPersistence(rootDir)).findEpisode(sampleEp.id))
        assertTrue(LocalPodcastStore(SplitFileLibraryPersistence(rootDir)).isLocallySaved(sampleEp.id))

        assertTrue(persistEpisodeFavoriteChange(reloaded, sampleEp, false))
        assertFalse(reloaded.isLocallySaved(sampleEp.id))
        archiveFiles.forEach { assertEquals(sentinelMtime, it.lastModified()) }
        assertFalse(LocalPodcastStore(SplitFileLibraryPersistence(rootDir)).isLocallySaved(sampleEp.id))
    }

    private fun sampleParsedFeed(
        slug: String,
        episodeCount: Int,
        withChapters: Boolean = false
    ): ParsedRssFeed {
        val feedUrl = "https://example.com/$slug/feed.xml"
        val showId = RssFeedParser.showIdForUrl(feedUrl)
        val show = PodcastItem(
            id = showId,
            type = "podcasts",
            title = "Show $slug",
            author = "Host $slug",
            artwork = "https://cdn.example.com/$slug.jpg",
            audio = "",
            description = "About $slug",
            duration = 0L,
            url = "https://example.com/$slug",
            showId = showId,
            feedUrl = feedUrl,
            pubDateMs = 1_000L
        )
        val episodes = (1..episodeCount).map { idx ->
            val guid = "$slug-ep-$idx"
            val audio = "https://cdn.example.com/$slug/$idx.mp3"
            val title = "$slug Episode $idx"
            PodcastItem(
                id = RssFeedParser.episodeIdFor(showId, guid, audio, title),
                type = "podcast-episodes",
                title = title,
                author = "Host $slug",
                artwork = show.artwork,
                audio = audio,
                description = "Notes for $title",
                duration = 1_200_000L,
                url = "https://example.com/$slug/$idx",
                showId = showId,
                feedUrl = feedUrl,
                guid = guid,
                pubDateMs = idx * 1_000L
            )
        }.reversed()
        val chapters = if (withChapters && episodes.isNotEmpty()) {
            mapOf(episodes.first().id to listOf(EpisodeChapter(0L, "Chapter 1")))
        } else {
            emptyMap()
        }
        return ParsedRssFeed(feedUrl, show, episodes, chapters)
    }

    private fun favoriteTestEpisode(id: String) = PodcastItem(
        id, "podcast-episodes", "Sample episode", "", "", "https://example.com/$id.mp3", "", 1000L
    )

    private class CountingLibraryPersistence(
        private val delegate: LocalLibraryPersistence
    ) : LocalLibraryPersistence {
        var saveCount = 0

        override fun load(): LocalLibrarySnapshot = delegate.load()

        override fun save(data: LocalLibrarySnapshot, requireVerified: Boolean) {
            saveCount += 1
            delegate.save(data, requireVerified)
        }

        override fun save(
            data: LocalLibrarySnapshot,
            requireVerified: Boolean,
            changedShowIds: Set<String>,
            removedShowIds: Set<String>
        ) {
            saveCount += 1
            delegate.save(data, requireVerified, changedShowIds, removedShowIds)
        }
    }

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
