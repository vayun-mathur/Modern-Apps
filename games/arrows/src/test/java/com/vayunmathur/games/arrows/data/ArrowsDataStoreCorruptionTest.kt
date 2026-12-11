package com.vayunmathur.games.arrows.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Isolated JVM test proving [ArrowsDataStore]'s `ReplaceFileCorruptionHandler`
 * resets a corrupt `settings.preferences_pb` on first open and allows
 * subsequent writes to persist cleanly.
 */
@RunWith(RobolectricTestRunner::class)
class ArrowsDataStoreCorruptionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun recoversFromCorruptPreferencesFileAndPersistsLaterWrites() =
        runBlocking {
            val file = File(context.filesDir, "datastore/settings.preferences_pb")
            file.parentFile?.mkdirs()
            file.writeBytes(byteArrayOf(0xFF.toByte(), 0x01, 0x02, 0x03, 0x04))

            val store = ArrowsDataStore(context)
            assertEquals(1, store.currentLevel.first())
            assertEquals(emptySet(), store.removedArrows.first())
            assertEquals(STARTING_HEARTS, store.hearts.first())
            assertEquals(GameMode.CASUAL, store.gameMode.first())
            assertTrue(store.showRoutes.first())
            assertEquals(0, store.boardsCleared.first())

            store.saveLevel(4)
            store.setGameMode(GameMode.DAILY)
            store.setShowRoutes(false)
            assertEquals(4, store.currentLevel.first())
            assertEquals(GameMode.DAILY, store.gameMode.first())
            assertFalse(store.showRoutes.first())
        }
}
