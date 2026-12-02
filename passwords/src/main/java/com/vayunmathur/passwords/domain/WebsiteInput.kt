package com.vayunmathur.passwords.domain

import com.vayunmathur.passwords.data.Password

/** Outcome of merging text typed into the website field into a draft. */
sealed interface PendingWebsite {
    /** Nothing pending, or the pending value was merged into [password]. */
    data class Accepted(val password: Password) : PendingWebsite

    /** The pending value cannot be a website; [input] is the trimmed text to show back. */
    data class Rejected(val input: String) : PendingWebsite
}

/**
 * Merges [rawInput] (the website field's not-yet-committed text) into this draft.
 *
 * The field keeps its text in local UI state until it is committed, so the
 * explicit add actions — the IME Send action and the field's trailing + icon —
 * must go through here; Save deliberately does not commit pending text. Accepting is
 * deliberately broad: a scheme-less host such as `example.com` is a valid website
 * (the detail screen adds `https://` when opening it and [DomainMatch] strips the
 * scheme when matching), and a full URL is stored as typed. Only text that cannot
 * be a host at all — whitespace inside it, or a scheme with no host after it — is
 * [PendingWebsite.Rejected], so the caller can surface it instead of dropping it.
 */
fun Password.withPendingWebsite(rawInput: String): PendingWebsite {
    val candidate = rawInput.trim()
    if (candidate.isEmpty()) return PendingWebsite.Accepted(this)
    if (!isPlausibleWebsite(candidate)) return PendingWebsite.Rejected(candidate)
    if (candidate in websites) return PendingWebsite.Accepted(this)
    return PendingWebsite.Accepted(copy(websites = websites + candidate))
}

/** True for text that can be stored as a website; see [withPendingWebsite]. */
fun isPlausibleWebsite(candidate: String): Boolean {
    if (candidate.any { it.isWhitespace() }) return false
    val host = candidate.substringAfter("://").substringBefore('/').substringBefore('?')
    return host.isNotEmpty()
}
