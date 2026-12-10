package com.vayunmathur.passwords.domain
import java.net.URLDecoder
import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Singleton holding totp state and operations. */
object TOTP {
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val DEFAULT_PERIOD = 30L
    private const val DEFAULT_DIGITS = 6
    private const val MIN_DIGITS = 6
    private const val MAX_DIGITS = 8

    private data class Params(
        val secret: String,
        val hmacAlgorithm: String = "HmacSHA1",
        val digits: Int = DEFAULT_DIGITS,
        val period: Long = DEFAULT_PERIOD,
    )

    // RFC 4648 base32 decode. Input is expected already trimmed/uppercased with
    // padding stripped; any character outside the alphabet is ignored.
    private fun base32Decode(input: String): ByteArray {
        val out = ArrayList<Byte>(input.length * 5 / 8 + 1)
        var buffer = 0
        var bitsLeft = 0
        for (c in input) {
            val value = BASE32_ALPHABET.indexOf(c)
            if (value < 0) continue
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                out.add(((buffer shr bitsLeft) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }

    private fun parseParams(raw: String): Params {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("otpauth://", ignoreCase = true)) {
            return Params(secret = trimmed)
        }
        val query = trimmed.substringAfter('?', "")
        val queryParams = buildMap {
            for (pair in query.split('&')) {
                if (pair.isEmpty()) continue
                val key = pair.substringBefore('=').lowercase()
                val value = runCatching {
                    URLDecoder.decode(pair.substringAfter('=', ""), Charsets.UTF_8.name())
                }.getOrElse { pair.substringAfter('=', "") }
                if (key.isNotEmpty()) put(key, value)
            }
        }
        val secret = queryParams["secret"].orEmpty()
        val hmacAlgorithm = when (queryParams["algorithm"]?.uppercase()) {
            "SHA256" -> "HmacSHA256"
            "SHA512" -> "HmacSHA512"
            else -> "HmacSHA1"
        }
        val digits = queryParams["digits"]?.toIntOrNull()?.takeIf { it in MIN_DIGITS..MAX_DIGITS }
            ?: DEFAULT_DIGITS
        val period = queryParams["period"]?.toLongOrNull()?.takeIf { it > 0L } ?: DEFAULT_PERIOD
        return Params(secret = secret, hmacAlgorithm = hmacAlgorithm, digits = digits, period = period)
    }

    /** Returns the rotation period in seconds (30 by default, or the URI's `period` param). */
    fun periodSeconds(secret: String): Long = parseParams(secret).period

    private fun hotp(key: ByteArray, counter: Long, hmacAlgorithm: String, digits: Int): String {
        require(key.isNotEmpty()) { "Empty TOTP key" }
        val counterBytes = ByteBuffer.allocate(8).putLong(counter).array()
        val mac = Mac.getInstance(hmacAlgorithm)
        mac.init(SecretKeySpec(key, hmacAlgorithm))
        val hash = mac.doFinal(counterBytes)
        val offset = hash.last().toInt() and 0x0f
        val binary = ((hash[offset].toInt() and 0x7f) shl 24) or
                ((hash[offset + 1].toInt() and 0xff) shl 16) or
                ((hash[offset + 2].toInt() and 0xff) shl 8) or
                (hash[offset + 3].toInt() and 0xff)
        var modulus = 1
        repeat(digits) { modulus *= 10 }
        return (binary % modulus).toString().padStart(digits, '0')
    }

    fun generate(secret: String, epochSecond: Long): String {
        val params = parseParams(secret)
        val cleaned = params.secret.trim().replace("=", "").replace(" ", "").replace("-", "").uppercase()
        val key = base32Decode(cleaned)
        val counter = epochSecond / params.period
        return hotp(key, counter, params.hmacAlgorithm, params.digits)
    }
}
