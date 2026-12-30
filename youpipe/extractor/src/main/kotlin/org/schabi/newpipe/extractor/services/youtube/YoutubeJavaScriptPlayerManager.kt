package org.schabi.newpipe.extractor.services.youtube

import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.utils.Parser
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * Manage the extraction and the usage of YouTube's player JavaScript needed data in the YouTube
 * service.
 *
 * YouTube restricts streaming their media in multiple ways by requiring HTML5 clients to use a
 * signature timestamp, and on streaming URLs a signature deobfuscation function for some contents
 * and a throttling parameter deobfuscation function for all contents.
 *
 * This class resolves YouTube's base JavaScript player metadata locally (via the registered
 * [YoutubeJavaScriptDecoder] or direct `iframe_api` / embed + `base.js` discovery) and delegates
 * signature and throttling parameter decoding to [YoutubeApiDecoder].
 */
object YoutubeJavaScriptPlayerManager {

    private val THROTTLING_PARAM_PATTERN = Pattern.compile("[&?]n=([^&]+)")
    private val PLAYER_ID_PATTERN = Pattern.compile(
        "(?:https?:\\\\?/\\\\?/www\\.youtube\\.com)?\\\\?/s\\\\?/player\\\\?/([A-Za-z0-9_-]{6,16})\\\\?/"
    )
    private val EMBED_JS_URL_PATTERN = Pattern.compile(
        "\"jsUrl\"\\s*:\\s*\"((?:\\\\?/)s(?:\\\\?/)player(?:\\\\?/)[A-Za-z0-9_-]{6,16}(?:\\\\?/)[^\"]+base\\.js)\""
    )
    private val EMBED_PATH_PATTERN = Pattern.compile(
        "(/s/player/([A-Za-z0-9_-]{6,16})/[^\"'\\\\\\s]*base\\.js)"
    )
    private val SIGNATURE_TIMESTAMP_PATTERN = Pattern.compile("signatureTimestamp\\s*:\\s*(\\d+)")

    private const val IFRAME_API_URL = "https://www.youtube.com/iframe_api"
    private const val EMBED_FALLBACK_URL = "https://www.youtube.com/embed/dQw4w9WgXcQ"
    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val YOUTUBE_ORIGIN = "https://www.youtube.com"
    private const val YOUTUBE_REFERER = "https://www.youtube.com/"
    private const val PLAYER_METADATA_TTL_MILLIS = 24L * 60L * 60L * 1000L

    @Volatile
    private var playerMetadata: PlayerMetadata? = null

    /**
     * Get the signature timestamp of the base JavaScript player file.
     *
     * A valid signature timestamp sent in the payload of player InnerTube requests is required to
     * get valid stream URLs on HTML5 clients for videos which have obfuscated signatures.
     *
     * The signature timestamp is loaded together with the player ID directly from YouTube's
     * player script, and is reused for up to 24 hours before being refreshed.
     *
     * @param videoId the video ID used to get the JavaScript base player file
     * @return the signature timestamp of the base JavaScript player file
     * @throws ParsingException if the extraction of the signature timestamp failed
     */
    @JvmStatic
    @Throws(ParsingException::class)
    fun getSignatureTimestamp(videoId: String): Int {
        val startedAtNanos = System.nanoTime()
        val signatureTimestamp = getPlayerMetadata(videoId).signatureTimestamp
        logPerformance(videoId, "ejs.signatureTimestamp", startedAtNanos)
        return signatureTimestamp
    }

    /**
     * Deobfuscate a signature of a streaming URL using the local JavaScript decoder.
     *
     * Obfuscated signatures are only present on streaming URLs of some videos with HTML5 clients.
     *
     * @param videoId             the video ID used to get the JavaScript base player ID
     * @param obfuscatedSignature the obfuscated signature of a streaming URL
     * @return the deobfuscated signature
     * @throws ParsingException if player discovery or local decoding failed
     */
    @JvmStatic
    @Throws(ParsingException::class)
    fun deobfuscateSignature(videoId: String, obfuscatedSignature: String): String =
        YoutubeApiDecoder.decodeSignature(
            getPlayerMetadata(videoId).playerId, obfuscatedSignature
        )

