package dev.podcast.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RssFeedParserTest {
    @Test fun parsesRss2WithItunesPodloveChaptersAndPodcasting2Tags() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"
                 xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
                 xmlns:content="http://purl.org/rss/1.0/modules/content/"
                 xmlns:psc="http://podlove.org/simple-chapters"
                 xmlns:podcast="https://podcastindex.org/namespace/1.0">
              <channel>
                <title>Design &amp; Systems Cast</title>
                <link>https://example.com/podcast</link>
                <language>zh-CN</language>
                <itunes:author>Ada &amp; Grace</itunes:author>
                <itunes:summary>Weekly engineering conversations.</itunes:summary>
                <itunes:image href="https://cdn.example.com/cover.jpg" />
                <itunes:new-feed-url>https://cdn.example.com/new-feed.xml</itunes:new-feed-url>
                <item>
                  <title>Episode 2: Glass UI</title>
                  <guid>ep-002</guid>
                  <link>https://example.com/ep/2</link>
                  <pubDate>Tue, 10 Dec 2024 08:30:00 +0000</pubDate>
                  <enclosure url="https://cdn.example.com/ep2.mp3" length="24680123" type="audio/mpeg" />
                  <itunes:duration>01:02:03</itunes:duration>
                  <description>Short summary</description>
                  <content:encoded><![CDATA[<p>Detailed shownotes for Episode 2.</p>]]></content:encoded>
                  <podcast:chapters url="https://cdn.example.com/ep2-chapters.json" type="application/json+chapters" />
                  <psc:chapters version="1.2">
                    <psc:chapter start="00:00:00" title="Intro" />
                    <psc:chapter start="00:12:30" title="Frost &amp; Motion" href="https://example.com/frost" />
                  </psc:chapters>
                </item>
                <item>
                  <title>Episode 1: Launch</title>
                  <guid>ep-001</guid>
                  <pubDate>Mon, 02 Dec 2024 08:00:00 GMT</pubDate>
                  <enclosure url="https://cdn.example.com/ep1.m4a" length="1024" type="audio/mp4" />
                  <itunes:duration>45:10</itunes:duration>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val feedUrl = "https://Example.COM/feed.xml/"
        val parsed = RssFeedParser.parse(xml, feedUrl)

        assertEquals("Design & Systems Cast", parsed.show.title)
        assertEquals("Ada & Grace", parsed.show.author)
        assertEquals("https://cdn.example.com/cover.jpg", parsed.show.artwork)
        assertEquals("https://cdn.example.com/new-feed.xml", parsed.redirectUrl)
        assertEquals("zh-CN", parsed.language)
        assertTrue(parsed.show.id.startsWith("rss_"))
        assertFalse(isAppleCatalogId(parsed.show.id))

        assertEquals(2, parsed.episodes.size)
        val ep2 = parsed.episodes[0]
        val ep1 = parsed.episodes[1]
        assertEquals("Episode 2: Glass UI", ep2.title)
        assertEquals("https://cdn.example.com/ep2.mp3", ep2.audio)
        assertEquals(3_723_000L, ep2.duration)
        assertEquals(24_680_123L, ep2.fileSizeBytes)
        assertEquals("https://cdn.example.com/ep2-chapters.json", ep2.chaptersUrl)
        assertTrue(ep2.description.contains("Detailed shownotes"))
        assertTrue(ep2.pubDateMs > ep1.pubDateMs)
        assertEquals(2_710_000L, ep1.duration)

        val chapters = parsed.chaptersByEpisodeId[ep2.id].orEmpty()
        assertEquals(2, chapters.size)
        assertEquals("Intro", chapters[0].title)
        assertEquals(750_000L, chapters[1].startMs)
        assertEquals("https://example.com/frost", chapters[1].url)
    }

    @Test fun parsesAtom10FeedWithAudioEnclosures() {
        val atom = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Atom Podcast</title>
              <subtitle>Clean Atom audio feed</subtitle>
              <logo>https://example.com/logo.png</logo>
              <author><name>Linus</name></author>
              <link rel="alternate" href="https://example.com/atom" />
              <entry>
                <id>tag:example.com,2025:1</id>
                <title>First Atom Episode</title>
                <updated>2025-01-15T10:00:00Z</updated>
                <summary>Summary text</summary>
                <link rel="enclosure" type="audio/mpeg" href="https://cdn.example.com/atom1.mp3" length="555000" />
              </entry>
            </feed>
        """.trimIndent()

        val parsed = RssFeedParser.parse(atom, "https://example.com/atom.xml")
        assertEquals("Atom Podcast", parsed.show.title)
        assertEquals("Linus", parsed.show.author)
        assertEquals("https://example.com/logo.png", parsed.show.artwork)
        assertEquals(1, parsed.episodes.size)
        assertEquals("https://cdn.example.com/atom1.mp3", parsed.episodes[0].audio)
        assertEquals(555_000L, parsed.episodes[0].fileSizeBytes)
        assertTrue(parsed.episodes[0].pubDateMs > 0L)
    }

    @Test fun canonicalUrlAndDeterministicIdsNormalizeHostCaseAndTrailingSlash() {
        val a = RssFeedParser.showIdForUrl("https://Example.COM:443/feed.xml/")
        val b = RssFeedParser.showIdForUrl("https://example.com/feed.xml")
        assertEquals(a, b)
        val c = RssFeedParser.showIdForUrl("https://example.com/other.xml")
        assertNotEquals(a, c)

        val ep1 = RssFeedParser.episodeIdFor(a, "guid-1", "https://cdn/a.mp3", "A")
        val ep2 = RssFeedParser.episodeIdFor(a, "guid-1", "https://cdn/b.mp3", "B")
        assertEquals(ep1, ep2)
        assertTrue(ep1.startsWith("rssep_"))
    }

    @Test fun parsesDurationsAndRssDatesAcrossFormats() {
        assertEquals(5_400_000L, RssFeedParser.parseDurationMs("1:30:00"))
        assertEquals(125_000L, RssFeedParser.parseDurationMs("02:05"))
        assertEquals(3_661_000L, RssFeedParser.parseDurationMs("3661"))
        assertEquals(0L, RssFeedParser.parseDurationMs("invalid"))

        assertTrue(RssFeedParser.parseRssDateMs("2025-03-01T12:00:00Z") > 0L)
        assertTrue(RssFeedParser.parseRssDateMs("Fri, 01 Mar 2025 12:00:00 +0800") > 0L)
        assertTrue(RssFeedParser.parseRssDateMs("01 Sept 2025 09:30:00 GMT") > 0L)
        assertEquals(0L, RssFeedParser.parseRssDateMs("not-a-date"))
    }

    @Test fun rejectsBlankXmlAndXxeDoctype() {
        try {
            RssFeedParser.parse("   ", "https://example.com/feed.xml")
            fail("Expected blank XML to fail")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        val xxe = """
            <?xml version="1.0"?>
            <!DOCTYPE foo [<!ENTITY bar SYSTEM "file:///etc/passwd">]>
            <rss version="2.0"><channel><title>&bar;</title></channel></rss>
        """.trimIndent()
        try {
            RssFeedParser.parse(xxe, "https://example.com/xxe.xml")
            fail("Expected DOCTYPE/XXE feed to be rejected")
        } catch (_: Exception) {
            // expected
        }
    }
}
