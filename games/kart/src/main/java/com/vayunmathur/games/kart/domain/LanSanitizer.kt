package com.vayunmathur.games.kart.domain

/**
 * Pure validation and sanitization bounds for untrusted LAN controller data.
 *
 * Remote phones join over open Wi-Fi without pairing, so peer-supplied seat
 * ids, display names, and handshake payloads must be bounded before they reach
 * the native CSV bridge, UI text slots, or key storage.
 */
object LanSanitizer {
    /** Maximum length of a driver display name shown in lobby or standings UI. */
    const val MAX_DISPLAY_NAME_LENGTH = 32

    /** Maximum length of a remote seat id passed into the race grid or JNI bridge. */
    const val MAX_SEAT_ID_LENGTH = 64

    /** Maximum length of a sender id used as a key in device-key storage. */
    const val MAX_SENDER_ID_LENGTH = 128

    /** Upper bound on an encrypted PQC session secret payload accepted for unsealing. */
    const val MAX_SEALED_SECRET_BYTES = 16_384

    /** Maximum number of paired device keys retained in memory or prefs. */
    const val MAX_DEVICE_KEYS = 64

    /** Maximum inbound TCP accepts tolerated per second before shedding connections. */
    const val MAX_ACCEPTS_PER_SECOND = 16

    /** Maximum length of a track label advertised in the LAN beacon TXT record. */
    const val MAX_TRACK_NAME_LENGTH = 48

    private val FORBIDDEN_SEAT_CHARS = setOf(',', '"', '{', '}', '[', ']', '\\')

    /**
     * Strips control and bidi-override characters, collapses runs of whitespace,
     * and caps [raw] to [MAX_DISPLAY_NAME_LENGTH]; returns [fallback] if blank.
     */
    fun sanitizeDisplayName(
        raw: String,
        fallback: String,
    ): String {
        val cleaned =
            buildString(raw.length.coerceAtMost(MAX_DISPLAY_NAME_LENGTH)) {
                var lastWasSpace = false
                for (ch in raw) {
                    if (isControlOrBidi(ch)) continue
                    if (ch.isWhitespace()) {
                        if (isNotEmpty() && !lastWasSpace) {
                            append(' ')
                            lastWasSpace = true
                        }
                    } else {
                        append(ch)
                        lastWasSpace = false
                    }
                    if (length >= MAX_DISPLAY_NAME_LENGTH) break
                }
            }.trim()
        return cleaned.ifBlank { fallback }
    }

    /**
     * Returns true when [seatId] is safe to include in the native race CSV and
     * standings JSON without splitting seats, spoofing AI karts (`ai-*`), or
     * injecting JSON delimiters or control characters.
     */
    fun isValidRemoteSeatId(seatId: String): Boolean {
        if (seatId.isBlank() || seatId.length > MAX_SEAT_ID_LENGTH) return false
        if (seatId != seatId.trim()) return false
        if (seatId.startsWith("ai-")) return false
        return seatId.none { ch -> isControlOrBidi(ch) || ch in FORBIDDEN_SEAT_CHARS }
    }

    /**
     * Validates a peer [senderId] before using it as a cache/storage key.
     * Returns the trimmed id or null when blank, oversized, or containing
     * control/bidi characters.
     */
    fun sanitizeSenderId(senderId: String): String? {
        val trimmed = senderId.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_SENDER_ID_LENGTH) return null
        if (trimmed.any(::isControlOrBidi)) return null
        return trimmed
    }

    /** Caps and strips control/bidi characters from a beacon track label. */
    fun sanitizeTrackName(
        raw: String,
        fallback: String,
    ): String {
        val cleaned =
            raw
                .filterNot(::isControlOrBidi)
                .trim()
                .take(MAX_TRACK_NAME_LENGTH)
        return cleaned.ifBlank { fallback }
    }

    private fun isControlOrBidi(ch: Char): Boolean {
        if (ch.isISOControl()) return true
        val code = ch.code
        return code in 0x202A..0x202E ||
            code in 0x2066..0x2069 ||
            code == 0x200E ||
            code == 0x200F
    }
}
