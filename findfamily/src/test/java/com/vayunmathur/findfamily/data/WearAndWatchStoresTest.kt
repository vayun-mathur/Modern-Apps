package com.vayunmathur.findfamily.data

import com.vayunmathur.library.wearlink.findfamily.WearFindFamilySnapshot
import com.vayunmathur.library.wearlink.findfamily.WearPerson
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WearAndWatchStoresTest {

    @Test
    fun wearFindFamilyStoreEnforcesMonotonicTimestampsAndWritesAtomically() {
        val dir = Files.createTempDirectory("wear-ff-store-test").toFile()
        try {
            var appliedCount = 0
            val store = WearFindFamilyStore(dir) { appliedCount++ }
            val newer = WearFindFamilySnapshot(
                generatedAtMillis = 2_000L,
                people = listOf(WearPerson(id = 1L, name = "Ada", updatedAtMillis = 1_900L)),
                totalPeople = 1,
            )
            assertTrue(store.setSnapshot(newer))
            assertEquals(1, appliedCount)
            assertEquals(2_000L, store.snapshot.value.generatedAtMillis)

            // Out-of-order older snapshot is rejected and does not overwrite persisted state.
            val older = WearFindFamilySnapshot(
                generatedAtMillis = 1_500L,
                people = listOf(WearPerson(id = 2L, name = "Stale", updatedAtMillis = 1_400L)),
                totalPeople = 1,
            )
            assertFalse(store.setSnapshot(older))
            assertEquals(1, appliedCount)
            assertEquals(2_000L, store.snapshot.value.generatedAtMillis)
            assertEquals("Ada", store.snapshot.value.people.single().name)

            // Reload from disk confirms atomic persistence with no leftover .tmp files.
            val tmpFiles = dir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
            assertTrue(tmpFiles.isEmpty(), "unexpected temp files: $tmpFiles")
            val reloaded = WearFindFamilyStore(dir)
            assertEquals(newer, reloaded.snapshot.value)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun watchDeviceLocationStoreClampsFutureSkewAndWritesAtomically() {
        val dir = Files.createTempDirectory("watch-loc-store-test").toFile()
        try {
            var now = 1_700_000_000_000L
            val store = WatchDeviceLocationStore(dir, clock = { now })

            // Future-skewed watch fix (+1 hour ahead) is clamped to phone's nowMillis.
            val futureSkewed = WearWatchLocation(
                latE7 = 377_749_000,
                lonE7 = -1_224_194_000,
                accuracyMeters = 10,
                updatedAtMillis = now + 3_600_000L,
                batteryPercent = 80,
            )
            assertTrue(store.set(futureSkewed))
            assertEquals(now, store.latest.value?.updatedAtMillis)

            // Subsequent real fix 10 seconds later is accepted (not poisoned by the skewed clock!).
            now += 10_000L
            val nextReal = WearWatchLocation(
                latE7 = 377_750_000,
                lonE7 = -1_224_195_000,
                accuracyMeters = 8,
                updatedAtMillis = now,
                batteryPercent = 79,
            )
            assertTrue(store.set(nextReal))
            assertEquals(377_750_000, store.latest.value?.latE7)
            assertEquals(now, store.latest.value?.updatedAtMillis)

            // Older fix is rejected.
            assertFalse(store.set(nextReal.copy(updatedAtMillis = now - 5_000L)))

            // Atomic write leaves no temp files and reloads cleanly.
            val tmpFiles = dir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
            assertTrue(tmpFiles.isEmpty())
            val reloaded = WatchDeviceLocationStore(dir, clock = { now })
            assertNotNull(reloaded.latest.value)
            assertEquals(nextReal, reloaded.latest.value)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun dataExtractionRulesExcludeWatchDeviceLocationJson() {
        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val matches = Regex("""<exclude\s+domain="file"\s+path="watch-device-location\.json"\s*/>""").findAll(rules).count()
        assertEquals(2, matches, "watch-device-location.json must be excluded in both cloud-backup and device-transfer")
    }
}
