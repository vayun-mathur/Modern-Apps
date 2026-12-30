package com.vayunmathur.appstore.data.accrescent

import com.google.protobuf.InvalidProtocolBufferException
import com.google.protobuf.MessageLite
import com.google.protobuf.Parser
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.RawResponse
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream

/** Standard gRPC canonical status codes (RFC / gRPC-over-HTTP/2 wire integers). */
object GrpcStatusCode {
    const val OK = 0
    const val CANCELLED = 1
    const val UNKNOWN = 2
    const val INVALID_ARGUMENT = 3
    const val DEADLINE_EXCEEDED = 4
    const val NOT_FOUND = 5
    const val ALREADY_EXISTS = 6
    const val PERMISSION_DENIED = 7
    const val RESOURCE_EXHAUSTED = 8
    const val FAILED_PRECONDITION = 9
    const val ABORTED = 10
    const val OUT_OF_RANGE = 11
    const val UNIMPLEMENTED = 12
    const val INTERNAL = 13
    const val UNAVAILABLE = 14
    const val DATA_LOSS = 15
    const val UNAUTHENTICATED = 16
}

/**
 * Raised when a unary gRPC-over-HTTP/2 RPC completes with a non-OK `grpc-status`, a non-200 HTTP
 * status, or a malformed gRPC response frame. Extends [IOException] so fail-soft network callers
 * treat RPC failures uniformly with transport errors.
 */
class GrpcStatusException(
    val code: Int,
    val grpcMessage: String,
    cause: Throwable? = null,
) : IOException(
        if (grpcMessage.isNotEmpty()) {
            "gRPC status $code: $grpcMessage"
        } else {
            "gRPC status $code"
        },
        cause,
    )

/**
 * Executes one unary gRPC HTTP/2 POST request and returns the raw response including HTTP/2
 * response trailers. Defaults to [NetworkClient.execute] over `:library:network`'s pooled HTTP/2
 * multiplexing engine.
 */
fun interface GrpcHttpTransport {
    suspend fun post(
        url: String,
        headers: Map<String, String>,
        body: ByteArray,
    ): RawResponse
}

/**
 * Pure-Kotlin unary gRPC-over-HTTP/2 client running directly on `:library:network`'s HTTP/2
 * multiplexing engine ([NetworkClient.execute]).
 *
 * Implements the gRPC-over-HTTP/2 unary wire protocol:
 * - Sends `POST <baseUrl>/<service>/<method>` with `content-type: application/grpc`,
 *   `te: trailers`, `grpc-accept-encoding: identity,gzip`, `accept-encoding: identity`,
 *   and a 5-byte Length-Prefixed-Message (LPM) request frame (`[0x00][4-byte BE length][bytes]`).
 * - Verifies HTTP `200` and `application/grpc` content-type, reads `grpc-status` and
 *   percent-decoded `grpc-message` from HTTP/2 trailing `HEADERS` (falling back to initial
 *   `HEADERS` for `Trailers-Only` responses), and deframes uncompressed (`0`) or gzip-compressed
 *   (`1` with `grpc-encoding: gzip`) LPM response payloads under a bounded size cap.
 */
