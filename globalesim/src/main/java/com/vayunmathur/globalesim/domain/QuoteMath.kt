package com.vayunmathur.globalesim.domain

/**
 * Pure display math for the single-eSIM model. Integer cents only —
 * no float money anywhere. The server is authoritative; this is display-only.
 */
object QuoteMath {
    /**
     * Payment bounds on both rails, mirroring the server (which enforces them):
     * $10 minimum on the first top-up (before an eSIM exists), $5 minimum on
     * repeat top-ups once provisioned, and $20 maximum per payment.
     */
    const val FIRST_PAYMENT_MIN_CENTS = 1000L
    const val PAYMENT_MIN_CENTS = 500L
    const val PAYMENT_MAX_CENTS = 2000L

    /** Minimum top-up amount in cents: $5 once an eSIM exists, $10 before first provisioning. */
    fun minPaymentCents(hasProfile: Boolean): Long = if (hasProfile) PAYMENT_MIN_CENTS else FIRST_PAYMENT_MIN_CENTS

    private val AMOUNT = Regex("""^\$?\s*(\d{1,6})(?:[.,](\d{1,2}))?$""")

    fun formatCents(cents: Long): String {
        val neg = cents < 0
        val dollars = if (neg) -(cents / 100) else cents / 100
        val rem = (if (neg) -(cents % 100) else cents % 100).toString().padStart(2, '0')
        return "${if (neg) "-" else ""}$$dollars.$rem"
    }

    /**
     * Parse a typed dollar amount to cents with integer math: "12", "12.5",
     * "$12.50" and the decimal-comma "12,50" all work. Null when unparseable.
     */
    fun parseAmountCents(text: String): Long? {
        val match = AMOUNT.matchEntire(text.trim()) ?: return null
        val dollars = match.groupValues[1].toLong()
        val cents = match.groupValues[2].padEnd(2, '0').toLong()
        return dollars * 100 + cents
    }
}
