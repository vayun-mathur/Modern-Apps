package com.vayunmathur.launcher.platform

import com.vayunmathur.launcher.data.launcherDbConfigs
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import java.io.File

/**
 * Platform backup for the launcher, following the weather pattern.
 *
 * The workspace database is SQLCipher-encrypted under a passphrase wrapped
 * by this device's non-exportable AndroidKeyStore key, so the raw file can
 * never be copied to another device (it would be unopenable there). Instead
 * this agent exports it to plaintext inside the backup payload via
 * [SqlCipherDbCodec] and re-encrypts it under the new device's passphrase
 * on restore. Everything else worth keeping — the shared preferences
 * DataStore (grid shape, icon scale, labels, drawer layout, launch counts,
 * seeded flag), the TV row order and the watch favorites/recents JSON —
 * travels in the same payload; `data_extraction_rules.xml` carries those
 * same files raw for device-to-device transfer and excludes only the raw
 * database and its passphrase.
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = SqlCipherDbCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = launcherDbConfigs(this)

    override val datastoreNames: List<String> =
        listOf(DATASTORE_DEFAULT_NAME, TV_DATASTORE_NAME)

    override val extraFiles: List<File>
        get() = listOf(
            File(filesDir, WEAR_FAVORITES_FILE),
            File(filesDir, WEAR_RECENTS_FILE),
            File(filesDir, WEAR_PREFS_FILE),
        )

    /** Backup payload constants for [AppBackupAgent]. */
    companion object {
        /** DataStoreUtils' shared store (`filesDir/datastore_default.preferences_pb`). */
        const val DATASTORE_DEFAULT_NAME = "datastore_default"

        /** TvPrefs' store (`filesDir/datastore/tvlauncher_config.preferences_pb`). */
        const val TV_DATASTORE_NAME = "tvlauncher_config"

        /** Watch favorites snapshot (see WearLauncherStore). */
        const val WEAR_FAVORITES_FILE = "wear-launcher-favorites.json"

        /** Watch-local recents (see WearLauncherStore). */
        const val WEAR_RECENTS_FILE = "wear-launcher-recents.json"

        /** Watch-launcher preferences (see WearLauncherStore). */
        const val WEAR_PREFS_FILE = "wear-launcher-prefs.json"
    }
}
