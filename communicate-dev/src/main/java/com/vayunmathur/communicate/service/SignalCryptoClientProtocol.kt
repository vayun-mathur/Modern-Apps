package com.vayunmathur.communicate.service

import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_CREATE_SENDER_KEY_DISTRIBUTION
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_DECRYPT_DM
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_DECRYPT_GROUP
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ENCRYPT_DM
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ENCRYPT_GROUP
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_PROCESS_PRE_KEY_BUNDLE
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_PROCESS_SENDER_KEY_DISTRIBUTION
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_SEALED_SENDER_DECRYPT
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_SEALED_SENDER_ENCRYPT
import com.vayunmathur.communicate.service.SignalCryptoProtocol.writeBytesList
import com.vayunmathur.communicate.service.SignalCryptoProtocol.writePreKeyBundleInput
import com.vayunmathur.communicate.service.SignalCryptoProtocol.writeProtocolIdentity

/**
 * Stateful Signal protocol IPC methods on [SignalCryptoClient] (split for file length).
 */

fun SignalCryptoClient.encryptDM(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    recipientAci: String,
    recipientDeviceId: Int,
    paddedPlaintext: ByteArray,
): EncryptedMessageData =
    if (!shouldUseBinder()) {
        SignalCryptoProtocolEngine.encryptDM(identity, store, recipientAci, recipientDeviceId, paddedPlaintext)
    } else {
        invokeBinder(
            TX_ENCRYPT_DM,
            {
                it.writeProtocolIdentity(identity)
                it.writeStrongBinder(StoreCallbackBinder(store))
                it.writeString(recipientAci)
                it.writeInt(recipientDeviceId)
                it.writeByteArray(paddedPlaintext)
            },
        ) { EncryptedMessageData(it.readInt(), it.readInt(), it.createByteArray() ?: ByteArray(0)) }
    }

@Suppress("LongParameterList")
fun SignalCryptoClient.decryptDM(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    senderAci: String,
    senderDeviceId: Int,
    isPreKey: Boolean,
    ciphertext: ByteArray,
): ByteArray =
    if (!shouldUseBinder()) {
        SignalCryptoProtocolEngine.decryptDM(identity, store, senderAci, senderDeviceId, isPreKey, ciphertext)
    } else {
        invokeBinder(
            TX_DECRYPT_DM,
            {
                it.writeProtocolIdentity(identity)
                it.writeStrongBinder(StoreCallbackBinder(store))
                it.writeString(senderAci)
                it.writeInt(senderDeviceId)
                it.writeInt(if (isPreKey) 1 else 0)
                it.writeByteArray(ciphertext)
            },
        ) { it.createByteArray() ?: ByteArray(0) }
    }

fun SignalCryptoClient.processPreKeyBundle(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    recipientAci: String,
    recipientDeviceId: Int,
    bundle: PreKeyBundleInput,
) {
    if (!shouldUseBinder()) {
        SignalCryptoProtocolEngine.processPreKeyBundle(identity, store, recipientAci, recipientDeviceId, bundle)
    } else {
        invokeBinder(
            TX_PROCESS_PRE_KEY_BUNDLE,
            {
                it.writeProtocolIdentity(identity)
                it.writeStrongBinder(StoreCallbackBinder(store))
                it.writeString(recipientAci)
                it.writeInt(recipientDeviceId)
                it.writePreKeyBundleInput(bundle)
            },
        ) {}
    }
}

fun SignalCryptoClient.createSenderKeyDistribution(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    distributionId: String,
): ByteArray =
    if (!shouldUseBinder()) {
        SignalCryptoProtocolEngine.createSenderKeyDistribution(identity, store, distributionId)
    } else {
        invokeBinder(
            TX_CREATE_SENDER_KEY_DISTRIBUTION,
            {
                it.writeProtocolIdentity(identity)
                it.writeStrongBinder(StoreCallbackBinder(store))
                it.writeString(distributionId)
            },
        ) { it.createByteArray() ?: ByteArray(0) }
    }

