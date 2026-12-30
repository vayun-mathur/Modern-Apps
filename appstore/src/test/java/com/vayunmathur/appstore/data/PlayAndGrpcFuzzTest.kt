package com.vayunmathur.appstore.data

import android.util.Base64
import app.accrescent.appstore.v1.GetAppPackageInfoResponse
import app.accrescent.appstore.v1.PackageInfo
import com.vayunmathur.appstore.data.accrescent.GrpcHttp2Client
import com.vayunmathur.appstore.data.accrescent.GrpcStatusCode
import com.vayunmathur.appstore.data.accrescent.GrpcStatusException
import com.vayunmathur.appstore.data.play.PlayItemDecoder
import com.vayunmathur.appstore.data.play.PlayProtoCodec
import com.vayunmathur.appstore.data.play.ProtoReader
import com.vayunmathur.appstore.data.play.ProtoWire
import com.vayunmathur.appstore.data.play.ProtoWriter
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.fail

/**
 * Deterministic Jazzer/libFuzzer-style fuzz harness and security regression suite for `:appstore`'s
 * Play protobuf wire/codec/item decoders ([ProtoReader], [PlayProtoCodec], [PlayItemDecoder]) and
 * Accrescent gRPC-over-HTTP/2 LPM/gzip deframer ([GrpcHttp2Client]).
 */
@RunWith(RobolectricTestRunner::class)
class PlayAndGrpcFuzzTest {
    private val fuzzIters: Int =
        System.getProperty("fuzz.iters")?.toIntOrNull()
            ?: System.getenv("FUZZ_ITERS")?.toIntOrNull()
            ?: DEFAULT_FUZZ_ITERS

    @Test
    fun fuzzPlayProtoWireAndCodecs() {
        val seeds = buildPlaySeeds()
        seeds.forEach(::fuzzOnePlayProto)
        val rng = Random(SEED_PLAY)
        repeat(fuzzIters) { fuzzOnePlayProto(mutate(seeds, rng)) }
    }

    @Test
    fun fuzzGrpcLpmAndGzipDeframer() {
        val seeds = buildGrpcSeeds()
        seeds.forEach(::fuzzOneGrpcDeframer)
        val rng = Random(SEED_GRPC)
        repeat(fuzzIters) { fuzzOneGrpcDeframer(mutate(seeds, rng)) }
    }

    @Test
    fun fuzzCombinedEntryPoint() {
        val seeds = buildPlaySeeds() + buildGrpcSeeds()
        val rng = Random(SEED_COMBINED)
        val combinedIters = (fuzzIters / COMBINED_DIVISOR).coerceAtLeast(MIN_COMBINED_ITERS)
        repeat(combinedIters) { fuzzOne(mutate(seeds, rng)) }
    }

    @Test
    fun regressionDeeplyNestedPreFetchRejectsWithoutStackOverflow() {
        val deepPreFetch = buildNestedPreFetchWrapper(depth = 2_500)
        assertFailsWith<IOException> { PlayProtoCodec.decodeDetailsResponse(deepPreFetch) }
        assertFailsWith<IOException> { PlayProtoCodec.decodeBulkDetailsResponse(deepPreFetch) }
        assertFailsWith<IOException> { PlayProtoCodec.decodeStreamBundle(deepPreFetch, preferPrefetch = true) }
        assertFailsWith<IOException> { PlayProtoCodec.decodeDeliveryResponse(deepPreFetch, "com.example.bomb") }
        assertFailsWith<IOException> { PlayProtoCodec.decodeTocResponse(deepPreFetch) }
        assertFailsWith<IOException> { PlayProtoCodec.decodeBuyResponse(deepPreFetch) }
        assertFailsWith<IOException> { PlayProtoCodec.decodeUploadDeviceConfigResponse(deepPreFetch) }
    }

    @Test
    fun regressionGzipDecompressionBombRejectedWithResourceExhausted() {
        val bombFrame = buildGzipBombLpmFrame(uncompressedBytes = 64 * 1024 * 1024)
        val ex =
            assertFailsWith<GrpcStatusException> {
                GrpcHttp2Client.decodeLpm(bombFrame, grpcEncoding = "gzip")
            }
        assertEquals(GrpcStatusCode.RESOURCE_EXHAUSTED, ex.code)
    }

