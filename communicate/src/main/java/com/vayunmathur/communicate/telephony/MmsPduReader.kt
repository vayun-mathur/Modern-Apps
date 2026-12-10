package com.vayunmathur.communicate.telephony

/**
 * Minimal reader for inbound MMS PDUs: the WAP-push `M-Notification.ind` (to extract the
 * content-location we must download from) and the downloaded `M-Retrieve.conf` (headers +
 * multipart body → sender + text + media parts). Dependency-free; every entry point is defensive
 * and returns partial results rather than throwing. Best-effort / carrier-dependent.
 */
object MmsPduReader {
    // Field ids (with the 0x80 "well-known short field" bit set).
    private const val F_BCC = 0x81
    private const val F_CC = 0x82
    private const val F_CONTENT_LOCATION = 0x83
    private const val F_CONTENT_TYPE = 0x84
    private const val F_DATE = 0x85
    private const val F_DELIVERY_REPORT = 0x86
    private const val F_EXPIRY = 0x88
    private const val F_FROM = 0x89
    private const val F_MESSAGE_CLASS = 0x8A
    private const val F_MESSAGE_ID = 0x8B
    private const val F_MESSAGE_TYPE = 0x8C
    private const val F_MMS_VERSION = 0x8D
    private const val F_MESSAGE_SIZE = 0x8E
    private const val F_PRIORITY = 0x8F
    private const val F_READ_REPORT = 0x90
    private const val F_REPORT_ALLOWED = 0x91
    private const val F_SUBJECT = 0x96
    private const val F_TO = 0x97
    private const val F_TRANSACTION_ID = 0x98
    private const val F_RETRIEVE_STATUS = 0x99
    private const val F_RETRIEVE_TEXT = 0x9A
    private const val F_STORED = 0xA7
    private const val F_DISTRIBUTION_INDICATOR = 0xB1
    private const val F_RECOMMENDED_RETRIEVAL_MODE = 0xB4
    private const val F_CONTENT_CLASS = 0xBA
    private const val F_DRM_CONTENT = 0xBB
    // WSP value markers.
    private const val BYTE_MASK = 0xFF
    private const val QUOTE_TOKEN = 0x7F
    private const val TEXT_MIN = 0x20
    private const val ADDRESS_PRESENT = 0x80
    private const val TEXT_END = 31
    private const val TEXT_MAX = 0x7E
    private const val MS_PER_SECOND = 1000L
    private const val MAX_SHORT_LENGTH = 30
    private const val BYTE_BITS = 8
    private const val VARINT_BITS = 7
    private const val VARINT_MASK = 0x7F
    private const val VARINT_CONT = 0x80

    /** A parsed MMS notification (m-notification-ind): where to fetch the message and its transaction id. */
    data class Notification(val contentLocation: String?, val transactionId: String?)

    /** One part of a retrieved MMS: content type, bytes and decoded text when textual. */
    data class RetrievedPart(val contentType: String, val data: ByteArray, val text: String?)
    /** A retrieved MMS (m-retrieve-conf) flattened to sender, subject, text and parts. */
    data class Retrieved(
        val from: String?,
        val subject: String?,
        val text: String?,
        val parts: List<RetrievedPart>,
        val dateSeconds: Long,
        val to: List<String> = emptyList(),
        val cc: List<String> = emptyList(),
    )

    /** Parse an M-Notification.ind to get the content-location URL to download. */
    fun parseNotification(pdu: ByteArray): Notification {
        val r = Reader(pdu)
        var contentLocation: String? = null
        var transactionId: String? = null
        while (r.hasRemaining()) {
            val field = r.readByte() and BYTE_MASK
            when (field) {
                F_MESSAGE_TYPE, F_MMS_VERSION, F_PRIORITY, F_DELIVERY_REPORT, F_READ_REPORT,
                F_REPORT_ALLOWED, F_RETRIEVE_STATUS, F_STORED, F_DISTRIBUTION_INDICATOR,
                F_RECOMMENDED_RETRIEVAL_MODE, F_CONTENT_CLASS, F_DRM_CONTENT -> r.readByte()
                F_MESSAGE_CLASS -> r.skipMessageClass()
                F_TRANSACTION_ID -> transactionId = r.readTextString()
                F_MESSAGE_ID -> r.readTextString()
                F_SUBJECT, F_TO, F_CC, F_BCC, F_RETRIEVE_TEXT -> r.readEncodedString()
                F_FROM -> r.skipValueLength()
                F_MESSAGE_SIZE, F_DATE -> r.skipLongInteger()
                F_EXPIRY -> r.skipValueLength()
                F_CONTENT_LOCATION -> contentLocation = r.readTextString()
                else -> {
                    // Unknown field: we can't know its length; stop parsing gracefully.
                    break
                }
            }
        }
        return Notification(contentLocation, transactionId)
    }

