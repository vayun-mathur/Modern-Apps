package com.vayunmathur.games.hub.intents

/**
 * Validated IPC contract for Games Hub's exported ContentProvider surface
 * ([com.vayunmathur.games.hub.provider.GamesHubProvider] and its legacy alias).
 *
 * Signature permissions prove only that the caller is signed by the Modern Apps
 * key. This contract narrows callers to the games namespace and validates/bounds
 * every identifier, text field, and numeric aggregate before it touches Room.
 */
object GamesHubIpcContract {
    private const val GAMES_PACKAGE_PREFIX = "com.vayunmathur.games"

    const val MAX_ID_LENGTH = 128
    const val MAX_PACKAGE_LENGTH = 256
    const val MAX_NAME_LENGTH = 200
    const val MAX_DESCRIPTION_LENGTH = 1_000
    const val MAX_VERSION_LENGTH = 64
    const val MAX_TIER_LENGTH = 32
    const val MAX_ICON_RES_LENGTH = 128
    const val MAX_XP_REWARD = 10_000
    const val DEFAULT_XP_REWARD = 25

    /** True when the caller is this process or a package in the `com.vayunmathur.games` namespace. */
    fun isAllowedCaller(
        callingUid: Int,
        myUid: Int,
        callingPackage: String?,
    ): Boolean {
        if (callingUid == myUid) return true
        return callingPackage == GAMES_PACKAGE_PREFIX ||
            callingPackage?.startsWith("$GAMES_PACKAGE_PREFIX.") == true
    }

    /**
     * Validates a required identifier (gameId, achievementId, sessionId).
     * Throws [IllegalStateException] when missing, blank, overlong, or containing
     * control characters, matching the provider's catch contract.
     */
    fun requireValidId(
        raw: String?,
        fieldName: String,
    ): String {
        val trimmed = raw?.trim()
        if (trimmed.isNullOrEmpty() || trimmed.length > MAX_ID_LENGTH || containsControlChars(trimmed)) {
            error("$fieldName missing or invalid")
        }
        return trimmed
    }

    /** Returns a validated identifier or null when missing/blank/invalid. */
    fun optionalValidId(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > MAX_ID_LENGTH || containsControlChars(trimmed)) {
            return null
        }
        return trimmed
    }

    /** Strips control characters and bounds an optional text value to [maxLength]. */
    fun sanitizeOptionalText(
        raw: String?,
        maxLength: Int,
    ): String? {
        val value = raw ?: return null
        val cleaned = value.filterNot { it.isISOControl() && it != '\n' && it != '\t' }
        return cleaned.take(maxLength)
    }

    /** Strips control characters and bounds a required text value, falling back when blank. */
    fun sanitizeRequiredText(
        raw: String?,
        fallback: String,
        maxLength: Int,
    ): String {
        val cleaned = sanitizeOptionalText(raw, maxLength)?.trim()
        return if (cleaned.isNullOrEmpty()) fallback.take(maxLength) else cleaned
    }

    /** Bounds XP rewards to non-negative values within [0, MAX_XP_REWARD]. */
    fun sanitizeXpReward(raw: Int?): Int = (raw ?: DEFAULT_XP_REWARD).coerceIn(0, MAX_XP_REWARD)

    /** Ensures target progress is at least 1 so division/progress ratios never fail. */
    fun sanitizeTargetProgress(raw: Int?): Int = (raw ?: 1).coerceAtLeast(1)

    /** Coerces progress or streak counts to non-negative values. */
    fun sanitizeNonNegativeInt(
        raw: Int?,
        defaultValue: Int = 0,
    ): Int = (raw ?: defaultValue).coerceAtLeast(0)

    /** Coerces optional duration values to non-negative milliseconds. */
    fun sanitizeOptionalDurationMs(raw: Long?): Long? = raw?.coerceAtLeast(0L)

    private fun containsControlChars(value: String): Boolean = value.any { it.isISOControl() }
}
