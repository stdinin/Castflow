package dev.podcast.nativeapp

import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal const val EXTRA_SHOW_ID = "castflow.showId"
internal const val EXTRA_FEED_URL = "castflow.feedUrl"
internal const val EXTRA_GUID = "castflow.guid"
internal const val EXTRA_DURATION = "castflow.duration"
internal const val EXTRA_URL = "castflow.url"
internal const val EXTRA_PUB_DATE = "castflow.pubDateMs"
internal const val EXTRA_CHAPTERS_URL = "castflow.chaptersUrl"

internal fun buildPodcastMediaItem(item: PodcastItem, resolvedAudioUri: String = item.audio): MediaItem {
    val extras = Bundle().apply {
        putString(EXTRA_SHOW_ID, item.showId)
        putString(EXTRA_FEED_URL, item.feedUrl)
        putString(EXTRA_GUID, item.guid)
        putLong(EXTRA_DURATION, item.duration)
        putString(EXTRA_URL, item.url)
        putLong(EXTRA_PUB_DATE, item.pubDateMs)
        putString(EXTRA_CHAPTERS_URL, item.chaptersUrl)
    }
    return MediaItem.Builder()
        .setMediaId(item.id)
        .setUri(resolvedAudioUri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(item.title)
                .setArtist(item.author)
                .setArtworkUri(item.artwork.toUri())
                .setExtras(extras)
                .build()
        )
        .build()
}

