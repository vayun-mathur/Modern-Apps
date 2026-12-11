package com.vayunmathur.desktop.notes.systemsinks.linux

import com.vayunmathur.desktop.notes.systemsinks.JsonVaultStore
import com.vayunmathur.everysync.core.data.RemoteContact
import com.vayunmathur.everysync.core.platform.LocalChange
import com.vayunmathur.everysync.core.sinks.ContactsSystemSink
import com.vayunmathur.everysync.core.sync.LocalReadException
import com.vayunmathur.everysync.core.sync.RelaySnapshot
import com.vayunmathur.everysync.core.sync.RelayStore
import com.vayunmathur.everysync.core.sync.adapters.ContactKind
import java.io.File
import kotlinx.serialization.builtins.ListSerializer

/**
 * Linux `ContactsSystemSink` over Evolution Data Server (`libebook`): syncs
 * the `contacts:<vaultId>` relay channel into the user's EDS address book.
 *
 * **BACKEND: file mirror (EDS native path is a stub).** [EdsBridge.isAvailable]
 * is false wherever no `libebook-2.0` links (CI, Windows, bare containers), so
 * this sink persists the channel to `contacts-<vaultId>.json` under [dataDir]
 * with the EXACT EDS field mapping below. Swapping in the native client
 * changes storage, never semantics: the merge contract (tombstone-only delete,
 * pulled-`updatedAt` preserved verbatim, identity = relay uid) is identical on
 * both backends.
 *
 * EDS field mapping (what the native path MUST persist per row):
 * - Sync identity: `EContact` `UID` property = relay `uid` (created via
 *   `e_book_client_add_contact_sync`, which returns the server uid — the sink
 *   writes the relay uid in, matching Android `RawContacts.SOURCE_ID` usage).
 * - Stamp: `EContact` `REV` (revision timestamp) = relay `updatedAt` (ms) —
 *   preserved verbatim on relay→EDS writes; read back on EDS→merge reads.
 *   Mirrors Android `SYNC1`.
 * - Vault tag: `X-EVERYSYNC-VAULT: <vaultId>` extended vCard property on every
 *   contact this sink creates (mirrors Android `SYNC2`), so a shared address
 *   book holding several vaults stays partitionable.
 * - Body: the same vCard text `core.format.VCard.serialize` emits — N/FN/ORG/
 *   TEL/EMAIL/ADR/BDAY/NOTE with the shared `PhoneKind`/`EmailKind`/`PostalKind`
 *   ints riding `TYPE=` params (`CELL/WORK/HOME/FAX/VOICE`,
 *   `WORK/HOME/INTERNET`, `WORK/HOME/OTHER`). `ContactKind.canonical` strips
 *   uid/etag/href only for hashing — storage keeps the full row.
 * - Query: `e_book_client_get_contacts_sync` with sexp `"#t"` filtered to
 *   contacts carrying this vault's `X-EVERYSYNC-VAULT`.
 *
 * Soft-delete rule (provider `DELETED`-flag semantics): delete paths NEVER
 * hard-remove a live row. `delete()` flags the mirror row (and, natively,
 * would set the EDS-side deleted mark) so the tombstone survives in
 * [listLocal] until the merge proves both sides acknowledged it. Only
 * [RelayStore.deleteLocal] hard-removes, for merge-acknowledged ids only.
 * Absence without a tombstone is a missed read, never a delete (matches
 * `EntityKind.localDeletesAreAuthoritative = true` for contacts).
 */
class EdsContactsSink(
    dataDir: File,
    private val vaultId: String,
) : ContactsSystemSink, RelayStore<RemoteContact> {

    private val store = JsonVaultStore(
        dataDir = dataDir,
        vaultId = vaultId,
        storePrefix = "contacts",
        snapshotPrefix = "snapshots-contact",
        storeName = "EdsContactsSink",
        listSerializer = ListSerializer(RemoteContact.serializer()),
        keyOf = { it.uid },
        isValid = { it.uid.isNotBlank() },
    )

    /** True on a Linux host with a linkable `libebook-2.0` (see [EdsBridge]). */
    val nativeAvailable: Boolean get() = EdsBridge.isAvailable()

    /**
     * Full local state, tombstones included. A failed read throws
     * [LocalReadException] (never an empty list): merging a failure as empty
     * would delete every baseline-present relay record.
     */
    override suspend fun listLocal(vaultId: String): List<RemoteContact> {
        store.checkVault(vaultId)
        return store.listAll()
    }

    override val listLocalOk: Boolean get() = store.lastReadOk

    /** Rows with `updatedAt` past [since], tombstones included. */
    override suspend fun localChanges(vaultId: String, since: Long): List<LocalChange<RemoteContact>> {
        store.checkVault(vaultId)
        return store.listAll().filter { it.updatedAt > since }.map {
            LocalChange(it.uid, it.updatedAt, it.deleted, it)
        }
    }

    /**
     * Idempotent upsert keyed on the relay sync identity, preserving the
     * pulled `updatedAt`. `deleted = true` flags the row instead of removing it.
     */
    override suspend fun upsert(vaultId: String, item: RemoteContact) {
        store.checkVault(vaultId)
        store.upsertOne(item)
    }

    /**
     * Soft-delete: flags the row (EDS-side: contact deleted mark). Pulled
     * tombstones arrive via [upsert] as `deleted = true` envelopes, never as
     * raw deletes.
     */
    override suspend fun delete(vaultId: String, syncId: String) {
        store.checkVault(vaultId)
        store.mutateIfPresent(syncId) { existing ->
            ContactKind.withUpdatedAt(
                ContactKind.withDeleted(existing, true),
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

    override suspend fun listLocal(): List<RemoteContact> = listLocal(vaultId)

    override suspend fun upsertLocal(items: List<RemoteContact>) = store.upsertBatch(items)

    /**
     * Merge-confirmed removals only: every id here is baseline-proved
     * acknowledged on both sides.
     */
    override suspend fun deleteLocal(items: List<RemoteContact>) = store.deleteByKeys(items.map { it.uid })

    override suspend fun loadBaseline(): Map<String, RelaySnapshot> = store.loadBaseline()

    override suspend fun saveSnapshots(snapshots: List<RelaySnapshot>) = store.saveSnapshots(snapshots)

    override suspend fun removeSnapshots(syncIds: List<String>) = store.removeSnapshots(syncIds)

    override fun parseRemote(json: String): RemoteContact? =
        ContactKind.fromJson(json)?.takeIf { it.uid.isNotBlank() }

    override fun serializeForRemote(entity: RemoteContact): String = ContactKind.toJson(entity)
}
