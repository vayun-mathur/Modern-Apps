package com.vayunmathur.passwords.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.passwords.data.Passkey
import com.vayunmathur.passwords.data.PasskeyDao
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.data.PasswordDao
import com.vayunmathur.passwords.data.PasswordRepository
import com.vayunmathur.passwords.data.SyncSnapshot
import com.vayunmathur.passwords.data.SyncSnapshotDao
import com.vayunmathur.passwords.data.VaultSession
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
 * Verifies every anonymous DAO adapter constructed by the repository-backed
 * [KdbxSyncEngine] constructor forwards reads, writes, and deletes through
 * [PasswordRepository] against Robolectric's framework SQLite driver.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KdbxSyncEngineRepoAdapterTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        FakeAndroidKeyStore.install()
        VaultSession.resetForTest()
        VaultSession.unlockFromPassphrase("test-passphrase")
    }

    @After fun tearDown() {
        VaultSession.resetForTest()
    }

    private val codec =
        object : KdbxCodec {
            override fun read(
                password: String,
                bytes: ByteArray,
            ): List<Map<String, String>>? = emptyList()

            override fun write(
                password: String,
                entries: List<Map<String, String>>,
            ): ByteArray = byteArrayOf(1)
        }

    private fun engine() = KdbxSyncEngine(PasswordRepository.get(ctx), codec)

    @Suppress("UNCHECKED_CAST")
    private fun <T> adapterField(name: String): T {
        val field = KdbxSyncEngine::class.java.getDeclaredField(name)
        field.isAccessible = true
        return field.get(engine()) as T
    }

    @Test fun passwordDaoAdapterDelegatesEveryMethod() = runBlocking {
        val dao = adapterField<PasswordDao>("passwordDao")
        dao.deleteAll()
        val password = Password(id = 1, name = "A", syncId = "s-1", updatedAt = 100L)
        dao.upsertRaw(password)
        assertEquals("A", dao.getById(1)?.name)
        assertEquals("A", dao.getBySyncId("s-1")?.name)
        assertTrue(dao.getAll().any { it.syncId == "s-1" })
        assertTrue(dao.getUpdatedSince(0).any { it.syncId == "s-1" })
        dao.delete(password)
        assertNull(dao.getBySyncId("s-1"))
        dao.upsertRaw(password)
        dao.deleteBySyncId("s-1")
        assertNull(dao.getBySyncId("s-1"))
        dao.deleteAll()
        assertTrue(dao.getAll().isEmpty())
    }

    @Test fun passkeyDaoAdapterDelegatesEveryMethod() = runBlocking {
        val dao = adapterField<PasskeyDao>("passkeyDao")
        dao.deleteAll()
        val passkey = Passkey(id = 2, rpId = "example.com", credentialId = "cred", syncId = "pk-1", updatedAt = 100L)
        dao.upsertRaw(passkey)
        assertTrue(dao.getAll().any { it.syncId == "pk-1" })
        assertTrue(dao.getByRpId("example.com").any { it.syncId == "pk-1" })
        assertEquals("pk-1", dao.getByCredentialId("cred")?.syncId)
        assertEquals("pk-1", dao.getBySyncId("pk-1")?.syncId)
        assertTrue(dao.getUpdatedSince(0).any { it.syncId == "pk-1" })
        dao.delete(passkey)
        assertNull(dao.getBySyncId("pk-1"))
        dao.upsertRaw(passkey)
        dao.deleteBySyncId("pk-1")
        assertNull(dao.getBySyncId("pk-1"))
        dao.deleteAll()
        assertTrue(dao.getAll().isEmpty())
    }

    @Test fun snapshotDaoAdapterDelegatesEveryMethod() = runBlocking {
        val dao = adapterField<SyncSnapshotDao>("snapshotDao")
        dao.deleteAll()
        val snapshot = SyncSnapshot("s-1", SyncSnapshot.KIND_PASSWORD, "h", 1, 2, 3)
        dao.upsert(snapshot)
        assertTrue(dao.getAll().any { it.syncId == "s-1" })
        dao.deleteBySyncId("s-1")
        assertTrue(dao.getAll().isEmpty())
        dao.upsert(snapshot)
        dao.deleteByKind(SyncSnapshot.KIND_PASSWORD)
        assertTrue(dao.getAll().isEmpty())
        dao.upsert(snapshot)
        dao.deleteAll()
        assertTrue(dao.getAll().isEmpty())
    }
}