    /**
     * Return a streaming URL with the throttling parameter of a given one deobfuscated, if it is
     * present, using the local JavaScript decoder.
     *
     * The throttling parameter is present on all streaming URLs of HTML5 clients. If it is not
     * given or deobfuscated, speeds will be throttled to a very slow speed (around 50 KB/s) and
     * some streaming URLs could even lead to invalid HTTP responses such a 403 one.
     *
     * @param videoId      the video ID used to get the JavaScript base player ID
     * @param streamingUrl a streaming URL
     * @return the original streaming URL if it has no throttling parameter or a URL with a
     * deobfuscated throttling parameter
     * @throws ParsingException if player discovery or local decoding failed
     */
    @JvmStatic
    @Throws(ParsingException::class)
    fun getUrlWithThrottlingParameterDeobfuscated(
        videoId: String,
        streamingUrl: String
    ): String {
        val obfuscatedThrottlingParameter =
            getThrottlingParameterFromStreamingUrl(streamingUrl) ?: return streamingUrl

        val metadata = getPlayerMetadata(videoId)

        val deobfuscatedThrottlingParameter = YoutubeApiDecoder.decodeThrottlingParameter(
            metadata.playerId, obfuscatedThrottlingParameter
        )

        val matcher = THROTTLING_PARAM_PATTERN.matcher(streamingUrl)
        return if (matcher.find()) {
            streamingUrl.substring(0, matcher.start(1)) +
                deobfuscatedThrottlingParameter +
                streamingUrl.substring(matcher.end(1))
        } else {
            streamingUrl
        }
    }

    /**
     * Clear the cached player metadata and decoded value cache.
     */
    @JvmStatic
    fun clearAllCaches() {
        playerMetadata = null
        YoutubeApiDecoder.clearCache()
    }

    @JvmStatic
    fun clearThrottlingParametersCache() {
        YoutubeApiDecoder.clearCache()
    }

    @JvmStatic
    fun getThrottlingParametersCacheSize(): Int = YoutubeApiDecoder.getCacheSize()

    @JvmStatic
    fun getThrottlingParameterFromStreamingUrl(streamingUrl: String): String? =
        try {
            Parser.matchGroup1(THROTTLING_PARAM_PATTERN, streamingUrl)
        } catch (e: Parser.RegexException) {
            null
        }

    /**
     * Batch deobfuscate multiple signatures and throttling parameters locally.
     *
     * @param videoId          the video ID used to get the JavaScript base player ID
     * @param signatures       list of obfuscated signatures to decode (can be null or empty)
     * @param throttlingParams list of obfuscated throttling parameters to decode (can be null or
     *                         empty)
     * @return a BatchDecodeResult containing decoded signatures and throttling parameters
     * @throws ParsingException if player discovery or local decoding failed
     */
    @JvmStatic
    @Throws(ParsingException::class)
    fun deobfuscateBatch(
        videoId: String,
        signatures: List<String>?,
        throttlingParams: List<String>?
    ): YoutubeApiDecoder.BatchDecodeResult {
        val playerId = getPlayerMetadata(videoId).playerId
        val startedAtNanos = System.nanoTime()
        val result = YoutubeApiDecoder.decodeBatch(playerId, signatures, throttlingParams)
        logPerformanceIfSlow(videoId, "ejs.batch.decode", startedAtNanos)
        return result
    }

    @Throws(ParsingException::class)
    private fun getPlayerMetadata(videoId: String): PlayerMetadata {
        val currentMetadata = playerMetadata
        if (currentMetadata != null && !currentMetadata.isExpired()) {
            return currentMetadata
        }

        val startedAtNanos = System.nanoTime()
        val decoder = YoutubeApiDecoder.getLocalDecoder()
        if (decoder != null) {
            try {
                val data = decoder.getPlayerData(videoId)
                val localMetadata = PlayerMetadata(
                    data.getPlayerId(),
                    data.getSignatureTimestamp(),
                    System.currentTimeMillis() + PLAYER_METADATA_TTL_MILLIS
                )
                playerMetadata = localMetadata
                logPerformance(videoId, "ejs.playerMetadata.local", startedAtNanos)
                return localMetadata
            } catch (_: Exception) {
                logPerformance(videoId, "ejs.playerMetadata.localFallback", startedAtNanos)
            }
        }
        val metadata = fetchLatestPlayerMetadata()
            .also { logPerformance(videoId, "ejs.playerMetadata.directYoutube", startedAtNanos) }
        playerMetadata = metadata
        return metadata
    }

