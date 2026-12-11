package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import com.vayunmathur.camera.domain.StillFormat
import com.vayunmathur.camera.domain.StillFormatRouting
import com.vayunmathur.library.log.Log
import java.io.ByteArrayOutputStream

/** One grayscale gain-map frame plus its ISO 21496-1 log2 metadata. */
internal data class GainMapFrame(
    val gray: ByteArray,
    val width: Int,
    val height: Int,
    val params: com.vayunmathur.camera.domain.GainMapParams =
        com.vayunmathur.camera.domain.GainMapParams.DEFAULT,
) {
    override fun equals(other: Any?): Boolean =
        other is GainMapFrame && width == other.width && height == other.height &&
            params == other.params && gray.contentEquals(other.gray)

    override fun hashCode(): Int =
        31 * (31 * (31 * gray.contentHashCode() + width) + height) + params.hashCode()
}

/** One encoded still plus the container it actually landed in. */
internal data class EncodedStill(
    val bytes: ByteArray,
    val format: StillFormat,
    /**
     * True when rotation (and any requested mirror) was baked into
     * the pixels: the caller must not stamp a rotation EXIF on top,
     * only the copied tags/GPS with a Normal orientation.
     */
    val orientationBaked: Boolean = false,
) {
    override fun equals(other: Any?): Boolean =
        other is EncodedStill && format == other.format && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + format.hashCode()
}

/**
 * Encodes a processed bitmap to the user's still format.
 *
 * AVIF goes through the Rust `ravif` encoder behind [StitchNative];
 * the TIFF payload in `exifTiff` is muxed in as the file's ISOBMFF
 * Exif item (see `buildAvifExifTiff`). When the native library is
 * missing, encoding fails, or no EXIF payload was built, this falls
 * back to JPEG bytes so a shot is never lost — and never lands as an
 * EXIF-less AVIF. Orientation is baked into the pixels on the AVIF
 * path, and the payload's orientation tag accordingly reads Normal;
 * the JPEG path leaves pixels untouched and the caller stamps
 * orientation/GPS via `writeCaptureExif` as before.
 */
internal object StillEncoder {

    /** The still format settings currently ask for (before fallbacks). */
    fun CameraViewModel.requestedStillFormat(): StillFormat =
        if (photoFormatMutable.value == PhotoFormat.AVIF) StillFormat.AVIF else StillFormat.JPEG

    /**
     * Encoded container for [bitmap] under the current settings.
     * [rotationDegrees] (and [mirrored], when the source pixels are not
     * yet mirrored) is baked into the pixels on the AVIF path; a JPEG
     * fallback for an attempted AVIF encodes those same upright pixels
     * and reports [EncodedStill.orientationBaked] so the caller stamps
     * no second rotation. The plain JPEG path leaves pixels untouched
     * and the caller stamps orientation via EXIF as before.
     */
    fun CameraViewModel.encode(
        bitmap: Bitmap,
        rotationDegrees: Int = 0,
        exifTiff: ByteArray? = null,
        mirrored: Boolean = false,
    ): EncodedStill {
        val requested = requestedStillFormat()
        val effective = StillFormatRouting.effectiveFormat(
            requested = requested,
            nativeAvailable = StitchNative.isAvailable,
            motionPhoto = false,
        )
        if (effective == StillFormat.AVIF) {
            if (exifTiff == null || exifTiff.isEmpty()) {
                Log.status("StillEncoder", "AVIF without EXIF payload; falling back to JPEG")
            } else {
                val upright = uprightCopy(bitmap, rotationDegrees, 0, mirrored)
                try {
                    // Hardware still encoder first when the device ships
                    // one (cached MediaCodecList probe, warmed at startup);
                    // on this class of device there is none, so the tuned
                    // software ravif path below is the producer.
                    val hw = if (AvifHardwareEncoder.isAvailable()) {
                        AvifHardwareEncoder.encode(
                            upright, exifTiff, StillFormatRouting.AVIF_QUALITY,
                        )
                    } else {
                        null
                    }
                    hw?.let {
                        return EncodedStill(it, StillFormat.AVIF, orientationBaked = true)
                    }
                    encodeAvif(upright, exifTiff)?.let {
                        return EncodedStill(it, StillFormat.AVIF, orientationBaked = true)
                    }
                    Log.status("StillEncoder", "AVIF encode failed; falling back to JPEG")
                    // Same upright pixels as JPEG, never a sensor-oriented
                    // JPEG under an AVIF decision: the caller writes only
                    // a Normal orientation for baked output.
                    return EncodedStill(
                        encodeJpeg(upright), StillFormat.JPEG, orientationBaked = true,
                    )
                } finally {
                    if (upright !== bitmap) upright.recycle()
                }
            }
        }
        return EncodedStill(encodeJpeg(bitmap), StillFormat.JPEG)
    }

