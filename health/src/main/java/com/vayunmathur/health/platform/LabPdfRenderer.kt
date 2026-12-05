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
    private const val TARGET_WIDTH = 1240

    data class Rendered(val pageCount: Int, val images: List<File>, val failedPages: List<Int>)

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
                        val scale = TARGET_WIDTH.toFloat() / page.width.coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(
                            TARGET_WIDTH,
                            (page.height * scale).toInt().coerceAtLeast(1),
                            Bitmap.Config.ARGB_8888,
                        )
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val file = File(outDir, "page-${index + 1}.png")
                        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        bitmap.recycle()
                        images.add(file)
                    }
                } catch (e: Exception) {
                    Log.error(TAG, "Page ${index + 1} render failed", e)
                    failed.add(index + 1)
                }
            }
            if (count > MAX_PAGES) {
                for (p in MAX_PAGES + 1..count) failed.add(p)
            }
            return Rendered(count, images, failed)
        } finally {
            runCatching { renderer?.close() }
            runCatching { descriptor?.close() }
        }
    }
}
