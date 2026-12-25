package com.vayunmathur.contacts.domain

/** Specific hardware or validation reason why a SIM/eSIM `EF_ADN` write was rejected. */
enum class SimWriteFailureReason {
    PHONE_REQUIRED,
    INVALID_PHONE,
    NAME_TOO_LONG,
    PHONE_TOO_LONG,
    STORAGE_FULL,
    NOT_WRITABLE,
    UNKNOWN,
}

/**
 * Pure SIM/eSIM `EF_ADN` field-constraint policy: dialable phone sanitization and validation,
 * 3GPP TS 23.038 GSM-7 vs UCS-2 alpha-tag byte-length calculation, pre-write capability checks,
 * and provider exception classification.
 */
object SimAdnPolicy {
    // 3GPP TS 23.038 §6.2.1 GSM 7-bit default alphabet (1 byte per character in EF_ADN).
    private const val GSM7_BASIC_CHARS: String =
        "@£\$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?¡" +
            "ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà"

    // 3GPP TS 23.038 §6.2.1.1 GSM 7-bit extension table (2 bytes per character: 0x1B + code).
    private const val GSM7_EXT_CHARS: String = "\u000C^{}\\[~]|€"

    private val GSM7_BASIC_SET: Set<Char> = GSM7_BASIC_CHARS.toSet()
    private val GSM7_EXT_SET: Set<Char> = GSM7_EXT_CHARS.toSet()

