package com.vayunmathur.auto.domain

/** Coarse relative-age bucket for car message & call timestamps. */
enum class RelativeTimeBucket {
    JUST_NOW,
    MINUTES,
    HOURS,
    OLDER,
}

/** Pure relative-time decomposition mapped to localized strings in the UI layer. */
data class RelativeTimeParts(
    val bucket: RelativeTimeBucket,
    val amount: Int = 0,
)

/** One conversation thread grouped from individual mirrored message entries. */
data class GroupedConversation<T>(
    val threadId: String,
    val latest: T,
    val recentMessages: List<T>,
    val unreadCount: Int,
)

/** One logical browse section (optional group header + items + grid vs list mode). */
data class MediaBrowseSection<T>(
    val title: String?,
    val items: List<T>,
    val useGrid: Boolean,
)

/**
 * Pure Kotlin formatting, grouping, monogram, dialer, and media-layout helpers
 * shared across Android Auto Media, Messaging, and Calling surfaces.
 */
object CarUiFormatters {
    private const val MINUTE_MS = 60_000L
    private const val HOUR_MS = 3_600_000L
    private const val DAY_MS = 86_400_000L
    private const val MAX_DTMF_DIGITS = 32

    /**
     * Extracts 1–2 uppercase monogram initials from [displayName] (e.g. `"Alex Morgan"` -> `"AM"`,
     * `"Sam"` -> `"S"`), or empty string when the label has no letters (e.g. raw phone number).
     */
    fun monogramInitials(displayName: String): String {
        val parts =
            displayName
                .trim()
                .split(' ', '\t', '-', '_')
                .mapNotNull { part -> part.firstOrNull { it.isLetter() }?.uppercaseChar() }
        return when {
            parts.isEmpty() -> ""
            parts.size == 1 -> parts[0].toString()
            else -> "${parts.first()}${parts.last()}"
        }
    }

    /**
     * Returns a deterministic palette index in `0 until paletteSize` for [seed] using
     * 32-bit FNV-1a hashing so contact avatars never shift color between sessions.
     */
    fun avatarColorIndex(
        seed: String,
        paletteSize: Int,
    ): Int {
        if (paletteSize <= 0) return 0
        val normalized = seed.trim().lowercase()
        var hash = 0x811C9DC5.toInt()
        for (ch in normalized) {
            hash = hash xor ch.code
            hash *= 0x01000193
        }
        return (hash and Int.MAX_VALUE) % paletteSize
    }

    /**
     * Returns a distinct deterministic accent ARGB for well-known messaging apps,
     * falling back to a hash-selected Coolwalk badge color for any other app.
     */
    fun messagingAppBadgeArgb(
        packageName: String,
        appLabel: String,
    ): Int {
        val pkg = packageName.lowercase()
        return when {
            pkg.contains("whatsapp") -> 0xFF25D366.toInt()
            pkg.contains("securesms") || pkg.contains("signal") -> 0xFF3A76F0.toInt()
            pkg.contains("telegram") -> 0xFF229ED9.toInt()
            pkg.contains("discord") -> 0xFF5865F2.toInt()
            pkg.contains("slack") -> 0xFF611F69.toInt()
            pkg.contains("communicate") -> 0xFF00897B.toInt()
            pkg.contains("messaging") || pkg.contains("mms") -> 0xFF1A73E8.toInt()
            else ->
                FALLBACK_APP_BADGE_COLORS[
                    avatarColorIndex(
                        pkg.ifBlank { appLabel },
                        FALLBACK_APP_BADGE_COLORS.size,
                    ),
                ]
        }
    }

    /** Computes the relative-time bucket between [timestampMs] and [nowMs]. */
    fun relativeTimeParts(
        timestampMs: Long,
        nowMs: Long,
    ): RelativeTimeParts? {
        if (timestampMs <= 0L) return null
        val diff = (nowMs - timestampMs).coerceAtLeast(0L)
        return when {
            diff < MINUTE_MS -> RelativeTimeParts(RelativeTimeBucket.JUST_NOW)
            diff < HOUR_MS -> RelativeTimeParts(RelativeTimeBucket.MINUTES, (diff / MINUTE_MS).toInt())
            diff < DAY_MS -> RelativeTimeParts(RelativeTimeBucket.HOURS, (diff / HOUR_MS).toInt())
            else -> RelativeTimeParts(RelativeTimeBucket.OLDER)
        }
    }

    /**
     * Groups newest-first [messages] by thread ID, keeping up to [maxLinesPerThread]
     * chronological preview messages per conversation card and tracking total unread count.
     */
    fun <T> groupConversations(
        messages: List<T>,
        threadIdOf: (T) -> String,
        maxLinesPerThread: Int = 3,
    ): List<GroupedConversation<T>> {
        if (messages.isEmpty()) return emptyList()
        val grouped = LinkedHashMap<String, MutableList<T>>()
        for (msg in messages) {
            val key = threadIdOf(msg).ifBlank { "single-${grouped.size}" }
            grouped.getOrPut(key) { mutableListOf() }.add(msg)
        }
        return grouped.map { (threadId, threadMessages) ->
            val latest = threadMessages.first()
            val preview = threadMessages.take(maxLinesPerThread.coerceAtLeast(1)).reversed()
            GroupedConversation(
                threadId = threadId,
                latest = latest,
                recentMessages = preview,
                unreadCount = threadMessages.size,
            )
        }
    }

