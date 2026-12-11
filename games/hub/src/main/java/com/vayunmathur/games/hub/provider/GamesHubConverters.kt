package com.vayunmathur.games.hub.provider

import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import com.vayunmathur.games.hub.data.GamesHubRepository
import com.vayunmathur.games.hub.data.entities.AchievementDefEntity
import com.vayunmathur.games.hub.data.entities.AchievementProgressEntity
import com.vayunmathur.games.hub.data.entities.DailyStreakEntity
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.data.entities.PlaySessionEntity
import com.vayunmathur.games.hub.intents.GamesHubIpcContract
import com.vayunmathur.sdk.games.GameHubContract

internal const val DEFAULT_XP_REWARD = GamesHubIpcContract.DEFAULT_XP_REWARD

/** Contract column first, legacy snake_case fallback second. */
internal fun ContentValues.gameString(contractKey: String, legacyKey: String): String? =
    getAsString(contractKey) ?: getAsString(legacyKey)

internal fun ContentValues.gameLong(contractKey: String, legacyKey: String): Long? =
    getAsLong(contractKey) ?: getAsLong(legacyKey)

internal fun ContentValues.gameInt(contractKey: String, legacyKey: String): Int? =
    getAsInteger(contractKey) ?: getAsInteger(legacyKey)

internal fun valuesToGame(v: ContentValues, uri: Uri): HubGameEntity {
    val segGameId = uri.pathSegments.getOrNull(1)
    val gameId = GamesHubIpcContract.requireValidId(
        v.gameString(GameHubContract.Games.GAME_ID, "game_id") ?: segGameId,
        "gameId",
    )
    return HubGameEntity(
        gameId = gameId,
        packageName = GamesHubIpcContract.sanitizeRequiredText(
            v.gameString(GameHubContract.Games.PACKAGE_NAME, "package_name"),
            fallback = "unknown",
            maxLength = GamesHubIpcContract.MAX_PACKAGE_LENGTH,
        ),
        displayName = GamesHubIpcContract.sanitizeRequiredText(
            v.gameString(GameHubContract.Games.DISPLAY_NAME, "display_name"),
            fallback = gameId,
            maxLength = GamesHubIpcContract.MAX_NAME_LENGTH,
        ),
        description = GamesHubIpcContract.sanitizeOptionalText(
            v.gameString(GameHubContract.Games.DESCRIPTION, "description"),
            GamesHubIpcContract.MAX_DESCRIPTION_LENGTH,
        ),
        versionName = GamesHubIpcContract.sanitizeOptionalText(
            v.gameString(GameHubContract.Games.VERSION_NAME, "version_name"),
            GamesHubIpcContract.MAX_VERSION_LENGTH,
        ),
        versionCode = v.gameLong(GameHubContract.Games.VERSION_CODE, "version_code"),
        registeredAt = v.gameLong(GameHubContract.Games.REGISTERED_AT, "registered_at")
            ?: System.currentTimeMillis(),
        lastSeenAt = v.gameLong(GameHubContract.Games.LAST_SEEN_AT, "last_seen_at")
            ?: System.currentTimeMillis()
    )
}

