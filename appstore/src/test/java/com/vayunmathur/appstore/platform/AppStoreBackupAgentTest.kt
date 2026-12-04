package com.vayunmathur.appstore.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.XmlResourceParser
import android.database.sqlite.SQLiteDatabase
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.AppStoreDbBackupCodec
import com.vayunmathur.appstore.data.DB_NAME
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.BackupDataInputBuilder

/**
 * Stock-OS platform backup for the store's REAL manifest agent.
 *
 * Host-strongest evidence available: the SQLCipher codec needs the native
 * library a host JVM cannot load, so the encrypted-DB round-trip itself
 * cannot run here (that remainder is covered on-device by the codec's
 * temp-verify-swap contract). What runs here, end to end:
 *  1. the agent's declared wiring (codec, DataStores, no prefs/extras, and
 *     no DB config while no DB file exists — the missing-DB no-op);
 *  2. a real onBackup -> onRestore round-trip of the two declared
 *     DataStore files through Robolectric's backup-data streams;
 *  3. the catalogue strip on a real plaintext SQLite file: catalogue rows
 *     deleted (and vacuumed), repo/pin/allowlist rows byte-preserved;
 *  4. the manifest + merged extraction rules the platform consults: agent
 *     selected for cloud, raw DB and wrapped passphrase excluded on both
 *     channels.
 */