    private fun logPerformance(videoId: String, stage: String, startedAtNanos: Long) {
        println(
            "YT_PERF videoId=$videoId stage=$stage durationMs=" +
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos)
        )
    }

    private fun logPerformanceIfSlow(videoId: String, stage: String, startedAtNanos: Long) {
        val durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos)
        if (durationMs >= 5) {
            println("YT_PERF videoId=$videoId stage=$stage durationMs=$durationMs")
        }
    }

    @Throws(ParsingException::class)
    private fun fetchLatestPlayerMetadata(): PlayerMetadata {
        val headers = mapOf(
            "User-Agent" to listOf(BROWSER_USER_AGENT),
            "Origin" to listOf(YOUTUBE_ORIGIN),
            "Referer" to listOf(YOUTUBE_REFERER),
        )
        try {
            val (playerId, baseJsUrl) = discoverPlayer(headers)
            val baseJsResponse = NewPipe.getDownloader().get(
                baseJsUrl, headers, Localization.DEFAULT
            )
            if (baseJsResponse.responseCode() != 200) {
                throw ParsingException("YouTube base.js returned HTTP ${baseJsResponse.responseCode()}")
            }
            val baseJs = baseJsResponse.responseBody()
            if (baseJs.isEmpty()) {
                throw ParsingException("YouTube base.js returned empty body")
            }
            val stsMatcher = SIGNATURE_TIMESTAMP_PATTERN.matcher(baseJs)
            if (!stsMatcher.find()) {
                throw ParsingException("YouTube base.js missing signatureTimestamp")
            }
            val signatureTimestamp = stsMatcher.group(1)?.toIntOrNull()
                ?.takeIf { it > 0 }
                ?: throw ParsingException("YouTube base.js has invalid signatureTimestamp")

            return PlayerMetadata(
                playerId,
                signatureTimestamp,
                System.currentTimeMillis() + PLAYER_METADATA_TTL_MILLIS
            )
        } catch (e: IOException) {
            throw ParsingException("Failed to fetch YouTube player metadata", e)
        } catch (e: ReCaptchaException) {
            throw ParsingException("Failed to fetch YouTube player metadata", e)
        }
    }

    @Throws(IOException::class, ReCaptchaException::class, ParsingException::class)
    private fun discoverPlayer(headers: Map<String, List<String>>): Pair<String, String> {
        try {
            val iframeResp = NewPipe.getDownloader().get(
                IFRAME_API_URL, headers, Localization.DEFAULT
            )
            if (iframeResp.responseCode() == 200) {
                val playerId = extractPlayerId(iframeResp.responseBody())
                if (playerId != null) {
                    return playerId to defaultBaseJsUrl(playerId)
                }
            }
        } catch (_: IOException) {
            // Fall through to embed HTML fallback.
        } catch (_: ReCaptchaException) {
            // Fall through to embed HTML fallback.
        }

        val embedResp = NewPipe.getDownloader().get(
            EMBED_FALLBACK_URL, headers, Localization.DEFAULT
        )
        if (embedResp.responseCode() != 200) {
            throw ParsingException("YouTube embed fallback returned HTTP ${embedResp.responseCode()}")
        }
        val embedHtml = embedResp.responseBody()
        val jsUrlMatcher = EMBED_JS_URL_PATTERN.matcher(embedHtml)
        if (jsUrlMatcher.find()) {
            val rawPath = jsUrlMatcher.group(1)?.replace("\\/", "/")
            if (rawPath != null) {
                val playerId = extractPlayerId(rawPath)
                if (playerId != null) {
                    return playerId to "https://www.youtube.com$rawPath"
                }
            }
        }
        val pathMatcher = EMBED_PATH_PATTERN.matcher(embedHtml)
        if (pathMatcher.find()) {
            val path = pathMatcher.group(1)
            val playerId = pathMatcher.group(2)
            if (path != null && playerId != null) {
                return playerId to "https://www.youtube.com$path"
            }
        }
        val playerId = extractPlayerId(embedHtml)
            ?: throw ParsingException("Unable to extract YouTube player ID from iframe_api or embed page")
        return playerId to defaultBaseJsUrl(playerId)
    }

    private fun extractPlayerId(body: String): String? {
        val matcher = PLAYER_ID_PATTERN.matcher(body)
        return if (matcher.find()) matcher.group(1) else null
    }

    private fun defaultBaseJsUrl(playerId: String): String =
        "https://www.youtube.com/s/player/$playerId/player_ias.vflset/en_US/base.js"

    private class PlayerMetadata(
        val playerId: String,
        val signatureTimestamp: Int,
        private val expiresAt: Long
    ) {
        fun isExpired(): Boolean = System.currentTimeMillis() >= expiresAt
    }
}
