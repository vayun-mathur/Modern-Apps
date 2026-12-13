package com.vayunmathur.library.network

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPOutputStream
import javax.net.ssl.SSLSocketFactory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Covers unified [PooledHttpEngine] routing across [NetworkClient] entry points,
 * non-blocking lazy [BundledTrust] initialization with fail-closed semantics, and
 * conditional GET (`304 Not Modified`) in [NetworkClient] and [StaticMirror].
 */
@RunWith(RobolectricTestRunner::class)
class NetworkClientPooledAndLazyInitTest {
    @Serializable
    private data class Item(
        val id: Int,
        val label: String,
    )

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var server: HttpServer
    private var baseUrl = ""

    @BeforeTest
    fun setUp() {
        NetworkClient.init(context, TrustBundle.SYSTEM)
        BundledTrust.clearCache()
        StaticMirror.transport = null
        StaticMirror.headerTransport = null
        PooledHttpEngine.USE_POOLED_ENGINE = true
        PooledHttpEngine.resetForTests()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        baseUrl = "http://127.0.0.1:${server.address.port}"
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
        StaticMirror.transport = null
        StaticMirror.headerTransport = null
        NetworkClient.init(context, TrustBundle.SYSTEM)
        BundledTrust.clearCache()
        PooledHttpEngine.USE_POOLED_ENGINE = true
        PooledHttpEngine.resetForTests()
    }

    private fun gzip(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }

    /** Context wrapper that counts `getAssets()` accesses and optionally throws to simulate missing DERs. */
    private class CountingAssetsContext(
        base: Context,
        private val failAssets: Boolean = false,
    ) : ContextWrapper(base) {
        val assetLookups = AtomicInteger(0)

        override fun getApplicationContext(): Context = this

        override fun getAssets(): AssetManager {
            assetLookups.incrementAndGet()
            if (failAssets) {
                throw IOException("simulated missing assets")
            }
            return super.getAssets()
        }
    }

    // ------------------------------------------------------------------
    // Unified PooledHttpEngine routing
    // ------------------------------------------------------------------

    @Test
    fun performRequest_bytes_and_json_route_through_pooled_engine() =
        runBlocking {
            server.createContext("/text") { ex ->
                val out = "pooled-text".toByteArray()
                ex.responseHeaders.add("X-Tag", "ok")
                ex.sendResponseHeaders(200, out.size.toLong())
                ex.responseBody.use { it.write(out) }
            }
            server.createContext("/bin") { ex ->
                val out = byteArrayOf(1, 2, 3, 4)
                ex.responseHeaders.add("X-Bin", "yes")
                ex.sendResponseHeaders(201, out.size.toLong())
                ex.responseBody.use { it.write(out) }
            }
            server.createContext("/json") { ex ->
                val out = """{"id":7,"label":"streamed"}""".toByteArray()
                ex.sendResponseHeaders(200, out.size.toLong())
                ex.responseBody.use { it.write(out) }
            }

            val simple = NetworkClient.performRequest("$baseUrl/text")
            assertTrue(PooledHttpEngine.lastUsedPooled, "performRequest must use PooledHttpEngine")
            assertEquals(200, simple.status)
            assertEquals("pooled-text", simple.body)
            assertEquals("ok", simple.header("x-tag"))

            PooledHttpEngine.markFallbackUsed()
            val (status, bytes) = NetworkClient.performRequestBytes("$baseUrl/bin")
            assertTrue(PooledHttpEngine.lastUsedPooled, "performRequestBytes must use PooledHttpEngine")
            assertEquals(201, status)
            assertContentEquals(byteArrayOf(1, 2, 3, 4), bytes)

            PooledHttpEngine.markFallbackUsed()
            val (fullStatus, fullHeaders, fullBytes) = NetworkClient.performRequestBytesFull("$baseUrl/bin")
            assertTrue(PooledHttpEngine.lastUsedPooled, "performRequestBytesFull must use PooledHttpEngine")
            assertEquals(201, fullStatus)
            assertEquals(
                listOf("yes"),
                fullHeaders.entries.firstOrNull { it.key.equals("X-Bin", ignoreCase = true) }?.value,
            )
            assertContentEquals(byteArrayOf(1, 2, 3, 4), fullBytes)

            PooledHttpEngine.markFallbackUsed()
            val got: Item = NetworkClient.getJson("$baseUrl/json")
            assertTrue(PooledHttpEngine.lastUsedPooled, "getJson must use PooledHttpEngine")
            assertEquals(Item(7, "streamed"), got)

            PooledHttpEngine.markFallbackUsed()
            val called: Item = NetworkClient.callJson("$baseUrl/json", method = "POST", body = "{}")
            assertTrue(PooledHttpEngine.lastUsedPooled, "callJson must use PooledHttpEngine")
            assertEquals(Item(7, "streamed"), called)
        }

