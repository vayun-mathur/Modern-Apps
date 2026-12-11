package com.vayunmathur.camera.platform.still

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.location.Location
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.vayunmathur.camera.data.MediaStoreSaver
import com.vayunmathur.camera.data.SafDocuments
import com.vayunmathur.camera.data.SaveTarget
import com.vayunmathur.camera.data.SavedStill
import com.vayunmathur.camera.data.updateLocation
import com.vayunmathur.camera.domain.AspectCrop
import com.vayunmathur.camera.domain.ExifTimestamp
import com.vayunmathur.camera.domain.MotionPhotoWriter
import com.vayunmathur.camera.domain.StillDimensionParser
import com.vayunmathur.camera.domain.StillDimensions
import com.vayunmathur.camera.domain.StillFormat
import com.vayunmathur.camera.domain.StillFormatRouting
import com.vayunmathur.camera.domain.still.CameraAspectRatio
import com.vayunmathur.camera.domain.still.CaptureCoordinates
import com.vayunmathur.camera.domain.still.CapturedStillMeta
import com.vayunmathur.camera.domain.still.ColorAdjustments
import com.vayunmathur.camera.domain.still.PixelOrientation
import com.vayunmathur.camera.domain.still.StillProcessingSpec
import com.vayunmathur.camera.domain.still.StillSaveStage
import com.vayunmathur.camera.domain.still.StillSourceTag
import com.vayunmathur.camera.domain.still.planStillPipeline
import com.vayunmathur.camera.platform.AspectRatioOption
import com.vayunmathur.camera.platform.CameraMode
import com.vayunmathur.camera.platform.CameraViewModel
import com.vayunmathur.camera.platform.EncodedStill
import com.vayunmathur.camera.platform.GainMapFrame
import com.vayunmathur.camera.platform.StillEncoder
import com.vayunmathur.camera.platform.StitchNative
import com.vayunmathur.camera.platform.applyColorAdjustments
import com.vayunmathur.camera.platform.camera2.StillOutputTag
import com.vayunmathur.camera.platform.createExifCarrierJpeg
import com.vayunmathur.camera.platform.extractGainMapFrame
import com.vayunmathur.camera.platform.requestedStillFormat
import com.vayunmathur.camera.platform.uprightCopy
import com.vayunmathur.library.log.Log
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Calendar
import java.util.TimeZone

/** Input bundle for [StillPipeline.processStill]: raw source JPEG bytes + typed processing spec. */
internal data class StillProcessRequest(
    val sourceJpeg: ByteArray,
    val orientation: PixelOrientation,
    val spec: StillProcessingSpec,
    val meta: CapturedStillMeta,
    val sourceDimensions: StillDimensions? = null,
    val motionMp4: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean =
        other is StillProcessRequest && orientation == other.orientation && spec == other.spec &&
            meta == other.meta && sourceDimensions == other.sourceDimensions &&
            sourceJpeg.contentEquals(other.sourceJpeg) &&
            (motionMp4 == null && other.motionMp4 == null ||
                motionMp4 != null && other.motionMp4 != null && motionMp4.contentEquals(other.motionMp4))

    override fun hashCode(): Int {
        var result = sourceJpeg.contentHashCode()
        result = 31 * result + orientation.hashCode()
        result = 31 * result + spec.hashCode()
        result = 31 * result + meta.hashCode()
        result = 31 * result + (sourceDimensions?.hashCode() ?: 0)
        result = 31 * result + (motionMp4?.contentHashCode() ?: 0)
        return result
    }
}

/** Input bundle for [StillPipeline.processBitmap]: caller-owned bitmap + orientation + metadata. */
internal data class StillBitmapProcessRequest(
    val bitmap: Bitmap,
    val orientation: PixelOrientation,
    val format: StillFormat,
    val meta: CapturedStillMeta,
    val sourceJpeg: ByteArray? = null,
    val gainMap: GainMapFrame? = null,
    val motionMp4: ByteArray? = null,
)

/** One fully processed, EXIF-stamped (and optionally motion-muxed) still payload ready to save. */
internal data class ProcessedStill(
    val bytes: ByteArray,
    val format: StillFormat,
    val dimensions: StillDimensions?,
    val orientationBaked: Boolean,
) {
    val mimeType: String get() = StillFormatRouting.mimeType(format)
    val extension: String get() = StillFormatRouting.extension(format)

    override fun equals(other: Any?): Boolean =
        other is ProcessedStill && format == other.format && dimensions == other.dimensions &&
            orientationBaked == other.orientationBaked && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + format.hashCode()
        result = 31 * result + (dimensions?.hashCode() ?: 0)
        result = 31 * result + orientationBaked.hashCode()
        return result
    }
}