    /** Parse a downloaded M-Retrieve.conf into sender + text + media parts. */
    fun parseRetrieved(pdu: ByteArray): Retrieved {
        val r = Reader(pdu)
        var from: String? = null
        var subject: String? = null
        var dateSeconds = System.currentTimeMillis() / MS_PER_SECOND
        val toList = ArrayList<String>()
        val ccList = ArrayList<String>()
        // Header loop — stops when we reach Content-Type (immediately followed by the body).
        var headersDone = false
        while (r.hasRemaining() && !headersDone) {
            val field = r.readByte() and BYTE_MASK
            when (field) {
                F_MESSAGE_TYPE, F_MMS_VERSION, F_PRIORITY, F_DELIVERY_REPORT, F_READ_REPORT,
                F_REPORT_ALLOWED, F_RETRIEVE_STATUS, F_STORED, F_DISTRIBUTION_INDICATOR,
                F_RECOMMENDED_RETRIEVAL_MODE, F_CONTENT_CLASS, F_DRM_CONTENT -> r.readByte()
                F_MESSAGE_CLASS -> r.skipMessageClass()
                F_TRANSACTION_ID, F_MESSAGE_ID -> r.readTextString()
                F_SUBJECT -> subject = r.readEncodedString()
                F_RETRIEVE_TEXT, F_BCC -> r.readEncodedString()
                F_TO -> r.readEncodedString().substringBefore("/TYPE=").takeIf { it.isNotBlank() }?.let(toList::add)
                F_CC -> r.readEncodedString().substringBefore("/TYPE=").takeIf { it.isNotBlank() }?.let(ccList::add)
                F_FROM -> from = r.readFromAddress()
                F_DATE -> dateSeconds = r.readLongInteger()
                F_MESSAGE_SIZE -> r.skipLongInteger()
                F_EXPIRY -> r.skipValueLength()
                F_CONTENT_LOCATION -> r.readTextString()
                F_CONTENT_TYPE -> {
                    r.readContentType()
                    headersDone = true
                }
                else -> headersDone = true
            }
        }
        val parts = runCatching { r.readMultipart() }.getOrDefault(emptyList())
        val text = parts.firstOrNull { it.contentType == "text/plain" }?.text
        return Retrieved(from, subject, text, parts, dateSeconds, toList, ccList)
    }

    private class Reader(val buf: ByteArray) {
        var pos = 0
        fun hasRemaining() = pos < buf.size
        fun readByte(): Int = if (pos < buf.size) buf[pos++].toInt() else 0

        fun skipMessageClass() {
            if (!hasRemaining()) return
            if ((buf[pos].toInt() and ADDRESS_PRESENT) != 0) pos++ else readTextString()
        }

        fun readTextString(): String {
            if (pos < buf.size && (buf[pos].toInt() and BYTE_MASK) == QUOTE_TOKEN) pos++ // Quote
            val start = pos
            while (pos < buf.size && buf[pos].toInt() != 0) pos++
            val s = String(buf, start, pos - start, Charsets.UTF_8)
            if (pos < buf.size) pos++ // consume null
            return s
        }

        /** Encoded-string-value: either a plain text-string or Value-length Charset Text-string. */
        fun readEncodedString(): String {
            if (!hasRemaining()) return ""
            val first = buf[pos].toInt() and BYTE_MASK
            if (first in TEXT_MIN..QUOTE_TOKEN) return readTextString()
            val len = readValueLength().coerceAtLeast(0)
            val end = (pos.toLong() + len.toLong()).coerceAtMost(buf.size.toLong()).toInt()
            // Optional charset short-integer.
            if (pos < end && (buf[pos].toInt() and ADDRESS_PRESENT) != 0) pos++
            val s = readTextString()
            pos = end
            return s
        }

        /** From-value: Value-length (Address-present-token Encoded-string | Insert-address-token). */
        fun readFromAddress(): String? {
            val len = readValueLength().coerceAtLeast(0)
            val end = (pos.toLong() + len.toLong()).coerceAtMost(buf.size.toLong()).toInt()
            if (pos < end) {
                val token = buf[pos++].toInt() and BYTE_MASK
                if (token == ADDRESS_PRESENT) { // address-present
                    val s = readEncodedString()
                    pos = end
                    return s.substringBefore("/TYPE=")
                }
            }
            pos = end
            return null
        }

