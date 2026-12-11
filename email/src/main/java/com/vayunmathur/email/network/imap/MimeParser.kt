package com.vayunmathur.email.network.imap

import android.content.Context
import android.util.Base64
import com.vayunmathur.library.log.Log
import com.vayunmathur.email.data.Attachment
import com.vayunmathur.email.platform.EmlAttachment
import com.vayunmathur.email.platform.ParsedEml
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.regex.Pattern

/**
 * Minimal MIME parser replacing Jakarta Mail's MimeMessage walk.
 * Handles header unfolding, Content-Type params, CTE (base64/qp), RFC2047, charset, multipart split, CID cache.
 */
object MimeParser {

    private const val TAG = "MimeParser"
    private const val HEADER_SEPARATOR_CRLFCRLF_LEN = 4
    private const val HEADER_SEPARATOR_LFLF_LEN = 2
    private const val HEADER_SEPARATOR_CRLFLF_LEN = 3
    private const val CRLF_SECOND = 1
    private const val CRLF_THIRD = 2
    private const val CRLF_FOURTH = 3
    private const val QP_HEX_RADIX = 16
    private const val QP_HEX_PAIR_LEN = 3
    private const val QP_SOFT_BREAK_LEN = 3
    private const val QP_SOFT_BREAK_LF_LEN = 2
    private const val MAX_FILENAME_LEN = 120
    private const val HEADER_SNIFF_LEN = 1024
    private const val EMPTY_BODY_SIZE = 0
    private const val MAX_MULTIPART_DEPTH = 32

    /** A parsed MIME Content-Type header with its type, subtype and parameters. */
    data class ContentTypeInfo(val mainType: String, val subType: String, val params: Map<String, String>) {
        val fullType: String get() = "$mainType/$subType"
        val isMultipart: Boolean get() = mainType.equals("multipart", ignoreCase = true)
        val isText: Boolean get() = mainType.equals("text", ignoreCase = true)
        val isImage: Boolean get() = mainType.equals("image", ignoreCase = true)
    }

    /** A parsed MIME Content-Disposition header with its type and parameters. */
    data class DispositionInfo(val type: String, val params: Map<String, String>) {
        val isAttachment: Boolean get() = type.equals("attachment", ignoreCase = true)
        val isInline: Boolean get() = type.equals("inline", ignoreCase = true)
        val filename: String? get() = params["filename"] ?: params["name"]
    }

    /** One parsed MIME part with its headers, content type and decoded body data. */
    data class ParsedPart(
        val headers: Map<String, String>,
        val rawHeaderBlock: String,
        val contentType: ContentTypeInfo,
        val disposition: DispositionInfo?,
        val contentId: String?,
        val cte: String,
        val rawBodyBytes: ByteArray,
        val decodedBytes: ByteArray,
        val children: List<ParsedPart> = emptyList(),
        val partId: String = "",
        var bodyText: String? = null,
    )

    // ---- Public API ----

    fun parseMessage(
        rfc822Bytes: ByteArray,
        uid: Long,
        accountEmail: String,
        folderName: String,
        context: Context? = null,
    ): Triple<String?, Boolean, List<Attachment>> {
        val root = parsePart(rfc822Bytes, "")
        val triple = collectBodyAndAttachments(root, uid, accountEmail, folderName)
        if (context != null) {
            try {
                extractCidMapInternal(context, root, uid)
            } catch (ignored: Exception) {
                Log.debug(TAG, "extractCidMapInternal failed UID $uid: ${ignored.message}")
            }
        }
        return triple
    }

    fun parseHeaderBlockBytes(headerBytes: ByteArray): Map<String, String> {
        val str = try {
            String(headerBytes, Charsets.UTF_8)
        } catch (_: Exception) {
            String(headerBytes, Charsets.ISO_8859_1)
        }
        return parseHeadersString(str)
    }

    fun parsePart(rawPartBytes: ByteArray, partId: String): ParsedPart {
        return PartParser.parse(rawPartBytes, partId)
    }

