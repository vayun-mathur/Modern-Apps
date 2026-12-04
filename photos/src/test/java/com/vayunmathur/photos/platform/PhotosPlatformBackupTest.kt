package com.vayunmathur.photos.platform

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.content.res.XmlResourceParser
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.photos.data.PHOTO_DB_NAME
import com.vayunmathur.photos.data.PhotoDatabase
import com.vayunmathur.photos.data.VAULT_DB_NAME
import com.vayunmathur.photos.data.photosDbConfigs
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.BackupDataInputBuilder
import org.robolectric.shadows.BackupDataOutputFactory

/**
 * Platform backup for Photos on stock Android.
 *
 * The photo database is SQLCipher-encrypted under a passphrase wrapped by a
 * non-exportable AndroidKeyStore key, so the raw file can never be a backup
 * payload: shipped raw it restores unopenable. The safe path is the declared
 * [AppBackupAgent], which exports the database to plaintext through
 * [SqlCipherDbCodec] inside the backup payload and re-encrypts it under the
 * new device's key on restore.
 *
 * Host limit, stated plainly: the SQLCipher native library cannot load on a
 * host JVM (see the :library:room codec tests), so the encrypted-content
 * round-trip itself is device-only. What this test proves on host is
 * everything around it: the agent wiring and database name, a fresh-device
 * passphrase mint that lets a restore re-encrypt instead of throwing, the
 * real agent's backup/restore cycle for the non-database payload it
 * declares, the codec's pre-native file contract for this database name,
 * and the extraction rules the platform consults for device transfer.
 */
@RunWith(RobolectricTestRunner::class)
class PhotosPlatformBackupTest {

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
    fun agentCarriesPhotoDatabaseThroughCodec() {
        val agent = attachedAgent()
        assertEquals(SqlCipherDbCodec, agent.dbCodec)
        assertEquals(listOf("datastore_default"), agent.datastoreNames)
        assertTrue(agent.prefNames.isEmpty(), "no SharedPreferences file may ship, least of all secure_prefs")
        assertTrue(agent.extraFiles.isEmpty(), "vault files stay out of the unattended payload")
    }

    @Test
    fun dbConfigsNameHistoricDatabaseAndMintFreshPassphrase() {
        assertEquals("passwords-db", PHOTO_DB_NAME)
        assertEquals("vault-db", VAULT_DB_NAME)
        val configs = photosDbConfigs(ctx)
        assertEquals(listOf(PHOTO_DB_NAME), configs.map { it.first })
        assertTrue(configs.single().second.isNotBlank())
        // Minted once: a second lookup (the restore side) reuses the same passphrase.
        assertEquals(configs, photosDbConfigs(ctx))
    }

