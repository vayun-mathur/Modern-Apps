package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import com.vayunmathur.camera.domain.CaptureRotation
import com.vayunmathur.camera.domain.GainMapParams
import com.vayunmathur.camera.domain.StillFormat
import com.vayunmathur.camera.domain.StillFormatRouting
import com.vayunmathur.library.log.Log
import java.io.ByteArrayOutputStream

/** One grayscale gain-map frame plus its ISO 21496-1 log2 metadata. */
internal data class GainMapFrame(
    val gray: ByteArray,
    val width: Int,
    val height: Int,
    val params: GainMapParams = GainMapParams.DEFAULT,
) {
    override fun equals(other: Any?): Boolean =
        other is GainMapFrame &&
            width == other.width &&
            height == other.height &&
            params == other.params &&
            gray.contentEquals(other.gray)

    override fun hashCode(): Int = 31 * (31 * (31 * gray.contentHashCode() + width) + height) + params.hashCode()
}

/** One encoded still plus the container it actually landed in. */
internal data class EncodedStill(
    val bytes: ByteArray,
    val format: StillFormat,
    /**
     * True when rotation (and any requested mirror) was baked into the pixels:
     * the caller stamps EXIF Normal instead of a second rotation.
     */
    val orientationBaked: Boolean = false,
) {
    override fun equals(other: Any?): Boolean =
        other is EncodedStill && format == other.format && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + format.hashCode()
}

/** Alias preserving the domain-facing result name for callers and tests. */
internal typealias StillEncodeResult = EncodedStill

/**
 * Encodes a processed bitmap to the user's still format using OS encoders only.
 *
 * AVIF goes exclusively through Android's OS [android.media.MediaCodec]
 * (`AvifHardwareEncoder`) plus the Rust ISOBMFF container muxer
 * ([StitchNative.muxAvifStill] / [StitchNative.muxAvifExif]). Already-upright
 * bitmaps (`rotationDegrees == 0 && !mirrored`) are encoded directly with zero
 * intermediate full-res copy.
 */
internal object StillEncoder {
    /**
     * Test seam replacing [AvifHardwareEncoder.encode] in host Robolectric tests
     * where no Android MediaCodec AV1 encoder is present. Always clear in `@After`.
     */
    @Volatile
    internal var avifEncoderOverride: (
        (
            bitmap: Bitmap,
            exifTiff: ByteArray,
            gainMap: GainMapFrame?,
            motionXmp: ByteArray?,
            motionMp4: ByteArray?,
        ) -> ByteArray?
    )? = null

    /** True when AVIF encoding is available (OS MediaCodec encoder or test override). */
    fun isAvifAvailable(): Boolean = avifEncoderOverride != null || AvifHardwareEncoder.isAvailable()

    /** The still format settings currently ask for (before fallbacks). */
    fun CameraViewModel.requestedStillFormat(): StillFormat =
        if (photoFormatMutable.value == PhotoFormat.AVIF) StillFormat.AVIF else StillFormat.JPEG

    /** Encodes [bitmap] under the current settings; alias of [encodeStill]. */
    fun CameraViewModel.encode(
        bitmap: Bitmap,
        rotationDegrees: Int = 0,
        exifTiff: ByteArray? = null,
        mirrored: Boolean = false,
    ): EncodedStill = encodeStill(bitmap, rotationDegrees, exifTiff, mirrored)

    /** Encodes [bitmap] to AVIF (baked upright) or OS JPEG. */
    fun CameraViewModel.encodeStill(
        bitmap: Bitmap,
        rotationDegrees: Int = 0,
        exifTiff: ByteArray? = null,
        mirrored: Boolean = false,
    ): StillEncodeResult {
        val requested = requestedStillFormat()
        val effective =
            StillFormatRouting.effectiveFormat(
                requested = requested,
                nativeAvailable = isAvifAvailable(),
                motionPhoto = false,
            )
        if (effective == StillFormat.AVIF) {
            if (exifTiff == null || exifTiff.isEmpty()) {
                Log.status("StillEncoder", "AVIF without EXIF payload; falling back to JPEG")
            } else {
                val upright = orientIfNeeded(bitmap, rotationDegrees, mirrored)
                try {
                    encodeAvifViaOs(upright, exifTiff)?.let {
                        return EncodedStill(it, StillFormat.AVIF, orientationBaked = true)
                    }
                    Log.status("StillEncoder", "OS AVIF encode failed; falling back to JPEG")
                    return EncodedStill(encodeJpeg(upright), StillFormat.JPEG, orientationBaked = true)
                } finally {
                    if (upright !== bitmap) upright.recycle()
                }
            }
        }
        return EncodedStill(encodeJpeg(bitmap), StillFormat.JPEG)
    }

