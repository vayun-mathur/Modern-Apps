package com.vayunmathur.library.network

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.util.OfflineBanner
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import javax.net.ssl.SSLSocketFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Test-factory overrides, response helpers, data stream, offline UI. */
@RunWith(RobolectricTestRunner::class)
class LibraryNetworkTrustTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun networkClientDefaultsToPlatformTrustAndSupportsTestFactoryOverrides() {
        NetworkClient.initWithFactory(null)
        assertNull(NetworkClient.defaultSslSocketFactory)
        assertNull(NetworkClient.defaultTrustManager)

        val tls = Http2LoopbackTestSupport.TestTlsBundle.create(ipSan = byteArrayOf(127, 0, 0, 1))
        NetworkClient.initWithFactory(tls.clientFactory, tls.clientTrustManager)
        assertTrue(NetworkClient.defaultSslSocketFactory === tls.clientFactory)
        assertTrue(NetworkClient.defaultTrustManager === tls.clientTrustManager)

        val bare = SSLSocketFactory.getDefault() as SSLSocketFactory
        NetworkClient.initWithFactory(bare)
        assertTrue(NetworkClient.defaultSslSocketFactory === bare)
        assertNull(NetworkClient.defaultTrustManager)

        NetworkClient.initWithFactory(null)
        assertNull(NetworkClient.defaultSslSocketFactory)
        assertNull(NetworkClient.defaultTrustManager)
    }

    @Test
    fun simpleAndRawResponseHeadersAndSuccess() {
        val headers = mapOf("Content-Length" to listOf("123"), "Set-Cookie" to listOf("a=1", "b=2"))
        val simple = SimpleResponse(200, "OK", "body", headers, "https://x.example/")
        assertTrue(simple.isSuccess)
        assertEquals(123L, simple.contentLength)
        assertEquals("a=1", simple.header("set-cookie"))
        assertEquals(listOf("a=1", "b=2"), simple.headerValues("SET-COOKIE"))
        assertNull(simple.header("missing"))
        assertEquals(emptyList(), simple.headerValues("missing"))
        assertTrue(!SimpleResponse(404, "NF", "", emptyMap(), "u").isSuccess)
        assertTrue(SimpleResponse(204, "NC", "", emptyMap(), "u").isSuccess)
        assertNull(SimpleResponse(200, "OK", "", mapOf("Content-Length" to listOf("abc")), "u").contentLength)
        val raw = RawResponse(201, "Created", "héllo".toByteArray(Charsets.UTF_8), headers, "u")
        assertTrue(raw.isSuccess)
        assertEquals("héllo", raw.text)
        assertEquals("123", raw.header("content-length"))
    }

    @Test
    fun byteArrayDataStreamReadsInChunks() =
        runBlocking {
            val stream = byteArrayOf(1, 2, 3, 4, 5).asNetworkDataStream()
            assertTrue(!stream.isClosedForRead)
            val buf = ByteArray(2)
            assertEquals(2, stream.read(buf))
            assertTrue(byteArrayOf(1, 2).contentEquals(buf))
            assertEquals(2, stream.read(buf, 0, 2))
            assertEquals(1, stream.read(buf))
            assertTrue(stream.isClosedForRead)
            assertEquals(-1, stream.read(buf))
            val empty = byteArrayOf().asNetworkDataStream()
            assertTrue(empty.isClosedForRead)
            assertEquals(-1, empty.read(ByteArray(4)))
            // Offset reads land at the requested position.
            val s2 = byteArrayOf(9, 8, 7).asNetworkDataStream()
            val big = ByteArray(5)
            assertEquals(3, s2.read(big, 1, 3))
            assertTrue(byteArrayOf(0, 9, 8, 7, 0).contentEquals(big))
        }

    @Test
    fun urlsHostAndAppendQuery() {
        assertEquals("api.example.com", Urls.host("https://api.example.com/path?q=1"))
        assertEquals("", Urls.host("not a url"))
        assertEquals("", Urls.host(""))
        assertEquals("https://x.example/p", Urls.appendQuery("https://x.example/p", emptyMap()))
        assertEquals("https://x.example/p?a=1", Urls.appendQuery("https://x.example/p", mapOf("a" to "1")))
        assertEquals(
            "https://x.example/p?z=9&a=1",
            Urls.appendQuery("https://x.example/p?z=9", mapOf("a" to "1")),
        )
        assertEquals(
            "https://x.example/p?q=hello+world",
            Urls.appendQuery("https://x.example/p?", mapOf("q" to "hello world")),
        )
    }

    @Test
    fun offlineBannerHiddenWhenOnline() {
        composeRule.setContent { OfflineBanner(online = true) }
        composeRule.onNodeWithText("No internet connection").assertDoesNotExist()
    }

    @Test
    fun offlineBannerShownWhenOffline() {
        composeRule.setContent { OfflineBanner(online = false) }
        composeRule.onNodeWithText("No internet connection").assertIsDisplayed()
    }

    @Test
    fun offlineAwareWrapsContent() {
        composeRule.setContent {
            OfflineAware { Text("Screen body") }
        }
        composeRule.onNodeWithText("Screen body").assertIsDisplayed()
    }
}
