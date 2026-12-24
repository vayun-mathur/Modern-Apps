package com.vayunmathur.web.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.Result
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import kotlinx.serialization.Serializable

/** 2D corner coordinate for W3C `DetectedBarcode.cornerPoints`. */
@Serializable
data class WebBarcodePoint(
    val x: Double,
    val y: Double,
)

/** Axis-aligned bounding box for W3C `DetectedBarcode.boundingBox`. */
@Serializable
data class WebBarcodeBox(
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
)

/** W3C Shape Detection `DetectedBarcode` result. */
@Serializable
data class WebDetectedBarcode(
    val rawValue: String,
    val format: String,
    val boundingBox: WebBarcodeBox,
    val cornerPoints: List<WebBarcodePoint>,
)

/**
 * Offline W3C Shape Detection `BarcodeDetector` implementation backed by `com.google.zxing:core`.
 * Supports QR, Aztec, Codabar, Code 39, Code 93, Code 128, Data Matrix, EAN-8, EAN-13, ITF,
 * PDF417, UPC-A, and UPC-E with zero network calls.
 */
internal object WebBarcodeDetector {

    private val W3C_TO_ZXING: Map<String, BarcodeFormat> = linkedMapOf(
        "aztec" to BarcodeFormat.AZTEC,
        "codabar" to BarcodeFormat.CODABAR,
        "code_39" to BarcodeFormat.CODE_39,
        "code_93" to BarcodeFormat.CODE_93,
        "code_128" to BarcodeFormat.CODE_128,
        "data_matrix" to BarcodeFormat.DATA_MATRIX,
        "ean_8" to BarcodeFormat.EAN_8,
        "ean_13" to BarcodeFormat.EAN_13,
        "itf" to BarcodeFormat.ITF,
        "pdf417" to BarcodeFormat.PDF_417,
        "qr_code" to BarcodeFormat.QR_CODE,
        "upc_a" to BarcodeFormat.UPC_A,
        "upc_e" to BarcodeFormat.UPC_E,
    )

    private val ZXING_TO_W3C: Map<BarcodeFormat, String> =
        W3C_TO_ZXING.entries.associate { (k, v) -> v to k }

    /** W3C `BarcodeDetector.getSupportedFormats()`. */
    val SUPPORTED_FORMATS: List<String> = W3C_TO_ZXING.keys.toList()

    /** Validates requested format names; returns the first unknown format or `null` if all valid. */
    fun findUnsupportedFormat(formats: List<String>): String? =
        formats.firstOrNull { it !in W3C_TO_ZXING }

    /** Decodes a barcode from a base64-encoded PNG/JPEG image payload. */
    fun detectFromImageBase64(imageBase64: String, requestedFormats: List<String>): List<WebDetectedBarcode> {
        if (imageBase64.isBlank()) return emptyList()
        val bytes = runCatching { Base64.decode(imageBase64, Base64.DEFAULT) }.getOrNull() ?: return emptyList()
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return emptyList()
        return try {
            detectFromBitmap(bitmap, requestedFormats)
        } finally {
            bitmap.recycle()
        }
    }

    /** Decodes a barcode from an Android [Bitmap]. */
    fun detectFromBitmap(bitmap: Bitmap, requestedFormats: List<String>): List<WebDetectedBarcode> {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return emptyList()
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return detectFromArgbPixels(pixels, w, h, requestedFormats)
    }

    /** Pure pixel-array decoder (directly unit-testable on the JVM without Android bitmaps). */
    fun detectFromArgbPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        requestedFormats: List<String> = emptyList(),
    ): List<WebDetectedBarcode> {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return emptyList()
        val zxingFormats = if (requestedFormats.isEmpty()) {
            W3C_TO_ZXING.values.toList()
        } else {
            requestedFormats.mapNotNull { W3C_TO_ZXING[it] }
        }
        if (zxingFormats.isEmpty()) return emptyList()

        val hints = mapOf<DecodeHintType, Any>(
            DecodeHintType.POSSIBLE_FORMATS to zxingFormats,
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.ALSO_INVERTED to true,
        )
        val source = RGBLuminanceSource(width, height, pixels)
        val reader = MultiFormatReader().apply { setHints(hints) }

        val result = decodeWithBinarizers(reader, source) ?: return emptyList()
        return listOf(toDetectedBarcode(result, width, height))
    }

    private fun decodeWithBinarizers(reader: MultiFormatReader, source: RGBLuminanceSource): Result? {
        runCatching { return reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))) }
        reader.reset()
        runCatching { return reader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(source))) }
        return null
    }

    private fun toDetectedBarcode(result: Result, width: Int, height: Int): WebDetectedBarcode {
        val pts = result.resultPoints?.filterNotNull().orEmpty()
        val corners = if (pts.isNotEmpty()) {
            pts.map { WebBarcodePoint(it.x.toDouble(), it.y.toDouble()) }
        } else {
            listOf(
                WebBarcodePoint(0.0, 0.0),
                WebBarcodePoint(width.toDouble(), 0.0),
                WebBarcodePoint(width.toDouble(), height.toDouble()),
                WebBarcodePoint(0.0, height.toDouble()),
            )
        }
        val minX = corners.minOf { it.x }
        val minY = corners.minOf { it.y }
        val maxX = corners.maxOf { it.x }
        val maxY = corners.maxOf { it.y }
        val box = WebBarcodeBox(
            x = minX,
            y = minY,
            width = (maxX - minX).coerceAtLeast(1.0),
            height = (maxY - minY).coerceAtLeast(1.0),
        )
        return WebDetectedBarcode(
            rawValue = result.text.orEmpty(),
            format = ZXING_TO_W3C[result.barcodeFormat] ?: "unknown",
            boundingBox = box,
            cornerPoints = corners,
        )
    }
}
