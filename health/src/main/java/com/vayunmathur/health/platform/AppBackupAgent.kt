package com.vayunmathur.health.platform

import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.health.data.healthDbConfigs
import java.io.File

/**
 * Carries the health database and medical attachment files through platform
 * backup. The database is SQLCipher-encrypted under a passphrase wrapped by a
 * non-exportable AndroidKeyStore key, so a raw file copy can never be opened
 * on a new device: [SqlCipherDbCodec] exports it to plaintext inside the
 * backup payload and re-encrypts it under the new device's key on restore.
 * The regenerable food index and the Health Connect sync bookkeeping are
 * deliberately left out — both are rebuilt on the new device.
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = SqlCipherDbCodec

    override val dbConfigs: List<Pair<String, String>>
        get() = healthDbConfigs(this)

    override val extraFiles: List<File>
        get() = listOf(
            File(filesDir, "medical_attachments"),
            // Lab-report PDFs: irreplaceable source documents linked from imported results.
            File(filesDir, "lab_documents"),
        )
}
