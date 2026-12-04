package com.vayunmathur.games.hub.platform

import com.vayunmathur.games.hub.data.hubDbConfigs
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent

/**
 * Platform (key/value) backup agent for the Games Hub.
 *
 * Achievements, XP/level progress, streaks, sessions and the player profile
 * all live in the SQLCipher Room database, not in preferences, so a
 * datastore-only agent (the other games' shape) would restore a clean slate.
 * That database is encrypted under a passphrase wrapped by a non-exportable
 * AndroidKeyStore key, so a raw file copy of `games-hub-db` can never be
 * opened on another device. [SqlCipherDbCodec] therefore exports the database
 * to plaintext inside the backup payload and re-encrypts it under the new
 * device's passphrase on restore (see [hubDbConfigs], which mints that
 * passphrase when the restore runs before first launch).
 *
 * `secure_prefs` (the wrapped passphrase) and the `hub_controller` DataStore
 * (Play-on-TV pairing keys) are deliberately never declared here: both are
 * only meaningful on the source device.
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = SqlCipherDbCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = hubDbConfigs(this)

    override val datastoreNames: List<String>
        get() = listOf("datastore_default")
}
