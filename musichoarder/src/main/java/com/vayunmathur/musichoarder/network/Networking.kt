package com.vayunmathur.musichoarder.network

import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.musichoarder.domain.ArtworkMemoryCache
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.ChunkRangePlanner
import com.vayunmathur.musichoarder.domain.MusicCollection
import com.vayunmathur.musichoarder.domain.ResolvedAudioStream
import com.vayunmathur.musichoarder.domain.SearchPageResult
import com.vayunmathur.musichoarder.domain.SearchScope
import com.vayunmathur.musichoarder.domain.TrackContinuationPage
import com.vayunmathur.musichoarder.domain.YtMusicUrlParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.io.IOException

/**
 * The MusicHoarder app's single public networking entry point.
 *
 * All YouTube Music discovery (`WEB_REMIX`), direct audio stream resolution (`ANDROID_VR` ->
 * `IOS` -> `TVHTML5` -> cached `WEB`), DASH `&range=` chunked transfers, lyrics, and deduplicated
 * hi-res artwork fetches flow through [NetworkClient] under OS-enforced first-party CA pinning
 * (`network_security_config.xml`: GTS R1-R4 + ISRG X1/X2, covering all YouTube / Google CDN hosts).
 */
object Networking {
    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val READ_TIMEOUT_MS = 20_000L

    private val artworkCache = ArtworkMemoryCache()

    /** Searches YouTube Music across Songs, Albums, Playlists, or Artists. */
    suspend fun search(
        query: String,
        scope: SearchScope,
        continuationToken: String? = null,
    ): SearchPageResult = YtMusicClient.search(query, scope, continuationToken)

    /** Browses an Album, Playlist, or Artist page, optionally auto-loading all continuation pages. */
    suspend fun browseCollection(
        browseIdOrList: String,
        loadAllPages: Boolean = false,
    ): MusicCollection = YtMusicClient.browseCollection(browseIdOrList, loadAllPages)

    /** Fetches the next page of tracks for a large playlist or album. */
    suspend fun browseContinuation(
        continuationToken: String,
        defaultArtist: String = "",
        defaultAlbum: String = "",
    ): TrackContinuationPage = YtMusicClient.browseContinuation(continuationToken, defaultArtist, defaultAlbum)

    /** Best-effort lyrics lookup from YouTube Music's `next` + lyrics browse endpoint. */
    suspend fun fetchLyrics(videoId: String): String? = YtMusicClient.fetchLyrics(videoId)

    /** Resolves the best adaptive audio stream (`M4A` AAC or `Opus`) for [videoId]. */
    suspend fun resolveAudioStream(
        videoId: String,
        preferredFormat: AudioFormat,
    ): ResolvedAudioStream = YtAudioResolver.resolveAudioStream(videoId, preferredFormat)

    /** Downloads [streamUrl] using 2 MiB DASH `&range=start-end` chunks into [destFile]. */
    suspend fun downloadAudioChunked(
        streamUrl: String,
        contentLength: Long,
        destFile: File,
        onProgress: suspend (bytesDownloaded: Long, totalBytes: Long) -> Unit,
        chunkSizeBytes: Long = ChunkRangePlanner.DEFAULT_CHUNK_BYTES,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): Long =
        ChunkedStreamDownloader.downloadToFile(
            streamUrl = streamUrl,
            contentLength = contentLength,
            destFile = destFile,
            onProgress = onProgress,
            chunkSizeBytes = chunkSizeBytes,
            ioDispatcher = ioDispatcher,
        )

    /**
     * Fetches normalized hi-res cover art bytes deduplicated via [ArtworkMemoryCache] so a
     * 15-track album fetches & transforms its cover art once instead of 15 times.
     */
    suspend fun fetchCoverArtCached(
        rawUrl: String,
        transform: (ByteArray, Boolean) -> ByteArray = { bytes, _ -> bytes },
    ): ByteArray? {
        val normalized = YtMusicUrlParser.normalizeArtworkUrl(rawUrl)
        if (normalized.url.isBlank()) return null
        return artworkCache.getOrFetch(normalized.url) {
            try {
                val raw = fetchImageBytes(normalized.url)
                transform(raw, normalized.needsSquareCrop)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                null
            }
        }
    }

    /** Fetches raw image bytes for `:library:image`'s `HttpImageFetcher`. */
    suspend fun fetchImageBytes(url: String): ByteArray {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true) && !trimmed.startsWith("http://", ignoreCase = true)) {
            throw IOException("Unsupported image URL scheme")
        }
        val resp =
            NetworkClient.execute(
                url = trimmed,
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
                useSystemTrust = false,
            )
        if (!resp.isSuccess) throw IOException("HTTP ${resp.status} for artwork")
        return resp.bytes
    }

    /** Clears the in-memory album cover art cache. */
    suspend fun clearArtworkCache() {
        artworkCache.clear()
    }
}
