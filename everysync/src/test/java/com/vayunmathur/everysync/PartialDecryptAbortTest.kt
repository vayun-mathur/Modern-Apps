package com.vayunmathur.everysync

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.everysync.data.AccountConfig
import com.vayunmathur.everysync.data.TokenStore
import com.vayunmathur.everysync.data.RemoteNote
import com.vayunmathur.everysync.data.VaultMeta
import com.vayunmathur.everysync.data.VaultStore
import com.vayunmathur.everysync.data.sink.NoteSink
import com.vayunmathur.everysync.network.remote.RelayCursorStore
import com.vayunmathur.everysync.network.remote.RelaySync
import com.vayunmathur.everysync.provider.CH_UNDECRYPTABLE_LOG
import com.vayunmathur.everysync.provider.DataType
import com.vayunmathur.everysync.provider.E2eeProvider
import com.vayunmathur.everysync.provider.SyncDirection
import com.vayunmathur.everysync.provider.VaultSyncAbort
import com.vayunmathur.everysync.sync.NoteRelayStore
import com.vayunmathur.everysync.sync.RelayBlobStore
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Regression: a relay log that only PARTIALLY decrypts under the current
 * vault key (e.g. this device still holds the pre-rotation key while newer
 * envelopes ride the new epoch) is not provable full state. Merging the
 * decrypted subset let local rows win by default and re-appended them under
 * the wrong key — edits silently lost once the device reached the current
 * epoch, and new records never appeared. The cycle must abort instead.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PartialDecryptAbortTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val relay get() = RelaySuccessTest.sharedRelay

    @BeforeTest fun setUp() {
        relay.install()
        FakeIpcProvider.install(NoteSink.AUTHORITY)
        val softwareKey = SecretKeySpec(ByteArray(32) { (it * 7 + 1).toByte() }, "AES")
        com.vayunmathur.everysync.data.VaultKeyStore.secretKeyForTest = softwareKey
        TokenStore.getInstance(ctx).secretKeyForTest = softwareKey
    }

    private suspend fun makeVault(vaultId: String): Pair<VaultMeta, ByteArray> {
        val key = RelaySync.newVaultKey()
        val meta = VaultMeta(
            vaultId = vaultId, dataType = "notes", title = "T-notes",
            keyB64 = Base64.encode(key), ownerDeviceId = RelaySync.deviceId,
            ownerKeyB64 = Base64.encode(RelaySync.publicBundle), isOwner = true,
        )
        VaultStore.upsert(ctx, meta)
        com.vayunmathur.everysync.provider.SyncState.set(ctx, ACCOUNT, "e2ee_vault_notes", vaultId)
        return VaultStore.get(ctx, vaultId)!! to key
    }

    private fun config() = AccountConfig(ACCOUNT, "e2ee", setOf(DataType.NOTES))

    @Test fun partialDecryptAbortsNotesMerge() { runBlocking {
        assertTrue(RelaySync.init(ctx))
        val (meta, key) = makeVault("v-partial1")
        val provider = E2eeProvider()
        val channel = RelaySync.recordChannel("notes", meta.vaultId)
        // Baseline: one note synced cleanly under the current key.
        NoteSink.upsert(ctx, meta.vaultId, RemoteNote(uid = "n1", title = "Original", updatedAt = 1_000))
        provider.sync(ctx, config(), SyncDirection.BOTH)
        assertEquals(1, relay.channel(channel).size)
        val baselineHash = NoteRelayStore(ctx, meta.vaultId).loadBaseline()["n1"]?.contentHash
        assertNotNull(baselineHash)
        // The vault rotates (or a peer writes under the new epoch): a newer
        // edit of n1 and a new note n2 land under a key this device lacks.
        val newKey = RelaySync.newVaultKey()
        RelaySync.appendRecords(
            channel, newKey,
            listOf(
                NoteKind.toJson(RemoteNote(uid = "n1", title = "Edited remotely", updatedAt = 2_000)),
                NoteKind.toJson(RemoteNote(uid = "n2", title = "Remote only", updatedAt = 2_000)),
            ),
        )
        assertEquals(3, relay.channel(channel).size)
        // A local edit made before the next cycle must not be pushed under
        // the stale key, applied over, or marked clean against a partial fold.
        NoteSink.upsert(ctx, meta.vaultId, RemoteNote(uid = "n1", title = "Local edit", updatedAt = 3_000))
        val thrown = runCatching { provider.sync(ctx, config(), SyncDirection.BOTH) }.exceptionOrNull()
        val abort = thrown as? VaultSyncAbort
        assertNotNull(abort, "$thrown")
        assertEquals(CH_UNDECRYPTABLE_LOG, abort.code)
        // Zero relay appends, zero local writes, zero baseline mutations.
        assertEquals(3, relay.channel(channel).size)
        val local = NoteSink.listLocal(ctx, meta.vaultId)
        assertEquals("Local edit", local.single { it.uid == "n1" }.title)
        assertTrue(local.none { it.uid == "n2" })
        assertEquals(baselineHash, NoteRelayStore(ctx, meta.vaultId).loadBaseline()["n1"]?.contentHash)
    } }

    @Test fun blobPullHoldsCursorOnPartialDecrypt() { runBlocking {
        assertTrue(RelaySync.init(ctx))
        val vaultId = "v-blob-partial"
        val key = RelaySync.newVaultKey()
        val channel = RelayBlobStore.blobChannel(vaultId)
        assertNotNull(RelayBlobStore.push(vaultId, key, listOf("a.png" to "imgbytes".encodeToByteArray()), updatedAt = 1_000))
        // One envelope under a key this device does not hold yet.
        RelaySync.appendRecords(channel, RelaySync.newVaultKey(), listOf(RelayBlobStore.encode("b.png", byteArrayOf(1, 2), 2_000)))
        // Decryptable blobs still apply, but the cursor must not advance past
        // the undecryptable envelope or it would be skipped forever.
        val first = RelayBlobStore.pull(ctx, vaultId, key)
        assertEquals(listOf("a.png"), first.map { it.name })
        assertNotNull(RelayBlobStore.readLocal(ctx, vaultId, "a.png"))
        assertEquals(0, RelayCursorStore.get(ctx, "notes", vaultId, channel))
        // Re-pulling the held batch is a no-op locally and still holds.
        assertTrue(RelayBlobStore.pull(ctx, vaultId, key).isEmpty())
        assertEquals(0, RelayCursorStore.get(ctx, "notes", vaultId, channel))
    } }

    private companion object { const val ACCOUNT = "alice" }
}
