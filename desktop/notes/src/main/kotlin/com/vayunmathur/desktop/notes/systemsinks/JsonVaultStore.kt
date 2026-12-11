package com.vayunmathur.desktop.notes.systemsinks

import com.vayunmathur.everysync.core.sync.LocalReadException
import com.vayunmathur.everysync.core.sync.RelaySnapshot
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * Thread-safe, IO-dispatched JSON row + TSV snapshot backing store shared by
 * the desktop notes vault and system sinks. Corrupt row files throw
 * [LocalReadException] without leaking file contents and never get overwritten.
 */
internal class JsonVaultStore<T>(
    private val dataDir: File,
    val vaultId: String,
    private val storePrefix: String,
    private val snapshotPrefix: String,
    private val storeName: String,
    private val listSerializer: KSerializer<List<T>>,
    private val keyOf: (T) -> String,
    private val isValid: (T) -> Boolean,
) {
    init {
        FileStoreIo.requireSafeId(vaultId, "vaultId")
    }

    private val storeFile: File get() = File(dataDir, "$storePrefix-$vaultId.json")
    private val snapshotFile: File get() = File(dataDir, "$snapshotPrefix-$vaultId.tsv")
    private val rows = LinkedHashMap<String, T>()
    private val snapshots = LinkedHashMap<String, RelaySnapshot>()
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile var lastReadOk: Boolean = true
        private set

    fun checkVault(requestedVaultId: String) {
        require(requestedVaultId == vaultId) { "vaultId mismatch: expected $vaultId, got $requestedVaultId" }
    }

    suspend fun listAll(): List<T> = withContext(Dispatchers.IO) {
        mutex.withLock {
            loadLocked()
            lastReadOk = true
            rows.values.toList()
        }
    }

    suspend fun upsertOne(item: T) {
        if (!isValid(item)) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                loadLocked()
                rows[keyOf(item)] = item
                saveLocked()
            }
        }
    }

    suspend fun upsertBatch(items: List<T>) {
        if (items.isEmpty()) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                loadLocked()
                var changed = false
                for (item in items) {
                    if (!isValid(item)) continue
                    rows[keyOf(item)] = item
                    changed = true
                }
                if (changed) saveLocked()
            }
        }
    }

    suspend fun mutateIfPresent(key: String, transform: (T) -> T?) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                loadLocked()
                val existing = rows[key] ?: return@withLock
                val updated = transform(existing) ?: return@withLock
                rows[key] = updated
                saveLocked()
            }
        }
    }

    suspend fun deleteByKeys(keys: List<String>) {
        if (keys.isEmpty()) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                loadLocked()
                for (key in keys) rows.remove(key)
                saveLocked()
            }
        }
    }

    suspend fun purge() {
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

    suspend fun loadBaseline(): Map<String, RelaySnapshot> = withContext(Dispatchers.IO) {
        mutex.withLock {
            snapshots.clear()
            snapshots.putAll(FileStoreIo.loadSnapshots(snapshotFile))
            snapshots.toMap()
        }
    }

    suspend fun saveSnapshots(list: List<RelaySnapshot>) {
        if (list.isEmpty()) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                snapshots.clear()
                snapshots.putAll(FileStoreIo.loadSnapshots(snapshotFile))
                for (s in list) snapshots[s.syncId] = s
                FileStoreIo.saveSnapshots(snapshotFile, snapshots)
            }
        }
    }

    suspend fun removeSnapshots(syncIds: List<String>) {
        if (syncIds.isEmpty()) return
        withContext(Dispatchers.IO) {
            mutex.withLock {
                snapshots.clear()
                snapshots.putAll(FileStoreIo.loadSnapshots(snapshotFile))
                var changed = false
                for (id in syncIds) {
                    if (snapshots.remove(id) != null) changed = true
                }
                if (changed) FileStoreIo.saveSnapshots(snapshotFile, snapshots)
            }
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
            throw LocalReadException("$storeName store path is not a regular file for $vaultId")
        }
        try {
            val decoded = json.decodeFromString(listSerializer, file.readText())
            rows.clear()
            for (item in decoded) {
                if (isValid(item)) rows[keyOf(item)] = item
            }
            lastReadOk = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never include e.message — SerializationException can quote note/contact/event content.
            lastReadOk = false
            throw LocalReadException("$storeName read failed for $vaultId (${e::class.simpleName})")
        }
    }

    private fun saveLocked() {
        FileStoreIo.writeTextAtomic(storeFile, json.encodeToString(listSerializer, rows.values.toList()))
    }
}
