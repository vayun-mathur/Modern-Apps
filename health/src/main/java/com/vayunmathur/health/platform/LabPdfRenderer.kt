package com.vayunmathur.health.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.vayunmathur.library.log.Log
import java.io.File

/**
 * Health-local PDF page rendering for OpenAssistant extraction.
 *
 * The repo's Rust PDF engine lives inside the :pdf app module, which no
 * other app may depend on, so this uses the platform [PdfRenderer] (no new
 * dependency). Pages are rendered once to cache PNGs at a width the vision
 * tower accepts; the tower itself downsamples/walks budgets provider-side.
 */
object LabPdfRenderer {
    private const val TAG = "LabPdfRenderer"
    const val MAX_PAGES = 50

    // The vision tower decodes at most a 1024 px side (MamlChatEngine's
    // MAX_IMAGE_SIDE provider-side), so rendering wider only bought a
    // larger PNG decode/encode on both sides of the IPC.
    private const val TARGET_WIDTH = 1024

    data class Rendered(
        val pageCount: Int,
        val images: List<File>,
        val failedPages: List<Int>,
        /** Pages past [MAX_PAGES]: not rendered, reported honestly as capped, never as render failures. */
        val cappedPages: List<Int> = emptyList(),
    )

    @Suppress("TooGenericExceptionCaught")
    fun render(context: Context, pdf: File): Rendered {
        val outDir = File(context.cacheDir, "lab_import_pages").apply { mkdirs() }
        outDir.listFiles()?.forEach { it.delete() }
        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            descriptor = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(descriptor)
            val count = renderer.pageCount
            val images = mutableListOf<File>()
            val failed = mutableListOf<Int>()
            for (index in 0 until minOf(count, MAX_PAGES)) {
                try {
                    renderer.openPage(index).use { page ->
                        val longest = maxOf(page.width, page.height).coerceAtLeast(1)
                        val scale = TARGET_WIDTH.toFloat() / longest
                        val bitmap = Bitmap.createBitmap(
                            (page.width * scale).toInt().coerceAtLeast(1),
                            (page.height * scale).toInt().coerceAtLeast(1),
                            Bitmap.Config.ARGB_8888,
                        )
                        try {
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val file = File(outDir, "page-${index + 1}.png")
                            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            images.add(file)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                } catch (e: Exception) {
                    Log.error(TAG, "Page ${index + 1} render failed", e)
                    failed.add(index + 1)
                }
            }
            val capped = if (count > MAX_PAGES) (MAX_PAGES + 1..count).toList() else emptyList()
            return Rendered(count, images, failed, capped)
        } finally {
            runCatching { renderer?.close() }
            runCatching { descriptor?.close() }
        }
    }
}
