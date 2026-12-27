package com.vayunmathur.podcasts.domain

/**
 * Pure OPML 1.0/2.0 parser and exporter for podcast subscription lists.
 */
object OpmlParser {
    /** Parses every valid HTTP(S) `xmlUrl` outline from an OPML document. Never throws. */
    fun parse(xml: String): List<OpmlFeed> {
        if (xml.isBlank()) return emptyList()
        val root = XmlMiniParser.parse(xml) ?: return emptyList()
        val body = root.findFirst("body") ?: root
        val results = ArrayList<OpmlFeed>()
        val seenUrls = HashSet<String>()
        collectOutlines(body, parentCategory = null, results = results, seenUrls = seenUrls)
        return results
    }

    /** Generates a clean OPML 2.0 XML document for [feeds]. */
    fun export(
        feeds: List<OpmlFeed>,
        documentTitle: String = "MA Podcasts Subscriptions",
    ): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<opml version=\"2.0\">\n")
        sb.append("  <head>\n")
        sb.append("    <title>").append(escapeXml(documentTitle)).append("</title>\n")
        sb.append("  </head>\n")
        sb.append("  <body>\n")
        for (feed in feeds) {
            if (!PlaybackDomain.isHttpUrl(feed.xmlUrl)) continue
            sb.append("    <outline type=\"rss\"")
            sb.append(" text=\"").append(escapeXml(feed.title)).append('"')
            sb.append(" title=\"").append(escapeXml(feed.title)).append('"')
            sb.append(" xmlUrl=\"").append(escapeXml(feed.xmlUrl)).append('"')
            feed.htmlUrl?.takeIf(PlaybackDomain::isHttpUrl)?.let { html ->
                sb.append(" htmlUrl=\"").append(escapeXml(html)).append('"')
            }
            sb.append(" />\n")
        }
        sb.append("  </body>\n")
        sb.append("</opml>\n")
        return sb.toString()
    }

    private fun collectOutlines(
        node: XmlNode,
        parentCategory: String?,
        results: MutableList<OpmlFeed>,
        seenUrls: MutableSet<String>,
    ) {
        for (child in node.children("outline")) {
            val xmlUrl = child.attr("xmlUrl")?.trim()
            val label = (child.attr("title") ?: child.attr("text"))?.trim().orEmpty()
            if (xmlUrl != null && PlaybackDomain.isHttpUrl(xmlUrl) && seenUrls.add(xmlUrl)) {
                results +=
                    OpmlFeed(
                        title = label.ifBlank { xmlUrl },
                        xmlUrl = xmlUrl,
                        htmlUrl = child.attr("htmlUrl")?.trim()?.takeIf(PlaybackDomain::isHttpUrl),
                        category = parentCategory,
                    )
            }
            val nextCategory = if (xmlUrl.isNullOrBlank() && label.isNotBlank()) label else parentCategory
            if (child.children.isNotEmpty()) {
                collectOutlines(child, nextCategory, results, seenUrls)
            }
        }
    }

    private fun escapeXml(value: String): String =
        buildString(value.length) {
            for (c in value) {
                when (c) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    else -> append(c)
                }
            }
        }
}
