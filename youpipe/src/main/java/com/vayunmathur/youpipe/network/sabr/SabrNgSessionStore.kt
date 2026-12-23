package com.vayunmathur.youpipe.network.sabr

import com.vayunmathur.library.log.Log
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.sabrng.SabrInfoReloader
import org.schabi.newpipe.extractor.services.youtube.sabrng.YoutubeSabrInfo
import org.schabi.newpipe.extractor.services.youtube.sabrng.YoutubeSabrNgInfoBuilder
import org.schabi.newpipe.extractor.services.youtube.sabrng.YoutubeSabrRequest
import org.schabi.newpipe.extractor.services.youtube.sabrng.YoutubeSabrSession
import org.schabi.newpipe.extractor.services.youtube.sabrng.protocol.SabrStreamingResponseReader
import java.io.IOException

/**
 * Extractor→player handoff and source-spec factory for the session-based ([SabrNgSession]) SABR
 * bridge. The extractor publishes a [YoutubeSabrInfo] per videoId; the player later builds a
 * [SabrNgSourceSpec] by driving a short SABR "preparation" transaction to fetch each selected
 * format's initialization segment (which carries the segment index used to publish the DASH
 * timeline).
 *
 * Stored entries are bounded in size and checked against the `expire=` parameter of
 * `serverAbrStreamingUrl` (plus a fallback TTL) so paused or reopened videos never hand out
 * expired SABR sessions.
 */
object SabrNgSessionStore {
    private const val TAG = "SabrNgSessionStore"
    private const val MAX_STORED_INFOS = 32
    internal const val EXPIRE_SAFETY_MARGIN_MS = 5L * 60L * 1000L
    internal const val FALLBACK_TTL_MS = 4L * 60L * 60L * 1000L
    private const val MILLIS_PER_SECOND = 1000L
    private val EXPIRE_PARAM_REGEX = Regex("[?&]expire=(\\d+)")

    private data class StoredInfo(
        val info: YoutubeSabrInfo,
        val storedAtMs: Long,
    )