    private object PartParser {
        fun parse(rawPartBytes: ByteArray, partId: String, depth: Int = 0): ParsedPart {
            val (headerBytes, bodyBytes) = splitHeaderBody(rawPartBytes)
            val headerStr = String(headerBytes, Charsets.ISO_8859_1)
            val headers = parseHeadersString(headerStr)
            val ct = parseContentType(headers["content-type"])
            val disp = parseDisposition(headers["content-disposition"])
            val cte = (headers["content-transfer-encoding"] ?: "7bit").lowercase().trim()
            val cidRaw = headers["content-id"]?.let { extractCid(it) }

            if (ct.isMultipart) {
                return parseMultipart(headers, headerStr, ct, disp, cidRaw, cte, bodyBytes, partId, depth)
            }

            val decoded = decodeCte(bodyBytes, cte)
            val bodyText = decodeTextBody(ct, decoded)

            return ParsedPart(
                headers,
                headerStr,
                ct,
                disp,
                cidRaw,
                cte,
                bodyBytes,
                decoded,
                emptyList(),
                partId,
                bodyText,
            )
        }

        private fun splitHeaderBody(rawPartBytes: ByteArray): Pair<ByteArray, ByteArray> {
            val sep = findHeaderBodySeparator(rawPartBytes)
                ?: return rawPartBytes to ByteArray(EMPTY_BODY_SIZE)
            val (sepStart, sepLen) = sep
            val headerBytes = rawPartBytes.copyOfRange(0, sepStart)
            val bodyBytes = if (sepStart + sepLen < rawPartBytes.size) {
                rawPartBytes.copyOfRange(sepStart + sepLen, rawPartBytes.size)
            } else {
                ByteArray(EMPTY_BODY_SIZE)
            }
            return headerBytes to bodyBytes
        }

        private fun parseMultipart(
            headers: Map<String, String>,
            headerStr: String,
            ct: ContentTypeInfo,
            disp: DispositionInfo?,
            cidRaw: String?,
            cte: String,
            bodyBytes: ByteArray,
            partId: String,
            depth: Int,
        ): ParsedPart {
            val boundary = ct.params["boundary"]
            if (boundary.isNullOrBlank() || depth >= MAX_MULTIPART_DEPTH) {
                return ParsedPart(
                    headers,
                    headerStr,
                    ct,
                    disp,
                    cidRaw,
                    cte,
                    bodyBytes,
                    ByteArray(EMPTY_BODY_SIZE),
                    emptyList(),
                    partId,
                )
            }
            val subPartsBytes = splitMultipart(bodyBytes, boundary)
            val children = subPartsBytes.mapIndexed { idx, b ->
                val childId = if (partId.isEmpty()) idx.toString() else "$partId.$idx"
                parse(b, childId, depth + 1)
            }
            return ParsedPart(
                headers,
                headerStr,
                ct,
                disp,
                cidRaw,
                cte,
                bodyBytes,
                ByteArray(EMPTY_BODY_SIZE),
                children,
                partId,
            )
        }

        private fun decodeTextBody(ct: ContentTypeInfo, decoded: ByteArray): String? {
            if (!ct.isText) return null
            val charset = ct.params["charset"] ?: "utf-8"
            return decodeCharset(decoded, charset)
        }
    }

    fun collectBodyAndAttachments(
        root: ParsedPart,
        uid: Long,
        accountEmail: String,
        folderName: String,
    ): Triple<String?, Boolean, List<Attachment>> {
        val collector = BodyCollector(uid, accountEmail, folderName)
        collector.walk(root)
        return Triple(collector.body, collector.isHtml, collector.attachments)
    }


    fun parseEmlToParsedMessage(emlBytes: ByteArray, syntheticId: Long, context: Context): ParsedEml {
        val root = parsePart(emlBytes, "")
        val collector = EmlCollector(context, syntheticId)
        collector.walk(root)

        val headers = root.headers
        val from = headers["from"]?.let { decodeHeader(it) } ?: ""
        val subject = headers["subject"]?.let { decodeHeader(it) } ?: "(no subject)"
        val dateStr = headers["date"] ?: ""
        val dateMillis = parseDateToMillis(dateStr)
        val to = headers["to"]?.let { decodeHeader(it) }
        val cc = headers["cc"]?.let { decodeHeader(it) }
        val serverId = headers["message-id"]
        val refs = headers["references"] ?: headers["in-reply-to"]
        val listUnsub = headers["list-unsubscribe"]
        val listUnsubPost = headers["list-unsubscribe-post"]

        val emailMessage = com.vayunmathur.email.data.EmailMessage(
            accountEmail = "eml-viewer",
            folderName = "EML",
            id = syntheticId,
            serverId = serverId,
            threadId = syntheticId.toString(),
            subject = subject,
            from = from,
            to = to,
            cc = cc,
            date = dateStr,
            dateMillis = dateMillis,
            body = collector.body,
            isHtml = collector.isHtml,
            isRead = true,
            references = refs,
            hasAttachments = collector.attachments.isNotEmpty(),
            listUnsubscribe = listUnsub,
            listUnsubscribePost = listUnsubPost
        )
        return ParsedEml(emailMessage, collector.attachments, collector.cidMap)
    }

