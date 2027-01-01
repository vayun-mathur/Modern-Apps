package com.vayunmathur.musichoarder.network

import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.musichoarder.domain.AudioFormat
import com.vayunmathur.musichoarder.domain.CachedPlayerSolver
import com.vayunmathur.musichoarder.domain.JsCipherSolver
import com.vayunmathur.musichoarder.domain.ResolvedAudioStream
import com.vayunmathur.musichoarder.domain.YtMusicJsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException

/**
 * Fast InnerTube `player` audio stream resolver ordered to avoid JS-cipher latency:
 * 1. `ANDROID_VR` — pre-signed, unthrottled direct URLs (~150 ms, zero `base.js`)
 * 2. `IOS` — pre-signed direct URLs
 * 3. `TVHTML5` — embedded fallback
 * 4. `WEB` — last-resort fallback using an in-memory cached `base.js` [CachedPlayerSolver]
 *    shared across the entire bulk queue so `base.js` is never re-fetched per track.
 */
internal object YtAudioResolver {
    private const val PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val EMBED_BASE = "https://www.youtube.com/embed/"
    private const val YT_ORIGIN = "https://www.youtube.com"
    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val READ_TIMEOUT_MS = 15_000L

    private const val VR_CLIENT_NAME = "ANDROID_VR"
    private const val VR_CLIENT_ID = "28"
    private const val VR_CLIENT_VERSION = "1.61.48"
    private const val VR_USER_AGENT =
        "com.google.android.apps.youtube.vr.oculus/1.61.48 " +
            "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"

    private const val IOS_CLIENT_NAME = "IOS"
    private const val IOS_CLIENT_ID = "5"
    private const val IOS_CLIENT_VERSION = "20.10.4"
    private const val IOS_USER_AGENT =
        "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

    private const val TV_CLIENT_NAME = "TVHTML5"
    private const val TV_CLIENT_ID = "7"
    private const val TV_CLIENT_VERSION = "7.20260120.01.00"

    private const val WEB_CLIENT_NAME = "WEB"
    private const val WEB_CLIENT_ID = "1"
    private const val WEB_CLIENT_VERSION = "2.20260120.01.00"

    private val BASE_JS_URL_REGEX = Regex(""""jsUrl"\s*:\s*"([^"]+base\.js[^"]*)" """)
    private val BASE_JS_PATH_REGEX = Regex("""(/s/player/[A-Za-z0-9_-]+/[^"'\s]+base\.js)""")

    private val solverMutex = Mutex()

    @Volatile
    private var cachedSolver: CachedPlayerSolver? = null

    suspend fun resolveAudioStream(
        videoId: String,
        preferredFormat: AudioFormat,
    ): ResolvedAudioStream {
        tryAndroidVr(videoId, preferredFormat)?.let { return it }
        tryIos(videoId, preferredFormat)?.let { return it }
        tryTvHtml5(videoId, preferredFormat)?.let { return it }
        tryWebWithCachedSolver(videoId, preferredFormat)?.let { return it }
        throw IOException("No playable audio stream found for $videoId")
    }

    private suspend fun tryAndroidVr(
        videoId: String,
        preferredFormat: AudioFormat,
    ): ResolvedAudioStream? {
        val body =
            buildPlayerBody(
                videoId = videoId,
                client =
                    buildJsonObject {
                        put("hl", "en")
                        put("gl", "US")
                        put("clientName", VR_CLIENT_NAME)
                        put("clientVersion", VR_CLIENT_VERSION)
                        put("deviceMake", "Oculus")
                        put("deviceModel", "Quest 3")
                        put("osName", "Android")
                        put("osVersion", "12L")
                        put("androidSdkVersion", 32)
                    },
            )
        val headers =
            mapOf(
                "Content-Type" to "application/json",
                "User-Agent" to VR_USER_AGENT,
                "X-YouTube-Client-Name" to VR_CLIENT_ID,
                "X-YouTube-Client-Version" to VR_CLIENT_VERSION,
                "Cookie" to "SOCS=CAI",
            )
        return executePlayerRequest(body, headers, preferredFormat, solver = null, clientLabel = VR_CLIENT_NAME)
    }

    private suspend fun tryIos(
        videoId: String,
        preferredFormat: AudioFormat,
    ): ResolvedAudioStream? {
        val body =
            buildPlayerBody(
                videoId = videoId,
                client =
                    buildJsonObject {
                        put("hl", "en")
                        put("gl", "US")
                        put("clientName", IOS_CLIENT_NAME)
                        put("clientVersion", IOS_CLIENT_VERSION)
                        put("deviceMake", "Apple")
                        put("deviceModel", "iPhone16,2")
                        put("osName", "iPhone")
                        put("osVersion", "18.3.2.22D82")
                    },
            )
        val headers =
            mapOf(
                "Content-Type" to "application/json",
                "User-Agent" to IOS_USER_AGENT,
                "X-YouTube-Client-Name" to IOS_CLIENT_ID,
                "X-YouTube-Client-Version" to IOS_CLIENT_VERSION,
                "Cookie" to "SOCS=CAI",
            )
        return executePlayerRequest(body, headers, preferredFormat, solver = null, clientLabel = IOS_CLIENT_NAME)
    }

