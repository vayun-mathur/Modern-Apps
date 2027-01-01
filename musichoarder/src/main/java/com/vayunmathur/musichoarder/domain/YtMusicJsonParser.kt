package com.vayunmathur.musichoarder.domain

import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.arr
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.collectByKey
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.extractBestThumbnailUrl
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.extractBrowseId
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.extractFixedColumnText
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.extractFlexColumnRuns
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.extractFlexColumnText
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.extractPlaylistId
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.extractRunsText
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.extractVideoIdFromListItem
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.extractYear
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.findContinuationToken
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.findFirstByKey
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.int
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.long
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.obj
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.parseDurationSeconds
import com.vayunmathur.musichoarder.domain.YtMusicJsonExtractors.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Pure-Kotlin parser for YouTube Music (`WEB_REMIX`) search, browse, lyrics, and InnerTube
 * `player` adaptive audio stream payloads.
 */
object YtMusicJsonParser {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    /** Parses a `youtubei/v1/search` JSON response for [scope]. */
    fun parseSearchResults(
        jsonText: String,
        scope: SearchScope,
    ): SearchPageResult {
        val root = parseObject(jsonText) ?: return SearchPageResult(emptyList())
        val renderers = mutableListOf<JsonObject>()
        collectByKey(root, "musicResponsiveListItemRenderer", renderers)
        val items = renderers.mapNotNull { mapSearchItem(it, scope) }
        val continuation = findContinuationToken(root)
        return SearchPageResult(items = items, continuationToken = continuation)
    }

    /** Parses a `youtubei/v1/browse` Album, Playlist, or Artist page response. */
    fun parseBrowseCollection(
        jsonText: String,
        fallbackBrowseId: String,
    ): MusicCollection? {
        val root = parseObject(jsonText) ?: return null
        val header = extractCollectionHeader(root, fallbackBrowseId)
        val renderers = mutableListOf<JsonObject>()
        collectByKey(root, "musicResponsiveListItemRenderer", renderers)
        val rawTracks =
            renderers.mapIndexedNotNull { idx, item ->
                parseTrackItem(
                    item = item,
                    defaultArtist = header.artist,
                    defaultAlbum = if (header.kind == CollectionKind.ALBUM) header.title else "",
                    defaultYear = header.year,
                    defaultThumb = header.thumbnailUrl,
                    indexHint = if (header.kind == CollectionKind.ALBUM) idx + 1 else 0,
                )
            }
        val total = rawTracks.size
        val finalizedTracks =
            if (header.kind == CollectionKind.ALBUM && total > 0) {
                rawTracks.mapIndexed { idx, t ->
                    t.copy(trackNumber = if (t.trackNumber > 0) t.trackNumber else idx + 1, trackTotal = total)
                }
            } else {
                rawTracks
            }
        return header.copy(
            tracks = finalizedTracks,
            continuationToken = findContinuationToken(root),
        )
    }

    /** Parses a continuation response for paginated playlists (200+ tracks). */
    fun parseBrowseContinuation(
        jsonText: String,
        defaultArtist: String = "",
        defaultAlbum: String = "",
    ): TrackContinuationPage {
        val root = parseObject(jsonText) ?: return TrackContinuationPage(emptyList(), null)
        val renderers = mutableListOf<JsonObject>()
        collectByKey(root, "musicResponsiveListItemRenderer", renderers)
        val tracks =
            renderers.mapNotNull { item ->
                parseTrackItem(
                    item = item,
                    defaultArtist = defaultArtist,
                    defaultAlbum = defaultAlbum,
                    defaultYear = "",
                    defaultThumb = "",
                    indexHint = 0,
                )
            }
        return TrackContinuationPage(tracks = tracks, nextContinuationToken = findContinuationToken(root))
    }

    /** Extracts the lyrics tab browseId (e.g. `MPLYt_...`) from a `youtubei/v1/next` response. */
    fun parseLyricsBrowseId(nextJsonText: String): String? {
        val root = parseObject(nextJsonText) ?: return null
        val tabs = mutableListOf<JsonObject>()
        collectByKey(root, "tabRenderer", tabs)
        for (tab in tabs) {
            val title = tab.str("title").orEmpty()
            val browseId = tab.obj("endpoint")?.obj("browseEndpoint")?.str("browseId")
            if (!browseId.isNullOrBlank() && (browseId.startsWith("MPLY") || title.equals("Lyrics", true))) {
                return browseId
            }
        }
        return null
    }

