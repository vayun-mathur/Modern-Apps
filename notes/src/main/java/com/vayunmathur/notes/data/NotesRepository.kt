package com.vayunmathur.notes.data

import android.content.Context
import com.vayunmathur.library.room.RoomRepository
import com.vayunmathur.notes.domain.withTagRenamed
import com.vayunmathur.notes.domain.withoutTag
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Repository over NoteDatabase for notes and sync snapshots. */
class NotesRepository private constructor(
    context: Context,
) : RoomRepository<NoteDatabase>(context, NoteDatabase::class, DB_NAME) {
    private val dao get() = db.noteDao()
    private val snapshotDao get() = db.syncSnapshotDao()
    private val writeMutex = Mutex()

    val notes: Flow<List<Note>> get() = dao.getAllFlow()
    val journalDates: Flow<Set<String>> get() = dao.getJournalDatesFlow().map { it.toSet() }

    fun noteByIdFlow(id: Long): Flow<Note?> = dao.getByIdFlow(id)

    fun journalNoteByDateFlow(journalDate: String): Flow<Note?> = dao.getByJournalDateFlow(journalDate)

    suspend fun getAll(): List<Note> = dao.getAll()

    suspend fun getAllIncludingDeleted(): List<Note> = dao.getAllIncludingDeleted()

    suspend fun getBySyncId(syncId: String): Note? = dao.getBySyncId(syncId)

    suspend fun getUpdatedSince(since: Long): List<Note> = dao.getUpdatedSince(since)

    /**
     * Local write: bumps updatedAt so the change is picked up by sync.
     * Serialized via [writeMutex] and rebound onto any existing row carrying
     * the same [Note.syncId] or [Note.journalDate] when [Note.id] is 0, so
     * concurrent saves of a new note or re-created journal day never insert
     * duplicates or violate the unique journalDate index.
     */
    suspend fun upsert(value: Note): Long =
        writeMutex.withLock {
            val bound = dao.bindExistingId(value)
            val insertedId = dao.upsert(bound)
            if (insertedId > 0L) insertedId else bound.id
        }

    /**
     * Writes [value] verbatim (preserving its timestamp). Only relay/wear sync
     * uses this; serialized via [writeMutex] and rebound onto any existing row
     * carrying the same [Note.syncId] or [Note.journalDate] when [Note.id] is 0
     * so concurrent pulls never insert duplicate rows.
     */
    suspend fun upsertRaw(value: Note): Long =
        writeMutex.withLock {
            val bound = dao.bindExistingId(value)
            val insertedId = dao.upsertRaw(bound)
            if (insertedId > 0L) insertedId else bound.id
        }

    suspend fun upsertAllRaw(values: List<Note>) = writeMutex.withLock { dao.upsertAllRaw(values) }

    /** Local delete: tombstones instead of hard-deleting so the relay sync can propagate it. */
    suspend fun delete(value: Note): Int =
        writeMutex.withLock {
            val bound =
                if (value.id == 0L && value.syncId.isNotBlank()) {
                    dao.getBySyncId(value.syncId)?.let { value.copy(id = it.id) } ?: return@withLock 0
                } else {
                    value
                }
            dao.upsert(bound.copy(deleted = true))
            1
        }

    suspend fun tombstoneBySyncId(syncId: String): Int =
        writeMutex.withLock {
            val existing = dao.getBySyncId(syncId) ?: return@withLock 0
            if (!existing.deleted) dao.upsert(existing.copy(deleted = true))
            1
        }

    suspend fun deleteBySyncId(syncId: String): Int = writeMutex.withLock { dao.deleteBySyncId(syncId) }

    suspend fun upsertAll(values: List<Note>) = writeMutex.withLock { dao.upsertAll(values) }

    /**
     * Renames tag [from] to [to] on every live note (case-insensitive match). A
     * note that already carries [to] merges the two. Returns how many notes
     * changed. Local writes, so updatedAt is bumped and the change syncs.
     */
    suspend fun renameTag(
        from: String,
        to: String,
    ): Int = writeMutex.withLock { dao.rewriteLiveTags { withTagRenamed(it, from, to) } }

    /** Removes [tag] from every live note. Notes themselves are never deleted. */
    suspend fun deleteTag(tag: String): Int = writeMutex.withLock { dao.rewriteLiveTags { withoutTag(it, tag) } }

    /** Removes every note (including tombstones). Used when a relay vault is purged. */
    suspend fun purge() = dao.deleteAll()

    /**
     * Garbage-collects deleted-note tombstones older than
     * [TOMBSTONE_RETENTION_MS], plus their sync-baseline snapshots. Returns
     * how many tombstone rows were purged.
     *
     * Why 90 days is a safe horizon: the tombstone row is only the
     * *pre-push* proof of a delete. The sync driver (everysync's
     * `driveMerge`) pulls the FULL relay log from 0 on every cycle and
     * folds it latest-wins per syncId, so a fresh peer — and a peer
     * returning after a long offline stretch — re-fetches the
     * `deleted=true` envelope from the append-only relay no matter what
     * this table holds. Periodic sync runs at least every 15 minutes, so
     * 90 days leaves thousands of cycles for the deleting device to get
     * one successful push in; after that push the local row is redundant.
     * The accepted residual risk is a device that deletes while offline
     * and then gets no successful sync for over 90 days: its unpushed
     * tombstone can be purged here and the still-live relay copy pulled
     * back. [Note.updatedAt] is a hybrid stamp, so a row carrying a
     * future-skewed stamp is kept longer — the safe direction.
     *
     * Runs opportunistically at app start (see MainActivity), matching
     * this app's existing start-up migration scheduling; notes has no
     * sync worker of its own (sync lives in the everysync app, which
     * reaches this store through the relay ContentProvider).
     */
    suspend fun purgeExpiredTombstones(nowMs: Long = System.currentTimeMillis()): Int {
        val cutoff = tombstoneCutoff(nowMs)
        snapshotDao.deleteForTombstonesOlderThan(cutoff)
        return dao.purgeTombstonesOlderThan(cutoff)
    }

    /**
     * True when any note other than [excludingNoteId] still references the
     * image file [fileName]. Image files are content-addressed, so identical
     * images in different notes (or twice in one note) share one file: that
     * file must not be deleted while another reference remains. Tombstones
     * count as references — a deleted note can be resurrected by sync, and
     * losing its image file would lose the image with it.
     */
    suspend fun isImageReferenced(
        fileName: String,
        excludingNoteId: Long,
    ): Boolean =
        dao.getAllIncludingDeleted().any { note ->
            note.id != excludingNoteId &&
                note.body().blocks.any {
                    it is NoteBlock.Image && it.fileName == fileName
                }
        }

    suspend fun getAllSnapshots(): List<SyncSnapshot> = snapshotDao.getAll()

    suspend fun upsertSnapshot(snapshot: SyncSnapshot) = snapshotDao.upsert(snapshot)

    suspend fun deleteSnapshotBySyncId(syncId: String) = snapshotDao.deleteBySyncId(syncId)

    suspend fun deleteAllSnapshots() = snapshotDao.deleteAll()

    /**
     * Rewrites image block references after [com.vayunmathur.notes.platform.NoteImageStore.migrateToContentAddressed].
     * Uses raw writes so the renames don't bump updatedAt (a file rename is not a content edit).
     */
    suspend fun migrateImageReferences(renames: Map<String, String>) =
        writeMutex.withLock {
            if (renames.isEmpty()) return@withLock
            val updated =
                dao.getAllIncludingDeleted().mapNotNull { note ->
                    val body = note.body()
                    var changed = false
                    val blocks =
                        body.blocks.map { block ->
                            val replacement = (block as? NoteBlock.Image)?.let { renames[it.fileName] }
                            if (replacement != null) {
                                changed = true
                                block.copy(fileName = replacement)
                            } else {
                                block
                            }
                        }
                    if (changed) note.withBody(NoteBody(blocks)) else null
                }
            if (updated.isNotEmpty()) dao.upsertAllRaw(updated)
        }

    /**
     * One-time migration: reads notes from the legacy "passwords-db" file,
     * persists them into the primary database (remapping primary keys to 0 so
     * migration only appends), and deletes the legacy database file only after
     * the primary upsert succeeds — never before.
     */
    suspend fun migrateLegacyNotes(): Int {
        if (!appContext.getDatabasePath(LEGACY_DB_NAME).exists()) return 0
        val legacy = openAuxiliary(LEGACY_DB_NAME)
        val notes =
            try {
                legacy.noteDao().getAll()
            } finally {
                legacy.close()
            }
        if (notes.isNotEmpty()) {
            upsertAll(notes.map { it.copy(id = 0) })
        }
        appContext.deleteDatabase(LEGACY_DB_NAME)
        return notes.size
    }

    /**
     * One-time migration: reads notes from the legacy "passwords-db" file (the
     * app's former database name), then deletes it. Uses an uncached auxiliary
     * open so it is independent of the primary DB's lifecycle/order.
     */
    suspend fun readAndClearLegacyNotes(): List<Note> {
        if (!appContext.getDatabasePath(LEGACY_DB_NAME).exists()) return emptyList()
        val legacy = openAuxiliary(LEGACY_DB_NAME)
        // Delete only after a successful read: deleting in a finally would
        // destroy the only copy if getAll() throws (corrupt/encrypted legacy
        // file), and the caller upserts after this returns, so a failed read
        // must leave the file in place for a later retry.
        val notes =
            try {
                legacy.noteDao().getAll()
            } finally {
                legacy.close()
            }
        appContext.deleteDatabase(LEGACY_DB_NAME)
        return notes
    }

    /** Process-wide singleton access to NotesRepository. */
    companion object {
        private const val LEGACY_DB_NAME = "passwords-db"

        /** How long a deleted-note tombstone is kept before GC (see [purgeExpiredTombstones]). */
        const val TOMBSTONE_RETENTION_MS: Long = 90L * 24 * 60 * 60 * 1000

        /** Tombstones with a stamp strictly before this instant are expired at [nowMs]. */
        fun tombstoneCutoff(nowMs: Long): Long = nowMs - TOMBSTONE_RETENTION_MS

        @Volatile private var instance: NotesRepository? = null

        fun get(context: Context): NotesRepository =
            instance ?: synchronized(this) {
                instance ?: NotesRepository(context).also { instance = it }
            }
    }
}

private suspend fun NoteDao.bindExistingId(value: Note): Note {
    if (value.id != 0L) return value
    if (value.syncId.isNotBlank()) {
        getBySyncId(value.syncId)?.let { return value.copy(id = it.id) }
    }
    val date = value.journalDate
    if (date != null) {
        getByJournalDateIncludingDeleted(date)?.let { return value.copy(id = it.id) }
    }
    return value
}

private suspend fun NoteDao.rewriteLiveTags(transform: (List<String>) -> List<String>): Int {
    val changed =
        getAllLive().mapNotNull { note ->
            val tags = transform(note.tags)
            if (tags != note.tags) note.copy(tags = tags) else null
        }
    // One batch upsert (a single Room transaction) for every changed note.
    if (changed.isNotEmpty()) upsertAll(changed)
    return changed.size
}
