package com.vayunmathur.todo.platform

import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.todo.data.todoDbConfigs

/**
 * Key/value backup agent for the platform backup transport.
 *
 * The raw `todo-db` file must never travel as a file copy: it is
 * SQLCipher-encrypted under a passphrase wrapped by a non-exportable
 * AndroidKeyStore key, so a copy restored on another device cannot be
 * opened. This agent instead exports the database to plaintext inside
 * the backup payload via [SqlCipherDbCodec] and re-encrypts it under
 * the new device's key on restore (the codec builds and verifies the
 * replacement before swapping it in, so a corrupt payload leaves the
 * live database untouched). The shared `datastore_default` file that
 * holds TodoSettings travels alongside it.
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = SqlCipherDbCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = todoDbConfigs(this)

    override val datastoreNames: List<String> get() = listOf("datastore_default")
}
