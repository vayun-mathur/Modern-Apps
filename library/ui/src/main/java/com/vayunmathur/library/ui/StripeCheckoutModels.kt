package com.vayunmathur.library.ui

import java.net.URI
import java.net.URISyntaxException
import java.util.Calendar

/** Outcome reported by [StripeCheckoutSheet] and [rememberStripeCheckout]. */
sealed interface StripeCheckoutResult {
    /** PaymentIntent confirmed (`succeeded`, `requires_capture`, or `processing`). */
    data object Completed : StripeCheckoutResult

    /** User dismissed or canceled the checkout sheet before payment completed. */
    data object Canceled : StripeCheckoutResult

    /** Checkout could not start or failed with a user-facing [message]. */
    data class Failed(
        val message: String,
    ) : StripeCheckoutResult
}

/**
 * Input parameters for a single Stripe PaymentIntent confirmation.
 * Redacts [clientSecret] in [toString] so secrets never leak into logs.
 */
data class StripeCheckoutRequest(
    val clientSecret: String,
    val publishableKey: String,
    val merchantDisplayName: String,
    val payButtonLabel: String = "",
) {
    override fun toString(): String =
        "StripeCheckoutRequest(clientSecret=[REDACTED], publishableKey=${publishableKey.take(12)}…, " +
            "merchantDisplayName=$merchantDisplayName, payButtonLabel=$payButtonLabel)"
}

/**
 * Validated card details handed from [StripeCheckoutSheet] to the app's confirm callback.
 * Redacts [number], [cvc], and [postalCode] in [toString] so card data never leaks into logs.
 */
data class StripeCardSubmission(
    val number: String,
    val expMonth: Int,
    val expYear: Int,
    val cvc: String,
    val postalCode: String? = null,
) {
    override fun toString(): String {
        val postal = if (postalCode != null) "[REDACTED]" else "null"
        return "StripeCardSubmission(number=[REDACTED], expMonth=$expMonth, expYear=$expYear, " +
            "cvc=[REDACTED], postalCode=$postal)"
    }
}

/** Result returned by the app-provided `onConfirm` and `onCheckStatus` callbacks. */
sealed interface StripeCheckoutConfirmOutcome {
    /** PaymentIntent confirmed (`succeeded`, `requires_capture`, or `processing`). */
    data object Succeeded : StripeCheckoutConfirmOutcome

    /**
     * PaymentIntent requires an HTTPS 3DS / bank redirect challenge at [redirectUrl],
     * returning to [returnUrl]. Redacts query strings and fragments in [toString].
     */
    data class RequiresRedirect(
        val redirectUrl: String,
        val returnUrl: String,
    ) : StripeCheckoutConfirmOutcome {
        override fun toString(): String =
            "RequiresRedirect(redirectUrl=${redactUrlQuery(redirectUrl)}, " +
                "returnUrl=${redactUrlQuery(returnUrl)})"
    }

    /** Confirmation or status verification failed with a user-facing [message]. */
    data class Failed(
        val message: String,
    ) : StripeCheckoutConfirmOutcome
}

private fun redactUrlQuery(url: String): String {
    val cutIndex = url.indexOfAny(charArrayOf('?', '#'))
    return if (cutIndex >= 0) "${url.substring(0, cutIndex)}?[REDACTED]" else url
}

/** Pure UI-side credential, card form, and 3DS return-URL validation helpers for [StripeCheckoutSheet]. */
object StripeCheckoutFormValidation {
    private const val MIN_CARD_DIGITS = 13
    private const val MAX_CARD_DIGITS = 19
    private const val AMEX_CARD_DIGITS = 15
    private const val MIN_YEAR = 2000
    private const val MAX_YEAR = 2100
    private const val CENTURY_BASE = 2000
    private const val DEFAULT_HTTPS_PORT = 443
    private const val MAX_ERROR_MESSAGE_CHARS = 240
    private val PUBLISHABLE_KEY_REGEX = Regex("^pk_(?:live|test)_[A-Za-z0-9_]+$")
    private val CLIENT_SECRET_REGEX = Regex("^pi_[A-Za-z0-9]+_secret_[A-Za-z0-9]+$")

    /** Strict syntactic validation for Stripe credentials before opening [StripeCheckoutSheet]. */
    fun isValidRequest(
        clientSecret: String,
        publishableKey: String,
    ): Boolean = CLIENT_SECRET_REGEX.matches(clientSecret) && PUBLISHABLE_KEY_REGEX.matches(publishableKey)

    /** True when [digits] starts with an American Express prefix (`34` or `37`). */
    fun isAmexPrefix(digits: String): Boolean = digits.startsWith("34") || digits.startsWith("37")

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

    /** Formats card digits with 4-6-5 grouping for Amex and 4-digit groups for other cards. */
    fun formatCardNumber(raw: String): String {
        val digits = raw.filter { it in '0'..'9' }.take(MAX_CARD_DIGITS)
        if (digits.isEmpty()) return ""
        return if (isAmexPrefix(digits)) {
            val capped = digits.take(AMEX_CARD_DIGITS)
            buildString(capped.length + 2) {
                for (i in capped.indices) {
                    if (i == 4 || i == 10) append(' ')
                    append(capped[i])
                }
            }
        } else {
            digits.chunked(4).joinToString(" ")
        }
    }

