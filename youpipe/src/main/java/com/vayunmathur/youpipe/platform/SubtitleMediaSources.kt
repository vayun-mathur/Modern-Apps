package com.vayunmathur.youpipe.platform

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import com.vayunmathur.library.log.Log
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Builds lazy, fault-tolerant subtitle [MediaSource]s and merges them with video/audio sources
 * using `adjustPeriodTimeOffsets = true` (matching PipePipe's `VideoPlaybackResolver`).
 *
 * Each track is fetched lazily only when selected, TTML payloads are deduplicated on-the-fly
 * (matching PipePipeExtractor's `SubtitleDeduplicator`), and HTTP/IO errors on a subtitle URL
 * degrade to an empty track instead of failing playback.
 */
@OptIn(UnstableApi::class)
internal object SubtitleMediaSources {
    private const val TAG = "YouPipeSubs"
    private const val MAX_SUBTITLE_BYTES = 4 * 1024 * 1024
    private const val READ_BUFFER_BYTES = 8192

    private val TTML_PARAGRAPH_REGEX = Regex(
        """<p[^>]*begin="([^"]+)"[^>]*end="([^"]+)"[^>]*>(.*?)</p>""",
        setOf(RegexOption.DOT_MATCHES_ALL),
    )
    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun stripSubtitleConfigurations(mediaItem: MediaItem): MediaItem {
        val configs = mediaItem.localConfiguration?.subtitleConfigurations
        if (configs.isNullOrEmpty()) return mediaItem
        return mediaItem.buildUpon()
            .setSubtitleConfigurations(emptyList())
            .build()
    }

    fun mergeWithSubtitles(
        primary: MediaSource,
        subtitleSources: List<MediaSource>,
    ): MediaSource {
        if (subtitleSources.isEmpty()) return primary
        return MergingMediaSource(
            /* adjustPeriodTimeOffsets= */ true,
            primary,
            *subtitleSources.toTypedArray(),
        )
    }

    @Suppress("DEPRECATION")
    fun buildSubtitleSources(
        mediaItem: MediaItem,
        dataSourceFactory: DataSource.Factory,
    ): List<MediaSource> {
        val configs = mediaItem.localConfiguration?.subtitleConfigurations.orEmpty()
        if (configs.isEmpty()) return emptyList()
        return configs.map { cfg ->
            val isTtml = cfg.mimeType.equals(MimeTypes.APPLICATION_TTML, ignoreCase = true)
            val tolerantFactory = DataSource.Factory {
                TolerantSubtitleDataSource(dataSourceFactory.createDataSource(), isTtml)
            }
            SingleSampleMediaSource.Factory(tolerantFactory)
                .setTreatLoadErrorsAsEndOfStream(true)
                .createMediaSource(cfg, C.TIME_UNSET)
        }
    }

    /**
     * Removes duplicate `<p begin="..." end="...">...</p>` entries from YouTube TTML captions
     * (matching PipePipeExtractor's `SubtitleDeduplicator`) without blocking initial video load.
     */
    internal fun deduplicateTtml(content: String): String {
        if (content.isEmpty() || !content.contains("<p")) return content
        val matches = TTML_PARAGRAPH_REGEX.findAll(content).toList()
        if (matches.size <= 1) return content
        val seen = HashSet<String>(matches.size)
        var hasDuplicate = false
        for (match in matches) {
            if (!seen.add(ttmlCueKey(match))) {
                hasDuplicate = true
                break
            }
        }
        if (!hasDuplicate) return content
        seen.clear()
        val result = StringBuilder(content.length)
        var lastIndex = 0
        for (match in matches) {
            result.append(content, lastIndex, match.range.first)
            if (seen.add(ttmlCueKey(match))) {
                result.append(match.value)
            }
            lastIndex = match.range.last + 1
        }
        result.append(content, lastIndex, content.length)
        return result.toString()
    }

    private fun ttmlCueKey(match: MatchResult): String {
        val begin = match.groupValues[1].trim()
        val end = match.groupValues[2].trim()
        val text = match.groupValues[3].trim().replace(WHITESPACE_REGEX, " ")
        return "$begin|$end|$text"
    }

    /**
     * Wraps a subtitle [DataSource] so HTTP/IO failures log and yield an empty stream instead of
     * aborting the enclosing [MergingMediaSource], and deduplicates TTML payloads on read.
     */
    private class TolerantSubtitleDataSource(
        private val upstream: DataSource,
        private val isTtml: Boolean,
    ) : DataSource {
        private var currentUri: Uri? = null
        private var payload: ByteArray = ByteArray(0)
        private var offset: Int = 0

        override fun addTransferListener(transferListener: TransferListener) {
            upstream.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            currentUri = dataSpec.uri
            offset = 0
            payload = try {
                readAllBytes(dataSpec)
            } catch (e: IOException) {
                Log.status(TAG, "Subtitle load failed for ${dataSpec.uri}; continuing without cues", e)
                ByteArray(0)
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "Invalid subtitle URI ${dataSpec.uri}; continuing without cues", e)
                ByteArray(0)
            }
            if (isTtml && payload.isNotEmpty()) {
                val deduped = deduplicateTtml(String(payload, Charsets.UTF_8))
                payload = deduped.toByteArray(Charsets.UTF_8)
            }
            val start = dataSpec.position.coerceIn(0L, payload.size.toLong()).toInt()
            offset = start
            val available = (payload.size - start).toLong()
            return if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
                available
            } else {
                minOf(available, dataSpec.length)
            }
        }

        private fun readAllBytes(dataSpec: DataSpec): ByteArray {
            return try {
                upstream.open(dataSpec)
                val out = ByteArrayOutputStream()
                val buf = ByteArray(READ_BUFFER_BYTES)
                while (out.size() < MAX_SUBTITLE_BYTES) {
                    val read = upstream.read(buf, 0, minOf(buf.size, MAX_SUBTITLE_BYTES - out.size()))
                    if (read == C.RESULT_END_OF_INPUT || read <= 0) break
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } finally {
                try {
                    upstream.close()
                } catch (ignored: IOException) {
                }
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val remaining = payload.size - this.offset
            if (remaining <= 0) return C.RESULT_END_OF_INPUT
            val toCopy = minOf(length, remaining)
            System.arraycopy(payload, this.offset, buffer, offset, toCopy)
            this.offset += toCopy
            return toCopy
        }

        override fun getUri(): Uri? = currentUri

        override fun close() {
            payload = ByteArray(0)
            offset = 0
            currentUri = null
        }
    }
}
