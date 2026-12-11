package com.vayunmathur.desktop.notes.systemsinks.windows

import com.vayunmathur.desktop.notes.systemsinks.JsonVaultStore
import com.vayunmathur.everysync.core.data.RemoteContact
import com.vayunmathur.everysync.core.data.RemoteEvent
import com.vayunmathur.everysync.core.platform.LocalChange
import com.vayunmathur.everysync.core.sinks.CalendarSystemSink
import com.vayunmathur.everysync.core.sinks.ContactsSystemSink
import com.vayunmathur.everysync.core.sync.LocalReadException
import com.vayunmathur.everysync.core.sync.RelaySnapshot
import com.vayunmathur.everysync.core.sync.RelayStore
import com.vayunmathur.everysync.core.sync.adapters.CalendarKind
import com.vayunmathur.everysync.core.sync.adapters.ContactKind
import java.io.File
import kotlinx.serialization.builtins.ListSerializer

/**
 * Windows v1 system bridges — READ-ONLY.
 *
 * On Windows there is no writable sync-provider surface available to this
 * JVM shell (`AppointmentStore` / `ContactStore` expose no sync-adapter
 * contract like Android's `CALLER_IS_SYNCADAPTER` + `DIRTY`/`DELETED`, so
 * relay writes could never be told apart from user edits). These bridges
 * therefore MIRROR the relay channels into local read models only:
 *
 * - `WindowsCalendarMirror : CalendarSystemSink` mirrors `calendar:<vaultId>`.
 * - `WindowsContactsMirror : ContactsSystemSink` mirrors `contacts:<vaultId>`.
 *
 * Read-only discipline:
 * - [RelayStore.upsertLocal] and [RelayStore.deleteLocal] apply the merge's
 *   relay→local half.
 * - Direct [upsert]/[delete] (local-originated edits) are no-ops.
 * - [localChanges] always returns empty.
 * - [purge] drops rows + snapshots for vault teardown.
 *
 * Todos are NOT mirrored here: Windows renders the SAME `todos:<vaultId>`
 * channel inside the Notes UI via `TodoView.todosAsNotes`.
 */
class WindowsCalendarMirror(
    dataDir: File,
    private val vaultId: String,
) : CalendarSystemSink, RelayStore<RemoteEvent> {

    private val store = JsonVaultStore(
        dataDir = dataDir,
        vaultId = vaultId,
        storePrefix = "win-calendar",
        snapshotPrefix = "snapshots-win-calendar",
        storeName = "WindowsCalendarMirror",
        listSerializer = ListSerializer(RemoteEvent.serializer()),
        keyOf = { CalendarKind.syncId(it) },
        isValid = { it.uid.isNotBlank() },
    )

    /**
     * Mirror of the folded relay state, tombstones included. Failed reads
     * throw [LocalReadException], never an empty list.
     */
    override suspend fun listLocal(vaultId: String): List<RemoteEvent> {
        store.checkVault(vaultId)
        return store.listAll()
    }

    override val listLocalOk: Boolean get() = store.lastReadOk

    /** Always empty (read-only v1): no local edit source exists. */
    override suspend fun localChanges(vaultId: String, since: Long): List<LocalChange<RemoteEvent>> {
        store.checkVault(vaultId)
        return emptyList()
    }

    /** No-op (read-only v1): merge-driven relay→local writes arrive via [upsertLocal]. */
    override suspend fun upsert(vaultId: String, item: RemoteEvent) {
        store.checkVault(vaultId)
    }

    /** No-op (read-only v1): merge-acknowledged cleanup arrives via [deleteLocal]. */
    override suspend fun delete(vaultId: String, syncId: String) {
        store.checkVault(vaultId)
    }

    /** Vault teardown: drops every row *and* its snapshots. */
    override suspend fun purge(vaultId: String) {
        store.checkVault(vaultId)
        store.purge()
    }

    // --- RelayStore (merge-driver surface: relay→local half applies) ---

    override suspend fun listLocal(): List<RemoteEvent> = listLocal(vaultId)

    override suspend fun upsertLocal(items: List<RemoteEvent>) = store.upsertBatch(items)

    override suspend fun deleteLocal(items: List<RemoteEvent>) =
        store.deleteByKeys(items.map { CalendarKind.syncId(it) })

    override suspend fun loadBaseline(): Map<String, RelaySnapshot> = store.loadBaseline()

    override suspend fun saveSnapshots(snapshots: List<RelaySnapshot>) = store.saveSnapshots(snapshots)

    override suspend fun removeSnapshots(syncIds: List<String>) = store.removeSnapshots(syncIds)

    override fun parseRemote(json: String): RemoteEvent? =
        CalendarKind.fromJson(json)?.takeIf { it.uid.isNotBlank() }

    override fun serializeForRemote(entity: RemoteEvent): String = CalendarKind.toJson(entity)
}

