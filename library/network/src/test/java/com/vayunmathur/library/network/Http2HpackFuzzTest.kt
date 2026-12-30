package com.vayunmathur.library.network

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Deterministic Jazzer/libFuzzer-style fuzz harness and regression suite for RFC 9113 HTTP/2
 * framing ([Http2Frame]) and RFC 7541 HPACK / Appendix B Huffman decoding ([HpackDecoder],
 * [HpackEncoder], [HpackHuffman]).
 *
 * Override iteration count with `-Dfuzz.iters=N` or `FUZZ_ITERS=N` (default 5,000 per surface).
 */
class Http2HpackFuzzTest {
    @Test
    fun fuzz_hpack_decoder_and_roundtrip() {
        runFuzzLoop(SEED_HPACK, buildHpackSeeds(), ::fuzzOneHpack)
    }

    @Test
    fun fuzz_huffman_decoder_and_roundtrip() {
        runFuzzLoop(SEED_HUFFMAN, buildHuffmanSeeds(), ::fuzzOneHuffman)
    }

    @Test
    fun fuzz_http2_frame_parser_and_payload_dispatch() {
        runFuzzLoop(SEED_HTTP2_FRAME, buildHttp2FrameSeeds(), ::fuzzOneHttp2Frame)
    }

    @Test
    fun fuzz_unified_entry_point() {
        val seeds =
            buildHpackSeeds().map { byteArrayOf(0) + it } +
                buildHuffmanSeeds().map { byteArrayOf(1) + it } +
                buildHttp2FrameSeeds().map { byteArrayOf(2) + it }
        runFuzzLoop(SEED_UNIFIED, seeds, ::fuzzOne)
    }

    @Test
    fun regression_hpack_bomb_rejected_by_header_list_size_limit() {
        // Insert one 4,064-byte header at dynamic index 62, then reference it 128 times (512 KiB logical size).
        val encoder = HpackEncoder(HpackDynamicTable.DEFAULT_TABLE_SIZE)
        val bigName = "x-bomb-" + "a".repeat(4050)
        val initBlock = encoder.encode(listOf(HpackHeader(bigName, "v")))
        val bombBlock = initBlock + ByteArray(128) { 0xBE.toByte() }
        assertFailsWith<IOException> { HpackDecoder(HpackDynamicTable.DEFAULT_TABLE_SIZE).decode(bombBlock) }

        // Name-indexed literal bomb (3 bytes per header referencing 4,057-byte dynamic name).
        val literalBomb = ByteArrayOutputStream(initBlock.size + 128 * 3)
        literalBomb.write(initBlock)
        repeat(128) {
            literalBomb.write(0x0F)
            literalBomb.write(0x2F)
            literalBomb.write(0x00)
        }
        assertFailsWith<IOException> {
            HpackDecoder(HpackDynamicTable.DEFAULT_TABLE_SIZE).decode(literalBomb.toByteArray())
        }
    }

    @Test
    fun regression_hpack_dynamic_table_negative_limits_and_utf8_size() {
        val table = HpackDynamicTable(-100)
        assertEquals(0, table.maxSize)
        table.setMaxSize(-5)
        assertEquals(0, table.maxSize)
        table.insert(HpackHeader("k", "v"))
        assertEquals(0, table.count)

        val encoder = HpackEncoder(-1)
        encoder.updateMaxTableSize(-42)
        val headers = listOf(HpackHeader(":method", "GET"), HpackHeader("x-test", "ok"))
        val encoded = encoder.encode(headers)
        val decoder = HpackDecoder(-1)
        decoder.updateMaxTableSizeLimit(0)
        assertEquals(headers, decoder.decode(encoded))

        // Zero-allocation UTF-8 length matches toByteArray(UTF_8).size across ASCII, BMP, SMP, unpaired surrogates.
        val samples = listOf("", "ascii", "caf\u00E9", "\u4E2D\u6587", "\uD83D\uDE80", "\uD83D", "\uDE80")
        for (s in samples) {
            val h = HpackHeader(s, s)
            assertEquals(s.toByteArray(Charsets.UTF_8).size * 2 + HpackHeader.ENTRY_OVERHEAD, h.hpackSize)
        }
    }

