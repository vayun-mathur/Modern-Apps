package com.vayunmathur.news.domain

/**
 * Parser for the compact binary server feed (`news/v2/news.bin`,
 * written by location_share_server's `serialize_feed_binary`).
 * Dictionary-coded source/language/story tables, LEB128 varints
 * (zigzag for the signed timestamp), length-prefixed UTF-8 strings:
 * roughly a third of the JSON feed's bytes, decoded with no JSON
 * pass. The JSON feed (`ServerFeedParser`) remains the fallback for
 * released clients and whenever this parse yields nothing.
 *
 * Layout: magic `MAN2`, version byte (1), generated-at zigzag
 * varint, then source / language / story string tables, then the
 * article count and per-article fields in the documented order
 * (see the server encoder). Pure and non-throwing: any malformed
 * input yields null, which the repository treats as "try JSON".
 */
object BinaryFeedParser {
    /** A decoded binary feed: its stamp and articles. */
    class Parsed(
        val generatedAtUnix: Long,
        val articles: List<FeedArticle>,
    )

    /**
     * Just the feed's generated-at stamp (unix seconds), without
     * building the article list: pull-to-refresh compares stamps
     * first, so an unchanged feed costs an inflate, not a full parse
     * of a six-figure article list. Null when malformed.
     */
    fun feedStamp(bytes: ByteArray): Long? =
        try {
            val raw =
                if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                    java.util.zip
                        .GZIPInputStream(java.io.ByteArrayInputStream(bytes))
                        .readBytes()
                } else {
                    bytes
                }
            val reader = Reader(raw)
            if (reader.bytes(4).decodeToString() != "MAN2") return null
            val version = reader.u8()
            if (version !in 1..2) return null
            reader.zigzag()
        } catch (e: IndexOutOfBoundsException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: java.io.IOException) {
            null
        }

    fun parse(bytes: ByteArray): Parsed? =
        try {
            // Distributed payloads are gzip-wrapped (titles/URLs are
            // repetitive across copies); inflate transparently.
            val raw =
                if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                    java.util.zip
                        .GZIPInputStream(java.io.ByteArrayInputStream(bytes))
                        .readBytes()
                } else {
                    bytes
                }
            val reader = Reader(raw)
            val magic = reader.bytes(4)
            if (magic.decodeToString() != "MAN2") return null
            val version = reader.u8()
            if (version !in 1..2) return null
            val generatedAt = reader.zigzag()
            val sources = reader.strings()
            val languages = reader.strings()
            val stories = reader.strings()
            val count = reader.varint().toInt()
            if (count < 0 || count > MAX_ARTICLES) return null
            val articles = ArrayList<FeedArticle>(count)
            repeat(count) {
                val title = reader.string()
                val url = reader.string()
                val sourceRaw = sources.getOrNull(reader.varint().toInt()) ?: return null
                val published = if (reader.u8() == 1) reader.zigzag() * 1_000L else 0L
                val imageUrl = if (reader.u8() == 1) reader.string() else null
                val metered = reader.u8() == 1
                val language = languages.getOrNull(reader.varint().toInt())
                var storyId: String? = null
                var storySize: Int? = null
                var oneLiner: String? = null
                var storyTitle: String? = null
                if (reader.u8() == 1) {
                    storyId = stories.getOrNull(reader.varint().toInt())
                    storySize = reader.varint().toInt()
                    oneLiner = if (reader.u8() == 1) reader.string() else null
                    storyTitle = if (reader.u8() == 1) reader.string() else null
                }
                val topicsMask = reader.u8()
                val topics =
                    buildList {
                        if (topicsMask and 1 != 0) add("science")
                        if (topicsMask and 2 != 0) add("technology")
                        if (topicsMask and 4 != 0) add("entertainment")
                    }
                // Version 2 tail: independent-tellings count (0 = absent).
                val independent = if (version >= 2) reader.varint().toInt().takeIf { it > 0 } else null
                if (!SitemapParser.isHttpUrl(url) || title.isBlank()) return@repeat
                val source = ServerFeedParser.resolveSource(sourceRaw)
                articles +=
                    FeedArticle(
                        url = url,
                        sourceId = source?.id ?: sourceRaw.trim(),
                        title = title,
                        publishedAtMillis = published,
                        imageUrl = imageUrl?.takeIf(SitemapParser::isHttpUrl),
                        metered = metered,
                        language = language ?: source?.language,
                        serverStoryId = storyId,
                        storyOneLiner = oneLiner,
                        serverStoryTitle = storyTitle,
                        topics = topics,
                        storyIndependentSources = independent,
                    )
            }
            Parsed(generatedAt, articles)
        } catch (e: IndexOutOfBoundsException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: java.io.IOException) {
            null
        }

    /** Sanity ceiling so a corrupt count cannot allocate unboundedly. */
    private const val MAX_ARTICLES = 5_000_000

    private class Reader(
        private val bytes: ByteArray,
    ) {
        private var pos = 0

        fun u8(): Int {
            if (pos >= bytes.size) throw IndexOutOfBoundsException("eof")
            return bytes[pos++].toInt() and 0xFF
        }

        fun bytes(n: Int): ByteArray {
            if (n < 0 || pos + n > bytes.size) throw IndexOutOfBoundsException("eof")
            val out = bytes.copyOfRange(pos, pos + n)
            pos += n
            return out
        }

        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                val b = u8()
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift >= 64) throw IllegalArgumentException("varint too long")
            }
        }

        fun zigzag(): Long {
            val v = varint()
            return (v ushr 1) xor -(v and 1)
        }

        fun string(): String {
            val len = varint().toInt()
            if (len < 0 || len > bytes.size) throw IllegalArgumentException("bad string length")
            return bytes(len).decodeToString()
        }

        fun strings(): List<String> {
            val count = varint().toInt()
            if (count < 0 || count > 1_000_000) throw IllegalArgumentException("bad table size")
            return List(count) { string() }
        }
    }
}
