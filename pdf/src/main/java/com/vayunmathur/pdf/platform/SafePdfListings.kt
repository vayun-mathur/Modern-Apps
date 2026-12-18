package com.vayunmathur.pdf.platform

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Extended AcroForm field metadata decoded from the trailing `FFX2` section
 * of `listFormFields` (PDF `/Ff` flags, `/MaxLen`, and `/Opt` display options).
 */
data class SafeFormFieldMeta(
    val flags: Int = 0,
    val maxLen: Int = 0,
    val options: List<String> = emptyList(),
) {
    val isReadOnly: Boolean get() = (flags and FLAG_READ_ONLY) != 0
    val isMultiline: Boolean get() = (flags and FLAG_MULTILINE) != 0
    val isPassword: Boolean get() = (flags and FLAG_PASSWORD) != 0
    val isRadio: Boolean get() = (flags and FLAG_RADIO) != 0
    val isPushbutton: Boolean get() = (flags and FLAG_PUSHBUTTON) != 0
    val isCombo: Boolean get() = (flags and FLAG_COMBO) != 0
    val isEdit: Boolean get() = (flags and FLAG_EDIT) != 0
    val isMultiSelect: Boolean get() = (flags and FLAG_MULTI_SELECT) != 0

    /** PDF AcroForm `/Ff` flag bit masks (§12.7.3.1 / §12.7.4). */
    companion object {
        const val FLAG_READ_ONLY = 1 shl 0
        const val FLAG_MULTILINE = 1 shl 12
        const val FLAG_PASSWORD = 1 shl 13
        const val FLAG_RADIO = 1 shl 15
        const val FLAG_PUSHBUTTON = 1 shl 16
        const val FLAG_COMBO = 1 shl 17
        const val FLAG_EDIT = 1 shl 18
        const val FLAG_MULTI_SELECT = 1 shl 21
    }
}

/**
 * Decodes the listing buffers from the native side (`listAnnotations`,
 * `listFormFields`, `searchDocument`, `listLinks`, `listOutline`).
 *
 * Split out of [SafePdfParser] so that file stays under the FileLength limit.
 * [SafePdfParser] keeps thin delegating functions, so every existing
 * `SafePdfParser.parseAnnotations(...)` call site keeps working.
 */
object SafePdfListings {
    private const val MAX_META_ENTRIES = 2048
    private const val FORM_FIELD_EXT_MAGIC = 0x46465832 // "FFX2"

