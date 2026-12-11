package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import com.vayunmathur.library.log.Log
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.roundToInt
import com.vayunmathur.camera.data.SaveTarget
import com.vayunmathur.camera.data.scanSafDoc
import com.vayunmathur.camera.data.updateLocation
import com.vayunmathur.camera.domain.ExifTimestamp

/** Center-crop [src] to [rect] (the ImageProxy cropRect), returning [src] unchanged for a
 *  full-frame/empty rect. Recycles the pre-crop bitmap when a new one is produced. */
internal fun CameraViewModel.cropToRect(src: Bitmap, rect: Rect): Bitmap {
    val left = rect.left.coerceIn(0, src.width)
    val top = rect.top.coerceIn(0, src.height)
    val w = rect.width().coerceAtMost(src.width - left)
    val h = rect.height().coerceAtMost(src.height - top)
    if (isFullFrame(src, left, top, w, h)) return src
    return Bitmap.createBitmap(src, left, top, w, h).also { if (it != src) src.recycle() }
}

/**
 * Centre-crops [src] (sensor-oriented pixels) to the user's selected
 * still aspect ratio, as displayed after [rotationDegrees]. Returns
 * [src] itself when the mode has no still crop (video/pano families —
 * the preview box does not promise them a ratio either) or the frame
 * already matches. The caller owns recycling: a returned new bitmap
 * must be recycled after saving, [src] must not be recycled here.
 * This is the capture half of the aspect setting: the preview box
 * (`CameraScreenState.previewAspectRatio`) is the framing half, and
 * until this wiring the Camera2 save path ignored the selection
 * entirely (`currentCropAspectRatio` had no caller after the CameraX
 * removal, so every still saved at the sensor's native ratio).
 */
internal fun CameraViewModel.cropBitmapToSelectedAspect(src: Bitmap, rotationDegrees: Int): Bitmap {
    if (cameraModeMutable.value != CameraMode.PHOTO &&
        cameraModeMutable.value != CameraMode.PORTRAIT
    ) {
        return src
    }
    val ratio = currentCropAspectRatio()
    val rect = com.vayunmathur.camera.domain.AspectCrop.centerCropRect(
        src.width, src.height, rotationDegrees, ratio.numerator, ratio.denominator,
    ) ?: return src
    if (rect.isFullFrame(src.width, src.height)) return src
    return Bitmap.createBitmap(src, rect.left, rect.top, rect.width, rect.height)
}

/** True when the crop covers the whole frame or is empty. */
private fun isFullFrame(src: Bitmap, left: Int, top: Int, w: Int, h: Int): Boolean {
    if (w <= 0 || h <= 0) return true
    if (left != 0 || top != 0) return false
    if (w != src.width || h != src.height) return false
    return true
}

/**
 * Rotates an already-processed capture's pixels upright, optionally scaling its long side down
 * to [maxSide] (0 = keep full resolution) for the result "data" thumbnail. Unlike
 * [downscaledThumbnail] it does not mirror — the processed bitmap already is. Always returns a
 * bitmap distinct from [src] so the caller can recycle it.
 */
internal fun uprightCopy(
    src: Bitmap,
    rotationDegrees: Int,
    maxSide: Int,
    mirrored: Boolean = false,
): Bitmap {
    val scale = if (maxSide > 0) {
        (maxSide.toFloat() / maxOf(src.width, src.height)).coerceAtMost(1f)
    } else 1f
    val matrix = Matrix().apply {
        postRotate(rotationDegrees.toFloat())
        // Rotate-then-flip, the same order downscaledThumbnail and the
        // raw-still EXIF flip tags describe for unmirrored sensor pixels.
        if (mirrored) postScale(-1f, 1f)
        if (scale < 1f) postScale(scale, scale)
    }
    val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    // createBitmap hands back the input itself when the transform is an identity.
    return if (out === src) src.copy(Bitmap.Config.ARGB_8888, false) else out
}

/**
 * Rotates a decoded captured frame upright (mirroring for the front
 * camera) and scales it down for the result "data" thumbnail.
 */
internal fun downscaledThumbnail(rawFrame: Bitmap, rotationDegrees: Int, mirror: Boolean): Bitmap {
    val matrix = Matrix().apply {
        postRotate(rotationDegrees.toFloat())
        if (mirror) postScale(-1f, 1f)
    }
    val upright = Bitmap.createBitmap(rawFrame, 0, 0, rawFrame.width, rawFrame.height, matrix, true)
    if (upright !== rawFrame) rawFrame.recycle()
    val maxSide = 512
    val scale = maxSide.toFloat() / maxOf(upright.width, upright.height)
    if (scale >= 1f) return upright
    return upright.scale(
        (upright.width * scale).roundToInt(),
        (upright.height * scale).roundToInt()
    ).also {
        if (it !== upright) upright.recycle()
    }
}