    /**
     * Ultra HDR AVIF for [bitmap] + [gainMap]: base encode plus the
     * Rust `tmap` gain-map mux in one native call. Null on any
     * failure — the caller must fall back to JPEG_R, never to an
     * SDR-only AVIF or JPEG, so the HDR rendition is not lost.
     */
    fun CameraViewModel.encodeGainMapStill(
        bitmap: Bitmap,
        rotationDegrees: Int = 0,
        exifTiff: ByteArray,
        mirrored: Boolean = false,
        gainMap: GainMapFrame,
    ): EncodedStill? {
        if (!StitchNative.isAvailable) return null
        val upright = uprightCopy(bitmap, rotationDegrees, 0, mirrored)
        try {
            val width = upright.width
            val height = upright.height
            if (width <= 0 || height <= 0) return null
            val pixels = IntArray(width * height)
            upright.getPixels(pixels, 0, width, 0, 0, width, height)
            val rgba = ByteArray(pixels.size * 4)
            for (i in pixels.indices) {
                val px = pixels[i]
                rgba[i * 4] = (px shr 16 and 0xFF).toByte()
                rgba[i * 4 + 1] = (px shr 8 and 0xFF).toByte()
                rgba[i * 4 + 2] = (px and 0xFF).toByte()
                rgba[i * 4 + 3] = (px ushr 24 and 0xFF).toByte()
            }
            val orientedGain = transformGainMap(gainMap, rotationDegrees, mirrored)
            val params = orientedGain.params
            val encoded = try {
                StitchNative.encodeAvifUltraHdr(
                    rgba, width, height,
                    StillFormatRouting.AVIF_QUALITY, StillFormatRouting.AVIF_SPEED,
                    exifTiff, orientedGain.gray, orientedGain.width, orientedGain.height,
                    params.min, params.max, params.gamma,
                    params.offsetSdr, params.offsetHdr,
                    params.hdrCapacityMin, params.hdrCapacityMax,
                )
            } catch (e: UnsatisfiedLinkError) {
                Log.status("StillEncoder", "AVIF Ultra HDR native call failed; JPEG_R fallback", e)
                null
            } ?: return null
            return EncodedStill(encoded, StillFormat.AVIF, orientationBaked = true)
        } finally {
            if (upright !== bitmap) upright.recycle()
        }
    }

    private fun encodeAvif(bitmap: Bitmap, exifTiff: ByteArray): ByteArray? {
        if (!StitchNative.isAvailable) return null
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return null
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val rgba = ByteArray(pixels.size * 4)
        for (i in pixels.indices) {
            val px = pixels[i]
            rgba[i * 4] = (px shr 16 and 0xFF).toByte()
            rgba[i * 4 + 1] = (px shr 8 and 0xFF).toByte()
            rgba[i * 4 + 2] = (px and 0xFF).toByte()
            rgba[i * 4 + 3] = (px ushr 24 and 0xFF).toByte()
        }
        val started = android.os.SystemClock.elapsedRealtime()
        val encoded = try {
            StitchNative.encodeAvifExif(
                rgba, width, height,
                StillFormatRouting.AVIF_QUALITY, StillFormatRouting.AVIF_SPEED,
                exifTiff,
            )
        } catch (e: UnsatisfiedLinkError) {
            Log.status("StillEncoder", "AVIF native call failed; JPEG fallback", e)
            null
        }
        // StillSave breadcrumb (debug level: visible in release, see
        // CameraSaveRouting) so shutter-to-saved timing is provable from
        // logcat: this is the encode segment, on top of capture/decode.
        Log.debug(
            "StillSave",
            "avifEncodeMs=${android.os.SystemClock.elapsedRealtime() - started} " +
                "speed=${StillFormatRouting.AVIF_SPEED} ${width}x$height " +
                "bytes=${encoded?.size ?: -1} source=ravif",
        )
        return encoded
    }

    /**
     * Applies the same clockwise rotation-then-horizontal-flip transform as
     * [uprightCopy] to a grayscale [GainMapFrame] so the AVIF `tmap` gain map
     * aligns pixel-for-pixel with the upright base image.
     */
    internal fun transformGainMap(
        gainMap: GainMapFrame,
        rotationDegrees: Int,
        mirrored: Boolean,
    ): GainMapFrame {
        val rot = com.vayunmathur.camera.domain.CaptureRotation.normalize(rotationDegrees)
        if (rot == 0 && !mirrored) return gainMap
        val sw = gainMap.width
        val sh = gainMap.height
        if (sw <= 0 || sh <= 0 || gainMap.gray.size < sw * sh) return gainMap
        val dw = if (rot == 90 || rot == 270) sh else sw
        val dh = if (rot == 90 || rot == 270) sw else sh
        val out = ByteArray(dw * dh)
        for (sy in 0 until sh) {
            for (sx in 0 until sw) {
                val (rx, ry) = when (rot) {
                    90 -> (sh - 1 - sy) to sx
                    180 -> (sw - 1 - sx) to (sh - 1 - sy)
                    270 -> sy to (sw - 1 - sx)
                    else -> sx to sy
                }
                val dx = if (mirrored) dw - 1 - rx else rx
                out[ry * dw + dx] = gainMap.gray[sy * sw + sx]
            }
        }
        return GainMapFrame(out, dw, dh, gainMap.params)
    }

    private fun encodeJpeg(bitmap: Bitmap): ByteArray =
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, StillFormatRouting.JPEG_QUALITY, out)
            out.toByteArray()
        }
}
