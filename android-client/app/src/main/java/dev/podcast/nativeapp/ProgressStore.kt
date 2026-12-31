package dev.podcast.nativeapp

import android.content.Context
import androidx.core.content.edit
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

data class EpisodeProgressSnapshot(
    val positionMs: Long,
    val completed: Boolean,
    val recordedAtMs: Long
)

class ProgressStore(context: Context) {
    private val prefs = context.getSharedPreferences("playback-progress", Context.MODE_PRIVATE)
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private fun read(id: String): JSONObject? =
        runCatching { JSONObject(prefs.getString(id, null) ?: return null) }.getOrNull()

    fun getLocal(id: String): EpisodeProgressSnapshot? = synchronized(lock) {
        read(id)?.let(::toSnapshot)
    }

    fun allProgress(): Map<String, EpisodeProgressSnapshot> = synchronized(lock) {
        prefs.all.mapNotNull { (id, raw) ->
            val obj = runCatching { JSONObject(raw as String) }.getOrNull() ?: return@mapNotNull null
            id to toSnapshot(obj)
        }.toMap()
    }

    fun record(id: String, position: Long, completed: Boolean): JSONObject {
        val value = JSONObject()
            .put("positionInMilliseconds", position.coerceAtLeast(0))
            .put("completed", completed)
            .put("recordedAtTimestamp", Instant.now().toString())
            .put("pending", isAppleCatalogId(id))
        synchronized(lock) { accept(id, value) }
        return value
    }

    fun markCompleted(id: String, durationMs: Long, completed: Boolean): JSONObject {
        val pos = if (completed) durationMs.coerceAtLeast(0L) else 0L
        return record(id, pos, completed)
    }

    private fun accept(id: String, value: JSONObject) {
        prefs.edit { putString(id, value.toString()) }
        _revision.value += 1
    }

    suspend fun resume(id: String, api: Api, signedIn: Boolean): Long {
        val remote = if (signedIn && isAppleCatalogId(id)) try {
            api.playbackPosition(id)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            null
        } else null
        // A service checkpoint may have been recorded while the remote read was in flight.
        return synchronized(lock) {
            val local = read(id)
            val best = resolveProgressConflict(local, remote)
            if (best != null && best !== local) {
                accept(id, normalizedRemote(best))
            }
            resumePosition(best)
        }
    }

    companion object {
        internal const val CLOCK_SKEW_TOLERANCE_MS = 5_000L

        private val lock = Any()
        private val syncLock = Mutex()

        private fun parseTimestamp(value: JSONObject?): Instant = runCatching {
            Instant.parse(value?.optString("recordedAtTimestamp"))
        }.getOrDefault(Instant.EPOCH)

        private fun normalizedRemote(remote: JSONObject): JSONObject =
            JSONObject(remote.toString()).put("pending", false)

        internal fun resolveProgressConflict(local: JSONObject?, remote: JSONObject?): JSONObject? {
            if (remote == null) return local
            if (local == null) return normalizedRemote(remote)

            val localTime = parseTimestamp(local)
            val remoteTime = parseTimestamp(remote)
            val localPending = local.optBoolean("pending", false)

            if (localPending) {
                val threshold = runCatching { localTime.plusMillis(CLOCK_SKEW_TOLERANCE_MS) }
                    .getOrDefault(Instant.MAX)
                return if (remoteTime.isAfter(threshold)) {
                    normalizedRemote(remote)
                } else {
                    local
                }
            }

            return when {
                remoteTime.isAfter(localTime) -> normalizedRemote(remote)
                remoteTime.isBefore(localTime) -> local
                else -> {
                    val localCompleted = local.optBoolean("completed", false)
                    val remoteCompleted = remote.optBoolean("completed", false)
                    when {
                        remoteCompleted && !localCompleted -> normalizedRemote(remote)
                        localCompleted && !remoteCompleted -> local
                        else -> {
                            val localPos = local.optLong("positionInMilliseconds", 0L).coerceAtLeast(0L)
                            val remotePos = remote.optLong("positionInMilliseconds", 0L).coerceAtLeast(0L)
                            if (remotePos > localPos) normalizedRemote(remote) else local
                        }
                    }
                }
            }
        }

        internal fun newerProgress(local: JSONObject?, remote: JSONObject?): JSONObject? =
            resolveProgressConflict(local, remote)

        internal fun resumePosition(value: JSONObject?): Long =
            if (value?.optBoolean("completed") == true) 0 else value?.optLong("positionInMilliseconds")?.coerceAtLeast(0) ?: 0

        internal fun toSnapshot(value: JSONObject): EpisodeProgressSnapshot {
            val ts = runCatching {
                Instant.parse(value.optString("recordedAtTimestamp")).toEpochMilli()
            }.getOrDefault(0L)
            return EpisodeProgressSnapshot(
                positionMs = value.optLong("positionInMilliseconds", 0L).coerceAtLeast(0L),
                completed = value.optBoolean("completed", false),
                recordedAtMs = ts
            )
        }
    }

    suspend fun sync(id: String, value: JSONObject, api: Api) {
        if (!isAppleCatalogId(id)) return
        syncLock.withLock {
            val timestamp = value.getString("recordedAtTimestamp")
            api.savePosition(id, value.getLong("positionInMilliseconds"), value.optBoolean("completed"), timestamp)
            synchronized(lock) {
                val latest = read(id)
                markProgressSynced(latest, timestamp)?.let { accept(id, it) }
            }
        }
    }

    fun hasPending(): Boolean = synchronized(lock) {
        hasPendingProgressRecords(prefs.all)
    }

    internal fun pendingRecords(): List<Pair<String, JSONObject>> = synchronized(lock) {
        pendingProgressRecords(prefs.all).filter { (id, _) -> isAppleCatalogId(id) }
    }

    suspend fun flushPending(api: Api): Int {
        var synced = 0
        for ((id, value) in pendingRecords()) {
            try {
                sync(id, value, api)
                synced++
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep flushing remaining pending checkpoints when one fails.
            }
        }
        return synced
    }
}

internal fun markProgressSynced(latest: JSONObject?, timestamp: String): JSONObject? =
    latest?.takeIf { it.optString("recordedAtTimestamp") == timestamp }?.put("pending", false)

internal fun pendingProgressRecords(values: Map<String, *>): List<Pair<String, JSONObject>> =
    values.mapNotNull { (id, raw) ->
        val value = runCatching { JSONObject(raw as String) }.getOrNull()
        if (value?.optBoolean("pending") == true) id to value else null
    }

internal fun hasPendingProgressRecords(values: Map<String, *>): Boolean =
    values.any { (id, raw) ->
        isAppleCatalogId(id) &&
            runCatching { JSONObject(raw as String).optBoolean("pending", false) }.getOrDefault(false)
    }
