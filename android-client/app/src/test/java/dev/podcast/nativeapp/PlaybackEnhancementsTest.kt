package dev.podcast.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackEnhancementsTest {
    @Test fun resolvesEffectiveAudioConfigWithAndWithoutShowOverride() {
        val global = PlaybackAudioConfig(
            speed = 1.25f,
            skipSilence = true,
            loudnessBoost = false,
            monoAudio = false
        )
        assertEquals(global, resolveEffectiveAudioConfig(global, null))

        val speedOnlyOverride = ShowSettings(showId = "s1", customSpeed = 1.75f, useCustomEffects = false)
        assertEquals(
            global.copy(speed = 1.75f),
            resolveEffectiveAudioConfig(global, speedOnlyOverride)
        )

        val fullOverride = ShowSettings(
            showId = "s2",
            customSpeed = 2.0f,
            useCustomEffects = true,
            skipSilence = false,
            loudnessBoost = true,
            monoAudio = true
        )
        assertEquals(
            PlaybackAudioConfig(speed = 2.0f, skipSilence = false, loudnessBoost = true, monoAudio = true),
            resolveEffectiveAudioConfig(global, fullOverride)
        )
    }

    @Test fun smartRewindScalesWithPauseDurationAndClampsAtZero() {
        assertEquals(50_000L, smartRewindPositionMs(50_000L, 120_000L, enabled = false))
        assertEquals(50_000L, smartRewindPositionMs(50_000L, 30_000L, enabled = true))
        assertEquals(47_000L, smartRewindPositionMs(50_000L, 65_000L, enabled = true))
        assertEquals(40_000L, smartRewindPositionMs(50_000L, 3_600_000L, enabled = true))
        assertEquals(30_000L, smartRewindPositionMs(50_000L, 90_000_000L, enabled = true))
        assertEquals(0L, smartRewindPositionMs(5_000L, 90_000_000L, enabled = true))
    }

    @Test fun sleepFadeVolumeDecreasesSmoothlyInLastTenSeconds() {
        assertEquals(1f, sleepFadeVolume(20_000L), 0.001f)
        assertEquals(1f, sleepFadeVolume(10_000L), 0.001f)
        assertEquals(0.5f, sleepFadeVolume(5_000L), 0.001f)
        assertEquals(0.08f, sleepFadeVolume(200L), 0.001f)
        assertEquals(0f, sleepFadeVolume(0L), 0.001f)
    }

    @Test fun formatsSpeedLabelsAndCalculatesRemainingQueueDuration() {
        assertEquals("1.0×", formatSpeedLabel(1.0f))
        assertEquals("1.25×", formatSpeedLabel(1.25f))
        assertEquals("1.5×", formatSpeedLabel(1.5f))
        assertEquals("3.0×", formatSpeedLabel(3.4f))
        assertEquals("0.5×", formatSpeedLabel(0.2f))

        val remaining = remainingQueueDurationMs(
            durationsMs = listOf(600_000L, 1_200_000L, 600_000L),
            currentIndex = 1,
            currentPositionMs = 300_000L,
            speed = 1.5f
        )
        // (1_200_000 - 300_000 + 600_000) / 1.5 = 1_500_000 / 1.5 = 1_000_000
        assertEquals(1_000_000L, remaining)
    }

    @Test fun downloadFileNameHandlesAppleAndRssEpisodeIdsSafely() {
        assertTrue(isAppleCatalogId("1000678901"))
        assertFalse(isAppleCatalogId("rssep_0123456789abcdef"))
        assertEquals("1000678901.audio", downloadFileName("1000678901"))
        val rssFile = downloadFileName("rssep_0123456789abcdef")
        assertTrue(rssFile.startsWith("ep_"))
        assertTrue(rssFile.endsWith(".audio"))
        assertFalse(rssFile.contains("/"))
    }
}
