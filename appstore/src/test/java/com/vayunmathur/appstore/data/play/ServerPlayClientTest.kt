package com.vayunmathur.appstore.data.play

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Hermetic loopback HTTP contract tests for [ServerPlayClient] against
 * `api.maproj.org/api/play/`: charts, search, details (+ 404), updates,
 * download, `429` + `Retry-After` error mapping, and `503` handling.
 */
class ServerPlayClientTest {
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String

    private val lastPath = AtomicReference("")
    private val lastQuery = AtomicReference("")
    private val lastMethod = AtomicReference("")
    private val lastBody = AtomicReference("")
    private val requestCount = AtomicInteger(0)

    @BeforeTest
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
    }

    private fun respondJson(
        path: String,
        status: Int = 200,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ) {
        server.createContext(path) { exchange ->
            requestCount.incrementAndGet()
            lastMethod.set(exchange.requestMethod)
            lastPath.set(exchange.requestURI.rawPath.orEmpty())
            lastQuery.set(exchange.requestURI.rawQuery.orEmpty())
            lastBody.set(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
            headers.forEach { (k, v) -> exchange.responseHeaders.add(k, v) }
            exchange.responseHeaders.add("Content-Type", "application/json")
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    @Test
    fun `charts decodes clusters and maps summaries to UnifiedApp`() =
        runTest {
            respondJson(
                "/api/play/charts",
                body =
                    """
                    {
                      "clusters": [
                        {
                          "id": "top-free",
                          "title": "Top Free",
                          "apps": [
                            {
                              "packageName": "com.whatsapp",
                              "title": "WhatsApp",
                              "developer": "WhatsApp LLC",
                              "summary": "Simple messaging",
                              "versionCode": 250100,
                              "versionName": "2.25.1",
                              "sizeBytes": 42000000,
                              "iconUrl": "https://api.maproj.org/api/play/img?id=wa",
                              "rating": 4.5,
                              "installs": 5000000000,
                              "isFree": true,
                              "inProprietaryRepo": true
                            }
                          ]
                        }
                      ]
                    }
                    """.trimIndent(),
            )
            val client = ServerPlayClient(baseUrl = baseUrl, nowMillis = { FIXED_NOW_MS })
            val response = client.charts()
            assertEquals("GET", lastMethod.get())
            assertEquals("/api/play/charts", lastPath.get())
            assertEquals(1, response.clusters.size)
            val cluster = response.clusters.single()
            assertEquals("top-free", cluster.id)
            assertEquals("Top Free", cluster.title)
            val app = cluster.apps.single()
            assertEquals("com.whatsapp", app.packageName)
            assertEquals("WhatsApp", app.title)
            assertTrue(app.inProprietaryRepo)
            val unified = app.toUnifiedApp()
            assertEquals("WhatsApp", unified.name)
            assertEquals(250100L, unified.versionCode)
            assertNull(unified.apkUrl)
            assertFalse(unified.isExpandedProprietary)
        }

    @Test
    fun `search URL-encodes query and passes default limit 30`() =
        runTest {
            respondJson(
                "/api/play/search",
                body =
                    """
                    {
                      "apps": [
                        {
                          "packageName": "com.spotify.music",
                          "title": "Spotify",
                          "developer": "Spotify AB",
                          "summary": "Music and podcasts",
                          "versionCode": 9001,
                          "versionName": "9.0.1",
                          "sizeBytes": 30000000,
                          "iconUrl": "https://api.maproj.org/api/play/img?id=sp",
                          "rating": 4.4,
                          "installs": 1000000000,
                          "isFree": true,
                          "inProprietaryRepo": false
                        }
                      ]
                    }
                    """.trimIndent(),
            )
            val client = ServerPlayClient(baseUrl = baseUrl, nowMillis = { FIXED_NOW_MS })
            val response = client.search("spotify music")
            assertEquals("GET", lastMethod.get())
            assertEquals("q=spotify+music&limit=30", lastQuery.get())
            assertEquals(1, response.apps.size)
            assertEquals("com.spotify.music", response.apps.single().packageName)
            assertFalse(response.apps.single().inProprietaryRepo)
            assertTrue(
                response.apps
                    .single()
                    .toUnifiedApp()
                    .isExpandedProprietary,
            )
        }

    @Test
    fun `details decodes full payload and returns null on 404`() =
        runTest {
            respondJson(
                "/api/play/details/com.example.full",
                body =
                    """
                    {
                      "packageName": "com.example.full",
                      "title": "Example Full",
                      "developer": "Example Dev",
                      "summary": "Short blurb",
                      "description": "Long description body",
                      "whatsNew": "Bug fixes",
                      "versionCode": 42,
                      "versionName": "4.2.0",
                      "sizeBytes": 12345678,
                      "iconUrl": "https://api.maproj.org/api/play/img?id=icon",
                      "screenshots": ["https://api.maproj.org/api/play/img?id=s1"],
                      "categories": ["Tools"],
                      "permissions": ["android.permission.INTERNET"],
                      "rating": 4.7,
                      "installs": 100000,
                      "isFree": true,
                      "inProprietaryRepo": false
                    }
                    """.trimIndent(),
            )
            respondJson(
                "/api/play/details/com.example.missing",
                status = 404,
                body = """{"error":"not found"}""",
            )
            val client = ServerPlayClient(baseUrl = baseUrl, nowMillis = { FIXED_NOW_MS })
            val found = assertNotNull(client.details("com.example.full"))
            assertEquals("com.example.full", found.packageName)
            assertEquals("Long description body", found.description)
            assertEquals("Bug fixes", found.whatsNew)
            assertEquals(listOf("https://api.maproj.org/api/play/img?id=s1"), found.screenshots)
            assertEquals(listOf("Tools"), found.categories)
            assertEquals(listOf("android.permission.INTERNET"), found.permissions)
            assertEquals(4.7f, found.rating)
            assertEquals(100000L, found.installs)
            assertTrue(found.isFree)
            assertFalse(found.inProprietaryRepo)

            assertNull(client.details("com.example.missing"))
        }

    @Test
    fun `updates posts packages array and skips network on empty input`() =
        runTest {
            respondJson(
                "/api/play/updates",
                body =
                    """
                    {
                      "updates": [
                        {
                          "packageName": "com.whatsapp",
                          "versionCode": 250200,
                          "versionName": "2.25.2",
                          "title": "WhatsApp",
                          "iconUrl": "https://api.maproj.org/api/play/img?id=wa",
                          "sizeBytes": 43000000
                        }
                      ]
                    }
                    """.trimIndent(),
            )
            val client = ServerPlayClient(baseUrl = baseUrl, nowMillis = { FIXED_NOW_MS })
            val empty = client.updates(emptyList())
            assertTrue(empty.updates.isEmpty())
            assertEquals(0, requestCount.get())

            val response = client.updates(listOf("com.whatsapp", "com.spotify.music"))
            assertEquals("POST", lastMethod.get())
            assertEquals("""{"packages":["com.whatsapp","com.spotify.music"]}""", lastBody.get())
            assertEquals(1, response.updates.size)
            assertEquals(250200L, response.updates.single().versionCode)
            assertEquals("2.25.2", response.updates.single().versionName)
        }

    @Test
    fun `requestDownload posts abi and locale and decodes split files`() =
        runTest {
            respondJson(
                "/api/play/download/com.example.split",
                body =
                    """
                    {
                      "packageName": "com.example.split",
                      "versionCode": 77,
                      "versionName": "7.7",
                      "cached": true,
                      "files": [
                        {
                          "name": "base.apk",
                          "url": "https://static.maproj.org/proprietary/apks/com.example.split/77/base.apk",
                          "sha256": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                          "sizeBytes": 1000000
                        },
                        {
                          "name": "config.arm64_v8a.apk",
                          "url": "https://static.maproj.org/proprietary/apks/com.example.split/77/config.arm64_v8a.apk",
                          "sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                          "sizeBytes": 250000
                        }
                      ]
                    }
                    """.trimIndent(),
            )
            val client = ServerPlayClient(baseUrl = baseUrl, nowMillis = { FIXED_NOW_MS })
            val dl = client.requestDownload("com.example.split", abi = "arm64-v8a", locale = "en")
            assertEquals("POST", lastMethod.get())
            assertEquals("""{"abi":"arm64-v8a","locale":"en"}""", lastBody.get())
            assertEquals("com.example.split", dl.packageName)
            assertEquals(77L, dl.versionCode)
            assertEquals("7.7", dl.versionName)
            assertTrue(dl.cached)
            assertEquals(2, dl.files.size)
            assertEquals("base.apk", dl.files[0].name)
            assertEquals("config.arm64_v8a.apk", dl.files[1].name)
            assertEquals(
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                dl.files[0].sha256,
            )
        }

    @Test
    fun `429 with Retry-After maps delay and human-readable message`() =
        runTest {
            respondJson(
                "/api/play/search",
                status = 429,
                body = """{"error":"rate limited"}""",
                headers = mapOf("Retry-After" to "45"),
            )
            val client = ServerPlayClient(baseUrl = baseUrl, nowMillis = { FIXED_NOW_MS })
            val err = assertFailsWith<ServerPlayException> { client.search("maps") }
            assertEquals(429, err.statusCode)
            assertEquals(45_000L, err.retryAfterMs)
            assertTrue(err.message.contains("45s"), err.message)
        }

    @Test
    fun `503 maps service unavailable with optional Retry-After`() =
        runTest {
            respondJson(
                "/api/play/charts",
                status = 503,
                body = """{"error":"maintenance"}""",
                headers = mapOf("Retry-After" to "12"),
            )
            val client = ServerPlayClient(baseUrl = baseUrl, nowMillis = { FIXED_NOW_MS })
            val err = assertFailsWith<ServerPlayException> { client.charts() }
            assertEquals(503, err.statusCode)
            assertEquals(12_000L, err.retryAfterMs)
            assertTrue(err.message.contains("12s"), err.message)
        }

    @Test
    fun `503 without Retry-After uses clean fallback message`() =
        runTest {
            respondJson(
                "/api/play/download/com.example.down",
                status = 503,
                body = "",
            )
            val client = ServerPlayClient(baseUrl = baseUrl, nowMillis = { FIXED_NOW_MS })
            val err = assertFailsWith<ServerPlayException> { client.requestDownload("com.example.down") }
            assertEquals(503, err.statusCode)
            assertEquals(0L, err.retryAfterMs)
            assertTrue(err.message.contains("temporarily unavailable"), err.message)
        }

    private companion object {
        const val FIXED_NOW_MS = 1_785_566_534_600L
    }
}
