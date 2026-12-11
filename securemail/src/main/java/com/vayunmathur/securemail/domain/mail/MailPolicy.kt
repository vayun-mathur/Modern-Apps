package com.vayunmathur.securemail.domain.mail

import kotlinx.serialization.Serializable

/**
 * Pure address + envelope validation (no Android imports). Own-domain addresses
 * end in @maemail.org; external addresses federate via SMTP with an encryption
 * fallback decided by [KeyLookupPolicy].
 */
object AddressValidator {

    const val OWN_DOMAIN = "maemail.org"

    private val LOCAL_PART = Regex("^[a-z0-9][a-z0-9._-]{1,62}[a-z0-9]$")
    private val EMAIL = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

    /** True for a claimable own-domain local part (lowercased, 3–64 chars). */
    fun isClaimableLocalPart(local: String): Boolean =
        local.length in 3..64 && LOCAL_PART.matches(local.lowercase())

    /** Canonical own-domain address for a local part, or null when invalid. */
    fun canonicalAddress(local: String): String? {
        val clean = local.trim().lowercase()
        return if (isClaimableLocalPart(clean)) "$clean@$OWN_DOMAIN" else null
    }

    /** True for any syntactically valid email address (own or external). */
    fun isValidAddress(address: String): Boolean =
        EMAIL.matches(address.trim()) && address.trim().length <= 254

    /** True when [address] belongs to this relay's domain. */
    fun isOwnDomain(address: String): Boolean =
        address.trim().substringAfterLast('@', "").lowercase() == OWN_DOMAIN

    /** Splits a comma/semicolon recipient line into trimmed non-empty addresses. */
    fun parseRecipients(line: String): List<String> =
        line.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * Extracts the bare lowercase addr-spec from an RFC 5322 mailbox string
     * such as `"Alice Smith <Alice@Proton.me>"` → `"alice@proton.me"`.
     * Bare addresses pass through trimmed and lowercased.
     */
    fun extractAddress(raw: String): String {
        val trimmed = raw.trim()
        val lt = trimmed.lastIndexOf('<')
        val gt = if (lt >= 0) trimmed.indexOf('>', lt + 1) else -1
        val candidate = if (lt >= 0 && gt > lt + 1) trimmed.substring(lt + 1, gt) else trimmed
        return candidate.trim().lowercase()
    }

    /** Parsed RFC 6068 `mailto:` URI components. */
    data class MailtoParts(
        val to: String = "",
        val cc: String = "",
        val bcc: String = "",
        val subject: String = "",
        val body: String = "",
    )

    /** Parses an RFC 6068 `mailto:` URI into sanitized recipient/subject/body fields. */
    fun parseMailto(uri: String): MailtoParts {
        val rest = uri.removePrefix("mailto:").removePrefix("MAILTO:")
        val qIdx = rest.indexOf('?')
        val pathPart = if (qIdx >= 0) rest.substring(0, qIdx) else rest
        val queryPart = if (qIdx >= 0) rest.substring(qIdx + 1) else ""
        val toList = mutableListOf<String>()
        val ccList = mutableListOf<String>()
        val bccList = mutableListOf<String>()
        toList += parseMailtoRecipients(decodeMailtoComponent(pathPart))
        val (subject, body) = applyMailtoQuery(queryPart, toList, ccList, bccList)
        return MailtoParts(
            to = toList.distinct().joinToString(", "),
            cc = ccList.distinct().joinToString(", "),
            bcc = bccList.distinct().joinToString(", "),
            subject = stripHeaderControls(subject),
            body = body.replace("\u0000", ""),
        )
    }

    private fun applyMailtoQuery(
        queryPart: String,
        toList: MutableList<String>,
        ccList: MutableList<String>,
        bccList: MutableList<String>,
    ): Pair<String, String> {
        var subject = ""
        var body = ""
        if (queryPart.isEmpty()) return subject to body
        for (pair in queryPart.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val key = decodeMailtoComponent(if (eq >= 0) pair.substring(0, eq) else pair).lowercase()
            val value = if (eq >= 0) decodeMailtoComponent(pair.substring(eq + 1)) else ""
            when (key) {
                "to" -> toList += parseMailtoRecipients(value)
                "cc" -> ccList += parseMailtoRecipients(value)
                "bcc" -> bccList += parseMailtoRecipients(value)
                "subject" -> subject = value
                "body" -> body = value
            }
        }
        return subject to body
    }

    private fun decodeMailtoComponent(raw: String): String =
        runCatching { java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)

    private fun stripHeaderControls(raw: String): String =
        raw.replace(Regex("[\\r\\n\\u0000]"), " ").trim()

    private fun parseMailtoRecipients(raw: String): List<String> =
        stripHeaderControls(raw).split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * Envelope metadata for one message. The server stores the envelope + opaque
 * PGP/MIME blob only — never plaintext subject/body. See the Phase 0 wire spec.
 */
@Serializable
data class MessageEnvelope(
    val id: String,
    val from: String,
    val to: List<String>,
    val dateMillis: Long,
    val messageId: String,
    /** Present only for own messages composed unencrypted (fallback opt-in). */
    val unencrypted: Boolean = false,
    val sizeBytes: Long = 0,
    val fetched: Boolean = false,
)

/** Per-recipient send outcome returned by the relay. */
@Serializable
data class SendStatus(
    val recipient: String,
    val queued: Boolean,
    /** "relay" (own-domain live/queued), "federated" (SMTP out), "held". */
    val path: String,
    val detail: String = "",
)
