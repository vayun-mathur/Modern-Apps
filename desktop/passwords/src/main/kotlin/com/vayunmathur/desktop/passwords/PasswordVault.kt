package com.vayunmathur.desktop.passwords

import com.vayunmathur.everysync.core.data.RemotePassword
import com.vayunmathur.everysync.core.platform.LocalChange
import com.vayunmathur.everysync.core.platform.SyncSink
import com.vayunmathur.everysync.core.sync.LocalReadException
import com.vayunmathur.everysync.core.sync.RelaySnapshot
import com.vayunmathur.everysync.core.sync.RelayStore
import com.vayunmathur.everysync.core.sync.adapters.PasswordKind
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * JVM mirror of the passwords `RelayPasswordProvider` relay semantics, in-process.
 *
 * Op semantics preserved verbatim from `RelayPasswordProvider` / `PasswordSink`:
 * - full-state list → [listLocal]: live rows only (passwords hard-delete, so no
 *   tombstone filtering is ever needed — deleted rows simply do not exist).
 * - `upsertRaw` → [upsert]: idempotent on the relay sync identity
 *   ([RemotePassword.uid]); pulled `updatedAt` timestamps are preserved verbatim
 *   so LWW stays comparable across sides. A `deleted = true` envelope
 *   hard-deletes the row instead of storing it.
 * - single delete (`syncId = ?`) → [delete]: hard-deletes the row. The baseline
 *   snapshot is intentionally retained so the merge reads "baseline present +
 *   row absent" as a local delete and propagates a tombstone to the relay
 *   (see `PasswordKind.localDeletesAreAuthoritative = false`).
 * - `deleteByVault` → [purge]: drops every row *and* its snapshots.
 *
 * Hard-delete rule: delete paths NEVER write tombstone rows. Tombstones live
 * only on the relay side as `deleted = true` envelopes, and merges only ever
 * delete through those explicit envelopes (see `RelayMerge`: absence without a
 * tombstone never deletes). Only [RelayStore.deleteLocal] removes rows on the
 * merge's behalf, and only for ids the merge proved fully acknowledged.
 */