@RunWith(RobolectricTestRunner::class)
class AppStoreBackupAgentTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun attachedAgent(): AppBackupAgent {
        val agent = AppBackupAgent()
        val attach = android.content.ContextWrapper::class.java
            .getDeclaredMethod("attachBaseContext", Context::class.java)
        attach.isAccessible = true
        attach.invoke(agent, ctx)
        return agent
    }

    private fun pfd(file: File): ParcelFileDescriptor {
        if (!file.exists()) file.writeBytes(ByteArray(0))
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)
    }

    @Test
    fun agentWiringCarriesSettingsAndTrustTimestampButNoPrefsOrExtras() {
        val agent = attachedAgent()
        assertEquals(AppStoreDbBackupCodec, agent.dbCodec)
        assertEquals(listOf("appstore-settings", "accrescent_repodata"), agent.datastoreNames)
        assertTrue(agent.prefNames.isEmpty(), "no SharedPreferences file may ride the agent")
        assertTrue(agent.extraFiles.isEmpty(), "wear files are re-synced, never backed up")
        // No DB file has been created in this host context: the codec's
        // missing-DB no-op, so the backup of the DataStores cannot throw
        // trying to unwrap a passphrase that was never minted.
        assertFalse(ctx.getDatabasePath(DB_NAME).exists())
        assertTrue(agent.dbConfigs.isEmpty())
    }

    @Test
    fun realAgentBackupThenRestoreRoundTripsDeclaredDatastores() {
        val agent = attachedAgent()
        val dsDir = File(ctx.filesDir, "datastore").apply { mkdirs() }
        val settings = File(dsDir, "appstore-settings.preferences_pb")
            .apply { writeBytes(byteArrayOf(1, 3, 5, 7)) }
        val repodata = File(dsDir, "accrescent_repodata.preferences_pb")
            .apply { writeBytes(byteArrayOf(2, 4, 6, 8, 10)) }
        // The Play credential must NOT be in the payload.
        val playAuth = File(dsDir, "play_auth.preferences_pb")
            .apply { writeBytes(byteArrayOf(99)) }

        val stateFile = File(ctx.cacheDir, "appstore-backup-state.bin").apply { delete() }
        val output = org.robolectric.shadows.BackupDataOutputFactory.newInstance()
        agent.onBackup(null, output, pfd(stateFile))
        val entities = Shadows.shadowOf(output).entities
        assertEquals(1, entities.size)
        assertEquals("full_backup", entities.single().key())

        settings.delete(); repodata.delete()
        assertFalse(settings.exists()); assertFalse(repodata.exists())

        val restoreState = File(ctx.cacheDir, "appstore-restore-state.bin").apply { delete() }
        val input = BackupDataInputBuilder.newBuilder().addEntity(entities.single()).build()
        agent.onRestore(input, 1, pfd(restoreState))

        assertEquals(listOf<Byte>(1, 3, 5, 7), settings.readBytes().toList())
        assertEquals(listOf<Byte>(2, 4, 6, 8, 10), repodata.readBytes().toList())
        // play_auth was untouched by the restore (it was never backed up;
        // the live file simply remains whatever the new device dispenses).
        assertEquals(listOf<Byte>(99), playAuth.readBytes().toList())
        assertEquals(8, restoreState.length())
    }

    @Test
    fun stripCatalogDeletesOnlyCatalogueRowsFromPlaintextDb() {
        val plain = File(ctx.cacheDir, "strip-plaintext.db").apply { delete() }
        SQLiteDatabase.openOrCreateDatabase(plain, null).use { db ->
            db.execSQL("CREATE TABLE CachedAppEntity (packageName TEXT PRIMARY KEY, name TEXT)")
            db.execSQL("CREATE TABLE RepoEntity (url TEXT PRIMARY KEY, name TEXT)")
            db.execSQL("CREATE TABLE PinnedStampEntity (packageName TEXT PRIMARY KEY, stampSha256 TEXT)")
            db.execSQL(
                "CREATE TABLE AccrescentTrustEntity (appId TEXT PRIMARY KEY, signingCertHash TEXT)",
            )
            db.execSQL("INSERT INTO CachedAppEntity VALUES ('com.example.a','A')")
            db.execSQL("INSERT INTO CachedAppEntity VALUES ('com.example.b','B')")
            db.execSQL("INSERT INTO RepoEntity VALUES ('https://example.test/repo','Example')")
            db.execSQL("INSERT INTO PinnedStampEntity VALUES ('com.example.a','stamp-sha')")
            db.execSQL("INSERT INTO AccrescentTrustEntity VALUES ('com.example.a','cert-hash')")
        }
        AppStoreDbBackupCodec.stripCatalog(plain)
        SQLiteDatabase.openDatabase(plain.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            fun count(table: String): Long =
                db.rawQuery("SELECT COUNT(*) FROM $table", null).use {
                    it.moveToFirst(); it.getLong(0)
                }
            assertEquals(0L, count("CachedAppEntity"), "catalogue is re-derivable: stripped")
            assertEquals(1L, count("RepoEntity"), "user repos survive")
            assertEquals(1L, count("PinnedStampEntity"), "TOFU pins survive")
            assertEquals(1L, count("AccrescentTrustEntity"), "verified allowlist survives")
        }
        plain.delete()
    }

    @Test
    fun stripCatalogIsNoOpWithoutCatalogueTableOrFile() {
        val plain = File(ctx.cacheDir, "strip-notables.db").apply { delete() }
        SQLiteDatabase.openOrCreateDatabase(plain, null).use { db ->
            db.execSQL("CREATE TABLE RepoEntity (url TEXT PRIMARY KEY)")
            db.execSQL("INSERT INTO RepoEntity VALUES ('https://example.test/repo')")
        }
        AppStoreDbBackupCodec.stripCatalog(plain)
        AppStoreDbBackupCodec.stripCatalog(File(ctx.cacheDir, "strip-missing.db"))
        SQLiteDatabase.openDatabase(plain.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT COUNT(*) FROM RepoEntity", null).use {
                it.moveToFirst(); assertEquals(1L, it.getLong(0))
            }
        }
        plain.delete()
    }

    @Test
    fun manifestSelectsTheAgentAndRulesExcludeRawDbOnBothChannels() {
        val info = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        assertTrue(info.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
        assertEquals(
            "com.vayunmathur.appstore.platform.AppBackupAgent",
            info.backupAgentName,
        )

        val resId = ctx.resources.getIdentifier("data_extraction_rules", "xml", ctx.packageName)
        assertTrue(resId != 0, "manifest dataExtractionRules resource resolves")
        val parser: XmlResourceParser = ctx.resources.getXml(resId)
        val sections = mutableMapOf<String, MutableSet<String>>()
        var section: String? = null
        var event = parser.eventType
        while (event != XmlResourceParser.END_DOCUMENT) {
            if (event == XmlResourceParser.START_TAG) {
                when (parser.name) {
                    "cloud-backup", "device-transfer" -> {
                        section = parser.name
                        sections[section] = mutableSetOf()
                    }
                    "exclude", "include" -> section?.let {
                        sections.getValue(it).add(
                            parser.name + ":" + parser.getAttributeValue(null, "domain") +
                                ":" + parser.getAttributeValue(null, "path"),
                        )
                    }
                }
            }
            if (event == XmlResourceParser.END_TAG && parser.name in sections) section = null
            event = parser.next()
        }
        for (channel in listOf("cloud-backup", "device-transfer")) {
            val rules = sections[channel].orEmpty()
            // The restore trap: the raw SQLCipher file and its wrapped
            // passphrase must never be copied on either channel.
            assertTrue("exclude:database:appstore-db" in rules, "$channel: $rules")
            assertTrue("exclude:database:appstore-db-wal" in rules, "$channel: $rules")
            assertTrue("exclude:sharedpref:secure_prefs.xml" in rules, "$channel: $rules")
            // Credentials and device-specific learned facts stay behind too.
            assertTrue("exclude:file:datastore/play_auth.preferences_pb" in rules, "$channel: $rules")
            assertTrue(
                "exclude:sharedpref:appstore-tv-incompatible-packages.xml" in rules,
                "$channel: $rules",
            )
        }
    }

    @Test
    fun codecExportOfMissingDatabaseWritesNothing() {
        // Remainder statement: the encrypted round-trip needs the native
        // SQLCipher library, unavailable on this host. The pre-native
        // contract still runs: a missing source produces no export file.
        val output = File(ctx.cacheDir, "codec-missing-export.db").apply { delete() }
        AppStoreDbBackupCodec.exportDatabase(ctx, "no-such-db-backup-test", "pw", output)
        assertFalse(output.exists())
    }
}
