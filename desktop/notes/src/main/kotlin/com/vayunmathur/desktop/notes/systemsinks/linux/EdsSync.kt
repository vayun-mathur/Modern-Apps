package com.vayunmathur.desktop.notes.systemsinks.linux

import com.vayunmathur.desktop.notes.systemsinks.FileStoreIo
import com.vayunmathur.everysync.core.network.RelayTransport
import com.vayunmathur.everysync.core.network.appendRecords
import com.vayunmathur.everysync.core.network.pullRecords
import com.vayunmathur.everysync.core.network.recordChannel
import com.vayunmathur.everysync.core.provider.SyncDriver
import com.vayunmathur.everysync.core.sync.EntityKind
import com.vayunmathur.everysync.core.sync.LocalReadException
import com.vayunmathur.everysync.core.sync.RelayStore
import com.vayunmathur.everysync.core.sync.adapters.CalendarKind
import com.vayunmathur.everysync.core.sync.adapters.ContactKind
import com.vayunmathur.everysync.core.sync.adapters.TodoKind
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException

/**
 * Drives the calendar + contacts + EDS-todos channels through the shared
 * [SyncDriver] over the shared [RelayTransport] (JVM: `JvmRelayTransport`).
 *
 * Per-channel cycle (mirrors `E2eeProvider.driveMerge` and
 * `NoteSync.syncChannel`):
 *  1. Fold the FULL decrypted record log from 0 (tombstones included — full
 *     state, never a delta, so absence vs deletion stays decidable).
 *  2. A failed pull (null) or a partially-undecryptable log aborts the channel
 *     with zero writes — never merge a failure as empty.
 *  3. [SyncDriver.drive] merges against the sink's full local state +
 *     baseline, appends `remoteOut` BEFORE persisting locally, then applies
 *     the local half.
 *
 * Channels: `calendar:<vaultId>`, `contacts:<vaultId>`, `todos:<vaultId>`.
 */
class EdsSync(
    private val transport: RelayTransport,
    private val dataDir: File,
) {
    data class ChannelResult(val ok: Boolean, val localCount: Int)
    data class SyncResult(
        val calendar: ChannelResult,
        val contacts: ChannelResult,
        val todos: ChannelResult,
    )

    suspend fun syncOnce(vaultId: String, vaultKey: ByteArray): SyncResult {
        FileStoreIo.requireSafeId(vaultId, "vaultId")
        if (vaultKey.size != FileStoreIo.AES_KEY_BYTES) {
            return SyncResult(
                calendar = ChannelResult(false, 0),
                contacts = ChannelResult(false, 0),
                todos = ChannelResult(false, 0),
            )
        }
        val calendar = EdsCalendarSink(dataDir, vaultId)
        val contacts = EdsContactsSink(dataDir, vaultId)
        val todos = EdsTodoSink(dataDir, vaultId)
        val now = System.currentTimeMillis()
        val calendarOk = syncChannel(
            CalendarKind, calendar, recordChannel("calendar", vaultId), vaultKey, now,
        )
        val contactsOk = syncChannel(
            ContactKind, contacts, recordChannel("contacts", vaultId), vaultKey, now,
        )
        val todosOk = syncChannel(
            TodoKind, todos, TodoKind.channel(vaultId), vaultKey, now,
        )
        return SyncResult(
            calendar = ChannelResult(calendarOk, if (calendarOk) safeCount { calendar.listLocal().size } else 0),
            contacts = ChannelResult(contactsOk, if (contactsOk) safeCount { contacts.listLocal().size } else 0),
            todos = ChannelResult(todosOk, if (todosOk) safeCount { todos.listLocal().size } else 0),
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
            System.err.println("eds sync failed for ${kind.kind} (${e::class.simpleName})")
            false
        }
    }
}
