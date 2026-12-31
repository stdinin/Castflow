package dev.podcast.nativeapp

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProgressStoreTest {
    private fun checkpoint(time: String, position: Long = 1000) = JSONObject()
        .put("recordedAtTimestamp", time).put("positionInMilliseconds", position)

    @Test fun newerLocalCheckpointSurvivesRemoteRead() {
        val local = checkpoint("2026-01-02T00:00:00Z")
        assertSame(local, ProgressStore.newerProgress(local, checkpoint("2026-01-01T00:00:00Z")))
        assertSame(local, ProgressStore.newerProgress(local, checkpoint("invalid")))
        assertSame(local, ProgressStore.newerProgress(local, checkpoint("2026-01-02T00:00:00Z")))
    }

    @Test fun newerRemoteCheckpointWins() {
        val remote = checkpoint("2026-01-03T00:00:00Z", 2400)
        val result = ProgressStore.newerProgress(checkpoint("invalid"), remote)
        assertEquals(2400L, ProgressStore.resumePosition(result))
    }

    @Test fun invalidOrCompletedPositionStartsAtZero() {
        assertEquals(0L, ProgressStore.resumePosition(null))
        assertEquals(0L, ProgressStore.resumePosition(checkpoint("", -100)))
        assertEquals(0L, ProgressStore.resumePosition(checkpoint("").put("completed", true)))
    }

    @Test fun pendingRecordsIncludeOnlyUnsyncedCheckpoints() {
        val pending = checkpoint("2026-01-03T00:00:00Z").put("pending", true)
        val synced = checkpoint("2026-01-04T00:00:00Z").put("pending", false)
        val records = pendingProgressRecords(mapOf("1" to pending.toString(), "2" to synced.toString(), "3" to "invalid"))
        assertEquals(listOf("1"), records.map { it.first })
        assertEquals(true, records.single().second.optBoolean("pending"))
    }

    @Test fun onlyMatchingTimestampClearsPendingFlag() {
        val latest = checkpoint("2026-01-03T00:00:00Z").put("pending", true)
        assertEquals(false, markProgressSynced(latest, "2026-01-03T00:00:00Z")?.optBoolean("pending"))
        assertEquals(null, markProgressSynced(latest, "2026-01-02T00:00:00Z"))
    }

    @Test fun nullInputsHandledSafely() {
        val local = checkpoint("2026-01-03T00:00:00Z", 5_000).put("pending", true)
        val remote = checkpoint("2026-01-03T00:00:00Z", 8_000)
        assertNull(ProgressStore.resolveProgressConflict(null, null))
        assertSame(local, ProgressStore.resolveProgressConflict(local, null))
        val adopted = ProgressStore.resolveProgressConflict(null, remote)
        assertNotNull(adopted)
        assertEquals(8_000L, adopted?.optLong("positionInMilliseconds"))
        assertEquals(false, adopted?.optBoolean("pending", true))
    }

    @Test fun offlinePendingLocalSurvivesOlderOrClockSkewedRemote() {
        val local = checkpoint("2026-01-03T10:00:00Z", 50_000).put("pending", true)
        val olderRemote = checkpoint("2026-01-03T09:59:00Z", 90_000)
        val skewedWithinTolerance = checkpoint("2026-01-03T10:00:03Z", 90_000)
        val skewedAtBoundary = checkpoint("2026-01-03T10:00:05Z", 90_000)

        assertSame(local, ProgressStore.resolveProgressConflict(local, olderRemote))
        assertSame(local, ProgressStore.resolveProgressConflict(local, skewedWithinTolerance))
        assertSame(local, ProgressStore.resolveProgressConflict(local, skewedAtBoundary))
        assertSame(local, ProgressStore.newerProgress(local, skewedWithinTolerance))
    }

    @Test fun remoteNewerBeyondClockSkewOverridesPendingLocalAndClearsPending() {
        val local = checkpoint("2026-01-03T10:00:00Z", 50_000).put("pending", true)
        val remote = checkpoint("2026-01-03T10:00:05.001Z", 120_000)

        val resolved = ProgressStore.resolveProgressConflict(local, remote)
        assertNotNull(resolved)
        assertNotSame(local, resolved)
        assertEquals(120_000L, resolved?.optLong("positionInMilliseconds"))
        assertEquals(false, resolved?.optBoolean("pending", true))
    }

    @Test fun syncedEqualTimestampPrefersCompletedThenLargerPosition() {
        val ts = "2026-01-03T10:00:00Z"
        val localIncomplete = checkpoint(ts, 30_000).put("pending", false).put("completed", false)
        val remoteCompleted = checkpoint(ts, 20_000).put("completed", true)
        val completedWin = ProgressStore.resolveProgressConflict(localIncomplete, remoteCompleted)
        assertEquals(true, completedWin?.optBoolean("completed"))
        assertEquals(false, completedWin?.optBoolean("pending", true))

        val localCompleted = checkpoint(ts, 20_000).put("pending", false).put("completed", true)
        val remoteIncomplete = checkpoint(ts, 90_000).put("completed", false)
        assertSame(localCompleted, ProgressStore.resolveProgressConflict(localCompleted, remoteIncomplete))

        val remoteFurther = checkpoint(ts, 45_000).put("completed", false)
        val positionWin = ProgressStore.resolveProgressConflict(localIncomplete, remoteFurther)
        assertEquals(45_000L, positionWin?.optLong("positionInMilliseconds"))
        assertEquals(false, positionWin?.optBoolean("pending", true))

        val remoteBehind = checkpoint(ts, 10_000).put("completed", false)
        assertSame(localIncomplete, ProgressStore.resolveProgressConflict(localIncomplete, remoteBehind))
    }

    @Test fun remoteWinAlwaysClearsPendingFlag() {
        val local = checkpoint("2026-01-02T00:00:00Z", 10_000).put("pending", false)
        val remote = checkpoint("2026-01-03T00:00:00Z", 25_000).put("pending", true)
        val resolved = ProgressStore.newerProgress(local, remote)
        assertNotNull(resolved)
        assertEquals(25_000L, resolved?.optLong("positionInMilliseconds"))
        assertEquals(false, resolved?.optBoolean("pending", true))
        // Ensure original remote JSONObject was not mutated.
        assertEquals(true, remote.optBoolean("pending"))
    }

    @Test fun hasPendingProgressRecordsFiltersToUnsyncedAppleCatalogIds() {
        val pending = checkpoint("2026-01-03T00:00:00Z").put("pending", true).toString()
        val synced = checkpoint("2026-01-04T00:00:00Z").put("pending", false).toString()

        assertFalse(hasPendingProgressRecords(emptyMap<String, Any>()))
        assertFalse(hasPendingProgressRecords(mapOf("12345" to synced, "rss:ep-1" to pending, "99" to "broken")))
        assertTrue(hasPendingProgressRecords(mapOf("12345" to pending, "67890" to synced)))
    }
}