    private class EmlCollector(private val context: Context, private val syntheticId: Long) {
        var body: String? = null
        var isHtml = false
        val attachments = mutableListOf<EmlAttachment>()
        val cidMap = mutableMapOf<String, File>()

        fun walk(part: ParsedPart) {
            if (part.contentType.isMultipart) {
                part.children.forEach { walk(it) }
                return
            }
            if (absorbInlineImage(part)) return
            absorbAttachmentOrText(part)
        }

        private fun absorbInlineImage(part: ParsedPart): Boolean {
            val cid = part.contentId ?: return false
            if (!(part.contentType.isImage || part.disposition?.isInline == true)) return false
            val dir = File(context.cacheDir, "eml_cid/$syntheticId").also { it.mkdirs() }
            val safeName = safeCacheFileName(part.disposition?.filename, "${cid.hashCode()}.bin")
            val out = File(dir, safeName)
            try {
                if (out.parentFile?.canonicalFile == dir.canonicalFile) {
                    if (!out.exists()) out.writeBytes(part.decodedBytes)
                    cidMap[cid] = out
                }
            } catch (ignored: Exception) {
                Log.debug(TAG, "EML inline image cache failed for $cid: ${ignored.message}")
            }
            return true
        }

        private fun absorbAttachmentOrText(part: ParsedPart) {
            val filename = part.disposition?.filename ?: part.contentType.params["name"]
            if (!filename.isNullOrBlank() || part.disposition?.isAttachment == true) {
                val mime = part.contentType.fullType
                attachments.add(
                    EmlAttachment(
                        fileName = filename ?: "unnamed",
                        mimeType = mime,
                        bytes = part.decodedBytes,
                    ),
                )
                return
            }
            if (!part.contentType.isText) return
            val txt = part.bodyText ?: return
            if (body == null || (part.contentType.subType.equals("html", true) && !isHtml)) {
                body = txt
                isHtml = part.contentType.subType.equals("html", true)
            }
        }
    }

    fun extractCidMap(context: Context, rfc822Bytes: ByteArray, uid: Long): Map<String, File> {
        val root = parsePart(rfc822Bytes, "")
        return extractCidMapInternal(context, root, uid)
    }

    /**
     * Transfer-decode one fetched attachment part. An IMAP `BODY[section]`
     * fetch returns the part still encoded (base64 / quoted-printable), so
     * writing those octets straight to a file saves the encoding text
     * instead of the file the sender sent; [mimeHeaderBytes] is that
     * part's `BODY[section.MIME]` header block, which carries its
     * Content-Transfer-Encoding. A missing header means 7bit identity.
     */
    fun decodeAttachmentBytes(partBytes: ByteArray, mimeHeaderBytes: ByteArray?): ByteArray {
        val headers = mimeHeaderBytes?.let { parseHeaderBlockBytes(it) } ?: emptyMap()
        val cte = (headers["content-transfer-encoding"] ?: "7bit").lowercase().trim()
        return decodeCte(partBytes, cte)
    }

    private fun extractCidMapInternal(context: Context, root: ParsedPart, uid: Long): Map<String, File> {
        val dir = File(context.cacheDir, "cid/$uid").also { it.mkdirs() }
        val collector = CidCollector(dir)
        collector.walk(root)
        collector.reconcileMetas()
        return collector.map
    }

