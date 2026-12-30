package com.vayunmathur.library.network

import java.util.Calendar

/** Recognized payment card networks and their expected CVC digit lengths. */
enum class StripeCardBrand(
    val displayName: String,
    val cvcLengths: IntRange,
) {
    VISA("Visa", 3..3),
    MASTERCARD("Mastercard", 3..3),
    AMEX("American Express", 4..4),
    DISCOVER("Discover", 3..3),
    DINERS("Diners Club", 3..3),
    JCB("JCB", 3..3),
    UNIONPAY("UnionPay", 3..3),
    UNKNOWN("Card", 3..4),
}

/**
 * Validated card details for a single Stripe PaymentMethod creation call.
 * Redacts [number], [cvc], and [postalCode] in [toString] so card data never leaks into logs.
 */
data class StripeCardInput(
    val number: String,
    val expMonth: Int,
    val expYear: Int,
    val cvc: String,
    val postalCode: String? = null,
) {
    override fun toString(): String {
        val postal = if (postalCode != null) "[REDACTED]" else "null"
        return "StripeCardInput(number=[REDACTED], expMonth=$expMonth, expYear=$expYear, " +
            "cvc=[REDACTED], postalCode=$postal)"
    }
}

/** Validation error codes for card form fields. */
enum class StripeCardValidationError {
    NON_DIGITS,
    INVALID_NUMBER,
    INVALID_EXPIRY,
    EXPIRED,
    INVALID_CVC,
}

/** Pure-Kotlin card number, expiry, CVC, brand detection, formatting, and redaction helpers. */
object StripeCardValidation {
    private const val MIN_CARD_DIGITS = 13
    private const val MAX_CARD_DIGITS = 19
    private const val AMEX_CARD_DIGITS = 15
    private const val MIN_YEAR = 2000
    private const val MAX_YEAR = 2100
    private const val CENTURY_BASE = 2000
    private const val MONTH_MIN = 1
    private const val MONTH_MAX = 12
    private val CARD_DIGIT_RUN_PATTERN = Regex("""\d(?:[ -]?\d){11,18}""")

    /** Strips spaces and dashes from [raw] and returns the digits if 1..19 ASCII digits remain, else null. */
    fun cleanNumber(raw: String): String? {
        val stripped = stripSeparators(raw)
        if (stripped.isEmpty() || stripped.length > MAX_CARD_DIGITS) return null
        if (!stripped.all { it in '0'..'9' }) return null
        return stripped
    }

    /** True when [digits] is 13..19 ASCII digits passing the Luhn checksum. */
    fun passesLuhn(digits: String): Boolean {
        if (digits.length !in MIN_CARD_DIGITS..MAX_CARD_DIGITS) return false
        var sum = 0
        var doubleNext = false
        for (i in digits.length - 1 downTo 0) {
            val ch = digits[i]
            if (ch !in '0'..'9') return false
            var value = ch - '0'
            if (doubleNext) {
                value *= 2
                if (value > 9) value -= 9
            }
            sum += value
            doubleNext = !doubleNext
        }
        return sum % 10 == 0
    }

    /** Detects the card network from leading BIN digits (spaces and dashes ignored). */
    fun detectBrand(digits: String): StripeCardBrand {
        val clean = stripSeparators(digits)
        if (clean.isEmpty() || !clean.all { it in '0'..'9' }) return StripeCardBrand.UNKNOWN
        return when {
            clean.startsWith("4") -> StripeCardBrand.VISA
            clean.startsWith("34") || clean.startsWith("37") -> StripeCardBrand.AMEX
            isMastercardPrefix(clean) -> StripeCardBrand.MASTERCARD
            isDiscoverPrefix(clean) -> StripeCardBrand.DISCOVER
            isDinersPrefix(clean) -> StripeCardBrand.DINERS
            isJcbPrefix(clean) -> StripeCardBrand.JCB
            clean.startsWith("62") -> StripeCardBrand.UNIONPAY
            else -> StripeCardBrand.UNKNOWN
        }
    }

    /** Formats a raw card number string with 4-6-5 grouping for Amex and 4-digit groups for other brands. */
    fun formatCardNumber(raw: String): String {
        val digits = raw.filter { it in '0'..'9' }.take(MAX_CARD_DIGITS)
        if (digits.isEmpty()) return ""
        return if (detectBrand(digits) == StripeCardBrand.AMEX) {
            formatAmexDigits(digits.take(AMEX_CARD_DIGITS))
        } else {
            digits.chunked(4).joinToString(" ")
        }
    }

    /** Parses `MM/YY` or `MM/YYYY` into `(month, fullYear)`, validating month 1..12 and year 2000..2100. */
    fun parseExpiry(raw: String): Pair<Int, Int>? {
        val trimmed = raw.trim()
        val slashIndex = trimmed.indexOf('/')
        val validSlash = slashIndex > 0 && slashIndex == trimmed.lastIndexOf('/')
        if (!validSlash) return null
        val monthStr = trimmed.substring(0, slashIndex).trim()
        val yearStr = trimmed.substring(slashIndex + 1).trim()
        val digitsOk =
            monthStr.length in 1..2 &&
                monthStr.all { it in '0'..'9' } &&
                (yearStr.length == 2 || yearStr.length == 4) &&
                yearStr.all { it in '0'..'9' }
        if (!digitsOk) return null
        val month = monthStr.toIntOrNull()
        val rawYear = yearStr.toIntOrNull()
        val year = rawYear?.let { if (yearStr.length == 2) CENTURY_BASE + it else it }
        return if (month != null && year != null && month in MONTH_MIN..MONTH_MAX && year in MIN_YEAR..MAX_YEAR) {
            month to year
        } else {
            null
        }
    }

