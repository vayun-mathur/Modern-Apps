package com.vayunmathur.education.platform

import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.education.data.educationDbConfigs

/** App Backup Agent: a base backup agent implementation for app backup agent. */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = SqlCipherDbCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = educationDbConfigs(this)

    // datastore_default is the shared DataStoreUtils file, which is where
    // AchievementsManager keeps badge unlocks/progress. Omitting it silently
    // reset earned badges on every restore.
    override val datastoreNames: List<String>
        get() = listOf("datastore_default")
}
