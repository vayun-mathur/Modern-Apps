package com.vayunmathur.euicc.platform

import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.vayunmathur.library.log.Log
import androidx.annotation.OptIn as AndroidOptIn

private const val TAG = "QrCodeAnalyzer"

/** ImageAnalysis analyzer that decodes QR codes with ZXing. */
internal class QrCodeAnalyzer(
    private val onDecoded: (String) -> Unit,
) : ImageAnalysis.Analyzer {
    private val reader = MultiFormatReader()

    @AndroidOptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        try {
            runCatching {
                val plane = imageProxy.planes[0]
                val buffer = plane.buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                val source =
                    PlanarYUVLuminanceSource(
                        bytes,
                        plane.rowStride,
                        imageProxy.height,
                        0,
                        0,
                        imageProxy.width,
                        imageProxy.height,
                        false,
                    )
                decodeQrText(BinaryBitmap(HybridBinarizer(source)))
            }.onFailure { error ->
                Log.error(TAG, "QR frame analysis failed", error)
            }.getOrNull()?.let(onDecoded)
        } finally {
            reader.reset()
            imageProxy.close()
        }
    }

    private fun decodeQrText(bitmap: BinaryBitmap): String? =
        try {
            reader.decodeWithState(bitmap).text
        } catch (_: NotFoundException) {
            // Expected on frames without a QR code.
            null
        }
}
