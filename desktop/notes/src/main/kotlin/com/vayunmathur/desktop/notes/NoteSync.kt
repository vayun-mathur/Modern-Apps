package com.vayunmathur.desktop.notes

import com.vayunmathur.desktop.notes.systemsinks.FileStoreIo
import com.vayunmathur.everysync.core.data.RemoteNote
import com.vayunmathur.everysync.core.network.JvmRelayTransport
import com.vayunmathur.everysync.core.network.RelayTransport
import com.vayunmathur.everysync.core.network.appendRecords
import com.vayunmathur.everysync.core.network.blobChannel
import com.vayunmathur.everysync.core.network.pullRecords
import com.vayunmathur.everysync.core.network.recordChannel
import com.vayunmathur.everysync.core.platform.MemorySecureStore
import com.vayunmathur.everysync.core.platform.SecureStore
import com.vayunmathur.everysync.core.provider.SyncDriver
import com.vayunmathur.everysync.core.sync.EntityKind
import com.vayunmathur.everysync.core.sync.LocalReadException
import com.vayunmathur.everysync.core.sync.RelayStore
import com.vayunmathur.everysync.core.sync.SyncDigest
import com.vayunmathur.everysync.core.sync.adapters.NoteKind
import com.vayunmathur.everysync.core.sync.adapters.TodoKind
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Image bytes by file name. Note bodies ([RemoteNote]) reference images by
 * `fileName` only; the bytes ride the `notes-blobs:<vaultId>` side channel so
 * the record log stays small and mergeable (mirrors Android `RelayBlobStore`).
 */
interface BlobStore {
    fun read(name: String): ByteArray?
    fun write(name: String, bytes: ByteArray)
    fun delete(name: String)
}

/**
 * [BlobStore] over `dataDir/blobs/<vaultId>/<name>` (JVM files, no Android).
 * Writes atomically with owner-only (`0600`) permissions inside an owner-only
 * (`0700`) directory. Unsafe names are rejected safely without touching disk.
 */
class FileBlobStore(dataDir: File, vaultId: String) : BlobStore {
    init {
        FileStoreIo.requireSafeId(vaultId, "vaultId")
    }

    private val dir = FileStoreIo.ensurePrivateDir(File(FileStoreIo.ensurePrivateDir(File(dataDir, "blobs")), vaultId))

    private fun safeFile(name: String): File? {
        if (!isSafeBlobName(name)) return null
        val target = File(dir, name)
        val normalizedDir = dir.toPath().toAbsolutePath().normalize()
        val normalizedTarget = target.toPath().toAbsolutePath().normalize()
        return if (normalizedTarget.parent == normalizedDir) target else null
    }

    override fun read(name: String): ByteArray? {
        val f = safeFile(name) ?: return null
        if (!f.isFile) return null
        return try {
            f.readBytes()
        } catch (e: IOException) {
            System.err.println("blob read failed (${e::class.simpleName})")
            null
        }
    }

    override fun write(name: String, bytes: ByteArray) {
        val f = safeFile(name) ?: return
        FileStoreIo.writeBytesAtomic(f, bytes)
    }

    override fun delete(name: String) {
        val f = safeFile(name) ?: return
        try {
            Files.deleteIfExists(f.toPath())
        } catch (e: IOException) {
            System.err.println("blob delete failed (${e::class.simpleName})")
        }
    }

    companion object {
        internal fun isSafeBlobName(name: String): Boolean = FileStoreIo.isSafeId(name)
    }
}

/**
 * Drives the notes + todos channels through the shared [SyncDriver] over the
 * shared [RelayTransport] (JVM: [JvmRelayTransport]).
 *
 * Per-channel cycle (mirrors `E2eeProvider.driveMerge`):
 *  1. Fold the FULL decrypted record log from 0 (tombstones included — full
 *     state, never a delta, so absence vs deletion stays decidable).
 *  2. A failed pull (null) or a partially-undecryptable log aborts the channel
 *     with zero writes — never merge a failure as empty.
 *  3. [SyncDriver.drive] merges against the sink's full local state +
 *     baseline, appends `remoteOut` BEFORE persisting locally, then applies
 *     the local half.
 *
 * Blob sync is last-writer-wins per file name (latest [BlobEnvelope.updatedAt]
 * wins; remote wins on differing bytes; referenced-but-absent uploads from
 * live notes only).
 */