    private fun safeCacheFileName(raw: String?, fallback: String): String {
        if (raw.isNullOrBlank()) return fallback
        val sanitized = sanitizeFilename(raw)
        return if (sanitized == "attachment" && !raw.trim().equals("attachment", ignoreCase = true)) {
            fallback
        } else {
            sanitized
        }
    }

    private fun safeCidMetaKey(cid: String): String =
        Base64.encodeToString(
            cid.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        ).take(MAX_FILENAME_LEN)

    private class CidCollector(private val dir: File) {
        val map = mutableMapOf<String, File>()

        fun walk(part: ParsedPart) {
            if (part.contentType.isMultipart) {
                part.children.forEach { walk(it) }
                return
            }
            absorb(part)
        }

        private fun absorb(part: ParsedPart) {
            val cid = part.contentId ?: return
            if (cid.isBlank()) return
            if (!isInline(part)) return
            val safeName = safeCacheFileName(part.disposition?.filename, "${cid.hashCode()}.bin")
            val outFile = File(dir, safeName)
            val dirCanonical = try { dir.canonicalFile } catch (_: Exception) { return }
            if (try { outFile.parentFile?.canonicalFile != dirCanonical } catch (_: Exception) { true }) return
            if (!outFile.exists()) {
                try {
                    outFile.writeBytes(part.decodedBytes)
                } catch (ignored: Exception) {
                    Log.debug(TAG, "CID cache write failed for $cid: ${ignored.message}")
                }
            }
            if (outFile.exists()) {
                map[cid] = outFile
                try {
                    val metaFile = File(dir, "${safeCidMetaKey(cid)}.meta")
                    if (metaFile.parentFile?.canonicalFile == dirCanonical) {
                        metaFile.writeText("$cid\n${outFile.name}")
                    }
                } catch (ignored: Exception) {
                    Log.debug(TAG, "CID meta write failed for $cid: ${ignored.message}")
                }
            }
        }

        private fun isInline(part: ParsedPart): Boolean {
            return part.contentType.isImage ||
                part.disposition?.isInline == true ||
                part.contentType.fullType.startsWith("image/", true)
        }

        fun reconcileMetas() {
            try {
                dir.listFiles { f -> f.name.endsWith(".meta") }?.forEach { reconcileOne(it) }
            } catch (ignored: Exception) {
                Log.debug(TAG, "CID meta reconciliation failed: ${ignored.message}")
            }
        }

        private fun reconcileOne(meta: File) {
            val lines = try { meta.readLines() } catch (_: Exception) { return }
            val (cid, targetName) = when {
                lines.size >= 2 -> lines[0] to lines[1].trim()
                lines.size == 1 -> meta.name.removeSuffix(".meta") to lines[0].trim()
                else -> return
            }
            if (cid.isBlank() || cid in map || targetName.isBlank()) return
            if (targetName == "." || targetName == ".." || targetName.contains('/') || targetName.contains('\\')) return
            val file = File(dir, targetName)
            val contained = try { file.parentFile?.canonicalFile == dir.canonicalFile } catch (_: Exception) { false }
            if (contained && file.exists()) map[cid] = file
        }
    }

    // ---- Header / CT handling ----

    private object SeparatorMatcher {
        fun matchesCrlfCrlf(bytes: ByteArray, i: Int): Boolean {
            return bytes[i] == '\r'.code.toByte() &&
                bytes[i + CRLF_SECOND] == '\n'.code.toByte() &&
                bytes[i + CRLF_THIRD] == '\r'.code.toByte() &&
                bytes[i + CRLF_FOURTH] == '\n'.code.toByte()
        }

        fun matchesLfLf(bytes: ByteArray, i: Int): Boolean {
            return bytes[i] == '\n'.code.toByte() && bytes[i + CRLF_SECOND] == '\n'.code.toByte()
        }

        fun matchesCrlfLf(bytes: ByteArray, i: Int): Boolean {
            return bytes[i] == '\r'.code.toByte() &&
                bytes[i + CRLF_SECOND] == '\n'.code.toByte() &&
                bytes[i + CRLF_THIRD] == '\n'.code.toByte()
        }
    }

