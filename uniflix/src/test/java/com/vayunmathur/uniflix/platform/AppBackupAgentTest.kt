package com.vayunmathur.uniflix.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BackupHelper
import com.vayunmathur.library.util.DbBackupCodec
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.uniflix.data.UNIFLIX_DB_NAME
import com.vayunmathur.uniflix.data.uniflixDbConfigs
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser

/**
 * Host-strongest backup tests for Uniflix. The SQLCipher native library
 * cannot load on a host JVM, so the actual `sqlcipher_export` round-trip
 * is device-provable only; here we prove everything around it: the agent
 * wiring, the extraction rules that keep the raw encrypted DB and the
 * wrapped passphrase out of platform backup, the pre-native codec
 * contract for `uniflix-db`, and a full BackupHelper backup/restore
 * round-trip with a fake codec standing in for the native export.
 */
@RunWith(RobolectricTestRunner::class)
class AppBackupAgentTest {

    companion object {
        @org.junit.BeforeClass
        @JvmStatic
        fun installKeyStore() = FakeAndroidKeyStore.install()
    }

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    /** Copies the live DB bytes verbatim, standing in for the native export. */
    private object FakeCodec : DbBackupCodec {
        override fun exportDatabase(context: Context, dbName: String, password: String, outputFile: File) {
            val src = context.getDatabasePath(dbName)
            if (!src.exists()) return
            outputFile.parentFile?.mkdirs()
            src.copyTo(outputFile, overwrite = true)
        }

        override fun importDatabase(context: Context, dbName: String, password: String, inputFile: File) {
            val dst = context.getDatabasePath(dbName)
            dst.parentFile?.mkdirs()
            inputFile.copyTo(dst, overwrite = true)
        }
    }

    @Test fun agentWiringUsesSqlCipherCodecAndUniflixStores() {
        val agent = AppBackupAgent()
        assertSame(SqlCipherDbCodec, agent.dbCodec)
        assertEquals(listOf("uniflix_addons"), agent.datastoreNames)
        assertTrue(agent.prefNames.isEmpty(), "secure_prefs must not be restored on a new device")
        assertTrue(agent.extraFiles.isEmpty())
        assertEquals("uniflix-db", UNIFLIX_DB_NAME)
    }

    @Test fun freshDeviceDbConfigsMintsPassphraseInsteadOfThrowing() {
        // Restore-target case: secure_prefs is excluded from backup, so no
        // key exists on the new device. dbConfigs must mint a fresh
        // passphrase (which the codec re-encrypts under) rather than throw
        // from getPassphrase() and skip the whole restore.
        DatabaseHelper(ctx).deleteKey()
        val configs = uniflixDbConfigs(ctx)
        assertEquals(1, configs.size)
        assertEquals(UNIFLIX_DB_NAME, configs.single().first)
        assertTrue(configs.single().second.isNotBlank())
        assertEquals(configs.single().second, DatabaseHelper(ctx).getPassphrase())
        // An attached agent resolves the same configs without throwing.
        val agent = AppBackupAgent()
        val attach = android.content.ContextWrapper::class.java
            .getDeclaredMethod("attachBaseContext", Context::class.java)
        attach.isAccessible = true
        attach.invoke(agent, ctx)
        assertEquals(configs, agent.dbConfigs)
    }

    @Test fun manifestDeclaresBackupAgent() {
        val info = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        assertEquals(
            "com.vayunmathur.uniflix.platform.AppBackupAgent",
            info.backupAgentName,
        )
        assertTrue(ctx.resources.getIdentifier("data_extraction_rules", "xml", ctx.packageName) != 0)
    }

