package com.vayunmathur.wallet.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.vayunmathur.library.log.Log
import com.vayunmathur.wallet.R

private const val TAG = "PassBarcode"

/**
 * Renders a pass barcode message with ZXing: QR, Aztec, PDF417, or Code 128.
 * Always rendered as black modules on a white quiet-zone container so optical
 * scanners read reliably in dark theme and on Wear OS black surfaces.
 */
@Composable
fun PassBarcode(
    format: String,
    message: String,
) {
    val matrix = remember(format, message) { encodeBarcodeMatrix(format, message) } ?: return
    val barcodeFormat = zxingFormat(format)
    val isWide = barcodeFormat == BarcodeFormat.CODE_128 || barcodeFormat == BarcodeFormat.PDF_417
    val description = barcodeContentDescription(barcodeFormat, message)

    Box(
        modifier =
            Modifier
                .widthIn(max = if (isWide) 360.dp else 280.dp)
                .fillMaxWidth(if (isWide) 0.92f else 0.72f)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White)
                .padding(12.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = description
                },
    ) {
        Canvas(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (isWide) 3f else 1f),
        ) {
            val moduleX = size.width / matrix.width
            val moduleY = size.height / matrix.height
            for (x in 0 until matrix.width) {
                for (y in 0 until matrix.height) {
                    if (!matrix.get(x, y)) continue
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(x * moduleX, y * moduleY),
                        size = Size(moduleX + 0.5f, moduleY + 0.5f),
                    )
                }
            }
        }
    }
}

@Composable
private fun barcodeContentDescription(
    format: BarcodeFormat,
    message: String,
): String =
    when (format) {
        BarcodeFormat.AZTEC -> stringResource(R.string.pass_barcode_aztec, message)
        BarcodeFormat.PDF_417 -> stringResource(R.string.pass_barcode_pdf417, message)
        BarcodeFormat.CODE_128 -> stringResource(R.string.pass_barcode_code128, message)
        else -> stringResource(R.string.pass_barcode_qr, message)
    }

/**
 * Encodes [message] into a native-module-resolution [BitMatrix] for [format],
 * or null when ZXing rejects the input. Passing native resolution avoids
 * inflating the module grid to hundreds of thousands of pixels per draw pass,
 * and QR-only error correction hints avoid crashing Aztec/PDF417 writers.
 */
internal fun encodeBarcodeMatrix(
    format: String,
    message: String,
): BitMatrix? {
    if (message.isBlank()) return null
    val zxingFmt = zxingFormat(format)
    val hints =
        buildMap<EncodeHintType, Any> {
            put(EncodeHintType.MARGIN, 2)
            if (zxingFmt == BarcodeFormat.QR_CODE) {
                put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M)
            }
        }
    return runCatching {
        MultiFormatWriter().encode(message, zxingFmt, 0, 0, hints)
    }.onFailure { err ->
        runCatching { Log.status(TAG, "failed encoding barcode format=$zxingFmt", err) }
    }.getOrNull()
}

internal fun zxingFormat(format: String): BarcodeFormat =
    when (format) {
        "PKBarcodeFormatAztec" -> BarcodeFormat.AZTEC
        "PKBarcodeFormatPDF417" -> BarcodeFormat.PDF_417
        "PKBarcodeFormatCode128" -> BarcodeFormat.CODE_128
        else -> BarcodeFormat.QR_CODE
    }
