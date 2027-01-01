package com.vayunmathur.passwords.platform.cable

import java.security.MessageDigest

/**
 * caBLE v2 tunnel-server domains.
 *
 * A 16-bit domain id is either a well-known assigned index (`< 256`) or, for larger values, an
 * algorithmically derived `cable.<base32>.<tld>` name. Mirrors Chromium
 * `device::cablev2::tunnelserver::DecodeDomain` (`//device/fido/cable/v2_handshake.cc`).
 *
 * By default this authenticator advertises [DEFAULT_ID] (`322` → `cable.brlyjgemzzwqb.org`),
 * a self-hosted tunnel domain derived via the standard CTAP 2.2 / Chromium algorithm.
 */
object TunnelDomains {
    /** Assigned domains, indexed by id. 0 = Google, 1 = Apple. */
    private val ASSIGNED = arrayOf("cable.ua5v.com", "cable.auth.com")

    private const val BASE32 = "abcdefghijklmnopqrstuvwxyz234567"
    private val TLDS = arrayOf("com", "org", "net", "info")

    /** Self-hosted caBLE v2 tunnel server domain id (`322` → `cable.brlyjgemzzwqb.org`). */
    const val DEFAULT_ID = 322

    private const val MAX_DOMAIN_ID = 0xFFFF
    private const val ASSIGNED_LIMIT = 256
    private const val DIGEST_QWORDS = 8
    private const val BYTE_MASK = 0xFF
    private const val BYTE_SHIFT = 8
    private const val TLD_BITS = 2
    private const val TLD_MASK = 0x3
    private const val BASE32_BITS = 5
    private const val BASE32_MASK = 0x1F

    fun decode(domainId: Int): String {
        require(domainId in 0..MAX_DOMAIN_ID) { "domain id out of range: $domainId" }
        if (domainId < ASSIGNED_LIMIT) {
            require(domainId < ASSIGNED.size) { "unknown assigned tunnel domain id: $domainId" }
            return ASSIGNED[domainId]
        }
        return deriveAlgorithmicDomain(domainId)
    }

    /**
     * Chromium's derived-domain scheme for ids ≥ 256 (`tunnelserver::DecodeDomain`), verified
     * byte-for-byte against Chromium test vectors (`256` → `cable.qz2ekwmnd332c.info`,
     * `322` → `cable.brlyjgemzzwqb.org`).
     */
    private fun deriveAlgorithmicDomain(domainId: Int): String {
        // template = "caBLEv2 tunnel server domain" (28) || U16LE(domain) || 0x00  == 31 bytes
        val input =
            "caBLEv2 tunnel server domain".toByteArray(Charsets.US_ASCII) +
                byteArrayOf((domainId and 0xFF).toByte(), ((domainId ushr 8) and 0xFF).toByte(), 0)
        val digest = MessageDigest.getInstance("SHA-256").digest(input)

        var result = 0L
        for (i in 0 until DIGEST_QWORDS) {
            result = result or ((digest[i].toLong() and BYTE_MASK.toLong()) shl (BYTE_SHIFT * i))
        }

        val tld = TLDS[(result and TLD_MASK.toLong()).toInt()]
        result = result ushr TLD_BITS

        val sb = StringBuilder("cable.")
        while (result != 0L) {
            sb.append(BASE32[(result and BASE32_MASK.toLong()).toInt()])
            result = result ushr BASE32_BITS
        }
        return sb.append('.').append(tld).toString()
    }
}