    /** Extracts plain lyrics text from a `youtubei/v1/browse` response for a lyrics browseId. */
    fun parseLyricsText(browseJsonText: String): String? {
        val root = parseObject(browseJsonText) ?: return null
        val shelf = findFirstByKey(root, "musicDescriptionShelfRenderer") ?: return null
        val text = extractRunsText(shelf.obj("description")).trim()
        return text.takeIf { it.isNotBlank() }
    }

    /**
     * Parses an InnerTube `player` response, extracting adaptive audio-only stream candidates
     * and fallback `videoDetails` metadata. Deciphers `signatureCipher` when [solver] is provided.
     */
    fun parsePlayerResponse(
        playerJsonText: String,
        preferredFormat: AudioFormat,
        solver: CachedPlayerSolver? = null,
        clientLabel: String = "",
    ): ResolvedAudioStream? {
        val root = parseObject(playerJsonText) ?: return null
        val status = root.obj("playabilityStatus")?.str("status")
        if (status != null && !status.equals("OK", ignoreCase = true)) {
            return null
        }
        val streamingData = root.obj("streamingData") ?: return null
        val adaptive = streamingData.arr("adaptiveFormats")
        val candidates =
            adaptive.mapNotNull { el ->
                (el as? JsonObject)?.let { parseAudioCandidate(it, solver) }
            }
        val best = selectBestAudioStream(candidates, preferredFormat) ?: return null
        val details = root.obj("videoDetails")
        val thumb = extractBestThumbnailUrl(details?.obj("thumbnail"))
        return ResolvedAudioStream(
            stream = best,
            fallbackTitle = details?.str("title").orEmpty(),
            fallbackArtist = cleanAuthorName(details?.str("author").orEmpty()),
            fallbackDurationSeconds = details?.str("lengthSeconds")?.toIntOrNull() ?: 0,
            fallbackThumbnailUrl = thumb,
            clientLabel = clientLabel,
        )
    }

    /** Selects the highest-bitrate audio-only stream matching [preferredFormat], with fallback. */
    fun selectBestAudioStream(
        candidates: List<StreamCandidate>,
        preferredFormat: AudioFormat,
    ): StreamCandidate? {
        if (candidates.isEmpty()) return null
        val preferred =
            when (preferredFormat) {
                AudioFormat.M4A -> candidates.filter { it.isM4a }
                AudioFormat.OPUS -> candidates.filter { it.isOpus }
            }
        val pool = preferred.ifEmpty { candidates }
        val nonDrc = pool.filterNot { it.isDrc }.ifEmpty { pool }
        val comparator =
            compareBy<StreamCandidate> { itagPriority(it.itag, preferredFormat) }
                .thenBy { it.bitrate }
        return nonDrc.maxWithOrNull(comparator)
    }

    private fun itagPriority(
        itag: Int,
        preferredFormat: AudioFormat,
    ): Int =
        when (preferredFormat) {
            AudioFormat.M4A ->
                when (itag) {
                    141 -> 4
                    140 -> 3
                    139 -> 2
                    else -> 1
                }
            AudioFormat.OPUS ->
                when (itag) {
                    251 -> 4
                    774 -> 3
                    250 -> 2
                    else -> 1
                }
        }

    private fun parseAudioCandidate(
        fmt: JsonObject,
        solver: CachedPlayerSolver?,
    ): StreamCandidate? {
        val mime = fmt.str("mimeType").orEmpty()
        if (!mime.startsWith("audio/", ignoreCase = true)) return null
        val resolvedUrl = resolveFormatUrl(fmt, solver) ?: return null
        val itag = fmt.int("itag") ?: 0
        val xtags = fmt.str("xtags").orEmpty()
        return StreamCandidate(
            url = resolvedUrl,
            itag = itag,
            mimeType = mime,
            bitrate = fmt.int("averageBitrate") ?: fmt.int("bitrate") ?: 0,
            contentLength = fmt.str("contentLength")?.toLongOrNull() ?: fmt.long("contentLength") ?: -1L,
            sampleRate = fmt.str("audioSampleRate")?.toIntOrNull() ?: 44100,
            channels = fmt.int("audioChannels") ?: 2,
            isDrc = xtags.contains("drc", ignoreCase = true),
        )
    }

    private fun resolveFormatUrl(
        fmt: JsonObject,
        solver: CachedPlayerSolver?,
    ): String? {
        val directUrl = fmt.str("url")
        if (!directUrl.isNullOrBlank()) return directUrl
        val cipher = fmt.str("signatureCipher") ?: fmt.str("cipher")
        return cipher?.takeIf { it.isNotBlank() }?.let { JsCipherSolver.resolveSignatureCipher(it, solver) }
    }