class GrpcHttp2Client(
    baseUrl: String,
    private val transport: GrpcHttpTransport = defaultNetworkTransport(),
) {
    private val normalizedBaseUrl = baseUrl.trimEnd('/')

    /** Executes one unary protobuf RPC and returns the parsed response message. */
    suspend fun <Req : MessageLite, Resp : MessageLite> unary(
        service: String,
        method: String,
        request: Req,
        parser: Parser<Resp>,
    ): Resp {
        val url = "$normalizedBaseUrl/$service/$method"
        val framedRequest = encodeLpm(request.toByteArray())
        val response = transport.post(url, REQUEST_HEADERS, framedRequest)

        if (response.status != HTTP_OK) {
            throw GrpcStatusException(
                code = httpStatusToGrpcCode(response.status),
                grpcMessage = "HTTP ${response.status} ${response.statusMessage}".trim(),
            )
        }

        val contentType = response.header(HEADER_CONTENT_TYPE)
        if (!isGrpcContentType(contentType)) {
            throw GrpcStatusException(
                code = GrpcStatusCode.UNKNOWN,
                grpcMessage = "Unexpected gRPC content-type: ${contentType ?: "<missing>"}",
            )
        }

        // Trailers take precedence over initial headers; Trailers-Only responses carry
        // grpc-status and grpc-message in the initial HEADERS frame with END_STREAM.
        val rawStatus = response.trailer(HEADER_GRPC_STATUS) ?: response.header(HEADER_GRPC_STATUS)
        val rawMessage = response.trailer(HEADER_GRPC_MESSAGE) ?: response.header(HEADER_GRPC_MESSAGE)
        val decodedMessage = rawMessage?.let(::percentDecodeUtf8).orEmpty()
        val grpcCode =
            rawStatus?.trim()?.toIntOrNull()
                ?: throw GrpcStatusException(
                    code = GrpcStatusCode.UNKNOWN,
                    grpcMessage =
                        if (rawStatus == null) {
                            "Missing grpc-status trailer"
                        } else {
                            "Invalid grpc-status trailer: $rawStatus"
                        },
                )

        if (grpcCode != GrpcStatusCode.OK) {
            throw GrpcStatusException(grpcCode, decodedMessage)
        }

        val messageBytes = decodeLpm(response.bytes, response.header(HEADER_GRPC_ENCODING))
        return try {
            parser.parseFrom(messageBytes)
        } catch (e: InvalidProtocolBufferException) {
            throw GrpcStatusException(
                code = GrpcStatusCode.INTERNAL,
                grpcMessage = "Invalid protobuf response for $service/$method: ${e.message}",
                cause = e,
            )
        }
    }

    /** Companion holding LPM framing, gzip deframing, status mapping, and percent-decoding helpers. */
    companion object {
        private const val HTTP_OK = 200
        private const val HTTP_BAD_REQUEST = 400
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val HTTP_BAD_GATEWAY = 502
        private const val HTTP_SERVICE_UNAVAILABLE = 503
        private const val HTTP_GATEWAY_TIMEOUT = 504

        private const val LPM_HEADER_BYTES = 5
        private const val MAX_MESSAGE_BYTES = 16L * 1024L * 1024L
        private const val DECOMPRESS_BUFFER_BYTES = 8 * 1024
        private const val BYTE_MASK = 0xFF
        private const val BYTE_MASK_LONG = 0xFFL
        private const val ASCII_LIMIT = 0x80
        private const val SHIFT_24 = 24
        private const val SHIFT_16 = 16
        private const val SHIFT_8 = 8
        private const val SHIFT_4 = 4
        private const val HEX_ALPHA_OFFSET = 10

        private const val HEADER_CONTENT_TYPE = "content-type"
        private const val HEADER_GRPC_STATUS = "grpc-status"
        private const val HEADER_GRPC_MESSAGE = "grpc-message"
        private const val HEADER_GRPC_ENCODING = "grpc-encoding"
        private const val GRPC_CONTENT_TYPE = "application/grpc"

        private val REQUEST_HEADERS: Map<String, String> =
            mapOf(
                "content-type" to GRPC_CONTENT_TYPE,
                "te" to "trailers",
                "grpc-accept-encoding" to "identity,gzip",
                "accept-encoding" to "identity",
            )

        /** Default transport delegating directly to [NetworkClient.execute] over pooled HTTP/2. */
        fun defaultNetworkTransport(): GrpcHttpTransport =
            GrpcHttpTransport { url, headers, body ->
                NetworkClient.execute(
                    url = url,
                    method = "POST",
                    headers = headers,
                    body = body,
                    followRedirects = false,
                )
            }

        /** Frames [payload] into a 5-byte uncompressed gRPC Length-Prefixed-Message frame. */
        internal fun encodeLpm(payload: ByteArray): ByteArray {
            val len = payload.size
            val out = ByteArray(LPM_HEADER_BYTES + len)
            out[0] = 0
            out[1] = ((len ushr SHIFT_24) and BYTE_MASK).toByte()
            out[2] = ((len ushr SHIFT_16) and BYTE_MASK).toByte()
            out[3] = ((len ushr SHIFT_8) and BYTE_MASK).toByte()
            out[4] = (len and BYTE_MASK).toByte()
            System.arraycopy(payload, 0, out, LPM_HEADER_BYTES, len)
            return out
        }

        /** Validates and extracts the protobuf payload from a unary gRPC LPM response frame. */
        internal fun decodeLpm(
            bytes: ByteArray,
            grpcEncoding: String?,
        ): ByteArray {
            if (bytes.size < LPM_HEADER_BYTES) {
                throw GrpcStatusException(
                    GrpcStatusCode.INTERNAL,
                    "Truncated gRPC frame: expected at least $LPM_HEADER_BYTES bytes, got ${bytes.size}",
                )
            }
            val compressedFlag = bytes[0].toInt() and BYTE_MASK
            val msgLen =
                ((bytes[1].toLong() and BYTE_MASK_LONG) shl SHIFT_24) or
                    ((bytes[2].toLong() and BYTE_MASK_LONG) shl SHIFT_16) or
                    ((bytes[3].toLong() and BYTE_MASK_LONG) shl SHIFT_8) or
                    (bytes[4].toLong() and BYTE_MASK_LONG)
            if (msgLen > MAX_MESSAGE_BYTES) {
                throw GrpcStatusException(
                    GrpcStatusCode.RESOURCE_EXHAUSTED,
                    "gRPC message length $msgLen exceeds cap $MAX_MESSAGE_BYTES",
                )
            }
            val expectedTotal = LPM_HEADER_BYTES.toLong() + msgLen
            if (bytes.size.toLong() != expectedTotal) {
                throw GrpcStatusException(
                    GrpcStatusCode.INTERNAL,
                    "gRPC frame length mismatch: declared $msgLen bytes, body has ${bytes.size - LPM_HEADER_BYTES}",
                )
            }
            val rawPayload = bytes.copyOfRange(LPM_HEADER_BYTES, bytes.size)
            return when (compressedFlag) {
                0 -> rawPayload
                1 -> decompressPayload(rawPayload, grpcEncoding)
                else ->
                    throw GrpcStatusException(
                        GrpcStatusCode.INTERNAL,
                        "Invalid gRPC compression flag: $compressedFlag",
                    )
            }
        }

        private fun decompressPayload(
            compressed: ByteArray,
            grpcEncoding: String?,
        ): ByteArray {
            val encoding = grpcEncoding?.trim()?.lowercase()
            if (encoding != "gzip") {
                throw GrpcStatusException(
                    GrpcStatusCode.UNIMPLEMENTED,
                    "Unsupported grpc-encoding: ${grpcEncoding ?: "<missing>"}",
                )
            }
            val out = ByteArrayOutputStream()
            val buf = ByteArray(DECOMPRESS_BUFFER_BYTES)
            var total = 0L
            try {
                GZIPInputStream(ByteArrayInputStream(compressed)).use { gz ->
                    while (true) {
                        val n = gz.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_MESSAGE_BYTES) {
                            throw GrpcStatusException(
                                GrpcStatusCode.RESOURCE_EXHAUSTED,
                                "Decompressed gRPC message exceeds cap $MAX_MESSAGE_BYTES",
                            )
                        }
                        out.write(buf, 0, n)
                    }
                }
            } catch (e: GrpcStatusException) {
                throw e
            } catch (e: IOException) {
                throw GrpcStatusException(
                    GrpcStatusCode.INTERNAL,
                    "Failed to decompress gzip gRPC frame: ${e.message}",
                    e,
                )
            }
            return out.toByteArray()
        }

        /** True when [contentType] matches `application/grpc`, `application/grpc+...`, or `application/grpc;...`. */
        internal fun isGrpcContentType(contentType: String?): Boolean {
            if (contentType == null) return false
            val trimmed = contentType.trim().lowercase()
            if (trimmed == GRPC_CONTENT_TYPE) return true
            if (!trimmed.startsWith(GRPC_CONTENT_TYPE)) return false
            val next = trimmed[GRPC_CONTENT_TYPE.length]
            return next == '+' || next == ';'
        }

        /** Maps a non-200 HTTP status code to its canonical gRPC status code per the gRPC HTTP/2 spec. */
        internal fun httpStatusToGrpcCode(httpStatus: Int): Int =
            when (httpStatus) {
                HTTP_BAD_REQUEST -> GrpcStatusCode.INTERNAL
                HTTP_UNAUTHORIZED -> GrpcStatusCode.UNAUTHENTICATED
                HTTP_FORBIDDEN -> GrpcStatusCode.PERMISSION_DENIED
                HTTP_NOT_FOUND -> GrpcStatusCode.UNIMPLEMENTED
                HTTP_TOO_MANY_REQUESTS,
                HTTP_BAD_GATEWAY,
                HTTP_SERVICE_UNAVAILABLE,
                HTTP_GATEWAY_TIMEOUT,
                -> GrpcStatusCode.UNAVAILABLE
                else -> GrpcStatusCode.UNKNOWN
            }

        /**
         * Percent-decodes a gRPC `grpc-message` trailer value (UTF-8 `%XX` escapes only; literal
         * `+` stays `+`, and malformed `%` sequences are preserved verbatim without throwing).
         */
        internal fun percentDecodeUtf8(encoded: String): String {
            if ('%' !in encoded) return encoded
            val out = ByteArrayOutputStream(encoded.length)
            var i = 0
            while (i < encoded.length) {
                val ch = encoded[i]
                if (ch == '%' && i + 2 < encoded.length) {
                    val hi = hexNibble(encoded[i + 1])
                    val lo = hexNibble(encoded[i + 2])
                    if (hi >= 0 && lo >= 0) {
                        out.write((hi shl SHIFT_4) or lo)
                        i += 3
                        continue
                    }
                }
                if (ch.code < ASCII_LIMIT) {
                    out.write(ch.code)
                    i++
                } else {
                    val cp = encoded.codePointAt(i)
                    val charCount = Character.charCount(cp)
                    out.write(encoded.substring(i, i + charCount).toByteArray(Charsets.UTF_8))
                    i += charCount
                }
            }
            return out.toByteArray().toString(Charsets.UTF_8)
        }

        private fun hexNibble(ch: Char): Int =
            when (ch) {
                in '0'..'9' -> ch - '0'
                in 'a'..'f' -> ch - 'a' + HEX_ALPHA_OFFSET
                in 'A'..'F' -> ch - 'A' + HEX_ALPHA_OFFSET
                else -> -1
            }
    }
}
