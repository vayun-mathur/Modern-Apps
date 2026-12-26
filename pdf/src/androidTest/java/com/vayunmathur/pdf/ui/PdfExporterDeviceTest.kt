package com.vayunmathur.pdf.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.geometry.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vayunmathur.pdf.data.CapturedImage
import com.vayunmathur.pdf.data.Quadrilateral
import com.vayunmathur.pdf.platform.ScanFilter
import com.vayunmathur.pdf.platform.savePdfToUri
import com.vayunmathur.pdf.platform.warpQuadToBitmap
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * On-device exporter tests: the JVM/Robolectric PdfDocument cannot write a real
 * PDF stream and its ImageDecoder is unimplemented, so [savePdfToUri]'s page
 * rendering, scan filters and perspective warp are only honestly exercisable
 * here on the emulator.
 */
@RunWith(AndroidJUnit4::class)
class PdfExporterDeviceTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun pngFile(
        name: String,
        w: Int = 60,
        h: Int = 80,
    ): File {
        val f = File(ctx.cacheDir, name)
        f.outputStream().use {
            Bitmap
                .createBitmap(w, h, Bitmap.Config.ARGB_8888)
                .apply {
                    eraseColor(Color.WHITE)
                    val canvas = android.graphics.Canvas(this)
                    val paint = android.graphics.Paint().apply { color = Color.BLACK }
                    canvas.drawRect(10f, 10f, 30f, 40f, paint)
                }.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        return f
    }

    @Test
    fun savePdfToUriWritesRealPdfForEachFilter() {
        runBlocking {
            val src = pngFile("page.png")
            for (filter in ScanFilter.entries) {
                val out = File(ctx.cacheDir, "out-$filter.pdf")
                val ok = savePdfToUri(ctx, listOf(CapturedImage(Uri.fromFile(src))), Uri.fromFile(out), filter)
                assertTrue("save with filter $filter should succeed", ok)
                assertTrue("out $filter should be non-empty", out.length() > 100)
                // Real PDF header
                assertEquals("%PDF", out.inputStream().use { String(it.readNBytes(4)) })
            }
        }
    }

    @Test
    fun savePdfToUriWithCropAndQuad() {
        runBlocking {
            val src = pngFile("page2.png", 100, 100)
            val out = File(ctx.cacheDir, "out-crop.pdf")
            val cropped = CapturedImage(Uri.fromFile(src), cropRect = Rect(0.1f, 0.1f, 0.9f, 0.9f))
            assertTrue(savePdfToUri(ctx, listOf(cropped), Uri.fromFile(out)))
            val quad = CapturedImage(Uri.fromFile(src), quadrilateral = Quadrilateral.default())
            val out2 = File(ctx.cacheDir, "out-quad.pdf")
            assertTrue(savePdfToUri(ctx, listOf(quad, cropped), Uri.fromFile(out2), ScanFilter.CONTRAST))
            assertTrue(out2.length() > 100)
        }
    }

    @Test
    fun savePdfToUriBadSourceFailsCleanly() {
        runBlocking {
            val out = File(ctx.cacheDir, "out-bad.pdf")
            val bad = savePdfToUri(ctx, listOf(CapturedImage(Uri.parse("content://missing/1"))), Uri.fromFile(out))
            assertFalse("no decodable pages must fail cleanly", bad)
            // OCR variant also degrades cleanly on this host
            savePdfToUri(
                ctx,
                listOf(CapturedImage(Uri.fromFile(pngFile("page3.png")))),
                Uri.fromFile(File(ctx.cacheDir, "out-ocr.pdf")),
                ScanFilter.NONE,
                addOcr = true,
            )
        }
    }

    /**
     * Colour round-trip: known patches -> capture save -> reopen through
     * the app's own viewer -> rendered pixels. This is the regression test
     * for the captured-PDF colour shift: Skia writes captured pages as
     * FlateDecode raw rasters, which the Rust renderer returns as wire
     * format 2 (ARGB words); the old consumer fed those words to
     * `Bitmap.copyPixelsFromBuffer`, whose on-device ARGB_8888 byte order
     * is R,G,B,A, swapping every red patch to blue. Robolectric decodes
     * that call the other way round, so only a device test can pin this.
     */
    @Test
    fun capturedPdfReopensWithFaithfulColours() {
        runBlocking {
            val patches =
                intArrayOf(
                    Color.rgb(255, 0, 0),
                    Color.rgb(0, 255, 0),
                    Color.rgb(0, 0, 255),
                    Color.rgb(255, 128, 0),
                    Color.rgb(0, 128, 192),
                    Color.rgb(128, 128, 128),
                    Color.rgb(232, 180, 150),
                    Color.rgb(32, 48, 64),
                )
            val srcBmp = Bitmap.createBitmap(320, 40, Bitmap.Config.ARGB_8888)
            val srcCanvas = android.graphics.Canvas(srcBmp)
            patches.forEachIndexed { i, c ->
                srcCanvas.drawRect(
                    i * 40f,
                    0f,
                    (i + 1) * 40f,
                    40f,
                    android.graphics.Paint().apply { color = c },
                )
            }
            // PNG is lossless, so its round-trip must be tight; JPEG (the
            // camera-capture source) gets the wider band its encode earns.
            val cases =
                listOf(
                    Triple("png", Bitmap.CompressFormat.PNG, 4),
                    Triple("jpg", Bitmap.CompressFormat.JPEG, 12),
                )
            for ((name, format, tolerance) in cases) {
                val src = File(ctx.cacheDir, "colour-$name.${if (name == "jpg") "jpg" else "png"}")
                src.outputStream().use { srcBmp.compress(format, 95, it) }
                val out = File(ctx.cacheDir, "colour-$name.pdf")
                assertTrue(
                    "save $name",
                    savePdfToUri(ctx, listOf(CapturedImage(Uri.fromFile(src))), Uri.fromFile(out)),
                )
                val doc =
                    com.vayunmathur.pdf.platform.SafePdfDocument
                        .open(ctx, Uri.fromFile(out))
                assertTrue("reopen $name", doc != null)
                val page = doc!!.renderPage(0)
                val bmp =
                    page
                        ?.primitives
                        ?.filterIsInstance<com.vayunmathur.pdf.platform.PdfPrimitive.Image>()
                        ?.firstOrNull()
                        ?.bitmap
                assertTrue("rendered image $name", bmp != null)
                patches.forEachIndexed { i, want ->
                    val x = ((i + 0.5) * bmp!!.width / patches.size).toInt()
                    val got = bmp.getPixel(x, bmp.height / 2)
                    for ((chan, w, g) in listOf(
                        Triple("R", Color.red(want), Color.red(got)),
                        Triple("G", Color.green(want), Color.green(got)),
                        Triple("B", Color.blue(want), Color.blue(got)),
                    )) {
                        assertTrue(
                            "$name patch $i channel $chan: want $w, got $g " +
                                "(an R/B swap renders patch 0 blue and patch 2 red)",
                            kotlin.math.abs(w - g) <= tolerance,
                        )
                    }
                }
                doc.close()
            }
        }
    }

    @Test
    fun warpQuadOnDevice() {
        val src = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val out = warpQuadToBitmap(src, Quadrilateral.default(), 20, 10)
        assertEquals(20, out.width)
        assertEquals(10, out.height)
        assertEquals(Color.BLUE, out.getPixel(5, 5))
        // Degenerate quad falls back to a bounding-box crop without crashing
        val flat =
            Quadrilateral(
                androidx.compose.ui.geometry
                    .Offset(0.5f, 0.5f),
                androidx.compose.ui.geometry
                    .Offset(0.5f, 0.5f),
                androidx.compose.ui.geometry
                    .Offset(0.5f, 0.5f),
                androidx.compose.ui.geometry
                    .Offset(0.5f, 0.5f),
            )
        val fallback = warpQuadToBitmap(src, flat, 10, 10)
        assertTrue(fallback.width >= 1 && fallback.height >= 1)
    }
}
