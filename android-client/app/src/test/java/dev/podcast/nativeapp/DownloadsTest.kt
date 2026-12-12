package dev.podcast.nativeapp

import android.app.DownloadManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsTest {
    private val item = PodcastItem(
        "123",
        "podcast-episodes",
        "Episode",
        "Publisher",
        "https://example.com/art.jpg",
        "https://example.com/audio.mp3",
        "",
        60_000,
        showId = "456"
    )

    @Test
    fun downloadRecordRoundTripsShowId() {
        val restored = downloadItem(item.id, downloadRecord(item, 99))
        assertEquals("456", restored.showId)
        assertEquals(item.audio, restored.audio)
    }

    @Test
    fun preservesShowNotesForOfflinePlayback() {
        val episode = item.copy(description = "00:00 Intro\n02:00 Topic")
        assertEquals(episode.description, downloadItem(item.id, downloadRecord(episode, 99)).description)
    }

    @Test
    fun legacyDownloadRecordWithoutShowIdRemainsReadable() {
        val legacy = org.json.JSONObject()
            .put("downloadId", 99)
            .put("title", item.title)
            .put("author", item.author)
            .put("audio", item.audio)
        assertEquals("", downloadItem(item.id, legacy).showId)
    }

    @Test
    fun onlyLiveOrCompletedManagerStatusesBlockRetry() {
        assertTrue(isLiveDownloadStatus(DownloadManager.STATUS_PENDING))
        assertTrue(isLiveDownloadStatus(DownloadManager.STATUS_RUNNING))
        assertTrue(isLiveDownloadStatus(DownloadManager.STATUS_PAUSED))
        assertTrue(isLiveDownloadStatus(DownloadManager.STATUS_SUCCESSFUL))
        assertFalse(isLiveDownloadStatus(DownloadManager.STATUS_FAILED))
        assertFalse(isLiveDownloadStatus(null))
    }
}