internal fun MediaItem.toPodcastItem(durationFallback: Long = 0L): PodcastItem {
    val meta = mediaMetadata
    val extras = meta.extras
    val duration = extras?.getLong(EXTRA_DURATION, 0L)?.takeIf { it > 0L }
        ?: durationFallback.coerceAtLeast(0L)
    return PodcastItem(
        id = mediaId,
        type = "podcast-episodes",
        title = meta.title?.toString().orEmpty(),
        author = meta.artist?.toString().orEmpty(),
        artwork = meta.artworkUri?.toString().orEmpty(),
        audio = localConfiguration?.uri?.toString().orEmpty(),
        description = "",
        duration = duration,
        url = extras?.getString(EXTRA_URL).orEmpty(),
        showId = extras?.getString(EXTRA_SHOW_ID).orEmpty(),
        feedUrl = extras?.getString(EXTRA_FEED_URL).orEmpty(),
        guid = extras?.getString(EXTRA_GUID).orEmpty(),
        pubDateMs = extras?.getLong(EXTRA_PUB_DATE, 0L) ?: 0L,
        chaptersUrl = extras?.getString(EXTRA_CHAPTERS_URL).orEmpty()
    )
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class MonoDownmixAudioProcessor : BaseAudioProcessor() {
    @Volatile
    var monoEnabled: Boolean = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount == 2) {
            inputAudioFormat
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val output = replaceOutputBuffer(remaining)
        if (!monoEnabled) {
            output.put(inputBuffer)
            output.flip()
            return
        }
        while (inputBuffer.remaining() >= 4) {
            val left = inputBuffer.short.toInt()
            val right = inputBuffer.short.toInt()
            val mixed = ((left + right) / 2).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            output.putShort(mixed)
            output.putShort(mixed)
        }
        while (inputBuffer.hasRemaining()) {
            output.put(inputBuffer.get())
        }
        output.flip()
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaSessionService() {
    companion object {
        var active: PlaybackService? = null
            private set
    }

    private data class QueueItemSnapshot(
        val id: String,
        val uri: String,
        val title: String?,
        val author: String?,
        val artwork: String?,
        val showId: String = "",
        val feedUrl: String = "",
        val guid: String = "",
        val duration: Long = 0L,
        val url: String = "",
        val pubDateMs: Long = 0L,
        val chaptersUrl: String = ""
    )

    private data class QueueSnapshot(
        val includeItems: Boolean,
        val items: List<QueueItemSnapshot>,
        val index: Int,
        val position: Long
    )

    private val handler = Handler(Looper.getMainLooper())
    private val monoProcessor = MonoDownmixAudioProcessor()
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var loudnessSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var session: MediaSession? = null
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncLock = Mutex()
    private val graph by lazy { CastflowGraph.get(this) }
    private val progress by lazy { graph.progress }
    private val api by lazy { graph.api }
    private val localStore by lazy { graph.localStore }
    private val playbackPrefs by lazy { graph.playbackPreferences }
    private val downloads by lazy { graph.downloads }

    private var sleepDeadlineElapsedMs: Long = 0L
    private var sleepTotalMs: Long = 0L
    private var sleepEndOfEpisode: Boolean = false
    private var lastPausedAtMs: Long = 0L
    private var lastSkippedIntroMediaId: String? = null
    private var lastSkippedEndingMediaId: String? = null
    private var lastActiveMediaId: String? = null
    private var lastActiveDurationMs: Long = 0L
    private var temporarySpeed: Float? = null

    private val sleepTick = object : Runnable {
        override fun run() {
            val player = session?.player ?: return
            if (sleepDeadlineElapsedMs <= 0L) return
            val remaining = (sleepDeadlineElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            if (remaining <= 0L) {
                cancelSleepInternal(restoreVolume = true)
                player.pause()
                return
            }
            player.volume = sleepFadeVolume(remaining)
            PlaybackRuntimeState.sleepTimer.value = SleepTimerState(
                active = true,
                remainingMs = remaining,
                totalMs = sleepTotalMs,
                endOfEpisode = false
            )
            handler.postDelayed(this, 1_000L)
        }
    }

    private val playbackMonitorTick = object : Runnable {
        override fun run() {
            val player = session?.player ?: return
            if (!player.isPlaying) return
            checkSkipEnding(player)
            handler.postDelayed(this, 1_000L)
        }
    }

    fun setSleep(minutes: Int) {
        handler.post {
            handler.removeCallbacks(sleepTick)
            sleepEndOfEpisode = false
            if (minutes <= 0) {
                cancelSleepInternal(restoreVolume = true)
                return@post
            }
            val durationMs = minutes * 60_000L
            sleepTotalMs = durationMs
            sleepDeadlineElapsedMs = SystemClock.elapsedRealtime() + durationMs
            session?.player?.volume = 1f
            PlaybackRuntimeState.sleepTimer.value = SleepTimerState(
                active = true,
                remainingMs = durationMs,
                totalMs = durationMs,
                endOfEpisode = false
            )
            handler.postDelayed(sleepTick, 1_000L)
        }
    }

    fun extendSleep(deltaMinutes: Int) {
        handler.post {
            if (deltaMinutes <= 0) return@post
            val addMs = deltaMinutes * 60_000L
            if (sleepDeadlineElapsedMs > 0L) {
                sleepDeadlineElapsedMs += addMs
                sleepTotalMs += addMs
                val remaining = (sleepDeadlineElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                session?.player?.volume = sleepFadeVolume(remaining)
                PlaybackRuntimeState.sleepTimer.value = SleepTimerState(
                    active = true,
                    remainingMs = remaining,
                    totalMs = sleepTotalMs,
                    endOfEpisode = false
                )
            } else {
                setSleep(deltaMinutes)
            }
        }
    }

    fun setSleepEndOfEpisode() {
        handler.post {
            handler.removeCallbacks(sleepTick)
            sleepDeadlineElapsedMs = 0L
            sleepTotalMs = 0L
            sleepEndOfEpisode = true
            session?.player?.volume = 1f
            PlaybackRuntimeState.sleepTimer.value = SleepTimerState(
                active = true,
                remainingMs = 0L,
                totalMs = 0L,
                endOfEpisode = true
            )
        }
    }

    fun setTemporarySpeed(speed: Float) {
        handler.post {
            temporarySpeed = speed.coerceIn(PlaybackPreferences.MIN_SPEED, PlaybackPreferences.MAX_SPEED)
            applyAudioPreferences()
        }
    }

    fun applyAudioPreferences() {
        handler.post {
            val player = session?.player as? ExoPlayer ?: return@post
            val currentItem = player.currentMediaItem?.toPodcastItem(player.duration.coerceAtLeast(0L))
            val showId = currentItem?.showId.orEmpty()
            val showSettings = showId.takeIf(String::isNotBlank)?.let(localStore::showSettings)
            val resolved = resolveEffectiveAudioConfig(playbackPrefs.read().globalAudioConfig, showSettings)
            val effectiveSpeed = temporarySpeed ?: resolved.speed
            player.setPlaybackSpeed(effectiveSpeed)
            player.skipSilenceEnabled = resolved.skipSilence
            monoProcessor.monoEnabled = resolved.monoAudio
            applyLoudness(player.audioSessionId, resolved.loudnessBoost)
            PlaybackRuntimeState.activeSpeed.value = effectiveSpeed
            PlaybackRuntimeState.activeAudioConfig.value = resolved.copy(speed = effectiveSpeed)
            PlaybackRuntimeState.activeShowId.value = showId
            PlaybackRuntimeState.usingShowOverride.value =
                showSettings?.useCustomEffects == true || showSettings?.customSpeed != null
        }
    }

    private fun cancelSleepInternal(restoreVolume: Boolean) {
        handler.removeCallbacks(sleepTick)
        sleepDeadlineElapsedMs = 0L
        sleepTotalMs = 0L
        sleepEndOfEpisode = false
        if (restoreVolume) session?.player?.volume = 1f
        PlaybackRuntimeState.sleepTimer.value = SleepTimerState()
    }

    private fun applyLoudness(audioSessionId: Int, enabled: Boolean) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) return
        runCatching {
            if (loudnessEnhancer == null || loudnessSessionId != audioSessionId) {
                loudnessEnhancer?.release()
                loudnessEnhancer = LoudnessEnhancer(audioSessionId)
                loudnessSessionId = audioSessionId
            }
            loudnessEnhancer?.apply {
                setTargetGain(if (enabled) 900 else 0)
                setEnabled(enabled)
            }
        }
    }

    private fun checkSkipIntro(player: Player) {
        val media = player.currentMediaItem ?: return
        if (lastSkippedIntroMediaId == media.mediaId) return
        val showId = media.mediaMetadata.extras?.getString(EXTRA_SHOW_ID).orEmpty()
        if (showId.isBlank()) return
        val skipIntroMs = localStore.showSettings(showId).skipIntroSeconds * 1_000L
        if (skipIntroMs <= 0L) return
        val duration = player.duration.coerceAtLeast(0L)
        if (player.currentPosition in 0L until skipIntroMs && (duration <= 0L || skipIntroMs < duration - 5_000L)) {
            lastSkippedIntroMediaId = media.mediaId
            player.seekTo(skipIntroMs)
        }
    }

    private fun checkSkipEnding(player: Player) {
        val media = player.currentMediaItem ?: return
        if (lastSkippedEndingMediaId == media.mediaId) return
        val showId = media.mediaMetadata.extras?.getString(EXTRA_SHOW_ID).orEmpty()
        if (showId.isBlank()) return
        val skipEndMs = localStore.showSettings(showId).skipEndingSeconds * 1_000L
        if (skipEndMs <= 0L) return
        val duration = player.duration
        if (duration <= skipEndMs + 5_000L) return
        val remaining = duration - player.currentPosition
        if (remaining in 1L..skipEndMs) {
            lastSkippedEndingMediaId = media.mediaId
            val completedId = media.mediaId
            progress.markCompleted(completedId, duration, true)
            maybeAutoDeleteDownload(completedId)
            if (sleepEndOfEpisode) {
                cancelSleepInternal(restoreVolume = true)
                player.pause()
                return
            }
            if (playbackPrefs.read().continuousPlayback && player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
            } else {
                player.pause()
            }
        }
    }

    private fun maybeAutoDeleteDownload(episodeId: String) {
        if (episodeId.isBlank()) return
        if (!playbackPrefs.read().autoDeletePlayedDownloads) return
        if (localStore.isLocallySaved(episodeId)) return
        syncScope.launch {
            runCatching { downloads.remove(episodeId) }
        }
    }

    private fun captureQueue(includeItems: Boolean): QueueSnapshot? {
        val p = session?.player ?: return null
        val items = if (includeItems) {
            buildList {
                for (i in 0 until p.mediaItemCount) {
                    val media = p.getMediaItemAt(i)
                    val uri = media.localConfiguration?.uri ?: continue
                    val extras = media.mediaMetadata.extras
                    add(
                        QueueItemSnapshot(
                            id = media.mediaId,
                            uri = uri.toString(),
                            title = media.mediaMetadata.title?.toString(),
                            author = media.mediaMetadata.artist?.toString(),
                            artwork = media.mediaMetadata.artworkUri?.toString(),
                            showId = extras?.getString(EXTRA_SHOW_ID).orEmpty(),
                            feedUrl = extras?.getString(EXTRA_FEED_URL).orEmpty(),
                            guid = extras?.getString(EXTRA_GUID).orEmpty(),
                            duration = extras?.getLong(EXTRA_DURATION, 0L) ?: 0L,
                            url = extras?.getString(EXTRA_URL).orEmpty(),
                            pubDateMs = extras?.getLong(EXTRA_PUB_DATE, 0L) ?: 0L,
                            chaptersUrl = extras?.getString(EXTRA_CHAPTERS_URL).orEmpty()
                        )
                    )
                }
            }
        } else {
            emptyList()
        }
        return QueueSnapshot(
            includeItems = includeItems,
            items = items,
            index = p.currentMediaItemIndex.coerceAtLeast(0),
            position = p.currentPosition.coerceAtLeast(0)
        )
    }

    private fun writeQueue(snapshot: QueueSnapshot) {
        getSharedPreferences("playback-queue", MODE_PRIVATE).edit {
            if (snapshot.includeItems) {
                val items = JSONArray()
                snapshot.items.forEach { item ->
                    items.put(
                        JSONObject()
                            .put("id", item.id)
                            .put("uri", item.uri)
                            .put("title", item.title)
                            .put("author", item.author)
                            .put("artwork", item.artwork)
                            .put("showId", item.showId)
                            .put("feedUrl", item.feedUrl)
                            .put("guid", item.guid)
                            .put("duration", item.duration)
                            .put("url", item.url)
                            .put("pubDateMs", item.pubDateMs)
                            .put("chaptersUrl", item.chaptersUrl)
                    )
                }
                putString("items", items.toString())
            }
            putInt("index", snapshot.index).putLong("position", snapshot.position)
        }
    }

    private fun checkpoint(includeQueueItems: Boolean = false, bounded: Boolean = false): Job? {
        val player = session?.player ?: return null
        val queue = captureQueue(includeQueueItems)
        val currentMedia = player.currentMediaItem
        val id = currentMedia?.mediaId?.takeIf(String::isNotBlank)
        val currentPos = player.currentPosition.coerceAtLeast(0L)
        val completed = player.playbackState == Player.STATE_ENDED
        val value = if (id != null && (currentPos > 0 || completed)) {
            progress.record(id, currentPos, completed)
        } else null
        val historyItem = currentMedia?.toPodcastItem(player.duration.coerceAtLeast(0L))
        val signedIn = graph.mediaUserToken() != null
        return syncScope.launch {
            syncLock.withLock {
                queue?.let { writeQueue(it) }
                if (historyItem != null && currentPos > 3_000L) {
                    localStore.recordPlaybackHistory(historyItem)
                }
                if (signedIn) {
                    val sync = suspend {
                        if (id != null && value != null && isAppleCatalogId(id)) {
                            runCatching { progress.sync(id, value, api) }
                        }
                        runCatching { progress.flushPending(api) }
                        Unit
                    }
                    if (bounded) withTimeoutOrNull(5_000) { sync() } else sync()
                }
            }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (session?.player?.isPlaying == true) {
                checkpoint()
                handler.postDelayed(this, 15_000L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        active = this
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setAudioProcessors(arrayOf(monoProcessor))
                    .build()
            }
        }
        val player = ExoPlayer.Builder(this, renderersFactory).build()
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .build(),
            true
        )
        player.setHandleAudioBecomingNoisy(true)
        val activity = android.app.PendingIntent.getActivity(
            this,
            1,
            android.content.Intent(this, MainActivity::class.java)
                .setAction("dev.podcast.OPEN_PLAYER")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(activity)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo
                ): MediaSession.ConnectionResult {
                    return if (controller.packageName == packageName || controller.isTrusted) {
                        super.onConnect(session, controller)
                    } else {
                        MediaSession.ConnectionResult.reject()
                    }
                }
            })
            .build()
        runCatching {
            val prefs = getSharedPreferences("playback-queue", MODE_PRIVATE)
            val restored = JSONArray(prefs.getString("items", "[]")).items().map { item ->
                val podcastItem = PodcastItem(
                    id = item.getString("id"),
                    type = "podcast-episodes",
                    title = item.optString("title"),
                    author = item.optString("author"),
                    artwork = item.optString("artwork"),
                    audio = item.getString("uri"),
                    description = "",
                    duration = item.optLong("duration", 0L),
                    url = item.optString("url"),
                    showId = item.optString("showId"),
                    feedUrl = item.optString("feedUrl"),
                    guid = item.optString("guid"),
                    pubDateMs = item.optLong("pubDateMs", 0L),
                    chaptersUrl = item.optString("chaptersUrl")
                )
                buildPodcastMediaItem(podcastItem, podcastItem.audio)
            }
            if (restored.isNotEmpty()) {
                val restoredIndex = prefs.getInt("index", 0).coerceIn(0, restored.lastIndex)
                player.setMediaItems(
                    restored,
                    restoredIndex,
                    prefs.getLong("position", 0)
                )
                lastActiveMediaId = restored[restoredIndex].mediaId.takeIf(String::isNotBlank)
                lastActiveDurationMs = restored[restoredIndex].mediaMetadata.extras?.getLong(EXTRA_DURATION, 0L) ?: 0L
                player.prepare()
            }
        }
        applyAudioPreferences()
        if (graph.mediaUserToken() != null) {
            syncScope.launch { syncLock.withLock { runCatching { progress.flushPending(api) } } }
        }
        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                checkpoint(includeQueueItems = true)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val previousId = lastActiveMediaId
                val previousDuration = lastActiveDurationMs
                val previousEndedAuto = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                if (previousEndedAuto && !previousId.isNullOrBlank()) {
                    progress.markCompleted(previousId, previousDuration, true)
                    maybeAutoDeleteDownload(previousId)
                }
                if (previousEndedAuto && sleepEndOfEpisode) {
                    cancelSleepInternal(restoreVolume = true)
                    player.pause()
                }
                if (previousEndedAuto && !playbackPrefs.read().continuousPlayback) {
                    player.pause()
                }
                lastActiveMediaId = mediaItem?.mediaId?.takeIf(String::isNotBlank)
                lastActiveDurationMs = mediaItem?.mediaMetadata?.extras?.getLong(EXTRA_DURATION, 0L) ?: 0L
                temporarySpeed = null
                lastSkippedIntroMediaId = null
                lastSkippedEndingMediaId = null
                applyAudioPreferences()
                if (mediaItem != null && player.isPlaying) {
                    checkSkipIntro(player)
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                applyAudioPreferences()
            }

            override fun onEvents(player: Player, events: Player.Events) {
                val playingChanged = events.contains(Player.EVENT_IS_PLAYING_CHANGED)
                if (playingChanged) {
                    handler.removeCallbacks(tick)
                    handler.removeCallbacks(playbackMonitorTick)
                    if (player.isPlaying) {
                        player.currentMediaItem?.let { activeItem ->
                            lastActiveMediaId = activeItem.mediaId.takeIf(String::isNotBlank)
                            lastActiveDurationMs = player.duration.takeIf { it > 0L }
                                ?: (activeItem.mediaMetadata.extras?.getLong(EXTRA_DURATION, 0L) ?: 0L)
                        }
                        if (lastPausedAtMs > 0L) {
                            val elapsed = System.currentTimeMillis() - lastPausedAtMs
                            lastPausedAtMs = 0L
                            val rewound = smartRewindPositionMs(
                                currentPositionMs = player.currentPosition,
                                pausedElapsedMs = elapsed,
                                enabled = playbackPrefs.read().rewindAfterPause
                            )
                            if (rewound < player.currentPosition) {
                                player.seekTo(rewound)
                            }
                        }
                        checkSkipIntro(player)
                        applyAudioPreferences()
                        handler.postDelayed(tick, 15_000L)
                        handler.postDelayed(playbackMonitorTick, 1_000L)
                    } else if (player.playbackState == Player.STATE_READY) {
                        lastPausedAtMs = System.currentTimeMillis()
                    }
                }
                val ended = events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) &&
                    player.playbackState == Player.STATE_ENDED
                if (ended) {
                    val finishedId = player.currentMediaItem?.mediaId.orEmpty()
                    if (sleepEndOfEpisode) cancelSleepInternal(restoreVolume = true)
                    maybeAutoDeleteDownload(finishedId)
                }
                if ((playingChanged && !player.isPlaying) || ended) {
                    checkpoint()
                }
            }
        })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        val finalCheckpoint = checkpoint(includeQueueItems = true, bounded = true)
        handler.removeCallbacks(tick)
        handler.removeCallbacks(sleepTick)
        handler.removeCallbacks(playbackMonitorTick)
        cancelSleepInternal(restoreVolume = false)
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        active = null
        session?.run { player.release(); release() }
        if (finalCheckpoint != null) {
            finalCheckpoint.invokeOnCompletion { syncScope.cancel() }
        } else {
            syncScope.cancel()
        }
        super.onDestroy()
    }
}
