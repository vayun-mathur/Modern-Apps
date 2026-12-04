package com.vayunmathur.email.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Sanitized, backup-safe view of the account state that must survive a
 * platform (key/value) restore: server config, addresses, folders and
 * per-account preferences — never credentials.
 *
 * Account passwords are AES-GCM sealed by [CredentialCrypto] under the
 * Android Keystore alias `email_account_pw`, and the SQLCipher passphrase
 * is wrapped by the non-exportable `db_no_auth_key`. Neither key leaves
 * the device, so the raw `email-db` file and the sealed
 * `passwordEncrypted`/`passwordIv` columns are undecryptable-by-design
 * after a restore. Copying them would restore garbage, not an account.
 * This payload therefore carries no secret material at all: no password
 * ciphertext or IV, and no legacy OAuth `accessToken`/`refreshToken`.
 * Restored accounts come back with empty credential fields, which
 * [needsReauth] reports so the UI prompts for the app password instead
 * of failing silently in sync.
 */
@Serializable
data class EmailBackupAccount(
    val email: String,
    val provider: String,
    val imapHost: String,
    val imapPort: Int,
    val imapUseSsl: Boolean,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpUseSsl: Boolean,
    val username: String,
    val authType: String,
    val signature: String,
    val allowInsecureCertificates: Boolean,
)

/** Versioned backup payload carried as one file inside the key/value backup zip. */
@Serializable
data class EmailBackupPayload(
    val version: Int = CURRENT_VERSION,
    val accounts: List<EmailBackupAccount> = emptyList(),
    val folders: List<EmailFolder> = emptyList(),
    val blockedSenders: List<String> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

/**
 * True when this account has no usable credential and must be
 * re-authenticated. Password accounts need their sealed password;
 * OAuth accounts need a live token (a restored OAuth account has
 * neither, since tokens never enter the backup payload).
 */
fun EmailAccount.needsReauth(): Boolean =
    if (authType == "oauth2") {
        accessToken.isBlank() && refreshToken.isNullOrBlank() &&
            (passwordEncrypted == null || passwordIv == null)
    } else {
        passwordEncrypted == null || passwordIv == null
    }

/** Strips every secret field; the result is safe to leave the device in a backup. */
fun EmailAccount.toBackupAccount(): EmailBackupAccount = EmailBackupAccount(
    email = email,
    provider = provider,
    imapHost = imapHost,
    imapPort = imapPort,
    imapUseSsl = imapUseSsl,
    smtpHost = smtpHost,
    smtpPort = smtpPort,
    smtpUseSsl = smtpUseSsl,
    username = username,
    authType = authType,
    signature = signature,
    allowInsecureCertificates = allowInsecureCertificates,
)

/**
 * Rebuilds the live account row with empty credential fields
 * (`accessToken`, `refreshToken`, `passwordEncrypted`, `passwordIv` all
 * cleared), so [needsReauth] prompts for a fresh app password on first
 * launch rather than attempting to decrypt a transferred sealed blob.
 */
fun EmailBackupAccount.toRestoredAccount(): EmailAccount = EmailAccount(
    email = email,
    accessToken = "",
    refreshToken = null,
    expiresAt = 0,
    provider = provider,
    imapHost = imapHost,
    imapPort = imapPort,
    imapUseSsl = imapUseSsl,
    smtpHost = smtpHost,
    smtpPort = smtpPort,
    smtpUseSsl = smtpUseSsl,
    username = username,
    authType = authType,
    passwordEncrypted = null,
    passwordIv = null,
    signature = signature,
    allowInsecureCertificates = allowInsecureCertificates,
)

/** JSON codec for [EmailBackupPayload]; unknown fields are ignored for forward compatibility. */
object EmailBackupCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(payload: EmailBackupPayload): String = json.encodeToString(payload)

    /** Non-throwing decode: a corrupt or future payload restores nothing, never crashes. */
    fun decode(text: String): EmailBackupPayload? =
        try {
            json.decodeFromString<EmailBackupPayload>(text)
        } catch (_: Exception) {
            null
        }
}
