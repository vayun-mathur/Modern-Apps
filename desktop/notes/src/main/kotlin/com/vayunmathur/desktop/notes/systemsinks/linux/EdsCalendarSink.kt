package com.vayunmathur.desktop.notes.systemsinks.linux

import com.vayunmathur.desktop.notes.systemsinks.JsonVaultStore
import com.vayunmathur.everysync.core.data.RemoteEvent
import com.vayunmathur.everysync.core.platform.LocalChange
import com.vayunmathur.everysync.core.sinks.CalendarSystemSink
import com.vayunmathur.everysync.core.sync.LocalReadException
import com.vayunmathur.everysync.core.sync.RelaySnapshot
import com.vayunmathur.everysync.core.sync.RelayStore
import com.vayunmathur.everysync.core.sync.adapters.CalendarKind
import java.io.File
import kotlinx.serialization.builtins.ListSerializer

/**
 * Linux `CalendarSystemSink` over Evolution Data Server (`libecal`): syncs
 * the `calendar:<vaultId>` relay channel into the user's EDS calendar.
 *
 * **BACKEND: file mirror (EDS native path is a stub).** [EdsBridge.isAvailable]
 * is false wherever no `libecal-2.0` links (CI, Windows, bare containers), so
 * this sink persists the channel to `calendar-<vaultId>.json` under [dataDir]
 * with the EXACT EDS field mapping below. Swapping in the native client
 * changes storage, never semantics: the merge contract (tombstone-only delete,
 * pulled-`updatedAt` preserved verbatim, identity = UID + RECURRENCE-ID) is
 * identical on both backends.
 *
 * EDS field mapping (what the native path MUST persist per row):
 * - Sync identity: `ECalComponent` `UID` + `RECURRENCE-ID` override pair —
 *   the same pair `CalendarKind.syncId` joins with `\u0000`. Masters carry no
 *   RECURRENCE-ID; overridden instances carry the overridden occurrence's id.
 * - Stamp: `ECalComponent` `LAST-MODIFIED` (relay `updatedAt`, ms) —
 *   preserved verbatim on relay→EDS writes; read back on EDS→merge reads.
 * - Vault tag: `X-EVERYSYNC-VAULT: <vaultId>` extended property on every
 *   component this sink creates, so a shared EDS calendar holding several
 *   vaults stays partitionable (mirrors Android `SYNC_DATA2`).
 * - Body: the same iCalendar text `core.format.ICalendar.serialize` emits —
 *   SUMMARY/DESCRIPTION/LOCATION/DTSTART/DTEND (+ VALUE=DATE for all-day) and
 *   RRULE carried verbatim; recurring masters keep duration-instead-of-end per
 *   the shared serializer. `CalendarKind.canonical` strips UID/RECURRENCE-ID
 *   only for hashing — storage keeps both.
 * - Query: `e_cal_client_get_object_list_sync` with sexp `"#t"` filtered to
 *   components carrying this vault's `X-EVERYSYNC-VAULT`.
 *
 * Soft-delete rule (provider `DELETED`-flag semantics): delete paths NEVER
 * hard-remove a live row. `delete()` flags the mirror row (and, natively,
 * would set the EDS-side deleted mark on the component) so the tombstone
 * survives in [listLocal] until the merge proves both sides acknowledged it.
 * Only [RelayStore.deleteLocal] hard-removes, for merge-acknowledged ids only.
 * Absence without a tombstone is a missed read, never a delete (matches
 * `EntityKind.localDeletesAreAuthoritative = true` for calendar).
 */
class EdsCalendarSink(
    dataDir: File,
    private val vaultId: String,
) : CalendarSystemSink, RelayStore<RemoteEvent> {

    private val store = JsonVaultStore(
        dataDir = dataDir,
        vaultId = vaultId,
        storePrefix = "calendar",
        snapshotPrefix = "snapshots-calendar",
        storeName = "EdsCalendarSink",
        listSerializer = ListSerializer(RemoteEvent.serializer()),
        keyOf = { CalendarKind.syncId(it) },
        isValid = { it.uid.isNotBlank() },
    )

    /** True on a Linux host with a linkable `libecal-2.0` (see [EdsBridge]). */
    val nativeAvailable: Boolean get() = EdsBridge.isAvailable()

    /**
     * Full local state, tombstones included. A failed read throws
     * [LocalReadException] (never an empty list): merging a failure as empty
     * would delete every baseline-present relay record.
     */
    override suspend fun listLocal(vaultId: String): List<RemoteEvent> {
        store.checkVault(vaultId)
        return store.listAll()
    }

    override val listLocalOk: Boolean get() = store.lastReadOk

    /** Rows with `updatedAt` past [since], tombstones included. */
    override suspend fun localChanges(vaultId: String, since: Long): List<LocalChange<RemoteEvent>> {
        store.checkVault(vaultId)
        return store.listAll().filter { it.updatedAt > since }.map {
            LocalChange(CalendarKind.syncId(it), it.updatedAt, it.deleted, it)
        }
    }

    /**
     * Idempotent upsert keyed on UID + RECURRENCE-ID ([CalendarKind.syncId]),
     * preserving the pulled `updatedAt`. `deleted = true` flags the row
     * instead of removing it.
     */
    override suspend fun upsert(vaultId: String, item: RemoteEvent) {
        store.checkVault(vaultId)
        store.upsertOne(item)
    }

    /**
     * Soft-delete: flags the row (EDS-side: component deleted mark). Pulled
     * tombstones arrive via [upsert] as `deleted = true` envelopes, never as
     * raw deletes.
     */
    override suspend fun delete(vaultId: String, syncId: String) {
        store.checkVault(vaultId)
        store.mutateIfPresent(syncId) { existing ->
            CalendarKind.withUpdatedAt(
                CalendarKind.withDeleted(existing, true),
                maxOf(existing.updatedAt, System.currentTimeMillis()),
            )
        }
    }

    /** Drops every row *and* its snapshots for this vault. */
    override suspend fun purge(vaultId: String) {
        store.checkVault(vaultId)
        store.purge()
    }

    // --- RelayStore (merge-driver surface) ---

    override suspend fun listLocal(): List<RemoteEvent> = listLocal(vaultId)

    override suspend fun upsertLocal(items: List<RemoteEvent>) = store.upsertBatch(items)

    /**
     * Merge-confirmed removals only: every id here is baseline-proved
     * acknowledged on both sides.
     */
    override suspend fun deleteLocal(items: List<RemoteEvent>) =
        store.deleteByKeys(items.map { CalendarKind.syncId(it) })

    override suspend fun loadBaseline(): Map<String, RelaySnapshot> = store.loadBaseline()

    override suspend fun saveSnapshots(snapshots: List<RelaySnapshot>) = store.saveSnapshots(snapshots)

    override suspend fun removeSnapshots(syncIds: List<String>) = store.removeSnapshots(syncIds)

    override fun parseRemote(json: String): RemoteEvent? =
        CalendarKind.fromJson(json)?.takeIf { it.uid.isNotBlank() }

    override fun serializeForRemote(entity: RemoteEvent): String = CalendarKind.toJson(entity)
}
