package com.vayunmathur.camera.platform

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.aztec.AztecWriter
import com.google.zxing.common.BitMatrix
import com.google.zxing.oned.Code128Writer
import com.google.zxing.oned.EAN13Writer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import com.vayunmathur.camera.domain.FrameCrop
import com.vayunmathur.camera.domain.LumaImage
import com.vayunmathur.camera.domain.PlaneView
import com.vayunmathur.camera.platform.camera2.AnalysisFrame
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [QrBarcodeScanner] through the Camera2 frame seam:
 * - Decodes 2D formats (QR, Aztec, DataMatrix, PDF417),
 * - Rejects 1D linear barcodes (Code-128, EAN-13),
 * - Decodes stylized QR codes (circular dots, circular finder eyes, center
 *   logos, low-contrast gradients/shadows, and inverted dark-mode codes).
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class QrBarcodeScannerTest {
    private class FakeFrame(
        val w: Int,
        val h: Int,
        val yBytes: ByteArray,
        override val rotationDegrees: Int = 0,
        override val cropRect: FrameCrop = FrameCrop.fullFrame(w, h),
        rowStride: Int = w,
    ) : AnalysisFrame {
        override val width get() = w
        override val height get() = h
        override val timestampNs: Long = 42L
        override val yPlane = PlaneView(ByteBuffer.wrap(yBytes), rowStride, 1, w, h)
        override val planes: List<PlaneView> =
            listOf(
                yPlane,
                PlaneView(
                    ByteBuffer.wrap(ByteArray((w + 1) / 2 * ((h + 1) / 2)) { 128.toByte() }),
                    (w + 1) / 2,
                    1,
                    (w + 1) / 2,
                    (h + 1) / 2,
                ),
                PlaneView(
                    ByteBuffer.wrap(ByteArray((w + 1) / 2 * ((h + 1) / 2)) { 128.toByte() }),
                    (w + 1) / 2,
                    1,
                    (w + 1) / 2,
                    (h + 1) / 2,
                ),
            )

        override fun close() {}
    }

    private data class Hit(
        val text: String,
        val format: BarcodeFormat,
    )

    private fun scanner(into: MutableList<Hit>): QrBarcodeScanner =
        QrBarcodeScanner(decodeExecutor = Executor { it.run() }) { text, format ->
            into.add(Hit(text, format))
        }.apply { lastDecodeAtMs = -10_000L }

    /** Renders [matrix] centred on a white canvas, black modules at 0. */
    private fun renderToLuma(
        matrix: BitMatrix,
        canvasW: Int,
        canvasH: Int,
    ): ByteArray {
        val out = ByteArray(canvasW * canvasH) { 0xFF.toByte() }
        val ox = (canvasW - matrix.width) / 2
        val oy = (canvasH - matrix.height) / 2
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix.get(x, y)) out[(oy + y) * canvasW + (ox + x)] = 0
            }
        }
        return out
    }

    /**
     * Renders a fancy stylized QR directly from ZXing's module matrix with
     * configurable circular dots, circular finder eyes, center logo cutout,
     * low-contrast / illumination gradient, and dark-mode inversion.
     */
    private fun renderStylizedQr(
        payload: String,
        ecLevel: ErrorCorrectionLevel = ErrorCorrectionLevel.M,
        cellPx: Int = 10,
        dotRadiusRatio: Double = 0.42,
        circularFinders: Boolean = false,
        logoRadiusModules: Double = 0.0,
        fgLuma: Int = 15,
        bgLuma: Int = 245,
        gradientShift: Int = 0,
    ): Pair<Int, ByteArray> {
        val qr = Encoder.encode(payload, ecLevel, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))
        val m = qr.matrix
        val dim = m.width
        val quiet = 4
        val size = (dim + quiet * 2) * cellPx
        val out = ByteArray(size * size)
        for (y in 0 until size) {
            val g = if (gradientShift != 0) (gradientShift * xRatio(y, size)) else 0
            for (x in 0 until size) {
                val gx = if (gradientShift != 0) (gradientShift * xRatio(x, size)) else 0
                val bg = (bgLuma + (g + gx) / 2).coerceIn(0, 255)
                out[y * size + x] = bg.toByte()
            }
        }

        fun isFinderCell(
            col: Int,
            row: Int,
        ): Boolean = (col < 7 && row < 7) || (col >= dim - 7 && row < 7) || (col < 7 && row >= dim - 7)

        val dotR = cellPx * dotRadiusRatio
        val centerMod = dim / 2.0
        for (row in 0 until dim) {
            for (col in 0 until dim) {
                if (logoRadiusModules > 0.0 &&
                    hypot(col + 0.5 - centerMod, row + 0.5 - centerMod) < logoRadiusModules
                ) {
                    continue
                }
                if (circularFinders && isFinderCell(col, row)) continue
                if (m.get(col, row).toInt() != 1) continue
                val cx = (quiet + col + 0.5) * cellPx
                val cy = (quiet + row + 0.5) * cellPx
                val y0 = ((quiet + row) * cellPx).coerceAtLeast(0)
                val y1 = ((quiet + row + 1) * cellPx).coerceAtMost(size)
                val x0 = ((quiet + col) * cellPx).coerceAtLeast(0)
                val x1 = ((quiet + col + 1) * cellPx).coerceAtMost(size)
                for (y in y0 until y1) {
                    for (x in x0 until x1) {
                        if (hypot(x + 0.5 - cx, y + 0.5 - cy) <= dotR) {
                            val gx =
                                if (gradientShift !=
                                    0
                                ) {
                                    (gradientShift * (xRatio(x, size) + xRatio(y, size)) / 2)
                                } else {
                                    0
                                }
                            out[y * size + x] = (fgLuma + gx).coerceIn(0, 255).toByte()
                        }
                    }
                }
            }
        }

        if (circularFinders) {
            val origins = listOf(0 to 0, (dim - 7) to 0, 0 to (dim - 7))
            for ((fx, fy) in origins) {
                val cx = (quiet + fx + 3.5) * cellPx
                val cy = (quiet + fy + 3.5) * cellPx
                val outerR = 3.5 * cellPx
                val midOuterR = 2.45 * cellPx
                val innerR = 1.45 * cellPx
                val y0 = ((quiet + fy) * cellPx).coerceAtLeast(0)
                val y1 = ((quiet + fy + 7) * cellPx).coerceAtMost(size)
                val x0 = ((quiet + fx) * cellPx).coerceAtLeast(0)
                val x1 = ((quiet + fx + 7) * cellPx).coerceAtMost(size)
                for (y in y0 until y1) {
                    for (x in x0 until x1) {
                        val d = hypot(x + 0.5 - cx, y + 0.5 - cy)
                        val dark = (d <= outerR && d >= midOuterR) || d <= innerR
                        if (dark) {
                            val gx =
                                if (gradientShift !=
                                    0
                                ) {
                                    (gradientShift * (xRatio(x, size) + xRatio(y, size)) / 2)
                                } else {
                                    0
                                }
                            out[y * size + x] = (fgLuma + gx).coerceIn(0, 255).toByte()
                        }
                    }
                }
            }
        }

        return size to out
    }

    private fun xRatio(
        v: Int,
        max: Int,
    ): Int = ((v.toDouble() / max - 0.5) * 100.0).toInt()

    private fun transpose(
        bytes: ByteArray,
        w: Int,
        h: Int,
    ): ByteArray {
        val out = ByteArray(bytes.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                out[x * h + (h - 1 - y)] = bytes[y * w + x]
            }
        }
        return out
    }

    @Test
    fun decodesSyntheticQrWithFormat() {
        val matrix = QRCodeWriter().encode("https://example.com/qr-scan", BarcodeFormat.QR_CODE, 240, 240)
        val hits = mutableListOf<Hit>()
        scanner(hits).onAnalysisFrame(FakeFrame(280, 280, renderToLuma(matrix, 280, 280)))
        assertEquals(listOf(Hit("https://example.com/qr-scan", BarcodeFormat.QR_CODE)), hits)
    }

    @Test
    fun decodesSyntheticAztec2dCode() {
        val matrix = AztecWriter().encode("AZTEC-2D-OK", BarcodeFormat.AZTEC, 220, 220)
        val hits = mutableListOf<Hit>()
        scanner(hits).onAnalysisFrame(FakeFrame(260, 260, renderToLuma(matrix, 260, 260)))
        assertEquals(listOf(Hit("AZTEC-2D-OK", BarcodeFormat.AZTEC)), hits)
    }

    @Test
    fun rejects1dLinearBarcodes() {
        val code128 = Code128Writer().encode("SCAN-12345", BarcodeFormat.CODE_128, 360, 90)
        val upright = renderToLuma(code128, 440, 170)
        val hits = mutableListOf<Hit>()
        scanner(hits).onAnalysisFrame(FakeFrame(440, 170, upright))
        scanner(hits).onAnalysisFrame(FakeFrame(170, 440, transpose(upright, 440, 170), rotationDegrees = 90))
        val ean13 = EAN13Writer().encode("5901234123457", BarcodeFormat.EAN_13, 300, 100)
        scanner(hits).onAnalysisFrame(FakeFrame(360, 160, renderToLuma(ean13, 360, 160)))
        assertTrue(hits.isEmpty(), "Expected 1D barcodes to be ignored, got $hits")
    }

    @Test
    fun decodesStylizedCircularDotQr() {
        val (size, luma) =
            renderStylizedQr(
                payload = "https://example.com/dots-qr",
                cellPx = 10,
                dotRadiusRatio = 0.40,
                circularFinders = false,
            )
        val hits = mutableListOf<Hit>()
        scanner(hits).onAnalysisFrame(FakeFrame(size, size, luma))
        assertEquals(listOf(Hit("https://example.com/dots-qr", BarcodeFormat.QR_CODE)), hits)
    }

    @Test
    fun decodesStylizedCircularFinderAndDotQr() {
        val (size, luma) =
            renderStylizedQr(
                payload = "https://example.com/fancy-circles",
                cellPx = 10,
                dotRadiusRatio = 0.41,
                circularFinders = true,
            )
        val hits = mutableListOf<Hit>()
        scanner(hits).onAnalysisFrame(FakeFrame(size, size, luma))
        assertEquals(listOf(Hit("https://example.com/fancy-circles", BarcodeFormat.QR_CODE)), hits)
    }

    @Test
    fun decodesStylizedCenterLogoQr() {
        val (size, luma) =
            renderStylizedQr(
                payload = "https://example.com/logo-qr",
                ecLevel = ErrorCorrectionLevel.H,
                cellPx = 10,
                dotRadiusRatio = 0.43,
                circularFinders = true,
                logoRadiusModules = 3.2,
            )
        val hits = mutableListOf<Hit>()
        scanner(hits).onAnalysisFrame(FakeFrame(size, size, luma))
        assertEquals(listOf(Hit("https://example.com/logo-qr", BarcodeFormat.QR_CODE)), hits)
    }

    @Test
    fun decodesLowContrastGradientStylizedQr() {
        // Pastel / low-contrast stylized QR (~30 luma separation + shadow gradient)
        val (size, luma) =
            renderStylizedQr(
                payload = "https://example.com/pastel-gradient",
                cellPx = 10,
                dotRadiusRatio = 0.43,
                circularFinders = true,
                fgLuma = 135,
                bgLuma = 175,
                gradientShift = 1,
            )
        val hits = mutableListOf<Hit>()
        scanner(hits).onAnalysisFrame(FakeFrame(size, size, luma))
        assertEquals(listOf(Hit("https://example.com/pastel-gradient", BarcodeFormat.QR_CODE)), hits)
    }

    @Test
    fun decodesInvertedDarkModeStylizedQr() {
        val (size, luma) =
            renderStylizedQr(
                payload = "https://example.com/dark-mode-qr",
                cellPx = 10,
                dotRadiusRatio = 0.42,
                circularFinders = true,
                fgLuma = 230,
                bgLuma = 20,
            )
        val hits = mutableListOf<Hit>()
        scanner(hits).onAnalysisFrame(FakeFrame(size, size, luma))
        assertEquals(listOf(Hit("https://example.com/dark-mode-qr", BarcodeFormat.QR_CODE)), hits)
    }

    @Test
    fun decodesQrInsideCropRect() {
        val matrix = QRCodeWriter().encode("WIFI:T:WPA;S:HomeNet;P:s3cret;;", BarcodeFormat.QR_CODE, 200, 200)
        val luma = renderToLuma(matrix, 320, 320)
        val hits = mutableListOf<Hit>()
        scanner(hits).onAnalysisFrame(
            FakeFrame(320, 320, luma, cropRect = FrameCrop(60, 60, 260, 260)),
        )
        assertEquals(1, hits.size)
        assertTrue(hits[0].text.startsWith("WIFI:"))
        assertEquals(BarcodeFormat.QR_CODE, hits[0].format)
    }

    @Test
    fun blankFrameDecodesNothing() {
        val hits = mutableListOf<Hit>()
        scanner(hits).onAnalysisFrame(FakeFrame(160, 120, ByteArray(160 * 120) { 0xFF.toByte() }))
        assertTrue(hits.isEmpty())
    }

    @Test
    fun cadenceDropsImmediateSecondFrame() {
        val matrix = QRCodeWriter().encode("https://example.com/cadence", BarcodeFormat.QR_CODE, 240, 240)
        val luma = renderToLuma(matrix, 280, 280)
        val hits = mutableListOf<Hit>()
        val scanner = scanner(hits)
        scanner.onAnalysisFrame(FakeFrame(280, 280, luma))
        scanner.onAnalysisFrame(FakeFrame(280, 280, luma))
        assertEquals(1, hits.size)
    }

    @Test
    fun stridedDirectBufferPlaneDecodesViaPackedCopy() {
        val matrix = QRCodeWriter().encode("https://example.com/strided", BarcodeFormat.QR_CODE, 240, 240)
        val tight = renderToLuma(matrix, 280, 280)
        val paddedStride = 280 + 16
        val padded = ByteArray(paddedStride * 280) { 0xFF.toByte() }
        for (row in 0 until 280) System.arraycopy(tight, row * 280, padded, row * paddedStride, 280)
        val direct = ByteBuffer.allocateDirect(padded.size).apply { put(padded) }
        val frame =
            object : AnalysisFrame {
                override val width = 280
                override val height = 280
                override val timestampNs = 42L
                override val rotationDegrees = 0
                override val cropRect = FrameCrop.fullFrame(280, 280)
                override val yPlane = PlaneView(direct, paddedStride, 1, 280, 280)
                override val planes = listOf(yPlane)

                override fun close() {}
            }
        val hits = mutableListOf<Hit>()
        scanner(hits).onAnalysisFrame(frame)
        assertEquals(listOf(Hit("https://example.com/strided", BarcodeFormat.QR_CODE)), hits)
    }

    @Test
    fun cooldownStampsAfterDecodeFinishesNotBefore() {
        val matrix = QRCodeWriter().encode("https://example.com/post-stamp", BarcodeFormat.QR_CODE, 240, 240)
        val luma = renderToLuma(matrix, 280, 280)
        var nowMs = 1_000L
        val hits = mutableListOf<Hit>()
        val scanner =
            QrBarcodeScanner(
                decodeExecutor = Executor { task ->
                    // Simulate a 400 ms heavy decode finishing at t = 1_400 ms.
                    nowMs += 400L
                    task.run()
                },
                clockMs = { nowMs },
            ) { text, format -> hits.add(Hit(text, format)) }.apply { lastDecodeAtMs = 0L }

        scanner.onAnalysisFrame(FakeFrame(280, 280, luma))
        assertEquals(1, hits.size)
        assertEquals(1_400L, scanner.lastDecodeAtMs)

        // 100 ms after completion (< QR_SCAN_INTERVAL_MS): must skip even though > 250 ms since start.
        nowMs = 1_500L
        scanner.onAnalysisFrame(FakeFrame(280, 280, luma))
        assertEquals(1, hits.size)

        // Once QR_SCAN_INTERVAL_MS has elapsed after completion, decode runs again.
        nowMs = 1_400L + QR_SCAN_INTERVAL_MS
        scanner.onAnalysisFrame(FakeFrame(280, 280, luma))
        assertEquals(2, hits.size)
    }

    @Test
    fun downscaleForStylizedShrinksCenterCropAndLargeFrames() {
        // 65% center crop of 1280x960 is 832x624 -> must downscale to 416x312.
        val centerCrop = downscaleForStylized(LumaImage(ByteArray(832 * 624), 832, 624))
        assertEquals(416, centerCrop.width)
        assertEquals(312, centerCrop.height)

        // Full 1280x960 analysis frame -> 640x480.
        val full = downscaleForStylized(LumaImage(ByteArray(1280 * 960), 1280, 960))
        assertEquals(640, full.width)
        assertEquals(480, full.height)

        // Small synthetic stylized frame stays untouched.
        val small = downscaleForStylized(LumaImage(ByteArray(360 * 360), 360, 360))
        assertEquals(360, small.width)
        assertEquals(360, small.height)
    }

    @Test
    fun asyncExecutorReturnsImmediatelyAndSkipsFramesWhileInFlight() {
        val m1 = QRCodeWriter().encode("https://example.com/async-1", BarcodeFormat.QR_CODE, 240, 240)
        val m2 = QRCodeWriter().encode("https://example.com/async-2", BarcodeFormat.QR_CODE, 240, 240)
        val f1 = FakeFrame(280, 280, renderToLuma(m1, 280, 280))
        val f2 = FakeFrame(280, 280, renderToLuma(m2, 280, 280))

        val worker = Executors.newSingleThreadExecutor()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val done = CountDownLatch(1)
        val hits = mutableListOf<Hit>()
        val submitted = mutableListOf<Int>()
        try {
            val scanner =
                QrBarcodeScanner(
                    decodeExecutor = Executor { task ->
                        submitted.add(1)
                        worker.execute {
                            entered.countDown()
                            release.await(5, TimeUnit.SECONDS)
                            try {
                                task.run()
                            } finally {
                                done.countDown()
                            }
                        }
                    },
                    clockMs = { 10_000L },
                ) { text, format -> hits.add(Hit(text, format)) }.apply { lastDecodeAtMs = 0L }

            // Frame 1 offloads and returns without blocking.
            scanner.onAnalysisFrame(f1)
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertTrue(hits.isEmpty(), "Decode must run off the caller thread")

            // Frame 2 arrives while frame 1 is still in flight -> dropped immediately.
            scanner.onAnalysisFrame(f2)
            assertEquals(1, submitted.size, "Concurrent frame must be skipped while decode is in flight")

            release.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(Hit("https://example.com/async-1", BarcodeFormat.QR_CODE)), hits)
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
    }
}