    private fun findHeaderBodySeparator(bytes: ByteArray): Pair<Int, Int>? {
        // Single left-to-right scan so an LF-delimited message whose body later
        // contains CRLFCRLF is split at the real header boundary, not inside the body.
        for (i in bytes.indices) {
            if (i + HEADER_SEPARATOR_CRLFCRLF_LEN <= bytes.size && SeparatorMatcher.matchesCrlfCrlf(bytes, i)) {
                return Pair(i, HEADER_SEPARATOR_CRLFCRLF_LEN)
            }
            if (i + HEADER_SEPARATOR_CRLFLF_LEN <= bytes.size && SeparatorMatcher.matchesCrlfLf(bytes, i)) {
                return Pair(i, HEADER_SEPARATOR_CRLFLF_LEN)
            }
            if (i + HEADER_SEPARATOR_LFLF_LEN <= bytes.size && SeparatorMatcher.matchesLfLf(bytes, i)) {
                return Pair(i, HEADER_SEPARATOR_LFLF_LEN)
            }
        }
        return null
    }

    fun parseHeadersString(headerStr: String): Map<String, String> {
        val builder = HeaderBlockBuilder()
        val lines = headerStr.split("\r\n", "\n")
        for (rawLine in lines) {
            builder.absorb(rawLine)
        }
        return builder.build()
    }

    private class HeaderBlockBuilder {
        private val map = mutableMapOf<String, String>()
        private var currentKey: String? = null
        private var currentVal = StringBuilder()

        fun absorb(rawLine: String) {
            if (rawLine.isEmpty()) return
            val isContinuation = rawLine.firstOrNull()?.let { it == ' ' || it == '\t' } == true
            if (isContinuation && currentKey != null) {
                currentVal.append(' ').append(rawLine.trim())
            } else {
                absorbNewHeader(rawLine)
            }
        }

        private fun absorbNewHeader(rawLine: String) {
            val key = currentKey
            if (key != null) {
                map[key.lowercase()] = currentVal.toString().trim()
            }
            val colonIdx = rawLine.indexOf(':')
            if (colonIdx == -1) {
                currentKey = null
                currentVal = StringBuilder()
                return
            }
            currentKey = rawLine.substring(0, colonIdx).trim()
            currentVal = StringBuilder(rawLine.substring(colonIdx + 1).trim())
        }

        fun build(): Map<String, String> {
            val key = currentKey
            if (key != null) {
                map[key.lowercase()] = currentVal.toString().trim()
            }
            return map
        }
    }

    fun parseContentType(raw: String?): ContentTypeInfo {
        if (raw.isNullOrBlank()) return ContentTypeInfo("text", "plain", emptyMap())
        val semi = raw.indexOf(';')
        val typePart = if (semi == -1) raw.trim() else raw.substring(0, semi).trim()
        val slash = typePart.indexOf('/')
        val main = if (slash == -1) typePart else typePart.substring(0, slash).trim()
        val sub = if (slash == -1) "plain" else typePart.substring(slash + 1).trim()
        val params = mutableMapOf<String, String>()
        if (semi != -1) params.putAll(parseHeaderParams(raw.substring(semi + 1)))
        return ContentTypeInfo(main.lowercase(), sub.lowercase(), params.mapKeys { it.key.lowercase() })
    }

    fun parseDisposition(raw: String?): DispositionInfo? {
        if (raw.isNullOrBlank()) return null
        val semi = raw.indexOf(';')
        val type = if (semi == -1) raw.trim() else raw.substring(0, semi).trim()
        val params = mutableMapOf<String, String>()
        if (semi != -1) params.putAll(parseHeaderParams(raw.substring(semi + 1)))
        return DispositionInfo(type.lowercase(), params.mapKeys { it.key.lowercase() })
    }

    private fun parseHeaderParams(paramStr: String): Map<String, String> {
        val parser = HeaderParamParser(paramStr)
        parser.parse()
        return assembleRfc2231Params(parser.result)
    }

