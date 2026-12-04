package com.vayunmathur.uniflix.platform

import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.uniflix.data.uniflixDbConfigs

/**
 * Backup agent for Uniflix user data.
 *
 * The Room database holds real user data — watchlist, continue-watching
 * positions, user lists, title notes and installed addons (including JS
 * plugin source) — so it must survive a device change, but its raw
 * SQLCipher file cannot: its passphrase is wrapped by the old device's
 * non-exportable AndroidKeyStore key. [SqlCipherDbCodec] exports the DB
 * to plaintext inside the backup payload and re-encrypts it under the new
 * device's key on restore. The `uniflix_addons` DataStore (default addon
 * id) rides along as a plain file. `secure_prefs` is deliberately not
 * listed: it holds only the wrapped passphrase, which is useless and
 * device-bound on any other device.
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = SqlCipherDbCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = uniflixDbConfigs(this)

    override val datastoreNames: List<String>
        get() = listOf("uniflix_addons")
}
