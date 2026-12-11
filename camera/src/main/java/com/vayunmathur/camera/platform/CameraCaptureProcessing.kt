package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import com.vayunmathur.camera.data.SaveTarget
import com.vayunmathur.camera.data.scanSafDoc
import com.vayunmathur.camera.domain.AspectCrop
import com.vayunmathur.camera.domain.CaptureRotation
import com.vayunmathur.camera.domain.StillDimensionParser
import com.vayunmathur.camera.domain.StillDimensions
import com.vayunmathur.camera.domain.still.PixelOrientation
import com.vayunmathur.camera.platform.still.StillPipeline
import com.vayunmathur.camera.platform.still.captureStillMeta
import com.vayunmathur.library.log.Log
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.roundToInt

/** Center-crop [src] to [rect], returning [src] unchanged for a full-frame/empty rect. */
internal fun CameraViewModel.cropToRect(src: Bitmap, rect: Rect): Bitmap {
    val left = rect.left.coerceIn(0, src.width)
    val top = rect.top.coerceIn(0, src.height)
    val w = rect.width().coerceAtMost(src.width - left)
    val h = rect.height().coerceAtMost(src.height - top)
    if (isFullFrame(src, left, top, w, h)) return src
    return Bitmap.createBitmap(src, left, top, w, h).also { if (it != src) src.recycle() }
}

/**
 * Centre-crops [src] to the user's selected still aspect ratio, as displayed after
 * [rotationDegrees]. Returns [src] itself when no crop applies or the frame matches.
 */
internal fun CameraViewModel.cropBitmapToSelectedAspect(src: Bitmap, rotationDegrees: Int): Bitmap {
    if (cameraModeMutable.value != CameraMode.PHOTO &&
        cameraModeMutable.value != CameraMode.PORTRAIT
    ) {
        return src
    }
    val ratio = currentCropAspectRatio()
    val rect = AspectCrop.centerCropRect(
        src.width,
        src.height,
        rotationDegrees,
        ratio.numerator,
        ratio.denominator,
    ) ?: return src
    if (rect.isFullFrame(src.width, src.height)) return src
    return Bitmap.createBitmap(src, rect.left, rect.top, rect.width, rect.height)
}

/** True when the crop covers the whole frame or is empty. */
private fun isFullFrame(src: Bitmap, left: Int, top: Int, w: Int, h: Int): Boolean {
    if (w <= 0 || h <= 0) return true
    if (left != 0 || top != 0) return false
    return w == src.width && h == src.height
}

/**
 * Rotates [src] upright (and mirrors when [mirrored] is set), optionally scaling its long side
 * down to [maxSide] (`0` = keep full resolution). Always returns a distinct bitmap.
 */
internal fun uprightCopy(
    src: Bitmap,
    rotationDegrees: Int,
    maxSide: Int,
    mirrored: Boolean = false,
): Bitmap {
    val scale = if (maxSide > 0) {
        (maxSide.toFloat() / maxOf(src.width, src.height)).coerceAtMost(1f)
    } else {
        1f
    }
    val matrix = Matrix().apply {
        postRotate(rotationDegrees.toFloat())
        if (mirrored) postScale(-1f, 1f)
        if (scale < 1f) postScale(scale, scale)
    }
    val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    return if (out === src) src.copy(Bitmap.Config.ARGB_8888, false) else out
}

/**
 * Rotates a decoded captured frame upright (mirroring for the front camera)
 * and scales it down for the result "data" thumbnail.
 */
internal fun downscaledThumbnail(rawFrame: Bitmap, rotationDegrees: Int, mirror: Boolean): Bitmap {
    val matrix = Matrix().apply {
        postRotate(rotationDegrees.toFloat())
        if (mirror) postScale(-1f, 1f)
    }
    val upright = Bitmap.createBitmap(rawFrame, 0, 0, rawFrame.width, rawFrame.height, matrix, true)
    if (upright !== rawFrame) rawFrame.recycle()
    val maxSide = THUMBNAIL_MAX_SIDE
    val scale = maxSide.toFloat() / maxOf(upright.width, upright.height)
    if (scale >= 1f) return upright
    return upright.scale(
        (upright.width * scale).roundToInt(),
        (upright.height * scale).roundToInt(),
    ).also {
        if (it !== upright) upright.recycle()
    }
}

private const val THUMBNAIL_MAX_SIDE = 512

/**
 * Bakes the warmth/shadows color matrix into [src] (and horizontally mirrors it when [mirror]
 * is set), returning a new bitmap and recycling [src].
 */
internal fun applyColorAdjustments(src: Bitmap, warmth: Float, shadows: Float, mirror: Boolean): Bitmap {
    val out = createBitmap(src.width, src.height)
    val paint = Paint().apply {
        colorFilter = ColorMatrixColorFilter(buildColorAdjustmentMatrix(warmth, shadows))
    }
    val canvas = Canvas(out)
    if (mirror) canvas.scale(-1f, 1f, src.width / 2f, src.height / 2f)
    canvas.drawBitmap(src, 0f, 0f, paint)
    src.recycle()
    return out
}