/**
 * Bakes the warmth/shadows color matrix into [src] (and horizontally mirrors it when [mirror]
 * is set, for front-camera parity with the preview), returning a new bitmap and recycling
 * [src]. Rotation is intentionally left to the EXIF orientation tag (see [CameraViewModel.writeCaptureExif]),
 * mirroring how the normal ImageCapture path stores orientation without rotating pixels.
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

/**
 * Restores the EXIF that re-encoding a processed bitmap dropped: copies the original frame's
 * metadata tags (when [sourceJpeg] is provided), writes the orientation for [rotationDegrees],
 * and stamps GPS when location is enabled. For the night merge there is no single source frame,
 * so [sourceJpeg] is null and only orientation + GPS are written.
 */
internal fun CameraViewModel.writeCaptureExif(
    uri: Uri,
    sourceJpeg: ByteArray?,
    rotationDegrees: Int,
    mirrored: Boolean = false
) {
    // Refresh the fix at capture time (see prepareStillSave) — this runs on Dispatchers.IO
    // and getLastKnownLocation is a cheap cached lookup, so no main-thread concern.
    updateLocation()
    try {
        writeExifAttributes(uri, sourceJpeg, orientationString(rotationDegrees, mirrored))
    } catch (e: java.io.IOException) {
        Log.status("CameraViewModel", "Failed to write EXIF for adjusted capture", e)
    } catch (e: SecurityException) {
        Log.status("CameraViewModel", "Failed to write EXIF for adjusted capture", e)
    }
}

/**
 * Same restore as [writeCaptureExif] for pixels that are still raw
 * sensor pixels (not yet mirrored): the orientation tag itself must
 * carry the rotate-then-flip for a mirrored front capture.
 */
internal fun CameraViewModel.writeRawCaptureExif(
    uri: Uri,
    sourceJpeg: ByteArray?,
    rotationDegrees: Int,
    mirrored: Boolean = false
) {
    updateLocation()
    try {
        writeExifAttributes(uri, sourceJpeg, rawStillOrientationString(rotationDegrees, mirrored))
    } catch (e: java.io.IOException) {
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
            tiny.compress(Bitmap.CompressFormat.JPEG, 95, out)
            out.toByteArray()
        }
    } finally {
        tiny.recycle()
    }
}

/**
 * Stamps capture datetime (when missing), EXIF 2.31 UTC offset tags
 * (`OffsetTime*`, always when missing), and GPS (with a fresh capture-time
 * timestamp on a copy of [loc] so a stale cached `getLastKnownLocation()`
 * timestamp can never make Android's MediaScanner compute a bogus timezone
 * offset and shift MediaStore `DATE_TAKEN` hours into the past).
 */
private fun stampDateTimeOffsetAndGps(
    exif: ExifInterface,
    loc: android.location.Location?,
    nowMs: Long = System.currentTimeMillis(),
) {
    val offset = ExifTimestamp.formatOffset(TimeZone.getDefault().getOffset(nowMs))
    if (exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL).isNullOrBlank()) {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val formatted = ExifTimestamp.formatDateTime(
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH),
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE),
            cal.get(Calendar.SECOND),
        )
        if (exif.getAttribute(ExifInterface.TAG_DATETIME).isNullOrBlank()) {
            exif.setAttribute(ExifInterface.TAG_DATETIME, formatted)
        }
        exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, formatted)
        if (exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED).isNullOrBlank()) {
            exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, formatted)
        }
    }
    if (exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL).isNullOrBlank()) {
        exif.setAttribute(ExifInterface.TAG_OFFSET_TIME, offset)
        exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, offset)
        exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_DIGITIZED, offset)
    }
    if (loc != null) {
        val freshLocation = android.location.Location(loc).apply { time = nowMs }
        exif.setGpsInfo(freshLocation)
    }
}

/**
 * Builds the TIFF payload for an AVIF Exif item from the same tag set
 * the JPEG path stamps: [CameraViewModel.EXIF_TAGS_TO_COPY] copied from
 * [sourceJpeg] (when there is a source frame), orientation Normal — the
 * AVIF pixels are baked upright by `StillEncoder`, so a sensor-rotation
 * tag would double-rotate — plus GPS when location is enabled. The tags
 * are written onto [carrierJpeg] (a clean JPEG carrier, so no stale
 * dimension tags leak in) in a temp file, then the Exif APP1's TIFF
 * payload is extracted for the Rust mux. Null on any failure: the caller
 * then falls back to JPEG instead of shipping an EXIF-less AVIF.
 * Blocking (file I/O): call off the main thread.
 */
