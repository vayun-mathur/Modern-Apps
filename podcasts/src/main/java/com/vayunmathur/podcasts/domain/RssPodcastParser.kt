package com.vayunmathur.podcasts.domain

import java.util.Locale

/**
 * Pure, offline-resilient XML parser for RSS 2.0 and Atom 1.0 podcast feeds.
 *
 * Supports iTunes (`itunes:*`), Podcasting 2.0 (`podcast:chapters`), and Podlove Simple
 * Chapters (`psc:chapters`/`psc:chapter`), CDATA sections, and XML character entities
 * with zero Android dependencies. Malformed or partial XML never throws.
 */
object RssPodcastParser {
    /** Parses [xml] as an RSS 2.0 or Atom 1.0 podcast feed; returns null if no feed root is found. */
    fun parse(xml: String): ParsedPodcastFeed? {
        if (xml.isBlank()) return null
        val root = XmlMiniParser.parse(xml) ?: return null
        val rssChannel = root.findFirst("channel")
        if (rssChannel != null) return parseRssChannel(rssChannel)
        val atomFeed = if (root.localName == "feed") root else root.findFirst("feed")
        return atomFeed?.let(::parseAtomFeed)
    }

    private fun parseRssChannel(channel: XmlNode): ParsedPodcastFeed {
        val title = channel.childText("title").orEmpty().trim()
        val author =
            channel.childText("itunes:author")
                ?: channel.childText("author")
                ?: channel.childText("managingEditor")
                ?: ""
        val rawDesc =
            channel.childText("itunes:summary")
                ?: channel.childText("description")
                ?: ""
        val artwork =
            channel.childAttr("itunes:image", "href")?.takeIf(PlaybackDomain::isHttpUrl)
                ?: channel.child("image")?.childText("url")?.takeIf(PlaybackDomain::isHttpUrl)
        val language = channel.childText("language")?.trim()?.takeIf { it.isNotEmpty() }
        val categories =
            channel
                .children("itunes:category")
                .mapNotNull { it.attr("text")?.trim()?.takeIf { t -> t.isNotEmpty() } }
                .ifEmpty { channel.children("category").mapNotNull { it.text.trim().takeIf { t -> t.isNotEmpty() } } }
                .distinct()
        val episodes = channel.children("item").mapNotNull { parseRssItem(it, artwork) }
        return ParsedPodcastFeed(
            title = title.ifBlank { "Untitled Podcast" },
            author = author.trim(),
            description = PlaybackDomain.stripShowNotesHtml(rawDesc),
            artworkUrl = artwork,
            language = language,
            categories = categories,
            episodes = episodes,
        )
    }

    private data class RssEnclosure(
        val audioUrl: String,
        val mimeType: String,
        val fileSizeBytes: Long,
    )

    private fun extractRssEnclosure(item: XmlNode): RssEnclosure? {
        val enclosure = item.child("enclosure")
        val mediaContent = item.child("media:content")
        val audioUrl =
            enclosure?.attr("url")?.trim()?.takeIf(PlaybackDomain::isHttpUrl)
                ?: mediaContent?.attr("url")?.trim()?.takeIf(PlaybackDomain::isHttpUrl)
                ?: return null
        val mime =
            enclosure?.attr("type")?.trim()?.takeIf { it.isNotEmpty() }
                ?: mediaContent?.attr("type")?.trim()?.takeIf { it.isNotEmpty() }
                ?: "audio/mpeg"
        val fileSize =
            enclosure?.attr("length")?.toLongOrNull()?.coerceAtLeast(0L)
                ?: mediaContent?.attr("fileSize")?.toLongOrNull()?.coerceAtLeast(0L)
                ?: 0L
        return RssEnclosure(audioUrl, mime, fileSize)
    }

