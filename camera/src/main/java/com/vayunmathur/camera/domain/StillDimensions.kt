package com.vayunmathur.camera.domain

/**
 * True pixel dimensions of an encoded still, parsed from the image
 * bytes themselves (JPEG SOF, AVIF `ispe`, TIFF/EXIF tags). Pure and
 * Android-free so every save path can guard against recording a
 * 0x0 still: a dimension is only ever written to file metadata or
 * MediaStore when it was derived from an actual image buffer, and
 * an unknown dimension stays absent rather than becoming 0.
 */
data class StillDimensions(val width: Int, val height: Int) {
    val isValid: Boolean get() = width > 0 && height > 0

    companion object {
        /** First valid candidate, or null when every source is unknown/zero. */
        fun firstValid(vararg candidates: StillDimensions?): StillDimensions? =
            candidates.firstOrNull { it?.isValid == true }

        /** Dimensions after baking a [rotationDegrees] rotation into the pixels. */
        fun upright(width: Int, height: Int, rotationDegrees: Int): StillDimensions {
            val rotated = ((rotationDegrees % 360) + 360) % 360
            return if (rotated == 90 || rotated == 270) {
                StillDimensions(height, width)
            } else {
                StillDimensions(width, height)
            }
        }
    }
}

/** Dimension parsers over encoded still bytes / TIFF payloads. */
object StillDimensionParser {

