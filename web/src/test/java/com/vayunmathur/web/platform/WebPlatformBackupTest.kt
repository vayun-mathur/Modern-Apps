package com.vayunmathur.web.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.XmlResourceParser
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import com.vayunmathur.web.data.DB_NAME
import com.vayunmathur.web.data.webDbConfigs
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.BackupDataInputBuilder

/**
 * Stock-OS platform backup for Web's real [AppBackupAgent].
 *
 * Host-strongest evidence available: the SQLCipher codec's native library
 * cannot load on a host JVM, so a true encrypted-database round trip cannot
 * run here (the library's own codec tests prove its pre-native contract and
 * that a failed import leaves the live database untouched; that import
 * safety is re-proven below against Web's actual database name). What this
 * test does prove end to end on the host:
 *
 *  - the manifest selects [AppBackupAgent] (key/value cloud backup, coherent
 *    with the device-transfer rules parsed below);
 *  - the agent's wiring: codec, the one database config and `web_prefs`;
 *  - a backup -> restore round trip of the declared preferences through
 *    Robolectric's backup-data streams, byte-identical at the file level;
 *  - [webDbConfigs] mints a passphrase on a fresh (never-run) device and
 *    then reuses it, which is what lets the codec re-encrypt on restore;
 *  - both data-extraction sections exclude the raw SQLCipher database, the
 *    wrapped passphrase and the whole WebView profile on both channels.
 *
 * The remaining device-only step is the codec's sqlcipher_export /
 * re-encrypt itself, exercised on device by :library:room's codec.
 */
@RunWith(RobolectricTestRunner::class)
class WebPlatformBackupTest {

    companion object {
        @org.junit.BeforeClass
        @JvmStatic
        fun installKeyStore() = FakeAndroidKeyStore.install()
    }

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
    fun manifestSelectsBackupAgentWithBackupAllowed() {
        val info = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        assertTrue(info.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0, "allowBackup must stay on")
        assertEquals(
            "com.vayunmathur.web.platform.AppBackupAgent",
            info.backupAgentName,
            "manifest must declare the codec backup agent",
        )
    }

    @Test
    fun agentWiringCarriesDatabaseAndPrefsOnly() {
        val agent = AppBackupAgent()
        assertTrue(agent.dbCodec === SqlCipherDbCodec, "database must go through the re-keying codec")
        assertEquals(listOf("web_prefs"), agent.prefNames)
        assertTrue(agent.datastoreNames.isEmpty(), "web has no DataStore")
        assertTrue(agent.extraFiles.isEmpty(), "no raw files (favicons/shields/app_webview) are carried")
    }

    @Test
    fun webDbConfigsMintsThenReusesPassphrase() {
        DatabaseHelper(ctx).deleteKey()
        try {
            val first = webDbConfigs(ctx)
            assertEquals(listOf(DB_NAME), first.map { it.first })
            assertTrue(first.single().second.isNotBlank(), "a passphrase is minted on a fresh device")
            assertEquals(first, webDbConfigs(ctx), "the minted passphrase is the one Room will reuse")
        } finally {
            DatabaseHelper(ctx).deleteKey()
        }
    }

