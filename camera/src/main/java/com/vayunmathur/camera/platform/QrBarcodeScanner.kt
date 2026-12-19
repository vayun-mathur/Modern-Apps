package com.vayunmathur.camera.platform

import android.os.SystemClock
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.Result
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.vayunmathur.camera.domain.FrameCrop
import com.vayunmathur.camera.domain.LumaImage
import com.vayunmathur.camera.domain.StylizedQrDetector
import com.vayunmathur.camera.domain.StylizedQrPreprocess
import com.vayunmathur.camera.platform.camera2.AnalysisFrame
import com.vayunmathur.library.log.Log
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Minimum gap between decode attempts (ms), measured after the previous decode
 * completes. Keeps the background decoder idle between scans while still
 * resolving held standard and stylized 2D codes quickly.
 */
internal const val QR_SCAN_INTERVAL_MS = 250L

/**
 * Slightly wider gap between QR scans while the watch remote viewfinder is
 * actively streaming, reducing CPU/thermal contention during live preview.
 */
internal const val QR_SCAN_INTERVAL_WEAR_PREVIEW_MS = 600L

/**
 * Maximum side length (px) fed into the multi-stage stylized QR pipeline.
 * Caps both full analysis frames (1280x960 -> 640x480) and the 65% center
 * crop (832x624 -> 416x312) so Stage 5a never runs at >500K pixels.
 */
internal const val STYLIZED_MAX_SIDE_PX = 640

/** Downscales oversized frames by 2x until the long side fits [STYLIZED_MAX_SIDE_PX]. */
internal fun downscaleForStylized(img: LumaImage): LumaImage {
    var work = img
    while (maxOf(work.width, work.height) > STYLIZED_MAX_SIDE_PX &&
        minOf(work.width, work.height) >= 240
    ) {
        work = StylizedQrPreprocess.downscale2x(work.bytes, work.width, work.height)
    }
    return work
}

/**
 * 2D-only symbologies decoded live in PHOTO mode. All 1D linear barcodes
 * (EAN/UPC/Code-128/Code-39/ITF/Codabar) are intentionally excluded so
 * horizontal edges and retail barcodes never trigger spurious detections.
 */
internal val QR_BARCODE_FORMATS: List<BarcodeFormat> =
    listOf(
        BarcodeFormat.QR_CODE,
        BarcodeFormat.AZTEC,
        BarcodeFormat.DATA_MATRIX,
        BarcodeFormat.PDF_417,
    )

/**
 * 2D QR / Aztec / DataMatrix / PDF417 scanner running inside PHOTO mode, fed
 * from the Camera2 analysis stream ([AnalysisFrame]).
 *
 * Multi-stage decode pipeline (fastest first, bails out on first hit):
 * 1. Direct/packed luma -> ZXing 2D-only [HybridBinarizer] (standard codes, <2 ms).
 * 2. Local adaptive integral binarizer (normal + inverted) -> ZXing 2D-only
 *    (pastel, gradient, shadowed, and dark-mode codes).
 * 3. Dot-bridging morphological close + soft smooth + contrast stretch -> ZXing
 *    2D-only (circular-dot, diamond, rounded, and liquid stylized QR codes).
 * 4. Shape-invariant concentric-blob [StylizedQrDetector] on adaptive &
 *    dot-bridged bitmaps (normal + inverted), feeding ZXing's ISO 18004
 *    Reed-Solomon decoder (circular/squircle finder eyes & center-logo codes).
 * 5. Focused 65% center-crop rescue for small/distant stylized codes, plus
 *    quarter-turn transpose for PDF417 when rotated.
 *
 * Threading: [onAnalysisFrame] copies the tight Y plane (~1 ms) on the Camera2
 * analysis executor and returns immediately while [decodeExecutor] decodes
 * asynchronously. Incoming frames are skipped while a decode is in flight, and
 * [lastDecodeAtMs] is stamped after decode finishes so heavy stylized scans
 * never run back-to-back with zero gap.
 */