    @Test
    fun pooled_gzip_decompression_works_with_implicit_and_explicit_accept_encoding() =
        runBlocking {
            val jsonPayload = """{"id":99,"label":"compressed-payload"}"""
            val gz = gzip(jsonPayload.toByteArray(Charsets.UTF_8))
            server.createContext("/gz") { ex ->
                ex.responseHeaders.add("Content-Encoding", "gzip")
                ex.sendResponseHeaders(200, gz.size.toLong())
                ex.responseBody.use { it.write(gz) }
            }

            // Implicit Accept-Encoding (OkHttp transparent gzip).
            val autoText = NetworkClient.performRequest("$baseUrl/gz")
            assertTrue(PooledHttpEngine.lastUsedPooled)
            assertEquals(jsonPayload, autoText.body)

            // Explicit Accept-Encoding: gzip (OkHttp leaves Content-Encoding; PooledHttpEngine decompresses).
            val explicitText =
                NetworkClient.performRequest(
                    "$baseUrl/gz",
                    headers = mapOf("Accept-Encoding" to "gzip"),
                )
            assertTrue(PooledHttpEngine.lastUsedPooled)
            assertEquals(jsonPayload, explicitText.body)

            val explicitJson: Item =
                NetworkClient.getJson(
                    "$baseUrl/gz",
                    headers = mapOf("Accept-Encoding" to "gzip"),
                )
            assertTrue(PooledHttpEngine.lastUsedPooled)
            assertEquals(Item(99, "compressed-payload"), explicitJson)
        }

    @Test
    fun pooled_json_streaming_handles_large_payload_empty_bodies_and_error_prefix() =
        runBlocking {
            val items = (0 until 500).joinToString(",", "[", "]") { """{"id":$it,"label":"item-$it"}""" }
            val bigError = "E".repeat(1200)
            server.createContext("/big") { ex ->
                val b = items.toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(200, b.size.toLong())
                ex.responseBody.use { it.write(b) }
            }
            server.createContext("/err") { ex ->
                val b = bigError.toByteArray(Charsets.UTF_8)
                ex.sendResponseHeaders(502, b.size.toLong())
                ex.responseBody.use { it.write(b) }
            }
            server.createContext("/ws") { ex ->
                val b = " \r\n\t ".toByteArray()
                ex.sendResponseHeaders(200, b.size.toLong())
                ex.responseBody.use { it.write(b) }
            }

            val parsed: List<Item> = NetworkClient.getJson("$baseUrl/big")
            assertTrue(PooledHttpEngine.lastUsedPooled)
            assertEquals(500, parsed.size)
            assertEquals(Item(499, "item-499"), parsed.last())

            assertTrue(NetworkClient.callJson<Boolean>("$baseUrl/ws"))
            assertEquals(Unit, NetworkClient.callJson<Unit>("$baseUrl/ws"))

            val ex = assertFailsWith<IOException> { NetworkClient.getJson<Item>("$baseUrl/err") }
            assertTrue(ex.message!!.startsWith("HTTP 502: "), "got: ${ex.message}")
            assertEquals("HTTP 502: ".length + 500, ex.message!!.length)
        }

