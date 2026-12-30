package com.vayunmathur.camera.data

import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import com.vayunmathur.camera.domain.StillFormat
import com.vayunmathur.camera.domain.StillFormatRouting
import com.vayunmathur.camera.domain.still.PixelOrientation
import com.vayunmathur.camera.platform.CameraViewModel
import com.vayunmathur.camera.platform.GainMapFrame
import com.vayunmathur.camera.platform.GalleryThumbnailStore
import com.vayunmathur.camera.platform.requestedStillFormat
import com.vayunmathur.camera.platform.still.StillBitmapProcessRequest
import com.vayunmathur.camera.platform.still.StillPipeline
import com.vayunmathur.camera.platform.still.StillSaveRequest
import com.vayunmathur.camera.platform.still.captureStillMeta
import com.vayunmathur.library.log.Log
import java.io.File
import java.util.concurrent.Executor

/**
 * Saves re-encoded bytes to the current target via [StillPipeline.saveStill].
 * Runs blocking I/O on the calling thread — invoke from Dispatchers.IO.
 */
internal fun CameraViewModel.saveStillBytes(
    displayName: String,
    bytes: ByteArray,
): Uri? = saveStillBytes(displayName, bytes, StillFormatRouting.mimeType(StillFormat.JPEG))

/** Same as [saveStillBytes] for pre-encoded bytes in a specified container MIME type. */
internal fun CameraViewModel.saveStillBytes(
    displayName: String,
    bytes: ByteArray,
    mimeType: String,
): Uri? =
    StillPipeline.saveStill(
        context = app,
        request =
            StillSaveRequest(
                displayName = displayName,
                bytes = bytes,
                mimeType = mimeType,
                target = saveTargetMutable.value,
                timestampMs = System.currentTimeMillis(),
            ),
    )

/** A saved processed still: where it landed and the container actually used. */
internal data class SavedStill(
    val uri: Uri,
    val format: StillFormat,
    /** True when the pipeline baked rotation/mirror into the pixels. */
    val orientationBaked: Boolean = false,
)

/**
 * Encodes a processed [bitmap] in the user's still format and saves it through
 * [StillPipeline]. Keeps the existing extension signature for callers and tests.
 */
@Suppress("LongParameterList")
internal fun CameraViewModel.saveProcessedStill(
    bitmap: Bitmap,
    rotationDegrees: Int,
    sourceJpeg: ByteArray? = null,
    fileStem: String? = null,
    mirrored: Boolean = false,
    gainMap: GainMapFrame? = null,
): SavedStill? {
    val orientation =
        if (rotationDegrees == 0 && !mirrored) {
            PixelOrientation.Upright
        } else {
            PixelOrientation.Sensor(rotationDegrees, mirrored)
        }
    val request =
        StillBitmapProcessRequest(
            bitmap = bitmap,
            orientation = orientation,
            format = requestedStillFormat(),
            meta = captureStillMeta(),
            sourceJpeg = sourceJpeg,
            gainMap = gainMap,
        )
    return StillPipeline.processAndSaveBitmap(this, request, fileStem = fileStem)
}

/** Saves a [bitmap] as JPEG to the active SAF tree or MediaStore default. */
internal fun CameraViewModel.saveStillBitmap(
    displayName: String,
    bitmap: Bitmap,
): Uri? {
    val target = saveTargetMutable.value
    if (target is SaveTarget.SafTree) {
        val doc = SafDocuments.createImageDoc(app.contentResolver, target.treeUri, displayName)
        if (doc != null) {
            MediaStoreSaver.saveBitmapToUri(app.contentResolver, doc, bitmap)?.let {
                scanSafDoc(doc)
                GalleryThumbnailStore.writeCachedThumbnail(app.cacheDir, it, bitmap)
                return it
            }
            runCatching { DocumentsContract.deleteDocument(app.contentResolver, doc) }
            Log.status("CameraViewModel", "SAF bitmap save failed for $displayName; using MediaStore")
        }
    }
    return MediaStoreSaver
        .saveBitmap(
            app.contentResolver,
            MediaStoreSaver.imageValues(displayName),
            bitmap,
        )?.also { GalleryThumbnailStore.writeCachedThumbnail(app.cacheDir, it, bitmap) }
}

/** Copies a staged video [file] to the current target. Invoke from Dispatchers.IO. */
internal fun CameraViewModel.saveVideoStaged(
    displayName: String,
    file: File,
): Uri? {
    val target = saveTargetMutable.value
    if (target is SaveTarget.SafTree) {
        val doc = SafDocuments.createVideoDoc(app.contentResolver, target.treeUri, "$displayName.mp4")
        if (doc != null) {
            MediaStoreSaver.saveVideoFileToUri(app.contentResolver, doc, file)?.let {
                scanSafDoc(doc)
                return it
            }
            runCatching { DocumentsContract.deleteDocument(app.contentResolver, doc) }
            Log.status("CameraViewModel", "SAF video save failed for $displayName; using MediaStore")
        }
    }
    return MediaStoreSaver.saveVideoFile(
        app.contentResolver,
        MediaStoreSaver.videoValues(displayName),
        file,
    )
}

/**
 * Best-effort media scan so SAF-saved shots appear in gallery apps when the
 * tree resolves to a real path on primary storage. No-op otherwise.
 */
internal fun CameraViewModel.scanSafDoc(docUri: Uri) {
    val target = saveTargetMutable.value as? SaveTarget.SafTree ?: return
    StillPipeline.scanSafDocument(app, target.treeUri, docUri)
}

/** Executor helper shared by capture callbacks. */
internal fun CameraViewModel.mainExecutor(): Executor = ContextCompat.getMainExecutor(app)
