package com.vayunmathur.everysync.sync

import android.content.Context
import com.vayunmathur.everysync.intents.EverySyncEntryIntents
import com.vayunmathur.everysync.network.remote.RelayCursorStore
import com.vayunmathur.everysync.network.remote.RelaySync
import com.vayunmathur.library.log.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import kotlin.io.encoding.Base64

/**
 * Note-image blob sync over the encrypted relay.
 *
 * Note bodies ([com.vayunmathur.everysync.data.RemoteNote]) reference images by
 * file name only; the bytes themselves ride this side channel so the record log
 * stays small and mergeable. The channel shares the notes vault key — it is a
 * separate log (`notes-blobs:<vaultId>`) purely so blob envelopes never enter
 * the [RelayMerge] record fold.
 *
 * Each envelope is one JSON [BlobEnvelope]; pull folds the log to the latest
 * envelope per name (LWW by [BlobEnvelope.updatedAt]) and mirrors it to
 * `filesDir/relay_blobs/<vaultId>/<name>`.
 */
object RelayBlobStore {
    private const val TAG = "RelayBlobStore"
    private val json = Json { ignoreUnknownKeys = true }

    /** Relay channel for a vault's image blobs; encrypted with the notes vault key. */
    fun blobChannel(vaultId: String): String = "notes-blobs:$vaultId"

    @Serializable
    /** An encrypted blob envelope transferred through the relay. */
    data class BlobEnvelope(
        val name: String,
        val sha256: String = "",
        /** Base64 of the raw bytes; empty when [deleted]. */
        val bytesB64: String = "",
        val updatedAt: Long = 0L,
        val deleted: Boolean = false,
    )

    /** Counts of blobs pulled, pushed and deleted in one relay sync. */
    data class BlobSyncResult(
        val pulled: Int,
        val pushed: Int,
        val deleted: Int,
    )

    /**
     * Blob names come from decrypted relay envelopes (any vault member can
     * author one) and from snapshot payloads, so they are untrusted input
     * to the filesystem: only a bare file name may ever reach [fileFor].
     * A name with a path separator (or "." / "..") could otherwise write
     * or delete files outside `relay_blobs/<vaultId>/`.
     */
    fun isSafeBlobName(name: String): Boolean =
        name.isNotBlank() &&
            name != "." &&
            name != ".." &&
            !name.contains('/') &&
            !name.contains('\\')

    fun fileFor(
        context: Context,
        vaultId: String,
        name: String,
    ): File = File(File(context.filesDir, "relay_blobs/$vaultId").apply { mkdirs() }, name)

    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(bytes)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun readLocal(
        context: Context,
        vaultId: String,
        name: String,
    ): ByteArray? {
        if (!EverySyncEntryIntents.isSafeId(vaultId) || !isSafeBlobName(name)) return null
        val f = fileFor(context, vaultId, name)
        return if (f.exists()) {
            runCatching { f.readBytes() }
                .onFailure { Log.error(TAG, "Failed to read local blob $name", it) }
                .getOrNull()
        } else {
            null
        }
    }

    fun writeLocal(
        context: Context,
        vaultId: String,
        name: String,
        bytes: ByteArray,
    ) {
        if (!EverySyncEntryIntents.isSafeId(vaultId) || !isSafeBlobName(name)) return
        runCatching { fileFor(context, vaultId, name).writeBytes(bytes) }
            .onFailure { Log.error(TAG, "Failed to write local blob $name", it) }
    }

    fun deleteLocal(
        context: Context,
        vaultId: String,
        name: String,
    ) {
        if (!EverySyncEntryIntents.isSafeId(vaultId) || !isSafeBlobName(name)) return
        runCatching { fileFor(context, vaultId, name).delete() }
            .onFailure { Log.error(TAG, "Failed to delete local blob $name", it) }
    }

    fun encode(
        name: String,
        bytes: ByteArray,
        updatedAt: Long = SyncStamps.next(),
    ): String = json.encodeToString(BlobEnvelope(name, sha256(bytes), Base64.encode(bytes), updatedAt))

    fun encodeDelete(
        name: String,
        updatedAt: Long = SyncStamps.next(),
    ): String = json.encodeToString(BlobEnvelope(name, "", "", updatedAt, true))

    fun decode(raw: String): BlobEnvelope? =
        runCatching {
            json.decodeFromString<BlobEnvelope>(raw)
        }.getOrNull()

