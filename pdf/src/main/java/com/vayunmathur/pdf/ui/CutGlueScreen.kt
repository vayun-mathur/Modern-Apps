package com.vayunmathur.pdf.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.platform.ComposePdfDocument
import com.vayunmathur.pdf.platform.SafePdfDocument
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
    androidx.activity.compose.BackHandler { onBack() }
    val doc = remember { ComposePdfDocument.create() }
    val docMutex = remember { Mutex() }
    DisposableEffect(doc) { onDispose { doc.close() } }

    // Stable per-page keys so drag-reorder animates; order mirrors native pages.
    val pageKeys = remember { mutableStateListOf<Long>() }
    var nextKey by remember { mutableIntStateOf(0) }

    val pdfPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) scope.launch {
            // Same descriptor path as the viewer open: acquire and mmap off the
            // main thread so spooling / provider IO never stalls the UI thread.
            val acquired = withContext(Dispatchers.IO) {
                SafePdfDocument.acquireDocumentFd(context, uri)
            } ?: return@launch
            val added = acquired.use {
                docMutex.withLock { doc.appendPdfFd(it.pfd) }
            }
            repeat(added) { pageKeys.add(nextKey++.toLong()) }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) scope.launch {
            val jpeg = withContext(Dispatchers.IO) { readAsJpegPage(context, uri) } ?: return@launch
            val ok = docMutex.withLock { doc.appendImage(jpeg.bytes, jpeg.width, jpeg.height) }
            if (ok > 0) pageKeys.add(nextKey++.toLong())
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { outUri ->
        if (outUri != null) scope.launch {
            val bytes = docMutex.withLock { doc.save() }
            val ok = bytes != null && withContext(Dispatchers.IO) {
                runCatching {
                    val stream = runCatching { context.contentResolver.openOutputStream(outUri, "wt") }.getOrNull()
                        ?: context.contentResolver.openOutputStream(outUri)
                        ?: return@runCatching false
                    stream.use { it.write(bytes) }
                    true
                }.getOrDefault(false)
            }
            messenger.show(if (ok) pdfSavedMsg else pdfSaveErrorMsg)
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

private class JpegPage(val bytes: ByteArray, val width: Int, val height: Int)

/** Decode [uri] and re-encode as JPEG for an image page; null on failure. */
private fun readAsJpegPage(context: android.content.Context, uri: Uri): JpegPage? = runCatching {
    val bmp = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it)
    } ?: return null
    try {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        JpegPage(out.toByteArray(), bmp.width, bmp.height)
    } finally {
        bmp.recycle()
    }
}.getOrNull()