    @Test fun extractionRulesExcludeRawDbAndSecurePrefsInBothSections() {
        val resId = ctx.resources.getIdentifier("data_extraction_rules", "xml", ctx.packageName)
        assertTrue(resId != 0)
        val parser = ctx.resources.getXml(resId)
        val excludes = mutableListOf<Triple<String, String, String>>()
        var section = ""
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "cloud-backup", "device-transfer" -> section = parser.name
                    "exclude" -> excludes += Triple(
                        section,
                        parser.getAttributeValue(null, "domain") ?: "",
                        parser.getAttributeValue(null, "path") ?: "",
                    )
                }
            }
            event = parser.next()
        }
        for (sec in listOf("cloud-backup", "device-transfer")) {
            assertTrue(Triple(sec, "database", "uniflix-db") in excludes, "$sec must exclude uniflix-db")
            assertTrue(Triple(sec, "database", "uniflix-db-wal") in excludes, "$sec must exclude wal")
            assertTrue(Triple(sec, "database", "uniflix-db-shm") in excludes, "$sec must exclude shm")
            assertTrue(Triple(sec, "database", "uniflix-db-journal") in excludes, "$sec must exclude journal")
            assertTrue(
                Triple(sec, "sharedpref", "secure_prefs.xml") in excludes,
                "$sec must exclude secure_prefs.xml",
            )
        }
    }

    @Test fun backupHelperRoundTripsDbAndDatastoreWithFakeCodec() {
        val dbFile = ctx.getDatabasePath(UNIFLIX_DB_NAME)
        dbFile.parentFile?.mkdirs()
        dbFile.writeBytes(byteArrayOf(1, 2, 3, 4))
        val dsFile = File(ctx.filesDir, "datastore/uniflix_addons.preferences_pb")
        dsFile.parentFile?.mkdirs()
        dsFile.writeBytes(byteArrayOf(9, 8, 7))

        val out = ByteArrayOutputStream()
        BackupHelper.performFullBackup(
            ctx, listOf(UNIFLIX_DB_NAME to "pw"), listOf("uniflix_addons"),
            emptyList(), emptyList(), out, FakeCodec,
        )
        assertTrue(out.size() > 0)

        dbFile.delete(); dsFile.delete()
        assertFalse(dbFile.exists()); assertFalse(dsFile.exists())

        BackupHelper.performFullRestore(
            ctx, listOf(UNIFLIX_DB_NAME to "pw"), listOf("uniflix_addons"),
            emptyList(), emptyMap(), ByteArrayInputStream(out.toByteArray()), FakeCodec,
        )
        assertTrue(byteArrayOf(1, 2, 3, 4).contentEquals(dbFile.readBytes()))
        assertTrue(byteArrayOf(9, 8, 7).contentEquals(dsFile.readBytes()))
        dbFile.delete(); dsFile.delete()
    }

    @Test fun sqlCipherCodecPreNativeContractForUniflixDb() {
        // Exporting a missing DB writes nothing (returns before native load).
        val output = File(ctx.cacheDir, "uniflix-export-missing.db")
        if (output.exists()) output.delete()
        SqlCipherDbCodec.exportDatabase(ctx, UNIFLIX_DB_NAME, "pw", output)
        assertFalse(output.exists())

        // A failed import (native unavailable on host; corrupt on device)
        // must leave the live DB and sidecars byte-for-byte untouched.
        val dbFile = ctx.getDatabasePath(UNIFLIX_DB_NAME)
        dbFile.parentFile?.mkdirs()
        dbFile.writeBytes(byteArrayOf(1))
        val wal = File("${dbFile.path}-wal").apply { writeBytes(byteArrayOf(2)) }
        val input = File(ctx.cacheDir, "uniflix-import-plain.db")
        input.writeBytes(ByteArray(32) { 5 })
        try {
            runCatching { SqlCipherDbCodec.importDatabase(ctx, UNIFLIX_DB_NAME, "pw", input) }
            assertTrue(byteArrayOf(1).contentEquals(dbFile.readBytes()))
            assertTrue(byteArrayOf(2).contentEquals(wal.readBytes()))
            val leftovers = dbFile.parentFile?.listFiles()
                ?.filter { it.name.contains(".import-") || it.name.contains(".bak-") }.orEmpty()
            assertTrue(leftovers.isEmpty(), "leftover swap files: $leftovers")
            assertNotNull(dbFile)
        } finally {
            dbFile.delete(); wal.delete(); input.delete()
        }
    }
}
