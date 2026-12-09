package com.vayunmathur.launcher.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.launcher.R
import com.vayunmathur.launcher.data.LAUNCHER_DB_NAME
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BackupHelper
import com.vayunmathur.library.util.DbBackupCodec
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser

/**
 * Platform-backup wiring for the launcher.
 *
 * Host limit, stated plainly: the SQLCipher codec's transform and the
 * AndroidKeyStore passphrase unwrap cannot run on a host JVM (no native
 * SQLCipher library, no AndroidKeyStore provider), so no host test can
 * execute the encrypted export/import itself. What can be proven here,
 * and is: the manifest names this agent with backup allowed; the agent
 * wires the real codec, the real database name, both DataStores and the
 * watch files; the extraction rules exclude the raw database and its
 * passphrase from both cloud and device transfer; the full payload
 * (plaintext DB stand-in + DataStores + watch JSON) round-trips through
 * BackupHelper exactly as BaseBackupAgent drives it; and a codec import
 * that cannot proceed leaves the live database byte-for-byte untouched.
 * The remaining device-only step is SqlCipherDbCodec's verified
 * build-verify-swap re-encryption under the restored device's passphrase,
 * covered on device by :library:room's DeviceDatabaseTest.
 */
@RunWith(RobolectricTestRunner::class)
class AppBackupAgentTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun agent(): AppBackupAgent =
        Robolectric.buildBackupAgent(AppBackupAgent::class.java).create().get()

    @Test fun manifestDeclaresBackupAgentWithBackupAllowed() {
        val info = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        assertTrue(info.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0, "allowBackup")
        assertEquals(AppBackupAgent::class.java.name, info.backupAgentName)
    }

    @Test fun agentWiresCodecDatabaseDatastoresAndWatchFiles() {
        val agent = agent()
        assertSame(SqlCipherDbCodec, agent.dbCodec)
        assertEquals("launcher-db", LAUNCHER_DB_NAME)
        assertEquals(
            listOf(AppBackupAgent.DATASTORE_DEFAULT_NAME, AppBackupAgent.TV_DATASTORE_NAME),
            agent.datastoreNames,
        )
        assertEquals(
            listOf(
                AppBackupAgent.WEAR_FAVORITES_FILE,
                AppBackupAgent.WEAR_RECENTS_FILE,
                AppBackupAgent.WEAR_PREFS_FILE,
            ),
            agent.extraFiles.map { it.name },
        )
        assertTrue(agent.extraFiles.all { it.parentFile == ctx.filesDir })
        assertNotNull(agent.dbCodec)
    }

    @Test fun extractionRulesExcludeRawDatabaseAndPassphraseEverywhere() {
        val excludes = mutableSetOf<String>()
        val includes = mutableSetOf<String>()
        val parser = ctx.resources.getXml(R.xml.data_extraction_rules)
        var event = parser.eventType
        var section = ""
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "cloud-backup", "device-transfer" -> section = parser.name
                    "exclude" -> excludes += "$section/${parser.getAttributeValue(null, "domain")}" +
                        "/${parser.getAttributeValue(null, "path")}"
                    "include" -> includes += "$section/${parser.getAttributeValue(null, "domain")}"
                }
            }
            event = parser.next()
        }
        for (s in listOf("cloud-backup", "device-transfer")) {
            for (path in listOf("launcher-db", "launcher-db-wal", "launcher-db-shm", "launcher-db-journal")) {
                assertTrue("$s/database/$path" in excludes, "missing exclude $s $path")
            }
            assertTrue("$s/sharedpref/secure_prefs.xml" in excludes, "missing secure_prefs exclude $s")
            assertTrue("$s/file" in includes, "files must still transfer $s")
            assertTrue("$s/database" in includes, "database domain kept (excludes carve out the DB) $s")
        }
    }

    /** Stands in for SqlCipherDbCodec's plaintext export/import (native, host-unavailable). */
    private class FakeCodec : DbBackupCodec {
        var exportedDbName: String? = null
        var importedBytes: ByteArray? = null
        override fun exportDatabase(context: Context, dbName: String, password: String, outputFile: File) {
            exportedDbName = dbName
            outputFile.parentFile?.mkdirs()
            outputFile.writeBytes(PLAIN_DB)
        }
        override fun importDatabase(context: Context, dbName: String, password: String, inputFile: File) {
            importedBytes = inputFile.readBytes()
        }
        companion object { val PLAIN_DB = "plaintext-launcher-db".toByteArray() }
    }

    @Test fun backupPayloadRoundTripsThroughHelper() {
        val agent = agent()
        val defaultPrefs = File(ctx.filesDir, "datastore_default.preferences_pb")
        val tvPrefs = File(ctx.filesDir, "datastore/tvlauncher_config.preferences_pb")
        val favorites = File(ctx.filesDir, AppBackupAgent.WEAR_FAVORITES_FILE)
        val recents = File(ctx.filesDir, AppBackupAgent.WEAR_RECENTS_FILE)
        val wearPrefs = File(ctx.filesDir, AppBackupAgent.WEAR_PREFS_FILE)
        tvPrefs.parentFile?.mkdirs()
        defaultPrefs.writeText("default-prefs")
        tvPrefs.writeText("tv-prefs")
        favorites.writeText("favorites-json")
        recents.writeText("recents-json")
        wearPrefs.writeText("wear-prefs-json")

        val codec = FakeCodec()
        val zipBytes = ByteArrayOutputStream().also { out ->
            BackupHelper.performFullBackup(
                ctx,
                listOf(LAUNCHER_DB_NAME to "host-passphrase"),
                agent.datastoreNames,
                agent.prefNames,
                agent.extraFiles,
                out,
                codec,
            )
        }.toByteArray()
        assertEquals(LAUNCHER_DB_NAME, codec.exportedDbName)

        val entries = ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            generateSequence { zis.nextEntry?.name }.toSet()
        }
        assertTrue("launcher-db.db" in entries, "plaintext DB in payload: $entries")
        assertTrue("datastore_default.preferences_pb" in entries, "default prefs in payload: $entries")
        assertTrue("tvlauncher_config.preferences_pb" in entries, "tv prefs in payload: $entries")
        assertTrue(AppBackupAgent.WEAR_FAVORITES_FILE in entries, "favorites in payload: $entries")
        assertTrue(AppBackupAgent.WEAR_RECENTS_FILE in entries, "recents in payload: $entries")
        assertTrue(AppBackupAgent.WEAR_PREFS_FILE in entries, "wear prefs in payload: $entries")

        listOf(defaultPrefs, tvPrefs, favorites, recents, wearPrefs).forEach { it.delete() }
        BackupHelper.performFullRestore(
            ctx,
            listOf(LAUNCHER_DB_NAME to "host-passphrase"),
            agent.datastoreNames,
            agent.prefNames,
            agent.extraFiles.associateBy { it.name },
            ByteArrayInputStream(zipBytes),
            codec,
        )
        assertEquals("default-prefs", defaultPrefs.readText())
        assertEquals("tv-prefs", tvPrefs.readText())
        assertEquals("favorites-json", favorites.readText())
        assertEquals("recents-json", recents.readText())
        assertEquals("wear-prefs-json", wearPrefs.readText())
        assertTrue(FakeCodec.PLAIN_DB.contentEquals(codec.importedBytes!!), "DB payload round-trips")
    }

    @Test fun failedCodecImportLeavesLiveDatabaseUntouched() {
        val dbFile = ctx.getDatabasePath(LAUNCHER_DB_NAME)
        dbFile.parentFile?.mkdirs()
        val liveBytes = ByteArray(64) { 7 }
        dbFile.writeBytes(liveBytes)
        val input = File(ctx.cacheDir, "launcher-restore-plaintext.db").apply {
            writeBytes(ByteArray(64) { 0x55 })
        }
        try {
            // Host JVM cannot load native SQLCipher, so this cannot proceed;
            // on a device a corrupt input fails verification the same way.
            // Either failure must leave the live database untouched.
            runCatching {
                SqlCipherDbCodec.importDatabase(ctx, LAUNCHER_DB_NAME, "host-passphrase", input)
            }
            assertTrue(dbFile.exists())
            assertTrue(liveBytes.contentEquals(dbFile.readBytes()), "live DB replaced by failed import")
            val leftovers = dbFile.parentFile?.listFiles()
                ?.filter { it.name.contains(".import-") || it.name.contains(".bak-") }
                .orEmpty()
            assertTrue(leftovers.isEmpty(), "leftover swap files: $leftovers")
        } finally {
            dbFile.delete()
            input.delete()
        }
    }
}
