package com.vayunmathur.desktop.notes

import com.vayunmathur.desktop.notes.systemsinks.JsonVaultStore
import com.vayunmathur.everysync.core.data.RemoteNote
import com.vayunmathur.everysync.core.data.RemoteTodo
import com.vayunmathur.everysync.core.platform.LocalChange
import com.vayunmathur.everysync.core.platform.SyncSink
import com.vayunmathur.everysync.core.sync.LocalReadException
import com.vayunmathur.everysync.core.sync.RelaySnapshot
import com.vayunmathur.everysync.core.sync.RelayStore
import com.vayunmathur.everysync.core.sync.adapters.TodoKind
import java.io.File
import kotlinx.serialization.builtins.ListSerializer

/**
 * JVM mirror of the todo `RelayTodoProvider` relay semantics, in-process,
 * plus the Windows todos-view projection into the Notes UI.
 *
 * Column/op semantics preserved verbatim from `RelayTodoProvider`:
 * - `querySince` → [localChanges]: rows with `updatedAt` past `since`,
 *   tombstones included.
 * - `upsertRaw` → [upsert]: idempotent on the relay sync identity
 *   ([RemoteTodo.uid]); pulled `updatedAt` preserved verbatim for LWW.
 * - single delete → [delete]: tombstones the row for propagation.
 * - `deleteByVault` → [purge]: drops every row *and* its snapshots.
 *
 * Soft-delete rule (tombstone-only delete): identical to [NoteVault] — delete
 * paths tombstone, never hard-remove; tombstones persist in [listLocal] so
 * absence-without-tombstone is a missed read, never a delete (see
 * `EntityKind.localDeletesAreAuthoritative`, which holds for todos). Only
 * [RelayStore.deleteLocal] hard-removes, for merge-acknowledged ids only.
 *
 * Reorder-is-not-edit: [RemoteTodo.position] is stripped from the merge hash
 * (see `TodoKind.canonical`), so position persists verbatim and a pure
 * reorder never bumps `updatedAt`.
 *
 * Windows todos-view: on Windows there is no system task provider, so the
 * Notes shell renders the `todos:<vaultId>` channel inside the Notes UI via
 * [todosAsNotes]. Each non-deleted todo projects to one read-model
 * [RemoteNote] (uid namespaced `"todo:<uid>"`, title = task title, content =
 * [RemoteTodo.notes] with a `[todo]`/`[done]` + optional `due=` header line).
 * Edits write back through [updateTodoFromNote] onto the same channel row.
 */