    /** JPEG dimensions from the first SOF segment, or null. MP4 trailers are ignored. */
    fun jpeg(bytes: ByteArray): StillDimensions? {
        if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return null
        var pos = 2
        while (pos + 4 <= bytes.size) {
            if (bytes[pos] != 0xFF.toByte()) return null
            var markerPos = pos + 1
            while (markerPos < bytes.size && bytes[markerPos] == 0xFF.toByte()) markerPos++
            if (markerPos >= bytes.size) return null
            val marker = bytes[markerPos].toInt() and 0xFF
            if (marker == 0xDA) return null // SOS: no SOF before compressed data
            if (marker == 0xD8 || marker == 0xD9 || marker == 0x01 || marker in 0xD0..0xD7) {
                pos = markerPos + 1
                continue
            }
            if (markerPos + 3 > bytes.size) return null
            val length = ((bytes[markerPos + 1].toInt() and 0xFF) shl 8) or
                (bytes[markerPos + 2].toInt() and 0xFF)
            if (length < 2 || markerPos + 1 + length > bytes.size) return null
            // SOF0..SOF15 except DHT (C4), JPG (C8) and DAC (CC).
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                if (length < 7) return null
                val p = markerPos + 3 // payload: precision(1), height(2), width(2)
                val height = ((bytes[p + 1].toInt() and 0xFF) shl 8) or (bytes[p + 2].toInt() and 0xFF)
                val width = ((bytes[p + 3].toInt() and 0xFF) shl 8) or (bytes[p + 4].toInt() and 0xFF)
                return StillDimensions(width, height).takeIf { it.isValid }
            }
            pos = markerPos + 1 + length
        }
        return null
    }

    /**
     * AVIF dimensions: the primary item's `ispe` (via `pitm` + `ipma`),
     * falling back to the first non-zero `ispe` in `ipco`. Works on a
     * header prefix and tolerates a trailing MP4 (Motion Photo) after
     * the AVIF boxes. With a gain map, `ipco` also holds the gain
     * item's smaller `ispe`, so the primary association is authoritative.
     */
    fun avif(bytes: ByteArray): StillDimensions? {
        if (bytes.size < 12 || String(bytes, 4, 4, Charsets.ISO_8859_1) != "ftyp") return null
        val meta = boxes(bytes, 0, bytes.size).firstOrNull { it.type == "meta" } ?: return null
        val children = boxes(bytes, meta.payloadStart + 4, meta.payloadEnd)
        val iprp = children.firstOrNull { it.type == "iprp" } ?: return null
        val iprpChildren = boxes(bytes, iprp.payloadStart, iprp.payloadEnd)
        val ipco = iprpChildren.firstOrNull { it.type == "ipco" } ?: return null
        val ispes = boxes(bytes, ipco.payloadStart, ipco.payloadEnd)
            .filter { it.type == "ispe" }
            .mapNotNull { ispeDimensions(bytes, it) }
        if (ispes.isEmpty()) return null
        val primary = primaryIspe(bytes, children, iprpChildren, ispes.size)
        return primary ?: ispes.firstOrNull { it.isValid }
    }

    /** Dimensions declared by a TIFF payload (EXIF ImageWidth/Length, then PixelX/Y). */
    fun tiff(tiff: ByteArray): StillDimensions? {
        val reader = TiffReader.create(tiff) ?: return null
        val ifd0 = reader.readIfd(reader.firstIfdOffset) ?: return null
        var width = ifd0.intValue(256) // ImageWidth
        var height = ifd0.intValue(257) // ImageLength
        if (width == null || height == null) {
            val exifOffset = ifd0.intValue(34665) // ExifIFD pointer
            if (exifOffset != null) {
                val exif = reader.readIfd(exifOffset)
                if (exif != null) {
                    width = width ?: exif.intValue(40962) // PixelXDimension
                    height = height ?: exif.intValue(40963) // PixelYDimension
                }
            }
        }
        val w = width ?: return null
        val h = height ?: return null
        return StillDimensions(w, h).takeIf { it.isValid }
    }

    /** Dimensions of [bytes] in either still container, by magic bytes. */
    fun forBytes(bytes: ByteArray): StillDimensions? = when {
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> jpeg(bytes)
        bytes.size >= 8 && String(bytes, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> avif(bytes)
        else -> null
    }

    private class Box(val type: String, val payloadStart: Int, val payloadEnd: Int)

    private fun boxes(bytes: ByteArray, start: Int, end: Int): List<Box> {
        val out = mutableListOf<Box>()
        var off = start
        while (off + 8 <= end && off + 8 <= bytes.size) {
            val size32 = u32(bytes, off)
            val (size, header) = when {
                size32 == 1L && off + 16 <= bytes.size -> u64(bytes, off + 8).toInt() to 16
                size32 == 0L -> (end - off) to 8
                else -> size32.toInt() to 8
            }
            if (size < header || off + size > bytes.size) break
            out.add(Box(String(bytes, off + 4, 4, Charsets.ISO_8859_1), off + header, off + size))
            off += size
        }
        return out
    }

    private fun ispeDimensions(bytes: ByteArray, ispe: Box): StillDimensions? {
        // ispe payload: version/flags(4), width(4), height(4).
        if (ispe.payloadStart + 12 > ispe.payloadEnd || ispe.payloadStart + 12 > bytes.size) return null
        val width = u32(bytes, ispe.payloadStart + 4).toInt()
        val height = u32(bytes, ispe.payloadStart + 8).toInt()
        return StillDimensions(width, height)
    }

    private fun primaryIspe(
        bytes: ByteArray,
        metaChildren: List<Box>,
        iprpChildren: List<Box>,
        ispeCount: Int,
    ): StillDimensions? {
        if (ispeCount == 0) return null
        val pitm = metaChildren.firstOrNull { it.type == "pitm" } ?: return null
        val primaryId = if ((bytes[pitm.payloadStart].toInt() and 0xFF) == 1) {
            if (pitm.payloadStart + 8 > bytes.size) return null
            u32(bytes, pitm.payloadStart + 4).toInt()
        } else {
            if (pitm.payloadStart + 6 > bytes.size) return null
            u16(bytes, pitm.payloadStart + 4)
        }
        val ipma = iprpChildren.firstOrNull { it.type == "ipma" } ?: return null
        val ipco = iprpChildren.firstOrNull { it.type == "ipco" } ?: return null
        // ipma property indexes are 1-based into the full ipco box list.
        val allProps = boxes(bytes, ipco.payloadStart, ipco.payloadEnd)
        var pos = ipma.payloadStart + 4
        if (pos > bytes.size) return null
        val version = bytes[ipma.payloadStart].toInt() and 0xFF
        val flags = u32(bytes, ipma.payloadStart)
        val entryCount: Int
        if (flags and 1L != 0L) {
            entryCount = readUint(bytes, pos, 4)?.also { pos += 4 } ?: return null
        } else {
            val asU16 = readUint(bytes, pos, 2)?.also { pos += 2 } ?: return null
            entryCount = if (asU16 == 0) {
                readUint(bytes, pos, 2)?.also { pos += 2 } ?: return null
            } else {
                asU16
            }
        }
        repeat(entryCount) {
            val itemId = if (version >= 1) {
                readUint(bytes, pos, 4)?.also { pos += 4 } ?: return null
            } else {
                readUint(bytes, pos, 2)?.also { pos += 2 } ?: return null
            }
            val count = readUint(bytes, pos, 1)?.also { pos += 1 } ?: return null
            val largeIndex = (flags and 1L) != 0L
            var primaryDims: StillDimensions? = null
            repeat(count) {
                val raw = if (largeIndex) {
                    readUint(bytes, pos, 2)?.also { pos += 2 } ?: return null
                } else {
                    readUint(bytes, pos, 1)?.also { pos += 1 } ?: return null
                }
                val index = raw and if (largeIndex) 0x7FFF else 0x7F
                val named = allProps.getOrNull(index - 1)
                if (itemId == primaryId && named?.type == "ispe") {
                    primaryDims = ispeDimensions(bytes, named)
                }
            }
            if (itemId == primaryId) return primaryDims
        }
        return null
    }

    private fun readUint(b: ByteArray, off: Int, size: Int): Int? {
        if (off < 0 || off + size > b.size) return null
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

    /** Minimal little/big-endian TIFF IFD reader for dimension tags. */
    private class TiffReader private constructor(
        private val bytes: ByteArray,
        private val littleEndian: Boolean,
        val firstIfdOffset: Int,
    ) {
        class Ifd(private val values: Map<Int, Int>) {
            fun intValue(tag: Int): Int? = values[tag]
        }

        fun readIfd(offset: Int): Ifd? {
            if (offset < 0 || offset + 2 > bytes.size) return null
            val count = uint16(offset)
            val values = mutableMapOf<Int, Int>()
            var pos = offset + 2
            repeat(count) {
                if (pos + 12 > bytes.size) return null
                val tag = uint16(pos)
                val type = uint16(pos + 2)
                val num = uint32(pos + 4)
                val valueField = pos + 8
                val typeSize = when (type) {
                    1, 2, 6, 7 -> 1
                    3, 8 -> 2
                    4, 9, 11 -> 4
                    5, 10, 12 -> 8
                    else -> return null
                }
                val total = typeSize.toLong() * num
                val dataPos = if (total <= 4) valueField else uint32(valueField).toInt()
                if (dataPos < 0 || dataPos + typeSize > bytes.size) {
                    pos += 12
                    return@repeat
                }
                val value = when (type) {
                    3 -> uint16(dataPos)
                    4 -> uint32(dataPos).toInt()
                    1 -> bytes[dataPos].toInt() and 0xFF
                    else -> null
                }
                if (value != null) values[tag] = value
                pos += 12
            }
            return Ifd(values)
        }

        private fun uint16(off: Int): Int {
            val a = bytes[off].toInt() and 0xFF
            val b = bytes[off + 1].toInt() and 0xFF
            return if (littleEndian) a or (b shl 8) else (a shl 8) or b
        }

        private fun uint32(off: Int): Long {
            var v = 0L
            if (littleEndian) {
                for (i in 3 downTo 0) v = (v shl 8) or (bytes[off + i].toLong() and 0xFF)
            } else {
                for (i in 0 until 4) v = (v shl 8) or (bytes[off + i].toLong() and 0xFF)
            }
            return v
        }

        companion object {
            fun create(bytes: ByteArray): TiffReader? {
                if (bytes.size < 8) return null
                val little = when {
                    bytes[0] == 'I'.code.toByte() && bytes[1] == 'I'.code.toByte() -> true
                    bytes[0] == 'M'.code.toByte() && bytes[1] == 'M'.code.toByte() -> false
                    else -> return null
                }
                val reader = TiffReader(bytes, little, 0)
                if (reader.uint16(2) != 42) return null
                val first = reader.uint32(4).toInt()
                return TiffReader(bytes, little, first)
            }
        }
    }
}
