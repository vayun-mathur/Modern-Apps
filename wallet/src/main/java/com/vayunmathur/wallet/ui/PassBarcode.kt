
package com.vayunmathur.wallet.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.vayunmathur.library.ui.MaterialTheme

/**
 * Renders a pass barcode message with ZXing (the same generator :euicc uses
 * for its EID QR): QR for PKBarcodeFormatQR, Aztec/PDF417/Code128 likewise,
 * drawn straight to a Canvas so it stays crisp at detail size.
 */
@Composable
fun PassBarcode(
    format: String,
    message: String,
) {
    val matrix: BitMatrix? =
        remember(format, message) {
            runCatching {
                MultiFormatWriter().encode(
                    message,
                    zxingFormat(format),
                    512,
                    if (zxingFormat(format) == BarcodeFormat.CODE_128) 160 else 512,
                    mapOf(
                        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                        EncodeHintType.MARGIN to 2,
                    ),
                )
            }.getOrNull()
        }
    if (matrix == null) return
    val foreground = MaterialTheme.colorScheme.onSurface
    val isLinear = zxingFormat(format) == BarcodeFormat.CODE_128
    Canvas(
        modifier =
            Modifier
                .fillMaxWidth(if (isLinear) 0.9f else 0.72f)
                .aspectRatio(if (isLinear) 3f else 1f),
    ) {
        val moduleX = size.width / matrix.width
        val moduleY = size.height / matrix.height
        for (x in 0 until matrix.width) {
            for (y in 0 until matrix.height) {
                if (!matrix.get(x, y)) continue
                drawRect(
                    color = foreground,
                    topLeft = Offset(x * moduleX, y * moduleY),
                    size = Size(moduleX + 0.5f, moduleY + 0.5f),
                )
            }
        }
    }
}

private fun zxingFormat(format: String): BarcodeFormat =
    when (format) {
        "PKBarcodeFormatAztec" -> BarcodeFormat.AZTEC
        "PKBarcodeFormatPDF417" -> BarcodeFormat.PDF_417
        "PKBarcodeFormatCode128" -> BarcodeFormat.CODE_128
        else -> BarcodeFormat.QR_CODE
    }
