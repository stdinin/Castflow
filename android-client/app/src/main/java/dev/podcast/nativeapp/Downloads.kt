package dev.podcast.nativeapp

import android.app.DownloadManager
import android.content.Context
import android.os.Environment
import androidx.core.content.edit
import androidx.core.net.toUri
import java.io.File
import org.json.JSONObject

/** Public episode downloads, owned by this app and persisted across restarts. */
class Downloads(private val context: Context) {
    private val manager = context.getSystemService(DownloadManager::class.java)
    private val prefs = context.getSharedPreferences("episode-downloads", Context.MODE_PRIVATE)

    fun enqueue(item: PodcastItem): Boolean {
        require(item.id.isNotBlank()) { "此音频暂不支持安全下载" }
        val uri = item.audio.toUri()
        require(uri.scheme == "https") { "此音频暂不支持安全下载" }
        if (prefs.contains(item.id)) {
            val existing = runCatching { JSONObject(prefs.getString(item.id, "") ?: "") }.getOrNull()
            val status = existing?.optLong("downloadId")?.takeIf { it > 0 }?.let(::downloadStatus)
            if (isLiveDownloadStatus(status)) return false
            deleteRecord(item.id, existing?.optLong("downloadId"))
        }
        val fileName = downloadFileName(item.id)
        val request = DownloadManager.Request(uri)
            .setTitle(item.title)
            .setDescription(item.author)
            .setAllowedOverMetered(!context.getSharedPreferences("library-layout", Context.MODE_PRIVATE).getBoolean("wifiOnly", true))
            .setAllowedOverRoaming(false)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_PODCASTS, fileName)
        val id = manager.enqueue(request)
        val record = downloadRecord(item, id)
        prefs.edit { putString(item.id, record.toString()) }
        return true
    }

    data class Entry(
        val item: PodcastItem,
        val status: String,
        val active: Boolean,
        val retryable: Boolean,
        val completed: Boolean = false,
        val progressPercent: Int = -1,
        val bytesDownloaded: Long = 0L,
        val totalBytes: Long = 0L
    )

    fun entries(): List<Entry> {
        val records = prefs.all.mapNotNull { (id, raw) ->
            runCatching {
                val record = JSONObject(raw as String)
                val item = downloadItem(id, record)
                record.getLong("downloadId") to item
            }.getOrNull()
        }.toMap()
        if (records.isEmpty()) return emptyList()
        val entries = mutableMapOf<Long, Entry>()
        // DownloadManager limits this query to the calling app's downloads.
        manager.query(DownloadManager.Query()).use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            val statusColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            val doneColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                val item = records[id] ?: continue
                val status = cursor.getInt(statusColumn)
                val done = cursor.getLong(doneColumn).coerceAtLeast(0L)
                val total = cursor.getLong(totalColumn).coerceAtLeast(0L)
                val localUri = if (status == DownloadManager.STATUS_SUCCESSFUL) manager.getUriForDownloadedFile(id) else null
                entries[id] = when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> if (localUri != null)
                        Entry(
                            item = item.copy(audio = localUri.toString()),
                            status = "可离线播放",
                            active = false,
                            retryable = false,
                            completed = true,
                            progressPercent = 100,
                            bytesDownloaded = if (done > 0) done else total,
                            totalBytes = if (total > 0) total else done
                        )
                    else Entry(item, "下载记录已失效", false, true)
                    DownloadManager.STATUS_FAILED -> Entry(item, "下载失败，可重试", false, true)
                    DownloadManager.STATUS_PAUSED -> Entry(
                        item = item,
                        status = "已暂停，等待网络",
                        active = true,
                        retryable = false,
                        progressPercent = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else -1,
                        bytesDownloaded = done,
                        totalBytes = total
                    )
                    DownloadManager.STATUS_PENDING -> Entry(item, "等待下载", true, false, progressPercent = 0)
                    else -> {
                        val percent = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else -1
                        val label = if (total > 0) "下载中 $percent%" else "下载中 ${done / 1024} KB"
                        Entry(
                            item = item,
                            status = label,
                            active = true,
                            retryable = false,
                            progressPercent = percent,
                            bytesDownloaded = done,
                            totalBytes = total
                        )
                    }
                }
            }
        }
        return records.map { (id, item) -> entries[id] ?: Entry(item, "下载记录已失效", false, true) }
    }

    fun localAudioUri(episodeId: String): String? {
        val raw = prefs.getString(episodeId, null) ?: return null
        val downloadId = runCatching { JSONObject(raw).getLong("downloadId") }.getOrNull() ?: return null
        if (downloadStatus(downloadId) != DownloadManager.STATUS_SUCCESSFUL) return null
        return runCatching { manager.getUriForDownloadedFile(downloadId)?.toString() }.getOrNull()
    }

    fun hasRecord(episodeId: String): Boolean = prefs.contains(episodeId)

    fun retry(item: PodcastItem) {
        val raw = prefs.getString(item.id, null)
        val originalUrl = raw?.let { runCatching { JSONObject(it).optString("audio") }.getOrNull() }
            ?.takeIf { it.startsWith("https://") }
            ?: item.audio
        require(originalUrl.startsWith("https://")) { "此音频暂不支持安全下载" }
        remove(item.id)
        enqueue(item.copy(audio = originalUrl))
    }

    fun cancel(id: String) = remove(id)

    fun remove(id: String) {
        val raw = prefs.getString(id, null) ?: return
        val downloadId = runCatching { JSONObject(raw).getLong("downloadId") }.getOrNull()
        deleteRecord(id, downloadId)
    }

    fun clearCompleted(onlyIds: Set<String>? = null): Int {
        var removed = 0
        entries().forEach { entry ->
            if (entry.completed && (onlyIds == null || entry.item.id in onlyIds)) {
                remove(entry.item.id)
                removed++
            }
        }
        return removed
    }

    fun clearAll(): Int {
        val ids = prefs.all.keys.toList()
        ids.forEach(::remove)
        return ids.size
    }

    fun totalDownloadedBytes(): Long {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_PODCASTS) ?: return 0L
        return dir.walkTopDown().filter(File::isFile).sumOf(File::length)
    }

    private fun downloadStatus(id: Long): Int? = runCatching {
        manager.query(DownloadManager.Query().setFilterById(id)).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) else null
        }
    }.getOrNull()

    private fun deleteRecord(id: String, downloadId: Long?) {
        if (downloadId != null && downloadId > 0) manager.remove(downloadId)
        prefs.edit { remove(id) }
    }
}