    /**
     * Pulls blob envelopes since the persisted cursor, folds to latest per
     * name, and mirrors them into local files. Advances the cursor past the
     * pulled sequence. Returns the envelopes that changed something locally.
     *
     * A failed pull returns an empty list WITHOUT advancing the cursor: blob
     * deletes apply only from explicit delete envelopes in a verified pull,
     * so a failure deletes nothing and retries next cycle.
     */
    suspend fun pull(
        context: Context,
        vaultId: String,
        vaultKey: ByteArray,
    ): List<BlobEnvelope> {
        if (!EverySyncEntryIntents.isSafeId(vaultId)) return emptyList()
        val channel = blobChannel(vaultId)
        val since = RelayCursorStore.get(context, "notes", vaultId, channel)
        val result = RelaySync.pullRecords(channel, vaultKey, since) ?: return emptyList()
        if (result.items.isEmpty()) {
            if (result.undecryptable > 0) {
                // Records exist but none decrypt: a key/epoch problem, not an
                // empty blob log. Do NOT advance the cursor; retry next cycle.
                Log.status(TAG, "pull $channel: ${result.rawCount} records, none decryptable; skipping")
                return emptyList()
            }
            RelayCursorStore.advance(context, "notes", vaultId, channel, result.seq)
            return emptyList()
        }
        val latest = latestEnvelopes(result.items)
        val changed = mutableListOf<BlobEnvelope>()
        for (env in latest.values) {
            if (applyPulledBlob(context, vaultId, env)) changed += env
        }
        // Advance past this batch only when every envelope decrypted: the
        // cursor is a `since`, so advancing past an undecryptable envelope
        // would skip it forever even after the correct epoch key arrives.
        // Decryptable envelopes still apply above (blob folds are per-name,
        // so a partial apply cannot misread absence as deletion).
        if (result.undecryptable == 0) {
            RelayCursorStore.advance(context, "notes", vaultId, channel, result.seq)
        } else {
            Log.status(
                TAG,
                "pull $channel: ${result.undecryptable} of ${result.rawCount} envelopes " +
                    "undecryptable; cursor held at $since",
            )
        }
        return changed
    }

    private fun latestEnvelopes(items: List<String>): LinkedHashMap<String, BlobEnvelope> {
        val latest = LinkedHashMap<String, BlobEnvelope>()
        items
            .mapNotNull { decode(it) }
            .filter { isSafeBlobName(it.name) }
            .forEach { env ->
                SyncStamps.observe(env.updatedAt)
                val prev = latest[env.name]
                if (prev == null || env.updatedAt >= prev.updatedAt) latest[env.name] = env
            }
        return latest
    }

    /** Applies one pulled envelope locally; returns true when it changed a local file. */
    private fun applyPulledBlob(
        context: Context,
        vaultId: String,
        env: BlobEnvelope,
    ): Boolean {
        if (env.deleted) {
            val file = fileFor(context, vaultId, env.name)
            if (!file.exists()) return false
            file.delete()
            return true
        }
        val bytes = runCatching { Base64.decode(env.bytesB64) }.getOrNull() ?: return false
        if (env.sha256.isNotBlank() && sha256(bytes) != env.sha256) {
            Log.status(TAG, "sha mismatch for blob ${env.name}, skipping")
            return false
        }
        val existing = readLocal(context, vaultId, env.name)
        if (existing == null || sha256(existing) != sha256(bytes)) {
            writeLocal(context, vaultId, env.name, bytes)
            return true
        }
        return false
    }

    /**
     * Pushes [blobs] (name to bytes) as new envelopes. Deletions go through
     * [pushDeletes]. Returns the new sequence, or null when the append failed.
     */
    suspend fun push(
        vaultId: String,
        vaultKey: ByteArray,
        blobs: List<Pair<String, ByteArray>>,
        updatedAt: Long = SyncStamps.next(),
    ): Int? {
        if (blobs.isEmpty()) return null
        val items = blobs.map { (name, bytes) -> encode(name, bytes, updatedAt) }
        return RelaySync.appendRecords(blobChannel(vaultId), vaultKey, items)
    }

    suspend fun pushDeletes(
        vaultId: String,
        vaultKey: ByteArray,
        names: List<String>,
        updatedAt: Long = SyncStamps.next(),
    ): Int? {
        if (names.isEmpty()) return null
        val items = names.map { encodeDelete(it, updatedAt) }
        return RelaySync.appendRecords(blobChannel(vaultId), vaultKey, items)
    }
}
