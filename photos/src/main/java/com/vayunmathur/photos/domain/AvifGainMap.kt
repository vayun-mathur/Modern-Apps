package com.vayunmathur.photos.domain

/**
 * What the Photos viewer needs to know about an AVIF's Ultra HDR
 * gain map: the `tmap` derived item (ISO 21496-1) references
 * `[gain-map item, base item]`, and its payload carries the
 * hdr-capacity ceiling. Detection is box-level only (no AV1 decode):
 * a file is Ultra HDR when it carries a `tmap` item whose `dimg`
 * reference ends at the primary item.
 */
data class AvifGainMapDetection(
    val primaryItemId: Int,
    val gainItemId: Int,
    val tmapItemId: Int,
    /** Stops of boost the gain map can add, when the metadata extent was readable. */
    val hdrCapacityMax: Float?,
)

/** Pure ISOBMFF box walk for AVIF gain maps (host-testable). */
object AvifGainMapParser {

    private class Box(val type: String, val start: Int, val payloadStart: Int, val payloadEnd: Int)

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
            val type = String(bytes, off + 4, 4, Charsets.ISO_8859_1)
            val boxEnd = off + size.toInt()
            out.add(Box(type, off, off + header, boxEnd))
            off = boxEnd
        }
        return out
    }

    private fun u32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or ((b[off + 1].toLong() and 0xFF) shl 16) or
            ((b[off + 2].toLong() and 0xFF) shl 8) or (b[off + 3].toLong() and 0xFF)

    private fun u64(b: ByteArray, off: Int): Long = (u32(b, off) shl 32) or u32(b, off + 4)

    private fun u16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    /**
     * Detects the gain map in [bytes], which may be a header prefix:
     * the `meta` box sits before `mdat` in files this app produces,
     * so detection works without the gain-map bitstream. The
     * hdr-capacity is read only when the `tmap` extent is inside
     * [bytes]; otherwise it is null and the viewer uses the default.
     */
    fun detect(bytes: ByteArray): AvifGainMapDetection? {
        if (bytes.size < 12 || String(bytes, 4, 4, Charsets.ISO_8859_1) != "ftyp") return null
        val top = boxes(bytes, 0, bytes.size)
        val meta = top.firstOrNull { it.type == "meta" } ?: return null
        if (meta.payloadStart + 4 > meta.payloadEnd) return null
        val children = boxes(bytes, meta.payloadStart + 4, meta.payloadEnd)

        val pitm = children.firstOrNull { it.type == "pitm" } ?: return null
        if (pitm.payloadStart + 4 > pitm.payloadEnd) return null
        val pitmVersion = bytes[pitm.payloadStart].toInt() and 0xFF
        val primaryId = if (pitmVersion == 1) {
            if (pitm.payloadStart + 8 > pitm.payloadEnd) return null
            u32(bytes, pitm.payloadStart + 4).toInt()
        } else {
            if (pitm.payloadStart + 6 > pitm.payloadEnd) return null
            u16(bytes, pitm.payloadStart + 4)
        }

        val iinf = children.firstOrNull { it.type == "iinf" } ?: return null
        if (iinf.payloadStart + 4 > iinf.payloadEnd) return null
        val countLen = if ((bytes[iinf.payloadStart].toInt() and 0xFF) == 1) 4 else 2
        if (iinf.payloadStart + 4 + countLen > iinf.payloadEnd) return null
        val infes = boxes(bytes, iinf.payloadStart + 4 + countLen, iinf.payloadEnd)
        var tmapId: Int? = null
        for (infe in infes) {
            if (infe.payloadStart + 4 > infe.payloadEnd) continue
            val infeVersion = bytes[infe.payloadStart].toInt() and 0xFF
            val idSize = if (infeVersion >= 3) 4 else 2
            val p = infe.payloadStart + 4
            val typeOff = p + idSize + 2
            if (typeOff + 4 > infe.payloadEnd) continue
            val type = String(bytes, typeOff, 4, Charsets.ISO_8859_1)
            if (type == "tmap") {
                tmapId = if (idSize == 4) u32(bytes, p).toInt() else u16(bytes, p)
            }
        }
        val tmap = tmapId ?: return null

        val iref = children.firstOrNull { it.type == "iref" } ?: return null
        if (iref.payloadStart + 4 > iref.payloadEnd) return null
        val idBytes = if ((bytes[iref.payloadStart].toInt() and 0xFF) == 1) 4 else 2
        val refBoxes = boxes(bytes, iref.payloadStart + 4, iref.payloadEnd)
        var refs: List<Int>? = null
        for (rb in refBoxes) {
            if (rb.type != "dimg") continue
            var p = rb.payloadStart
            val from = readUint(bytes, p, idBytes, rb.payloadEnd) ?: return null
            p += idBytes
            if (from != tmap) continue
            val count = readUint(bytes, p, 2, rb.payloadEnd) ?: return null
            p += 2
            val list = mutableListOf<Int>()
            repeat(count) {
                list.add(readUint(bytes, p, idBytes, rb.payloadEnd) ?: return null)
                p += idBytes
            }
            refs = list
        }
        val refList = refs ?: return null
        if (refList.size != 2 || refList[1] != primaryId) return null

        return AvifGainMapDetection(
            primaryItemId = primaryId,
            gainItemId = refList[0],
            tmapItemId = tmap,
            hdrCapacityMax = readHdrCapacityMax(bytes, children, tmap),
        )
    }

    private fun readUint(b: ByteArray, off: Int, size: Int, limit: Int = b.size): Int? {
        if (size < 0 || size > 4 || off < 0 || off + size > minOf(limit, b.size)) return null
        var v = 0
        repeat(size) { v = (v shl 8) or (b[off + it].toInt() and 0xFF) }
        return v
    }

    private fun readUlong(b: ByteArray, off: Int, size: Int, limit: Int = b.size): Long? {
        if (size < 0 || size > 8 || off < 0 || off + size > minOf(limit, b.size)) return null
        var v = 0L
        repeat(size) { v = (v shl 8) or (b[off + it].toLong() and 0xFF) }
        return v
    }

    /** hdrCapacityMax is the last-but-one fraction of the 57-byte tmap payload. */
    private fun readHdrCapacityMax(bytes: ByteArray, children: List<Box>, tmapId: Int): Float? {
        val iloc = children.firstOrNull { it.type == "iloc" } ?: return null
        var pos = iloc.payloadStart + 4
        if (pos + 2 > iloc.payloadEnd) return null
        val version = bytes[iloc.payloadStart].toInt() and 0xFF
        val sizes = bytes[pos++].toInt() and 0xFF
        val offsetSize = sizes ushr 4
        val lengthSize = sizes and 0x0F
        val baseSizes = bytes[pos++].toInt() and 0xFF
        val baseOffsetSize = baseSizes ushr 4
        val indexSize = baseSizes and 0x0F
        val itemCount = if (version == 2) {
            readUint(bytes, pos, 4, iloc.payloadEnd)?.also { pos += 4 } ?: return null
        } else {
            readUint(bytes, pos, 2, iloc.payloadEnd)?.also { pos += 2 } ?: return null
        }
        val itemIdSize = if (version == 2) 4 else 2
        if (itemCount < 0) return null
        repeat(itemCount) {
            val itemId = readUint(bytes, pos, itemIdSize, iloc.payloadEnd) ?: return null
            pos += itemIdSize
            if (version == 1 || version == 2) pos += 2
            pos += 2
            val baseOffset = readUlong(bytes, pos, baseOffsetSize, iloc.payloadEnd) ?: return null
            pos += baseOffsetSize
            val extentCount = readUint(bytes, pos, 2, iloc.payloadEnd) ?: return null
            pos += 2
            repeat(extentCount) {
                if ((version == 1 || version == 2) && indexSize > 0) pos += indexSize
                val offset = readUlong(bytes, pos, offsetSize, iloc.payloadEnd) ?: return null
                pos += offsetSize
                val length = readUlong(bytes, pos, lengthSize, iloc.payloadEnd) ?: return null
                pos += lengthSize
                if (itemId == tmapId) {
                    if (baseOffset < 0 || offset < 0 || length < 56L) return null
                    val start = baseOffset + offset
                    // Fractions: min,max,gamma,offsetSdr,offsetHdr,
                    // hdrCapacityMin,hdrCapacityMax — the 7th pair.
                    val fracOff = start + 6L * 8L
                    if (start < 0 || fracOff < 0 || fracOff + 8L > bytes.size.toLong()) return null
                    if (fracOff + 8L > start + length) return null
                    val num = u32(bytes, fracOff.toInt())
                    val den = u32(bytes, fracOff.toInt() + 4)
                    if (den == 0L) return null
                    return num.toFloat() / den.toFloat()
                }
            }
        }
        return null
    }
}
