package org.schabi.newpipe.extractor.services.youtube

import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ParsingException
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class YoutubePlayerDecoderLocalTest {

    @Test
    fun playerManager_extractsSignatureTimestampFromIframeApiAndBaseJsDirectly() {
        YoutubeApiDecoder.setLocalDecoder(null)
        YoutubeJavaScriptPlayerManager.clearAllCaches()
        val requestedUrls = mutableListOf<String>()
        try {
            NewPipe.init(object : Downloader() {
                override fun execute(request: Request): Response {
                    requestedUrls.add(request.url)
                    assertTrue(
                        request.url.startsWith("https://www.youtube.com/"),
                        "Must only contact youtube.com directly, got: ${request.url}",
                    )
                    return when {
                        request.url == "https://www.youtube.com/iframe_api" -> Response(
                            200,
                            "OK",
                            emptyMap(),
                            """var s = 'https:\/\/www.youtube.com\/s\/player\/bed7a914\/www-widgetapi.vflset\/www-widgetapi.js';""",
                            request.url,
                        )
                        request.url == "https://www.youtube.com/s/player/bed7a914/player_ias.vflset/en_US/base.js" -> Response(
                            200,
                            "OK",
                            emptyMap(),
                            "var _yt_player={};var cfg={signatureTimestamp:20662};",
                            request.url,
                        )
                        else -> Response(404, "Not Found", emptyMap(), "", request.url)
                    }
                }
            })

            val sts = YoutubeJavaScriptPlayerManager.getSignatureTimestamp("dQw4w9WgXcQ")
            assertEquals(20662, sts)
            assertEquals(
                listOf(
                    "https://www.youtube.com/iframe_api",
                    "https://www.youtube.com/s/player/bed7a914/player_ias.vflset/en_US/base.js",
                ),
                requestedUrls,
            )

            // Cached hit issues zero extra network calls.
            assertEquals(20662, YoutubeJavaScriptPlayerManager.getSignatureTimestamp("dQw4w9WgXcQ"))
            assertEquals(2, requestedUrls.size)
        } finally {
            YoutubeApiDecoder.setLocalDecoder(null)
            YoutubeJavaScriptPlayerManager.clearAllCaches()
        }
    }

    @Test
    fun playerManager_fallsBackToEmbedHtmlWhenIframeApiFails() {
        YoutubeApiDecoder.setLocalDecoder(null)
        YoutubeJavaScriptPlayerManager.clearAllCaches()
        val requestedUrls = mutableListOf<String>()
        try {
            NewPipe.init(object : Downloader() {
                override fun execute(request: Request): Response {
                    requestedUrls.add(request.url)
                    return when {
                        request.url == "https://www.youtube.com/iframe_api" ->
                            throw IOException("iframe_api unreachable")
                        request.url.startsWith("https://www.youtube.com/embed/") -> Response(
                            200,
                            "OK",
                            emptyMap(),
                            """<html><script>ytcfg.set({"jsUrl":"\/s\/player\/ab12cd34\/player_ias.vflset\/en_US\/base.js"});</script></html>""",
                            request.url,
                        )
                        request.url == "https://www.youtube.com/s/player/ab12cd34/player_ias.vflset/en_US/base.js" -> Response(
                            200,
                            "OK",
                            emptyMap(),
                            "var _yt_player={};var x={signatureTimestamp:21450};",
                            request.url,
                        )
                        else -> Response(404, "Not Found", emptyMap(), "", request.url)
                    }
                }
            })

            val sts = YoutubeJavaScriptPlayerManager.getSignatureTimestamp("dQw4w9WgXcQ")
            assertEquals(21450, sts)
            assertEquals(3, requestedUrls.size)
        } finally {
            YoutubeApiDecoder.setLocalDecoder(null)
            YoutubeJavaScriptPlayerManager.clearAllCaches()
        }
    }

    @Test
    fun apiDecoder_cachesBatchResultsAndKeepsLocalDecoderAfterTransientFailure() {
        YoutubeJavaScriptPlayerManager.clearAllCaches()
        val calls = AtomicInteger(0)
        var shouldFail = true
        val decoder = object : YoutubeJavaScriptDecoder {
            override fun getPlayerData(videoId: String) =
                YoutubeJavaScriptDecoder.PlayerData("pl123456", 20662)

            override fun decodeBatch(
                playerId: String,
                signatures: List<String>?,
                throttlingParameters: List<String>?,
            ): YoutubeApiDecoder.BatchDecodeResult {
                calls.incrementAndGet()
                if (shouldFail) {
                    throw ParsingException("transient network failure")
                }
                return YoutubeApiDecoder.BatchDecodeResult(
                    signatures = signatures.orEmpty().associateWith { "sig_$it" },
                    nParameters = throttlingParameters.orEmpty().associateWith { "n_$it" },
                )
            }
        }
        YoutubeApiDecoder.setLocalDecoder(decoder)
        try {
            // Transient failure throws but does NOT unregister localDecoder.
            assertFailsWith<ParsingException> {
                YoutubeApiDecoder.decodeBatch("pl123456", listOf("s1"), listOf("n1"))
            }
            assertNotNull(YoutubeApiDecoder.getLocalDecoder())

            // Recovery succeeds and populates DECODE_CACHE.
            shouldFail = false
            val first = YoutubeApiDecoder.decodeBatch("pl123456", listOf("s1"), listOf("n1"))
            assertEquals("sig_s1", first.signatures["s1"])
            assertEquals("n_n1", first.nParameters["n1"])
            assertEquals(2, calls.get())

            // Second identical call is served completely from cache without invoking decoder again.
            val second = YoutubeApiDecoder.decodeBatch("pl123456", listOf("s1"), listOf("n1"))
            assertEquals("sig_s1", second.signatures["s1"])
            assertEquals("n_n1", second.nParameters["n1"])
            assertEquals(2, calls.get())
        } finally {
            YoutubeApiDecoder.setLocalDecoder(null)
            YoutubeJavaScriptPlayerManager.clearAllCaches()
        }
    }

    @Test
    fun apiDecoder_withoutLocalDecoderThrowsWithoutRemoteCall() {
        YoutubeApiDecoder.setLocalDecoder(null)
        YoutubeJavaScriptPlayerManager.clearAllCaches()
        val networkCalls = AtomicInteger(0)
        try {
            NewPipe.init(object : Downloader() {
                override fun execute(request: Request): Response {
                    networkCalls.incrementAndGet()
                    return Response(500, "Error", emptyMap(), "", request.url)
                }
            })
            assertFailsWith<ParsingException> {
                YoutubeApiDecoder.decodeSignature("pl123456", "abc")
            }
            assertEquals(0, networkCalls.get())
        } finally {
            YoutubeJavaScriptPlayerManager.clearAllCaches()
        }
    }
}
