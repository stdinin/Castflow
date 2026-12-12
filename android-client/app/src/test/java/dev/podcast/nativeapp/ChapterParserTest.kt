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
}
