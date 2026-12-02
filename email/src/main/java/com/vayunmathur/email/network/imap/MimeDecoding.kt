package com.vayunmathur.email.network.imap

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.regex.Pattern

/** Text/multipart decoding helpers extracted from [MimeParser]. */
internal object MimeDecoding {
    private const val QP_HEX_RADIX = 16
    private const val QP_HEX_PAIR_LEN = 3
    private const val QP_SOFT_BREAK_LEN = 3
    private const val QP_SOFT_BREAK_LF_LEN = 2
    private const val MAX_FILENAME_LEN = 120

fun decodeQuotedPrintable(bytes: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    var i = 0
    while (i < bytes.size) {
        i = QpDecoder.decodeNext(bytes, i, out)
    }
    return out.toByteArray()
}

private object QpDecoder {
    fun decodeNext(bytes: ByteArray, i: Int, out: ByteArrayOutputStream): Int {
        val b = bytes[i]
        if (b != '='.code.toByte()) {
            out.write(b.toInt())
            return i + 1
        }
        if (i + 1 >= bytes.size) return bytes.size
        val softBreak = softBreakLen(bytes, i)
        if (softBreak > 0) return i + softBreak
        return decodeHex(bytes, i, out)
    }

    private fun softBreakLen(bytes: ByteArray, i: Int): Int {
        val next = bytes[i + 1]
        if (next == '\r'.code.toByte()) {
            if (i + QP_SOFT_BREAK_LEN - 1 < bytes.size &&
                bytes[i + QP_SOFT_BREAK_LEN - 1] == '\n'.code.toByte()
            ) {
                return QP_HEX_PAIR_LEN
            }
            return 0
        }
        if (next == '\n'.code.toByte()) return QP_SOFT_BREAK_LF_LEN
        return 0
    }

    private fun decodeHex(bytes: ByteArray, i: Int, out: ByteArrayOutputStream): Int {
        if (i + QP_HEX_PAIR_LEN - 1 < bytes.size) {
            val h1 = bytes[i + 1].toInt().toChar()
            val h2 = bytes[i + 2].toInt().toChar()
            try {
                out.write("$h1$h2".toInt(QP_HEX_RADIX))
                return i + QP_HEX_PAIR_LEN
            } catch (_: Exception) {}
        }
        out.write(bytes[i].toInt())
        return i + 1
    }
}

fun decodeCharset(bytes: ByteArray, charsetName: String): String {
    val name = charsetName.trim().lowercase()
    val candidates = listOf(
        name,
        when (name) {
            "utf8" -> "utf-8"
            "latin1", "iso8859-1", "iso-8859-1" -> "iso-8859-1"
            "windows-1252", "cp1252" -> "windows-1252"
            "windows-1250", "cp1250" -> "windows-1250"
            "us-ascii", "ascii" -> "us-ascii"
            else -> name
        },
        "utf-8",
        "iso-8859-1"
    ).distinct()
    for (cs in candidates) {
        try {
            return String(bytes, Charset.forName(cs))
        } catch (_: Exception) {}
    }
    return String(bytes, Charsets.UTF_8)
}

private val rfc2047Pattern = Pattern.compile("=\\?([^?]+)\\?([bBqQ])\\?([^?]+)\\?=", Pattern.CASE_INSENSITIVE)

fun decodeHeader(raw: String): String {
    var result = raw
    try {
        val matcher = rfc2047Pattern.matcher(raw)
        val sb = StringBuffer()
        while (matcher.find()) {
            val charset = matcher.group(1) ?: "utf-8"
            val enc = matcher.group(2)?.uppercase() ?: "B"
            val encoded = matcher.group(3) ?: ""
            val decoded = try {
                if (enc == "B") {
                    val bytes = Base64.decode(encoded, Base64.DEFAULT)
                    decodeCharset(bytes, charset)
                } else {
                    val qpStr = encoded.replace('_', ' ')
                    val decodedBytes = decodeQuotedPrintable(qpStr.toByteArray(Charsets.ISO_8859_1))
                    decodeCharset(decodedBytes, charset)
                }
            } catch (_: Exception) { encoded }
            matcher.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(decoded))
        }
        matcher.appendTail(sb)
        result = sb.toString()
    } catch (_: Exception) {}
    return result
}

