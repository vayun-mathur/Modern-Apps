package com.vayunmathur.passwords.platform

import android.content.Context
import com.vayunmathur.library.util.BackupFormat
import com.vayunmathur.passwords.data.PASSKEY_LINK_DETACHED
import com.vayunmathur.passwords.data.Passkey
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.data.PasswordRepository
import com.vayunmathur.passwords.data.newSyncId
import com.vayunmathur.passwords.sync.EntryMapper
import com.vayunmathur.passwords.util.KdbxNative
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream

/**
 * One-shot kdbx backup/restore. Shares [EntryMapper] with the bidirectional sync, but
 * deliberately keeps the standalone semantics: exports carry no sync identity, and an
 * import always inserts fresh rows.
 */
class KdbxBackupFormat(
    private val repository: PasswordRepository,
) : BackupFormat {
    override val mimeType = "application/octet-stream"
    override val defaultFileName = "passwords.kdbx"
    override val needsPassword = true

    override suspend fun export(context: Context, password: String?, outputStream: OutputStream) {
        requireNotNull(password) { "Password required for KDBX export" }

        val entries = JSONArray()
        for (pw in repository.getAllPasswords()) entries.put(EntryMapper.toFields(pw).withoutSyncFields())
        for (pk in repository.getAllPasskeys()) entries.put(EntryMapper.toFields(pk).withoutSyncFields())

        check(KdbxNative.available) { "KDBX native library unavailable" }
        val bytes = KdbxNative.nativeExport(password, entries.toString())
            ?: error("Failed to write KDBX file")
        outputStream.write(bytes)
    }

    override suspend fun import(context: Context, password: String?, inputStream: InputStream) {
        requireNotNull(password) { "Password required for KDBX import" }

        check(KdbxNative.available) { "KDBX native library unavailable" }
        val json = KdbxNative.nativeImport(password, inputStream.readBytes())
            ?: error("Failed to open KDBX file (wrong password or corrupt file)")

        val entries = JSONArray(json)
        val rawEntries = (0 until entries.length()).map { i ->
            entries.getJSONObject(i).toStringMap()
        }
        val (passwords, passkeys) = remapBackupEntries(rawEntries)
        for (pw in passwords) repository.upsertPassword(pw)
        for (pk in passkeys) repository.upsertPasskey(pk)
    }

    private fun Map<String, String>.withoutSyncFields(): JSONObject {
        val json = JSONObject()
        for ((key, value) in this) {
            if (key == EntryMapper.FIELD_SYNC_ID || key == EntryMapper.FIELD_MODIFIED) continue
            json.put(key, value)
        }
        return json
    }

    private fun JSONObject.toStringMap(): Map<String, String> = buildMap {
        for (key in keys()) {
            put(key, getString(key))
        }
    }
}

/**
 * Decodes backup entries with fresh sync identities while keeping passkey links
 * consistent: manual links to an exported password remap to that password's new
 * syncId, explicit detach markers (`-`) are preserved, and dangling links to
 * absent syncIds reset to null (auto-match) instead of orphaning the passkey.
 */
internal fun remapBackupEntries(
    rawEntries: List<Map<String, String>>,
    nextSyncId: () -> String = ::newSyncId,
): Pair<List<Password>, List<Passkey>> {
    val liveEntries = rawEntries.filterNot { EntryMapper.isTombstoneEntry(it) }
    val (rawPasskeys, rawPasswords) = liveEntries.partition { EntryMapper.isPasskeyEntry(it) }
    val syncIdMap = mutableMapOf<String, String>()
    val passwords = rawPasswords.map { entry ->
        val oldSyncId = entry[EntryMapper.FIELD_SYNC_ID]?.takeIf { it.isNotBlank() }
        val freshSyncId = nextSyncId()
        if (oldSyncId != null) syncIdMap[oldSyncId] = freshSyncId
        EntryMapper.toPassword(entry).copy(syncId = freshSyncId)
    }
    val passkeys = rawPasskeys.map { entry ->
        val decoded = EntryMapper.toPasskey(entry)
        val remappedLink = when (val link = decoded.linkedPasswordSyncId) {
            null -> null
            PASSKEY_LINK_DETACHED -> PASSKEY_LINK_DETACHED
            else -> syncIdMap[link]
        }
        decoded.copy(syncId = nextSyncId(), linkedPasswordSyncId = remappedLink)
    }
    return passwords to passkeys
}