/** Input bundle for [StillPipeline.saveStill]: encoded payload + target + capture metadata. */
internal data class StillSaveRequest(
    val displayName: String,
    val bytes: ByteArray,
    val mimeType: String,
    val target: SaveTarget,
    val timestampMs: Long,
    val dimensions: StillDimensions? = null,
) {
    override fun equals(other: Any?): Boolean =
        other is StillSaveRequest && displayName == other.displayName && mimeType == other.mimeType &&
            target == other.target && timestampMs == other.timestampMs &&
            dimensions == other.dimensions && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int {
        var result = displayName.hashCode()
        result = 31 * result + bytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + target.hashCode()
        result = 31 * result + timestampMs.hashCode()
        result = 31 * result + (dimensions?.hashCode() ?: 0)
        return result
    }
}

/**
 * Unified still-capture processing and save pipeline.
 *
 * Replaces overlapping ad-hoc capture/encode/EXIF/SAF paths with one cohesive flow:
 * 1. [processStill] routes deterministically via [planStillPipeline], transforms sensor pixels
 *    to [PixelOrientation.Upright] at most once, applies aspect crop / portrait bokeh / colour
 *    adjustments, encodes via [StillEncoder], stamps unified EXIF + fresh GPS, and optionally
 *    attaches a Motion Photo clip.
 * 2. [saveStill] writes to [SaveTarget.SafTree] (with Android 14+ frozen-provider retry and
 *    MediaScanner indexing) or [SaveTarget.MediaStoreDefault] (populating `DATE_TAKEN`,
 *    `WIDTH`, and `HEIGHT`).
 */
internal object StillPipeline {

    /** Processes one raw captured still JPEG according to [request]. Blocking: call off main. */
    fun processStill(viewModel: CameraViewModel, request: StillProcessRequest): ProcessedStill? {
        val dims = StillDimensions.firstValid(
            request.sourceDimensions,
            StillDimensionParser.jpeg(request.sourceJpeg),
        )
        val stage = planStillPipeline(
            spec = request.spec,
            orientation = request.orientation,
            hasGainMap = request.spec.isUltraHdrSource,
            frameDimensions = dims,
            avifAvailable = StillEncoder.isAvifAvailable(),
        )
        return when (stage) {
            StillSaveStage.PASS_THROUGH_JPEG -> processPassThroughJpeg(viewModel, request, dims)
            StillSaveStage.ULTRA_HDR_AVIF -> processUltraHdrAvif(viewModel, request, dims)
            StillSaveStage.DECODED_PIPELINE -> processDecodedStill(viewModel, request, dims)
        }
    }

    /** Processes an in-memory bitmap (e.g. night merge or pre-decoded frame). Does not recycle caller bitmap. */
    fun processBitmap(viewModel: CameraViewModel, request: StillBitmapProcessRequest): ProcessedStill? {
        if (request.gainMap != null) {
            return encodeGainMapBitmap(viewModel, request, request.gainMap)
        }
        val upright = if (request.orientation.requiresPixelTransform) {
            uprightCopy(
                request.bitmap,
                request.orientation.normalizedRotationDegrees,
                0,
                request.orientation.isMirrored,
            )
        } else {
            request.bitmap
        }
        return try {
            encodeUprightBitmap(viewModel, upright, request)
        } finally {
            if (upright !== request.bitmap) upright.recycle()
        }
    }

    /** Processes [request] and persists the result to the active save target. Blocking: call off main. */
    fun processAndSaveStill(
        viewModel: CameraViewModel,
        request: StillProcessRequest,
        fileStem: String? = null,
    ): SavedStill? {
        val processed = processStill(viewModel, request) ?: return null
        return persistProcessedStill(viewModel, processed, request.meta.timestampMs, fileStem)
    }

    /** Processes [request] bitmap and persists the result to the active save target. Blocking: call off main. */
    fun processAndSaveBitmap(
        viewModel: CameraViewModel,
        request: StillBitmapProcessRequest,
        fileStem: String? = null,
    ): SavedStill? {
        val processed = processBitmap(viewModel, request) ?: return null
        return persistProcessedStill(viewModel, processed, request.meta.timestampMs, fileStem)
    }