class NoteSync(
    private val transport: RelayTransport,
    private val dataDir: File,
    private val blobStore: BlobStore? = null,
) {
    data class ChannelResult(val ok: Boolean, val localCount: Int)
    data class BlobResult(val ok: Boolean, val pulled: Int, val pushed: Int, val deleted: Int)
    data class SyncResult(
        val notes: ChannelResult,
        val todos: ChannelResult,
        val todosViewCount: Int,
        val blobs: BlobResult?,
    )

    companion object {
        /** Builds a transport with production JVM PQC + pinned HTTP defaults. */
        fun defaultTransport(store: SecureStore = MemorySecureStore()): JvmRelayTransport =
            JvmRelayTransport(store)
    }

    private val blobJson = Json { ignoreUnknownKeys = true }

    suspend fun syncOnce(vaultId: String, vaultKey: ByteArray): SyncResult {
        FileStoreIo.requireSafeId(vaultId, "vaultId")
        if (vaultKey.size != FileStoreIo.AES_KEY_BYTES) {
            return SyncResult(
                notes = ChannelResult(false, 0),
                todos = ChannelResult(false, 0),
                todosViewCount = 0,
                blobs = if (blobStore != null) BlobResult(false, 0, 0, 0) else null,
            )
        }
        val notes = NoteVault(dataDir, vaultId)
        val todos = TodoView(dataDir, vaultId)
        val now = System.currentTimeMillis()
        val notesOk = syncChannel(NoteKind, notes, recordChannel("notes", vaultId), vaultKey, now)
        val todosOk = syncChannel(TodoKind, todos, TodoKind.channel(vaultId), vaultKey, now)
        val blobs = syncBlobs(vaultId, vaultKey, notes)
        return SyncResult(
            notes = ChannelResult(notesOk, if (notesOk) safeCount { notes.listLocal().size } else 0),
            todos = ChannelResult(todosOk, if (todosOk) safeCount { todos.listLocal().size } else 0),
            todosViewCount = if (todosOk) safeCount { todos.todosAsNotes().size } else 0,
            blobs = blobs,
        )
    }

    private suspend fun safeCount(block: suspend () -> Int): Int = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: LocalReadException) {
        0
    } catch (_: IOException) {
        0
    }

    private suspend fun <T> syncChannel(
        kind: EntityKind<T>,
        store: RelayStore<T>,
        channel: String,
        key: ByteArray,
        now: Long,
    ): Boolean {
        val pulled = transport.pullRecords(channel, key, 0) ?: return false
        if (pulled.undecryptable > 0) return false
        val remote = pulled.items.mapNotNull { store.parseRemote(it) }
        return try {
            SyncDriver.drive(
                kind = kind,
                store = store,
                remoteEntities = remote,
                appendRemote = { items -> transport.appendRecords(channel, key, items) != null },
                now = now,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            System.err.println("notes sync failed for ${kind.kind} (${e::class.simpleName})")
            false
        }
    }

    /** Blob side-channel sync. Returns null when no [BlobStore] is wired. */
    private suspend fun syncBlobs(
        vaultId: String,
        vaultKey: ByteArray,
        notes: NoteVault,
    ): BlobResult? {
        val store = blobStore ?: return null
        val channel = blobChannel(vaultId)
        val pulled = transport.pullRecords(channel, vaultKey, 0)
            ?: return BlobResult(ok = false, pulled = 0, pushed = 0, deleted = 0)
        if (pulled.undecryptable > 0) {
            return BlobResult(ok = false, pulled = 0, pushed = 0, deleted = 0)
        }
        // Fold to latest envelope per name (LWW by updatedAt).
        val remoteByName = LinkedHashMap<String, BlobEnvelope>()
        for (raw in pulled.items) {
            val env = decodeBlob(raw) ?: continue
            if (!FileBlobStore.isSafeBlobName(env.name)) continue
            val prev = remoteByName[env.name]
            if (prev == null || env.updatedAt >= prev.updatedAt) remoteByName[env.name] = env
        }
        var pulledCount = 0
        var deletedCount = 0
        var hadIoError = false
        withContext(Dispatchers.IO) {
            for ((name, env) in remoteByName) {
                if (env.deleted) {
                    if (store.read(name) != null) {
                        store.delete(name)
                        deletedCount++
                    }
                    continue
                }
                val bytes = try {
                    Base64.decode(env.bytesB64)
                } catch (_: IllegalArgumentException) {
                    continue
                }
                val digest = SyncDigest.sha256Hex(bytes)
                if (env.sha256.isNotBlank() && !digest.equals(env.sha256, ignoreCase = true)) continue
                val local = store.read(name)
                if (local == null || SyncDigest.sha256Hex(local) != digest) {
                    try {
                        store.write(name, bytes)
                        pulledCount++
                    } catch (e: IOException) {
                        System.err.println("blob write failed (${e::class.simpleName})")
                        hadIoError = true
                    }
                }
            }
        }
        // Push images live local notes reference that the relay has never seen.
        val localNotes = try {
            notes.listLocal()
        } catch (e: CancellationException) {
            throw e
        } catch (_: LocalReadException) {
            return BlobResult(ok = false, pulled = pulledCount, pushed = 0, deleted = deletedCount)
        }
        val referenced = localNotes
            .filter { !it.deleted }
            .flatMap { NoteKind.imageNames(it.blocksJson) }
            .filter { FileBlobStore.isSafeBlobName(it) }
            .distinct()
        val out = withContext(Dispatchers.IO) {
            val encoded = mutableListOf<String>()
            for (name in referenced) {
                if (name in remoteByName) continue
                val bytes = store.read(name) ?: continue
                encoded += blobJson.encodeToString(
                    BlobEnvelope(
                        name = name,
                        sha256 = SyncDigest.sha256Hex(bytes),
                        bytesB64 = Base64.encode(bytes),
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
            }
            encoded
        }
        var pushedCount = 0
        if (out.isNotEmpty()) {
            if (transport.appendRecords(channel, vaultKey, out) == null) {
                return BlobResult(ok = false, pulled = pulledCount, pushed = 0, deleted = deletedCount)
            }
            pushedCount = out.size
        }
        return BlobResult(ok = !hadIoError, pulled = pulledCount, pushed = pushedCount, deleted = deletedCount)
    }

    private fun decodeBlob(raw: String): BlobEnvelope? = try {
        blobJson.decodeFromString<BlobEnvelope>(raw)
    } catch (_: Exception) {
        null
    }

    /**
     * Blob envelope, field-for-field compatible with Android
     * `RelayBlobStore.BlobEnvelope` (same channel, same vault key, same JSON).
     */
    @Serializable
    private data class BlobEnvelope(
        val name: String,
        val sha256: String = "",
        val bytesB64: String = "",
        val updatedAt: Long = 0L,
        val deleted: Boolean = false,
    )
}