    private fun parseRssItem(
        item: XmlNode,
        fallbackArtwork: String?,
    ): ParsedEpisode? {
        val enc = extractRssEnclosure(item) ?: return null
        val title =
            item
                .childText("title")
                ?.trim()
                .orEmpty()
                .ifBlank { "Untitled Episode" }
        val guid = item.childText("guid")?.trim()?.takeIf { it.isNotEmpty() } ?: enc.audioUrl
        val rawDesc =
            item.childText("content:encoded")
                ?: item.childText("description")
                ?: item.childText("itunes:summary")
                ?: ""
        val artwork =
            item.childAttr("itunes:image", "href")?.takeIf(PlaybackDomain::isHttpUrl)
                ?: item.childAttr("media:thumbnail", "url")?.takeIf(PlaybackDomain::isHttpUrl)
                ?: fallbackArtwork
        return ParsedEpisode(
            guid = guid,
            title = title,
            description = PlaybackDomain.stripShowNotesHtml(rawDesc),
            audioUrl = enc.audioUrl,
            audioMimeType = enc.mimeType,
            fileSizeBytes = enc.fileSizeBytes,
            artworkUrl = artwork,
            publishedAtMillis = DateParsing.parseMillis(item.childText("pubDate") ?: item.childText("dc:date")) ?: 0L,
            durationMs = ChaptersParser.parseTimecodeMs(item.childText("itunes:duration")) ?: 0L,
            episodeNumber = item.childText("itunes:episode")?.trim()?.toIntOrNull(),
            seasonNumber = item.childText("itunes:season")?.trim()?.toIntOrNull(),
            chaptersUrl = item.childAttr("podcast:chapters", "url")?.takeIf(PlaybackDomain::isHttpUrl),
            chapters = parsePodloveChapters(item),
        )
    }

    private fun parseAtomFeed(feed: XmlNode): ParsedPodcastFeed {
        val title = feed.childText("title").orEmpty().trim()
        val author =
            feed.child("author")?.childText("name")
                ?: feed.childText("itunes:author")
                ?: ""
        val desc = feed.childText("subtitle") ?: feed.childText("itunes:summary") ?: ""
        val artwork =
            feed.childAttr("itunes:image", "href")?.takeIf(PlaybackDomain::isHttpUrl)
                ?: feed.childText("logo")?.takeIf(PlaybackDomain::isHttpUrl)
                ?: feed.childText("icon")?.takeIf(PlaybackDomain::isHttpUrl)
        val categories =
            feed
                .children("category")
                .mapNotNull { (it.attr("label") ?: it.attr("term"))?.trim()?.takeIf { t -> t.isNotEmpty() } }
                .distinct()
        val episodes = feed.children("entry").mapNotNull { parseAtomEntry(it, artwork) }
        return ParsedPodcastFeed(
            title = title.ifBlank { "Untitled Podcast" },
            author = author.trim(),
            description = PlaybackDomain.stripShowNotesHtml(desc),
            artworkUrl = artwork,
            language = null,
            categories = categories,
            episodes = episodes,
        )
    }

    private fun parseAtomEntry(
        entry: XmlNode,
        fallbackArtwork: String?,
    ): ParsedEpisode? {
        val enclosureLink =
            entry.children("link").firstOrNull {
                it.attr("rel").equals("enclosure", ignoreCase = true) && PlaybackDomain.isHttpUrl(it.attr("href"))
            } ?: return null
        val audioUrl = enclosureLink.attr("href")?.trim() ?: return null
        val mime = enclosureLink.attr("type")?.trim()?.takeIf { it.isNotEmpty() } ?: "audio/mpeg"
        val size = enclosureLink.attr("length")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val title =
            entry
                .childText("title")
                ?.trim()
                .orEmpty()
                .ifBlank { "Untitled Episode" }
        val guid = entry.childText("id")?.trim()?.takeIf { it.isNotEmpty() } ?: audioUrl
        val rawDesc = entry.childText("content") ?: entry.childText("summary") ?: ""
        val pubDate =
            DateParsing.parseMillis(entry.childText("published") ?: entry.childText("updated")) ?: 0L
        val durationMs = ChaptersParser.parseTimecodeMs(entry.childText("itunes:duration")) ?: 0L
        val artwork =
            entry.childAttr("itunes:image", "href")?.takeIf(PlaybackDomain::isHttpUrl) ?: fallbackArtwork
        return ParsedEpisode(
            guid = guid,
            title = title,
            description = PlaybackDomain.stripShowNotesHtml(rawDesc),
            audioUrl = audioUrl,
            audioMimeType = mime,
            fileSizeBytes = size,
            artworkUrl = artwork,
            publishedAtMillis = pubDate,
            durationMs = durationMs,
            episodeNumber = entry.childText("itunes:episode")?.trim()?.toIntOrNull(),
            seasonNumber = entry.childText("itunes:season")?.trim()?.toIntOrNull(),
            chaptersUrl = entry.childAttr("podcast:chapters", "url")?.takeIf(PlaybackDomain::isHttpUrl),
            chapters = parsePodloveChapters(entry),
        )
    }