        fun readValueLength(): Int {
            if (!hasRemaining()) return 0
            val first = buf[pos++].toInt() and BYTE_MASK
            return if (first < TEXT_END) first else readUintvar()
        }

        fun skipValueLength() {
            val len = readValueLength().coerceAtLeast(0)
            pos = (pos.toLong() + len.toLong()).coerceAtMost(buf.size.toLong()).toInt()
        }

        fun readLongInteger(): Long {
            if (!hasRemaining()) return 0
            val len = buf[pos++].toInt() and BYTE_MASK
            if (len > MAX_SHORT_LENGTH) return 0 // not a short-length; bail
            var v = 0L
            repeat(len) {
                if (!hasRemaining()) return v
                v = (v shl BYTE_BITS) or (buf[pos++].toLong() and BYTE_MASK.toLong())
            }
            return v
        }

        fun skipLongInteger() { readLongInteger() }

        fun readUintvar(): Int {
            var result = 0
            var count = 0
            while (pos < buf.size && count < 5) {
                val b = buf[pos++].toInt() and BYTE_MASK
                result = (result shl VARINT_BITS) or (b and VARINT_MASK)
                count++
                if (b and VARINT_CONT == 0) break
            }
            return result
        }

        /** Content-Type value: constrained-media (text/short-int) or general-form (length-prefixed). */
        fun readContentType(): String {
            if (!hasRemaining()) return "application/octet-stream"
            val first = buf[pos].toInt() and BYTE_MASK
            return when {
                first >= ADDRESS_PRESENT -> { pos++; wellKnownContentType(first and VARINT_MASK) } // short-integer
                first in TEXT_MIN..TEXT_MAX -> readTextString() // text media type
                else -> {
                    // General form: value-length, then media type (short-int or text), then params.
                    val len = readValueLength().coerceAtLeast(0)
                    val end = (pos.toLong() + len.toLong()).coerceAtMost(buf.size.toLong()).toInt()
                    val ct = if (pos < end && (buf[pos].toInt() and ADDRESS_PRESENT) != 0) {
                        wellKnownContentType((buf[pos++].toInt() and VARINT_MASK))
                    } else if (pos < end) {
                        readTextString()
                    } else {
                        "application/octet-stream"
                    }
                    pos = end
                    ct
                }
            }
        }

        /** Multipart body: nEntries then each entry = HeadersLen DataLen ContentType *Header Data. */
        fun readMultipart(): List<RetrievedPart> {
            val out = ArrayList<RetrievedPart>()
            if (!hasRemaining()) return out
            val nEntries = readUintvar()
            if (nEntries <= 0) return out
            var i = 0
            while (i < nEntries && hasRemaining()) {
                val before = pos
                val headersLen = readUintvar()
                val dataLen = readUintvar()
                if (headersLen < 0 || dataLen < 0) break
                val headerEnd = (pos.toLong() + headersLen.toLong()).coerceAtMost(buf.size.toLong()).toInt()
                val ct = if (headersLen > 0) readContentType() else "application/octet-stream"
                // Skip the rest of the part headers (content-location/id/etc.).
                pos = headerEnd
                val dataEnd = (pos.toLong() + dataLen.toLong()).coerceAtMost(buf.size.toLong()).toInt()
                val data = buf.copyOfRange(pos, dataEnd)
                pos = dataEnd
                val text = if (ct == "text/plain") String(data, Charsets.UTF_8) else null
                out.add(RetrievedPart(ct, data, text))
                if (pos <= before) break
                i++
            }
            return out
        }
    }

    /** A tiny subset of WSP content-type assigned numbers we may encounter. */
    private val WELL_KNOWN_CONTENT_TYPES = mapOf(
        0x03 to "text/plain",
        0x1D to "image/gif",
        0x1E to "image/jpeg",
        0x1F to "image/tiff",
        0x20 to "image/png",
        0x21 to "application/vnd.wap.multipart.mixed",
        0x22 to "application/vnd.wap.multipart.related",
        0x23 to "application/vnd.wap.multipart.mixed",
        0x33 to "application/vnd.wap.multipart.related",
    )

    private fun wellKnownContentType(code: Int): String =
        WELL_KNOWN_CONTENT_TYPES[code] ?: "application/octet-stream"
}
