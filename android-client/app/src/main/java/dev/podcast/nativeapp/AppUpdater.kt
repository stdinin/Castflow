package dev.podcast.nativeapp

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

internal const val UPDATE_CHECK_INTERVAL_MS = 48L * 60L * 60L * 1_000L
internal const val AUTO_CHECK_UPDATES_KEY = "autoCheckUpdatesEnabled"
internal const val LAST_UPDATE_CHECK_TIMESTAMP_KEY = "lastUpdateCheckTimestampMs"
internal const val DEFAULT_RELEASE_PAGE_URL =
    "https://github.com/stdinin/Castflow/releases/latest"
internal const val NETWORK_FALLBACK_MESSAGE =
    "当前网络可能无法直连 GitHub，请前往 Release 页面手动下载安装。"
internal const val MAX_UPDATE_REDIRECTS = 5

internal fun shouldRunAutomaticUpdateCheck(
    enabled: Boolean,
    lastCheckTimestampMs: Long,
    nowMs: Long,
    intervalMs: Long = UPDATE_CHECK_INTERVAL_MS
): Boolean = enabled && nowMs - lastCheckTimestampMs >= intervalMs

internal data class SemanticVersion(
    private val major: String,
    private val minor: String,
    private val patch: String,
    private val preRelease: List<String>
) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int {
        compareNumeric(major, other.major).takeIf { it != 0 }?.let { return it }
        compareNumeric(minor, other.minor).takeIf { it != 0 }?.let { return it }
        compareNumeric(patch, other.patch).takeIf { it != 0 }?.let { return it }
        if (preRelease.isEmpty() && other.preRelease.isNotEmpty()) return 1
        if (preRelease.isNotEmpty() && other.preRelease.isEmpty()) return -1
        preRelease.zip(other.preRelease).forEach { (left, right) ->
            val leftNumber = left.toBigIntegerOrNull()
            val rightNumber = right.toBigIntegerOrNull()
            val result = when {
                leftNumber != null && rightNumber != null -> leftNumber.compareTo(rightNumber)
                leftNumber != null -> -1
                rightNumber != null -> 1
                else -> left.compareTo(right)
            }
            if (result != 0) return result
        }
        return preRelease.size.compareTo(other.preRelease.size)
    }

    companion object {
        private val pattern = Regex(
            """^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)""" +
                """(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?""" +
                """(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?$"""
        )

        fun parse(value: String): SemanticVersion {
            val match = pattern.matchEntire(value.trim())
                ?: throw IllegalArgumentException("版本号不是有效的 SemVer")
            val identifiers = match.groupValues[4]
                .takeIf(String::isNotEmpty)
                ?.split('.')
                .orEmpty()
            identifiers.filter(String::allDigits).forEach {
                require(it.length == 1 || !it.startsWith('0')) { "SemVer 预发布数字不能以 0 开头" }
            }
            return SemanticVersion(
                major = match.groupValues[1],
                minor = match.groupValues[2],
                patch = match.groupValues[3],
                preRelease = identifiers
            )
        }
    }
}

private fun compareNumeric(left: String, right: String): Int =
    BigInteger(left).compareTo(BigInteger(right))

private fun String.allDigits(): Boolean = isNotEmpty() && all(Char::isDigit)
private fun String.toBigIntegerOrNull(): BigInteger? = takeIf(String::allDigits)?.let(::BigInteger)

internal fun normalizeReleaseVersion(tagName: String): String {
    val value = tagName.trim()
    require(value.isNotEmpty()) { "Release 缺少版本标签" }
    return if (value.startsWith('v') || value.startsWith('V')) value.drop(1) else value
}

internal fun compareSemanticVersions(current: String, candidate: String): Int =
    SemanticVersion.parse(current).compareTo(SemanticVersion.parse(candidate))

internal fun isVersionNewer(current: String, candidate: String): Boolean =
    compareSemanticVersions(current, candidate) < 0

data class GitHubReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

internal fun selectPreferredApkAsset(assets: List<GitHubReleaseAsset>): GitHubReleaseAsset? =
    assets.minByOrNull { asset -> apkAssetPreferenceRank(asset.name) }

