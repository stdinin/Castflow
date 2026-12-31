package dev.podcast.nativeapp

import java.io.StringReader
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

data class OpmlEntry(
    val title: String,
    val xmlUrl: String,
    val htmlUrl: String = "",
    val group: String = ""
)

object OpmlCodec {
    fun parse(xml: String): List<OpmlEntry> {
        val trimmed = RssFeedParser.stripInvalidXmlChars(xml).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (trimmed.isBlank()) return emptyList()
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        }
        val doc = factory.newDocumentBuilder().parse(org.xml.sax.InputSource(StringReader(trimmed)))
        val root = doc.documentElement ?: return emptyList()
        val body = findBodyElement(root) ?: root
        val seen = linkedMapOf<String, OpmlEntry>()

        fun walk(parent: Element, currentGroup: String) {
            val children = parent.childNodes
            for (index in 0 until children.length) {
                val node = children.item(index) as? Element ?: continue
                if (!node.tagName.equals("outline", ignoreCase = true)) {
                    walk(node, currentGroup)
                    continue
                }
                val rawXmlUrl = attrIgnoreCase(node, "xmlUrl").trim()
                val title = attrIgnoreCase(node, "title").trim()
                    .ifBlank { attrIgnoreCase(node, "text").trim() }
                val htmlUrl = attrIgnoreCase(node, "htmlUrl").trim()
                if (rawXmlUrl.isNotBlank()) {
                    val xmlUrl = normalizeOpmlFeedUrl(rawXmlUrl)
                    val key = rssSubscriptionKey(xmlUrl)
                    val incoming = OpmlEntry(
                        title = title.ifBlank { xmlUrl },
                        xmlUrl = xmlUrl,
                        htmlUrl = htmlUrl,
                        group = currentGroup
                    )
                    val existing = seen[key]
                    if (existing == null) {
                        seen[key] = incoming
                    } else {
                        val preferIncomingUrl = !existing.xmlUrl.startsWith("https://", ignoreCase = true) &&
                            incoming.xmlUrl.startsWith("https://", ignoreCase = true)
                        val preferIncomingTitle = title.isNotBlank() &&
                            (existing.title == existing.xmlUrl || existing.title == rawXmlUrl)
                        seen[key] = existing.copy(
                            title = if (preferIncomingTitle) title else existing.title,
                            xmlUrl = if (preferIncomingUrl) incoming.xmlUrl else existing.xmlUrl,
                            htmlUrl = existing.htmlUrl.ifBlank { incoming.htmlUrl },
                            group = existing.group.ifBlank { incoming.group }
                        )
                    }
                    if (node.hasChildNodes()) {
                        walk(node, currentGroup)
                    }
                } else {
                    val nextGroup = title.ifBlank { currentGroup }
                    walk(node, nextGroup)
                }
            }
        }

        walk(body, "")
        return seen.values.toList()
    }

    fun export(
        entries: List<OpmlEntry>,
        documentTitle: String = "Castflow Subscriptions",
        createdAt: ZonedDateTime = ZonedDateTime.now()
    ): String {
        val unique = entries
            .map {
                it.copy(
                    title = it.title.trim(),
                    xmlUrl = it.xmlUrl.trim(),
                    htmlUrl = it.htmlUrl.trim(),
                    group = it.group.trim()
                )
            }
            .filter { it.xmlUrl.isNotBlank() }
            .distinctBy { rssSubscriptionKey(it.xmlUrl) }
        val dateString = createdAt.format(DateTimeFormatter.RFC_1123_DATE_TIME)
        val ungrouped = unique.filter { it.group.isBlank() }
        val grouped = unique.filter { it.group.isNotBlank() }.groupBy { it.group }

        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<opml version="2.0">""")
            appendLine("  <head>")
            appendLine("    <title>${escapeXml(documentTitle)}</title>")
            appendLine("    <dateCreated>${escapeXml(dateString)}</dateCreated>")
            appendLine("  </head>")
            appendLine("  <body>")
            ungrouped.forEach { entry ->
                append("    ")
                appendLine(feedOutlineXml(entry))
            }
            grouped.forEach { (groupName, members) ->
                appendLine("""    <outline text="${escapeXml(groupName)}" title="${escapeXml(groupName)}">""")
                members.forEach { entry ->
                    append("      ")
                    appendLine(feedOutlineXml(entry))
                }
                appendLine("    </outline>")
            }
            appendLine("  </body>")
            appendLine("</opml>")
        }
    }

    private fun normalizeOpmlFeedUrl(rawXmlUrl: String): String {
        if (rawXmlUrl.startsWith("https://", ignoreCase = true)) {
            return if (rawXmlUrl.startsWith("https://")) rawXmlUrl else "https://" + rawXmlUrl.substring(8)
        }
        return runCatching { RssFeedHttp.normalizePublicHttpsUrl(rawXmlUrl) }.getOrDefault(rawXmlUrl)
    }

    private fun findBodyElement(root: Element): Element? {
        val children = root.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            if (child.tagName.equals("body", ignoreCase = true)) return child
        }
        return null
    }

    private fun feedOutlineXml(entry: OpmlEntry): String {
        val title = escapeXml(entry.title.ifBlank { entry.xmlUrl })
        val xmlUrl = escapeXml(entry.xmlUrl)
        val htmlPart = entry.htmlUrl.takeIf(String::isNotBlank)?.let {
            """ htmlUrl="${escapeXml(it)}""""
        }.orEmpty()
        return """<outline type="rss" text="$title" title="$title" xmlUrl="$xmlUrl"$htmlPart />"""
    }

    private fun attrIgnoreCase(element: Element, name: String): String {
        val direct = element.getAttribute(name)
        if (direct.isNotEmpty()) return direct
        val attrs = element.attributes
        for (i in 0 until attrs.length) {
            val item = attrs.item(i)
            if (item.nodeName.equals(name, ignoreCase = true)) {
                return item.nodeValue.orEmpty()
            }
        }
        return ""
    }

    private fun escapeXml(value: String): String = buildString(value.length + 16) {
        value.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}
