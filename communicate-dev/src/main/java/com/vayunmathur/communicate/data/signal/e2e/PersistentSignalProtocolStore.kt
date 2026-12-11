package com.vayunmathur.communicate.data.signal.e2e

import com.vayunmathur.communicate.data.signal.SignalDatabase
import com.vayunmathur.communicate.data.signal.SignalE2EIdentity
import com.vayunmathur.communicate.data.signal.SignalE2EPreKey
import com.vayunmathur.communicate.data.signal.SignalE2ESenderKey
import com.vayunmathur.communicate.data.signal.SignalE2ESession
import com.vayunmathur.communicate.data.signal.SignalE2ESignedPreKey
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.runBlocking
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.groups.state.SenderKeyRecord
import org.signal.libsignal.protocol.state.IdentityKeyStore
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.KyberPreKeyStore
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SessionRecord
import org.signal.libsignal.protocol.state.SignalProtocolStore
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import java.util.UUID

/**
 * [SignalProtocolStore] backed by the app's (SQLCipher-encrypted) Room database, so sessions,
 * identities and pre-keys survive process death. An in-memory store loses the ratchet state on every
 * restart, which then presents as decrypt failures against peers that have moved on.
 *
 * libsignal's store interfaces are strictly synchronous Java, so DAO calls bridge via [runDao]
 * (`runBlocking`). Callers are off the main thread (`Dispatchers.IO`).
 */
