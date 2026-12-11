package com.vayunmathur.securemail.domain.mail

/**
 * Pure MIME helpers shared by the receive path (service-side decrypt on
 * arrival) and the UI-side decrypt fallback. No Android imports — base64
 * stays at the call sites.
 */
object MimeCodec {

    fun newMessageId(): String = "${java.util.UUID.randomUUID()}@${AddressValidator.OWN_DOMAIN}"

    /**
     * Minimal text/plain body with protected headers. The sending address goes
     * in `From:` so recipients resolve the right (per-alias) key to verify.
     */
    fun buildPlainBody(from: String, subject: String, body: String, messageId: String): ByteArray {
        val safeFrom = from.replace(Regex("[\\r\\n]"), "").trim()
        val safeSubject = subject.replace(Regex("[\\r\\n]"), " ")
        val safeMessageId = messageId.replace(Regex("[\\r\\n<>]"), "").trim()
        return (
            "From: $safeFrom\r\n" +
                "Subject: $safeSubject\r\n" +
                "Message-ID: <$safeMessageId>\r\n" +
                "MIME-Version: 1.0\r\n" +
                "Content-Type: text/plain; charset=utf-8; protected-headers=\"v1\"\r\n" +
                "Content-Transfer-Encoding: 8bit\r\n" +
                "\r\n" +
                "$body\r\n"
            ).toByteArray(Charsets.UTF_8)
    }

    /**
     * Wraps an armored PGP MESSAGE in the RFC 3156 multipart/encrypted envelope:
     * control part (`application/pgp-encrypted`, `Version: 1`) + data part.
     * §4 requires the data part to be armored — Proton, GnuPG and Thunderbird
     * reject bare base64 there.
     */
    fun buildEncryptedEnvelope(armoredMessage: String): ByteArray {
        val boundary = "maemail-${java.util.UUID.randomUUID().toString().take(8)}"
        val armored = armoredMessage.trimEnd().lines().joinToString("\r\n")
        return (
            "MIME-Version: 1.0\r\n" +
                "Content-Type: multipart/encrypted; boundary=\"$boundary\"; " +
                "protocol=\"application/pgp-encrypted\"\r\n" +
                "\r\n" +
                "--$boundary\r\n" +
                "Content-Type: application/pgp-encrypted\r\n" +
                "Content-Description: PGP/MIME version identification\r\n" +
                "\r\n" +
                "Version: 1\r\n" +
                "\r\n" +
                "--$boundary\r\n" +
                "Content-Type: application/octet-stream; name=\"encrypted.asc\"\r\n" +
                "Content-Description: OpenPGP encrypted message\r\n" +
                "Content-Disposition: inline; filename=\"encrypted.asc\"\r\n" +
                "\r\n" +
                "$armored\r\n" +
                "--$boundary--\r\n"
            ).toByteArray(Charsets.UTF_8)
    }