    private fun parsePodloveChapters(item: XmlNode): List<ChapterMark> {
        val container = item.child("psc:chapters") ?: item.child("chapters") ?: return emptyList()
        val marks =
            container.children.mapNotNull { ch ->
                if (ch.localName != "chapter") return@mapNotNull null
                val startMs = ChaptersParser.parseTimecodeMs(ch.attr("start")) ?: return@mapNotNull null
                val title =
                    ch
                        .attr("title")
                        ?.trim()
                        .orEmpty()
                        .ifBlank { PlaybackDomain.formatDuration(startMs) }
                ChapterMark(
                    title = title,
                    startMs = startMs,
                    url = ch.attr("href")?.trim()?.takeIf(PlaybackDomain::isHttpUrl),
                    imageUrl = ch.attr("image")?.trim()?.takeIf(PlaybackDomain::isHttpUrl),
                )
            }
        return ChaptersParser.normalizeChapters(marks)
    }
}

/** Lightweight tree node produced by [XmlMiniParser] for pure-JVM RSS/Atom/OPML parsing. */
internal class XmlNode(
    val rawName: String,
    val attributes: Map<String, String>,
    val children: MutableList<XmlNode> = mutableListOf(),
    val textBuilder: StringBuilder = StringBuilder(),
) {
    val nameLower: String = rawName.lowercase(Locale.US)
    val localName: String = nameLower.substringAfter(':', nameLower)
    val text: String get() = textBuilder.toString()

    fun child(name: String): XmlNode? {
        val target = name.lowercase(Locale.US)
        return children.firstOrNull { it.nameLower == target || (!target.contains(':') && it.localName == target) }
    }

    fun children(name: String): List<XmlNode> {
        val target = name.lowercase(Locale.US)
        return children.filter { it.nameLower == target || (!target.contains(':') && it.localName == target) }
    }

    fun childText(name: String): String? = child(name)?.text?.trim()?.takeIf { it.isNotEmpty() }

    fun childAttr(
        childName: String,
        attrName: String,
    ): String? = child(childName)?.attr(attrName)

    fun attr(name: String): String? {
        val target = name.lowercase(Locale.US)
        return attributes[target] ?: attributes.entries.firstOrNull { it.key.substringAfter(':') == target }?.value
    }

    fun findFirst(local: String): XmlNode? {
        val target = local.lowercase(Locale.US)
        if (localName == target) return this
        for (c in children) {
            c.findFirst(target)?.let { return it }
        }
        return null
    }
}

/** Tolerant pure-Kotlin XML parser supporting CDATA, comments, processing instructions, and entities. */
internal object XmlMiniParser {
    fun parse(input: String): XmlNode? {
        val root = XmlNode("__root__", emptyMap())
        val stack = ArrayDeque<XmlNode>()
        stack.addLast(root)
        var i = 0
        val len = input.length
        while (i < len) {
            val lt = input.indexOf('<', i)
            if (lt < 0) {
                appendText(stack.last(), input.substring(i))
                break
            }
            if (lt > i) appendText(stack.last(), input.substring(i, lt))
            i = handleTagStart(input, lt, stack)
        }
        return root.children.firstOrNull()
    }