internal suspend fun valuesToGameMerged(
    v: ContentValues,
    uri: Uri,
    repo: GamesHubRepository,
): HubGameEntity {
    val gameId = GamesHubIpcContract.requireValidId(
        v.gameString(GameHubContract.Games.GAME_ID, "game_id") ?: uri.pathSegments.getOrNull(1),
        "gameId",
    )
    val existing = repo.games.getGame(gameId)
    if (existing == null) return valuesToGame(v, uri)
    return existing.copy(
        packageName = GamesHubIpcContract.sanitizeOptionalText(
            v.gameString(GameHubContract.Games.PACKAGE_NAME, "package_name"),
            GamesHubIpcContract.MAX_PACKAGE_LENGTH,
        )?.takeIf { it.isNotBlank() } ?: existing.packageName,
        displayName = GamesHubIpcContract.sanitizeOptionalText(
            v.gameString(GameHubContract.Games.DISPLAY_NAME, "display_name"),
            GamesHubIpcContract.MAX_NAME_LENGTH,
        )?.takeIf { it.isNotBlank() } ?: existing.displayName,
        description = GamesHubIpcContract.sanitizeOptionalText(
            v.gameString(GameHubContract.Games.DESCRIPTION, "description"),
            GamesHubIpcContract.MAX_DESCRIPTION_LENGTH,
        ) ?: existing.description,
        versionName = GamesHubIpcContract.sanitizeOptionalText(
            v.gameString(GameHubContract.Games.VERSION_NAME, "version_name"),
            GamesHubIpcContract.MAX_VERSION_LENGTH,
        ) ?: existing.versionName,
        versionCode = v.gameLong(GameHubContract.Games.VERSION_CODE, "version_code")
            ?: existing.versionCode,
        lastSeenAt = v.gameLong(GameHubContract.Games.LAST_SEEN_AT, "last_seen_at")
            ?: System.currentTimeMillis()
    )
}

internal suspend fun ensureGameExists(gameId: String, repo: GamesHubRepository) {
    val validGameId = GamesHubIpcContract.requireValidId(gameId, "gameId")
    if (repo.games.getGame(validGameId) == null) {
        repo.games.upsertGame(
            HubGameEntity(
                gameId = validGameId,
                packageName = "unknown",
                displayName = validGameId.replaceFirstChar { it.uppercase() },
                lastSeenAt = System.currentTimeMillis()
            )
        )
    }
}

internal fun valuesToAchievementDef(v: ContentValues, uri: Uri): AchievementDefEntity {
    val segGameId = uri.pathSegments.getOrNull(1)
    val gameId = GamesHubIpcContract.requireValidId(
        v.gameString(GameHubContract.AchievementDefs.GAME_ID, "game_id") ?: segGameId,
        "gameId",
    )
    val achId = GamesHubIpcContract.requireValidId(
        v.gameString(GameHubContract.AchievementDefs.ACHIEVEMENT_ID, "achievement_id"),
        "achievement_id",
    )
    val cols = GameHubContract.AchievementDefs
    return AchievementDefEntity(
        gameId = gameId,
        achievementId = achId,
        name = GamesHubIpcContract.sanitizeRequiredText(
            v.gameString(cols.NAME, "name"),
            fallback = achId,
            maxLength = GamesHubIpcContract.MAX_NAME_LENGTH,
        ),
        description = GamesHubIpcContract.sanitizeOptionalText(
            v.gameString(cols.DESCRIPTION, "description"),
            GamesHubIpcContract.MAX_DESCRIPTION_LENGTH,
        ) ?: "",
        xpReward = GamesHubIpcContract.sanitizeXpReward(v.gameInt(cols.XP_REWARD, "xp_reward")),
        targetProgress = GamesHubIpcContract.sanitizeTargetProgress(
            v.gameInt(cols.TARGET_PROGRESS, "target_progress"),
        ),
        isSecret = (v.gameInt(cols.IS_SECRET, "is_secret") ?: 0) == 1,
        tier = GamesHubIpcContract.sanitizeRequiredText(
            v.gameString(cols.TIER, "tier"),
            fallback = "BRONZE",
            maxLength = GamesHubIpcContract.MAX_TIER_LENGTH,
        ),
        iconResName = GamesHubIpcContract.sanitizeOptionalText(
            v.gameString(cols.ICON_RES_NAME, "icon_res_name"),
            GamesHubIpcContract.MAX_ICON_RES_LENGTH,
        )
    )
}

