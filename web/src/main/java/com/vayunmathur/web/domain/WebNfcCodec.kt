package com.vayunmathur.web.domain

import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Base64
import java.util.Locale

/** W3C Web NFC `NDEFRecord` JSON representation exchanged across the bridge. */
@Serializable
data class WebNfcRecord(
    val recordType: String,
    val mediaType: String? = null,
    val id: String? = null,
    val dataBase64: String? = null,
    val encoding: String? = null,
    val lang: String? = null,
)

/** W3C Web NFC `NDEFMessage` JSON representation. */
@Serializable
data class WebNfcMessage(
    val records: List<WebNfcRecord> = emptyList(),
)

/**
 * Pure NFC Forum NDEF binary codec mapping between raw NDEF message bytes and W3C Web NFC
 * `NDEFMessage` / `NDEFRecord` structures (`empty`, `text`, `url`, `smart-poster`, `mime`,
 * `absolute-url`, external `domain:type`, and `unknown`).
 */
object WebNfcCodec {

    private const val TNF_EMPTY = 0x00
    private const val TNF_WELL_KNOWN = 0x01
    private const val TNF_MIME_MEDIA = 0x02
    private const val TNF_ABSOLUTE_URI = 0x03
    private const val TNF_EXTERNAL_TYPE = 0x04
    private const val TNF_UNKNOWN = 0x05

    private const val FLAG_MB = 0x80
    private const val FLAG_ME = 0x40
    private const val FLAG_SR = 0x10
    private const val FLAG_IL = 0x08

    /** NFC Forum URI Record Type Definition (RTD) identifier prefix table (0x00..0x23). */
    private val URI_PREFIXES = arrayOf(
        "",
        "http://www.",
        "https://www.",
        "http://",
        "https://",
        "tel:",
        "mailto:",
        "ftp://anonymous:anonymous@",
        "ftp://ftp.",
        "ftps://",
        "sftp://",
        "smb://",
        "nfs://",
        "ftp://",
        "dav://",
        "news:",
        "telnet://",
        "imap:",
        "rtsp://",
        "urn:",
        "pop:",
        "sip:",
        "sips:",
        "tftp:",
        "btspp://",
        "btl2cap://",
        "btgoep://",
        "tcpobex://",
        "irdaobex://",
        "file://",
        "urn:epc:id:",
        "urn:epc:tag:",
        "urn:epc:pat:",
        "urn:epc:raw:",
        "urn:epc:",
        "urn:nfc:",
    )

    /** Formats a tag UID byte array into W3C Web NFC colon-separated lowercase hex (`04:a1:b2:...`). */
    fun formatSerialNumber(tagId: ByteArray?): String {
        if (tagId == null || tagId.isEmpty()) return ""
        return tagId.joinToString(":") { "%02x".format(Locale.ROOT, it.toInt() and 0xFF) }
    }

    /** Decodes raw NDEF binary bytes into a [WebNfcMessage]. */
    fun decodeMessage(raw: ByteArray): WebNfcMessage {
        if (raw.isEmpty()) return WebNfcMessage(emptyList())
        val records = mutableListOf<WebNfcRecord>()
        var pos = 0
        while (pos < raw.size) {
            val header = raw[pos].toInt() and 0xFF
            pos++
            val tnf = header and 0x07
            val shortRecord = (header and FLAG_SR) != 0
            val hasId = (header and FLAG_IL) != 0
            val isLast = (header and FLAG_ME) != 0

            if (pos >= raw.size) break
            val typeLen = raw[pos].toInt() and 0xFF
            pos++

            val payloadLen = if (shortRecord) {
                if (pos >= raw.size) break
                val v = raw[pos].toInt() and 0xFF
                pos++
                v
            } else {
                if (pos + 4 > raw.size) break
                val v = ((raw[pos].toInt() and 0xFF) shl 24) or
                    ((raw[pos + 1].toInt() and 0xFF) shl 16) or
                    ((raw[pos + 2].toInt() and 0xFF) shl 8) or
                    (raw[pos + 3].toInt() and 0xFF)
                pos += 4
                v
            }

            val idLen = if (hasId) {
                if (pos >= raw.size) break
                val v = raw[pos].toInt() and 0xFF
                pos++
                v
            } else {
                0
            }

            if (payloadLen < 0 || pos + typeLen + idLen + payloadLen > raw.size) break
            val typeBytes = raw.copyOfRange(pos, pos + typeLen)
            pos += typeLen
            val idBytes = if (idLen > 0) raw.copyOfRange(pos, pos + idLen) else null
            pos += idLen
            val payloadBytes = raw.copyOfRange(pos, pos + payloadLen)
            pos += payloadLen

            records += decodeSingleRecord(tnf, typeBytes, idBytes, payloadBytes)
            if (isLast) break
        }
        return WebNfcMessage(records)
    }

