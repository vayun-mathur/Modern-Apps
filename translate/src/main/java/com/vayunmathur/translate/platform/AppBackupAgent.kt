package com.vayunmathur.translate.platform

import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.translate.data.translateDbConfigs

/** Platform backup agent: history/favourites + language settings; model packs stay excluded. */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = SqlCipherDbCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = translateDbConfigs(this)

    /**
     * Language preferences ride the same agent as the DB: with a custom
     * BackupAgent declared, the OS takes the key/value path and the
     * cloud-backup rules are not consulted, so without this list the
     * last-used pair and recents would not reach a new device from cloud.
     */
    override val datastoreNames: List<String> = listOf("translate_settings")
}
