package com.vayunmathur.news.domain

import java.nio.charset.Charset
import java.nio.charset.UnsupportedCharsetException

/**
 * Pure HTML5 entity decoding and HTTP/HTML charset sniffing.
 *
 * Covers the standard named typographic, punctuation, currency, symbol, and
 * Latin-1/Latin-Extended entities, decimal/hex numeric references (including
 * WHATWG Windows-1252 C1 remapping for `&#128;`..`&#159;`), and optional safe
 * second-pass decoding for double-encoded typography entities (such as
 * `&amp;rsquo;` or `&amp;mdash;`) without ever unescaping `&amp;lt;` / `&amp;gt;`.
 */
object HtmlEntities {
    private const val META_SCAN_BYTES = 8192
    private const val MAX_UNICODE = 0x10FFFF
    private const val SURROGATE_MIN = 0xD800
    private const val SURROGATE_MAX = 0xDFFF
    private const val WIN1252_MIN = 0x80
    private const val WIN1252_MAX = 0x9F

    private val HEADER_CHARSET_REGEX = Regex("""charset\s*=\s*["']?\s*([a-zA-Z0-9._-]+)""", RegexOption.IGNORE_CASE)
    private val META_CHARSET_REGEX =
        Regex(
            """<meta\b[^>]*\bcharset\s*=\s*["']?\s*([a-zA-Z0-9._-]+)""",
            RegexOption.IGNORE_CASE,
        )
    private val META_HTTP_EQUIV_REGEX =
        Regex(
            """<meta\b[^>]*http-equiv\s*=\s*["']?content-type["']?[^>]*content\s*=\s*["'][^"']*charset\s*=\s*([a-zA-Z0-9._-]+)""",
            RegexOption.IGNORE_CASE,
        )
    private val ENTITY_SCAN_REGEX = Regex("""&([a-zA-Z][a-zA-Z0-9]{1,15}|#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7});""")
    private val DOUBLE_TYPOGRAPHY_REGEX =
        Regex("""&([a-zA-Z][a-zA-Z0-9]{1,15}|#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7});""")

    /** WHATWG HTML5 numeric-reference remapping for Windows-1252 C1 codes 0x80..0x9F. */
    private val WIN1252_C1 =
        mapOf(
            0x80 to "\u20AC",
            0x82 to "\u201A",
            0x83 to "\u0192",
            0x84 to "\u201E",
            0x85 to "\u2026",
            0x86 to "\u2020",
            0x87 to "\u2021",
            0x88 to "\u02C6",
            0x89 to "\u2030",
            0x8A to "\u0160",
            0x8B to "\u2039",
            0x8C to "\u0152",
            0x8E to "\u017D",
            0x91 to "\u2018",
            0x92 to "\u2019",
            0x93 to "\u201C",
            0x94 to "\u201D",
            0x95 to "\u2022",
            0x96 to "\u2013",
            0x97 to "\u2014",
            0x98 to "\u02DC",
            0x99 to "\u2122",
            0x9A to "\u0161",
            0x9B to "\u203A",
            0x9C to "\u0153",
            0x9E to "\u017E",
            0x9F to "\u0178",
        )

    private val STRUCTURAL_ENTITIES = setOf("lt", "gt", "amp")

