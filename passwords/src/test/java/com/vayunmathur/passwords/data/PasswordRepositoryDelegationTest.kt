package com.vayunmathur.passwords.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [PasswordRepository] persistence delegation over Robolectric's framework
 * SQLite driver, plus [SnapshotStore] CRUD against an in-memory [SyncSnapshotDao].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PasswordRepositoryDelegationTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        FakeAndroidKeyStore.install()
        VaultSession.resetForTest()
        VaultSession.unlockFromPassphrase("test-passphrase")
    }

    @After fun tearDown() {
        VaultSession.resetForTest()
    }

    private fun repo() = PasswordRepository.get(ctx)

    @Test fun passwordReadsAndWritesDelegateToDao() = runBlocking {
        val repo = repo()
        repo.deleteAllPasswords()
        val password = Password(id = 1, name = "A", syncId = "s-1", updatedAt = 100L)
        repo.upsertPasswordRaw(password)
        assertEquals("A", repo.getPasswordById(1)?.name)
        assertEquals("A", repo.getPasswordBySyncId("s-1")?.name)
        assertTrue(repo.getPasswordsUpdatedSince(0).any { it.syncId == "s-1" })
        assertTrue(repo.getAllPasswords().any { it.syncId == "s-1" })
        repo.upsertPassword(password.copy(name = "B"))
        assertEquals("B", repo.getPasswordBySyncId("s-1")?.name)
        repo.deletePassword(repo.getPasswordBySyncId("s-1")!!)
        assertNull(repo.getPasswordBySyncId("s-1"))
        repo.upsertPasswordRaw(password)
        repo.deletePasswordBySyncId("s-1")
        assertNull(repo.getPasswordBySyncId("s-1"))
        repo.deleteAllPasswords()
        assertTrue(repo.getAllPasswords().isEmpty())
    }

    @Test fun passkeyReadsAndWritesDelegateToDao() = runBlocking {
        val repo = repo()
        repo.deleteAllPasskeys()
        val passkey = Passkey(id = 2, rpId = "example.com", credentialId = "cred", syncId = "pk-1", updatedAt = 100L)
        repo.upsertPasskeyRaw(passkey)
        assertEquals("pk-1", repo.getPasskeyBySyncId("pk-1")?.syncId)
        assertTrue(repo.getPasskeysUpdatedSince(0).any { it.syncId == "pk-1" })
        assertTrue(repo.getPasskeysByRpId("example.com").any { it.syncId == "pk-1" })
        assertEquals("pk-1", repo.getPasskeyByCredentialId("cred")?.syncId)
        assertTrue(repo.getAllPasskeys().any { it.syncId == "pk-1" })
        repo.upsertPasskey(passkey.copy(rpName = "Example"))
        repo.deletePasskey(repo.getPasskeyBySyncId("pk-1")!!)
        assertNull(repo.getPasskeyBySyncId("pk-1"))
        repo.upsertPasskeyRaw(passkey)
        repo.deletePasskeyBySyncId("pk-1")
        assertNull(repo.getPasskeyBySyncId("pk-1"))
        repo.deleteAllPasskeys()
        assertTrue(repo.getAllPasskeys().isEmpty())
    }

    @Test fun transactionDelegatesToDatabase() = runBlocking {
        assertEquals("inside", repo().withTransaction { "inside" })
    }

    // ---- SnapshotStore against an in-memory DAO (real behaviour) ----

    private class FakeSnapshotDao : SyncSnapshotDao {
        val store = linkedMapOf<String, SyncSnapshot>()

        override suspend fun getAll(): List<SyncSnapshot> = store.values.toList()

        override suspend fun upsert(snapshot: SyncSnapshot) {
            store[snapshot.syncId] = snapshot
        }

        override suspend fun deleteBySyncId(syncId: String) {
            store.remove(syncId)
        }

        override suspend fun deleteByKind(kind: String) {
            store.values.removeAll { it.kind == kind }
        }

        override suspend fun deleteAll() = store.clear()
    }

    @Test fun snapshotStoreCrudAndKindDeletes() =
        runBlocking {
            val dao = FakeSnapshotDao()
            val store = SnapshotStore(dao)
            assertTrue(store.getAll().isEmpty())

            store.upsert(SyncSnapshot("a", SyncSnapshot.KIND_PASSWORD, "h1", 1, 2, 3))
            store.upsert(SyncSnapshot("b", SyncSnapshot.KIND_PASSKEY, "h2", 4, 5, 6))
            store.upsert(SyncSnapshot("c", SyncSnapshot.KIND_PASSWORD, "h3", 7, 8, 9))
            assertEquals(listOf("a", "b", "c"), store.getAll().map { it.syncId })

            // Upsert replaces by primary key.
            store.upsert(SyncSnapshot("a", SyncSnapshot.KIND_PASSWORD, "h1b", 10, 2, 3))
            assertEquals("h1b", store.getAll().first { it.syncId == "a" }.contentHash)
            assertEquals(3, store.getAll().size)

            store.deleteByKind(SyncSnapshot.KIND_PASSWORD)
            assertEquals(listOf("b"), store.getAll().map { it.syncId })

            store.deleteBySyncId("b")
            assertTrue(store.getAll().isEmpty())

            store.upsert(SyncSnapshot("z", SyncSnapshot.KIND_PASSKEY, "hz", 0, 0, 0))
            store.deleteAll()
            assertTrue(store.getAll().isEmpty())
            // Deleting a missing id is a no-op.
            store.deleteBySyncId("missing")
        }
}
