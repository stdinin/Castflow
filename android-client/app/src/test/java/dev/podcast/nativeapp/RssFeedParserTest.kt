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

    @Test fun parsesXiaoyuzhouStyleFeedWithTranscriptsContentEncodedControlCharsAndMultipleEnclosures() {
        val xml = "\uFEFF" + """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"
                 xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"
                 xmlns:content="http://purl.org/rss/1.0/modules/content/"
                 xmlns:media="http://search.yahoo.com/mrss/"
                 xmlns:podcast="https://podcastindex.org/namespace/1.0">
              <channel>
                <title><![CDATA[声东击西 &#8211; 科技 &amp; 文化]]></title>
                <link>https://www.xiaoyuzhoufm.com/podcast/cv4bkgpuglwp</link>
                <language>zh-CN</language>
                <itunes:author>徐涛</itunes:author>
                <itunes:image href="https://image.xyzcdn.net/show.jpg" />
                <item>
                  <title><![CDATA[Vol.200 深入聊聊 &#x2014; 音频生态]]></title>
                  <guid isPermaLink="false">xyz-ep-200</guid>
                  <pubDate>Thu,20 Feb 2025 08:00:00 +0800</pubDate>
                  <description>简短摘要</description>
                  <content:encoded><![CDATA[<p>完整 Shownotes${'\u000B'}内容</p><p>00:00 开场</p><p>15:30 深入讨论</p>]]></content:encoded>
                  <enclosure url="https://image.xyzcdn.net/preview.jpg" length="12000" type="image/jpeg" />
                  <enclosure url="https://media.xyzcdn.net/ep200.m4a" length="54321000" type="audio/mp4" />
                  <itunes:duration>1234.5</itunes:duration>
                  <itunes:image href="https://image.xyzcdn.net/ep200.jpg" />
                  <podcast:chapters url="https://cdn.example.com/ep200.txt" type="text/plain" />
                  <podcast:chapters url="https://cdn.example.com/ep200.json" type="application/json+chapters" />
                  <podcast:transcript url="https://cdn.example.com/ep200.vtt" type="text/vtt" language="zh-CN" />
                </item>
                <item>
                  <title>Vol.200 Duplicate</title>
                  <guid isPermaLink="false">xyz-ep-200</guid>
                  <pubDate>Thu, 20 Feb 2025 08:00:00 +0800</pubDate>
                  <enclosure url="https://media.xyzcdn.net/ep200-dup.m4a" length="100" type="audio/mp4" />
                </item>
                <item>
                  <title>Vol.199 Media Fallback</title>
                  <guid>xyz-ep-199</guid>
                  <pubDate>2025-02-10T20:30:00+0800</pubDate>
                  <media:content url="https://image.xyzcdn.net/ep199.png" medium="image" type="image/png" />
                  <media:content url="https://media.xyzcdn.net/ep199.mp3" medium="audio" type="audio/mpeg" duration="42:15" fileSize="33221100" />
                  <description></description>
                  <content:encoded><![CDATA[<p>仅在 content:encoded 里的介绍</p>]]></content:encoded>
                </item>
              </channel>
            </rss>
        """.trimIndent()

        val parsed = RssFeedParser.parse(xml, "https://feed.xyzfm.space/cv4bkgpuglwp")
        assertEquals("声东击西 – 科技 & 文化", parsed.show.title)
        assertEquals(2, parsed.episodes.size)

        val ep200 = parsed.episodes[0]
        assertEquals("Vol.200 深入聊聊 — 音频生态", ep200.title)
        assertEquals("https://media.xyzcdn.net/ep200.m4a", ep200.audio)
        assertEquals(54_321_000L, ep200.fileSizeBytes)
        assertEquals(1_234_500L, ep200.duration)
        assertEquals("https://image.xyzcdn.net/ep200.jpg", ep200.artwork)
        assertEquals("https://cdn.example.com/ep200.json", ep200.chaptersUrl)
        assertTrue(ep200.description.contains("完整 Shownotes内容"))
        assertTrue(ep200.pubDateMs > 0L)
        val transcripts = parsed.transcriptsByEpisodeId[ep200.id].orEmpty()
        assertEquals(1, transcripts.size)
        assertEquals("https://cdn.example.com/ep200.vtt", transcripts[0].url)
        assertEquals("text/vtt", transcripts[0].type)
        assertEquals("zh-CN", transcripts[0].language)

        val ep199 = parsed.episodes[1]
        assertEquals("https://media.xyzcdn.net/ep199.mp3", ep199.audio)
        assertEquals(33_221_100L, ep199.fileSizeBytes)
        assertEquals(2_535_000L, ep199.duration)
        assertEquals("https://image.xyzcdn.net/show.jpg", ep199.artwork)
        assertTrue(ep199.description.contains("仅在 content:encoded 里的介绍"))
        assertTrue(ep200.pubDateMs > ep199.pubDateMs)
    }

    @Test fun parsesExtendedDurationAndDateFormatsAndRejectsNegatives() {
        assertEquals(1_234_500L, RssFeedParser.parseDurationMs("1234.5"))
        assertEquals(1_234_500L, RssFeedParser.parseDurationMs("1234.5s"))
        assertEquals(3_723_130L, RssFeedParser.parseDurationMs("01:02:03.13"))
        assertEquals(2_710_000L, RssFeedParser.parseDurationMs("45：10"))
        assertEquals(0L, RssFeedParser.parseDurationMs("-10"))
        assertEquals(0L, RssFeedParser.parseDurationMs("01:-20"))
        assertEquals(0L, RssFeedParser.parseDurationMs("invalid 123"))

        val utcMs = RssFeedParser.parseRssDateMs("Thu, 20 Feb 2025 00:00:00 UTC")
        val plus8Ms = RssFeedParser.parseRssDateMs("Thu, 20 Feb 2025 08:00:00 +0800")
        val plus8ColonMs = RssFeedParser.parseRssDateMs("Thu, 20 Feb 2025 08:00:00 +08:00")
        val isoNoColonMs = RssFeedParser.parseRssDateMs("2025-02-20T08:00:00+0800")
        val isoColonMs = RssFeedParser.parseRssDateMs("2025-02-20T08:00:00+08:00")
        assertTrue(utcMs > 0L)
        assertEquals(utcMs, plus8Ms)
        assertEquals(utcMs, plus8ColonMs)
        assertEquals(utcMs, isoNoColonMs)
        assertEquals(utcMs, isoColonMs)
        assertEquals(utcMs, RssFeedParser.parseRssDateMs("2025-02-20T00:00:00"))
    }

    @Test fun normalizesPublicFeedUrlsAndRejectsUnsafeSchemesOrPrivateHosts() {
        assertEquals(
            "https://feed.xyzfm.space/cv4bkgpuglwp",
            RssFeedHttp.normalizePublicHttpsUrl("http://feed.xyzfm.space:80/cv4bkgpuglwp")
        )
        assertEquals(
            "https://feed.xyzfm.space/cv4bkgpuglwp",
            RssFeedHttp.normalizePublicHttpsUrl("feed:http://feed.xyzfm.space:80/cv4bkgpuglwp")
        )
        assertEquals(
            "https://feed.xyzfm.space/cv4bkgpuglwp",
            RssFeedHttp.normalizePublicHttpsUrl("feed:https://feed.xyzfm.space/cv4bkgpuglwp")
        )
        assertEquals(
            "https://example.com/rss.xml",
            RssFeedHttp.normalizePublicHttpsUrl("HTTPS://example.com/rss.xml")
        )
        assertEquals(
            "https://example.com:8443/rss.xml",
            RssFeedHttp.normalizePublicHttpsUrl("example.com:8443/rss.xml")
        )
        assertEquals(
            "https://example.com/rss.xml",
            RssFeedParser.canonicalFeedUrl("https://EXAMPLE.com/rss.xml/?#frag")
        )

        val rejected = listOf(
            "mailto:user@example.com",
            "javascript:alert(1)",
            "file:///etc/passwd",
            "ftp://example.com/feed.xml",
            "http://localhost/feed.xml",
            "http://127.0.0.1/feed.xml",
            "https://192.168.1.2/feed.xml",
            "https://nas.local/feed.xml",
            "https://[::1]/feed.xml"
        )
        rejected.forEach { badUrl ->
            try {
                RssFeedHttp.normalizePublicHttpsUrl(badUrl)
                fail("Expected unsafe URL to be rejected: $badUrl")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }
}
