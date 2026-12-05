package com.vayunmathur.photos.domain

/**
 * Detects and extracts AVIF Motion Photos: an AVIF still whose XMP item
 * (`mime` / `application/rdf+xml` in the ISOBMFF `meta` box) carries the
 * GCamera MicroVideo packet, with the MP4 clip appended as a trailer.
 * This is the same layout the camera writes for JPEG (still + XMP +
 * trailing MP4, clip length counted back from EOF), carried in AVIF's
 * native item metadata instead of a JPEG APP1 segment. Pure logic over
 * bytes — no Android, no IO — so it unit-tests anywhere.
 */
object AvifMotionPhoto {

    /** One parsed AVIF Motion Photo: the XMP packet and the clip length. */
    data class Info(val xmp: String, val videoLength: Long) {
        /** Absolute byte offset where the clip starts in a file of [fileSize]. */
        fun videoStart(fileSize: Long): Long? =
            MotionPhotoXmp.motionVideoStart(fileSize, videoLength)
    }

    /** True when [bytes] start with an AVIF file-type box. */
    fun isAvif(bytes: ByteArray): Boolean =
        bytes.size >= 12 && String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp" &&
            String(bytes, 8, 4, Charsets.US_ASCII).let { it == "avif" || it == "avis" }

    /** Parses the XMP item + declared clip, or null when not a motion AVIF. */
    fun parse(bytes: ByteArray): Info? {
        if (!isAvif(bytes)) return null
        val xmp = xmpItem(bytes) ?: return null
        val length = MotionPhotoXmp.parseMicroVideoOffset(xmp) ?: return null
        val info = Info(xmp, length)
        if (info.videoStart(bytes.size.toLong()) == null) return null
        return info
    }

    /** The embedded MP4 bytes, or null when [bytes] is not a motion AVIF. */
    fun extractVideo(bytes: ByteArray): ByteArray? {
        val info = parse(bytes) ?: return null
        val start = info.videoStart(bytes.size.toLong())?.toInt() ?: return null
        return bytes.copyOfRange(start, bytes.size)
    }

    // -- ISOBMFF walk: meta -> iinf (mime infe) -> iloc extents --

    private data class Box(val type: String, val start: Int, val payloadStart: Int, val end: Int)

    private fun boxes(bytes: ByteArray, from: Int, until: Int): List<Box> {
        val out = mutableListOf<Box>()
        var off = from
        while (off + 8 <= until && off + 8 <= bytes.size) {
            val size32 = u32(bytes, off) ?: break
            val (size, header) = when {
                size32 == 1L && off + 16 <= bytes.size -> (u64(bytes, off + 8) ?: break) to 16
                size32 == 0L -> (until - off).toLong() to 8
                else -> size32 to 8
            }
            if (size < header || off + size > bytes.size) break
            val type = String(bytes, off + 4, 4, Charsets.US_ASCII)
            out.add(Box(type, off, off + header.toInt(), (off + size).toInt()))
            off += size.toInt()
        }
        return out
    }

    private fun u32(bytes: ByteArray, off: Int): Long? {
        if (off + 4 > bytes.size) return null
        return ((bytes[off].toLong() and 0xFF) shl 24) or ((bytes[off + 1].toLong() and 0xFF) shl 16) or
            ((bytes[off + 2].toLong() and 0xFF) shl 8) or (bytes[off + 3].toLong() and 0xFF)
    }

    private fun u64(bytes: ByteArray, off: Int): Long? {
        val hi = u32(bytes, off) ?: return null
        val lo = u32(bytes, off + 4) ?: return null
        return (hi shl 32) or lo
    }

    private fun u16(bytes: ByteArray, off: Int): Int? {
        if (off + 2 > bytes.size) return null
        return ((bytes[off].toInt() and 0xFF) shl 8) or (bytes[off + 1].toInt() and 0xFF)
    }

    private fun xmpItem(bytes: ByteArray): String? {
        val meta = boxes(bytes, 0, bytes.size).firstOrNull { it.type == "meta" } ?: return null
        val children = boxes(bytes, meta.payloadStart + 4, meta.end)
        val iinf = children.firstOrNull { it.type == "iinf" } ?: return null
        val countLen = if (bytes.getOrNull(iinf.payloadStart)?.toInt() == 1) 4 else 2
        val infes = boxes(bytes, iinf.payloadStart + 4 + countLen, iinf.end)
        var xmpId: Int? = null
        for (infe in infes) {
            val p = infe.payloadStart + 4
            if (String(bytes, p + 4, 4, Charsets.US_ASCII) != "mime") continue
            // mime infe: name (null-terminated), then content type.
            var pos = p + 8
            while (pos < infe.end && bytes[pos].toInt() != 0) pos++
            pos++
            val typeStart = pos
            while (pos < infe.end && bytes[pos].toInt() != 0) pos++
            val contentType = String(bytes, typeStart, pos - typeStart, Charsets.US_ASCII)
            if (!contentType.startsWith("application/rdf+xml")) continue
            xmpId = u16(bytes, p) ?: return null
            break
        }
        val id = xmpId ?: return null
        val iloc = children.firstOrNull { it.type == "iloc" } ?: return null
        return readIlocItem(bytes, iloc, id)?.let { String(it, Charsets.UTF_8) }
    }

    private fun readIlocItem(bytes: ByteArray, iloc: Box, wantedId: Int): ByteArray? {
        var pos = iloc.payloadStart + 4
        val version = bytes.getOrNull(iloc.payloadStart)?.toInt() ?: return null
        val sizes = bytes.getOrNull(pos)?.toInt() ?: return null
        pos++
        val offsetSize = sizes shr 4
        val lengthSize = sizes and 0x0F
        val baseSizes = bytes.getOrNull(pos)?.toInt() ?: return null
        pos++
        val baseOffsetSize = baseSizes shr 4
        val indexSize = baseSizes and 0x0F
        fun read(size: Int): Long? {
            var value = 0L
            repeat(size) {
                val b = bytes.getOrNull(pos) ?: return null
                value = (value shl 8) or (b.toLong() and 0xFF)
                pos++
            }
            return value
        }
        val count = read(if (version == 2) 4 else 2)?.toInt() ?: return null
        repeat(count) {
            val itemId = read(2)?.toInt() ?: return null
            if (version == 1 || version == 2) read(2) ?: return null
            read(2) ?: return null
            val base = read(baseOffsetSize) ?: return null
            val extentCount = read(2)?.toInt() ?: return null
            val extents = mutableListOf<Pair<Long, Long>>()
            repeat(extentCount) {
                if ((version == 1 || version == 2) && indexSize > 0) read(indexSize) ?: return null
                val offset = read(offsetSize) ?: return null
                val length = read(lengthSize) ?: return null
                extents.add(base + offset to length)
            }
            if (itemId == wantedId) {
                val out = java.io.ByteArrayOutputStream()
                for ((offset, length) in extents) {
                    val end = offset + length
                    if (offset < 0 || end > bytes.size) return null
                    out.write(bytes, offset.toInt(), length.toInt())
                }
                return out.toByteArray()
            }
        }
        return null
    }
}
