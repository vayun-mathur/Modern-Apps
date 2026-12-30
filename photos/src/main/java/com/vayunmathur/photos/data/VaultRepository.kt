package com.vayunmathur.photos.data

import android.content.Context
import android.util.Base64
import androidx.room3.migration.Migration
import com.vayunmathur.library.room.RoomRepository
import java.security.GeneralSecurityException
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Single source of truth for VaultDatabase.
 *
 * Uses a separate instance per password (keyed by password), since the vault
 * DB is opened after biometric unlock. Existing SQLCipher-encrypted vault DBs
 * migrate automatically using [encryptionPassword], while photo files stay
 * AES-GCM encrypted via `SecureFolderManager` and `VaultPhoto.name` metadata is
 * AES-256-GCM encrypted at rest using a key derived from [encryptionPassword].
 */
class VaultRepository private constructor(
    context: Context,
    private val encryptionPassword: String,
) : RoomRepository<VaultDatabase>(
    context,
    VaultDatabase::class,
    dbName = VAULT_DB_NAME,
    encryptionPassword = encryptionPassword,
    migrations = emptyList<Migration>(),
) {

    private val vaultPhotoDao: VaultPhotoDao
        get() = EncryptedVaultPhotoDao(db.vaultPhotoDao(), encryptionPassword)

    fun getAllFlow(): Flow<List<VaultPhoto>> = vaultPhotoDao.getAllFlow()
    fun getByIdFlow(id: Long): Flow<VaultPhoto?> = vaultPhotoDao.getByIdFlow(id)
    suspend fun upsert(value: VaultPhoto): Long = vaultPhotoDao.upsert(value)
    suspend fun delete(value: VaultPhoto): Int = vaultPhotoDao.delete(value)

    /** Expose DAO for internal wiring (e.g. SecureFolderViewModel still needs Flow wiring). */
    fun dao(): VaultPhotoDao = vaultPhotoDao

    /** Shared constants and helpers for VaultRepository. */
    companion object {
        private val instances = mutableMapOf<String, VaultRepository>()

        fun get(context: Context, password: String): VaultRepository =
            synchronized(this) {
                instances[password] ?: VaultRepository(context.applicationContext, password)
                    .also { instances[password] = it }
            }

        /** For contexts where password is not yet known — use only to check cached instance. */
        fun getIfExists(password: String): VaultRepository? = synchronized(this) { instances[password] }
    }
}

/**
 * Transparently encrypts/decrypts [VaultPhoto.name] at rest with AES-256-GCM
 * under a key derived from the vault password. Legacy plaintext rows migrated
 * from SQLCipher (no `v1:` prefix) are read cleanly without data loss.
 */
private class EncryptedVaultPhotoDao(
    private val delegate: VaultPhotoDao,
    password: String,
) : VaultPhotoDao {

    private val secretKey: SecretKeySpec = deriveKey(password)

    override fun getAllFlow(): Flow<List<VaultPhoto>> =
        delegate.getAllFlow().map { list -> list.map(::decryptPhoto) }

    override fun getByIdFlow(id: Long): Flow<VaultPhoto?> =
        delegate.getByIdFlow(id).map { photo -> photo?.let(::decryptPhoto) }

    override suspend fun upsert(value: VaultPhoto): Long =
        delegate.upsert(value.copy(name = encryptName(value.name)))

    override suspend fun delete(value: VaultPhoto): Int = delegate.delete(value)

    private fun decryptPhoto(photo: VaultPhoto): VaultPhoto =
        photo.copy(name = decryptName(photo.name))

    private fun encryptName(plain: String): String {
        if (plain.startsWith(PREFIX)) return plain
        val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, packed, 0, iv.size)
        System.arraycopy(ciphertext, 0, packed, iv.size, ciphertext.size)
        return PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun decryptName(stored: String): String {
        if (!stored.startsWith(PREFIX)) return stored
        return try {
            val packed = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            if (packed.size <= GCM_IV_LEN) return LOCKED_PLACEHOLDER
            val iv = packed.copyOfRange(0, GCM_IV_LEN)
            val ct = packed.copyOfRange(GCM_IV_LEN, packed.size)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            LOCKED_PLACEHOLDER
        } catch (_: IllegalArgumentException) {
            LOCKED_PLACEHOLDER
        }
    }

    private companion object {
        private const val PREFIX = "v1:"
        private const val KEY_DOMAIN = "vault-meta-v1:"
        private const val CIPHER_TRANSFORM = "AES/GCM/NoPadding"
        private const val GCM_IV_LEN = 12
        private const val GCM_TAG_BITS = 128
        private const val LOCKED_PLACEHOLDER = "locked"

        fun deriveKey(password: String): SecretKeySpec {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest((KEY_DOMAIN + password).toByteArray(Charsets.UTF_8))
            return SecretKeySpec(bytes, "AES")
        }
    }
}
