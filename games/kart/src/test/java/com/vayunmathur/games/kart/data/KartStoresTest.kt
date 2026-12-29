package com.vayunmathur.games.kart.data

import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.kart.platform.AppBackupAgent
import com.vayunmathur.games.kart.platform.KartPairingStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class KartStoresTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun dataStoreDefaultsThenSaveCupRoundTrips() =
        runBlocking {
            val store = KartDataStore(ctx)
            assertEquals(0, store.currentCup.first())
            assertEquals(0, store.racesWon.first())
            assertEquals(0L, store.bestLapMs.first())
            store.saveCup(2)
            assertEquals(2, store.currentCup.first())
            // Saving the cup leaves lifetime counters untouched.
            assertEquals(0, store.racesWon.first())
            assertEquals(0L, store.bestLapMs.first())
            store.saveCup(0)
            assertEquals(0, store.currentCup.first())
            // Lifetime counters: a win increments, a non-win does not; only a better
            // real lap replaces the best, and untimed/zero laps never write.
            store.recordRaceResult(won = true, bestLapMs = 60_000L)
            assertEquals(1, store.racesWon.first())
            assertEquals(60_000L, store.bestLapMs.first())
            store.recordRaceResult(won = false, bestLapMs = 70_000L)
            assertEquals(1, store.racesWon.first())
            assertEquals(60_000L, store.bestLapMs.first())
            store.recordRaceResult(won = true, bestLapMs = null)
            assertEquals(2, store.racesWon.first())
            assertEquals(60_000L, store.bestLapMs.first())
            store.recordRaceResult(won = false, bestLapMs = 0L)
            store.recordRaceResult(won = false, bestLapMs = -5L)
            assertEquals(2, store.racesWon.first())
            assertEquals(60_000L, store.bestLapMs.first())
            store.recordRaceResult(won = false, bestLapMs = 59_999L)
            assertEquals(2, store.racesWon.first())
            assertEquals(59_999L, store.bestLapMs.first())
            // Saving the cup still leaves the banked counters untouched, and negative values clamp to 0.
            store.saveCup(-3)
            assertEquals(0, store.currentCup.first())
            assertEquals(2, store.racesWon.first())
            assertEquals(59_999L, store.bestLapMs.first())

            // Selected track (0..3) and speed class (50cc/100cc/150cc) persist and clamp cleanly.
            assertEquals(0, store.selectedTrack.first())
            assertEquals(SpeedClass.CC_100, store.speedClass.first())
            store.saveSelectedTrack(3)
            store.saveSpeedClass(SpeedClass.CC_150)
            assertEquals(3, store.selectedTrack.first())
            assertEquals(SpeedClass.CC_150, store.speedClass.first())
            store.saveSelectedTrack(99)
            assertEquals(3, store.selectedTrack.first())
            store.saveSelectedTrack(-2)
            assertEquals(0, store.selectedTrack.first())
            store.saveSpeedClass(SpeedClass.CC_50)
            assertEquals(SpeedClass.CC_50, store.speedClass.first())
            store.saveSpeedClass(SpeedClass.CC_100)

            // 16-driver roster round-trips (including slot 8 Gorda, slot 14 Zadro, and slot 15 My Yuu).
            store.saveBuild(KartBuild(driverId = 8, chassisId = 1, tireId = 2, gliderId = 1))
            val gordaBuild = store.progress.first().build
            assertEquals(8, gordaBuild.driverId)
            assertEquals("Gorda", gordaBuild.driver.name)
            store.saveBuild(KartBuild(driverId = 14, chassisId = 2, tireId = 1, gliderId = 2))
            val zadroBuild = store.progress.first().build
            assertEquals(14, zadroBuild.driverId)
            assertEquals("Zadro", zadroBuild.driver.name)
            store.saveBuild(KartBuild(driverId = YUU_DRIVER_ID, chassisId = 0, tireId = 0, gliderId = 0))
            val yuuBuild = store.progress.first().build
            assertEquals(YUU_DRIVER_ID, yuuBuild.driverId)
            assertTrue(yuuBuild.isYuu)
            store.saveBuild(KartBuild(driverId = 0))
            val kadoBuild = store.progress.first().build
            assertEquals("Kado", kadoBuild.driver.name)
        }

    @Test
    fun pairingStoreBytesKeysAndDeviceId() =
        runBlocking {
            val store = KartPairingStore(ctx)
            assertNull(store.getBytes("kem"))
            store.setBytes("kem", byteArrayOf(1, 2, 3))
            assertContentEquals(byteArrayOf(1, 2, 3), store.getBytes("kem"))
            // onlyIfAbsent must not overwrite an existing identity.
            store.setBytes("kem", byteArrayOf(9), onlyIfAbsent = true)
            assertContentEquals(byteArrayOf(1, 2, 3), store.getBytes("kem"))
            store.setBytes("kem", byteArrayOf(9), onlyIfAbsent = false)
            assertContentEquals(byteArrayOf(9), store.getBytes("kem"))

            assertNull(store.deviceKey("phone-1"))
            store.remember("phone-1", byteArrayOf(7, 8))
            assertContentEquals(byteArrayOf(7, 8), store.deviceKey("phone-1"))
            assertNull(store.deviceKey("phone-2"))
            // Blank sender ids and empty keys are rejected; loadAllDeviceKeys returns valid pairs.
            store.remember("   ", byteArrayOf(1, 2))
            store.remember("phone-empty", byteArrayOf())
            assertNull(store.deviceKey("phone-empty"))
            val allKeys = store.loadAllDeviceKeys()
            assertContentEquals(byteArrayOf(7, 8), allKeys["phone-1"])
            assertNull(allKeys["phone-empty"])

            val id1 = store.deviceId()
            val id2 = store.deviceId()
            assertTrue(id1.isNotBlank())
            assertEquals(id1, id2)
        }

    @Test
    fun modelsAndBackupAgent() {
        assertEquals(4, CUPS.size)
        assertEquals(16, TRACKS.size)
        assertEquals(2, ARENAS.size)
        assertEquals(listOf("Mushroom Cup", "Flower Cup", "Star Cup", "Crown Cup"), CUPS.map { it.name })
        assertTrue(CUPS.all { it.trackCount == 4 && it.tracks.size == 4 })
        assertEquals(16, TRACKS.map { it.name }.toSet().size)
        assertEquals(listOf(0, 1, 2, 3), CUPS.map { it.id })
        assertEquals(SpeedClass.CC_50, SpeedClass.fromId(0))
        assertEquals(SpeedClass.CC_100, SpeedClass.fromId(1))
        assertEquals(SpeedClass.CC_150, SpeedClass.fromId(2))
        assertEquals(SpeedClass.MIRROR_150, SpeedClass.fromId(3))
        assertEquals(SpeedClass.CC_200, SpeedClass.fromId(4))
        assertEquals(SpeedClass.CC_100, SpeedClass.fromId(99))
        assertEquals(KartItem.SEEKER_DRONE, KartItem.fromWire("seeker_drone"))
        assertEquals(KartItem.SHOCK_RING, KartItem.fromWire("shock_ring"))
        assertEquals(KartItem.SKY_STRIKER, KartItem.fromWire("sky_striker"))
        assertEquals(KartItem.SOLAR_PRISM, KartItem.fromWire("solar_prism"))
        assertEquals(KartItem.NONE, KartItem.fromWire("unknown"))
        val banned = listOf("mushroom", "shell", "banana", "bob_omb", "blooper", "bullet", "star", "coin")
        for (item in KartItem.entries) {
            for (bad in banned) {
                assertTrue(!item.wireName.contains(bad), "wireName ${item.wireName} must be original Kado IP")
            }
        }
        assertEquals(15, DRIVERS.size)
        assertEquals(16, ALL_DRIVERS.size)
        assertEquals(15, YUU_DRIVER_ID)
        assertEquals(4, CHASSIS.size)
        assertEquals(4, TIRES.size)
        assertEquals(3, GLIDERS.size)
        val progress = KartProgress()
        assertEquals(0, progress.currentCup)
        assertEquals(0, progress.racesWon)
        assertEquals(0L, progress.bestLapMs)
        assertEquals(0, progress.selectedTrack)
        assertEquals(SpeedClass.CC_100, progress.speedClass)
        assertEquals(KartProgress(1, 2, 3L), KartProgress(currentCup = 1, racesWon = 2, bestLapMs = 3L))
        assertEquals(listOf("settings"), AppBackupAgent().datastoreNames)
    }
}
