package com.vayunmathur.flashcards.platform

import com.vayunmathur.flashcards.data.flashcardsDbConfigs
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.library.util.DbBackupCodec
import java.io.File

/**
 * Platform (key/value) backup agent.
 *
 * The flashcards database is SQLCipher-encrypted under a passphrase wrapped by
 * a non-exportable AndroidKeyStore key, so a raw file copy of `flashcards-db`
 * can never be opened on another device. [SqlCipherDbCodec] therefore exports
 * the database to plaintext inside the backup payload and re-encrypts it under
 * the new device's passphrase on restore (see [flashcardsDbConfigs], which
 * mints that passphrase when the restore runs before first launch). Settings
 * and card media travel alongside so restored notes keep their images.
 *
 * `secure_prefs` (the wrapped passphrase) is deliberately never declared here:
 * it is only meaningful under the old device's KeyStore key.
 */
open class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec: DbBackupCodec = SqlCipherDbCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = flashcardsDbConfigs(this)

    override val datastoreNames: List<String>
        get() = listOf("datastore_default")

    override val extraFiles: List<File>
        get() = MediaStore.backupFiles(this)
}
