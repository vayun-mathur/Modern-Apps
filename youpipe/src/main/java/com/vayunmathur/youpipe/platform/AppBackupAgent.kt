package com.vayunmathur.youpipe.platform

import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.youpipe.data.youpipeDbConfigs

/**
 * Key/value backup agent (declared in the manifest without fullBackupOnly,
 * the weather precedent): cloud backup is this agent's zip — the subscription
 * database exported to plaintext by [YouPipeDbBackupCodec] (cache tables
 * stripped, re-encrypted under the new device's key on restore) plus the
 * settings DataStore. The SABR token/diagnostic prefs and the downloaded
 * files are deliberately absent: they are device-bound or re-downloadable.
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = YouPipeDbBackupCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = youpipeDbConfigs(this)

    override val datastoreNames: List<String> = listOf("datastore_default")
}