internal fun CameraViewModel.buildAvifExifTiff(
    sourceJpeg: ByteArray?,
    carrierJpeg: ByteArray,
    dimensions: com.vayunmathur.camera.domain.StillDimensions? = null,
): ByteArray? {
    updateLocation()
    var tmp: java.io.File? = null
    return try {
        tmp = java.io.File.createTempFile("avif_exif_", ".jpg", app.cacheDir)
        tmp.writeBytes(carrierJpeg)
        val dest = ExifInterface(tmp.absolutePath)
        copyExifTags(sourceJpeg?.let { ExifInterface(ByteArrayInputStream(it)) }, dest)
        // Dimension tags must describe the AVIF pixels being saved (the
        // upright bitmap), never the sensor-oriented source: derive them
        // from the caller's upright size, falling back to the carrier's
        // own SOF. Without this the Exif item carries no dimensions at
        // all and EXIF readers report 0x0.
        val dims = com.vayunmathur.camera.domain.StillDimensions.firstValid(
            dimensions,
            com.vayunmathur.camera.domain.StillDimensionParser.jpeg(carrierJpeg),
        )
        if (dims?.isValid == true) {
            dest.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, dims.width.toString())
            dest.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, dims.height.toString())
            dest.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, dims.width.toString())
            dest.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, dims.height.toString())
        }
        dest.setAttribute(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL.toString()
        )
        stampDateTimeOffsetAndGps(dest, if (locationEnabledMutable.value) lastLocation else null)
        dest.saveAttributes()
        com.vayunmathur.camera.domain.StillFormatRouting.extractExifTiff(tmp.readBytes())
    } catch (e: java.io.IOException) {
        Log.status("CameraViewModel", "Failed to build AVIF EXIF payload", e)
        null
    } catch (e: SecurityException) {
        Log.status("CameraViewModel", "Failed to build AVIF EXIF payload", e)
        null
    } finally {
        try {
            tmp?.delete()
        } catch (e: SecurityException) {
            Log.dev("CameraViewModel", "Failed to delete temp EXIF carrier file", e)
        }
    }
}

/** Opens [uri] for EXIF read/write and stamps [orientation] (+GPS +copied tags). */
private fun CameraViewModel.writeExifAttributes(
    uri: Uri,
    sourceJpeg: ByteArray?,
    orientation: String
) {
    val source = sourceJpeg?.let { ExifInterface(ByteArrayInputStream(it)) }
    // Dimensions come from the saved file's own buffer (its SOF), so a
    // cropped/processed still records its cropped size, not the source
    // frame's. Never write a dimension that could not be derived.
    val savedDims = try {
        app.contentResolver.openInputStream(uri)?.use { input ->
            com.vayunmathur.camera.domain.StillDimensionParser.forBytes(input.readBytes())
        }
    } catch (e: java.io.IOException) {
        null
    } catch (e: SecurityException) {
        null
    }
    app.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
        val dest = ExifInterface(pfd.fileDescriptor)
        copyExifTags(source, dest)
        if (savedDims?.isValid == true) {
            dest.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, savedDims.width.toString())
            dest.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, savedDims.height.toString())
            dest.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, savedDims.width.toString())
            dest.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, savedDims.height.toString())
        }
        dest.setAttribute(ExifInterface.TAG_ORIENTATION, orientation)
        stampDateTimeOffsetAndGps(dest, if (locationEnabledMutable.value) lastLocation else null)
        dest.saveAttributes()
    }
    if (saveTargetMutable.value is SaveTarget.SafTree) {
        scanSafDoc(uri)
    }
}

/** Copies the preserved metadata tags from the source frame, if any. */
private fun copyExifTags(source: ExifInterface?, dest: ExifInterface) {
    source?.let { src ->
        CameraViewModel.EXIF_TAGS_TO_COPY.forEach { tag ->
            src.getAttribute(tag)?.let { dest.setAttribute(tag, it) }
        }
    }
}

/**
 * EXIF orientation tag for [rotationDegrees] over pixels that were
 * already mirrored as a bitmap when [mirrored] is set: flip and rotate
 * don't commute, and FLIP∘ROTATE(θ)∘FLIP = ROTATE(−θ). Delegates to
 * the pure [com.vayunmathur.camera.domain.CaptureRotation] decision.
 */