    @Test
    fun backupThenRestoreRoundTripsWebPrefs() {
        val agent = attachedAgent()
        ctx.getSharedPreferences("web_prefs", Context.MODE_PRIVATE).edit()
            .putString("web_search_engine", "BING")
            .putBoolean("web_js_enabled", false)
            .putString("web_saved_tabs", "[{\"id\":\"t1\"}]")
            .commit()
        val prefsFile = File(ctx.dataDir, "shared_prefs/web_prefs.xml")
        assertTrue(prefsFile.exists(), "seeded prefs file exists")
        val seededBytes = prefsFile.readBytes()

        val stateFile = File(ctx.cacheDir, "web-backup-state.bin").apply { delete() }
        val output = org.robolectric.shadows.BackupDataOutputFactory.newInstance()
        agent.onBackup(null, output, pfd(stateFile))
        val entities = Shadows.shadowOf(output).entities
        assertEquals(1, entities.size)
        assertEquals("full_backup", entities.single().key())

        ctx.getSharedPreferences("web_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        prefsFile.delete()
        assertTrue(!prefsFile.exists())

        val restoreState = File(ctx.cacheDir, "web-restore-state.bin").apply { delete() }
        val input = BackupDataInputBuilder.newBuilder().addEntity(entities.single()).build()
        agent.onRestore(input, 1, pfd(restoreState))

        assertTrue(prefsFile.exists(), "prefs XML restored")
        assertEquals(seededBytes.toList(), prefsFile.readBytes().toList(), "prefs restore byte-identically")
        assertEquals(8, restoreState.length())
    }

    @Test
    fun failedCodecImportLeavesLiveDatabaseUntouched() {
        val dbFile = ctx.getDatabasePath(DB_NAME)
        dbFile.parentFile?.mkdirs()
        val liveBytes = ByteArray(64) { 7 }
        dbFile.writeBytes(liveBytes)
        val wal = File("${dbFile.path}-wal").apply { writeBytes(byteArrayOf(2)) }
        val shm = File("${dbFile.path}-shm").apply { writeBytes(byteArrayOf(3)) }
        val input = File(ctx.cacheDir, "web-corrupt-plaintext.db")
        input.writeBytes(ByteArray(64) { 0x55 })
        try {
            // Host cannot load SQLCipher (and this input is not SQLite at
            // all): either way the import must fail before any swap.
            runCatching {
                SqlCipherDbCodec.importDatabase(ctx, DB_NAME, "pw", input)
            }
            assertTrue(dbFile.exists())
            assertEquals(liveBytes.toList(), dbFile.readBytes().toList())
            assertEquals(listOf<Byte>(2), wal.readBytes().toList())
            assertEquals(listOf<Byte>(3), shm.readBytes().toList())
            val leftovers = dbFile.parentFile?.listFiles()
                ?.filter { it.name.contains(".import-") || it.name.contains(".bak-") }
                .orEmpty()
            assertTrue(leftovers.isEmpty(), "leftover swap files: $leftovers")
        } finally {
            dbFile.delete(); wal.delete(); shm.delete(); input.delete()
        }
    }

    @Test
    fun extractionRulesExcludeRawDatabasePassphraseAndWebViewOnBothChannels() {
        val resId = ctx.resources.getIdentifier("data_extraction_rules", "xml", ctx.packageName)
        assertTrue(resId != 0, "manifest dataExtractionRules resource resolves")
        val parser: XmlResourceParser = ctx.resources.getXml(resId)
        val sections = mutableMapOf<String, MutableList<Triple<String, String, String>>>()
        var section: String? = null
        var event = parser.eventType
        while (event != XmlResourceParser.END_DOCUMENT) {
            if (event == XmlResourceParser.START_TAG) {
                when (parser.name) {
                    "cloud-backup", "device-transfer" -> {
                        section = parser.name
                        sections[section] = mutableListOf()
                    }
                    "include", "exclude" -> section?.let {
                        sections.getValue(it).add(
                            Triple(
                                parser.name,
                                parser.getAttributeValue(null, "domain") ?: "",
                                parser.getAttributeValue(null, "path") ?: "",
                            ),
                        )
                    }
                }
            }
            if (event == XmlResourceParser.END_TAG && parser.name in sections) section = null
            event = parser.next()
        }
        assertEquals(
            sections["cloud-backup"]?.toSet(), sections["device-transfer"]?.toSet(),
            "cloud and device-transfer rules must be coherent",
        )
        for (channel in listOf("cloud-backup", "device-transfer")) {
            val rules = sections[channel].orEmpty()
            fun has(action: String, domain: String, path: String) =
                Triple(action, domain, path) in rules
            assertTrue(has("include", "database", "."), "$channel includes databases generally")
            assertTrue(has("exclude", "database", "web-browser-db"), "$channel must not copy the raw DB")
            assertTrue(has("exclude", "database", "web-browser-db-wal"), "$channel excludes the WAL")
            assertTrue(has("exclude", "database", "web-browser-db-shm"), "$channel excludes the SHM")
            assertTrue(has("exclude", "database", "web-browser-db-journal"), "$channel excludes the journal")
            assertTrue(has("exclude", "sharedpref", "secure_prefs.xml"), "$channel excludes the wrapped passphrase")
            assertTrue(has("exclude", "root", "app_webview"), "$channel excludes cookies/cache/WebView profile")
            assertTrue(has("exclude", "file", "shields"), "$channel excludes the regenerable shields snapshot")
            assertTrue(
                rules.none { it.first == "include" && it.second == "external" },
                "$channel must not include external storage",
            )
        }
        assertNotNull(sections["cloud-backup"])
    }
}