internal fun valuesToProgress(v: ContentValues, uri: Uri): AchievementProgressEntity {
    val (segGameId, segAchId) = progressUriIds(uri)
    val cols = GameHubContract.AchievementProgressCols
    val gameId = GamesHubIpcContract.requireValidId(
        v.gameString(cols.GAME_ID, "game_id") ?: segGameId,
        "gameId",
    )
    val achId = GamesHubIpcContract.requireValidId(
        v.gameString(cols.ACHIEVEMENT_ID, "achievement_id") ?: segAchId,
        "achievementId",
    )
    val isUnlocked = progressUnlocked(v)
    return AchievementProgressEntity(
        gameId = gameId,
        achievementId = achId,
        progress = GamesHubIpcContract.sanitizeNonNegativeInt(
            v.gameInt(cols.PROGRESS, "progress"),
            defaultValue = if (isUnlocked) 1 else 0,
        ),
        isUnlocked = isUnlocked,
        unlockedAt = progressUnlockedAt(v, isUnlocked),
        lastUpdated = v.gameLong(cols.LAST_UPDATED, "last_updated")
            ?: System.currentTimeMillis()
    )
}

internal fun progressUriIds(uri: Uri): Pair<String?, String?> {
    val segs = uri.pathSegments
    val segAchId = when {
        segs.size >= 4 && segs[2] == "progress" -> segs[3]
        segs.size == 3 && segs[1] != "defs" && segs[1] != "progress" -> segs[2]
        else -> null
    }
    return segs.getOrNull(1) to segAchId
}

internal fun progressUnlocked(v: ContentValues): Boolean {
    val legacyUnlocked = v.getAsInteger("unlocked")
    if (legacyUnlocked != null) return legacyUnlocked == 1
    if (v.containsKey(GameHubContract.AchievementProgressCols.IS_UNLOCKED)) {
        return (v.getAsInteger(GameHubContract.AchievementProgressCols.IS_UNLOCKED) ?: 0) == 1
    }
    return false
}

internal fun progressUnlockedAt(v: ContentValues, isUnlocked: Boolean): Long? {
    val cols = GameHubContract.AchievementProgressCols
    return v.gameLong(cols.UNLOCKED_AT, "unlocked_at")
        ?: if (isUnlocked) System.currentTimeMillis() else null
}

internal fun valuesToSession(v: ContentValues, uri: Uri): PlaySessionEntity {
    val segGameId = uri.pathSegments.getOrNull(1)
    val segSessionId = uri.pathSegments.getOrNull(2)
    val cols = GameHubContract.Sessions
    return PlaySessionEntity(
        gameId = GamesHubIpcContract.requireValidId(
            v.gameString(cols.GAME_ID, "game_id") ?: segGameId,
            "gameId",
        ),
        sessionId = GamesHubIpcContract.requireValidId(
            v.gameString(cols.SESSION_ID, "session_id") ?: segSessionId,
            "sessionId",
        ),
        startTime = v.gameLong(cols.START_TIME, "start_time")
            ?: System.currentTimeMillis(),
        endTime = v.gameLong(cols.END_TIME, "end_time"),
        durationMs = GamesHubIpcContract.sanitizeOptionalDurationMs(
            v.gameLong(cols.DURATION_MS, "duration_ms"),
        )
    )
}

internal fun valuesToStreak(v: ContentValues, uri: Uri): DailyStreakEntity {
    val segGameId = uri.pathSegments.getOrNull(1)
    val cols = GameHubContract.Streaks
    return DailyStreakEntity(
        gameId = GamesHubIpcContract.requireValidId(
            v.gameString(cols.GAME_ID, "game_id") ?: segGameId,
            "gameId",
        ),
        currentStreak = GamesHubIpcContract.sanitizeNonNegativeInt(
            v.gameInt(cols.CURRENT_STREAK, "current_streak"),
        ),
        longestStreak = GamesHubIpcContract.sanitizeNonNegativeInt(
            v.gameInt(cols.LONGEST_STREAK, "longest_streak"),
        ),
        lastCompletedDay = v.gameLong(cols.LAST_COMPLETED_DAY, "last_completed_day") ?: 0L,
        lastUpdated = v.gameLong(cols.LAST_UPDATED, "last_updated")
            ?: System.currentTimeMillis()
    )
}