    /**
     * Unified save sink writing [request] to SAF ([SaveTarget.SafTree]) or MediaStore
     * ([SaveTarget.MediaStoreDefault]).
     *
     * On SAF, delegates document creation through [safDocCreator] (which retries once after
     * 150ms on Android 14+ frozen-provider failures), cleans up partial documents on write
     * failure, scans created SAF documents on primary storage, and falls back to MediaStore
     * so a shot is never lost. MediaStore inserts always carry `DATE_TAKEN`, `WIDTH`, and
     * `HEIGHT` when derivable from the encoded image bytes or [StillSaveRequest.dimensions].
     */
    fun saveStill(
        context: Context,
        request: StillSaveRequest,
        safDocCreator: (ContentResolver, Uri, String, String) -> SafDocuments.CreateDocResult =
            { resolver, tree, name, mime ->
                SafDocuments.createImageDocWithRetry(resolver, tree, name, mime)
            },
        safScanner: (Context, Uri, Uri) -> Unit = ::scanSafDocument,
    ): Uri? {
        val resolver = context.contentResolver
        val formatName = if (request.mimeType == StillFormatRouting.mimeType(StillFormat.AVIF)) "AVIF" else "JPEG"
        val routeName = if (formatName == "AVIF") "processedEncoder" else "jpegBytes"
        if (request.target is SaveTarget.SafTree) {
            val created = safDocCreator(resolver, request.target.treeUri, request.displayName, request.mimeType)
            if (created.uri != null) {
                MediaStoreSaver.saveJpegBytesToUri(resolver, created.uri, request.bytes)?.let { savedUri ->
                    safScanner(context, request.target.treeUri, savedUri)
                    Log.debug(
                        "StillSave",
                        "route=$routeName format=$formatName mime=${request.mimeType} " +
                            "sink=saf retried=${created.retriedAfterFrozenError}",
                    )
                    return savedUri
                }
                runCatching { DocumentsContract.deleteDocument(resolver, created.uri) }
                Log.status(
                    "StillPipeline",
                    "SAF bytes write failed for ${request.displayName}; falling back to MediaStore",
                )
            }
        }
        val values = MediaStoreSaver.imageValues(
            displayName = request.displayName,
            mimeType = request.mimeType,
            dimensions = request.dimensions,
            dateTakenMs = request.timestampMs,
        )
        return MediaStoreSaver.saveJpegBytes(resolver, values, request.bytes)?.also {
            Log.debug("StillSave", "route=$routeName format=$formatName mime=${request.mimeType} sink=mediastore")
        }
    }

