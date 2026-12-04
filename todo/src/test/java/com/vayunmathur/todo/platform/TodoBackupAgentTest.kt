package com.vayunmathur.todo.platform

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BackupHelper
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.library.util.DbBackupCodec
import com.vayunmathur.todo.R
import com.vayunmathur.todo.data.DB_NAME
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Host-side wiring proof for the platform-backup fix.
 *
 * The real [SqlCipherDbCodec] needs the SQLCipher native library and an
 * AndroidKeyStore-wrapped passphrase, neither of which a host JVM can
 * provide, so the actual encrypted-to-plaintext-to-re-encrypted round
 * trip is device-provable only (see DeviceDatabaseTest in
 * :library:room). What is proven here, at host strength:
 *  - the declared agent wires the real codec, the todo DB config name
 *    and the settings datastore into [BaseBackupAgent];
 *  - the manifest actually declares that agent;
 *  - the extraction rules never ship the raw encrypted DB or the
 *    keystore-bound passphrase on either channel;
 *  - [BackupHelper] (the exact code the agent runs) round-trips a DB
 *    payload through its codec seam plus the settings file, which is
 *    the contract [SqlCipherDbCodec] fulfils on device.
 */
@RunWith(RobolectricTestRunner::class)
class TodoBackupAgentTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun agentWiresCodecDbAndSettingsDatastore() {
        val agent = AppBackupAgent()
        assertTrue(BaseBackupAgent::class.java.isAssignableFrom(AppBackupAgent::class.java))
        assertSame(SqlCipherDbCodec, agent.dbCodec)
        assertEquals(listOf("datastore_default"), agent.datastoreNames)
        assertEquals("todo-db", DB_NAME)
    }

    @Test fun manifestDeclaresBackupAgent() {
        val info = ctx.packageManager.getApplicationInfo(ctx.packageName, PackageManager.GET_META_DATA)
        assertEquals(
            "com.vayunmathur.todo.platform.AppBackupAgent",
            info.backupAgentName,
        )
        assertTrue(info.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
    }

    @Test fun extractionRulesNeverShipRawDbOrPassphrase() {
        val rules = parseExtractionRules()
        assertEquals(setOf("cloud-backup", "device-transfer"), rules.keys)
        for ((section, entries) in rules) {
            fun has(
                action: String,
                domain: String,
                path: String,
            ) = entries.contains(Rule(section, action, domain, path))
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                assertTrue(
                    has("exclude", "database", "todo-db$suffix"),
                    "$section must exclude raw todo-db$suffix",
                )
            }
            assertTrue(
                has("exclude", "sharedpref", "secure_prefs.xml"),
                "$section must exclude the keystore-bound passphrase",
            )
            // No specific include may resurrect the raw files.
            assertTrue(
                entries.none { it.action == "include" && it.domain == "database" && it.path.startsWith("todo-db") },
            )
            assertTrue(entries.none { it.action == "include" && it.path == "secure_prefs.xml" })
            // Settings (files/datastore_default.preferences_pb) ride the file domain.
            assertTrue(has("include", "file", "."), "$section must carry the settings file domain")
        }
    }

    /** Stands in for SqlCipherDbCodec's contract without its native library. */
    private class FakeCodec : DbBackupCodec {
        override fun exportDatabase(
            context: Context,
            dbName: String,
            password: String,
            outputFile: File,
        ) {
            val live = context.getDatabasePath(dbName)
            outputFile.parentFile?.mkdirs()
            outputFile.writeBytes(HEADER + live.readBytes())
            assertEquals("pw", password)
        }

        override fun importDatabase(
            context: Context,
            dbName: String,
            password: String,
            inputFile: File,
        ) {
            val bytes = inputFile.readBytes()
            assertTrue(
                bytes.size >= HEADER.size && HEADER.indices.all { bytes[it] == HEADER[it] },
                "import only accepts codec-exported plaintext",
            )
            val live = context.getDatabasePath(dbName)
            live.parentFile?.mkdirs()
            live.writeBytes(bytes.drop(HEADER.size).toByteArray())
        }

        companion object {
            val HEADER = "PLAIN:".toByteArray()
        }
    }

    @Test fun backupHelperRoundTripsDbThroughCodecAndSettingsFile() {
        val dbFile =
            ctx.getDatabasePath(DB_NAME).apply {
                parentFile?.mkdirs()
                writeText("encrypted-task-rows")
            }
        val settings =
            File(ctx.filesDir, "datastore_default.preferences_pb").apply {
                writeText("settings-bytes")
            }
        val out = ByteArrayOutputStream()
        BackupHelper.performFullBackup(
            ctx,
            dbConfigs = listOf(DB_NAME to "pw"),
            datastoreNames = listOf("datastore_default"),
            extraFiles = emptyList(),
            outputStream = out,
            dbCodec = FakeCodec(),
        )
        assertTrue(out.size() > 0, "backup payload written")

        dbFile.delete()
        settings.delete()

        BackupHelper.performFullRestore(
            ctx,
            dbConfigs = listOf(DB_NAME to "pw"),
            datastoreNames = listOf("datastore_default"),
            extraFilesMapping = emptyMap(),
            inputStream = ByteArrayInputStream(out.toByteArray()),
            dbCodec = FakeCodec(),
        )
        assertEquals("encrypted-task-rows", dbFile.readText())
        assertEquals("settings-bytes", settings.readText())
    }

    private data class Rule(
        val section: String,
        val action: String,
        val domain: String,
        val path: String,
    )

    private fun parseExtractionRules(): Map<String, List<Rule>> {
        val parser = ctx.resources.getXml(R.xml.data_extraction_rules)
        val result = mutableMapOf<String, MutableList<Rule>>()
        var section: String? = null
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG ->
                    when (parser.name) {
                        "cloud-backup", "device-transfer" -> section = parser.name
                        "include", "exclude" ->
                            section?.let { s ->
                                result.getOrPut(s) { mutableListOf() }.add(
                                    Rule(
                                        s,
                                        parser.name,
                                        parser.getAttributeValue(null, "domain"),
                                        parser.getAttributeValue(null, "path"),
                                    ),
                                )
                            }
                    }
                XmlPullParser.END_TAG -> if (parser.name == section) section = null
            }
            event = parser.next()
        }
        return result
    }
}
