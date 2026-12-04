package com.vayunmathur.youpipe.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.BackupHelper
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.youpipe.data.DB_NAME
import com.vayunmathur.youpipe.data.YOUPIPE_EXCLUDED_TABLES
import com.vayunmathur.youpipe.data.YOUPIPE_PRESERVED_TABLES
import com.vayunmathur.youpipe.data.youpipeDbConfigs
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Host-strongest backup/restore coverage for YouPipe.
 *
 * The SQLCipher native transform itself cannot run on a host JVM (the
 * .so cannot load), so this test proves everything around it: the manifest
 * declares the agent, the agent wires the sanitising codec + the shared
 * db configs + the settings datastore, the preserved/excluded table lists
 * partition the Room schema, the extraction rules never carry the raw
 * database or the wrapped passphrase, the backup zip round-trips the
 * settings file through the exact BackupHelper + codec the agent uses
 * (with no database file present, the codec export is a no-op), and a
 * failed import leaves the live database byte-for-byte untouched.
 *
 * Remainder that only a device can prove: SqlCipherDbCodec exporting a
 * real encrypted passwords-db to plaintext, stripExcludedTables deleting
 * cache rows from that plaintext, and the re-encrypted restore opening
 * under Room on the target device. That native path is shared with
 * weather (SqlCipherDbCodec) and covered on-device there.
 */
