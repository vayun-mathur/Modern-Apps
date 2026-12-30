package com.vayunmathur.communicate.data.signal.e2e

import com.vayunmathur.communicate.data.signal.SignalAuthData
import com.vayunmathur.communicate.data.signal.SignalDatabase
import com.vayunmathur.communicate.service.KeyPairBytes
import com.vayunmathur.communicate.service.PreKeyBundleInput
import com.vayunmathur.communicate.service.ProtocolIdentity
import com.vayunmathur.communicate.service.RoomRawProtocolStore
import com.vayunmathur.communicate.service.SignalCryptoClient
import com.vayunmathur.communicate.service.archiveSessionRecord
import com.vayunmathur.communicate.service.createSenderKeyDistribution
import com.vayunmathur.communicate.service.decryptDM
import com.vayunmathur.communicate.service.decryptGroup
import com.vayunmathur.communicate.service.encryptDM
import com.vayunmathur.communicate.service.encryptGroup
import com.vayunmathur.communicate.service.parsePreKeyMessageHeader
import com.vayunmathur.communicate.service.processPreKeyBundle
import com.vayunmathur.communicate.service.processSenderKeyDistribution
import com.vayunmathur.communicate.service.sealedSenderDecrypt
import com.vayunmathur.communicate.service.sealedSenderEncrypt
import com.vayunmathur.library.log.Log
import java.util.UUID
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.signal.libsignal.metadata.certificate.SenderCertificate
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECPrivateKey
import org.signal.libsignal.protocol.ecc.ECPublicKey

/**
 * E2E crypto facade for Signal (PQXDH + Double Ratchet + Sender Keys + Sealed Sender).
 *
 * All native `libsignal` operations are routed through [SignalCryptoClient] into
 * `SignalCryptoIsolatedService` (`android:isolatedProcess="true"`), while Room persistence stays
 * in the main process via [RoomRawProtocolStore].
 */
