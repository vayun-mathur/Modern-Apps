package com.vayunmathur.library.network

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** E8: redirect credential policy + deterministic header collapse + OkHttp 4.12 shared interceptor. */
class RedirectHeaderPolicyTest {
    private val headers =
        mapOf<String, Any>(
            "Authorization" to "Bearer secret",
            "Cookie" to "sess=1",
            "X-Custom" to "keep",
        )

    @BeforeTest
    fun setUp() {
        NetworkClient.initWithFactory(null)
        PooledHttpEngine.USE_POOLED_ENGINE = true
        PooledHttpEngine.resetForTests()
    }

    @AfterTest
    fun tearDown() {
        NetworkClient.initWithFactory(null)
        PooledHttpEngine.USE_POOLED_ENGINE = true
        PooledHttpEngine.resetForTests()
    }

    @Test
    fun same_origin_redirect_keeps_credentials() {
        val out =
            HttpUrlEngine.headersForRedirect(
                headers,
                "https://api.example:8443/a",
                "https://api.example:8443/b",
            )
        assertEquals(headers, out)
    }

    @Test
    fun port_change_is_cross_origin_and_strips_credentials() {
        val out =
            HttpUrlEngine.headersForRedirect(
                headers,
                "https://api.example/a",
                "https://api.example:8443/b",
            )
        assertFalse(out.keys.any { it.equals("Authorization", ignoreCase = true) })
        assertFalse(out.keys.any { it.equals("Cookie", ignoreCase = true) })
        assertEquals("keep", out["X-Custom"])
    }

    @Test
    fun host_change_strips_credentials_case_insensitively() {
        val out =
            HttpUrlEngine.headersForRedirect(
                mapOf("authorization" to "Bearer x", "Accept" to "application/json"),
                "https://a.example/",
                "https://b.example/",
            )
        assertTrue(out.keys.none { it.equals("authorization", ignoreCase = true) })
        assertEquals("application/json", out["Accept"])
    }

    @Test
    fun default_port_matches_explicit_default() {
        val out =
            HttpUrlEngine.headersForRedirect(
                headers,
                "https://api.example/a",
                "https://api.example:443/b",
            )
        assertEquals(headers, out)
    }

    @Test
    fun case_variant_names_collapse_under_first_seen() {
        val collapsed =
            HttpUrlEngine.collapsedHeaders(
                linkedMapOf<String, Any>(
                    "Set-Cookie" to "a=1",
                    "set-cookie" to "b=2",
                    "Accept" to listOf("text/html", "application/json"),
                ),
            )
        assertEquals(
            listOf(
                "Set-Cookie" to "a=1",
                "Set-Cookie" to "b=2",
                "Accept" to "text/html",
                "Accept" to "application/json",
            ),
            collapsed,
        )
    }

