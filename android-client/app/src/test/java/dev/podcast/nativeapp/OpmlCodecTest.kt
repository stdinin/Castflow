package dev.podcast.nativeapp

import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpmlCodecTest {
    @Test fun parsesNestedFoldersAsGroupTagsAndDeduplicatesByCanonicalUrl() {
        val opml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <opml version="2.0">
              <head><title>Export</title></head>
              <body>
                <outline type="rss" text="Top Level Show" xmlUrl="https://example.com/top.xml" htmlUrl="https://example.com" />
                <outline text="Tech" title="Tech">
                  <outline type="rss" title="Kernel Talk" xmlUrl="https://EXAMPLE.com/kernel.xml/" />
                  <outline type="rss" title="Kernel Duplicate" xmlUrl="https://example.com/kernel.xml" />
                  <outline type="rss" text="Design &amp; Craft" xmlUrl="https://example.com/design.xml" />
                </outline>
              </body>
            </opml>
        """.trimIndent()

        val entries = OpmlCodec.parse(opml)
        assertEquals(3, entries.size)
        assertEquals("Top Level Show", entries[0].title)
        assertEquals("", entries[0].group)
        assertEquals("https://example.com", entries[0].htmlUrl)

        assertEquals("Kernel Talk", entries[1].title)
        assertEquals("Tech", entries[1].group)

        assertEquals("Design & Craft", entries[2].title)
        assertEquals("Tech", entries[2].group)
    }

    @Test fun exportsAndRoundTripsWithXmlEscaping() {
        val source = listOf(
            OpmlEntry(
                title = """Q&A "Special" <Show>""",
                xmlUrl = "https://example.com/feed.xml?a=1&b=2",
                htmlUrl = "https://example.com/home?x=1&y=2",
                group = "News & Tech"
            ),
            OpmlEntry(
                title = "Ungrouped",
                xmlUrl = "https://example.com/plain.xml"
            ),
            OpmlEntry(
                title = "Duplicate Ignored",
                xmlUrl = "https://EXAMPLE.com/plain.xml/"
            )
        )
        val xml = OpmlCodec.export(
            entries = source,
            documentTitle = "Castflow & Friends",
            createdAt = ZonedDateTime.of(2025, 4, 1, 12, 0, 0, 0, ZoneOffset.UTC)
        )
        assertTrue(xml.contains("""<opml version="2.0">"""))
        assertTrue(xml.contains("Castflow &amp; Friends"))

        val reparsed = OpmlCodec.parse(xml)
        assertEquals(2, reparsed.size)
        val ungrouped = reparsed.first { it.group.isBlank() }
        val grouped = reparsed.first { it.group == "News & Tech" }
        assertEquals("Ungrouped", ungrouped.title)
        assertEquals("""Q&A "Special" <Show>""", grouped.title)
        assertEquals("https://example.com/feed.xml?a=1&b=2", grouped.xmlUrl)
        assertEquals("https://example.com/home?x=1&y=2", grouped.htmlUrl)
    }

    @Test fun blankInputReturnsEmptyList() {
        assertEquals(emptyList<OpmlEntry>(), OpmlCodec.parse("   "))
    }

    @Test fun importsPublisherAndCatalogAliasesAsOneShow() {
        val opml = """
            <opml version="2.0"><body>
                <outline text="Example Show" xmlUrl="https://justpodmedia.com/rss/left-right.xml"/>
                <outline text="Example Show" xmlUrl="https://feed.xyzfm.space/cv4bkgpuglwp"/>
            </body></opml>
        """.trimIndent()

        assertEquals("https://justpodmedia.com/rss/left-right.xml", OpmlCodec.parse(opml).single().xmlUrl)
    }
}
