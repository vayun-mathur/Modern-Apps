package com.vayunmathur.everysync

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.everysync.auth.AccountConfig
import com.vayunmathur.everysync.auth.TokenStore
import com.vayunmathur.everysync.data.RemoteNote
import com.vayunmathur.everysync.data.VaultMeta
import com.vayunmathur.everysync.data.VaultStore
import com.vayunmathur.everysync.data.sink.NoteSink
import com.vayunmathur.everysync.data.sink.PasswordSink
import com.vayunmathur.everysync.data.sink.TodoIpcSink
import com.vayunmathur.everysync.network.remote.RelaySync
import com.vayunmathur.everysync.provider.DataType
import com.vayunmathur.everysync.provider.E2eeProvider
import com.vayunmathur.everysync.provider.SyncDirection
import com.vayunmathur.everysync.sync.NoteRelayStore
import com.vayunmathur.everysync.sync.SnapshotKeyStore
import com.vayunmathur.everysync.sync.TodoRelayStore
import com.vayunmathur.everysync.sync.adapters.NoteKind
import com.vayunmathur.everysync.sync.adapters.TodoKind
import com.vayunmathur.everysync.data.RemoteTodo
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Regression: relay envelopes written by a client that does not know our
 * sync ids carry a blank `uid`. [com.vayunmathur.everysync.sync.RelayMerge]
 * is designed to adopt them (assign/adopt an identity, pull, and re-append
 * identified), but the production [NoteRelayStore]/[TodoRelayStore]
 * `parseRemote` used to drop blank-uid envelopes before the merge ever saw
 * them, so such records were silently lost on every sync cycle.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BlankUidEnvelopeAdoptionTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val relay get() = RelaySuccessTest.sharedRelay

    @BeforeTest fun setUp() {
        relay.install()
        FakeIpcProvider.install(NoteSink.AUTHORITY, PasswordSink.AUTHORITY, TodoIpcSink.AUTHORITY)
        val softwareKey = SecretKeySpec(ByteArray(32) { (it * 7 + 1).toByte() }, "AES")
        com.vayunmathur.everysync.data.VaultKeyStore.secretKeyForTest = softwareKey
        SnapshotKeyStore.secretKeyForTest = softwareKey
        TokenStore.getInstance(ctx).secretKeyForTest = softwareKey
    }

    private suspend fun makeVault(type: String, vaultId: String): Pair<VaultMeta, ByteArray> {
        val key = RelaySync.newVaultKey()
        val meta = VaultMeta(
            vaultId = vaultId, dataType = type, title = "T-$type",
            keyB64 = Base64.encode(key), ownerDeviceId = RelaySync.deviceId,
            ownerKeyB64 = Base64.encode(RelaySync.publicBundle), isOwner = true,
        )
        VaultStore.upsert(ctx, meta)
        com.vayunmathur.everysync.provider.SyncState.set(ctx, ACCOUNT, "e2ee_vault_$type", vaultId)
        return VaultStore.get(ctx, vaultId)!! to key
    }

    @Test fun storeParseRemoteKeepsBlankUidForMergeAdoption() {
        val noteStore = NoteRelayStore(ctx, "v-blank-parse")
        val parsedNote = noteStore.parseRemote(NoteKind.toJson(RemoteNote(uid = "", title = "blank", updatedAt = 5L)))
        assertNotNull(parsedNote)
        assertEquals("", parsedNote.uid)
        val todoStore = TodoRelayStore(ctx, "v-blank-parse")
        val parsedTodo = todoStore.parseRemote(TodoKind.toJson(RemoteTodo(uid = "", title = "blank", updatedAt = 5L)))
        assertNotNull(parsedTodo)
        assertEquals("", parsedTodo.uid)
    }

    @Test fun blankUidNoteEnvelopeIsAdoptedPulledAndReappendedIdentified() { runBlocking {
        assertTrue(RelaySync.init(ctx))
        val (meta, key) = makeVault("notes", "v-blank-adopt")
        val channel = RelaySync.recordChannel("notes", meta.vaultId)
        // A client that does not know our sync ids appends a note with uid="".
        RelaySync.appendRecords(
            channel, key,
            listOf(NoteKind.toJson(RemoteNote(uid = "", title = "Legacy note", content = "body", updatedAt = 1_000))),
        )
        assertEquals(1, relay.channel(channel).size)
        E2eeProvider().sync(ctx, AccountConfig(ACCOUNT, "e2ee", setOf(DataType.NOTES)), SyncDirection.BOTH)
        // The record is pulled locally under a freshly assigned identity...
        val local = NoteSink.listLocal(ctx, meta.vaultId)
        assertEquals(1, local.size)
        assertEquals("Legacy note", local.single().title)
        assertTrue(local.single().uid.isNotBlank())
        // ...and re-appended to the relay identified with that same identity.
        val relayNotes = RelaySync.pullRecords(channel, key, 0)!!.items.mapNotNull { NoteKind.fromJson(it) }
        assertEquals(local.single().uid, relayNotes.last().uid)
        // A second cycle is a clean no-op: no duplicate is created.
        E2eeProvider().sync(ctx, AccountConfig(ACCOUNT, "e2ee", setOf(DataType.NOTES)), SyncDirection.BOTH)
        assertEquals(1, NoteSink.listLocal(ctx, meta.vaultId).size)
        assertEquals(2, relay.channel(channel).size)
    } }

    @Test fun blankEnvelopeAlreadyAdoptedInFoldIsNotReadopted() {
        // Cycle 2 fold: the original blank envelope beside its identified
        // re-append, with the adopted copy already local. It must not mint
        // another identity or duplicate the record.
        val adopted = RemoteTodo(uid = "adopted1", title = "Shop", createdAt = 7L, updatedAt = 100L)
        val blankOriginal = RemoteTodo(uid = "", title = "Shop", createdAt = 7L, updatedAt = 100L)
        val plan = com.vayunmathur.everysync.sync.RelayMerge.merge(
            TodoKind, listOf(adopted), listOf(blankOriginal, adopted), emptyMap(), 1000L,
        )
        assertTrue(plan.localUpserts.isEmpty())
        assertTrue(plan.remoteOut.isEmpty())
        assertEquals(1, plan.snapshots.size)
        assertEquals("adopted1", plan.snapshots.single().syncId)
    }

    private companion object { const val ACCOUNT = "blankuid-alice" }
}