class PersistentSignalProtocolStore private constructor(
    private val db: SignalDatabase,
    private val identityKeyPair: IdentityKeyPair,
    private val registrationId: Int,
    private val onIdentityChanged: (SignalProtocolAddress, IdentityKey) -> Unit,
    private val kyberStore: RoomKyberPreKeyStore,
) : SignalProtocolStore, KyberPreKeyStore by kyberStore {

    constructor(
        db: SignalDatabase,
        identityKeyPair: IdentityKeyPair,
        registrationId: Int,
        /**
         * Invoked when a peer presents an identity key that differs from the one recorded. Called from
         * libsignal's synchronous crypto path, so it must not block.
         */
        onIdentityChanged: (SignalProtocolAddress, IdentityKey) -> Unit = { _, _ -> },
    ) : this(db, identityKeyPair, registrationId, onIdentityChanged, RoomKyberPreKeyStore(db))

    // Required non-main blocking bridge for libsignal's synchronous SignalProtocolStore Java interface.
    private fun <T> runDao(block: suspend () -> T): T = runBlocking { block() }

    /** Last-resort key storage (not part of the libsignal interface). */
    fun storeKyberPreKey(kyberPreKeyId: Int, record: KyberPreKeyRecord, lastResort: Boolean) {
        kyberStore.storeKyberPreKey(kyberPreKeyId, record, lastResort)
    }

    // -- IdentityKeyStore --

    override fun getIdentityKeyPair(): IdentityKeyPair = identityKeyPair

    override fun getLocalRegistrationId(): Int = registrationId

    override fun saveIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
    ): IdentityKeyStore.IdentityChange {
        val key = address.name
        val serialized = identityKey.serialize()
        val replaced = runDao {
            val existing = db.e2eIdentityDao().get(key)
            val changed = existing != null && !existing.identityKey.contentEquals(serialized)
            db.e2eIdentityDao().insert(SignalE2EIdentity(address = key, identityKey = serialized))
            changed
        }
        return if (replaced) {
            IdentityKeyStore.IdentityChange.REPLACED_EXISTING
        } else {
            IdentityKeyStore.IdentityChange.NEW_OR_UNCHANGED
        }
    }

    /**
     * Trust-on-first-use: an unknown peer is accepted, a known peer must present the same key. A
     * changed key is refused and reported rather than silently accepted, which is what makes a
     * server-substituted identity visible instead of transparent.
     */
    override fun isTrustedIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
        direction: IdentityKeyStore.Direction,
    ): Boolean {
        val stored = runDao { db.e2eIdentityDao().get(address.name) } ?: return true
        if (stored.identityKey.contentEquals(identityKey.serialize())) return true
        onIdentityChanged(address, identityKey)
        return false
    }

    override fun getIdentity(address: SignalProtocolAddress): IdentityKey? {
        val stored = runDao { db.e2eIdentityDao().get(address.name) } ?: return null
        return try {
            IdentityKey(stored.identityKey)
        } catch (expected: Exception) {
            Log.status(TAG, "unreadable stored identity for ${address.name}", expected)
            null
        }
    }

    // -- SessionStore --

    override fun loadSession(address: SignalProtocolAddress): SessionRecord {
        val stored = runDao { db.e2eSessionDao().get(address.name, address.deviceId) }
        val record = stored?.record
        if (record == null || record.isEmpty()) return SessionRecord()
        return try {
            SessionRecord(record)
        } catch (expected: Exception) {
            Log.status(TAG, "unreadable stored session for $address; resetting", expected)
            SessionRecord()
        }
    }

    override fun loadExistingSessions(addresses: List<SignalProtocolAddress>): List<SessionRecord> =
        addresses.map { address ->
            val stored = runDao { db.e2eSessionDao().get(address.name, address.deviceId) }
                ?: throw NoSessionException("no session for $address")
            if (stored.record.isEmpty()) throw NoSessionException("empty session record for $address")
            try {
                SessionRecord(stored.record)
            } catch (expected: Exception) {
                throw NoSessionException("unreadable session record for $address: ${expected.message}")
            }
        }

    /**
     * Devices of [name] with a usable session. Uses the same sender-chain test as [containsSession] so
     * archived or empty records are not reported — otherwise a device we can no longer encrypt for
     * would be retried on every send.
     */
    override fun getSubDeviceSessions(name: String): List<Int> =
        runDao { db.e2eSessionDao().getSubDeviceIds(name) }
            .filter { it != 1 && containsSession(SignalProtocolAddress(name, it)) }

    override fun storeSession(address: SignalProtocolAddress, record: SessionRecord) {
        runDao {
            db.e2eSessionDao().insert(
                SignalE2ESession(address = address.name, deviceId = address.deviceId, record = record.serialize()),
            )
        }
    }

    /**
     * A record only counts as a session once it has a sender chain. A freshly created but unused
     * [SessionRecord] would otherwise report true and make encryption fail later.
     */
    override fun containsSession(address: SignalProtocolAddress): Boolean {
        val stored = runDao { db.e2eSessionDao().get(address.name, address.deviceId) } ?: return false
        if (stored.record.isEmpty()) return false
        return try {
            SessionRecord(stored.record).hasSenderChain()
        } catch (expected: Exception) {
            Log.status(TAG, "unreadable session record during containsSession for $address", expected)
            false
        }
    }

    override fun deleteSession(address: SignalProtocolAddress) {
        runDao { db.e2eSessionDao().delete(address.name, address.deviceId) }
    }

    override fun deleteAllSessions(name: String) {
        runDao { db.e2eSessionDao().deleteAll(name) }
    }

    // -- PreKeyStore --

    override fun loadPreKey(preKeyId: Int): PreKeyRecord {
        val stored = runDao { db.e2ePreKeyDao().get(preKeyId) }
            ?: throw InvalidKeyIdException("no pre-key $preKeyId")
        return try {
            PreKeyRecord(stored.record)
        } catch (expected: Exception) {
            throw InvalidKeyIdException("unreadable pre-key $preKeyId: ${expected.message}")
        }
    }

    override fun storePreKey(preKeyId: Int, record: PreKeyRecord) {
        runDao { db.e2ePreKeyDao().insert(SignalE2EPreKey(id = preKeyId, record = record.serialize())) }
    }

    override fun containsPreKey(preKeyId: Int): Boolean =
        runDao { db.e2ePreKeyDao().exists(preKeyId) }

    override fun removePreKey(preKeyId: Int) {
        runDao { db.e2ePreKeyDao().delete(preKeyId) }
    }

    // -- SignedPreKeyStore --

    override fun loadSignedPreKey(signedPreKeyId: Int): SignedPreKeyRecord {
        val stored = runDao { db.e2eSignedPreKeyDao().get(signedPreKeyId) }
            ?: throw InvalidKeyIdException("no signed pre-key $signedPreKeyId")
        return try {
            SignedPreKeyRecord(stored.record)
        } catch (expected: Exception) {
            throw InvalidKeyIdException("unreadable signed pre-key $signedPreKeyId: ${expected.message}")
        }
    }

    override fun loadSignedPreKeys(): List<SignedPreKeyRecord> =
        runDao { db.e2eSignedPreKeyDao().getAll() }
            .mapNotNull { row ->
                try {
                    SignedPreKeyRecord(row.record)
                } catch (expected: Exception) {
                    Log.status(TAG, "skipping unreadable signed pre-key ${row.id}", expected)
                    null
                }
            }

    override fun storeSignedPreKey(signedPreKeyId: Int, record: SignedPreKeyRecord) {
        runDao {
            db.e2eSignedPreKeyDao().insert(SignalE2ESignedPreKey(id = signedPreKeyId, record = record.serialize()))
        }
    }

    override fun containsSignedPreKey(signedPreKeyId: Int): Boolean =
        runDao { db.e2eSignedPreKeyDao().exists(signedPreKeyId) }

    override fun removeSignedPreKey(signedPreKeyId: Int) {
        runDao { db.e2eSignedPreKeyDao().delete(signedPreKeyId) }
    }

    // -- SenderKeyStore --

    override fun storeSenderKey(
        sender: SignalProtocolAddress,
        distributionId: UUID,
        record: SenderKeyRecord,
    ) {
        runDao {
            db.e2eSenderKeyDao().insert(
                SignalE2ESenderKey(
                    address = sender.name,
                    deviceId = sender.deviceId,
                    distributionId = distributionId.toString(),
                    record = record.serialize(),
                ),
            )
        }
    }

    override fun loadSenderKey(sender: SignalProtocolAddress, distributionId: UUID): SenderKeyRecord? {
        val stored = runDao {
            db.e2eSenderKeyDao().get(sender.name, sender.deviceId, distributionId.toString())
        } ?: return null
        return try {
            SenderKeyRecord(stored.record)
        } catch (expected: Exception) {
            Log.status(TAG, "unreadable sender key for $sender/$distributionId", expected)
            null
        }
    }

    private companion object {
        const val TAG = "PersistentSignalStore"
    }
}
