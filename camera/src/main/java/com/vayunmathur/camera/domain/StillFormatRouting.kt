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
     * Requesting quality 100 minimizes first-generation DCT loss before AVIF
     * encoding without sacrificing HAL HDR+/ISP processing.
     */
    const val AVIF_SOURCE_JPEG_QUALITY = 100

    /** Target AVIF quality (1..100 scale) passed to the OS MediaCodec encoder. */
    const val AVIF_QUALITY = 90f

    private val ULTRA_HDR_NEEDLES: List<ByteArray> =
        listOf(
            "hdrgm",
            "hdr-gain-map",
            "HDRGainMap",
            "GainMap",
            "MP Extension",
        ).map { it.toByteArray(Charsets.US_ASCII) }

    /**
     * The format a still is really saved as. AVIF is honoured only when an OS
     * AVIF/AV1 encoder and the container muxer are present; otherwise an AVIF
     * selection falls back to JPEG.
     */
    fun effectiveFormat(
        requested: StillFormat,
        nativeAvailable: Boolean,
        motionPhoto: Boolean,
    ): StillFormat = if (requested == StillFormat.AVIF && !nativeAvailable) StillFormat.JPEG else requested

    /** File extension (no dot) matching [format]. */
    fun extension(format: StillFormat): String =
        when (format) {
            StillFormat.JPEG -> "jpg"
            StillFormat.AVIF -> "avif"
        }

    /** MediaStore MIME type matching [format]. */
    fun mimeType(format: StillFormat): String =
        when (format) {
            StillFormat.JPEG -> "image/jpeg"
            StillFormat.AVIF -> "image/avif"
        }

    /** `IMG_<timestamp>` display name in the container's extension. */
    fun displayName(
        timestamp: String,
        format: StillFormat,
    ): String = "IMG_$timestamp.${extension(format)}"

    /** True when a plain single must be decoded/encoded in memory (AVIF available). */
    fun plainSingleNeedsInMemory(
        requested: StillFormat,
        nativeAvailable: Boolean,
    ): Boolean = effectiveFormat(requested, nativeAvailable, motionPhoto = false) == StillFormat.AVIF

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

    /** The landing route for a pre-encoded still under [requested]. */
    fun stillSaveRoute(
        requested: StillFormat,
        ultraHdrSource: Boolean,
    ): StillSaveRoute =
        when {
            ultraHdrSource && requested == StillFormat.AVIF -> StillSaveRoute.AVIF_GAINMAP
            ultraHdrSource -> StillSaveRoute.ULTRA_HDR_JPEG_BYTES
            requested == StillFormat.AVIF -> StillSaveRoute.PROCESSED_ENCODER
            else -> StillSaveRoute.JPEG_BYTES
        }

    /**
     * The TIFF payload of a JPEG's Exif APP1 segment (`Exif\0\0` stripped),
     * or null when the JPEG carries none. Zero intermediate segment copies.
     */
    fun extractExifTiff(jpeg: ByteArray): ByteArray? {
        var result: ByteArray? = null
        forEachJpegHeaderSegment(jpeg) { marker, start, end ->
            if (marker == 0xE1 &&
                end - start > 6 &&
                jpeg[start] == 'E'.code.toByte() &&
                jpeg[start + 1] == 'x'.code.toByte() &&
                jpeg[start + 2] == 'i'.code.toByte() &&
                jpeg[start + 3] == 'f'.code.toByte() &&
                jpeg[start + 4].toInt() == 0 &&
                jpeg[start + 5].toInt() == 0
            ) {
                result = jpeg.copyOfRange(start + 6, end)
                return@forEachJpegHeaderSegment false
            }
            true
        }
        return result
    }

    /**
     * True when [jpeg] is an Ultra HDR (JPEG_R) still whose header segments
     * advertise a gain map or MPF extension. Scans segments in-place before
     * SOS with zero per-segment array/string allocations.
     */
    fun isUltraHdrJpeg(jpeg: ByteArray): Boolean {
        var found = false
        forEachJpegHeaderSegment(jpeg) { _, start, end ->
            if (ULTRA_HDR_NEEDLES.any { needle -> containsBytes(jpeg, start, end, needle) }) {
                found = true
                return@forEachJpegHeaderSegment false
            }
            true
        }
        return found
    }

    /** Walks JPEG header segments before SOS; stops early when [visitor] returns false. */
    private inline fun forEachJpegHeaderSegment(
        jpeg: ByteArray,
        visitor: (marker: Int, payloadStart: Int, payloadEnd: Int) -> Boolean,
    ) {
        if (jpeg.size < 4 || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return
        var pos = 2
        while (pos + 4 <= jpeg.size) {
            if (jpeg[pos] != 0xFF.toByte()) break
            var markerPos = pos + 1
            while (markerPos < jpeg.size && jpeg[markerPos] == 0xFF.toByte()) markerPos++
            if (markerPos >= jpeg.size) break
            val marker = jpeg[markerPos].toInt() and 0xFF
            if (marker == 0xDA) break // SOS: compressed data follows
            if (marker == 0xD8 || marker == 0xD9 || marker == 0x01 || marker in 0xD0..0xD7) {
                pos = markerPos + 1
                continue
            }
            if (markerPos + 3 > jpeg.size) break
            val length =
                ((jpeg[markerPos + 1].toInt() and 0xFF) shl 8) or
                    (jpeg[markerPos + 2].toInt() and 0xFF)
            if (length < 2 || markerPos + 1 + length > jpeg.size) break
            val payloadStart = markerPos + 3
            val payloadEnd = markerPos + 1 + length
            if (!visitor(marker, payloadStart, payloadEnd)) return
            pos = payloadEnd
        }
    }

    private fun containsBytes(
        haystack: ByteArray,
        start: Int,
        end: Int,
        needle: ByteArray,
    ): Boolean {
        val len = needle.size
        if (len == 0 || end - start < len) return false
        val first = needle[0]
        val limit = end - len
        var i = start
        while (i <= limit) {
            if (haystack[i] == first) {
                var j = 1
                while (j < len && haystack[i + j] == needle[j]) j++
                if (j == len) return true
            }
            i++
        }
        return false
    }
}