    private val NAMED_ENTITIES: Map<String, String> =
        mapOf(
            // Core XML / HTML
            "amp" to "&",
            "AMP" to "&",
            "lt" to "<",
            "LT" to "<",
            "gt" to ">",
            "GT" to ">",
            "quot" to "\"",
            "QUOT" to "\"",
            "apos" to "'",
            // Spaces & invisible formatting
            "nbsp" to " ",
            "NonBreakingSpace" to " ",
            "ensp" to " ",
            "emsp" to " ",
            "thinsp" to " ",
            "hairsp" to " ",
            "numsp" to " ",
            "puncsp" to " ",
            "shy" to "",
            "zwj" to "\u200D",
            "zwnj" to "\u200C",
            "lrm" to "",
            "rlm" to "",
            // Quotes, dashes, punctuation
            "lsquo" to "\u2018",
            "rsquo" to "\u2019",
            "sbquo" to "\u201A",
            "ldquo" to "\u201C",
            "rdquo" to "\u201D",
            "bdquo" to "\u201E",
            "lsaquo" to "\u2039",
            "rsaquo" to "\u203A",
            "laquo" to "\u00AB",
            "raquo" to "\u00BB",
            "ndash" to "\u2013",
            "mdash" to "\u2014",
            "horbar" to "\u2015",
            "hellip" to "\u2026",
            "mldr" to "\u2026",
            "bull" to "\u2022",
            "middot" to "\u00B7",
            "centerdot" to "\u00B7",
            "prime" to "\u2032",
            "Prime" to "\u2033",
            "dagger" to "\u2020",
            "Dagger" to "\u2021",
            "permil" to "\u2030",
            "sect" to "\u00A7",
            "para" to "\u00B6",
            "iexcl" to "\u00A1",
            "iquest" to "\u00BF",
            "ordf" to "\u00AA",
            "ordm" to "\u00BA",
            "brvbar" to "\u00A6",
            "not" to "\u00AC",
            "macr" to "\u00AF",
            "acute" to "\u00B4",
            "cedil" to "\u00B8",
            "uml" to "\u00A8",
            "circ" to "\u02C6",
            "tilde" to "\u02DC",
            // Currency & legal
            "euro" to "\u20AC",
            "pound" to "\u00A3",
            "yen" to "\u00A5",
            "cent" to "\u00A2",
            "curren" to "\u00A4",
            "copy" to "\u00A9",
            "COPY" to "\u00A9",
            "reg" to "\u00AE",
            "REG" to "\u00AE",
            "trade" to "\u2122",
            "TRADE" to "\u2122",
            // Math & symbols
            "deg" to "\u00B0",
            "plusmn" to "\u00B1",
            "times" to "\u00D7",
            "divide" to "\u00F7",
            "minus" to "\u2212",
            "sup1" to "\u00B9",
            "sup2" to "\u00B2",
            "sup3" to "\u00B3",
            "frac14" to "\u00BC",
            "frac12" to "\u00BD",
            "frac34" to "\u00BE",
            "micro" to "\u00B5",
            "fnof" to "\u0192",
            "infin" to "\u221E",
            "ne" to "\u2260",
            "le" to "\u2264",
            "ge" to "\u2265",
            "asymp" to "\u2248",
            "larr" to "\u2190",
            "uarr" to "\u2191",
            "rarr" to "\u2192",
            "darr" to "\u2193",
            "harr" to "\u2194",
            "hearts" to "\u2665",
            "spades" to "\u2660",
            "clubs" to "\u2663",
            "diams" to "\u2666",
            "check" to "\u2713",
            "star" to "\u2606",
            // Latin-1 uppercase
            "Agrave" to "\u00C0",
            "Aacute" to "\u00C1",
            "Acirc" to "\u00C2",
            "Atilde" to "\u00C3",
            "Auml" to "\u00C4",
            "Aring" to "\u00C5",
            "AElig" to "\u00C6",
            "Ccedil" to "\u00C7",
            "Egrave" to "\u00C8",
            "Eacute" to "\u00C9",
            "Ecirc" to "\u00CA",
            "Euml" to "\u00CB",
            "Igrave" to "\u00CC",
            "Iacute" to "\u00CD",
            "Icirc" to "\u00CE",
            "Iuml" to "\u00CF",
            "ETH" to "\u00D0",
            "Ntilde" to "\u00D1",
            "Ograve" to "\u00D2",
            "Oacute" to "\u00D3",
            "Ocirc" to "\u00D4",
            "Otilde" to "\u00D5",
            "Ouml" to "\u00D6",
            "Oslash" to "\u00D8",
            "Ugrave" to "\u00D9",
            "Uacute" to "\u00DA",
            "Ucirc" to "\u00DB",
            "Uuml" to "\u00DC",
            "Yacute" to "\u00DD",
            "THORN" to "\u00DE",
            "szlig" to "\u00DF",
            // Latin-1 lowercase
            "agrave" to "\u00E0",
            "aacute" to "\u00E1",
            "acirc" to "\u00E2",
            "atilde" to "\u00E3",
            "auml" to "\u00E4",
            "aring" to "\u00E5",
            "aelig" to "\u00E6",
            "ccedil" to "\u00E7",
            "egrave" to "\u00E8",
            "eacute" to "\u00E9",
            "ecirc" to "\u00EA",
            "euml" to "\u00EB",
            "igrave" to "\u00EC",
            "iacute" to "\u00ED",
            "icirc" to "\u00EE",
            "iuml" to "\u00EF",
            "eth" to "\u00F0",
            "ntilde" to "\u00F1",
            "ograve" to "\u00F2",
            "oacute" to "\u00F3",
            "ocirc" to "\u00F4",
            "otilde" to "\u00F5",
            "ouml" to "\u00F6",
            "oslash" to "\u00F8",
            "ugrave" to "\u00F9",
            "uacute" to "\u00FA",
            "ucirc" to "\u00FB",
            "uuml" to "\u00FC",
            "yacute" to "\u00FD",
            "thorn" to "\u00FE",
            "yuml" to "\u00FF",
            // Common Latin Extended
            "OElig" to "\u0152",
            "oelig" to "\u0153",
            "Scaron" to "\u0160",
            "scaron" to "\u0161",
            "Yuml" to "\u0178",
            "Zcaron" to "\u017D",
            "zcaron" to "\u017E",
            "Scedil" to "\u015E",
            "scedil" to "\u015F",
            "Gbreve" to "\u011E",
            "gbreve" to "\u011F",
            "Idot" to "\u0130",
            "inodot" to "\u0131",
            "Lstrok" to "\u0141",
            "lstrok" to "\u0142",
            "Cacute" to "\u0106",
            "cacute" to "\u0107",
            "Nacute" to "\u0143",
            "nacute" to "\u0144",
            "Sacute" to "\u015A",
            "sacute" to "\u015B",
            "Zacute" to "\u0179",
            "zacute" to "\u017A",
            "Zdot" to "\u017B",
            "zdot" to "\u017C",
            "Aogon" to "\u0104",
            "aogon" to "\u0105",
            "Eogon" to "\u0118",
            "eogon" to "\u0119",
            // Common Greek
            "alpha" to "\u03B1",
            "beta" to "\u03B2",
            "gamma" to "\u03B3",
            "delta" to "\u03B4",
            "Delta" to "\u0394",
            "epsilon" to "\u03B5",
            "mu" to "\u03BC",
            "pi" to "\u03C0",
            "sigma" to "\u03C3",
            "Sigma" to "\u03A3",
            "omega" to "\u03C9",
            "Omega" to "\u03A9",
        )

