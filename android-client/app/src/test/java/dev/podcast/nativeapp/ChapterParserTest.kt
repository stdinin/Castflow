package dev.podcast.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterParserTest {
    @Test fun parsesPodcastIndexJsonChaptersFilteringNonTocAndSorting() {
        val json = """
            {
              "version": "1.2.0",
              "chapters": [
                { "startTime": 300, "title": "Deep Dive", "url": "https://example.com/deep", "img": "https://example.com/d.jpg" },
                { "startTime": 120, "title": "Hidden Ad", "toc": false },
                { "startTime": 0, "title": "Welcome" }
              ]
            }
        """.trimIndent()

        val chapters = ChapterParser.parsePodcastIndexJson(json)
        assertEquals(2, chapters.size)
        assertEquals(0L, chapters[0].startMs)
        assertEquals("Welcome", chapters[0].title)
        assertEquals(300_000L, chapters[1].startMs)
        assertEquals("Deep Dive", chapters[1].title)
        assertEquals("https://example.com/deep", chapters[1].url)
        assertEquals("https://example.com/d.jpg", chapters[1].imageUrl)
    }

    @Test fun extractsShownotesChaptersAndTimestamps() {
        val notes = """
            <p>Topics covered today:</p>
            <p>00:00 - Intro &amp; Setup<br/>
            [05:30] Architecture Review<br/>
            (1:02:15) Closing Thoughts</p>
            <p>Jump back to 12:45 for benchmarks.</p>
        """.trimIndent()

        val chapters = ChapterParser.parseShownotesChapters(notes, episodeDurationMs = 4_500_000L)
        assertEquals(3, chapters.size)
        assertEquals(0L, chapters[0].startMs)
        assertEquals("Intro & Setup", chapters[0].title)
        assertEquals(330_000L, chapters[1].startMs)
        assertEquals("Architecture Review", chapters[1].title)
        assertEquals(3_735_000L, chapters[2].startMs)
        assertEquals("Closing Thoughts", chapters[2].title)

        val timestamps = ChapterParser.extractAllTimestamps(notes, episodeDurationMs = 4_500_000L)
        assertEquals(4, timestamps.size)
        assertEquals("12:45" to 765_000L, timestamps[3])
    }

    @Test fun binarySearchFindsCurrentChapterAndCalculatesDuration() {
        val chapters = listOf(
            EpisodeChapter(0L, "Start"),
            EpisodeChapter(60_000L, "Middle"),
            EpisodeChapter(180_000L, "End")
        )
        assertEquals(-1, ChapterParser.currentChapterIndex(emptyList(), 10_000L))
        assertEquals(0, ChapterParser.currentChapterIndex(chapters, 0L))
        assertEquals(0, ChapterParser.currentChapterIndex(chapters, 59_999L))
        assertEquals(1, ChapterParser.currentChapterIndex(chapters, 60_000L))
        assertEquals(1, ChapterParser.currentChapterIndex(chapters, 179_999L))
        assertEquals(2, ChapterParser.currentChapterIndex(chapters, 250_000L))

        assertEquals(60_000L, ChapterParser.chapterDurationMs(chapters, 0, 300_000L))
        assertEquals(120_000L, ChapterParser.chapterDurationMs(chapters, 1, 300_000L))
        assertEquals(120_000L, ChapterParser.chapterDurationMs(chapters, 2, 300_000L))
    }

    @Test fun separatesJoinedTimelinesAndPreservesNumbersInTitles() {
        val notes = "【你将听到】00:00:3430年前的合影00:02:12回忆01:15:01再见欢迎关注：某平台"
        assertEquals(listOf(
            EpisodeChapter(34_000L, "30年前的合影"),
            EpisodeChapter(132_000L, "回忆"),
            EpisodeChapter(4_501_000L, "再见")
        ), ChapterParser.parseShownotesChapters(notes))
    }

    @Test fun supportsChineseHeadingsPunctuationAndNoSpaceAfterTime() {
        val notes = "🕙 时间轴02:55　开场10:34　第二段\n【25：10】新话题\n·[1:02:30]结束"
        val chapters = ChapterParser.parseShownotesChapters(notes)
        assertEquals(listOf("开场", "第二段", "新话题", "结束"), chapters.map { it.title })
        assertEquals(listOf(175_000L, 634_000L, 1_510_000L, 3_750_000L), chapters.map { it.startMs })
    }

    @Test fun handlesTimestampRangesAndTrailingTimesWithoutDuplicateEntries() {
        val notes = "0:00-2:20 开场\n2:21 – 5:36 讨论\n5:37——新问题\n问答 (9:11\")\n[09:11]重复"
        val chapters = ChapterParser.parseShownotesChapters(notes)
        assertEquals(listOf("开场", "讨论", "新问题", "问答"), chapters.map { it.title })
        assertEquals(listOf(0L, 141_000L, 337_000L, 551_000L), chapters.map { it.startMs })
    }

    @Test fun onlyLinksPlayableTimestampsForShortPreviews() {
        val notes = "02:08 开场\n03:00 开始\n10:01 访谈\n01:40:00 结束"
        assertEquals(listOf(EpisodeChapter(128_000L, "开场")),
            ChapterParser.parseShownotesChapters(notes, 180_000L))
        assertEquals(listOf("02:08" to 128_000L), ChapterParser.extractAllTimestamps(notes, 180_000L))
        assertEquals(4, ChapterParser.parseShownotesChapters(notes).size)
    }

    @Test fun notesKeepParagraphsAndRejectNonChapterContent() {
        val html = "<p>访谈 &amp; 讨论</p><p>人物&#xFF1A;甲<br>地点：南京</p>"
        assertEquals("访谈 & 讨论\n\n人物：甲\n地点：南京", ChapterParser.plainNotes(html))
        assertEquals(emptyList<EpisodeChapter>(), ChapterParser.parseShownotesChapters(
            "活动时间：14:00-16:00\n发布于 12:10，订阅即可收听\n25:67 错误"))
        assertEquals(null, ChapterParser.parseChapterTimeMs("NaN:20"))
        assertEquals(null, ChapterParser.parseChapterTimeMs("-2:30"))
        assertEquals(null, ChapterParser.parseChapterTimeMs("1:75:20"))
    }

    @Test fun unchapteredEpisodesGetSeparateTimeJumps() {
        assertEquals(emptyList<Long>(), ChapterParser.quickSeekPoints(0))
        assertEquals(listOf(0L, 30_000L, 60_000L), ChapterParser.quickSeekPoints(90_000))
        assertEquals(300_000L, ChapterParser.quickSeekPoints(7_200_000)[1])
        assertEquals(1, ChapterParser.playableChapters(listOf(
            EpisodeChapter(0, "Start"), EpisodeChapter(60_000, "Outside")), 60_000).size)
    }
}