    /**
     * Stamps orientation, dimensions (when missing or forced), `DateTime*`, EXIF 2.31
     * `OffsetTime*`, fresh capture-time GPS, and optional copied source EXIF tags into
     * JPEG bytes in a cache temp file.
     */
    fun stampJpegBytes(
        cacheDir: File,
        jpeg: ByteArray,
        orientation: PixelOrientation,
        meta: CapturedStillMeta,
        sourceJpegForCopy: ByteArray? = null,
    ): ByteArray {
        var tmp: File? = null
        return try {
            tmp = File.createTempFile("stamp_", ".jpg", cacheDir)
            tmp.writeBytes(jpeg)
            val exif = ExifInterface(tmp.absolutePath)
            if (sourceJpegForCopy != null) {
                copyExifTags(ExifInterface(ByteArrayInputStream(sourceJpegForCopy)), exif)
            }
            stampJpegDimensions(exif, jpeg, overwrite = sourceJpegForCopy != null)
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.exifTag.toString())
            stampDateTimeOffsetAndGps(exif, meta)
            exif.saveAttributes()
            tmp.readBytes()
        } catch (e: IOException) {
            Log.status("StillPipeline", "Failed to stamp EXIF on still bytes", e)
            jpeg
        } catch (e: SecurityException) {
            Log.status("StillPipeline", "Failed to stamp EXIF on still bytes", e)
            jpeg
        } finally {
            runCatching { tmp?.delete() }
        }
    }

    /**
     * Builds the TIFF payload for an AVIF `Exif` item: copied source tags, upright pixel
     * dimensions, Normal orientation, capture-time `DateTime*` + `OffsetTime*`, and fresh GPS.
     */
    fun buildAvifExifTiff(
        cacheDir: File,
        sourceJpeg: ByteArray?,
        carrierJpeg: ByteArray,
        dimensions: StillDimensions?,
        meta: CapturedStillMeta,
    ): ByteArray? {
        var tmp: File? = null
        return try {
            tmp = File.createTempFile("avif_exif_", ".jpg", cacheDir)
            tmp.writeBytes(carrierJpeg)
            val dest = ExifInterface(tmp.absolutePath)
            sourceJpeg?.let { copyExifTags(ExifInterface(ByteArrayInputStream(it)), dest) }
            val dims = StillDimensions.firstValid(dimensions, StillDimensionParser.jpeg(carrierJpeg))
            if (dims?.isValid == true) {
                setExifDimensions(dest, dims)
            }
            dest.setAttribute(ExifInterface.TAG_ORIENTATION, PixelOrientation.Upright.exifTag.toString())
            stampDateTimeOffsetAndGps(dest, meta)
            dest.saveAttributes()
            StillFormatRouting.extractExifTiff(tmp.readBytes())
        } catch (e: IOException) {
            Log.status("StillPipeline", "Failed to build AVIF EXIF payload", e)
            null
        } catch (e: SecurityException) {
            Log.status("StillPipeline", "Failed to build AVIF EXIF payload", e)
            null
        } finally {
            runCatching { tmp?.delete() }
        }
    }

    /**
     * Stamps capture datetime (when missing), EXIF 2.31 UTC offset tags (`OffsetTime*`),
     * and fresh capture-time GPS from [meta] onto [exif].
     */
    fun stampDateTimeOffsetAndGps(exif: ExifInterface, meta: CapturedStillMeta) {
        val nowMs = meta.timestampMs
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
        meta.location?.let { coords ->
            val freshLocation = Location("gps").apply {
                latitude = coords.latitude
                longitude = coords.longitude
                coords.altitude?.let { altitude = it }
                coords.accuracy?.let { accuracy = it }
                time = nowMs
            }
            exif.setGpsInfo(freshLocation)
        }
    }

    /** Best-effort MediaScanner pass so SAF documents on primary storage appear in gallery apps. */
    fun scanSafDocument(context: Context, treeUri: Uri, docUri: Uri) {
        val base = SafDocuments.primaryPath(treeUri) ?: return
        val name = try {
            context.contentResolver.query(docUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: SecurityException) {
            Log.debug("StillPipeline", "Failed to query SAF doc display name for $docUri", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.debug("StillPipeline", "Failed to query SAF doc display name for $docUri", e)
            null
        } ?: return
        try {
            MediaScannerConnection.scanFile(context, arrayOf("$base/$name"), null, null)
        } catch (e: IllegalStateException) {
            Log.status("StillPipeline", "Media scan failed for $name", e)
        }
    }

    private fun persistProcessedStill(
        viewModel: CameraViewModel,
        processed: ProcessedStill,
        timestampMs: Long,
        fileStem: String?,
    ): SavedStill? {
        val displayName = if (fileStem != null) {
            "$fileStem.${processed.extension}"
        } else {
            StillFormatRouting.displayName(MediaStoreSaver.timestamp(timestampMs), processed.format)
        }
        val uri = saveStill(
            context = viewModel.app,
            request = StillSaveRequest(
                displayName = displayName,
                bytes = processed.bytes,
                mimeType = processed.mimeType,
                target = viewModel.saveTargetMutable.value,
                timestampMs = timestampMs,
                dimensions = processed.dimensions,
            ),
        ) ?: return null
        return SavedStill(uri, processed.format, processed.orientationBaked)
    }

    private fun processPassThroughJpeg(
        viewModel: CameraViewModel,
        request: StillProcessRequest,
        dims: StillDimensions?,
    ): ProcessedStill {
        val stamped = stampJpegBytes(
            cacheDir = viewModel.app.cacheDir,
            jpeg = request.sourceJpeg,
            orientation = request.orientation,
            meta = request.meta,
        )
        val mp4 = request.motionMp4?.takeIf { request.spec.motionPhotoEnabled }
        val finalBytes = if (mp4 != null) MotionPhotoWriter.assemble(stamped, mp4) else stamped
        val finalDims = StillDimensions.firstValid(StillDimensionParser.jpeg(stamped), dims)
        return ProcessedStill(finalBytes, StillFormat.JPEG, finalDims, orientationBaked = false)
    }

    private fun processUltraHdrAvif(
        viewModel: CameraViewModel,
        request: StillProcessRequest,
        dims: StillDimensions?,
    ): ProcessedStill {
        val bitmap = BitmapFactory.decodeByteArray(request.sourceJpeg, 0, request.sourceJpeg.size)
            ?: return processPassThroughJpeg(viewModel, request, dims)
        return try {
            val gainMap = extractGainMapFrame(bitmap)
            val confirmedStage = planStillPipeline(
                spec = request.spec,
                orientation = request.orientation,
                hasGainMap = gainMap != null,
                frameDimensions = dims,
                avifAvailable = StillEncoder.isAvifAvailable(),
            )
            if (confirmedStage != StillSaveStage.ULTRA_HDR_AVIF || gainMap == null) {
                return processPassThroughJpeg(viewModel, request, dims)
            }
            val bitmapRequest = StillBitmapProcessRequest(
                bitmap = bitmap,
                orientation = request.orientation,
                format = StillFormat.AVIF,
                meta = request.meta,
                sourceJpeg = request.sourceJpeg,
                gainMap = gainMap,
                motionMp4 = request.motionMp4?.takeIf { request.spec.motionPhotoEnabled },
            )
            encodeGainMapBitmap(viewModel, bitmapRequest, gainMap)
                ?: processPassThroughJpeg(viewModel, request, dims)
        } finally {
            bitmap.recycle()
        }
    }

    private fun processDecodedStill(
        viewModel: CameraViewModel,
        request: StillProcessRequest,
        dims: StillDimensions?,
    ): ProcessedStill? {
        val decoded = BitmapFactory.decodeByteArray(request.sourceJpeg, 0, request.sourceJpeg.size)
        if (decoded == null) {
            return if (!request.spec.requiresPixelEdit && request.spec.cropAspect == null) {
                processPassThroughJpeg(viewModel, request, dims)
            } else {
                null
            }
        }
        var current = orientUprightOnce(decoded, request.orientation)
        try {
            current = applyAspectCropUpright(current, request.spec.cropAspect)
            current = applyEffectsUpright(viewModel, current, request.spec)
            val bitmapRequest = StillBitmapProcessRequest(
                bitmap = current,
                orientation = PixelOrientation.Upright,
                format = request.spec.format,
                meta = request.meta,
                sourceJpeg = request.sourceJpeg,
                motionMp4 = request.motionMp4?.takeIf { request.spec.motionPhotoEnabled },
            )
            return encodeUprightBitmap(viewModel, current, bitmapRequest)
        } finally {
            current.recycle()
        }
    }

    /** Transforms [decoded] from [orientation] to [PixelOrientation.Upright] at most once. */
    internal fun orientUprightOnce(decoded: Bitmap, orientation: PixelOrientation): Bitmap {
        if (!orientation.requiresPixelTransform) return decoded
        val upright = uprightCopy(
            decoded,
            orientation.normalizedRotationDegrees,
            0,
            orientation.isMirrored,
        )
        if (upright !== decoded) decoded.recycle()
        return upright
    }

    private fun applyAspectCropUpright(upright: Bitmap, aspect: CameraAspectRatio?): Bitmap {
        if (aspect == null) return upright
        val rect = AspectCrop.centerCropRect(
            upright.width,
            upright.height,
            0,
            aspect.widthRatio,
            aspect.heightRatio,
        ) ?: return upright
        if (rect.isFullFrame(upright.width, upright.height)) return upright
        val cropped = Bitmap.createBitmap(upright, rect.left, rect.top, rect.width, rect.height)
        if (cropped !== upright) upright.recycle()
        return cropped
    }

    private fun applyEffectsUpright(
        viewModel: CameraViewModel,
        upright: Bitmap,
        spec: StillProcessingSpec,
    ): Bitmap {
        if (!spec.requiresPixelEdit) return upright
        val warmth = spec.colorAdjustments.warmth
        val shadows = spec.colorAdjustments.shadows
        if (spec.portraitBokeh) {
            val bokehResult = viewModel.stillBokeh.render(
                upright,
                0,
                spec.portraitBlurStrength,
                warmth,
                shadows,
                mirror = false,
            )
            if (bokehResult != null) return bokehResult
        }
        return if (!spec.colorAdjustments.isIdentity) {
            applyColorAdjustments(upright, warmth, shadows, mirror = false)
        } else {
            upright
        }
    }

    private fun encodeGainMapBitmap(
        viewModel: CameraViewModel,
        request: StillBitmapProcessRequest,
        gainMap: GainMapFrame,
    ): ProcessedStill? {
        val bitmap = request.bitmap
        val orientation = request.orientation
        val uprightDims = StillDimensions.upright(
            bitmap.width,
            bitmap.height,
            orientation.normalizedRotationDegrees,
        )
        val exifTiff = buildAvifExifTiff(
            cacheDir = viewModel.app.cacheDir,
            sourceJpeg = request.sourceJpeg,
            carrierJpeg = createExifCarrierJpeg(),
            dimensions = uprightDims,
            meta = request.meta,
        ) ?: return null
        val encoded = with(StillEncoder) {
            viewModel.encodeGainMapStill(
                bitmap = bitmap,
                rotationDegrees = orientation.normalizedRotationDegrees,
                exifTiff = exifTiff,
                mirrored = orientation.isMirrored,
                gainMap = gainMap,
            )
        } ?: return null
        val finalBytes = attachAvifMotion(encoded.bytes, request.motionMp4)
        val finalDims = StillDimensions.firstValid(StillDimensionParser.avif(finalBytes), uprightDims)
        return ProcessedStill(finalBytes, StillFormat.AVIF, finalDims, orientationBaked = true)
    }

    private fun encodeUprightBitmap(
        viewModel: CameraViewModel,
        upright: Bitmap,
        request: StillBitmapProcessRequest,
    ): ProcessedStill {
        val started = SystemClock.elapsedRealtime()
        val dims = StillDimensions(upright.width, upright.height)
        val exifTiff = if (request.format == StillFormat.AVIF && StillEncoder.isAvifAvailable()) {
            buildAvifExifTiff(
                cacheDir = viewModel.app.cacheDir,
                sourceJpeg = request.sourceJpeg,
                carrierJpeg = createExifCarrierJpeg(),
                dimensions = dims,
                meta = request.meta,
            )
        } else {
            null
        }
        val exifMs = SystemClock.elapsedRealtime() - started
        val encodeStarted = SystemClock.elapsedRealtime()
        val encoded: EncodedStill = if (request.format == StillFormat.JPEG) {
            EncodedStill(encodeJpegBitmap(upright), StillFormat.JPEG, orientationBaked = true)
        } else {
            with(StillEncoder) { viewModel.encodeStill(upright, 0, exifTiff, mirrored = false) }
        }
        Log.debug(
            "StillSave",
            "processedStill exifMs=$exifMs encodeMs=${SystemClock.elapsedRealtime() - encodeStarted} " +
                "format=${encoded.format} ${upright.width}x${upright.height} bytes=${encoded.bytes.size}",
        )
        return finalizeEncodedStill(viewModel.app.cacheDir, encoded, dims, request)
    }

    private fun finalizeEncodedStill(
        cacheDir: File,
        encoded: EncodedStill,
        dims: StillDimensions,
        request: StillBitmapProcessRequest,
    ): ProcessedStill {
        if (encoded.format == StillFormat.AVIF) {
            val bytes = attachAvifMotion(encoded.bytes, request.motionMp4)
            val avifDims = StillDimensions.firstValid(StillDimensionParser.avif(bytes), dims)
            return ProcessedStill(bytes, StillFormat.AVIF, avifDims, orientationBaked = true)
        }
        val stamped = stampJpegBytes(
            cacheDir = cacheDir,
            jpeg = encoded.bytes,
            orientation = PixelOrientation.Upright,
            meta = request.meta,
            sourceJpegForCopy = request.sourceJpeg,
        )
        val bytes = if (request.motionMp4 != null) MotionPhotoWriter.assemble(stamped, request.motionMp4) else stamped
        val jpegDims = StillDimensions.firstValid(StillDimensionParser.jpeg(stamped), dims)
        return ProcessedStill(bytes, StillFormat.JPEG, jpegDims, orientationBaked = true)
    }

    private fun attachAvifMotion(avifBytes: ByteArray, mp4: ByteArray?): ByteArray {
        if (mp4 == null) return avifBytes
        return try {
            StitchNative.muxAvifMotionPhoto(
                avifBytes,
                MotionPhotoWriter.buildAvifMotionPhotoXmp(mp4.size),
                mp4,
            )
        } catch (e: UnsatisfiedLinkError) {
            Log.status("StillPipeline", "AVIF motion mux unavailable", e)
            null
        } ?: avifBytes
    }

    private fun encodeJpegBitmap(bitmap: Bitmap): ByteArray =
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, StillFormatRouting.JPEG_QUALITY, out)
            out.toByteArray()
        }

    private fun copyExifTags(source: ExifInterface, dest: ExifInterface) {
        CameraViewModel.EXIF_TAGS_TO_COPY.forEach { tag ->
            source.getAttribute(tag)?.let { dest.setAttribute(tag, it) }
        }
    }

    private fun stampJpegDimensions(exif: ExifInterface, jpeg: ByteArray, overwrite: Boolean) {
        val dims = StillDimensionParser.jpeg(jpeg) ?: return
        if (!dims.isValid) return
        if (!overwrite) {
            val existingW = exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0)
            val existingH = exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0)
            if (existingW > 0 && existingH > 0) return
        }
        setExifDimensions(exif, dims)
    }

    private fun setExifDimensions(exif: ExifInterface, dims: StillDimensions) {
        exif.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, dims.width.toString())
        exif.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, dims.height.toString())
        exif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, dims.width.toString())
        exif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, dims.height.toString())
    }
}

