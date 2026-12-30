package com.vayunmathur.passwords.sync

/** Contract for kdbx sync result. */
sealed interface KdbxSyncResult {
    /** Immutable value describing success. */
    data class Success(
        val pushed: Int,
        val pulled: Int,
        val deletedLocal: Int,
        val deletedRemote: Int,
    ) : KdbxSyncResult

    /** Singleton holding not configured state and operations. */
    data object NotConfigured : KdbxSyncResult

    /** Singleton holding file missing state and operations. */
    data object FileMissing : KdbxSyncResult

    /** Singleton holding wrong password state and operations. */
    data object WrongPassword : KdbxSyncResult

    /** Singleton holding verify failed state and operations. */
    data object VerifyFailed : KdbxSyncResult

    /**
     * Ambiguous foreign absence: baseline entries are missing from the file
     * without own-client tombstones, so no side can prove deletion. Nothing
     * was changed on either side; the user must resolve it explicitly (see
     * `KdbxSyncSettings.recordQuarantine`). [count] is the number of affected
     * baseline ids, for display only — never logged with content.
     */
    data class Quarantined(
        val count: Int,
    ) : KdbxSyncResult

    /** Immutable value describing error; carries message. */
    data class Error(
        val message: String,
    ) : KdbxSyncResult
}

/** Short machine-readable reason, stored in settings and rendered by the settings screen. */
fun KdbxSyncResult.errorCode(): String =
    when (this) {
        KdbxSyncResult.FileMissing -> "file_missing"
        KdbxSyncResult.WrongPassword -> "wrong_password"
        KdbxSyncResult.VerifyFailed -> "verify_failed"
        is KdbxSyncResult.Quarantined -> "quarantined"
        is KdbxSyncResult.Error -> message
        else -> ""
    }

/** The kdbx file. Abstracted so the engine can be exercised without SAF. */
interface KdbxDocument {
    fun read(): ByteArray

    fun write(bytes: ByteArray)
}

/** kdbx (de)serialisation. Abstracted so the engine can be exercised without JNI. */
interface KdbxCodec {
    /** Returns null when the password is wrong or the payload is not a vault. */
    fun read(
        password: String,
        bytes: ByteArray,
    ): List<Map<String, String>>?

    fun write(
        password: String,
        entries: List<Map<String, String>>,
    ): ByteArray?
}
