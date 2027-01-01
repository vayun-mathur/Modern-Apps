package com.vayunmathur.fooddelivery.domain

import java.util.Locale

/** Formats integer minor-unit cents into US dollar display strings. */
object MoneyFormat {
    private const val CENTS_PER_DOLLAR = 100.0

    fun formatCents(cents: Int): String = formatCents(cents.toLong())

    fun formatCents(cents: Long): String {
        val dollars = kotlin.math.abs(cents) / CENTS_PER_DOLLAR
        return if (cents < 0L) {
            "-$%.2f".format(Locale.US, dollars)
        } else {
            "$%.2f".format(Locale.US, dollars)
        }
    }
}
