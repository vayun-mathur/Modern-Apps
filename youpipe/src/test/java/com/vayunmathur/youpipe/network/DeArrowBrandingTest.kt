package com.vayunmathur.youpipe.network

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import java.net.InetSocketAddress
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DeArrowBrandingTest {
    @Test
    fun shard200MissingVideoIdReturnsNullWithZeroSecondRequest() =
        runTest {
            val videoIdString = "dQw4w9WgXcQ"
            val videoId = encodeVideoID(videoIdString)
            val expectedPath = "/sb/v1/branding/${deArrowShardPrefix(videoIdString)}.json"
            val requests = Collections.synchronizedList(mutableListOf<String>())
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                requests += exchange.requestURI.rawPath
                val body = """{"otherVideoId":{"thumbnails":[],"randomTime":0.0}}""".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            val prevStatic = DEARROW_STATIC
            DEARROW_STATIC = "http://127.0.0.1:${server.address.port}/sb/v1"
            try {
                assertNull(getDeArrowBranding(videoId))
                assertEquals(listOf(expectedPath), requests.toList())
            } finally {
                DEARROW_STATIC = prevStatic
                server.stop(0)
            }
        }

    @Test
    fun shard200MatchingVideoIdReturnsBrandingWithSingleRequest() =
        runTest {
            val videoIdString = "dQw4w9WgXcQ"
            val videoId = encodeVideoID(videoIdString)
            val expectedPath = "/sb/v1/branding/${deArrowShardPrefix(videoIdString)}.json"
            val requests = Collections.synchronizedList(mutableListOf<String>())
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                requests += exchange.requestURI.rawPath
                val thumb = """{"timestamp":42.5,"original":false,"votes":3,"locked":false,"UUID":"u1"}"""
                val body =
                    """{"$videoIdString":{"thumbnails":[$thumb],"randomTime":10.0,"videoDuration":212.0}}"""
                        .toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            val prevStatic = DEARROW_STATIC
            DEARROW_STATIC = "http://127.0.0.1:${server.address.port}/sb/v1"
            try {
                val branding = assertNotNull(getDeArrowBranding(videoId))
                assertEquals(1, branding.thumbnails.size)
                assertEquals(42.5, branding.thumbnails.single().timestamp)
                assertEquals(
                    "$DEARROW_THUMB_MIRROR?videoID=$videoIdString&time=42.5",
                    branding.trustedThumbnailUrl(videoId),
                )
                assertEquals(listOf(expectedPath), requests.toList())
            } finally {
                DEARROW_STATIC = prevStatic
                server.stop(0)
            }
        }

    @Test
    fun shard404ReturnsNullWithSingleRequest() =
        runTest {
            val videoIdString = "dQw4w9WgXcQ"
            val videoId = encodeVideoID(videoIdString)
            val expectedPath = "/sb/v1/branding/${deArrowShardPrefix(videoIdString)}.json"
            val requests = Collections.synchronizedList(mutableListOf<String>())
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                requests += exchange.requestURI.rawPath
                val body = "not found".toByteArray()
                exchange.sendResponseHeaders(404, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            val prevStatic = DEARROW_STATIC
            DEARROW_STATIC = "http://127.0.0.1:${server.address.port}/sb/v1"
            try {
                assertNull(getDeArrowBranding(videoId))
                assertEquals(listOf(expectedPath), requests.toList())
            } finally {
                DEARROW_STATIC = prevStatic
                server.stop(0)
            }
        }

    @Test
    fun deArrowBrandingFromShardReturnsNullWhenAbsent() {
        assertNull(deArrowBrandingFromShard("{}", "dQw4w9WgXcQ"))
    }
}
