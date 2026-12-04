package com.vayunmathur.appstore.platform

import com.vayunmathur.appstore.data.AppStoreDbBackupCodec
import com.vayunmathur.appstore.data.appStoreDbConfigs
import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent

/**
 * Key/value backup for the store (manifest `android:backupAgent`, no
 * `fullBackupOnly`): cloud backup is exactly this agent's payload.
 *
 * Carries, in portable form:
 *  - the Room DB via [AppStoreDbBackupCodec] (plaintext inside the payload,
 *    re-encrypted under the new device's key on restore by
 *    [SqlCipherDbCodec]) with the re-derivable catalogue stripped — repos,
 *    source-stamp pins and the Accrescent allowlist survive;
 *  - the `appstore-settings` DataStore (auto-install choice, disabled
 *    sources);
 *  - the `accrescent_repodata` DataStore (the signed-repodata anti-rollback
 *    timestamp floor guarding the restored allowlist).
 *
 * Deliberately absent:
 *  - `play_auth`: a live anonymous-Play session credential bound to the old
 *    device's gsfId/profile; re-dispensed on the new device.
 *  - every SharedPreferences file: `secure_prefs` wraps the SQLCipher
 *    passphrase under a non-exportable AndroidKeyStore key (useless and
 *    misleading off-device — the codec path above replaces it), and
 *    `appstore-update-check` / `appstore-restricted-packages` /
 *    `appstore-tv-incompatible-packages` are regenerable inventories or
 *    device-specific learned facts that must not suppress updates on a
 *    different device.
 *  - the Wear watch files (`wear-catalog.json`, `wear-phases.json`,
 *    `wear-apks/`): re-synced from the phone over the conduit, and staged
 *    APKs are re-offered.
 *
 * Device-to-device transfer is governed separately by
 * `res/xml/data_extraction_rules.xml`, which excludes the raw encrypted DB
 * so this agent's re-encrypted restore is the only DB path on both channels.
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = AppStoreDbBackupCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = appStoreDbConfigs(this)

    override val datastoreNames: List<String> = listOf("appstore-settings", "accrescent_repodata")
}