    /**
     * Strips SIM EF padding, whitespace, Unicode formatting/bidi marks, and visual phone
     * separators (`-`, `(`, `)`, `.`, `/`) while converting DTMF pause/wait (`p`/`w`) to
     * SIM ADN `,`/`;`. Non-dialable letters/symbols are preserved so [isDialablePhoneNumber]
     * can reject them cleanly instead of silently mangling invalid input.
     */
    fun sanitizePhoneNumber(raw: String): String {
        if (raw.isEmpty()) return ""
        val out = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch.isWhitespace() || isEfPadding(ch) || isSeparatorOrFormat(ch) -> continue
                ch == 'p' || ch == 'P' -> out.append(',')
                ch == 'w' || ch == 'W' -> out.append(';')
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    /**
     * True when [sanitized] is a non-empty dialable SIM `EF_ADN` phone number: only digits
     * `0-9`, `*`, `#`, `,`, `;`, an optional leading `+`, and at least one dialable digit/`*`/`#`.
     */
    fun isDialablePhoneNumber(sanitized: String): Boolean {
        if (sanitized.isEmpty()) return false
        var hasDialDigit = false
        for (i in sanitized.indices) {
            val ch = sanitized[i]
            when {
                ch in '0'..'9' || ch == '*' || ch == '#' -> hasDialDigit = true
                ch == '+' -> if (i != 0) return false
                ch == ',' || ch == ';' -> Unit
                else -> return false
            }
        }
        return hasDialDigit
    }

    /**
     * Encoded `EF_ADN` alpha-identifier byte length for [name] per 3GPP TS 31.102 Annex A:
     * - Pure GSM-7 names take 1 byte per basic char and 2 bytes per extension char.
     * - Any non-GSM-7 character (accented chars outside GSM-7, Cyrillic, Arabic, CJK, emoji)
     *   switches the entire field to UCS-2 (`0x80` prefix = 1 byte + 2 bytes per UTF-16 unit).
     */
    fun encodedNameByteLength(name: String): Int {
        if (name.isEmpty()) return 0
        var gsmBytes = 0
        for (ch in name) {
            when (ch) {
                in GSM7_BASIC_SET -> gsmBytes += 1
                in GSM7_EXT_SET -> gsmBytes += 2
                else -> return 1 + (name.length * 2)
            }
        }
        return gsmBytes
    }

    /**
     * Validates a SIM/eSIM `EF_ADN` insert or update before touching the provider.
     * Returns `null` when valid, or the specific [SimWriteFailureReason] when invalid.
     */
    fun validateWrite(
        name: String,
        sanitizedNumber: String,
        rawNumber: String,
        isInsert: Boolean,
        capabilities: SimAdnCapabilities?,
        requirePhoneNumber: Boolean,
        encodedNameLengthOverride: Int? = null,
    ): SimWriteFailureReason? =
        validateBasicFields(name, sanitizedNumber, rawNumber, requirePhoneNumber)
            ?: capabilities?.let { caps ->
                validateCapabilities(name, sanitizedNumber, isInsert, caps, encodedNameLengthOverride)
            }

    private fun validateBasicFields(
        name: String,
        sanitizedNumber: String,
        rawNumber: String,
        requirePhoneNumber: Boolean,
    ): SimWriteFailureReason? =
        when {
            name.isBlank() && sanitizedNumber.isBlank() ->
                when {
                    rawNumber.isNotBlank() -> SimWriteFailureReason.INVALID_PHONE
                    requirePhoneNumber -> SimWriteFailureReason.PHONE_REQUIRED
                    else -> SimWriteFailureReason.UNKNOWN
                }
            rawNumber.isNotBlank() && !isDialablePhoneNumber(sanitizedNumber) ->
                SimWriteFailureReason.INVALID_PHONE
            requirePhoneNumber && sanitizedNumber.isBlank() ->
                SimWriteFailureReason.PHONE_REQUIRED
            else -> null
        }

    private fun validateCapabilities(
        name: String,
        sanitizedNumber: String,
        isInsert: Boolean,
        caps: SimAdnCapabilities,
        encodedNameLengthOverride: Int?,
    ): SimWriteFailureReason? =
        when {
            !caps.isWritable -> SimWriteFailureReason.NOT_WRITABLE
            isInsert && caps.recordCount >= caps.maxRecords -> SimWriteFailureReason.STORAGE_FULL
            caps.phoneNumberMaxLength > 0 && sanitizedNumber.length > caps.phoneNumberMaxLength ->
                SimWriteFailureReason.PHONE_TOO_LONG
            caps.nameMaxLength > 0 && name.isNotEmpty() &&
                (encodedNameLengthOverride?.takeIf { it >= 0 } ?: encodedNameByteLength(name)) > caps.nameMaxLength ->
                SimWriteFailureReason.NAME_TOO_LONG
            else -> null
        }

    /** Maps a provider exception from `SimPhonebookContract` or `IccProvider` to a failure reason. */
    fun classifyProviderException(error: Throwable): SimWriteFailureReason {
        if (error is UnsupportedOperationException) return SimWriteFailureReason.NOT_WRITABLE
        val msg = error.message?.lowercase().orEmpty()
        val mentionsPhone = msg.containsAny(PHONE_KEYWORDS)
        val mentionsLength = msg.containsAny(LENGTH_KEYWORDS)
        return when {
            msg.containsAny(FULL_KEYWORDS) -> SimWriteFailureReason.STORAGE_FULL
            "name" in msg && mentionsLength -> SimWriteFailureReason.NAME_TOO_LONG
            mentionsPhone && mentionsLength -> SimWriteFailureReason.PHONE_TOO_LONG
            mentionsPhone && msg.containsAny(MISSING_KEYWORDS) -> SimWriteFailureReason.PHONE_REQUIRED
            mentionsPhone && msg.containsAny(INVALID_KEYWORDS) -> SimWriteFailureReason.INVALID_PHONE
            msg.containsAny(UNSUPPORTED_KEYWORDS) -> SimWriteFailureReason.NOT_WRITABLE
            else -> SimWriteFailureReason.UNKNOWN
        }
    }

    private fun String.containsAny(tokens: List<String>): Boolean = tokens.any { it in this }

    private val FULL_KEYWORDS = listOf("full", "capacity", "no space", "no free")
    private val PHONE_KEYWORDS = listOf("phone", "number")
    private val LENGTH_KEYWORDS = listOf("long", "length", "exceed", "max")
    private val MISSING_KEYWORDS = listOf("empty", "required", "blank", "missing")
    private val INVALID_KEYWORDS = listOf("invalid", "dial")
    private val UNSUPPORTED_KEYWORDS = listOf("not supported", "unsupported", "read-only", "not writable")

    private fun isEfPadding(ch: Char): Boolean = ch == '\u0000' || ch == '\u00FF' || ch == '\uFFFF'

    private fun isSeparatorOrFormat(ch: Char): Boolean =
        ch == '-' ||
            ch == '(' ||
            ch == ')' ||
            ch == '.' ||
            ch == '/' ||
            ch == '\u00A0' ||
            Character.getType(ch) == Character.FORMAT.toInt()
}