    private fun mapSearchItem(
        item: JsonObject,
        scope: SearchScope,
    ): SearchResultItem? =
        when (scope) {
            SearchScope.SONGS -> parseTrackItem(item, "", "", "", "", 0)?.let { SearchResultItem.Song(it) }
            SearchScope.ALBUMS -> parseAlbumSearchItem(item)
            SearchScope.PLAYLISTS -> parsePlaylistSearchItem(item)
            SearchScope.ARTISTS -> parseArtistSearchItem(item)
        }

    private fun parseAlbumSearchItem(item: JsonObject): SearchResultItem.Album? {
        val browseId = extractBrowseId(item) ?: return null
        val title = extractFlexColumnText(item, 0)
        if (title.isBlank()) return null
        val col1 = extractFlexColumnText(item, 1)
        val artist = splitBulletParts(col1).firstOrNull(::isArtistToken).orEmpty()
        return SearchResultItem.Album(
            browseId = browseId,
            playlistId = extractPlaylistId(item).orEmpty(),
            title = title,
            artist = artist,
            year = extractYear(col1),
            thumbnailUrl = extractBestThumbnailUrl(item.obj("thumbnail")),
        )
    }

    private fun parsePlaylistSearchItem(item: JsonObject): SearchResultItem.Playlist? {
        val browseId = extractBrowseId(item) ?: return null
        val title = extractFlexColumnText(item, 0)
        if (title.isBlank()) return null
        val parts = splitBulletParts(extractFlexColumnText(item, 1))
        val filtered = parts.filterNot { it.equals("Playlist", true) || it.equals("Community playlist", true) }
        val author = filtered.firstOrNull().orEmpty()
        val countText = filtered.drop(1).joinToString(" · ")
        return SearchResultItem.Playlist(
            browseId = browseId,
            playlistId = extractPlaylistId(item).orEmpty(),
            title = title,
            author = author,
            trackCountText = countText,
            thumbnailUrl = extractBestThumbnailUrl(item.obj("thumbnail")),
        )
    }

    private fun parseArtistSearchItem(item: JsonObject): SearchResultItem.Artist? {
        val browseId = extractBrowseId(item) ?: return null
        val name = extractFlexColumnText(item, 0)
        if (name.isBlank()) return null
        return SearchResultItem.Artist(
            browseId = browseId,
            title = name,
            subtitle = extractFlexColumnText(item, 1),
            thumbnailUrl = extractBestThumbnailUrl(item.obj("thumbnail")),
        )
    }

    private fun extractCollectionHeader(
        root: JsonObject,
        fallbackBrowseId: String,
    ): MusicCollection {
        val headerObj =
            findFirstByKey(root, "musicResponsiveHeaderRenderer")
                ?: findFirstByKey(root, "musicDetailHeaderRenderer")
                ?: findFirstByKey(root, "musicImmersiveHeaderRenderer")
                ?: findFirstByKey(root, "musicVisualHeaderRenderer")
        val title = extractRunsText(headerObj?.obj("title")).ifBlank { fallbackBrowseId }
        val subtitle = extractRunsText(headerObj?.obj("subtitle"))
        val secondSubtitle = extractRunsText(headerObj?.obj("secondSubtitle"))
        val strapline = extractRunsText(headerObj?.obj("straplineTextOne"))
        val parts = splitBulletParts(subtitle)
        val kind = inferHeaderKind(fallbackBrowseId, subtitle)
        val artist = strapline.ifBlank { parts.firstOrNull(::isArtistToken).orEmpty() }
        val year = extractYear(subtitle).ifBlank { extractYear(secondSubtitle) }
        val thumb = extractBestThumbnailUrl(headerObj?.obj("thumbnail"))
        val playlistId =
            findFirstByKey(root, "watchPlaylistEndpoint")?.str("playlistId")
                ?: fallbackBrowseId.removePrefix("VL")
        return MusicCollection(
            browseId = fallbackBrowseId,
            playlistId = playlistId,
            title = title,
            subtitle = listOf(subtitle, secondSubtitle).filter { it.isNotBlank() }.joinToString(" · "),
            artist = artist,
            year = year,
            kind = kind,
            thumbnailUrl = thumb,
        )
    }

    private fun inferHeaderKind(
        browseId: String,
        subtitle: String,
    ): CollectionKind =
        when {
            browseId.startsWith("MPREb_") ||
                subtitle.contains("Album", true) ||
                subtitle.contains("Single", true) ||
                subtitle.contains("EP", true) -> CollectionKind.ALBUM
            browseId.startsWith("UC") -> CollectionKind.ARTIST
            else -> CollectionKind.PLAYLIST
        }

