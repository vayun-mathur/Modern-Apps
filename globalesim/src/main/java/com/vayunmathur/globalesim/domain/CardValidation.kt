package com.vayunmathur.globalesim.domain

import java.util.Calendar

/**
 * Pure card-field validation for the custom payment form. Integer/string
 * logic only — no Android, no Compose — so it unit-tests like [QuoteMath].
 *
 * The form never sends raw card data anywhere except into Stripe's
 * `PaymentMethodCreateParams`; these helpers only gate the Pay button and
 * render inline errors. Callers must still drop field references after
 * confirm (never log or persist them).
 */
object CardValidation {
    /** Parsed, validated card fields ready to build Stripe params. Redacts PAN and CVC in `toString()`. */
    data class ValidCard(
        val number: String,
        val expMonth: Int,
        val expYear: Int,
        val cvc: String,
    ) {
        override fun toString(): String =
            "ValidCard(number=[REDACTED], expMonth=$expMonth, expYear=$expYear, cvc=[REDACTED])"
    }

    /** Typed validation errors so UI can map to localized string resources. */
    enum class CardFieldError {
        NON_DIGITS,
        INVALID_NUMBER,
        INVALID_EXPIRY,
        EXPIRED,
        INVALID_CVC,
    }

    private val DIGITS = Regex("""^\d+$""")
    private val EXPIRY = Regex("""^\s*(\d{1,2})\s*/\s*(\d{2}|\d{4})\s*$""")

    /** Card number with spaces/dashes stripped; null when not all digits. */
    fun cleanNumber(raw: String): String? {
        val stripped = raw.filter { it != ' ' && it != '-' }
        if (stripped.isEmpty() || stripped.length > 19) return null
        if (!DIGITS.matches(stripped)) return null
        return stripped
    }

    /** Luhn checksum over a digit string. */
    fun passesLuhn(digits: String): Boolean {
        if (digits.length < 13 || digits.length > 19) return false
        var sum = 0
        var double = false
        for (i in digits.indices.reversed()) {
            var d = digits[i] - '0'
            if (double) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
            double = !double
        }
        return sum % 10 == 0
    }

    fun numberErrorCode(raw: String): CardFieldError? =
        when {
            raw.isBlank() -> null
            else -> {
                val digits = cleanNumber(raw)
                when {
                    digits == null -> CardFieldError.NON_DIGITS
                    !passesLuhn(digits) -> CardFieldError.INVALID_NUMBER
                    else -> null
                }
            }
        }

    fun numberError(raw: String): String? =
        when (numberErrorCode(raw)) {
            CardFieldError.NON_DIGITS -> "Digits only."
            CardFieldError.INVALID_NUMBER -> "Invalid card number."
            else -> null
        }

    /** Parse "MM/YY" or "MM/YYYY" to (month, full year); null when malformed. */
    fun parseExpiry(raw: String): Pair<Int, Int>? {
        val match = EXPIRY.matchEntire(raw) ?: return null
        val month = match.groupValues[1].toIntOrNull() ?: return null
        if (month !in 1..12) return null
        val yearRaw = match.groupValues[2].toIntOrNull() ?: return null
        val year = if (match.groupValues[2].length == 2) 2000 + yearRaw else yearRaw
        if (year < 2000 || year > 2100) return null
        return month to year
    }

    fun expiryErrorCode(
        raw: String,
        now: Calendar = Calendar.getInstance(),
    ): CardFieldError? {
        if (raw.isBlank()) return null
        val (month, year) = parseExpiry(raw) ?: return CardFieldError.INVALID_EXPIRY
        val nowYear = now.get(Calendar.YEAR)
        val nowMonth = now.get(Calendar.MONTH) + 1
        if (year < nowYear || (year == nowYear && month < nowMonth)) {
            return CardFieldError.EXPIRED
        }
        return null
    }

    fun expiryError(
        raw: String,
        now: Calendar = Calendar.getInstance(),
    ): String? =
        when (expiryErrorCode(raw, now)) {
            CardFieldError.INVALID_EXPIRY -> "Use MM/YY."
            CardFieldError.EXPIRED -> "Card expired."
            else -> null
        }

    fun cvcErrorCode(raw: String): CardFieldError? =
        when {
            raw.isBlank() -> null
            raw.length !in 3..4 || !DIGITS.matches(raw) -> CardFieldError.INVALID_CVC
            else -> null
        }

    fun cvcError(raw: String): String? =
        when (cvcErrorCode(raw)) {
            CardFieldError.INVALID_CVC -> "Enter 3–4 digits."
            else -> null
        }

    /** All three fields valid; returns the parsed card or null. */
    fun validCard(
        numberRaw: String,
        expiryRaw: String,
        cvcRaw: String,
    ): ValidCard? {
        val hasFieldError =
            numberErrorCode(numberRaw) != null ||
                expiryErrorCode(expiryRaw) != null ||
                cvcErrorCode(cvcRaw) != null
        val number = if (hasFieldError) null else cleanNumber(numberRaw)
        val expiry = if (number != null) parseExpiry(expiryRaw) else null
        // cvcErrorCode is null for a blank field by design (untouched shows no
        // inline error), so gate validity on the CVC length/digits directly.
        val cvcValid = cvcRaw.length in 3..4 && DIGITS.matches(cvcRaw)
        return if (number != null && expiry != null && cvcValid) {
            ValidCard(number, expiry.first, expiry.second, cvcRaw)
        } else {
            null
        }
    }
}
