package com.vayunmathur.wallet.platform

import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.Result
import com.google.zxing.common.HybridBinarizer
import com.vayunmathur.library.log.Log
import com.vayunmathur.wallet.domain.WalletBarcodeFormat
import androidx.annotation.OptIn as AndroidOptIn

private const val TAG = "BarcodeAnalyzer"

/** Decoded barcode payload + normalized [WalletBarcodeFormat] from the camera analyzer. */
data class ScannedBarcode(
    val rawText: String,
    val format: WalletBarcodeFormat,
)

/**
 * CameraX [ImageAnalysis.Analyzer] decoding 2D (QR, Aztec, PDF417) and 1D
 * (Code 128, Code 39, EAN-13, EAN-8, UPC-A, Codabar, ITF) barcodes with ZXing.
 * Falls back to a 90-degree rotated luminance buffer so horizontal 1D and
 * PDF417 boarding passes decode cleanly in portrait orientation.
 */
internal class BarcodeAnalyzer(
    private val onDecoded: (ScannedBarcode) -> Unit,
) : ImageAnalysis.Analyzer {
    private val reader =
        MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to SUPPORTED_FORMATS,
                    DecodeHintType.TRY_HARDER to true,
                ),
            )
        }

    @AndroidOptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        try {
            runCatching {
                val plane = imageProxy.planes[0]
                val buffer = plane.buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                val width = imageProxy.width
                val height = imageProxy.height
                val rowStride = plane.rowStride

                val direct =
                    PlanarYUVLuminanceSource(bytes, rowStride, height, 0, 0, width, height, false)
                decodeResult(BinaryBitmap(HybridBinarizer(direct)))
                    ?: decodeRotated(bytes, rowStride, width, height)
            }.onFailure { error ->
                Log.error(TAG, "barcode frame analysis failed", error)
            }.getOrNull()
                ?.let { result ->
                    val text = result.text.orEmpty()
                    if (text.isNotBlank()) {
                        onDecoded(ScannedBarcode(text, fromZxingFormat(result.barcodeFormat)))
                    }
                }
        } finally {
            reader.reset()
            imageProxy.close()
        }
    }

    private fun decodeRotated(
        bytes: ByteArray,
        rowStride: Int,
        width: Int,
        height: Int,
    ): Result? {
        val rotated = ByteArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * rowStride
            for (x in 0 until width) {
                if (rowOffset + x < bytes.size) {
                    rotated[x * height + (height - 1 - y)] = bytes[rowOffset + x]
                }
            }
        }
        val source = PlanarYUVLuminanceSource(rotated, height, width, 0, 0, height, width, false)
        return decodeResult(BinaryBitmap(HybridBinarizer(source)))
    }

    private fun decodeResult(bitmap: BinaryBitmap): Result? =
        try {
            reader.decodeWithState(bitmap)
        } catch (_: NotFoundException) {
            null
        }

    /** Supported ZXing formats and mapping to [WalletBarcodeFormat]. */
    companion object {
        private val SUPPORTED_FORMATS =
            listOf(
                BarcodeFormat.QR_CODE,
                BarcodeFormat.AZTEC,
                BarcodeFormat.PDF_417,
                BarcodeFormat.CODE_128,
                BarcodeFormat.CODE_39,
                BarcodeFormat.EAN_13,
                BarcodeFormat.EAN_8,
                BarcodeFormat.UPC_A,
                BarcodeFormat.CODABAR,
                BarcodeFormat.ITF,
            )

        internal fun fromZxingFormat(format: BarcodeFormat): WalletBarcodeFormat =
            when (format) {
                BarcodeFormat.AZTEC -> WalletBarcodeFormat.AZTEC
                BarcodeFormat.PDF_417 -> WalletBarcodeFormat.PDF417
                BarcodeFormat.CODE_128 -> WalletBarcodeFormat.CODE_128
                BarcodeFormat.CODE_39 -> WalletBarcodeFormat.CODE_39
                BarcodeFormat.EAN_13 -> WalletBarcodeFormat.EAN_13
                BarcodeFormat.EAN_8 -> WalletBarcodeFormat.EAN_8
                BarcodeFormat.UPC_A -> WalletBarcodeFormat.UPC_A
                BarcodeFormat.CODABAR -> WalletBarcodeFormat.CODABAR
                BarcodeFormat.ITF -> WalletBarcodeFormat.ITF
                else -> WalletBarcodeFormat.QR
            }
    }
}
