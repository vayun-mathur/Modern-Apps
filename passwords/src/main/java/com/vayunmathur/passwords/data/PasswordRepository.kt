package com.vayunmathur.passwords.data

import android.content.Context
import androidx.room3.withWriteTransaction
import com.vayunmathur.library.room.RoomRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Single owner of the [PasswordDatabase] instance.
 *
 * Subclasses [RoomRepository] to own the database lifecycle, and encrypts/decrypts secret
 * credential columns via [VaultCrypto] under the in-memory DEK held by [VaultSession].
 * Non-secret autofill metadata (`id`, `name`, `websites`) is exposed via [getAutofillIndex]
 * without requiring [VaultSession] to be unlocked.
 */
class PasswordRepository private constructor(
    context: Context,
    private val overrideDb: PasswordDatabase? = null,
) : RoomRepository<PasswordDatabase>(context, PasswordDatabase::class),
    PasskeyStore {
    private val activeDb: PasswordDatabase get() = overrideDb ?: db
    private val passwordDao: PasswordDao get() = activeDb.passwordDao()
    private val passkeyDao: PasskeyDao get() = activeDb.passkeyDao()
    private val syncSnapshotDao: SyncSnapshotDao get() = activeDb.syncSnapshotDao()

    private inline fun <R> withDek(block: (ByteArray) -> R): R {
        val dek = VaultSession.requireDek()
        return try {
            block(dek)
        } finally {
            dek.fill(0)
        }
    }

    // ------------------------------------------------------------------
    // Locked-safe non-secret autofill index
    // ------------------------------------------------------------------

    /** Reads only non-secret autofill matching metadata; never touches secret columns or [VaultSession]. */
    suspend fun getAutofillIndex(): List<AutofillIndexEntry> = passwordDao.getAutofillIndex()

    // ------------------------------------------------------------------
    // Read flows (cold)
    // ------------------------------------------------------------------

    val passwords: Flow<List<Password>>
        get() =
            passwordDao.getAllFlow().map { rows ->
                withDek { dek -> rows.map { VaultCrypto.decryptPassword(it, dek) } }
            }

    val passkeys: Flow<List<Passkey>>
        get() =
            passkeyDao.getAllFlow().map { rows ->
                withDek { dek -> rows.map { VaultCrypto.decryptPasskey(it, dek) } }
            }

    fun getPasswordByIdFlow(id: Long): Flow<Password?> =
        passwordDao.getByIdFlow(id).map { row ->
            row?.let { withDek { dek -> VaultCrypto.decryptPassword(it, dek) } }
        }

    // ------------------------------------------------------------------
    // Password reads / writes
    // ------------------------------------------------------------------

    suspend fun getAllPasswords(): List<Password> =
        withDek { dek ->
            passwordDao.getAll().map { VaultCrypto.decryptPassword(it, dek) }
        }

    suspend fun getPasswordById(id: Long): Password? =
        withDek { dek ->
            passwordDao.getById(id)?.let { VaultCrypto.decryptPassword(it, dek) }
        }

    suspend fun getPasswordBySyncId(syncId: String): Password? =
        withDek { dek ->
            passwordDao.getBySyncId(syncId)?.let { VaultCrypto.decryptPassword(it, dek) }
        }

    suspend fun getPasswordsUpdatedSince(since: Long): List<Password> =
        withDek { dek ->
            passwordDao.getUpdatedSince(since).map { VaultCrypto.decryptPassword(it, dek) }
        }

    suspend fun upsertPassword(password: Password): Long =
        withDek { dek ->
            passwordDao.upsert(VaultCrypto.encryptPassword(password, dek))
        }

    suspend fun upsertPasswordRaw(password: Password): Long =
        withDek { dek ->
            passwordDao.upsertRaw(VaultCrypto.encryptPassword(password, dek))
        }

    suspend fun deletePassword(password: Password): Int = passwordDao.delete(password)

    suspend fun deletePasswordBySyncId(syncId: String): Int = passwordDao.deleteBySyncId(syncId)

    suspend fun deleteAllPasswords() = passwordDao.deleteAll()

    // ------------------------------------------------------------------
    // Passkey reads / writes
    // ------------------------------------------------------------------

    suspend fun getAllPasskeys(): List<Passkey> =
        withDek { dek ->
            passkeyDao.getAll().map { VaultCrypto.decryptPasskey(it, dek) }
        }

    suspend fun getPasskeyBySyncId(syncId: String): Passkey? =
        withDek { dek ->
            passkeyDao.getBySyncId(syncId)?.let { VaultCrypto.decryptPasskey(it, dek) }
        }

    suspend fun getPasskeysUpdatedSince(since: Long): List<Passkey> =
        withDek { dek ->
            passkeyDao.getUpdatedSince(since).map { VaultCrypto.decryptPasskey(it, dek) }
        }

    override suspend fun getPasskeysByRpId(rpId: String): List<Passkey> =
        withDek { dek ->
            passkeyDao.getByRpId(rpId).map { VaultCrypto.decryptPasskey(it, dek) }
        }

    override suspend fun getPasskeyByCredentialId(credentialId: String): Passkey? =
        withDek { dek ->
            passkeyDao.getByCredentialId(credentialId)?.let { VaultCrypto.decryptPasskey(it, dek) }
        }

    override suspend fun upsertPasskey(passkey: Passkey): Long =
        withDek { dek ->
            passkeyDao.upsert(VaultCrypto.encryptPasskey(passkey, dek))
        }

    suspend fun upsertPasskeyRaw(passkey: Passkey): Long =
        withDek { dek ->
            passkeyDao.upsertRaw(VaultCrypto.encryptPasskey(passkey, dek))
        }

    suspend fun deletePasskey(passkey: Passkey): Int = passkeyDao.delete(passkey)

    suspend fun deletePasskeyBySyncId(syncId: String): Int = passkeyDao.deleteBySyncId(syncId)

    suspend fun deleteAllPasskeys() = passkeyDao.deleteAll()

    // ------------------------------------------------------------------
    // Legacy plaintext migration
    // ------------------------------------------------------------------

    /**
     * Transparently encrypts any legacy unencrypted password or passkey rows in place while
     * preserving `updatedAt` timestamps so KDBX/relay sync state is undisturbed.
     */
    suspend fun migrateLegacyPlaintextIfNeeded() {
        withDek { dek ->
            val legacyPasswords = passwordDao.getAll().filter { VaultCrypto.hasLegacyPlaintextPassword(it) }
            val legacyPasskeys = passkeyDao.getAll().filter { VaultCrypto.hasLegacyPlaintextPasskey(it) }
            if (legacyPasswords.isEmpty() && legacyPasskeys.isEmpty()) return@withDek
            withTransaction {
                for (row in legacyPasswords) {
                    val plain = VaultCrypto.decryptPassword(row, dek)
                    passwordDao.upsertRaw(VaultCrypto.encryptPassword(plain, dek))
                }
                for (row in legacyPasskeys) {
                    val plain = VaultCrypto.decryptPasskey(row, dek)
                    passkeyDao.upsertRaw(VaultCrypto.encryptPasskey(plain, dek))
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // SyncSnapshot reads / writes
    // ------------------------------------------------------------------

    /** Sync-snapshot persistence, split out of the credential store. */
    val snapshots: SnapshotStore by lazy { SnapshotStore(syncSnapshotDao) }

    // ------------------------------------------------------------------
    // Transaction
    // ------------------------------------------------------------------

    suspend fun <R> withTransaction(block: suspend () -> R): R = activeDb.withWriteTransaction { block() }

    /** Shared constants and helpers for PasswordRepository. */
    companion object {
        @Volatile
        private var instance: PasswordRepository? = null

        @Volatile
        private var testInstance: PasswordRepository? = null

        fun get(context: Context): PasswordRepository =
            testInstance ?: instance ?: synchronized(this) {
                testInstance ?: instance ?: PasswordRepository(context).also { instance = it }
            }

        internal fun createForTest(
            context: Context,
            database: PasswordDatabase,
        ): PasswordRepository = PasswordRepository(context, overrideDb = database)

        internal fun setTestInstance(repository: PasswordRepository) {
            testInstance = repository
        }

        internal fun resetTestInstance() {
            testInstance = null
        }
    }
}

/** Persistence for sync snapshots (the relay merge baseline). */
class SnapshotStore(
    private val dao: SyncSnapshotDao,
) {
    /** All snapshots, across kinds. */
    suspend fun getAll(): List<SyncSnapshot> = dao.getAll()

    /** Inserts or replaces one snapshot. */
    suspend fun upsert(snapshot: SyncSnapshot) = dao.upsert(snapshot)

    /** Deletes the snapshot for [syncId], if any. */
    suspend fun deleteBySyncId(syncId: String) = dao.deleteBySyncId(syncId)

    /** Deletes every snapshot. */
    suspend fun deleteAll() = dao.deleteAll()

    /** Deletes every snapshot of [kind]. */
    suspend fun deleteByKind(kind: String) = dao.deleteByKind(kind)
}