    /**
     * Collapse RFC 2231 parameter forms into the plain parameter they
     * encode. MUAs must not RFC 2047-encode parameter values, so a
     * non-ASCII or long filename arrives as `filename*=UTF-8''%E2%82%AC.pdf`
     * or split as `filename*0*=UTF-8''%E2%82%AC` / `filename*1*=.pdf`
     * (plain `filename*0=`/`filename*1=` for long ASCII values). Keyed
     * verbatim, none of those is `filename`, so the attachment was
     * stored as "unnamed". A plain fallback parameter sent alongside
     * an extended one is superseded by the decoded value.
     */
    private fun assembleRfc2231Params(raw: Map<String, String>): Map<String, String> {
        if (raw.keys.none { it.contains('*') }) return raw
        val result = mutableMapOf<String, String>()
        val extended = mutableMapOf<String, String>()
        val continuations = mutableMapOf<String, MutableMap<Int, Pair<String, Boolean>>>()
        val segmentPattern = Regex("""^(.+)\*(\d+)(\*)?$""")
        for ((key, value) in raw) {
            val lower = key.lowercase()
            val segment = segmentPattern.matchEntire(lower)
            when {
                segment != null -> {
                    val segIndex = segment.groupValues[2].toIntOrNull() ?: continue
                    continuations.getOrPut(segment.groupValues[1]) { mutableMapOf() }[segIndex] =
                        value to segment.groupValues[3].isNotEmpty()
                }
                lower.endsWith("*") -> extended[lower.dropLast(1)] = value
                else -> result[key] = value
            }
        }
        for ((base, segments) in continuations) putDecoded(result, base, decodeRfc2231Segments(segments))
        for ((base, value) in extended) putDecoded(result, base, decodeRfc2231Value(value))
        return result
    }

    private fun putDecoded(result: MutableMap<String, String>, base: String, decoded: String) {
        result.keys.filter { it.equals(base, ignoreCase = true) }.forEach { result.remove(it) }
        result[base] = decoded
    }

    private fun decodeRfc2231Value(value: String): String {
        val (charset, encoded) = splitRfc2231Charset(value)
        return decodeCharset(percentDecodeBytes(encoded), charset)
    }

    private fun decodeRfc2231Segments(segments: Map<Int, Pair<String, Boolean>>): String {
        val ordered = segments.entries.sortedBy { it.key }
        val first = ordered.firstOrNull()?.value
        var charset = "utf-8"
        val allEncoded = ordered.all { it.value.second }
        val out = ByteArrayOutputStream()
        if (allEncoded) {
            // Concatenate before decoding: a multi-byte character may be
            // split across the segment boundary between its %XX bytes.
            val joined = StringBuilder()
            ordered.forEachIndexed { idx, entry ->
                if (idx == 0) {
                    val (cs, encoded) = splitRfc2231Charset(entry.value.first)
                    charset = cs
                    joined.append(encoded)
                } else {
                    joined.append(entry.value.first)
                }
            }
            out.write(percentDecodeBytes(joined.toString()))
        } else {
            ordered.forEachIndexed { idx, entry ->
                val (value, encoded) = entry.value
                if (idx == 0 && encoded) {
                    val (cs, rest) = splitRfc2231Charset(value)
                    charset = cs
                    out.write(percentDecodeBytes(rest))
                } else if (encoded) {
                    out.write(percentDecodeBytes(value))
                } else {
                    out.write(value.toByteArray(Charsets.ISO_8859_1))
                }
            }
            if (first?.second == false && charset == "utf-8") charset = "iso-8859-1"
        }
        return decodeCharset(out.toByteArray(), charset)
    }

    /** Split an RFC 2231 `charset'lang'value` prefix; no prefix means UTF-8 bytes. */
    private fun splitRfc2231Charset(value: String): Pair<String, String> {
        val firstQuote = value.indexOf('\'')
        val secondQuote = if (firstQuote == -1) -1 else value.indexOf('\'', firstQuote + 1)
        if (firstQuote <= 0 || secondQuote == -1) return "utf-8" to value
        return value.substring(0, firstQuote).ifBlank { "utf-8" } to value.substring(secondQuote + 1)
    }

