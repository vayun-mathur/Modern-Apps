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
        var off = start
        while (off + 8 <= end && off + 8 <= bytes.size) {
            val size32 = u32(bytes, off)
            val (size, header) = when {
                size32 == 1L && off + 16 <= bytes.size -> u64(bytes, off + 8).toInt() to 16
                size32 == 0L -> (end - off) to 8
                else -> size32.toInt() to 8
            }
            if (size < header || off + size > bytes.size) break
            val type = String(bytes, off + 4, 4, Charsets.ISO_8859_1)
            out.add(Box(type, off, off + header, off + size))
            off += size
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
        val children = boxes(bytes, meta.payloadStart + 4, meta.payloadEnd)

        val pitm = children.firstOrNull { it.type == "pitm" } ?: return null
        val primaryId = if (bytes[pitm.payloadStart].toInt() == 1) {
            u32(bytes, pitm.payloadStart + 4).toInt()
        } else {
            u16(bytes, pitm.payloadStart + 4)
        }

        val iinf = children.firstOrNull { it.type == "iinf" } ?: return null
        val countLen = if (bytes[iinf.payloadStart].toInt() == 1) 4 else 2
        val infes = boxes(bytes, iinf.payloadStart + 4 + countLen, iinf.payloadEnd)
        var tmapId: Int? = null
        for (infe in infes) {
            val p = infe.payloadStart + 4
            if (p + 8 > infe.payloadEnd) continue
            val type = String(bytes, p + 4, 4, Charsets.ISO_8859_1)
            if (type == "tmap") tmapId = u16(bytes, p)
        }
        val tmap = tmapId ?: return null

        val iref = children.firstOrNull { it.type == "iref" } ?: return null
        val idBytes = if (bytes[iref.payloadStart].toInt() == 1) 4 else 2
        val refBoxes = boxes(bytes, iref.payloadStart + 4, iref.payloadEnd)
        var refs: List<Int>? = null
        for (rb in refBoxes) {
            if (rb.type != "dimg") continue
            var p = rb.payloadStart
            val from = readUint(bytes, p, idBytes) ?: return null
            p += idBytes
            if (from != tmap) continue
            val count = u16(bytes, p)
            p += 2
            val list = mutableListOf<Int>()
            repeat(count) {
                list.add(readUint(bytes, p, idBytes) ?: return null)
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

    private fun readUint(b: ByteArray, off: Int, size: Int): Int? {
        if (off + size > b.size) return null
        var v = 0
        repeat(size) { v = (v shl 8) or (b[off + it].toInt() and 0xFF) }
        return v
    }

    /** hdrCapacityMax is the last-but-one fraction of the 57-byte tmap payload. */
    private fun readHdrCapacityMax(bytes: ByteArray, children: List<Box>, tmapId: Int): Float? {
        val iloc = children.firstOrNull { it.type == "iloc" } ?: return null
        var pos = iloc.payloadStart + 4
        if (pos + 2 > bytes.size) return null
        val version = bytes[iloc.payloadStart].toInt()
        val sizes = bytes[pos].toInt() and 0xFF
        pos++
        val offsetSize = sizes shr 4
        val lengthSize = sizes and 0x0F
        val baseSizes = bytes[pos].toInt() and 0xFF
        pos++
        val baseOffsetSize = baseSizes shr 4
        val indexSize = baseSizes and 0x0F
        val itemCount = if (version == 2) {
            readUint(bytes, pos, 4)?.also { pos += 4 } ?: return null
        } else {
            readUint(bytes, pos, 2)?.also { pos += 2 } ?: return null
        }
        repeat(itemCount) {
            val itemId = readUint(bytes, pos, 2) ?: return null
            pos += 2
            if (version == 1 || version == 2) pos += 2
            pos += 2
            val baseOffset = readUint(bytes, pos, baseOffsetSize) ?: 0
            pos += baseOffsetSize
            val extentCount = readUint(bytes, pos, 2) ?: return null
            pos += 2
            repeat(extentCount) {
                if ((version == 1 || version == 2) && indexSize > 0) pos += indexSize
                val offset = readUint(bytes, pos, offsetSize) ?: return null
                pos += offsetSize
                val length = readUint(bytes, pos, lengthSize) ?: return null
                pos += lengthSize
                if (itemId == tmapId) {
                    val start = baseOffset + offset
                    // Fractions: min,max,gamma,offsetSdr,offsetHdr,
                    // hdrCapacityMin,hdrCapacityMax — the 7th pair.
                    val fracOff = start + 6 * 8
                    if (fracOff + 8 > bytes.size || fracOff + 8 > start + length) return null
                    val num = u32(bytes, fracOff)
                    val den = u32(bytes, fracOff + 4)
                    if (den == 0L) return null
                    return num.toFloat() / den.toFloat()
                }
            }
        }
        return null
    }
}
