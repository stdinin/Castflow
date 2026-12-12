package dev.podcast.nativeapp

import android.content.Context
import androidx.core.content.edit
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlaybackAudioConfig(
    val speed: Float = 1.0f,
    val skipSilence: Boolean = false,
    val loudnessBoost: Boolean = false,
    val monoAudio: Boolean = false
)

data class PlaybackSettingsState(
    val defaultSpeed: Float = 1.0f,
    val rewindSeconds: Int = 15,
    val forwardSeconds: Int = 30,
    val skipSilence: Boolean = false,
    val loudnessBoost: Boolean = false,
    val monoAudio: Boolean = false,
    val rewindAfterPause: Boolean = true,
    val autoDeletePlayedDownloads: Boolean = false,
    val continuousPlayback: Boolean = true
) {
    val globalAudioConfig: PlaybackAudioConfig
        get() = PlaybackAudioConfig(
            speed = defaultSpeed,
            skipSilence = skipSilence,
            loudnessBoost = loudnessBoost,
            monoAudio = monoAudio
        )
}

data class SleepTimerState(
    val active: Boolean = false,
    val remainingMs: Long = 0L,
    val totalMs: Long = 0L,
    val endOfEpisode: Boolean = false
)

object PlaybackRuntimeState {
    val sleepTimer = MutableStateFlow(SleepTimerState())
    val activeSpeed = MutableStateFlow(1.0f)
    val activeAudioConfig = MutableStateFlow(PlaybackAudioConfig())
    val activeShowId = MutableStateFlow("")
    val usingShowOverride = MutableStateFlow(false)
}

class PlaybackPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("playback-settings", Context.MODE_PRIVATE)
    private val legacyPrefs = context.getSharedPreferences("library-layout", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(read())
    val state: StateFlow<PlaybackSettingsState> = _state.asStateFlow()

    fun read(): PlaybackSettingsState {
        val storedSpeed = if (prefs.contains("defaultSpeed")) {
            prefs.getFloat("defaultSpeed", 1f)
        } else {
            legacyPrefs.getFloat("speed", 1f)
        }.coerceIn(MIN_SPEED, MAX_SPEED)
        return PlaybackSettingsState(
            defaultSpeed = storedSpeed,
            rewindSeconds = prefs.getInt("rewindSeconds", 15).coerceIn(5, 120),
            forwardSeconds = prefs.getInt("forwardSeconds", 30).coerceIn(5, 120),
            skipSilence = prefs.getBoolean("skipSilence", false),
            loudnessBoost = prefs.getBoolean("loudnessBoost", false),
            monoAudio = prefs.getBoolean("monoAudio", false),
            rewindAfterPause = prefs.getBoolean("rewindAfterPause", true),
            autoDeletePlayedDownloads = prefs.getBoolean("autoDeletePlayedDownloads", false),
            continuousPlayback = prefs.getBoolean("continuousPlayback", true)
        )
    }

    fun update(transform: (PlaybackSettingsState) -> PlaybackSettingsState): PlaybackSettingsState {
        val next = transform(_state.value).let {
            it.copy(
                defaultSpeed = it.defaultSpeed.coerceIn(MIN_SPEED, MAX_SPEED),
                rewindSeconds = it.rewindSeconds.coerceIn(5, 120),
                forwardSeconds = it.forwardSeconds.coerceIn(5, 120)
            )
        }
        prefs.edit {
            putFloat("defaultSpeed", next.defaultSpeed)
            putInt("rewindSeconds", next.rewindSeconds)
            putInt("forwardSeconds", next.forwardSeconds)
            putBoolean("skipSilence", next.skipSilence)
            putBoolean("loudnessBoost", next.loudnessBoost)
            putBoolean("monoAudio", next.monoAudio)
            putBoolean("rewindAfterPause", next.rewindAfterPause)
            putBoolean("autoDeletePlayedDownloads", next.autoDeletePlayedDownloads)
            putBoolean("continuousPlayback", next.continuousPlayback)
        }
        legacyPrefs.edit { putFloat("speed", next.defaultSpeed) }
        _state.value = next
        return next
    }

    companion object {
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 3.0f
        val speedPresets = listOf(0.8f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f)
        val seekIntervalOptions = listOf(5, 10, 15, 20, 30, 45, 60)
        val skipEdgeOptions = listOf(0, 15, 30, 45, 60, 90, 120, 180)
    }
}

internal fun resolveEffectiveAudioConfig(
    global: PlaybackAudioConfig,
    show: ShowSettings?
): PlaybackAudioConfig {
    val speed = show?.customSpeed?.takeIf { it in PlaybackPreferences.MIN_SPEED..PlaybackPreferences.MAX_SPEED }
        ?: global.speed
    return if (show?.useCustomEffects == true) {
        PlaybackAudioConfig(
            speed = speed,
            skipSilence = show.skipSilence,
            loudnessBoost = show.loudnessBoost,
            monoAudio = show.monoAudio
        )
    } else {
        global.copy(speed = speed)
    }
}

internal fun smartRewindPositionMs(
    currentPositionMs: Long,
    pausedElapsedMs: Long,
    enabled: Boolean
): Long {
    if (!enabled || currentPositionMs <= 0L || pausedElapsedMs <= 0L) {
        return currentPositionMs.coerceAtLeast(0L)
    }
    val rewindMs = when {
        pausedElapsedMs >= 86_400_000L -> 20_000L
        pausedElapsedMs >= 3_600_000L -> 10_000L
        pausedElapsedMs >= 60_000L -> 3_000L
        else -> 0L
    }
    return (currentPositionMs - rewindMs).coerceAtLeast(0L)
}

internal fun sleepFadeVolume(remainingMs: Long): Float {
    if (remainingMs <= 0L) return 0f
    if (remainingMs >= 10_000L) return 1f
    return (remainingMs / 10_000f).coerceIn(0.08f, 1f)
}

internal fun formatSpeedLabel(speed: Float): String {
    val rounded = (kotlin.math.round(speed * 20f) / 20f).coerceIn(0.5f, 3.0f)
    val text = when {
        kotlin.math.abs(rounded - rounded.toInt()) < 0.001f -> String.format(Locale.US, "%.1f", rounded)
        kotlin.math.abs(rounded * 10f - kotlin.math.round(rounded * 10f)) < 0.01f ->
            String.format(Locale.US, "%.1f", rounded)
        else -> String.format(Locale.US, "%.2f", rounded)
    }
    return "${text}×"
}
