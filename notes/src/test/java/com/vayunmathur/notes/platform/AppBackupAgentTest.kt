package com.vayunmathur.notes.platform

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.content.res.XmlResourceParser
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.notes.data.DB_NAME
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.BackupDataInputBuilder
import org.robolectric.shadows.BackupDataOutputFactory

/**
 * Platform backup for Notes' real manifest agent ([AppBackupAgent]).
 *
 * Host limit: SQLCipher's native library cannot load on a JVM, so with no
 * live notes-db file present the codec exports nothing and this suite proves
 * the round-trip for everything around it (settings + note images through
 * the real agent's onBackup -> onRestore, DB codec/config wiring, manifest
 * and extraction-rules shape, and the clean-start guarantee that restore
 * drops no undecryptable database file). The native export/import itself is
 * device-provable (see :library:room's on-device codec tests).
 */
@RunWith(RobolectricTestRunner::class)
class AppBackupAgentTest {
    companion object {
        @org.junit.BeforeClass
        @JvmStatic
        fun installKeyStore() = FakeAndroidKeyStore.install()
    }

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun attachedAgent(): AppBackupAgent {
        val agent = AppBackupAgent()
        val attach = ContextWrapper::class.java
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
    fun agentDeclaresSqlCipherCodecForNotesDb() {
        DatabaseHelper(ctx).storePassphrase("notes-backup-test-passphrase")
        val agent = attachedAgent()
        assertEquals(SqlCipherDbCodec, agent.dbCodec)
        assertEquals(listOf(DB_NAME to "notes-backup-test-passphrase"), agent.dbConfigs)
        assertEquals(listOf("datastore_default"), agent.datastoreNames)
        assertEquals(listOf("note_images"), agent.extraFiles.map { it.name })
    }

    @Test
    fun agentMintsPassphraseWhenNoneExistsYet() {
        // The restore-target case: no AndroidKeyStore key has ever been
        // generated on this device, so the agent must mint the passphrase the
        // codec re-encrypts under (and the first real open later decrypts).
        DatabaseHelper(ctx).deleteKey()
        val agent = attachedAgent()
        val configs = agent.dbConfigs
        assertEquals(1, configs.size)
        assertEquals(DB_NAME, configs.single().first)
        assertTrue(configs.single().second.isNotBlank())
        assertEquals(configs.single().second, DatabaseHelper(ctx).getPassphrase())
    }

    @Test
    fun realAgentBackupThenRestoreRoundTripsSettingsAndImages() {
        val agent = attachedAgent()
        val dbFile = ctx.getDatabasePath(DB_NAME)
        dbFile.delete()

        val settingsFile =
            File(ctx.filesDir, "datastore_default.preferences_pb")
                .apply {
                    parentFile?.mkdirs()
                    writeBytes(byteArrayOf(11, 22, 33, 44))
                }
        val imageFile =
            File(ctx.filesDir, "note_images/fixed-image.jpg")
                .apply {
                    parentFile?.mkdirs()
                    writeBytes(byteArrayOf(55, 66, 77))
                }

        val stateFile = File(ctx.cacheDir, "notes-backup-state.bin").apply { delete() }
        val output = BackupDataOutputFactory.newInstance()
        agent.onBackup(null, output, pfd(stateFile))
        val entities = Shadows.shadowOf(output).entities
        assertEquals(1, entities.size)
        val entity = entities.single()
        assertEquals("full_backup", entity.key())

        // The zip the agent would ship carries settings + images, and no
        // database entry while no live DB exists on this host.
        val entryNames = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(entity.data())).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entryNames += entry.name
                entry = zip.nextEntry
            }
        }
        assertTrue("datastore_default.preferences_pb" in entryNames, "$entryNames")
        assertTrue(entryNames.any { it.startsWith("note_images") }, "$entryNames")
        assertTrue(entryNames.none { it.contains(DB_NAME) }, "$entryNames")

        settingsFile.delete()
        imageFile.parentFile?.deleteRecursively()
        assertTrue(!settingsFile.exists() && !imageFile.exists())

        val restoreState = File(ctx.cacheDir, "notes-restore-state.bin").apply { delete() }
        val input = BackupDataInputBuilder.newBuilder().addEntity(entity).build()
        agent.onRestore(input, 1, pfd(restoreState))

        assertEquals(listOf<Byte>(11, 22, 33, 44), settingsFile.readBytes().toList())
        assertEquals(listOf<Byte>(55, 66, 77), imageFile.readBytes().toList())
        // Clean-start guarantee: restore dropped no notes-db file at all, so
        // the first open creates a fresh database instead of failing on
        // ciphertext keyed to the old device.
        assertFalse(dbFile.exists(), "restore must not drop an undecryptable notes-db")
        assertEquals(8, restoreState.length())
    }

    @Test
    fun manifestDeclaresAgentAndExtractionRulesExcludeRawDatabases() {
        val info = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        assertEquals(
            "com.vayunmathur.notes.platform.AppBackupAgent",
            info.backupAgentName,
        )
        assertTrue(info.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)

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
                            "${parser.name}:${parser.getAttributeValue(null, "domain")}:" +
                                parser.getAttributeValue(null, "path"),
                        )
                    }
                }
            }
            if (event == XmlResourceParser.END_TAG && parser.name in sections) section = null
            event = parser.next()
        }
        for (channel in listOf("cloud-backup", "device-transfer")) {
            val rules = sections[channel].orEmpty()
            assertTrue("include:file:." in rules, "$channel carries files by copy: $rules")
            for (db in listOf(DB_NAME, "passwords-db")) {
                for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                    assertTrue(
                        "exclude:database:$db$suffix" in rules,
                        "$channel must exclude raw $db$suffix: $rules",
                    )
                }
            }
            assertTrue(
                "exclude:sharedpref:secure_prefs.xml" in rules,
                "$channel must exclude the wrapped passphrase: $rules",
            )
        }
    }
}
