package com.vayunmathur.camera.domain

/** Still container the user picked in camera settings. */
enum class StillFormat {
    JPEG,
    AVIF,
}

/**
 * Pure routing decisions for still saving: which container a capture
 * actually lands in. Kept Android-free so the fallback rules are unit
 * tested on the host.
 */
object StillFormatRouting {

    /** JPEG quality used for the platform/Bitmap JPEG path and Camera2 JPEG captures. */
    const val JPEG_QUALITY = 95

    /**
     * HAL JPEG quality requested when the capture will be transcoded to AVIF.
     * Camera2 still captures (including Ultra HDR JPEG_R) come from the HAL as
     * JPEG, so requesting quality 100 minimizes first-generation DCT loss before
     * AVIF encoding without sacrificing HAL HDR+/ISP processing.
     */
    const val AVIF_SOURCE_JPEG_QUALITY = 100

    /**
     * AVIF quality (ravif scale 1..100) for the native encoder.
     *
     * `ravif`'s `quality_to_quantizer` has a knee at 82: 80 falls below it at
     * quantizer 121/255 (medium web quality), while 90 lands at quantizer
     * 66/255 (+7.0 dB luma PSNR on a 12 MP high-detail benchmark with 10-bit
     * AV1, matching/beating photographic JPEG 95).
     */
    const val AVIF_QUALITY = 90f

    /**
     * AVIF speed (rav1e scale 1..10, 10 = fastest) for stills.
     *
     * Speed 10 locks `ravif` to 16x16-only blocks, disables CDEF/LRF, and
     * forces reduced transforms + `tx_domain_rate`. Speed 8 unlocks 8x8
     * partitioning for fine edges/detail, restores the full transform set and
     * loop filters, and achieves 46.25 dB average PSNR at q90 10-bit on a
     * 12 MP detailed frame (beating speed 6 in latency with matching PSNR).
     */
    const val AVIF_SPEED = 8

    /**
     * The format a still is really saved as. AVIF is only honoured when
     * the native encoder is present; with no native encoder an AVIF
     * selection honestly falls back to JPEG (a JPEG Motion Photo when
     * [motionPhoto] is set). AVIF Motion Photos mux the clip in-file
     * (XMP item + MP4 trailer, see `MotionPhotoWriter`), so they keep
     * the AVIF container.
     */
    fun effectiveFormat(requested: StillFormat, nativeAvailable: Boolean, motionPhoto: Boolean): StillFormat =
        when {
            requested == StillFormat.AVIF && !nativeAvailable -> StillFormat.JPEG
            else -> requested
        }

    /** File extension (no dot) matching [format]. */
    fun extension(format: StillFormat): String = when (format) {
        StillFormat.JPEG -> "jpg"
        StillFormat.AVIF -> "avif"
    }

    /** MediaStore MIME type matching [format]. */
    fun mimeType(format: StillFormat): String = when (format) {
        StillFormat.JPEG -> "image/jpeg"
        StillFormat.AVIF -> "image/avif"
    }

    /** `IMG_<timestamp>` display name in the container's extension. */
    fun displayName(timestamp: String, format: StillFormat): String =
        "IMG_$timestamp.${extension(format)}"

    /**
     * True when a plain (unprocessed) single must leave the CameraX file
     * path and be captured in memory instead: only an AVIF-bound still
     * needs that (the file path can only write the HAL JPEG). JPEG, and
     * AVIF with no native encoder (which honestly falls back to JPEG),
     * stay on the file path so EXIF/Ultra HDR are never re-encoded away.
     */
    fun plainSingleNeedsInMemory(requested: StillFormat, nativeAvailable: Boolean): Boolean =
        effectiveFormat(requested, nativeAvailable, motionPhoto = false) == StillFormat.AVIF

    /** How one pre-encoded still (HAL JPEG, ring encode, extension JPEG) must land. */
    enum class StillSaveRoute {
        /** Decode once and re-encode through the still encoder (AVIF when selected). */
        PROCESSED_ENCODER,

        /** Stamp the source JPEG bytes and write them unchanged. */
        JPEG_BYTES,

        /** Ultra HDR (JPEG_R) source: write the bytes unchanged, gain map intact. */
        ULTRA_HDR_JPEG_BYTES,

        /** Ultra HDR source under AVIF: re-encode with an AVIF `tmap` gain map. */
        AVIF_GAINMAP,
    }