    private fun percentDecodeBytes(encoded: String): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < encoded.length) {
            val hi = if (encoded[i] == '%' && i + 2 <= encoded.lastIndex) {
                Character.digit(encoded[i + 1], QP_HEX_RADIX)
            } else {
                -1
            }
            val lo = if (hi >= 0) Character.digit(encoded[i + 2], QP_HEX_RADIX) else -1
            if (hi >= 0 && lo >= 0) {
                out.write(hi * QP_HEX_RADIX + lo)
                i += QP_HEX_PAIR_LEN
            } else {
                out.write(encoded[i].code and 0xFF)
                i++
            }
        }
        return out.toByteArray()
    }

    private class HeaderParamParser(private val paramStr: String) {
        val result = mutableMapOf<String, String>()
        private var i = 0
        private var keySb = StringBuilder()
        private var valSb = StringBuilder()
        private var inKey = true
        private var inQuotes = false
        private var escaped = false
        private var quotedValue = false
        private var afterClosingQuote = false
        private var currentKey = ""

        fun parse() {
            while (i < paramStr.length) {
                val c = paramStr[i]
                if (inKey) parseKeyChar(c) else parseValueChar(c)
                i++
            }
            if (!inKey && currentKey.isNotBlank()) {
                result[currentKey.trim()] = finishValue()
            }
        }

        private fun parseKeyChar(c: Char) {
            if (c == '=') {
                currentKey = keySb.toString().trim()
                keySb = StringBuilder()
                inKey = false
                valSb = StringBuilder()
            } else if (c == ';' && !inQuotes) {
                keySb = StringBuilder()
            } else {
                keySb.append(c)
            }
        }

        private fun parseValueChar(c: Char) {
            if (escaped) {
                escaped = false
                valSb.append(c)
            } else if (inQuotes && c == '\\') {
                escaped = true
            } else if (!inQuotes && c == '"') {
                inQuotes = true
                quotedValue = true
                afterClosingQuote = false
                // Space between '=' and the opening quote is syntax, not value.
                if (valSb.isBlank()) valSb = StringBuilder()
            } else if (inQuotes && c == '"') {
                inQuotes = false
                afterClosingQuote = true
            } else if (!inQuotes && c == ';') {
                commitValue()
            } else if (afterClosingQuote && (c == ' ' || c == '\t')) {
                // Space between the closing quote and ';' is syntax too;
                // quoted content itself (incl. edge spaces a continuation
                // segment may end with) must survive verbatim.
            } else {
                afterClosingQuote = false
                valSb.append(c)
            }
        }

        /** A quoted value is exact; only unquoted values carry syntax padding. */
        private fun finishValue(): String =
            if (quotedValue) valSb.toString() else valSb.toString().trim().removeSurrounding("\"")

        private fun commitValue() {
            if (currentKey.isNotBlank()) result[currentKey.trim()] = finishValue()
            currentKey = ""
            keySb = StringBuilder()
            valSb = StringBuilder()
            escaped = false
            quotedValue = false
            afterClosingQuote = false
            inKey = true
        }
    }

    fun extractCid(rawCidHeader: String): String? {
        val t = rawCidHeader.trim()
        if (t.isEmpty()) return null
        return t.removePrefix("<").removeSuffix(">").trim().ifBlank { null }
    }

    private fun decodeCte(bytes: ByteArray, cte: String): ByteArray {
        return when (cte) {
            "base64" -> try {
                val str = String(bytes, Charsets.US_ASCII).replace(Regex("\\s"), "")
                if (str.isEmpty()) ByteArray(0) else Base64.decode(str, Base64.DEFAULT)
            } catch (ignored: Exception) {
                Log.status(TAG, "base64 decode failed: ${ignored.message}")
                bytes
            }
            "quoted-printable" -> decodeQuotedPrintable(bytes)
            else -> bytes
        }
    }

    fun decodeQuotedPrintable(bytes: ByteArray): ByteArray = MimeDecoding.decodeQuotedPrintable(bytes)

    fun decodeCharset(bytes: ByteArray, charsetName: String): String =
        MimeDecoding.decodeCharset(bytes, charsetName)

    fun decodeHeader(raw: String): String = MimeDecoding.decodeHeader(raw)

    fun parseDateToMillis(dateStr: String): Long = MimeDecoding.parseDateToMillis(dateStr)

    fun sanitizeFilename(name: String): String = MimeDecoding.sanitizeFilename(name)

    fun splitMultipart(bodyBytes: ByteArray, boundary: String): List<ByteArray> =
        MimeDecoding.splitMultipart(bodyBytes, boundary)

    fun extractHeaderValue(headers: Map<String, String>, name: String): String? {
        return headers[name.lowercase()]?.let { decodeHeader(it) }
    }
}