    /**
     * Formats an `MM/YY` expiry field as the user types, automatically inserting `/` after 2 digits
     * while allowing backspacing cleanly across the slash.
     */
    fun formatExpiryInput(
        raw: String,
        previous: String = "",
    ): String {
        val digits = raw.filter { it in '0'..'9' }.take(4)
        val prevDigits = previous.filter { it in '0'..'9' }
        return when {
            digits.length <= 1 -> digits
            digits.length == 2 -> {
                val deletingSlash = previous == "$digits/"
                val typingForward = digits.length > prevDigits.length || raw.endsWith("/")
                if (!deletingSlash && typingForward) "$digits/" else digits
            }
            else -> "${digits.substring(0, 2)}/${digits.substring(2)}"
        }
    }

    /** Parses `MM/YY` or `MM/YYYY` into `(month, fullYear)` with month 1..12 and year 2000..2100. */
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
        return if (month != null && year != null && month in 1..12 && year in MIN_YEAR..MAX_YEAR) {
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

    /** True when [raw] is a valid CVC (4 digits for Amex, 3..4 digits otherwise). */
    fun isValidCvc(
        raw: String,
        cardDigits: String = "",
    ): Boolean {
        val trimmed = raw.trim()
        if (!trimmed.all { it in '0'..'9' }) return false
        return if (isAmexPrefix(cardDigits)) trimmed.length == 4 else trimmed.length in 3..4
    }

    /** Validates form values against `(nowYear, nowMonth)` and returns a [StripeCardSubmission], or null. */
    fun validateSubmission(
        numberRaw: String,
        expiryRaw: String,
        cvcRaw: String,
        postalCodeRaw: String? = null,
        nowYear: Int,
        nowMonth: Int,
    ): StripeCardSubmission? {
        val digits = numberRaw.filter { it != ' ' && it != '-' }
        if (!passesLuhn(digits)) return null
        val (month, year) = parseExpiry(expiryRaw) ?: return null
        if (isExpired(month, year, nowYear, nowMonth)) return null
        val cvc = cvcRaw.trim()
        if (!isValidCvc(cvc, digits)) return null
        val postal = postalCodeRaw?.trim()?.takeIf { it.isNotEmpty() }
        return StripeCardSubmission(
            number = digits,
            expMonth = month,
            expYear = year,
            cvc = cvc,
            postalCode = postal,
        )
    }

    /** Validates form values against the current calendar month. */
    fun validateSubmission(
        numberRaw: String,
        expiryRaw: String,
        cvcRaw: String,
        postalCodeRaw: String? = null,
    ): StripeCardSubmission? {
        val (nowYear, nowMonth) = currentYearMonth()
        return validateSubmission(numberRaw, expiryRaw, cvcRaw, postalCodeRaw, nowYear, nowMonth)
    }

    /** True when [url] is a well-formed `https://` URL with a non-blank host and no control chars. */
    fun isValidHttpsUrl(url: String?): Boolean {
        val uri = parseHttpsUri(url) ?: return false
        return !uri.host.isNullOrBlank()
    }

    /**
     * True when [candidateUrl] matches [returnUrl] on HTTPS scheme, host, effective port, and
     * normalized path (ignoring query parameters and fragments appended by Stripe).
     */
    fun matchesReturnUrl(
        candidateUrl: String?,
        returnUrl: String,
    ): Boolean {
        val candidate = parseHttpsUri(candidateUrl) ?: return false
        val expected = parseHttpsUri(returnUrl) ?: return false
        val candidatePort = if (candidate.port == -1) DEFAULT_HTTPS_PORT else candidate.port
        val expectedPort = if (expected.port == -1) DEFAULT_HTTPS_PORT else expected.port
        return candidate.host.equals(expected.host, ignoreCase = true) &&
            candidatePort == expectedPort &&
            normalizePath(candidate.path) == normalizePath(expected.path)
    }

    /** Strips control characters, trims, and bounds an error message with [fallback]. */
    fun sanitizeErrorMessage(
        raw: String?,
        fallback: String,
    ): String {
        val cleaned =
            raw
                ?.filter { !it.isISOControl() }
                ?.trim()
                ?.take(MAX_ERROR_MESSAGE_CHARS)
        return cleaned?.takeIf { it.isNotEmpty() } ?: fallback
    }

    internal fun currentYearMonth(): Pair<Int, Int> {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.YEAR) to (cal.get(Calendar.MONTH) + 1)
    }

    private fun parseHttpsUri(url: String?): URI? {
        if (url.isNullOrBlank() || url.any { it.isISOControl() }) return null
        val uri =
            try {
                URI(url)
            } catch (_: URISyntaxException) {
                return null
            }
        return if (uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()) uri else null
    }

    private fun normalizePath(path: String?): String {
        val nonNull = path.orEmpty()
        if (nonNull.isEmpty() || nonNull == "/") return "/"
        return nonNull.trimEnd('/')
    }
}
