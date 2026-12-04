package com.vayunmathur.findfamily.domain

/**
 * Stock-OS platform backup contract for Find Family (cloud backup and
 * device-to-device transfer), as opposed to the user-triggered manual backup
 * in [FamilyBackup].
 *
 * ## The defect this fixes
 * The Room database (`passwords-db`, see [FamilyBackup.DB_NAME]) is
 * SQLCipher-encrypted under a passphrase wrapped by a non-exportable
 * AndroidKeyStore key (`secure_prefs` / `DatabaseHelper`). That key never
 * leaves the device that created it, so a *raw file copy* of the database —
 * which is what the old device-transfer rules shipped — restores as a file
 * the new device cannot open: the new device mints a fresh wrapping key and
 * passphrase, and Room/SQLCipher then fails on the already-encrypted file.
 * Platform backup must therefore never carry the raw database file. The
 * database content instead travels through
 * [com.vayunmathur.library.room.SqlCipherDbCodec] (the weather pattern):
 * exported to a plaintext SQLite file inside the backup payload on the old
 * device and re-encrypted under the new device's own passphrase on restore.
 *
 * ## Key-material decision (explicit)
 * Find Family holds end-to-end-encryption identity and pairing state, and not
 * everything in the database is safe — or even meaningful — to copy:
 *
 * - **Never backed up, in any form:** the device identity. The stable
 *   `userid`, the `ff_pqc` ML-KEM/ML-DSA identity keypair, tracker secrets and
 *   private bundles, and powered-off recovery keys all live in the default
 *   DataStore (`datastore_default`), sealed per device. Copying them raw
 *   would either restore undecryptable (they are wrapped by the old device's
 *   keystore) or, if copied decryptable, would clone the E2EE identity onto
 *   another device and break the E2EE model. The platform agent therefore
 *   declares no DataStore, no shared preferences and no extra files, and the
 *   data-extraction rules exclude the DataStore file and `secure_prefs.xml`
 *   (the wrapped SQLCipher passphrase) on both channels. A restored device
 *   mints its own identity and its own database passphrase.
 * - **Stripped from the exported database by [sanitizeStatements]:** every
 *   per-pairing secret or trust binding stored on a `User` row
 *   (`encryptionKey`, the cached peer bundle `pqcEncryptionKey`, and the
 *   hidden sender-auth pair IDs `inboundPairId`/`outboundPairId`), every
 *   `TemporaryLink` row (its `pqcSeed`/legacy `pqcKey` is the link's entire
 *   private secret — copying it is copying key material, and a row without
 *   it could never be re-shared, so links are recreated after restore), and
 *   every tracker row (a tracker's private bundle lives in the DataStore
 *   above, so a restored tracker could never decrypt its reports and must be
 *   re-bound). This device's own `User` row is dropped when its id is known:
 *   the restored device generates a new `userid`, so the old row would
 *   otherwise linger as a phantom person.
 * - **Preserved:** the non-key user content — people (names, photos, last
 *   known place, sharing toggles), saved waypoints, location history and
 *   no-show watches. Restored people are reset to
 *   `RequestStatus.AWAITING_REQUEST`: they are remembered, but no location
 *   flows to or from them until the user re-pairs through the existing
 *   Add Person flow, which fingerprint-checks the peer's current bundle,
 *   pins the verified key and mints a fresh outbound pair ID for the new
 *   identity. That is the clean re-pair path; there is deliberately no
 *   silent re-trust of a relay-served bundle for a restored contact.
 *
 * The manual backup ([FamilyBackup]) is a different, user-chosen file and
 * keeps its existing contract; only the OS platform path is sanitized this
 * way.
 */
object FindFamilyPlatformBackup {

    /** Room database name, shared with the manual backup contract. */
    const val DB_NAME = FamilyBackup.DB_NAME

    /** Database configs for the platform agent: name to SQLCipher passphrase. */
    fun dbConfigs(passphrase: String): List<Pair<String, String>> =
        listOf(DB_NAME to passphrase)

    /**
     * SQL statements that strip key material and pairing state from the
     * *plaintext* database export before it enters the backup payload, in
     * execution order. Pure and host-testable: the codec that runs them
     * against a real SQLite file needs a device, but what runs is exactly
     * this list. [ownUserId] is this device's `userid` when it could be
     * read at backup time; when null the own row is left in place (still
     * reset to awaiting-re-pair like every other row) rather than guessed.
     *
     * `Waypoint`, `LocationValue` history for other people and
     * `NoShowAlert` are deliberately untouched: they carry no key material.
     */
    fun sanitizeStatements(ownUserId: Long?): List<String> = buildList {
        // Link secrets are key material; a secret-less link row is dead weight.
        add("DELETE FROM `TemporaryLink`")
        // Tracker private bundles live in the excluded DataStore, so a
        // restored tracker row could never decrypt anything again.
        add("DELETE FROM `User` WHERE `kind` = 'TRACKER'")
        if (ownUserId != null) {
            // The restored device mints a new userid; the old own row would
            // otherwise survive as a phantom contact, history included.
            add("DELETE FROM `User` WHERE `id` = $ownUserId")
            add("DELETE FROM `LocationValue` WHERE `userid` = $ownUserId")
        }
        // People survive as remembered contacts only: no cached peer bundle,
        // no pair-ID secrets, and no location flow until an explicit,
        // fingerprint-checked re-pair through Add Person.
        add(
            "UPDATE `User` SET `encryptionKey` = NULL, `pqcEncryptionKey` = NULL, " +
                "`inboundPairId` = NULL, `outboundPairId` = NULL, " +
                "`requestStatus` = 'AWAITING_REQUEST'"
        )
    }
}