    @Test
    fun pooled_executeText_enforces_maxBodyBytes_and_names_url() =
        runBlocking {
            val big = ByteArray(8_192) { 'a'.code.toByte() }
            server.createContext("/oversize") { ex ->
                ex.sendResponseHeaders(200, big.size.toLong())
                ex.responseBody.use { it.write(big) }
            }
            val ex =
                assertFailsWith<IOException> {
                    PooledHttpEngine.executeText(
                        url = "$baseUrl/oversize",
                        method = "GET",
                        headers = emptyMap<String, Any>(),
                        body = null,
                        maxBodyBytes = 1024L,
                    )
                }
            assertTrue(ex.message!!.contains("$baseUrl/oversize"), "got: ${ex.message}")
            assertTrue(ex.message!!.contains("1024"), "got: ${ex.message}")
        }

    @Test
    fun kill_switch_and_explicit_factory_fall_back_for_all_routed_methods() =
        runBlocking {
            server.createContext("/ok") { ex ->
                val out = """{"id":1,"label":"fallback"}""".toByteArray()
                ex.sendResponseHeaders(200, out.size.toLong())
                ex.responseBody.use { it.write(out) }
            }

            PooledHttpEngine.USE_POOLED_ENGINE = false
            assertEquals(200, NetworkClient.performRequest("$baseUrl/ok").status)
            assertFalse(PooledHttpEngine.lastUsedPooled)
            assertEquals(200, NetworkClient.performRequestBytes("$baseUrl/ok").first)
            assertFalse(PooledHttpEngine.lastUsedPooled)
            assertEquals(200, NetworkClient.performRequestBytesFull("$baseUrl/ok").first)
            assertFalse(PooledHttpEngine.lastUsedPooled)
            assertEquals(Item(1, "fallback"), NetworkClient.getJson<Item>("$baseUrl/ok"))
            assertFalse(PooledHttpEngine.lastUsedPooled)

            PooledHttpEngine.USE_POOLED_ENGINE = true
            val explicit = SSLSocketFactory.getDefault() as SSLSocketFactory
            assertEquals(Item(1, "fallback"), NetworkClient.getJson<Item>("$baseUrl/ok", sslSocketFactory = explicit))
            assertFalse(PooledHttpEngine.lastUsedPooled)
        }

    // ------------------------------------------------------------------
    // Non-blocking lazy BundledTrust init + fail-closed semantics
    // ------------------------------------------------------------------

    @Test
    fun init_does_no_asset_or_keystore_work_until_first_access() =
        runBlocking {
            val counting = CountingAssetsContext(context)
            NetworkClient.init(counting, TrustBundle.ESIM)
            assertEquals(TrustBundle.ESIM, NetworkClient.currentBundle)
            assertFalse(NetworkClient.isTrustResolved, "init must stay lazy and non-blocking")
            assertEquals(0, counting.assetLookups.get(), "init must not touch AssetManager on caller thread")

            // Routing check also must not resolve trust on the caller thread.
            assertTrue(PooledHttpEngine.canServe(null, useSystemTrust = false))
            assertFalse(NetworkClient.isTrustResolved)
            assertEquals(0, counting.assetLookups.get())

            // First network call resolves trust lazily on Dispatchers.IO.
            server.createContext("/ping") { ex ->
                val out = "pong".toByteArray()
                ex.sendResponseHeaders(200, out.size.toLong())
                ex.responseBody.use { it.write(out) }
            }
            val resp = NetworkClient.performRequest("$baseUrl/ping")
            assertEquals(200, resp.status)
            assertTrue(NetworkClient.isTrustResolved)
            assertTrue(counting.assetLookups.get() > 0, "first network call must resolve the bundle")
            val lookupsAfterFirst = counting.assetLookups.get()

            // Subsequent calls reuse the cached factory without touching assets again.
            assertNotNull(NetworkClient.defaultSslSocketFactory)
            assertNotNull(NetworkClient.defaultTrustManager)
            assertEquals(lookupsAfterFirst, counting.assetLookups.get())
        }

