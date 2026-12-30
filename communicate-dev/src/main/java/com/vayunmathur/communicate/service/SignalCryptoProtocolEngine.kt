package com.vayunmathur.communicate.service

import com.vayunmathur.communicate.data.signal.e2e.SignalE2E
import java.util.UUID
import org.signal.libsignal.metadata.SealedSessionCipher
import org.signal.libsignal.metadata.certificate.CertificateValidator
import org.signal.libsignal.metadata.certificate.SenderCertificate
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.groups.GroupCipher
import org.signal.libsignal.protocol.groups.GroupSessionBuilder
import org.signal.libsignal.protocol.kem.KEMPublicKey
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.message.SenderKeyDistributionMessage
import org.signal.libsignal.protocol.message.SignalMessage
import org.signal.libsignal.protocol.state.PreKeyBundle

/**
 * Stateful Signal protocol operations executing inside [SignalCryptoIsolatedService] against a
 * [RawProtocolStore] (split from [SignalCryptoEngine] for file length).
 */
internal object SignalCryptoProtocolEngine {

    private fun localAddress(identity: ProtocolIdentity): SignalProtocolAddress =
        SignalProtocolAddress(identity.ownAci, identity.ownDeviceId)

    private fun localUuid(identity: ProtocolIdentity): UUID =
        try {
            UUID.fromString(identity.ownAci)
        } catch (_: Exception) {
            UUID.randomUUID()
        }

    fun encryptDM(
        identity: ProtocolIdentity,
        store: RawProtocolStore,
        recipientAci: String,
        recipientDeviceId: Int,
        paddedPlaintext: ByteArray,
    ): EncryptedMessageData {
        SignalCryptoEngine.assertIsolatedProcess()
        val adapter = RawProtocolStoreAdapter(store, identity)
        val cipher = SessionCipher(
            adapter,
            localAddress(identity),
            SignalProtocolAddress(recipientAci, recipientDeviceId),
        )
        val msg = cipher.encrypt(paddedPlaintext)
        return EncryptedMessageData(
            ciphertextType = msg.type,
            remoteRegistrationId = cipher.remoteRegistrationId,
            data = msg.serialize(),
        )
    }

    @Suppress("LongParameterList")
    fun decryptDM(
        identity: ProtocolIdentity,
        store: RawProtocolStore,
        senderAci: String,
        senderDeviceId: Int,
        isPreKey: Boolean,
        ciphertext: ByteArray,
    ): ByteArray {
        SignalCryptoEngine.assertIsolatedProcess()
        val adapter = RawProtocolStoreAdapter(store, identity)
        val cipher = SessionCipher(adapter, localAddress(identity), SignalProtocolAddress(senderAci, senderDeviceId))
        return if (isPreKey) {
            cipher.decrypt(PreKeySignalMessage(ciphertext))
        } else {
            cipher.decrypt(SignalMessage(ciphertext))
        }
    }

    fun processPreKeyBundle(
        identity: ProtocolIdentity,
        store: RawProtocolStore,
        recipientAci: String,
        recipientDeviceId: Int,
        bundle: PreKeyBundleInput,
    ) {
        SignalCryptoEngine.assertIsolatedProcess()
        val adapter = RawProtocolStoreAdapter(store, identity)
        val ecPreKey: ECPublicKey? = bundle.preKeyPublic?.let { ECPublicKey(it) }
        val preKeyBundle = PreKeyBundle(
            bundle.registrationId,
            recipientDeviceId,
            bundle.preKeyId ?: PreKeyBundle.NULL_PRE_KEY_ID,
            ecPreKey,
            bundle.signedPreKeyId,
            ECPublicKey(bundle.signedPreKeyPublic),
            bundle.signedPreKeySignature,
            IdentityKey(bundle.identityKey),
            bundle.kyberPreKeyId,
            KEMPublicKey(bundle.kyberPreKeyPublic),
            bundle.kyberPreKeySignature,
        )
        // SessionBuilder is (remote, local) — the opposite of SessionCipher.
        SessionBuilder(adapter, SignalProtocolAddress(recipientAci, recipientDeviceId), localAddress(identity))
            .process(preKeyBundle)
    }

