package com.vayunmathur.appstore.data.accrescent

import app.accrescent.appstore.v1.GetAppPackageInfoRequest
import app.accrescent.appstore.v1.GetAppPackageInfoResponse
import app.accrescent.appstore.v1.PackageInfo
import com.vayunmathur.library.network.RawResponse
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pure-JVM unit tests for [GrpcHttp2Client] framing, status mapping, gzip, and percent-decoding. */
class GrpcHttp2ClientTest {
    private val sampleReq = GetAppPackageInfoRequest.newBuilder().setAppId("app.test").build()

    @Test
    fun `encodeLpm and decodeLpm round-trip uncompressed and gzipped payloads`() {
        val msg =
            GetAppPackageInfoResponse
                .newBuilder()
                .setPackageInfo(PackageInfo.newBuilder().setVersionCode(77L).setVersionName("2.1"))
                .build()
                .toByteArray()

        val rawFrame = GrpcHttp2Client.encodeLpm(msg)
        assertEquals(0, rawFrame[0].toInt())
        assertEquals(5 + msg.size, rawFrame.size)
        assertContentEquals(msg, GrpcHttp2Client.decodeLpm(rawFrame, grpcEncoding = null))

        val gzFrame = frameResponse(msg, gzip = true)
        assertEquals(1, gzFrame[0].toInt())
        assertContentEquals(msg, GrpcHttp2Client.decodeLpm(gzFrame, grpcEncoding = "gzip"))
    }

    @Test
    fun `non-200 HTTP status maps to canonical gRPC status codes`() =
        runBlocking {
            val cases =
                listOf(
                    400 to GrpcStatusCode.INTERNAL,
                    401 to GrpcStatusCode.UNAUTHENTICATED,
                    403 to GrpcStatusCode.PERMISSION_DENIED,
                    404 to GrpcStatusCode.UNIMPLEMENTED,
                    429 to GrpcStatusCode.UNAVAILABLE,
                    502 to GrpcStatusCode.UNAVAILABLE,
                    503 to GrpcStatusCode.UNAVAILABLE,
                    504 to GrpcStatusCode.UNAVAILABLE,
                    500 to GrpcStatusCode.UNKNOWN,
                )
            for ((httpStatus, expectedCode) in cases) {
                val client =
                    GrpcHttp2Client("https://example.test") { url, _, _ ->
                        RawResponse(httpStatus, "Err", ByteArray(0), emptyMap(), url)
                    }
                val ex =
                    assertFailsWith<GrpcStatusException> {
                        client.unary(
                            "accrescent.appstore.v1.AppService",
                            "GetAppPackageInfo",
                            sampleReq,
                            GetAppPackageInfoResponse.parser(),
                        )
                    }
                assertEquals(expectedCode, ex.code, "HTTP $httpStatus")
            }
        }

    @Test
    fun `invalid content-type and missing grpc-status fail closed`() =
        runBlocking {
            val badCtClient =
                GrpcHttp2Client("https://example.test") { url, _, _ ->
                    RawResponse(
                        200,
                        "OK",
                        ByteArray(0),
                        mapOf("content-type" to listOf("text/html")),
                        url,
                        mapOf("grpc-status" to listOf("0")),
                    )
                }
            val ctEx =
                assertFailsWith<GrpcStatusException> {
                    badCtClient.unary(
                        "accrescent.appstore.v1.AppService",
                        "GetAppPackageInfo",
                        sampleReq,
                        GetAppPackageInfoResponse.parser(),
                    )
                }
            assertEquals(GrpcStatusCode.UNKNOWN, ctEx.code)

            val missingStatusClient =
                GrpcHttp2Client("https://example.test") { url, _, _ ->
                    RawResponse(
                        200,
                        "OK",
                        GrpcHttp2Client.encodeLpm(ByteArray(0)),
                        mapOf("content-type" to listOf("application/grpc+proto")),
                        url,
                        emptyMap(),
                    )
                }
            val statusEx =
                assertFailsWith<GrpcStatusException> {
                    missingStatusClient.unary(
                        "accrescent.appstore.v1.AppService",
                        "GetAppPackageInfo",
                        sampleReq,
                        GetAppPackageInfoResponse.parser(),
                    )
                }
            assertEquals(GrpcStatusCode.UNKNOWN, statusEx.code)
        }

    @Test
    fun `malformed LPM frames and unsupported compression fail with typed gRPC errors`() {
        val truncated = assertFailsWith<GrpcStatusException> { GrpcHttp2Client.decodeLpm(byteArrayOf(0, 0, 0), null) }
        assertEquals(GrpcStatusCode.INTERNAL, truncated.code)

        val lengthMismatch =
            assertFailsWith<GrpcStatusException> {
                GrpcHttp2Client.decodeLpm(byteArrayOf(0, 0, 0, 0, 10, 1, 2), null)
            }
        assertEquals(GrpcStatusCode.INTERNAL, lengthMismatch.code)

        val badFlag =
            assertFailsWith<GrpcStatusException> {
                GrpcHttp2Client.decodeLpm(byteArrayOf(2, 0, 0, 0, 0), null)
            }
        assertEquals(GrpcStatusCode.INTERNAL, badFlag.code)

        val unsupportedEnc =
            assertFailsWith<GrpcStatusException> {
                GrpcHttp2Client.decodeLpm(byteArrayOf(1, 0, 0, 0, 1, 42), "snappy")
            }
        assertEquals(GrpcStatusCode.UNIMPLEMENTED, unsupportedEnc.code)

        val corruptGzip =
            assertFailsWith<GrpcStatusException> {
                GrpcHttp2Client.decodeLpm(byteArrayOf(1, 0, 0, 0, 2, 0x00, 0x01), "gzip")
            }
        assertEquals(GrpcStatusCode.INTERNAL, corruptGzip.code)
    }

    @Test
    fun `isGrpcContentType accepts grpc subtypes and rejects unrelated prefixes`() {
        assertTrue(GrpcHttp2Client.isGrpcContentType("application/grpc"))
        assertTrue(GrpcHttp2Client.isGrpcContentType("application/grpc+proto"))
        assertTrue(GrpcHttp2Client.isGrpcContentType("APPLICATION/GRPC; charset=utf-8"))
        assertFalse(GrpcHttp2Client.isGrpcContentType("application/grpc-web"))
        assertFalse(GrpcHttp2Client.isGrpcContentType("application/json"))
        assertFalse(GrpcHttp2Client.isGrpcContentType(null))
    }

    @Test
    fun `percentDecodeUtf8 decodes UTF-8 escapes and preserves literal plus and malformed escapes`() {
        assertEquals("no such app", GrpcHttp2Client.percentDecodeUtf8("no%20such%20app"))
        assertEquals("a+b = café", GrpcHttp2Client.percentDecodeUtf8("a+b%20=%20caf%C3%A9"))
        assertEquals("100%ZZ%", GrpcHttp2Client.percentDecodeUtf8("100%ZZ%"))
    }
}
