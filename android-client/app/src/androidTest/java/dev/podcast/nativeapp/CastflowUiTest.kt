package dev.podcast.nativeapp

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CastflowUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun t(key: String): String = uiText(key, composeRule.activity)

    private fun pressSystemBack() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeRule.waitForIdle()
    }

    private val testFeedUrl = "https://example.com/castflow-ui-test-feed.xml"
    private val testShowId = RssFeedParser.showIdForUrl(testFeedUrl)

    @After
    fun cleanup() {
        val graph = CastflowGraph.get(composeRule.activity)
        graph.localStore.removeRssSubscription(testShowId)
        graph.playbackPreferences.update {
            it.copy(
                defaultSpeed = 1.0f,
                rewindSeconds = 15,
                forwardSeconds = 30,
                skipSilence = false,
                loudnessBoost = false,
                monoAudio = false,
                rewindAfterPause = true,
                autoDeletePlayedDownloads = false,
                continuousPlayback = true
            )
        }
    }

    @Test
    fun launchesHomeAndNavigatesLibraryWithRssAndOpmlActions() {
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(t("主页")).onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText(t("资料库")).onFirst().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(t("节目")).assertIsDisplayed()
        composeRule.onNodeWithText(t("已保存")).assertIsDisplayed()
        composeRule.onNodeWithText(t("最新单集")).assertIsDisplayed()
        composeRule.onNodeWithText(t("最近播放")).assertIsDisplayed()
        composeRule.onNodeWithText(t("下载")).assertIsDisplayed()
        composeRule.onNodeWithText(t("订阅 RSS")).assertIsDisplayed()
        composeRule.onNodeWithText(t("导入/导出 OPML")).assertIsDisplayed()
    }

    @Test
    fun opensAndDismissesRssAndOpmlSheetsFromLibrary() {
        composeRule.onAllNodesWithText(t("资料库")).onFirst().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(t("订阅 RSS")).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(t("支持 RSS 2.0 与 Atom 订阅链接")).assertIsDisplayed()
        composeRule.onNodeWithText(t("解析订阅源")).assertIsDisplayed()
        pressSystemBack()

        composeRule.onNodeWithText(t("导入/导出 OPML")).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(t("OPML 订阅管理")).assertIsDisplayed()
        composeRule.onNodeWithText(t("选择 OPML 文件")).assertIsDisplayed()
        composeRule.onNodeWithText(t("导出 OPML")).assertIsDisplayed()
        pressSystemBack()
    }

    @Test
    fun localRssSubscriptionWorksSignedOutWithShowDetailFiltersAndShowSettings() {
        val sampleXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"
                 xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
                 xmlns:psc="http://podlove.org/simple-chapters">
              <channel>
                <title>Castflow UI Test Pod</title>
                <itunes:author>Castflow QA</itunes:author>
                <description>Clean-room RSS UI test feed.</description>
                <item>
                  <title>UI Test Episode Two</title>
                  <guid>ui-ep-2</guid>
                  <pubDate>Wed, 15 Jan 2025 10:00:00 +0000</pubDate>
                  <enclosure url="https://cdn.example.com/ui-ep-2.mp3" length="1200000" type="audio/mpeg" />
                  <itunes:duration>25:00</itunes:duration>
                  <psc:chapters version="1.2">
                    <psc:chapter start="00:00:00" title="Opening" />
                    <psc:chapter start="00:10:00" title="Main Topic" />
                  </psc:chapters>
                </item>
                <item>
                  <title>UI Test Episode One</title>
                  <guid>ui-ep-1</guid>
                  <pubDate>Mon, 06 Jan 2025 10:00:00 +0000</pubDate>
                  <enclosure url="https://cdn.example.com/ui-ep-1.mp3" length="900000" type="audio/mpeg" />
                  <itunes:duration>15:00</itunes:duration>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val parsed = RssFeedParser.parse(sampleXml, testFeedUrl)
        CastflowGraph.get(composeRule.activity).localStore.upsertRssSubscription(parsed, groupTag = "QA")

        composeRule.onAllNodesWithText(t("资料库")).onFirst().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(t("节目")).performClick()
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Castflow UI Test Pod").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("QA").assertIsDisplayed()
        composeRule.onNodeWithText("Castflow UI Test Pod").performClick()
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("UI Test Episode Two").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription(t("已关注")).assertIsDisplayed()
        composeRule.onNodeWithText("UI Test Episode One").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(t("节目设置")).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(t("节目设置")).assertIsDisplayed()
        composeRule.onNodeWithText(t("跳过片头")).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(t("全部标为已播放")).performScrollTo().assertIsDisplayed()
        pressSystemBack()
    }

    @Test
    fun downloadsScreenShowsStorageCardAndStatusFilters() {
        composeRule.onAllNodesWithText(t("资料库")).onFirst().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(t("下载")).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(t("本机离线存储")).assertIsDisplayed()
        composeRule.onNodeWithText(t("下载中")).assertIsDisplayed()
        composeRule.onNodeWithText(t("已完成")).assertIsDisplayed()
        composeRule.onNodeWithText(t("失败")).assertIsDisplayed()
    }

    @Test
    fun searchTabRecognizesRssUrlAndRevealsSubscribeBanner() {
        composeRule.onAllNodesWithText(t("搜索")).onFirst().performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasSetTextAction()).performTextInput("https://example.com/podcast.xml")
        composeRule.waitForIdle()

        composeRule.onNodeWithText(t("订阅此 RSS 源")).assertIsDisplayed()
    }

    @Test
    fun settingsAndAppleAccountScreensWorkWithNewPlaybackPreferences() {
        composeRule.onNodeWithContentDescription(t("更多")).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(t("设置")).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(t("外观")).assertIsDisplayed()
        composeRule.onNodeWithText(t("订阅与导入")).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(t("播放设置")).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(t("跳过静音")).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(t("跳过静音")).performClick()
        composeRule.waitForIdle()

        assertTrue(CastflowGraph.get(composeRule.activity).playbackPreferences.read().skipSilence)

        composeRule.onNodeWithText(t("人声增强")).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(t("单声道混音")).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(t("暂停后智能回退")).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(t("播完自动删除下载")).performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithContentDescription(t("返回")).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription(t("更多")).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(t("账户")).performClick()
        composeRule.waitForIdle()
        composeRule.onNode(hasText(t("Apple 账户"), substring = true)).assertIsDisplayed()
    }
}