    fun createSenderKeyDistribution(
        identity: ProtocolIdentity,
        store: RawProtocolStore,
        distributionId: String,
    ): ByteArray {
        SignalCryptoEngine.assertIsolatedProcess()
        val adapter = RawProtocolStoreAdapter(store, identity)
        return GroupSessionBuilder(adapter).create(localAddress(identity), UUID.fromString(distributionId)).serialize()
    }

    fun processSenderKeyDistribution(
        identity: ProtocolIdentity,
        store: RawProtocolStore,
        senderAci: String,
        senderDeviceId: Int,
        skdmBytes: ByteArray,
    ) {
        SignalCryptoEngine.assertIsolatedProcess()
        val adapter = RawProtocolStoreAdapter(store, identity)
        val skdm = SenderKeyDistributionMessage(skdmBytes)
        GroupSessionBuilder(adapter).process(SignalProtocolAddress(senderAci, senderDeviceId), skdm)
    }

    fun encryptGroup(
        identity: ProtocolIdentity,
        store: RawProtocolStore,
        distributionId: String,
        paddedPlaintext: ByteArray,
    ): EncryptedMessageData {
        SignalCryptoEngine.assertIsolatedProcess()
        val adapter = RawProtocolStoreAdapter(store, identity)
        val message = GroupCipher(adapter, localAddress(identity))
            .encrypt(UUID.fromString(distributionId), paddedPlaintext)
        return EncryptedMessageData(
            ciphertextType = message.type,
            remoteRegistrationId = 0,
            data = message.serialize(),
        )
    }

    fun decryptGroup(
        identity: ProtocolIdentity,
        store: RawProtocolStore,
        senderAci: String,
        senderDeviceId: Int,
        ciphertext: ByteArray,
    ): ByteArray {
        SignalCryptoEngine.assertIsolatedProcess()
        val adapter = RawProtocolStoreAdapter(store, identity)
        return GroupCipher(adapter, SignalProtocolAddress(senderAci, senderDeviceId)).decrypt(ciphertext)
    }

    @Suppress("LongParameterList")
    fun sealedSenderEncrypt(
        identity: ProtocolIdentity,
        store: RawProtocolStore,
        recipientAci: String,
        recipientDeviceId: Int,
        paddedPlaintext: ByteArray,
        senderCertBytes: ByteArray,
    ): EncryptedMessageData {
        SignalCryptoEngine.assertIsolatedProcess()
        val adapter = RawProtocolStoreAdapter(store, identity)
        val address = SignalProtocolAddress(recipientAci, recipientDeviceId)
        val cipher = SealedSessionCipher(adapter, localUuid(identity), null, identity.ownDeviceId)
        val encrypted = cipher.encrypt(address, SenderCertificate(senderCertBytes), paddedPlaintext)
        return EncryptedMessageData(
            ciphertextType = SignalE2E.SEALED_SENDER_TYPE,
            remoteRegistrationId = cipher.getRemoteRegistrationId(address),
            data = encrypted,
        )
    }

    fun sealedSenderDecrypt(
        identity: ProtocolIdentity,
        store: RawProtocolStore,
        ciphertext: ByteArray,
        trustRoots: List<ByteArray>,
        timestampMs: Long,
    ): SealedDecryptData {
        SignalCryptoEngine.assertIsolatedProcess()
        val adapter = RawProtocolStoreAdapter(store, identity)
        val validator = CertificateValidator(trustRoots.map { ECPublicKey(it) })
        val cipher = SealedSessionCipher(adapter, localUuid(identity), null, identity.ownDeviceId)
        val result = cipher.decrypt(validator, ciphertext, timestampMs)
        return SealedDecryptData(
            paddedMessage = result.paddedMessage,
            senderUuid = result.senderUuid.orEmpty(),
            senderDeviceId = result.deviceId,
        )
    }
}
