package com.vayunmathur.findfamily.data

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The supported upgrade path, driven through Room's real migration machinery:
 * a v5 file (the database shipped in app v2.6.0, the supported floor) is
 * created, seeded, then opened by the current [FFDatabase]. Room validates
 * the migrated schema against the entities, so a migration whose SQL drifts
 * from the entity definitions fails here. A pre-floor (v1) file opens
 * destructively instead: it starts fresh rather than failing to open.
 */
@RunWith(AndroidJUnit4::class)
class FFDatabaseMigrationTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val dbName = "ff-migration-test.db"

    private fun createFile(version: Int, seedV5Columns: Boolean) {
        ctx.deleteDatabase(dbName)
        val config = SupportSQLiteOpenHelper.Configuration.builder(ctx)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                override fun onCreate(db: SupportSQLiteDatabase) = Unit
                override fun onUpgrade(db: SupportSQLiteDatabase, old: Int, new: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val db = helper.writableDatabase
        // Exported v1 schema (formerly findfamily/schemas/.../1.json), verbatim,
        // plus the columns the 3->4 and 4->5 migrations appended for a v5 file.
        val userColumns = "`name` TEXT NOT NULL, `photo` TEXT, `locationName` TEXT NOT NULL, " +
            "`sendingEnabled` INTEGER NOT NULL, `requestStatus` TEXT NOT NULL, " +
            "`lastLocationChangeTime` INTEGER NOT NULL, `encryptionKey` TEXT, " +
            "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL" +
            if (seedV5Columns) ", `lastWaypointId` INTEGER, `platform` TEXT" else ""
        db.execSQL("CREATE TABLE IF NOT EXISTS `User` ($userColumns)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `Waypoint` (`name` TEXT NOT NULL, `range` REAL NOT NULL, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `LocationValue` (`userid` INTEGER NOT NULL, `speed` REAL NOT NULL, `acc` REAL NOT NULL, `timestamp` INTEGER NOT NULL, `battery` REAL NOT NULL, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL)")
        if (seedV5Columns) {
            db.execSQL("CREATE INDEX IF NOT EXISTS index_LocationValue_timestamp ON LocationValue (timestamp)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_LocationValue_userid_timestamp` ON `LocationValue` (`userid`, `timestamp`)")
        }
        db.execSQL("CREATE TABLE IF NOT EXISTS `TemporaryLink` (`name` TEXT NOT NULL, `key` TEXT NOT NULL, `publicKey` TEXT NOT NULL, `deleteAt` INTEGER NOT NULL, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
        db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '421e8c59e4e6cace65161ff1cff99ebb')")
        val platform = if (seedV5Columns) ", 'android'" else ""
        val platformColumn = if (seedV5Columns) ", platform" else ""
        db.execSQL(
            "INSERT INTO `User` (name, locationName, sendingEnabled, requestStatus, lastLocationChangeTime, id$platformColumn) " +
                "VALUES ('Ann', 'Home', 1, 'MUTUAL_CONNECTION', 1700000000, 7$platform)"
        )
        db.execSQL("INSERT INTO `Waypoint` (name, `range`, id, lat, lon) VALUES ('Home', 150.0, 3, 10.0, 20.0)")
        db.execSQL(
            "INSERT INTO `LocationValue` (userid, speed, acc, timestamp, battery, id, lat, lon) " +
                "VALUES (7, 1.0, 5.0, 1700000000, 80.0, 11, 10.5, 20.5)"
        )
        // A pre-PQC RSA link: the 7->8 rebuild deliberately drops rows with no PQC bundle.
        db.execSQL(
            "INSERT INTO `TemporaryLink` (name, `key`, publicKey, deleteAt, id) " +
                "VALUES ('Old link', 'rsa-key', 'rsa-pub', 1899999999, 5)"
        )
        db.version = version
        helper.close()
    }

    @Test fun migrationChainStartsAtTheFloor() {
        assertEquals(
            listOf(5 to 6, 6 to 7, 7 to 8, 8 to 9, 9 to 10, 10 to 11, 11 to 12, 12 to 13, 13 to 14),
            FFDatabase.migrations.map { it.startVersion to it.endVersion },
        )
        assertEquals((1..4).toSet(), FFDatabase.destructiveMigrationFrom)
    }

    @Test fun v5UpgradesToCurrentWithDataIntact() = runBlocking {
        createFile(version = 5, seedV5Columns = true)
        val db = Room.databaseBuilder(ctx, FFDatabase::class.java, dbName)
            .addMigrations(*FFDatabase.migrations.toTypedArray())
            .fallbackToDestructiveMigrationFrom(true, *FFDatabase.destructiveMigrationFrom.toIntArray())
            .allowMainThreadQueries()
            .build()
        try {
            val user = db.userDao().getById(7L)
            assertNotNull(user)
            assertEquals("Ann", user.name)
            assertEquals("android", user.platform)
            assertEquals(UserKind.PERSON, user.kind)
            assertEquals(3L, db.waypointDao().getAll().single().id)
            // 11->12 backfill: reportedAt inherits timestamp, source defaults LIVE.
            val fix = db.locationValueDao().getByUseridFlow(7L).first().single()
            assertEquals(fix.timestamp, fix.reportedAt)
            assertEquals(LocationSource.LIVE, fix.source)
            // The RSA-only link was dropped by the PQC-only rebuild, not carried.
            assertTrue(db.temporaryLinkDao().getAll().isEmpty())
            // 12->13 created the no-show table; it starts empty and accepts rows.
            assertTrue(db.noShowAlertDao().getAll().isEmpty())
            val alertId = db.noShowAlertDao().upsert(
                NoShowAlert(
                    watchedUserId = 7L,
                    waypointId = 3L,
                    expectedAt = Instant.fromEpochSeconds(1_700_000_000L),
                    grace = 15.minutes,
                )
            )
            assertTrue(alertId > 0)
            assertEquals(1, db.noShowAlertDao().getDue(1_700_001_000L).size)
            assertEquals(1, db.noShowAlertDao().markFired(alertId))
            assertEquals(0, db.noShowAlertDao().markFired(alertId))
            assertEquals(1, db.noShowAlertDao().rearm(alertId))
        } finally {
            db.close()
            ctx.deleteDatabase(dbName)
        }
    }

    @Test fun preFloorDatabaseOpensFreshInsteadOfFailing() = runBlocking {
        createFile(version = 1, seedV5Columns = false)
        val db = Room.databaseBuilder(ctx, FFDatabase::class.java, dbName)
            .addMigrations(*FFDatabase.migrations.toTypedArray())
            .fallbackToDestructiveMigrationFrom(true, *FFDatabase.destructiveMigrationFrom.toIntArray())
            .allowMainThreadQueries()
            .build()
        try {
            assertTrue(db.userDao().getAll().isEmpty())
            assertTrue(db.waypointDao().getAll().isEmpty())
            assertTrue(db.temporaryLinkDao().getAll().isEmpty())
        } finally {
            db.close()
            ctx.deleteDatabase(dbName)
        }
    }
}
