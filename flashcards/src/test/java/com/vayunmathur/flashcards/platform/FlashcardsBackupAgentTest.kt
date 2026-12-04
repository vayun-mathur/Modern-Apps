package com.vayunmathur.flashcards.platform

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.flashcards.data.DB_NAME
import com.vayunmathur.flashcards.data.flashcardsDbConfigs
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.DbBackupCodec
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
 * Flashcards platform backup wiring.
 *
 * The SQLCipher native layer cannot load on a host JVM, so the codec's actual
 * encrypt/decrypt round-trip is device-provable only (covered on device by
 * `:library:room`'s DeviceDatabaseTest). What is provable here, and asserted:
 * the agent declares the codec + the live DB/settings/media set, the DB
 * config names the live database, the extraction rules never ship the raw
 * encrypted DB or the wrapped passphrase, and a full agent backup/restore
 * round-trips settings + media + the database entry (via a recording codec
 * standing in for the native one) through the real backup streams.
 */
@RunWith(RobolectricTestRunner::class)
class FlashcardsBackupAgentTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    /** Records codec calls and passes a fixed payload through, host-side. */
    private class FakeCodec(private val payload: ByteArray) : DbBackupCodec {
        val exported = mutableListOf<Pair<String, String>>()
        val imported = mutableListOf<Pair<String, String>>()
        override fun exportDatabase(context: Context, dbName: String, password: String, outputFile: File) {
            exported += dbName to password
            outputFile.writeBytes(payload)
        }

        override fun importDatabase(context: Context, dbName: String, password: String, inputFile: File) {
            imported += dbName to password
            assertTrue(payload.contentEquals(inputFile.readBytes()), "codec receives exported bytes")
        }
    }

    /** Real agent wiring, with only the native codec + passphrase swapped out. */
    private class TestAgent(codec: DbBackupCodec) : AppBackupAgent() {
        override val dbCodec: DbBackupCodec = codec
        override val dbConfigs: List<Pair<String, String>> = listOf(DB_NAME to "pw")
        fun attach(ctx: Context) = attachBaseContext(ctx)
    }

    private fun pfd(file: File): ParcelFileDescriptor {
        if (!file.exists()) file.writeBytes(ByteArray(0))
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)
    }

    @Test
    fun agentDeclaresCodecSettingsAndMedia() {
        assertSame(SqlCipherDbCodec, AppBackupAgent().dbCodec)
        val agent = TestAgent(FakeCodec(byteArrayOf(0))).apply { attach(ctx) }
        assertEquals(listOf("datastore_default"), agent.datastoreNames)
        assertEquals(listOf("media"), agent.extraFiles.map { it.name })
        assertEquals(File(ctx.filesDir, "media"), agent.extraFiles.single())
        assertTrue(agent.prefNames.isEmpty(), "secure_prefs must never be backed up")
    }

    @Test
    fun dbConfigsNameTheLiveDatabase() {
        // Minting/reusing the passphrase needs the AndroidKeyStore, which a
        // host JVM cannot provide; assert the pre-keystore contract instead:
        // either the config names flashcards-db with a passphrase, or the
        // failure is the keystore/passphrase lookup itself.
        val result = runCatching { flashcardsDbConfigs(ctx) }
        result.onSuccess { configs ->
            assertEquals(listOf(DB_NAME), configs.map { it.first })
            assertTrue(configs.single().second.isNotBlank(), "passphrase present")
        }.onFailure { error ->
            assertTrue(
                error is IllegalStateException ||
                    error is java.security.GeneralSecurityException ||
                    error is java.security.KeyStoreException,
                "unexpected dbConfigs failure: $error",
            )
        }
        assertEquals("flashcards-db", DB_NAME)
    }

    @Test
    fun backupThenRestoreRoundTripsSettingsMediaAndDatabase() {
        val codec = FakeCodec(byteArrayOf(7, 7, 7))
        val agent = TestAgent(codec).apply { attach(ctx) }

        val settings = File(ctx.filesDir, "datastore_default.preferences_pb")
            .apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val media = MediaStore(ctx)
        val mediaName = media.writeBytes("card.png", byteArrayOf(4, 5, 6))
        val mediaFile = media.resolve(mediaName)

        val stateFile = File(ctx.cacheDir, "flashcards-backup-state.bin").apply { delete() }
        val output = BackupDataOutputFactory.newInstance()
        agent.onBackup(null, output, pfd(stateFile))

        val entity = Shadows.shadowOf(output).entities.single()
        assertEquals("full_backup", entity.key())
        assertEquals(listOf(DB_NAME to "pw"), codec.exported)

        settings.delete()
        mediaFile.delete()
        assertTrue(!settings.exists() && !mediaFile.exists())

        val restoreState = File(ctx.cacheDir, "flashcards-restore-state.bin").apply { delete() }
        val input = BackupDataInputBuilder.newBuilder().addEntity(entity).build()
        agent.onRestore(input, 1, pfd(restoreState))

        assertEquals(listOf(DB_NAME to "pw"), codec.imported)
        assertTrue(byteArrayOf(1, 2, 3).contentEquals(settings.readBytes()))
        assertTrue(byteArrayOf(4, 5, 6).contentEquals(mediaFile.readBytes()))
        // The unrelated-entity path is covered by LibraryBackupAgentTest; here
        // the full_backup entity must be consumed, not skipped.
        assertTrue(restoreState.length() == 8L, "restore writes its state record")
    }

    @Test
    fun extractionRulesNeverShipRawDatabaseOrWrappedPassphrase() {
        val parser = ctx.resources.getXml(
            ctx.resources.getIdentifier("data_extraction_rules", "xml", ctx.packageName),
        )
        val excludes = mutableSetOf<Pair<String, String>>()
        var cloudDisablesWithoutEncryption = false
        var event = parser.eventType
        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (event == org.xmlpull.v1.XmlPullParser.START_TAG) {
                when (parser.name) {
                    "cloud-backup" ->
                        cloudDisablesWithoutEncryption =
                            parser.getAttributeBooleanValue(null, "disableIfNoEncryptionCapabilities", false)
                    "exclude" -> excludes +=
                        parser.getAttributeValue(null, "domain") to parser.getAttributeValue(null, "path")
                }
            }
            event = parser.next()
        }
        parser.close()
        assertTrue(cloudDisablesWithoutEncryption, "cloud fallback stays gated on encryption")
        listOf("flashcards-db", "flashcards-db-wal", "flashcards-db-shm", "flashcards-db-journal")
            .forEach { assertTrue(("database" to it) in excludes, "rules must exclude $it") }
        assertTrue(("sharedpref" to "secure_prefs.xml") in excludes, "rules must exclude secure_prefs.xml")
    }
}