    private suspend fun tryTvHtml5(
        videoId: String,
        preferredFormat: AudioFormat,
    ): ResolvedAudioStream? {
        val body =
            buildPlayerBody(
                videoId = videoId,
                client =
                    buildJsonObject {
                        put("hl", "en")
                        put("gl", "US")
                        put("clientName", TV_CLIENT_NAME)
                        put("clientVersion", TV_CLIENT_VERSION)
                    },
            )
        val headers =
            mapOf(
                "Content-Type" to "application/json",
                "Origin" to YT_ORIGIN,
                "Referer" to "$YT_ORIGIN/tv",
                "X-YouTube-Client-Name" to TV_CLIENT_ID,
                "X-YouTube-Client-Version" to TV_CLIENT_VERSION,
                "Cookie" to "SOCS=CAI",
            )
        return executePlayerRequest(body, headers, preferredFormat, solver = null, clientLabel = TV_CLIENT_NAME)
    }

    private suspend fun tryWebWithCachedSolver(
        videoId: String,
        preferredFormat: AudioFormat,
    ): ResolvedAudioStream? {
        val solver = getOrLoadWebSolver(videoId)
        val body =
            buildPlayerBody(
                videoId = videoId,
                client =
                    buildJsonObject {
                        put("hl", "en")
                        put("gl", "US")
                        put("clientName", WEB_CLIENT_NAME)
                        put("clientVersion", WEB_CLIENT_VERSION)
                        put("platform", "DESKTOP")
                        put("originalUrl", YT_ORIGIN)
                    },
                signatureTimestamp = solver?.signatureTimestamp,
            )
        val headers =
            mapOf(
                "Content-Type" to "application/json",
                "Origin" to YT_ORIGIN,
                "Referer" to "$YT_ORIGIN/",
                "X-YouTube-Client-Name" to WEB_CLIENT_ID,
                "X-YouTube-Client-Version" to WEB_CLIENT_VERSION,
                "Cookie" to "SOCS=CAI",
            )
        return executePlayerRequest(body, headers, preferredFormat, solver = solver, clientLabel = WEB_CLIENT_NAME)
    }

    private suspend fun getOrLoadWebSolver(videoId: String): CachedPlayerSolver? {
        cachedSolver?.let { return it }
        return solverMutex.withLock {
            cachedSolver?.let { return@withLock it }
            val loaded = fetchAndParseBaseJs(videoId)
            if (loaded != null) cachedSolver = loaded
            loaded
        }
    }

    private suspend fun fetchAndParseBaseJs(videoId: String): CachedPlayerSolver? {
        val embedResp =
            runCatching {
                NetworkClient.execute(
                    url = "$EMBED_BASE$videoId",
                    headers = mapOf("Cookie" to "SOCS=CAI"),
                    connectTimeoutMs = CONNECT_TIMEOUT_MS,
                    readTimeoutMs = READ_TIMEOUT_MS,
                    useSystemTrust = false,
                )
            }.getOrNull() ?: return null
        if (!embedResp.isSuccess) return null
        val html = embedResp.text
        val relPath =
            BASE_JS_PATH_REGEX.find(html)?.groupValues?.get(1)
                ?: BASE_JS_URL_REGEX
                    .find(html)
                    ?.groupValues
                    ?.get(1)
                    ?.trim()
                ?: return null
        val fullUrl = if (relPath.startsWith("http")) relPath else "$YT_ORIGIN$relPath"
        val jsResp =
            runCatching {
                NetworkClient.execute(
                    url = fullUrl,
                    connectTimeoutMs = CONNECT_TIMEOUT_MS,
                    readTimeoutMs = READ_TIMEOUT_MS,
                    useSystemTrust = false,
                )
            }.getOrNull() ?: return null
        if (!jsResp.isSuccess) return null
        val playerId = JsCipherSolver.extractPlayerId(fullUrl)
        return JsCipherSolver.parseBaseJs(playerId, jsResp.text)
    }

    private suspend fun executePlayerRequest(
        body: String,
        headers: Map<String, String>,
        preferredFormat: AudioFormat,
        solver: CachedPlayerSolver?,
        clientLabel: String,
    ): ResolvedAudioStream? =
        try {
            val resp =
                NetworkClient.execute(
                    url = PLAYER_URL,
                    method = "POST",
                    headers = headers,
                    body = body,
                    connectTimeoutMs = CONNECT_TIMEOUT_MS,
                    readTimeoutMs = READ_TIMEOUT_MS,
                    useSystemTrust = false,
                )
            if (!resp.isSuccess) {
                null
            } else {
                YtMusicJsonParser.parsePlayerResponse(resp.text, preferredFormat, solver, clientLabel)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        }

    private fun buildPlayerBody(
        videoId: String,
        client: JsonObject,
        signatureTimestamp: Int? = null,
    ): String =
        buildJsonObject {
            put(
                "context",
                buildJsonObject {
                    put("client", client)
                    put(
                        "user",
                        buildJsonObject {
                            put("lockedSafetyMode", JsonPrimitive(false))
                        },
                    )
                },
            )
            put("videoId", videoId)
            put("contentCheckOk", JsonPrimitive(true))
            put("racyCheckOk", JsonPrimitive(true))
            if (signatureTimestamp != null) {
                put(
                    "playbackContext",
                    buildJsonObject {
                        put(
                            "contentPlaybackContext",
                            buildJsonObject {
                                put("html5Preference", "HTML5_PREF_WANTS")
                                put("signatureTimestamp", signatureTimestamp)
                            },
                        )
                    },
                )
            }
        }.toString()
}
