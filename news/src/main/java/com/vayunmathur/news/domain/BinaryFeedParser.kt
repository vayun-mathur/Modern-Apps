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
     * Just the feed's generated-at stamp (unix seconds), without inflating the
     * rest of the gzip stream or building the article list: reads only the
     * leading ~20 header bytes from the stream so an unchanged feed costs <1 ms
     * and ~4 KB instead of inflating a ~100 MB payload. Null when malformed.
     */
    fun feedStamp(bytes: ByteArray): Long? =
        try {
            openDecodedStream(bytes, bufferSize = 4096).use { stream ->
                val reader = StreamReader(stream)
                if (!reader.expectMagic()) return null
                val version = reader.u8()
                if (version !in 1..2) return null
                reader.zigzag()
            }
        } catch (e: IndexOutOfBoundsException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: java.io.IOException) {
            null
        }

    fun parse(bytes: ByteArray): Parsed? =
        try {
            openDecodedStream(bytes, bufferSize = STREAM_BUFFER_BYTES).use { stream ->
                val articles = ArrayList<FeedArticle>()
                val generatedAt =
                    parseStream(stream, chunkSize = Int.MAX_VALUE) { chunk ->
                        articles.addAll(chunk)
                    } ?: return null
                Parsed(generatedAt, articles)
            }
        } catch (e: IndexOutOfBoundsException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: java.io.IOException) {
            null
        }

    /**
     * Streaming chunked parser: inflates gzip on the fly in a 64 KB buffer
     * without ever materialising the uncompressed payload in RAM, invoking
     * [onChunk] with bounded slices of [FeedArticle]s. When [allowedLanguages]
     * is non-empty, articles whose resolved language is not in [allowedLanguages]
     * are skipped during streaming (unknown languages are always kept).
     * Returns the `generated_at` unix timestamp on success, or null when malformed.
     */
    suspend fun parseChunked(
        bytes: ByteArray,
        chunkSize: Int = 500,
        allowedLanguages: Set<String> = emptySet(),
        onChunk: suspend (List<FeedArticle>) -> Unit,
    ): Long? =
        try {
            openDecodedStream(bytes, bufferSize = STREAM_BUFFER_BYTES).use { stream ->
                val reader = StreamReader(stream)
                val header = readHeader(reader, allowedLanguages) ?: return null
                val batch = ArrayList<FeedArticle>(minOf(chunkSize, header.count))
                repeat(header.count) {
                    val article = readArticle(reader, header) ?: return null
                    if (article !== SKIPPED_ARTICLE) {
                        batch.add(article)
                        if (batch.size >= chunkSize) {
                            onChunk(batch.toList())
                            batch.clear()
                        }
                    }
                }
                if (batch.isNotEmpty()) {
                    onChunk(batch.toList())
                    batch.clear()
                }
                header.generatedAt
            }
        } catch (e: IndexOutOfBoundsException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: java.io.IOException) {
            null
        }

    private fun parseStream(
        stream: java.io.InputStream,
        chunkSize: Int,
        onChunk: (List<FeedArticle>) -> Unit,
    ): Long? {
        val reader = StreamReader(stream)
        val header = readHeader(reader, emptySet()) ?: return null
        val batch = ArrayList<FeedArticle>(minOf(chunkSize, header.count))
        repeat(header.count) {
            val article = readArticle(reader, header) ?: return null
            if (article !== SKIPPED_ARTICLE) {
                batch.add(article)
                if (batch.size >= chunkSize) {
                    onChunk(batch.toList())
                    batch.clear()
                }
            }
        }
        if (batch.isNotEmpty()) onChunk(batch)
        return header.generatedAt
    }

    private class Header(
        val version: Int,
        val generatedAt: Long,
        val resolvedSourceIds: Array<String>,
        val resolvedSourceLanguages: Array<String?>,
        val languages: Array<String>,
        val stories: Array<String>,
        val count: Int,
        val filterByLanguage: Boolean,
        val allowedLangTable: BooleanArray,
        val allowedSourceLangTable: BooleanArray,
    )

    private fun readHeader(
        reader: StreamReader,
        allowedLanguages: Set<String>,
    ): Header? {
        if (!reader.expectMagic()) return null
        val version = reader.u8()
        if (version !in 1..2) return null
        val generatedAt = reader.zigzag()
        val rawSources = reader.strings()
        val languages = reader.strings()
        val stories = reader.strings()
        val count = reader.varint().toInt()
        if (count < 0 || count > MAX_ARTICLES) return null
        // Resolve each unique source name/id once per string-table entry
        // instead of per article across hundreds of thousands of rows.
        val resolvedSourceIds = Array(rawSources.size) { "" }
        val resolvedSourceLanguages = arrayOfNulls<String>(rawSources.size)
        for (i in rawSources.indices) {
            val raw = rawSources[i]
            val resolved = ServerFeedParser.resolveSource(raw)
            resolvedSourceIds[i] = resolved?.id ?: raw.trim()
            resolvedSourceLanguages[i] = resolved?.language
        }
        val filterByLanguage = allowedLanguages.isNotEmpty()
        val allowedLangTable =
            if (filterByLanguage) {
                BooleanArray(languages.size) { i -> DeviceLanguages.allows(languages[i], allowedLanguages) }
            } else {
                BooleanArray(0)
            }
        val allowedSourceLangTable =
            if (filterByLanguage) {
                BooleanArray(rawSources.size) { i ->
                    DeviceLanguages.allows(resolvedSourceLanguages[i], allowedLanguages)
                }
            } else {
                BooleanArray(0)
            }
        return Header(
            version = version,
            generatedAt = generatedAt,
            resolvedSourceIds = resolvedSourceIds,
            resolvedSourceLanguages = resolvedSourceLanguages,
            languages = languages,
            stories = stories,
            count = count,
            filterByLanguage = filterByLanguage,
            allowedLangTable = allowedLangTable,
            allowedSourceLangTable = allowedSourceLangTable,
        )
    }

    /** Returns null on corrupt payload (abort parse), [SKIPPED_ARTICLE] on filtered-out row. */
    private fun readArticle(
        reader: StreamReader,
        header: Header,
    ): FeedArticle? {
        val title = reader.string()
        val url = reader.string()
        val sourceIdx = reader.varint().toInt()
        if (sourceIdx < 0 || sourceIdx >= header.resolvedSourceIds.size) return null
        val published = if (reader.u8() == 1) reader.zigzag() * 1_000L else 0L
        val imageUrl = if (reader.u8() == 1) reader.string() else null
        val metered = reader.u8() == 1
        val langIdx = reader.varint().toInt()
        val hasExplicitLang = langIdx in header.languages.indices
        val keepLang =
            if (!header.filterByLanguage) {
                true
            } else if (hasExplicitLang) {
                header.allowedLangTable[langIdx]
            } else {
                header.allowedSourceLangTable[sourceIdx]
            }
        if (!keepLang) {
            if (reader.u8() == 1) {
                reader.varint()
                reader.varint()
                if (reader.u8() == 1) reader.skipString()
                if (reader.u8() == 1) reader.skipString()
            }
            reader.u8() // topicsMask
            if (header.version >= 2) reader.varint()
            return SKIPPED_ARTICLE
        }
        val language = if (hasExplicitLang) header.languages[langIdx] else null
        var storyId: String? = null
        var oneLiner: String? = null
        var storyTitle: String? = null
        if (reader.u8() == 1) {
            val storyIdx = reader.varint().toInt()
            storyId = if (storyIdx in header.stories.indices) header.stories[storyIdx] else null
            reader.varint() // storySize (unused by client)
            oneLiner = if (reader.u8() == 1) reader.string() else null
            storyTitle = if (reader.u8() == 1) reader.string() else null
        }
        val topicsMask = reader.u8()
        val independent = if (header.version >= 2) reader.varint().toInt().takeIf { it > 0 } else null
        if (!SitemapParser.isHttpUrl(url) || title.isBlank()) return SKIPPED_ARTICLE
        return FeedArticle(
            url = url,
            sourceId = header.resolvedSourceIds[sourceIdx],
            title = title,
            publishedAtMillis = published,
            imageUrl = imageUrl?.takeIf(SitemapParser::isHttpUrl),
            metered = metered,
            language = language ?: header.resolvedSourceLanguages[sourceIdx],
            serverStoryId = storyId,
            storyOneLiner = oneLiner,
            serverStoryTitle = storyTitle,
            topics = TOPIC_LISTS[topicsMask and 7],
            storyIndependentSources = independent,
        )
    }

    private fun openDecodedStream(
        bytes: ByteArray,
        bufferSize: Int,
    ): java.io.InputStream {
        val rawStream = java.io.ByteArrayInputStream(bytes)
        return if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            java.io.BufferedInputStream(java.util.zip.GZIPInputStream(rawStream, bufferSize), bufferSize)
        } else {
            rawStream
        }
    }

    /** Sanity ceiling so a corrupt count cannot allocate unboundedly. */
    private const val MAX_ARTICLES = 5_000_000
    private const val MAX_STRING_BYTES = 16 * 1024 * 1024
    private const val STREAM_BUFFER_BYTES = 64 * 1024

    /** Pre-allocated immutable topic combinations for 3-bit [topicsMask] (0..7). */
    private val TOPIC_LISTS: Array<List<String>> =
        Array(8) { mask ->
            buildList {
                if (mask and 1 != 0) add("science")
                if (mask and 2 != 0) add("technology")
                if (mask and 4 != 0) add("entertainment")
            }
        }

    private val SKIPPED_ARTICLE = FeedArticle(url = "", sourceId = "", title = "", publishedAtMillis = 0L)

    private class StreamReader(
        private val input: java.io.InputStream,
    ) {
        private var scratch = ByteArray(1024)

        fun u8(): Int {
            val b = input.read()
            if (b < 0) throw IndexOutOfBoundsException("eof")
            return b
        }

        fun expectMagic(): Boolean = u8() == 'M'.code && u8() == 'A'.code && u8() == 'N'.code && u8() == '2'.code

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
            if (len < 0 || len > MAX_STRING_BYTES) throw IllegalArgumentException("bad string length")
            if (len == 0) return ""
            if (scratch.size < len) scratch = ByteArray(maxOf(len, scratch.size * 2))
            var offset = 0
            while (offset < len) {
                val n = input.read(scratch, offset, len - offset)
                if (n < 0) throw IndexOutOfBoundsException("eof")
                offset += n
            }
            return String(scratch, 0, len, Charsets.UTF_8)
        }

        fun skipString() {
            val len = varint().toInt()
            if (len < 0 || len > MAX_STRING_BYTES) throw IllegalArgumentException("bad string length")
            var remaining = len
            while (remaining > 0) {
                val n = input.read(scratch, 0, minOf(remaining, scratch.size))
                if (n < 0) throw IndexOutOfBoundsException("eof")
                remaining -= n
            }
        }

        fun strings(): Array<String> {
            val count = varint().toInt()
            if (count < 0 || count > 1_000_000) throw IllegalArgumentException("bad table size")
            return Array(count) { string() }
        }
    }
}