private fun apkAssetPreferenceRank(name: String): Int {
    val tokens = name.lowercase(Locale.ROOT)
        .removeSuffix(".apk")
        .split(Regex("[^a-z0-9]+"))
        .filter(String::isNotEmpty)
        .toSet()
    val isDebug = "debug" in tokens || "debuggable" in tokens
    if (isDebug) return 3
    val isProfileLab = "profilelab" in tokens || ("profile" in tokens && "lab" in tokens)
    if (isProfileLab) return 2
    val isPerformance = "performance" in tokens
    if (isPerformance) return 1
    return 0
}

data class GitHubRelease(
    val tagName: String,
    val versionName: String,
    val changelog: String,
    val assets: List<GitHubReleaseAsset>,
    val htmlUrl: String
) {
    val apkAsset: GitHubReleaseAsset?
        get() = selectPreferredApkAsset(assets)
}

internal object GitHubUpdateUrls {
    const val API_URL = "https://api.github.com/repos/stdinin/Castflow/releases/latest"
    private const val repositoryPath = "/stdinin/Castflow/"
    private val redirectHosts = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    fun isAllowedApi(url: String): Boolean = isHttpsHost(url, "api.github.com") { path ->
        path == "/repos/stdinin/Castflow/releases/latest"
    }

    fun isAllowedReleasePage(url: String): Boolean = isHttpsHost(url, "github.com") { path ->
        path == "${repositoryPath}releases" || path.startsWith("${repositoryPath}releases/")
    }

    fun isAllowedDownload(url: String): Boolean = isHttpsHost(url, "github.com") { path ->
        path.startsWith("${repositoryPath}releases/download/")
    }

    fun isAllowedRedirect(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.host?.lowercase(Locale.ROOT) in redirectHosts
    }.getOrDefault(false)

    private fun isHttpsHost(
        url: String,
        expectedHost: String,
        pathMatches: (String) -> Boolean
    ): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(expectedHost, ignoreCase = true) &&
            pathMatches(uri.path.orEmpty())
    }.getOrDefault(false)
}

internal object GitHubReleaseParser {
    fun parse(text: String): GitHubRelease {
        val json = JSONObject(text)
        val tagName = json.optString("tag_name").trim()
        val versionName = normalizeReleaseVersion(tagName)
        SemanticVersion.parse(versionName)
        val htmlUrl = json.optString("html_url").trim()
            .takeIf(GitHubUpdateUrls::isAllowedReleasePage)
            ?: DEFAULT_RELEASE_PAGE_URL
        val assets = json.optJSONArray("assets")?.let { array ->
            (0 until array.length()).mapNotNull { index ->
                val asset = array.optJSONObject(index) ?: return@mapNotNull null
                val name = asset.optString("name").trim()
                if (!name.endsWith(".apk", ignoreCase = true)) return@mapNotNull null
                val downloadUrl = asset.optString("browser_download_url").trim()
                if (!GitHubUpdateUrls.isAllowedDownload(downloadUrl)) return@mapNotNull null
                GitHubReleaseAsset(
                    name = name,
                    downloadUrl = downloadUrl,
                    sizeBytes = asset.optLong("size", 0L).coerceAtLeast(0L)
                )
            }
        }.orEmpty()
        return GitHubRelease(
            tagName = tagName,
            versionName = versionName,
            changelog = json.optString("body").trim(),
            assets = assets,
            htmlUrl = htmlUrl
        )
    }
}

internal object GitHubUpdateHttp {
    private const val connectTimeoutMillis = 15_000
    private const val readTimeoutMillis = 30_000
    private const val maxApiBytes = 2 * 1024 * 1024
    private const val userAgent = "Castflow-Android/${BuildConfig.VERSION_NAME} (+https://github.com/stdinin/Castflow)"