private fun orientationString(rotationDegrees: Int, mirrored: Boolean): String =
    com.vayunmathur.camera.domain.CaptureRotation.exifOrientation(
        rotationDegrees, mirrored = false, pixelsAlreadyMirrored = mirrored,
    ).toString()

/**
 * EXIF orientation for a still whose pixels are still in sensor orientation (the raw
 * JPEG from an in-memory capture), where [mirrored] means the saved image must be
 * flipped horizontally *after* being rotated upright, to match the front-camera
 * preview. Unlike [orientationString] — whose pixels were already mirrored as a
 * bitmap, leaving only ROTATE(−θ) to tag — nothing has flipped these pixels yet, so
 * the tag itself must carry the flip: rotate-then-flip is one of the four combined
 * EXIF orientations. Tagging a pure inverted rotation instead (the old behaviour)
 * displays portrait selfies (θ=90/270) upside down, while landscape (θ=0/180) still
 * reads the right way up (issue #932).
 */
internal fun rawStillOrientationString(rotationDegrees: Int, mirrored: Boolean): String =
    com.vayunmathur.camera.domain.CaptureRotation.exifOrientation(
        rotationDegrees, mirrored = mirrored, pixelsAlreadyMirrored = false,
    ).toString()

/**
 * Stamps orientation + GPS into an in-memory still's JPEG [jpeg] and returns the updated
 * bytes. In-memory captures carry no ImageCapture.Metadata, so unlike the OutputFileOptions
 * path (see prepareStillSave) nothing stamps location for them — that is why plain PHOTO
 * shots (Motion Photo path) lost GPS while Portrait (which goes through [writeCaptureExif])
 * kept it (issue #731).
 *
 * Stamping happens BEFORE any Motion Photo trailer is appended so ExifInterface only ever
 * rewrites a pure JPEG. Always stamps EXIF 2.31 `OffsetTime*` tags (and uses capture time
 * on any GPS tag copy) so MediaScanner computes the right `DATE_TAKEN`.
 * Must be called off the main thread (file I/O).
 */
internal fun CameraViewModel.stampStillBytes(
    jpeg: ByteArray,
    rotationDegrees: Int,
    mirrored: Boolean = false
): ByteArray {
    updateLocation()
    val loc = if (locationEnabledMutable.value) lastLocation else null
    // In-memory captures carry no ImageCapture.Metadata, so orientation must ALWAYS be
    // stamped — not just when GPS is on — or motion shots save sideways with location off.
    // These pixels are the raw sensor JPEG (never mirrored as a bitmap), so a mirrored
    // front shot needs a flip-carrying orientation, NOT the inverted rotation that
    // writeCaptureExif() uses for already-mirrored pixels (see rawStillOrientationString).
    val orientation = rawStillOrientationString(rotationDegrees, mirrored)
    var tmp: java.io.File? = null
    return try {
        tmp = java.io.File.createTempFile("stamp_", ".jpg", app.cacheDir)
        tmp.writeBytes(jpeg)
        stampTempFile(tmp, orientation, loc)
        tmp.readBytes()
    } catch (e: java.io.IOException) {
        Log.status("CameraViewModel", "Failed to stamp EXIF on still bytes", e)
        jpeg
    } catch (e: SecurityException) {
        Log.status("CameraViewModel", "Failed to stamp EXIF on still bytes", e)
        jpeg
    } finally {
        try {
            tmp?.delete()
        } catch (e: SecurityException) {
            Log.dev("CameraViewModel", "Failed to delete temp EXIF stamp file", e)
        }
    }
}

/** Stamps [orientation], UTC offset (+GPS when [loc] is non-null) into the temp JPEG file. */
private fun stampTempFile(tmp: java.io.File, orientation: String, loc: android.location.Location?) {
    val exif = ExifInterface(tmp.absolutePath)
    // Guard the file metadata too: a HAL JPEG whose EXIF lacks dimension
    // tags (or carries 0) gets them from its own SOF before any Motion
    // Photo trailer is appended, so the still never records 0x0.
    val dims = com.vayunmathur.camera.domain.StillDimensionParser.jpeg(tmp.readBytes())
    if (dims?.isValid == true) {
        val existingW = exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0)
        val existingH = exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0)
        if (existingW <= 0 || existingH <= 0) {
            exif.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, dims.width.toString())
            exif.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, dims.height.toString())
            exif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, dims.width.toString())
            exif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, dims.height.toString())
        }
    }
    exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation)
    stampDateTimeOffsetAndGps(exif, loc)
    exif.saveAttributes()
}
