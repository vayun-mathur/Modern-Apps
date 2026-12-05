package com.vayunmathur.health.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.XmlResourceParser
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.health.data.DB_NAME
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import java.io.File
import kotlin.test.BeforeTest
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
 * Platform backup wiring for Health's REAL manifest BackupAgent
 * ([AppBackupAgent], android:backupAgent=".platform.AppBackupAgent" without
 * fullBackupOnly, so cloud backup is key/value through this agent and
 * device transfer is governed by the extraction rules instead).
 *
 * Host limit: SQLCipher is a native library a host JVM cannot load, so the
 * codec's export/import of the encrypted database itself cannot run here —
 * that round trip is covered on device by :library:room's instrumented
 * tests. What this test proves on host is everything around it: the agent
 * is the one the manifest names, it wires the SQLCipher codec to the
 * database the repository actually opens with the passphrase the keystore
 * helper owns, the extraction rules never let the raw encrypted database
 * or its wrapped passphrase travel on either channel, and the agent's
 * backup -> restore cycle carries the medical attachments byte-for-byte
 * (with no database file present the codec export is a no-op, so the zip
 * holds exactly the extra files).
 */
@RunWith(RobolectricTestRunner::class)
class HealthBackupAgentTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun installKeyStore() {
        FakeAndroidKeyStore.install()
    }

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
    fun manifestNamesTheAgentAndBackupStaysEnabled() {
        val info = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        assertEquals(
            "com.vayunmathur.health.platform.AppBackupAgent",
            info.backupAgentName,
        )
        assertTrue(info.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
    }

    @Test
    fun agentWiresSqlCipherCodecToTheHealthDatabase() {
        DatabaseHelper(ctx).storePassphrase("health-backup-test-passphrase")
        val agent = attachedAgent()
        assertSame(SqlCipherDbCodec, agent.dbCodec)
        assertEquals(
            listOf(DB_NAME to "health-backup-test-passphrase"),
            agent.dbConfigs,
        )
        assertEquals("passwords-db", DB_NAME)
        assertEquals(
            listOf("medical_attachments", "lab_documents"),
            agent.extraFiles.map { it.name },
        )
    }

    @Test
    fun extractionRulesNeverShipTheRawEncryptedDatabase() {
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
                    "exclude" -> section?.let {
                        sections.getValue(it).add(
                            "exclude:" + parser.getAttributeValue(null, "domain") +
                                ":" + parser.getAttributeValue(null, "path"),
                        )
                    }
                    "include" -> section?.let {
                        sections.getValue(it).add(
                            "include:" + parser.getAttributeValue(null, "domain") +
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
            assertTrue("exclude:database:passwords-db" in rules, "$channel must exclude the raw DB: $rules")
            assertTrue("exclude:database:passwords-db-wal" in rules, "$channel must exclude the DB WAL: $rules")
            assertTrue("exclude:database:passwords-db-shm" in rules, "$channel must exclude the DB SHM: $rules")
            assertTrue("exclude:sharedpref:secure_prefs.xml" in rules, "$channel must exclude the wrapped passphrase: $rules")
            assertTrue("exclude:file:food.db" in rules, "$channel must exclude the regenerable food index: $rules")
        }
    }

    @Test
    fun realAgentBackupThenRestoreRoundTripsAttachments() {
        DatabaseHelper(ctx).storePassphrase("health-backup-test-passphrase")
        val agent = attachedAgent()

        // Seed the exact extra file the agent declares, through the store
        // the app itself writes attachments with.
        val seeded = AttachmentStore.fileFor(ctx, "card-front.png")
        seeded.writeBytes(byteArrayOf(11, 22, 33, 44, 55))

        val stateFile = File(ctx.cacheDir, "health-backup-state.bin").apply { delete() }
        val output = BackupDataOutputFactory.newInstance()
        agent.onBackup(null, output, pfd(stateFile))
        val entities = Shadows.shadowOf(output).entities
        assertEquals(1, entities.size)
        assertEquals("full_backup", entities.single().key())

        // Wipe what the backup is supposed to carry.
        seeded.delete()
        assertTrue(!seeded.exists())

        val restoreState = File(ctx.cacheDir, "health-restore-state.bin").apply { delete() }
        val input = BackupDataInputBuilder.newBuilder().addEntity(entities.single()).build()
        agent.onRestore(input, 1, pfd(restoreState))

        assertEquals(
            listOf<Byte>(11, 22, 33, 44, 55),
            seeded.readBytes().toList(),
        )
        assertEquals(8, restoreState.length())
    }
}