class QrBarcodeScanner(
    private val decodeExecutor: Executor = DEFAULT_EXECUTOR,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    private val scanIntervalMs: () -> Long = { QR_SCAN_INTERVAL_MS },
    private val onDetected: (text: String, format: BarcodeFormat) -> Unit,
) {
    private val reader =
        MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to QR_BARCODE_FORMATS,
                    DecodeHintType.TRY_HARDER to true,
                    DecodeHintType.ALSO_INVERTED to true,
                ),
            )
        }

    /** Timestamp of the last completed decode attempt; internal so tests can rewind cadence. */
    @Volatile
    internal var lastDecodeAtMs = 0L

    private val decodeInFlight = AtomicBoolean(false)

    /** Camera2 analysis-frame entry. Copies Y plane quickly and offloads decode. */
    fun onAnalysisFrame(frame: AnalysisFrame) {
        val nowMs = clockMs()
        if (nowMs - lastDecodeAtMs < scanIntervalMs()) return
        if (!decodeInFlight.compareAndSet(false, true)) return
        val packed =
            try {
                copyYPlaneTight(frame.yPlane, frame.width, frame.height)
            } catch (e: RuntimeException) {
                decodeInFlight.set(false)
                throw e
            }
        if (packed == null) {
            decodeInFlight.set(false)
            return
        }
        val width = frame.width
        val height = frame.height
        val cropRect = frame.cropRect
        val rotationDegrees = frame.rotationDegrees
        try {
            decodeExecutor.execute {
                var result: Result? = null
                try {
                    result = decodePackedFrame(packed, width, height, cropRect, rotationDegrees)
                } finally {
                    // Stamp cooldown AFTER decode completes so slow scans never run
                    // 100% back-to-back without yielding.
                    lastDecodeAtMs = clockMs()
                    decodeInFlight.set(false)
                }
                if (result != null) {
                    try {
                        onDetected(result.text, result.barcodeFormat)
                    } catch (e: IllegalStateException) {
                        Log.error("QrBarcodeScanner", "onDetected threw", e)
                    } catch (e: IllegalArgumentException) {
                        Log.error("QrBarcodeScanner", "onDetected threw", e)
                    }
                }
            }
        } catch (e: RejectedExecutionException) {
            decodeInFlight.set(false)
            Log.error("QrBarcodeScanner", "decode executor rejected frame", e)
        }
    }

    /** Synchronous decode seam over an [AnalysisFrame] for unit tests. */
    internal fun decodeFrameSync(frame: AnalysisFrame): Result? {
        val packed = copyYPlaneTight(frame.yPlane, frame.width, frame.height) ?: return null
        return decodePackedFrame(packed, frame.width, frame.height, frame.cropRect, frame.rotationDegrees)
    }

    private fun decodePackedFrame(
        packed: ByteArray,
        frameWidth: Int,
        frameHeight: Int,
        cropRect: FrameCrop,
        rotationDegrees: Int,
    ): Result? {
        val crop = cropPacked(packed, frameWidth, frameHeight, cropRect) ?: return null

        // Stage 1: packed crop fast path (standard 2D codes)
        decodeZxingLuma(crop.bytes, crop.width, crop.height)?.let { return it }

        // Stages 2-4: stylized 2D QR pipeline (adaptive, dot-bridged, concentric-blob finder)
        decodeStylized(crop)?.let { return it }

        // Stage 5a: centered 65% crop rescue for small/distant stylized QR codes
        if (crop.width >= 320 && crop.height >= 320) {
            val center = StylizedQrPreprocess.cropCenter(crop.bytes, crop.width, crop.height)
            decodeZxingLuma(center.bytes, center.width, center.height)?.let { return it }
            decodeStylized(center)?.let { return it }
        }

        // Stage 5b: quarter-turn transpose for orientation-sensitive PDF417
        val quarterTurn = rotationDegrees == 90 || rotationDegrees == 270
        if (quarterTurn) {
            val transposed = transpose(crop.bytes, crop.width, crop.height)
            decodeZxingLuma(transposed, crop.height, crop.width)?.let { return it }
        }
        return null
    }

    private fun decodeStylized(img: LumaImage): Result? {
        // Downscale oversized frames (including 832x624 center crops) so stylized stages stay fast
        val work = downscaleForStylized(img)
        val stretched = StylizedQrPreprocess.contrastStretch(work.bytes, work.width, work.height)
        if (stretched !== work.bytes) {
            decodeZxingLuma(stretched, work.width, work.height)?.let { return it }
        }

        // Stage 2: local adaptive integral binarizer (normal + inverted)
        val adaptive = StylizedQrPreprocess.adaptiveIntegralBinarize(stretched, work.width, work.height)
        decodeZxingBitMatrix(adaptive)?.let { return it }
        StylizedQrDetector.decode(adaptive)?.let { return Result(it, null, null, BarcodeFormat.QR_CODE) }

        val adaptiveInv =
            StylizedQrPreprocess.adaptiveIntegralBinarize(
                stretched,
                work.width,
                work.height,
                inverted = true,
            )
        decodeZxingBitMatrix(adaptiveInv)?.let { return it }
        StylizedQrDetector.decode(adaptiveInv)?.let { return Result(it, null, null, BarcodeFormat.QR_CODE) }

        // Stage 3: morphological dot-bridging + soft smooth (normal + inverted)
        val bridged = StylizedQrPreprocess.bridgeDotsAndSmooth(stretched, work.width, work.height, erodeRadius = 1)
        decodeZxingLuma(bridged, work.width, work.height)?.let { return it }
        val bridgedBits = StylizedQrPreprocess.adaptiveIntegralBinarize(bridged, work.width, work.height)
        decodeZxingBitMatrix(bridgedBits)?.let { return it }
        StylizedQrDetector.decode(bridgedBits)?.let { return Result(it, null, null, BarcodeFormat.QR_CODE) }

        val bridgedInv =
            StylizedQrPreprocess.bridgeDotsAndSmooth(
                stretched,
                work.width,
                work.height,
                erodeRadius = 1,
                inverted = true,
            )
        val bridgedInvBits =
            StylizedQrPreprocess.adaptiveIntegralBinarize(
                bridgedInv,
                work.width,
                work.height,
                inverted = true,
            )
        decodeZxingBitMatrix(bridgedInvBits)?.let { return it }
        StylizedQrDetector.decode(bridgedInvBits)?.let { return Result(it, null, null, BarcodeFormat.QR_CODE) }

        // Stage 3b: wider 2px dot-bridging for large spaced-out circular dots
        if (minOf(work.width, work.height) >= 220) {
            val wide = StylizedQrPreprocess.bridgeDotsAndSmooth(stretched, work.width, work.height, erodeRadius = 2)
            decodeZxingLuma(wide, work.width, work.height)?.let { return it }
            val wideBits = StylizedQrPreprocess.adaptiveIntegralBinarize(wide, work.width, work.height)
            StylizedQrDetector.decode(wideBits)?.let { return Result(it, null, null, BarcodeFormat.QR_CODE) }
        }
        return null
    }

    private fun decodeZxingLuma(
        bytes: ByteArray,
        width: Int,
        height: Int,
    ): Result? {
        if (width <= 0 || height <= 0) return null
        return try {
            val source = PlanarYUVLuminanceSource(bytes, width, height, 0, 0, width, height, false)
            tryDecodeSource(source)
                ?: tryDecodeBitmap(BinaryBitmap(GlobalHistogramBinarizer(source)))
        } catch (e: IllegalArgumentException) {
            Log.error("QrBarcodeScanner", "packed luminance source rejected", e)
            null
        }
    }

    private fun decodeZxingBitMatrix(bits: BitMatrix): Result? {
        val w = bits.width
        val h = bits.height
        val luma =
            ByteArray(w * h) { idx ->
                if (bits.get(idx % w, idx / w)) 0 else 0xFF.toByte()
            }
        return try {
            val source = PlanarYUVLuminanceSource(luma, w, h, 0, 0, w, h, false)
            tryDecodeBitmap(BinaryBitmap(GlobalHistogramBinarizer(source)))
        } catch (e: IllegalArgumentException) {
            Log.error("QrBarcodeScanner", "bitmatrix luminance source rejected", e)
            null
        }
    }

    private fun tryDecodeSource(source: PlanarYUVLuminanceSource): Result? =
        tryDecodeBitmap(BinaryBitmap(HybridBinarizer(source)))

    private fun tryDecodeBitmap(bitmap: BinaryBitmap): Result? =
        try {
            reader.decodeWithState(bitmap)
        } catch (_: NotFoundException) {
            null
        } catch (_: com.google.zxing.ChecksumException) {
            null
        } catch (_: com.google.zxing.FormatException) {
            null
        } finally {
            try {
                reader.reset()
            } catch (e: IllegalStateException) {
                Log.error("QrBarcodeScanner", "reader.reset() threw", e)
            }
        }

    private fun cropPacked(
        packed: ByteArray,
        frameWidth: Int,
        frameHeight: Int,
        crop: com.vayunmathur.camera.domain.FrameCrop,
    ): LumaImage? {
        if (crop.width <= 0 || crop.height <= 0) return null
        if (crop.left < 0 || crop.top < 0 || crop.right > frameWidth || crop.bottom > frameHeight) return null
        if (crop.isFullFrame(frameWidth, frameHeight)) {
            return LumaImage(packed, frameWidth, frameHeight)
        }
        val out = ByteArray(crop.width * crop.height)
        var offset = 0
        for (row in 0 until crop.height) {
            System.arraycopy(packed, (crop.top + row) * frameWidth + crop.left, out, offset, crop.width)
            offset += crop.width
        }
        return LumaImage(out, crop.width, crop.height)
    }

    private fun transpose(
        bytes: ByteArray,
        width: Int,
        height: Int,
    ): ByteArray {
        val out = ByteArray(bytes.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                out[x * height + (height - 1 - y)] = bytes[y * width + x]
            }
        }
        return out
    }

    companion object {
        private val DEFAULT_EXECUTOR: Executor =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "QrBarcodeDecode").apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY - 1
                }
            }
    }
}
