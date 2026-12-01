package com.vayunmathur.everysync

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.everysync.auth.AccountConfig
import com.vayunmathur.everysync.auth.TokenStore
import com.vayunmathur.everysync.data.RemoteNote
import com.vayunmathur.everysync.data.RemotePassword
import com.vayunmathur.everysync.data.RemoteTodo
import com.vayunmathur.everysync.data.VaultMeta
import com.vayunmathur.everysync.data.VaultStore
import com.vayunmathur.everysync.data.readKey
import com.vayunmathur.everysync.data.sink.NoteSink
import com.vayunmathur.everysync.data.sink.PasswordSink
import com.vayunmathur.everysync.data.sink.TodoIpcSink
import com.vayunmathur.everysync.network.remote.RelaySync
import com.vayunmathur.everysync.provider.DataType
import com.vayunmathur.everysync.provider.E2eeProvider
import com.vayunmathur.everysync.provider.SyncDirection
import com.vayunmathur.everysync.sync.SnapshotKeyStore
import com.vayunmathur.everysync.sync.SnapshotStore
import com.vayunmathur.everysync.sync.adapters.NoteKind
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression: restoring a daily snapshot must not overwrite a newer local
 * edit (SnapshotStore documents restore as LWW merge input: "newer local
 * edits win ... nothing is force-overwritten"). Before the fix, restore
 * replayed the snapshot through the sink upserts unconditionally, so the
 * older snapshot row replaced the newer local row, and the following sync
 * then saw the restored row as the only local change and pushed the stale
 * version to the relay over the newer edit.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SnapshotRestoreNewerEditTest {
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

    private suspend fun makeVault(type: String, vaultId: String): VaultMeta {
        val key = RelaySync.newVaultKey()
        val meta = VaultMeta(
            vaultId = vaultId, dataType = type, title = "T-$type",
            keyB64 = Base64.encode(key), ownerDeviceId = RelaySync.deviceId,
            ownerKeyB64 = Base64.encode(RelaySync.publicBundle), isOwner = true,
        )
        VaultStore.upsert(ctx, meta)
        com.vayunmathur.everysync.provider.SyncState.set(ctx, ACCOUNT, "e2ee_vault_$type", vaultId)
        return VaultStore.get(ctx, vaultId)!!
    }

    @Test fun restoreDoesNotOverwriteNewerNoteEditOrPushStaleCopyToRelay() { runBlocking {
        assertTrue(RelaySync.init(ctx))
        val meta = makeVault("notes", "v-restore-newer-note")
        val vaultKey = meta.readKey()!!
        NoteSink.upsert(ctx, meta.vaultId, RemoteNote(uid = "rn1", title = "Old", content = "v1", updatedAt = 1_000))
        assertTrue(SnapshotStore.snapshotVault(ctx, meta.vaultId, "notes"))
        val snapshot = SnapshotStore.listForVault(ctx, meta.vaultId).single()

        // Newer local edit, already synced so the relay + baseline hold it.
        NoteSink.upsert(ctx, meta.vaultId, RemoteNote(uid = "rn1", title = "New", content = "v2", updatedAt = 2_000))
        val config = AccountConfig(ACCOUNT, "e2ee", setOf(DataType.NOTES))
        E2eeProvider().sync(ctx, config, SyncDirection.BOTH)
        val channel = RelaySync.recordChannel("notes", meta.vaultId)
        assertEquals(
            "New",
            RelaySync.pullRecords(channel, vaultKey, 0)!!.items
                .mapNotNull { NoteKind.fromJson(it) }.last { it.uid == "rn1" }.title,
        )

        // Restoring the older snapshot must leave the newer edit alone.
        assertEquals(0, SnapshotStore.restore(ctx, snapshot))
        assertEquals("New", NoteSink.listLocal(ctx, meta.vaultId).single { it.uid == "rn1" }.title)

        // And the post-restore reconcile must not push the stale copy over it.
        E2eeProvider().sync(ctx, config, SyncDirection.BOTH)
        assertEquals(
            "New",
            RelaySync.pullRecords(channel, vaultKey, 0)!!.items
                .mapNotNull { NoteKind.fromJson(it) }.last { it.uid == "rn1" }.title,
        )
        assertEquals("New", NoteSink.listLocal(ctx, meta.vaultId).single { it.uid == "rn1" }.title)
    } }

    @Test fun restoreDoesNotResurrectANewerLocalTombstone() { runBlocking {
        assertTrue(RelaySync.init(ctx))
        val meta = makeVault("notes", "v-restore-newer-tombstone")
        NoteSink.upsert(ctx, meta.vaultId, RemoteNote(uid = "rn2", title = "Gone", updatedAt = 1_000))
        assertTrue(SnapshotStore.snapshotVault(ctx, meta.vaultId, "notes"))
        val snapshot = SnapshotStore.listForVault(ctx, meta.vaultId).single()

        // Deleted locally after the snapshot, with a newer stamp.
        NoteSink.upsert(ctx, meta.vaultId, RemoteNote(uid = "rn2", title = "Gone", updatedAt = 2_000))
        NoteSink.delete(ctx, meta.vaultId, "rn2")
        assertTrue(NoteSink.listLocal(ctx, meta.vaultId).single { it.uid == "rn2" }.deleted)

        assertEquals(0, SnapshotStore.restore(ctx, snapshot))
        assertTrue(NoteSink.listLocal(ctx, meta.vaultId).single { it.uid == "rn2" }.deleted)
    } }

    @Test fun restoreDoesNotOverwriteNewerPasswordOrTodoEdits() { runBlocking {
        assertTrue(RelaySync.init(ctx))
        val pwMeta = makeVault("passwords", "v-restore-newer-pw")
        PasswordSink.upsert(ctx, pwMeta.vaultId, RemotePassword(uid = "rp1", name = "Mail", password = "old-pw", updatedAt = 1_000))
        assertTrue(SnapshotStore.snapshotVault(ctx, pwMeta.vaultId, "passwords"))
        val pwSnapshot = SnapshotStore.listForVault(ctx, pwMeta.vaultId).single()
        PasswordSink.upsert(ctx, pwMeta.vaultId, RemotePassword(uid = "rp1", name = "Mail", password = "new-pw", updatedAt = 2_000))
        assertEquals(0, SnapshotStore.restore(ctx, pwSnapshot))
        assertEquals("new-pw", PasswordSink.listLocal(ctx, pwMeta.vaultId).single { it.uid == "rp1" }.password)

        val todoMeta = makeVault("todos", "v-restore-newer-todo")
        TodoIpcSink.upsert(ctx, todoMeta.vaultId, RemoteTodo(uid = "rt1", title = "Old task", updatedAt = 1_000))
        assertTrue(SnapshotStore.snapshotVault(ctx, todoMeta.vaultId, "todos"))
        val todoSnapshot = SnapshotStore.listForVault(ctx, todoMeta.vaultId).single()
        TodoIpcSink.upsert(ctx, todoMeta.vaultId, RemoteTodo(uid = "rt1", title = "New task", updatedAt = 2_000))
        assertEquals(0, SnapshotStore.restore(ctx, todoSnapshot))
        assertEquals("New task", TodoIpcSink.listLocal(ctx, todoMeta.vaultId).single { it.uid == "rt1" }.title)
    } }

    private companion object { const val ACCOUNT = "restore-alice" }
}