    /**
     * Decodes HTML named and numeric character references in [text].
     *
     * When [decodeDoubleTypography] is true, runs one guarded second pass for
     * double-encoded typography entities (e.g. `&amp;rsquo;`, `&amp;nbsp;`,
     * `&amp;quot;`, `&amp;#8217;`) while refusing to double-decode structural
     * XML entities (`&amp;lt;`, `&amp;gt;`, `&amp;amp;`).
     */
    fun decode(
        text: String,
        decodeDoubleTypography: Boolean = false,
    ): String {
        val cleaned =
            if ('&' !in text) {
                text
            } else {
                val pass1 =
                    ENTITY_SCAN_REGEX.replace(text) { match ->
                        decodeOne(match.groupValues[1]) ?: match.value
                    }
                if (decodeDoubleTypography && '&' in pass1) {
                    DOUBLE_TYPOGRAPHY_REGEX.replace(pass1) { match ->
                        val body = match.groupValues[1]
                        if (body.lowercase() in STRUCTURAL_ENTITIES) {
                            match.value
                        } else {
                            decodeOne(body) ?: match.value
                        }
                    }
                } else {
                    pass1
                }
            }
        return normalizeInvisibleChars(cleaned)
    }

    private fun decodeOne(body: String): String? {
        NAMED_ENTITIES[body]?.let { return it }
        if (!body.startsWith("#")) return null
        val cp =
            if (body.length > 1 && (body[1] == 'x' || body[1] == 'X')) {
                body.substring(2).toIntOrNull(16)
            } else {
                body.substring(1).toIntOrNull()
            } ?: return null
        if (cp in WIN1252_MIN..WIN1252_MAX) {
            return WIN1252_C1[cp] ?: ""
        }
        if (cp !in 1..MAX_UNICODE || cp in SURROGATE_MIN..SURROGATE_MAX) return null
        if (cp == 0xA0) return " "
        if (cp == 0xAD) return ""
        return Character.toChars(cp).concatToString()
    }