    /** Ultra HDR AVIF for [bitmap] + [gainMap]; returns null on failure so caller keeps JPEG_R. */
    fun CameraViewModel.encodeGainMapStill(
        bitmap: Bitmap,
        rotationDegrees: Int = 0,
        exifTiff: ByteArray,
        mirrored: Boolean = false,
        gainMap: GainMapFrame,
    ): StillEncodeResult? {
        if (!isAvifAvailable() || exifTiff.isEmpty()) return null
        val upright = orientIfNeeded(bitmap, rotationDegrees, mirrored)
        try {
            val orientedGain = transformGainMap(gainMap, rotationDegrees, mirrored)
            val encoded = encodeAvifViaOs(upright, exifTiff, gainMap = orientedGain) ?: return null
            return EncodedStill(encoded, StillFormat.AVIF, orientationBaked = true)
        } finally {
            if (upright !== bitmap) upright.recycle()
        }
    }

    /** Single-pass AVIF Motion Photo encode with optional Ultra HDR [gainMap]. */
    fun CameraViewModel.encodeMotionStill(
        bitmap: Bitmap,
        rotationDegrees: Int = 0,
        exifTiff: ByteArray,
        mirrored: Boolean = false,
        gainMap: GainMapFrame? = null,
        motionXmp: ByteArray? = null,
        motionMp4: ByteArray? = null,
    ): StillEncodeResult? {
        if (!isAvifAvailable() || exifTiff.isEmpty()) return null
        val upright = orientIfNeeded(bitmap, rotationDegrees, mirrored)
        try {
            val orientedGain = gainMap?.let { transformGainMap(it, rotationDegrees, mirrored) }
            val encoded =
                encodeAvifViaOs(
                    bitmap = upright,
                    exifTiff = exifTiff,
                    gainMap = orientedGain,
                    motionXmp = motionXmp,
                    motionMp4 = motionMp4,
                ) ?: return null
            return EncodedStill(encoded, StillFormat.AVIF, orientationBaked = true)
        } finally {
            if (upright !== bitmap) upright.recycle()
        }
    }

    /** Zero-copy fast path when [bitmap] is already upright and unmirrored. */
    private fun orientIfNeeded(
        bitmap: Bitmap,
        rotationDegrees: Int,
        mirrored: Boolean,
    ): Bitmap {
        val rot = CaptureRotation.normalize(rotationDegrees)
        return if (rot == 0 && !mirrored) bitmap else uprightCopy(bitmap, rot, 0, mirrored)
    }

    private fun encodeAvifViaOs(
        bitmap: Bitmap,
        exifTiff: ByteArray,
        gainMap: GainMapFrame? = null,
        motionXmp: ByteArray? = null,
        motionMp4: ByteArray? = null,
    ): ByteArray? {
        avifEncoderOverride?.let { override ->
            return override(bitmap, exifTiff, gainMap, motionXmp, motionMp4)
        }
        if (!AvifHardwareEncoder.isAvailable()) return null
        return AvifHardwareEncoder.encode(
            bitmap = bitmap,
            exifTiff = exifTiff,
            quality = StillFormatRouting.AVIF_QUALITY,
            gainMap = gainMap,
            motionXmp = motionXmp,
            motionMp4 = motionMp4,
        )
    }

    /** Applies clockwise rotation-then-horizontal-flip to [gainMap] to match the upright base. */
    internal fun transformGainMap(
        gainMap: GainMapFrame,
        rotationDegrees: Int,
        mirrored: Boolean,
    ): GainMapFrame {
        val rot = CaptureRotation.normalize(rotationDegrees)
        if (rot == 0 && !mirrored) return gainMap
        val sw = gainMap.width
        val sh = gainMap.height
        if (sw <= 0 || sh <= 0 || gainMap.gray.size < sw * sh) return gainMap
        val dw = if (rot == ROTATE_90 || rot == ROTATE_270) sh else sw
        val dh = if (rot == ROTATE_90 || rot == ROTATE_270) sw else sh
        val out = ByteArray(dw * dh)
        for (sy in 0 until sh) {
            for (sx in 0 until sw) {
                val (rx, ry) =
                    when (rot) {
                        ROTATE_90 -> (sh - 1 - sy) to sx
                        ROTATE_180 -> (sw - 1 - sx) to (sh - 1 - sy)
                        ROTATE_270 -> sy to (sw - 1 - sx)
                        else -> sx to sy
                    }
                val dx = if (mirrored) dw - 1 - rx else rx
                out[ry * dw + dx] = gainMap.gray[sy * sw + sx]
            }
        }
        return GainMapFrame(out, dw, dh, gainMap.params)
    }

    internal fun encodeJpeg(bitmap: Bitmap): ByteArray {
        val initialCapacity =
            ((bitmap.width.toLong() * bitmap.height.toLong()) / JPEG_ESTIMATE_DIVISOR)
                .coerceIn(JPEG_MIN_BUFFER_BYTES, JPEG_MAX_BUFFER_BYTES)
                .toInt()
        return ByteArrayOutputStream(initialCapacity).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, StillFormatRouting.JPEG_QUALITY, out)
            out.toByteArray()
        }
    }

    private const val ROTATE_90 = 90
    private const val ROTATE_180 = 180
    private const val ROTATE_270 = 270
    private const val JPEG_ESTIMATE_DIVISOR = 4L
    private const val JPEG_MIN_BUFFER_BYTES = 64L * 1024L
    private const val JPEG_MAX_BUFFER_BYTES = 4L * 1024L * 1024L
}