class PasswordVault(
    private val dataDir: File,
    private val vaultId: String,
) : SyncSink<RemotePassword>, RelayStore<RemotePassword> {

    init {
        requireSafeVaultId(vaultId)
    }

    private val storeFile: File get() = File(dataDir, "passwords-$vaultId.json")
    private val snapshotFile: File get() = File(dataDir, "snapshots-password-$vaultId.tsv")
    private val rows = LinkedHashMap<String, RemotePassword>()
    private val snapshots = LinkedHashMap<String, RelaySnapshot>()
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var lastReadOk: Boolean = true

    private fun checkVault(requestedVaultId: String) {
        require(requestedVaultId == vaultId) { "vaultId mismatch: expected $vaultId, got $requestedVaultId" }
    }

    // --- SyncSink (provider-shaped surface) ---

    /**
     * Full local state: live rows only. A failed read surfaces as a thrown
     * [LocalReadException] (never an empty list): merging a read failure as
     * empty would delete every baseline-present relay record.
     */
    override suspend fun listLocal(vaultId: String): List<RemotePassword> {
        checkVault(vaultId)
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                loadLocked()
                lastReadOk = true
                rows.values.filter { !it.deleted }
            }
        }
    }

    override val listLocalOk: Boolean get() = lastReadOk

    /**
     * `querySince` semantics: rows with `updatedAt` past [since]. Passwords
     * never report tombstones (hard deletes); a delete is observed as
     * "present at baseline, absent now" by the merge.
     */
    override suspend fun localChanges(vaultId: String, since: Long): List<LocalChange<RemotePassword>> {
        checkVault(vaultId)
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                loadLocked()
                rows.values.filter { !it.deleted && it.updatedAt > since }.map {
                    LocalChange(it.uid, it.updatedAt, false, it)
                }
            }
        }
    }

    /**
     * `upsertRaw` semantics: idempotent upsert keyed on the relay sync
     * identity, preserving the pulled `updatedAt`. A payload with
     * `deleted = true` hard-deletes the row instead (snapshot retained — see
     * [delete]). Merge-driven pulled tombstones ALWAYS arrive here as
     * `deleted = true` envelopes via upsert, never as raw deletes.
     */
    override suspend fun upsert(vaultId: String, item: RemotePassword) {
        checkVault(vaultId)
        if (item.uid.isBlank()) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                loadLocked()
                applyUpsertLocked(item)
                saveLocked()
            }
        }
    }

    /**
     * Single-delete semantics: hard-deletes the row but keeps its snapshot —
     * the relay merge reads that as a deletion and propagates a tombstone.
     */
    override suspend fun delete(vaultId: String, syncId: String) {
        checkVault(vaultId)
        withContext(Dispatchers.IO) {
            mutex.withLock {
                loadLocked()
                rows.remove(syncId)
                saveLocked()
            }
        }
    }

    /** `deleteByVault` semantics: drops every row *and* its snapshots. */
    override suspend fun purge(vaultId: String) {
        checkVault(vaultId)
        withContext(Dispatchers.IO) {
            mutex.withLock {
                rows.clear()
                snapshots.clear()
                Files.deleteIfExists(storeFile.toPath())
                Files.deleteIfExists(snapshotFile.toPath())
                lastReadOk = true
            }
        }
    }

    // --- RelayStore (merge-driver surface) ---

    override suspend fun listLocal(): List<RemotePassword> = listLocal(vaultId)

    override suspend fun upsertLocal(items: List<RemotePassword>) {
        if (items.isEmpty()) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                loadLocked()
                var changed = false
                for (item in items) {
                    if (item.uid.isBlank()) continue
                    applyUpsertLocked(item)
                    changed = true
                }
                if (changed) saveLocked()
            }
        }
    }

    /**
     * Merge-confirmed removals only: every id here carries a baseline proving
     * both sides acknowledged the tombstone, so hard-removal is safe. Live
     * rows are NEVER removed through any other path.
     */
    override suspend fun deleteLocal(items: List<RemotePassword>) {
        if (items.isEmpty()) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                loadLocked()
                for (item in items) rows.remove(item.uid)
                saveLocked()
            }
        }
    }

    override suspend fun loadBaseline(): Map<String, RelaySnapshot> = withContext(Dispatchers.IO) {
        mutex.withLock {
            loadSnapshotsLocked()
            snapshots.toMap()
        }
    }

    override suspend fun saveSnapshots(snapshots: List<RelaySnapshot>) {
        if (snapshots.isEmpty()) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                loadSnapshotsLocked()
                for (s in snapshots) this@PasswordVault.snapshots[s.syncId] = s
                saveSnapshotsLocked()
            }
        }
    }

    override suspend fun removeSnapshots(syncIds: List<String>) {
        if (syncIds.isEmpty()) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                loadSnapshotsLocked()
                var changed = false
                for (id in syncIds) {
                    if (snapshots.remove(id) != null) changed = true
                }
                if (changed) saveSnapshotsLocked()
            }
        }
    }

    override fun parseRemote(json: String): RemotePassword? =
        PasswordKind.fromJson(json)?.takeIf { it.uid.isNotBlank() }

    override fun serializeForRemote(entity: RemotePassword): String = PasswordKind.toJson(entity)

    // --- File persistence (JSON rows, TSV snapshots) ---

    private fun applyUpsertLocked(item: RemotePassword) {
        if (item.deleted) {
            rows.remove(item.uid)
        } else {
            rows[item.uid] = item
        }
    }

    private fun loadLocked() {
        val file = storeFile
        if (!file.exists()) {
            rows.clear()
            lastReadOk = true
            return
        }
        if (!file.isFile) {
            lastReadOk = false
            throw LocalReadException("PasswordVault store path is not a regular file for $vaultId")
        }
        try {
            val decoded = json.decodeFromString<List<RemotePassword>>(file.readText())
            rows.clear()
            for (entry in decoded) {
                if (entry.uid.isNotBlank() && !entry.deleted) rows[entry.uid] = entry
            }
            lastReadOk = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never include e.message — SerializationException can quote plaintext password JSON.
            lastReadOk = false
            throw LocalReadException("PasswordVault read failed for $vaultId (${e::class.simpleName})")
        }
    }

    private fun saveLocked() {
        writeTextAtomic(storeFile, json.encodeToString(rows.values.toList()))
    }

    private fun loadSnapshotsLocked() {
        val file = snapshotFile
        snapshots.clear()
        if (!file.isFile) return
        val lines = try {
            file.readLines()
        } catch (e: IOException) {
            System.err.println(
                "PasswordVault snapshot recovery for $vaultId (${e::class.simpleName}); resetting baseline",
            )
            return
        }
        for (line in lines) {
            if (line.isEmpty()) continue
            val parts = line.split("\t")
            if (parts.size != 7) continue
            val syncId = unescapeTsv(parts[0])
            val kind = unescapeTsv(parts[1])
            val contentHash = unescapeTsv(parts[2])
            val localUpdatedAt = parts[3].toLongOrNull() ?: continue
            val remoteModified = parts[4].toLongOrNull() ?: continue
            val lastSyncedAt = parts[5].toLongOrNull() ?: continue
            val deleted = when (parts[6]) {
                "1" -> true
                "0" -> false
                else -> continue
            }
            if (syncId.isBlank()) continue
            snapshots[syncId] = RelaySnapshot(
                syncId = syncId,
                kind = kind,
                contentHash = contentHash,
                localUpdatedAt = localUpdatedAt,
                remoteModified = remoteModified,
                lastSyncedAt = lastSyncedAt,
                deleted = deleted,
            )
        }
    }

    private fun saveSnapshotsLocked() {
        writeTextAtomic(
            snapshotFile,
            snapshots.values.joinToString("\n") {
                listOf(
                    escapeTsv(it.syncId),
                    escapeTsv(it.kind),
                    escapeTsv(it.contentHash),
                    it.localUpdatedAt.toString(),
                    it.remoteModified.toString(),
                    it.lastSyncedAt.toString(),
                    if (it.deleted) "1" else "0",
                ).joinToString("\t")
            },
        )
    }

    companion object {
        private fun escapeTsv(value: String): String =
            value.replace("\\", "\\\\")
                .replace("\t", "\\t")
                .replace("\n", "\\n")
                .replace("\r", "\\r")

        private fun unescapeTsv(value: String): String {
            if ('\\' !in value) return value
            val sb = StringBuilder(value.length)
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '\\' && i + 1 < value.length) {
                    when (value[i + 1]) {
                        't' -> sb.append('\t')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        '\\' -> sb.append('\\')
                        else -> sb.append(c).append(value[i + 1])
                    }
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }
    }
}