    private fun normalizeInvisibleChars(text: String): String {
        var needsWork = false
        for (i in 0 until text.length) {
            val c = text[i]
            if (c == '\u00A0' || c == '\u00AD' || c == '\u200B' || c == '\uFEFF') {
                needsWork = true
                break
            }
        }
        if (!needsWork) return text
        val sb = StringBuilder(text.length)
        for (i in 0 until text.length) {
            when (val c = text[i]) {
                '\u00A0' -> sb.append(' ')
                '\u00AD', '\u200B', '\uFEFF' -> Unit
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /**
     * Decodes raw HTTP response [bytes] to a [String] using spec-order charset
     * detection: BOM -> HTTP [contentType] header -> HTML `<meta charset>` ->
     * validated UTF-8 with Windows-1252 fallback for non-UTF-8 byte streams.
     */
    fun decodeHtmlBytes(
        bytes: ByteArray,
        contentType: String? = null,
    ): String {
        if (bytes.isEmpty()) return ""
        detectBomCharset(bytes)?.let { (charset, offset) ->
            return String(bytes, offset, bytes.size - offset, charset)
        }
        val headerCharset = contentType?.let { parseHeaderCharset(it) }
        val resolved =
            headerCharset
                ?: sniffMetaCharset(bytes)
                ?: chooseDefaultCharset(bytes)
        return String(bytes, resolved)
    }

    private fun detectBomCharset(bytes: ByteArray): Pair<Charset, Int>? =
        when {
            bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte() -> Charsets.UTF_8 to 3
            bytes.size >= 2 &&
                bytes[0] == 0xFE.toByte() &&
                bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE to 2
            bytes.size >= 2 &&
                bytes[0] == 0xFF.toByte() &&
                bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE to 2
            else -> null
        }

    private fun parseHeaderCharset(contentType: String): Charset? {
        val raw = HEADER_CHARSET_REGEX.find(contentType)?.groupValues?.get(1) ?: return null
        return resolveCharset(raw)
    }

    private fun sniffMetaCharset(bytes: ByteArray): Charset? {
        val prefixLen = minOf(bytes.size, META_SCAN_BYTES)
        val ascii = String(bytes, 0, prefixLen, Charsets.ISO_8859_1)
        val raw =
            META_CHARSET_REGEX.find(ascii)?.groupValues?.get(1)
                ?: META_HTTP_EQUIV_REGEX.find(ascii)?.groupValues?.get(1)
                ?: return null
        return resolveCharset(raw)
    }

    /**
     * Resolves a charset label per WHATWG Encoding Standard (`iso-8859-1` and
     * `latin1` map to `windows-1252` so 0x80..0x9F smart punctuation decodes).
     */
    private fun resolveCharset(label: String): Charset? {
        val normalized = label.trim().lowercase()
        val canonical =
            when (normalized) {
                "utf8", "utf-8" -> "UTF-8"
                "iso-8859-1", "iso_8859-1", "latin1", "latin-1", "l1", "cp819", "us-ascii", "ascii" -> "windows-1252"
                "win1252", "cp1252", "windows-1252" -> "windows-1252"
                "gb2312", "gbk" -> "GB18030"
                else -> normalized
            }
        return try {
            Charset.forName(canonical)
        } catch (_: UnsupportedCharsetException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /**
     * Chooses UTF-8 unless the stream has invalid UTF-8 sequences and no
     * overriding preponderance of valid multi-byte UTF-8 sequences (which
     * indicates a genuine Windows-1252 / Latin-1 document rather than a UTF-8
     * document with one stray legacy byte in a comment).
     */
    private fun chooseDefaultCharset(bytes: ByteArray): Charset {
        var validMulti = 0
        var invalid = 0
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            when {
                b0 < 0x80 -> i++
                b0 in 0xC2..0xDF && i + 1 < bytes.size && isCont(bytes[i + 1]) -> {
                    validMulti++
                    i += 2
                }
                b0 in 0xE0..0xEF &&
                    i + 2 < bytes.size &&
                    isCont(bytes[i + 1]) &&
                    isCont(bytes[i + 2]) -> {
                    validMulti++
                    i += 3
                }
                b0 in 0xF0..0xF4 &&
                    i + 3 < bytes.size &&
                    isCont(bytes[i + 1]) &&
                    isCont(bytes[i + 2]) &&
                    isCont(bytes[i + 3]) -> {
                    validMulti++
                    i += 4
                }
                else -> {
                    invalid++
                    i++
                }
            }
        }
        return if (invalid > 0 && invalid >= validMulti) {
            resolveCharset("windows-1252") ?: Charsets.ISO_8859_1
        } else {
            Charsets.UTF_8
        }
    }

    private fun isCont(b: Byte): Boolean = (b.toInt() and 0xC0) == 0x80
}