    /** Encodes a [WebNfcMessage] into standard NFC Forum binary NDEF bytes. */
    fun encodeMessage(message: WebNfcMessage): ByteArray {
        require(message.records.isNotEmpty()) { "NDEFMessage must contain at least one record" }
        val out = ByteArrayOutputStream()
        message.records.forEachIndexed { index, record ->
            val (tnf, typeBytes, payloadBytes) = encodeSingleRecord(record)
            val idBytes = record.id?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
            var header = tnf and 0x07
            if (index == 0) header = header or FLAG_MB
            if (index == message.records.lastIndex) header = header or FLAG_ME
            val isShort = payloadBytes.size <= 0xFF
            if (isShort) header = header or FLAG_SR
            if (idBytes.isNotEmpty()) header = header or FLAG_IL

            out.write(header)
            out.write(typeBytes.size and 0xFF)
            if (isShort) {
                out.write(payloadBytes.size and 0xFF)
            } else {
                val len = payloadBytes.size
                out.write((len ushr 24) and 0xFF)
                out.write((len ushr 16) and 0xFF)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            if (idBytes.isNotEmpty()) {
                out.write(idBytes.size and 0xFF)
            }
            out.write(typeBytes)
            if (idBytes.isNotEmpty()) out.write(idBytes)
            out.write(payloadBytes)
        }
        return out.toByteArray()
    }

    private fun decodeSingleRecord(
        tnf: Int,
        typeBytes: ByteArray,
        idBytes: ByteArray?,
        payload: ByteArray,
    ): WebNfcRecord {
        val id = idBytes?.toString(Charsets.UTF_8)
        val typeStr = typeBytes.toString(Charsets.UTF_8)
        return when (tnf) {
            TNF_EMPTY -> WebNfcRecord(recordType = "empty", id = id)
            TNF_WELL_KNOWN -> when (typeStr) {
                "T" -> decodeTextRecord(id, payload)
                "U" -> decodeUriRecord(id, payload)
                "Sp" -> WebNfcRecord(
                    recordType = "smart-poster",
                    id = id,
                    dataBase64 = encodeB64(payload),
                )
                else -> WebNfcRecord(
                    recordType = if (typeStr.isNotEmpty()) ":$typeStr" else "unknown",
                    id = id,
                    dataBase64 = encodeB64(payload),
                )
            }
            TNF_MIME_MEDIA -> WebNfcRecord(
                recordType = "mime",
                mediaType = typeStr,
                id = id,
                dataBase64 = encodeB64(payload),
            )
            TNF_ABSOLUTE_URI -> WebNfcRecord(
                recordType = "absolute-url",
                id = id,
                dataBase64 = encodeB64(typeBytes),
            )
            TNF_EXTERNAL_TYPE -> WebNfcRecord(
                recordType = typeStr,
                id = id,
                dataBase64 = encodeB64(payload),
            )
            else -> WebNfcRecord(
                recordType = "unknown",
                id = id,
                dataBase64 = encodeB64(payload),
            )
        }
    }

    private fun decodeTextRecord(id: String?, payload: ByteArray): WebNfcRecord {
        if (payload.isEmpty()) {
            return WebNfcRecord(recordType = "text", id = id, encoding = "utf-8", lang = "en", dataBase64 = "")
        }
        val status = payload[0].toInt() and 0xFF
        val isUtf16 = (status and 0x80) != 0
        val langLen = (status and 0x3F).coerceAtMost(payload.size - 1)
        val lang = payload.copyOfRange(1, 1 + langLen).toString(Charsets.US_ASCII)
        val textBytes = payload.copyOfRange(1 + langLen, payload.size)
        val encoding = if (isUtf16) "utf-16" else "utf-8"
        return WebNfcRecord(
            recordType = "text",
            id = id,
            encoding = encoding,
            lang = lang,
            dataBase64 = encodeB64(textBytes),
        )
    }

    private fun decodeUriRecord(id: String?, payload: ByteArray): WebNfcRecord {
        if (payload.isEmpty()) {
            return WebNfcRecord(recordType = "url", id = id, dataBase64 = "")
        }
        val code = payload[0].toInt() and 0xFF
        val prefix = URI_PREFIXES.getOrElse(code) { "" }
        val suffix = payload.copyOfRange(1, payload.size).toString(Charsets.UTF_8)
        val fullUrl = prefix + suffix
        return WebNfcRecord(
            recordType = "url",
            id = id,
            dataBase64 = encodeB64(fullUrl.toByteArray(Charsets.UTF_8)),
        )
    }

    private fun encodeSingleRecord(record: WebNfcRecord): Triple<Int, ByteArray, ByteArray> {
        val rawData = decodeB64(record.dataBase64)
        return when (record.recordType) {
            "empty" -> Triple(TNF_EMPTY, ByteArray(0), ByteArray(0))
            "text" -> {
                val lang = (record.lang?.takeIf { it.isNotBlank() } ?: "en").take(63)
                val langBytes = lang.toByteArray(Charsets.US_ASCII)
                val enc = record.encoding?.lowercase(Locale.ROOT) ?: "utf-8"
                val isUtf16 = enc.startsWith("utf-16")
                val status = (if (isUtf16) 0x80 else 0x00) or (langBytes.size and 0x3F)
                val textBytes = if (isUtf16) {
                    val str = rawData.toString(Charsets.UTF_8)
                    str.toByteArray(Charset.forName("UTF-16BE"))
                } else {
                    rawData
                }
                val payload = ByteArray(1 + langBytes.size + textBytes.size)
                payload[0] = status.toByte()
                langBytes.copyInto(payload, 1)
                textBytes.copyInto(payload, 1 + langBytes.size)
                Triple(TNF_WELL_KNOWN, "T".toByteArray(Charsets.US_ASCII), payload)
            }
            "url" -> {
                val url = rawData.toString(Charsets.UTF_8)
                var prefixCode = 0
                var stripped = url
                for (code in 1 until URI_PREFIXES.size) {
                    val p = URI_PREFIXES[code]
                    if (url.startsWith(p) && p.length > URI_PREFIXES[prefixCode].length) {
                        prefixCode = code
                        stripped = url.removePrefix(p)
                    }
                }
                val suffixBytes = stripped.toByteArray(Charsets.UTF_8)
                val payload = ByteArray(1 + suffixBytes.size)
                payload[0] = prefixCode.toByte()
                suffixBytes.copyInto(payload, 1)
                Triple(TNF_WELL_KNOWN, "U".toByteArray(Charsets.US_ASCII), payload)
            }
            "smart-poster" -> Triple(TNF_WELL_KNOWN, "Sp".toByteArray(Charsets.US_ASCII), rawData)
            "mime" -> {
                val mime = record.mediaType?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
                Triple(TNF_MIME_MEDIA, mime.toByteArray(Charsets.US_ASCII), rawData)
            }
            "absolute-url" -> Triple(TNF_ABSOLUTE_URI, rawData, ByteArray(0))
            "unknown" -> Triple(TNF_UNKNOWN, ByteArray(0), rawData)
            else -> {
                // External type (`domain:type`) or local type (`:local`)
                if (record.recordType.startsWith(":")) {
                    val localType = record.recordType.removePrefix(":")
                    Triple(TNF_WELL_KNOWN, localType.toByteArray(Charsets.UTF_8), rawData)
                } else {
                    Triple(TNF_EXTERNAL_TYPE, record.recordType.toByteArray(Charsets.UTF_8), rawData)
                }
            }
        }
    }

    private fun encodeB64(bytes: ByteArray): String =
        if (bytes.isEmpty()) "" else Base64.getEncoder().encodeToString(bytes)

    private fun decodeB64(b64: String?): ByteArray =
        if (b64.isNullOrEmpty()) ByteArray(0) else Base64.getDecoder().decode(b64)
}
