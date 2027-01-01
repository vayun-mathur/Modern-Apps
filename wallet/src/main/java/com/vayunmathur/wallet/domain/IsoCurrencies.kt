package com.vayunmathur.wallet.domain

import java.util.Currency
import java.util.Locale

/** One ISO-4217 currency option for structured gift card and loyalty balances. */
data class IsoCurrency(
    val code: String,
    val symbol: String,
    val name: String,
)

/**
 * International ISO-4217 currency catalog and strict numeric balance validation.
 * Defaults to the user's locale currency via `Currency.getInstance(Locale.getDefault())`.
 */
object IsoCurrencies {
    private val AMOUNT_REGEX = Regex("""^\d+(\.\d{1,2})?$""")

    /** Broad international set of ISO-4217 currencies. */
    val all: List<IsoCurrency> =
        listOf(
            IsoCurrency("USD", "$", "US Dollar"),
            IsoCurrency("EUR", "€", "Euro"),
            IsoCurrency("GBP", "£", "British Pound"),
            IsoCurrency("AED", "AED", "UAE Dirham"),
            IsoCurrency("INR", "₹", "Indian Rupee"),
            IsoCurrency("CAD", "CA$", "Canadian Dollar"),
            IsoCurrency("AUD", "A$", "Australian Dollar"),
            IsoCurrency("JPY", "¥", "Japanese Yen"),
            IsoCurrency("CHF", "CHF", "Swiss Franc"),
            IsoCurrency("SGD", "S$", "Singapore Dollar"),
            IsoCurrency("CNY", "¥", "Chinese Yuan"),
            IsoCurrency("HKD", "HK$", "Hong Kong Dollar"),
            IsoCurrency("KRW", "₩", "South Korean Won"),
            IsoCurrency("PLN", "zł", "Polish Zloty"),
            IsoCurrency("SEK", "kr", "Swedish Krona"),
            IsoCurrency("NOK", "kr", "Norwegian Krone"),
            IsoCurrency("DKK", "kr", "Danish Krone"),
            IsoCurrency("BRL", "R$", "Brazilian Real"),
            IsoCurrency("MXN", "MX$", "Mexican Peso"),
            IsoCurrency("SAR", "SAR", "Saudi Riyal"),
            IsoCurrency("QAR", "QAR", "Qatari Riyal"),
            IsoCurrency("NZD", "NZ$", "New Zealand Dollar"),
            IsoCurrency("ZAR", "R", "South African Rand"),
            IsoCurrency("TRY", "₺", "Turkish Lira"),
            IsoCurrency("THB", "฿", "Thai Baht"),
            IsoCurrency("MYR", "RM", "Malaysian Ringgit"),
            IsoCurrency("IDR", "Rp", "Indonesian Rupiah"),
            IsoCurrency("PHP", "₱", "Philippine Peso"),
            IsoCurrency("VND", "₫", "Vietnamese Dong"),
            IsoCurrency("ILS", "₪", "Israeli New Shekel"),
            IsoCurrency("CZK", "Kč", "Czech Koruna"),
            IsoCurrency("HUF", "Ft", "Hungarian Forint"),
            IsoCurrency("RON", "lei", "Romanian Leu"),
            IsoCurrency("CLP", "CLP$", "Chilean Peso"),
            IsoCurrency("COP", "COP$", "Colombian Peso"),
            IsoCurrency("PEN", "S/", "Peruvian Sol"),
            IsoCurrency("TWD", "NT$", "New Taiwan Dollar"),
            IsoCurrency("PKR", "Rs", "Pakistani Rupee"),
            IsoCurrency("EGP", "E£", "Egyptian Pound"),
            IsoCurrency("NGN", "₦", "Nigerian Naira"),
            IsoCurrency("KES", "KSh", "Kenyan Shilling"),
        )

    private val byCodeMap: Map<String, IsoCurrency> = all.associateBy { it.code }

    /** Resolves a currency by ISO-4217 [code] (case-insensitive), or null when unlisted. */
    fun byCode(code: String): IsoCurrency? = byCodeMap[code.trim().uppercase(Locale.US)]

    /**
     * Resolves the default ISO-4217 currency code for [locale], falling back cleanly
     * to `"USD"` if the locale has no mapped currency.
     */
    fun defaultCurrencyCode(locale: Locale = Locale.getDefault()): String {
        val code = runCatching { Currency.getInstance(locale).currencyCode }.getOrNull()
        return if (code != null && byCode(code) != null) code else "USD"
    }

    /** True when [input] is blank or a clean non-negative decimal with at most 2 fraction digits. */
    fun isValidNumericAmount(input: String): Boolean {
        val trimmed = input.trim()
        return trimmed.isEmpty() || AMOUNT_REGEX.matches(trimmed)
    }

    /** Formats [amount] with [currencyCode] (e.g. `"EUR 25.00"`), or returns empty string when blank. */
    fun formatBalance(
        currencyCode: String,
        amount: String,
    ): String {
        val cleanAmount = amount.trim()
        if (cleanAmount.isEmpty()) return ""
        val cleanCode = currencyCode.trim().uppercase(Locale.US)
        return if (cleanCode.isEmpty()) cleanAmount else "$cleanCode $cleanAmount"
    }
}
