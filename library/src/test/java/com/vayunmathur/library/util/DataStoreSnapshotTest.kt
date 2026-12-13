package com.vayunmathur.library.util

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers [DataStoreUtils.snapshot] and [DataStoreSnapshot] typed getters and mirror hydration. */
class DataStoreSnapshotTest {
    private class ParkedMirrorDataStore(
        private val stored: Preferences,
    ) : DataStore<Preferences> {
        val initCollectorStarted = CompletableDeferred<Unit>()
        val releaseInitCollector = CompletableDeferred<Unit>()
        val snapshotReads = AtomicInteger(0)

        override val data: Flow<Preferences> =
            flow {
                // Park the eager background mirror collector from DataStoreUtils.init so any
                // synchronous getter value observed below must come from snapshot() itself.
                if (initCollectorStarted.complete(Unit)) {
                    releaseInitCollector.await()
                } else {
                    snapshotReads.incrementAndGet()
                    emit(stored)
                }
            }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            error("updateData not expected during snapshot read")
    }

    @Test
    fun snapshotReadsOnceAndHydratesMirror() =
        runBlocking {
            val blob = byteArrayOf(7, 8, 9)
            val stored =
                mutablePreferencesOf(
                    stringPreferencesKey("name") to "ada",
                    booleanPreferencesKey("enabled") to true,
                    booleanPreferencesKey("disabled") to false,
                    longPreferencesKey("count") to 42L,
                    doublePreferencesKey("ratio") to 3.5,
                    byteArrayPreferencesKey("blob") to blob,
                    stringSetPreferencesKey("tags") to setOf("alpha", "beta"),
                )
            val fakeDataStore = ParkedMirrorDataStore(stored)
            val store = DataStoreUtils(fakeDataStore)
            try {
                fakeDataStore.initCollectorStarted.await()

                // Before snapshot(), the parked background collector has not hydrated the mirror.
                assertNull(store.getString("name"))
                assertFalse(store.getBoolean("enabled", false))
                assertNull(store.getLong("count"))
                assertNull(store.getDouble("ratio"))
                assertNull(store.getByteArray("blob"))

                val snap = store.snapshot()
                assertEquals(1, fakeDataStore.snapshotReads.get())

                // Every typed getter reads from the single captured Preferences instance.
                assertEquals("ada", snap.getString("name"))
                assertTrue(snap.getBoolean("enabled", false))
                assertTrue(snap.getBoolean("enabled"))
                assertFalse(snap.getBoolean("disabled", true))
                assertEquals(42L, snap.getLong("count"))
                assertEquals(3.5, snap.getDouble("ratio"))
                assertTrue(blob.contentEquals(snap.getByteArray("blob")))
                assertEquals(setOf("alpha", "beta"), snap.getStringSet("tags"))

                // Missing keys return null / default / emptySet without touching DataStore again.
                assertNull(snap.getString("missing"))
                assertFalse(snap.getBoolean("missing"))
                assertTrue(snap.getBoolean("missing", true))
                assertNull(snap.getLong("missing"))
                assertNull(snap.getDouble("missing"))
                assertNull(snap.getByteArray("missing"))
                assertEquals(emptySet(), snap.getStringSet("missing"))
                assertEquals(1, fakeDataStore.snapshotReads.get())

                // Synchronous getters see the hydrated state immediately even while init is parked.
                assertEquals("ada", store.getString("name"))
                assertTrue(store.getBoolean("enabled", false))
                assertFalse(store.getBoolean("disabled", true))
                assertEquals(42L, store.getLong("count"))
                assertEquals(3.5, store.getDouble("ratio"))
                assertTrue(blob.contentEquals(store.getByteArray("blob")))
            } finally {
                fakeDataStore.releaseInitCollector.complete(Unit)
            }
        }

    @Test
    fun snapshotRoundTripAndPointInTimeIsolation() =
        runBlocking {
            val dir = Files.createTempDirectory("ds-snapshot-test").toFile()
            val store =
                DataStoreUtils(
                    PreferenceDataStoreFactory.create { File(dir, "snapshot.preferences_pb") },
                )

            store.setString("name", "ada")
            store.setBoolean("flag", true)
            store.setLong("count", 99L)
            store.setDouble("ratio", 1.25)
            store.setByteArray("blob", byteArrayOf(1, 2, 3, 4))
            store.addStringToSetIfAbsent("tags", "first")
            store.addStringToSetIfAbsent("tags", "second")

            val snap = store.snapshot()
            assertEquals("ada", snap.getString("name"))
            assertTrue(snap.getBoolean("flag", false))
            assertEquals(99L, snap.getLong("count"))
            assertEquals(1.25, snap.getDouble("ratio"))
            assertTrue(byteArrayOf(1, 2, 3, 4).contentEquals(snap.getByteArray("blob")))
            assertEquals(setOf("first", "second"), snap.getStringSet("tags"))

            // Later writes do not mutate an existing snapshot, while a fresh snapshot reflects them.
            store.setString("name", "grace")
            assertEquals("ada", snap.getString("name"))
            assertEquals("grace", store.snapshot().getString("name"))
        }
}