fun parseDateToMillis(dateStr: String): Long {
    if (dateStr.isBlank()) return 0L
    val formats = listOf(
        "EEE, dd MMM yyyy HH:mm:ss Z",
        "EEE, dd MMM yyyy HH:mm:ss zzz",
        "EEE, dd MMM yyyy HH:mm:ss",
        "dd MMM yyyy HH:mm:ss Z",
        "dd MMM yyyy HH:mm:ss zzz",
        "EEE MMM dd HH:mm:ss Z yyyy",
        "EEE MMM dd HH:mm:ss zzz yyyy",
        "EEE MMM dd HH:mm:ss yyyy",
        "yyyy-MM-dd HH:mm:ss Z",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ssZ",
        "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
        "dd-MMM-yyyy HH:mm:ss Z"
    )
    for (fmtStr in formats) {
        try {
            val fmt = java.text.SimpleDateFormat(fmtStr, java.util.Locale.US)
            fmt.isLenient = true
            val d = fmt.parse(dateStr.trim())
            if (d != null) return d.time
        } catch (_: Exception) {}
    }
    try {
        @Suppress("DEPRECATION")
        val d = java.util.Date(dateStr)
        if (d.time != 0L) return d.time
    } catch (_: Exception) {}
    return 0L
}

fun sanitizeFilename(name: String): String {
    var n = name.trim()
    if (n.contains("=?")) n = decodeHeader(n)
    n = n.substringAfterLast('/').substringAfterLast('\\')
    n = n.replace(Regex("[\\r\\n\"]"), "_")
    if (n.length > MAX_FILENAME_LEN) n = n.take(MAX_FILENAME_LEN)
    return n.ifBlank { "attachment" }
}

fun splitMultipart(bodyBytes: ByteArray, boundary: String): List<ByteArray> {
    if (boundary.isBlank()) return emptyList()
    val bodyStr = String(bodyBytes, Charsets.ISO_8859_1)
    val delim = "--$boundary"
    val positions = MultipartSplitter.scan(bodyStr, delim)

    if (positions.size < 2) {
        return MultipartSplitter.singleFallback(bodyStr, positions)
    }

    val result = mutableListOf<ByteArray>()
    for (i in 0 until positions.size - 1) {
        val cur = positions[i]
        if (cur.isClose) break
        MultipartSplitter.slice(bodyStr, cur, positions[i + 1])?.let { result.add(it) }
    }
    return result
}

private data class DelimPos(val start: Int, val end: Int, val isClose: Boolean)

private object MultipartSplitter {
    fun scan(bodyStr: String, delim: String): List<DelimPos> {
        val positions = mutableListOf<DelimPos>()
        var searchFrom = 0
        var done = false
        while (!done) {
            val idx = bodyStr.indexOf(delim, searchFrom)
            if (idx == -1) {
                done = true
            } else {
                positions.add(scanOne(bodyStr, delim, idx))
                if (positions.last().isClose) {
                    done = true
                } else {
                    searchFrom = positions.last().end
                }
            }
        }
        return positions
    }

    private fun scanOne(bodyStr: String, delim: String, idx: Int): DelimPos {
        var lineEnd = bodyStr.indexOf('\n', idx)
        if (lineEnd == -1) lineEnd = bodyStr.length else lineEnd++
        return DelimPos(idx, lineEnd, isCloseDelimiter(bodyStr, delim, idx))
    }

    private fun isCloseDelimiter(bodyStr: String, delim: String, idx: Int): Boolean {
        if (idx + delim.length >= bodyStr.length) return false
        val nl = bodyStr.indexOf('\n', idx)
        val afterDelimPart = if (nl == -1) {
            bodyStr.substring(idx + delim.length)
        } else {
            bodyStr.substring(idx + delim.length, nl)
        }
        return afterDelimPart.trim().startsWith("--")
    }

    fun singleFallback(bodyStr: String, positions: List<DelimPos>): List<ByteArray> {
        if (positions.size == 1 && !positions[0].isClose) {
            val start = positions[0].end
            if (start < bodyStr.length) {
                return listOf(bodyStr.substring(start).toByteArray(Charsets.ISO_8859_1))
            }
        }
        return emptyList()
    }

    fun slice(bodyStr: String, cur: DelimPos, next: DelimPos): ByteArray? {
        val partStart = cur.end
        var partEnd = next.start
        if (partEnd >= 2 && bodyStr[partEnd - 1] == '\n') {
            partEnd--
            if (partEnd > 0 && bodyStr[partEnd - 1] == '\r') partEnd--
        }
        if (partStart > partEnd) return null
        return bodyStr.substring(partStart, partEnd).toByteArray(Charsets.ISO_8859_1)
    }
}
}