    @Test
    fun lazy_init_fails_closed_when_bundle_cannot_be_built() =
        runBlocking {
            val broken = CountingAssetsContext(context, failAssets = true)
            // init() itself records the pending bundle without blocking.
            NetworkClient.init(broken, TrustBundle.FIRST_PARTY)
            assertEquals(TrustBundle.FIRST_PARTY, NetworkClient.currentBundle)
            assertFalse(NetworkClient.isTrustResolved)
            assertEquals(0, broken.assetLookups.get())

            // First trust access throws IllegalStateException and never falls back to SYSTEM.
            assertFailsWith<IllegalStateException> { NetworkClient.defaultSslSocketFactory }
            assertFalse(NetworkClient.isTrustResolved, "failed resolution must stay fail-closed")

            // Network calls also fail closed on repeated attempts.
            server.createContext("/never") { ex ->
                ex.sendResponseHeaders(200, 0)
                ex.close()
            }
            assertFailsWith<IllegalStateException> { NetworkClient.execute("$baseUrl/never") }
            assertFailsWith<IllegalStateException> { NetworkClient.performRequest("$baseUrl/never") }

            // Explicit useSystemTrust = true still works without touching the broken bundle.
            val sysResp = NetworkClient.execute("$baseUrl/never", useSystemTrust = true)
            assertEquals(200, sysResp.status)

            // Re-initializing with a valid context recovers cleanly.
            NetworkClient.init(context, TrustBundle.FIRST_PARTY)
            assertNotNull(NetworkClient.defaultSslSocketFactory)
            assertNotNull(NetworkClient.defaultTrustManager)
            assertTrue(NetworkClient.isTrustResolved)
        }

    // ------------------------------------------------------------------
    // Conditional GET (304 Not Modified)
    // ------------------------------------------------------------------

