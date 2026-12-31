package dev.podcast.nativeapp

import androidx.media3.common.PlaybackException
import org.junit.Assert.*
import org.junit.Test

class PlaybackRecoveryTest {

    @Test fun classifiesRecoverableAndNonRecoverableErrors() {
        assertTrue(PlaybackRecoveryPolicy.isRecoverableError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertTrue(PlaybackRecoveryPolicy.isRecoverableError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertTrue(PlaybackRecoveryPolicy.isRecoverableError(PlaybackException.ERROR_CODE_IO_UNSPECIFIED))
        assertTrue(PlaybackRecoveryPolicy.isRecoverableError(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE))

        for (status in listOf(408, 429, 500, 502, 503, 504)) {
            assertTrue(
                "Expected HTTP $status to be recoverable",
                PlaybackRecoveryPolicy.isRecoverableError(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, status)
            )
        }

        for (status in listOf(400, 401, 403, 404, 410, null)) {
            assertFalse(
                "Expected HTTP $status to be non-recoverable",
                PlaybackRecoveryPolicy.isRecoverableError(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, status)
            )
        }

        assertFalse(PlaybackRecoveryPolicy.isRecoverableError(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        assertFalse(PlaybackRecoveryPolicy.isRecoverableError(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
        assertFalse(PlaybackRecoveryPolicy.isRecoverableError(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
        assertFalse(PlaybackRecoveryPolicy.isRecoverableError(PlaybackException.ERROR_CODE_DECODING_FAILED))
    }

    @Test fun exponentialBackoffScheduleCapsAtThreeTimedAttempts() {
        val policy = PlaybackRecoveryPolicy()

        val d1 = policy.onError(
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            wantsPlayback = true,
            mediaId = "ep-1",
            positionMs = 42_000L
        )
        assertEquals(PlaybackRecoveryPolicy.Decision.RetryAfter(2_000L, 1), d1)
        assertTrue(policy.pendingRecovery)
        assertEquals("ep-1", policy.pendingRecoveryMediaId)
        assertEquals(42_000L, policy.pendingRecoveryPositionMs)

        // Subsequent errors during failed re-prepare may report position 0; keep saved position.
        val d2 = policy.onError(
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            wantsPlayback = true,
            mediaId = "ep-1",
            positionMs = 0L
        )
        assertEquals(PlaybackRecoveryPolicy.Decision.RetryAfter(5_000L, 2), d2)
        assertEquals(42_000L, policy.pendingRecoveryPositionMs)

        val d3 = policy.onError(
            errorCode = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            httpStatusCode = 503,
            wantsPlayback = true,
            mediaId = "ep-1",
            positionMs = 0L
        )
        assertEquals(PlaybackRecoveryPolicy.Decision.RetryAfter(10_000L, 3), d3)
        assertEquals(3, policy.timedAttempts)

        val d4 = policy.onError(
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            wantsPlayback = true,
            mediaId = "ep-1",
            positionMs = 0L
        )
        assertEquals(PlaybackRecoveryPolicy.Decision.WaitForNetwork, d4)
        assertTrue(policy.pendingRecovery)
        assertEquals(42_000L, policy.pendingRecoveryPositionMs)
    }

    @Test fun nonRecoverableOrPausedPlaybackGivesUpAndResets() {
        val policy = PlaybackRecoveryPolicy()
        policy.onError(
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            wantsPlayback = true,
            mediaId = "ep-1",
            positionMs = 15_000L
        )
        assertTrue(policy.pendingRecovery)

        val forbidden = policy.onError(
            errorCode = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            httpStatusCode = 403,
            wantsPlayback = true,
            mediaId = "ep-1",
            positionMs = 15_000L
        )
        assertEquals(PlaybackRecoveryPolicy.Decision.GiveUp, forbidden)
        assertFalse(policy.pendingRecovery)
        assertEquals(0, policy.timedAttempts)

        val paused = policy.onError(
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            wantsPlayback = false,
            mediaId = "ep-1",
            positionMs = 15_000L
        )
        assertEquals(PlaybackRecoveryPolicy.Decision.GiveUp, paused)
        assertFalse(policy.pendingRecovery)
    }

    @Test fun resetsOnPlaybackRecoveredAndMediaItemChanged() {
        val policy = PlaybackRecoveryPolicy()
        policy.onError(
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            wantsPlayback = true,
            mediaId = "ep-1",
            positionMs = 90_000L
        )
        policy.onError(
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            wantsPlayback = true,
            mediaId = "ep-1",
            positionMs = 90_000L
        )
        assertEquals(2, policy.timedAttempts)

        // Same media item transition does not wipe recovery state.
        policy.onMediaItemChanged("ep-1")
        assertTrue(policy.pendingRecovery)
        assertEquals(2, policy.timedAttempts)

        // Playback succeeding resets attempts so next disconnect starts fresh at 2_000ms.
        policy.onPlaybackRecovered()
        assertFalse(policy.pendingRecovery)
        assertEquals(0, policy.timedAttempts)
        assertNull(policy.pendingRecoveryMediaId)
        assertEquals(0L, policy.pendingRecoveryPositionMs)

        val fresh = policy.onError(
            errorCode = PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            wantsPlayback = true,
            mediaId = "ep-1",
            positionMs = 120_000L
        )
        assertEquals(PlaybackRecoveryPolicy.Decision.RetryAfter(2_000L, 1), fresh)

        // Switching to a different episode cancels pending recovery.
        policy.onMediaItemChanged("ep-2")
        assertFalse(policy.pendingRecovery)
        assertEquals(0, policy.timedAttempts)
    }

    @Test fun networkAvailableTriggersImmediateRecoveryEvenAfterExhaustedRetries() {
        val policy = PlaybackRecoveryPolicy()
        assertFalse(policy.onNetworkAvailable())

        // Exhaust all 3 timed retries.
        repeat(3) {
            assertTrue(
                policy.onError(
                    errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    wantsPlayback = true,
                    mediaId = "ep-9",
                    positionMs = 64_000L
                ) is PlaybackRecoveryPolicy.Decision.RetryAfter
            )
        }
        assertEquals(
            PlaybackRecoveryPolicy.Decision.WaitForNetwork,
            policy.onError(
                errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                wantsPlayback = true,
                mediaId = "ep-9",
                positionMs = 0L
            )
        )

        // Network returns -> immediate recovery allowed, saved position intact, backoff budget refreshed.
        assertTrue(policy.onNetworkAvailable())
        assertTrue(policy.pendingRecovery)
        assertEquals("ep-9", policy.pendingRecoveryMediaId)
        assertEquals(64_000L, policy.pendingRecoveryPositionMs)
        assertEquals(0, policy.timedAttempts)

        // If that immediate attempt still hits a transient error, timed backoff starts cleanly from 2_000ms.
        val retryAfterNetwork = policy.onError(
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            wantsPlayback = true,
            mediaId = "ep-9",
            positionMs = 0L
        )
        assertEquals(PlaybackRecoveryPolicy.Decision.RetryAfter(2_000L, 1), retryAfterNetwork)
        assertEquals(64_000L, policy.pendingRecoveryPositionMs)
    }
}