    @Test
    fun pooled_client_installs_one_shared_stateless_redirect_interceptor() {
        val c1 = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = true)
        val c2 = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = true)
        assertSame(c1, c2)
        assertEquals(1, c1.networkInterceptors.size)
        val nr = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false)
        assertEquals(1, nr.networkInterceptors.size)
        assertSame(c1.networkInterceptors.first(), nr.networkInterceptors.first())
    }

    @Test
    fun pooled_same_origin_redirect_preserves_all_credentials() =
        runBlocking {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val seen = AtomicReference<Map<String, String?>>(emptyMap())
            val base = "http://127.0.0.1:${server.address.port}"
            server.createContext("/start") { ex ->
                ex.responseHeaders.add("Location", "$base/end")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            server.createContext("/end") { ex ->
                seen.set(
                    mapOf(
                        "Authorization" to ex.requestHeaders.getFirst("Authorization"),
                        "Cookie" to ex.requestHeaders.getFirst("Cookie"),
                        "X-Api-Key" to ex.requestHeaders.getFirst("X-Api-Key"),
                        "X-Auth-Token" to ex.requestHeaders.getFirst("X-Auth-Token"),
                        "X-Custom" to ex.requestHeaders.getFirst("X-Custom"),
                    ),
                )
                val body = "same".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.start()
            try {
                val resp =
                    NetworkClient.execute(
                        url = "$base/start",
                        headers =
                            mapOf(
                                "Authorization" to "Bearer tok",
                                "Cookie" to "sid=1",
                                "X-Api-Key" to "k1",
                                "X-Auth-Token" to "t1",
                                "X-Custom" to "keep",
                            ),
                    )
                assertEquals(200, resp.status)
                assertEquals("$base/end", resp.url)
                assertTrue(PooledHttpEngine.lastUsedPooled)
                assertEquals("Bearer tok", seen.get()["Authorization"])
                assertEquals("sid=1", seen.get()["Cookie"])
                assertEquals("k1", seen.get()["X-Api-Key"])
                assertEquals("t1", seen.get()["X-Auth-Token"])
                assertEquals("keep", seen.get()["X-Custom"])
            } finally {
                server.stop(0)
            }
        }

    @Test
    fun pooled_cross_origin_redirect_strips_all_credentials_and_survives_bounce_back() =
        runBlocking {
            val originA = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val originB = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val baseA = "http://127.0.0.1:${originA.address.port}"
            val baseB = "http://127.0.0.1:${originB.address.port}"
            val seenAtB = AtomicReference<Map<String, String?>>(emptyMap())
            val seenBackAtA = AtomicReference<Map<String, String?>>(emptyMap())

            fun capture(ex: com.sun.net.httpserver.HttpExchange): Map<String, String?> =
                mapOf(
                    "Authorization" to ex.requestHeaders.getFirst("Authorization"),
                    "Cookie" to ex.requestHeaders.getFirst("Cookie"),
                    "Proxy-Authorization" to ex.requestHeaders.getFirst("Proxy-Authorization"),
                    "X-Api-Key" to ex.requestHeaders.getFirst("X-Api-Key"),
                    "X-Auth-Token" to ex.requestHeaders.getFirst("X-Auth-Token"),
                    "Api-Key" to ex.requestHeaders.getFirst("Api-Key"),
                    "X-Custom" to ex.requestHeaders.getFirst("X-Custom"),
                )

            originA.createContext("/start") { ex ->
                ex.responseHeaders.add("Location", "$baseB/mid")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            originB.createContext("/mid") { ex ->
                seenAtB.set(capture(ex))
                ex.responseHeaders.add("Location", "$baseA/final")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            originA.createContext("/final") { ex ->
                seenBackAtA.set(capture(ex))
                val body = "done".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            originA.start()
            originB.start()
            try {
                val resp =
                    NetworkClient.performRequest(
                        url = "$baseA/start",
                        headers =
                            mapOf(
                                "Authorization" to "Bearer secret",
                                "Cookie" to "sid=1",
                                "Proxy-Authorization" to "Basic p",
                                "X-Api-Key" to "k1",
                                "X-Auth-Token" to "t1",
                                "Api-Key" to "a1",
                                "X-Custom" to "keep",
                            ),
                    )
                assertEquals(200, resp.status)
                assertEquals("done", resp.body)
                assertTrue(PooledHttpEngine.lastUsedPooled)
                for (cred in listOf(
                    "Authorization",
                    "Cookie",
                    "Proxy-Authorization",
                    "X-Api-Key",
                    "X-Auth-Token",
                    "Api-Key",
                )) {
                    assertNull(seenAtB.get()[cred], "$cred leaked to cross-origin hop B")
                    assertNull(seenBackAtA.get()[cred], "$cred reappeared after cross-origin bounce back to A")
                }
                assertEquals("keep", seenAtB.get()["X-Custom"])
                assertEquals("keep", seenBackAtA.get()["X-Custom"])
            } finally {
                originA.stop(0)
                originB.stop(0)
            }
        }

    @Test
    fun pooled_concurrent_same_and_cross_origin_redirects_stay_isolated() =
        runBlocking {
            val originA = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val originB = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            originA.executor = Executors.newFixedThreadPool(8)
            originB.executor = Executors.newFixedThreadPool(8)
            val baseA = "http://127.0.0.1:${originA.address.port}"
            val baseB = "http://127.0.0.1:${originB.address.port}"

            originA.createContext("/same") { ex ->
                ex.responseHeaders.add("Location", "$baseA/echo")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            originA.createContext("/cross") { ex ->
                ex.responseHeaders.add("Location", "$baseB/echo")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }

            fun echoHandler(ex: com.sun.net.httpserver.HttpExchange) {
                val out =
                    "${ex.requestHeaders.getFirst(
                        "Cookie",
                    ) ?: "NONE"}|${ex.requestHeaders.getFirst("X-Custom")}".toByteArray()
                ex.sendResponseHeaders(200, out.size.toLong())
                ex.responseBody.use { it.write(out) }
            }
            originA.createContext("/echo", ::echoHandler)
            originB.createContext("/echo", ::echoHandler)
            originA.start()
            originB.start()
            try {
                val results =
                    (0 until 12)
                        .map { i ->
                            val isSame = i % 2 == 0
                            async {
                                val resp =
                                    NetworkClient.execute(
                                        url = if (isSame) "$baseA/same" else "$baseA/cross",
                                        headers = mapOf("Cookie" to "s=$i", "X-Custom" to "c=$i"),
                                    )
                                isSame to resp.text to i
                            }
                        }.awaitAll()
                for ((pair, i) in results) {
                    val (isSame, text) = pair
                    if (isSame) {
                        assertEquals("s=$i|c=$i", text, "same-origin call $i lost its Cookie")
                    } else {
                        assertEquals("NONE|c=$i", text, "cross-origin call $i leaked its Cookie")
                    }
                }
            } finally {
                originA.stop(0)
                originB.stop(0)
            }
        }
}
