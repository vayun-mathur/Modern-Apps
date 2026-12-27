package com.vayunmathur.wallet.domain

/** Reason a barcode payload is invalid for its chosen [WalletBarcodeFormat]. */
enum class BarcodeValidationError {
    EMPTY,
    DIGITS_ONLY,
    WRONG_LENGTH,
    BAD_CHECK_DIGIT,
    EVEN_DIGITS_REQUIRED,
    UNSUPPORTED_CHARACTERS,
}

/**
 * Supported barcode formats for `.pkpass`, loyalty/membership cards, and
 * IATA BCBP boarding passes. Pure domain enum — ZXing mapping lives in UI/platform.
 */
enum class WalletBarcodeFormat(
    val storageCode: String,
    val displayName: String,
    val isWide: Boolean,
) {
    QR("PKBarcodeFormatQR", "QR Code", isWide = false),
    AZTEC("PKBarcodeFormatAztec", "Aztec", isWide = false),
    PDF417("PKBarcodeFormatPDF417", "PDF417", isWide = true),
    CODE_128("PKBarcodeFormatCode128", "Code 128", isWide = true),
    CODE_39("Code39", "Code 39", isWide = true),
    EAN_13("EAN13", "EAN-13", isWide = true),
    EAN_8("EAN8", "EAN-8", isWide = true),
    UPC_A("UPCA", "UPC-A", isWide = true),
    CODABAR("Codabar", "Codabar", isWide = true),
    ITF("ITF", "ITF", isWide = true),
    ;

    /** Validates [message] against this format's structural rules, or null when valid. */
    fun validate(message: String): BarcodeValidationError? {
        val text = message.trim()
        if (text.isEmpty()) return BarcodeValidationError.EMPTY
        return when (this) {
            QR, AZTEC, PDF417 -> null
            CODE_128 -> validateCode128(text)
            CODE_39 -> validateCode39(text)
            EAN_13 -> validateGtin(text, expectedWithCheck = 13)
            EAN_8 -> validateGtin(text, expectedWithCheck = 8)
            UPC_A -> validateGtin(text, expectedWithCheck = 12)
            CODABAR -> validateCodabar(text)
            ITF -> validateItf(text)
        }
    }

    /** Lookups and pure validation helpers. */
    companion object {
        private const val CODE39_EXTRA = "-. $/+%"
        private const val CODABAR_BODY = "-$:/."
        private const val CODABAR_GUARDS = "ABCDabcd"

        /** Resolves a persisted [storageCode] (including Apple `.pkpass` codes) to a format. */
        fun fromStorageCode(code: String): WalletBarcodeFormat {
            val normalized = code.trim()
            return entries.firstOrNull { it.storageCode.equals(normalized, ignoreCase = true) }
                ?: when (normalized.uppercase(java.util.Locale.US)) {
                    "QR_CODE", "QR" -> QR
                    "AZTEC" -> AZTEC
                    "PDF_417", "PDF417" -> PDF417
                    "CODE_128", "CODE128" -> CODE_128
                    "CODE_39", "CODE39" -> CODE_39
                    "EAN_13", "EAN13" -> EAN_13
                    "EAN_8", "EAN8" -> EAN_8
                    "UPC_A", "UPCA" -> UPC_A
                    "CODABAR" -> CODABAR
                    "ITF" -> ITF
                    else -> QR
                }
        }

        private fun validateCode128(text: String): BarcodeValidationError? =
            if (text.all { it.code in 32..126 }) null else BarcodeValidationError.UNSUPPORTED_CHARACTERS

        private fun validateCode39(text: String): BarcodeValidationError? {
            val upper = text.uppercase(java.util.Locale.US)
            val valid = upper.all { it in 'A'..'Z' || it in '0'..'9' || it in CODE39_EXTRA }
            return if (valid) null else BarcodeValidationError.UNSUPPORTED_CHARACTERS
        }

        private fun validateGtin(
            text: String,
            expectedWithCheck: Int,
        ): BarcodeValidationError? {
            if (!text.all { it in '0'..'9' }) return BarcodeValidationError.DIGITS_ONLY
            if (text.length != expectedWithCheck && text.length != expectedWithCheck - 1) {
                return BarcodeValidationError.WRONG_LENGTH
            }
            if (text.length == expectedWithCheck && !hasValidGtinCheckDigit(text)) {
                return BarcodeValidationError.BAD_CHECK_DIGIT
            }
            return null
        }

        private fun validateCodabar(text: String): BarcodeValidationError? {
            val core =
                if (text.length >= 2 && text.first() in CODABAR_GUARDS && text.last() in CODABAR_GUARDS) {
                    text.substring(1, text.length - 1)
                } else {
                    text
                }
            if (core.isEmpty()) return BarcodeValidationError.WRONG_LENGTH
            val valid = core.all { it in '0'..'9' || it in CODABAR_BODY || it == '+' }
            return if (valid) null else BarcodeValidationError.UNSUPPORTED_CHARACTERS
        }

        private fun validateItf(text: String): BarcodeValidationError? {
            if (!text.all { it in '0'..'9' }) return BarcodeValidationError.DIGITS_ONLY
            if (text.length < 2 || text.length % 2 != 0) return BarcodeValidationError.EVEN_DIGITS_REQUIRED
            return null
        }

        /** Standard GS1/GTIN modulo-10 check digit validation for EAN-8, UPC-A, and EAN-13. */
        fun hasValidGtinCheckDigit(digits: String): Boolean {
            if (digits.length < 2 || !digits.all { it in '0'..'9' }) return false
            val payload = digits.dropLast(1)
            val expected = digits.last() - '0'
            var sum = 0
            for (i in payload.indices) {
                val digit = payload[payload.length - 1 - i] - '0'
                sum += if (i % 2 == 0) digit * 3 else digit
            }
            val computed = (10 - (sum % 10)) % 10
            return computed == expected
        }
    }
}
