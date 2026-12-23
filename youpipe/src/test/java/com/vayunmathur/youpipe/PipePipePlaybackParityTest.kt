package com.vayunmathur.youpipe

import android.app.Application
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.collect.ImmutableList
import com.vayunmathur.youpipe.network.TranscriptFetcher
import com.vayunmathur.youpipe.network.sabr.SabrAttestationRetryHandler
import com.vayunmathur.youpipe.network.sabr.SabrNgSessionStore
import com.vayunmathur.youpipe.network.sabr.SabrSlice1ExtraTest
import com.vayunmathur.youpipe.network.sabr.SabrSlice1UmpServerTest
import com.vayunmathur.youpipe.network.sabr.SharedWebViewRuntime
import com.vayunmathur.youpipe.platform.SubtitleMediaSources
import com.vayunmathur.youpipe.platform.areStreamsExpired
import com.vayunmathur.youpipe.ui.AudioStream
import com.vayunmathur.youpipe.ui.SubtitleTrack
import com.vayunmathur.youpipe.ui.VideoStream
import com.vayunmathur.youpipe.ui.applySubtitleSelection
import com.vayunmathur.youpipe.ui.buildSubtitleConfigurations
import com.vayunmathur.youpipe.ui.isRecoverablePlaybackError
import com.vayunmathur.youpipe.ui.shouldInvalidatePoTokenOnError
import com.vayunmathur.youpipe.ui.subtitleTrackId
import java.io.IOException
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.services.youtube.sabrng.SabrInfoReloader
import org.schabi.newpipe.extractor.services.youtube.sabrng.YoutubeSabrInfo
import org.schabi.newpipe.extractor.services.youtube.sabrng.YoutubeSabrRequest
import org.schabi.newpipe.extractor.services.youtube.sabrng.YoutubeSabrSession
import org.schabi.newpipe.extractor.services.youtube.sabrng.exception.SabrAttestationException
import org.schabi.newpipe.extractor.services.youtube.sabrng.exception.SabrReloadException
import org.schabi.newpipe.extractor.services.youtube.sabrng.protocol.SabrProto
import org.schabi.newpipe.extractor.services.youtube.sabrng.protocol.SabrResponseDecoder
import org.schabi.newpipe.extractor.services.youtube.sabrng.protocol.SabrStreamingResponseReader

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PipePipePlaybackParityTest {

    companion object {
        private const val FIXED_NOW_MS = 1_750_000_000_000L
        private const val FIXED_NOW_SEC = FIXED_NOW_MS / 1000L

        private fun reloadPart(token: String): ByteArray {
            val inner = SabrProto.Writer().apply { writeStringIfNotEmpty(1, token) }.toByteArray()
            val outer = SabrProto.Writer().apply { writeMessage(1, inner) }.toByteArray()
            return SabrSlice1UmpServerTest.umpPart(SabrResponseDecoder.RELOAD_PLAYER_RESPONSE, outer)
        }
    }

    // ---- Captions & subtitles ----

    @Test
    fun streamExtractor_resolvesRelativeCaptionUrlsAndFallsBackToWebCaptions() {
        val visionOsJson = """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {"videoId": "dQw4w9WgXcQ", "title": "Test", "lengthSeconds": "10", "author": "A", "channelId": "UC1", "thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/default.jpg", "width": 120, "height": 90}]}},
              "streamingData": {"formats": []}
            }
        """.trimIndent()
        val webMetadataJson = """
            {
              "videoDetails": {"videoId": "dQw4w9WgXcQ", "thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", "width": 480, "height": 360}]}},
              "microformat": {"playerMicroformatRenderer": {"uploadDate": "2024-01-01"}},
              "captions": {
                "playerCaptionsTracklistRenderer": {
                  "captionTracks": [
                    {"languageCode": "en", "vssId": ".en", "baseUrl": "/api/timedtext?v=dQw4w9WgXcQ&fmt=srv3&tlang=de"},
                    {"languageCode": "en", "vssId": "a.en", "baseUrl": "https://www.youtube.com/api/timedtext?v=dQw4w9WgXcQ&kind=asr"}
                  ]
                }
              }
            }
        """.trimIndent()
        val nextJson = """
            {"contents":{"twoColumnWatchNextResults":{"results":{"results":{"contents":[]}}}}}
        """.trimIndent()
        val visitorJson = """{"responseContext": {"visitorData": "Cgt2aXNpdG9y"}}"""
        NewPipe.init(
            object : Downloader() {
                override fun execute(request: Request): Response {
                    val body = when {
                        request.url.contains("visitor_id") -> visitorJson
                        request.url.contains("fields=microformat") -> webMetadataJson
                        request.url.contains("/next") -> nextJson
                        request.url.contains("youtubei.googleapis.com") || request.url.contains("/player") -> visionOsJson
                        request.url.contains("sw.js") -> """{"INNERTUBE_CONTEXT_CLIENT_VERSION":"2.20260120.01.00"}"""
                        else -> """{"responseContext":{"serviceTrackingParams":[]}}"""
                    }
                    return Response(200, "OK", emptyMap(), body, request.url)
                }
            },
        )
        val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        extractor.fetchPage()
        val subs = extractor.getSubtitles(MediaFormat.TTML)
        assertEquals(2, subs.size)
        assertEquals("https://www.youtube.com/api/timedtext?v=dQw4w9WgXcQ&fmt=ttml", subs[0].getContent())
        assertFalse(subs[0].isAutoGenerated())
        assertEquals("https://www.youtube.com/api/timedtext?v=dQw4w9WgXcQ&kind=asr&fmt=ttml", subs[1].getContent())
        assertTrue(subs[1].isAutoGenerated())
    }

    @Test
    fun transcriptFetcher_rewritesTtmlUrlToVtt() {
        assertEquals(
            "https://www.youtube.com/api/timedtext?v=abc&lang=en&fmt=vtt",
            TranscriptFetcher.toVttUrl("https://www.youtube.com/api/timedtext?v=abc&lang=en&fmt=ttml"),
        )
        assertEquals(
            "https://www.youtube.com/api/timedtext?v=abc&fmt=vtt",
            TranscriptFetcher.toVttUrl("https://www.youtube.com/api/timedtext?v=abc"),
        )
    }

    @Test
    fun subtitleMediaSources_preservesTracksMergesWithoutDuplicationAndDeduplicatesTtml() {
        val tracks = listOf(
            SubtitleTrack("https://www.youtube.com/api/timedtext?v=1&fmt=ttml", "en", "English", false, MimeTypes.APPLICATION_TTML),
            SubtitleTrack("https://www.youtube.com/api/timedtext?v=1&kind=asr&fmt=ttml", "en", "English (auto)", true, MimeTypes.APPLICATION_TTML),
        )
        val configs = buildSubtitleConfigurations(tracks)
        assertEquals(2, configs.size)
        assertEquals(subtitleTrackId(tracks[0]), configs[0].id)
        assertEquals("English", configs[0].label)
        assertEquals(C.ROLE_FLAG_CAPTION, configs[0].roleFlags)
        assertEquals(subtitleTrackId(tracks[1]), configs[1].id)
        assertEquals(C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND, configs[1].roleFlags)

        val item = MediaItem.Builder()
            .setUri("sabr://vid1?v=137")
            .setSubtitleConfigurations(configs)
            .build()
        val failingFactory = DataSource.Factory {
            object : DataSource {
                override fun addTransferListener(transferListener: TransferListener) = Unit
                override fun open(dataSpec: DataSpec): Long = throw IOException("simulated 429")
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = C.RESULT_END_OF_INPUT
                override fun getUri(): Uri? = null
                override fun close() = Unit
            }
        }
        val subtitleSources = SubtitleMediaSources.buildSubtitleSources(item, failingFactory)
        assertEquals(2, subtitleSources.size)
        val stripped = SubtitleMediaSources.stripSubtitleConfigurations(item)
        assertTrue(stripped.localConfiguration?.subtitleConfigurations.isNullOrEmpty())
        val merged = SubtitleMediaSources.mergeWithSubtitles(SilenceMediaSource(5_000_000L), subtitleSources)
        assertTrue(merged is MergingMediaSource)

        val duplicatedTtml = """
            <tt><body><div>
            <p begin="00:00:01.000" end="00:00:03.000">Hello world</p>
            <p begin="00:00:01.000" end="00:00:03.000">Hello   world</p>
            <p begin="00:00:03.000" end="00:00:05.000">Second line</p>
            </div></body></tt>
        """.trimIndent()
        val deduped = SubtitleMediaSources.deduplicateTtml(duplicatedTtml)
        assertEquals(1, Regex("Hello").findAll(deduped).count())
        assertEquals(1, Regex("Second line").findAll(deduped).count())
    }

    @Test
    fun applySubtitleSelection_setsExactOverrideAndClearsWhenDisabled() {
        val manual = SubtitleTrack("https://example.com/1", "en", "English", false, MimeTypes.APPLICATION_TTML)
        val auto = SubtitleTrack("https://example.com/2", "en", "English (auto)", true, MimeTypes.APPLICATION_TTML)
        val g0 = TrackGroup(
            Format.Builder().setId(subtitleTrackId(manual)).setSampleMimeType(MimeTypes.APPLICATION_TTML)
                .setLanguage("en").setLabel("English").setRoleFlags(C.ROLE_FLAG_CAPTION).build(),
        )
        val g1 = TrackGroup(
            Format.Builder().setId(subtitleTrackId(auto)).setSampleMimeType(MimeTypes.APPLICATION_TTML)
                .setLanguage("en").setLabel("English (auto)").setRoleFlags(C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND).build(),
        )
        val tracks = Tracks(
            ImmutableList.of(
                Tracks.Group(g0, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false)),
                Tracks.Group(g1, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false)),
            ),
        )
        var params = TrackSelectionParameters.DEFAULT
        val fakePlayer = object : androidx.media3.common.SimpleBasePlayer(android.os.Looper.getMainLooper()) {
            override fun getState(): State = State.Builder()
                .setAvailableCommands(
                    androidx.media3.common.Player.Commands.Builder()
                        .add(androidx.media3.common.Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)
                        .add(androidx.media3.common.Player.COMMAND_GET_TRACKS)
                        .build(),
                )
                .setPlaylist(
                    listOf(MediaItemData.Builder("vid1").setTracks(tracks).build()),
                )
                .setTrackSelectionParameters(params)
                .build()

            override fun handleSetTrackSelectionParameters(
                trackSelectionParameters: TrackSelectionParameters,
            ): com.google.common.util.concurrent.ListenableFuture<*> {
                params = trackSelectionParameters
                return com.google.common.util.concurrent.Futures.immediateVoidFuture()
            }
        }
        applySubtitleSelection(fakePlayer, auto)
        assertFalse(params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT))
        assertTrue(params.overrides.containsKey(g1))
        assertFalse(params.overrides.containsKey(g0))

        applySubtitleSelection(fakePlayer, null)
        assertTrue(params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT))
        assertTrue(params.overrides.isEmpty())
    }

    // ---- SABR reload, 403/410 recovery, resetProtocolState & host rotation ----

    @Test
    fun sabrSession_decodesReloadTokenAndHotSwapsOnReloadPlayerResponse() {
        val decoded = SabrResponseDecoder.decode(reloadPart("reload-tok-42"))
        assertTrue(decoded.isReloadRequested())
        assertEquals("reload-tok-42", decoded.getReloadToken())

        val audio = SabrSlice1ExtraTest.format(140, "audio/mp4")
        val initialInfo = YoutubeSabrInfo(
            "vidReload", "cpn1", "1.0", null, "https://old.googlevideo.com/videoplayback", "AAAA",
            listOf(audio), byteArrayOf(1, 2),
        )
        val freshInfo = YoutubeSabrInfo(
            "vidReload", "cpn2", "1.0", null, "https://fresh.googlevideo.com/videoplayback", "BBBB",
            listOf(audio), byteArrayOf(3, 4),
        )
        val seenUrls = mutableListOf<String>()
        var reloadTokenSeen: String? = null
        val mediaBytes = byteArrayOf(10, 20, 30, 40)
        NewPipe.init(
            object : Downloader() {
                override fun execute(request: Request): Response {
                    seenUrls += request.url
                    val body = if (request.url.contains("old.googlevideo.com")) {
                        reloadPart("reload-tok-42")
                    } else {
                        SabrSlice1UmpServerTest.segmentParts(1, 140, init = false, seq = 1, media = mediaBytes)
                    }
                    return Response(
                        200, "OK", mapOf("Content-Type" to listOf("application/vnd.yt-ump")),
                        String(body, Charsets.ISO_8859_1), request.url,
                    )
                }
            },
        )
        val session = YoutubeSabrSession(initialInfo, null)
        session.setPoToken(byteArrayOf(1, 2))
        session.setInfoReloader(
            SabrInfoReloader { vid, tok ->
                assertEquals("vidReload", vid)
                reloadTokenSeen = tok
                freshInfo
            },
        )
        val req = YoutubeSabrRequest.preparation(0, listOf(audio))
        val received = mutableListOf<ByteArray>()
        val first = session.requestOnce(req, SabrStreamingResponseReader.SegmentConsumer { received += it.getData() })
        assertEquals(0, first.getSegmentCount())
        assertEquals("reload-tok-42", reloadTokenSeen)

        val second = session.requestOnce(req, SabrStreamingResponseReader.SegmentConsumer { received += it.getData() })
        assertEquals(1, second.getSegmentCount())
        assertEquals(1, received.size)
        assertTrue(received[0].contentEquals(mediaBytes))
        assertTrue(seenUrls[0].contains("old.googlevideo.com"))
        assertTrue(seenUrls[1].contains("fresh.googlevideo.com"))
    }

    @Test
    fun sabrSession_reloadsInPlaceOnHttp403ExpiredUrlAndThrowsReloadExceptionWithoutReloader() {
        val audio = SabrSlice1ExtraTest.format(140, "audio/mp4")
        val expiredInfo = YoutubeSabrInfo(
            "vid403", "cpn1", "1.0", null, "https://expired.googlevideo.com/videoplayback", "AAAA",
            listOf(audio), null,
        )
        val freshInfo = YoutubeSabrInfo(
            "vid403", "cpn2", "1.0", null, "https://fresh403.googlevideo.com/videoplayback", "BBBB",
            listOf(audio), byteArrayOf(7, 8),
        )
        NewPipe.init(
            object : Downloader() {
                override fun execute(request: Request): Response {
                    if (request.url.contains("expired.googlevideo.com")) {
                        return Response(
                            403, "Forbidden", mapOf("Content-Type" to listOf("text/plain")),
                            "expired", request.url,
                        )
                    }
                    val seg = SabrSlice1UmpServerTest.segmentParts(1, 140, init = false, seq = 1, media = byteArrayOf(9))
                    return Response(
                        200, "OK", mapOf("Content-Type" to listOf("application/vnd.yt-ump")),
                        String(seg, Charsets.ISO_8859_1), request.url,
                    )
                }
            },
        )
        val session = YoutubeSabrSession(expiredInfo, null)
        var reloaded = false
        session.setInfoReloader(SabrInfoReloader { _, _ -> reloaded = true; freshInfo })
        val req = YoutubeSabrRequest.preparation(0, listOf(audio))
        // First request hits 403 -> triggers reload and returns 0 segments (retryable).
        val r1 = session.requestOnce(req, SabrStreamingResponseReader.SegmentConsumer { })
        assertTrue(reloaded)
        assertEquals(0, r1.getSegmentCount())
        // Next request hits the fresh URL and delivers media.
        val r2 = session.requestOnce(req, SabrStreamingResponseReader.SegmentConsumer { })
        assertEquals(1, r2.getSegmentCount())

        // Without reloader, RELOAD_PLAYER_RESPONSE throws SabrReloadException with the token.
        NewPipe.init(SabrSlice1UmpServerTest.umpDownloader { reloadPart("tok-missing-reloader") })
        val noReloaderSession = YoutubeSabrSession(expiredInfo, null)
        val err = assertFailsWith<SabrReloadException> {
            noReloaderSession.requestOnce(req, SabrStreamingResponseReader.SegmentConsumer { })
        }
        assertEquals("tok-missing-reloader", err.reloadToken)
    }

    @Test
    fun sabrSession_rotatesMnHostCandidatesOnUnknownHostAndResetsProtocolStateOnAttestationRetry() {
        val url = "https://rr2---sn-node1.googlevideo.com/videoplayback?mvi=2&mn=sn-node1,sn-node2&expire=9999999999"
        val candidates = YoutubeSabrSession.buildHostCandidates(url)
        assertEquals(2, candidates.size)
        assertTrue(candidates[0].contains("rr2---sn-node1.googlevideo.com"))
        assertTrue(candidates[1].contains("rr2---sn-node2.googlevideo.com"))

        val audio = SabrSlice1ExtraTest.format(140, "audio/mp4")
        val info = YoutubeSabrInfo("vidHost", "cpn", "1.0", null, url, "AAAA", listOf(audio), null)
        val triedHosts = mutableListOf<String>()
        NewPipe.init(
            object : Downloader() {
                override fun execute(request: Request): Response {
                    triedHosts += request.url
                    if (request.url.startsWith("https://rr2---sn-node1.")) {
                        throw UnknownHostException("dns failed for sn-node1")
                    }
                    // Also return a SABR_REDIRECT (part 43) + playback cookie (part 35 field 7).
                    val cookie = SabrProto.Writer().apply { writeBytes(7, byteArrayOf(5, 6)) }.toByteArray()
                    val redirect = SabrProto.Writer()
                        .apply { writeStringIfNotEmpty(1, "https://rr3---sn-other.googlevideo.com/videoplayback") }
                        .toByteArray()
                    val body = SabrSlice1UmpServerTest.umpPart(35, cookie) +
                        SabrSlice1UmpServerTest.umpPart(43, redirect) +
                        SabrSlice1UmpServerTest.segmentParts(1, 140, init = false, seq = 1, media = byteArrayOf(1))
                    return Response(
                        200, "OK", mapOf("Content-Type" to listOf("application/vnd.yt-ump")),
                        String(body, Charsets.ISO_8859_1), request.url,
                    )
                }
            },
        )
        val session = YoutubeSabrSession(info, null)
        val res = session.requestOnce(
            YoutubeSabrRequest.preparation(0, listOf(audio)),
            SabrStreamingResponseReader.SegmentConsumer { },
        )
        assertEquals(1, res.getSegmentCount())
        assertEquals(2, triedHosts.size)
        assertTrue(triedHosts[1].contains("rr2---sn-node2.googlevideo.com"))

        // Attestation retry handler must reset protocol state (dropping redirected URL + cookie).
        val handler = SabrAttestationRetryHandler("vidHost") { byteArrayOf(9, 8, 7) }
        handler.prepareRetry(session, SabrAttestationException("rejected"))
        assertEquals(url, session.getCurrentStreamingUrl())
    }

    // ---- Session store expiry, stream expiry, WebView UA & playback error classification ----

    @Test
    fun sabrSessionStore_evictsExpiredUrlAndFallbackTtlEntries() {
        val expiredUrl = "https://rr1---sn-a.googlevideo.com/videoplayback?expire=${FIXED_NOW_SEC + 60}"
        val freshUrl = "https://rr1---sn-a.googlevideo.com/videoplayback?expire=${FIXED_NOW_SEC + 3600}"
        val expiredInfo = YoutubeSabrInfo("vidExp1", "cpn", "1.0", null, expiredUrl, null, emptyList(), null)
        val freshInfo = YoutubeSabrInfo("vidFresh1", "cpn", "1.0", null, freshUrl, null, emptyList(), null)
        val noExpireInfo = YoutubeSabrInfo("vidNoExp1", "cpn", "1.0", null, "https://example.com/sabr", null, emptyList(), null)

        SabrNgSessionStore.putExtractorInfo("vidExp1", expiredInfo, FIXED_NOW_MS)
        SabrNgSessionStore.putExtractorInfo("vidFresh1", freshInfo, FIXED_NOW_MS)
        SabrNgSessionStore.putExtractorInfo("vidNoExp1", noExpireInfo, FIXED_NOW_MS)

        // Within 5-minute safety margin -> evicted.
        assertNull(SabrNgSessionStore.getExtractorInfo("vidExp1", FIXED_NOW_MS))
        assertNotNull(SabrNgSessionStore.getExtractorInfo("vidFresh1", FIXED_NOW_MS))
        // Past 4-hour fallback TTL -> evicted.
        assertNotNull(SabrNgSessionStore.getExtractorInfo("vidNoExp1", FIXED_NOW_MS + 60_000L))
        assertNull(
            SabrNgSessionStore.getExtractorInfo(
                "vidNoExp1",
                FIXED_NOW_MS + SabrNgSessionStore.FALLBACK_TTL_MS + 1L,
            ),
        )
        SabrNgSessionStore.evict("vidFresh1")
    }

    @Test
    fun areStreamsExpired_checksExpireParamFallbackTtlAndNeverExpiresLocalDownloads() {
        val freshHttp = listOf(
            VideoStream("https://rr1.googlevideo.com/videoplayback?expire=${FIXED_NOW_SEC + 3600}", 1920, 1080, 1000, 30, "1080p", "vp9", 0),
        )
        val expiredHttp = listOf(
            VideoStream("https://rr1.googlevideo.com/videoplayback?expire=${FIXED_NOW_SEC + 60}", 1920, 1080, 1000, 30, "1080p", "vp9", 0),
        )
        val sabrStream = listOf(VideoStream("sabr://abc?v=137", 1920, 1080, 1000, 30, "1080p", "vp9", 0))
        val sabrAudio = listOf(AudioStream("sabr://abc?a=251", 128000, "en", "opus", 0))
        val localDownload = listOf(VideoStream("/data/user/0/app/files/video.mp4", 1920, 1080, 0, 30, "Downloaded", "avc", 0))

        assertFalse(areStreamsExpired(freshHttp, emptyList(), FIXED_NOW_MS, FIXED_NOW_MS))
        assertTrue(areStreamsExpired(expiredHttp, emptyList(), FIXED_NOW_MS, FIXED_NOW_MS))
        assertFalse(areStreamsExpired(sabrStream, sabrAudio, FIXED_NOW_MS, FIXED_NOW_MS + 60_000L))
        assertTrue(areStreamsExpired(sabrStream, sabrAudio, FIXED_NOW_MS, FIXED_NOW_MS + 5L * 3600_000L))
        assertFalse(areStreamsExpired(localDownload, emptyList(), 1L, FIXED_NOW_MS + 99L * 3600_000L))
    }

    @Test
    fun webViewRuntime_normalizesUserAgentAndErrorClassificationMatchesPipePipe() {
        val tvUa = "Mozilla/5.0 (Linux; Android 11; Chromecast; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Safari/537.36"
        val normalizedTv = SharedWebViewRuntime.normalizeUserAgent(tvUa)
        assertFalse(normalizedTv.contains("; wv"))
        assertTrue(normalizedTv.contains(" Mobile Safari/537.36"))

        val phoneUa = "Mozilla/5.0 (Linux; Android 15; Pixel 9; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36"
        val normalizedPhone = SharedWebViewRuntime.normalizeUserAgent(phoneUa)
        assertFalse(normalizedPhone.contains("; wv"))
        assertEquals(1, Regex("Mobile").findAll(normalizedPhone).count())

        val badHttp = PlaybackException("403", null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        assertTrue(isRecoverablePlaybackError(badHttp))
        assertTrue(shouldInvalidatePoTokenOnError(badHttp))

        val codecFail = PlaybackException("codec", null, PlaybackException.ERROR_CODE_DECODING_FAILED)
        assertFalse(isRecoverablePlaybackError(codecFail))
        assertFalse(shouldInvalidatePoTokenOnError(codecFail))
    }
}