/** Maps the UI aspect-ratio option onto its pure domain [CameraAspectRatio]. */
internal fun AspectRatioOption.toCameraAspectRatio(): CameraAspectRatio = when (this) {
    AspectRatioOption.RATIO_1_1 -> CameraAspectRatio.RATIO_1_1
    AspectRatioOption.RATIO_4_3 -> CameraAspectRatio.RATIO_4_3
    AspectRatioOption.RATIO_3_2 -> CameraAspectRatio.RATIO_3_2
    AspectRatioOption.RATIO_16_9 -> CameraAspectRatio.RATIO_16_9
}

/** Maps the Camera2 output tag onto the pure domain [StillSourceTag]. */
internal fun StillOutputTag.toStillSourceTag(): StillSourceTag = when (this) {
    StillOutputTag.JPEG -> StillSourceTag.JPEG
    StillOutputTag.ULTRA_HDR_JPEG_R -> StillSourceTag.ULTRA_HDR_JPEG_R
}

/**
 * Selected still crop aspect for modes whose viewfinder promises an aspect ratio
 * (PHOTO and PORTRAIT), or null for video/pano/night modes.
 */
internal fun CameraViewModel.selectedStillCropAspect(): CameraAspectRatio? =
    if (cameraModeMutable.value == CameraMode.PHOTO || cameraModeMutable.value == CameraMode.PORTRAIT) {
        aspectRatioMutable.value.toCameraAspectRatio()
    } else {
        null
    }

