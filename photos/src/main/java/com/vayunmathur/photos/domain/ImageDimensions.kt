package com.vayunmathur.photos.domain

/** Pixel dimensions of an encoded still, parsed from its header bytes. */
data class ImageDimensions(val width: Int, val height: Int) {
    val isValid: Boolean get() = width > 0 && height > 0
}

/**
 * Header-level dimension reader for the gallery sync: JPEG SOF and
 * AVIF primary `ispe`. Used only when MediaStore reports an unknown
 * (0) size, so a file whose metadata is right is never displayed as
 * 0x0 because the MediaStore row was scanned before/without dims.
 * Works on a header prefix; Motion Photo trailers (MP4 after the
 * still) do not affect either parse.
 */
object ImageDimensionParser {

    private const val HEADER_READ_LIMIT = 512 * 1024

    /** Dimensions of [bytes] in either container, by magic bytes. */
    fun forBytes(bytes: ByteArray): ImageDimensions? = when {
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> jpeg(bytes)
        bytes.size >= 8 && String(bytes, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> avif(bytes)
        else -> null
    }

    /** Read at most the header prefix needed for either parse. */
    fun readHeader(input: java.io.InputStream): ByteArray {
        val buffer = ByteArray(HEADER_READ_LIMIT)
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read <= 0) break
            total += read
            // JPEG SOF and AVIF meta both sit early; stop once found.
            if (forBytes(buffer.copyOf(total)) != null) break
        }
        return buffer.copyOf(total)
    }

    private fun jpeg(bytes: ByteArray): ImageDimensions? {
        var pos = 2
        while (pos + 4 <= bytes.size) {
            if (bytes[pos] != 0xFF.toByte()) return null
            var markerPos = pos + 1
            while (markerPos < bytes.size && bytes[markerPos] == 0xFF.toByte()) markerPos++
            if (markerPos >= bytes.size) return null
            val marker = bytes[markerPos].toInt() and 0xFF
            if (marker == 0xDA) return null
            if (marker == 0xD8 || marker == 0xD9 || marker == 0x01 || marker in 0xD0..0xD7) {
                pos = markerPos + 1
                continue
            }
            if (markerPos + 3 > bytes.size) return null
            val length = ((bytes[markerPos + 1].toInt() and 0xFF) shl 8) or
                (bytes[markerPos + 2].toInt() and 0xFF)
            if (length < 2 || markerPos + 1 + length > bytes.size) return null
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                if (length < 7) return null
                val p = markerPos + 3
                val height = ((bytes[p + 1].toInt() and 0xFF) shl 8) or (bytes[p + 2].toInt() and 0xFF)
                val width = ((bytes[p + 3].toInt() and 0xFF) shl 8) or (bytes[p + 4].toInt() and 0xFF)
                return ImageDimensions(width, height).takeIf { it.isValid }
            }
            pos = markerPos + 1 + length
        }
        return null
    }

    private class Box(val type: String, val payloadStart: Int, val payloadEnd: Int)

    private fun boxes(bytes: ByteArray, start: Int, end: Int): List<Box> {
        val out = mutableListOf<Box>()
        val limit = minOf(end, bytes.size)
        var off = start
        while (off >= 0 && off + 8 <= limit) {
            val size32 = u32(bytes, off)
            val (size, header) = when {
                size32 == 1L && off + 16 <= limit -> u64(bytes, off + 8) to 16
                size32 == 0L -> (limit - off).toLong() to 8
                else -> size32 to 8
            }
            val remaining = (limit - off).toLong()
            if (size < header || size > remaining) break
            val boxEnd = off + size.toInt()
            out.add(Box(String(bytes, off + 4, 4, Charsets.ISO_8859_1), off + header, boxEnd))
            off = boxEnd
        }
        return out
    }

    private fun avif(bytes: ByteArray): ImageDimensions? {
        if (bytes.size < 12 || String(bytes, 4, 4, Charsets.ISO_8859_1) != "ftyp") return null
        val meta = boxes(bytes, 0, bytes.size).firstOrNull { it.type == "meta" } ?: return null
        if (meta.payloadStart + 4 > meta.payloadEnd) return null
        val children = boxes(bytes, meta.payloadStart + 4, meta.payloadEnd)
        val iprp = children.firstOrNull { it.type == "iprp" } ?: return null
        val iprpChildren = boxes(bytes, iprp.payloadStart, iprp.payloadEnd)
        val ipco = iprpChildren.firstOrNull { it.type == "ipco" } ?: return null
        val allProps = boxes(bytes, ipco.payloadStart, ipco.payloadEnd)
        val ispes = allProps.filter { it.type == "ispe" }.mapNotNull { ispeDimensions(bytes, it) }
        if (ispes.isEmpty()) return null
        // Primary item's ispe via pitm + ipma; a gain map's smaller ispe
        // must not win, so the association is authoritative.
        primaryDimensions(bytes, children, iprpChildren, allProps)?.let { return it }
        return ispes.firstOrNull { it.isValid }
    }

    private fun ispeDimensions(bytes: ByteArray, ispe: Box): ImageDimensions? {
        if (ispe.payloadStart + 12 > ispe.payloadEnd) return null
        return ImageDimensions(
            u32(bytes, ispe.payloadStart + 4).toInt(),
            u32(bytes, ispe.payloadStart + 8).toInt(),
        )
    }

    private fun primaryDimensions(
        bytes: ByteArray,
        metaChildren: List<Box>,
        iprpChildren: List<Box>,
        allProps: List<Box>,
    ): ImageDimensions? {
        val pitm = metaChildren.firstOrNull { it.type == "pitm" } ?: return null
        if (pitm.payloadStart + 4 > pitm.payloadEnd) return null
        val primaryId = if ((bytes[pitm.payloadStart].toInt() and 0xFF) == 1) {
            if (pitm.payloadStart + 8 > pitm.payloadEnd) return null
            u32(bytes, pitm.payloadStart + 4).toInt()
        } else {
            if (pitm.payloadStart + 6 > pitm.payloadEnd) return null
            u16(bytes, pitm.payloadStart + 4)
        }
        val ipma = iprpChildren.firstOrNull { it.type == "ipma" } ?: return null
        if (ipma.payloadStart + 4 > ipma.payloadEnd) return null
        var pos = ipma.payloadStart + 4
        val version = bytes[ipma.payloadStart].toInt() and 0xFF
        val flags = u32(bytes, ipma.payloadStart) and 0x00FFFFFFL
        val largeIndex = (flags and 1L) != 0L
        val entryCount: Int
        if (largeIndex) {
            entryCount = readUint(bytes, pos, 4, ipma.payloadEnd)?.also { pos += 4 } ?: return null
        } else {
            val asU16 = readUint(bytes, pos, 2, ipma.payloadEnd)?.also { pos += 2 } ?: return null
            entryCount = if (asU16 == 0) {
                readUint(bytes, pos, 2, ipma.payloadEnd)?.also { pos += 2 } ?: return null
            } else {
                asU16
            }
        }
        if (entryCount < 0) return null
        repeat(entryCount) {
            val itemId = if (version >= 1) {
                readUint(bytes, pos, 4, ipma.payloadEnd)?.also { pos += 4 } ?: return null
            } else {
                readUint(bytes, pos, 2, ipma.payloadEnd)?.also { pos += 2 } ?: return null
            }
            val count = readUint(bytes, pos, 1, ipma.payloadEnd)?.also { pos += 1 } ?: return null
            var dims: ImageDimensions? = null
            repeat(count) {
                val raw = if (largeIndex) {
                    readUint(bytes, pos, 2, ipma.payloadEnd)?.also { pos += 2 } ?: return null
                } else {
                    readUint(bytes, pos, 1, ipma.payloadEnd)?.also { pos += 1 } ?: return null
                }
                val index = raw and if (largeIndex) 0x7FFF else 0x7F
                val named = allProps.getOrNull(index - 1)
                if (itemId == primaryId && named?.type == "ispe") dims = ispeDimensions(bytes, named)
            }
            if (itemId == primaryId) return dims
        }
        return null
    }

    private fun readUint(b: ByteArray, off: Int, size: Int, limit: Int = b.size): Int? {
        if (size < 0 || size > 4 || off < 0 || off + size > minOf(limit, b.size)) return null
        var v = 0
        repeat(size) { v = (v shl 8) or (b[off + it].toInt() and 0xFF) }
        return v
    }

    private fun u16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun u32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or ((b[off + 1].toLong() and 0xFF) shl 16) or
            ((b[off + 2].toLong() and 0xFF) shl 8) or (b[off + 3].toLong() and 0xFF)

    private fun u64(b: ByteArray, off: Int): Long = (u32(b, off) shl 32) or u32(b, off + 4)
}
