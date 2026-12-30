package com.vayunmathur.findfamily.platform

import com.vayunmathur.findfamily.data.FindFamilyDbBackupCodec
import com.vayunmathur.findfamily.domain.FindFamilyPlatformBackup
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.library.util.DatabaseHelper

/**
 * Stock-OS platform backup agent (cloud key/value backup; the
 * data-extraction rules carry the matching raw-file exclusions for
 * device-to-device transfer).
 *
 * Only the Room database travels, and only through
 * [FindFamilyDbBackupCodec]: plaintext-inside-the-payload on export,
 * re-encrypted under this device's fresh passphrase on restore, with all
 * pairing/key material stripped by
 * [FindFamilyPlatformBackup.sanitizeStatements]. The raw SQLCipher file is
 * never shipped (its passphrase is wrapped by a non-exportable keystore key,
 * so a copied file would be unopenable on the new device).
 *
 * Deliberately declared nowhere here: the default DataStore, which holds
 * the `userid` and the `ff_pqc` E2EE identity keypair plus tracker and
 * powered-off private keys, and `secure_prefs`, which holds the wrapped
 * database passphrase. Identity is per-device and is re-minted on the new
 * device; restored people re-pair explicitly. See
 * [FindFamilyPlatformBackup].
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = FindFamilyDbBackupCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = FindFamilyPlatformBackup.dbConfigs(DatabaseHelper(this).getPassphraseOrEmpty())
}
