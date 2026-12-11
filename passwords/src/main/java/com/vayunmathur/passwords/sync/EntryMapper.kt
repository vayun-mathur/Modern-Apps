package com.vayunmathur.passwords.sync

import com.vayunmathur.passwords.data.Passkey
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.data.newSyncId
import java.security.MessageDigest
import java.util.Base64

/**
 * The single Password/Passkey <-> kdbx field-map conversion, shared by the one-shot
 * backup format and the bidirectional sync.
 *
 * The mapping must round-trip: `toFields(fromFields(f))` has to be stable, because the
 * merge compares content hashes computed from it on both sides.
 */
object EntryMapper {
    const val FIELD_TYPE = "_Type"
    const val FIELD_SYNC_ID = "_SyncId"
    const val FIELD_MODIFIED = "_Modified"

    /**
     * Own-client deletion marker. When this client deletes an entry it writes
     * a tombstone entry carrying `FIELD_TOMBSTONE = TOMBSTONE_VALUE` (plus the
     * `_SyncId`) and retains it until the delete is acked, instead of dropping
     * the row from the file. Foreign clients cannot write tombstones, so a
     * baseline-present id that is merely ABSENT from the file is ambiguous
     * (format-level: no proof of deletion) and quarantines the sync rather
     * than deleting either side. Only this exact marker value deletes; any
     * other value (including a foreign client's same-named key) is treated as
     * live data and carried through.
     */
    const val FIELD_TOMBSTONE = "_Tombstone"
    const val TOMBSTONE_VALUE = "deleted"

    private const val FIELD_SIGN_COUNT = "_SignCount"
    private const val FIELD_CREATED = "_Created"
    private const val FIELD_LAST_USED = "_LastUsed"
    private const val FIELD_LINKED_PASSWORD = "_LinkedPassword"

    /**
     * Every key this mapper can emit. Keys outside this set belong to whatever client
     * wrote the vault (Notes, Tags, ...) and are carried through untouched on push.
     *
     * `FIELD_TOMBSTONE` is reserved for own-client deletion markers (see
     * `KdbxSyncEngine`): only the exact `TOMBSTONE_VALUE` in an entry this
     * client manages arms the deletion path. Any other value under that key —
     * including one written by a foreign client — is stripped on push (see
     * `applyLocalWins`) and never interpreted.
     */
    val OWNED_KEYS = setOf(
        "Title", "UserName", "Email", "Password", "Notes", "URL", "Websites", "otp", "TOTP Seed",
        FIELD_TYPE, FIELD_SYNC_ID, FIELD_MODIFIED, FIELD_TOMBSTONE,
        FIELD_SIGN_COUNT, FIELD_CREATED, FIELD_LAST_USED, FIELD_LINKED_PASSWORD,
        "KPEX_PASSKEY_USERNAME", "KPEX_PASSKEY_PRIVATE_KEY_PEM", "KPEX_PASSKEY_CREDENTIAL_ID",
        "KPEX_PASSKEY_USER_HANDLE", "KPEX_PASSKEY_RELYING_PARTY",
    )

    /** True when this entry is an own-client deletion marker (see FIELD_TOMBSTONE). */
    fun isTombstoneEntry(entry: Map<String, String>): Boolean =
        entry[FIELD_TOMBSTONE] == TOMBSTONE_VALUE &&
            entry[FIELD_SYNC_ID]?.isNotBlank() == true

    fun isPasskeyEntry(entry: Map<String, String>): Boolean =
        entry.keys.any { it.startsWith("KPEX_PASSKEY_") }

    fun toFields(pw: Password): Map<String, String> = buildMap {
        put("Title", pw.name)
        put("UserName", pw.username)
        put("Email", pw.email)
        put("Password", pw.password)
        put("Notes", pw.note)
        if (pw.websites.isNotEmpty()) {
            put("URL", pw.websites.first())
            if (pw.websites.size > 1) put("Websites", pw.websites.joinToString("\n"))
        }
        pw.totpSecret?.takeIf { it.isNotBlank() }?.let { secret ->
            val trimmed = secret.trim()
            val otpUri = if (trimmed.startsWith("otpauth://", ignoreCase = true)) {
                trimmed
            } else {
                "otpauth://totp/?secret=$trimmed"
            }
            put("otp", otpUri)
        }
        put(FIELD_TYPE, "password")
        put(FIELD_SYNC_ID, pw.syncId)
        put(FIELD_MODIFIED, pw.updatedAt.toString())
    }

