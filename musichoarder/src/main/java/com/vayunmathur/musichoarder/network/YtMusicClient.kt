package com.vayunmathur.musichoarder.network

import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.musichoarder.domain.MusicCollection
import com.vayunmathur.musichoarder.domain.SearchPageResult
import com.vayunmathur.musichoarder.domain.SearchScope
import com.vayunmathur.musichoarder.domain.TrackContinuationPage
import com.vayunmathur.musichoarder.domain.YtMusicJsonParser
import com.vayunmathur.musichoarder.domain.YtMusicUrlParser
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException

/**
 * Internal YouTube Music (`WEB_REMIX`) InnerTube client for search, album/playlist/artist
 * browse (with full continuation pagination), and lyrics retrieval.
 */
internal object YtMusicClient {
    private const val YTM_ORIGIN = "https://music.youtube.com"
    private const val YTM_API_BASE = "$YTM_ORIGIN/youtubei/v1/"
    private const val CLIENT_NAME = "WEB_REMIX"
    private const val CLIENT_ID = "67"
    private const val CLIENT_VERSION = "1.20260120.01.00"
    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val READ_TIMEOUT_MS = 20_000L
    private const val MAX_AUTO_CONTINUATION_PAGES = 12

    suspend fun search(
        query: String,
        scope: SearchScope,
        continuationToken: String? = null,
    ): SearchPageResult {
        val url =
            if (!continuationToken.isNullOrBlank()) {
                "${YTM_API_BASE}search?prettyPrint=false&ctoken=$continuationToken&continuation=$continuationToken"
            } else {
                "${YTM_API_BASE}search?prettyPrint=false"
            }
        val body =
            buildJsonObject {
                put("context", webRemixContext())
                if (continuationToken.isNullOrBlank()) {
                    put("query", query)
                    put("params", scope.params)
                } else {
                    put("continuation", continuationToken)
                }
            }.toString()
        val text = postJson(url, body)
        return YtMusicJsonParser.parseSearchResults(text, scope)
    }

    suspend fun browseCollection(
        browseIdOrList: String,
        loadAllPages: Boolean = false,
    ): MusicCollection {
        val normalizedId = YtMusicUrlParser.toBrowseId(browseIdOrList)
        val body =
            buildJsonObject {
                put("context", webRemixContext())
                put("browseId", normalizedId)
            }.toString()
        val text = postJson("${YTM_API_BASE}browse?prettyPrint=false", body)
        val base =
            YtMusicJsonParser.parseBrowseCollection(text, normalizedId)
                ?: throw IOException("Unable to parse collection for $normalizedId")
        if (!loadAllPages || base.continuationToken.isNullOrBlank()) return base

        val allTracks = base.tracks.toMutableList()
        var token = base.continuationToken
        var pages = 0
        while (!token.isNullOrBlank() && pages < MAX_AUTO_CONTINUATION_PAGES) {
            val next = browseContinuation(token, base.artist, base.title)
            if (next.tracks.isEmpty()) break
            allTracks.addAll(next.tracks)
            token = next.nextContinuationToken
            pages++
        }
        return base.copy(tracks = allTracks, continuationToken = token)
    }

    suspend fun browseContinuation(
        continuationToken: String,
        defaultArtist: String = "",
        defaultAlbum: String = "",
    ): TrackContinuationPage {
        val url = "${YTM_API_BASE}browse?prettyPrint=false&ctoken=$continuationToken&continuation=$continuationToken"
        val body =
            buildJsonObject {
                put("context", webRemixContext())
                put("continuation", continuationToken)
            }.toString()
        val text = postJson(url, body)
        return YtMusicJsonParser.parseBrowseContinuation(text, defaultArtist, defaultAlbum)
    }

    suspend fun fetchLyrics(videoId: String): String? {
        val nextBody =
            buildJsonObject {
                put("context", webRemixContext())
                put("videoId", videoId)
                put("isAudioOnly", true)
            }.toString()
        val nextResp =
            runCatching { postJson("${YTM_API_BASE}next?prettyPrint=false", nextBody) }.getOrNull()
                ?: return null
        val lyricsBrowseId = YtMusicJsonParser.parseLyricsBrowseId(nextResp) ?: return null
        val browseBody =
            buildJsonObject {
                put("context", webRemixContext())
                put("browseId", lyricsBrowseId)
            }.toString()
        val browseResp =
            runCatching { postJson("${YTM_API_BASE}browse?prettyPrint=false", browseBody) }.getOrNull()
                ?: return null
        return YtMusicJsonParser.parseLyricsText(browseResp)
    }

    private suspend fun postJson(
        url: String,
        body: String,
    ): String {
        val response =
            NetworkClient.execute(
                url = url,
                method = "POST",
                headers = webRemixHeaders(),
                body = body,
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
                useSystemTrust = false,
            )
        if (!response.isSuccess) {
            throw IOException("YouTube Music HTTP ${response.status} for $url")
        }
        return response.text
    }

    private fun webRemixHeaders(): Map<String, String> =
        mapOf(
            "Content-Type" to "application/json",
            "Accept" to "application/json",
            "Origin" to YTM_ORIGIN,
            "Referer" to "$YTM_ORIGIN/",
            "X-YouTube-Client-Name" to CLIENT_ID,
            "X-YouTube-Client-Version" to CLIENT_VERSION,
            "Cookie" to "SOCS=CAI",
        )

    private fun webRemixContext(): JsonObject =
        buildJsonObject {
            put(
                "client",
                buildJsonObject {
                    put("hl", "en")
                    put("gl", "US")
                    put("clientName", CLIENT_NAME)
                    put("clientVersion", CLIENT_VERSION)
                    put("originalUrl", YTM_ORIGIN)
                    put("platform", "DESKTOP")
                    put("utcOffsetMinutes", 0)
                },
            )
            put(
                "request",
                buildJsonObject {
                    put("internalExperimentFlags", buildJsonArray { })
                    put("useSsl", JsonPrimitive(true))
                },
            )
            put(
                "user",
                buildJsonObject {
                    put("lockedSafetyMode", JsonPrimitive(false))
                },
            )
        }
}