    @Test
    fun regression_huffman_invalid_slice_and_offset_overflow_throw_ioexception() {
        val sample = hex("f1e3c2e5")
        assertFailsWith<IOException> { HpackHuffman.decode(sample, 0, -1) }
        assertFailsWith<IOException> { HpackHuffman.decode(sample, -1, 1) }
        assertFailsWith<IOException> { HpackHuffman.decode(sample, 2, 5) }
        assertFailsWith<IOException> { HpackHuffman.decode(sample, 5, 0) }
        // Integer overflow in offset + length previously wrapped negative and silently returned empty ByteArray.
        assertFailsWith<IOException> { HpackHuffman.decode(sample, Int.MAX_VALUE, 1) }
        assertFailsWith<IOException> { HpackHuffman.decode(sample, 2, Int.MAX_VALUE) }
    }

    @Test
    fun regression_http2_truncated_max_frame_and_zero_byte_stream() {
        // 9-byte truncated frame claiming 16 MiB (0xFFFFFF) must fail at EOF without allocating 16 MiB.
        val hugeTruncated = hex("ffffff000000000001")
        repeat(64) {
            assertFailsWith<EOFException> {
                Http2Frame.readFrameOrTimeout(
                    ByteArrayInputStream(hugeTruncated),
                    Http2Frame.MAX_ALLOWED_FRAME_SIZE,
                )
            }
        }
        val emptyFrame = hex("000000040100000000")
        assertFailsWith<IOException> { Http2Frame.readFrameOrTimeout(ByteArrayInputStream(emptyFrame), -1) }

        val zeroReadStream =
            object : InputStream() {
                private var sentFirst = false

                override fun read(): Int = if (sentFirst) -1 else 0.also { sentFirst = true }

                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ): Int = 0
            }
        assertFailsWith<IOException> {
            Http2Frame.readFrameOrTimeout(zeroReadStream, Http2Frame.DEFAULT_MAX_FRAME_SIZE)
        }
    }

    @Test
    fun regression_http2_short_int_reads_and_invalid_write_slice_throw_ioexception() {
        assertFailsWith<IOException> { Http2Frame.readInt32(ByteArray(3), 0) }
        assertFailsWith<IOException> { Http2Frame.readInt32(ByteArray(4), -1) }
        assertFailsWith<IOException> { Http2Frame.readInt32(ByteArray(4), 1) }
        assertFailsWith<IOException> { Http2Frame.readInt31(ByteArray(2), 0) }
        assertFailsWith<IOException> { Http2Frame.readUint16(ByteArray(1), 0) }
        assertFailsWith<IOException> { Http2Frame.readUint16(ByteArray(2), -1) }
        assertFailsWith<IOException> { Http2Frame.readUint16(ByteArray(2), 1) }

        val out = ByteArrayOutputStream()
        val badSlices = listOf(-1 to 1, 0 to -1, 2 to 3, 0 to Http2Frame.MAX_ALLOWED_FRAME_SIZE + 1)
        for ((off, len) in badSlices) {
            assertFailsWith<IOException> {
                Http2Frame.writeFrame(out, Http2Frame.TYPE_DATA, 0, 1, ByteArray(4), offset = off, length = len)
            }
        }
        assertTrue(out.size() == 0)
    }

    private fun runFuzzLoop(
        seed: Long,
        seeds: List<ByteArray>,
        target: (ByteArray) -> Unit,
    ) {
        val iters = fuzzIterations()
        val rng = Random(seed)
        val corpus = seeds.toMutableList()
        for (item in seeds) {
            target(item)
        }
        repeat(iters) {
            val mutated = mutate(corpus, rng)
            target(mutated)
            if (corpus.size < MAX_CORPUS_SIZE && rng.nextInt(CORPUS_GROWTH_MOD) == 0) {
                corpus += mutated
            }
        }
    }

    companion object {
        private const val SEED_HPACK = 0x5EED_4832L
        private const val SEED_HUFFMAN = 0x5EED_4833L
        private const val SEED_HTTP2_FRAME = 0x5EED_4834L
        private const val SEED_UNIFIED = 0x5EED_4835L
        private const val DEFAULT_ITERS = 5_000
        private const val MAX_MUTATED_BYTES = 2_048
        private const val MAX_CORPUS_SIZE = 256
        private const val CORPUS_GROWTH_MOD = 32
        private const val MAX_FRAMES_PER_INPUT = 64
        private const val SMALL_TABLE_LIMIT = 256

        private val INTERESTING_8 = intArrayOf(0x00, 0x01, 0x0F, 0x1F, 0x20, 0x3F, 0x40, 0x7F, 0x80, 0xFE, 0xFF)
        private val INTERESTING_16 = intArrayOf(0x0000, 0x0001, 0x00FF, 0x0100, 0x4000, 0x4001, 0x7FFF, 0x8000, 0xFFFF)
        private val INTERESTING_32 =
            intArrayOf(0, 1, 0x4000, 0x4001, 0x00FFFFFF, 0x01000000, 0x7FFFFFFF, Int.MIN_VALUE, -1)

        private fun fuzzIterations(): Int =
            System.getProperty("fuzz.iters")?.toIntOrNull()
                ?: System.getenv("FUZZ_ITERS")?.toIntOrNull()
                ?: DEFAULT_ITERS

        /** Unified Jazzer/libFuzzer-style entry point dispatching across all HTTP/2 + HPACK surfaces. */
        @JvmStatic
        fun fuzzOne(data: ByteArray) {
            if (data.isEmpty()) return
            val payload = data.copyOfRange(1, data.size)
            when ((data[0].toInt() and 0xFF) % 3) {
                0 -> fuzzOneHpack(payload)
                1 -> fuzzOneHuffman(payload)
                else -> fuzzOneHttp2Frame(payload)
            }
        }

        /** Jazzer/libFuzzer-style entry point for RFC 7541 HPACK decoding + encoder round-trip. */
        @JvmStatic
        fun fuzzOneHpack(data: ByteArray) {
            val decoded =
                try {
                    HpackDecoder(HpackDynamicTable.DEFAULT_TABLE_SIZE).decode(data)
                } catch (_: IOException) {
                    null
                }
            if (decoded != null) {
                val reEncoded = HpackEncoder(HpackDynamicTable.DEFAULT_TABLE_SIZE).encode(decoded)
                val roundTripped = HpackDecoder(HpackDynamicTable.DEFAULT_TABLE_SIZE).decode(reEncoded)
                assertEquals(decoded, roundTripped)
            }
            val stateful = HpackDecoder(SMALL_TABLE_LIMIT)
            val split = data.size / 2
            try {
                stateful.decode(data.copyOfRange(0, split))
                stateful.decode(data.copyOfRange(split, data.size))
            } catch (_: IOException) {
                // Expected protocol rejection.
            }
        }

        /** Jazzer/libFuzzer-style entry point for RFC 7541 Appendix B Huffman decoding & encoding. */
        @JvmStatic
        fun fuzzOneHuffman(data: ByteArray) {
            try {
                HpackHuffman.decode(data, 0, data.size)
            } catch (_: IOException) {
                // Expected malformed code / EOS / padding error.
            }
            if (data.size >= 2) {
                val off = (data[0].toInt() and 0xFF) % (data.size + 2) - 1
                val len = (data[1].toInt() and 0xFF) % (data.size + 2) - 1
                try {
                    HpackHuffman.decode(data, off, len)
                } catch (_: IOException) {
                    // Expected invalid slice or malformed Huffman stream.
                }
            }
            val encoded = HpackHuffman.encode(data)
            assertEquals(HpackHuffman.encodedLength(data), encoded.size)
            assertContentEquals(data, HpackHuffman.decode(encoded, 0, encoded.size))
        }

        /** Jazzer/libFuzzer-style entry point for RFC 9113 HTTP/2 frame parsing and payload helpers. */
        @JvmStatic
        fun fuzzOneHttp2Frame(data: ByteArray) {
            parseFrameStream(data, Http2Frame.DEFAULT_MAX_FRAME_SIZE)
            parseFrameStream(data, Http2Frame.MAX_ALLOWED_FRAME_SIZE)
        }

        private fun parseFrameStream(
            data: ByteArray,
            maxFrameSize: Int,
        ) {
            val stream = ByteArrayInputStream(data)
            val hpack = HpackDecoder(HpackDynamicTable.DEFAULT_TABLE_SIZE)
            var count = 0
            while (count++ < MAX_FRAMES_PER_INPUT) {
                val frame =
                    try {
                        Http2Frame.readFrameOrTimeout(stream, maxFrameSize) ?: break
                    } catch (_: IOException) {
                        break
                    }
                try {
                    exerciseFramePayload(frame, hpack)
                } catch (_: IOException) {
                    // Expected protocol rejection.
                }
            }
        }

        private fun exerciseFramePayload(
            frame: Http2RawFrame,
            hpack: HpackDecoder,
        ) {
            val p = frame.payload
            when (frame.type) {
                Http2Frame.TYPE_DATA -> Http2Frame.stripPaddingAndPriority(p, frame.flags, allowPriority = false)
                Http2Frame.TYPE_HEADERS -> {
                    val s = Http2Frame.stripPaddingAndPriority(p, frame.flags, allowPriority = true)
                    hpack.decode(s.data.copyOfRange(s.offset, s.offset + s.length))
                }
                Http2Frame.TYPE_CONTINUATION -> hpack.decode(p)
                Http2Frame.TYPE_PRIORITY -> Http2Frame.readInt31(p, 0)
                Http2Frame.TYPE_RST_STREAM, Http2Frame.TYPE_WINDOW_UPDATE -> {
                    Http2Frame.readInt31(p, 0)
                    Http2Frame.readInt32(p, 0)
                }
                Http2Frame.TYPE_SETTINGS -> {
                    var off = 0
                    while (off < p.size) {
                        Http2Frame.readUint16(p, off)
                        Http2Frame.readInt32(p, off + 2)
                        off += Http2Frame.SETTING_ENTRY_BYTES
                    }
                }
                Http2Frame.TYPE_PUSH_PROMISE -> {
                    val s = Http2Frame.stripPaddingAndPriority(p, frame.flags, allowPriority = false)
                    Http2Frame.readInt31(s.data, s.offset)
                }
                Http2Frame.TYPE_GOAWAY -> {
                    Http2Frame.readInt31(p, 0)
                    Http2Frame.readInt32(p, Http2Frame.WINDOW_UPDATE_BYTES)
                }
            }
            if (p.size <= Http2Frame.DEFAULT_MAX_FRAME_SIZE) {
                val out = ByteArrayOutputStream(Http2Frame.HEADER_BYTES + p.size)
                Http2Frame.writeFrame(out, frame.type, frame.flags, frame.streamId, p)
                val back =
                    Http2Frame.readFrameOrTimeout(
                        ByteArrayInputStream(out.toByteArray()),
                        Http2Frame.DEFAULT_MAX_FRAME_SIZE,
                    )
                assertEquals(frame.type, back?.type)
                assertEquals(frame.flags, back?.flags)
                assertEquals(frame.streamId, back?.streamId)
                assertContentEquals(p, back?.payload)
            }
        }

        private fun buildHpackSeeds(): List<ByteArray> {
            val enc = HpackEncoder(HpackDynamicTable.DEFAULT_TABLE_SIZE)
            val s1 =
                enc.encode(
                    listOf(
                        HpackHeader(":method", "GET"),
                        HpackHeader(":scheme", "https"),
                        HpackHeader(":authority", "api.maproj.org"),
                        HpackHeader(":path", "/v1/items?a=1"),
                        HpackHeader("authorization", "Bearer secret-token"),
                        HpackHeader("cookie", "sid=abc123"),
                        HpackHeader("x-custom", "value-1"),
                    ),
                )
            enc.updateMaxTableSize(128)
            val s2 =
                enc.encode(
                    listOf(
                        HpackHeader(":status", "200"),
                        HpackHeader("x-custom", "value-1"),
                        HpackHeader("content-type", "application/json"),
                    ),
                )
            return listOf(
                ByteArray(0),
                s1,
                s2,
                hex(
                    "488264025885aec3771a4b6196d07abe941054d444a8200595040b8166e082a6" +
                        "2d1bff6e919d29ad171863c78f0b97c8e9ae82ae43d3",
                ),
                hex("203fe11f82"),
                hex("0003666f6f00"),
                hex("118c") + HpackHuffman.encode("www.example.com".toByteArray()),
                hex("ff00"),
                hex("ff80ffffff07"),
                hex("ffffffffff08"),
                hex("ff808080808000"),
                hex("8220"),
                hex("80"),
                hex("407fff7f"),
            )
        }

        private fun buildHuffmanSeeds(): List<ByteArray> =
            listOf(
                ByteArray(0),
                hex("f1e3c2e5f23a6ba0ab90f4ff"),
                HpackHuffman.encode("https://api.maproj.org/v2/sync".toByteArray()),
                HpackHuffman.encode(ByteArray(256) { it.toByte() }),
                hex("00"),
                hex("ff"),
                hex("ffffffff"),
                hex("fffffffc"),
                hex("fe"),
            )

        private fun buildHttp2FrameSeeds(): List<ByteArray> {
            val hpack = HpackEncoder().encode(listOf(HpackHeader(":status", "200"), HpackHeader("x-a", "b")))
            val paddedData = byteArrayOf(3, 'h'.code.toByte(), 'i'.code.toByte(), 0, 0, 0)
            val paddedPrioHeaders = hex("020000000110") + hpack + hex("0000")
            val settings =
                Http2Frame.buildSettingsPayload(
                    listOf(
                        Http2Frame.SETTINGS_HEADER_TABLE_SIZE to 4096,
                        Http2Frame.SETTINGS_MAX_FRAME_SIZE to 16_384,
                        Http2Frame.SETTINGS_INITIAL_WINDOW_SIZE to 65_535,
                    ),
                )
            val multi =
                frameBytes(Http2Frame.TYPE_SETTINGS, 0, 0, settings) +
                    frameBytes(Http2Frame.TYPE_HEADERS, 0, 1, hpack.copyOfRange(0, hpack.size / 2)) +
                    frameBytes(
                        Http2Frame.TYPE_CONTINUATION,
                        Http2Frame.FLAG_END_HEADERS,
                        1,
                        hpack.copyOfRange(hpack.size / 2, hpack.size),
                    ) +
                    frameBytes(Http2Frame.TYPE_DATA, Http2Frame.FLAG_END_STREAM, 1, "body".toByteArray())

            return listOf(
                ByteArray(0),
                hex("00000400"),
                frameBytes(Http2Frame.TYPE_DATA, Http2Frame.FLAG_END_STREAM, 1, "hello".toByteArray()),
                frameBytes(Http2Frame.TYPE_DATA, Http2Frame.FLAG_PADDED, 1, paddedData),
                frameBytes(Http2Frame.TYPE_HEADERS, Http2Frame.FLAG_END_HEADERS, 1, hpack),
                frameBytes(
                    Http2Frame.TYPE_HEADERS,
                    Http2Frame.FLAG_PADDED or Http2Frame.FLAG_PRIORITY or Http2Frame.FLAG_END_HEADERS,
                    3,
                    paddedPrioHeaders,
                ),
                frameBytes(Http2Frame.TYPE_PRIORITY, 0, 1, hex("000000000f")),
                frameBytes(Http2Frame.TYPE_RST_STREAM, 0, 1, Http2Frame.buildInt32Payload(Http2Frame.ERROR_CANCEL)),
                frameBytes(Http2Frame.TYPE_SETTINGS, 0, 0, settings),
                frameBytes(Http2Frame.TYPE_SETTINGS, Http2Frame.FLAG_ACK, 0, ByteArray(0)),
                frameBytes(Http2Frame.TYPE_PUSH_PROMISE, 0, 1, Http2Frame.buildInt32Payload(2) + hpack),
                frameBytes(
                    Http2Frame.TYPE_PUSH_PROMISE,
                    Http2Frame.FLAG_PADDED,
                    1,
                    byteArrayOf(1) + Http2Frame.buildInt32Payload(2) + hpack + byteArrayOf(0),
                ),
                frameBytes(Http2Frame.TYPE_PING, 0, 0, ByteArray(Http2Frame.PING_PAYLOAD_BYTES) { it.toByte() }),
                frameBytes(Http2Frame.TYPE_GOAWAY, 0, 0, Http2Frame.buildGoAwayPayload(5, 0) + "bye".toByteArray()),
                frameBytes(Http2Frame.TYPE_WINDOW_UPDATE, 0, 0, Http2Frame.buildInt32Payload(65_535)),
                frameBytes(Http2Frame.TYPE_CONTINUATION, Http2Frame.FLAG_END_HEADERS, 1, hpack),
                multi,
                hex("ffffff00000000000142"),
                hex("004001010400000001"),
                frameBytes(Http2Frame.TYPE_DATA, Http2Frame.FLAG_PADDED, 1, hex("ff0102")),
            )
        }

        private fun frameBytes(
            type: Int,
            flags: Int,
            streamId: Int,
            payload: ByteArray,
        ): ByteArray {
            val out = ByteArrayOutputStream(Http2Frame.HEADER_BYTES + payload.size)
            Http2Frame.writeFrame(out, type, flags, streamId, payload)
            return out.toByteArray()
        }

        private fun mutate(
            corpus: List<ByteArray>,
            rng: Random,
        ): ByteArray {
            var buf = corpus[rng.nextInt(corpus.size)].copyOf()
            repeat(1 + rng.nextInt(4)) {
                buf = applyMutation(buf, corpus, rng)
                if (buf.size > MAX_MUTATED_BYTES) buf = buf.copyOf(MAX_MUTATED_BYTES)
            }
            return buf
        }

        private fun applyMutation(
            buf: ByteArray,
            corpus: List<ByteArray>,
            rng: Random,
        ): ByteArray =
            when (rng.nextInt(10)) {
                0 ->
                    if (buf.isEmpty()) {
                        byteArrayOf(rng.nextInt(256).toByte())
                    } else {
                        val pos = rng.nextInt(buf.size)
                        buf[pos] = (buf[pos].toInt() xor (1 shl rng.nextInt(8))).toByte()
                        buf
                    }
                1 ->
                    if (buf.isEmpty()) {
                        byteArrayOf(rng.nextInt(256).toByte())
                    } else {
                        buf.also { it[rng.nextInt(it.size)] = rng.nextInt(256).toByte() }
                    }
                2 -> {
                    val v = INTERESTING_8[rng.nextInt(INTERESTING_8.size)].toByte()
                    if (buf.isEmpty()) byteArrayOf(v) else buf.also { it[rng.nextInt(it.size)] = v }
                }
                3 -> putInteresting(buf, rng, width = 2)
                4 -> putInteresting(buf, rng, width = 4)
                5 -> insertBytes(buf, rng)
                6 -> deleteBytes(buf, rng)
                7 -> duplicateSlice(buf, rng)
                8 -> repeatChunk(buf, rng)
                else -> spliceOrTruncate(buf, corpus, rng)
            }

        private fun putInteresting(
            buf: ByteArray,
            rng: Random,
            width: Int,
        ): ByteArray {
            if (buf.size < width) return insertBytes(buf, rng)
            val v =
                if (width == 2) {
                    INTERESTING_16[rng.nextInt(INTERESTING_16.size)]
                } else {
                    INTERESTING_32[rng.nextInt(INTERESTING_32.size)]
                }
            val pos = rng.nextInt(buf.size - width + 1)
            for (i in 0 until width) {
                buf[pos + i] = ((v ushr ((width - 1 - i) * 8)) and 0xFF).toByte()
            }
            return buf
        }

        private fun insertBytes(
            buf: ByteArray,
            rng: Random,
        ): ByteArray {
            val pos = rng.nextInt(buf.size + 1)
            val extra = ByteArray(1 + rng.nextInt(12)) { rng.nextInt(256).toByte() }
            return buf.copyOfRange(0, pos) + extra + buf.copyOfRange(pos, buf.size)
        }

        private fun deleteBytes(
            buf: ByteArray,
            rng: Random,
        ): ByteArray {
            if (buf.isEmpty()) return buf
            val start = rng.nextInt(buf.size)
            val count = 1 + rng.nextInt(minOf(12, buf.size - start))
            return buf.copyOfRange(0, start) + buf.copyOfRange(start + count, buf.size)
        }

        private fun duplicateSlice(
            buf: ByteArray,
            rng: Random,
        ): ByteArray {
            if (buf.isEmpty()) return insertBytes(buf, rng)
            val start = rng.nextInt(buf.size)
            val len = 1 + rng.nextInt(minOf(16, buf.size - start))
            val dst = rng.nextInt(buf.size + 1)
            return buf.copyOfRange(0, dst) + buf.copyOfRange(start, start + len) + buf.copyOfRange(dst, buf.size)
        }

        private fun repeatChunk(
            buf: ByteArray,
            rng: Random,
        ): ByteArray {
            if (buf.isEmpty()) return insertBytes(buf, rng)
            val start = rng.nextInt(buf.size)
            val len = 1 + rng.nextInt(minOf(8, buf.size - start))
            val times = 2 + rng.nextInt(12)
            val chunk = buf.copyOfRange(start, start + len)
            val out = ByteArrayOutputStream(minOf(MAX_MUTATED_BYTES, buf.size + len * times))
            out.write(buf, 0, start)
            repeat(times) { out.write(chunk) }
            out.write(buf, start + len, buf.size - start - len)
            return out.toByteArray()
        }

        private fun spliceOrTruncate(
            buf: ByteArray,
            corpus: List<ByteArray>,
            rng: Random,
        ): ByteArray {
            if (rng.nextBoolean()) return if (buf.isEmpty()) buf else buf.copyOf(rng.nextInt(buf.size))
            val other = corpus[rng.nextInt(corpus.size)]
            val cutA = if (buf.isEmpty()) 0 else rng.nextInt(buf.size + 1)
            val cutB = if (other.isEmpty()) 0 else rng.nextInt(other.size + 1)
            return buf.copyOfRange(0, cutA) + other.copyOfRange(cutB, other.size)
        }

        private fun hex(s: String): ByteArray =
            ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}