    /**
     * The landing for a pre-encoded still under [requested]. An Ultra
     * HDR source under AVIF goes through the gain-map encoder (the
     * caller falls back to [ULTRA_HDR_JPEG_BYTES] when no gain map can
     * be extracted or the mux fails, so HDR is never silently lost);
     * under JPEG it stays JPEG_R; AVIF otherwise routes through the
     * encoder; JPEG stays JPEG bytes.
     */
    fun stillSaveRoute(requested: StillFormat, ultraHdrSource: Boolean): StillSaveRoute = when {
        ultraHdrSource && requested == StillFormat.AVIF -> StillSaveRoute.AVIF_GAINMAP
        ultraHdrSource -> StillSaveRoute.ULTRA_HDR_JPEG_BYTES
        requested == StillFormat.AVIF -> StillSaveRoute.PROCESSED_ENCODER
        else -> StillSaveRoute.JPEG_BYTES
    }

    /**
     * The TIFF payload of a JPEG's Exif APP1 segment (`Exif\0\0` stripped),
     * or null when the JPEG carries none. Pure segment walk (no Android
     * types) so it is host-testable; used to feed the AVIF Exif item.
     */
    fun extractExifTiff(jpeg: ByteArray): ByteArray? {
        for ((marker, payload) in jpegHeaderSegments(jpeg)) {
            if (marker == 0xE1 && payload.size > 6 &&
                payload[0] == 'E'.code.toByte() && payload[1] == 'x'.code.toByte() &&
                payload[2] == 'i'.code.toByte() && payload[3] == 'f'.code.toByte() &&
                payload[4].toInt() == 0 && payload[5].toInt() == 0
            ) {
                return payload.copyOfRange(6, payload.size)
            }
        }
        return null
    }

    /**
     * True when [jpeg] is an Ultra HDR (JPEG_R) still: its header segments
     * advertise a gain map (Adobe `hdrgm` XMP / HDRGainMap, an ISO 21496-1
     * gain-map container item, or an MPF `MP Extension` second image).
     * Only header segments (before SOS) are scanned, so compressed image
     * data can never false-positive. Such stills route to the AVIF
     * gain-map encoder when AVIF is selected (see [stillSaveRoute]).
     */
    fun isUltraHdrJpeg(jpeg: ByteArray): Boolean {
        if (jpeg.size < 4 || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return false
        val needles = listOf("hdrgm", "hdr-gain-map", "HDRGainMap", "GainMap", "MP Extension")
        for ((_, payload) in jpegHeaderSegments(jpeg)) {
            val text = String(payload, Charsets.ISO_8859_1)
            if (needles.any { it in text }) return true
        }
        return false
    }

    /**
     * Header segments of a JPEG as (marker, payload) pairs, stopping at
     * SOS (start of compressed data) or the first malformed segment.
     */
    private fun jpegHeaderSegments(jpeg: ByteArray): List<Pair<Int, ByteArray>> {
        if (jpeg.size < 4 || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return emptyList()
        val out = mutableListOf<Pair<Int, ByteArray>>()
        var pos = 2
        while (pos + 4 <= jpeg.size) {
            if (jpeg[pos] != 0xFF.toByte()) break
            var markerPos = pos + 1
            while (markerPos < jpeg.size && jpeg[markerPos] == 0xFF.toByte()) markerPos++
            if (markerPos >= jpeg.size) break
            val marker = jpeg[markerPos].toInt() and 0xFF
            if (marker == 0xDA) break // SOS: compressed data follows
            // Standalone markers (SOI/EOI/TEM/RSTn) carry no length.
            if (marker == 0xD8 || marker == 0xD9 || marker == 0x01 || marker in 0xD0..0xD7) {
                pos = markerPos + 1
                continue
            }
            if (markerPos + 3 > jpeg.size) break
            val length = ((jpeg[markerPos + 1].toInt() and 0xFF) shl 8) or
                (jpeg[markerPos + 2].toInt() and 0xFF)
            if (length < 2 || markerPos + 1 + length > jpeg.size) break
            val payloadStart = markerPos + 3
            val payloadEnd = markerPos + 1 + length
            out.add(marker to jpeg.copyOfRange(payloadStart, payloadEnd))
            pos = payloadEnd
        }
        return out
    }
}
