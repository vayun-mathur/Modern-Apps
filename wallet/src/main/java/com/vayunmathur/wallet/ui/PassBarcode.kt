package com.vayunmathur.wallet.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import com.vayunmathur.wallet.domain.WalletBarcodeFormat

private const val TAG = "PassBarcode"

/**
 * Renders a pass or loyalty card barcode with ZXing across all 10 supported
 * formats (QR, Aztec, PDF417, Code 128, Code 39, EAN-13, EAN-8, UPC-A,
 * Codabar, ITF) as black modules on a white quiet-zone container so optical
 * scanners read reliably in dark theme and on Wear OS black surfaces.
 */
@Composable
fun PassBarcode(
    format: String,
    message: String,
    onClick: (() -> Unit)? = null,
    fullWidth: Boolean = false,
) {
    val matrix = remember(format, message) { encodeBarcodeMatrix(format, message) } ?: return
    val walletFormat = WalletBarcodeFormat.fromStorageCode(format)
    val isWide = walletFormat.isWide
    val description = barcodeContentDescription(walletFormat, message)

    val boxModifier =
        Modifier
            .widthIn(
                max =
                    if (fullWidth) {
                        480.dp
                    } else if (isWide) {
                        360.dp
                    } else {
                        280.dp
                    },
            ).fillMaxWidth(
                if (fullWidth) {
                    1f
                } else if (isWide) {
                    0.92f
                } else {
                    0.72f
                },
            ).clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .let { mod -> if (onClick != null) mod.clickable(onClick = onClick) else mod }
            .padding(if (fullWidth) 16.dp else 12.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = description
            }

    Box(modifier = boxModifier) {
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
    format: WalletBarcodeFormat,
    message: String,
): String =
    when (format) {
        WalletBarcodeFormat.QR -> stringResource(R.string.pass_barcode_qr, message)
        WalletBarcodeFormat.AZTEC -> stringResource(R.string.pass_barcode_aztec, message)
        WalletBarcodeFormat.PDF417 -> stringResource(R.string.pass_barcode_pdf417, message)
        WalletBarcodeFormat.CODE_128 -> stringResource(R.string.pass_barcode_code128, message)
        WalletBarcodeFormat.CODE_39 -> stringResource(R.string.pass_barcode_code39, message)
        WalletBarcodeFormat.EAN_13 -> stringResource(R.string.pass_barcode_ean13, message)
        WalletBarcodeFormat.EAN_8 -> stringResource(R.string.pass_barcode_ean8, message)
        WalletBarcodeFormat.UPC_A -> stringResource(R.string.pass_barcode_upca, message)
        WalletBarcodeFormat.CODABAR -> stringResource(R.string.pass_barcode_codabar, message)
        WalletBarcodeFormat.ITF -> stringResource(R.string.pass_barcode_itf, message)
    }

/**
 * Encodes [message] into a native-module-resolution [BitMatrix] for [format],
 * or null when ZXing rejects the input.
 */
internal fun encodeBarcodeMatrix(
    format: String,
    message: String,
): BitMatrix? {
    if (message.isBlank()) return null
    val walletFormat = WalletBarcodeFormat.fromStorageCode(format)
    val zxingFmt = zxingFormat(walletFormat)
    val hints =
        buildMap<EncodeHintType, Any> {
            put(EncodeHintType.MARGIN, 2)
            if (zxingFmt == BarcodeFormat.QR_CODE) {
                put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M)
            }
        }
    val payload =
        if (walletFormat ==
            WalletBarcodeFormat.CODE_39
        ) {
            message.trim().uppercase(java.util.Locale.US)
        } else {
            message
        }
    return runCatching {
        MultiFormatWriter().encode(payload, zxingFmt, 0, 0, hints)
    }.onFailure { err ->
        runCatching { Log.status(TAG, "failed encoding barcode format=$zxingFmt", err) }
    }.getOrNull()
}

internal fun zxingFormat(format: WalletBarcodeFormat): BarcodeFormat =
    when (format) {
        WalletBarcodeFormat.QR -> BarcodeFormat.QR_CODE
        WalletBarcodeFormat.AZTEC -> BarcodeFormat.AZTEC
        WalletBarcodeFormat.PDF417 -> BarcodeFormat.PDF_417
        WalletBarcodeFormat.CODE_128 -> BarcodeFormat.CODE_128
        WalletBarcodeFormat.CODE_39 -> BarcodeFormat.CODE_39
        WalletBarcodeFormat.EAN_13 -> BarcodeFormat.EAN_13
        WalletBarcodeFormat.EAN_8 -> BarcodeFormat.EAN_8
        WalletBarcodeFormat.UPC_A -> BarcodeFormat.UPC_A
        WalletBarcodeFormat.CODABAR -> BarcodeFormat.CODABAR
        WalletBarcodeFormat.ITF -> BarcodeFormat.ITF
    }
