package com.vayunmathur.library.network

import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * RFC 7541 Appendix B canonical Huffman codec for HPACK string literals.
 *
 * The 256 byte symbols are strictly canonical when ordered by `(bitLength, symbol)`, with the
 * 30-bit EOS symbol (`0x3fffffff`) occupying the final slot. Both the encoding table and binary
 * decoding trie are derived once from [CODE_LENGTHS].
 */
internal object HpackHuffman {
    private const val SYMBOL_COUNT = 256
    private const val EOS_SYMBOL = 256
    private const val MAX_CODE_LEN = 30
    private const val BITS_PER_BYTE = 8
    private const val BYTE_MASK = 0xFF
    private const val UINT32_MASK = 0xFFFFFFFFL

    /** RFC 7541 Appendix B bit lengths for byte symbols 0..255 (EOS is 30 bits = 0x3fffffff). */
    private val CODE_LENGTHS: IntArray =
        (
            "13,23,28,28,28,28,28,28,28,24,30,28,28,30,28,28," +
                "28,28,28,28,28,28,30,28,28,28,28,28,28,28,28,28," +
                "6,10,10,12,13,6,8,11,10,10,8,11,8,6,6,6," +
                "5,5,5,6,6,6,6,6,6,6,7,8,15,6,12,10," +
                "13,6,7,7,7,7,7,7,7,7,7,7,7,7,7,7," +
                "7,7,7,7,7,7,7,7,8,7,8,13,19,13,14,6," +
                "15,5,6,5,6,5,6,6,6,5,7,7,6,6,6,5," +
                "6,7,6,5,5,6,7,7,7,7,7,15,11,14,13,28," +
                "20,22,20,20,22,22,22,23,22,23,23,23,23,23,24,23," +
                "24,24,22,23,24,23,23,23,23,21,22,23,22,23,23,24," +
                "22,21,20,22,22,23,23,21,23,22,22,24,21,22,23,23," +
                "21,21,22,21,23,22,23,23,20,22,22,22,23,22,22,23," +
                "26,26,20,19,22,23,22,25,26,26,26,27,27,26,24,25," +
                "19,21,26,27,27,26,27,24,21,21,26,26,28,27,27,27," +
                "20,24,20,21,22,21,21,23,22,22,25,25,24,24,26,23," +
                "26,27,26,26,27,27,27,27,27,28,27,27,27,27,27,26"
        ).split(',').map { it.toInt() }.toIntArray()

    private class TrieNode {
        var zero: TrieNode? = null
        var one: TrieNode? = null
        var symbol: Int = -1
    }

    private val codes = IntArray(SYMBOL_COUNT)
    private val root = TrieNode()

    init {
        var nextCode = 0
        var prevLen = 0
        for (bitLen in 1..MAX_CODE_LEN) {
            if (prevLen > 0) {
                nextCode = nextCode shl (bitLen - prevLen)
            }
            prevLen = bitLen
            for (sym in 0 until SYMBOL_COUNT) {
                if (CODE_LENGTHS[sym] == bitLen) {
                    codes[sym] = nextCode
                    insertTrie(sym, nextCode, bitLen)
                    nextCode++
                }
            }
        }
        // Insert EOS (30 one-bits = 0x3fffffff) so an explicit EOS inside a string is rejected.
        insertTrie(EOS_SYMBOL, nextCode, MAX_CODE_LEN)
    }

    private fun insertTrie(
        symbol: Int,
        code: Int,
        bitLen: Int,
    ) {
        var node = root
        for (shift in (bitLen - 1) downTo 0) {
            val bit = (code ushr shift) and 1
            node =
                if (bit == 0) {
                    node.zero ?: TrieNode().also { node.zero = it }
                } else {
                    node.one ?: TrieNode().also { node.one = it }
                }
        }
        node.symbol = symbol
    }

    /** Returns the encoded byte length of [data] without allocating an output buffer. */
    fun encodedLength(data: ByteArray): Int {
        var bits = 0L
        for (b in data) {
            bits += CODE_LENGTHS[b.toInt() and BYTE_MASK]
        }
        val rounded = (bits + BITS_PER_BYTE - 1) / BITS_PER_BYTE
        if (rounded > Int.MAX_VALUE) huffmanError("HPACK Huffman encoded length overflow")
        return rounded.toInt()
    }

    /** Encodes [data] using RFC 7541 Appendix B Huffman codes with trailing 1-bit EOS padding. */
    fun encode(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(encodedLength(data))
        var acc = 0L
        var nBits = 0
        for (b in data) {
            val sym = b.toInt() and BYTE_MASK
            val len = CODE_LENGTHS[sym]
            acc = (acc shl len) or (codes[sym].toLong() and UINT32_MASK)
            nBits += len
            while (nBits >= BITS_PER_BYTE) {
                nBits -= BITS_PER_BYTE
                out.write(((acc ushr nBits) and BYTE_MASK.toLong()).toInt())
            }
        }
        if (nBits > 0) {
            val pad = BITS_PER_BYTE - nBits
            val lastByte = ((acc shl pad) or ((1L shl pad) - 1L)) and BYTE_MASK.toLong()
            out.write(lastByte.toInt())
        }
        return out.toByteArray()
    }

    /**
     * Decodes a Huffman-coded HPACK string slice `[offset, offset + length)`.
     * Rejects embedded EOS symbols, padding of 8 or more bits, and non-all-ones padding
     * (RFC 7541 section 5.2).
     */
    fun decode(
        data: ByteArray,
        offset: Int,
        length: Int,
    ): ByteArray {
        if (offset < 0 || length < 0 || offset > data.size || length > data.size - offset) {
            huffmanError("Invalid HPACK Huffman slice (offset=$offset, length=$length, size=${data.size})")
        }
        val out = ByteArrayOutputStream(length)
        var node = root
        var pendingBits = 0
        var pendingAllOnes = true

        for (i in offset until offset + length) {
            val byteVal = data[i].toInt() and BYTE_MASK
            for (shift in (BITS_PER_BYTE - 1) downTo 0) {
                val bit = (byteVal ushr shift) and 1
                pendingBits++
                if (bit == 0) pendingAllOnes = false
                val next = if (bit == 0) node.zero else node.one
                if (next == null) {
                    huffmanError("Invalid HPACK Huffman code sequence")
                }
                if (next.symbol >= 0) {
                    if (next.symbol == EOS_SYMBOL) {
                        huffmanError("HPACK Huffman EOS symbol in string")
                    }
                    out.write(next.symbol)
                    node = root
                    pendingBits = 0
                    pendingAllOnes = true
                } else {
                    node = next
                }
            }
        }

        if (pendingBits >= BITS_PER_BYTE || !pendingAllOnes) {
            huffmanError("Invalid HPACK Huffman EOS padding (bits=$pendingBits)")
        }
        return out.toByteArray()
    }

    private fun huffmanError(message: String): Nothing = throw IOException(message)
}