    private val storeLock = Any()
    private val extractorInfo = object : LinkedHashMap<String, StoredInfo>(MAX_STORED_INFOS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StoredInfo>?): Boolean =
            size > MAX_STORED_INFOS
    }

    fun putExtractorInfo(videoId: String, info: YoutubeSabrInfo) {
        putExtractorInfo(videoId, info, System.currentTimeMillis())
    }

    internal fun putExtractorInfo(videoId: String, info: YoutubeSabrInfo, storedAtMs: Long) {
        synchronized(storeLock) {
            extractorInfo[videoId] = StoredInfo(info, storedAtMs)
        }
    }

    fun getExtractorInfo(videoId: String): YoutubeSabrInfo? =
        getExtractorInfo(videoId, System.currentTimeMillis())

    internal fun getExtractorInfo(videoId: String, nowMs: Long): YoutubeSabrInfo? {
        synchronized(storeLock) {
            val entry = extractorInfo[videoId] ?: return null
            if (isInfoExpired(entry.info, entry.storedAtMs, nowMs)) {
                extractorInfo.remove(videoId)
                Log.status(TAG, "Evicted expired SABR info for $videoId")
                return null
            }
            return entry.info
        }
    }

    /**
     * Returns a fresh cached [YoutubeSabrInfo] for [videoId], or re-fetches one when missing or
     * expired so playback can resume after long pauses without failing on stale URLs.
     */
    @Throws(IOException::class)
    fun getOrFetchExtractorInfo(
        videoId: String,
        localization: Localization = Localization.DEFAULT,
        contentCountry: ContentCountry = ContentCountry.DEFAULT,
    ): YoutubeSabrInfo {
        getExtractorInfo(videoId)?.let { return it }
        return try {
            val fresh = YoutubeSabrNgInfoBuilder.fetchSabrInfo(videoId, localization, contentCountry)
            putExtractorInfo(videoId, fresh)
            fresh
        } catch (e: org.schabi.newpipe.extractor.exceptions.ExtractionException) {
            throw IOException("Failed to refresh SABR info for $videoId", e)
        }
    }

    fun evict(videoId: String) {
        synchronized(storeLock) {
            extractorInfo.remove(videoId)
        }
    }

    internal fun isInfoExpired(
        info: YoutubeSabrInfo,
        storedAtMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val url = info.getServerAbrStreamingUrl()
        val expireSec = url?.let { extractExpireEpochSeconds(it) }
        if (expireSec != null) {
            return nowMs >= expireSec * MILLIS_PER_SECOND - EXPIRE_SAFETY_MARGIN_MS
        }
        return nowMs - storedAtMs >= FALLBACK_TTL_MS
    }

    internal fun extractExpireEpochSeconds(url: String): Long? =
        EXPIRE_PARAM_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()

    internal fun buildInfoReloader(
        localization: Localization,
        tokenMinter: ((Boolean) -> ByteArray?)?,
    ): SabrInfoReloader = SabrInfoReloader { vid, reloadToken ->
        try {
            val fresh = YoutubeSabrNgInfoBuilder.fetchSabrInfoForReload(
                vid, reloadToken, localization, ContentCountry.DEFAULT
            )
            val freshToken = runCatching { tokenMinter?.invoke(false) }.getOrNull()
            val updated = if (freshToken != null && freshToken.isNotEmpty() && fresh.getPoToken() == null) {
                YoutubeSabrInfo(
                    fresh.getVideoId(),
                    fresh.getCpn(),
                    fresh.getClientVersion(),
                    fresh.getVisitorData(),
                    fresh.getServerAbrStreamingUrl(),
                    fresh.getVideoPlaybackUstreamerConfig(),
                    fresh.getFormats(),
                    freshToken,
                )
            } else {
                fresh
            }
            putExtractorInfo(vid, updated)
            updated
        } catch (e: IOException) {
            Log.status(TAG, "SABR reload IO error for $vid", e)
            null
        } catch (e: org.schabi.newpipe.extractor.exceptions.ExtractionException) {
            Log.status(TAG, "SABR reload extraction error for $vid", e)
            null
        }
    }

    @Throws(IOException::class)
    @JvmOverloads
    fun createSourceSpec(
        videoId: String,
        preferredVideoItag: Int,
        preferredAudioItag: Int,
        preferredAudioTrackId: String?,
        info: YoutubeSabrInfo,
        poToken: ByteArray?,
        localization: Localization,
        tokenMinter: ((Boolean) -> ByteArray?)? = null
    ): SabrNgSourceSpec {
        val videoFormat = requireVideoFormat(info, videoId, preferredVideoItag)
        val audioFormat = requireAudioFormat(info, videoId, preferredAudioItag, preferredAudioTrackId)
        val token = poToken ?: info.getPoToken() ?: ByteArray(0)
        val initByItag = fetchInitializationSegments(
            videoId, info, listOf(audioFormat, videoFormat), token, localization, tokenMinter
        )
        val audioInit = initByItag[audioFormat.getItag()]
            ?: throw missingInitIOException(videoId, "audio", audioFormat.getItag())
        val videoInit = initByItag[videoFormat.getItag()]
            ?: throw missingInitIOException(videoId, "video", videoFormat.getItag())
        return SabrNgSourceSpec(
            videoId, info, audioFormat, videoFormat, localization, audioInit, videoInit,
            poToken ?: info.getPoToken()
        )
    }

    /**
     * Drives a short SABR preparation transaction and returns the raw init-segment bytes per itag.
     * The init segment includes the fragment index (mp4 sidx / webm cues) that
     * [SabrNgSourceSpec] parses into a [YoutubeSabrFormatTimeline].
     */
    @Throws(IOException::class)
    private fun fetchInitializationSegments(
        videoId: String,
        info: YoutubeSabrInfo,
        formats: List<YoutubeSabrInfo.Format>,
        token: ByteArray,
        localization: Localization,
        tokenMinter: ((Boolean) -> ByteArray?)?
    ): Map<Int, ByteArray> {
        val session = YoutubeSabrSession(info)
        if (token.isNotEmpty()) {
            session.setPoToken(token)
        }
        session.setInfoReloader(buildInfoReloader(localization, tokenMinter))
        val initByItag = HashMap<Int, ByteArray>()
        val neededItags = formats.mapTo(HashSet()) { it.getItag() }
        val consumer = SabrStreamingResponseReader.SegmentConsumer { segment ->
            val header = segment.getHeader()
            if (header.isInitSegment() && neededItags.contains(header.getItag()) &&
                !initByItag.containsKey(header.getItag())
            ) {
                initByItag[header.getItag()] = segment.getData()
            }
        }
        // A preparation transaction fetches the init segment (with its fragment index) for the
        // preferred formats. The coordinator loops requestOnce through the attestation handshake
        // (re-minting the PO token on rejection) and server backoff until both inits arrive.
        val coordinator = SabrRequestCoordinator(
            session, SabrAttestationRetryHandler(videoId, tokenMinter), null
        )
        val request = YoutubeSabrRequest.preparation(0, formats)
        try {
            coordinator.request(request, consumer) { initByItag.size >= formats.size }
        } catch (e: IOException) {
            throw e
        } catch (e: org.schabi.newpipe.extractor.exceptions.ExtractionException) {
            throw IOException("SABR initialization request failed for $videoId", e)
        }
        if (initByItag.size < formats.size) {
            Log.status(
                TAG,
                "SABR init incomplete for $videoId: got=${initByItag.keys} needed=$neededItags"
            )
        }
        return initByItag
    }

    @Throws(IOException::class)
    private fun requireVideoFormat(
        info: YoutubeSabrInfo,
        videoId: String,
        preferredItag: Int,
    ): YoutubeSabrInfo.Format = selectVideoFormat(info, preferredItag)
        ?: throw IOException("No SABR video format for $videoId (itag=$preferredItag)")

    @Throws(IOException::class)
    private fun requireAudioFormat(
        info: YoutubeSabrInfo,
        videoId: String,
        preferredItag: Int,
        preferredAudioTrackId: String?,
    ): YoutubeSabrInfo.Format = selectAudioFormat(info, preferredItag, preferredAudioTrackId)
        ?: throw IOException("No SABR audio format for $videoId (itag=$preferredItag)")

    private fun missingInitIOException(videoId: String, kind: String, itag: Int): IOException =
        IOException("SABR did not return a $kind init segment for $videoId (itag=$itag)")

    private fun selectVideoFormat(
        info: YoutubeSabrInfo,
        preferredItag: Int
    ): YoutubeSabrInfo.Format? {
        val videos = info.getFormats().filter { it.isVideo() }
        return videos.firstOrNull { it.getItag() == preferredItag }
            ?: videos.minByOrNull { if (it.getHeight() > 0) it.getHeight() else Int.MAX_VALUE }
    }

    private fun selectAudioFormat(
        info: YoutubeSabrInfo,
        preferredItag: Int,
        preferredAudioTrackId: String?
    ): YoutubeSabrInfo.Format? {
        val audios = info.getFormats().filter { it.isAudio() }
        if (audios.isEmpty()) {
            return null
        }
        if (preferredItag > 0) {
            audios.firstOrNull {
                it.getItag() == preferredItag &&
                    (preferredAudioTrackId.isNullOrEmpty() ||
                        preferredAudioTrackId == it.getAudioTrackId())
            }?.let { return it }
            audios.firstOrNull { it.getItag() == preferredItag }?.let { return it }
        }
        return audios.firstOrNull { it.isOriginalAudio() }
            ?: audios.maxByOrNull { it.getBitrate() }
    }
}