/**
 * Windows v1 contacts mirror — READ-ONLY. Same discipline as
 * [WindowsCalendarMirror]: [localChanges] is always empty, direct
 * [upsert]/[delete] are no-ops, while the merge's relay→local half
 * ([upsertLocal]/[deleteLocal]) and vault teardown ([purge]) apply.
 */
class WindowsContactsMirror(
    dataDir: File,
    private val vaultId: String,
) : ContactsSystemSink, RelayStore<RemoteContact> {

    private val store = JsonVaultStore(
        dataDir = dataDir,
        vaultId = vaultId,
        storePrefix = "win-contacts",
        snapshotPrefix = "snapshots-win-contact",
        storeName = "WindowsContactsMirror",
        listSerializer = ListSerializer(RemoteContact.serializer()),
        keyOf = { it.uid },
        isValid = { it.uid.isNotBlank() },
    )

    /**
     * Mirror of the folded relay state, tombstones included. Failed reads
     * throw [LocalReadException], never an empty list.
     */
    override suspend fun listLocal(vaultId: String): List<RemoteContact> {
        store.checkVault(vaultId)
        return store.listAll()
    }

    override val listLocalOk: Boolean get() = store.lastReadOk

    /** Always empty (read-only v1): no local edit source exists. */
    override suspend fun localChanges(vaultId: String, since: Long): List<LocalChange<RemoteContact>> {
        store.checkVault(vaultId)
        return emptyList()
    }

    /** No-op (read-only v1): see [WindowsCalendarMirror.upsert]. */
    override suspend fun upsert(vaultId: String, item: RemoteContact) {
        store.checkVault(vaultId)
    }

    /** No-op (read-only v1): see [WindowsCalendarMirror.delete]. */
    override suspend fun delete(vaultId: String, syncId: String) {
        store.checkVault(vaultId)
    }

    /** Vault teardown: drops every row *and* its snapshots. */
    override suspend fun purge(vaultId: String) {
        store.checkVault(vaultId)
        store.purge()
    }

    // --- RelayStore (merge-driver surface: relay→local half applies) ---

    override suspend fun listLocal(): List<RemoteContact> = listLocal(vaultId)

    override suspend fun upsertLocal(items: List<RemoteContact>) = store.upsertBatch(items)

    override suspend fun deleteLocal(items: List<RemoteContact>) = store.deleteByKeys(items.map { it.uid })

    override suspend fun loadBaseline(): Map<String, RelaySnapshot> = store.loadBaseline()

    override suspend fun saveSnapshots(snapshots: List<RelaySnapshot>) = store.saveSnapshots(snapshots)

    override suspend fun removeSnapshots(syncIds: List<String>) = store.removeSnapshots(syncIds)

    override fun parseRemote(json: String): RemoteContact? =
        ContactKind.fromJson(json)?.takeIf { it.uid.isNotBlank() }

    override fun serializeForRemote(entity: RemoteContact): String = ContactKind.toJson(entity)
}