    private val formFieldMetaCache: MutableMap<Long, SafeFormFieldMeta> =
        object : LinkedHashMap<Long, SafeFormFieldMeta>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, SafeFormFieldMeta>?): Boolean =
                size > MAX_META_ENTRIES
        }

    /** Retrieve the extended AcroForm metadata for widget [id], or defaults if absent. */
    fun formFieldMeta(id: Long): SafeFormFieldMeta =
        synchronized(formFieldMetaCache) { formFieldMetaCache[id] } ?: SafeFormFieldMeta()

    internal fun putFormFieldMeta(
        id: Long,
        meta: SafeFormFieldMeta,
    ) {
        synchronized(formFieldMetaCache) { formFieldMetaCache[id] = meta }
    }

    /** Decode the annotation listing buffer from `listAnnotations`. */
    fun parseAnnotations(bytes: ByteArray): List<SafeAnnotation> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.int
        val out = ArrayList<SafeAnnotation>(buf.listCapacity(count, ANNOTATION_MIN_BYTES))
        repeat(count) {
            val id = buf.long
            val subtype = buf.get().toInt()
            val x0 = buf.float
            val y0 = buf.float
            val x1 = buf.float
            val y1 = buf.float
            val color = buf.int
            val contents = readString(buf)
            out.add(SafeAnnotation(id, subtype, x0, y0, x1, y1, color, contents))
        }
        return out
    }

    /**
     * Decode the form-field listing buffer from `listFormFields`.
     *
     * Supports both legacy base buffers and extended `FFX2` buffers carrying
     * `/Ff` flags, `/MaxLen`, and `/Opt` options (stored in [formFieldMeta]).
     */
    fun parseFormFields(bytes: ByteArray): List<SafeFormField> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.int
        val out = ArrayList<SafeFormField>(buf.listCapacity(count, FORM_FIELD_MIN_BYTES))
        repeat(count) {
            val id = buf.long
            val type = buf.get().toInt()
            val x0 = buf.float
            val y0 = buf.float
            val x1 = buf.float
            val y1 = buf.float
            val name = readString(buf)
            val value = readString(buf)
            val checked = buf.get().toInt() != 0
            out.add(SafeFormField(id, type, x0, y0, x1, y1, name, value, checked))
        }
        if (buf.remaining() >= INT_BYTES && buf.int == FORM_FIELD_EXT_MAGIC) {
            parseFormFieldExtSection(buf, out)
        }
        return out
    }

    private fun parseFormFieldExtSection(
        buf: ByteBuffer,
        fields: List<SafeFormField>,
    ) {
        val decoded = ArrayList<Pair<Long, SafeFormFieldMeta>>(fields.size)
        for (field in fields) {
            if (buf.remaining() < FORM_FIELD_EXT_MIN_BYTES) break
            val flags = buf.int
            val maxLen = buf.int
            val optCount = buf.short.toInt() and U16_MASK
            val cap = optCount.coerceIn(0, buf.remaining() / STRING_LEN_BYTES)
            val opts = ArrayList<String>(cap)
            repeat(optCount) {
                opts.add(readString(buf))
            }
            decoded.add(field.id to SafeFormFieldMeta(flags, maxLen, opts))
        }
        synchronized(formFieldMetaCache) {
            for ((id, meta) in decoded) {
                formFieldMetaCache[id] = meta
            }
        }
    }

    /** Decode the search-match buffer from `searchDocument`. */
    fun parseSearchMatches(bytes: ByteArray): List<SafeSearchMatch> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.int
        val out = ArrayList<SafeSearchMatch>(buf.listCapacity(count, SEARCH_MATCH_BYTES))
        repeat(count) {
            val page = buf.int
            out.add(SafeSearchMatch(page, buf.float, buf.float, buf.float, buf.float))
        }
        return out
    }

    /** Decode the link listing buffer from `listLinks`. */
    fun parseLinks(bytes: ByteArray): List<SafeLink> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.int
        val out = ArrayList<SafeLink>(buf.listCapacity(count, LINK_MIN_BYTES))
        repeat(count) {
            val x0 = buf.float
            val y0 = buf.float
            val x1 = buf.float
            val y1 = buf.float
            val dest = buf.int
            val uri = readString(buf)
            out.add(SafeLink(x0, y0, x1, y1, dest, uri))
        }
        return out
    }

    /** Decode the outline buffer from `listOutline`. */
    fun parseOutline(bytes: ByteArray): List<SafeOutlineItem> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.int
        val out = ArrayList<SafeOutlineItem>(buf.listCapacity(count, OUTLINE_MIN_BYTES))
        repeat(count) {
            val level = buf.short.toInt() and U16_MASK
            val page = buf.int
            val title = readString(buf)
            out.add(SafeOutlineItem(level, page, title))
        }
        return out
    }

    private fun ByteBuffer.listCapacity(
        count: Int,
        minRecordBytes: Int,
    ): Int = count.coerceIn(0, remaining() / minRecordBytes)

    private const val ANNOTATION_MIN_BYTES = 8 + 1 + 16 + 4 + 2
    private const val FORM_FIELD_MIN_BYTES = 8 + 1 + 16 + 2 + 2 + 1
    private const val FORM_FIELD_EXT_MIN_BYTES = 4 + 4 + 2
    private const val SEARCH_MATCH_BYTES = 4 + 16
    private const val LINK_MIN_BYTES = 16 + 4 + 2
    private const val OUTLINE_MIN_BYTES = 2 + 4 + 2

    private fun readString(buf: ByteBuffer): String {
        if (buf.remaining() < STRING_LEN_BYTES) {
            throw IllegalArgumentException("readString header truncated")
        }
        val len = buf.short.toInt() and U16_MASK
        if (buf.remaining() < len) {
            throw IllegalArgumentException(
                "readString truncated len=$len remaining=${buf.remaining()}",
            )
        }
        val b = ByteArray(len)
        buf.get(b)
        return String(b, Charsets.UTF_8)
    }

    private const val INT_BYTES = 4
    private const val STRING_LEN_BYTES = 2
    private const val U16_MASK = 0xFFFF
}