    @Test
    fun manifestDeclaresAgentAndAllowBackup() {
        val info = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        assertEquals("com.vayunmathur.photos.platform.AppBackupAgent", info.backupAgentName)
        assertTrue(info.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
    }

    @Test
    fun extractionRulesNeverShipRawPhotoDatabase() {
        val sections = parseExtractionRules()
        for (channel in listOf("cloud-backup", "device-transfer")) {
            val rules = sections[channel].orEmpty()
            assertTrue("exclude:database:$PHOTO_DB_NAME" in rules, "$channel must exclude the raw photo DB, was $rules")
            for (sidecar in listOf("-wal", "-shm", "-journal")) {
                assertTrue(
                    "exclude:database:$PHOTO_DB_NAME$sidecar" in rules,
                    "$channel must exclude the $sidecar sidecar, was $rules",
                )
            }
            assertTrue("exclude:sharedpref:secure_prefs.xml" in rules, "$channel must exclude secure_prefs, was $rules")
            // The database domain is included wholesale (the lint-required
            // shape, as in weather) and the photo database is carved back
            // out by the excludes above: exclude wins over include.
            assertTrue("include:database:." in rules, "$channel must use include-then-exclude, was $rules")
            assertTrue(rules.none { it.startsWith("include:external") }, "$channel must not copy MediaStore files, was $rules")
        }
        // Cloud keeps the hidden vault local; device transfer carries it raw
        // (inside the wholesale file/database includes, with no vault
        // exclude) because its key is the user's password, not the keystore.
        val cloud = sections.getValue("cloud-backup")
        assertTrue("exclude:database:$VAULT_DB_NAME" in cloud, "cloud must exclude vault-db, was $cloud")
        assertTrue("exclude:file:secure_vault" in cloud, "cloud must exclude secure_vault, was $cloud")
        val transfer = sections.getValue("device-transfer")
        assertTrue("include:file:." in transfer, "device transfer must carry app files, was $transfer")
        assertTrue(
            transfer.none { it == "exclude:database:$VAULT_DB_NAME" || it == "exclude:file:secure_vault" },
            "device transfer must not exclude the vault, was $transfer",
        )
    }

    private fun parseExtractionRules(): Map<String, Set<String>> {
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
                    "include", "exclude" -> section?.let {
                        sections.getValue(it).add(
                            "${parser.name}:${parser.getAttributeValue(null, "domain")}:${parser.getAttributeValue(null, "path")}",
                        )
                    }
                }
            }
            if (event == XmlResourceParser.END_TAG && parser.name in sections) section = null
            event = parser.next()
        }
        return sections
    }

    @Test
    fun realAgentBackupThenRestoreRoundTripsDatastore() {
        val agent = attachedAgent()
        val defaultFile = File(ctx.filesDir, "datastore_default.preferences_pb")
            .apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(11, 22, 33, 44, 55)) }

        val stateFile = File(ctx.cacheDir, "photos-backup-state.bin").apply { delete() }
        val output = BackupDataOutputFactory.newInstance()
        agent.onBackup(null, output, pfd(stateFile))
        val entities = Shadows.shadowOf(output).entities
        assertEquals(1, entities.size)
        assertEquals("full_backup", entities.single().key())

        defaultFile.delete()
        assertTrue(!defaultFile.exists())

        val restoreState = File(ctx.cacheDir, "photos-restore-state.bin").apply { delete() }
        val input = BackupDataInputBuilder.newBuilder().addEntity(entities.single()).build()
        agent.onRestore(input, 1, pfd(restoreState))

        assertEquals(listOf<Byte>(11, 22, 33, 44, 55), defaultFile.readBytes().toList())
    }

    @Test
    fun failedCodecImportLeavesLivePhotoDatabaseUntouched() {
        // The codec builds and verifies a replacement beside the live file
        // and only swaps it in once proven good. On host the native layer
        // cannot load (on device a corrupt input fails verification), so
        // the import must fail with the live set byte-for-byte intact.
        val dbFile = ctx.getDatabasePath(PHOTO_DB_NAME)
        dbFile.parentFile?.mkdirs()
        dbFile.writeBytes(byteArrayOf(1))
        val wal = File("${dbFile.path}-wal").apply { writeBytes(byteArrayOf(2)) }
        val shm = File("${dbFile.path}-shm").apply { writeBytes(byteArrayOf(3)) }
        val input = File(ctx.cacheDir, "photos-import-plaintext.db")
        input.writeBytes(ByteArray(32) { 5 })
        try {
            runCatching {
                SqlCipherDbCodec.importDatabase(ctx, PHOTO_DB_NAME, "pw", input)
            }
            assertTrue(dbFile.exists())
            assertTrue(byteArrayOf(1).contentEquals(dbFile.readBytes()))
            assertTrue(byteArrayOf(2).contentEquals(wal.readBytes()))
            assertTrue(byteArrayOf(3).contentEquals(shm.readBytes()))
            val leftovers = dbFile.parentFile?.listFiles()
                ?.filter { it.name.contains(".import-") || it.name.contains(".bak-") }
                .orEmpty()
            assertTrue(leftovers.isEmpty(), "leftover swap files: $leftovers")
        } finally {
            dbFile.delete(); wal.delete(); shm.delete(); input.delete()
        }
    }

    @Test
    fun schemaVersionAndMigrationChainAreUntouched() {
        // Backup preserves the database file as-is; Room applies this same
        // chain on first open after a restore, so it must stay contiguous.
        assertEquals(22 to 23, PhotoDatabase.migrations.last().let { it.startVersion to it.endVersion })
        assertEquals(
            (12..22).map { it to it + 1 },
            PhotoDatabase.migrations.map { it.startVersion to it.endVersion },
        )
        assertEquals((1..11).toSet(), PhotoDatabase.destructiveMigrationFrom)
    }
}
