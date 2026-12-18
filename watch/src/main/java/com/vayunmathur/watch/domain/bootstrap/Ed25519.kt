package com.vayunmathur.watch.domain.bootstrap

import java.math.BigInteger

/**
 * Minimal Edwards25519 arithmetic for SPAKE2 (BoringSSL spake25519): field
 * operations mod 2^255-19, point encode/decode, and scalar multiplication.
 * Scalars are little-endian byte strings treated as plain integers (the
 * SPAKE2 scalars are already reduced/shifted by [Spake2]); multiplication is
 * a constant-work double-and-add over [BigInteger] field elements, adequate
 * for a one-shot pairing handshake.
 */
object Ed25519 {
    val P: BigInteger = BigInteger.ONE.shiftLeft(255) - BigInteger.valueOf(19)
    val L: BigInteger =
        BigInteger.ONE.shiftLeft(252) +
            BigInteger("27742317777372353535851937790883648493")
    private val D: BigInteger =
        (BigInteger.valueOf(-121665) * BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val I: BigInteger = BigInteger.TWO.modPow((P - BigInteger.ONE) / BigInteger.valueOf(4), P)
    private val BASE_Y: BigInteger =
        (BigInteger.valueOf(4) * BigInteger.valueOf(5).modInverse(P)).mod(P)
    private val BASE_X: BigInteger = recoverX(BASE_Y, 0)

    /** An Edwards25519 point in affine coordinates. */
    data class Point(
        val x: BigInteger,
        val y: BigInteger,
    ) {
        fun encode(): ByteArray {
            val bytes = toLittleEndian(y, FIELD_BYTES)
            if (x.testBit(0)) bytes[FIELD_BYTES - 1] = (bytes[FIELD_BYTES - 1].toInt() or 0x80).toByte()
            return bytes
        }
    }

    val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE)
    val BASE = Point(BASE_X, BASE_Y)

    const val FIELD_BYTES = 32

    fun decode(bytes: ByteArray): Point? {
        if (bytes.size != FIELD_BYTES) return null
        val masked = bytes.copyOf()
        val sign = (masked[FIELD_BYTES - 1].toInt() and 0x80) != 0
        masked[FIELD_BYTES - 1] = (masked[FIELD_BYTES - 1].toInt() and 0x7f).toByte()
        val y = fromLittleEndian(masked)
        if (y >= P) return null
        val x = runCatching { recoverX(y, if (sign) 1 else 0) }.getOrNull() ?: return null
        return Point(x, y)
    }

    private fun recoverX(
        y: BigInteger,
        signBit: Int,
    ): BigInteger {
        val xx = ((y * y - BigInteger.ONE) * (D * y * y + BigInteger.ONE).modInverse(P)).mod(P)
        var x = xx.modPow((P + BigInteger.valueOf(3)) / BigInteger.valueOf(8), P)
        if ((x * x - xx).mod(P) != BigInteger.ZERO) x = (x * I).mod(P)
        check((x * x - xx).mod(P) == BigInteger.ZERO) { "point is not on the curve" }
        if (x.testBit(0) != (signBit == 1)) x = P - x
        return x
    }

    fun add(
        a: Point,
        b: Point,
    ): Point {
        val x1x2 = (a.x * b.x).mod(P)
        val y1y2 = (a.y * b.y).mod(P)
        val dxxyy = (D * x1x2 * y1y2).mod(P)
        val x = ((a.x * b.y + b.x * a.y) * (BigInteger.ONE + dxxyy).modInverse(P)).mod(P)
        val y = ((y1y2 + x1x2) * (BigInteger.ONE - dxxyy).modInverse(P)).mod(P)
        return Point(x, y)
    }

    fun subtract(
        a: Point,
        b: Point,
    ): Point = add(a, Point((P - b.x) % P, b.y))

    fun multiply(
        point: Point,
        scalar: BigInteger,
    ): Point {
        var result = IDENTITY
        var addend = point
        var remaining = scalar
        while (remaining > BigInteger.ZERO) {
            if (remaining.testBit(0)) result = add(result, addend)
            addend = add(addend, addend)
            remaining = remaining.shiftRight(1)
        }
        return result
    }

    /** Interprets [bytes] as a little-endian integer. */
    fun fromLittleEndian(bytes: ByteArray): BigInteger {
        val reversed = ByteArray(bytes.size + 1)
        for (i in bytes.indices) reversed[bytes.size - i] = bytes[i]
        return BigInteger(reversed)
    }

    /** Encodes [value] as [length] little-endian bytes. */
    fun toLittleEndian(
        value: BigInteger,
        length: Int,
    ): ByteArray {
        val out = ByteArray(length)
        var remaining = value
        for (i in 0 until length) {
            out[i] = remaining.toByte()
            remaining = remaining.shiftRight(8)
        }
        return out
    }

    /** Reduces a 64-byte little-endian input modulo the group order (BoringSSL sc_reduce). */
    fun scReduce(bytes64: ByteArray): BigInteger {
        require(bytes64.size == 64)
        return fromLittleEndian(bytes64).mod(L)
    }
}
