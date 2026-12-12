package dev.podcast.nativeapp

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SubtitleUiState {
    data object Idle : SubtitleUiState
    data class Loading(val itemId: String) : SubtitleUiState
    data class Ready(val itemId: String, val subtitle: EpisodeSubtitle) : SubtitleUiState
    data class Transcribing(
        val itemId: String,
        val cues: List<SubtitleCue>,
        val progress: Float,
        val stage: TranscriptionStage
    ) : SubtitleUiState
    data class Unavailable(
        val itemId: String,
        val reason: String,
        val modelReady: Boolean
    ) : SubtitleUiState
    data class Failed(val itemId: String, val message: String) : SubtitleUiState
}

class SubtitleManager(
    context: Context,
    private val api: Api
) {
    private val appContext = context.applicationContext
    private val preferences = SubtitlePreferences(appContext)
    private val repository = PodcastSubtitleRepository(appContext, api, preferences)
    private val modelStore = MoonshineModelStore(appContext)
    private val transcriber = OnDeviceSubtitleTranscriber(appContext)
    private val onDeviceCache = SubtitleCache(appContext, "on-device")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loadJob: Job? = null
    private var modelJob: Job? = null
    private var refreshJob: Job? = null
    @Volatile private var activeDownloadKey: Pair<String, SubtitleModelVariant>? = null

    private val _state = MutableStateFlow<SubtitleUiState>(SubtitleUiState.Idle)
    val state: StateFlow<SubtitleUiState> = _state.asStateFlow()

    private val _enabled = MutableStateFlow(preferences.onDeviceEnabled)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _language = MutableStateFlow(preferences.language())
    val language: StateFlow<String> = _language.asStateFlow()
    private val _variant = MutableStateFlow(
        preferences.variant(_language.value)
    )
    val variant: StateFlow<SubtitleModelVariant> = _variant.asStateFlow()

    private val _modelState = MutableStateFlow(
        SubtitleModelState(language = preferences.language())
    )
    val modelState: StateFlow<SubtitleModelState> = _modelState.asStateFlow()

    init {
        launchRefreshModelState()
    }

    fun setOnDeviceEnabled(value: Boolean) {
        preferences.onDeviceEnabled = value
        _enabled.value = value
    }

    fun setLanguage(value: String) {
        val normalized = SubtitleLanguages.normalize(value)
        preferences.language(normalized)
        _language.value = normalized
        _variant.value = preferences.variant(normalized)
        launchRefreshModelState()
    }

    fun setVariant(value: SubtitleModelVariant) {
        val language = _language.value
        if (value !in SubtitleModelVariant.supportedFor(language)) return
        preferences.variant(language, value)
        _variant.value = value
        launchRefreshModelState()
    }

    fun load(item: PodcastItem, positionMs: Long = 0L) {
        val current = _state.value
        if ((current is SubtitleUiState.Ready &&
                current.itemId == item.id &&
                subtitleCacheUsableAt(current.subtitle, positionMs)) ||
            (current is SubtitleUiState.Transcribing && current.itemId == item.id)
        ) {
            return
        }
        loadJob?.cancel()
        val language = _language.value
        val variant = _variant.value
        loadJob = scope.launch {
            val cacheKey = onDeviceCacheKey(item, language, variant)
            val cached = onDeviceCache.read(cacheKey)?.takeIf {
                subtitleCacheUsableAt(it, positionMs)
            }
            if (cached != null) {
                _state.value = SubtitleUiState.Ready(item.id, cached)
                return@launch
            }
            _state.value = SubtitleUiState.Loading(item.id)
            val resolved = resolveEpisode(item)
            if (resolved != item) {
                val resolvedCache = onDeviceCache.read(onDeviceCacheKey(resolved, language, variant))
                    ?.takeIf { subtitleCacheUsableAt(it, positionMs) }
                if (resolvedCache != null) {
                    _state.value = SubtitleUiState.Ready(item.id, resolvedCache)
                    return@launch
                }
            }
            var nativeFailure: String? = null
            try {
                val native = repository.loadNative(resolved)
                if (native != null) {
                    _state.value = SubtitleUiState.Ready(item.id, native)
                    return@launch
                }
                nativeFailure = "此单集未提供原生字幕"
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                nativeFailure = error.message?.takeIf(String::isNotBlank) ?: "原生字幕暂时不可用"
            }
            val modelReady = modelStore.isReady(language, variant)
            if (_enabled.value && modelReady) {
                transcribeInBackground(resolved, language, variant, positionMs)
            } else {
                _state.value = SubtitleUiState.Unavailable(
                    itemId = item.id,
                    reason = when {
                        _enabled.value && !modelReady -> "端侧模型尚未下载"
                        else -> nativeFailure ?: "此单集未提供原生字幕"
                    },
                    modelReady = modelReady
                )
            }
        }
    }

    fun startOnDevice(item: PodcastItem, positionMs: Long) {
        val language = _language.value
        val variant = _variant.value
        loadJob?.cancel()
        loadJob = scope.launch {
            if (!modelStore.isReady(language, variant)) {
                _state.value = SubtitleUiState.Unavailable(
                    item.id,
                    "端侧模型尚未下载",
                    modelReady = false
                )
                return@launch
            }
            transcribeInBackground(resolveEpisode(item), language, variant, positionMs)
        }
    }

    fun downloadModel() {
        if (_modelState.value.busy) return
        val language = _language.value
        val variant = _variant.value
        val key = language to variant
        modelJob?.cancel()
        activeDownloadKey = key
        _modelState.value = SubtitleModelState(
            language = language,
            variant = variant,
            busy = true
        )
        modelJob = scope.launch {
            try {
                val result = modelStore.download(language, variant) { fraction, _, _ ->
                    if (_language.value == language && _variant.value == variant) {
                        _modelState.value = _modelState.value.copy(
                            downloadProgress = fraction.coerceIn(0f, 1f),
                            busy = true,
                            error = null
                        )
                    }
                }
                result.onFailure {
                    if (_language.value == language && _variant.value == variant) {
                        _modelState.value = _modelState.value.copy(
                            busy = false,
                            error = it.message ?: "端侧模型下载失败"
                        )
                    }
                }
                if (result.isSuccess) {
                    activeDownloadKey = null
                    refreshModelState()
                }
            } finally {
                if (activeDownloadKey == key) activeDownloadKey = null
            }
        }
    }

    fun deleteModel() {
        if (_modelState.value.busy) return
        val language = _language.value
        val variant = _variant.value
        if ((_state.value as? SubtitleUiState.Transcribing)?.itemId != null &&
            _language.value == language && _variant.value == variant
        ) {
            _modelState.value = _modelState.value.copy(error = "端侧模型正在使用")
            return
        }
        modelJob?.cancel()
        _modelState.value = _modelState.value.copy(busy = true, error = null)
        modelJob = scope.launch {
            val deleted = modelStore.delete(language, variant)
            if (!deleted && _language.value == language && _variant.value == variant) {
                _modelState.value = _modelState.value.copy(busy = false, error = "端侧模型删除失败")
            }
            refreshModelState()
        }
    }

    fun clearModelError() {
        _modelState.value = _modelState.value.copy(error = null)
    }

    private suspend fun transcribeInBackground(
        item: PodcastItem,
        language: String,
        variant: SubtitleModelVariant,
        positionMs: Long
    ) {
        val modelDirectory = modelStore.modelDirectory(language, variant)
        if (!modelStore.isReady(language, variant)) {
            _state.value = SubtitleUiState.Unavailable(
                item.id,
                "端侧模型尚未下载",
                modelReady = false
            )
            return
        }
        val cuesLock = Any()
        val cues = linkedMapOf<Long, SubtitleCue>()
        var sortedCues: List<SubtitleCue> = emptyList()
        var latestProgress = 0f
        var latestStage = TranscriptionStage.PreparingAudio
        var lastEmitMs = 0L
        var lastEmittedFraction = -1f
        var lastEmittedStage: TranscriptionStage? = null
        _state.value = SubtitleUiState.Transcribing(
            item.id,
            emptyList(),
            0f,
            TranscriptionStage.PreparingAudio
        )
        try {
            val subtitle = transcriber.transcribe(
                item = item,
                modelDirectory = modelDirectory,
                language = language,
                variant = variant,
                absoluteStartMs = preferredOnDeviceStartMs(positionMs),
                onProgress = { progress ->
                    val fraction = progress.fraction.coerceIn(0f, 1f)
                    val now = SystemClock.elapsedRealtime()
                    val snapshot = synchronized(cuesLock) {
                        latestProgress = fraction
                        latestStage = progress.stage
                        if (progress.stage != lastEmittedStage ||
                            abs(fraction - lastEmittedFraction) >= 0.01f ||
                            now - lastEmitMs >= 150L
                        ) {
                            lastEmittedStage = progress.stage
                            lastEmittedFraction = fraction
                            lastEmitMs = now
                            SubtitleUiState.Transcribing(
                                itemId = item.id,
                                cues = sortedCues,
                                progress = fraction,
                                stage = progress.stage
                            )
                        } else {
                            null
                        }
                    }
                    if (snapshot != null) _state.value = snapshot
                },
                onCue = { lineKey, cue ->
                    val snapshot = synchronized(cuesLock) {
                        cues[lineKey] = cue
                        sortedCues = cues.values.sortedBy { it.startMs }
                        SubtitleUiState.Transcribing(
                            itemId = item.id,
                            cues = sortedCues,
                            progress = latestProgress,
                            stage = latestStage
                        )
                    }
                    _state.value = snapshot
                }
            )
            val cacheKey = onDeviceCacheKey(item, language, variant)
            val existing = onDeviceCache.read(cacheKey)
            if (shouldReplaceOnDeviceSubtitleCache(existing, subtitle)) {
                onDeviceCache.write(cacheKey, subtitle)
            }
            _state.value = SubtitleUiState.Ready(item.id, subtitle)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            if (BuildConfig.DEBUG) Log.e("CastflowSubtitles", "On-device recognition failed", error)
            _state.value = SubtitleUiState.Failed(
                item.id,
                error.message?.takeIf(String::isNotBlank) ?: "端侧字幕识别失败"
            )
        }
    }

    private fun launchRefreshModelState() {
        refreshJob?.cancel()
        refreshJob = scope.launch { refreshModelState() }
    }

    private suspend fun refreshModelState() {
        val language = _language.value
        val variant = _variant.value
        val ready = modelStore.isReady(language, variant)
        val bytes = modelStore.storageBytes(language, variant)
        val expected = modelStore.expectedBytes(language, variant)
        if (_language.value != language || _variant.value != variant) return
        val downloading = activeDownloadKey == (language to variant)
        _modelState.value = _modelState.value.copy(
            language = language,
            variant = variant,
            ready = ready,
            storageBytes = bytes,
            expectedBytes = expected,
            busy = downloading,
            downloadProgress = if (downloading) _modelState.value.downloadProgress else 0f
        )
    }

    private suspend fun resolveEpisode(item: PodcastItem): PodcastItem {
        if ((item.audio.isNotBlank() && item.feedUrl.isNotBlank()) || !isAppleCatalogId(item.id)) return item
        return try {
            mergeEpisodeMetadata(item, api.episode(item.id))
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            item
        }
    }

    private fun onDeviceCacheKey(
        item: PodcastItem,
        language: String,
        variant: SubtitleModelVariant
    ): String = "${item.id}\u0000${item.audio}\u0000$language\u0000${variant.name}"
}

internal fun preferredOnDeviceStartMs(positionMs: Long): Long =
    (positionMs.coerceAtLeast(0L) - 8_000L).coerceAtLeast(0L)

internal fun subtitleCacheUsableAt(subtitle: EpisodeSubtitle, positionMs: Long): Boolean =
    subtitle.complete || positionMs.coerceAtLeast(0L) >= subtitle.coverageStartMs

internal fun shouldReplaceOnDeviceSubtitleCache(
    existing: EpisodeSubtitle?,
    candidate: EpisodeSubtitle
): Boolean = existing == null ||
    (!existing.complete && (candidate.complete || candidate.coverageStartMs <= existing.coverageStartMs))