    suspend fun readLatestRelease(): String {
        val connection = openFollowingRedirects(
            initialUrl = GitHubUpdateUrls.API_URL,
            initialAllowed = GitHubUpdateUrls::isAllowedApi,
            redirectAllowed = GitHubUpdateUrls::isAllowedApi
        ) {
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", userAgent)
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("GitHub 请求失败（$code）")
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= maxApiBytes) { "GitHub Release 信息过大" }
                    output.write(buffer, 0, count)
                }
                return output.toByteArray().toString(Charsets.UTF_8)
            }
        } finally {
            connection.disconnect()
        }
    }

    fun open(url: String): HttpURLConnection =
        (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = connectTimeoutMillis
            readTimeout = readTimeoutMillis
            setRequestProperty("User-Agent", userAgent)
        }

    suspend fun openFollowingRedirects(
        initialUrl: String,
        initialAllowed: (String) -> Boolean,
        redirectAllowed: (String) -> Boolean,
        configure: HttpURLConnection.() -> Unit = {}
    ): HttpURLConnection {
        require(initialAllowed(initialUrl)) { "GitHub 请求地址不安全" }
        var currentUrl = initialUrl
        var redirects = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val connection = open(currentUrl)
            connection.configure()
            val code = connection.responseCode
            if (code in setOf(301, 302, 307, 308)) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                require(!location.isNullOrBlank()) { "GitHub 重定向缺少目标地址" }
                currentUrl = resolveAllowedRedirect(currentUrl, location, redirectAllowed)
                redirects++
                require(redirects <= MAX_UPDATE_REDIRECTS) { "GitHub 重定向次数过多" }
                continue
            }
            return connection
        }
    }
}

internal fun resolveAllowedRedirect(
    currentUrl: String,
    location: String,
    allowed: (String) -> Boolean
): String {
    val resolved = URI(currentUrl).resolve(location).toString()
    require(allowed(resolved)) { "GitHub 重定向地址不安全" }
    return resolved
}

internal class DownloadProgressThrottle(
    private val now: () -> Long = System::currentTimeMillis,
    private val intervalMs: Long = 80L
) {
    private var lastEmissionMs = Long.MIN_VALUE
    private var lastPercent = -1

    fun shouldEmit(downloadedBytes: Long, totalBytes: Long, complete: Boolean = false): Boolean {
        val percent = if (totalBytes > 0) {
            (downloadedBytes.toDouble() / totalBytes.toDouble() * 100.0).toInt().coerceIn(0, 100)
        } else {
            0
        }
        val timestamp = now()
        val elapsed = if (lastEmissionMs == Long.MIN_VALUE) Long.MAX_VALUE else timestamp - lastEmissionMs
        if (complete || lastEmissionMs == Long.MIN_VALUE || percent >= lastPercent + 1 || elapsed >= intervalMs) {
            lastEmissionMs = timestamp
            lastPercent = percent
            return true
        }
        return false
    }
}

sealed interface UpdateCheckResult {
    data class Available(val release: GitHubRelease) : UpdateCheckResult
    data class UpToDate(val versionName: String) : UpdateCheckResult
    data class Failed(val reason: String, val releasePageUrl: String) : UpdateCheckResult
}