/** Snapshots capture timestamp and optional GPS coordinates into a pure [CapturedStillMeta]. */
internal fun CameraViewModel.captureStillMeta(
    tag: StillSourceTag = StillSourceTag.JPEG,
    timestampMs: Long = System.currentTimeMillis(),
): CapturedStillMeta {
    updateLocation()
    val loc = if (locationEnabledMutable.value) lastLocation else null
    val coords = loc?.let {
        CaptureCoordinates(
            latitude = it.latitude,
            longitude = it.longitude,
            altitude = if (it.hasAltitude()) it.altitude else null,
            accuracy = if (it.hasAccuracy()) it.accuracy else null,
        )
    }
    return CapturedStillMeta(timestampMs = timestampMs, location = coords, tag = tag)
}

/** Builds a [StillProcessingSpec] from the current ViewModel settings for a capture. */
internal fun CameraViewModel.buildStillProcessingSpec(
    isUltraHdrSource: Boolean = false,
    motionPhotoEnabled: Boolean = false,
    portraitBokeh: Boolean = false,
    colorAdjustments: ColorAdjustments = ColorAdjustments.NONE,
    formatOverride: StillFormat? = null,
): StillProcessingSpec = StillProcessingSpec(
    format = formatOverride ?: requestedStillFormat(),
    cropAspect = if (motionPhotoEnabled) null else selectedStillCropAspect(),
    colorAdjustments = colorAdjustments,
    portraitBokeh = portraitBokeh,
    isUltraHdrSource = isUltraHdrSource,
    motionPhotoEnabled = motionPhotoEnabled,
    portraitBlurStrength = blurStrengthMutable.value,
)