fun SignalCryptoClient.processSenderKeyDistribution(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    senderAci: String,
    senderDeviceId: Int,
    skdmBytes: ByteArray,
) {
    if (!shouldUseBinder()) {
        SignalCryptoProtocolEngine.processSenderKeyDistribution(identity, store, senderAci, senderDeviceId, skdmBytes)
    } else {
        invokeBinder(
            TX_PROCESS_SENDER_KEY_DISTRIBUTION,
            {
                it.writeProtocolIdentity(identity)
                it.writeStrongBinder(StoreCallbackBinder(store))
                it.writeString(senderAci)
                it.writeInt(senderDeviceId)
                it.writeByteArray(skdmBytes)
            },
        ) {}
    }
}

fun SignalCryptoClient.encryptGroup(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    distributionId: String,
    paddedPlaintext: ByteArray,
): EncryptedMessageData =
    if (!shouldUseBinder()) {
        SignalCryptoProtocolEngine.encryptGroup(identity, store, distributionId, paddedPlaintext)
    } else {
        invokeBinder(
            TX_ENCRYPT_GROUP,
            {
                it.writeProtocolIdentity(identity)
                it.writeStrongBinder(StoreCallbackBinder(store))
                it.writeString(distributionId)
                it.writeByteArray(paddedPlaintext)
            },
        ) { EncryptedMessageData(it.readInt(), it.readInt(), it.createByteArray() ?: ByteArray(0)) }
    }

fun SignalCryptoClient.decryptGroup(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    senderAci: String,
    senderDeviceId: Int,
    ciphertext: ByteArray,
): ByteArray =
    if (!shouldUseBinder()) {
        SignalCryptoProtocolEngine.decryptGroup(identity, store, senderAci, senderDeviceId, ciphertext)
    } else {
        invokeBinder(
            TX_DECRYPT_GROUP,
            {
                it.writeProtocolIdentity(identity)
                it.writeStrongBinder(StoreCallbackBinder(store))
                it.writeString(senderAci)
                it.writeInt(senderDeviceId)
                it.writeByteArray(ciphertext)
            },
        ) { it.createByteArray() ?: ByteArray(0) }
    }

@Suppress("LongParameterList")
fun SignalCryptoClient.sealedSenderEncrypt(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    recipientAci: String,
    recipientDeviceId: Int,
    paddedPlaintext: ByteArray,
    senderCertBytes: ByteArray,
): EncryptedMessageData =
    if (!shouldUseBinder()) {
        SignalCryptoProtocolEngine.sealedSenderEncrypt(
            identity,
            store,
            recipientAci,
            recipientDeviceId,
            paddedPlaintext,
            senderCertBytes,
        )
    } else {
        invokeBinder(
            TX_SEALED_SENDER_ENCRYPT,
            {
                it.writeProtocolIdentity(identity)
                it.writeStrongBinder(StoreCallbackBinder(store))
                it.writeString(recipientAci)
                it.writeInt(recipientDeviceId)
                it.writeByteArray(paddedPlaintext)
                it.writeByteArray(senderCertBytes)
            },
        ) { EncryptedMessageData(it.readInt(), it.readInt(), it.createByteArray() ?: ByteArray(0)) }
    }

fun SignalCryptoClient.sealedSenderDecrypt(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    ciphertext: ByteArray,
    trustRoots: List<ByteArray>,
    timestampMs: Long,
): SealedDecryptData =
    if (!shouldUseBinder()) {
        SignalCryptoProtocolEngine.sealedSenderDecrypt(identity, store, ciphertext, trustRoots, timestampMs)
    } else {
        invokeBinder(
            TX_SEALED_SENDER_DECRYPT,
            {
                it.writeProtocolIdentity(identity)
                it.writeStrongBinder(StoreCallbackBinder(store))
                it.writeByteArray(ciphertext)
                it.writeBytesList(trustRoots)
                it.writeLong(timestampMs)
            },
        ) { SealedDecryptData(it.createByteArray() ?: ByteArray(0), it.readString().orEmpty(), it.readInt()) }
    }
