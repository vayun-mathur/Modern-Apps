package com.vayunmathur.findfamily.core

/** SHA-256 (JCE on Android/JVM; iOS shell bridge — see everysync CryptoIos pattern). */
expect object Sha256 { fun digest(data: ByteArray): ByteArray }

/** Invite fingerprint + safety number; byte-identical with e2ee InviteFingerprint/SecurityCode. */
object InviteCrypto {
    const val FINGERPRINT_LENGTH = 16
    private const val DOMAIN = "ff-invite-v1"
    fun fingerprint(userId: Long, publicBundle: ByteArray): ByteArray {
        val u64 = ByteArray(8); for (i in 0 until 8) u64[i] = (userId ushr (56 - i * 8)).toByte()
        return Sha256.digest(DOMAIN.encodeToByteArray() + u64 + publicBundle).copyOf(FINGERPRINT_LENGTH)
    }
    fun fingerprintMatches(userId: Long, publicBundle: ByteArray, expectedB64Url: String): Boolean =
        b64UrlEncode(fingerprint(userId, publicBundle)) == expectedB64Url.trim()
    fun securityCode(myBundle: ByteArray, peerBundle: ByteArray): String {
        val a = Sha256.digest(myBundle); val b = Sha256.digest(peerBundle)
        var h = if (compareLex(a, b) <= 0) a + b else b + a
        repeat(4000) { h = Sha256.digest(h) }
        val sb = StringBuilder(); var i = 0; var group = 0
        while (group < 6 && i + 5 <= h.size) {
            var v = 0L; for (j in 0 until 5) v = (v shl 8) or (h[i + j].toInt() and 0xFF).toLong()
            if (group > 0) sb.append(' '); sb.append((v % 100000L).toString().padStart(5, '0')); i += 5; group++
        }
        return sb.toString()
    }
    private fun compareLex(a: ByteArray, b: ByteArray): Int {
        val n = minOf(a.size, b.size)
        for (i in 0 until n) { val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF); if (d != 0) return d }
        return a.size - b.size
    }
}

private const val B64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
fun b64UrlEncode(bytes: ByteArray): String {
    val sb = StringBuilder(); var i = 0
    while (i + 3 <= bytes.size) {
        val n = ((bytes[i].toInt() and 0xFF) shl 16) or ((bytes[i + 1].toInt() and 0xFF) shl 8) or (bytes[i + 2].toInt() and 0xFF)
        sb.append(B64URL[(n shr 18) and 63]); sb.append(B64URL[(n shr 12) and 63]); sb.append(B64URL[(n shr 6) and 63]); sb.append(B64URL[n and 63]); i += 3
    }
    val rem = bytes.size - i
    if (rem == 1) { val n = (bytes[i].toInt() and 0xFF) shl 16; sb.append(B64URL[(n shr 18) and 63]); sb.append(B64URL[(n shr 12) and 63]) }
    if (rem == 2) { val n = ((bytes[i].toInt() and 0xFF) shl 16) or ((bytes[i + 1].toInt() and 0xFF) shl 8); sb.append(B64URL[(n shr 18) and 63]); sb.append(B64URL[(n shr 12) and 63]); sb.append(B64URL[(n shr 6) and 63]) }
    return sb.toString()
}