    @Test
    fun regressionProto2DeepGroupAndHugeVarintLengthRejected() {
        val deepGroups = ByteArray(64) { ((1 shl 3) or ProtoWire.START_GROUP).toByte() }
        assertFailsWith<IOException> {
            val r = ProtoReader(deepGroups)
            r.forEachField { f, w -> r.skipField(f, w) }
        }
        assertFailsWith<IOException> {
            PlayItemDecoder.decodeItem(ProtoReader(buildNestedSubItemBytes(depth = 64)))
        }
        val overlongVarint = ByteArray(14) { 0x80.toByte() }.apply { this[0] = 0x08 }
        assertFailsWith<IOException> { PlayProtoCodec.decodeCheckinResponse(overlongVarint) }

        val hugeLengths = listOf("0a ffffffff07", "0a ffffffff0f", "0a ffffffffffffffffff01").map(::hex)
        for (input in hugeLengths) {
            assertFailsWith<IOException> { PlayProtoCodec.decodeDetailsResponse(input) }
        }
        assertFailsWith<IOException> { PlayProtoCodec.decodeCheckinResponse(hex("0e")) }
        assertFailsWith<IOException> { PlayProtoCodec.decodeCheckinResponse(hex("0f")) }
    }

    companion object {
        private const val DEFAULT_FUZZ_ITERS = 5_000
        private const val COMBINED_DIVISOR = 5
        private const val MIN_COMBINED_ITERS = 500
        private const val MAX_MUTATED_BYTES = 4_096
        private const val ROUND_TRIP_CAP_BYTES = 64 * 1024
        private const val SEED_PLAY = 0x5EED_A995L
        private const val SEED_GRPC = 0x5EED_A996L
        private const val SEED_COMBINED = 0x5EED_A997L

        private val INTERESTING_BYTES = hex("000102080a0b0c0d0e0f121a1f7f808bfeff")

        private val INTERESTING_CHUNKS =
            listOf(
                hex("ffffffff07"),
                hex("ffffffff0f"),
                hex("7fffffff"),
                hex("ffffffff"),
                ByteArray(12) { 0x80.toByte() },
                hex("1f8b0800"),
            )

        /** Jazzer/libFuzzer-style entry point exercising both Play protobuf and gRPC deframer targets. */
        @JvmStatic
        fun fuzzOne(data: ByteArray) {
            fuzzOnePlayProto(data)
            fuzzOneGrpcDeframer(data)
        }

        /** Jazzer/libFuzzer-style entry point for [ProtoReader], [PlayProtoCodec], and [PlayItemDecoder]. */
        @JvmStatic
        fun fuzzOnePlayProto(data: ByteArray) {
            allowOnly<IOException>("ProtoReader.skipField", data) {
                val reader = ProtoReader(data)
                reader.forEachField { f, w -> reader.skipField(f, w) }
            }
            allowOnly<IOException>("PlayItemDecoder.decodeItem", data) {
                val item = PlayItemDecoder.decodeItem(ProtoReader(data))
                item.toPlayApp()
                PlayItemDecoder.listItemsToStreamBundle(listOf(item))
                PlayItemDecoder.searchItemsToStreamBundle(listOf(item), "")
            }
            allowOnly<IOException>("decodeCheckinResponse", data) { PlayProtoCodec.decodeCheckinResponse(data) }
            allowOnly<IOException>("decodeUploadDeviceConfigResponse", data) {
                PlayProtoCodec.decodeUploadDeviceConfigResponse(data)
            }
            allowOnly<IOException>("decodeTocResponse", data) { PlayProtoCodec.decodeTocResponse(data) }
            allowOnly<IOException>("decodeBuyResponse", data) { PlayProtoCodec.decodeBuyResponse(data) }
            allowOnly<IOException>("decodeDeliveryResponse", data) {
                PlayProtoCodec.decodeDeliveryResponse(data, "com.example.fuzz")
            }
            allowOnly<IOException>("decodeDetailsResponse", data) { PlayProtoCodec.decodeDetailsResponse(data) }
            allowOnly<IOException>("decodeBulkDetailsResponse", data) { PlayProtoCodec.decodeBulkDetailsResponse(data) }
            allowOnly<IOException>("decodeStreamBundle(false)", data) {
                PlayProtoCodec.decodeStreamBundle(data, preferPrefetch = false)
            }
            allowOnly<IOException>("decodeStreamBundle(true)", data) {
                PlayProtoCodec.decodeStreamBundle(data, preferPrefetch = true)
            }
            allowOnly<IOException>("decodeAcquireResponse", data) { PlayProtoCodec.decodeAcquireResponse(data) }

            noThrow("decodeServerError", data) { PlayProtoCodec.decodeServerError(data) }
            noThrow("parseInstalls", data) { PlayItemDecoder.parseInstalls(String(data, Charsets.UTF_8)) }
        }

        /** Jazzer/libFuzzer-style entry point for [GrpcHttp2Client]'s LPM and gzip deframer. */
        @JvmStatic
        fun fuzzOneGrpcDeframer(data: ByteArray) {
            for (encoding in listOf(null, "gzip", "identity", "GZIP", "snappy")) {
                allowOnly<GrpcStatusException>("decodeLpm($encoding)", data) {
                    GrpcHttp2Client.decodeLpm(data, grpcEncoding = encoding)
                }
            }
            val asText = String(data, Charsets.UTF_8)
            noThrow("percentDecodeUtf8", data) { GrpcHttp2Client.percentDecodeUtf8(asText) }
            noThrow("isGrpcContentType", data) { GrpcHttp2Client.isGrpcContentType(asText) }

            if (data.size <= ROUND_TRIP_CAP_BYTES) {
                noThrow("encodeLpm/decodeLpm round-trip", data) {
                    val framed = GrpcHttp2Client.encodeLpm(data)
                    assertContentEquals(data, GrpcHttp2Client.decodeLpm(framed, grpcEncoding = null))
                }
            }
        }

        private inline fun <reified E : Throwable> allowOnly(
            label: String,
            data: ByteArray,
            block: () -> Unit,
        ) {
            try {
                block()
            } catch (t: Throwable) {
                if (t !is E) {
                    fail("$label threw unexpected ${t::class.java.name} on ${data.size}B input: ${t.message}", t)
                }
            }
        }

        private inline fun noThrow(
            label: String,
            data: ByteArray,
            block: () -> Unit,
        ) {
            try {
                block()
            } catch (t: Throwable) {
                fail("$label threw unexpected ${t::class.java.name} on ${data.size}B input: ${t.message}", t)
            }
        }

        private fun hex(encoded: String): ByteArray {
            val clean = encoded.replace(" ", "")
            return ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        }

        private fun randomByte(rng: Random): Byte =
            if (rng.nextBoolean()) INTERESTING_BYTES[rng.nextInt(INTERESTING_BYTES.size)] else rng.nextInt(256).toByte()

        private fun mutate(
            corpus: List<ByteArray>,
            rng: Random,
        ): ByteArray {
            var buf = corpus[rng.nextInt(corpus.size)].copyOf()
            if (buf.size > MAX_MUTATED_BYTES) {
                buf = buf.copyOfRange(0, rng.nextInt(1, MAX_MUTATED_BYTES + 1))
            }
            repeat(rng.nextInt(1, 5)) { buf = applyMutationOp(buf, corpus, rng) }
            return buf
        }

        private fun applyMutationOp(
            buf: ByteArray,
            corpus: List<ByteArray>,
            rng: Random,
        ): ByteArray =
            when (rng.nextInt(8)) {
                0 -> flipBit(buf, rng)
                1 -> replaceByte(buf, rng)
                2 -> insertBytes(buf, rng)
                3 -> deleteSlice(buf, rng)
                4 -> duplicateSlice(buf, rng)
                5 -> overwriteChunk(buf, rng)
                6 -> splice(buf, corpus[rng.nextInt(corpus.size)], rng)
                else -> if (buf.isEmpty()) buf else buf.copyOfRange(0, rng.nextInt(buf.size + 1))
            }

        private fun flipBit(
            buf: ByteArray,
            rng: Random,
        ): ByteArray {
            if (buf.isEmpty()) return byteArrayOf(randomByte(rng))
            val idx = rng.nextInt(buf.size)
            buf[idx] = (buf[idx].toInt() xor (1 shl rng.nextInt(8))).toByte()
            return buf
        }

        private fun replaceByte(
            buf: ByteArray,
            rng: Random,
        ): ByteArray {
            if (buf.isEmpty()) return byteArrayOf(randomByte(rng))
            buf[rng.nextInt(buf.size)] = randomByte(rng)
            return buf
        }

        private fun insertBytes(
            buf: ByteArray,
            rng: Random,
        ): ByteArray {
            val insertLen = rng.nextInt(1, 9)
            if (buf.size + insertLen > MAX_MUTATED_BYTES) return buf
            val pos = rng.nextInt(buf.size + 1)
            val out = ByteArray(buf.size + insertLen)
            System.arraycopy(buf, 0, out, 0, pos)
            for (j in 0 until insertLen) out[pos + j] = randomByte(rng)
            System.arraycopy(buf, pos, out, pos + insertLen, buf.size - pos)
            return out
        }

        private fun deleteSlice(
            buf: ByteArray,
            rng: Random,
        ): ByteArray {
            if (buf.isEmpty()) return buf
            val start = rng.nextInt(buf.size)
            val delLen = rng.nextInt(1, minOf(16, buf.size - start) + 1)
            val out = ByteArray(buf.size - delLen)
            System.arraycopy(buf, 0, out, 0, start)
            System.arraycopy(buf, start + delLen, out, start, buf.size - start - delLen)
            return out
        }

        private fun duplicateSlice(
            buf: ByteArray,
            rng: Random,
        ): ByteArray {
            if (buf.isEmpty() || buf.size >= MAX_MUTATED_BYTES) return buf
            val start = rng.nextInt(buf.size)
            val chunkLen = rng.nextInt(1, minOf(32, buf.size - start) + 1)
            val extra = minOf(chunkLen * rng.nextInt(1, 5), MAX_MUTATED_BYTES - buf.size)
            val out = ByteArray(buf.size + extra)
            System.arraycopy(buf, 0, out, 0, buf.size)
            for (j in 0 until extra) out[buf.size + j] = buf[start + (j % chunkLen)]
            return out
        }

        private fun overwriteChunk(
            buf: ByteArray,
            rng: Random,
        ): ByteArray {
            val chunk = INTERESTING_CHUNKS[rng.nextInt(INTERESTING_CHUNKS.size)]
            if (buf.size < chunk.size) return chunk.copyOf()
            System.arraycopy(chunk, 0, buf, rng.nextInt(buf.size - chunk.size + 1), chunk.size)
            return buf
        }

        private fun splice(
            left: ByteArray,
            right: ByteArray,
            rng: Random,
        ): ByteArray {
            val leftLen = if (left.isEmpty()) 0 else rng.nextInt(left.size + 1)
            val rightStart = if (right.isEmpty()) 0 else rng.nextInt(right.size + 1)
            val rightLen = minOf(right.size - rightStart, MAX_MUTATED_BYTES - leftLen).coerceAtLeast(0)
            val out = ByteArray(leftLen + rightLen)
            System.arraycopy(left, 0, out, 0, leftLen)
            System.arraycopy(right, rightStart, out, leftLen, rightLen)
            return out
        }

        private fun buildPlaySeeds(): List<ByteArray> =
            buildList {
                add(ByteArray(0))
                (
                    "00,08,0a,0b,0c,0e,0f,ff,08 80,0a ffffffff07,0a ffffffff0f," +
                        "0a ffffffffffffffffff01,0e 01,0f 01,0d 0102,09 010203,13 1c"
                ).split(",").mapTo(this, ::hex)
                add(ByteArray(12) { 0x80.toByte() }.apply { this[0] = 0x08 })
                add(buildValidNestedGroups(depth = 8))
                add(ByteArray(40) { ((1 shl 3) or ProtoWire.START_GROUP).toByte() })
                add(buildNestedSubItemBytes(depth = 40))
                add(buildNestedPreFetchWrapper(depth = 40))
                add(
                    proto {
                        writeFixed64(7, 0x3a4b5c6d7e8f1234L)
                        writeFixed64(8, 0x1122334455667788L)
                        writeString(12, "consistency-tok")
                    },
                )
                add(
                    proto {
                        writeMessage(1) {
                            writeMessage(28) { writeString(1, "cfg-tok") }
                            writeMessage(6) {
                                writeString(3, "Terms")
                                writeString(7, "tos-tok")
                                writeString(22, "cookie-val")
                            }
                            writeMessage(4) { writeString(55, "delivery-tok") }
                            writeMessage(19) {
                                writeMessage(1) {
                                    writeMessage(1) {
                                        writeString(1, "com.example.bulk")
                                        writeString(5, "Bulk App")
                                    }
                                }
                            }
                        }
                    },
                )
                add(buildValidDeliverySeed())
                add(buildValidDetailsSeed())
                add(buildValidStreamSeed())
                add(
                    proto {
                        writeMessage(1) {
                            writeMessage(94) { writeMessage(3) { writeMessage(15) { writeInt32(1, 1) } } }
                        }
                    },
                )
                add(proto { writeMessage(2) { writeString(2, "DF-DFERH-01") } })
            }

        private fun proto(block: ProtoWriter.() -> Unit): ByteArray = ProtoWriter().apply(block).toByteArray()

        private fun buildValidDeliverySeed(): ByteArray {
            val sha1 = Base64.encodeToString(ByteArray(20) { it.toByte() }, Base64.URL_SAFE or Base64.NO_WRAP)
            return proto {
                writeMessage(1) {
                    writeMessage(21) {
                        writeInt32(1, 1)
                        writeMessage(2) {
                            writeVarint(1, 4096L)
                            writeString(2, sha1)
                            writeString(3, "https://cdn.example/base.apk")
                            writeString(19, "not!valid!base64")
                            writeMessage(4) {
                                writeInt32(1, 0)
                                writeInt32(2, 7)
                                writeVarint(3, 1024L)
                                writeString(4, "https://cdn.example/main.obb")
                                writeString(8, sha1)
                            }
                            writeMessage(15) {
                                writeString(1, "config.arm64")
                                writeVarint(2, 2048L)
                                writeString(4, sha1)
                                writeString(5, "https://cdn.example/split.apk")
                            }
                        }
                    }
                }
            }
        }

        private fun buildValidDetailsSeed(): ByteArray =
            proto {
                writeMessage(1) {
                    writeMessage(2) {
                        writeMessage(4) {
                            writeString(1, "com.example.rich")
                            writeInt32(3, 1)
                            writeString(5, "Rich App")
                            writeMessage(8) {
                                writeVarint(1, 0L)
                                writeInt32(8, 1)
                            }
                            writeMessage(10) {
                                writeInt32(1, 4)
                                writeGroup(2) {
                                    writeInt32(3, 512)
                                    writeInt32(4, 512)
                                }
                                writeString(5, "https://cdn.example/icon.png")
                            }
                            writeMessage(13) {
                                writeMessage(1) {
                                    writeString(1, "Dev")
                                    writeVarint(3, 42L)
                                    writeString(13, "1,000,000+")
                                    writeMessage(22) { writeString(2, "ab".repeat(32)) }
                                    writeInt32(32, 35)
                                }
                            }
                            writeMessage(14) {
                                writeFloat(2, 4.5f)
                                writeVarint(8, 99L)
                            }
                            writeMessage(15) {
                                writeString(18, "https://example.org/privacy")
                                writeMessage(94) {
                                    writeMessage(1) {
                                        writeMessage(4) {
                                            writeInt32(1, 1)
                                            writeString(5, "https://cdn.example/shot.png")
                                        }
                                    }
                                }
                            }
                            writeMessage(50) { writeString(1, "Everyone") }
                        }
                    }
                }
            }

        private fun buildValidStreamSeed(): ByteArray =
            proto {
                writeMessage(3) {
                    writeMessage(2) {
                        writeMessage(1) {
                            writeMessage(1) {
                                writeMessage(2) {
                                    writeString(5, "Root")
                                    writeMessage(12) { writeString(2, "next?p=2") }
                                    writeMessage(11) {
                                        writeString(5, "Cluster")
                                        writeMessage(11) {
                                            writeString(1, "com.example.app")
                                            writeInt32(3, 1)
                                            writeString(5, "App")
                                        }
                                    }
                                }
                            }
                            writeMessage(5) {
                                writeMessage(5) {
                                    writeString(1, "com.example.search")
                                    writeInt32(3, 1)
                                }
                                writeString(10, "search?p=2")
                            }
                        }
                    }
                }
            }

        private fun buildValidNestedGroups(depth: Int): ByteArray =
            proto {
                fun emit(level: Int) {
                    if (level == 0) writeInt32(1, 42) else writeGroup(level) { emit(level - 1) }
                }
                emit(depth)
            }

        private fun buildNestedSubItemBytes(depth: Int): ByteArray {
            var current = proto { writeString(1, "leaf") }
            repeat(depth) { current = proto { writeBytes(11, current) } }
            return current
        }

        private fun buildNestedPreFetchWrapper(depth: Int): ByteArray {
            var current = proto { writeMessage(1) { writeMessage(2) { writeMessage(4) { writeString(1, "leaf") } } } }
            repeat(depth) {
                val inner = current
                current = proto { writeMessage(3) { writeBytes(2, inner) } }
            }
            return current
        }

        private fun buildGrpcSeeds(): List<ByteArray> {
            val sampleProto =
                GetAppPackageInfoResponse
                    .newBuilder()
                    .setPackageInfo(PackageInfo.newBuilder().setVersionCode(77L).setVersionName("2.1"))
                    .build()
                    .toByteArray()
            return buildList {
                add(ByteArray(0))
                (
                    "00,000000,00000000,00 01000001,00 7fffffff,00 80000000,01 ffffffff," +
                        "00 0000000a 0102,00 00000001 010203,02 00000000,7f 00000001 42,ff 00000000"
                ).split(",").mapTo(this, ::hex)
                add(GrpcHttp2Client.encodeLpm(ByteArray(0)))
                add(GrpcHttp2Client.encodeLpm(sampleProto))
                add(wrapLpm(flag = 1, payload = gzipBytes(ByteArray(0))))
                add(wrapLpm(flag = 1, payload = gzipBytes(sampleProto)))
                add(wrapLpm(flag = 1, payload = ByteArray(0)))
                add(wrapLpm(flag = 1, payload = hex("000102")))
                add(wrapLpm(flag = 1, payload = hex("1f8b08")))
                add(wrapLpm(flag = 1, payload = hex("1f8b08 00000000 000000 ff")))
                add(buildGzipBombLpmFrame(uncompressedBytes = 20 * 1024 * 1024))
            }
        }

        private fun buildGzipBombLpmFrame(uncompressedBytes: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val zeros = ByteArray(64 * 1024)
            GZIPOutputStream(out).use { gz ->
                var remaining = uncompressedBytes
                while (remaining > 0) {
                    val chunk = minOf(remaining, zeros.size)
                    gz.write(zeros, 0, chunk)
                    remaining -= chunk
                }
            }
            return wrapLpm(flag = 1, payload = out.toByteArray())
        }

        private fun gzipBytes(raw: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            GZIPOutputStream(out).use { it.write(raw) }
            return out.toByteArray()
        }

        private fun wrapLpm(
            flag: Int,
            payload: ByteArray,
        ): ByteArray {
            val len = payload.size
            val frame = ByteArray(5 + len)
            frame[0] = flag.toByte()
            frame[1] = ((len ushr 24) and 0xFF).toByte()
            frame[2] = ((len ushr 16) and 0xFF).toByte()
            frame[3] = ((len ushr 8) and 0xFF).toByte()
            frame[4] = (len and 0xFF).toByte()
            System.arraycopy(payload, 0, frame, 5, len)
            return frame
        }
    }
}