internal class GitHubUpdateChecker(
    private val currentVersionName: String,
    private val fetchLatest: suspend () -> String = GitHubUpdateHttp::readLatestRelease
) {
    suspend fun check(): UpdateCheckResult = try {
        val release = GitHubReleaseParser.parse(fetchLatest())
        if (isVersionNewer(currentVersionName, release.versionName)) {
            UpdateCheckResult.Available(release)
        } else {
            UpdateCheckResult.UpToDate(currentVersionName)
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        UpdateCheckResult.Failed(
            reason = error.message ?: "无法检查更新",
            releasePageUrl = DEFAULT_RELEASE_PAGE_URL
        )
    }
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class Available(val release: GitHubRelease) : UpdateState
    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateState
    data class ReadyToInstall(val file: File) : UpdateState
    data class Error(
        val message: String,
        val releasePageUrl: String,
        val retryAction: RetryAction = RetryAction.CHECK
    ) : UpdateState
}

enum class RetryAction {
    CHECK,
    DOWNLOAD
}

sealed interface InstallLaunchResult {
    data object Launched : InstallLaunchResult
    data object NeedsUnknownSourcesPermission : InstallLaunchResult
    data class Failed(val reason: String) : InstallLaunchResult
}

class AppUpdater private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("app-updates", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val coldStartStarted = AtomicBoolean(false)
    private val checkMutex = Mutex()
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    private var downloadJob: Job? = null

    val state: StateFlow<UpdateState> = _state.asStateFlow()

    @Volatile
    var availableRelease: GitHubRelease? = null
        private set

    var autoCheckUpdatesEnabled: Boolean
        get() = prefs.getBoolean(AUTO_CHECK_UPDATES_KEY, false)
        set(value) {
            prefs.edit { putBoolean(AUTO_CHECK_UPDATES_KEY, value) }
        }

    val lastUpdateCheckTimestampMs: Long
        get() = prefs.getLong(LAST_UPDATE_CHECK_TIMESTAMP_KEY, 0L)

    fun initializeOnColdStart() {
        if (!coldStartStarted.compareAndSet(false, true)) return
        scope.launch {
            cleanupUpdateCache(appContext)
            if (shouldRunAutomaticUpdateCheck(
                    enabled = autoCheckUpdatesEnabled,
                    lastCheckTimestampMs = lastUpdateCheckTimestampMs,
                    nowMs = System.currentTimeMillis()
                )
            ) {
                checkForUpdates()
            }
        }
    }

    suspend fun checkForUpdates(): UpdateCheckResult = withContext(Dispatchers.IO) {
        checkMutex.withLock {
            if (downloadJob?.isActive == true) {
                return@withLock UpdateCheckResult.Failed(
                    reason = "更新正在下载，请稍候",
                    releasePageUrl = availableRelease?.htmlUrl ?: DEFAULT_RELEASE_PAGE_URL
                )
            }
            _state.value = UpdateState.Checking
            try {
                val result = GitHubUpdateChecker(BuildConfig.VERSION_NAME).check()
                when (result) {
                    is UpdateCheckResult.Available -> {
                        availableRelease = result.release
                        _state.value = UpdateState.Available(result.release)
                    }
                    is UpdateCheckResult.UpToDate -> {
                        availableRelease = null
                        _state.value = UpdateState.Idle
                    }
                    is UpdateCheckResult.Failed -> {
                        _state.value = UpdateState.Error(
                            message = NETWORK_FALLBACK_MESSAGE,
                            releasePageUrl = result.releasePageUrl
                        )
                    }
                }
                result
            } catch (error: CancellationException) {
                _state.value = UpdateState.Idle
                throw error
            } finally {
                prefs.edit { putLong(LAST_UPDATE_CHECK_TIMESTAMP_KEY, System.currentTimeMillis()) }
            }
        }
    }

    fun startDownload() {
        val release = availableRelease ?: return
        val asset = release.apkAsset
        if (asset == null) {
            _state.value = UpdateState.Error(
                message = "此版本未提供可下载的安装包",
                releasePageUrl = release.htmlUrl
            )
            return
        }
        if (downloadJob?.isActive == true) return
        _state.value = UpdateState.Downloading(
            progress = 0f,
            downloadedBytes = 0L,
            totalBytes = asset.sizeBytes
        )
        downloadJob = scope.launch {
            try {
                val throttle = DownloadProgressThrottle()
                val file = downloadApk(appContext, release, asset) { downloaded, total, complete ->
                    if (throttle.shouldEmit(downloaded, total, complete)) {
                        _state.value = UpdateState.Downloading(
                            progress = if (total > 0) {
                                (downloaded.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
                            } else {
                                0f
                            },
                            downloadedBytes = downloaded,
                            totalBytes = total
                        )
                    }
                }
                _state.value = UpdateState.ReadyToInstall(file)
            } catch (_: CancellationException) {
                _state.value = UpdateState.Available(release)
            } catch (_: Exception) {
                _state.value = UpdateState.Error(
                    message = NETWORK_FALLBACK_MESSAGE,
                    releasePageUrl = release.htmlUrl,
                    retryAction = RetryAction.DOWNLOAD
                )
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    fun installReadyApk(): InstallLaunchResult {
        val file = (_state.value as? UpdateState.ReadyToInstall)?.file
            ?: return InstallLaunchResult.Failed("没有可安装的更新")
        return UpdateInstaller.launch(appContext, file)
    }

    companion object {
        @Volatile
        private var instance: AppUpdater? = null

        fun get(context: Context): AppUpdater =
            instance ?: synchronized(this) {
                instance ?: AppUpdater(context).also { instance = it }
            }
    }
}

private suspend fun downloadApk(
    context: Context,
    release: GitHubRelease,
    asset: GitHubReleaseAsset,
    onProgress: (downloadedBytes: Long, totalBytes: Long, complete: Boolean) -> Unit
): File {
    val directory = File(context.cacheDir, "updates").apply {
        check(exists() || mkdirs()) { "无法创建更新缓存目录" }
    }
    directory.listFiles()
        ?.filter { it.isFile && (it.extension.equals("apk", true) || it.extension.equals("part", true)) }
        ?.forEach(File::delete)
    val target = File(directory, "castflow-update.apk")
    val temporary = File(directory, "castflow-update.apk.part")
    try {
        require(GitHubUpdateUrls.isAllowedDownload(asset.downloadUrl)) { "更新下载地址不安全" }
        val connection = GitHubUpdateHttp.openFollowingRedirects(
            initialUrl = asset.downloadUrl,
            initialAllowed = GitHubUpdateUrls::isAllowedDownload,
            redirectAllowed = GitHubUpdateUrls::isAllowedRedirect
        ) {
            setRequestProperty("Accept", "application/octet-stream")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("GitHub 下载失败（$code）")
            val contentLength = connection.contentLengthLong.takeIf { it > 0 }
            val totalBytes = contentLength ?: asset.sizeBytes
            require(totalBytes <= 200L * 1024L * 1024L) { "更新安装包过大" }
            var downloaded = 0L
            connection.inputStream.use { input ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        require(downloaded <= 200L * 1024L * 1024L) { "更新安装包过大" }
                        output.write(buffer, 0, count)
                        onProgress(downloaded, totalBytes, false)
                    }
                }
            }
            onProgress(downloaded, totalBytes, true)
            if (asset.sizeBytes > 0) {
                require(downloaded == asset.sizeBytes) { "更新安装包大小不一致" }
            }
            verifyDownloadedApk(context, temporary, release)
            require(temporary.renameTo(target)) { "无法保存更新安装包" }
            return target
        } finally {
            connection.disconnect()
        }
    } catch (error: Throwable) {
        temporary.delete()
        target.delete()
        throw error
    }
}

@Suppress("DEPRECATION")
private fun verifyDownloadedApk(context: Context, file: File, release: GitHubRelease) {
    val flags = PackageManager.GET_SIGNING_CERTIFICATES
    val packageManager = context.packageManager
    val candidate = packageManager.getPackageArchiveInfo(file.absolutePath, flags)
        ?: throw IOException("更新安装包无效")
    require(candidate.packageName == context.packageName) { "更新安装包应用标识不一致" }
    require(candidate.longVersionCode > BuildConfig.VERSION_CODE.toLong()) {
        "更新安装包版本未增加"
    }
    require(candidate.versionName == release.versionName) { "更新安装包版本名不一致" }
    val installed = packageManager.getPackageInfo(context.packageName, flags)
    require(signersMatch(installed.signingInfo?.apkContentsSigners, candidate.signingInfo?.apkContentsSigners)) {
        "更新安装包签名不一致"
    }
}

internal fun signersMatch(installed: Array<Signature>?, candidate: Array<Signature>?): Boolean =
    !installed.isNullOrEmpty() &&
        !candidate.isNullOrEmpty() &&
        signerDigests(installed) == signerDigests(candidate)

private fun signerDigests(signatures: Array<Signature>): Set<String> =
    signatures.mapTo(mutableSetOf()) { signature ->
        MessageDigest.getInstance("SHA-256")
            .digest(signature.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

private fun cleanupUpdateCache(context: Context) {
    val directory = File(context.cacheDir, "updates")
    directory.listFiles()
        ?.filter { it.isFile && (it.extension.equals("apk", true) || it.extension.equals("part", true)) }
        ?.forEach(File::delete)
}

object UpdateInstaller {
    fun launch(context: Context, file: File): InstallLaunchResult {
        if (!context.packageManager.canRequestPackageInstalls()) {
            return runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        "package:${context.packageName}".toUri()
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                InstallLaunchResult.NeedsUnknownSourcesPermission
            }.getOrElse {
                InstallLaunchResult.Failed(it.message ?: "无法打开安装权限设置")
            }
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.clipData = ClipData.newRawUri(file.name, uri)
            context.startActivity(intent)
            InstallLaunchResult.Launched
        }.getOrElse {
            InstallLaunchResult.Failed(it.message ?: "无法启动安装器")
        }
    }
}
