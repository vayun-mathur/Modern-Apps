package com.vayunmathur.appstore.data.play

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.net.InetSocketAddress
import java.util.Properties
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression tests for cross-origin redirect credential stripping in [PlayHttpClient]
 * and checkin IOException handling in [PlayRepository.ensureAuth].
 */
@RunWith(RobolectricTestRunner::class)
class PlayHttpClientRedirectSecurityTest {
    private lateinit var originServer: HttpServer
    private lateinit var targetServer: HttpServer
    private val targetAuthHeader = AtomicReference<String?>(null)
    private val targetCookieHeader = AtomicReference<String?>(null)
    private val targetCustomHeader = AtomicReference<String?>(null)

    @BeforeTest
    fun setUp() {
        targetServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        targetServer.createContext("/dest") { exchange ->
            targetAuthHeader.set(exchange.requestHeaders.getFirst("Authorization"))
            targetCookieHeader.set(exchange.requestHeaders.getFirst("Cookie"))
            targetCustomHeader.set(exchange.requestHeaders.getFirst("X-Keep"))
            val body = "reached".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
            exchange.close()
        }
        targetServer.start()

        originServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        originServer.createContext("/start") { exchange ->
            exchange.responseHeaders.add(
                "Location",
                "http://127.0.0.1:${targetServer.address.port}/dest",
            )
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        originServer.start()
    }

    @AfterTest
    fun tearDown() {
        PlayHttpClient.resetPacingForTest()
        originServer.stop(0)
        targetServer.stop(0)
    }

    @Test
    fun `cross-origin redirect strips authorization and cookie headers`() =
        runBlocking {
            val client = PlayHttpClient()
            val response =
                client.get(
                    "http://127.0.0.1:${originServer.address.port}/start",
                    mapOf(
                        "Authorization" to "Bearer secret-token",
                        "Cookie" to "session=secret",
                        "X-Keep" to "ok",
                    ),
                )
            assertEquals(200, response.code)
            assertEquals("reached", response.responseBytes.decodeToString())
            assertNull(targetAuthHeader.get())
            assertNull(targetCookieHeader.get())
            assertEquals("ok", targetCustomHeader.get())
        }

    @Test
    fun `ensureAuth records error state instead of throwing when checkin raises IOException`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repo =
                PlayRepository(
                    context,
                    object : AnonymousAuthRepository() {
                        override suspend fun ensureAuthData(
                            deviceProps: Properties,
                            dispenserUrls: List<String>,
                        ): Result<PlayAuthData> = throw IOException("checkin network failure")
                    },
                )
            val result = repo.ensureAuth()
            assertTrue(result.isFailure)
            assertIs<IOException>(result.exceptionOrNull())
            assertIs<PlayAuthState.Error>(repo.authState.value)
            Unit
        }
}