internal fun downloadFileName(id: String): String =
    if (isAppleCatalogId(id)) "$id.audio" else "ep_${RssFeedParser.sha256Hex(id).take(24)}.audio"

internal fun downloadRecord(item: PodcastItem, downloadId: Long): JSONObject = JSONObject()
    .put("downloadId", downloadId)
    .put("title", item.title)
    .put("author", item.author)
    .put("artwork", item.artwork)
    .put("description", item.description.take(20_000))
    .put("duration", item.duration)
    .put("audio", item.audio)
    .put("showId", item.showId)
    .put("feedUrl", item.feedUrl)
    .put("guid", item.guid)
    .put("pubDateMs", item.pubDateMs)
    .put("url", item.url)
    .put("chaptersUrl", item.chaptersUrl)

internal fun downloadItem(id: String, record: JSONObject): PodcastItem = PodcastItem(
    id = id,
    type = "podcast-episodes",
    title = record.getString("title"),
    author = record.getString("author"),
    artwork = record.optString("artwork"),
    audio = record.optString("audio"),
    description = record.optString("description"),
    duration = record.optLong("duration"),
    url = record.optString("url"),
    showId = record.optString("showId"),
    feedUrl = record.optString("feedUrl"),
    guid = record.optString("guid"),
    pubDateMs = record.optLong("pubDateMs", 0L),
    chaptersUrl = record.optString("chaptersUrl")
)

internal fun isLiveDownloadStatus(status: Int?): Boolean = status == DownloadManager.STATUS_PENDING ||
    status == DownloadManager.STATUS_RUNNING ||
    status == DownloadManager.STATUS_PAUSED ||
    status == DownloadManager.STATUS_SUCCESSFUL
