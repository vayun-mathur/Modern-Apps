package org.schabi.newpipe.extractor.services.youtube.sabrng

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import org.schabi.newpipe.extractor.services.youtube.YoutubeApiDecoder
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.services.youtube.YoutubeJsonBuilder
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.sabrng.exception.SabrProtocolException
import org.schabi.newpipe.extractor.utils.JsonUtils
import org.schabi.newpipe.extractor.utils.Parser
import org.schabi.newpipe.extractor.utils.getArray
import org.schabi.newpipe.extractor.utils.getBoolean
import org.schabi.newpipe.extractor.utils.getInt
import org.schabi.newpipe.extractor.utils.getObject
import org.schabi.newpipe.extractor.utils.getString
import java.io.IOException
import java.io.UnsupportedEncodingException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Builds a session-based [YoutubeSabrInfo] from a MWEB/WEB player response, resolving signature and
 * n-parameter obfuscation via youpipe's shared deobfuscation path. This is the session-stack
 * equivalent of the old `YoutubeSabrProbe.fromPlayerResponse`, but it produces the [YoutubeSabrInfo]
 * consumed by [YoutubeSabrSession] and does not depend on the legacy `sabr` package.
 */
object YoutubeSabrNgInfoBuilder {
    private const val FALLBACK_CLIENT_VERSION = "2.20250122.04.00"
    private const val WEB_CLIENT_NAME = "WEB"
    private const val WEB_CLIENT_ID = "1"

