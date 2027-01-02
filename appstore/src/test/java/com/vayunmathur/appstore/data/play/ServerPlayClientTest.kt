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
 * `static.maproj.org/play/v1/charts.json` (static R2 charts, zero origin fallback)
 * and `api.maproj.org/api/play/`: search, details (+ 404), updates, download,
 * `429` + `Retry-After` error mapping, and `503` handling.
 */
class ServerPlayClientTest {
    private lateinit var apiServer: HttpServer
    private lateinit var staticServer: HttpServer
    private lateinit var baseUrl: String
    private lateinit var staticBaseUrl: String

    private val lastPath = AtomicReference("")
    private val lastQuery = AtomicReference("")
    private val lastMethod = AtomicReference("")
    private val lastBody = AtomicReference("")
    private val apiRequestCount = AtomicInteger(0)
    private val staticRequestCount = AtomicInteger(0)

    @BeforeTest
    fun setUp() {
        apiServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        apiServer.start()
        baseUrl = "http://127.0.0.1:${apiServer.address.port}"

        staticServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        staticServer.start()
        staticBaseUrl = "http://127.0.0.1:${staticServer.address.port}"
    }

    @AfterTest
    fun tearDown() {
        apiServer.stop(0)
        staticServer.stop(0)
    }

    private fun respondJson(
        path: String,
        status: Int = 200,
        body: String,
        headers: Map<String, String> = emptyMap(),
        target: HttpServer = apiServer,
        counter: AtomicInteger = apiRequestCount,
    ) {
        target.createContext(path) { exchange ->
            counter.incrementAndGet()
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

    private fun respondStaticJson(
        path: String,
        status: Int = 200,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ) = respondJson(
        path = path,
        status = status,
        body = body,
        headers = headers,
        target = staticServer,
        counter = staticRequestCount,
    )

    private fun newClient(): ServerPlayClient =
        ServerPlayClient(
            baseUrl = baseUrl,
            staticBaseUrl = staticBaseUrl,
            nowMillis = { FIXED_NOW_MS },
        )

    @Test
    fun `default base URLs point API to api maproj org and charts to static maproj org`() {
        assertEquals("https://api.maproj.org", ServerPlayClient.DEFAULT_BASE_URL)
        assertEquals("https://static.maproj.org", ServerPlayClient.DEFAULT_STATIC_BASE_URL)
    }

    @Test
    fun `charts fetches static play v1 charts json and maps summaries to UnifiedApp`() =
        runTest {
            respondStaticJson(
                "/play/v1/charts.json",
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
            val client = newClient()
            val response = client.charts()
            assertEquals("GET", lastMethod.get())
            assertEquals("/play/v1/charts.json", lastPath.get())
            assertEquals(1, staticRequestCount.get())
            assertEquals(0, apiRequestCount.get())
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
    fun `charts never falls back to api origin when static endpoint fails`() =
        runTest {
            respondStaticJson(
                "/play/v1/charts.json",
                status = 404,
                body = """{"error":"not found"}""",
            )
            respondJson(
                "/api/play/charts",
                status = 200,
                body = """{"clusters":[]}""",
            )
            val client = newClient()
            val err = assertFailsWith<ServerPlayException> { client.charts() }
            assertEquals(404, err.statusCode)
            assertEquals(1, staticRequestCount.get())
            assertEquals(0, apiRequestCount.get())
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
            val client = newClient()
            val response = client.search("spotify music")
            assertEquals("GET", lastMethod.get())
            assertEquals("/api/play/search", lastPath.get())
            assertEquals("q=spotify+music&limit=30", lastQuery.get())
            assertEquals(1, apiRequestCount.get())
            assertEquals(0, staticRequestCount.get())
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
            val client = newClient()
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
            assertEquals(0, staticRequestCount.get())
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
            val client = newClient()
            val empty = client.updates(emptyList())
            assertTrue(empty.updates.isEmpty())
            assertEquals(0, apiRequestCount.get())

            val response = client.updates(listOf("com.whatsapp", "com.spotify.music"))
            assertEquals("POST", lastMethod.get())
            assertEquals("""{"packages":["com.whatsapp","com.spotify.music"]}""", lastBody.get())
            assertEquals(1, response.updates.size)
            assertEquals(250200L, response.updates.single().versionCode)
            assertEquals("2.25.2", response.updates.single().versionName)
            assertEquals(0, staticRequestCount.get())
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
            val client = newClient()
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
            assertEquals(0, staticRequestCount.get())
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
            val client = newClient()
            val err = assertFailsWith<ServerPlayException> { client.search("maps") }
            assertEquals(429, err.statusCode)
            assertEquals(45_000L, err.retryAfterMs)
            assertTrue(err.message.contains("45s"), err.message)
        }

    @Test
    fun `503 maps service unavailable with optional Retry-After`() =
        runTest {
            respondStaticJson(
                "/play/v1/charts.json",
                status = 503,
                body = """{"error":"maintenance"}""",
                headers = mapOf("Retry-After" to "12"),
            )
            respondJson(
                "/api/play/charts",
                status = 200,
                body = """{"clusters":[]}""",
            )
            val client = newClient()
            val err = assertFailsWith<ServerPlayException> { client.charts() }
            assertEquals(503, err.statusCode)
            assertEquals(12_000L, err.retryAfterMs)
            assertTrue(err.message.contains("12s"), err.message)
            assertEquals(1, staticRequestCount.get())
            assertEquals(0, apiRequestCount.get())
        }

    @Test
    fun `503 without Retry-After uses clean fallback message`() =
        runTest {
            respondJson(
                "/api/play/download/com.example.down",
                status = 503,
                body = "",
            )
            val client = newClient()
            val err = assertFailsWith<ServerPlayException> { client.requestDownload("com.example.down") }
            assertEquals(503, err.statusCode)
            assertEquals(0L, err.retryAfterMs)
            assertTrue(err.message.contains("temporarily unavailable"), err.message)
        }

    private companion object {
        const val FIXED_NOW_MS = 1_785_566_534_600L
    }
}
