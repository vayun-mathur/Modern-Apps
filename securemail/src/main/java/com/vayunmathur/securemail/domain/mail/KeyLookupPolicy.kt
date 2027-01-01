package com.vayunmathur.securemail.domain.mail

/**
 * Pure recipient-key lookup + fallback decision (no Android imports, fully
 * unit-testable).
 *
 * Key discovery stays strictly on first-party hosts:
 *   1. own relay directory over the live socket for `@maemail.org` (which the
 *      server also serves as WKD at
 *      `https://mail.maemail.org/.well-known/openpgpkey/...`, so external
 *      clients discover us the same way), plus the local vault cache;
 *   2. first-party WKD/VKS proxy (`https://api.maproj.org/api/mail/wkd`) for
 *      every external address — the server resolves RFC 7929 Advanced WKD →
 *      Direct WKD → VKS (`keys.openpgp.org`) with SSRF protection;
 *   3. unencrypted fallback when no key is found.
 *
 * Never silently downgrade: an address that previously had a key requires an
 * explicit key-change acknowledgement before sending to a new key.
 */
object KeyLookupPolicy {
    const val WKD_PROXY_BASE_URL = "https://api.maproj.org/api/mail/wkd"

    /** Where a recipient's usable public key came from, or why there is none. */
    sealed interface KeySource {
        /** Singleton holding own directory state and operations. */
        data object OwnDirectory : KeySource

        /** Singleton holding wkd state and operations. */
        data object Wkd : KeySource

        /** Singleton holding cached state and operations. */
        data object Cached : KeySource

        /** Singleton holding none state and operations. */
        data object None : KeySource
    }

    /** Trust state of one recipient for the compose screen. */
    data class RecipientTrust(
        val address: String,
        val hasKey: Boolean,
        val source: KeySource,
        val fingerprintHex: String? = null,
        /** True when the cached fingerprint differs from the directory's. */
        val keyChanged: Boolean = false,
        /** True when a previous key existed but none is found now. */
        val keyLost: Boolean = false,
    )

    /** Send-gate decision for the current recipient set. */
    sealed interface SendDecision {
        /** Every recipient has a usable key — send encrypted. */
        data object Encrypted : SendDecision

        /**
         * Some recipients lack keys — they receive the message unencrypted
         * (badged `plain` on receipt). No opt-in; no WKD key means no
         * encryption for those recipients.
         */
        data class UnencryptedFallback(
            val missing: List<String>,
        ) : SendDecision

        /** A known key changed — the user must acknowledge before sending. */
        data class NeedsKeyChangeAck(
            val changed: List<RecipientTrust>,
        ) : SendDecision
    }

    fun decide(recipients: List<RecipientTrust>): SendDecision {
        val changed = recipients.filter { it.keyChanged || it.keyLost }
        if (changed.isNotEmpty()) return SendDecision.NeedsKeyChangeAck(changed)
        val missing = recipients.filter { !it.hasKey }.map { it.address }
        return if (missing.isEmpty()) {
            SendDecision.Encrypted
        } else {
            SendDecision.UnencryptedFallback(missing)
        }
    }

    /**
     * First-party WKD/VKS proxy URL for [address] on `api.maproj.org`.
     * Returns null when [address] is not a syntactically plausible `local@domain`
     * with a dotted domain.
     */
    fun wkdProxyUrl(address: String): String? {
        val trimmed = address.trim()
        val at = trimmed.lastIndexOf('@')
        if (at <= 0 || at == trimmed.lastIndex) return null
        val local = trimmed.substring(0, at)
        val domain = trimmed.substring(at + 1).lowercase()
        if (local.isEmpty() || domain.isEmpty() || !domain.contains('.')) return null
        if (local.any { it.isWhitespace() } || domain.any { it.isWhitespace() }) return null
        val normalized = "$local@$domain"
        val encoded = java.net.URLEncoder.encode(normalized, "UTF-8")
        return "$WKD_PROXY_BASE_URL?email=$encoded"
    }

    /**
     * First-party VKS fingerprint lookup URL on `api.maproj.org` for a 40-hex
     * OpenPGP fingerprint, or null if [fingerprint] is malformed.
     */
    fun wkdFingerprintProxyUrl(fingerprint: String): String? {
        val clean = fingerprint.trim().uppercase()
        if (clean.length != 40 || !clean.all { it in '0'..'9' || it in 'A'..'F' }) return null
        return "$WKD_PROXY_BASE_URL?fingerprint=$clean"
    }
}