    private fun handleTagStart(
        input: String,
        lt: Int,
        stack: ArrayDeque<XmlNode>,
    ): Int {
        val len = input.length
        return when {
            input.startsWith("<![CDATA[", lt) -> consumeCdata(input, lt, stack.last())
            input.startsWith("<!--", lt) -> consumeUntil(input, lt + 4, "-->")
            input.startsWith("<?", lt) -> consumeUntil(input, lt + 2, "?>")
            input.startsWith("<!", lt) -> consumeUntil(input, lt + 2, ">")
            lt + 1 < len && input[lt + 1] == '/' -> consumeCloseTag(input, lt + 2, stack)
            else -> consumeOpenTag(input, lt + 1, stack)
        }
    }

    private fun consumeCdata(
        input: String,
        lt: Int,
        current: XmlNode,
    ): Int {
        val start = lt + 9
        val end = input.indexOf("]]>", start)
        if (end < 0) {
            current.textBuilder.append(input.substring(start))
            return input.length
        }
        current.textBuilder.append(input.substring(start, end))
        return end + 3
    }

    private fun consumeUntil(
        input: String,
        from: Int,
        marker: String,
    ): Int {
        val end = input.indexOf(marker, from)
        return if (end < 0) input.length else end + marker.length
    }

    private fun consumeCloseTag(
        input: String,
        from: Int,
        stack: ArrayDeque<XmlNode>,
    ): Int {
        val gt = input.indexOf('>', from)
        val raw = (if (gt < 0) input.substring(from) else input.substring(from, gt)).trim().lowercase(Locale.US)
        val matchIdx = stack.indexOfLast { it.nameLower == raw || it.localName == raw }
        if (matchIdx > 0) {
            while (stack.size > matchIdx) stack.removeLast()
        }
        return if (gt < 0) input.length else gt + 1
    }

    private fun consumeOpenTag(
        input: String,
        from: Int,
        stack: ArrayDeque<XmlNode>,
    ): Int {
        val gt = findTagEnd(input, from)
        val body = if (gt < 0) input.substring(from) else input.substring(from, gt)
        val trimmed = body.trim()
        val selfClosing = trimmed.endsWith('/')
        val clean = if (selfClosing) trimmed.dropLast(1).trim() else trimmed
        val nameEnd = clean.indexOfFirst { it.isWhitespace() }.let { if (it < 0) clean.length else it }
        val tagName = clean.substring(0, nameEnd)
        if (tagName.isNotEmpty()) {
            val attrs = parseAttributes(clean.substring(nameEnd))
            val node = XmlNode(tagName, attrs)
            stack.last().children += node
            if (!selfClosing && stack.size < MAX_DEPTH) stack.addLast(node)
        }
        return if (gt < 0) input.length else gt + 1
    }

    private fun findTagEnd(
        input: String,
        from: Int,
    ): Int {
        var quote: Char? = null
        var i = from
        while (i < input.length) {
            val c = input[i]
            when {
                quote != null && c == quote -> quote = null
                quote == null && (c == '"' || c == '\'') -> quote = c
                quote == null && c == '>' -> return i
            }
            i++
        }
        return -1
    }

    private fun parseAttributes(attrText: String): Map<String, String> {
        if (attrText.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (match in ATTR_REGEX.findAll(attrText)) {
            val key = match.groupValues[1].lowercase(Locale.US)
            val value = match.groupValues[2].ifEmpty { match.groupValues[3] }
            map[key] = PlaybackDomain.decodeXmlEntities(value)
        }
        return map
    }

    private fun appendText(
        node: XmlNode,
        raw: String,
    ) {
        if (raw.isNotEmpty()) node.textBuilder.append(PlaybackDomain.decodeXmlEntities(raw))
    }

    private val ATTR_REGEX = Regex("""([A-Za-z0-9_.:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private const val MAX_DEPTH = 64
}
