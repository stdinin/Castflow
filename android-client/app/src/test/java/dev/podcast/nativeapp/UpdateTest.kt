package dev.podcast.nativeapp

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateTest {
    private fun releaseJson(
        tagName: String = "v1.3.0",
        body: String = "修复播放问题\n优化更新流程",
        htmlUrl: String = "https://github.com/stdinin/Castflow/releases/tag/v1.3.0",
        assetsJson: String = """
            [
              {
                "name": "Castflow-1.3.0.apk",
                "browser_download_url": "https://github.com/stdinin/Castflow/releases/download/v1.3.0/Castflow-1.3.0.apk",
                "size": 123456
              }
            ]
        """.trimIndent()
    ): String = """
        {
          "tag_name": "$tagName",
          "body": ${org.json.JSONObject.quote(body)},
          "html_url": "$htmlUrl",
          "assets": $assetsJson
        }
    """.trimIndent()

    @Test
    fun semanticVersionComparisonHandlesEveryNumericPart() {
        assertTrue(compareSemanticVersions("1.2.2", "1.3.0") < 0)
        assertTrue(compareSemanticVersions("1.10.0", "1.2.0") > 0)
        assertEquals(0, compareSemanticVersions("1.3.0", "1.3.0"))
        assertTrue(compareSemanticVersions("2.0.0-rc.1", "2.0.0") < 0)
        assertTrue(compareSemanticVersions("2.0.0-rc.10", "2.0.0-rc.2") > 0)
    }

    @Test
    fun automaticCheckRequiresEnabledSwitchAndElapsedInterval() {
        val now = 5_000_000_000L
        assertFalse(
            shouldRunAutomaticUpdateCheck(
                enabled = false,
                lastCheckTimestampMs = now - UPDATE_CHECK_INTERVAL_MS - 1,
                nowMs = now
            )
        )
        assertFalse(
            shouldRunAutomaticUpdateCheck(
                enabled = true,
                lastCheckTimestampMs = now - UPDATE_CHECK_INTERVAL_MS + 1,
                nowMs = now
            )
        )
        assertTrue(
            shouldRunAutomaticUpdateCheck(
                enabled = true,
                lastCheckTimestampMs = now - UPDATE_CHECK_INTERVAL_MS,
                nowMs = now
            )
        )
        assertTrue(shouldRunAutomaticUpdateCheck(true, 0L, now))
    }

    @Test
    fun releaseJsonParsesTagBodyApkAndReleasePage() {
        val release = GitHubReleaseParser.parse(releaseJson())
        assertEquals("v1.3.0", release.tagName)
        assertEquals("1.3.0", release.versionName)
        assertEquals("修复播放问题\n优化更新流程", release.changelog)
        assertEquals(1, release.assets.size)
        assertEquals(123456L, release.apkAsset?.sizeBytes)
        assertEquals(
            "https://github.com/stdinin/Castflow/releases/tag/v1.3.0",
            release.htmlUrl
        )
    }

    @Test
    fun releaseJsonAllowsNoApkAsset() {
        val release = GitHubReleaseParser.parse(
            releaseJson(
                assetsJson = """
                    [
                      {
                        "name": "release-notes.txt",
                        "browser_download_url": "https://example.com/release-notes.txt",
                        "size": 12
                      }
                    ]
                """.trimIndent()
            )
        )
        assertTrue(release.assets.isEmpty())
        assertEquals(null, release.apkAsset)
    }

    @Test
    fun releaseJsonAcceptsEmptyBodyAndFallsBackToLatestReleasePage() {
        val release = GitHubReleaseParser.parse(
            releaseJson(
                tagName = "1.4.0",
                body = "",
                htmlUrl = "https://example.com/not-github"
            )
        )
        assertEquals("", release.changelog)
        assertEquals("1.4.0", release.versionName)
        assertEquals(DEFAULT_RELEASE_PAGE_URL, release.htmlUrl)
    }

    @Test
    fun updateUrlsAllowOnlyStdininCastflowAndRejectOtherRepos() {
        assertEquals(
            "https://github.com/stdinin/Castflow/releases/latest",
            DEFAULT_RELEASE_PAGE_URL
        )
        assertEquals(
            "https://api.github.com/repos/stdinin/Castflow/releases/latest",
            GitHubUpdateUrls.API_URL
        )

        assertTrue(GitHubUpdateUrls.isAllowedApi("https://api.github.com/repos/stdinin/Castflow/releases/latest"))
        assertFalse(GitHubUpdateUrls.isAllowedApi("https://api.github.com/repos/lljszzc/Castflow/releases/latest"))
        assertFalse(GitHubUpdateUrls.isAllowedApi("https://api.github.com/repos/other/Castflow/releases/latest"))
        assertFalse(GitHubUpdateUrls.isAllowedApi("http://api.github.com/repos/stdinin/Castflow/releases/latest"))

        assertTrue(GitHubUpdateUrls.isAllowedReleasePage("https://github.com/stdinin/Castflow/releases"))
        assertTrue(GitHubUpdateUrls.isAllowedReleasePage("https://github.com/stdinin/Castflow/releases/tag/v1.5.0"))
        assertFalse(GitHubUpdateUrls.isAllowedReleasePage("https://github.com/lljszzc/Castflow/releases/tag/v1.5.0"))
        assertFalse(GitHubUpdateUrls.isAllowedReleasePage("https://github.com/other/Castflow/releases/latest"))

        assertTrue(
            GitHubUpdateUrls.isAllowedDownload(
                "https://github.com/stdinin/Castflow/releases/download/v1.5.0/Castflow-1.5.0.apk"
            )
        )
        assertFalse(
            GitHubUpdateUrls.isAllowedDownload(
                "https://github.com/lljszzc/Castflow/releases/download/v1.5.0/Castflow-1.5.0.apk"
            )
        )
        assertFalse(
            GitHubUpdateUrls.isAllowedDownload(
                "https://github.com/other/Castflow/releases/download/v1.5.0/Castflow-1.5.0.apk"
            )
        )
    }

    @Test
    fun releaseJsonIgnoresApkAssetsOutsideCastflowDownloads() {
        val release = GitHubReleaseParser.parse(
            releaseJson(
                htmlUrl = "https://github.com/lljszzc/Castflow/releases/tag/v1.5.0",
                assetsJson = """
                    [
                      {
                        "name": "unsafe.apk",
                        "browser_download_url": "https://gitee.com/example/Castflow/download.apk",
                        "size": 42
                      },
                      {
                        "name": "Castflow-1.5.0.apk",
                        "browser_download_url": "https://github.com/lljszzc/Castflow/releases/download/v1.5.0/Castflow-1.5.0.apk",
                        "size": 99
                      },
                      {
                        "name": "Castflow-1.5.0-fork.apk",
                        "browser_download_url": "https://github.com/other/Castflow/releases/download/v1.5.0/Castflow-1.5.0-fork.apk",
                        "size": 100
                      }
                    ]
                """.trimIndent()
            )
        )
        assertEquals(DEFAULT_RELEASE_PAGE_URL, release.htmlUrl)
        assertTrue(release.assets.isEmpty())
    }

    @Test
    fun releaseApkAssetPrefersProductionApkOverDebugEvenWhenDebugIsFirst() {
        val release = GitHubReleaseParser.parse(
            releaseJson(
                tagName = "v1.5.0",
                htmlUrl = "https://github.com/stdinin/Castflow/releases/tag/v1.5.0",
                assetsJson = """
                    [
                      {
                        "name": "Castflow-1.5.0-debug.apk",
                        "browser_download_url": "https://github.com/stdinin/Castflow/releases/download/v1.5.0/Castflow-1.5.0-debug.apk",
                        "size": 200
                      },
                      {
                        "name": "Castflow-1.5.0-profileLab.apk",
                        "browser_download_url": "https://github.com/stdinin/Castflow/releases/download/v1.5.0/Castflow-1.5.0-profileLab.apk",
                        "size": 210
                      },
                      {
                        "name": "Castflow-1.5.0-performance.apk",
                        "browser_download_url": "https://github.com/stdinin/Castflow/releases/download/v1.5.0/Castflow-1.5.0-performance.apk",
                        "size": 220
                      },
                      {
                        "name": "Castflow-1.5.0.apk",
                        "browser_download_url": "https://github.com/stdinin/Castflow/releases/download/v1.5.0/Castflow-1.5.0.apk",
                        "size": 230
                      }
                    ]
                """.trimIndent()
            )
        )
        assertEquals(4, release.assets.size)
        assertEquals("Castflow-1.5.0-debug.apk", release.assets.first().name)
        assertEquals("Castflow-1.5.0.apk", release.apkAsset?.name)
    }

    @Test
    fun selectPreferredApkAssetFollowsVariantRankingAndFallback() {
        fun asset(name: String) = GitHubReleaseAsset(
            name = name,
            downloadUrl = "https://github.com/stdinin/Castflow/releases/download/v1.5.0/$name",
            sizeBytes = 100L
        )

        val debug = asset("Castflow-1.5.0-debug.apk")
        val debugSecond = asset("app-debug.apk")
        val profileLab = asset("Castflow-1.5.0-profileLab.apk")
        val performance = asset("Castflow-1.5.0-performance.apk")
        val explicitRelease = asset("Castflow-1.5.0-release.apk")

        assertEquals(
            explicitRelease,
            selectPreferredApkAsset(listOf(debug, profileLab, performance, explicitRelease))
        )
        assertEquals(
            performance,
            selectPreferredApkAsset(listOf(debug, profileLab, performance))
        )
        assertEquals(
            profileLab,
            selectPreferredApkAsset(listOf(debug, profileLab))
        )
        assertEquals(
            debug,
            selectPreferredApkAsset(listOf(debug, debugSecond))
        )
        assertEquals(null, selectPreferredApkAsset(emptyList()))
    }

    @Test
    fun checkerUsesSemverInsteadOfReleaseAssetOrdering() = runBlocking {
        val checker = GitHubUpdateChecker("1.2.2") { releaseJson() }
        val available = checker.check() as UpdateCheckResult.Available
        assertEquals("1.3.0", available.release.versionName)

        val newerInstalled = GitHubUpdateChecker("1.10.0") { releaseJson() }
        assertEquals(
            "1.10.0",
            (newerInstalled.check() as UpdateCheckResult.UpToDate).versionName
        )
    }

    @Test
    fun redirectValidationRejectsHostChangesBeforeFollowing() {
        assertEquals(
            "https://github.com/stdinin/Castflow/releases/download/v1.3.0/Castflow.apk",
            resolveAllowedRedirect(
                "https://github.com/stdinin/Castflow/releases/download/old/Castflow.apk",
                "/stdinin/Castflow/releases/download/v1.3.0/Castflow.apk",
                GitHubUpdateUrls::isAllowedRedirect
            )
        )
        assertTrue(
            runCatching {
                resolveAllowedRedirect(
                    "https://github.com/stdinin/Castflow/releases/download/v1.3.0/Castflow.apk",
                    "https://example.com/Castflow.apk",
                    GitHubUpdateUrls::isAllowedRedirect
                )
            }.isFailure
        )
        assertTrue(GitHubUpdateUrls.isAllowedRedirect("https://release-assets.githubusercontent.com/file"))
        assertEquals(5, MAX_UPDATE_REDIRECTS)
    }

    @Test
    fun downloadProgressEmitsOnPercentOrTimeAndForcesCompletion() {
        var now = 0L
        val throttle = DownloadProgressThrottle(now = { now })
        assertTrue(throttle.shouldEmit(0, 1_000))
        now = 10
        assertFalse(throttle.shouldEmit(0, 1_000))
        now = 20
        assertTrue(throttle.shouldEmit(20, 1_000))
        now = 30
        assertFalse(throttle.shouldEmit(21, 1_000))
        now = 120
        assertTrue(throttle.shouldEmit(21, 1_000))
        assertTrue(throttle.shouldEmit(21, 1_000, complete = true))
    }
}
