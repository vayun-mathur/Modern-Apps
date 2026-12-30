package com.vayunmathur.communicate.service

import com.vayunmathur.library.log.Log
import java.util.UUID
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.ReusedBaseKeyException
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECPrivateKey
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.groups.state.SenderKeyRecord
import org.signal.libsignal.protocol.state.IdentityKeyStore
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.KyberPreKeyStore
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SessionRecord
import org.signal.libsignal.protocol.state.SignalProtocolStore
import org.signal.libsignal.protocol.state.SignedPreKeyRecord

/**
 * Isolated-worker adapter implementing libsignal's [SignalProtocolStore] and [KyberPreKeyStore]
 * over a pure-bytes [RawProtocolStore].
 *
 * Session sender-chain checks run locally inside this worker via [SessionRecord.hasSenderChain] so
 * the store callback never re-enters [SignalCryptoClient].
 */
internal class RawProtocolStoreAdapter(
    private val raw: RawProtocolStore,
    private val identity: ProtocolIdentity,
) : SignalProtocolStore, KyberPreKeyStore {

    private val localIdentityPair: IdentityKeyPair by lazy {
        IdentityKeyPair(IdentityKey(identity.identityPublic), ECPrivateKey(identity.identityPrivate))
    }

    // -- IdentityKeyStore --

    override fun getIdentityKeyPair(): IdentityKeyPair = localIdentityPair

    override fun getLocalRegistrationId(): Int = identity.registrationId

    override fun saveIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
    ): IdentityKeyStore.IdentityChange {
        val replaced = raw.saveIdentity(address.name, identityKey.serialize())
        return if (replaced) {
            IdentityKeyStore.IdentityChange.REPLACED_EXISTING
        } else {
            IdentityKeyStore.IdentityChange.NEW_OR_UNCHANGED
        }
    }

    override fun isTrustedIdentity(
        address: SignalProtocolAddress,
        identityKey: IdentityKey,
        direction: IdentityKeyStore.Direction,
    ): Boolean = raw.isTrustedIdentity(
        address.name,
        identityKey.serialize(),
        direction == IdentityKeyStore.Direction.SENDING,
    )

    override fun getIdentity(address: SignalProtocolAddress): IdentityKey? {
        val bytes = raw.getIdentity(address.name) ?: return null
        return try {
            IdentityKey(bytes)
        } catch (expected: Exception) {
            Log.status(TAG, "unreadable stored identity for ${address.name}", expected)
            null
        }
    }

    // -- SessionStore --

    override fun loadSession(address: SignalProtocolAddress): SessionRecord {
        val bytes = raw.loadSession(address.name, address.deviceId)
        if (bytes == null || bytes.isEmpty()) return SessionRecord()
        return try {
            SessionRecord(bytes)
        } catch (expected: Exception) {
            Log.status(TAG, "unreadable stored session for $address; resetting", expected)
            SessionRecord()
        }
    }

    override fun loadExistingSessions(addresses: List<SignalProtocolAddress>): List<SessionRecord> =
        addresses.map { address ->
            val bytes = raw.loadSession(address.name, address.deviceId)
                ?: throw NoSessionException("no session for $address")
            if (bytes.isEmpty()) throw NoSessionException("empty session record for $address")
            try {
                SessionRecord(bytes)
            } catch (expected: Exception) {
                throw NoSessionException("unreadable session record for $address: ${expected.message}")
            }
        }

    override fun getSubDeviceSessions(name: String): List<Int> =
        raw.listSessionDeviceIds(name).filter { it != 1 && containsSession(SignalProtocolAddress(name, it)) }

    override fun storeSession(address: SignalProtocolAddress, record: SessionRecord) {
        raw.storeSession(address.name, address.deviceId, record.serialize())
    }

    override fun containsSession(address: SignalProtocolAddress): Boolean {
        val bytes = raw.loadSession(address.name, address.deviceId) ?: return false
        if (bytes.isEmpty()) return false
        return try {
            SessionRecord(bytes).hasSenderChain()
        } catch (expected: Exception) {
            Log.status(TAG, "unreadable session record during containsSession for $address", expected)
            false
        }
    }

    override fun deleteSession(address: SignalProtocolAddress) {
        raw.deleteSession(address.name, address.deviceId)
    }

    override fun deleteAllSessions(name: String) {
        raw.deleteAllSessions(name)
    }

    // -- PreKeyStore --

    override fun loadPreKey(preKeyId: Int): PreKeyRecord {
        val bytes = raw.loadPreKey(preKeyId) ?: throw InvalidKeyIdException("no pre-key $preKeyId")
        return try {
            PreKeyRecord(bytes)
        } catch (expected: Exception) {
            throw InvalidKeyIdException("unreadable pre-key $preKeyId: ${expected.message}")
        }
    }

    override fun storePreKey(preKeyId: Int, record: PreKeyRecord) {
        raw.storePreKey(preKeyId, record.serialize())
    }

    override fun containsPreKey(preKeyId: Int): Boolean = raw.containsPreKey(preKeyId)

    override fun removePreKey(preKeyId: Int) {
        raw.removePreKey(preKeyId)
    }

    // -- SignedPreKeyStore --

    override fun loadSignedPreKey(signedPreKeyId: Int): SignedPreKeyRecord {
        val bytes = raw.loadSignedPreKey(signedPreKeyId)
            ?: throw InvalidKeyIdException("no signed pre-key $signedPreKeyId")
        return try {
            SignedPreKeyRecord(bytes)
        } catch (expected: Exception) {
            throw InvalidKeyIdException("unreadable signed pre-key $signedPreKeyId: ${expected.message}")
        }
    }

    override fun loadSignedPreKeys(): List<SignedPreKeyRecord> =
        raw.loadSignedPreKeys().mapNotNull { bytes ->
            try {
                SignedPreKeyRecord(bytes)
            } catch (expected: Exception) {
                Log.status(TAG, "skipping unreadable signed pre-key", expected)
                null
            }
        }

    override fun storeSignedPreKey(signedPreKeyId: Int, record: SignedPreKeyRecord) {
        raw.storeSignedPreKey(signedPreKeyId, record.serialize())
    }

    override fun containsSignedPreKey(signedPreKeyId: Int): Boolean = raw.containsSignedPreKey(signedPreKeyId)

    override fun removeSignedPreKey(signedPreKeyId: Int) {
        raw.removeSignedPreKey(signedPreKeyId)
    }

    // -- KyberPreKeyStore --

    override fun loadKyberPreKey(kyberPreKeyId: Int): KyberPreKeyRecord {
        val bytes = raw.loadKyberPreKey(kyberPreKeyId)
            ?: throw InvalidKeyIdException("no kyber pre-key $kyberPreKeyId")
        return try {
            KyberPreKeyRecord(bytes)
        } catch (expected: Exception) {
            throw InvalidKeyIdException("unreadable kyber pre-key $kyberPreKeyId: ${expected.message}")
        }
    }

    override fun loadKyberPreKeys(): List<KyberPreKeyRecord> =
        raw.loadKyberPreKeys().mapNotNull { bytes ->
            try {
                KyberPreKeyRecord(bytes)
            } catch (expected: Exception) {
                Log.status(TAG, "skipping unreadable kyber pre-key", expected)
                null
            }
        }

    override fun storeKyberPreKey(kyberPreKeyId: Int, record: KyberPreKeyRecord) {
        raw.storeKyberPreKey(kyberPreKeyId, record.serialize(), lastResort = false)
    }

    override fun containsKyberPreKey(kyberPreKeyId: Int): Boolean = raw.containsKyberPreKey(kyberPreKeyId)

    override fun markKyberPreKeyUsed(kyberPreKeyId: Int, signedPreKeyId: Int, baseKey: ECPublicKey) {
        try {
            raw.markKyberPreKeyUsed(kyberPreKeyId, signedPreKeyId, baseKey.serialize())
        } catch (reused: ReusedKyberBaseKeyException) {
            throw ReusedBaseKeyException(reused)
        }
    }

    // -- SenderKeyStore --

    override fun storeSenderKey(
        sender: SignalProtocolAddress,
        distributionId: UUID,
        record: SenderKeyRecord,
    ) {
        raw.storeSenderKey(sender.name, sender.deviceId, distributionId.toString(), record.serialize())
    }

    override fun loadSenderKey(sender: SignalProtocolAddress, distributionId: UUID): SenderKeyRecord? {
        val bytes = raw.loadSenderKey(sender.name, sender.deviceId, distributionId.toString()) ?: return null
        return try {
            SenderKeyRecord(bytes)
        } catch (expected: Exception) {
            Log.status(TAG, "unreadable sender key for $sender/$distributionId", expected)
            null
        }
    }

    private companion object {
        const val TAG = "RawProtocolStoreAdapter"
    }
}
