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

    @Test fun parsesBomLeadingWhitespaceCaseInsensitiveAttributesAndNestedFolders() {
        val opml = "\uFEFF  \n\t" + """
            <?xml version="1.0" encoding="UTF-8"?>
            <OPML version="2.0">
              <HEAD><TITLE>小宇宙导出</TITLE></HEAD>
              <BODY>
                <OUTLINE TEXT="中文播客">
                  <outline title="">
                    <outline text="科技商业">
                      <outline type="rss" text="晚点聊" xmlurl="http://feed.xyzfm.space/abc12345/" htmlurl="https://www.xiaoyuzhoufm.com/podcast/abc12345" />
                    </outline>
                  </outline>
                  <outline type="rss" TITLE="独立播客" XMLURL="HTTP://EXAMPLE.COM:80/rss.xml" HTMLURL="https://example.com" />
                </OUTLINE>
              </BODY>
            </OPML>
        """.trimIndent()

        val entries = OpmlCodec.parse(opml)
        assertEquals(2, entries.size)
        assertEquals("晚点聊", entries[0].title)
        assertEquals("https://feed.xyzfm.space/abc12345/", entries[0].xmlUrl)
        assertEquals("https://www.xiaoyuzhoufm.com/podcast/abc12345", entries[0].htmlUrl)
        assertEquals("科技商业", entries[0].group)

        assertEquals("独立播客", entries[1].title)
        assertEquals("https://EXAMPLE.COM/rss.xml", entries[1].xmlUrl)
        assertEquals("中文播客", entries[1].group)
    }

    @Test fun deduplicatesHttpHttpsTrailingSlashCaseAndAliasesWhilePreservingMetadata() {
        val opml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <opml version="2.0">
              <body>
                <outline type="rss" xmlUrl="http://feed.xyzfm.space/cv4bkgpuglwp/" />
                <outline text="深度访谈">
                  <outline type="rss" title="声东击西" xmlUrl="https://justpodmedia.com/rss/left-right.xml" htmlUrl="https://justpod.fm" />
                </outline>
                <outline type="rss" text="Another Show" xmlUrl="feed://example.com:80/show.xml/" />
                <outline type="rss" text="Another Duplicate" xmlUrl="https://EXAMPLE.COM/show.xml" />
              </body>
            </opml>
        """.trimIndent()

        val entries = OpmlCodec.parse(opml)
        assertEquals(2, entries.size)
        assertEquals("声东击西", entries[0].title)
        assertEquals("https://feed.xyzfm.space/cv4bkgpuglwp/", entries[0].xmlUrl)
        assertEquals("https://justpod.fm", entries[0].htmlUrl)
        assertEquals("深度访谈", entries[0].group)

        assertEquals("Another Show", entries[1].title)
        assertEquals("https://example.com/show.xml/", entries[1].xmlUrl)
    }

    @Test fun preservesUnsafeOrPrivateFeedUrlForImportTimeRejectionWithoutCrashing() {
        val opml = """
            <opml version="2.0"><body>
              <outline text="Private Feed" xmlUrl="http://127.0.0.1/private.xml" />
              <outline text="Valid Feed" xmlUrl="https://example.com/public.xml" />
            </body></opml>
        """.trimIndent()

        val entries = OpmlCodec.parse(opml)
        assertEquals(2, entries.size)
        assertEquals("http://127.0.0.1/private.xml", entries[0].xmlUrl)
        assertEquals("https://example.com/public.xml", entries[1].xmlUrl)
    }

    @Test fun rejectsXxeDoctypeInOpml() {
        val xxe = """
            <?xml version="1.0"?>
            <!DOCTYPE opml [<!ENTITY secret SYSTEM "file:///etc/passwd">]>
            <opml version="2.0"><body>
              <outline text="&secret;" xmlUrl="https://example.com/feed.xml" />
            </body></opml>
        """.trimIndent()

        var failed = false
        try {
            OpmlCodec.parse(xxe)
        } catch (_: Exception) {
            failed = true
        }
        assertTrue(failed)
    }
}
