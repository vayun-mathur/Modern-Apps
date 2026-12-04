package com.vayunmathur.translate.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.library.util.DbBackupCodec
import com.vayunmathur.library.util.databases
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.translate.data.PlainSqlCipherDriverShadow
import com.vayunmathur.translate.data.TRANSLATE_DB_NAME
import com.vayunmathur.translate.data.TranslateDatabase
import com.vayunmathur.translate.data.TranslateRepository
import com.vayunmathur.translate.data.TranslateSettings
import com.vayunmathur.translate.data.pollDb
import com.vayunmathur.translate.data.runDb
import com.vayunmathur.translate.data.translateDbConfigs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.BeforeClass
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.BackupDataEntity
import org.robolectric.shadows.BackupDataInputBuilder
import org.robolectric.shadows.BackupDataOutputFactory
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Host-strongest backup checks. The production codec is SQLCipher-native and
 * cannot load on a host JVM, so the round-trip drives the production agent
 * contract (translateDbConfigs + translation-settings datastore through
 * [BaseBackupAgent]) with a plaintext codec stand-in instead: on the host the
 * shadowed driver stores plaintext SQLite, so a byte copy is exactly what
 * sqlcipher_export produces on device. The production codec's own host
 * contracts are pinned in SqlCipherDbCodecTest; its native round-trip still
 * needs a device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [PlainSqlCipherDriverShadow::class])
class BackupWiringTest {
    /** Host stand-in for the native codec (see class doc). */
    private object HostPlaintextCodec : DbBackupCodec {
        override fun exportDatabase(
            context: Context,
            dbName: String,
            password: String,
            outputFile: File,
        ) {
            val source = context.getDatabasePath(dbName)
            if (!source.exists()) return
            outputFile.parentFile?.mkdirs()
            source.copyTo(outputFile, overwrite = true)
        }

        override fun importDatabase(
            context: Context,
            dbName: String,
            password: String,
            inputFile: File,
        ) {
            val target = context.getDatabasePath(dbName)
            target.parentFile?.mkdirs()
            inputFile.copyTo(target, overwrite = true)
            File("${target.path}-wal").delete()
            File("${target.path}-shm").delete()
            File("${target.path}-journal").delete()
        }
    }

    private class HostAgent : BaseBackupAgent() {
        override val dbCodec = HostPlaintextCodec
        override val dbConfigs: List<Pair<String, String>>
            get() = translateDbConfigs(attached)
        override val datastoreNames = listOf("translate_settings")

        lateinit var attached: Context

        fun attach(ctx: Context) {
            attached = ctx
            attachBaseContext(ctx)
        }
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun pfd(file: File): ParcelFileDescriptor {
        if (!file.exists()) file.writeBytes(ByteArray(0))
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)
    }

    /**
     * Closes the Room database and drops the cached singleton, so the next
     * [TranslateRepository.get] rebuilds against whatever file is live —
     * the host mirror of the process restart a real restore implies.
     */
    private fun closeAndResetRepository() {
        databases[TranslateDatabase::class]?.close()
        databases.remove(TranslateDatabase::class)
        val instanceField = TranslateRepository::class.java.getDeclaredField("instance")
        instanceField.isAccessible = true
        instanceField.set(null, null)
    }

    private fun rulesFile(): File {
        val moduleRelative = File("src/main/res/xml/data_extraction_rules.xml")
        if (moduleRelative.isFile) return moduleRelative
        val repoRelative = File("translate/src/main/res/xml/data_extraction_rules.xml")
        if (repoRelative.isFile) return repoRelative
        error("data_extraction_rules.xml not found from ${File(".").absolutePath}")
    }

    private fun sectionRules(
        rules: Element,
        section: String,
    ): Set<Pair<String, String>> {
        val result = mutableSetOf<Pair<String, String>>()
        val sections = rules.getElementsByTagName(section)
        for (i in 0 until sections.length) {
            val node = sections.item(i) as Element
            val children = node.childNodes
            for (j in 0 until children.length) {
                val child = children.item(j)
                if (child is Element) {
                    result += child.tagName to "${child.getAttribute("domain")}/${child.getAttribute("path")}"
                }
            }
        }
        return result
    }

