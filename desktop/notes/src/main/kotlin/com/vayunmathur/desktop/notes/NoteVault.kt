package com.vayunmathur.desktop.notes

import com.vayunmathur.desktop.notes.systemsinks.JsonVaultStore
import com.vayunmathur.everysync.core.data.RemoteNote
import com.vayunmathur.everysync.core.platform.LocalChange
import com.vayunmathur.everysync.core.platform.SyncSink
import com.vayunmathur.everysync.core.sync.LocalReadException
import com.vayunmathur.everysync.core.sync.RelaySnapshot
import com.vayunmathur.everysync.core.sync.RelayStore
import com.vayunmathur.everysync.core.sync.adapters.NoteKind
import java.io.File
import kotlinx.serialization.builtins.ListSerializer

/**
 * JVM mirror of the notes `RelayNoteProvider` relay semantics, in-process.
 *
 * Column/op semantics preserved verbatim from `RelayNoteProvider`:
 * - `querySince` → [localChanges]: rows with `updatedAt` past `since`,
 *   tombstones included.
 * - `upsertRaw` → [upsert]: idempotent on the relay sync identity
 *   ([RemoteNote.uid]); pulled `updatedAt` timestamps are preserved verbatim
 *   so LWW stays comparable across sides.
 * - single delete → [delete]: tombstones the row so the deletion propagates
 *   via the next [localChanges] read.
 * - `deleteByVault` → [purge]: drops every row *and* its snapshots.
 *
 * Soft-delete rule (tombstone-only delete): delete paths NEVER hard-remove a
 * live row. Tombstones persist in [listLocal] output so the merge can tell "we
 * deleted this" apart from "we never saw this" — an id absent WITHOUT a
 * tombstone is a missed read, never a delete (see
 * `EntityKind.localDeletesAreAuthoritative`, which holds for notes). Only
 * [RelayStore.deleteLocal] hard-removes, and only for ids the merge already
 * proved fully acknowledged on both sides.
 *
 * Reorder-is-not-edit: [RemoteNote.position] is stripped from the merge hash
 * (see `NoteKind.canonical`), so this store persists position verbatim and
 * never bumps `updatedAt` for a pure reorder.
 */
class NoteVault(
    dataDir: File,
    private val vaultId: String,
) : SyncSink<RemoteNote>, RelayStore<RemoteNote> {

    private val store = JsonVaultStore(
        dataDir = dataDir,
        vaultId = vaultId,
        storePrefix = "notes",
        snapshotPrefix = "snapshots-note",
        storeName = "NoteVault",
        listSerializer = ListSerializer(RemoteNote.serializer()),
        keyOf = { it.uid },
        isValid = { it.uid.isNotBlank() },
    )

    // --- SyncSink (provider-shaped surface) ---

    /**
     * Full local state, tombstones included. A failed read surfaces as a
     * thrown [LocalReadException] (never an empty list): merging a read
     * failure as empty would delete every baseline-present relay record.
     */
    override suspend fun listLocal(vaultId: String): List<RemoteNote> {
        store.checkVault(vaultId)
        return store.listAll()
    }

    override val listLocalOk: Boolean get() = store.lastReadOk

    /** `querySince` semantics: rows past [since], tombstones included. */
    override suspend fun localChanges(vaultId: String, since: Long): List<LocalChange<RemoteNote>> {
        store.checkVault(vaultId)
        return store.listAll().filter { it.updatedAt > since }.map {
            LocalChange(it.uid, it.updatedAt, it.deleted, it)
        }
    }

    /**
     * `upsertRaw` semantics: idempotent upsert keyed on the relay sync
     * identity, preserving the pulled `updatedAt`. A payload with
     * `deleted = true` tombstones the row instead of removing it.
     */
    override suspend fun upsert(vaultId: String, item: RemoteNote) {
        store.checkVault(vaultId)
        store.upsertOne(item)
    }

    /**
     * Single-delete semantics: tombstones the row (soft-delete). The tombstone
     * survives in [listLocal] until the merge proves both sides acknowledged
     * it. Merge-driven pulled tombstones ALWAYS arrive here as
     * `deleted = true` envelopes via [upsert], never as raw deletes.
     */
    override suspend fun delete(vaultId: String, syncId: String) {
        store.checkVault(vaultId)
        store.mutateIfPresent(syncId) { existing ->
            NoteKind.withUpdatedAt(
                NoteKind.withDeleted(existing, true),
                maxOf(existing.updatedAt, System.currentTimeMillis()),
            )
        }
    }

    /** `deleteByVault` semantics: drops every row *and* its snapshots. */
    override suspend fun purge(vaultId: String) {
        store.checkVault(vaultId)
        store.purge()
    }

    // --- RelayStore (merge-driver surface) ---

    override suspend fun listLocal(): List<RemoteNote> = listLocal(vaultId)

    override suspend fun upsertLocal(items: List<RemoteNote>) = store.upsertBatch(items)

    /**
     * Merge-confirmed removals only: every id here carries a baseline proving
     * both sides acknowledged the tombstone, so hard-removal is safe. Live
     * rows are NEVER removed through any other path.
     */
    override suspend fun deleteLocal(items: List<RemoteNote>) = store.deleteByKeys(items.map { it.uid })

    override suspend fun loadBaseline(): Map<String, RelaySnapshot> = store.loadBaseline()

    override suspend fun saveSnapshots(snapshots: List<RelaySnapshot>) = store.saveSnapshots(snapshots)

    override suspend fun removeSnapshots(syncIds: List<String>) = store.removeSnapshots(syncIds)

    override fun parseRemote(json: String): RemoteNote? =
        NoteKind.fromJson(json)?.takeIf { it.uid.isNotBlank() }

    override fun serializeForRemote(entity: RemoteNote): String = NoteKind.toJson(entity)
}
