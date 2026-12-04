package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.openassistant.data.openAssistantDbConfigs

/**
 * Platform backup agent for OpenAssistant.
 *
 * The conversation database is SQLCipher-encrypted under a passphrase wrapped
 * by a non-exportable AndroidKeyStore key, so the raw database file must
 * never travel in a backup: a restored copy cannot be opened on a new
 * device. [SqlCipherDbCodec] instead exports the database to plaintext
 * inside the backup payload on the old device and re-encrypts it under the
 * new device's key on restore (the weather pattern). The DataStore file
 * rides along because it holds the user's editable system prompt; it also
 * holds model-download markers, which are harmless without the models.
 * Model files live in external storage, are gigabytes, and are
 * re-downloadable, so they are deliberately not part of this payload.
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = SqlCipherDbCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = openAssistantDbConfigs(this)

    override val datastoreNames: List<String> get() = listOf("datastore_default")
}