class TodoView(
    dataDir: File,
    private val vaultId: String,
) : SyncSink<RemoteTodo>, RelayStore<RemoteTodo> {

    private val store = JsonVaultStore(
        dataDir = dataDir,
        vaultId = vaultId,
        storePrefix = "todos",
        snapshotPrefix = "snapshots-todo",
        storeName = "TodoView",
        listSerializer = ListSerializer(RemoteTodo.serializer()),
        keyOf = { it.uid },
        isValid = { it.uid.isNotBlank() },
    )

    // --- SyncSink (provider-shaped surface) ---

    /**
     * Full local state, tombstones included. Failed reads throw
     * [LocalReadException], never an empty list (see [NoteVault.listLocal]).
     */
    override suspend fun listLocal(vaultId: String): List<RemoteTodo> {
        store.checkVault(vaultId)
        return store.listAll()
    }

    override val listLocalOk: Boolean get() = store.lastReadOk

    /** `querySince` semantics: rows past [since], tombstones included. */
    override suspend fun localChanges(vaultId: String, since: Long): List<LocalChange<RemoteTodo>> {
        store.checkVault(vaultId)
        return store.listAll().filter { it.updatedAt > since }.map {
            LocalChange(it.uid, it.updatedAt, it.deleted, it)
        }
    }

    /**
     * `upsertRaw` semantics: idempotent on [RemoteTodo.uid], preserving the
     * pulled `updatedAt`. `deleted = true` tombstones instead of removing.
     */
    override suspend fun upsert(vaultId: String, item: RemoteTodo) {
        store.checkVault(vaultId)
        store.upsertOne(item)
    }

    /**
     * Single-delete semantics: tombstones the row. Pulled tombstones arrive
     * via [upsert] as `deleted = true` envelopes, never as raw deletes.
     */
    override suspend fun delete(vaultId: String, syncId: String) {
        store.checkVault(vaultId)
        store.mutateIfPresent(syncId) { existing ->
            TodoKind.withUpdatedAt(
                TodoKind.withDeleted(existing, true),
                maxOf(existing.updatedAt, System.currentTimeMillis()),
            )
        }
    }

    /** `deleteByVault` semantics: drops every row *and* its snapshots. */
    override suspend fun purge(vaultId: String) {
        store.checkVault(vaultId)
        store.purge()
    }

    // --- Windows todos-view projection (render todos inside Notes UI) ---

    /**
     * Read-model projection of the todos channel as notes for the Windows
     * Notes UI. Live (non-deleted) todos only; tombstones project to nothing.
     * The uid is namespaced `"todo:<uid>"` so projected rows never collide
     * with real note uids.
     */
    suspend fun todosAsNotes(): List<RemoteNote> =
        store.listAll().filter { !it.deleted }.sortedBy { it.position }.map { it.asNote() }

    /**
     * Writes a projection edit back onto the SAME todos-channel row:
     * re-parses the note body into title, notes, done flag, and optional due
     * timestamp, and upserts the todo with a fresh local `updatedAt`. Unknown
     * (non-projected) note uids and tombstoned todos are ignored.
     */
    suspend fun updateTodoFromNote(note: RemoteNote) {
        val uid = note.uid.removePrefix(TODO_NOTE_PREFIX)
        if (uid == note.uid) return
        store.mutateIfPresent(uid) { existing ->
            if (existing.deleted) return@mutateIfPresent null
            val parts = splitProjection(note, existing)
            existing.copy(
                title = parts.title,
                notes = parts.notes,
                done = parts.done,
                dueAt = parts.dueAt,
                updatedAt = maxOf(existing.updatedAt, System.currentTimeMillis()),
            )
        }
    }

    // --- RelayStore (merge-driver surface) ---

    override suspend fun listLocal(): List<RemoteTodo> = listLocal(vaultId)

    override suspend fun upsertLocal(items: List<RemoteTodo>) = store.upsertBatch(items)

    /**
     * Merge-confirmed removals only (see [NoteVault.deleteLocal]): every id
     * here is baseline-proved acknowledged on both sides.
     */
    override suspend fun deleteLocal(items: List<RemoteTodo>) = store.deleteByKeys(items.map { it.uid })

    override suspend fun loadBaseline(): Map<String, RelaySnapshot> = store.loadBaseline()

    override suspend fun saveSnapshots(snapshots: List<RelaySnapshot>) = store.saveSnapshots(snapshots)

    override suspend fun removeSnapshots(syncIds: List<String>) = store.removeSnapshots(syncIds)

    override fun parseRemote(json: String): RemoteTodo? =
        TodoKind.fromJson(json)?.takeIf { it.uid.isNotBlank() }

    override fun serializeForRemote(entity: RemoteTodo): String = TodoKind.toJson(entity)

    private data class ProjectionParts(
        val title: String,
        val notes: String,
        val done: Boolean,
        val dueAt: Long?,
    )

    companion object {
        const val TODO_NOTE_PREFIX = "todo:"
        private val HEADER_REGEX = Regex("""^\[(todo|done)](?: due=(-?\d+))?$""")

        private fun RemoteTodo.asNote(): RemoteNote {
            val header = buildString {
                if (done) append("[done]") else append("[todo]")
                dueAt?.let { append(" due=$it") }
            }
            val body = if (notes.isBlank()) header else "$header\n\n$notes"
            return RemoteNote(
                uid = TODO_NOTE_PREFIX + uid,
                title = title,
                content = body,
                position = position,
                updatedAt = updatedAt,
            )
        }

        private fun splitProjection(note: RemoteNote, existing: RemoteTodo): ProjectionParts {
            val lines = note.content.lines()
            val headerMatch = lines.firstOrNull()?.let { HEADER_REGEX.matchEntire(it.trim()) }
            if (headerMatch == null) {
                return ProjectionParts(note.title, note.content, existing.done, existing.dueAt)
            }
            val done = headerMatch.groupValues[1] == "done"
            val dueAt = headerMatch.groupValues[2].takeIf { it.isNotEmpty() }?.toLongOrNull()
            val tail = lines.drop(1)
            val bodyLines = if (tail.firstOrNull()?.isEmpty() == true) tail.drop(1) else tail
            return ProjectionParts(note.title, bodyLines.joinToString("\n"), done, dueAt)
        }
    }
}
