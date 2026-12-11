package com.vayunmathur.contacts.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.contacts.WearContact
import com.vayunmathur.library.wearlink.contacts.WearContactsChunk
import com.vayunmathur.library.wearlink.contacts.WearContactsManifest
import com.vayunmathur.library.wearlink.contacts.WearContactsProtocol
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString

/** The watch's local copy: contacts + the manifest they arrived under. */
data class WearSnapshot(
    val contacts: List<WearContact> = emptyList(),
    val manifest: WearContactsManifest? = null,
)

/**
 * Collects chunks for one generation and yields the full contact list only when
 * the manifest's chunk count is present and every chunk carries that generation.
 * Pure (no Android) so reassembly is unit-testable.
 */
class WearSnapshotReassembler(
    private val initialGeneration: Long = Long.MIN_VALUE,
) {
    private var manifest: WearContactsManifest? = null
    private val chunks = mutableMapOf<Int, WearContactsChunk>()

    private fun minAcceptedGeneration(): Long =
        maxOf(manifest?.generation ?: Long.MIN_VALUE, initialGeneration)

    /** Offer the manifest; returns the completed snapshot, or null while incomplete/rejected. */
    fun onManifest(newManifest: WearContactsManifest): WearSnapshot? {
        if (newManifest.chunkCount <= 0) return null
        if (newManifest.generation < minAcceptedGeneration()) return null
        manifest = newManifest
        // Chunks may arrive before their manifest (any-order delivery): keep the
        // ones for this generation, drop every other generation's leftovers.
        chunks.values.removeAll { it.generation != newManifest.generation }
        return completeOrNull()
    }

    /** Offer one chunk; stale generations and negative indices are ignored. */
    fun onChunk(chunk: WearContactsChunk): WearSnapshot? {
        if (chunk.index < 0) return null
        if (chunk.generation < minAcceptedGeneration()) return null
        val current = manifest
        if (current != null && chunk.generation == current.generation) {
            chunks[chunk.index] = chunk
            return completeOrNull()
        }
        // No manifest yet, or a newer generation whose manifest has not arrived:
        // cache the chunk instead of dropping it. A chunk older than the newest
        // cached generation is stale; a newer one supersedes cached leftovers.
        val cachedGeneration = chunks.values.maxOfOrNull { it.generation }
        if (cachedGeneration != null && chunk.generation < cachedGeneration) return null
        if (cachedGeneration != null && chunk.generation > cachedGeneration) chunks.clear()
        chunks[chunk.index] = chunk
        return null
    }

    private fun completeOrNull(): WearSnapshot? {
        val current = manifest ?: return null
        if (current.chunkCount <= 0 || chunks.size < current.chunkCount) return null
        val ordered = (0 until current.chunkCount).map { chunks[it] ?: return null }
        if (ordered.any { it.generation != current.generation }) return null
        return WearSnapshot(ordered.flatMap { it.contacts }, current)
    }
}

/**
 * The watch's offline copy, persisted atomically via [AtomicJsonFile] in internal storage.
 * Reads/writes never throw to the UI: a corrupt file reads as an empty book,
 * and every update replaces contacts + manifest atomically under [lock].
 */
class WearContactsStore internal constructor(dir: File) {

    constructor(context: Context) : this(context.filesDir)

    private val lock = Any()
    private val file = File(dir, FILE_NAME)
    private val manifestFile = File(dir, MANIFEST_NAME)
    private val initialSnapshot = loadLocked()
    private val reassembler = WearSnapshotReassembler(
        initialGeneration = initialSnapshot.manifest?.generation ?: Long.MIN_VALUE,
    )

    private val _snapshot = MutableStateFlow(initialSnapshot)

    /** Current local snapshot; empty until the first complete sync arrives. */
    val snapshot: StateFlow<WearSnapshot> = _snapshot.asStateFlow()

    /**
     * Feed a manifest DataItem payload; persists and returns the completed
     * [WearSnapshot] only when all chunks for that generation are present.
     */
    fun onManifest(manifest: WearContactsManifest): WearSnapshot? =
        synchronized(lock) {
            reassembler.onManifest(manifest)?.also { persistLocked(it) }
        }

    /**
     * Feed a chunk DataItem payload; persists and returns the completed
     * [WearSnapshot] only when this chunk completes the current manifest.
     */
    fun onChunk(chunk: WearContactsChunk): WearSnapshot? =
        synchronized(lock) {
            reassembler.onChunk(chunk)?.also { persistLocked(it) }
        }

    /**
     * Optimistically removes [contactId] from the local watch copy after a
     * delete request is dispatched to the phone; returns true if removed.
     */
    fun removeContact(contactId: Long): Boolean =
        synchronized(lock) {
            val current = _snapshot.value
            val remaining = current.contacts.filterNot { it.id == contactId }
            if (remaining.size == current.contacts.size) return false
            val updatedManifest = current.manifest?.let { m ->
                val newTotal = (m.totalContacts - 1).coerceAtLeast(remaining.size)
                m.copy(
                    totalContacts = newTotal,
                    includedContacts = remaining.size,
                    truncated = remaining.size < newTotal,
                )
            }
            persistLocked(WearSnapshot(remaining, updatedManifest))
            true
        }

    /** Re-read from disk (synchronized with writes). */
    fun reload() {
        synchronized(lock) {
            _snapshot.value = loadLocked()
        }
    }

    private fun persistLocked(snapshot: WearSnapshot) {
        runCatching {
            val contactsOk = AtomicJsonFile.writeTextAtomic(
                file,
                WearContactsProtocol.json.encodeToString(snapshot.contacts),
            )
            if (contactsOk && snapshot.manifest != null) {
                AtomicJsonFile.writeTextAtomic(
                    manifestFile,
                    WearContactsProtocol.json.encodeToString(snapshot.manifest),
                )
            }
        }.onFailure {
            Log.error(TAG, "Failed persisting watch contacts snapshot", it)
        }
        _snapshot.value = snapshot
    }

    private fun loadLocked(): WearSnapshot = runCatching {
        if (!file.exists()) return WearSnapshot()
        val contacts = WearContactsProtocol.json.decodeFromString<List<WearContact>>(
            file.readText(),
        )
        val manifest = if (manifestFile.exists()) {
            WearContactsProtocol.json.decodeFromString<WearContactsManifest>(
                manifestFile.readText(),
            )
        } else {
            null
        }
        WearSnapshot(contacts, manifest)
    }.onFailure {
        Log.error(TAG, "Failed loading watch contacts snapshot; resetting to empty", it)
    }.getOrDefault(WearSnapshot())

    /** Persisted snapshot and manifest filenames in internal storage. */
    companion object {
        private const val TAG = "WearContactsStore"
        internal const val FILE_NAME = "contacts_snapshot.json"
        internal const val MANIFEST_NAME = "contacts_manifest.json"
    }
}