    /** Formats a dialed phone string for readable car display while keeping `*`/`#` intact. */
    fun formatDialedNumber(raw: String): String {
        val clean = raw.trim()
        if (clean.isEmpty() || clean.contains('*') || clean.contains('#')) return clean
        val hasPlus = clean.startsWith('+')
        val digits = clean.filter { it.isDigit() }
        return when {
            hasPlus && digits.length == 11 && digits.startsWith("1") ->
                "+1 (${digits.substring(1, 4)}) ${digits.substring(4, 7)}-${digits.substring(7)}"
            !hasPlus && digits.length == 10 ->
                "(${digits.substring(0, 3)}) ${digits.substring(3, 6)}-${digits.substring(6)}"
            !hasPlus && digits.length == 7 ->
                "${digits.substring(0, 3)}-${digits.substring(3)}"
            !hasPlus && digits.length in 4..6 ->
                "${digits.substring(0, 3)}-${digits.substring(3)}"
            else -> clean
        }
    }

    /** Returns standard T9 keypad letters for one dialpad key. */
    fun t9Letters(digit: String): String =
        when (digit) {
            "2" -> "ABC"
            "3" -> "DEF"
            "4" -> "GHI"
            "5" -> "JKL"
            "6" -> "MNO"
            "7" -> "PQRS"
            "8" -> "TUV"
            "9" -> "WXYZ"
            "0" -> "+"
            else -> ""
        }

    /** Finds the first contact matching dialed [digits] by number substring or T9 name prefix. */
    fun <T> findMatchingContact(
        digits: String,
        contacts: List<T>,
        numberOf: (T) -> String,
        nameOf: (T) -> String,
    ): T? {
        val cleanDigits = digits.filter { it.isDigit() }
        if (cleanDigits.length < 3 || contacts.isEmpty()) return null
        contacts
            .firstOrNull { contact ->
                val contactDigits = numberOf(contact).filter { it.isDigit() }
                contactDigits.isNotEmpty() &&
                    (contactDigits.contains(cleanDigits) || cleanDigits.endsWith(contactDigits))
            }?.let { return it }
        return contacts.firstOrNull { contact ->
            toT9Digits(nameOf(contact)).startsWith(cleanDigits)
        }
    }

    /** Appends one valid DTMF symbol (`0-9`, `*`, `#`) to [current], bounded to [maxLen]. */
    fun appendDtmfDigit(
        current: String,
        digit: Char,
        maxLen: Int = MAX_DTMF_DIGITS,
    ): String {
        val valid = digit in '0'..'9' || digit == '*' || digit == '#'
        if (!valid || current.length >= maxLen) return current
        return current + digit
    }

    /** Maps each uppercase leading letter (`A`..`Z` or `#`) to its first index in [names]. */
    fun buildAlphabetIndex(names: List<String>): Map<Char, Int> {
        val out = LinkedHashMap<Char, Int>()
        names.forEachIndexed { index, name ->
            val first = name.trim().firstOrNull()?.uppercaseChar()
            val bucket = if (first != null && first in 'A'..'Z') first else '#'
            if (bucket !in out) out[bucket] = index
        }
        return out
    }

    /**
     * Groups browse items by consecutive `groupTitle` headers and decides grid vs list
     * rendering per section from explicit `MediaConstants` hints or an artwork heuristic.
     */
    fun <T> groupMediaBrowseItems(
        items: List<T>,
        groupTitleOf: (T) -> String?,
        preferGridOf: (T) -> Boolean?,
        hasArtworkOf: (T) -> Boolean,
        browsableOf: (T) -> Boolean,
    ): List<MediaBrowseSection<T>> {
        if (items.isEmpty()) return emptyList()
        val sections = mutableListOf<Pair<String?, MutableList<T>>>()
        for (item in items) {
            val group = groupTitleOf(item)?.trim()?.takeIf { it.isNotEmpty() }
            val last = sections.lastOrNull()
            if (last != null && last.first == group) {
                last.second.add(item)
            } else {
                sections.add(group to mutableListOf(item))
            }
        }
        return sections.map { (title, groupItems) ->
            val explicitHints = groupItems.mapNotNull(preferGridOf)
            val useGrid =
                when {
                    explicitHints.isNotEmpty() -> explicitHints.any { it }
                    groupItems.size >= 2 -> {
                        val artRatio = groupItems.count(hasArtworkOf).toFloat() / groupItems.size
                        val browseRatio = groupItems.count(browsableOf).toFloat() / groupItems.size
                        artRatio >= 0.5f && browseRatio >= 0.5f
                    }
                    else -> false
                }
            MediaBrowseSection(title = title, items = groupItems, useGrid = useGrid)
        }
    }

    private fun toT9Digits(text: String): String =
        buildString(text.length) {
            for (ch in text.uppercase()) {
                when (ch) {
                    in 'A'..'C' -> append('2')
                    in 'D'..'F' -> append('3')
                    in 'G'..'I' -> append('4')
                    in 'J'..'L' -> append('5')
                    in 'M'..'O' -> append('6')
                    in 'P'..'S' -> append('7')
                    in 'T'..'V' -> append('8')
                    in 'W'..'Z' -> append('9')
                }
            }
        }

    private val FALLBACK_APP_BADGE_COLORS =
        listOf(
            0xFF0277BD.toInt(),
            0xFF00838F.toInt(),
            0xFF558B2F.toInt(),
            0xFFD84315.toInt(),
            0xFF6A1B9A.toInt(),
            0xFF283593.toInt(),
        )
}
