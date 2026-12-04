package com.vayunmathur.travel.platform

import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.travel.data.travelDbConfigs

/**
 * Platform backup for travel: the SQLCipher DB cannot travel as a raw file
 * (its passphrase is wrapped by a non-exportable AndroidKeyStore key), so
 * [SqlCipherDbCodec] exports it to plaintext inside the backup payload and
 * re-encrypts it under the restored device's key on restore — the weather
 * pattern. The shared DataStore file rides along so UI preferences that
 * previously went via Auto Backup are not dropped by switching cloud
 * backup to this key/value agent.
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = SqlCipherDbCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = travelDbConfigs(this)

    override val datastoreNames: List<String> get() = listOf("datastore_default")
}
