package com.vayunmathur.wallet.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Category filter chips on the Wallet Passes list screen. */
enum class PassFilter {
    ALL,
    BOARDING_PASS,
    EVENT_TICKET,
    TRANSIT,
    STORE_CARD,
    COUPON,
    EXPIRED,
}

/** Deterministic countdown/expiry badge state for one pass at a given timestamp. */
sealed interface PassCountdown {
    /** Expiration date is in the past. */
    data object Expired : PassCountdown

    /** Relevant date (or expiration date) falls on today's calendar day. */
    data object Today : PassCountdown

    /** Relevant date (or expiration date) falls on tomorrow's calendar day. */
    data object Tomorrow : PassCountdown

    /** Relevant date (or expiration date) is [days] days in the future (`>= 2`). */
    data class InDays(
        val days: Int,
    ) : PassCountdown
}

/** Pure query projection over a pass record for search, filter, and sorting. */
data class PassQueryItem<T>(
    val value: T,
    val kind: String,
    val isPinned: Boolean,
    val relevantDate: String,
    val expirationDate: String,
    val searchableText: String,
)

/**
 * Computes a concise countdown/expiry badge for [relevantDate] / [expirationDate] at [nowMs].
 * Returns null when the pass has neither date set.
 */
fun computePassCountdown(
    relevantDate: String,
    expirationDate: String,
    nowMs: Long,
): PassCountdown? {
    if (isExpired(expirationDate, nowMs)) return PassCountdown.Expired
    val targetMs = isoToEpochMs(relevantDate) ?: isoToEpochMs(expirationDate) ?: return null
    val today = Instant.ofEpochMilli(nowMs).atOffset(ZoneOffset.UTC).toLocalDate()
    val targetDay = Instant.ofEpochMilli(targetMs).atOffset(ZoneOffset.UTC).toLocalDate()
    val days = ChronoUnit.DAYS.between(today, targetDay).toInt()
    return when {
        days < 0 -> if (expirationDate.isBlank()) null else PassCountdown.Expired
        days == 0 -> PassCountdown.Today
        days == 1 -> PassCountdown.Tomorrow
        else -> PassCountdown.InDays(days)
    }
}

/** Parses a `YYYY-MM-DD` date input into an end-of-day ISO timestamp, or null when invalid. */
fun parseUserExpiryDate(input: String): String? {
    val text = input.trim()
    if (text.isEmpty()) return ""
    val date = runCatching { LocalDate.parse(text) }.getOrNull() ?: return null
    return "${date}T23:59:59Z"
}

/** Extracts `YYYY-MM-DD` from an ISO timestamp for editing, or empty string. */
fun isoToDateInput(iso: String): String =
    iso
        .trim()
        .take(10)
        .takeIf { runCatching { LocalDate.parse(it) }.isSuccess }
        .orEmpty()

/**
 * Filters and orders passes: applies [filter], [hideExpired], and case-insensitive
 * token [query], then orders pinned passes first, non-expired before expired, and
 * upcoming relevant dates ascending.
 */
fun <T> filterAndOrderPasses(
    items: List<PassQueryItem<T>>,
    query: String,
    filter: PassFilter,
    hideExpired: Boolean,
    nowMs: Long,
): List<T> {
    val tokens =
        query
            .trim()
            .lowercase(Locale.US)
            .split(Regex("""\s+"""))
            .filter { it.isNotEmpty() }
    val filtered =
        items.filter { item ->
            matchesPassFilter(item, filter, hideExpired, nowMs) && matchesQueryTokens(item.searchableText, tokens)
        }
    return filtered
        .sortedWith(
            compareBy(
                { if (it.isPinned) 0 else 1 },
                { if (isExpired(it.expirationDate, nowMs)) 1 else 0 },
                { isoToEpochMs(it.relevantDate) ?: Long.MAX_VALUE },
            ),
        ).map { it.value }
}

private fun <T> matchesPassFilter(
    item: PassQueryItem<T>,
    filter: PassFilter,
    hideExpired: Boolean,
    nowMs: Long,
): Boolean {
    val expired = isExpired(item.expirationDate, nowMs)
    if (hideExpired && filter != PassFilter.EXPIRED && expired) return false
    return when (filter) {
        PassFilter.ALL -> true
        PassFilter.BOARDING_PASS -> item.kind == PassKind.BOARDING_PASS.name
        PassFilter.EVENT_TICKET -> item.kind == PassKind.EVENT_TICKET.name
        PassFilter.TRANSIT -> item.kind == PassKind.GENERIC.name
        PassFilter.STORE_CARD -> item.kind == PassKind.STORE_CARD.name
        PassFilter.COUPON -> item.kind == PassKind.COUPON.name
        PassFilter.EXPIRED -> expired
    }
}

private fun matchesQueryTokens(
    searchableText: String,
    tokens: List<String>,
): Boolean {
    if (tokens.isEmpty()) return true
    val hay = searchableText.lowercase(Locale.US)
    return tokens.all { token -> hay.contains(token) }
}

/**
 * Orders passes with pinned passes first, then non-expired before expired,
 * then relevant date ascending.
 */
fun <T> orderPassesWithPins(
    items: List<T>,
    isPinned: (T) -> Boolean,
    relevantDate: (T) -> String,
    expirationDate: (T) -> String,
    nowMs: Long,
): List<T> =
    items.sortedWith(
        compareBy(
            { if (isPinned(it)) 0 else 1 },
            { if (isExpired(expirationDate(it), nowMs)) 1 else 0 },
            { isoToEpochMs(relevantDate(it)) ?: Long.MAX_VALUE },
        ),
    )

/** Builds a clean plain-text summary for sharing non-`.pkpass` passes (loyalty / BCBP). */
fun formatPassShareText(
    title: String,
    organization: String,
    barcodeMessage: String,
    fields: List<PassField>,
    balance: String = "",
    notes: String = "",
): String =
    buildString {
        appendLine(title.ifBlank { organization })
        if (organization.isNotBlank() && !organization.equals(title, ignoreCase = true)) {
            appendLine(organization)
        }
        if (balance.isNotBlank()) appendLine("Balance: $balance")
        fields.forEach { field ->
            if (field.value.isNotBlank()) {
                val line = if (field.label.isNotBlank()) "${field.label}: ${field.value}" else field.value
                appendLine(line)
            }
        }
        if (barcodeMessage.isNotBlank()) appendLine("Code: $barcodeMessage")
        if (notes.isNotBlank()) appendLine("Notes: $notes")
    }.trim()