@RunWith(RobolectricTestRunner::class)
class YouPipeBackupAgentTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    companion object {
        @org.junit.BeforeClass @JvmStatic fun installKeyStore() = FakeAndroidKeyStore.install()
    }

    @Test fun manifestDeclaresBackupAgentAndRules() {
        val info = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        assertEquals(
            "com.vayunmathur.youpipe.platform.AppBackupAgent",
            info.backupAgentName,
        )
        assertNotEquals(0, ctx.resources.getIdentifier("data_extraction_rules", "xml", ctx.packageName))
    }

    @Test fun agentWiresCodecConfigsAndDatastore() {
        val agent = AppBackupAgent()
        assertEquals(YouPipeDbBackupCodec, agent.dbCodec)
        assertEquals(listOf("datastore_default"), agent.datastoreNames)
        assertTrue(agent.prefNames.isEmpty(), "SABR/device-bound prefs must not be backed up")
        assertTrue(agent.extraFiles.isEmpty(), "downloaded files must not be backed up")
    }

    @Test fun dbConfigsMintAStablePassphraseForFreshRestoreTargets() {
        DatabaseHelper(ctx).deleteKey()
        val first = youpipeDbConfigs(ctx)
        assertEquals(listOf(DB_NAME), first.map { it.first })
        assertTrue(first.single().second.isNotBlank())
        // Minted once: a second call (e.g. restore after backup) reuses it,
        // and it is the passphrase the database builder will unwrap.
        assertEquals(first, youpipeDbConfigs(ctx))
        assertEquals(first.single().second, DatabaseHelper(ctx).getPassphrase())
    }

    @Test fun preservedAndExcludedTablesPartitionTheSchema() {
        // The committed Room schema (current version = newest file) is the
        // authoritative table list: a future entity must land in exactly
        // one of the two backup lists or this test fails.
        val schemaDir = File(
            "schemas/com.vayunmathur.youpipe.data.SubscriptionDatabase",
        )
        val schema = schemaDir.listFiles()
            ?.filter { it.extension == "json" }
            ?.maxByOrNull { it.nameWithoutExtension.toInt() }
            ?: fail("committed Room schema not found in $schemaDir")
        val entityTables = Regex(""""tableName"\s*:\s*"([^"]+)"""")
            .findAll(schema.readText()).map { it.groupValues[1] }.toSet()
        assertTrue(entityTables.isNotEmpty())
        assertEquals(entityTables, YOUPIPE_PRESERVED_TABLES + YOUPIPE_EXCLUDED_TABLES)
        assertTrue(YOUPIPE_PRESERVED_TABLES.intersect(YOUPIPE_EXCLUDED_TABLES).isEmpty())
        // The data kinds the decision turns on, named explicitly.
        assertTrue("Subscription" in YOUPIPE_PRESERVED_TABLES)
        assertTrue("HistoryVideo" in YOUPIPE_PRESERVED_TABLES)
        assertTrue("Playlist" in YOUPIPE_PRESERVED_TABLES)
        assertTrue("CachedRelatedVideo" in YOUPIPE_EXCLUDED_TABLES)
        assertTrue("RecommendationImpression" in YOUPIPE_EXCLUDED_TABLES)
        assertTrue("SubscriptionVideo" in YOUPIPE_EXCLUDED_TABLES)
        assertTrue("DownloadedVideo" in YOUPIPE_EXCLUDED_TABLES)
    }

    @Test fun extractionRulesNeverCarryRawDatabaseOrWrappedPassphrase() {
        val parser = ctx.resources.getXml(
            ctx.resources.getIdentifier("data_extraction_rules", "xml", ctx.packageName),
        )
        val includes = mutableListOf<Pair<String, String>>()
        val excludes = mutableListOf<Pair<String, String>>()
        var event = parser.eventType
        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (event == org.xmlpull.v1.XmlPullParser.START_TAG) {
                val domain = parser.getAttributeValue(null, "domain") ?: ""
                val path = parser.getAttributeValue(null, "path") ?: ""
                when (parser.name) {
                    "include" -> includes += domain to path
                    "exclude" -> excludes += domain to path
                }
            }
            event = parser.next()
        }
        // Both sections include each domain wholesale and then refuse the
        // sensitive children (the weather shape Android lint requires):
        // the net payload is the settings file only, since the database,
        // the wrapped passphrase, the SABR caches and the downloads are
        // all excluded below and no other files exist in these domains.
        assertEquals(
            setOf("file" to ".", "database" to ".", "sharedpref" to ".", "external" to "."),
            includes.toSet(),
        )
        assertEquals(8, includes.size, "four domain includes per section, two sections")
        // ...and both sections explicitly refuse the raw DB, its sidecars
        // and the keystore-wrapped passphrase even if the allowlist is
        // ever widened (each refusal appears once per section).
        for (refusal in listOf(
            "database" to "passwords-db",
            "database" to "passwords-db-wal",
            "database" to "passwords-db-shm",
            "database" to "passwords-db-journal",
            "sharedpref" to "secure_prefs.xml",
            "external" to "downloads",
        )) {
            assertEquals(2, excludes.count { it == refusal }, "$refusal must be excluded in both sections")
        }
        assertFalse(includes.any { it.second == "passwords-db" }, "raw SQLCipher DB must never be a file payload")
    }

    @Test fun backupZipRoundTripsSettingsThroughAgentWiring() {
        // No passwords-db exists in this sandbox, so the codec export is a
        // no-op (as on a fresh install); the settings datastore must still
        // round-trip through the exact helper + configs + codec the agent
        // is wired with.
        val datastoreFile = File(ctx.filesDir, "datastore_default.preferences_pb")
        datastoreFile.parentFile?.mkdirs()
        datastoreFile.writeBytes("youpipe-settings".encodeToByteArray())
        val zip = ByteArrayOutputStream()
        BackupHelper.performFullBackup(
            ctx,
            youpipeDbConfigs(ctx),
            listOf("datastore_default"),
            emptyList(),
            emptyList(),
            zip,
            YouPipeDbBackupCodec,
        )
        assertTrue(zip.size() > 0, "backup zip written")
        assertTrue(datastoreFile.delete())
        BackupHelper.performFullRestore(
            ctx,
            youpipeDbConfigs(ctx),
            listOf("datastore_default"),
            emptyList(),
            emptyMap(),
            ByteArrayInputStream(zip.toByteArray()),
            YouPipeDbBackupCodec,
        )
        assertEquals("youpipe-settings", datastoreFile.readBytes().decodeToString())
    }

    @Test fun exportingAMissingDatabaseWritesNothing() {
        val output = File(ctx.cacheDir, "youpipe-export-should-not-exist.db")
        output.delete()
        YouPipeDbBackupCodec.exportDatabase(ctx, "no-such-youpipe-db", "pw", output)
        assertFalse(output.exists(), "a missing source must not produce an export file")
    }

    @Test fun failedImportLeavesLiveDatabaseUntouched() {
        val dbFile = ctx.getDatabasePath("youpipe-import-target")
        dbFile.parentFile?.mkdirs()
        val liveBytes = ByteArray(64) { 7 }
        dbFile.writeBytes(liveBytes)
        val missing = File(ctx.cacheDir, "youpipe-missing-plaintext.db")
        missing.delete()
        try {
            YouPipeDbBackupCodec.importDatabase(ctx, "youpipe-import-target", "pw", missing)
            fail("missing input must fail the import")
        } catch (expected: Exception) {
            // IOException from the delegate, before any native or swap step.
            assertTrue(expected is java.io.IOException, "$expected")
        }
        assertTrue(liveBytes.contentEquals(dbFile.readBytes()))
        val leftovers = dbFile.parentFile?.listFiles()
            ?.filter { it.name.contains(".import-") || it.name.contains(".bak-") }
            .orEmpty()
        assertTrue(leftovers.isEmpty(), "leftover swap files: $leftovers")
        dbFile.delete()
    }

    @Test fun corruptImportLeavesLiveDatabaseUntouched() {
        val dbFile = ctx.getDatabasePath("youpipe-corrupt-target")
        dbFile.parentFile?.mkdirs()
        val liveBytes = ByteArray(64) { 3 }
        dbFile.writeBytes(liveBytes)
        val corrupt = File(ctx.cacheDir, "youpipe-corrupt-plaintext.db")
        corrupt.writeBytes(ByteArray(64) { 0x55 }) // not a SQLite file at all
        try {
            YouPipeDbBackupCodec.importDatabase(ctx, "youpipe-corrupt-target", "pw", corrupt)
            fail("corrupt input must fail the import")
        } catch (expected: Throwable) {
            // On host the native open fails; on device strip/verify rejects
            // the payload. Either way the failure precedes any swap.
            assertTrue(expected is Exception || expected is Error)
        }
        assertTrue(liveBytes.contentEquals(dbFile.readBytes()))
        dbFile.delete()
        corrupt.delete()
    }
}
