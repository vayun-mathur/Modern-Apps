package com.vayunmathur.openassistant.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.XmlResourceParser
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.openassistant.data.DB_NAME
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.BackupDataInputBuilder
import org.robolectric.shadows.BackupDataOutputFactory

/**
 * Platform backup wiring for OpenAssistant's REAL manifest BackupAgent
 * ([AppBackupAgent], android:backupAgent=".platform.AppBackupAgent" without
 * fullBackupOnly, so cloud backup is key/value through this agent; the
 * extraction rules govern device transfer).
 *
 * Host limit, stated plainly: the SQLCipher codec's export/import needs the
 * native SQLCipher library, which a host JVM cannot load, so the actual
 * encrypted-database round-trip cannot execute here (the codec's own
 * pre/post-native contract is covered in :library:room's
 * SqlCipherDbCodecTest, and the remaining native round-trip is
 * device-only). This test therefore proves everything the host can prove:
 * the agent declares exactly the codec, the conversation database and the
 * DataStore holding the system prompt; the manifest names the agent; the
 * extraction rules never carry the raw database, its sidecars, the
 * keystore-wrapped passphrase or the re-downloadable model files; and the
 * real agent round-trips the DataStore through Robolectric's backup-data
 * streams (with no database file present the codec export is a no-op, so
 * the entity carries the DataStore alone).
 */
@RunWith(RobolectricTestRunner::class)
class OpenAssistantPlatformBackupTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun attachedAgent(): AppBackupAgent {
        val agent = AppBackupAgent()
        val attach = android.content.ContextWrapper::class.java
            .getDeclaredMethod("attachBaseContext", Context::class.java)
        attach.isAccessible = true
        attach.invoke(agent, ctx)
        return agent
    }

    private fun pfd(file: File): android.os.ParcelFileDescriptor {
        if (!file.exists()) file.writeBytes(ByteArray(0))
        return android.os.ParcelFileDescriptor.open(
            file, android.os.ParcelFileDescriptor.MODE_READ_WRITE,
        )
    }

    @Test
    fun agentDeclaresCodecConversationDbAndSystemPromptDatastore() {
        FakeAndroidKeyStore.install()
        DatabaseHelper(ctx).storePassphrase("test-passphrase")
        val agent = attachedAgent()
        assertSame(SqlCipherDbCodec, agent.dbCodec)
        assertEquals(listOf(DB_NAME), agent.dbConfigs.map { it.first })
        assertTrue(agent.dbConfigs.single().second.isNotEmpty(), "passphrase present")
        assertEquals(listOf("datastore_default"), agent.datastoreNames)
        assertTrue(agent.prefNames.isEmpty(), "secure_prefs must never be a backup input")
        assertTrue(agent.extraFiles.isEmpty(), "model files are re-downloadable, not backed up")
    }

    @Test
    fun manifestDeclaresTheBackupAgent() {
        val info = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        assertEquals(
            "com.vayunmathur.openassistant.platform.AppBackupAgent", info.backupAgentName,
        )
        assertTrue(info.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
    }

    @Test
    fun extractionRulesNeverCarryRawDbPassphraseOrModels() {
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
                        section = parser.name; sections[section] = mutableSetOf()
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
            for (excluded in listOf(
                "exclude:database:passwords-db",
                "exclude:database:passwords-db-wal",
                "exclude:database:passwords-db-shm",
                "exclude:database:passwords-db-journal",
                "exclude:sharedpref:secure_prefs.xml",
                "exclude:external:gemma4",
            )) {
                assertTrue(excluded in rules, "$channel must contain $excluded, was $rules")
            }
        }
    }

    @Test
    fun realAgentBackupThenRestoreRoundTripsDatastore() {
        FakeAndroidKeyStore.install()
        DatabaseHelper(ctx).storePassphrase("test-passphrase")
        // No database file exists in this sandbox, so the codec export is a
        // no-op and the payload carries the DataStore alone (see class doc).
        val datastoreFile = File(ctx.filesDir, "datastore_default.preferences_pb")
            .apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(11, 22, 33, 44, 55)) }
        val agent = attachedAgent()

        val stateFile = File(ctx.cacheDir, "oa-backup-state.bin").apply { delete() }
        val output = BackupDataOutputFactory.newInstance()
        agent.onBackup(null, output, pfd(stateFile))
        val entities = Shadows.shadowOf(output).entities
        assertEquals(1, entities.size)
        assertEquals("full_backup", entities.single().key())

        datastoreFile.delete()
        assertTrue(!datastoreFile.exists())

        val restoreState = File(ctx.cacheDir, "oa-restore-state.bin").apply { delete() }
        val input = BackupDataInputBuilder.newBuilder().addEntity(entities.single()).build()
        agent.onRestore(input, 1, pfd(restoreState))

        assertEquals(
            listOf<Byte>(11, 22, 33, 44, 55), datastoreFile.readBytes().toList(),
            "system-prompt DataStore restored byte-identically",
        )
        assertEquals(8, restoreState.length())
    }
}
