package com.vayunmathur.communicate.domain

/**
 * The user's call-blocking choices (issue #955). Both default to off, so
 * incoming calls ring exactly as before until the user opts in.
 *
 * @property blockHiddenNumbers reject calls whose caller id is withheld
 *   (no dialable number reaches the app).
 * @property blockUnsavedNumbers reject calls from a dialable number that is
 *   not saved in the user's contacts.
 */
data class CallBlockingSettings(
    val blockHiddenNumbers: Boolean = false,
    val blockUnsavedNumbers: Boolean = false,
) {
    /** Whether either blocking option is on. */
    val anyEnabled: Boolean get() = blockHiddenNumbers || blockUnsavedNumbers
}

/** Whether [number] carries no caller id at all (a hidden/private caller). */
fun isHiddenNumber(number: String?): Boolean = number.isNullOrBlank()

/**
 * Whether an incoming call should be blocked under [settings].
 *
 * @param number the caller's dialable number, or null/blank for a hidden caller.
 * @param isSavedContact whether [number] was found in the user's contacts.
 *   Callers pass false when contacts cannot be read, but a non-dialable peer
 *   (a Signal ACI, a WhatsApp `@lid`) is never treated as an unsaved number:
 *   it cannot be saved as a phone number, so blocking it here would block
 *   every such call regardless of the user's contacts.
 */
fun isCallBlocked(
    number: String?,
    isSavedContact: Boolean,
    settings: CallBlockingSettings,
    blockedNumbers: Set<String> = emptySet(),
): Boolean {
    if (isNumberBlocked(number, blockedNumbers)) return true
    if (!settings.anyEnabled) return false
    if (isHiddenNumber(number)) return settings.blockHiddenNumbers
    if (settings.blockUnsavedNumbers && !isSavedContact) {
        return dialableNumberOrNull(number.orEmpty()) != null
    }
    return false
}

/**
 * The canonical form of a dialable number for block-list matching: digits
 * only, reduced to the last ten digits when longer (dropping a country
 * code), or null when [number] is not a dialable phone number.
 */
fun canonicalNumber(number: String?): String? {
    val dialable = dialableNumberOrNull(number.orEmpty()) ?: return null
    val digits = dialable.filter { it.isDigit() }
    return if (digits.length > 10) digits.takeLast(10) else digits
}

/** Whether [number] matches an individually blocked number in [blockedNumbers]. */
fun isNumberBlocked(number: String?, blockedNumbers: Set<String>): Boolean {
    if (blockedNumbers.isEmpty()) return false
    val canonical = canonicalNumber(number) ?: return false
    return blockedNumbers.any { canonicalNumber(it) == canonical }
}