    /**
     * Fetches a WEB player response for [videoId] and builds a [YoutubeSabrInfo]. Independent of the
     * legacy `sabr` package (uses only youpipe's shared innertube/deobfuscation infrastructure).
     */
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class, ExtractionException::class)
    fun fetchSabrInfo(
        videoId: String,
        localization: Localization,
        contentCountry: ContentCountry,
        reloadToken: String? = null
    ): YoutubeSabrInfo {
        val sessionToken =
            YoutubeParsingHelper.getSessionPoToken(WEB_CLIENT_NAME, localization, contentCountry)
        val playerPoToken = sessionToken?.getPoToken()
        val visitorData = sessionToken?.visitorData
        val clientVersion = sessionToken?.clientVersion?.takeIf { it.isNotEmpty() }
            ?: resolveClientVersion()
        val cpn = YoutubeParsingHelper.generateContentPlaybackNonce()
        val response = fetchPlayerResponse(
            videoId, localization, contentCountry, cpn, playerPoToken, visitorData,
            clientVersion, reloadToken
        )
        return buildFromPlayerResponse(videoId, cpn, response, visitorData, null, clientVersion)
    }

    /**
     * Re-runs the player request carrying [reloadToken] from a server-requested SABR reload
     * (UMP `RELOAD_PLAYER_RESPONSE`) or an expired streaming URL (empty token), matching
     * PipePipeExtractor's `fetchSabrInfoForReload`.
     */
    @JvmStatic
    @Throws(IOException::class, ExtractionException::class)
    fun fetchSabrInfoForReload(
        videoId: String,
        reloadToken: String,
        localization: Localization = Localization.DEFAULT,
        contentCountry: ContentCountry = ContentCountry.DEFAULT
    ): YoutubeSabrInfo = fetchSabrInfo(videoId, localization, contentCountry, reloadToken)

    @Throws(IOException::class, ExtractionException::class)
    private fun fetchPlayerResponse(
        videoId: String,
        localization: Localization,
        contentCountry: ContentCountry,
        cpn: String,
        playerPoToken: String?,
        visitorData: String?,
        clientVersion: String,
        reloadToken: String?
    ): JsonObject {
        val body = createPlayerBody(
            videoId, localization, contentCountry, cpn, playerPoToken, visitorData,
            clientVersion, reloadToken
        )
        val url = YoutubeParsingHelper.YOUTUBEI_V1_URL + "player?" +
            YoutubeParsingHelper.DISABLE_PRETTY_PRINT_PARAMETER
        val response = NewPipe.getDownloader().post(
            url, buildPlayerHeaders(visitorData, clientVersion), body, localization
        )
        return JsonUtils.toJsonObject(YoutubeParsingHelper.getValidJsonResponseBody(response))
    }

    @Throws(ParsingException::class)
    private fun createPlayerBody(
        videoId: String,
        localization: Localization,
        contentCountry: ContentCountry,
        cpn: String,
        playerPoToken: String?,
        visitorData: String?,
        clientVersion: String,
        reloadToken: String?
    ): ByteArray {
        val builder = YoutubeJsonBuilder()
            .`object`("context")
            .`object`("client")
            .value("clientName", WEB_CLIENT_NAME)
            .value("clientVersion", clientVersion)
            .value("hl", localization.getLocalizationCode())
            .value("gl", contentCountry.countryCode)
            .value("utcOffsetMinutes", 0)
            .value("platform", "DESKTOP")
        if (!visitorData.isNullOrEmpty()) {
            builder.value("visitorData", visitorData)
        }
        builder.end()
            .`object`("request")
            .array("internalExperimentFlags")
            .end()
            .value("useSsl", true)
            .end()
            .`object`("user")
            .value("lockedSafetyMode", false)
            .end()
            .end()
            .`object`("playbackContext")
            .`object`("contentPlaybackContext")
            .value("referer", "https://www.youtube.com/watch?v=$videoId")
            .value("vis", 0)
            .value("splay", false)
            .value("lactMilliseconds", "-1")
            .value(
                "signatureTimestamp",
                YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId)
            )
            .value("html5Preference", "HTML5_PREF_WANTS")
            .end()
        if (!reloadToken.isNullOrEmpty()) {
            builder.`object`("reloadPlaybackContext")
                .`object`("reloadPlaybackParams")
                .value("token", reloadToken)
                .end()
                .end()
        }
        builder.end()
            .value(YoutubeParsingHelper.CPN, cpn)
            .value(YoutubeParsingHelper.VIDEO_ID, videoId)
            .value(YoutubeParsingHelper.CONTENT_CHECK_OK, true)
            .value(YoutubeParsingHelper.RACY_CHECK_OK, true)
        if (!playerPoToken.isNullOrEmpty()) {
            builder.`object`("serviceIntegrityDimensions")
                .value("poToken", playerPoToken)
                .end()
        }
        return builder.done().toString().toByteArray(StandardCharsets.UTF_8)
    }

    @Throws(IOException::class, ExtractionException::class)
    private fun buildPlayerHeaders(
        visitorData: String?,
        clientVersion: String
    ): Map<String, List<String>> {
        val headers = HashMap<String, List<String>>()
        headers["Content-Type"] = listOf("application/json")
        if (!visitorData.isNullOrEmpty()) {
            headers["X-Goog-Visitor-Id"] = listOf(visitorData)
        }
        headers["Origin"] = listOf("https://www.youtube.com")
        headers["Referer"] = listOf("https://www.youtube.com")
        headers["X-YouTube-Client-Name"] = listOf(WEB_CLIENT_ID)
        headers["X-YouTube-Client-Version"] = listOf(clientVersion)
        YoutubeParsingHelper.addLoggedInHeaders(headers)
        if (!headers.containsKey("Cookie")) {
            YoutubeParsingHelper.addCookieHeader(headers)
        }
        return headers
    }

    @JvmStatic
    @JvmOverloads
    @Throws(ExtractionException::class)
    fun buildFromPlayerResponse(
        videoId: String,
        cpn: String,
        playerResponse: JsonObject,
        requestVisitorData: String?,
        poToken: ByteArray? = null,
        requestClientVersion: String? = null
    ): YoutubeSabrInfo {
        val streamingData = playerResponse.getObject("streamingData")
            ?: throw SabrProtocolException("Player response has no streamingData")
        val unresolvedServerAbrStreamingUrl = streamingData.getString("serverAbrStreamingUrl")
        val ustreamerConfig = extractUstreamerConfig(playerResponse)
        val visitorData = if (requestVisitorData.isNullOrEmpty()) {
            extractVisitorData(playerResponse)
        } else {
            requestVisitorData
        }
        val adaptiveFormats = streamingData.getArray("adaptiveFormats")
        val signatures = LinkedHashSet<String>()
        val nParameters = LinkedHashSet<String>()
        collectDecodeParameters(adaptiveFormats, signatures, nParameters)
        extractNParameter(unresolvedServerAbrStreamingUrl)?.let { nParameters.add(it) }

        var decoded: YoutubeApiDecoder.BatchDecodeResult? = null
        var serverAbrStreamingUrl = unresolvedServerAbrStreamingUrl
        if (signatures.isNotEmpty() || nParameters.isNotEmpty()) {
            decoded = YoutubeJavaScriptPlayerManager.deobfuscateBatch(
                videoId, ArrayList(signatures), ArrayList(nParameters)
            )
            serverAbrStreamingUrl = resolveNParameter(unresolvedServerAbrStreamingUrl, decoded)
        }

        val formats = parseFormats(adaptiveFormats, decoded)
        val resolvedVersion = requestClientVersion?.takeIf { it.isNotEmpty() }
            ?: resolveClientVersion()
        return YoutubeSabrInfo(
            videoId, cpn, resolvedVersion, visitorData, serverAbrStreamingUrl,
            ustreamerConfig, formats, poToken
        )
    }

    @Throws(ParsingException::class)
    private fun collectDecodeParameters(
        formats: JsonArray?,
        signatures: MutableSet<String>,
        nParameters: MutableSet<String>
    ) {
        if (formats == null) {
            return
        }
        for (element in formats) {
            val format = element as? JsonObject ?: continue
            val parts = parseStreamingUrl(format)
            parts.signature?.let { signatures.add(it) }
            parts.nParameter?.let { nParameters.add(it) }
        }
    }

    @Throws(ParsingException::class)
    private fun parseFormats(
        formats: JsonArray?,
        decoded: YoutubeApiDecoder.BatchDecodeResult?
    ): List<YoutubeSabrInfo.Format> {
        val result = ArrayList<YoutubeSabrInfo.Format>()
        if (formats == null) {
            return result
        }
        for (element in formats) {
            val formatData = element as? JsonObject ?: continue
            val itag = formatData.getInt("itag") ?: continue
            val parsedFormat = try {
                ItagItem.getItag(itag)
            } catch (ignored: ParsingException) {
                continue
            }
            try {
                fillItagItem(parsedFormat, formatData)
                val audioTrack = formatData.getObject("audioTrack")
                val initRange = formatData.getObject("initRange")
                val indexRange = formatData.getObject("indexRange")
                val initRangeStart = parseLong(initRange?.getString("start"))
                var initRangeEnd = parseLong(initRange?.getString("end"))
                if (indexRange != null) {
                    initRangeEnd = maxOf(initRangeEnd, parseLong(indexRange.getString("end")))
                }
                result.add(
                    YoutubeSabrInfo.Format.fromParsedFormat(
                        parsedFormat,
                        parseLong(formatData.getString("lastModified")),
                        formatData.getString("xtags"),
                        formatData.getString("mimeType"),
                        audioTrack?.getString("id"),
                        audioTrack?.getString("displayName"),
                        formatData.getBoolean("isDrc", false),
                        resolveStreamingUrl(formatData, decoded),
                        initRangeStart, initRangeEnd
                    )
                )
            } catch (ignored: RuntimeException) {
                // Skip malformed formats without discarding the complete response.
            }
        }
        return result
    }

    private fun fillItagItem(itagItem: ItagItem, formatData: JsonObject) {
        val mimeType = formatData.getString("mimeType", "")
        val codec = if (mimeType.contains("codecs")) mimeType.split("\"").getOrNull(1).orEmpty() else ""
        itagItem.bitrate = formatData.getInt("bitrate", itagItem.bitrate)
        itagItem.width = formatData.getInt("width", 0)
        itagItem.height = formatData.getInt("height", 0)
        if (codec.isNotEmpty()) {
            itagItem.codec = codec
        }
        itagItem.contentLength =
            parseLong(formatData.getString("contentLength")).let { if (it < 0) itagItem.contentLength else it }
        itagItem.approxDurationMs =
            parseLong(formatData.getString("approxDurationMs")).let { if (it < 0) itagItem.approxDurationMs else it }
    }

    @Throws(ParsingException::class)
    private fun resolveStreamingUrl(
        format: JsonObject,
        decoded: YoutubeApiDecoder.BatchDecodeResult?
    ): String? {
        val parts = parseStreamingUrl(format)
        var url = parts.url
        if (url.isNullOrEmpty()) {
            return url
        }
        if (parts.signature != null) {
            if (decoded == null) {
                return null
            }
            val signature = decoded.signatures[parts.signature] ?: return null
            url += (if (url.contains("?")) "&" else "?") +
                encodeUrlComponent(parts.signatureParameter ?: "signature") +
                '=' + encodeUrlComponent(signature)
        }
        return if (decoded == null) url else resolveNParameter(url, decoded)
    }

    @Throws(ParsingException::class)
    private fun parseStreamingUrl(format: JsonObject): StreamingUrlParts {
        var url = format.getString("url")
        var signature: String? = null
        var signatureParameter: String? = null
        val cipher = format.getString("signatureCipher") ?: format.getString("cipher")
        if (url.isNullOrEmpty() && !cipher.isNullOrEmpty()) {
            try {
                val values = Parser.compatParseMap(cipher)
                url = values["url"]
                signature = values["s"]
                signatureParameter = values.getOrDefault("sp", "signature")
            } catch (e: UnsupportedEncodingException) {
                throw ParsingException("Could not parse SABR signature cipher", e)
            }
        }
        return StreamingUrlParts(url, signature, signatureParameter, extractNParameter(url))
    }

    @Throws(ParsingException::class)
    private fun resolveNParameter(
        url: String?,
        decoded: YoutubeApiDecoder.BatchDecodeResult
    ): String? {
        if (url.isNullOrEmpty()) {
            return url
        }
        val encryptedN = extractNParameter(url) ?: return url
        val decryptedN = decoded.nParameters[encryptedN] ?: return url
        val queryMatcher = Regex("([?&])n=([^&]+)").find(url)
        if (queryMatcher != null) {
            val group = queryMatcher.groups[2] ?: return url
            return url.substring(0, group.range.first) + encodeUrlComponent(decryptedN) +
                url.substring(group.range.last + 1)
        }
        val pathMatcher = Regex("/n/([^/?#]+)").find(url) ?: return url
        val group = pathMatcher.groups[1] ?: return url
        return url.substring(0, group.range.first) + decryptedN +
            url.substring(group.range.last + 1)
    }

    @Throws(ParsingException::class)
    private fun extractNParameter(url: String?): String? {
        if (url.isNullOrEmpty()) {
            return null
        }
        val queryMatcher = Regex("([?&])n=([^&]+)").find(url)
        if (queryMatcher != null) {
            return try {
                URLDecoder.decode(queryMatcher.groupValues[2], StandardCharsets.UTF_8.name())
            } catch (e: UnsupportedEncodingException) {
                throw ParsingException("Could not decode SABR n parameter", e)
            }
        }
        return Regex("/n/([^/?#]+)").find(url)?.groupValues?.get(1)
    }

    @Throws(ParsingException::class)
    private fun encodeUrlComponent(value: String): String {
        return try {
            URLEncoder.encode(value, StandardCharsets.UTF_8.name())
        } catch (e: UnsupportedEncodingException) {
            throw ParsingException("Could not encode SABR URL parameter", e)
        }
    }

    private fun parseLong(value: String?): Long = value?.toLongOrNull() ?: -1

    private fun resolveClientVersion(): String = try {
        YoutubeParsingHelper.getClientVersion()
    } catch (ignored: Exception) {
        FALLBACK_CLIENT_VERSION
    }

    private fun extractVisitorData(response: JsonObject): String? =
        response.getObject("responseContext")?.getString("visitorData")

    private fun extractUstreamerConfig(response: JsonObject): String? =
        response.getObject("playerConfig")
            ?.getObject("mediaCommonConfig")
            ?.getObject("mediaUstreamerRequestConfig")
            ?.getString("videoPlaybackUstreamerConfig")

    private class StreamingUrlParts(
        val url: String?,
        val signature: String?,
        val signatureParameter: String?,
        val nParameter: String?
    )
}
