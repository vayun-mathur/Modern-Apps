package com.vayunmathur.games.hub.intents

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pins caller and input validation rules for the exported Games Hub IPC contract. */
class GamesHubIpcContractTest {
    @Test
    fun callerAllowlistAcceptsSelfAndGamesNamespaceOnly() {
        assertTrue(GamesHubIpcContract.isAllowedCaller(callingUid = 1000, myUid = 1000, callingPackage = null))
        assertTrue(GamesHubIpcContract.isAllowedCaller(1001, 1000, "com.vayunmathur.games"))
        assertTrue(GamesHubIpcContract.isAllowedCaller(1001, 1000, "com.vayunmathur.games.chess"))
        assertFalse(GamesHubIpcContract.isAllowedCaller(1001, 1000, "com.vayunmathur.gamesevil"))
        assertFalse(GamesHubIpcContract.isAllowedCaller(1001, 1000, "com.vayunmathur.notes"))
        assertFalse(GamesHubIpcContract.isAllowedCaller(1001, 1000, null))
    }

    @Test
    fun idValidationRejectsBlankControlCharsAndOverlongValues() {
        assertEquals("chess", GamesHubIpcContract.requireValidId(" chess ", "gameId"))
        assertFailsWith<IllegalStateException> { GamesHubIpcContract.requireValidId(null, "gameId") }
        assertFailsWith<IllegalStateException> { GamesHubIpcContract.requireValidId("   ", "gameId") }
        assertFailsWith<IllegalStateException> { GamesHubIpcContract.requireValidId("bad\u0000id", "gameId") }
        assertFailsWith<IllegalStateException> {
            GamesHubIpcContract.requireValidId("a".repeat(GamesHubIpcContract.MAX_ID_LENGTH + 1), "gameId")
        }
        assertNull(GamesHubIpcContract.optionalValidId("   "))
        assertNull(GamesHubIpcContract.optionalValidId("line\nbreak"))
        assertEquals("ok", GamesHubIpcContract.optionalValidId(" ok "))
    }

    @Test
    fun textAndNumericSanitizersBoundValues() {
        assertEquals("abc", GamesHubIpcContract.sanitizeOptionalText("a\u0000b\u0007c", 10))
        assertEquals("12345", GamesHubIpcContract.sanitizeOptionalText("123456789", 5))
        assertEquals("fallback", GamesHubIpcContract.sanitizeRequiredText("   ", "fallback", 20))
        assertEquals(0, GamesHubIpcContract.sanitizeXpReward(-50))
        assertEquals(GamesHubIpcContract.MAX_XP_REWARD, GamesHubIpcContract.sanitizeXpReward(999_999))
        assertEquals(GamesHubIpcContract.DEFAULT_XP_REWARD, GamesHubIpcContract.sanitizeXpReward(null))
        assertEquals(1, GamesHubIpcContract.sanitizeTargetProgress(0))
        assertEquals(1, GamesHubIpcContract.sanitizeTargetProgress(-10))
        assertEquals(0, GamesHubIpcContract.sanitizeNonNegativeInt(-5))
        assertEquals(0L, GamesHubIpcContract.sanitizeOptionalDurationMs(-100L))
        assertNull(GamesHubIpcContract.sanitizeOptionalDurationMs(null))
    }
}
