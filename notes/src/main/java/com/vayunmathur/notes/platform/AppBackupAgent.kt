package com.vayunmathur.notes.platform

import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.notes.data.DB_NAME
import java.io.File

/**
 * Platform backup agent for Notes.
 *
 * The notes database is SQLCipher-encrypted under a passphrase wrapped by a
 * non-exportable AndroidKeyStore key, so the raw database file must never
 * travel by file copy (see res/xml/data_extraction_rules.xml). This agent is
 * the path that carries it instead: [SqlCipherDbCodec] exports the database
 * to plaintext inside the key/value backup payload on the old device and
 * re-encrypts it under the new device's passphrase on restore.
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = SqlCipherDbCodec

    override val dbConfigs: List<Pair<String, String>>
        get() {
            // On a restore target no key exists yet: mint the passphrase the
            // same way the database builder does on first open, so the codec
            // can re-encrypt under it and the first real open decrypts with
            // that same passphrase. On the backup source the existing
            // passphrase is returned unchanged.
            val helper = DatabaseHelper(this)
            val passphrase =
                if (helper.isKeyGenerated()) {
                    helper.getPassphrase()
                } else {
                    helper.generateKey()
                    helper.createAndStorePassphrase(helper.getCipherForEncryption())
                }
            return listOf(DB_NAME to passphrase)
        }

    // The shared DataStore file holding app settings.
    override val datastoreNames: List<String> get() = listOf("datastore_default")

    // Images referenced by note blocks; without them a restored database
    // renders every embedded image blank.
    override val extraFiles: List<File> get() = NoteImageStore.backupFiles(this)
}