    @Test
    fun `manifest allows backup and declares the codec agent`() {
        val info = context.packageManager.getApplicationInfo(context.packageName, 0)
        assertTrue(info.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
        assertEquals(
            "com.vayunmathur.translate.platform.AppBackupAgent",
            info.backupAgentName,
        )

        val agent = AppBackupAgent()
        assertTrue(agent.dbCodec === SqlCipherDbCodec)
        assertEquals(listOf("translate_settings"), agent.datastoreNames)
    }

    @Test
    fun `db configs pair the translate database with its live passphrase`() {
        val repo = TranslateRepository.get(context)
        runDb { repo.record("wiring-check", "revisar", "en", "es") }

        val configs = translateDbConfigs(context)
        assertEquals(1, configs.size)
        assertEquals(TRANSLATE_DB_NAME, configs.single().first)
        assertEquals(DatabaseHelper(context).getPassphrase(), configs.single().second)

        // Restore target: no key minted yet, so reading the config must mint
        // one the fresh database can actually be encrypted under.
        DatabaseHelper(context).deleteKey()
        val minted = translateDbConfigs(context)
        assertTrue(minted.single().second.isNotBlank())
        assertEquals(DatabaseHelper(context).getPassphrase(), minted.single().second)
    }

    @Test
    fun `extraction rules never carry the raw database key or models`() {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(rulesFile())
        val root = document.documentElement

        for (section in listOf("cloud-backup", "device-transfer")) {
            val rules = sectionRules(root, section)
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                assertTrue(
                    "exclude" to "database/translate-db$suffix" in rules,
                    "$section must exclude translate-db$suffix: $rules",
                )
            }
            assertTrue("exclude" to "sharedpref/secure_prefs.xml" in rules, "$section: $rules")
            for (modelDir in listOf("nllb600", "madlad400", "small100")) {
                assertTrue(
                    "exclude" to "external/$modelDir" in rules,
                    "$section must exclude $modelDir: $rules",
                )
            }
            assertTrue("include" to "file/." in rules, "$section carries settings files: $rules")
            assertTrue(
                (rules.none { it == "include" to "database/translate-db" }),
                "$section must not include the raw DB: $rules",
            )
        }
        val cloud = root.getElementsByTagName("cloud-backup").item(0) as Element
        assertEquals("true", cloud.getAttribute("disableIfNoEncryptionCapabilities"))
    }

    @Test
    fun `agent round trip preserves history favourites and settings`() {
        // Robolectric sandboxes are per method but the repository singleton
        // is static, so an earlier method in this class may have left one
        // bound to its own sandbox. Drop it and seed through a fresh one.
        closeAndResetRepository()
        val repo = TranslateRepository.get(context)
        runDb {
            repo.clearHistory()
            repo.record("hello", "hola", "en", "es")
            repo.record("goodbye", "adios", "en", "es")
        }
        val seeded =
            pollDb({ repo.history.first() }) { rows ->
                rows.any { it.sourceText == "hello" } && rows.any { it.sourceText == "goodbye" }
            }
        val hello = seeded.single { it.sourceText == "hello" }
        runDb { repo.setFavorite(hello.id, true) }
        runBlocking {
            val settings = TranslateSettings(context)
            settings.setSource("fr")
            settings.setTarget("de")
        }
        val settingsFile = File(context.filesDir, "datastore/translate_settings.preferences_pb")
        assertTrue(settingsFile.isFile)
        val settingsBytes = settingsFile.readBytes()

        // The codec contract requires the live DB closed before import/export.
        closeAndResetRepository()

        val agent = HostAgent().apply { attach(context) }
        val output = BackupDataOutputFactory.newInstance()
        val backupState = File(context.cacheDir, "translate-backup-state.bin").apply { delete() }
        agent.onBackup(null, output, pfd(backupState))
        val entities = Shadows.shadowOf(output).entities
        assertEquals(1, entities.size)
        val entity = entities.single()
        assertEquals("full_backup", entity.key())

        val entryNames =
            ZipInputStream(ByteArrayInputStream(entity.data())).use { zip ->
                buildList {
                    var entry = zip.nextEntry
                    while (entry != null) {
                        add(entry.name)
                        entry = zip.nextEntry
                    }
                }
            }
        assertTrue("translate-db.db" in entryNames, "backup zip entries: $entryNames")
        assertTrue("translate_settings.preferences_pb" in entryNames, "backup zip entries: $entryNames")

        // Wipe everything the backup is supposed to bring back.
        val dbFile = context.getDatabasePath(TRANSLATE_DB_NAME)
        dbFile.delete()
        File("${dbFile.path}-wal").delete()
        File("${dbFile.path}-shm").delete()
        File("${dbFile.path}-journal").delete()
        settingsFile.delete()
        assertTrue(!dbFile.exists() && !settingsFile.exists())

        val input =
            BackupDataInputBuilder
                .newBuilder()
                .addEntity(BackupDataEntity.create("unrelated_key", "junk"))
                .addEntity(entity)
                .build()
        val restoreState = File(context.cacheDir, "translate-restore-state.bin").apply { delete() }
        agent.onRestore(input, 1, pfd(restoreState))

        assertTrue(dbFile.isFile)
        assertTrue(settingsFile.isFile)
        assertTrue(settingsBytes.contentEquals(settingsFile.readBytes()))

        // The production import leaves an encrypted DB the repository opens
        // natively; the host stand-in leaves the plaintext bytes the shadow
        // driver wrote, so rows are read back with plain SQLite here instead
        // of rebuilding the repository (whose encrypt-existing step is the
        // native hop this host cannot run).
        assertTrue(dbFile.isFile && dbFile.length() > 0)
        val rows =
            android.database.sqlite.SQLiteDatabase
                .openDatabase(dbFile.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
            .use { sqlite ->
                sqlite.rawQuery(
                    "SELECT sourceText, translatedText, isFavorite FROM TranslationRecord",
                    null,
                ).use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            add(Triple(cursor.getString(0), cursor.getString(1), cursor.getInt(2)))
                        }
                    }
                }
            }
        val restoredHello = rows.single { it.first == "hello" }
        assertEquals("hola", restoredHello.second)
        assertEquals(1, restoredHello.third)
        assertNotNull(rows.singleOrNull { it.first == "goodbye" })
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun installFakeKeyStore() = FakeAndroidKeyStore.install()
    }
}