    /** True when `(month, year)` is strictly before `(nowMonth, nowYear)`. */
    fun isExpired(
        month: Int,
        year: Int,
        nowYear: Int,
        nowMonth: Int,
    ): Boolean = year < nowYear || (year == nowYear && month < nowMonth)

    /** Returns a card number error for [raw], or null when blank or Luhn-valid. */
    fun numberError(raw: String): StripeCardValidationError? {
        if (raw.isBlank()) return null
        val stripped = stripSeparators(raw)
        if (!stripped.all { it in '0'..'9' }) return StripeCardValidationError.NON_DIGITS
        if (!passesLuhn(stripped)) return StripeCardValidationError.INVALID_NUMBER
        return null
    }

    /** Returns an expiry error for [raw] relative to `(nowYear, nowMonth)`, or null when blank or valid. */
    fun expiryError(
        raw: String,
        nowYear: Int,
        nowMonth: Int,
    ): StripeCardValidationError? {
        if (raw.isBlank()) return null
        val (month, year) = parseExpiry(raw) ?: return StripeCardValidationError.INVALID_EXPIRY
        if (isExpired(month, year, nowYear, nowMonth)) return StripeCardValidationError.EXPIRED
        return null
    }

    /** Returns an expiry error for [raw] relative to the current system calendar month. */
    fun expiryError(raw: String): StripeCardValidationError? {
        val (nowYear, nowMonth) = currentYearMonth()
        return expiryError(raw, nowYear, nowMonth)
    }

    /** Returns a CVC error for [raw] and [brand], or null when blank or valid. */
    fun cvcError(
        raw: String,
        brand: StripeCardBrand = StripeCardBrand.UNKNOWN,
    ): StripeCardValidationError? {
        if (raw.isBlank()) return null
        val trimmed = raw.trim()
        if (!trimmed.all { it in '0'..'9' }) return StripeCardValidationError.INVALID_CVC
        if (trimmed.length !in brand.cvcLengths) return StripeCardValidationError.INVALID_CVC
        return null
    }

    /** Validates all card inputs against `(nowYear, nowMonth)` and returns a clean [StripeCardInput], or null. */
    fun validate(
        numberRaw: String,
        expiryRaw: String,
        cvcRaw: String,
        postalCodeRaw: String? = null,
        nowYear: Int,
        nowMonth: Int,
    ): StripeCardInput? {
        val digits = cleanNumber(numberRaw) ?: return null
        if (!passesLuhn(digits)) return null
        val (month, year) = parseExpiry(expiryRaw) ?: return null
        if (isExpired(month, year, nowYear, nowMonth)) return null
        val brand = detectBrand(digits)
        val cvc = cvcRaw.trim()
        if (cvc.isEmpty() || cvcError(cvc, brand) != null) return null
        val postal = postalCodeRaw?.trim()?.takeIf { it.isNotEmpty() }
        return StripeCardInput(
            number = digits,
            expMonth = month,
            expYear = year,
            cvc = cvc,
            postalCode = postal,
        )
    }

    /** Validates all card inputs against the current system calendar month. */
    fun validate(
        numberRaw: String,
        expiryRaw: String,
        cvcRaw: String,
        postalCodeRaw: String? = null,
    ): StripeCardInput? {
        val (nowYear, nowMonth) = currentYearMonth()
        return validate(numberRaw, expiryRaw, cvcRaw, postalCodeRaw, nowYear, nowMonth)
    }

    /** Replaces any 12–19 digit sequence (with optional spaces or dashes) in [text] with `[REDACTED]`. */
    fun redactCardDigits(text: String): String = CARD_DIGIT_RUN_PATTERN.replace(text, "[REDACTED]")

    private fun stripSeparators(raw: String): String =
        buildString(raw.length) {
            for (ch in raw) {
                if (ch != ' ' && ch != '-') append(ch)
            }
        }

    private fun formatAmexDigits(digits: String): String =
        buildString(digits.length + 2) {
            for (i in digits.indices) {
                if (i == 4 || i == 10) append(' ')
                append(digits[i])
            }
        }

    private fun isMastercardPrefix(digits: String): Boolean {
        val prefix2 = digits.take(2).toIntOrNull()
        if (digits.length >= 2 && prefix2 != null && prefix2 in 51..55) return true
        val prefix4 = digits.take(4).toIntOrNull()
        return digits.length >= 4 && prefix4 != null && prefix4 in 2221..2720
    }

    private fun isDiscoverPrefix(digits: String): Boolean {
        if (digits.startsWith("6011") || digits.startsWith("65")) return true
        val prefix3 = digits.take(3).toIntOrNull()
        if (digits.length >= 3 && prefix3 != null && prefix3 in 644..649) return true
        val prefix6 = digits.take(6).toIntOrNull()
        return digits.length >= 6 && prefix6 != null && prefix6 in 622126..622925
    }

    private fun isDinersPrefix(digits: String): Boolean {
        if (digits.startsWith("36") || digits.startsWith("38") || digits.startsWith("39") || digits.startsWith("309")) {
            return true
        }
        val prefix3 = digits.take(3).toIntOrNull()
        return digits.length >= 3 && prefix3 != null && prefix3 in 300..305
    }

    private fun isJcbPrefix(digits: String): Boolean {
        val prefix4 = digits.take(4).toIntOrNull()
        return digits.length >= 4 && prefix4 != null && prefix4 in 3528..3589
    }

    private fun currentYearMonth(): Pair<Int, Int> {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.YEAR) to (cal.get(Calendar.MONTH) + 1)
    }
}
