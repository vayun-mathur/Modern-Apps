package com.vayunmathur.appstore.data.play

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * End-to-end tests for [PlayHeaders], [PlayAuthClient], and [PlayDfeClient] over an in-memory
 * recording [PlayTransport] (zero external network).
 */
@RunWith(RobolectricTestRunner::class)
class PlayDfeClientTest {
    private data class RecordedCall(
        val method: String,
        val url: String,
        val headers: Map<String, String>,
        val params: Map<String, String> = emptyMap(),
        val body: ByteArray = ByteArray(0),
    )

    private class RecordingTransport(
        private val responder: (RecordedCall) -> PlayResponse,
    ) : PlayTransport {
        val calls = mutableListOf<RecordedCall>()
        override val responseCode: StateFlow<Int> = MutableStateFlow(200)

        private fun record(call: RecordedCall): PlayResponse {
            calls += call
            return responder(call)
        }

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
        ): PlayResponse = record(RecordedCall("GET", url, headers))

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            params: Map<String, String>,
        ): PlayResponse = record(RecordedCall("GET", url, headers, params = params))

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            paramString: String,
        ): PlayResponse = record(RecordedCall("GET", "$url$paramString", headers))

        override suspend fun getAuth(url: String): PlayResponse = record(RecordedCall("GET", url, emptyMap()))

        override suspend fun post(
            url: String,
            headers: Map<String, String>,
            params: Map<String, String>,
        ): PlayResponse = record(RecordedCall("POST", url, headers, params = params))

        override suspend fun post(
            url: String,
            headers: Map<String, String>,
            body: ByteArray,
        ): PlayResponse = record(RecordedCall("POST", url, headers, body = body))

        override suspend fun postAuth(
            url: String,
            body: ByteArray,
        ): PlayResponse = record(RecordedCall("POST", url, emptyMap(), body = body))
    }

    private fun sampleProps(): Properties =
        Properties().apply {
            setProperty("Build.FINGERPRINT", "google/tegu/tegu:15/BD4A.250405.003/13238919:user/release-keys")
            setProperty("Build.HARDWARE", "tegu")
            setProperty("Build.BRAND", "google")
            setProperty("Build.DEVICE", "tegu")
            setProperty("Build.MODEL", "Pixel 9a")
            setProperty("Build.MANUFACTURER", "Google")
            setProperty("Build.PRODUCT", "tegu")
            setProperty("Build.ID", "BD4A.250405.003")
            setProperty("Build.VERSION.SDK_INT", "35")
            setProperty("Build.VERSION.RELEASE", "15")
            setProperty("SimOperator", "38")
            setProperty("Vending.version", "84582130")
            setProperty("Vending.versionString", "45.8.21-31 [0] [PR] 747433787")
            setProperty("Platforms", "arm64-v8a")
            setProperty("GSF.version", "251333035")
        }

    private fun sampleAuth(): PlayAuthData =
        PlayAuthData
            .fromProperties(
                email = "anon@example.org",
                authToken = "bearer-secret",
                properties = sampleProps(),
                locale = Locale.US,
            ).copy(
                gsfId = "3a4b5c6d",
                deviceCheckInConsistencyToken = "consistency-1",
                deviceConfigToken = "cfg-tok-1",
                dfeCookie = "cookie-1",
            )

    private fun okProto(bytes: ByteArray) =
        PlayResponse(
            responseBytes = bytes,
            isSuccessful = true,
            code = 200,
            contentType = "application/x-protobuf",
        )

    private fun detailsWrapper(
        pkg: String,
        title: String,
    ): ByteArray =
        ProtoWriter()
            .apply {
                writeMessage(1) {
                    writeMessage(2) {
                        writeMessage(4) {
                            writeString(1, pkg)
                            writeInt32(3, 1)
                            writeString(5, title)
                        }
                    }
                }
            }.toByteArray()

    @Test
    fun `headers carry all required DFE tokens and auth headers`() {
        val auth = sampleAuth()
        val authHdrs = PlayHeaders.authHeaders(auth)
        assertEquals("com.google.android.gms", authHdrs["app"])
        assertEquals("GoogleAuth/1.4 (tegu BD4A.250405.003)", authHdrs["User-Agent"])
        assertEquals("3a4b5c6d", authHdrs["device"])

        val hdrs = PlayHeaders.defaultHeaders(auth)
        assertEquals("Bearer bearer-secret", hdrs["Authorization"])
        assertEquals("3a4b5c6d", hdrs["X-DFE-Device-Id"])
        assertEquals("en-US", hdrs["Accept-Language"])
        assertEquals("am-android-google", hdrs["X-DFE-Client-Id"])
        assertEquals("4", hdrs["X-DFE-Network-Type"])
        assertEquals("", hdrs["X-DFE-Content-Filters"])
        assertEquals("false", hdrs["X-Limit-Ad-Tracking-Enabled"])
        assertEquals("", hdrs["X-Ad-Id"])
        assertEquals("en_US", hdrs["X-DFE-UserLanguages"])
        assertEquals("timeoutMs=4000", hdrs["X-DFE-Request-Params"])
        assertEquals("38", hdrs["X-DFE-MCCMNC"])
        assertEquals("consistency-1", hdrs["X-DFE-Device-Checkin-Consistency-Token"])
        assertEquals("cfg-tok-1", hdrs["X-DFE-Device-Config-Token"])
        assertEquals("cookie-1", hdrs["X-DFE-Cookie"])
        assertTrue(hdrs["X-DFE-Encoded-Targets"].orEmpty().startsWith("CAESN/qigQYC"))
        assertTrue(hdrs["X-DFE-Phenotype"].orEmpty().startsWith("H4sIAAAAAAAAAB3OO3Kj"))
        assertTrue(hdrs["User-Agent"].orEmpty().startsWith("Android-Finsky/45.8.21-31"))
    }

    @Test
    fun `auth client runs checkin, uploadDeviceConfig, toc with acceptTos, and isValid`() =
        runBlocking {
            val transport =
                RecordingTransport { call ->
                    when {
                        call.url.endsWith("/checkin") ->
                            okProto(
                                ProtoWriter()
                                    .apply {
                                        writeFixed64(7, 0x1234abcdL)
                                        writeFixed64(8, 999L)
                                        writeString(12, "checkin-consistency")
                                    }.toByteArray(),
                            )
                        call.url.endsWith("/uploadDeviceConfig") ->
                            okProto(
                                ProtoWriter()
                                    .apply {
                                        writeMessage(1) { writeMessage(28) { writeString(1, "device-cfg-token") } }
                                    }.toByteArray(),
                            )
                        call.url.endsWith("/toc") ->
                            okProto(
                                ProtoWriter()
                                    .apply {
                                        writeMessage(1) {
                                            writeMessage(6) {
                                                writeString(3, "Accept Play Terms")
                                                writeString(7, "tos-token-42")
                                                writeString(22, "dfe-cookie-99")
                                            }
                                        }
                                    }.toByteArray(),
                            )
                        call.url.endsWith("/acceptTos") -> okProto(ByteArray(0))
                        call.url.endsWith("/details") -> okProto(detailsWrapper("com.google.android.apps.maps", "Maps"))
                        else -> PlayResponse(isSuccessful = false, code = 404)
                    }
                }

            val authClient = PlayAuthClient(transport)
            val built =
                authClient.build(
                    email = "anon@example.org",
                    token = "auth-tok",
                    isAnonymous = true,
                    properties = sampleProps(),
                    locale = Locale.US,
                )
            assertEquals("1234abcd", built.gsfId)
            assertEquals("checkin-consistency", built.deviceCheckInConsistencyToken)
            assertEquals("device-cfg-token", built.deviceConfigToken)
            assertEquals("dfe-cookie-99", built.dfeCookie)

            // Verify checkin headers and acceptTos parameters
            val checkinCall = transport.calls[0]
            assertEquals("application/x-protobuffer", checkinCall.headers["Content-Type"])
            assertEquals("android.clients.google.com", checkinCall.headers["Host"])
            val acceptCall = transport.calls.first { it.url.endsWith("/acceptTos") }
            assertEquals("tos-token-42", acceptCall.params["tost"])
            assertEquals("false", acceptCall.params["toscme"])

            assertTrue(authClient.isValid(built))
            assertFalse(authClient.isValid(built, packageName = "com.example.wrong"))
        }

    private fun streamClusterWrapper(
        title: String,
        pkg: String,
        appTitle: String,
        nextPage: String = "",
    ): ByteArray =
        ProtoWriter()
            .apply {
                writeMessage(1) {
                    writeMessage(1) {
                        writeMessage(2) {
                            if (nextPage.isNotBlank()) writeMessage(12) { writeString(2, nextPage) }
                            writeMessage(11) {
                                writeString(5, title)
                                writeMessage(11) {
                                    writeString(1, pkg)
                                    writeInt32(3, 1)
                                    writeString(5, appTitle)
                                }
                            }
                        }
                    }
                }
            }.toByteArray()

    @Test
    fun `dfe client handles details, bulkDetails, and search pagination with prefetch`() =
        runBlocking {
            val searchPage1 =
                ProtoWriter()
                    .apply {
                        writeMessage(3) {
                            writeBytes(
                                2,
                                streamClusterWrapper("Results", "com.page1", "Page 1", "search?q=maps&o=20"),
                            )
                        }
                    }.toByteArray()
            val transport =
                RecordingTransport { call ->
                    when {
                        call.url.endsWith("/details") -> okProto(detailsWrapper("com.example.app", "Example"))
                        call.url.endsWith("/bulkDetails") ->
                            okProto(
                                ProtoWriter()
                                    .apply {
                                        writeMessage(1) {
                                            writeMessage(19) {
                                                writeMessage(1) {
                                                    writeMessage(1) {
                                                        writeString(1, "com.a")
                                                        writeString(5, "A")
                                                    }
                                                }
                                            }
                                        }
                                    }.toByteArray(),
                            )
                        call.url.endsWith("/search") -> okProto(searchPage1)
                        call.url.contains("o=20") -> okProto(streamClusterWrapper("Page 2", "com.page2", "Page 2"))
                        else -> PlayResponse(isSuccessful = false, code = 404)
                    }
                }

            val client = PlayDfeClient(sampleAuth(), transport)
            assertEquals("Example", assertNotNull(client.details("com.example.app")).displayName)
            assertEquals(listOf("com.a"), client.bulkDetails(listOf("com.a")).map { it.packageName })

            val page1 = client.search("maps")
            assertEquals("search?q=maps&o=20", page1.nextPageUrl)
            assertEquals(
                listOf("com.page1"),
                page1.clusters
                    .single()
                    .apps
                    .map { it.packageName },
            )
            val page2 = client.search("maps", page1.nextPageUrl)
            assertEquals(
                listOf("com.page2"),
                page2.clusters
                    .single()
                    .apps
                    .map { it.packageName },
            )
        }

    @Test
    fun `dfe client handles homeClusters and topCharts with legacy user agent override`() =
        runBlocking {
            val topChartBytes =
                ProtoWriter()
                    .apply {
                        writeMessage(1) {
                            writeMessage(1) {
                                writeMessage(2) {
                                    writeString(5, "Top Free")
                                    writeMessage(11) {
                                        writeString(1, "com.top1")
                                        writeInt32(3, 1)
                                        writeString(5, "Top One")
                                    }
                                }
                            }
                        }
                    }.toByteArray()
            val transport =
                RecordingTransport { call ->
                    when {
                        call.url.endsWith("/getHomeStream") ->
                            okProto(streamClusterWrapper("Recommended", "com.home", "Home App"))
                        call.url.endsWith("/listTopChartItems") -> okProto(topChartBytes)
                        else -> PlayResponse(isSuccessful = false, code = 404)
                    }
                }

            val client = PlayDfeClient(sampleAuth(), transport)
            val home = client.homeClusters(PlayStreamCategory.APPLICATION)
            assertEquals("Recommended", home.clusters.single().title)
            val homeCall = transport.calls.first { it.url.endsWith("/getHomeStream") }
            assertEquals("APPLICATION", homeCall.params["cat"])

            val top = client.topCharts(PlayTopChartType.APPLICATION, PlayTopChart.TOP_SELLING_FREE)
            assertEquals(listOf("com.top1"), top.apps.map { it.packageName })
            val topCall = transport.calls.first { it.url.endsWith("/listTopChartItems") }
            assertEquals(PlayHeaders.LEGACY_USER_AGENT, topCall.headers["User-Agent"])
            assertEquals("apps_topselling_free", topCall.params["stcid"])
            assertEquals("APPLICATION", topCall.params["scat"])
        }

    @Test
    fun `purchase runs acquire, purchase with dtok, and delivery, mapping status and http errors`() =
        runBlocking {
            var deliveryStatus = 1
            val transport =
                RecordingTransport { call ->
                    when {
                        call.url.endsWith("/acquire") -> okProto(ByteArray(0))
                        call.url.endsWith("/purchase") ->
                            okProto(
                                ProtoWriter()
                                    .apply {
                                        writeMessage(1) { writeMessage(4) { writeString(55, "tok-delivery") } }
                                    }.toByteArray(),
                            )
                        call.url.endsWith("/delivery") ->
                            okProto(
                                ProtoWriter()
                                    .apply {
                                        writeMessage(1) {
                                            writeMessage(21) {
                                                writeInt32(1, deliveryStatus)
                                                if (deliveryStatus == 1) {
                                                    writeMessage(2) {
                                                        writeVarint(1, 1024L)
                                                        writeString(3, "https://cdn.example/base.apk")
                                                    }
                                                }
                                            }
                                        }
                                    }.toByteArray(),
                            )
                        else -> PlayResponse(isSuccessful = false, code = 404)
                    }
                }

            val client = PlayDfeClient(sampleAuth(), transport)
            val files = client.purchase("com.example.buy", versionCode = 77L, offerType = 1, certHash = "cert-b64")
            assertEquals(1, files.size)
            assertEquals("com.example.buy.apk", files[0].name)

            val deliveryCall = transport.calls.last { it.url.endsWith("/delivery") }
            assertEquals("tok-delivery", deliveryCall.params["dtok"])
            assertEquals("cert-b64", deliveryCall.params["ch"])
            assertEquals("77", deliveryCall.params["vc"])
            assertEquals("1", deliveryCall.params["ot"])

            deliveryStatus = 2
            assertFailsWith<PlayException.AppNotSupported> { client.purchase("com.example.buy", 77L) }
            deliveryStatus = 9
            assertFailsWith<PlayException.AppNotSupported> { client.purchase("com.example.buy", 77L) }
            deliveryStatus = 3
            assertFailsWith<PlayException.AppNotPurchased> { client.purchase("com.example.buy", 77L) }
            deliveryStatus = 7
            assertFailsWith<PlayException.AppRemoved> { client.purchase("com.example.buy", 77L) }
            deliveryStatus = 42
            val unk = assertFailsWith<PlayException.Unknown> { client.purchase("com.example.buy", 77L) }
            assertEquals(42, unk.code)
        }

    @Test
    fun `bytesOrThrow maps HTTP status codes and extracts protobuf ServerResponse errors`() {
        val protoErr =
            ProtoWriter()
                .apply {
                    writeMessage(2) { writeString(2, "Account requires verification") }
                }.toByteArray()

        val authEx =
            assertFailsWith<PlayException.AuthException> {
                PlayDfeClient.bytesOrThrow(
                    PlayResponse(
                        isSuccessful = false,
                        code = 401,
                        errorBytes = protoErr,
                        contentType = "application/x-protobuf",
                    ),
                )
            }
        assertEquals(401, authEx.code)
        assertEquals("Account requires verification", authEx.message)

        assertFailsWith<PlayException.AuthException> {
            PlayDfeClient.bytesOrThrow(PlayResponse(isSuccessful = false, code = 403, errorString = "Forbidden"))
        }
        assertFailsWith<PlayException.NotFound> {
            PlayDfeClient.bytesOrThrow(PlayResponse(isSuccessful = false, code = 404, errorString = "Not Found"))
        }
        assertFailsWith<PlayException.Server> {
            PlayDfeClient.bytesOrThrow(PlayResponse(isSuccessful = false, code = 500, errorString = "ISE"))
        }
        val rate =
            assertFailsWith<PlayException.Unknown> {
                PlayDfeClient.bytesOrThrow(PlayResponse(isSuccessful = false, code = 429, errorString = "Too Many"))
            }
        assertEquals(429, rate.code)
    }
}