internal fun cursorFromStreaks(streaks: List<DailyStreakEntity>): MatrixCursor {
    val c = MatrixCursor(
        arrayOf(
            "game_id",
            "current_streak",
            "longest_streak",
            "last_completed_day",
            "last_updated",
        )
    )
    for (s in streaks) {
        c.addRow(
            arrayOf<Any?>(
                s.gameId,
                s.currentStreak,
                s.longestStreak,
                s.lastCompletedDay,
                s.lastUpdated,
            )
        )
    }
    return c
}

internal fun cursorFromGames(games: List<HubGameEntity>): MatrixCursor {
    val c = MatrixCursor(
        arrayOf(
            "game_id",
            "package_name",
            "display_name",
            "description",
            "version_name",
            "version_code",
            "registered_at",
            "last_seen_at",
            "last_played_at",
            "total_playtime_ms",
            "total_sessions",
        )
    )
    for (g in games) {
        c.addRow(
            arrayOf<Any?>(
                g.gameId,
                g.packageName,
                g.displayName,
                g.description,
                g.versionName,
                g.versionCode,
                g.registeredAt,
                g.lastSeenAt,
                g.lastPlayedAt,
                g.totalPlaytimeMs,
                g.totalSessions,
            )
        )
    }
    return c
}

internal fun cursorFromAchievementDefs(
    defs: List<AchievementDefEntity>,
): MatrixCursor {
    val c = MatrixCursor(
        arrayOf(
            "game_id",
            "achievement_id",
            "name",
            "description",
            "xp_reward",
            "target_progress",
            "is_secret",
            "tier",
            "icon_res_name",
        )
    )
    for (d in defs) {
        c.addRow(
            arrayOf<Any?>(
                d.gameId,
                d.achievementId,
                d.name,
                d.description,
                d.xpReward,
                d.targetProgress,
                if (d.isSecret) 1 else 0,
                d.tier,
                d.iconResName,
            )
        )
    }
    return c
}

internal fun cursorFromProgress(progresses: List<AchievementProgressEntity>): MatrixCursor {
    val c = MatrixCursor(
        arrayOf(
            "game_id",
            "achievement_id",
            "progress",
            "is_unlocked",
            "unlocked_at",
            "last_updated",
        )
    )
    for (p in progresses) {
        c.addRow(
            arrayOf<Any?>(
                p.gameId,
                p.achievementId,
                p.progress,
                if (p.isUnlocked) 1 else 0,
                p.unlockedAt,
                p.lastUpdated,
            )
        )
    }
    return c
}

internal fun cursorFromLegacyAchievements(
    defs: List<AchievementDefEntity>,
    progressMap: Map<String, AchievementProgressEntity>,
): MatrixCursor {
    val c = MatrixCursor(
        arrayOf(
            "achievement_id",
            "game_id",
            "name",
            "description",
            "icon_res_name",
            "unlocked",
            "unlocked_at",
        )
    )
    for (d in defs) {
        val prog = progressMap[d.achievementId]
        c.addRow(
            arrayOf<Any?>(
                d.achievementId,
                d.gameId,
                d.name,
                d.description,
                d.iconResName,
                if (prog?.isUnlocked == true) 1 else 0,
                prog?.unlockedAt,
            )
        )
    }
    return c
}

internal fun cursorFromLegacyAchievementItem(
    def: AchievementDefEntity?,
    prog: AchievementProgressEntity?,
): MatrixCursor {
    val c = MatrixCursor(
        arrayOf(
            "achievement_id",
            "game_id",
            "name",
            "description",
            "icon_res_name",
            "unlocked",
            "unlocked_at",
        )
    )
    val unlocked = prog?.isUnlocked == true
    c.addRow(
        arrayOf<Any?>(
            def?.achievementId ?: prog?.achievementId ?: "",
            def?.gameId ?: prog?.gameId ?: "",
            def?.name ?: "",
            def?.description ?: "",
            def?.iconResName,
            if (unlocked) 1 else 0,
            prog?.unlockedAt,
        )
    )
    return c
}