    private fun parseTrackItem(
        item: JsonObject,
        defaultArtist: String,
        defaultAlbum: String,
        defaultYear: String,
        defaultThumb: String,
        indexHint: Int,
    ): MusicTrack? {
        val videoId = extractVideoIdFromListItem(item) ?: return null
        val title = extractFlexColumnText(item, 0)
        if (title.isBlank()) return null
        val col1Runs = extractFlexColumnRuns(item, 1)
        val col1Text = extractFlexColumnText(item, 1)
        val col2Text = extractFlexColumnText(item, 2)
        val fixedDuration = parseDurationSeconds(extractFixedColumnText(item, 0))
        val parsed = parseTrackSubtitles(col1Runs, col1Text, col2Text)
        val indexText = extractRunsText(item.obj("index"))
        val trackNum = indexText.toIntOrNull() ?: indexHint
        val artist = parsed.artist.ifBlank { defaultArtist }
        val album = parsed.album.ifBlank { defaultAlbum }
        val thumb = extractBestThumbnailUrl(item.obj("thumbnail")).ifBlank { defaultThumb }
        val duration = if (fixedDuration > 0) fixedDuration else parsed.durationSeconds
        return MusicTrack(
            videoId = videoId,
            title = title,
            artist = artist,
            albumArtist = defaultArtist.ifBlank { artist },
            album = album,
            trackNumber = trackNum,
            year = defaultYear,
            durationSeconds = duration,
            thumbnailUrl = thumb,
        )
    }

    private data class ParsedSubtitle(
        val artist: String,
        val album: String,
        val durationSeconds: Int,
    )

    private fun parseTrackSubtitles(
        col1Runs: List<JsonObject>,
        col1Text: String,
        col2Text: String,
    ): ParsedSubtitle {
        val fromRuns = extractFromRuns(col1Runs)
        val parts = splitBulletParts(col1Text).filterNot { it.equals("Song", true) || it.equals("Video", true) }
        val artist = fromRuns.artist.ifEmpty { fallbackArtist(parts) }
        val album = fromRuns.album.ifEmpty { fallbackAlbum(col2Text, parts) }
        val duration =
            if (fromRuns.durationSeconds > 0) {
                fromRuns.durationSeconds
            } else {
                parts.firstNotNullOfOrNull { p -> parseDurationSeconds(p).takeIf { it > 0 } } ?: 0
            }
        return ParsedSubtitle(artist = artist, album = album, durationSeconds = duration)
    }

    private fun extractFromRuns(runs: List<JsonObject>): ParsedSubtitle {
        var artist = ""
        var album = ""
        var duration = 0
        for (run in runs) {
            val text = run.str("text")?.trim().orEmpty()
            if (text.isEmpty() || text in SEPARATOR_TOKENS) continue
            val browseId =
                run
                    .obj("navigationEndpoint")
                    ?.obj("browseEndpoint")
                    ?.str("browseId")
                    .orEmpty()
            when {
                browseId.startsWith("UC") && artist.isEmpty() -> artist = text
                browseId.startsWith("MPREb_") && album.isEmpty() -> album = text
                parseDurationSeconds(text) > 0 -> duration = parseDurationSeconds(text)
            }
        }
        return ParsedSubtitle(artist = artist, album = album, durationSeconds = duration)
    }

    private fun fallbackArtist(parts: List<String>): String =
        parts.firstOrNull { parseDurationSeconds(it) == 0 && !it.contains("plays", true) }.orEmpty()

    private fun fallbackAlbum(
        col2Text: String,
        parts: List<String>,
    ): String {
        if (col2Text.isNotBlank() && !col2Text.contains("plays", true)) return col2Text
        val candidate = parts.getOrNull(1).orEmpty()
        return if (parseDurationSeconds(candidate) == 0 && !candidate.contains("plays", true)) candidate else ""
    }

    private fun isArtistToken(token: String): Boolean =
        token.lowercase() !in HEADER_KIND_LABELS && extractYear(token).isEmpty()

    private val SEPARATOR_TOKENS: Set<String> = setOf("•", "·", "&", ",")
    private val HEADER_KIND_LABELS: Set<String> = setOf("album", "playlist", "ep", "single")

    private fun splitBulletParts(text: String): List<String> =
        text.split('•', '·').map { it.trim() }.filter { it.isNotEmpty() }

    private fun cleanAuthorName(author: String): String = author.removeSuffix(" - Topic").trim()

    private fun parseObject(jsonText: String): JsonObject? =
        runCatching { json.parseToJsonElement(jsonText) as? JsonObject }.getOrNull()
}