    /**
     * Extracts the raw PGP bytes from an RFC 3156 multipart/encrypted envelope
     * as base64. The data part is normally an ASCII-armored `PGP MESSAGE`
     * (what Proton/GnuPG/Thunderbird send, and what SecureMail sends since it
     * federates); older SecureMail blobs carried bare base64 instead, which is
     * still accepted. Returns null when the input is not such an envelope.
     */
    // Malformed MIME envelopes return null so callers treat the frame as raw PGP or undecryptable.
    @Suppress("TooGenericExceptionCaught")
    fun extractPgpPayloadB64(envelope: ByteArray): String? {
        return try {
            val dataBody = extractEncryptedDataPart(envelope.toString(Charsets.UTF_8)) ?: return null
            val armorStart = dataBody.indexOf(ARMOR_BEGIN)
            if (armorStart >= 0) {
                dearmorBody(dataBody.substring(armorStart))
            } else {
                // Legacy bare-base64 part from older SecureMail blobs.
                dataBody.lineSequence()
                    .map { it.trim() }
                    .dropWhile { it.isEmpty() }
                    .takeWhile { it.isNotEmpty() && !it.startsWith("--") }
                    .joinToString("")
                    .ifEmpty { null }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractEncryptedDataPart(rawEnvelope: String): String? {
        val (headers, body) = splitEntity(rawEnvelope)
        val contentType = headers["content-type"].orEmpty()
        val mediaType = contentType.substringBefore(';').trim().lowercase()
        val protocol = param(contentType, "protocol")?.lowercase()
        val boundary = param(contentType, "boundary")?.takeIf { it.isNotEmpty() }
        if (mediaType != "multipart/encrypted" || protocol != "application/pgp-encrypted" || boundary == null) {
            return null
        }
        val parts = multipartParts(body, boundary)
        // RFC 3156 §4: exactly two parts — control (application/pgp-encrypted)
        // followed by data (application/octet-stream). Rejecting outer wrappers
        // prevents unsigned MIME parts from wrapping an encrypted payload.
        if (parts.size != 2) return null
        val (controlHeaders, _) = splitEntity(parts[0])
        val controlType = controlHeaders["content-type"].orEmpty().substringBefore(';').trim().lowercase()
        val (dataHeaders, dataBody) = splitEntity(parts[1])
        val dataType = dataHeaders["content-type"].orEmpty().substringBefore(';').trim().lowercase()
        return if (controlType == "application/pgp-encrypted" && dataType == "application/octet-stream") {
            dataBody
        } else {
            null
        }
    }

    /**
     * Base64 body of an armored block starting at `-----BEGIN PGP MESSAGE-----`
     * (RFC 9580 §6.2): skips armor headers (`Key: value` up to the blank line),
     * stops at the CRC24 line (`=xxxx`) or the END line.
     */
    private fun dearmorBody(armored: String): String? {
        val lines = armored.lineSequence().map { it.trim() }.drop(1).toList()
        val endIdx = lines.indexOfFirst { it == ARMOR_END }
        if (endIdx < 0) return null
        val contentLines = lines.subList(0, endIdx)
        val firstNonEmpty = contentLines.indexOfFirst { it.isNotEmpty() }.takeIf { it >= 0 } ?: return null
        val bodyStart = if (contentLines[firstNonEmpty].contains(':')) {
            contentLines.indexOfFirst { it.isEmpty() }.takeIf { it > firstNonEmpty }?.plus(1) ?: return null
        } else {
            firstNonEmpty
        }
        val b64 = contentLines.drop(bodyStart)
            .dropWhile { it.isEmpty() }
            .takeWhile { it.isNotEmpty() && !it.startsWith("=") && !it.startsWith("-----") }
            .joinToString("")
        return b64.ifEmpty { null }
    }

    private const val ARMOR_BEGIN = "-----BEGIN PGP MESSAGE-----"
    private const val ARMOR_END = "-----END PGP MESSAGE-----"

    /**
     * A parsed message. [body] is always plain text (previews, quoting, and the
     * fallback view); [html] is the sender's HTML part when there is one, which
     * the reader renders so links and formatting survive.
     */
    data class MimeContent(val subject: String, val body: String, val from: String, val html: String?)

    /**
     * Parses a MIME message: our own composer's text/plain, and whatever other
     * providers send (Proton, Gmail): folded headers, RFC 2047 encoded-words,
     * quoted-printable/base64 bodies in any charset, and multipart trees.
     */
    fun parseMime(mime: String): MimeContent {
        val (headers, body) = splitEntity(mime)
        val html = findPart(headers, body, "text/html")
        val charset = param(headers["content-type"].orEmpty(), "charset")
        val text = findPart(headers, body, "text/plain")
            ?: html?.let(::htmlToText)
            ?: decodeTransfer(body, headers["content-transfer-encoding"], charset)
        return MimeContent(
            subject = decodeWords(headers["subject"].orEmpty()),
            body = text.trimEnd(),
            from = decodeWords(headers["from"].orEmpty()),
            html = html,
        )
    }

    /** Header map (lowercase names, unfolded values; first occurrence wins) + raw body. */
    private fun splitEntity(entity: String): Pair<Map<String, String>, String> {
        val text = entity.replace("\r\n", "\n")
        val end = text.indexOf("\n\n").takeIf { it >= 0 }
        val headerBlock = if (end == null) text else text.substring(0, end)
        val body = if (end == null) "" else text.substring(end + 2)
        val headers = mutableMapOf<String, String>()
        var name: String? = null
        val value = StringBuilder()
        fun flush() {
            name?.let { headers.putIfAbsent(it, value.toString().trim()) }
        }
        for (line in headerBlock.split("\n")) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && name != null) {
                value.append(' ').append(line.trim())
            } else {
                flush()
                val colon = line.indexOf(':')
                name = if (colon > 0) line.substring(0, colon).trim().lowercase() else null
                value.setLength(0)
                if (colon > 0) value.append(line.substring(colon + 1))
            }
        }
        flush()
        return headers to body
    }

    /** Decoded text of the first inline part of [wanted] type, searching multipart trees depth-first. */
    private fun findPart(headers: Map<String, String>, body: String, wanted: String): String? {
        val disposition = headers["content-disposition"].orEmpty().substringBefore(';').trim().lowercase()
        if (disposition == "attachment") return null
        val type = headers["content-type"].orEmpty()
        val mediaType = type.substringBefore(';').trim().lowercase().ifEmpty { "text/plain" }
        if (mediaType.startsWith("multipart/")) {
            val boundary = param(type, "boundary") ?: return null
            return multipartParts(body, boundary).firstNotNullOfOrNull { part ->
                val (h, b) = splitEntity(part)
                findPart(h, b, wanted)
            }
        }
        if (mediaType != wanted) return null
        return decodeTransfer(body, headers["content-transfer-encoding"], param(type, "charset"))
    }

    private fun multipartParts(body: String, boundary: String): List<String> {
        val parts = mutableListOf<String>()
        var current: StringBuilder? = null
        for (line in body.split("\n")) {
            val trimmed = line.trimEnd()
            when (trimmed) {
                "--$boundary--" -> {
                    current?.let { parts += it.toString() }
                    return parts
                }
                "--$boundary" -> {
                    current?.let { parts += it.toString() }
                    current = StringBuilder()
                }
                else -> current?.append(line)?.append('\n')
            }
        }
        current?.let { parts += it.toString() }
        return parts
    }

    private fun param(headerValue: String, key: String): String? {
        val segments = splitParamsOutsideQuotes(headerValue).drop(1)
        for (segment in segments) {
            val eq = segment.indexOf('=')
            if (eq <= 0) continue
            val name = segment.substring(0, eq).trim().lowercase()
            if (name == key.lowercase()) {
                return segment.substring(eq + 1).trim().removeSurrounding("\"")
            }
        }
        return null
    }

    private fun splitParamsOutsideQuotes(value: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        for (c in value) {
            when {
                c == '"' -> { inQuotes = !inQuotes; cur.append(c) }
                c == ';' && !inQuotes -> { out += cur.toString(); cur.setLength(0) }
                else -> cur.append(c)
            }
        }
        out += cur.toString()
        return out
    }

    private fun charsetOf(name: String?): java.nio.charset.Charset =
        runCatching { java.nio.charset.Charset.forName(name ?: "UTF-8") }.getOrDefault(Charsets.UTF_8)

    private fun decodeTransfer(body: String, encoding: String?, charset: String?): String =
        when (encoding?.trim()?.lowercase()) {
            "base64" -> runCatching {
                String(java.util.Base64.getMimeDecoder().decode(body.trim()), charsetOf(charset))
            }.getOrDefault(body)
            "quoted-printable" -> String(decodeQuotedPrintable(body, underscoreIsSpace = false), charsetOf(charset))
            else -> body
        }

    private fun decodeQuotedPrintable(text: String, underscoreIsSpace: Boolean): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val src = text.replace("=\n", "")
        var i = 0
        while (i < src.length) {
            val c = src[i]
            val hex = if (c == '=' && i + 2 < src.length) src.substring(i + 1, i + 3).toIntOrNull(16) else null
            when {
                hex != null -> { out.write(hex); i += 3 }
                c == '_' && underscoreIsSpace -> { out.write(' '.code); i++ }
                else -> { out.write(c.toString().toByteArray(Charsets.UTF_8)); i++ }
            }
        }
        return out.toByteArray()
    }

    /** RFC 2047 encoded-words (`=?charset?B|Q?text?=`), e.g. non-ASCII subjects. */
    private fun decodeWords(value: String): String =
        Regex("""=\?([^?]+)\?([BbQq])\?([^?]*)\?=(\s+(?==\?))?""").replace(value) { m ->
            val (charset, enc, data) = m.destructured
            runCatching {
                val bytes = if (enc.equals("B", ignoreCase = true)) {
                    java.util.Base64.getDecoder().decode(data)
                } else {
                    decodeQuotedPrintable(data, underscoreIsSpace = true)
                }
                String(bytes, charsetOf(charset))
            }.getOrDefault(m.value)
        }

    /** Readable plain text from an HTML body (for previews and the no-HTML fallback). */
    fun htmlToText(html: String): String = html
        .replace(Regex("(?is)<(style|script|head)[^>]*>.*?</\\1>"), "")
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</(p|div|tr|li|h[1-6]|blockquote)>"), "\n")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace(Regex("&#(\\d+);")) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        .replace(Regex("(?i)&#x([0-9a-f]+);")) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        .replace("&amp;", "&")
        .replace(Regex("[ \\t]+\n"), "\n")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}