    @Test
    fun conditional_get_304_works_on_pooled_and_fallback_engines() =
        runBlocking {
            val lastMod = "Fri, 13 Nov 2026 22:00:00 GMT"
            val etag = "\"feed-v42\""
            val seenInm = AtomicReference<String?>(null)
            val seenIms = AtomicReference<String?>(null)
            server.createContext("/feed") { ex ->
                val inm = ex.requestHeaders.getFirst("If-None-Match")
                val ims = ex.requestHeaders.getFirst("If-Modified-Since")
                seenInm.set(inm)
                seenIms.set(ims)
                ex.responseHeaders.add("ETag", etag)
                ex.responseHeaders.add("Last-Modified", lastMod)
                if (inm == etag || ims == lastMod) {
                    ex.sendResponseHeaders(304, -1)
                    ex.close()
                } else {
                    val body = "fresh-feed".toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
            }

            for (pooled in listOf(true, false)) {
                PooledHttpEngine.USE_POOLED_ENGINE = pooled

                val first = NetworkClient.execute("$baseUrl/feed")
                assertEquals(200, first.status)
                assertFalse(first.isNotModified)
                assertEquals(etag, first.etag)
                assertEquals(lastMod, first.lastModified)

                val raw304 =
                    NetworkClient.execute(
                        "$baseUrl/feed",
                        ifNoneMatch = etag,
                        ifModifiedSince = lastMod,
                    )
                assertEquals(304, raw304.status)
                assertTrue(raw304.isNotModified)
                assertFalse(raw304.isSuccess)
                assertEquals(0, raw304.bytes.size)
                assertEquals(etag, raw304.etag)
                assertEquals(lastMod, raw304.lastModified)
                assertEquals(etag, seenInm.get())
                assertEquals(lastMod, seenIms.get())

                val simple304 =
                    NetworkClient.performRequest(
                        "$baseUrl/feed",
                        ifNoneMatch = etag,
                    )
                assertEquals(304, simple304.status)
                assertTrue(simple304.isNotModified)
                assertEquals("", simple304.body)
                assertEquals(etag, simple304.etag)
            }
        }

    @Test
    fun staticMirror_getStaticIfChanged_handles_304_200_stale_and_errors(): Unit =
        runBlocking {
            val now = StaticMirror.parseHttpDate("Fri, 13 Nov 2026 22:00:00 GMT")!!
            val freshMod = "Fri, 13 Nov 2026 21:30:00 GMT"
            val staleMod = "Fri, 13 Nov 2026 18:00:00 GMT"
            val seenHeaders = AtomicReference<Map<String, String>>(emptyMap())

            // 304 Not Modified
            StaticMirror.headerTransport = { _, hdrs ->
                seenHeaders.set(hdrs)
                RawResponse(
                    status = 304,
                    statusMessage = "Not Modified",
                    bytes = ByteArray(0),
                    headers = mapOf("ETag" to listOf("\"e1\""), "Last-Modified" to listOf(freshMod)),
                    url = "https://static.maproj.org/news.json",
                )
            }
            val notMod =
                StaticMirror.getStaticIfChanged(
                    "https://static.maproj.org/news.json",
                    ifNoneMatch = "\"e1\"",
                    ifModifiedSince = freshMod,
                    maxAgeMs = 3_600_000L,
                    nowMs = now,
                )
            assertIs<StaticMirror.ConditionalResult.NotModified>(notMod)
            assertEquals("\"e1\"", notMod.etag)
            assertEquals(freshMod, notMod.lastModified)
            assertEquals("\"e1\"", seenHeaders.get()["If-None-Match"])
            assertEquals(freshMod, seenHeaders.get()["If-Modified-Since"])

            // 304 with stale Last-Modified under maxAgeMs -> Unavailable
            StaticMirror.headerTransport = { _, _ ->
                RawResponse(304, "Not Modified", ByteArray(0), mapOf("Last-Modified" to listOf(staleMod)), "")
            }
            assertIs<StaticMirror.ConditionalResult.Unavailable>(
                StaticMirror.getStaticIfChanged(
                    "https://static.maproj.org/news.json",
                    ifNoneMatch = "\"e1\"",
                    maxAgeMs = 3_600_000L,
                    nowMs = now,
                ),
            )

            // 200 Modified (fresh)
            StaticMirror.headerTransport = { _, _ ->
                RawResponse(
                    200,
                    "OK",
                    "updated".toByteArray(),
                    mapOf(
                        "ETag" to listOf("\"e2\""),
                        "Last-Modified" to listOf(freshMod),
                    ),
                    "",
                )
            }
            val mod =
                StaticMirror.getStaticIfChanged(
                    "https://static.maproj.org/news.json",
                    ifNoneMatch = "\"e1\"",
                    maxAgeMs = 3_600_000L,
                    nowMs = now,
                )
            assertIs<StaticMirror.ConditionalResult.Modified>(mod)
            assertEquals("updated", mod.response.text)
            assertEquals("\"e2\"", mod.response.etag)

            // 404 or IOException -> Unavailable
            StaticMirror.headerTransport = { _, _ -> RawResponse(404, "NF", ByteArray(0), emptyMap(), "") }
            assertIs<StaticMirror.ConditionalResult.Unavailable>(
                StaticMirror.getStaticIfChanged("https://static.maproj.org/news.json"),
            )
            StaticMirror.headerTransport = { _, _ -> throw IOException("offline") }
            assertIs<StaticMirror.ConditionalResult.Unavailable>(
                StaticMirror.getStaticIfChanged("https://static.maproj.org/news.json"),
            )

            // CancellationException propagates
            StaticMirror.headerTransport = { _, _ -> throw CancellationException("stop") }
            assertFailsWith<CancellationException> {
                StaticMirror.getStaticIfChanged("https://static.maproj.org/news.json")
            }
        }
}
