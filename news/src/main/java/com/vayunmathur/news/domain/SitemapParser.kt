package com.vayunmathur.news.domain

/** Result of parsing one feed document: articles, or child sitemaps to follow. */
data class ParsedFeed(
    val articles: List<FeedArticle> = emptyList(),
    val childSitemaps: List<String> = emptyList(),
)

/**
 * Pure parser for Google News sitemaps (urlset + news extension), plain
 * urlsets, sitemap indexes, RSS (2.0 and RDF/RSS 1.0) and Atom.
 *
 * Linear scan only: entries are located with [String.indexOf] and each
 * entry block is scanned in isolation. There is deliberately no
 * whole-document regex `findAll` and no regex is compiled per entry —
 * a previous regex-over-the-whole-document implementation burned 22s
 * of main-thread CPU on a ~996-URL BBC sitemap (ANR 2026-11-23). This
 * parser is O(document length) with small constants and never throws;
 * malformed entries are skipped. Callers must still run it off the
 * main thread (see NewsRepository, which parses on Dispatchers.Default).
 */
object SitemapParser {
    fun parse(
        xml: String,
        sourceId: String,
    ): ParsedFeed {
        val doc = xml.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return when {
            doc.contains("<sitemapindex") -> ParsedFeed(childSitemaps = extractSitemapChildren(doc))
            doc.contains("<urlset") -> ParsedFeed(articles = extractUrlset(doc, sourceId))
            doc.contains("<rss") || doc.contains("<channel") -> ParsedFeed(articles = extractRss(doc, sourceId))
            doc.contains("<feed") -> ParsedFeed(articles = extractAtom(doc, sourceId))
            else -> ParsedFeed()
        }
    }

    private fun extractSitemapChildren(doc: String): List<String> {
        val out = mutableListOf<String>()
        forEachBlock(doc, "<sitemap>", "</sitemap>") { block ->
            val loc = tagText(block, "loc") ?: return@forEachBlock
            if (isHttpUrl(loc)) out += loc
        }
        return out
    }

