package com.vayunmathur.photos.platform

import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.photos.data.photosDbConfigs

/**
 * Platform backup agent for Photos.
 *
 * Carries the photo database through [SqlCipherDbCodec]: the database is
 * exported to plaintext inside the backup payload and re-encrypted under
 * the new device's AndroidKeyStore-wrapped passphrase on restore, so face
 * and people metadata (person names, merged face groups, custom order, face embeddings and
 * cluster centroids — all expensive on-device analysis) survives a cloud
 * restore or device transfer. The raw SQLCipher file is never shipped:
 * its passphrase is wrapped by a non-exportable key that cannot leave the
 * old device, so a file copy would restore as an unopenable database.
 *
 * The gallery photos themselves are MediaStore content and are not part
 * of this payload; the secure-folder vault is not carried either, because
 * its database and files are encrypted under the user's vault password,
 * which no unattended backup can know (device transfer carries them raw
 * instead — see res/xml/data_extraction_rules.xml — and the secure folder
 * offers its own password-backed export).
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = SqlCipherDbCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = photosDbConfigs(this)

    override val datastoreNames: List<String> get() = listOf("datastore_default")
}