@OptIn(ExperimentalEncodingApi::class)
class SignalE2E(
    internal val db: SignalDatabase,
    internal val auth: SignalAuthData,
    /** Invoked when a peer presents an identity key different from the one recorded. */
    private val onIdentityChanged: (String, ByteArray) -> Unit = { _, _ -> },
) {
    private val resolvedIdentity: KeyPairBytes by lazy {
        val pub = b64(auth.identityPublicKey)
        val priv = b64(auth.identityPrivateKey)
        if (pub.size == IDENTITY_PUB_LEN && pub[0] == EC_KEY_PREFIX && priv.size == IDENTITY_PRIV_LEN) {
            KeyPairBytes(pub, priv)
        } else {
            SignalCryptoClient.generateIdentityKeyPair()
        }
    }

    /** Raw 32-byte own identity public key for RingRTC call key derivation (no `0x05` prefix). */
    val ownIdentityPublicKey: ByteArray
        get() = rawPublicKeyBytes(resolvedIdentity.publicKey)

    /** Serialized 33-byte own identity public key for fingerprint / bundle comparison. */
    val ownIdentityPublicKeySerialized: ByteArray
        get() = resolvedIdentity.publicKey.copyOf()

    /** Strip the type prefix from a serialized EC public key, as RingRTC's key derivation requires. */
    internal fun rawPublicKeyBytes(serialized: ByteArray): ByteArray = try {
        SignalCryptoClient.ecRawPublicKeyBytes(serialized)
    } catch (_: Throwable) {
        serialized
    }

    internal val ownIdentityPrivate: ByteArray
        get() = resolvedIdentity.privateKey

    private val ownAci: String = auth.aci.ifEmpty { auth.phoneNumber }
    private val ownDeviceId: Int = auth.deviceId
    private val ownRegistrationId: Int = auth.registrationId.takeIf { it != 0 } ?: 1

    internal val rawStore: RoomRawProtocolStore by lazy {
        RoomRawProtocolStore(db = db, onIdentityChanged = onIdentityChanged)
    }

    internal fun protocolIdentity(): ProtocolIdentity = ProtocolIdentity(
        ownAci = ownAci,
        ownDeviceId = ownDeviceId,
        identityPublic = resolvedIdentity.publicKey,
        identityPrivate = resolvedIdentity.privateKey,
        registrationId = ownRegistrationId,
    )

    /** Legacy store kept lazily for existing direct-store tests; never touched by production paths. */
    internal val protocolStore: PersistentSignalProtocolStore by lazy {
        val ikp = IdentityKeyPair(IdentityKey(resolvedIdentity.publicKey), ECPrivateKey(resolvedIdentity.privateKey))
        PersistentSignalProtocolStore(
            db = db,
            identityKeyPair = ikp,
            registrationId = ownRegistrationId,
            onIdentityChanged = { address, key -> onIdentityChanged(address.name, key.serialize()) },
        )
    }

    fun signalAddress(aci: String, deviceId: Int = 1): SignalProtocolAddress =
        SignalProtocolAddress(aci, deviceId)

    /** Whether a usable session (with an active sender chain) exists. */
    fun hasSession(aci: String, deviceId: Int = 1): Boolean =
        try { rawStore.containsSession(aci, deviceId) } catch (_: Exception) { false }

    fun deleteSession(aci: String, deviceId: Int = 1) {
        try {
            rawStore.deleteSession(aci, deviceId)
        } catch (expected: Exception) {
            Log.status(TAG, "deleteSession failed for $aci:$deviceId", expected)
        }
    }

    /** One encrypted message plus the metadata the send envelope needs alongside it. */
    data class EncResult(
        /** A `CiphertextMessage` type, not an `Envelope` type — the numbering spaces differ. */
        val ciphertextType: Int,
        val remoteRegistrationId: Int,
        val data: ByteArray,
    )

    fun encryptDM(aci: String, deviceId: Int, paddedPlaintext: ByteArray): EncResult {
        val res = SignalCryptoClient.encryptDM(protocolIdentity(), rawStore, aci, deviceId, paddedPlaintext)
        return EncResult(res.ciphertextType, res.remoteRegistrationId, res.data)
    }

    /** Archive rather than delete so in-flight messages on the old chain stay decryptable. */
    suspend fun archiveSessionSuspend(aci: String, deviceId: Int): Boolean {
        val stored = db.e2eSessionDao().get(aci, deviceId) ?: return false
        return try {
            val archived = SignalCryptoClient.archiveSessionRecord(stored.record)
            rawStore.storeSession(aci, deviceId, archived)
            true
        } catch (expected: CancellationException) {
            throw expected
        } catch (expected: Exception) {
            Log.status(TAG, "archiveSession failed for $aci:$deviceId", expected)
            false
        }
    }

    fun archiveSession(aci: String, deviceId: Int): Boolean =
        runBlocking(Dispatchers.IO) { archiveSessionSuspend(aci, deviceId) }

    fun decryptDM(aci: String, deviceId: Int, isPreKey: Boolean, ciphertext: ByteArray): ByteArray {
        if (isPreKey) {
            val hdr = runCatching { SignalCryptoClient.parsePreKeyMessageHeader(ciphertext) }.getOrNull()
            if (hdr != null) {
                Log.status(
                    TAG,
                    "inbound prekey message from $aci:$deviceId signedPreKeyId=${hdr.signedPreKeyId} " +
                        "preKeyId=${hdr.preKeyId} registrationId=${hdr.registrationId} " +
                        "ourRegistrationId=$ownRegistrationId theirIdentity=${hdr.identityKeySize}B",
                )
            }
        }
        return SignalCryptoClient.decryptDM(protocolIdentity(), rawStore, aci, deviceId, isPreKey, ciphertext)
    }

    fun decryptDM(aci: String, deviceId: Int, ciphertext: ByteArray): ByteArray =
        decryptDM(aci, deviceId, false, ciphertext)

    /** A peer's pre-key bundle parsed off the wire: registration id, pre-keys and identity key. */
    data class ParsedPreKeyBundle(
        val registrationId: Int,
        val preKeyId: Int?,
        val preKeyPublic: ByteArray?,
        val signedPreKeyId: Int,
        val signedPreKeyPublic: ByteArray,
        val signedPreKeySignature: ByteArray,
        val identityKey: ByteArray,
        val kyberPreKeyId: Int? = null,
        val kyberPreKeyPublic: ByteArray? = null,
        val kyberPreKeySignature: ByteArray? = null,
    )

    /** Build a PQXDH session from a fetched pre-key bundle (Kyber is mandatory). */
    fun processPreKeyBundle(aci: String, deviceId: Int, bundle: ParsedPreKeyBundle) {
        val kyberId = bundle.kyberPreKeyId
        val kyberPub = bundle.kyberPreKeyPublic
        val kyberSig = bundle.kyberPreKeySignature
        require(kyberId != null && kyberPub != null && kyberSig != null) {
            "pre-key bundle for $aci:$deviceId has no Kyber pre-key"
        }
        SignalCryptoClient.processPreKeyBundle(
            protocolIdentity(),
            rawStore,
            aci,
            deviceId,
            PreKeyBundleInput(
                registrationId = bundle.registrationId,
                preKeyId = bundle.preKeyId,
                preKeyPublic = bundle.preKeyPublic,
                signedPreKeyId = bundle.signedPreKeyId,
                signedPreKeyPublic = bundle.signedPreKeyPublic,
                signedPreKeySignature = bundle.signedPreKeySignature,
                identityKey = bundle.identityKey,
                kyberPreKeyId = kyberId,
                kyberPreKeyPublic = kyberPub,
                kyberPreKeySignature = kyberSig,
            ),
        )
    }

    fun markKyberPreKeyUsed(kyberId: Int, signedEcId: Int, baseKey: ByteArray) {
        try {
            rawStore.markKyberPreKeyUsed(kyberId, signedEcId, baseKey)
        } catch (_: Exception) {
            RustSignalCrypto.markKyberPreKeyUsed(kyberId, signedEcId, baseKey)
        }
    }

    fun createSenderKeyDistribution(distributionId: UUID): ByteArray =
        SignalCryptoClient.createSenderKeyDistribution(protocolIdentity(), rawStore, distributionId.toString())

    fun processSenderKeyDistribution(senderAci: String, senderDeviceId: Int, skdmBytes: ByteArray) {
        SignalCryptoClient.processSenderKeyDistribution(
            protocolIdentity(),
            rawStore,
            senderAci,
            senderDeviceId,
            skdmBytes,
        )
    }

    fun encryptGroup(distributionId: UUID, paddedPlaintext: ByteArray): EncResult {
        val res = SignalCryptoClient.encryptGroup(
            protocolIdentity(),
            rawStore,
            distributionId.toString(),
            paddedPlaintext,
        )
        return EncResult(res.ciphertextType, res.remoteRegistrationId, res.data)
    }

    fun decryptGroup(senderAci: String, senderDeviceId: Int, ciphertext: ByteArray): ByteArray =
        SignalCryptoClient.decryptGroup(protocolIdentity(), rawStore, senderAci, senderDeviceId, ciphertext)

    /** Pure-bytes sealed-sender encrypt used by [SignalSendPipeline]. */
    fun sealedSenderEncryptBytes(
        recipientAci: String,
        recipientDeviceId: Int,
        paddedPlaintext: ByteArray,
        senderCertificateBytes: ByteArray,
    ): EncResult {
        val res = SignalCryptoClient.sealedSenderEncrypt(
            protocolIdentity(),
            rawStore,
            recipientAci,
            recipientDeviceId,
            paddedPlaintext,
            senderCertificateBytes,
        )
        return EncResult(res.ciphertextType, res.remoteRegistrationId, res.data)
    }

    /** Test-compatibility overload accepting a [SenderCertificate]. */
    fun sealedSenderEncrypt(
        recipientAci: String,
        recipientDeviceId: Int,
        paddedPlaintext: ByteArray,
        senderCertificate: SenderCertificate,
    ): EncResult = sealedSenderEncryptBytes(
        recipientAci,
        recipientDeviceId,
        paddedPlaintext,
        senderCertificate.serialized,
    )

    /** Result of opening a sealed-sender envelope: padded plaintext plus the authenticated sender. */
    data class SealedDecryptResult(
        val paddedMessage: ByteArray,
        val senderUuid: String,
        val senderDeviceId: Int,
    )

    /** Pure-bytes sealed-sender decrypt used by [SignalInbound]. */
    fun sealedSenderDecryptResultBytes(
        ciphertext: ByteArray,
        trustRoots: List<ByteArray>,
        timestampMs: Long = System.currentTimeMillis(),
    ): SealedDecryptResult {
        val res = SignalCryptoClient.sealedSenderDecrypt(
            protocolIdentity(),
            rawStore,
            ciphertext,
            trustRoots,
            timestampMs,
        )
        return SealedDecryptResult(res.paddedMessage, res.senderUuid, res.senderDeviceId)
    }

    /** Test-compatibility overload accepting [ECPublicKey] trust roots. */
    fun sealedSenderDecryptResult(
        ciphertext: ByteArray,
        trustRoots: List<ECPublicKey>,
        timestampMs: Long = System.currentTimeMillis(),
    ): SealedDecryptResult = sealedSenderDecryptResultBytes(ciphertext, trustRoots.map { it.serialize() }, timestampMs)

    /** Test-compatibility overload returning only the decrypted padded message bytes. */
    fun sealedSenderDecrypt(
        ciphertext: ByteArray,
        trustRoots: List<ECPublicKey>,
        timestampMs: Long = System.currentTimeMillis(),
    ): ByteArray = sealedSenderDecryptResult(ciphertext, trustRoots, timestampMs).paddedMessage

    /** What needs registering with the server after [ensureLocalPreKeys]. */
    data class PreKeyUpload(
        val signedPreKey: KeyEntity?,
        val lastResortKyber: KeyEntity?,
        val oneTimeEcPreKeys: List<KeyEntity>,
    ) {
        /** One pre-key to upload: id, public key and signature (signed/Kyber keys only). */
        data class KeyEntity(val id: Int, val publicKey: ByteArray, val signature: ByteArray? = null)

        val isEmpty: Boolean
            get() = signedPreKey == null && lastResortKyber == null && oneTimeEcPreKeys.isEmpty()
    }

    fun ensureSignedPreKeyStored() {
        ensureLocalPreKeys()
    }

    suspend fun markPreKeysUploadedSuspend() {
        val maxId = db.e2ePreKeyDao().getMaxId()
        db.e2ePreKeyDao().markUploadedUpTo(maxId)
    }

    fun markPreKeysUploaded() {
        runBlocking(Dispatchers.IO) { markPreKeysUploadedSuspend() }
    }

    /** Pre-key replenishment thresholds and logging tag for [SignalE2E]. */
    companion object {
        internal const val TAG = "SignalE2E"
        private const val IDENTITY_PUB_LEN = 33
        private const val IDENTITY_PRIV_LEN = 32
        private const val EC_KEY_PREFIX: Byte = 0x05
        internal const val ONE_TIME_PREKEY_FLOOR = 10
        internal const val ONE_TIME_PREKEY_BATCH = 100
        const val SEALED_SENDER_TYPE = -1

        internal fun b64(s: String): ByteArray = if (s.isEmpty()) ByteArray(0) else Base64.Default.decode(s)

        internal fun signSignedPreKey(identityPrivate32: ByteArray, signedPreKeyPublic32: ByteArray): ByteArray =
            SignalCryptoClient.ecSign(identityPrivate32, signedPreKeyPublic32)
    }
}
