package com.vayunmathur.securemail.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.securemail.domain.pgp.PgpCrypto
import com.vayunmathur.securemail.platform.crypto.KeyManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Own-address lookups shared by the service, sync worker, inbound path and ViewModel. */
object Identities {
    private const val TAG = "Identities"
    private val migrateLock = Mutex()

    /**
     * Backfills the primary [MailIdentity] for installs that predate aliases
     * (identity in [MailConfig] + secret in [KeyManager]). Idempotent.
     */
    suspend fun ensureMigrated(context: Context) {
        val app = context.applicationContext
        val dao = MailRepository.get(app).identityDao()
        if (dao.count() > 0) return
        migrateLock.withLock {
            if (dao.count() > 0) return
            val settings = MailConfig(app).settings.first()
            if (!settings.isConfigured) return
            val secret = runCatching { KeyManager(app).getSecretArmor() }
                .onFailure { e -> runCatching { Log.status(TAG, "identity migration failed reading secret key", e) } }
                .getOrNull()
                ?: return
            upsertPrimary(dao, settings, secret)
        }
    }

    /** Testable core of [ensureMigrated]: backfill from already-read settings/secret. */
    internal suspend fun ensureMigrated(dao: IdentityDao, settings: MailSettings, secretProvider: () -> String?) {
        if (dao.count() > 0) return
        migrateLock.withLock {
            if (dao.count() > 0) return
            if (!settings.isConfigured) return
            val secret = runCatching { secretProvider() }
                .onFailure { e -> runCatching { Log.status(TAG, "identity migration secret provider failed", e) } }
                .getOrNull()
                ?: return
            upsertPrimary(dao, settings, secret)
        }
    }

    private suspend fun upsertPrimary(dao: IdentityDao, settings: MailSettings, secret: String) {
        dao.upsert(
            MailIdentity(
                address = settings.address,
                publicArmor = settings.publicArmor,
                fingerprintHex = settings.fingerprintHex,
                secretArmor = secret,
                isPrimary = true,
                createdMillis = 0L,
            ),
        )
    }

    suspend fun active(context: Context): List<MailIdentity> {
        ensureMigrated(context)
        return MailRepository.get(context.applicationContext).identityDao().active()
    }

    /** The identity a message was delivered to, falling back to the primary. */
    suspend fun forDelivery(context: Context, deliveredTo: String?): MailIdentity? {
        ensureMigrated(context)
        val dao = MailRepository.get(context.applicationContext).identityDao()
        return forDelivery(dao, deliveredTo)
    }

    /** DAO-level [forDelivery]: exact (lowercased) match, else the primary. */
    internal suspend fun forDelivery(dao: IdentityDao, deliveredTo: String?): MailIdentity? =
        deliveredTo?.let { dao.get(it.lowercase()) } ?: dao.primary()

    /** Signs a relay SUB challenge payload with [address]'s key; null when unavailable. */
    suspend fun sign(context: Context, address: String, payload: ByteArray): ByteArray? {
        val app = context.applicationContext
        ensureMigrated(app)
        val identity = MailRepository.get(app).identityDao().get(address.trim().lowercase()) ?: return null
        val passphrase = KeyManager(app).getKeyPassphrase() ?: return null
        return sign(identity, passphrase, payload)
    }

    /** Testable core of [sign]: detached signature, null on missing key/passphrase or crypto failure. */
    internal fun sign(identity: MailIdentity?, passphrase: String?, payload: ByteArray): ByteArray? {
        if (identity == null || passphrase == null) return null
        return runCatching { PgpCrypto.signDetached(identity.secretArmor, passphrase, payload) }
            .onFailure { e -> runCatching { Log.status(TAG, "challenge signing failed", e) } }
            .getOrNull()
    }
}
