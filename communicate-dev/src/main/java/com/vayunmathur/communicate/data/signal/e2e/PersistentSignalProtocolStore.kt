package com.vayunmathur.communicate.data.signal.e2e

import android.util.Base64
import com.vayunmathur.communicate.data.signal.SignalDatabase
import com.vayunmathur.communicate.data.signal.SignalE2EIdentity
import com.vayunmathur.communicate.data.signal.SignalE2EKyberPreKey
import com.vayunmathur.communicate.data.signal.SignalE2EKyberUsedBaseKey
import com.vayunmathur.communicate.data.signal.SignalE2EPreKey
import com.vayunmathur.communicate.data.signal.SignalE2ESenderKey
import com.vayunmathur.communicate.data.signal.SignalE2ESession
import com.vayunmathur.communicate.data.signal.SignalE2ESignedPreKey
import kotlinx.coroutines.runBlocking
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.ReusedBaseKeyException
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECPublicKey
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
 * libsignal's store interfaces are synchronous, so the DAO calls are wrapped in [runBlocking]. The
 * callers are already off the main thread (send/receive both run on Dispatchers.IO).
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
        val existing = runBlocking { db.e2eIdentityDao().get(key) }
        val replaced = existing != null && !existing.identityKey.contentEquals(identityKey.serialize())
        runBlocking {
            db.e2eIdentityDao().insert(SignalE2EIdentity(address = key, identityKey = identityKey.serialize()))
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
        val stored = runBlocking { db.e2eIdentityDao().get(address.name) } ?: return true
        if (stored.identityKey.contentEquals(identityKey.serialize())) return true
        onIdentityChanged(address, identityKey)
        return false
    }

    override fun getIdentity(address: SignalProtocolAddress): IdentityKey? {
        val stored = runBlocking { db.e2eIdentityDao().get(address.name) } ?: return null
        return try { IdentityKey(stored.identityKey) } catch (_: Exception) { null }
    }

    // -- SessionStore --

    override fun loadSession(address: SignalProtocolAddress): SessionRecord {
        val stored = runBlocking { db.e2eSessionDao().get(address.name, address.deviceId) }
        val record = stored?.record
        if (record == null || record.isEmpty()) return SessionRecord()
        return try { SessionRecord(record) } catch (_: Exception) { SessionRecord() }
    }

    override fun loadExistingSessions(addresses: List<SignalProtocolAddress>): List<SessionRecord> =
        addresses.map { address ->
            val stored = runBlocking { db.e2eSessionDao().get(address.name, address.deviceId) }
                ?: throw NoSessionException("no session for $address")
            if (stored.record.isEmpty()) throw NoSessionException("empty session record for $address")
            try {
                SessionRecord(stored.record)
            } catch (expected: Exception) {
                throw NoSessionException("unreadable session record for $address: ${expected.message}")
            }
        }

    /**
     * Devices of [aci] with a usable session. Uses the same sender-chain test as [containsSession] so
     * archived or empty records are not reported — otherwise a device we can no longer encrypt for
     * would be retried on every send.
     */
    override fun getSubDeviceSessions(name: String): List<Int> =
        runBlocking { db.e2eSessionDao().getSubDeviceIds(name) }
            .filter { it != 1 && containsSession(SignalProtocolAddress(name, it)) }

    override fun storeSession(address: SignalProtocolAddress, record: SessionRecord) {
        runBlocking {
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
        val stored = runBlocking { db.e2eSessionDao().get(address.name, address.deviceId) } ?: return false
        if (stored.record.isEmpty()) return false
        return try { SessionRecord(stored.record).hasSenderChain() } catch (_: Exception) { false }
    }

    override fun deleteSession(address: SignalProtocolAddress) {
        runBlocking { db.e2eSessionDao().delete(address.name, address.deviceId) }
    }

    override fun deleteAllSessions(name: String) {
        runBlocking { db.e2eSessionDao().deleteAll(name) }
    }

    // -- PreKeyStore --

    override fun loadPreKey(preKeyId: Int): PreKeyRecord {
        val stored = runBlocking { db.e2ePreKeyDao().get(preKeyId) }
            ?: throw InvalidKeyIdException("no pre-key $preKeyId")
        return try {
            PreKeyRecord(stored.record)
        } catch (expected: Exception) {
            throw InvalidKeyIdException("unreadable pre-key $preKeyId: ${expected.message}")
        }
    }

    override fun storePreKey(preKeyId: Int, record: PreKeyRecord) {
        runBlocking { db.e2ePreKeyDao().insert(SignalE2EPreKey(id = preKeyId, record = record.serialize())) }
    }

    override fun containsPreKey(preKeyId: Int): Boolean =
        runBlocking { db.e2ePreKeyDao().exists(preKeyId) }

    override fun removePreKey(preKeyId: Int) {
        runBlocking { db.e2ePreKeyDao().delete(preKeyId) }
    }

    // -- SignedPreKeyStore --

    override fun loadSignedPreKey(signedPreKeyId: Int): SignedPreKeyRecord {
        val stored = runBlocking { db.e2eSignedPreKeyDao().get(signedPreKeyId) }
            ?: throw InvalidKeyIdException("no signed pre-key $signedPreKeyId")
        return try {
            SignedPreKeyRecord(stored.record)
        } catch (expected: Exception) {
            throw InvalidKeyIdException("unreadable signed pre-key $signedPreKeyId: ${expected.message}")
        }
    }

    override fun loadSignedPreKeys(): List<SignedPreKeyRecord> =
        runBlocking { db.e2eSignedPreKeyDao().getAll() }
            .mapNotNull { runCatching { SignedPreKeyRecord(it.record) }.getOrNull() }

    override fun storeSignedPreKey(signedPreKeyId: Int, record: SignedPreKeyRecord) {
        runBlocking {
            db.e2eSignedPreKeyDao().insert(SignalE2ESignedPreKey(id = signedPreKeyId, record = record.serialize()))
        }
    }

    override fun containsSignedPreKey(signedPreKeyId: Int): Boolean =
        runBlocking { db.e2eSignedPreKeyDao().exists(signedPreKeyId) }

    override fun removeSignedPreKey(signedPreKeyId: Int) {
        runBlocking { db.e2eSignedPreKeyDao().delete(signedPreKeyId) }
    }

    // -- SenderKeyStore --

    override fun storeSenderKey(
        sender: SignalProtocolAddress,
        distributionId: UUID,
        record: SenderKeyRecord,
    ) {
        runBlocking {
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
        val stored = runBlocking {
            db.e2eSenderKeyDao().get(sender.name, sender.deviceId, distributionId.toString())
        } ?: return null
        return try { SenderKeyRecord(stored.record) } catch (_: Exception) { null }
    }
}
