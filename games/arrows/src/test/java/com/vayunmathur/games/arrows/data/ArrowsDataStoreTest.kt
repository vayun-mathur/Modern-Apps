package com.vayunmathur.games.arrows.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ArrowsDataStoreTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    private fun store() = ArrowsDataStore(ctx)

    @Test
    fun defaultsAndRoundTrips() =
        runBlocking {
            val s = store()
            // Set everything explicitly first so the test is independent of any prior state.
            s.saveLevel(1)
            s.setGameMode(GameMode.CASUAL)
            s.setShowRoutes(true)
            assertEquals(1, s.currentLevel.first())
            assertEquals(emptySet(), s.removedArrows.first())
            assertEquals(STARTING_HEARTS, s.hearts.first())
            assertEquals(GameMode.CASUAL, s.gameMode.first())
            assertEquals(true, s.showRoutes.first())

            s.setGameMode(GameMode.DAILY)
            assertEquals(GameMode.DAILY, s.gameMode.first())
            s.setGameMode(GameMode.CASUAL)
            assertEquals(GameMode.CASUAL, s.gameMode.first())

            s.setShowRoutes(false)
            assertEquals(false, s.showRoutes.first())
            s.setShowRoutes(true)
            assertEquals(true, s.showRoutes.first())
        }

    @Test
    fun oneTimeHintFlagsLatch() =
        runBlocking {
            val s = store()
            s.markRedirectorHintSeen()
            s.markHeartHintSeen()
            assertEquals(true, s.redirectorHintSeen.first())
            assertEquals(true, s.heartHintSeen.first())
            // Marking again is harmless.
            s.markHeartHintSeen()
            assertEquals(true, s.heartHintSeen.first())
        }

    @Test
    fun saveLevelResetsBoardProgress() =
        runBlocking {
            val s = store()
            s.saveProgress(setOf(1, 3), 1, daily = false)
            assertEquals(setOf(1, 3), s.removedArrows.first())
            assertEquals(1, s.hearts.first())
            s.saveLevel(7)
            assertEquals(7, s.currentLevel.first())
            assertEquals(emptySet(), s.removedArrows.first())
            assertEquals(STARTING_HEARTS, s.hearts.first())
            s.saveLevel(1)
        }

    @Test
    fun saveProgressCasualAndDailyAreSeparate() =
        runBlocking {
            val s = store()
            s.saveProgress(setOf(2), 2, daily = false)
            s.saveProgress(setOf(5, 6), 1, daily = true)
            assertEquals(setOf(2), s.removedArrows.first())
            assertEquals(2, s.hearts.first())
            assertEquals(setOf(5, 6), s.dailyRemoved.first())
            assertEquals(1, s.dailyHearts.first())
        }

    @Test
    fun resetBoardCasualAndDaily() =
        runBlocking {
            val s = store()
            s.saveProgress(setOf(1), 0, daily = false)
            s.saveProgress(setOf(2), 0, daily = true)
            s.resetBoard(daily = false)
            assertEquals(emptySet(), s.removedArrows.first())
            assertEquals(STARTING_HEARTS, s.hearts.first())
            // Daily untouched by casual reset
            assertEquals(setOf(2), s.dailyRemoved.first())
            assertEquals(0, s.dailyHearts.first())
            s.resetBoard(daily = true)
            assertEquals(emptySet(), s.dailyRemoved.first())
            assertEquals(STARTING_HEARTS, s.dailyHearts.first())
        }

    @Test
    fun recordClearedOnceBanksEachKeyOnce() =
        runBlocking {
            val s = store()
            // Unique keys: the DataStore file is shared across test classes in one JVM fork, and
            // other tests bank real board keys (-1L for casual level 1, day numbers for daily).
            val before = s.boardsCleared.first()
            val after1 = requireNotNull(s.recordClearedOnce(-777001L))
            assertEquals(before + 1, after1)
            assertEquals(after1, s.boardsCleared.first())
            assertNull(s.recordClearedOnce(-777001L), "replaying the same board must not count twice")
            assertEquals(after1, s.boardsCleared.first())
            val after2 = s.recordClearedOnce(-777002L)
            assertEquals(after1 + 1, after2)
        }

    @Test
    fun recordClearedOnceDoesNotRecountAfterAnotherBoardIntervenes() =
        runBlocking {
            val s = store()
            // A casual clear (negative key) and a daily clear (day key) can both sit won at
            // once; switching modes replays the other's clear, so banking must survive the
            // interleaving A -> B -> A rather than only remembering the latest key.
            val casualKey = -777101L
            val dailyKey = 777102L
            val casualTotal = requireNotNull(s.recordClearedOnce(casualKey))
            val dailyTotal = s.recordClearedOnce(dailyKey)
            assertEquals(casualTotal + 1, dailyTotal)
            assertNull(
                s.recordClearedOnce(casualKey),
                "replaying the casual clear after a daily clear must not count twice",
            )
            assertNull(
                s.recordClearedOnce(dailyKey),
                "replaying the daily clear after a casual clear must not count twice",
            )
            assertEquals(dailyTotal, s.boardsCleared.first())
        }

    @Test
    fun ensureDailyDayRollsOverOnlyOnNewDay() =
        runBlocking {
            val s = store()
            s.ensureDailyDay(20_000L)
            s.saveProgress(setOf(4), 1, daily = true)
            // Same day: progress preserved
            s.ensureDailyDay(20_000L)
            assertEquals(20_000L, s.dailyDay.first())
            assertEquals(setOf(4), s.dailyRemoved.first())
            assertEquals(1, s.dailyHearts.first())
            // New day: progress reset
            s.ensureDailyDay(20_001L)
            assertEquals(20_001L, s.dailyDay.first())
            assertEquals(emptySet(), s.dailyRemoved.first())
            assertEquals(STARTING_HEARTS, s.dailyHearts.first())
            assertTrue(s.dailyDay.first() != Long.MIN_VALUE)
        }
}
