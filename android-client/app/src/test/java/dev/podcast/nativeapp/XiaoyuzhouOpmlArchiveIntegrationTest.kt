package dev.podcast.nativeapp

import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XiaoyuzhouOpmlArchiveIntegrationTest {
    private val justPodUrl = "https://justpodmedia.com/rss/left-right.xml"
    private val xyzLeftRightUrl = "https://feed.xyzfm.space/cv4bkgpuglwp"
    private val xyzTechUrl = "https://feed.xyzfm.space/xyztech001"
    private val firesideUrl = "https://feeds.fireside.fm/ggtalk/rss"

    @Test
    fun realisticChineseOpmlParsesBomNestedCategoriesLowercaseXmlUrlAndDeduplicatesAliases() {
        val opml = "\uFEFF  \n" + """
            <?xml version="1.0" encoding="UTF-8"?>
            <opml version="2.0">
              <head>
                <title>小宇宙与中文播客订阅</title>
              </head>
              <body>
                <outline text="全部订阅" title="全部订阅">
                  <outline text="商业与社会" title="商业与社会">
                    <outline type="rss" text="声东击西" xmlurl="https://justpodmedia.com/rss/left-right.xml" htmlUrl="https://justpod.fm/left-right" />
                    <outline type="rss" text="声东击西（小宇宙镜像）" xmlUrl="http://FEED.XYZFM.SPACE:80/cv4bkgpuglwp/?utm_source=opml" />
                    <outline type="rss" text="纵横四海" xmlurl="http://feed.xyzfm.space/xyztech001/" htmlurl="https://www.xiaoyuzhoufm.com/podcast/xyztech001" />
                  </outline>
                  <outline text="技术开发">
                    <outline text="">
                      <outline type="rss" title="GGTalk" xmlUrl="https://feeds.fireside.fm/ggtalk/rss" htmlUrl="https://ggtalk.fireside.fm" />
                      <outline type="rss" title="GGTalk Duplicate" xmlUrl="https://FEEDS.FIRESIDE.FM/ggtalk/rss/" />
                    </outline>
                  </outline>
                </outline>
                <outline type="rss" text="未分组中文播客" xmlurl="https://feed.xyzfm.space/ungrouped99" />
              </body>
            </opml>
        """.trimIndent()

        val entries = OpmlCodec.parse(opml)
        assertEquals(4, entries.size)

        val leftRight = entries[0]
        assertEquals("声东击西", leftRight.title)
        assertEquals(justPodUrl, leftRight.xmlUrl)
        assertEquals("商业与社会", leftRight.group)
        assertEquals("https://justpod.fm/left-right", leftRight.htmlUrl)

        val xyzTech = entries[1]
        assertEquals("纵横四海", xyzTech.title)
        assertEquals("https://feed.xyzfm.space/xyztech001/", xyzTech.xmlUrl)
        assertEquals("商业与社会", xyzTech.group)

        val fireside = entries[2]
        assertEquals("GGTalk", fireside.title)
        assertEquals(firesideUrl, fireside.xmlUrl)
        assertEquals("技术开发", fireside.group)

        val ungrouped = entries[3]
        assertEquals("未分组中文播客", ungrouped.title)
        assertEquals("", ungrouped.group)
    }

    @Test
    fun parsesXiaoyuzhouDirectRssWithShownotesTimestampsChaptersAndTranscripts() {
        val xml = "\uFEFF" + """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"
                 xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
                 xmlns:content="http://purl.org/rss/1.0/modules/content/"
                 xmlns:psc="http://podlove.org/simple-chapters"
                 xmlns:podcast="https://podcastindex.org/namespace/1.0">
              <channel>
                <title>技术与生活</title>
                <link>https://www.xiaoyuzhoufm.com/podcast/xyztech001</link>
                <description>一档关注工程与产品的中文播客。</description>
                <language>zh-CN</language>
                <itunes:author>林远 &amp; 陈墨</itunes:author>
                <itunes:image href="https://image.xyzcdn.net/cover-main.jpg" />
                <item>
                  <title>EP.102 客户端架构演进</title>
                  <guid isPermaLink="false">67b00102aabbccdd</guid>
                  <pubDate>Thu, 20 Feb 2025 08:30:00 +0800</pubDate>
                  <description>简短摘要</description>
                  <content:encoded><![CDATA[
                    <p>本期聊聊 Android 播客客户端架构与离线体验。</p>
                    <p>时间轴：</p>
                    <p>00:00 开场与近期动态</p>
                    <p>12:30 RSS 解析与增量刷新</p>
                    <p>38:45 本地存档与性能优化</p>
                  ]]></content:encoded>
                  <enclosure url="https://media.xyzcdn.net/ep102.m4a" length="48123456" type="audio/mp4" />
                  <itunes:duration>3612.5</itunes:duration>
                  <itunes:image href="https://image.xyzcdn.net/ep102.jpg" />
                  <podcast:chapters url="https://cdn.example.com/ep102-chapters.json" type="application/json+chapters" />
                  <podcast:transcript url="https://cdn.example.com/ep102.vtt" type="text/vtt" language="zh-CN" />
                </item>
                <item>
                  <title>EP.101 Podlove 章节示例</title>
                  <guid isPermaLink="false">67b00101aabbccdd</guid>
                  <pubDate>Mon, 10 Feb 2025 00:30:00 GMT</pubDate>
                  <description>带有 Podlove 内联章节的单集。</description>
                  <enclosure url="https://media.xyzcdn.net/ep101.mp3" length="32000000" type="audio/mpeg" />
                  <itunes:duration>01:05:20</itunes:duration>
                  <psc:chapters version="1.2">
                    <psc:chapter start="00:00:00" title="开场" />
                    <psc:chapter start="00:20:00" title="核心议题" href="https://example.com/topic" />
                  </psc:chapters>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val parsed = RssFeedParser.parse(xml, xyzTechUrl)
        assertEquals("技术与生活", parsed.show.title)
        assertEquals("林远 & 陈墨", parsed.show.author)
        assertEquals("zh-CN", parsed.language)
        assertEquals(2, parsed.episodes.size)

        val ep102 = parsed.episodes[0]
        val ep101 = parsed.episodes[1]
        assertTrue(ep102.pubDateMs > ep101.pubDateMs)
        assertEquals(3_612_500L, ep102.duration)
        assertEquals(3_920_000L, ep101.duration)
        assertEquals("https://cdn.example.com/ep102-chapters.json", ep102.chaptersUrl)
        assertEquals(48_123_456L, ep102.fileSizeBytes)
        assertTrue(ep102.description.contains("RSS 解析与增量刷新"))

        val shownoteChapters = ChapterParser.parseShownotesChapters(ep102.description, ep102.duration)
        assertEquals(3, shownoteChapters.size)
        assertEquals("开场与近期动态", shownoteChapters[0].title)
        assertEquals(750_000L, shownoteChapters[1].startMs)
        assertEquals("RSS 解析与增量刷新", shownoteChapters[1].title)

        val transcripts = parsed.transcriptsByEpisodeId[ep102.id].orEmpty()
        assertEquals(1, transcripts.size)
        assertEquals("https://cdn.example.com/ep102.vtt", transcripts[0].url)

        val podloveChapters = parsed.chaptersByEpisodeId[ep101.id].orEmpty()
        assertEquals(2, podloveChapters.size)
        assertEquals("开场", podloveChapters[0].title)
        assertEquals(1_200_000L, podloveChapters[1].startMs)
        assertEquals("https://example.com/topic", podloveChapters[1].url)
    }

    @Test
    fun xiaoyuzhouCatalogFallbackDisambiguatesSameTitleAndBuildsFull300EpisodeArchive() {
        val sameTitleOtherFeed = JSONObject()
            .put("kind", "podcast")
            .put("collectionId", 100001L)
            .put("collectionName", "声东击西")
            .put("artistName", "同名其他播客")
            .put("feedUrl", "https://example.com/other-left-right.xml")
        val targetXyzFeed = JSONObject()
            .put("kind", "podcast")
            .put("collectionId", 1493503146L)
            .put("collectionName", "声东击西")
            .put("artistName", "徐涛")
            .put("artworkUrl600", "https://image.xyzcdn.net/left-right-600.jpg")
            .put("collectionViewUrl", "https://podcasts.apple.com/cn/podcast/id1493503146")
            .put("feedUrl", "http://FEED.XYZFM.SPACE:80/cv4bkgpuglwp/")
        val response = JSONObject().put(
            "results",
            JSONArray().put(sameTitleOtherFeed).put(targetXyzFeed)
        )

        val matchedFromHttps = findRssCatalogMatch("$xyzLeftRightUrl?utm_source=xyz", response)
        val matchedFromAlias = findRssCatalogMatch(justPodUrl, response)
        assertNotNull(matchedFromHttps)
        assertNotNull(matchedFromAlias)
        assertEquals(1493503146L, matchedFromHttps!!.getLong("collectionId"))
        assertEquals(1493503146L, matchedFromAlias!!.getLong("collectionId"))
        assertNull(findRssCatalogMatch("https://feed.xyzfm.space/unrelated999", response))

        val catalogEpisodes = (1..300).map { index ->
            PodcastItem(
                id = (500_000 + index).toString(),
                type = "podcast-episodes",
                title = "Vol.$index 历史单集",
                author = "",
                artwork = "",
                audio = "https://media.xyzcdn.net/lr-$index.m4a",
                description = "第 $index 期简介",
                duration = 1_800_000L,
                guid = "lr-guid-$index",
                pubDateMs = 1_700_000_000_000L + index * 86_400_000L
            )
        }
        val parsed = rssFeedFromCatalog(xyzLeftRightUrl, matchedFromHttps, catalogEpisodes + catalogEpisodes.first())
        assertEquals(300, parsed.episodes.size)
        assertEquals("声东击西", parsed.show.title)
        assertEquals("徐涛", parsed.show.author)
        assertEquals("https://image.xyzcdn.net/left-right-600.jpg", parsed.show.artwork)
        assertEquals("1493503146", catalogShowId(parsed.show))
        assertEquals("Vol.300 历史单集", parsed.episodes.first().title)
        assertEquals("Vol.1 历史单集", parsed.episodes.last().title)
        assertTrue(parsed.episodes.all { it.showId == parsed.show.id && it.feedUrl == xyzLeftRightUrl && it.author == "徐涛" })
    }

    @Test
    fun partialRefreshPreserves300EpisodeArchiveStableIdsOldChaptersAndAppliesLatestUpdates() {
        val showId = RssFeedParser.showIdForUrl(xyzTechUrl)
        val show = PodcastItem(
            id = showId,
            type = "podcasts",
            title = "技术与生活",
            author = "林远",
            artwork = "https://image.xyzcdn.net/cover.jpg",
            audio = "",
            description = "初始简介",
            duration = 0L,
            url = "https://www.xiaoyuzhoufm.com/podcast/xyztech001",
            showId = showId,
            feedUrl = xyzTechUrl
        )
        fun episode(index: Int, titleSuffix: String = "", description: String = "原始简介 $index"): PodcastItem {
            val guid = "xyz-guid-$index"
            val audio = "https://media.xyzcdn.net/ep-$index.m4a"
            val title = "EP.$index$titleSuffix"
            return PodcastItem(
                id = RssFeedParser.episodeIdFor(showId, guid, audio, title),
                type = "podcast-episodes",
                title = title,
                author = "林远",
                artwork = "https://image.xyzcdn.net/cover.jpg",
                audio = audio,
                description = description,
                duration = 2_400_000L,
                showId = showId,
                feedUrl = xyzTechUrl,
                guid = guid,
                pubDateMs = 1_700_000_000_000L + index * 86_400_000L
            )
        }

        val initialArchive = (1..300).map { episode(it) }.reversed()
        val ep1Id = episode(1).id
        val ep150Id = episode(150).id
        val ep290Id = episode(290).id
        val ep300Id = episode(300).id

        val initialFeed = ParsedRssFeed(
            feedUrl = xyzTechUrl,
            show = show,
            episodes = initialArchive,
            chaptersByEpisodeId = mapOf(
                ep1Id to listOf(EpisodeChapter(0L, "首期章节")),
                ep150Id to listOf(EpisodeChapter(60_000L, "中期章节")),
                ep290Id to listOf(EpisodeChapter(120_000L, "旧章节 290")),
                ep300Id to listOf(EpisodeChapter(0L, "旧章节 300"))
            )
        )
        val initialSub = buildRssSubscription(initialFeed, existing = null, nowMs = 1_000L)
        assertEquals(300, initialSub.episodes.size)

        // Partial refresh returns only the latest 20 episodes: 285..304 (16 overlapping + 4 new).
        val partialLatest20 = (285..304).map { idx ->
            if (idx <= 300) {
                episode(idx, titleSuffix = "（已修订）", description = "更新后的 Shownotes $idx")
            } else {
                episode(idx, description = "全新单集 $idx")
            }
        }.reversed()

        val refreshedSub = buildRssSubscription(
            parsed = ParsedRssFeed(
                feedUrl = xyzTechUrl,
                show = show.copy(description = "更新后的节目简介"),
                episodes = partialLatest20,
                chaptersByEpisodeId = mapOf(
                    ep300Id to listOf(EpisodeChapter(0L, "修订后的章节 300"))
                )
            ),
            existing = initialSub,
            nowMs = 2_000L
        )

        // Persist and reload through LocalLibraryCodec to verify archive durability.
        val snapshot = LocalLibrarySnapshot(
            rssSubscriptions = listOf(refreshedSub),
            localSavedEpisodes = listOf(episode(1)),
            playbackHistory = listOf(PlaybackHistoryEntry(episode(150), 1_500L))
        )
        val encoded = LocalLibraryCodec.encode(snapshot)
        val restored = LocalLibraryCodec.decode(JSONObject(encoded.toString()))
        val restoredSub = restored.rssSubscriptions.single()

        assertEquals(304, restoredSub.episodes.size)
        assertEquals(304, restoredSub.episodes.map { it.id }.distinct().size)
        assertEquals(1_000L, restoredSub.subscribedAtMs)
        assertEquals(2_000L, restoredSub.lastRefreshedMs)
        assertEquals("EP.304", restoredSub.episodes.first().title)
        assertEquals(ep1Id, restoredSub.episodes.last().id)

        // Descending pubDate order preserved across all 304 episodes.
        assertTrue(restoredSub.episodes.zipWithNext().all { (newer, older) -> newer.pubDateMs >= older.pubDateMs })

        // Latest 20 overlapping episodes received updated titles/descriptions with unchanged IDs.
        val updated290 = restoredSub.episodes.single { it.id == ep290Id }
        assertEquals("EP.290（已修订）", updated290.title)
        assertEquals("更新后的 Shownotes 290", updated290.description)

        // Old chapters on archived episodes and non-overwritten overlapping episodes stay intact.
        assertEquals("首期章节", restoredSub.chaptersByEpisodeId[ep1Id]?.single()?.title)
        assertEquals("中期章节", restoredSub.chaptersByEpisodeId[ep150Id]?.single()?.title)
        assertEquals("旧章节 290", restoredSub.chaptersByEpisodeId[ep290Id]?.single()?.title)
        assertEquals("修订后的章节 300", restoredSub.chaptersByEpisodeId[ep300Id]?.single()?.title)

        // Saved episodes & history still point to the exact stable IDs present in the archive.
        assertEquals(ep1Id, restored.localSavedEpisodes.single().id)
        assertEquals(ep150Id, restored.playbackHistory.single().episode.id)
        assertTrue(restoredSub.episodes.any { it.id == restored.localSavedEpisodes.single().id })
        assertTrue(restoredSub.episodes.any { it.id == restored.playbackHistory.single().episode.id })

        // Empty feed refresh retains all 304 episodes and their chapters.
        val afterEmptyRefresh = buildRssSubscription(
            parsed = ParsedRssFeed(xyzTechUrl, show, emptyList()),
            existing = restoredSub,
            nowMs = 3_000L
        )
        assertEquals(304, afterEmptyRefresh.episodes.size)
        assertEquals(restoredSub.episodes, afterEmptyRefresh.episodes)
        assertEquals(restoredSub.chaptersByEpisodeId, afterEmptyRefresh.chaptersByEpisodeId)
        assertEquals(1_000L, afterEmptyRefresh.subscribedAtMs)
        assertEquals(3_000L, afterEmptyRefresh.lastRefreshedMs)
    }

    @Test
    fun aliasReimportPreservesShowIdentitySubscribedAtAndRemappedEpisodeIdsInBothDirections() {
        val originalXml = """
            <rss version="2.0"><channel><title>声东击西</title>
              <item><title>Vol.1 起点</title><guid>lr-001</guid><pubDate>Mon, 01 Jan 2024 08:00:00 +0800</pubDate>
                <enclosure url="https://media.example.com/lr-001.mp3" type="audio/mpeg" />
              </item>
              <item><title>Vol.2 旧标题</title><guid>lr-002</guid><pubDate>Mon, 08 Jan 2024 08:00:00 +0800</pubDate>
                <enclosure url="https://media.example.com/lr-002.mp3" type="audio/mpeg" />
              </item>
            </channel></rss>
        """.trimIndent()
        val aliasXml = """
            <rss version="2.0"><channel><title>声东击西</title>
              <item><title>Vol.2 更新标题</title><guid>lr-002</guid><pubDate>Mon, 08 Jan 2024 08:00:00 +0800</pubDate>
                <enclosure url="https://media.xyzcdn.net/lr-002.m4a" type="audio/mp4" />
              </item>
              <item><title>Vol.3 新单集</title><guid>lr-003</guid><pubDate>Mon, 15 Jan 2024 08:00:00 +0800</pubDate>
                <enclosure url="https://media.xyzcdn.net/lr-003.m4a" type="audio/mp4" />
              </item>
            </channel></rss>
        """.trimIndent()

        // Direction 1: justpodmedia -> xyzfm.space
        val firstFromJustPod = buildRssSubscription(RssFeedParser.parse(originalXml, justPodUrl), null, nowMs = 100L)
        val savedEp2Id = firstFromJustPod.episodes.single { it.guid == "lr-002" }.id
        val mergedFromXyz = buildRssSubscription(RssFeedParser.parse(aliasXml, xyzLeftRightUrl), firstFromJustPod, nowMs = 200L)

        assertEquals(justPodUrl, mergedFromXyz.feedUrl)
        assertEquals(firstFromJustPod.show.id, mergedFromXyz.show.id)
        assertEquals(100L, mergedFromXyz.subscribedAtMs)
        assertEquals(3, mergedFromXyz.episodes.size)
        val remappedEp2 = mergedFromXyz.episodes.single { it.guid == "lr-002" }
        assertEquals(savedEp2Id, remappedEp2.id)
        assertEquals("Vol.2 更新标题", remappedEp2.title)
        assertTrue(mergedFromXyz.episodes.all { it.showId == firstFromJustPod.show.id && it.feedUrl == justPodUrl })

        // Direction 2: xyzfm.space -> justpodmedia
        val firstFromXyz = buildRssSubscription(RssFeedParser.parse(originalXml, xyzLeftRightUrl), null, nowMs = 500L)
        val xyzEp2Id = firstFromXyz.episodes.single { it.guid == "lr-002" }.id
        val mergedFromJustPod = buildRssSubscription(RssFeedParser.parse(aliasXml, justPodUrl), firstFromXyz, nowMs = 600L)

        assertEquals(xyzLeftRightUrl, mergedFromJustPod.feedUrl)
        assertEquals(firstFromXyz.show.id, mergedFromJustPod.show.id)
        assertEquals(500L, mergedFromJustPod.subscribedAtMs)
        assertEquals(3, mergedFromJustPod.episodes.size)
        assertEquals(xyzEp2Id, mergedFromJustPod.episodes.single { it.guid == "lr-002" }.id)
    }

    @Test
    fun opmlExportAndReparseRoundTripPreservesChineseGroupsAndDeduplicatesAliases() {
        val entries = listOf(
            OpmlEntry(title = "声东击西", xmlUrl = justPodUrl, htmlUrl = "https://justpod.fm", group = "商业与社会"),
            OpmlEntry(title = "声东击西（重复别名）", xmlUrl = xyzLeftRightUrl, group = "其他"),
            OpmlEntry(title = "纵横四海", xmlUrl = xyzTechUrl, htmlUrl = "https://www.xiaoyuzhoufm.com/podcast/xyztech001", group = "商业与社会"),
            OpmlEntry(title = "GGTalk", xmlUrl = firesideUrl, group = "技术开发"),
            OpmlEntry(title = "随听节目", xmlUrl = "https://example.com/casual.xml")
        )

        val exported = OpmlCodec.export(
            entries = entries,
            documentTitle = "听见订阅备份",
            createdAt = ZonedDateTime.of(2025, 2, 20, 8, 0, 0, 0, ZoneOffset.UTC)
        )
        val reparsed = OpmlCodec.parse(exported)

        assertEquals(4, reparsed.size)
        val byKey = reparsed.associateBy { rssSubscriptionKey(it.xmlUrl) }
        assertEquals("商业与社会", byKey[rssSubscriptionKey(justPodUrl)]?.group)
        assertEquals("声东击西", byKey[rssSubscriptionKey(xyzLeftRightUrl)]?.title)
        assertEquals("商业与社会", byKey[rssSubscriptionKey(xyzTechUrl)]?.group)
        assertEquals("技术开发", byKey[rssSubscriptionKey(firesideUrl)]?.group)
        assertEquals("", byKey[rssSubscriptionKey("https://example.com/casual.xml")]?.group)
    }
}