    private fun extractUrlset(
        doc: String,
        sourceId: String,
    ): List<FeedArticle> {
        val out = mutableListOf<FeedArticle>()
        forEachBlock(doc, "<url>", "</url>") { block ->
            val loc = tagText(block, "loc") ?: return@forEachBlock
            if (!isHttpUrl(loc)) return@forEachBlock
            val title = tagText(block, "news:title") ?: tagText(block, "title") ?: loc
            val date = tagText(block, "news:publication_date") ?: tagText(block, "lastmod")
            val keywords =
                tagText(block, "news:keywords")
                    ?.split(",")
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() } ?: emptyList()
            val image = tagText(block, "image:loc")?.takeIf(::isHttpUrl)
            out +=
                FeedArticle(
                    url = loc,
                    sourceId = sourceId,
                    title = title,
                    publishedAtMillis = DateParsing.parseMillis(date) ?: 0L,
                    imageUrl = image,
                    keywords = keywords,
                    language = languageOf(block, sourceId),
                )
        }
        return out
    }

    private fun extractRss(
        doc: String,
        sourceId: String,
    ): List<FeedArticle> {
        // Channel-level <language> (before the first item) is the feed default.
        val head = doc.substringBefore("<item")
        val feedLanguage = tagText(head, "language") ?: tagText(head, "dc:language")
        val out = mutableListOf<FeedArticle>()
        forEachBlock(doc, "<item>", "</item>") { block ->
            val link = tagText(block, "link")?.takeIf(::isHttpUrl) ?: return@forEachBlock
            val title = tagText(block, "title") ?: link
            val date = tagText(block, "pubDate") ?: tagText(block, "dc:date")
            val image =
                (
                    attributeAfter(block, "media:content", "url")
                        ?: attributeAfter(block, "enclosure", "url")
                )?.takeIf(::isHttpUrl)
            val language =
                tagText(block, "dc:language") ?: tagText(block, "language")
                    ?: feedLanguage ?: SourceCatalog.byId(sourceId)?.language
            out += FeedArticle(link, sourceId, title, DateParsing.parseMillis(date) ?: 0L, image, language = language)
        }
        return out
    }

    private fun extractAtom(
        doc: String,
        sourceId: String,
    ): List<FeedArticle> {
        val out = mutableListOf<FeedArticle>()
        forEachBlock(doc, "<entry>", "</entry>") { block ->
            val link = attributeAfter(block, "link", "href")?.takeIf(::isHttpUrl) ?: return@forEachBlock
            val title = tagText(block, "title") ?: link
            val date = tagText(block, "published") ?: tagText(block, "updated")
            out +=
                FeedArticle(
                    link,
                    sourceId,
                    title,
                    DateParsing.parseMillis(date) ?: 0L,
                    language = languageOf(block, sourceId),
                )
        }
        return out
    }

    /**
     * Language stated by the feed for one entry (`news:language` /
     * `dc:language` / `language`), else the source catalog default.
     * Hreflang alternates are not used: they name other editions.
     */
    private fun languageOf(
        block: String,
        sourceId: String,
    ): String? =
        tagText(block, "news:language") ?: tagText(block, "dc:language") ?: tagText(block, "language")
            ?: SourceCatalog.byId(sourceId)?.language

    /**
     * Visits each `<open>…</close>` block in order, in one forward pass.
     * The opening tag may carry attributes (`<item rdf:about="…">` in
     * RDF/RSS 1.0 feeds, `<entry xml:lang="…">` in Atom): only the tag
     * name must match, and a longer tag name with the same prefix
     * (`<urlset>` for `<url>`) is not a match. Self-closing and
     * unterminated trailing blocks are ignored.
     */
    private inline fun forEachBlock(
        doc: String,
        open: String,
        close: String,
        visit: (String) -> Unit,
    ) {
        val prefix = open.removeSuffix(">")
        var from = 0
        while (true) {
            val start = doc.indexOf(prefix, from)
            if (start < 0) return
            val afterName = start + prefix.length
            if (afterName >= doc.length) return
            val boundary = doc[afterName]
            if (boundary != '>' && !boundary.isWhitespace()) {
                from = afterName
                continue
            }
            val tagEnd = doc.indexOf('>', afterName)
            if (tagEnd < 0) return
            if (doc[tagEnd - 1] == '/') {
                from = tagEnd + 1
                continue
            }
            val contentStart = tagEnd + 1
            val end = doc.indexOf(close, contentStart)
            if (end < 0) return
            visit(doc.substring(contentStart, end))
            from = end + close.length
        }
    }

    /** Text of the first `<tag …>…</tag>` inside [block], or null. Linear in the block. */
    private fun tagText(
        block: String,
        tag: String,
    ): String? {
        val prefix = "<$tag"
        var from = 0
        while (true) {
            val start = block.indexOf(prefix, from)
            if (start < 0) return null
            val afterName = start + prefix.length
            if (afterName >= block.length) return null
            val boundary = block[afterName]
            if (boundary != '>' && !boundary.isWhitespace()) {
                from = afterName
                continue
            }
            val tagEnd = block.indexOf('>', afterName)
            if (tagEnd < 0) return null
            if (block[tagEnd - 1] == '/') {
                from = tagEnd + 1
                continue
            }
            val contentStart = tagEnd + 1
            val end = block.indexOf("</$tag>", contentStart)
            if (end < 0) return null
            val raw = block.substring(contentStart, end)
            val cdata = raw.trim().removePrefix("<![CDATA[").removeSuffix("]]>")
            return decodeEntities(cdata.trim()).takeIf { it.isNotEmpty() }
        }
    }

    /** Value of attribute [attr] on the first `<tag …>` inside [block] that carries it, or null. */
    private fun attributeAfter(
        block: String,
        tag: String,
        attr: String,
    ): String? {
        val prefix = "<$tag"
        var from = 0
        while (true) {
            val tagStart = block.indexOf(prefix, from)
            if (tagStart < 0) return null
            val afterName = tagStart + prefix.length
            if (afterName >= block.length) return null
            val boundary = block[afterName]
            if (boundary != '>' && boundary != '/' && !boundary.isWhitespace()) {
                from = afterName
                continue
            }
            val tagEnd = block.indexOf('>', afterName)
            if (tagEnd < 0) return null
            val header = block.substring(afterName, tagEnd)
            val value = findAttrInHeader(header, attr)
            if (value != null) return decodeEntities(value).takeIf { it.isNotEmpty() }
            from = tagEnd + 1
        }
    }

    private fun findAttrInHeader(
        header: String,
        attr: String,
    ): String? {
        for (quote in charArrayOf('"', '\'')) {
            val key = "$attr=$quote"
            val idx = header.indexOf(key)
            if (idx >= 0) {
                val valueStart = idx + key.length
                val end = header.indexOf(quote, valueStart)
                if (end > valueStart) return header.substring(valueStart, end)
            }
        }
        return null
    }

    internal fun isHttpUrl(url: String): Boolean =
        url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

    internal fun decodeEntities(text: String): String {
        if ('&' !in text) return text
        return ENTITY_REGEX.replace(text) { m ->
            val raw = m.value
            when (val body = m.groupValues[1]) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                else -> decodeNumericEntity(body) ?: raw
            }
        }
    }

    private fun decodeNumericEntity(body: String): String? {
        if (!body.startsWith("#")) return null
        val cp =
            if (body.length > 1 && (body[1] == 'x' || body[1] == 'X')) {
                body.substring(2).toIntOrNull(16)
            } else {
                body.substring(1).toIntOrNull()
            } ?: return null
        if (cp !in 1..0x10FFFF || cp in 0xD800..0xDFFF) return null
        return Character.toChars(cp).concatToString()
    }

    // Single-pass entity regex: prevents double-unescaping `&amp;lt;` -> `<`.
    private val ENTITY_REGEX = Regex("""&(amp|lt|gt|quot|apos|#x[0-9a-fA-F]+|#[0-9]+);""")
}
