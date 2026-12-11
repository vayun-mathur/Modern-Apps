package com.vayunmathur.pdf.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.platform.ComposePdfDocument
import com.vayunmathur.pdf.platform.SafePdfDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

private const val CUT_GLUE_TAG = "CutGlueScreen"
private const val MAX_APPEND_IMAGE_DIM = 2048

/**
 * "Cut and glue": compose a new PDF by appending whole PDFs or images, then
 * drag pages into the desired order. Starts empty.
 */
@Composable
fun CutGlueScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messenger = rememberMessenger()
    val pdfSavedMsg = stringResource(R.string.pdf_saved)
    val pdfSaveErrorMsg = stringResource(R.string.pdf_save_error)
    val appendPdfErrorMsg = stringResource(R.string.append_pdf_error)
    val appendImageErrorMsg = stringResource(R.string.append_image_error)
    BackHandler { onBack() }
    val doc = remember { ComposePdfDocument.create() }
    val docMutex = remember { Mutex() }
    DisposableEffect(doc) { onDispose { doc.close() } }

    // Stable per-page keys so drag-reorder animates; order mirrors native pages.
    val pageKeys = remember { mutableStateListOf<Long>() }
    var nextKey by remember { mutableIntStateOf(0) }

    val pdfPicker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri: Uri? ->
            if (uri != null) {
                scope.launch {
                    val acquired =
                        withContext(Dispatchers.IO) {
                            SafePdfDocument.acquireDocumentFd(context, uri)
                        }
                    if (acquired == null) {
                        messenger.show(appendPdfErrorMsg)
                        return@launch
                    }
                    val added =
                        acquired.use {
                            docMutex.withLock { doc.appendPdfFd(it.pfd) }
                        }
                    if (added > 0) {
                        repeat(added) { pageKeys.add(nextKey++.toLong()) }
                    } else {
                        messenger.show(appendPdfErrorMsg)
                    }
                }
            }
        }

    val imagePicker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.PickVisualMedia(),
        ) { uri: Uri? ->
            if (uri != null) {
                scope.launch {
                    val jpeg = withContext(Dispatchers.IO) { readAsJpegPage(context, uri) }
                    if (jpeg == null) {
                        messenger.show(appendImageErrorMsg)
                        return@launch
                    }
                    val ok = docMutex.withLock { doc.appendImage(jpeg.bytes, jpeg.width, jpeg.height) }
                    if (ok > 0) {
                        pageKeys.add(nextKey++.toLong())
                    } else {
                        messenger.show(appendImageErrorMsg)
                    }
                }
            }
        }

    val saveLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/pdf"),
        ) { outUri ->
            if (outUri != null) {
                scope.launch {
                    val bytes = docMutex.withLock { doc.save() }
                    val ok =
                        bytes != null &&
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    val stream =
                                        runCatching {
                                            context.contentResolver.openOutputStream(outUri, "wt")
                                        }.getOrNull()
                                            ?: context.contentResolver.openOutputStream(outUri)
                                            ?: return@runCatching false
                                    stream.use { it.write(bytes) }
                                    true
                                }.onFailure { err ->
                                    Log.status(CUT_GLUE_TAG, "Failed writing composed PDF to $outUri", err)
                                }.getOrDefault(false)
                            }
                    messenger.show(if (ok) pdfSavedMsg else pdfSaveErrorMsg)
                }
            }
        }

    CutGlueContent(
        pageKeys = pageKeys,
        renderPage = { index -> docMutex.withLock { doc.renderPage(index) } },
        onAppendImage = {
            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onAppendPdf = { pdfPicker.launch(arrayOf("application/pdf")) },
        onSave = { saveLauncher.launch("composed.pdf") },
        onMove = { from, to ->
            val k = pageKeys.removeAt(from)
            pageKeys.add(to, k)
            scope.launch { docMutex.withLock { doc.movePage(from, to) } }
        },
        onDelete = { index ->
            pageKeys.removeAt(index)
            scope.launch { docMutex.withLock { doc.removePage(index) } }
        },
        onBack = onBack,
    )
}

private class JpegPage(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
)

private fun appendImageSampleSize(
    width: Int,
    height: Int,
): Int {
    var sample = 1
    while (width / (sample * 2) >= MAX_APPEND_IMAGE_DIM && height / (sample * 2) >= MAX_APPEND_IMAGE_DIM) {
        sample *= 2
    }
    return sample
}

/** Decode [uri] with bounds-checked sampling and re-encode as JPEG; null on failure. */
private fun readAsJpegPage(
    context: Context,
    uri: Uri,
): JpegPage? =
    try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        val opts =
            BitmapFactory.Options().apply {
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    inSampleSize = appendImageSampleSize(bounds.outWidth, bounds.outHeight)
                }
            }
        val bmp =
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
        try {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
            JpegPage(out.toByteArray(), bmp.width, bmp.height)
        } finally {
            bmp.recycle()
        }
    } catch (e: IOException) {
        Log.status(CUT_GLUE_TAG, "Failed reading image $uri", e)
        null
    } catch (e: SecurityException) {
        Log.status(CUT_GLUE_TAG, "Permission denied reading image $uri", e)
        null
    } catch (e: OutOfMemoryError) {
        Log.status(CUT_GLUE_TAG, "Out of memory reading image $uri", e)
        null
    }
