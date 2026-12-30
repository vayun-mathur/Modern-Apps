package com.vayunmathur.library.room

import android.content.Context
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vayunmathur.library.util.databases
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@Entity
data class DeviceItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
)

@Dao
interface DeviceItemDao {
    @Upsert
    suspend fun upsert(item: DeviceItem): Long

    @Query("SELECT * FROM DeviceItem ORDER BY id")
    suspend fun all(): List<DeviceItem>
}

@Database(entities = [DeviceItem::class], version = 1, exportSchema = false)
abstract class DeviceDatabase : RoomDatabase() {
    abstract fun itemDao(): DeviceItemDao
}

private class DeviceRepository(
    context: Context,
    name: String,
    password: String?,
) : RoomRepository<DeviceDatabase>(context, DeviceDatabase::class, name, password) {
    val database: DeviceDatabase get() = db
}

/**
 * On-device instrumentation tests for `:library:room` backed by Android's OS
 * `sqlite-framework` (`AndroidSQLiteDriver`).
 */
@RunWith(AndroidJUnit4::class)
class DeviceDatabaseTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @After
    fun tearDown() {
        databases.values.forEach { runCatching { it.close() } }
        databases.clear()
    }

    private fun deleteDb(name: String) {
        val file = context.getDatabasePath(name)
        file.delete()
        File("${file.path}-wal").delete()
        File("${file.path}-shm").delete()
        File("${file.path}-journal").delete()
    }

    @Test
    fun rowsRoundTripThroughFrameworkSqliteDatabase() =
        runBlocking {
            deleteDb("device-round-trip")
            val repo = DeviceRepository(context, "device-round-trip", null)
            repo.database.itemDao().upsert(DeviceItem(name = "alpha"))
            repo.database.itemDao().upsert(DeviceItem(name = "beta"))
            assertEquals(
                listOf("alpha", "beta"),
                repo.database
                    .itemDao()
                    .all()
                    .map { it.name },
            )
            val header = context.getDatabasePath("device-round-trip").readBytes().copyOf(16)
            assertTrue(
                "the database file should be plaintext SQLite",
                header.contentEquals("SQLite format 3\u0000".toByteArray(Charsets.UTF_8)),
            )
        }

    @Test
    fun exportThenImportRestoresTheRows() =
        runBlocking {
            deleteDb("device-backup")
            val repo = DeviceRepository(context, "device-backup", null)
            repo.database.itemDao().upsert(DeviceItem(name = "kept"))
            repo.database.close()
            databases.clear()

            val exported = File(context.cacheDir, "backup-plaintext.db")
            if (exported.exists()) exported.delete()
            SqlCipherDbCodec.exportDatabase(context, "device-backup", "", exported)
            assertTrue(exported.exists())
            val header = exported.readBytes().copyOf(16)
            assertTrue(
                "the export should be a plaintext SQLite file",
                header.contentEquals("SQLite format 3\u0000".toByteArray(Charsets.UTF_8)),
            )

            SqlCipherDbCodec.importDatabase(context, "device-backup", "", exported)
            val restored = DeviceRepository(context, "device-backup", null)
            assertEquals(
                listOf("kept"),
                restored.database
                    .itemDao()
                    .all()
                    .map { it.name },
            )
        }

    @Test
    fun reifiedDefaultsBuildThePasswordsDatabase() =
        runBlocking {
            deleteDb("passwords-db")
            val db = context.buildDatabase<DeviceDatabase>()
            db.itemDao().upsert(DeviceItem(name = "defaulted"))
            assertEquals(listOf("defaulted"), db.itemDao().all().map { it.name })
        }
}