    fun toPassword(entry: Map<String, String>): Password {
        val websites = mutableListOf<String>()
        entry["URL"]?.takeIf { it.isNotEmpty() }?.let { websites.add(it) }
        entry["Websites"]?.split("\n")?.filter { it.isNotBlank() }?.forEach {
            if (it !in websites) websites.add(it)
        }
        val otp = entry["otp"]
        val totpSecret = if (!otp.isNullOrEmpty()) {
            Regex("[?&]secret=([^&]+)").find(otp)?.groupValues?.get(1) ?: otp
        } else {
            entry["TOTP Seed"]?.takeIf { it.isNotBlank() }
        }

        return Password(
            name = entry["Title"].orEmpty(),
            username = entry["UserName"].orEmpty(),
            email = entry["Email"].orEmpty(),
            password = entry["Password"].orEmpty(),
            note = entry["Notes"].orEmpty(),
            websites = websites,
            totpSecret = totpSecret,
            syncId = entry[FIELD_SYNC_ID]?.takeIf { it.isNotBlank() } ?: newSyncId(),
            updatedAt = entry[FIELD_MODIFIED]?.toLongOrNull() ?: System.currentTimeMillis(),
        )
    }

    fun toFields(pk: Passkey): Map<String, String> = buildMap {
        put("Title", pk.rpName)
        put("UserName", pk.userDisplayName)
        put("URL", pk.rpId)
        put(FIELD_TYPE, "passkey")
        put("KPEX_PASSKEY_USERNAME", pk.userName)
        put("KPEX_PASSKEY_PRIVATE_KEY_PEM", Base64.getEncoder().encodeToString(pk.privateKeyBytes))
        put("KPEX_PASSKEY_CREDENTIAL_ID", pk.credentialId)
        put("KPEX_PASSKEY_USER_HANDLE", pk.userId)
        put("KPEX_PASSKEY_RELYING_PARTY", pk.rpId)
        put(FIELD_SIGN_COUNT, pk.signCount.toString())
        put(FIELD_CREATED, pk.creationTime.toString())
        put(FIELD_LAST_USED, pk.lastUsedTime.toString())
        // Only when set. contentHash covers every key but _SyncId/_Modified, so emitting this
        // unconditionally would rewrite the hash of every existing passkey and report them all as
        // changed on the next sync.
        pk.linkedPasswordSyncId?.takeIf { it.isNotBlank() }?.let { put(FIELD_LINKED_PASSWORD, it) }
        put(FIELD_SYNC_ID, pk.syncId)
        put(FIELD_MODIFIED, pk.updatedAt.toString())
    }

    fun toPasskey(entry: Map<String, String>): Passkey {
        val privateKeyRaw = entry["KPEX_PASSKEY_PRIVATE_KEY_PEM"].orEmpty()
        val privateKeyBytes = decodePrivateKeyField(privateKeyRaw)
        val now = System.currentTimeMillis()

        return Passkey(
            rpId = entry["KPEX_PASSKEY_RELYING_PARTY"].orEmpty().ifEmpty { entry["URL"].orEmpty() },
            rpName = entry["Title"].orEmpty(),
            credentialId = entry["KPEX_PASSKEY_CREDENTIAL_ID"].orEmpty(),
            userId = entry["KPEX_PASSKEY_USER_HANDLE"].orEmpty(),
            userName = entry["KPEX_PASSKEY_USERNAME"].orEmpty().ifEmpty { entry["UserName"].orEmpty() },
            userDisplayName = entry["UserName"].orEmpty(),
            privateKeyBytes = privateKeyBytes,
            creationTime = entry[FIELD_CREATED]?.toLongOrNull() ?: now,
            lastUsedTime = entry[FIELD_LAST_USED]?.toLongOrNull() ?: now,
            signCount = entry[FIELD_SIGN_COUNT]?.toIntOrNull() ?: 0,
            linkedPasswordSyncId = entry[FIELD_LINKED_PASSWORD]?.takeIf { it.isNotBlank() },
            syncId = entry[FIELD_SYNC_ID]?.takeIf { it.isNotBlank() } ?: newSyncId(),
            updatedAt = entry[FIELD_MODIFIED]?.toLongOrNull() ?: now,
        )
    }

    /** Content fingerprint ignoring identity, timestamps and tombstone markers, so it is comparable across sides. */
    fun contentHash(fields: Map<String, String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fields.entries
            .filter { it.key != FIELD_SYNC_ID && it.key != FIELD_MODIFIED && it.key != FIELD_TOMBSTONE }
            .sortedBy { it.key }
            .forEach { digest.update("${it.key}=${it.value}\n".toByteArray(Charsets.UTF_8)) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Match key used to adopt pre-existing vault entries on the very first sync. */
    fun contentKey(pw: Password): String = "pw\u0000${pw.name}\u0000${pw.username}"

    fun contentKey(pk: Passkey): String = "pk\u0000${pk.rpId}\u0000${pk.credentialId}"

    /**
     * Decodes either our raw single-line base64 PKCS#8 bytes or a standard PEM block
     * (`-----BEGIN ...-----` / line-wrapped base64 / `-----END ...-----`) as written by KeePassXC.
     */
    private fun decodePrivateKeyField(raw: String): ByteArray {
        if (raw.isBlank()) return ByteArray(0)
        val body = raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("-----") }
            .joinToString("")
        if (body.isEmpty()) return ByteArray(0)
        return runCatching { Base64.getDecoder().decode(body) }.getOrDefault(ByteArray(0))
    }
}