/** Restores EXIF on a saved JPEG [uri] (copies tags, writes orientation, datetime/offset, GPS). */
internal fun CameraViewModel.writeCaptureExif(
    uri: Uri,
    sourceJpeg: ByteArray?,
    rotationDegrees: Int,
    mirrored: Boolean = false,
) {
    try {
        writeExifAttributes(uri, sourceJpeg, orientationString(rotationDegrees, mirrored))
    } catch (e: IOException) {
        Log.status("CameraViewModel", "Failed to write EXIF for adjusted capture", e)
    } catch (e: SecurityException) {
        Log.status("CameraViewModel", "Failed to write EXIF for adjusted capture", e)
    }
}

/** Same restore as [writeCaptureExif] for raw sensor pixels whose EXIF tag carries any mirror flip. */
internal fun CameraViewModel.writeRawCaptureExif(
    uri: Uri,
    sourceJpeg: ByteArray?,
    rotationDegrees: Int,
    mirrored: Boolean = false,
) {
    try {
        writeExifAttributes(uri, sourceJpeg, rawStillOrientationString(rotationDegrees, mirrored))
    } catch (e: IOException) {
        Log.status("CameraViewModel", "Failed to write EXIF for raw capture", e)
    } catch (e: SecurityException) {
        Log.status("CameraViewModel", "Failed to write EXIF for raw capture", e)
    }
}

/** Minimal 1x1 JPEG carrier for building an AVIF EXIF TIFF payload without compressing the full frame. */
internal fun createExifCarrierJpeg(): ByteArray {
    val tiny = createBitmap(1, 1)
    return try {
        ByteArrayOutputStream().use { out ->
            tiny.compress(Bitmap.CompressFormat.JPEG, EXIF_CARRIER_QUALITY, out)
            out.toByteArray()
        }
    } finally {
        tiny.recycle()
    }
}

private const val EXIF_CARRIER_QUALITY = 95

/** Builds the TIFF payload for an AVIF Exif item by delegating to [StillPipeline.buildAvifExifTiff]. */
internal fun CameraViewModel.buildAvifExifTiff(
    sourceJpeg: ByteArray?,
    carrierJpeg: ByteArray,
    dimensions: StillDimensions? = null,
): ByteArray? = StillPipeline.buildAvifExifTiff(
    cacheDir = app.cacheDir,
    sourceJpeg = sourceJpeg,
    carrierJpeg = carrierJpeg,
    dimensions = dimensions,
    meta = captureStillMeta(),
)

/** Opens [uri] for EXIF read/write, stamps tags/orientation/offset/GPS, and scans SAF documents. */
private fun CameraViewModel.writeExifAttributes(
    uri: Uri,
    sourceJpeg: ByteArray?,
    orientation: String,
) {
    val meta = captureStillMeta()
    val source = sourceJpeg?.let { ExifInterface(ByteArrayInputStream(it)) }
    val savedDims = try {
        app.contentResolver.openInputStream(uri)?.use { input ->
            StillDimensionParser.forBytes(input.readBytes())
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
    app.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
        val dest = ExifInterface(pfd.fileDescriptor)
        source?.let { src ->
            CameraViewModel.EXIF_TAGS_TO_COPY.forEach { tag ->
                src.getAttribute(tag)?.let { dest.setAttribute(tag, it) }
            }
        }
        if (savedDims?.isValid == true) {
            dest.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, savedDims.width.toString())
            dest.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, savedDims.height.toString())
            dest.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, savedDims.width.toString())
            dest.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, savedDims.height.toString())
        }
        dest.setAttribute(ExifInterface.TAG_ORIENTATION, orientation)
        StillPipeline.stampDateTimeOffsetAndGps(dest, meta)
        dest.saveAttributes()
    }
    if (saveTargetMutable.value is SaveTarget.SafTree) {
        scanSafDoc(uri)
    }
}

/** EXIF orientation tag for [rotationDegrees] over already-mirrored pixels when [mirrored] is set. */
private fun orientationString(rotationDegrees: Int, mirrored: Boolean): String =
    CaptureRotation.exifOrientation(
        rotationDegrees,
        mirrored = false,
        pixelsAlreadyMirrored = mirrored,
    ).toString()

/** EXIF orientation for raw sensor pixels where [mirrored] requires a flip-carrying EXIF tag. */
internal fun rawStillOrientationString(rotationDegrees: Int, mirrored: Boolean): String =
    PixelOrientation.Sensor(rotationDegrees, mirrored).exifTag.toString()

/** Stamps orientation, UTC offset, and fresh capture-time GPS into raw JPEG [jpeg] bytes. */
internal fun CameraViewModel.stampStillBytes(
    jpeg: ByteArray,
    rotationDegrees: Int,
    mirrored: Boolean = false,
): ByteArray = StillPipeline.stampJpegBytes(
    cacheDir = app.cacheDir,
    jpeg = jpeg,
    orientation = PixelOrientation.Sensor(rotationDegrees, mirrored),
    meta = captureStillMeta(),
)
